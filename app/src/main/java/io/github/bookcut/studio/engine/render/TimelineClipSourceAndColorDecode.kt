/**
 * Pre-Color / pre-VFX clip source pixel decoders, Input 3D LUT resolution, Color Page source frame
 * extraction, multi-input VFX node frame fetcher, nested timeline single-track renderer,
 * clip keyframe curve evaluator, and Unity/passthrough fast-path detectors.
 *
 * Color & Source Invariants:
 * - Source Viewer strictly renders raw/de-bayered media without evaluating timeline VFX compositions or
 *   clip Color node graphs (`renderSingleClipSourcePixels`).
 * - Color Page source decode (`decodeColorPageClipSourcePixels`) matches Edit/Cut spatial sizing and VFX
 *   upstream output 1:1 while tracking whether pixels are already transformed into timeline working space.
 * - Keyframe interpolation supports `Linear`, `Smooth` (Hermite ease), `StepIn`, and `StepOut` segments.
 *
 * 日本語概要 (クリップソースデコード・入力LUT解決・VFXフレーム取得・キーフレーム補間):
 * - カラーグレーディングおよびVFX合成前のベースピクセル取得、入力3D LUT解決、カラーページ用ソースデコード、
 *   VFXノードグラフ用のマルチ入力/時間シフト対応フレームフェッチャ、およびネストタイムライン単一トラック描画を担当します。
 * - ソースビューアではタイムラインVFXやカラーノードを適用せず純粋なソース映像を描画し、カラーページではEdit/Cutページと
 *   1:1で一致するVFX後・グレーディング前のピクセルと色空間フラグを供給します。
 * - クリップキーフレーム補間 (`Linear`, `Smooth`, `StepIn`, `StepOut`) およびパススルー高速判定も提供します。
 */
package io.github.bookcut.studio.engine.render

import android.content.Context
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.ColorScienceMode
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ProxyHandlingMode
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor.MAX_NESTED_TIMELINE_DEPTH
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Decodes pre-Fusion, pre-Color pixels for a single timeline clip (`Generator`, `Title`, `OGraf`,
 * `Lottie`, `Compound`/`Timeline`, `Multicam`, `Still+PhotoGrade`, or retime-curved `Video`/`Subclip`).
 * If [clip] is an Adjustment Clip and [timeline] is provided, renders the underlying tracks below `clip.trackIndex`.
 *
 * 日本語: 単一タイムラインクリップのVFX・カラー適用前ベースピクセル (ジェネレータ/タイトル/OGraf/Lottie/複合/マルチカム/実写) をデコードします。
 */
internal fun TimelineFrameCompositor.decodeSingleClipPreColorPixelsImpl(
    context: Context?,
    project: ResolveProject,
    clip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    timelineFrame: Long,
    width: Int,
    height: Int,
    precision: DecodePrecision,
    customLuts: Map<String, CubeLut3D>,
    timeline: TimelineModel?,
    bypassPhotoGrade: Boolean,
    proxyHandlingMode: ProxyHandlingMode,
    useOptimizedMedia: Boolean
): IntArray {
    RealMediaDecoder.registerMediaPoolItems(project.mediaPool)
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val mediaById = project.mediaPool.associateBy { it.id }
    val resolvedMedia = mediaItem ?: clip?.mediaPoolItemId?.let { mediaById[it] }
    val rawFps = if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate
    val safeFps = (rawFps.takeIf { it.isFinite() && it > 0.0 }
        ?: resolvedMedia?.fps?.takeIf { it.isFinite() && it > 0.0 }
        ?: 24.0)

    if (clip == null) {
        if (resolvedMedia == null) {
            return IntArray(w * h).also { java.util.Arrays.fill(it, 0xFF000000.toInt()) }
        }
        return renderSingleClipSourcePixels(
            context = context,
            project = project,
            clip = null,
            mediaItem = resolvedMedia,
            localFrame = timelineFrame.coerceAtLeast(0L),
            width = w,
            height = h,
            precision = precision,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia
        )
    }

    if (isAdjustmentClip(clip, resolvedMedia)) {
        return renderUnderlyingTracksPixels(
            context = context,
            project = project,
            timeline = timeline,
            belowTrackIndex = clip.trackIndex,
            frameIndex = timelineFrame,
            width = w,
            height = h,
            precision = precision,
            customLuts = customLuts,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia
        )
    }

    return decodeClipBasePixelsInternal(
        context = context,
        project = project,
        mediaById = mediaById,
        clip = clip,
        mediaItem = resolvedMedia,
        timelineFrame = timelineFrame,
        w = w,
        h = h,
        bypassColorAndFusion = bypassPhotoGrade,
        customLuts = customLuts,
        precision = precision,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        depth = 0,
        safeFps = safeFps
    )
}

