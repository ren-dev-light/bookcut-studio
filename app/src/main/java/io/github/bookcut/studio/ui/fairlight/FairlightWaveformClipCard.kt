/**
 * BookCut Studio — High-Precision Audio Waveform Clip Card & Fade/Gain Handles (`ui.fairlight`).
 *
 * Renders an individual audio clip on the multitrack timeline with multi-channel rectified/signed
 * PCM waveform peaks, real-time clip gain dB line & keyframe rubber-banding, interactive equal-power
 * Fade-In / Fade-Out corner handles, left/right edge trim handles, slip/move drag gestures, sync-offset
 * badges, and right-click audio clip context menu actions.
 *
 * 日本語:
 * BookCut Studio の高精度オーディオ波形クリップカード＆フェード／ゲイン操作 UI（`ui.fairlight`）。
 * マルチチャンネル PCM 波形描画、クリップゲイン dB ラインおよびキーフレーム編集、イコールパワー
 * フェードイン／フェードアウトのドラッグハンドル、左右トリム・移動ジェスチャー、コンテキストメニューを備えます。
 */
package io.github.bookcut.studio.ui.fairlight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.Locale
import kotlin.math.*

/**
 * Interactive timeline audio clip card rendering multi-channel waveforms, fade handles, clip gain curve, and trim edges.
 * 日本語: マルチチャンネル波形・フェードハンドル・クリップゲインカーブ・トリム端を描画する音声クリップカード。
 */
