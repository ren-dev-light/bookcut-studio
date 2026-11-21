/**
 * Per-clip pixel evaluation pipeline (`decodeClipBasePixelsInternal`, `evaluateTimelineClipPixels`),
 * Adjustment Clip & Multicam angle resolution, piecewise variable-speed source frame integration,
 * 2D/3D spatial transform & feathered cropping (`applySpatialClipProperties`), and Input 3D LUT sampling.
 *
 * Spatial Transform & Retime Mathematics:
 * - Variable Speed Integration (`integrateSpeedOffset` / `computeClipSourceFrameExact`): Integrates piecewise
 *   constant and smooth-ramp `SpeedPoint` curves in exact floating-point source frames, honoring reverse
 *   playback (`reverseSpeed`), freeze holds (`speedPercent == 0f`), and media handle clamping.
 * - Spatial Homography & Crop (`applySpatialClipProperties`): Evaluates Dynamic Zoom easing, Anchor Point
 *   pivot `(halfW + anchorPxX, halfH + anchorPxY)`, 3D Pitch/Yaw perspective division
 *   `denom = max(0.15, 1 - yawFactor * nx + pitchFactor * ny)`, radial lens distortion `1 + k * r^2`,
 *   horizontal/vertical flips (`flipH`, `flipV`), and pre-flip clip-space vs screen-space (`retainImagePosition`)
 *   smoothstep-feathered cropping.
 *
 * 日本語概要 (クリップ評価パイプライン・可変速度積分・2D/3D空間変換・クロップ):
 * - ジェネレータ/タイトル/OGraf/Lottie/マルチカム/ネスト/実写映像のベースデコードから、VFX合成・OpenFX・4階層カラー・
 *   空間変換までの単一クリップ評価パイプラインを実装します。
 * - 可変スピードカーブの厳密な浮動小数点フレーム積分により、逆再生・フリーズフレーム・スムーズ加減速での正確なソースフレーム位置を算出します。
 * - 空間変換 (`applySpatialClipProperties`) では、ダイナミックズーム、アンカーポイント基準回転・拡大縮小、
 *   3Dピッチ/ヨー透視投影 (`denom = 1 - yaw*nx + pitch*ny`)、レンズ歪み補正 (`1 + k*r^2`)、上下左右反転、
 *   および反転前クリップ空間 / 画面固定空間 (`retainImagePosition`) 切り替え対応のソフトエッジ・クロップを処理します。
 */
package io.github.bookcut.studio.engine.render

import android.content.Context
import io.github.bookcut.studio.core.model.ColorScienceMode
import io.github.bookcut.studio.core.model.DynamicZoomEase
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ProxyHandlingMode
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor.MAX_NESTED_TIMELINE_DEPTH
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

// =========================================================================
// SINGLE CLIP & ADJUSTMENT CLIP EVALUATION PIPELINES / 単一クリップ＆調整クリップ評価パイプライン
// =========================================================================

internal fun TimelineFrameCompositor.evaluateAdjustmentClipPixels(
    underneathPixels: IntArray,
    context: Context? = null,
    project: ResolveProject,
    timeline: TimelineModel? = project.activeTimeline,
    clip: TimelineClip,
    mediaItem: MediaPoolItem?,
    timelineFrame: Long,
    w: Int,
    h: Int,
    tlResW: Int,
    tlResH: Int,
    bypassColorAndFusion: Boolean,
    highlightMatteNodeId: String?,
    highlightMode: HighlightViewMode,
    customLuts: Map<String, CubeLut3D>,
    precision: DecodePrecision = DecodePrecision.FAST_SCRUB,
    proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum,
    useOptimizedMedia: Boolean = true,
    safeFps: Double = 24.0,
    transitionProgress: Float? = null,
    suppressDynamicZoom: Boolean = false,
    highlightStackLevel: ColorNodeStackLevel = ColorNodeStackLevel.CLIP,
    applyHighlightRcmOdt: Boolean = false,
    highQualitySizing: Boolean = false
): IntArray {
    val clipLocalFrame = (timelineFrame - clip.recordStartFrame).coerceAtLeast(0L)
    var pixels = underneathPixels

    if (!bypassColorAndFusion) {
        if (!isFusionPassthrough(clip.fusionComposition, clipLocalFrame)) {
            val frameFetcher = buildFusionFrameFetcher(
                context = context,
                project = project,
                timeline = timeline,
                hostClip = clip,
                mediaItem = mediaItem,
                timelineFrame = timelineFrame,
                precision = precision,
                customLuts = customLuts,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia
            )
            pixels = FusionFlowEngine.evaluateComposition(
                mediaInPixels = pixels,
                width = w,
                height = h,
                composition = clip.fusionComposition,
                targetNodeId = resolveTimelineFusionTargetNodeId(clip.fusionComposition),
                frameIndex = clipLocalFrame,
                totalDurationFrames = clip.durationFrames.coerceAtLeast(1L),
                transitionProgress = transitionProgress,
                frameFetcher = frameFetcher
            )
        }
        val isColorManaged = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB
        val hasClipColorPipeline = highlightMatteNodeId != null ||
            !clip.inputSizing.isIdentity() ||
            clip.colorGroupId != null ||
            clip.useRemoteGrades ||
            clip.colorKeyframes.isNotEmpty() ||
            clip.extraGradeVersions.isNotEmpty() ||
            isColorGraphModified(clip.colorNodeGraph)
        if (hasClipColorPipeline) {
            pixels = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                sourcePixels = pixels,
                width = w,
                height = h,
                project = project,
                clip = clip,
                mediaItem = mediaItem,
                customLuts = customLuts,
                highlightMatteNodeId = highlightMatteNodeId,
                highlightMode = highlightMode,
                applyRcmOutputTransform = applyHighlightRcmOdt && isColorManaged,
                localClipFrame = clipLocalFrame,
                highlightStackLevel = highlightStackLevel,
                alreadyInTimelineWorkingSpace = true
            )
        }
        if (clip.effects.any { it.enabled } && highlightMatteNodeId == null) {
            pixels = applyOpenFxStack(pixels, w, h, clip, timelineFrame, clipLocalFrame, safeFps)
        }
    }

    return applySpatialClipProperties(
        src = pixels,
        w = w,
        h = h,
        clip = clip,
        timelineFrame = timelineFrame,
        tlResW = tlResW,
        tlResH = tlResH,
        suppressDynamicZoom = suppressDynamicZoom,
        highQualitySizing = highQualitySizing
    )
}

/**
 * Resolves the active camera angle media item, exact nested source frame, and optional nested angle Color
 * node graph for a `MULTICAM_CLIP` segment at [multicamLocalOffsetFrames].
 *
 * 日本語: マルチカムクリップの指定オフセット位置 ([multicamLocalOffsetFrames]) における有効アングルメディア、
 * 正確なソースフレーム位置、およびアングル個別カラーノードグラフを解決します。
 */