internal fun TimelineFrameCompositor.decodeSingleClipPreColorPixelsImpl(
    context: Context?,
    project: ResolveProject,
    clip: TimelineClip?,
    timelineFrame: Long,
    width: Int,
    height: Int,
    precision: DecodePrecision,
    customLuts: Map<String, CubeLut3D>,
    bypassPhotoGrade: Boolean,
    proxyHandlingMode: ProxyHandlingMode,
    useOptimizedMedia: Boolean
): IntArray = decodeSingleClipPreColorPixels(
    context = context,
    project = project,
    clip = clip,
    mediaItem = clip?.mediaPoolItemId?.let { id -> project.mediaPool.firstOrNull { it.id == id } },
    timelineFrame = timelineFrame,
    width = width,
    height = height,
    precision = precision,
    customLuts = customLuts,
    timeline = project.activeTimeline,
    bypassPhotoGrade = bypassPhotoGrade,
    proxyHandlingMode = proxyHandlingMode,
    useOptimizedMedia = useOptimizedMedia
)

internal fun TimelineFrameCompositor.decodeSingleClipPreColorPixelsImpl(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel?,
    clip: TimelineClip?,
    timelineFrame: Long,
    width: Int,
    height: Int,
    precision: DecodePrecision,
    customLuts: Map<String, CubeLut3D>,
    bypassPhotoGrade: Boolean,
    proxyHandlingMode: ProxyHandlingMode,
    useOptimizedMedia: Boolean
): IntArray = decodeSingleClipPreColorPixels(
    context = context,
    project = project,
    clip = clip,
    mediaItem = clip?.mediaPoolItemId?.let { id -> project.mediaPool.firstOrNull { it.id == id } },
    timelineFrame = timelineFrame,
    width = width,
    height = height,
    precision = precision,
    customLuts = customLuts,
    timeline = timeline,
    bypassPhotoGrade = bypassPhotoGrade,
    proxyHandlingMode = proxyHandlingMode,
    useOptimizedMedia = useOptimizedMedia
)

internal fun TimelineFrameCompositor.resolveInputLut(name: String?, customLuts: Map<String, CubeLut3D>): CubeLut3D? {
    val key = name?.trim().orEmpty()
    if (key.isEmpty() || key.equals("None", ignoreCase = true) || key.equals("No LUT", ignoreCase = true)) {
        return null
    }
    customLuts[key]?.let { return it }
    BuiltInLuts.find(key)?.let { return it }
    customLuts.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.let { return it }
    return null
}

/**
 * Decodes a Color Page clip's exact pre-grade source pixels (`Pair(pixels, alreadyInTimelineWorkingSpace)`)
 * 1:1 identically to Edit/Cut:
 * - Adjustment Clips: composites underneath tracks `V1..Vk-1` in timeline working space WITHOUT
 *   `timelineNodeGraph`, RCM ODT, or `outputSizing` (`alreadyInTimelineWorkingSpace = true`)
 * - Compound Clips & Nested Timelines: renders nested timeline at `depth = 1` (`alreadyInTimelineWorkingSpace = true`)
 * - Multicam Clips: decodes active camera angle + `nestedAngleClip` Fusion, grade, OpenFX `effects`,
 *   spatial `properties`, `inputLutName`, and angle RCM IDT
 * - Generators, Titles, Text+, Fusion Compositions, OGraf, Lottie, and Stills (`photoVersions` with
 *   `customLuts` & `project.sharedNodes`).
 *
 * 日本語: カラーページ対象クリップのグレーディング前ソースピクセルとタイムライン作業色空間変換済みフラグのペア (`Pair<IntArray, Boolean>`) を Edit/Cut と 1:1 互換で取得します。
 */
