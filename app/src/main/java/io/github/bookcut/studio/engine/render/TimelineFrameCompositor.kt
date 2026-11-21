/**
 * Unified BookCut Studio video frame compositor, LRU overlay caches, multi-track bottom-up
 * evaluation orchestrator, and binary-compatible public/internal member forwarders.
 *
 * Pipeline Architecture:
 * - Shared identically across Interactive Viewers (`FAST_SCRUB`), Video Scopes (`Parade`, `Waveform`,
 *   `Vectorscope`, `Histogram`), Color Page split-screen / matte highlight inspection, and hardware/software
 *   Deliver exports (`FRAME_ACCURATE`).
 * - Evaluates enabled video tracks bottom-up (`V1 -> Vn`), applying 2-clip transitions, standalone fades,
 *   Adjustment Clips, Pre-Clip / Clip / Group / Timeline color stacks, 32 composite/matte blend modes,
 *   cropped LRU subtitle strips, viewer annotations, and Data Burn-In overlays.
 *
 * 日本語概要 (BookCut Studio 統合フレームコンポジタ・マルチトラック合成基盤):
 * - プレビュービューア (`FAST_SCRUB`)、ビデオスコープ (`Parade`, `Waveform`, `Vectorscope`, `Histogram`)、
 *   カラーページの分割比較・マットハイライト表示、およびデリバー書き出し (`FRAME_ACCURATE`) で完全に同一の映像結果を生成する
 *   統合コンポジタエンジンです。
 * - 有効なビデオトラックを下層から上層 (`V1 -> Vn`) へ順に評価し、2クリップ間トランジション、フェード、調整クリップ、
 *   4階層カラースタック (Pre-Clip / Clip / Group / Timeline)、32種類の合成・トラベルマットモード、LRUキャッシュ付き字幕合成、
 *   ビューア注釈描画、およびデータバーンインを一貫したパイプラインで処理します。
 */
package io.github.bookcut.studio.engine.render

import android.content.Context
import android.graphics.Bitmap
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.ColorScienceMode
import io.github.bookcut.studio.core.model.ColorSizingSpec
import io.github.bookcut.studio.core.model.CompositeMode
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.GamutMappingMethod
import io.github.bookcut.studio.core.model.InstalledTemplatePackage
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ProxyHandlingMode
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.ToneMappingMethod
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TransitionSpec
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Output of [TimelineFrameCompositor.renderTimelineFrame] holding graded `ARGB_8888` pixels
 * and optional pre-grade capture for split-screen wipe comparison.
 * 日本語: [TimelineFrameCompositor.renderTimelineFrame] の描画結果 (グレーディング済みピクセル配列および比較用の未グレーディング配列)。
 */
data class TimelineRenderResult(
    val gradedPixels: IntArray,
    val ungradedPixels: IntArray?
)

/**
 * Resolved camera media item, exact fractional source frame, and optional nested angle Color graph
 * for an active Multicam clip angle.
 * 日本語: マルチカムクリップの有効アングルに対する解決済みメディア・正確なソースフレーム位置・ネストカラーグラフ情報。
 */
data class ResolvedMulticamAngleTarget(
    val angleMedia: MediaPoolItem?,
    val angleSourceFrameExact: Double,
    val nestedAngleColorGraph: ColorNodeGraph? = null,
    val nestedAngleClip: TimelineClip? = null
)

/**
 * Unified BookCut Studio Frame Compositor shared identically across:
 * - Cut / Edit / VFX / Color / Audio / Deliver Interactive Viewers (`FAST_SCRUB`)
 * - Video Scopes (`Parade`, `Waveform`, `Vectorscope`, `Histogram`)
 * - Hardware MP4/MOV Deliver Export (`FRAME_ACCURATE`, Subtitle & Data Burn-In)
 *
 * 日本語: ビューア・ビデオスコープ・デリバー書き出しのすべてで共通の映像結果を生成する統合フレームコンポジタ。
 */
object TimelineFrameCompositor {

    internal const val EPS = 1e-5f
    internal const val MAX_NESTED_TIMELINE_DEPTH = 4
    internal const val SUBTITLE_OVERLAY_CACHE_MAX_ENTRIES = 8
    internal const val STATIC_TITLE_CACHE_MAX_ENTRIES = 6

    internal data class SubtitleOverlayCacheKey(
        val width: Int,
        val height: Int,
        val cues: List<Triple<String, TimelineClipProperties, TimelineClipProperties>>
    )

    internal class SubtitleOverlayCacheEntry(
        val key: SubtitleOverlayCacheKey,
        val stripX: Int,
        val stripY: Int,
        val stripW: Int,
        val stripH: Int,
        val premulPixels: IntArray
    )

    internal data class StaticTitleCacheKey(
        val width: Int,
        val height: Int,
        val gen: String,
        val clipName: String,
        val props: TimelineClipProperties
    )

    internal class StaticTitleCacheEntry(
        val cropX: Int,
        val cropY: Int,
        val cropW: Int,
        val cropH: Int,
        val croppedPixels: IntArray
    )