internal fun TimelineFrameCompositor.resolveMulticamAngleTargetImpl(
    mcMedia: MediaPoolItem,
    desiredAngleIndex: Int,
    multicamLocalFrame: Double,
    mediaPoolMap: Map<String, MediaPoolItem>,
    timelinesMap: Map<String, TimelineModel>
): ResolvedMulticamAngleTarget? {
    val safeAngleIdx = desiredAngleIndex.coerceAtLeast(0)
    val probeFrameLong = floor(multicamLocalFrame).toLong().coerceAtLeast(0L)
    val fracFrame = multicamLocalFrame - probeFrameLong.toDouble()

    val linkedTl = mcMedia.linkedTimelineId?.let { timelinesMap[it] }
    if (linkedTl != null) {
        val targetTrackIndex = safeAngleIdx + 1
        val angleTrackClips = linkedTl.clips
            .filter {
                it.trackType == TrackType.VIDEO &&
                    it.enabled &&
                    it.trackIndex == targetTrackIndex &&
                    it.mediaPoolItemId != null &&
                    it.mediaPoolItemId != mcMedia.id
            }
            .sortedBy { it.recordStartFrame }
        val nestedClip = angleTrackClips.firstOrNull {
            probeFrameLong >= it.recordStartFrame && probeFrameLong < it.recordEndFrame
        } ?: angleTrackClips.lastOrNull { probeFrameLong >= it.recordStartFrame }
            ?: angleTrackClips.firstOrNull()
        if (nestedClip != null) {
            val angleMedia = nestedClip.mediaPoolItemId?.let { mediaPoolMap[it] }
            if (angleMedia != null) {
                val baseExact = computeClipSourceFrameExact(nestedClip, angleMedia, probeFrameLong)
                val speedScale = sanitizeSpeedScale(nestedClip.properties.speedPercent)
                val dir = if (nestedClip.properties.reverseSpeed) -1.0 else 1.0
                val maxValid = (resolveMaxSourceFrames(nestedClip, angleMedia) - 1L).coerceAtLeast(0L).toDouble()
                val angleExact = (baseExact + fracFrame * speedScale * dir).coerceIn(0.0, maxValid)
                return ResolvedMulticamAngleTarget(
                    angleMedia = angleMedia,
                    angleSourceFrameExact = angleExact,
                    nestedAngleColorGraph = nestedClip.colorNodeGraph,
                    nestedAngleClip = nestedClip
                )
            }
        }
    }

    if (mcMedia.multicamAngles.isEmpty()) return null
    val matchingAngles = mcMedia.multicamAngles.filter { it.angleIndex == safeAngleIdx }
    val activeAngle = matchingAngles.firstOrNull { ang ->
        val m = mediaPoolMap[ang.mediaItemId]
        val availDur = ((m?.durationFrames ?: 0L) - ang.syncOffsetFrames).coerceAtLeast(1L)
        val startOff = ang.timelineStartOffsetFrames.toDouble()
        val endOff = startOff + availDur.toDouble()
        multicamLocalFrame >= startOff && multicamLocalFrame < endOff
    } ?: matchingAngles.lastOrNull { multicamLocalFrame >= it.timelineStartOffsetFrames.toDouble() }
        ?: matchingAngles.firstOrNull()
        ?: mcMedia.multicamAngles.getOrNull(safeAngleIdx)
        ?: mcMedia.multicamAngles.firstOrNull()
        ?: return null

    val angleMedia = mediaPoolMap[activeAngle.mediaItemId] ?: return null
    val maxFrame = ((angleMedia.durationFrames.takeIf { it > 0L } ?: 1L) - 1L).coerceAtLeast(0L).toDouble()
    val angleExact = (multicamLocalFrame - activeAngle.timelineStartOffsetFrames.toDouble() + activeAngle.syncOffsetFrames.toDouble())
        .coerceIn(0.0, maxFrame)
    return ResolvedMulticamAngleTarget(
        angleMedia = angleMedia,
        angleSourceFrameExact = angleExact,
        nestedAngleColorGraph = null,
        nestedAngleClip = null
    )
}