internal fun TimelineFrameCompositor.decodeColorPageClipSourcePixelsImpl(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel?,
    clip: TimelineClip,
    mediaItem: MediaPoolItem?,
    timelineFrame: Long,
    width: Int,
    height: Int,
    customLuts: Map<String, CubeLut3D>
): Pair<IntArray, Boolean> {
    RealMediaDecoder.registerMediaPoolItems(project.mediaPool)
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val effTimeline = timeline ?: project.activeTimeline
    val mediaById = project.mediaPool.associateBy { it.id }
    val resolvedMedia = mediaItem ?: clip.mediaPoolItemId?.let { mediaById[it] }
    val rawFps = if (effTimeline?.useCustomSettings == true) effTimeline.customFps else project.settings.timelineFrameRate
    val safeFps = (rawFps.takeIf { it.isFinite() && it > 0.0 }
        ?: resolvedMedia?.fps?.takeIf { it.isFinite() && it > 0.0 }
        ?: 24.0)
    val tlResW = (if (effTimeline?.useCustomSettings == true) effTimeline.customWidth else project.settings.timelineResolutionWidth)
        .coerceAtLeast(1)
    val tlResH = (if (effTimeline?.useCustomSettings == true) effTimeline.customHeight else project.settings.timelineResolutionHeight)
        .coerceAtLeast(1)
    val proxyHandlingMode = project.settings.proxyHandlingModeEnum
    val useOptimizedMedia = true
    val precision = DecodePrecision.FAST_SCRUB
    val clipLocalFrame = (timelineFrame - clip.recordStartFrame).coerceAtLeast(0L)
    val useTrilinear = project.settings.lut3dInterpolation.equals("Trilinear", ignoreCase = true)
    val isColorManaged = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB

    // 1. Adjustment Clip: composite underneath tracks in timeline working space (no timelineNodeGraph / ODT / outputSizing)
    if (isAdjustmentClip(clip, resolvedMedia)) {
        val pixels = renderUnderlyingTracksPixels(
            context = context,
            project = project,
            timeline = effTimeline,
            belowTrackIndex = clip.trackIndex,
            frameIndex = timelineFrame,
            width = w,
            height = h,
            precision = precision,
            customLuts = customLuts,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia
        )
        return pixels to true
    }

    // 2. Decode base pixels (Generators, Titles, OGraf, Lottie, Compound/Timeline, Multicam angle, Still+PhotoVersion, Video)
    var pixels = decodeClipBasePixelsInternal(
        context = context,
        project = project,
        mediaById = mediaById,
        clip = clip,
        mediaItem = resolvedMedia,
        timelineFrame = timelineFrame,
        w = w,
        h = h,
        bypassColorAndFusion = false,
        customLuts = customLuts,
        precision = precision,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        depth = 0,
        safeFps = safeFps
    )

    // 3. For node-backed generators (Text+, VFX/Fusion Composition) whose base decode is an empty canvas,
    // evaluate their node generator graph so thumbnails, wipe, and viewer receive rendered pixels.
    val isFusionGeneratorClip = isNodeCompositionGenerator(clip.generatorType) ||
        (clip.generatorType.equals("Text+", ignoreCase = true) &&
            clip.fusionComposition.nodes.any { it.type == FusionNodeType.TEXT_PLUS })
    if (isFusionGeneratorClip && !isFusionPassthrough(clip.fusionComposition, clipLocalFrame)) {
        val frameFetcher = buildFusionFrameFetcher(
            context = context,
            project = project,
            timeline = effTimeline,
            hostClip = clip,
            mediaItem = resolvedMedia,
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
            frameFetcher = frameFetcher
        )
    }

    // 4. Compound Clip / Nested Timeline: rendered at depth = 1 -> already in timeline working space!
    val isNestedTimelineClip = resolvedMedia != null &&
        (resolvedMedia.type == MediaItemType.COMPOUND_CLIP || resolvedMedia.type == MediaItemType.TIMELINE) &&
        resolvedMedia.linkedTimelineId != null
    if (isNestedTimelineClip) {
        resolveInputLut(resolvedMedia?.inputLutName, customLuts)?.let { lut ->
            applyInputLut3DInPlace(pixels, lut, useTrilinear)
        }
        return pixels to true
    }

    // 5. Multicam Clip: evaluate active angle's input LUT, nested angle Fusion, grade, OpenFX, spatial properties, and angle IDT
    if (resolvedMedia != null && resolvedMedia.type == MediaItemType.MULTICAM_CLIP &&
        (resolvedMedia.multicamAngles.isNotEmpty() || resolvedMedia.linkedTimelineId != null)
    ) {
        val timelinesById = project.timelines.associateBy { it.id }
        val exactMcFrame = computeClipSourceFrameExact(clip, resolvedMedia, timelineFrame)
        val multicamTarget = resolveMulticamAngleTarget(
            mcMedia = resolvedMedia,
            desiredAngleIndex = clip.activeMulticamVideoAngle,
            multicamLocalFrame = exactMcFrame,
            mediaPoolMap = mediaById,
            timelinesMap = timelinesById
        )
        val angleMedia = multicamTarget?.angleMedia
        val angleLut = resolveInputLut(angleMedia?.inputLutName, customLuts)
        if (angleLut != null) {
            applyInputLut3DInPlace(pixels, angleLut, useTrilinear)
        }
        val outerLut = resolveInputLut(resolvedMedia.inputLutName, customLuts)
        if (outerLut != null && outerLut !== angleLut) {
            applyInputLut3DInPlace(pixels, outerLut, useTrilinear)
        }

        var alreadyInWorking = false
        val nestedAngleClip = multicamTarget?.nestedAngleClip
        if (nestedAngleClip != null) {
            val nestedTimeline = resolvedMedia.linkedTimelineId?.let { timelinesById[it] } ?: timeline
            val nestedLocalFrame = (exactMcFrame.roundToLong() - nestedAngleClip.recordStartFrame).coerceAtLeast(0L)
            val nestedTimelineFrame = nestedAngleClip.recordStartFrame + nestedLocalFrame
            if (!isFusionPassthrough(nestedAngleClip.fusionComposition, nestedLocalFrame)) {
                val nestedFetcher = buildFusionFrameFetcher(
                    context = context,
                    project = project,
                    timeline = nestedTimeline,
                    hostClip = nestedAngleClip,
                    mediaItem = angleMedia,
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
                    mediaItem = angleMedia ?: resolvedMedia,
                    customLuts = customLuts,
                    highlightMatteNodeId = null,
                    applyRcmOutputTransform = false,
                    localClipFrame = nestedLocalFrame
                )
                alreadyInWorking = isColorManaged &&
                    !nestedAngleClip.bypassColorManagement &&
                    !(angleMedia?.bypassColorManagement ?: false)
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

        if (!alreadyInWorking && isColorManaged && angleMedia != null &&
            !clip.bypassColorManagement && !resolvedMedia.bypassColorManagement && !angleMedia.bypassColorManagement
        ) {
            val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings)
            val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings)
            if (angleMedia.inputColorSpace != tlSpace || angleMedia.inputGamma != tlGamma) {
                pixels = ColorGradingEngine.transformPixelBufferColorSpace(
                    pixels = pixels,
                    width = w,
                    height = h,
                    inSpace = angleMedia.inputColorSpace,
                    inGamma = angleMedia.inputGamma,
                    outSpace = tlSpace,
                    outGamma = tlGamma
                )
            }
            alreadyInWorking = true
        }
        return pixels to alreadyInWorking
    }

    // 6. Standard MediaPoolItem Input 3D LUT (Global Stage #8, before Color Page pipeline)
    resolveInputLut(resolvedMedia?.inputLutName, customLuts)?.let { lut ->
        applyInputLut3DInPlace(pixels, lut, useTrilinear)
    }
    return pixels to false
}