    internal val subtitleOverlayCacheLock = Any()
    internal val subtitleOverlayLruCache =
        object : LinkedHashMap<SubtitleOverlayCacheKey, SubtitleOverlayCacheEntry>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<SubtitleOverlayCacheKey, SubtitleOverlayCacheEntry>?
            ): Boolean = size > SUBTITLE_OVERLAY_CACHE_MAX_ENTRIES
        }

    internal val staticTitleCacheLock = Any()
    internal val staticTitleLruCache =
        object : LinkedHashMap<StaticTitleCacheKey, StaticTitleCacheEntry>(12, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<StaticTitleCacheKey, StaticTitleCacheEntry>?
            ): Boolean = size > STATIC_TITLE_CACHE_MAX_ENTRIES
        }

    internal class VideoTransitionWindow(
        val outgoingClip: TimelineClip,
        val incomingClip: TimelineClip,
        val spec: TransitionSpec,
        val winStart: Long,
        val winEndExclusive: Long,
        val duration: Long
    )


    /**
     * Returns `true` when [clip] or [mediaItem] represents a pass-through Adjustment Clip whose effects,
     * transforms, and Color grade apply onto the composite of all underlying tracks (`trackIndex < clip.trackIndex`).
     *
     * 日本語: [clip] または [mediaItem] が下位トラック全体の合成結果に対してエフェクト・変形・カラーを適用する
     * 「調整クリップ (Adjustment Clip)」である場合に `true` を返します。
     */
    fun isAdjustmentClip(clip: TimelineClip?, mediaItem: MediaPoolItem? = null): Boolean {
        if (clip == null) return false
        if (clip.generatorType.equals("Adjustment Clip", ignoreCase = true)) return true
        if (clip.mediaPoolItemId == null &&
            clip.name.equals("Adjustment Clip", ignoreCase = true) &&
            clip.properties.textContent.isBlank()
        ) {
            return true
        }
        if (mediaItem?.type == MediaItemType.GENERATOR &&
            mediaItem.name.equals("Adjustment Clip", ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    internal fun isNodeCompositionGenerator(generatorType: String?): Boolean =
        generatorType.equals("VFX Composition", ignoreCase = true) ||
            generatorType.equals("Node Composition", ignoreCase = true) ||
            generatorType.equals("Fusion Composition", ignoreCase = true) ||
            generatorType.equals("VFX Clip", ignoreCase = true) ||
            generatorType.equals("Fusion Clip", ignoreCase = true)

    internal fun resolveInstalledTemplatePackages(): List<InstalledTemplatePackage> =
        ResolveViewModelImpl.activeController?.uiState?.value?.installedTemplatePackages
            .orEmpty()
            .ifEmpty { OgrafAndLottieEngine.builtInStarterPackages() }


    /**
     * Primary entry point for rendering frame [frameIndex] of [timeline] at `(width x height)` resolution.
     * Resolves proxy/optimized media policy, evaluates multi-track graded & optional ungraded buffers,
     * and applies Viewer Split-Screen Wipe, Highlight Matte view, Subtitle overlays, and Data Burn-In.
     *
     * 日本語: タイムラインの指定フレーム ([frameIndex]) を `(width x height)` 解像度でレンダリングするメインエントリポイントです。
     * プロキシ/最適化メディア設定の解決、マルチトラック合成、グレーディング前後比較用の未グレーディングバッファ取得、
     * 分割ワイプ比較、マットハイライト表示、字幕合成、およびデータバーンインを一括実行します。
     */
    fun renderTimelineFrame(
        context: Context?,
        project: ResolveProject,
        timeline: TimelineModel?,
        frameIndex: Long,
        width: Int,
        height: Int,
        bypassColorAndFusion: Boolean = false,
        splitScreenWipe: Boolean = false,
        splitScreenPosition: Float = 0.5f,
        highlightMatteNodeId: String? = null,
        highlightMode: HighlightViewMode = HighlightViewMode.COLOR,
        customLuts: Map<String, CubeLut3D> = emptyMap(),
        precision: DecodePrecision = DecodePrecision.FAST_SCRUB,
        burnInSubtitles: Boolean = false,
        burnInData: Boolean = false,
        captureUngraded: Boolean = false,
        proxyHandlingMode: ProxyHandlingMode? = null,
        useOptimizedMedia: Boolean? = null,
        forDeliverExport: Boolean = false,
        suppressDynamicZoomForOverlay: Boolean = false,
        highlightStackLevel: ColorNodeStackLevel = ColorNodeStackLevel.CLIP,
        highlightTargetClipId: String? = null
    ): TimelineRenderResult {
        RealMediaDecoder.registerMediaPoolItems(project.mediaPool)
        val effectiveProxyHandlingMode: ProxyHandlingMode = when {
            forDeliverExport -> {
                if (proxyHandlingMode == ProxyHandlingMode.PREFER_PROXIES ||
                    (proxyHandlingMode == null && project.deliverSettings.useProxyMedia)
                ) {
                    ProxyHandlingMode.PREFER_PROXIES
                } else {
                    proxyHandlingMode ?: ProxyHandlingMode.PREFER_CAMERA_ORIGINALS
                }
            }
            else -> proxyHandlingMode ?: project.settings.proxyHandlingModeEnum
        }
        val effectiveUseOptimizedMedia: Boolean = (useOptimizedMedia
            ?: if (forDeliverExport) project.deliverSettings.useOptimizedMedia else true) ||
            (forDeliverExport && project.deliverSettings.useRenderCachedImages)
        val effectivePrecision: DecodePrecision = if (forDeliverExport && project.deliverSettings.forceDebayerHighestQuality) {
            DecodePrecision.FRAME_ACCURATE
        } else {
            precision
        }

        return renderTimelineFrameInternal(
            context = context,
            project = project,
            timeline = timeline,
            frameIndex = frameIndex,
            width = width,
            height = height,
            bypassColorAndFusion = bypassColorAndFusion,
            splitScreenWipe = splitScreenWipe,
            splitScreenPosition = splitScreenPosition,
            highlightMatteNodeId = highlightMatteNodeId,
            highlightMode = highlightMode,
            customLuts = customLuts,
            precision = effectivePrecision,
            burnInSubtitles = burnInSubtitles,
            burnInData = burnInData,
            captureUngraded = captureUngraded,
            proxyHandlingMode = effectiveProxyHandlingMode,
            useOptimizedMedia = effectiveUseOptimizedMedia,
            depth = 0,
            suppressDynamicZoomForOverlay = suppressDynamicZoomForOverlay,
            highlightStackLevel = highlightStackLevel,
            highlightTargetClipId = highlightTargetClipId,
            forDeliverExport = forDeliverExport
        )
    }

    internal fun renderTimelineFrameInternal(
        context: Context?,
        project: ResolveProject,
        timeline: TimelineModel?,
        frameIndex: Long,
        width: Int,
        height: Int,
        bypassColorAndFusion: Boolean,
        splitScreenWipe: Boolean,
        splitScreenPosition: Float,
        highlightMatteNodeId: String?,
        highlightMode: HighlightViewMode,
        customLuts: Map<String, CubeLut3D>,
        precision: DecodePrecision,
        burnInSubtitles: Boolean,
        burnInData: Boolean,
        captureUngraded: Boolean,
        proxyHandlingMode: ProxyHandlingMode,
        useOptimizedMedia: Boolean,
        depth: Int,
        suppressDynamicZoomForOverlay: Boolean = false,
        highlightStackLevel: ColorNodeStackLevel = ColorNodeStackLevel.CLIP,
        highlightTargetClipId: String? = null,
        forDeliverExport: Boolean = false
    ): TimelineRenderResult {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val totalPixels = w * h
        val highQualitySizing = forDeliverExport && project.deliverSettings.forceSizingHighestQuality

        if (timeline == null || depth > MAX_NESTED_TIMELINE_DEPTH) {
            val black = IntArray(totalPixels).also { java.util.Arrays.fill(it, 0xFF000000.toInt()) }
            return TimelineRenderResult(
                gradedPixels = black,
                ungradedPixels = if (captureUngraded || splitScreenWipe) black.copyOf() else null
            )
        }

        val tlResW = (if (timeline.useCustomSettings) timeline.customWidth else project.settings.timelineResolutionWidth)
            .coerceAtLeast(1)
        val tlResH = (if (timeline.useCustomSettings) timeline.customHeight else project.settings.timelineResolutionHeight)
            .coerceAtLeast(1)
        val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
        val safeFps = if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0

        // Lazy zero-copy bottom layer adoption
        var gradedCanvas: IntArray? = null
        val needUngraded = splitScreenWipe || captureUngraded
        val ungradedCanvas = if (needUngraded) {
            IntArray(totalPixels).also { java.util.Arrays.fill(it, 0xFF000000.toInt()) }
        } else null

        val mediaById = project.mediaPool.associateBy { it.id }

        val explicitVideoTracks = timeline.tracks
            .filter { it.type == TrackType.VIDEO }
            .sortedBy { it.index }

        val videoTracks: List<TimelineTrack> = if (explicitVideoTracks.isNotEmpty()) {
            val known = explicitVideoTracks.map { it.index }.toSet()
            val implicit = timeline.clips
                .filter { it.trackType == TrackType.VIDEO && it.trackIndex !in known }
                .map { it.trackIndex }
                .distinct()
                .sorted()
            (explicitVideoTracks + implicit.map { idx ->
                TimelineTrack(id = "v$idx", type = TrackType.VIDEO, index = idx, name = "Video $idx", isEnabled = true)
            }).filter { it.isEnabled }.sortedBy { it.index }
        } else {
            val indices = timeline.clips
                .filter { it.trackType == TrackType.VIDEO }
                .map { it.trackIndex }
                .distinct()
                .sorted()
            indices.map { idx ->
                TimelineTrack(id = "v$idx", type = TrackType.VIDEO, index = idx, name = "Video $idx", isEnabled = true)
            }
        }

        // Composite enabled video tracks bottom-up (V1 -> V2 -> ... -> Vn)
        var pendingTravelMatte: FloatArray? = null
        var pendingTravelMatteRaw: FloatArray? = null

        fun upperTrackUsesForegroundAtFrame(currentTrackLoopIdx: Int): Boolean {
            for (upIdx in (currentTrackLoopIdx + 1) until videoTracks.size) {
                val upTrack = videoTracks[upIdx]
                val upClips = timeline.clips
                    .filter { it.trackType == TrackType.VIDEO && it.trackIndex == upTrack.index && it.enabled }
                    .sortedBy { it.recordStartFrame }
                if (upClips.isEmpty()) continue
                val upTrans = buildTrackVideoTransitions(upClips).firstOrNull {
                    frameIndex in it.winStart until it.winEndExclusive
                }
                if (upTrans != null) {
                    val upMode = if (upTrans.incomingClip.properties.compositeEnabled) {
                        upTrans.incomingClip.properties.compositeMode
                    } else {
                        CompositeMode.NORMAL
                    }
                    return upMode == CompositeMode.FOREGROUND
                }
                val upActiveIdx = findActiveClipIndex(upClips, frameIndex)
                if (upActiveIdx >= 0) {
                    val upClip = upClips[upActiveIdx]
                    val upMode = if (upClip.properties.compositeEnabled) {
                        upClip.properties.compositeMode
                    } else {
                        CompositeMode.NORMAL
                    }
                    return upMode == CompositeMode.FOREGROUND
                }
            }
            return false
        }

        val hlActive = depth == 0 && !bypassColorAndFusion &&
            highlightMatteNodeId != null && highlightMode != HighlightViewMode.OFF
        val resolvedHighlightClipId: String? = if (hlActive && highlightStackLevel != ColorNodeStackLevel.TIMELINE) {
            highlightTargetClipId ?: run {
                var topId: String? = null
                for (vt in videoTracks.asReversed()) {
                    val tClips = timeline.clips
                        .filter { it.trackType == TrackType.VIDEO && it.trackIndex == vt.index && it.enabled }
                        .sortedBy { it.recordStartFrame }
                    if (tClips.isEmpty()) continue
                    val trans = buildTrackVideoTransitions(tClips).firstOrNull {
                        frameIndex in it.winStart until it.winEndExclusive
                    }
                    if (trans != null) {
                        topId = trans.incomingClip.id
                        break
                    }
                    val aIdx = findActiveClipIndex(tClips, frameIndex)
                    if (aIdx >= 0) {
                        topId = tClips[aIdx].id
                        break
                    }
                }
                topId
            }
        } else {
            null
        }
        var didEvaluateClipHighlight = false

        for ((trackLoopIdx, vTrack) in videoTracks.withIndex()) {
            val trackClips = timeline.clips
                .filter { it.trackType == TrackType.VIDEO && it.trackIndex == vTrack.index && it.enabled }
                .sortedBy { it.recordStartFrame }
            if (trackClips.isEmpty()) continue

            val transitionWindows = buildTrackVideoTransitions(trackClips)
            val activeTrans = transitionWindows.firstOrNull {
                frameIndex in it.winStart until it.winEndExclusive
            }

            if (activeTrans != null) {
                val progress = (((frameIndex - activeTrans.winStart).toFloat() + 0.5f) / activeTrans.duration.toFloat())
                    .coerceIn(0f, 1f)

                val suppressDzHere = depth == 0 && suppressDynamicZoomForOverlay
                val outMedia = activeTrans.outgoingClip.mediaPoolItemId?.let { mediaById[it] }
                val inMedia = activeTrans.incomingClip.mediaPoolItemId?.let { mediaById[it] }
                val outClipIdx = trackClips.indexOfFirst { it.id == activeTrans.outgoingClip.id }
                val inClipIdx = trackClips.indexOfFirst { it.id == activeTrans.incomingClip.id }
                val outHasTouchingPrev = outClipIdx > 0 &&
                    abs(trackClips[outClipIdx - 1].recordEndFrame - activeTrans.outgoingClip.recordStartFrame) <= 1L
                val inHasTouchingNext = inClipIdx >= 0 && inClipIdx + 1 < trackClips.size &&
                    abs(activeTrans.incomingClip.recordEndFrame - trackClips[inClipIdx + 1].recordStartFrame) <= 1L
                val outOppositeFadeAlpha = computeStandaloneClipFadeAlpha(
                    clip = activeTrans.outgoingClip,
                    frameIndex = frameIndex,
                    hasTouchingPrev = outHasTouchingPrev,
                    hasTouchingNext = true,
                    allowStartFade = true,
                    allowEndFade = false
                )
                val inOppositeFadeAlpha = computeStandaloneClipFadeAlpha(
                    clip = activeTrans.incomingClip,
                    frameIndex = frameIndex,
                    hasTouchingPrev = true,
                    hasTouchingNext = inHasTouchingNext,
                    allowStartFade = false,
                    allowEndFade = true
                )

                val outHlId = if (resolvedHighlightClipId != null && activeTrans.outgoingClip.id == resolvedHighlightClipId) {
                    didEvaluateClipHighlight = true
                    highlightMatteNodeId
                } else null
                val outPixelsGraded = if (isAdjustmentClip(activeTrans.outgoingClip, outMedia)) {
                    val under = gradedCanvas?.copyOf()
                        ?: IntArray(totalPixels).also { java.util.Arrays.fill(it, 0xFF000000.toInt()) }
                    evaluateAdjustmentClipPixels(
                        underneathPixels = under,
                        context = context,
                        project = project,
                        timeline = timeline,
                        clip = activeTrans.outgoingClip,
                        mediaItem = outMedia,
                        timelineFrame = frameIndex,
                        w = w,
                        h = h,
                        tlResW = tlResW,
                        tlResH = tlResH,
                        bypassColorAndFusion = bypassColorAndFusion,
                        highlightMatteNodeId = outHlId,
                        highlightMode = highlightMode,
                        customLuts = customLuts,
                        precision = precision,
                        proxyHandlingMode = proxyHandlingMode,
                        useOptimizedMedia = useOptimizedMedia,
                        safeFps = safeFps,
                        transitionProgress = progress,
                        suppressDynamicZoom = suppressDzHere,
                        highlightStackLevel = highlightStackLevel,
                        applyHighlightRcmOdt = outHlId != null && depth == 0,
                        highQualitySizing = highQualitySizing
                    ).also { compositeOverOpaqueBlackInPlace(it) }
                } else {
                    evaluateTimelineClipPixels(
                        context = context,
                        project = project,
                        timeline = timeline,
                        mediaById = mediaById,
                        clip = activeTrans.outgoingClip,
                        timelineFrame = frameIndex,
                        w = w,
                        h = h,
                        tlResW = tlResW,
                        tlResH = tlResH,
                        bypassColorAndFusion = bypassColorAndFusion,
                        highlightMatteNodeId = outHlId,
                        highlightMode = highlightMode,
                        customLuts = customLuts,
                        precision = precision,
                        proxyHandlingMode = proxyHandlingMode,
                        useOptimizedMedia = useOptimizedMedia,
                        depth = depth,
                        safeFps = safeFps,
                        transitionProgress = progress,
                        suppressDynamicZoom = suppressDzHere,
                        highlightStackLevel = highlightStackLevel,
                        applyHighlightRcmOdt = outHlId != null && depth == 0,
                        highQualitySizing = highQualitySizing
                    )
                }
                applyClipOpacityToAlphaInPlace(outPixelsGraded, activeTrans.outgoingClip, frameIndex)
                if (outOppositeFadeAlpha < 0.999f) {
                    multiplyPixelAlphaInPlace(outPixelsGraded, outOppositeFadeAlpha)
                }

                val inHlId = if (resolvedHighlightClipId != null && activeTrans.incomingClip.id == resolvedHighlightClipId) {
                    didEvaluateClipHighlight = true
                    highlightMatteNodeId
                } else null
                val inPixelsGraded = if (isAdjustmentClip(activeTrans.incomingClip, inMedia)) {
                    val under = gradedCanvas?.copyOf()
                        ?: IntArray(totalPixels).also { java.util.Arrays.fill(it, 0xFF000000.toInt()) }
                    evaluateAdjustmentClipPixels(
                        underneathPixels = under,
                        context = context,
                        project = project,
                        timeline = timeline,
                        clip = activeTrans.incomingClip,
                        mediaItem = inMedia,
                        timelineFrame = frameIndex,
                        w = w,
                        h = h,
                        tlResW = tlResW,
                        tlResH = tlResH,
                        bypassColorAndFusion = bypassColorAndFusion,
                        highlightMatteNodeId = inHlId,
                        highlightMode = highlightMode,
                        customLuts = customLuts,
                        precision = precision,
                        proxyHandlingMode = proxyHandlingMode,
                        useOptimizedMedia = useOptimizedMedia,
                        safeFps = safeFps,
                        transitionProgress = progress,
                        suppressDynamicZoom = suppressDzHere,
                        highlightStackLevel = highlightStackLevel,
                        applyHighlightRcmOdt = inHlId != null && depth == 0,
                        highQualitySizing = highQualitySizing
                    ).also { compositeOverOpaqueBlackInPlace(it) }
                } else {
                    evaluateTimelineClipPixels(
                        context = context,
                        project = project,
                        timeline = timeline,
                        mediaById = mediaById,
                        clip = activeTrans.incomingClip,
                        timelineFrame = frameIndex,
                        w = w,
                        h = h,
                        tlResW = tlResW,
                        tlResH = tlResH,
                        bypassColorAndFusion = bypassColorAndFusion,
                        highlightMatteNodeId = inHlId,
                        highlightMode = highlightMode,
                        customLuts = customLuts,
                        precision = precision,
                        proxyHandlingMode = proxyHandlingMode,
                        useOptimizedMedia = useOptimizedMedia,
                        depth = depth,
                        safeFps = safeFps,
                        transitionProgress = progress,
                        suppressDynamicZoom = suppressDzHere,
                        highlightStackLevel = highlightStackLevel,
                        applyHighlightRcmOdt = inHlId != null && depth == 0,
                        highQualitySizing = highQualitySizing
                    )
                }
                applyClipOpacityToAlphaInPlace(inPixelsGraded, activeTrans.incomingClip, frameIndex)
                if (inOppositeFadeAlpha < 0.999f) {
                    multiplyPixelAlphaInPlace(inPixelsGraded, inOppositeFadeAlpha)
                }

                val blendedGraded = blendTransitionPixels(
                    outgoing = outPixelsGraded,
                    incoming = inPixelsGraded,
                    w = w,
                    h = h,
                    transitionType = activeTrans.spec.type,
                    progress = progress,
                    dipColorHex = activeTrans.spec.dipColorHex,
                    borderWidth = activeTrans.spec.borderWidth,
                    borderFeather = activeTrans.spec.borderFeather,
                    ease = activeTrans.spec.ease,
                    direction = activeTrans.spec.direction,
                    reverse = activeTrans.spec.reverse
                )
                val compMode = if (activeTrans.incomingClip.properties.compositeEnabled) {
                    activeTrans.incomingClip.properties.compositeMode
                } else {
                    CompositeMode.NORMAL
                }
                if (isMatteCompositeMode(compMode)) {
                    val matte = buildTravelMattePlane(blendedGraded, totalPixels, compMode, 1f)
                    if (upperTrackUsesForegroundAtFrame(trackLoopIdx)) {
                        pendingTravelMatte = matte
                    } else {
                        pendingTravelMatte = null
                        val dstForTrans = gradedCanvas ?: IntArray(totalPixels).also {
                            java.util.Arrays.fill(it, 0xFF000000.toInt())
                            gradedCanvas = it
                        }
                        applyStandaloneMatteToCanvasInPlace(dstForTrans, matte)
                    }
                } else {
                    if (compMode == CompositeMode.FOREGROUND && pendingTravelMatte != null) {
                        multiplyPixelAlphaByMatteInPlace(blendedGraded, pendingTravelMatte!!)
                    } else if (compMode != CompositeMode.FOREGROUND) {
                        pendingTravelMatte = null
                    }
                    val dstForTrans = gradedCanvas ?: IntArray(totalPixels).also {
                        java.util.Arrays.fill(it, 0xFF000000.toInt())
                        gradedCanvas = it
                    }
                    compositeLayerInPlace(dstForTrans, blendedGraded, compMode, 1f)
                }

                if (ungradedCanvas != null) {
                    val outRaw = if (bypassColorAndFusion) {
                        outPixelsGraded
                    } else if (isAdjustmentClip(activeTrans.outgoingClip, outMedia)) {
                        applySpatialClipProperties(
                            src = ungradedCanvas.copyOf(),
                            w = w,
                            h = h,
                            clip = activeTrans.outgoingClip,
                            timelineFrame = frameIndex,
                            tlResW = tlResW,
                            tlResH = tlResH,
                            suppressDynamicZoom = suppressDzHere
                        ).also {
                            compositeOverOpaqueBlackInPlace(it)
                            applyClipOpacityToAlphaInPlace(it, activeTrans.outgoingClip, frameIndex)
                            if (outOppositeFadeAlpha < 0.999f) multiplyPixelAlphaInPlace(it, outOppositeFadeAlpha)
                        }
                    } else {
                        evaluateTimelineClipPixels(
                            context = context,
                            project = project,
                            timeline = timeline,
                            mediaById = mediaById,
                            clip = activeTrans.outgoingClip,
                            timelineFrame = frameIndex,
                            w = w,
                            h = h,
                            tlResW = tlResW,
                            tlResH = tlResH,
                            bypassColorAndFusion = true,
                            highlightMatteNodeId = null,
                            customLuts = emptyMap(),
                            precision = precision,
                            proxyHandlingMode = proxyHandlingMode,
                            useOptimizedMedia = useOptimizedMedia,
                            depth = depth,
                            safeFps = safeFps,
                            transitionProgress = progress,
                            suppressDynamicZoom = suppressDzHere
                        ).also {
                            applyClipOpacityToAlphaInPlace(it, activeTrans.outgoingClip, frameIndex)
                            if (outOppositeFadeAlpha < 0.999f) multiplyPixelAlphaInPlace(it, outOppositeFadeAlpha)
                        }
                    }
                    val inRaw = if (bypassColorAndFusion) {
                        inPixelsGraded
                    } else if (isAdjustmentClip(activeTrans.incomingClip, inMedia)) {
                        applySpatialClipProperties(
                            src = ungradedCanvas.copyOf(),
                            w = w,
                            h = h,
                            clip = activeTrans.incomingClip,
                            timelineFrame = frameIndex,
                            tlResW = tlResW,
                            tlResH = tlResH,
                            suppressDynamicZoom = suppressDzHere
                        ).also {
                            compositeOverOpaqueBlackInPlace(it)
                            applyClipOpacityToAlphaInPlace(it, activeTrans.incomingClip, frameIndex)
                            if (inOppositeFadeAlpha < 0.999f) multiplyPixelAlphaInPlace(it, inOppositeFadeAlpha)
                        }
                    } else {
                        evaluateTimelineClipPixels(
                            context = context,
                            project = project,
                            timeline = timeline,
                            mediaById = mediaById,
                            clip = activeTrans.incomingClip,
                            timelineFrame = frameIndex,
                            w = w,
                            h = h,
                            tlResW = tlResW,
                            tlResH = tlResH,
                            bypassColorAndFusion = true,
                            highlightMatteNodeId = null,
                            customLuts = emptyMap(),
                            precision = precision,
                            proxyHandlingMode = proxyHandlingMode,
                            useOptimizedMedia = useOptimizedMedia,
                            depth = depth,
                            safeFps = safeFps,
                            transitionProgress = progress,
                            suppressDynamicZoom = suppressDzHere
                        ).also {
                            applyClipOpacityToAlphaInPlace(it, activeTrans.incomingClip, frameIndex)
                            if (inOppositeFadeAlpha < 0.999f) multiplyPixelAlphaInPlace(it, inOppositeFadeAlpha)
                        }
                    }
                    val blendedRaw = blendTransitionPixels(
                        outgoing = outRaw,
                        incoming = inRaw,
                        w = w,
                        h = h,
                        transitionType = activeTrans.spec.type,
                        progress = progress,
                        dipColorHex = activeTrans.spec.dipColorHex,
                        borderWidth = activeTrans.spec.borderWidth,
                        borderFeather = activeTrans.spec.borderFeather,
                        ease = activeTrans.spec.ease,
                        direction = activeTrans.spec.direction,
                        reverse = activeTrans.spec.reverse
                    )
                    if (isMatteCompositeMode(compMode)) {
                        val matteRaw = buildTravelMattePlane(blendedRaw, totalPixels, compMode, 1f)
                        if (upperTrackUsesForegroundAtFrame(trackLoopIdx)) {
                            pendingTravelMatteRaw = matteRaw
                        } else {
                            pendingTravelMatteRaw = null
                            applyStandaloneMatteToCanvasInPlace(ungradedCanvas, matteRaw)
                        }
                    } else {
                        if (compMode == CompositeMode.FOREGROUND && pendingTravelMatteRaw != null) {
                            multiplyPixelAlphaByMatteInPlace(blendedRaw, pendingTravelMatteRaw!!)
                        } else if (compMode != CompositeMode.FOREGROUND) {
                            pendingTravelMatteRaw = null
                        }
                        compositeLayerInPlace(ungradedCanvas, blendedRaw, compMode, 1f)
                    }
                }
            } else {
                val activeIdx = findActiveClipIndex(trackClips, frameIndex)
                if (activeIdx < 0) continue
                val rawActiveClip = trackClips[activeIdx]
                val mediaForClip = rawActiveClip.mediaPoolItemId?.let { mediaById[it] }
                val suppressDzHere = depth == 0 && suppressDynamicZoomForOverlay

                val hasTouchingPrev = activeIdx > 0 &&
                    abs(trackClips[activeIdx - 1].recordEndFrame - rawActiveClip.recordStartFrame) <= 1L
                val hasTouchingNext = activeIdx + 1 < trackClips.size &&
                    abs(rawActiveClip.recordEndFrame - trackClips[activeIdx + 1].recordStartFrame) <= 1L

                val standaloneFadeAlpha = computeStandaloneClipFadeAlpha(
                    clip = rawActiveClip,
                    frameIndex = frameIndex,
                    hasTouchingPrev = hasTouchingPrev,
                    hasTouchingNext = hasTouchingNext
                )

                val inheritedStartTrans = if (hasTouchingPrev && rawActiveClip.startTransition == null) {
                    trackClips[activeIdx - 1].endTransition
                } else {
                    rawActiveClip.startTransition
                }
                val inheritedEndTrans = if (hasTouchingNext && rawActiveClip.endTransition == null) {
                    trackClips[activeIdx + 1].startTransition
                } else {
                    rawActiveClip.endTransition
                }
                val activeClip = if (rawActiveClip.properties.dynamicZoomEnabled &&
                    (inheritedStartTrans !== rawActiveClip.startTransition || inheritedEndTrans !== rawActiveClip.endTransition)
                ) {
                    rawActiveClip.copy(startTransition = inheritedStartTrans, endTransition = inheritedEndTrans)
                } else {
                    rawActiveClip
                }

                val keyframedOpacityPct = evaluateClipKeyframedValue(
                    clip = activeClip,
                    propKey = "opacity",
                    baseValue = activeClip.properties.opacity,
                    timelineFrame = frameIndex
                )
                val opacity = if (activeClip.properties.compositeEnabled) {
                    (keyframedOpacityPct / 100f).coerceIn(0f, 1f)
                } else {
                    1f
                }
                val compMode = if (activeClip.properties.compositeEnabled) {
                    activeClip.properties.compositeMode
                } else {
                    CompositeMode.NORMAL
                }

                val activeClipHlId = if (resolvedHighlightClipId != null && activeClip.id == resolvedHighlightClipId) {
                    didEvaluateClipHighlight = true
                    highlightMatteNodeId
                } else null

                // Adjustment Clip: operates directly on a copy of the underlying V1..Vk-1 canvas!
                if (isAdjustmentClip(activeClip, mediaForClip)) {
                    pendingTravelMatte = null
                    pendingTravelMatteRaw = null
                    val dst = gradedCanvas ?: IntArray(totalPixels).also {
                        java.util.Arrays.fill(it, 0xFF000000.toInt())
                        gradedCanvas = it
                    }
                    val adjusted = evaluateAdjustmentClipPixels(
                        underneathPixels = dst.copyOf(),
                        context = context,
                        project = project,
                        timeline = timeline,
                        clip = activeClip,
                        mediaItem = mediaForClip,
                        timelineFrame = frameIndex,
                        w = w,
                        h = h,
                        tlResW = tlResW,
                        tlResH = tlResH,
                        bypassColorAndFusion = bypassColorAndFusion,
                        highlightMatteNodeId = activeClipHlId,
                        highlightMode = highlightMode,
                        customLuts = customLuts,
                        precision = precision,
                        proxyHandlingMode = proxyHandlingMode,
                        useOptimizedMedia = useOptimizedMedia,
                        safeFps = safeFps,
                        suppressDynamicZoom = suppressDzHere,
                        highlightStackLevel = highlightStackLevel,
                        applyHighlightRcmOdt = activeClipHlId != null && depth == 0,
                        highQualitySizing = highQualitySizing
                    )
                    compositeOverOpaqueBlackInPlace(adjusted)
                    val effectiveAdjOpacity = (opacity * standaloneFadeAlpha).coerceIn(0f, 1f)
                    if (compMode == CompositeMode.NORMAL) {
                        if (effectiveAdjOpacity >= 0.999f) {
                            System.arraycopy(adjusted, 0, dst, 0, min(dst.size, adjusted.size))
                        } else if (effectiveAdjOpacity > 0.001f) {
                            val lim = min(dst.size, adjusted.size)
                            for (i in 0 until lim) {
                                dst[i] = lerpArgb(dst[i], adjusted[i], effectiveAdjOpacity)
                            }
                        }
                    } else {
                        compositeLayerInPlace(dst, adjusted, compMode, effectiveAdjOpacity)
                    }

                    if (ungradedCanvas != null && !bypassColorAndFusion) {
                        val rawAdj = applySpatialClipProperties(
                            src = ungradedCanvas.copyOf(),
                            w = w,
                            h = h,
                            clip = activeClip,
                            timelineFrame = frameIndex,
                            tlResW = tlResW,
                            tlResH = tlResH,
                            suppressDynamicZoom = suppressDzHere,
                            highQualitySizing = highQualitySizing
                        )
                        compositeOverOpaqueBlackInPlace(rawAdj)
                        if (compMode == CompositeMode.NORMAL) {
                            if (effectiveAdjOpacity >= 0.999f) {
                                System.arraycopy(rawAdj, 0, ungradedCanvas, 0, min(ungradedCanvas.size, rawAdj.size))
                            } else if (effectiveAdjOpacity > 0.001f) {
                                val lim = min(ungradedCanvas.size, rawAdj.size)
                                for (i in 0 until lim) {
                                    ungradedCanvas[i] = lerpArgb(ungradedCanvas[i], rawAdj[i], effectiveAdjOpacity)
                                }
                            }
                        } else {
                            compositeLayerInPlace(ungradedCanvas, rawAdj, compMode, effectiveAdjOpacity)
                        }
                    }
                    continue
                }

                val clipGraded = evaluateTimelineClipPixels(
                    context = context,
                    project = project,
                    timeline = timeline,
                    mediaById = mediaById,
                    clip = activeClip,
                    timelineFrame = frameIndex,
                    w = w,
                    h = h,
                    tlResW = tlResW,
                    tlResH = tlResH,
                    bypassColorAndFusion = bypassColorAndFusion,
                    highlightMatteNodeId = activeClipHlId,
                    highlightMode = highlightMode,
                    customLuts = customLuts,
                    precision = precision,
                    proxyHandlingMode = proxyHandlingMode,
                    useOptimizedMedia = useOptimizedMedia,
                    depth = depth,
                    safeFps = safeFps,
                    suppressDynamicZoom = suppressDzHere,
                    highlightStackLevel = highlightStackLevel,
                    applyHighlightRcmOdt = activeClipHlId != null && depth == 0,
                    highQualitySizing = highQualitySizing
                )

                if (standaloneFadeAlpha < 0.999f) {
                    multiplyPixelAlphaInPlace(clipGraded, standaloneFadeAlpha)
                }

                if (isMatteCompositeMode(compMode)) {
                    val matte = buildTravelMattePlane(clipGraded, totalPixels, compMode, opacity)
                    if (upperTrackUsesForegroundAtFrame(trackLoopIdx)) {
                        pendingTravelMatte = matte
                    } else {
                        pendingTravelMatte = null
                        val dst = gradedCanvas ?: IntArray(totalPixels).also {
                            java.util.Arrays.fill(it, 0xFF000000.toInt())
                            gradedCanvas = it
                        }
                        applyStandaloneMatteToCanvasInPlace(dst, matte)
                    }

                    if (ungradedCanvas != null) {
                        val clipRaw = if (bypassColorAndFusion) {
                            clipGraded
                        } else {
                            evaluateTimelineClipPixels(
                                context = context,
                                project = project,
                                timeline = timeline,
                                mediaById = mediaById,
                                clip = activeClip,
                                timelineFrame = frameIndex,
                                w = w,
                                h = h,
                                tlResW = tlResW,
                                tlResH = tlResH,
                                bypassColorAndFusion = true,
                                highlightMatteNodeId = null,
                                customLuts = emptyMap(),
                                precision = precision,
                                proxyHandlingMode = proxyHandlingMode,
                                useOptimizedMedia = useOptimizedMedia,
                                depth = depth,
                                safeFps = safeFps,
                                suppressDynamicZoom = suppressDzHere
                            ).also {
                                if (standaloneFadeAlpha < 0.999f) {
                                    multiplyPixelAlphaInPlace(it, standaloneFadeAlpha)
                                }
                            }
                        }
                        val matteRaw = buildTravelMattePlane(clipRaw, totalPixels, compMode, opacity)
                        if (upperTrackUsesForegroundAtFrame(trackLoopIdx)) {
                            pendingTravelMatteRaw = matteRaw
                        } else {
                            pendingTravelMatteRaw = null
                            applyStandaloneMatteToCanvasInPlace(ungradedCanvas, matteRaw)
                        }
                    }
                    continue
                }

                val fgTravelMatte = if (compMode == CompositeMode.FOREGROUND) pendingTravelMatte else null
                if (compMode != CompositeMode.FOREGROUND) {
                    pendingTravelMatte = null
                }

                val isFullOpaqueVideoLayer = gradedCanvas == null &&
                    compMode == CompositeMode.NORMAL &&
                    fgTravelMatte == null &&
                    opacity >= 0.999f &&
                    standaloneFadeAlpha >= 0.999f &&
                    activeClip.generatorType == null &&
                    activeClip.ografTemplateId == null &&
                    mediaForClip?.type != MediaItemType.OGRAF &&
                    mediaForClip?.type != MediaItemType.LOTTIE &&
                    !(mediaForClip == null && activeClip.properties.textContent.isNotBlank()) &&
                    !activeClip.properties.transformEnabled &&
                    !activeClip.properties.croppingEnabled &&
                    !activeClip.properties.dynamicZoomEnabled

                if (isFullOpaqueVideoLayer) {
                    val adopted = if (ungradedCanvas != null && bypassColorAndFusion) {
                        clipGraded.copyOf()
                    } else {
                        clipGraded
                    }
                    compositeOverOpaqueBlackInPlace(adopted)
                    gradedCanvas = adopted
                } else {
                    val fgForComp = if (fgTravelMatte != null) {
                        val copyIfShared = if (ungradedCanvas != null && bypassColorAndFusion) clipGraded.copyOf() else clipGraded
                        multiplyPixelAlphaByMatteInPlace(copyIfShared, fgTravelMatte)
                        copyIfShared
                    } else {
                        clipGraded
                    }
                    val dst = gradedCanvas ?: IntArray(totalPixels).also {
                        java.util.Arrays.fill(it, 0xFF000000.toInt())
                        gradedCanvas = it
                    }
                    compositeLayerInPlace(dst, fgForComp, compMode, opacity)
                }

                if (ungradedCanvas != null) {
                    val clipRaw = if (bypassColorAndFusion) {
                        clipGraded.copyOf()
                    } else {
                        evaluateTimelineClipPixels(
                            context = context,
                            project = project,
                            timeline = timeline,
                            mediaById = mediaById,
                            clip = activeClip,
                            timelineFrame = frameIndex,
                            w = w,
                            h = h,
                            tlResW = tlResW,
                            tlResH = tlResH,
                            bypassColorAndFusion = true,
                            highlightMatteNodeId = null,
                            customLuts = emptyMap(),
                            precision = precision,
                            proxyHandlingMode = proxyHandlingMode,
                            useOptimizedMedia = useOptimizedMedia,
                            depth = depth,
                            safeFps = safeFps,
                            suppressDynamicZoom = suppressDzHere
                        ).also {
                            if (standaloneFadeAlpha < 0.999f) {
                                multiplyPixelAlphaInPlace(it, standaloneFadeAlpha)
                            }
                        }
                    }
                    if (compMode == CompositeMode.FOREGROUND && pendingTravelMatteRaw != null) {
                        multiplyPixelAlphaByMatteInPlace(clipRaw, pendingTravelMatteRaw!!)
                    } else if (compMode != CompositeMode.FOREGROUND) {
                        pendingTravelMatteRaw = null
                    }
                    compositeLayerInPlace(ungradedCanvas, clipRaw, compMode, opacity)
                }
            }
        }

        val resolvedCanvas = gradedCanvas ?: IntArray(totalPixels).also {
            java.util.Arrays.fill(it, 0xFF000000.toInt())
        }

        // Post-Clip / Timeline Color Node Graph + RCM Output Transform + Output Sizing/Blanking
        val isColorManaged = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB
        val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings)
        val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings)
        val outSpace = if (depth == 0 && !bypassColorAndFusion && isColorManaged) {
            val deliverSpaceTag = if (forDeliverExport) project.deliverSettings.outputColorSpaceTag.trim() else ""
            if (deliverSpaceTag.isNotEmpty() && !deliverSpaceTag.equals("Same as Project", ignoreCase = true)) {
                ColorScienceEngine.parseColorSpaceString(deliverSpaceTag)
            } else {
                ColorScienceEngine.resolveProjectOutputColorSpace(project.settings)
            }
        } else tlSpace
        val outGamma = if (depth == 0 && !bypassColorAndFusion && isColorManaged) {
            val deliverGammaTag = if (forDeliverExport) project.deliverSettings.outputGammaTag.trim() else ""
            if (deliverGammaTag.isNotEmpty() && !deliverGammaTag.equals("Same as Project", ignoreCase = true)) {
                ColorScienceEngine.parseGammaString(deliverGammaTag)
            } else {
                ColorScienceEngine.resolveProjectOutputGamma(project.settings)
            }
        } else tlGamma
        val needOuterRcmOdt = depth == 0 && !bypassColorAndFusion && isColorManaged &&
            (tlSpace != outSpace || tlGamma != outGamma)
        val (odtMaxInNits, odtMaxOutNits) = if (needOuterRcmOdt) {
            ColorScienceEngine.resolveRcmOdtNits(project.settings, tlGamma, outGamma)
        } else {
            1000f to 100f
        }

        val tlHighlightNodeId = if (hlActive && highlightStackLevel == ColorNodeStackLevel.TIMELINE) {
            highlightMatteNodeId
        } else null
        val shortCircuitPostClipForHighlight = hlActive &&
            highlightStackLevel != ColorNodeStackLevel.TIMELINE &&
            didEvaluateClipHighlight

        var finalGraded = if (!bypassColorAndFusion && !shortCircuitPostClipForHighlight &&
            (tlHighlightNodeId != null || isColorGraphModified(timeline.timelineNodeGraph))
        ) {
            ColorGradingEngine.evaluateNodeGraphWithHighlightOdt(
                sourcePixels = resolvedCanvas,
                width = w,
                height = h,
                graph = timeline.timelineNodeGraph,
                customLuts = customLuts,
                highlightMatteNodeId = tlHighlightNodeId,
                highlightMode = highlightMode,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                sharedNodes = project.sharedNodes,
                lut3dInterpolation = project.settings.lut3dInterpolation,
                localClipFrame = frameIndex,
                highlightOdtOutSpace = if (tlHighlightNodeId != null && needOuterRcmOdt && highlightMode == HighlightViewMode.COLOR) outSpace else null,
                highlightOdtOutGamma = if (tlHighlightNodeId != null && needOuterRcmOdt && highlightMode == HighlightViewMode.COLOR) outGamma else null,
                highlightOdtMaxInNits = odtMaxInNits,
                highlightOdtMaxOutNits = odtMaxOutNits
            )
        } else {
            resolvedCanvas
        }

        // RCM / ACES Timeline -> Output Transform (ODT) only at outer-most render depth
        // (skipped when Highlight is active since COLOR Highlight applies ODT pre-blend and BW_MATTE/DIFFERENCE stay exact)
        if (needOuterRcmOdt && !shortCircuitPostClipForHighlight && tlHighlightNodeId == null) {
            finalGraded = ColorGradingEngine.transformPixelBufferColorSpace(
                pixels = finalGraded,
                width = w,
                height = h,
                inSpace = tlSpace,
                inGamma = tlGamma,
                outSpace = outSpace,
                outGamma = outGamma,
                toneMapping = ToneMappingMethod.DAVINCI,
                maxInputNits = odtMaxInNits,
                maxOutputNits = odtMaxOutNits,
                gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
            )
        }

        // Timeline Output Sizing & Output Blanking
        if (!timeline.outputSizing.isIdentity() || timeline.outputBlankingRatio > 0.1f) {
            finalGraded = ColorGradingEngine.applyColorSizingSpec(
                pixels = finalGraded,
                width = w,
                height = h,
                spec = timeline.outputSizing,
                outputBlankingRatio = timeline.outputBlankingRatio
            )
        }

        // Split-Screen Wipe (Left = Graded, Right = Ungraded)
        if (depth == 0 && splitScreenWipe && ungradedCanvas != null) {
            val splitX = (w * splitScreenPosition.coerceIn(0f, 1f)).roundToInt().coerceIn(0, w)
            val wiped = finalGraded.copyOf()
            for (y in 0 until h) {
                val row = y * w
                for (x in splitX until w) {
                    wiped[row + x] = ungradedCanvas[row + x]
                }
            }
            finalGraded = wiped
        }

        // Single shared mutable Bitmap pass across Subtitle, Marker Annotation, and Data Burn-In overlays
        // (eliminates up to 6x 33.2MB `createBitmap(...).copy(ARGB_8888, true)` allocations per 4K frame!)
        val hasAnyBurnField = project.settings.dataBurnInTimecode ||
            project.settings.dataBurnInClipName ||
            project.deliverSettings.dataBurnInTimecode ||
            project.deliverSettings.dataBurnInClipName ||
            project.settings.dataBurnInConfig.hasAnyEnabled
        val shouldBurnData = depth == 0 && burnInData && hasAnyBurnField
        val shouldBurnAnnotations = depth == 0 && !bypassColorAndFusion && !forDeliverExport

        if (burnInSubtitles || shouldBurnAnnotations || shouldBurnData) {
            burnInCombinedFrameOverlaysInPlace(
                canvasPixels = finalGraded,
                w = w,
                h = h,
                project = project,
                timeline = timeline,
                frameIndex = frameIndex,
                safeFps = safeFps,
                burnInSubtitles = burnInSubtitles,
                burnInAnnotations = shouldBurnAnnotations,
                burnInDataOverlay = shouldBurnData,
                burnInDataFlag = burnInData
            )
        }

        return TimelineRenderResult(
            gradedPixels = finalGraded,
            ungradedPixels = if (captureUngraded) ungradedCanvas else null
        )
    }


    /**
     * Convenience wrapper around [renderTimelineFrame] returning only the final composited `ARGB_8888` [IntArray].
     *
     * 日本語: [renderTimelineFrame] を呼び出し、最終合成済みの `ARGB_8888` ピクセル配列 ([IntArray]) のみを返す簡易ラッパーです。
     */
    fun renderTimelinePixels(
        context: Context?,
        project: ResolveProject,
        timeline: TimelineModel?,
        frameIndex: Long,
        width: Int,
        height: Int,
        bypassColorAndFusion: Boolean = false,
        splitScreenWipe: Boolean = false,
        splitScreenPosition: Float = 0.5f,
        highlightMatteNodeId: String? = null,
        highlightMode: HighlightViewMode = HighlightViewMode.COLOR,
        customLuts: Map<String, CubeLut3D> = emptyMap(),
        precision: DecodePrecision = DecodePrecision.FAST_SCRUB,
        burnInSubtitles: Boolean = false,
        burnInData: Boolean = false,
        proxyHandlingMode: ProxyHandlingMode? = null,
        useOptimizedMedia: Boolean? = null,
        forDeliverExport: Boolean = false,
        suppressDynamicZoomForOverlay: Boolean = false,
        highlightStackLevel: ColorNodeStackLevel = ColorNodeStackLevel.CLIP,
        highlightTargetClipId: String? = null
    ): IntArray {
        return renderTimelineFrame(
            context = context,
            project = project,
            timeline = timeline,
            frameIndex = frameIndex,
            width = width,
            height = height,
            bypassColorAndFusion = bypassColorAndFusion,
            splitScreenWipe = splitScreenWipe,
            splitScreenPosition = splitScreenPosition,
            highlightMatteNodeId = highlightMatteNodeId,
            highlightMode = highlightMode,
            customLuts = customLuts,
            precision = precision,
            burnInSubtitles = burnInSubtitles,
            burnInData = burnInData,
            captureUngraded = false,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia,
            forDeliverExport = forDeliverExport,
            suppressDynamicZoomForOverlay = suppressDynamicZoomForOverlay,
            highlightStackLevel = highlightStackLevel,
            highlightTargetClipId = highlightTargetClipId
        ).gradedPixels
    }

    /**
     * Renders `timeline` restricted strictly to video tracks below [belowTrackIndex] (`trackIndex < belowTrackIndex`),
     * e.g. for feeding underlying tracks (`V1..Vk-1`) into an Adjustment Clip or composite preview on `Vk`.
     *
     * 日本語: 調整クリップやVFX下層参照のために、[belowTrackIndex] より下位 (`trackIndex < belowTrackIndex`) のビデオトラックのみを合成したピクセル配列を返します。
     */
    fun renderUnderlyingTracksPixels(
        context: Context?,
        project: ResolveProject,
        timeline: TimelineModel?,
        belowTrackIndex: Int,
        frameIndex: Long,
        width: Int,
        height: Int,
        precision: DecodePrecision = DecodePrecision.FAST_SCRUB,
        customLuts: Map<String, CubeLut3D> = emptyMap(),
        proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum,
        useOptimizedMedia: Boolean = true
    ): IntArray {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        if (timeline == null || belowTrackIndex <= 1) {
            return IntArray(w * h).also { java.util.Arrays.fill(it, 0xFF000000.toInt()) }
        }
        RealMediaDecoder.registerMediaPoolItems(project.mediaPool)
        val restrictedTimeline = timeline.copy(
            tracks = timeline.tracks.filter { it.type != TrackType.VIDEO || it.index < belowTrackIndex },
            clips = timeline.clips.filter { it.trackType != TrackType.VIDEO || it.trackIndex < belowTrackIndex },
            timelineNodeGraph = ColorNodeGraph.defaultSingleNode(),
            outputSizing = ColorSizingSpec(),
            outputBlankingRatio = 0f
        )
        return renderTimelineFrameInternal(
            context = context,
            project = project,
            timeline = restrictedTimeline,
            frameIndex = frameIndex,
            width = w,
            height = h,
            bypassColorAndFusion = false,
            splitScreenWipe = false,
            splitScreenPosition = 0.5f,
            highlightMatteNodeId = null,
            highlightMode = HighlightViewMode.COLOR,
            customLuts = customLuts,
            precision = precision,
            burnInSubtitles = false,
            burnInData = false,
            captureUngraded = false,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia,
            depth = 1
        ).gradedPixels
    }


    // --- Delegated to TimelineClipSourceAndColorDecode.kt (互換フォワーダ) ---
    fun decodeSingleClipPreColorPixels(context: Context?, project: ResolveProject, clip: TimelineClip?, mediaItem: MediaPoolItem?, timelineFrame: Long, width: Int, height: Int, precision: DecodePrecision = DecodePrecision.FAST_SCRUB, customLuts: Map<String, CubeLut3D> = emptyMap(), timeline: TimelineModel? = project.activeTimeline, bypassPhotoGrade: Boolean = false, proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum, useOptimizedMedia: Boolean = true): IntArray = decodeSingleClipPreColorPixelsImpl(context = context, project = project, clip = clip, mediaItem = mediaItem, timelineFrame = timelineFrame, width = width, height = height, precision = precision, customLuts = customLuts, timeline = timeline, bypassPhotoGrade = bypassPhotoGrade, proxyHandlingMode = proxyHandlingMode, useOptimizedMedia = useOptimizedMedia)
    fun decodeSingleClipPreColorPixels(context: Context?, project: ResolveProject, clip: TimelineClip?, timelineFrame: Long, width: Int, height: Int, precision: DecodePrecision = DecodePrecision.FAST_SCRUB, customLuts: Map<String, CubeLut3D> = emptyMap(), bypassPhotoGrade: Boolean = false, proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum, useOptimizedMedia: Boolean = true): IntArray = decodeSingleClipPreColorPixelsImpl(context = context, project = project, clip = clip, timelineFrame = timelineFrame, width = width, height = height, precision = precision, customLuts = customLuts, bypassPhotoGrade = bypassPhotoGrade, proxyHandlingMode = proxyHandlingMode, useOptimizedMedia = useOptimizedMedia)
    fun decodeSingleClipPreColorPixels(context: Context?, project: ResolveProject, timeline: TimelineModel?, clip: TimelineClip?, timelineFrame: Long, width: Int, height: Int, precision: DecodePrecision = DecodePrecision.FAST_SCRUB, customLuts: Map<String, CubeLut3D> = emptyMap(), bypassPhotoGrade: Boolean = false, proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum, useOptimizedMedia: Boolean = true): IntArray = decodeSingleClipPreColorPixelsImpl(context = context, project = project, timeline = timeline, clip = clip, timelineFrame = timelineFrame, width = width, height = height, precision = precision, customLuts = customLuts, bypassPhotoGrade = bypassPhotoGrade, proxyHandlingMode = proxyHandlingMode, useOptimizedMedia = useOptimizedMedia)
    fun decodeColorPageClipSourcePixels(context: Context?, project: ResolveProject, timeline: TimelineModel?, clip: TimelineClip, mediaItem: MediaPoolItem?, timelineFrame: Long, width: Int, height: Int, customLuts: Map<String, CubeLut3D> = emptyMap()): Pair<IntArray, Boolean> = decodeColorPageClipSourcePixelsImpl(context = context, project = project, timeline = timeline, clip = clip, mediaItem = mediaItem, timelineFrame = timelineFrame, width = width, height = height, customLuts = customLuts)
    fun buildFusionFrameFetcher(context: Context?, project: ResolveProject, timeline: TimelineModel?, hostClip: TimelineClip?, mediaItem: MediaPoolItem?, timelineFrame: Long, precision: DecodePrecision = DecodePrecision.FAST_SCRUB, customLuts: Map<String, CubeLut3D> = emptyMap(), proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum, useOptimizedMedia: Boolean = true): (FusionNode, Long, Int, Int) -> IntArray? = buildFusionFrameFetcherImpl(context = context, project = project, timeline = timeline, hostClip = hostClip, mediaItem = mediaItem, timelineFrame = timelineFrame, precision = precision, customLuts = customLuts, proxyHandlingMode = proxyHandlingMode, useOptimizedMedia = useOptimizedMedia)
    fun renderSingleClipSourcePixels(context: Context?, project: ResolveProject, clip: TimelineClip?, mediaItem: MediaPoolItem?, localFrame: Long, width: Int, height: Int, precision: DecodePrecision = DecodePrecision.FAST_SCRUB, proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum, useOptimizedMedia: Boolean = true): IntArray = renderSingleClipSourcePixelsImpl(context = context, project = project, clip = clip, mediaItem = mediaItem, localFrame = localFrame, width = width, height = height, precision = precision, proxyHandlingMode = proxyHandlingMode, useOptimizedMedia = useOptimizedMedia)
    fun evaluateClipKeyframedValue(clip: TimelineClip, propKey: String, baseValue: Float, timelineFrame: Long): Float = evaluateClipKeyframedValueImpl(clip = clip, propKey = propKey, baseValue = baseValue, timelineFrame = timelineFrame)
    fun isFusionPassthrough(composition: FusionComposition, localFrame: Long = 0L): Boolean = isFusionPassthroughImpl(composition = composition, localFrame = localFrame)
    fun isColorGraphModified(graph: ColorNodeGraph): Boolean = isColorGraphModifiedImpl(graph = graph)

    // --- Delegated to TimelineClipEvalAndSpatialTransform.kt (互換フォワーダ) ---
    fun resolveMulticamAngleTarget(mcMedia: MediaPoolItem, desiredAngleIndex: Int, multicamLocalFrame: Double, mediaPoolMap: Map<String, MediaPoolItem>, timelinesMap: Map<String, TimelineModel>): ResolvedMulticamAngleTarget? = resolveMulticamAngleTargetImpl(mcMedia = mcMedia, desiredAngleIndex = desiredAngleIndex, multicamLocalFrame = multicamLocalFrame, mediaPoolMap = mediaPoolMap, timelinesMap = timelinesMap)
    internal fun applySpatialClipProperties(src: IntArray, w: Int, h: Int, clip: TimelineClip, timelineFrame: Long, tlResW: Int, tlResH: Int, suppressDynamicZoom: Boolean = false, highQualitySizing: Boolean = false): IntArray = applySpatialClipPropertiesImpl(src = src, w = w, h = h, clip = clip, timelineFrame = timelineFrame, tlResW = tlResW, tlResH = tlResH, suppressDynamicZoom = suppressDynamicZoom, highQualitySizing = highQualitySizing)
    internal fun findActiveClipIndex(trackClips: List<TimelineClip>, frameIndex: Long): Int {
        for (i in trackClips.indices.reversed()) {
            val c = trackClips[i]
            if (frameIndex in c.recordStartFrame until c.recordEndFrame) {
                return i
            }
        }
        return -1
    }
}