internal fun TimelineFrameCompositor.decodeClipBasePixelsInternal(
    context: Context?,
    project: ResolveProject,
    mediaById: Map<String, MediaPoolItem>,
    clip: TimelineClip,
    mediaItem: MediaPoolItem?,
    timelineFrame: Long,
    w: Int,
    h: Int,
    bypassColorAndFusion: Boolean,
    customLuts: Map<String, CubeLut3D>,
    precision: DecodePrecision,
    proxyHandlingMode: ProxyHandlingMode,
    useOptimizedMedia: Boolean,
    depth: Int,
    safeFps: Double
): IntArray {
    if (clip.trackType == TrackType.VIDEO &&
        !clip.mediaPoolItemId.isNullOrBlank() &&
        mediaItem == null &&
        !isAdjustmentClip(clip, null) &&
        clip.generatorType.isNullOrBlank() &&
        clip.ografTemplateId.isNullOrBlank() &&
        clip.properties.textContent.isBlank()
    ) {
        return IntArray(w * h) { 0xFF000000.toInt() }
    }
    val exactSourceFrame = computeClipSourceFrameExact(clip, mediaItem, timelineFrame)
    val localFrame = exactSourceFrame.roundToLong().coerceAtLeast(0L)
    val clipLocalFrame = (timelineFrame - clip.recordStartFrame).coerceAtLeast(0L)
    val effScaling = clip.properties.inputScalingOverride ?: project.settings.inputMismatchBehavior
    val preferProxy = proxyHandlingMode == ProxyHandlingMode.PREFER_PROXIES
    val effRetime = if (!clip.properties.retimeProcess.equals("Project Settings", ignoreCase = true)) {
        clip.properties.retimeProcess
    } else {
        project.settings.retimeProcess
    }

    fun decodeMediaWithOptionalFrameBlend(targetMedia: MediaPoolItem?, exactFrame: Double): IntArray {
        val maxSrc = resolveMaxSourceFrames(clip, targetMedia)
        val baseF0 = floor(exactFrame).toLong().coerceIn(0L, (maxSrc - 1L).coerceAtLeast(0L))
        val frac = (exactFrame - floor(exactFrame)).toFloat()
        val shouldBlend = !effRetime.equals("Nearest", ignoreCase = true) &&
            (abs(clip.properties.speedPercent - 100f) > 0.25f || clip.speedPoints.isNotEmpty()) &&
            frac in 0.02f..0.98f

        val px0 = RealMediaDecoder.decodeFramePixels(
            context = context,
            item = targetMedia,
            frameIndex = baseF0,
            width = w,
            height = h,
            scalingPreset = effScaling,
            precision = precision,
            preferProxy = preferProxy,
            mediaPool = project.mediaPool,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia,
            streamOwnerKey = clip.id
        )
        if (!shouldBlend) return px0

        val f1 = (baseF0 + 1L).coerceIn(0L, (maxSrc - 1L).coerceAtLeast(0L))
        if (f1 == baseF0) return px0

        val px1 = RealMediaDecoder.decodeFramePixels(
            context = context,
            item = targetMedia,
            frameIndex = f1,
            width = w,
            height = h,
            scalingPreset = effScaling,
            precision = precision,
            preferProxy = preferProxy,
            mediaPool = project.mediaPool,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia,
            streamOwnerKey = clip.id
        )
        val out = IntArray(w * h)
        val limit = min(out.size, min(px0.size, px1.size))
        for (i in 0 until limit) {
            out[i] = lerpArgb(px0[i], px1[i], frac)
        }
        return out
    }

    val isOgrafClip = clip.ografTemplateId != null ||
        clip.generatorType?.startsWith("OGraf:") == true ||
        mediaItem?.type == MediaItemType.OGRAF
    val isLottieClip = clip.generatorType == "Lottie" ||
        mediaItem?.type == MediaItemType.LOTTIE
    val isEmptyFusionCompGenerator = isNodeCompositionGenerator(clip.generatorType)
    val isFusionBackedTextPlus = clip.generatorType.equals("Text+", ignoreCase = true) &&
        clip.fusionComposition.nodes.any { it.type == FusionNodeType.TEXT_PLUS }
    val primaryMultiLayerMediaIn = if (!bypassColorAndFusion && mediaItem?.linkedTimelineId != null) {
        clip.fusionComposition.nodes.firstOrNull {
            it.id.equals("mediain1", ignoreCase = true) && it.layerTrackIndex != null
        } ?: clip.fusionComposition.nodes.firstOrNull {
            it.type == FusionNodeType.MEDIA_IN && it.layerTrackIndex != null
        }
    } else {
        null
    }

    return when {
        isEmptyFusionCompGenerator || isFusionBackedTextPlus -> {
            IntArray(w * h)
        }
        primaryMultiLayerMediaIn != null && depth < MAX_NESTED_TIMELINE_DEPTH -> {
            val nestedTl = project.timelines.firstOrNull { it.id == mediaItem?.linkedTimelineId }
            if (nestedTl != null) {
                renderSingleTrackOfNestedTimelinePixels(
                    context = context,
                    project = project,
                    nestedTl = nestedTl,
                    trackIndex = primaryMultiLayerMediaIn.layerTrackIndex ?: 1,
                    frameIndex = localFrame,
                    width = w,
                    height = h,
                    customLuts = customLuts,
                    precision = precision,
                    proxyHandlingMode = proxyHandlingMode,
                    useOptimizedMedia = useOptimizedMedia,
                    depth = depth + 1
                )
            } else {
                IntArray(w * h)
            }
        }
        isOgrafClip -> {
            val installedPkgs = resolveInstalledTemplatePackages()
            val lookupId = clip.ografTemplateId ?: clip.generatorType?.removePrefix("OGraf:") ?: mediaItem?.id
            val manifest = OgrafAndLottieEngine.findTemplateManifest(lookupId, installedPkgs, mediaItem)
            if (manifest != null) {
                val clipDur = clip.durationFrames.coerceAtLeast(1L)
                OgrafAndLottieEngine.renderOgrafFrame(
                    manifest = manifest,
                    values = clip.ografValues.ifEmpty { manifest.defaultValuesMap() },
                    scheduledActions = clip.ografScheduledActions.ifEmpty { manifest.buildInitialSchedule(clipDur, safeFps) },
                    localFrame = clipLocalFrame,
                    clipDurationFrames = clipDur,
                    fps = safeFps,
                    width = w,
                    height = h,
                    looping = clip.isLoopingGraphic
                )
            } else {
                decodeMediaWithOptionalFrameBlend(mediaItem, exactSourceFrame)
            }
        }
        isLottieClip -> {
            val payload = mediaItem?.lottieJsonPayload?.takeIf { it.isNotBlank() }
            if (payload != null) {
                OgrafAndLottieEngine.renderLottieFrame(
                    lottieJson = payload,
                    localFrame = clipLocalFrame,
                    fps = safeFps,
                    width = w,
                    height = h,
                    looping = clip.isLoopingGraphic || clip.ografTemplateId == null
                )
            } else {
                decodeMediaWithOptionalFrameBlend(mediaItem, exactSourceFrame)
            }
        }
        clip.generatorType != null -> generateGeneratorOrTitlePixels(clip, w, h, localFrame)
        mediaItem == null && clip.properties.textContent.isNotBlank() -> generateGeneratorOrTitlePixels(clip, w, h, localFrame)
        mediaItem != null && (mediaItem.type == MediaItemType.COMPOUND_CLIP || mediaItem.type == MediaItemType.TIMELINE) &&
            mediaItem.linkedTimelineId != null && depth < MAX_NESTED_TIMELINE_DEPTH -> {
            val nestedTl = project.timelines.firstOrNull { it.id == mediaItem.linkedTimelineId }
            renderTimelineFrameInternal(
                context = context,
                project = project,
                timeline = nestedTl,
                frameIndex = localFrame,
                width = w,
                height = h,
                bypassColorAndFusion = bypassColorAndFusion,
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
                depth = depth + 1
            ).gradedPixels
        }
        mediaItem != null && mediaItem.type == MediaItemType.MULTICAM_CLIP &&
            (mediaItem.multicamAngles.isNotEmpty() || mediaItem.linkedTimelineId != null) -> {
            val timelinesById = project.timelines.associateBy { it.id }
            val resolvedTarget = resolveMulticamAngleTarget(
                mcMedia = mediaItem,
                desiredAngleIndex = clip.activeMulticamVideoAngle,
                multicamLocalFrame = exactSourceFrame,
                mediaPoolMap = mediaById,
                timelinesMap = timelinesById
            )
            val angleMedia = resolvedTarget?.angleMedia
            val angleExact = resolvedTarget?.angleSourceFrameExact ?: exactSourceFrame.coerceAtLeast(0.0)
            decodeMediaWithOptionalFrameBlend(angleMedia, angleExact)
        }
        mediaItem != null && (mediaItem.type == MediaItemType.STILL_IMAGE || mediaItem.type == MediaItemType.RAW_PHOTO) -> {
            if (!bypassColorAndFusion && mediaItem.photoVersions.isNotEmpty()) {
                val activeVer = mediaItem.photoVersions.getOrElse(mediaItem.activePhotoVersionIndex) {
                    mediaItem.photoVersions.first()
                }
                val maxDim = max(w, h)
                val natDecoded = RealMediaDecoder.decodeStillNativeAspectPixels(
                    context = context,
                    item = mediaItem,
                    maxDim = maxDim,
                    mediaPool = project.mediaPool,
                    proxyHandlingMode = proxyHandlingMode,
                    useOptimizedMedia = useOptimizedMedia
                )
                if (natDecoded != null) {
                    val (natPixels, natW, natH) = natDecoded
                    val gradedNat = ColorGradingEngine.evaluatePhotoVersion(
                        sourcePixels = natPixels,
                        width = natW,
                        height = natH,
                        isRaw = mediaItem.isRawStill,
                        version = activeVer,
                        customLuts = customLuts,
                        sharedNodes = project.sharedNodes
                    )
                    val parOnlyItem = mediaItem.copy(
                        orientationDegrees = 0,
                        flipHorizontal = false,
                        flipVertical = false,
                        dataLevels = "Full",
                        alphaMode = "Straight"
                    )
                    RealMediaDecoder.transformAndScaleSourcePixels(
                        srcPixels = gradedNat,
                        srcW = natW,
                        srcH = natH,
                        dstW = w,
                        dstH = h,
                        preset = effScaling,
                        item = parOnlyItem
                    )
                } else {
                    val fallbackStill = RealMediaDecoder.decodeFramePixels(
                        context = context,
                        item = mediaItem,
                        frameIndex = 0L,
                        width = w,
                        height = h,
                        scalingPreset = effScaling,
                        precision = precision,
                        preferProxy = preferProxy,
                        mediaPool = project.mediaPool,
                        proxyHandlingMode = proxyHandlingMode,
                        useOptimizedMedia = useOptimizedMedia,
                        streamOwnerKey = clip.id
                    )
                    ColorGradingEngine.evaluatePhotoVersion(
                        sourcePixels = fallbackStill,
                        width = w,
                        height = h,
                        isRaw = mediaItem.isRawStill,
                        version = activeVer,
                        customLuts = customLuts,
                        sharedNodes = project.sharedNodes
                    )
                }
            } else {
                RealMediaDecoder.decodeFramePixels(
                    context = context,
                    item = mediaItem,
                    frameIndex = 0L,
                    width = w,
                    height = h,
                    scalingPreset = effScaling,
                    precision = precision,
                    preferProxy = preferProxy,
                    mediaPool = project.mediaPool,
                    proxyHandlingMode = proxyHandlingMode,
                    useOptimizedMedia = useOptimizedMedia,
                    streamOwnerKey = clip.id
                )
            }
        }
        mediaItem != null -> decodeMediaWithOptionalFrameBlend(mediaItem, exactSourceFrame)
        else -> decodeMediaWithOptionalFrameBlend(null, exactSourceFrame)
    }
}