/**
 * Multi-source & time-shift Fusion frame fetcher builder for:
 * 1. Multi-layer `New Fusion Clip` (`node.layerTrackIndex` -> renders single track of `linkedTimelineId`, keeping `V2+` transparent `0x00000000` where empty or outside clip bounds).
 * 2. Secondary `MediaIn` / `Loader` nodes bound to a `MediaPoolItem` (`node.mediaPoolItemId`).
 * 3. Primary `MediaIn1` time-shifted by `TimeSpeed` / `TimeStretcher` / `inFrameOffset` (`hostClip`).
 *
 * 日本語: VFXノードグラフ評価用に、マルチレイヤートラック参照・メディアプール直接参照 (`Loader`)・時間シフト (`TimeSpeed`/`TimeStretcher`) に対応するフレーム取得関数を構築します。
 */
internal fun TimelineFrameCompositor.buildFusionFrameFetcherImpl(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel?,
    hostClip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    timelineFrame: Long,
    precision: DecodePrecision,
    customLuts: Map<String, CubeLut3D>,
    proxyHandlingMode: ProxyHandlingMode,
    useOptimizedMedia: Boolean
): (FusionNode, Long, Int, Int) -> IntArray? = fetcher@{ node, requestedLocalFrame, reqW, reqH ->
    val safeW = reqW.coerceAtLeast(1)
    val safeH = reqH.coerceAtLeast(1)
    val safeReqLocal = requestedLocalFrame.coerceAtLeast(0L)
    val layerTrackIdx = node.layerTrackIndex
    if (layerTrackIdx != null && mediaItem?.linkedTimelineId != null) {
        val nestedTl = project.timelines.firstOrNull { it.id == mediaItem.linkedTimelineId }
            ?: return@fetcher IntArray(safeW * safeH)
        val nestedFrame = ((hostClip?.sourceStartFrame ?: 0L) + safeReqLocal).coerceAtLeast(0L)
        return@fetcher renderSingleTrackOfNestedTimelinePixels(
            context = context,
            project = project,
            nestedTl = nestedTl,
            trackIndex = layerTrackIdx,
            frameIndex = nestedFrame,
            width = safeW,
            height = safeH,
            customLuts = customLuts,
            precision = precision,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia
        )
    }

    if (!node.mediaPoolItemId.isNullOrBlank()) {
        val secMedia = project.mediaPool.firstOrNull { it.id == node.mediaPoolItemId }
            ?: return@fetcher IntArray(safeW * safeH)
        return@fetcher renderSingleClipSourcePixels(
            context = context,
            project = project,
            clip = null,
            mediaItem = secMedia,
            localFrame = safeReqLocal,
            width = safeW,
            height = safeH,
            precision = precision,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia
        )
    }

    if (hostClip != null && node.type == FusionNodeType.MEDIA_IN) {
        val targetTlFrame = hostClip.recordStartFrame + safeReqLocal
        val effTl = timeline ?: project.activeTimeline
        return@fetcher when {
            isAdjustmentClip(hostClip, mediaItem) -> renderUnderlyingTracksPixels(
                context = context,
                project = project,
                timeline = effTl,
                belowTrackIndex = hostClip.trackIndex,
                frameIndex = targetTlFrame,
                width = safeW,
                height = safeH,
                precision = precision,
                customLuts = customLuts,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia
            )
            hostClip.generatorType.equals("Text+", ignoreCase = true) ||
                isNodeCompositionGenerator(hostClip.generatorType) -> {
                IntArray(safeW * safeH)
            }
            else -> decodeSingleClipPreColorPixels(
                context = context,
                project = project,
                clip = hostClip,
                mediaItem = mediaItem,
                timelineFrame = targetTlFrame,
                width = safeW,
                height = safeH,
                precision = precision,
                customLuts = customLuts,
                timeline = effTl,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia
            )
        }
    }

    null
}