@Composable
internal fun FairlightWaveformClipCard(
    clip: TimelineClip,
    mediaItem: MediaPoolItem?,
    project: ResolveProject,
    fps: Double,
    isSelected: Boolean,
    trackLocked: Boolean,
    activeTool: FairlightEditTool,
    rangeSelection: FairlightTimeRange?,
    totalTimelineFrames: Long,
    playheadFrame: Long,
    pxPerFramePx: Float,
    targetLoudnessLufs: Double,
    canPasteClipboard: Boolean = false,
    onNotifyRightClick: () -> Unit = {},
    onSelect: () -> Unit,
    onBladeAtClipFraction: (Float) -> Unit = {},
    onSweepRange: (Long, Long) -> Unit,
    onDeleteRange: (Boolean) -> Unit,
    onMoveClipDelta: (Long) -> Unit,
    onTrimLeftDelta: (Long) -> Unit,
    onTrimRightDelta: (Long) -> Unit,
    onMutateClip: (String?, (TimelineClip) -> TimelineClip) -> Unit,
    onSplitAtPlayhead: () -> Unit,
    onNormalize: () -> Unit,
    onDelete: () -> Unit,
    onRippleDelete: () -> Unit = {},
    onCutClip: () -> Unit = {},
    onCopyClip: () -> Unit = {},
    onPasteAtPlayhead: () -> Unit = {},
    onOpenClipAttributes: () -> Unit = {},
    onOpenChangeClipSpeed: () -> Unit = {},
    onBounceClipToFiles: () -> Unit = {},
    onFindInMediaPool: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var contextMenuOpen by remember { mutableStateOf(false) }
    var contextMenuOffset by remember { mutableStateOf(Offset.Zero) }
    var rangeDuckTooltipDb by remember { mutableStateOf<Float?>(null) }
    val envelope = AudioWaveformCache.rememberClipWaveform(
        item = mediaItem,
        mediaPool = project.mediaPool,
        timelines = project.timelines,
        multicamAudioAngle = clip.activeMulticamAudioAngle
    )
    val customClipSwatch = resolveClipColorOrNull(clip.clipColor)
    val effectiveHeaderColor = customClipSwatch?.copy(alpha = 0.78f) ?: ResolveColors.AudioClipHeader
    val effectiveBodyColor = when {
        !clip.enabled -> Color(0xFF1A1C20)
        customClipSwatch != null -> customClipSwatch.copy(alpha = 0.26f)
        else -> ResolveColors.AudioClipFill
    }

    val gainDb = (clip.properties.audioVolumeDb.takeIf { it.isFinite() } ?: 0f).coerceIn(-60f, 24f)
    val fadeIn = clip.properties.fadeInFrames.coerceAtLeast(0L)
    val fadeOut = clip.properties.fadeOutFrames.coerceAtLeast(0L)
    val fadeInCurve = clip.properties.fadeInCurve
    val fadeOutCurve = clip.properties.fadeOutCurve
    val volKeyframes = remember(clip.keyframes) {
        (clip.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: clip.keyframes["volumeDb"])
            .orEmpty()
            .sortedBy { it.frameOffset }
    }
    val safeTargetLufs = (targetLoudnessLufs.takeIf { it.isFinite() } ?: -14.0).coerceIn(-60.0, 0.0)

    val curClip by rememberUpdatedState(clip)
    val curGainDb by rememberUpdatedState(gainDb)
    val curFadeIn by rememberUpdatedState(fadeIn)
    val curFadeOut by rememberUpdatedState(fadeOut)
    val curVolKfs by rememberUpdatedState(volKeyframes)
    val curLocked by rememberUpdatedState(trackLocked)
    val curTool by rememberUpdatedState(activeTool)
    val curRangeSelection by rememberUpdatedState(rangeSelection)
    val curTotalTimelineFrames by rememberUpdatedState(totalTimelineFrames)
    val curPxPerFrame by rememberUpdatedState(pxPerFramePx.coerceAtLeast(0.05f))
    val curOnSelect by rememberUpdatedState(onSelect)
    val curOnBladeAtClipFraction by rememberUpdatedState(onBladeAtClipFraction)
    val curOnSweepRange by rememberUpdatedState(onSweepRange)
    val curOnMoveDelta by rememberUpdatedState(onMoveClipDelta)
    val curOnTrimLeftDelta by rememberUpdatedState(onTrimLeftDelta)
    val curOnTrimRightDelta by rememberUpdatedState(onTrimRightDelta)
    val curOnMutateClip by rememberUpdatedState(onMutateClip)

    var headerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var bodyCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var leftEdgeCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var rightEdgeCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var fadeInCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var fadeOutCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    fun dbToNormY(db: Float): Float = (1f - ((db.coerceIn(-30f, 24f) + 30f) / 54f).coerceIn(0.06f, 0.94f))
    fun normYToDb(ny: Float): Float = ((1f - ny.coerceIn(0.06f, 0.94f)) * 54f - 30f).coerceIn(-30f, 24f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(effectiveBodyColor)
            .border(
                width = if (isSelected) 1.5.dp else 0.5.dp,
                color = if (isSelected) ResolveColors.CoralRed else effectiveHeaderColor,
                shape = RoundedCornerShape(3.dp)
            )
            .desktopContextMenu { offsetPx ->
                onNotifyRightClick()
                curOnSelect()
                // Right-clicking directly on an intra-clip gain keyframe diamond deletes that keyframe!
                val bSize = bodyCoords?.size
                val hdrPx = with(density) { 17.dp.toPx() }
                val hitRadiusPx = with(density) { 14.dp.toPx() }
                if (!curLocked && bSize != null && bSize.width > 2 && bSize.height > 2 && offsetPx.y >= hdrPx && curVolKfs.isNotEmpty()) {
                    val bw = bSize.width.toFloat()
                    val bh = bSize.height.toFloat()
                    val localBodyY = offsetPx.y - hdrPx
                    val durF = curClip.durationFrames.coerceAtLeast(1L).toFloat()
                    var rightHitIdx = -1
                    var bestDist = hitRadiusPx
                    curVolKfs.forEachIndexed { idx, kf ->
                        val kx = (kf.frameOffset.toFloat() / durF).coerceIn(0f, 1f) * bw
                        val ky = dbToNormY((curGainDb + kf.value).coerceIn(-30f, 24f)) * bh
                        val d = hypot(offsetPx.x - kx, localBodyY - ky)
                        if (d < bestDist) {
                            bestDist = d
                            rightHitIdx = idx
                        }
                    }
                    if (rightHitIdx >= 0) {
                        val targetFrameToDelete = curVolKfs[rightHitIdx].frameOffset
                        curOnMutateClip("Deleted Clip Gain Keyframe") { c ->
                            val existing = (c.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: c.keyframes["volumeDb"]).orEmpty()
                            val nextPts = existing.filterNot { it.frameOffset == targetFrameToDelete }
                            val nextMap = LinkedHashMap(c.keyframes)
                            if (nextPts.isEmpty()) {
                                nextMap.remove("audioVolumeDb")
                            } else {
                                nextMap["audioVolumeDb"] = nextPts
                            }
                            nextMap.remove("volumeDb")
                            c.copy(keyframes = nextMap)
                        }
                        return@desktopContextMenu
                    }
                }
                contextMenuOffset = offsetPx
                contextMenuOpen = true
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tapOffset ->
                        curOnSelect()
                        if (curTool == FairlightEditTool.BLADE && !curLocked) {
                            val w = size.width.coerceAtLeast(1).toFloat()
                            curOnBladeAtClipFraction((tapOffset.x / w).coerceIn(0f, 1f))
                        }
                    },
                    onDoubleTap = {
                        if (!curLocked && curTool != FairlightEditTool.RANGE && curTool != FairlightEditTool.BLADE) {
                            curOnMutateClip("Reset Clip Gain") { c ->
                                c.copy(properties = c.properties.copy(audioVolumeDb = 0f))
                            }
                        }
                    }
                )
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Clip Header — Zero-Stale-Closure Horizontal Drag (`pointerInput(Unit)` + `rememberUpdatedState`)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(17.dp)
                    .background(if (clip.enabled) effectiveHeaderColor else Color(0xFF282B33))
                    .onGloballyPositioned { headerCoords = it }
                    .pointerInput(Unit) {
                        var lastRootX = Float.NaN
                        var accumPx = 0f
                        var rangeAnchorFrame = 0L
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                curOnSelect()
                                val root = headerCoords?.localToRoot(startOffset) ?: startOffset
                                lastRootX = root.x
                                accumPx = 0f
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val durF = curClip.durationFrames.coerceAtLeast(1L).toDouble()
                                rangeAnchorFrame = (curClip.recordStartFrame.toDouble() + (startOffset.x / w).toDouble() * durF)
                                    .roundToLong()
                                    .coerceIn(0L, curTotalTimelineFrames)
                            },
                            onDrag = { change, dragAmount ->
                                if (curTool == FairlightEditTool.RANGE) {
                                    change.consume()
                                    val w = size.width.coerceAtLeast(1).toFloat()
                                    if (change.position.x.isFinite() && w > 0f) {
                                        val durF = curClip.durationFrames.coerceAtLeast(1L).toDouble()
                                        val curF = (curClip.recordStartFrame.toDouble() + (change.position.x / w).toDouble() * durF)
                                            .roundToLong()
                                            .coerceIn(0L, curTotalTimelineFrames)
                                        curOnSweepRange(rangeAnchorFrame, curF)
                                    }
                                    return@detectDragGestures
                                }
                                if (curLocked) return@detectDragGestures
                                change.consume()
                                val coords = headerCoords
                                val dx = if (coords != null && lastRootX.isFinite()) {
                                    val curRoot = coords.localToRoot(change.position)
                                    val d = curRoot.x - lastRootX
                                    lastRootX = curRoot.x
                                    d
                                } else dragAmount.x
                                if (!dx.isFinite()) return@detectDragGestures
                                accumPx += dx
                                val stepPx = curPxPerFrame
                                val rawFrames = accumPx / stepPx
                                if (rawFrames.isFinite()) {
                                    val deltaFrames = rawFrames.roundToLong()
                                    if (deltaFrames != 0L) {
                                        accumPx -= deltaFrames * stepPx
                                        curOnMoveDelta(deltaFrames)
                                    }
                                }
                            }
                        )
                    }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    Text(
                        text = clip.name,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (clip.properties.elasticWaveEnabled) {
                        Text("EW", fontSize = 7.sp, fontWeight = FontWeight.Bold, color = ResolveColors.FairlightEqCyan)
                    }
                }
                Text(
                    text = "%+.1f dB".format(Locale.US, gainDb),
                    fontSize = 8.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.AudioWaveform
                )
            }

            // Stereo Waveform + Blade [B] Click-Position Split + Alt+Click / Pencil [P] Freehand Gain Keyframes + Range Ducking
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onGloballyPositioned { bodyCoords = it }
                    .pointerInput(Unit) {
                        var lastKfTapTimeMs = 0L
                        var lastKfTapFrame = -1L
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                            curOnSelect()
                            val isAlt = currentEvent.keyboardModifiers.isAltPressed
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val durF = curClip.durationFrames.coerceAtLeast(1L)

                            if (curTool == FairlightEditTool.BLADE) {
                                down.consume()
                                var movedTooFar = false
                                var releaseX = down.position.x
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    releaseX = ch.position.x
                                    if (hypot(ch.position.x - down.position.x, ch.position.y - down.position.y) > 10.dp.toPx()) {
                                        movedTooFar = true
                                    }
                                    if (!ch.pressed) break
                                    ch.consume()
                                }
                                if (!movedTooFar && !curLocked) {
                                    curOnBladeAtClipFraction((releaseX / w).coerceIn(0f, 1f))
                                }
                                return@awaitEachGesture
                            }

                            if (curLocked && curTool != FairlightEditTool.RANGE) return@awaitEachGesture

                            // Check if user hit an existing intra-clip audioVolumeDb keyframe diamond OR Alt+Clicked / Pencil
                            var hitKfIndex = -1
                            var minDist = 16.dp.toPx()
                            if (curTool != FairlightEditTool.RANGE) {
                                curVolKfs.forEachIndexed { idx, kf ->
                                    val kx = (kf.frameOffset.toFloat() / durF.toFloat()).coerceIn(0f, 1f) * w
                                    val ky = dbToNormY((curGainDb + kf.value).coerceIn(-30f, 24f)) * h
                                    val d = hypot(down.position.x - kx, down.position.y - ky)
                                    if (d < minDist) {
                                        minDist = d
                                        hitKfIndex = idx
                                    }
                                }
                            }

                            if (!curLocked && curTool != FairlightEditTool.RANGE && (isAlt || curTool == FairlightEditTool.PENCIL || hitKfIndex >= 0)) {
                                down.consume()
                                val nowMs = System.currentTimeMillis()
                                val initLocalF = ((down.position.x / w) * durF.toFloat()).roundToLong().coerceIn(0L, durF)
                                val initDb = (normYToDb(down.position.y / h) - curGainDb).coerceIn(-60f, 24f)

                                // Double-tapping an existing keyframe diamond deletes it!
                                if (hitKfIndex >= 0 && !isAlt) {
                                    val hitFrame = curVolKfs[hitKfIndex].frameOffset
                                    if (nowMs - lastKfTapTimeMs <= 360L && abs(hitFrame - lastKfTapFrame) <= max(2L, durF / 30L)) {
                                        curOnMutateClip("Deleted Clip Gain Keyframe") { c ->
                                            val existing = (c.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: c.keyframes["volumeDb"]).orEmpty()
                                            val nextPts = existing.filterNot { it.frameOffset == hitFrame }
                                            val nextMap = LinkedHashMap(c.keyframes)
                                            if (nextPts.isEmpty()) {
                                                nextMap.remove("audioVolumeDb")
                                            } else {
                                                nextMap["audioVolumeDb"] = nextPts
                                            }
                                            nextMap.remove("volumeDb")
                                            c.copy(keyframes = nextMap)
                                        }
                                        lastKfTapTimeMs = 0L
                                        lastKfTapFrame = -1L
                                        return@awaitEachGesture
                                    }
                                }

                                val isFreehandPencil = curTool == FairlightEditTool.PENCIL && !isAlt
                                var lastSampledPencilFrame = initLocalF
                                if (hitKfIndex < 0) {
                                    curOnMutateClip("Added Clip Gain Keyframe") { c ->
                                        val existing = (c.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: c.keyframes["volumeDb"]).orEmpty()
                                        val filtered = existing.filterNot { it.frameOffset == initLocalF }
                                        val nextPts = (filtered + KeyframePoint(frameOffset = initLocalF, value = initDb)).sortedBy { it.frameOffset }
                                        val nextMap = LinkedHashMap(c.keyframes)
                                        nextMap["audioVolumeDb"] = nextPts
                                        nextMap.remove("volumeDb")
                                        c.copy(keyframes = nextMap)
                                    }
                                }
                                var movedDuringKfGesture = false
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    if (hypot(ch.position.x - down.position.x, ch.position.y - down.position.y) > 4.dp.toPx()) {
                                        movedDuringKfGesture = true
                                    }
                                    ch.consume()
                                    val lf = ((ch.position.x / w) * durF.toFloat()).roundToLong().coerceIn(0L, durF)
                                    val dbVal = (normYToDb(ch.position.y / h) - curGainDb).coerceIn(-60f, 24f)
                                    if (isFreehandPencil && movedDuringKfGesture) {
                                        val frameStep = 3L // Freehand multi-point gain curve sampled every ~3 frames!
                                        if (abs(lf - lastSampledPencilFrame) >= frameStep) {
                                            val sweepLo = min(lastSampledPencilFrame, lf)
                                            val sweepHi = max(lastSampledPencilFrame, lf)
                                            lastSampledPencilFrame = lf
                                            curOnMutateClip(null) { c ->
                                                val existing = (c.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: c.keyframes["volumeDb"]).orEmpty()
                                                val kept = existing.filter { pt ->
                                                    pt.frameOffset <= sweepLo || pt.frameOffset > sweepHi
                                                }.filterNot { it.frameOffset == lf }
                                                val nextPts = (kept + KeyframePoint(frameOffset = lf, value = dbVal)).sortedBy { it.frameOffset }
                                                val nextMap = LinkedHashMap(c.keyframes)
                                                nextMap["audioVolumeDb"] = nextPts
                                                nextMap.remove("volumeDb")
                                                c.copy(keyframes = nextMap)
                                            }
                                        } else {
                                            curOnMutateClip(null) { c ->
                                                val existing = (c.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: c.keyframes["volumeDb"]).orEmpty()
                                                val updated = existing.map { pt ->
                                                    if (pt.frameOffset == lastSampledPencilFrame) pt.copy(value = dbVal) else pt
                                                }
                                                val nextMap = LinkedHashMap(c.keyframes)
                                                nextMap["audioVolumeDb"] = updated
                                                nextMap.remove("volumeDb")
                                                c.copy(keyframes = nextMap)
                                            }
                                        }
                                    } else {
                                        curOnMutateClip(null) { c ->
                                            val list = (c.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: c.keyframes["volumeDb"])
                                                .orEmpty()
                                                .sortedBy { it.frameOffset }
                                                .toMutableList()
                                            val idxToMove = if (hitKfIndex in list.indices) {
                                                hitKfIndex
                                            } else {
                                                list.indexOfFirst { abs(it.frameOffset - lf) <= max(2L, durF / 40L) }
                                            }
                                            if (idxToMove in list.indices) {
                                                list[idxToMove] = list[idxToMove].copy(frameOffset = lf, value = dbVal)
                                                val sorted = list.sortedBy { it.frameOffset }
                                                hitKfIndex = sorted.indexOfFirst { it.frameOffset == lf && it.value == dbVal }.coerceAtLeast(0)
                                                val nextMap = LinkedHashMap(c.keyframes)
                                                nextMap["audioVolumeDb"] = sorted
                                                nextMap.remove("volumeDb")
                                                c.copy(keyframes = nextMap)
                                            } else c
                                        }
                                    }
                                }
                                if (!movedDuringKfGesture && hitKfIndex >= 0) {
                                    lastKfTapTimeMs = nowMs
                                    lastKfTapFrame = curVolKfs.getOrNull(hitKfIndex)?.frameOffset ?: initLocalF
                                } else {
                                    lastKfTapTimeMs = 0L
                                    lastKfTapFrame = -1L
                                }
                                return@awaitEachGesture
                            }

                            // Evaluate active Range Selection overlap for 4-keyframe bounded ducking OR Range sweep
                            val downTimelineFrame = (curClip.recordStartFrame.toDouble() + (down.position.x / w).toDouble() * durF.toDouble())
                                .roundToLong()
                                .coerceIn(0L, curTotalTimelineFrames)
                            val activeRange = curRangeSelection?.takeIf {
                                it.endFrame > it.startFrame && it.matchesTrackIndex(curClip.trackIndex)
                            }
                            val ovStart = activeRange?.let { max(it.startFrame, curClip.recordStartFrame) } ?: 0L
                            val ovEnd = activeRange?.let { min(it.endFrame, curClip.recordEndFrame) } ?: 0L
                            val hasRangeOverlap = activeRange != null && ovEnd > ovStart
                            val downInRange = hasRangeOverlap && downTimelineFrame in (ovStart - 3L)..(ovEnd + 3L)

                            val relStart = (ovStart - curClip.recordStartFrame).coerceIn(0L, durF)
                            val relEnd = (ovEnd - curClip.recordStartFrame).coerceIn(relStart, durF)
                            val rampFrames = minOf(6L, (relEnd - relStart) / 2L).coerceAtLeast(1L)
                            val outerLeft = (relStart - rampFrames).coerceAtLeast(0L)
                            val outerRight = (relEnd + rampFrames).coerceAtMost(durF)

                            val initialKfs = curVolKfs
                            val outsideKfs = initialKfs.filter { it.frameOffset < outerLeft || it.frameOffset > outerRight }
                            val leftBaseDb = evaluateClipVolumeDbAtLocalFrame(outsideKfs, outerLeft, 0f)
                            val rightBaseDb = evaluateClipVolumeDbAtLocalFrame(outsideKfs, outerRight, 0f)
                            val midLocal = (relStart + relEnd) / 2L
                            val initialDuckBaseDb = evaluateClipVolumeDbAtLocalFrame(initialKfs, midLocal, 0f)
                            var accumDuckDeltaDb = 0f

                            var dragMode = "UNDECIDED"
                            val startRoot = bodyCoords?.localToRoot(down.position) ?: down.position
                            var lastRoot = startRoot
                            var accumMovePx = 0f
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    val coords = bodyCoords
                                    val curRoot = coords?.localToRoot(ch.position) ?: ch.position
                                    val dx = curRoot.x - lastRoot.x
                                    val dy = curRoot.y - lastRoot.y
                                    lastRoot = curRoot
                                    if (!dx.isFinite() || !dy.isFinite()) continue
                                    if (dragMode == "UNDECIDED") {
                                        val totalDx = abs(curRoot.x - startRoot.x)
                                        val totalDy = abs(curRoot.y - startRoot.y)
                                        if (totalDx < 3f && totalDy < 3f) continue
                                        dragMode = if (totalDy > totalDx * 1.15f) {
                                            if (!curLocked && downInRange) "RANGE_DUCK" else "GAIN"
                                        } else {
                                            if (curTool == FairlightEditTool.RANGE) "RANGE_SWEEP" else "MOVE"
                                        }
                                    }
                                    ch.consume()
                                    when (dragMode) {
                                        "RANGE_SWEEP" -> {
                                            if (ch.position.x.isFinite() && w > 0f) {
                                                val curF = (curClip.recordStartFrame.toDouble() + (ch.position.x / w).toDouble() * durF.toDouble())
                                                    .roundToLong()
                                                    .coerceIn(0L, curTotalTimelineFrames)
                                                curOnSweepRange(downTimelineFrame, curF)
                                            }
                                        }
                                        "RANGE_DUCK" -> {
                                            if (!curLocked) {
                                                val stepDb = (-dy / h) * 42f
                                                if (stepDb.isFinite()) {
                                                    accumDuckDeltaDb += stepDb
                                                    val duckedDb = (initialDuckBaseDb + accumDuckDeltaDb).coerceIn(-60f, 20f)
                                                    rangeDuckTooltipDb = duckedDb
                                                    curOnMutateClip(null) { c ->
                                                        val existing = (c.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: c.keyframes["volumeDb"]).orEmpty()
                                                        // Preserve keyframes outside [outerLeft .. outerRight] and replace intermediate keyframes inside range
                                                        val kept = existing.filter { it.frameOffset < outerLeft || it.frameOffset > outerRight }
                                                        val bounded4 = buildList {
                                                            if (outerLeft < relStart) {
                                                                add(KeyframePoint(frameOffset = outerLeft, value = leftBaseDb))
                                                            }
                                                            add(KeyframePoint(frameOffset = relStart, value = duckedDb))
                                                            if (relEnd > relStart) {
                                                                add(KeyframePoint(frameOffset = relEnd, value = duckedDb))
                                                            }
                                                            if (outerRight > relEnd) {
                                                                add(KeyframePoint(frameOffset = outerRight, value = rightBaseDb))
                                                            }
                                                        }
                                                        val merged = (kept + bounded4).sortedBy { it.frameOffset }
                                                        val nextMap = LinkedHashMap(c.keyframes)
                                                        nextMap["audioVolumeDb"] = merged
                                                        nextMap.remove("volumeDb")
                                                        c.copy(keyframes = nextMap)
                                                    }
                                                }
                                            }
                                        }
                                        "GAIN" -> {
                                            if (!curLocked) {
                                                val deltaDb = (-dy / h) * 42f
                                                if (deltaDb.isFinite()) {
                                                    val targetDb = (curGainDb + deltaDb).coerceIn(-60f, 24f)
                                                    curOnMutateClip(null) { c ->
                                                        c.copy(properties = c.properties.copy(audioVolumeDb = targetDb))
                                                    }
                                                }
                                            }
                                        }
                                        else -> {
                                            if (!curLocked && curTool != FairlightEditTool.RANGE) {
                                                accumMovePx += dx
                                                val stepPx = curPxPerFrame
                                                val rawFrames = accumMovePx / stepPx
                                                if (rawFrames.isFinite()) {
                                                    val deltaFrames = rawFrames.roundToLong()
                                                    if (deltaFrames != 0L) {
                                                        accumPxGuard(deltaFrames, stepPx).let { accumMovePx -= it }
                                                        curOnMoveDelta(deltaFrames)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } finally {
                                rangeDuckTooltipDb = null
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.width <= 2f || size.height <= 2f) return@Canvas
                    val midY = size.height * 0.5f
                    val bars = (size.width / 3f).toInt().coerceIn(8, 1200)
                    val durFrames = clip.durationFrames.coerceAtLeast(1L).toFloat()
                    val fadeInPx = ((fadeIn.toFloat() / durFrames) * size.width).coerceIn(0f, size.width)
                    val fadeOutPx = ((fadeOut.toFloat() / durFrames) * size.width).coerceIn(0f, size.width)

                    for (i in 0 until bars) {
                        val x = (i.toFloat() / bars.toFloat()) * size.width
                        val amp = AudioWaveformCache.sampleClipBarHeight(
                            envelope = envelope,
                            clip = clip,
                            mediaItem = mediaItem,
                            barIndex = i,
                            totalBars = bars,
                            timelineFps = fps
                        )
                        val h = (amp * size.height * 0.46f).coerceIn(0.8f, size.height * 0.48f)
                        drawLine(
                            color = ResolveColors.AudioWaveform,
                            start = Offset(x, midY - h),
                            end = Offset(x, midY + h),
                            strokeWidth = 2f
                        )
                    }

                    // True Curved Fade-In Envelope (`LINEAR` / `EQUAL_POWER` / `S_CURVE`)
                    if (fadeInPx > 2f) {
                        val shadePath = Path().apply { moveTo(0f, 0f); lineTo(fadeInPx, 0f) }
                        val strokePath = Path()
                        val steps = 20
                        for (s in steps downTo 0) {
                            val u = s.toFloat() / steps.toFloat()
                            val env = TimelineAudioMixer.evaluateFadeEnvelope(u.toDouble(), fadeInCurve)
                            val x = u * fadeInPx
                            val y = (1f - env) * size.height
                            shadePath.lineTo(x, y)
                        }
                        shadePath.close()
                        for (s in 0..steps) {
                            val u = s.toFloat() / steps.toFloat()
                            val env = TimelineAudioMixer.evaluateFadeEnvelope(u.toDouble(), fadeInCurve)
                            val x = u * fadeInPx
                            val y = (1f - env) * size.height
                            if (s == 0) strokePath.moveTo(x, y) else strokePath.lineTo(x, y)
                        }
                        drawPath(shadePath, Color(0x66000000))
                        drawPath(strokePath, Color.White, style = Stroke(width = 1.5f))
                    }

                    // True Curved Fade-Out Envelope (`LINEAR` / `EQUAL_POWER` / `S_CURVE`)
                    if (fadeOutPx > 2f) {
                        val xStart = (size.width - fadeOutPx).coerceAtLeast(0f)
                        val shadePath = Path().apply { moveTo(xStart, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height) }
                        val strokePath = Path()
                        val steps = 20
                        for (s in steps downTo 0) {
                            val u = s.toFloat() / steps.toFloat()
                            val rem = 1.0 - u.toDouble()
                            val env = TimelineAudioMixer.evaluateFadeEnvelope(rem, fadeOutCurve)
                            val x = xStart + u * fadeOutPx
                            val y = (1f - env) * size.height
                            shadePath.lineTo(x, y)
                        }
                        shadePath.close()
                        for (s in 0..steps) {
                            val u = s.toFloat() / steps.toFloat()
                            val rem = 1.0 - u.toDouble()
                            val env = TimelineAudioMixer.evaluateFadeEnvelope(rem, fadeOutCurve)
                            val x = xStart + u * fadeOutPx
                            val y = (1f - env) * size.height
                            if (s == 0) strokePath.moveTo(x, y) else strokePath.lineTo(x, y)
                        }
                        drawPath(shadePath, Color(0x66000000))
                        drawPath(strokePath, Color.White, style = Stroke(width = 1.5f))
                    }

                    // Intra-Clip Gain Keyframes Polyline (offset relative to base `gainDb`) OR Flat Clip Gain Line
                    if (volKeyframes.isNotEmpty()) {
                        val kfPath = Path()
                        val firstY = dbToNormY((gainDb + volKeyframes.first().value).coerceIn(-30f, 24f)) * size.height
                        kfPath.moveTo(0f, firstY)
                        volKeyframes.forEach { kf ->
                            val kx = (kf.frameOffset.toFloat() / durFrames).coerceIn(0f, 1f) * size.width
                            val ky = dbToNormY((gainDb + kf.value).coerceIn(-30f, 24f)) * size.height
                            kfPath.lineTo(kx, ky)
                        }
                        val lastY = dbToNormY((gainDb + volKeyframes.last().value).coerceIn(-30f, 24f)) * size.height
                        kfPath.lineTo(size.width, lastY)
                        drawPath(kfPath, ResolveColors.FairlightFxAmber, style = Stroke(width = 2.0f))

                        volKeyframes.forEach { kf ->
                            val kx = (kf.frameOffset.toFloat() / durFrames).coerceIn(0f, 1f) * size.width
                            val ky = dbToNormY((gainDb + kf.value).coerceIn(-30f, 24f)) * size.height
                            val diamond = Path().apply {
                                moveTo(kx, ky - 4.5f)
                                lineTo(kx + 4.5f, ky)
                                lineTo(kx, ky + 4.5f)
                                lineTo(kx - 4.5f, ky)
                                close()
                            }
                            drawPath(diamond, Color.White)
                            drawCircle(ResolveColors.CoralRed, radius = 2.2f, center = Offset(kx, ky))
                        }
                    } else {
                        val gainY = dbToNormY(gainDb) * size.height
                        drawLine(
                            color = if (abs(gainDb) > 0.05f) ResolveColors.FairlightFxAmber else Color.White,
                            start = Offset(0f, gainY),
                            end = Offset(size.width, gainY),
                            strokeWidth = 1.8f
                        )
                    }
                }

                val fairlightTrimCursor = remember { PointerIcon(android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW) }
                var hoverLeftEdge by remember { mutableStateOf(false) }
                var hoverRightEdge by remember { mutableStateOf(false) }
                var hoverFadeIn by remember { mutableStateOf(false) }
                var hoverFadeOut by remember { mutableStateOf(false) }

                if (activeTool != FairlightEditTool.RANGE) {
                    // Left 12dp Edge Trim Handle (`pointerInput(Unit)` + `rememberUpdatedState` + `↔` hover cursor)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(top = 14.dp)
                            .width(12.dp)
                            .fillMaxHeight()
                            .pointerHoverIcon(fairlightTrimCursor)
                            .onGloballyPositioned { leftEdgeCoords = it }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                        when (ev.type) {
                                            PointerEventType.Enter, PointerEventType.Move, PointerEventType.Press -> hoverLeftEdge = true
                                            PointerEventType.Exit -> hoverLeftEdge = false
                                            else -> Unit
                                        }
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                var lastRootX = Float.NaN
                                var accumPx = 0f
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        curOnSelect()
                                        val root = leftEdgeCoords?.localToRoot(startOffset) ?: startOffset
                                        lastRootX = root.x
                                        accumPx = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        if (curLocked) return@detectDragGestures
                                        change.consume()
                                        val coords = leftEdgeCoords
                                        val dx = if (coords != null && lastRootX.isFinite()) {
                                            val curRoot = coords.localToRoot(change.position)
                                            val d = curRoot.x - lastRootX
                                            lastRootX = curRoot.x
                                            d
                                        } else dragAmount.x
                                        if (!dx.isFinite()) return@detectDragGestures
                                        accumPx += dx
                                        val stepPx = curPxPerFrame
                                        val rawFrames = accumPx / stepPx
                                        if (rawFrames.isFinite()) {
                                            val deltaFrames = rawFrames.roundToLong()
                                            if (deltaFrames != 0L) {
                                                accumPx -= deltaFrames * stepPx
                                                curOnTrimLeftDelta(deltaFrames)
                                            }
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (isSelected || hoverLeftEdge) {
                            val atHeadLimit = TimelineEditEngine.hasZeroHeadHandle(clip)
                            val bracketColor = when {
                                hoverLeftEdge && atHeadLimit -> Color(0xFFFF453A)
                                hoverLeftEdge -> Color(0xFF2EE66B)
                                else -> Color.White.copy(alpha = 0.78f)
                            }
                            Box(
                                modifier = Modifier
                                    .padding(start = 1.dp)
                                    .width(if (hoverLeftEdge) 3.dp else 2.dp)
                                    .fillMaxHeight(if (hoverLeftEdge) 0.92f else 0.65f)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(bracketColor)
                            )
                        }
                    }

                    // Right 12dp Edge Trim Handle (`pointerInput(Unit)` + `rememberUpdatedState` + `↔` hover cursor)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(top = 14.dp)
                            .width(12.dp)
                            .fillMaxHeight()
                            .pointerHoverIcon(fairlightTrimCursor)
                            .onGloballyPositioned { rightEdgeCoords = it }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                        when (ev.type) {
                                            PointerEventType.Enter, PointerEventType.Move, PointerEventType.Press -> hoverRightEdge = true
                                            PointerEventType.Exit -> hoverRightEdge = false
                                            else -> Unit
                                        }
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                var lastRootX = Float.NaN
                                var accumPx = 0f
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        curOnSelect()
                                        val root = rightEdgeCoords?.localToRoot(startOffset) ?: startOffset
                                        lastRootX = root.x
                                        accumPx = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        if (curLocked) return@detectDragGestures
                                        change.consume()
                                        val coords = rightEdgeCoords
                                        val dx = if (coords != null && lastRootX.isFinite()) {
                                            val curRoot = coords.localToRoot(change.position)
                                            val d = curRoot.x - lastRootX
                                            lastRootX = curRoot.x
                                            d
                                        } else dragAmount.x
                                        if (!dx.isFinite()) return@detectDragGestures
                                        accumPx += dx
                                        val stepPx = curPxPerFrame
                                        val rawFrames = accumPx / stepPx
                                        if (rawFrames.isFinite()) {
                                            val deltaFrames = rawFrames.roundToLong()
                                            if (deltaFrames != 0L) {
                                                accumPx -= deltaFrames * stepPx
                                                curOnTrimRightDelta(deltaFrames)
                                            }
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        if (isSelected || hoverRightEdge) {
                            val atTailLimit = TimelineEditEngine.hasZeroTailHandle(clip)
                            val bracketColor = when {
                                hoverRightEdge && atTailLimit -> Color(0xFFFF453A)
                                hoverRightEdge -> Color(0xFF2EE66B)
                                else -> Color.White.copy(alpha = 0.78f)
                            }
                            Box(
                                modifier = Modifier
                                    .padding(end = 1.dp)
                                    .width(if (hoverRightEdge) 3.dp else 2.dp)
                                    .fillMaxHeight(if (hoverRightEdge) 0.92f else 0.65f)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(bracketColor)
                            )
                        }
                    }

                    // Top-Left Interactive Fade-In Corner Handle (`pointerInput(Unit)` + `rememberUpdatedState` + `↔` hover cursor)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(2.dp)
                            .size(if (hoverFadeIn) 11.dp else 10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (hoverFadeIn) Color(0xFF5FC9F8) else Color(0xCCFFFFFF))
                            .pointerHoverIcon(fairlightTrimCursor)
                            .onGloballyPositioned { fadeInCoords = it }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                        when (ev.type) {
                                            PointerEventType.Enter, PointerEventType.Move, PointerEventType.Press -> hoverFadeIn = true
                                            PointerEventType.Exit -> hoverFadeIn = false
                                            else -> Unit
                                        }
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                var lastRootX = Float.NaN
                                var accumPx = 0f
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        val root = fadeInCoords?.localToRoot(startOffset) ?: startOffset
                                        lastRootX = root.x
                                        accumPx = 0f
                                    },
                                    onDrag = { change, drag ->
                                        if (curLocked) return@detectDragGestures
                                        change.consume()
                                        val coords = fadeInCoords
                                        val dx = if (coords != null && lastRootX.isFinite()) {
                                            val curRoot = coords.localToRoot(change.position)
                                            val d = curRoot.x - lastRootX
                                            lastRootX = curRoot.x
                                            d
                                        } else drag.x
                                        if (!dx.isFinite()) return@detectDragGestures
                                        accumPx += dx
                                        val stepPx = curPxPerFrame
                                        val rawFrames = accumPx / stepPx
                                        if (rawFrames.isFinite()) {
                                            val deltaFrames = rawFrames.roundToLong()
                                            if (deltaFrames != 0L) {
                                                accumPx -= deltaFrames * stepPx
                                                val maxFadeIn = (curClip.durationFrames - curFadeOut).coerceAtLeast(0L)
                                                val nextIn = (curFadeIn + deltaFrames).coerceIn(0L, maxFadeIn)
                                                curOnMutateClip(null) { c ->
                                                    c.copy(properties = c.properties.copy(fadeInFrames = nextIn))
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                    )

                    // Top-Right Interactive Fade-Out Corner Handle (`pointerInput(Unit)` + `rememberUpdatedState` + `↔` hover cursor)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(if (hoverFadeOut) 11.dp else 10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (hoverFadeOut) Color(0xFF5FC9F8) else Color(0xCCFFFFFF))
                            .pointerHoverIcon(fairlightTrimCursor)
                            .onGloballyPositioned { fadeOutCoords = it }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                        when (ev.type) {
                                            PointerEventType.Enter, PointerEventType.Move, PointerEventType.Press -> hoverFadeOut = true
                                            PointerEventType.Exit -> hoverFadeOut = false
                                            else -> Unit
                                        }
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                var lastRootX = Float.NaN
                                var accumPx = 0f
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        val root = fadeOutCoords?.localToRoot(startOffset) ?: startOffset
                                        lastRootX = root.x
                                        accumPx = 0f
                                    },
                                    onDrag = { change, drag ->
                                        if (curLocked) return@detectDragGestures
                                        change.consume()
                                        val coords = fadeOutCoords
                                        val dx = if (coords != null && lastRootX.isFinite()) {
                                            val curRoot = coords.localToRoot(change.position)
                                            val d = curRoot.x - lastRootX
                                            lastRootX = curRoot.x
                                            d
                                        } else drag.x
                                        if (!dx.isFinite()) return@detectDragGestures
                                        accumPx -= dx
                                        val stepPx = curPxPerFrame
                                        val rawFrames = accumPx / stepPx
                                        if (rawFrames.isFinite()) {
                                            val deltaFrames = rawFrames.roundToLong()
                                            if (deltaFrames != 0L) {
                                                accumPx -= deltaFrames * stepPx
                                                val maxFadeOut = (curClip.durationFrames - curFadeIn).coerceAtLeast(0L)
                                                val nextOut = (curFadeOut + deltaFrames).coerceIn(0L, maxFadeOut)
                                                curOnMutateClip(null) { c ->
                                                    c.copy(properties = c.properties.copy(fadeOutFrames = nextOut))
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                    )
                }

                // Live 4-Keyframe Bounded Ducking Tooltip (`"-12.0 dB (Range)"`)
                val liveDuckDb = rangeDuckTooltipDb
                if (liveDuckDb != null) {
                    val tipLabel = if (abs(liveDuckDb) < 0.05f) {
                        "0.0 dB (Range)"
                    } else {
                        "%+.1f dB (Range)".format(Locale.US, liveDuckDb)
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 3.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xEB0B1826))
                            .border(0.8.dp, Color(0xFF38BDF8), RoundedCornerShape(3.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = tipLabel,
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF7DD3FC)
                        )
                    }
                }
            }
        }

        ResolveCursorContextMenu(
            expanded = contextMenuOpen,
            cursorOffsetPx = contextMenuOffset,
            onDismissRequest = { contextMenuOpen = false },
            items = buildList {
                if (rangeSelection != null && rangeSelection.endFrame > rangeSelection.startFrame) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Delete Range",
                            shortcut = "Backspace",
                            onClick = { onDeleteRange(false) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Ripple Delete Range",
                            shortcut = "Shift+Backspace",
                            isDividerAfter = true,
                            onClick = { onDeleteRange(true) }
                        )
                    )
                }
                add(
                    ResolveContextMenuEntry(
                        label = "Cut",
                        shortcut = "Ctrl+X",
                        enabled = !trackLocked,
                        onClick = onCutClip
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Copy",
                        shortcut = "Ctrl+C",
                        onClick = onCopyClip
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Paste",
                        shortcut = "Ctrl+V",
                        enabled = canPasteClipboard && !trackLocked,
                        isDividerAfter = true,
                        onClick = onPasteAtPlayhead
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Enable Clip",
                        shortcut = "D",
                        isChecked = clip.enabled,
                        onClick = {
                            onMutateClip("${if (!clip.enabled) "Enabled" else "Disabled"} '${clip.name}'") { c ->
                                c.copy(enabled = !c.enabled)
                            }
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Clip Attributes...",
                        onClick = onOpenClipAttributes
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Change Clip Speed...",
                        shortcut = "R",
                        onClick = onOpenChangeClipSpeed
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Retime Controls",
                        shortcut = "Ctrl+R",
                        isChecked = clip.showRetimeControls,
                        isDividerAfter = true,
                        onClick = {
                            onMutateClip("${if (!clip.showRetimeControls) "Shown" else "Hidden"} Retime Controls on '${clip.name}'") { c ->
                                c.copy(showRetimeControls = !c.showRetimeControls)
                            }
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Normalize Audio Levels...",
                        onClick = onNormalize
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Bounce Clip to Files...",
                        isDividerAfter = true,
                        onClick = onBounceClipToFiles
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Add Gain Keyframe at Playhead",
                        shortcut = "Alt+Click",
                        onClick = {
                            val localF = (playheadFrame - clip.recordStartFrame).coerceIn(0L, clip.durationFrames)
                            onMutateClip("Added Clip Gain Keyframe") { c ->
                                val basePts = (c.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() } ?: c.keyframes["volumeDb"]).orEmpty()
                                val curOffsetDb = evaluateClipVolumeDbAtLocalFrame(basePts, localF, 0f)
                                val pts = (basePts + KeyframePoint(localF, curOffsetDb)).sortedBy { it.frameOffset }
                                val nextMap = LinkedHashMap(c.keyframes)
                                nextMap["audioVolumeDb"] = pts
                                nextMap.remove("volumeDb")
                                c.copy(keyframes = nextMap)
                            }
                        }
                    )
                )
                if (volKeyframes.isNotEmpty()) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Clear Intra-Clip Gain Keyframes",
                            onClick = {
                                onMutateClip("Cleared Clip Gain Keyframes") { c ->
                                    val nextMap = LinkedHashMap(c.keyframes)
                                    nextMap.remove("volumeDb")
                                    nextMap.remove("audioVolumeDb")
                                    c.copy(keyframes = nextMap)
                                }
                            }
                        )
                    )
                }
                add(
                    ResolveContextMenuEntry(
                        label = "Reset Clip Gain (0.0 dB)",
                        onClick = {
                            onMutateClip("Reset Clip Gain") { c ->
                                c.copy(properties = c.properties.copy(audioVolumeDb = 0f))
                            }
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Fade In Shape",
                        children = listOf(
                            ResolveContextMenuEntry(
                                label = "Equal Power",
                                isChecked = fadeInCurve > 0.5f,
                                onClick = {
                                    onMutateClip("Set Equal-Power Fade-In Curve") { c ->
                                        c.copy(
                                            properties = c.properties.copy(
                                                fadeInFrames = max(c.properties.fadeInFrames, min(12L, c.durationFrames)),
                                                fadeInCurve = 1.0f
                                            )
                                        )
                                    }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "S-Curve",
                                isChecked = fadeInCurve < -0.5f,
                                onClick = {
                                    onMutateClip("Set S-Curve Fade-In Shape") { c ->
                                        c.copy(
                                            properties = c.properties.copy(
                                                fadeInFrames = max(c.properties.fadeInFrames, min(12L, c.durationFrames)),
                                                fadeInCurve = -1.0f
                                            )
                                        )
                                    }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Linear",
                                isChecked = abs(fadeInCurve) <= 0.5f,
                                onClick = {
                                    onMutateClip("Set Linear Fade-In Shape") { c ->
                                        c.copy(properties = c.properties.copy(fadeInCurve = 0f))
                                    }
                                }
                            )
                        )
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Fade Out Shape",
                        children = listOf(
                            ResolveContextMenuEntry(
                                label = "Equal Power",
                                isChecked = fadeOutCurve > 0.5f,
                                onClick = {
                                    onMutateClip("Set Equal-Power Fade-Out Curve") { c ->
                                        c.copy(
                                            properties = c.properties.copy(
                                                fadeOutFrames = max(c.properties.fadeOutFrames, min(12L, c.durationFrames)),
                                                fadeOutCurve = 1.0f
                                            )
                                        )
                                    }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "S-Curve",
                                isChecked = fadeOutCurve < -0.5f,
                                onClick = {
                                    onMutateClip("Set S-Curve Fade-Out Shape") { c ->
                                        c.copy(
                                            properties = c.properties.copy(
                                                fadeOutFrames = max(c.properties.fadeOutFrames, min(12L, c.durationFrames)),
                                                fadeOutCurve = -1.0f
                                            )
                                        )
                                    }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Linear",
                                isChecked = abs(fadeOutCurve) <= 0.5f,
                                onClick = {
                                    onMutateClip("Set Linear Fade-Out Shape") { c ->
                                        c.copy(properties = c.properties.copy(fadeOutCurve = 0f))
                                    }
                                }
                            )
                        )
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Elastic Wave",
                        isChecked = clip.properties.elasticWaveEnabled,
                        isDividerAfter = true,
                        onClick = {
                            onMutateClip("Toggled Elastic Wave") { c ->
                                c.copy(properties = c.properties.copy(elasticWaveEnabled = !c.properties.elasticWaveEnabled))
                            }
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Clip Color",
                        children = ResolveStandardClipColors.map { (colorName, swatch) ->
                            ResolveContextMenuEntry(
                                label = colorName,
                                swatchColor = swatch,
                                isChecked = clip.clipColor.equals(colorName, ignoreCase = true),
                                onClick = {
                                    onMutateClip("Clip Color: $colorName") { c -> c.copy(clipColor = colorName) }
                                }
                            )
                        } + ResolveContextMenuEntry(
                            label = "Clear Clip Color",
                            enabled = clip.clipColor.isNotBlank(),
                            onClick = {
                                onMutateClip("Cleared Clip Color") { c -> c.copy(clipColor = "") }
                            }
                        )
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Find in Media Pool",
                        enabled = clip.mediaPoolItemId != null,
                        isDividerAfter = true,
                        onClick = onFindInMediaPool
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Split Clip at Playhead",
                        shortcut = "Ctrl+\\",
                        enabled = !trackLocked,
                        onClick = onSplitAtPlayhead
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Ripple Delete",
                        shortcut = "Shift+Backspace",
                        enabled = !trackLocked,
                        onClick = onRippleDelete
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Delete Clip",
                        shortcut = "Backspace",
                        enabled = !trackLocked,
                        onClick = onDelete
                    )
                )
            }
        )
    }
}

internal fun accumPxGuard(deltaFrames: Long, stepPx: Float): Float = deltaFrames * stepPx