internal fun TimelineFrameCompositor.evaluateTimelineClipPixels(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel? = project.activeTimeline,
    mediaById: Map<String, MediaPoolItem>,
    clip: TimelineClip,
    timelineFrame: Long,
    w: Int,
    h: Int,
    tlResW: Int,
    tlResH: Int,
    bypassColorAndFusion: Boolean,
    highlightMatteNodeId: String?,
    highlightMode: HighlightViewMode = HighlightViewMode.COLOR,
    customLuts: Map<String, CubeLut3D>,
    precision: DecodePrecision,
    proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum,
    useOptimizedMedia: Boolean = true,
    depth: Int = 0,
    safeFps: Double = 24.0,
    transitionProgress: Float? = null,
    suppressDynamicZoom: Boolean = false,
    highlightStackLevel: ColorNodeStackLevel = ColorNodeStackLevel.CLIP,
    applyHighlightRcmOdt: Boolean = false,
    highQualitySizing: Boolean = false
): IntArray {
    val mediaItem = clip.mediaPoolItemId?.let { mediaById[it] }
    val clipLocalFrame = (timelineFrame - clip.recordStartFrame).coerceAtLeast(0L)
    var pixels: IntArray = decodeClipBasePixelsInternal(
        context = context,
        project = project,
        mediaById = mediaById,
        clip = clip,
        mediaItem = mediaItem,
        timelineFrame = timelineFrame,
        w = w,
        h = h,
        bypassColorAndFusion = bypassColorAndFusion,
        customLuts = customLuts,
        precision = precision,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        depth = depth,
        safeFps = safeFps
    )

    if (!bypassColorAndFusion) {
        if (!isFusionPassthrough(clip.fusionComposition, clipLocalFrame)) {
            val frameFetcher = buildFusionFrameFetcher(
                context = context,
                project = project,
                timeline = timeline,
                hostClip = clip,
                mediaItem = mediaItem,
                timelineFrame = timelineFrame,
                precision = precision,
                customLuts = customLuts,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia
            )
            pixels = FusionFlowEngine.evaluateComposition(
                mediaInPixels = pixels,
                width = w,
                height = h,
                composition = clip.fusionComposition,
                targetNodeId = resolveTimelineFusionTargetNodeId(clip.fusionComposition),
                frameIndex = clipLocalFrame,
                totalDurationFrames = clip.durationFrames.coerceAtLeast(1L),
                transitionProgress = transitionProgress,
                frameFetcher = frameFetcher
            )
        }
        val timelinesById = project.timelines.associateBy { it.id }
        val exactSourceFrame = computeClipSourceFrameExact(clip, mediaItem, timelineFrame)
        val multicamTarget = if (mediaItem != null && mediaItem.type == MediaItemType.MULTICAM_CLIP &&
            (mediaItem.multicamAngles.isNotEmpty() || mediaItem.linkedTimelineId != null)
        ) {
            resolveMulticamAngleTarget(
                mcMedia = mediaItem,
                desiredAngleIndex = clip.activeMulticamVideoAngle,
                multicamLocalFrame = exactSourceFrame,
                mediaPoolMap = mediaById,
                timelinesMap = timelinesById
            )
        } else {
            null
        }

        val colorSourceMedia: MediaPoolItem? = when {
            multicamTarget?.angleMedia != null && mediaItem?.remoteColorNodeGraph == null -> multicamTarget.angleMedia
            multicamTarget?.angleMedia != null && mediaItem?.remoteColorNodeGraph != null ->
                multicamTarget.angleMedia.copy(remoteColorNodeGraph = mediaItem.remoteColorNodeGraph)
            else -> mediaItem
        }

        val useTrilinear = project.settings.lut3dInterpolation.equals("Trilinear", ignoreCase = true)
        val angleInputLut = if (multicamTarget != null) {
            resolveInputLut(multicamTarget.angleMedia?.inputLutName, customLuts)
        } else null
        if (angleInputLut != null) {
            applyInputLut3DInPlace(pixels = pixels, lut = angleInputLut, useTrilinear = useTrilinear)
        }
        val outerMediaInputLut = resolveInputLut(mediaItem?.inputLutName, customLuts)
        if (outerMediaInputLut != null && outerMediaInputLut !== angleInputLut) {
            applyInputLut3DInPlace(pixels = pixels, lut = outerMediaInputLut, useTrilinear = useTrilinear)
        }

        val nestedAngleClip = multicamTarget?.nestedAngleClip
        val isColorManaged = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB
        var rcmIdtAlreadyApplied = false
        if (nestedAngleClip != null) {
            val nestedTimeline = mediaItem?.linkedTimelineId?.let { timelinesById[it] } ?: timeline
            val nestedLocalFrame = (exactSourceFrame.roundToLong() - nestedAngleClip.recordStartFrame).coerceAtLeast(0L)
            val nestedTimelineFrame = nestedAngleClip.recordStartFrame + nestedLocalFrame
            if (!isFusionPassthrough(nestedAngleClip.fusionComposition, nestedLocalFrame)) {
                val nestedFetcher = buildFusionFrameFetcher(
                    context = context,
                    project = project,
                    timeline = nestedTimeline,
                    hostClip = nestedAngleClip,
                    mediaItem = multicamTarget.angleMedia,
                    timelineFrame = nestedTimelineFrame,
                    precision = precision,
                    customLuts = customLuts,
                    proxyHandlingMode = proxyHandlingMode,
                    useOptimizedMedia = useOptimizedMedia
                )
                pixels = FusionFlowEngine.evaluateComposition(
                    mediaInPixels = pixels,
                    width = w,
                    height = h,
                    composition = nestedAngleClip.fusionComposition,
                    targetNodeId = resolveTimelineFusionTargetNodeId(nestedAngleClip.fusionComposition),
                    frameIndex = nestedLocalFrame,
                    totalDurationFrames = nestedAngleClip.durationFrames.coerceAtLeast(1L),
                    frameFetcher = nestedFetcher
                )
            }
            val hasNestedAngleColorGrade = !nestedAngleClip.inputSizing.isIdentity() ||
                nestedAngleClip.colorGroupId != null ||
                nestedAngleClip.useRemoteGrades ||
                nestedAngleClip.colorKeyframes.isNotEmpty() ||
                nestedAngleClip.extraGradeVersions.isNotEmpty() ||
                isColorGraphModified(nestedAngleClip.colorNodeGraph)
            if (hasNestedAngleColorGrade) {
                pixels = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                    sourcePixels = pixels,
                    width = w,
                    height = h,
                    project = project,
                    clip = nestedAngleClip,
                    mediaItem = multicamTarget.angleMedia ?: colorSourceMedia,
                    customLuts = customLuts,
                    highlightMatteNodeId = null,
                    highlightMode = highlightMode,
                    applyRcmOutputTransform = false,
                    localClipFrame = nestedLocalFrame
                )
                rcmIdtAlreadyApplied = isColorManaged &&
                    !nestedAngleClip.bypassColorManagement &&
                    !(multicamTarget.angleMedia?.bypassColorManagement ?: false)
            }
            if (nestedAngleClip.effects.any { it.enabled }) {
                pixels = applyOpenFxStack(pixels, w, h, nestedAngleClip, nestedTimelineFrame, nestedLocalFrame, safeFps)
            }
            if (nestedAngleClip.properties.transformEnabled ||
                nestedAngleClip.properties.croppingEnabled ||
                nestedAngleClip.properties.dynamicZoomEnabled
            ) {
                pixels = applySpatialClipProperties(
                    src = pixels,
                    w = w,
                    h = h,
                    clip = nestedAngleClip,
                    timelineFrame = nestedTimelineFrame,
                    tlResW = tlResW,
                    tlResH = tlResH,
                    suppressDynamicZoom = false
                )
            }
        }

        val isNestedTimelineClip = mediaItem != null &&
            (mediaItem.type == MediaItemType.COMPOUND_CLIP || mediaItem.type == MediaItemType.TIMELINE) &&
            mediaItem.linkedTimelineId != null
        val alreadyInWorkingSpace = rcmIdtAlreadyApplied || (isNestedTimelineClip && isColorManaged)

        val hasOuterClipColorPipeline = highlightMatteNodeId != null ||
            !clip.inputSizing.isIdentity() ||
            (isColorManaged && !alreadyInWorkingSpace) ||
            clip.colorGroupId != null ||
            clip.useRemoteGrades ||
            clip.colorKeyframes.isNotEmpty() ||
            clip.extraGradeVersions.isNotEmpty() ||
            isColorGraphModified(clip.colorNodeGraph)
        if (hasOuterClipColorPipeline) {
            pixels = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                sourcePixels = pixels,
                width = w,
                height = h,
                project = project,
                clip = clip,
                mediaItem = colorSourceMedia,
                customLuts = customLuts,
                highlightMatteNodeId = highlightMatteNodeId,
                highlightMode = highlightMode,
                applyRcmOutputTransform = applyHighlightRcmOdt && isColorManaged,
                localClipFrame = clipLocalFrame,
                highlightStackLevel = highlightStackLevel,
                alreadyInTimelineWorkingSpace = alreadyInWorkingSpace
            )
        }
        if (clip.effects.any { it.enabled } && highlightMatteNodeId == null) {
            pixels = applyOpenFxStack(pixels, w, h, clip, timelineFrame, clipLocalFrame, safeFps)
        }
    }

    return applySpatialClipProperties(
        src = pixels,
        w = w,
        h = h,
        clip = clip,
        timelineFrame = timelineFrame,
        tlResW = tlResW,
        tlResH = tlResH,
        suppressDynamicZoom = suppressDynamicZoom,
        highQualitySizing = highQualitySizing
    )
}