internal fun TimelineFrameCompositor.renderSingleTrackOfNestedTimelinePixels(
    context: Context?,
    project: ResolveProject,
    nestedTl: TimelineModel,
    trackIndex: Int,
    frameIndex: Long,
    width: Int,
    height: Int,
    customLuts: Map<String, CubeLut3D>,
    precision: DecodePrecision,
    proxyHandlingMode: ProxyHandlingMode,
    useOptimizedMedia: Boolean,
    depth: Int = 1
): IntArray {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    if (depth > MAX_NESTED_TIMELINE_DEPTH) return IntArray(w * h)
    val trackDisabled = nestedTl.tracks.any {
        it.type == TrackType.VIDEO && it.index == trackIndex && !it.isEnabled
    }
    if (trackDisabled) return IntArray(w * h)

    val trackClips = nestedTl.clips
        .filter { it.trackType == TrackType.VIDEO && it.trackIndex == trackIndex && it.enabled }
        .sortedBy { it.recordStartFrame }
    if (trackClips.isEmpty()) return IntArray(w * h)

    val tlResW = (if (nestedTl.useCustomSettings) nestedTl.customWidth else project.settings.timelineResolutionWidth)
        .coerceAtLeast(1)
    val tlResH = (if (nestedTl.useCustomSettings) nestedTl.customHeight else project.settings.timelineResolutionHeight)
        .coerceAtLeast(1)
    val rawFps = if (nestedTl.useCustomSettings) nestedTl.customFps else project.settings.timelineFrameRate
    val safeFps = if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0
    val mediaById = project.mediaPool.associateBy { it.id }

    val activeTrans = buildTrackVideoTransitions(trackClips).firstOrNull {
        frameIndex in it.winStart until it.winEndExclusive
    }
    if (activeTrans != null) {
        val progress = ((frameIndex - activeTrans.winStart).toFloat() / activeTrans.duration.toFloat()).coerceIn(0f, 1f)
        val outClipIdx = trackClips.indexOfFirst { it.id == activeTrans.outgoingClip.id }
        val inClipIdx = trackClips.indexOfFirst { it.id == activeTrans.incomingClip.id }
        val outHasTouchingPrev = outClipIdx > 0 &&
            abs(trackClips[outClipIdx - 1].recordEndFrame - activeTrans.outgoingClip.recordStartFrame) <= 1L
        val inHasTouchingNext = inClipIdx >= 0 && inClipIdx + 1 < trackClips.size &&
            abs(activeTrans.incomingClip.recordEndFrame - trackClips[inClipIdx + 1].recordStartFrame) <= 1L
        val outFade = computeStandaloneClipFadeAlpha(
            clip = activeTrans.outgoingClip,
            frameIndex = frameIndex,
            hasTouchingPrev = outHasTouchingPrev,
            hasTouchingNext = true,
            allowStartFade = true,
            allowEndFade = false
        )
        val inFade = computeStandaloneClipFadeAlpha(
            clip = activeTrans.incomingClip,
            frameIndex = frameIndex,
            hasTouchingPrev = true,
            hasTouchingNext = inHasTouchingNext,
            allowStartFade = false,
            allowEndFade = true
        )
        val outPx = evaluateTimelineClipPixels(
            context = context,
            project = project,
            timeline = nestedTl,
            mediaById = mediaById,
            clip = activeTrans.outgoingClip,
            timelineFrame = frameIndex,
            w = w,
            h = h,
            tlResW = tlResW,
            tlResH = tlResH,
            bypassColorAndFusion = false,
            highlightMatteNodeId = null,
            customLuts = customLuts,
            precision = precision,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia,
            depth = depth,
            safeFps = safeFps,
            transitionProgress = progress
        ).also {
            applyClipOpacityToAlphaInPlace(it, activeTrans.outgoingClip, frameIndex)
            if (outFade < 0.999f) multiplyPixelAlphaInPlace(it, outFade)
        }
        val inPx = evaluateTimelineClipPixels(
            context = context,
            project = project,
            timeline = nestedTl,
            mediaById = mediaById,
            clip = activeTrans.incomingClip,
            timelineFrame = frameIndex,
            w = w,
            h = h,
            tlResW = tlResW,
            tlResH = tlResH,
            bypassColorAndFusion = false,
            highlightMatteNodeId = null,
            customLuts = customLuts,
            precision = precision,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia,
            depth = depth,
            safeFps = safeFps,
            transitionProgress = progress
        ).also {
            applyClipOpacityToAlphaInPlace(it, activeTrans.incomingClip, frameIndex)
            if (inFade < 0.999f) multiplyPixelAlphaInPlace(it, inFade)
        }
        return blendTransitionPixels(
            outgoing = outPx,
            incoming = inPx,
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
    }

    val activeIdx = findActiveClipIndex(trackClips, frameIndex)
    if (activeIdx < 0) return IntArray(w * h)
    val activeClip = trackClips[activeIdx]
    val hasTouchingPrev = activeIdx > 0 &&
        abs(trackClips[activeIdx - 1].recordEndFrame - activeClip.recordStartFrame) <= 1L
    val hasTouchingNext = activeIdx + 1 < trackClips.size &&
        abs(activeClip.recordEndFrame - trackClips[activeIdx + 1].recordStartFrame) <= 1L
    val standaloneFadeAlpha = computeStandaloneClipFadeAlpha(
        clip = activeClip,
        frameIndex = frameIndex,
        hasTouchingPrev = hasTouchingPrev,
        hasTouchingNext = hasTouchingNext
    )
    val px = evaluateTimelineClipPixels(
        context = context,
        project = project,
        timeline = nestedTl,
        mediaById = mediaById,
        clip = activeClip,
        timelineFrame = frameIndex,
        w = w,
        h = h,
        tlResW = tlResW,
        tlResH = tlResH,
        bypassColorAndFusion = false,
        highlightMatteNodeId = null,
        customLuts = customLuts,
        precision = precision,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        depth = depth,
        safeFps = safeFps
    )
    applyClipOpacityToAlphaInPlace(px, activeClip, frameIndex)
    if (standaloneFadeAlpha < 0.999f) {
        multiplyPixelAlphaInPlace(px, standaloneFadeAlpha)
    }
    return px
}

/**
 * Source Viewer invariant: Source Viewer NEVER evaluates VFX compositions or Color grades!
 *
 * 日本語: ソースビューア用デコーダ — タイムラインVFXやカラーノードグラフを一切適用せず、純粋なメディアソースフレームを描画します。
 */
internal fun TimelineFrameCompositor.renderSingleClipSourcePixelsImpl(
    context: Context?,
    project: ResolveProject,
    clip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    localFrame: Long,
    width: Int,
    height: Int,
    precision: DecodePrecision,
    proxyHandlingMode: ProxyHandlingMode,
    useOptimizedMedia: Boolean
): IntArray {
    RealMediaDecoder.registerMediaPoolItems(project.mediaPool)
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val safeLocalFrame = localFrame.coerceAtLeast(0L)
    val preferProxy = proxyHandlingMode == ProxyHandlingMode.PREFER_PROXIES
    val safeFps = (mediaItem?.fps?.takeIf { it.isFinite() && it > 0.0 }
        ?: project.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 }
        ?: 24.0)

    if (isAdjustmentClip(clip, mediaItem)) {
        return IntArray(w * h) { 0xFF000000.toInt() }
    }

    if (clip?.ografTemplateId != null ||
        clip?.generatorType?.startsWith("OGraf:") == true ||
        mediaItem?.type == MediaItemType.OGRAF
    ) {
        val lookupId = clip?.ografTemplateId ?: clip?.generatorType?.removePrefix("OGraf:") ?: mediaItem?.id
        val manifest = OgrafAndLottieEngine.findTemplateManifest(lookupId, resolveInstalledTemplatePackages(), mediaItem)
        if (manifest != null) {
            val clipDur = (clip?.durationFrames ?: mediaItem?.durationFrames ?: (manifest.defaultClipDurationSeconds() * safeFps).roundToLong())
                .coerceAtLeast(1L)
            return OgrafAndLottieEngine.renderOgrafFrame(
                manifest = manifest,
                values = clip?.ografValues?.takeIf { it.isNotEmpty() } ?: manifest.defaultValuesMap(),
                scheduledActions = clip?.ografScheduledActions?.takeIf { it.isNotEmpty() } ?: manifest.buildInitialSchedule(clipDur, safeFps),
                localFrame = safeLocalFrame,
                clipDurationFrames = clipDur,
                fps = safeFps,
                width = w,
                height = h,
                looping = clip?.isLoopingGraphic == true
            )
        }
    }

    if (clip?.generatorType == "Lottie" || mediaItem?.type == MediaItemType.LOTTIE) {
        val payload = mediaItem?.lottieJsonPayload?.takeIf { it.isNotBlank() }
        if (payload != null) {
            return OgrafAndLottieEngine.renderLottieFrame(
                lottieJson = payload,
                localFrame = safeLocalFrame,
                fps = safeFps,
                width = w,
                height = h,
                looping = clip?.isLoopingGraphic ?: true
            )
        }
    }

    return when {
        clip?.generatorType != null -> {
            generateGeneratorOrTitlePixels(clip, w, h, safeLocalFrame)
        }
        mediaItem == null && clip != null && clip.properties.textContent.isNotBlank() -> {
            generateGeneratorOrTitlePixels(clip, w, h, safeLocalFrame)
        }
        mediaItem != null && (mediaItem.type == MediaItemType.COMPOUND_CLIP || mediaItem.type == MediaItemType.TIMELINE) &&
            mediaItem.linkedTimelineId != null -> {
            val nestedTl = project.timelines.firstOrNull { it.id == mediaItem.linkedTimelineId }
            renderTimelineFrameInternal(
                context = context,
                project = project,
                timeline = nestedTl,
                frameIndex = safeLocalFrame,
                width = w,
                height = h,
                bypassColorAndFusion = true,
                splitScreenWipe = false,
                splitScreenPosition = 0.5f,
                highlightMatteNodeId = null,
                highlightMode = HighlightViewMode.COLOR,
                customLuts = emptyMap(),
                precision = precision,
                burnInSubtitles = false,
                burnInData = false,
                captureUngraded = false,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia,
                depth = 1
            ).gradedPixels
        }
        mediaItem != null && mediaItem.type == MediaItemType.MULTICAM_CLIP &&
            (mediaItem.multicamAngles.isNotEmpty() || mediaItem.linkedTimelineId != null) -> {
            val angleIdx = clip?.activeMulticamVideoAngle ?: 0
            val mediaById = project.mediaPool.associateBy { it.id }
            val timelinesById = project.timelines.associateBy { it.id }
            val resolvedTarget = resolveMulticamAngleTarget(
                mcMedia = mediaItem,
                desiredAngleIndex = angleIdx,
                multicamLocalFrame = safeLocalFrame.toDouble(),
                mediaPoolMap = mediaById,
                timelinesMap = timelinesById
            )
            val angleMedia = resolvedTarget?.angleMedia
            val maxValid = ((angleMedia?.durationFrames?.takeIf { it > 0L } ?: 1L) - 1L).coerceAtLeast(0L)
            val angleFrame = resolvedTarget?.angleSourceFrameExact
                ?.roundToLong()
                ?.let { raw -> if (angleMedia != null && angleMedia.durationFrames > 0L) raw.coerceIn(0L, maxValid) else raw.coerceAtLeast(0L) }
                ?: safeLocalFrame
            RealMediaDecoder.decodeFramePixels(
                context = context,
                item = angleMedia,
                frameIndex = angleFrame,
                width = w,
                height = h,
                scalingPreset = project.settings.inputMismatchBehavior,
                precision = precision,
                preferProxy = preferProxy,
                mediaPool = project.mediaPool,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia,
                streamOwnerKey = clip?.id
            )
        }
        mediaItem != null -> {
            RealMediaDecoder.decodeFramePixels(
                context = context,
                item = mediaItem,
                frameIndex = safeLocalFrame,
                width = w,
                height = h,
                scalingPreset = project.settings.inputMismatchBehavior,
                precision = precision,
                preferProxy = preferProxy,
                mediaPool = project.mediaPool,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia,
                streamOwnerKey = clip?.id
            )
        }
        else -> {
            RealMediaDecoder.decodeFramePixels(
                context = context,
                item = null,
                frameIndex = safeLocalFrame,
                width = w,
                height = h,
                scalingPreset = project.settings.inputMismatchBehavior,
                precision = precision,
                preferProxy = preferProxy,
                mediaPool = project.mediaPool,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia
            )
        }
    }
}

/**
 * Evaluates clip-level keyframe automation (`Linear`, `Smooth`, `StepIn`, `StepOut`)
 * at `localFrame = (timelineFrame - clip.recordStartFrame).coerceAtLeast(0L)`.
 *
 * 日本語: クリップローカルオフセットフレームにおけるキーフレーム補間値 (`Linear`, `Smooth`, `StepIn`, `StepOut`) を計算します。
 */
internal fun TimelineFrameCompositor.evaluateClipKeyframedValueImpl(
    clip: TimelineClip,
    propKey: String,
    baseValue: Float,
    timelineFrame: Long
): Float {
    val points = clip.keyframes[propKey]
    if (points.isNullOrEmpty()) return baseValue

    val sorted = if (points.size <= 1) points else points.sortedBy { it.frameOffset }
    val localFrame = (timelineFrame - clip.recordStartFrame).coerceAtLeast(0L)

    if (localFrame <= sorted.first().frameOffset) return sorted.first().value
    if (localFrame >= sorted.last().frameOffset) return sorted.last().value

    for (i in 0 until sorted.size - 1) {
        val p0 = sorted[i]
        val p1 = sorted[i + 1]
        if (localFrame in p0.frameOffset..p1.frameOffset) {
            val span = p1.frameOffset - p0.frameOffset
            if (span <= 0L) return p1.value
            val rawT = ((localFrame - p0.frameOffset).toFloat() / span.toFloat()).coerceIn(0f, 1f)
            return when (p0.interpolation.trim().lowercase(Locale.US)) {
                "stepout", "hold", "constant" -> p0.value
                "stepin" -> if (localFrame == p0.frameOffset) p0.value else p1.value
                "easein" -> p0.value + (p1.value - p0.value) * (rawT * rawT)
                "easeout" -> p0.value + (p1.value - p0.value) * (1f - (1f - rawT) * (1f - rawT))
                "smooth", "ease", "bezier" -> {
                    val s = rawT * rawT * (3f - 2f * rawT)
                    p0.value + (p1.value - p0.value) * s
                }
                else -> p0.value + (p1.value - p0.value) * rawT
            }
        }
    }
    return baseValue
}

// =========================================================================
// UNITY FAST-PATH DETECTORS (5x Real-Time Playback Speedup) / パススルー高速判定
// =========================================================================

internal fun TimelineFrameCompositor.isFusionPassthroughImpl(
    composition: FusionComposition,
    localFrame: Long
): Boolean =
    FusionFlowEngine.isCompositionUnmodifiedPassthrough(composition, localFrame)

internal fun TimelineFrameCompositor.resolveTimelineFusionTargetNodeId(composition: FusionComposition): String {
    if (composition.nodes.any { it.id == "mediaout1" }) return "mediaout1"
    composition.nodes.firstOrNull { it.type == FusionNodeType.MEDIA_OUT }?.let { return it.id }
    if (composition.nodes.any { it.id == "mediain1" }) return "mediain1"
    composition.nodes.firstOrNull { it.type == FusionNodeType.MEDIA_IN }?.let { return it.id }
    return "mediaout1"
}

internal fun TimelineFrameCompositor.isColorGraphModifiedImpl(
    graph: ColorNodeGraph
): Boolean =
    ColorGradingEngine.hasActiveModifications(graph)