internal fun TimelineFrameCompositor.resolveMaxSourceFrames(clip: TimelineClip, mediaItem: MediaPoolItem?): Long {
    if (mediaItem != null && mediaItem.type == MediaItemType.SUBCLIP &&
        mediaItem.subclipOutFrame != null && mediaItem.subclipOutFrame > mediaItem.subclipInFrame
    ) {
        return (mediaItem.subclipOutFrame - mediaItem.subclipInFrame).coerceAtLeast(1L)
    }
    return (
        mediaItem?.durationFrames?.takeIf { it > 0L }
            ?: clip.sourceMaxFrames.takeIf { it > 0L }
            ?: (clip.sourceStartFrame + clip.durationFrames * 2L).coerceAtLeast(1L)
        ).coerceAtLeast(1L)
}

internal fun TimelineFrameCompositor.sanitizeSpeedScale(rawSpeedPercent: Float): Double {
    val mag = abs(rawSpeedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(0f, 10000f).toDouble()
    return if (mag < 0.05) 0.0 else mag / 100.0
}

internal fun TimelineFrameCompositor.integrateSpeedOffset(clip: TimelineClip, localOffsetFrames: Double): Double {
    val target = localOffsetFrames.coerceAtLeast(0.0)
    if (target <= 0.0) return 0.0
    val baseSpeed = sanitizeSpeedScale(clip.properties.speedPercent)
    if (clip.speedPoints.isEmpty()) return target * baseSpeed

    val sorted = clip.speedPoints.sortedBy { it.timelineOffsetFrames }
    var accumSrc = 0.0
    var prevTl = 0.0
    var curSpeed = baseSpeed
    for (pt in sorted) {
        val segEnd = pt.timelineOffsetFrames.toDouble().coerceAtLeast(prevTl)
        val nextSpeed = sanitizeSpeedScale(pt.speedPercent)
        val segLen = segEnd - prevTl
        if (target <= segEnd) {
            val dt = target - prevTl
            accumSrc += if (pt.smoothRamp && segLen > 1e-6) {
                val u = (dt / segLen).coerceIn(0.0, 1.0)
                // Integral of smoothstep S(t) = 3t^2 - 2t^3 over [0, u] is u^3 - 0.5*u^4 (matches TimelineClip.integrateSpeedOffsetFrames)
                val smoothInt = (u * u * u) - 0.5 * (u * u * u * u)
                segLen * (curSpeed * u + (nextSpeed - curSpeed) * smoothInt)
            } else {
                dt * curSpeed
            }
            return accumSrc
        } else {
            accumSrc += if (pt.smoothRamp && segLen > 1e-6) {
                segLen * 0.5 * (curSpeed + nextSpeed)
            } else {
                segLen * curSpeed
            }
            prevTl = segEnd
            curSpeed = nextSpeed
        }
    }
    if (target > prevTl) {
        accumSrc += (target - prevTl) * curSpeed
    }
    return accumSrc
}

/**
 * Exact fractional source frame evaluator honoring `sourceStartFrame` in-points on reverse speed,
 * `(durationFrames - 1L)` span, signed pre-in / post-out transition handles, and variable `speedPoints` ramps.
 *
 * 日本語: 逆再生時の開始点・`(durationFrames - 1)` スパン・符号付き速度および区分的スピードランプ積分を考慮し、正確な浮動小数点ソースフレーム位置を算出します。
 */
internal fun TimelineFrameCompositor.computeClipSourceFrameExact(
    clip: TimelineClip,
    mediaItem: MediaPoolItem?,
    timelineFrame: Long
): Double {
    val speedScale = sanitizeSpeedScale(clip.properties.speedPercent)
    val offsetInClip = timelineFrame - clip.recordStartFrame
    val maxSrcFrames = resolveMaxSourceFrames(clip, mediaItem)
    val maxIdx = (maxSrcFrames - 1L).coerceAtLeast(0L).toDouble()

    if (clip.speedPoints.isNotEmpty()) {
        val accum = if (offsetInClip >= 0L) {
            integrateSpeedOffset(clip, offsetInClip.toDouble())
        } else {
            offsetInClip.toDouble() * speedScale
        }
        return if (clip.properties.reverseSpeed) {
            val totalSpan = integrateSpeedOffset(clip, (clip.durationFrames - 1L).coerceAtLeast(0L).toDouble())
            (clip.sourceStartFrame.toDouble() + (totalSpan - accum)).coerceIn(0.0, maxIdx)
        } else {
            (clip.sourceStartFrame.toDouble() + accum).coerceIn(0.0, maxIdx)
        }
    }

    return if (clip.properties.reverseSpeed) {
        val revOffset = ((clip.durationFrames - 1L).coerceAtLeast(0L) - offsetInClip).toDouble() * speedScale
        (clip.sourceStartFrame.toDouble() + revOffset).coerceIn(0.0, maxIdx)
    } else {
        val fwdOffset = offsetInClip.toDouble() * speedScale
        (clip.sourceStartFrame.toDouble() + fwdOffset).coerceIn(0.0, maxIdx)
    }
}

// =========================================================================
// SPATIAL TRANSFORM, ANCHOR PIVOT, 3D PITCH/YAW, LENS DISTORTION & CROP / 2D・3D空間変換・アンカー・レンズ歪み・クロップ
// =========================================================================

/**
 * Applies resolution-independent 2D/3D spatial transforms, lens distortion, flips, and feathered cropping:
 * 1. Dynamic Zoom box interpolation (`LINEAR`, `EASE_IN`, `EASE_OUT`, `EASE_IN_AND_OUT`) across transition handles.
 * 2. Anchor Point pivot `(pivX = halfW + anchorPxX, pivY = halfH + anchorPxY)`, Position offset, and Rotation.
 * 3. 3D Pitch / Yaw perspective projection: `denom = max(0.15f, 1f - yawFactor * nxP + pitchFactor * nyP)`.
 * 4. Radial Lens Distortion: `distScale = 1f + lensK * r^2`.
 * 5. Horizontal/Vertical Flips (`flipH`, `flipV`) + smoothstep-feathered Crop (`retainImagePosition` screen-space
 *    vs pre-flip clip-space `rx`/`ry`), using bilinear filtering when [highQualitySizing] is enabled.
 *
 * 日本語: 解像度非依存の 2D/3D 空間変換・レンズ歪み補正・反転・ソフトエッジクロップを適用します:
 * 1. トランジションのりしろを含むダイナミックズーム補間 (`LINEAR`, `EASE_IN`, `EASE_OUT`, `EASE_IN_AND_OUT`)。
 * 2. アンカーポイント (`pivX`, `pivY`) を基準とした回転・ズーム・位置オフセット変換。
 * 3. 3D ピッチ/ヨー透視投影 (`denom = max(0.15f, 1f - yawFactor * nxP + pitchFactor * nyP)`)。
 * 4. 放射状レンズ歪み補正 (`1f + lensK * r^2`)。
 * 5. 左右/上下反転 (`flipH`, `flipV`) および `retainImagePosition` に応じた画面空間/反転前クリップ空間のフェザークロップ。
 */
internal fun TimelineFrameCompositor.applySpatialClipPropertiesImpl(
    src: IntArray,
    w: Int,
    h: Int,
    clip: TimelineClip,
    timelineFrame: Long,
    tlResW: Int,
    tlResH: Int,
    suppressDynamicZoom: Boolean,
    highQualitySizing: Boolean
): IntArray {
    val p = clip.properties

    var dzBoxL = 0f
    var dzBoxT = 0f
    var dzBoxW = 1f
    var dzBoxH = 1f
    val dzActive = p.dynamicZoomEnabled && !suppressDynamicZoom
    if (dzActive) {
        val preH = clip.startTransition?.let { tr ->
            val d = tr.durationFrames.coerceAtLeast(2L)
            val al = tr.alignment.trim().lowercase(Locale.US)
            when {
                al == "left" || al.startsWith("start") -> 0L
                al == "right" || al.startsWith("end") -> d
                else -> d / 2L
            }
        } ?: 0L
        val postH = clip.endTransition?.let { tr ->
            val d = tr.durationFrames.coerceAtLeast(2L)
            val al = tr.alignment.trim().lowercase(Locale.US)
            when {
                al == "left" || al.startsWith("start") -> d
                al == "right" || al.startsWith("end") -> 0L
                else -> d - d / 2L
            }
        } ?: 0L
        val effStart = (clip.recordStartFrame - preH).coerceAtLeast(0L)
        val effEnd = clip.recordEndFrame + postH
        val denom = (effEnd - effStart - 1L).coerceAtLeast(1L)
        val tRaw = ((timelineFrame - effStart).toFloat() / denom.toFloat()).coerceIn(0f, 1f)
        val eased = when (p.dynamicZoomEase) {
            DynamicZoomEase.LINEAR -> tRaw
            DynamicZoomEase.EASE_IN -> tRaw * tRaw
            DynamicZoomEase.EASE_OUT -> 1f - (1f - tRaw) * (1f - tRaw)
            DynamicZoomEase.EASE_IN_AND_OUT -> tRaw * tRaw * (3f - 2f * tRaw)
        }
        val curL = p.dynamicZoomStartLeft + (p.dynamicZoomEndLeft - p.dynamicZoomStartLeft) * eased
        val curT = p.dynamicZoomStartTop + (p.dynamicZoomEndTop - p.dynamicZoomStartTop) * eased
        val curR = p.dynamicZoomStartRight + (p.dynamicZoomEndRight - p.dynamicZoomStartRight) * eased
        val curB = p.dynamicZoomStartBottom + (p.dynamicZoomEndBottom - p.dynamicZoomStartBottom) * eased
        dzBoxL = min(curL, curR)
        dzBoxT = min(curT, curB)
        dzBoxW = abs(curR - curL).coerceIn(0.05f, 2f)
        dzBoxH = abs(curB - curT).coerceIn(0.05f, 2f)
    }

    val rawZoomX = evaluateClipKeyframedValue(clip, "zoomX", p.zoomX, timelineFrame)
    val rawZoomY = if (p.zoomGang && clip.keyframes["zoomY"] == null && clip.keyframes["zoomX"] != null) {
        rawZoomX
    } else {
        evaluateClipKeyframedValue(clip, "zoomY", p.zoomY, timelineFrame)
    }
    val rawPosX = evaluateClipKeyframedValue(clip, "positionX", p.positionX, timelineFrame)
    val rawPosY = evaluateClipKeyframedValue(clip, "positionY", p.positionY, timelineFrame)
    val rawRot = evaluateClipKeyframedValue(clip, "rotationAngle", p.rotationAngle, timelineFrame)
    val rawAnchorX = evaluateClipKeyframedValue(clip, "anchorX", p.anchorX, timelineFrame)
    val rawAnchorY = evaluateClipKeyframedValue(clip, "anchorY", p.anchorY, timelineFrame)
    val rawPitch = evaluateClipKeyframedValue(clip, "pitch", p.pitch, timelineFrame)
    val rawYaw = evaluateClipKeyframedValue(clip, "yaw", p.yaw, timelineFrame)

    val rawCropL = evaluateClipKeyframedValue(clip, "cropLeft", p.cropLeft, timelineFrame).coerceAtLeast(0f)
    val rawCropR = evaluateClipKeyframedValue(clip, "cropRight", p.cropRight, timelineFrame).coerceAtLeast(0f)
    val rawCropT = evaluateClipKeyframedValue(clip, "cropTop", p.cropTop, timelineFrame).coerceAtLeast(0f)
    val rawCropB = evaluateClipKeyframedValue(clip, "cropBottom", p.cropBottom, timelineFrame).coerceAtLeast(0f)
    val rawCropSoftness = evaluateClipKeyframedValue(clip, "cropSoftness", p.cropSoftness, timelineFrame)

    val stabScale = if (p.stabilizationEnabled) 1.04f else 1f
    val zx = (if (p.transformEnabled) rawZoomX else 1f) * stabScale
    val zy = (if (p.transformEnabled) rawZoomY else 1f) * stabScale
    val posX = if (p.transformEnabled) (rawPosX / tlResW.toFloat()) * w.toFloat() else 0f
    val posY = if (p.transformEnabled) -(rawPosY / tlResH.toFloat()) * h.toFloat() else 0f
    val anchorPxX = if (p.transformEnabled) (rawAnchorX / tlResW.toFloat()) * w.toFloat() else 0f
    val anchorPxY = if (p.transformEnabled) -(rawAnchorY / tlResH.toFloat()) * h.toFloat() else 0f
    val rotRad = if (p.transformEnabled) Math.toRadians(rawRot.toDouble()).toFloat() else 0f
    val pitchFactor = if (p.transformEnabled) (rawPitch * 0.45f).coerceIn(-0.85f, 0.85f) else 0f
    val yawFactor = if (p.transformEnabled) (rawYaw * 0.45f).coerceIn(-0.85f, 0.85f) else 0f
    val lensK = (-p.lensDistortion * 0.35f).coerceIn(-0.75f, 0.75f)
    val flipH = p.transformEnabled && p.flipH
    val flipV = p.transformEnabled && p.flipV

    val cropActive = p.croppingEnabled && (
        rawCropL > 0f || rawCropR > 0f || rawCropT > 0f || rawCropB > 0f || rawCropSoftness < -0.1f
        )
    val isIdentityTransform = !dzActive &&
        abs(zx - 1f) < 0.001f &&
        abs(zy - 1f) < 0.001f &&
        abs(posX) < 0.25f &&
        abs(posY) < 0.25f &&
        abs(anchorPxX) < 0.25f &&
        abs(anchorPxY) < 0.25f &&
        abs(rotRad) < 0.001f &&
        abs(pitchFactor) < 0.001f &&
        abs(yawFactor) < 0.001f &&
        abs(lensK) < 0.001f &&
        !flipH && !flipV

    if (isIdentityTransform && !cropActive) return src

    val out = IntArray(w * h)
    val halfW = (w * 0.5f).coerceAtLeast(1f)
    val halfH = (h * 0.5f).coerceAtLeast(1f)
    val pivX = halfW + anchorPxX
    val pivY = halfH + anchorPxY
    val cosA = cos(-rotRad)
    val sinA = sin(-rotRad)
    val invZx = 1f / zx.coerceAtLeast(0.02f)
    val invZy = 1f / zy.coerceAtLeast(0.02f)

    val cropL = if (cropActive) (rawCropL / tlResW.toFloat()) * w.toFloat() else 0f
    val cropR = if (cropActive) w.toFloat() - (rawCropR / tlResW.toFloat()) * w.toFloat() else w.toFloat()
    val cropT = if (cropActive) (rawCropT / tlResH.toFloat()) * h.toFloat() else 0f
    val cropB = if (cropActive) h.toFloat() - (rawCropB / tlResH.toFloat()) * h.toFloat() else h.toFloat()
    val softPx = if (cropActive && abs(rawCropSoftness) > 0.1f) {
        (abs(rawCropSoftness) / 100f * min(w, h) * 0.22f).coerceAtLeast(1f)
    } else {
        0f
    }
    val inwardSoftness = rawCropSoftness < -0.1f
    val outL = if (!cropActive || softPx <= 0.5f || inwardSoftness) cropL else max(0f, cropL - softPx)
    val outR = if (!cropActive || softPx <= 0.5f || inwardSoftness) cropR else min(w.toFloat(), cropR + softPx)
    val outT = if (!cropActive || softPx <= 0.5f || inwardSoftness) cropT else max(0f, cropT - softPx)
    val outB = if (!cropActive || softPx <= 0.5f || inwardSoftness) cropB else min(h.toFloat(), cropB + softPx)

    val hasPersp = abs(pitchFactor) > 0.001f || abs(yawFactor) > 0.001f
    val hasLens = abs(lensK) > 0.001f

    for (y in 0 until h) {
        val baseY = if (dzActive) ((dzBoxT + (y.toFloat() / h.toFloat()) * dzBoxH) * h.toFloat()) else y.toFloat()
        val rawDy = baseY - halfH - posY
        val row = y * w
        for (x in 0 until w) {
            val baseX = if (dzActive) ((dzBoxL + (x.toFloat() / w.toFloat()) * dzBoxW) * w.toFloat()) else x.toFloat()
            var dx = baseX - halfW - posX
            var dy = rawDy

            if (hasPersp) {
                val nxP = dx / halfW
                val nyP = dy / halfH
                val denom = (1f - yawFactor * nxP + pitchFactor * nyP).coerceAtLeast(0.15f)
                dx /= denom
                dy /= denom
            }

            var rx = (dx * cosA - dy * sinA) * invZx + pivX
            var ry = (dx * sinA + dy * cosA) * invZy + pivY

            if (hasLens) {
                val lnx = (rx - halfW) / halfW
                val lny = (ry - halfH) / halfH
                val r2 = lnx * lnx + lny * lny
                val distScale = 1f + lensK * r2
                rx = halfW + lnx * distScale * halfW
                ry = halfH + lny * distScale * halfH
            }

            val sxF = if (flipH) (w - 1f - rx) else rx
            val syF = if (flipV) (h - 1f - ry) else ry

            // Screen-space crop when retainImagePosition == true, pre-flip clip-space crop otherwise
            val checkX = if (p.retainImagePosition) x.toFloat() else rx
            val checkY = if (p.retainImagePosition) y.toFloat() else ry

            if (checkX < outL || checkX >= outR || checkY < outT || checkY >= outB ||
                sxF < 0f || sxF >= w.toFloat() || syF < 0f || syF >= h.toFloat()
            ) {
                out[row + x] = 0x00000000
            } else {
                var sampled = if (highQualitySizing) {
                    val x0 = floor(sxF).toInt().coerceIn(0, w - 1)
                    val y0 = floor(syF).toInt().coerceIn(0, h - 1)
                    val x1 = (x0 + 1).coerceIn(0, w - 1)
                    val y1 = (y0 + 1).coerceIn(0, h - 1)
                    val wx = (sxF - x0.toFloat()).coerceIn(0f, 1f)
                    val wy = (syF - y0.toFloat()).coerceIn(0f, 1f)
                    val top = lerpArgb(src[y0 * w + x0], src[y0 * w + x1], wx)
                    val bot = lerpArgb(src[y1 * w + x0], src[y1 * w + x1], wx)
                    lerpArgb(top, bot, wy)
                } else {
                    val sx = sxF.toInt().coerceIn(0, w - 1)
                    val sy = syF.toInt().coerceIn(0, h - 1)
                    src[sy * w + sx]
                }
                if (softPx > 0.5f) {
                    var feather = 1f
                    if (inwardSoftness) {
                        feather = min(feather, ((checkX - cropL) / softPx).coerceIn(0f, 1f))
                        feather = min(feather, ((cropR - checkX) / softPx).coerceIn(0f, 1f))
                        feather = min(feather, ((checkY - cropT) / softPx).coerceIn(0f, 1f))
                        feather = min(feather, ((cropB - checkY) / softPx).coerceIn(0f, 1f))
                    } else {
                        if (rawCropL > 0f && cropL > outL + 0.5f) {
                            feather = min(feather, ((checkX - outL) / (cropL - outL)).coerceIn(0f, 1f))
                        }
                        if (rawCropR > 0f && outR > cropR + 0.5f) {
                            feather = min(feather, ((outR - checkX) / (outR - cropR)).coerceIn(0f, 1f))
                        }
                        if (rawCropT > 0f && cropT > outT + 0.5f) {
                            feather = min(feather, ((checkY - outT) / (cropT - outT)).coerceIn(0f, 1f))
                        }
                        if (rawCropB > 0f && outB > cropB + 0.5f) {
                            feather = min(feather, ((outB - checkY) / (outB - cropB)).coerceIn(0f, 1f))
                        }
                    }
                    if (feather < 0.999f) {
                        val smoothF = feather * feather * (3f - 2f * feather)
                        val a = (((sampled ushr 24) and 0xFF) * smoothF).roundToInt().coerceIn(0, 255)
                        sampled = (a shl 24) or (sampled and 0x00FFFFFF)
                    }
                }
                out[row + x] = sampled
            }
        }
    }
    return out
}

internal fun TimelineFrameCompositor.applyInputLut3DInPlace(
    pixels: IntArray,
    lut: CubeLut3D,
    useTrilinear: Boolean
) {
    val inv255 = 1f / 255f
    val tmp = FloatArray(3)
    for (i in pixels.indices) {
        val px = pixels[i]
        val a = (px ushr 24) and 0xFF
        if (a == 0) continue
        val r = ((px ushr 16) and 0xFF) * inv255
        val g = ((px ushr 8) and 0xFF) * inv255
        val b = (px and 0xFF) * inv255
        val outR: Int
        val outG: Int
        val outB: Int
        if (useTrilinear) {
            val tri = lut.sampleTrilinear(r, g, b)
            outR = (tri[0].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            outG = (tri[1].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            outB = (tri[2].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        } else {
            lut.sampleTetrahedralInto(r, g, b, tmp)
            outR = (tmp[0].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            outG = (tmp[1].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            outB = (tmp[2].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        }
        pixels[i] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
    }
}
