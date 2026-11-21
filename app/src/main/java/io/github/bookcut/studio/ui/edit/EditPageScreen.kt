/**
 * BookCut Studio — Edit Page Root Workspace & Editorial Orchestrator (`EditPageScreen.kt`).
 *
 * Manages the top-level layout, Dynamic Trim (`W`) J/K/L shuttle loop, live 2-Up / 4-Up Viewer Trim HUD
 * builders, and unified pointer drop routing across the 7-Zone Timeline Viewer overlay and multi-track
 * NLE timeline lanes.
 *
 * 【日本語概要】
 * BookCut Studio — エディットページ・ルートワークスペース＆編集オーケストレーター (`EditPageScreen.kt`)。
 * マルチドック型ワークスペース配置、ダイナミックトリム (`W`) の J/K/L シャトル制御、2画面／4画面トリムHUD構築、
 * およびタイムラインビューアの7ゾーンドロップオーバーレイとマルチトラックレーン間のドラッグ＆ドロップ判定を統括します。
 */

package io.github.bookcut.studio.ui.edit

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TimelinePointerZoneKind
import io.github.bookcut.studio.engine.nle.TrackHoverHitResult
import io.github.bookcut.studio.engine.nle.TrimOperation
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import io.github.bookcut.studio.ui.viewer.ViewerTrimHudInfo
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Mutable root-coordinate geometry cache used to hit-test drag-and-drop payloads against the
 * Timeline Viewer 7-zone overlay and scrollable multi-track lanes.
 *
 * 【日本語】タイムラインビューアの7ゾーンドロップ領域およびスクロール可能な各トラックレーンのルート座標ヒットテスト状態を保持するキャッシュ。
 */
internal class TimelineDropHitState {
    var timelineBoundsInRoot: Rect? = null
    var timelineViewerBoundsInRoot: Rect? = null
    var lanesOriginInRoot: Offset = Offset.Zero
    var hScrollPx: Int = 0
    var vScrollPx: Int = 0
    var pxPerFrame: Float = 3.2f
    var orderedTracks: List<TimelineTrack> = emptyList()
    var subtitleLaneHeightPx: Float = 34f
    var regularLaneHeightPx: Float = 54f
    var inlineCurveHeightPx: Float = 92f
}

/**
 * Normalized rectangular drop zone within the Timeline Viewer for three-point / four-point NLE edits.
 *
 * 【日本語】タイムラインビューア上に表示される3点／4点編集用7ゾーンドロップ領域の正規化矩形定義。
 */
internal data class ViewerEditDropZone(
    val action: EditActionType,
    val title: String,
    val shortcut: String,
    val normalizedRect: Rect
)

internal val VIEWER_EDIT_DROP_ZONES = listOf(
    ViewerEditDropZone(EditActionType.INSERT_F9, "Insert", "F9", Rect(0.04f, 0.14f, 0.265f, 0.49f)),
    ViewerEditDropZone(EditActionType.OVERWRITE_F10, "Overwrite", "F10", Rect(0.28f, 0.14f, 0.505f, 0.49f)),
    ViewerEditDropZone(EditActionType.REPLACE_F11, "Replace", "F11", Rect(0.52f, 0.14f, 0.745f, 0.49f)),
    ViewerEditDropZone(EditActionType.FIT_TO_FILL_SHIFT_F11, "Fit to Fill", "Shift+F11", Rect(0.76f, 0.14f, 0.96f, 0.49f)),
    ViewerEditDropZone(EditActionType.PLACE_ON_TOP_F12, "Place on Top", "F12", Rect(0.06f, 0.53f, 0.35f, 0.88f)),
    ViewerEditDropZone(EditActionType.RIPPLE_OVERWRITE_SHIFT_F10, "Ripple Overwrite", "Shift+F10", Rect(0.365f, 0.53f, 0.655f, 0.88f)),
    ViewerEditDropZone(EditActionType.APPEND_AT_END_SHIFT_F12, "Append at End", "Shift+F12", Rect(0.67f, 0.53f, 0.94f, 0.88f))
)

/**
 * Resolves the active [ViewerEditDropZone] under [pointerInRoot] inside [viewerBounds], falling back
 * to the nearest zone centroid so drops anywhere inside the Timeline Viewer remain responsive.
 *
 * 【日本語】ポインタのルート座標からタイムラインビューア内の7ゾーンドロップ領域を判定します（隙間では最近傍ゾーン中心へフォールバック）。
 */
internal fun resolveViewerDropZone(viewerBounds: Rect, pointerInRoot: Offset): ViewerEditDropZone? {
    if (!viewerBounds.contains(pointerInRoot)) return null
    val w = viewerBounds.width.coerceAtLeast(1f)
    val h = viewerBounds.height.coerceAtLeast(1f)
    val nx = ((pointerInRoot.x - viewerBounds.left) / w).coerceIn(0f, 1f)
    val ny = ((pointerInRoot.y - viewerBounds.top) / h).coerceIn(0f, 1f)
    val normPt = Offset(nx, ny)
    return VIEWER_EDIT_DROP_ZONES.firstOrNull { it.normalizedRect.contains(normPt) }
        ?: VIEWER_EDIT_DROP_ZONES.minByOrNull { z ->
            val cx = (z.normalizedRect.left + z.normalizedRect.right) * 0.5f
            val cy = (z.normalizedRect.top + z.normalizedRect.bottom) * 0.5f
            (nx - cx) * (nx - cx) + (ny - cy) * (ny - cy)
        }
}

internal data class DuplicateClipGhost(
    val sourceClipId: String,
    val clipName: String,
    val trackType: TrackType,
    val targetTrackIndex: Int,
    val targetStartFrame: Long,
    val durationFrames: Long
)

internal data class TimelineMarqueeRect(
    val startX: Float,
    val startYInStack: Float,
    val currentX: Float,
    val currentYInStack: Float
)

internal data class RubberBandHudBadge(
    val xPx: Float,
    val yPx: Float,
    val label: String
)

internal fun clearSingleTrackRangeForOverwrite(
    clips: List<TimelineClip>,
    trackType: TrackType,
    trackIndex: Int,
    rangeStart: Long,
    rangeEnd: Long
): List<TimelineClip> {
    if (rangeEnd <= rangeStart) return clips
    return TimelineEditEngine.clearRangesPreservingLinks(
        clips = clips,
        ranges = listOf(Triple(trackType, trackIndex, rangeStart to rangeEnd))
    )
}

internal data class InlineCurveSpec(
    val label: String,
    val key: String,
    val minVal: Float,
    val maxVal: Float
) {
    fun toNormalized(raw: Float): Float {
        val span = (maxVal - minVal).takeIf { it > 0.0001f } ?: 1f
        return ((raw - minVal) / span).coerceIn(0f, 1f)
    }

    fun fromNormalized(norm: Float): Float {
        val n = norm.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        return (minVal + n * (maxVal - minVal)).coerceIn(minVal, maxVal)
    }
}

internal fun buildInlineCurveSpecs(tlW: Float, tlH: Float): List<InlineCurveSpec> = listOf(
    InlineCurveSpec("Retime Speed", "retimeSpeed", 0f, 800f),
    InlineCurveSpec("Opacity", "opacity", 0f, 100f),
    InlineCurveSpec("Zoom X", "zoomX", 0.1f, 4.0f),
    InlineCurveSpec("Zoom Y", "zoomY", 0.1f, 4.0f),
    InlineCurveSpec("Pos X", "positionX", -tlW, tlW),
    InlineCurveSpec("Pos Y", "positionY", -tlH, tlH),
    InlineCurveSpec("Rotation", "rotationAngle", -360f, 360f),
    InlineCurveSpec("Anchor X", "anchorX", -tlW, tlW),
    InlineCurveSpec("Anchor Y", "anchorY", -tlH, tlH),
    InlineCurveSpec("Pitch", "pitch", -1.5f, 1.5f),
    InlineCurveSpec("Yaw", "yaw", -1.5f, 1.5f),
    InlineCurveSpec("Crop L", "cropLeft", 0f, tlW),
    InlineCurveSpec("Crop R", "cropRight", 0f, tlW),
    InlineCurveSpec("Crop T", "cropTop", 0f, tlH),
    InlineCurveSpec("Crop B", "cropBottom", 0f, tlH),
    InlineCurveSpec("Vol dB", "audioVolumeDb", -60f, 24f)
)

internal val INLINE_CURVE_SPECS = buildInlineCurveSpecs(1920f, 1080f)

/**
 * Computes live 2-Up (Resize / Ripple / Roll) or 4-Up (Slip / Slide) frame comparison metadata
 * for the Timeline Viewer Trim HUD, resolving linked video partners during audio J/L-cut trims.
 *
 * 【日本語】リサイズ／リップル／ロール（2画面）およびスリップ／スライド（4画面）トリム中のリアルタイム比較フレーム情報（音声J/Lカット時のリンク映像参照を含む）を構築します。
 */
internal fun buildLiveTrimHudForClip(
    timeline: TimelineModel,
    postClip: TimelineClip,
    dragMode: String,
    deltaFrames: Long,
    mediaById: Map<String, MediaPoolItem>
): ViewerTrimHudInfo? {
    val videoRef: TimelineClip = when (postClip.trackType) {
        TrackType.VIDEO -> postClip
        TrackType.AUDIO -> {
            postClip.linkedClipId?.let { id -> timeline.clips.firstOrNull { it.id == id && it.trackType == TrackType.VIDEO } }
                ?: timeline.clips.firstOrNull {
                    it.trackType == TrackType.VIDEO && (
                        postClip.recordStartFrame in it.recordStartFrame..it.recordEndFrame ||
                            (postClip.recordEndFrame - 1L).coerceAtLeast(postClip.recordStartFrame) in it.recordStartFrame..it.recordEndFrame
                        )
                }
        }
        else -> null
    } ?: return null

    val sameEditedTrack = timeline.clips
        .filter { it.trackType == postClip.trackType && it.trackIndex == postClip.trackIndex && it.id != postClip.id }
        .sortedBy { it.recordStartFrame }
    val sameVideoTrack = timeline.clips
        .filter { it.trackType == TrackType.VIDEO && it.trackIndex == videoRef.trackIndex && it.id != videoRef.id }
        .sortedBy { it.recordStartFrame }

    val prevVideoClip: TimelineClip? = if (postClip.trackType == TrackType.VIDEO) {
        if (dragMode == "LEFT_RESIZE") {
            sameVideoTrack.lastOrNull { it.recordEndFrame == postClip.recordStartFrame }
        } else {
            sameVideoTrack.lastOrNull { it.recordEndFrame <= postClip.recordStartFrame }
        }
    } else {
        val prevAudio = if (dragMode == "LEFT_RESIZE") {
            sameEditedTrack.lastOrNull { it.recordEndFrame == postClip.recordStartFrame }
        } else {
            sameEditedTrack.lastOrNull { it.recordEndFrame <= postClip.recordStartFrame }
        }
        prevAudio?.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid && it.trackType == TrackType.VIDEO } }
            ?: if (dragMode == "LEFT_RESIZE") {
                sameVideoTrack.lastOrNull { postClip.recordStartFrame in (it.recordStartFrame + 1L)..it.recordEndFrame }
            } else {
                sameVideoTrack.lastOrNull { it.recordEndFrame <= videoRef.recordStartFrame }
            }
    }

    val nextVideoClip: TimelineClip? = if (postClip.trackType == TrackType.VIDEO) {
        if (dragMode == "RIGHT_RESIZE") {
            sameVideoTrack.firstOrNull { it.recordStartFrame == postClip.recordEndFrame }
        } else {
            sameVideoTrack.firstOrNull { it.recordStartFrame >= postClip.recordEndFrame }
        }
    } else {
        val nextAudio = if (dragMode == "RIGHT_RESIZE") {
            sameEditedTrack.firstOrNull { it.recordStartFrame == postClip.recordEndFrame }
        } else {
            sameEditedTrack.firstOrNull { it.recordStartFrame >= postClip.recordEndFrame }
        }
        nextAudio?.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid && it.trackType == TrackType.VIDEO } }
            ?: if (dragMode == "RIGHT_RESIZE") {
                sameVideoTrack.firstOrNull { postClip.recordEndFrame in it.recordStartFrame until it.recordEndFrame }
            } else {
                sameVideoTrack.firstOrNull { it.recordStartFrame >= videoRef.recordEndFrame }
            }
    }

    val selfItem = videoRef.mediaPoolItemId?.let { mediaById[it] }
    val prevItem = prevVideoClip?.mediaPoolItemId?.let { mediaById[it] }
    val nextItem = nextVideoClip?.mediaPoolItemId?.let { mediaById[it] }

    val inSampleFrame = postClip.recordStartFrame.coerceIn(
        videoRef.recordStartFrame,
        (videoRef.recordEndFrame - 1L).coerceAtLeast(videoRef.recordStartFrame)
    )
    val outSampleFrame = (postClip.recordEndFrame - 1L).coerceAtLeast(postClip.recordStartFrame).coerceIn(
        videoRef.recordStartFrame,
        (videoRef.recordEndFrame - 1L).coerceAtLeast(videoRef.recordStartFrame)
    )
    val selfInF = if (postClip.trackType == TrackType.VIDEO) {
        postClip.computeSourceFrameAt(postClip.recordStartFrame)
    } else {
        videoRef.computeSourceFrameAt(inSampleFrame)
    }
    val selfOutF = if (postClip.trackType == TrackType.VIDEO) {
        postClip.computeSourceFrameAt((postClip.recordEndFrame - 1L).coerceAtLeast(postClip.recordStartFrame))
    } else {
        videoRef.computeSourceFrameAt(outSampleFrame)
    }
    val prevOutF = prevVideoClip?.computeSourceFrameAt(
        (prevVideoClip.recordEndFrame - 1L).coerceAtLeast(prevVideoClip.recordStartFrame)
    ) ?: 0L
    val nextInF = nextVideoClip?.computeSourceFrameAt(nextVideoClip.recordStartFrame) ?: 0L
    val displaySelfName = postClip.name

    return when (dragMode) {
        "SLIP", "SLIDE" -> ViewerTrimHudInfo(
            modeLabel = if (dragMode == "SLIP") "Slip Clip" else "Slide Clip",
            deltaFrames = deltaFrames,
            prevClipItem = prevItem,
            prevClipName = prevVideoClip?.name,
            prevClipFrame = prevOutF,
            prevClipLabel = prevVideoClip?.name ?: "Gap / Black",
            clipInItem = selfItem,
            clipInName = videoRef.name,
            clipInFrame = selfInF,
            clipInLabel = "In: $displaySelfName",
            clipOutItem = selfItem,
            clipOutName = videoRef.name,
            clipOutFrame = selfOutF,
            clipOutLabel = "Out: $displaySelfName",
            nextClipItem = nextItem,
            nextClipName = nextVideoClip?.name,
            nextClipFrame = nextInF,
            nextClipLabel = nextVideoClip?.name ?: "Gap / Black",
            isFourUp = true
        )
        "LEFT_ROLL" -> ViewerTrimHudInfo(
            modeLabel = "Roll Trim",
            deltaFrames = deltaFrames,
            prevClipItem = prevItem,
            prevClipName = prevVideoClip?.name,
            prevClipFrame = prevOutF,
            prevClipLabel = if (prevVideoClip != null) "Out: ${prevVideoClip.name}" else "Gap / Black",
            nextClipItem = selfItem,
            nextClipName = videoRef.name,
            nextClipFrame = selfInF,
            nextClipLabel = "In: $displaySelfName",
            isFourUp = false
        )
        "RIGHT_ROLL" -> ViewerTrimHudInfo(
            modeLabel = "Roll Trim",
            deltaFrames = deltaFrames,
            prevClipItem = selfItem,
            prevClipName = videoRef.name,
            prevClipFrame = selfOutF,
            prevClipLabel = "Out: $displaySelfName",
            nextClipItem = nextItem,
            nextClipName = nextVideoClip?.name,
            nextClipFrame = nextInF,
            nextClipLabel = if (nextVideoClip != null) "In: ${nextVideoClip.name}" else "Gap / Black",
            isFourUp = false
        )
        "LEFT_RIPPLE", "LEFT_RESIZE" -> ViewerTrimHudInfo(
            modeLabel = if (dragMode == "LEFT_RIPPLE") "Ripple Trim In" else "Resize In",
            deltaFrames = deltaFrames,
            prevClipItem = prevItem,
            prevClipName = prevVideoClip?.name,
            prevClipFrame = prevOutF,
            prevClipLabel = prevVideoClip?.name ?: "Gap / Black",
            nextClipItem = selfItem,
            nextClipName = videoRef.name,
            nextClipFrame = selfInF,
            nextClipLabel = "In: $displaySelfName",
            isFourUp = false
        )
        else -> ViewerTrimHudInfo(
            modeLabel = if (dragMode == "RIGHT_RIPPLE") "Ripple Trim Out" else "Resize Out",
            deltaFrames = deltaFrames,
            prevClipItem = selfItem,
            prevClipName = videoRef.name,
            prevClipFrame = selfOutF,
            prevClipLabel = "Out: $displaySelfName",
            nextClipItem = nextItem,
            nextClipName = nextVideoClip?.name,
            nextClipFrame = nextInF,
            nextClipLabel = nextVideoClip?.name ?: "Gap / Black",
            isFourUp = false
        )
    }
}

/**
 * Builds live [ViewerTrimHudInfo] when trimming an active edit point (`Outgoing`, `Incoming`, or `Center Roll`).
 *
 * 【日本語】選択された編集点（アウト側・イン側・センターロール）のドラッグ／ダイナミックトリム中に表示するトリムHUD情報を生成します。
 */
internal fun buildLiveTrimHudForEditPoint(
    timeline: TimelineModel,
    editPoint: SelectedEditPoint,
    deltaFrames: Long,
    mediaById: Map<String, MediaPoolItem>
): ViewerTrimHudInfo? {
    val outClip = editPoint.outgoingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
    val inClip = editPoint.incomingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
    val anchorClip = when (editPoint.side) {
        EditPointSide.OUTGOING -> outClip ?: inClip
        EditPointSide.INCOMING -> inClip ?: outClip
        EditPointSide.ROLL -> inClip ?: outClip
    } ?: return null
    val mode = when (editPoint.side) {
        EditPointSide.ROLL -> if (inClip != null && anchorClip.id == inClip.id) "LEFT_ROLL" else "RIGHT_ROLL"
        EditPointSide.INCOMING -> "LEFT_RIPPLE"
        EditPointSide.OUTGOING -> "RIGHT_RIPPLE"
    }
    return buildLiveTrimHudForClip(
        timeline = timeline,
        postClip = anchorClip,
        dragMode = mode,
        deltaFrames = deltaFrames,
        mediaById = mediaById
    )?.copy(modeLabel = "Dynamic Trim (${editPoint.side.label})")
}

/**
 * BookCut Studio Page 4: Edit Page (Full Multi-Track Non-Linear Editor).
 *
 * Core editorial specifications:
 * - Source Viewer displays ungraded source frames, Audio Waveforms, Multicam 2x2/3x3 Angle Grid, or Source Tape.
 * - Timeline Viewer evaluates VFX + Color + Studio FX + Adjustment/Compound/Multicam clips (`Shift+D` bypass supported),
 *   plus 2-Up / 4-Up Roll/Slip/Slide Trim HUD, Zoom Presets (`Fit`..`400%`), Safe Area Guides, and Marker Annotations.
 * - Single Active Subtitle Track invariant enforced on `ST` tracks.
 * - Full 3-point / 4-point edit toolbar (`F9` Insert, `F10` Overwrite, `F11` Replace, `Shift+F11` Fit to Fill,
 *   `F12` Place on Top, `Shift+F10` Ripple Overwrite, `Shift+F12` Append), Selection/Trim/Dynamic Trim/Blade modes,
 *   Source Track Patching (`[V1]`, `[A1]`), Sync Lock (`⇄`), Auto-Select (`<>`), Compound Clip Breadcrumbs,
 *   Inline Keyframes (`[◇]`), Inline Keyframe Curve Drawer (`[∿]`), and Retime Controls (`Ctrl+R`).
 *
 * 【日本語】
 * BookCut Studio ページ4：エディットページ（本格的なマルチトラック非破壊NLEエディタ）。
 * - ソースビューア（未グレーディング原画・音声波形・マルチカム2x2/3x3グリッド・ソーステープ）と
 *   タイムラインビューア（VFX・カラー・Studio FX・調整/複合/マルチカム評価、2-Up/4-UpトリムHUD）を統合。
 * - F9〜F12の3点/4点編集、選択/トリム/ダイナミックトリム/ブレードモード、トラックパッチ、シンクロック、
 *   インラインキーフレーム (`[◇]`)、カーブドロワー (`[∿]`)、リタイム制御 (`Ctrl+R`) を提供します。
 */
@Composable
fun EditPageScreen(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val context = LocalContext.current
    val project = state.activeProject
    val timeline = project.activeTimeline

    LaunchedEffect(project.mediaPool) {
        RealMediaDecoder.registerMediaPoolItems(project.mediaPool)
        RealAudioDecoder.preloadMediaPoolAudioAsync(context, project.mediaPool)
    }

    var leftDockFullHeight by remember { mutableStateOf(false) }
    var rightDockFullHeight by remember { mutableStateOf(false) }
    var singleViewerMode by remember { mutableStateOf(false) }
    var showKeyframesDock by remember { mutableStateOf(false) }
    val viewerOverlayMode = state.viewerOverlayToolMode // Synced with View > Viewer Overlay ▸ ("Off", "Transform", "Crop", "DynamicZoom", "Annotations")
    var activeTrimHud by remember { mutableStateOf<ViewerTrimHudInfo?>(null) }
    var dynamicTrimSubMode by remember { mutableStateOf("Roll") } // "Roll", "Slip", "Slide"

    val dropHitState = remember { TimelineDropHitState() }
    var rootOriginInWindow by remember { mutableStateOf(Offset.Zero) }
    var dragPointerInRoot by remember { mutableStateOf(Offset.Zero) }

    val curState by rememberUpdatedState(state)
    val curController by rememberUpdatedState(controller)

    // Selection Follows Playhead (Timeline Menu -> Selection Follows Playhead)
    LaunchedEffect(state.selectionFollowsPlayhead, timeline?.id, timeline?.playheadFrame) {
        if (!state.selectionFollowsPlayhead || timeline == null) return@LaunchedEffect
        val ph = timeline.playheadFrame
        val enabledVTracks = timeline.tracks.filter { it.type == TrackType.VIDEO && it.isEnabled }.map { it.index }.toSet()
        val topClip = timeline.clips
            .filter { it.trackType == TrackType.VIDEO && it.enabled && it.trackIndex in enabledVTracks && ph in it.recordStartFrame until it.recordEndFrame }
            .maxByOrNull { it.trackIndex }
            ?: return@LaunchedEffect
        val desiredSelection = if (state.editLinkedSelection && topClip.linkedClipId != null) {
            setOf(topClip.id, topClip.linkedClipId)
        } else {
            setOf(topClip.id)
        }
        if (state.selectedTimelineClipIds != desiredSelection) {
            controller.updateUi { it.copy(selectedTimelineClipIds = desiredSelection) }
        }
    }

    // Dynamic Trim Mode (`W`) — J/K/L shuttle or active transport dynamically trims/slips/slides the selected clip! / ダイナミックトリム(W)：J/K/Lシャトル再生に連動して選択編集点・クリップをリアルタイムトリム
    var lastDynTrimPlayhead by remember(timeline?.id, state.editToolMode) {
        mutableStateOf(timeline?.playheadFrame ?: 0L)
    }
    var dynTrimGestureOpen by remember { mutableStateOf(false) }
    var dynTrimAccumDelta by remember { mutableLongStateOf(0L) }
    val mediaPoolByIdForHud = remember(project.mediaPool) { project.mediaPool.associateBy { it.id } }

    DisposableEffect(Unit) {
        onDispose {
            if (dynTrimGestureOpen) {
                dynTrimGestureOpen = false
                curController.endContinuousProjectGesture("Dynamic Trim")
            }
        }
    }

    LaunchedEffect(state.editToolMode, timeline?.playheadFrame, state.isPlaying, state.shuttleSpeed, state.selectedEditPoint) {
        val tl = timeline ?: return@LaunchedEffect
        val curPh = tl.playheadFrame
        val isDynTransportActive = state.editToolMode == EditToolMode.DYNAMIC_TRIM &&
            (state.isPlaying || abs(state.shuttleSpeed) >= 0.01f)
        if (!isDynTransportActive) {
            if (dynTrimGestureOpen) {
                dynTrimGestureOpen = false
                dynTrimAccumDelta = 0L
                activeTrimHud = null
                curController.endContinuousProjectGesture("Dynamic Trim")
            }
            lastDynTrimPlayhead = curPh
            return@LaunchedEffect
        }

        if (!dynTrimGestureOpen) {
            dynTrimGestureOpen = true
            dynTrimAccumDelta = 0L
            curController.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
        }

        val selEp = state.selectedEditPoint
        if (selEp != null && activeTrimHud == null && dynamicTrimSubMode != "Slip" && dynamicTrimSubMode != "Slide") {
            activeTrimHud = buildLiveTrimHudForEditPoint(tl, selEp, dynTrimAccumDelta, mediaPoolByIdForHud)
        }

        val delta = curPh - lastDynTrimPlayhead
        lastDynTrimPlayhead = curPh
        if (delta == 0L || abs(delta) > 48L) return@LaunchedEffect
        dynTrimAccumDelta += delta

        if (selEp != null && dynamicTrimSubMode != "Slip" && dynamicTrimSubMode != "Slide") {
            var nextEp = selEp
            var postTlForHud: TimelineModel = tl
            val trimLinked = state.editLinkedSelection && !selEp.unlinkedOverride
            curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                proj.copy(
                    timelines = proj.timelines.map { t ->
                        if (t.id != tl.id) t else {
                            val (updatedTl, updatedPoint) = TimelineEditEngine.trimSelectedEditPoint(
                                timeline = t,
                                editPoint = selEp,
                                deltaFrames = delta,
                                toolMode = EditToolMode.TRIM,
                                trimLinked = trimLinked
                            )
                            nextEp = updatedPoint
                            postTlForHud = updatedTl
                            updatedTl
                        }
                    }
                )
            }
            activeTrimHud = buildLiveTrimHudForEditPoint(postTlForHud, nextEp, dynTrimAccumDelta, mediaPoolByIdForHud)
            curController.updateUi { it.copy(selectedEditPoint = nextEp) }
            return@LaunchedEffect
        }

        val selClip = tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
            ?: tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds }
            ?: return@LaunchedEffect

        val effectiveLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        var postTlClipHud: ViewerTrimHudInfo? = null
        curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
            proj.copy(
                timelines = proj.timelines.map { t ->
                    if (t.id != tl.id) t else {
                        val updatedTl = when (dynamicTrimSubMode) {
                            "Slip" -> TimelineEditEngine.slipClip(t, selClip.id, delta, effectiveLinked)
                            "Slide" -> TimelineEditEngine.slideClip(t, selClip.id, delta, effectiveLinked)
                            else -> {
                                val distStart = abs(curPh - selClip.recordStartFrame)
                                val distEnd = abs(curPh - selClip.recordEndFrame)
                                val nearStart = distStart < distEnd
                                val rolled = TimelineEditEngine.rollTrim(
                                    timeline = t,
                                    clipId = selClip.id,
                                    deltaFrames = delta,
                                    rollIncomingEdge = nearStart,
                                    trimLinked = effectiveLinked
                                )
                                if (rolled !== t) rolled else TimelineEditEngine.trimClip(
                                    timeline = t,
                                    clipId = selClip.id,
                                    operation = if (nearStart) TrimOperation.RIPPLE_START else TrimOperation.RIPPLE_END,
                                    deltaFrames = delta,
                                    trimLinked = effectiveLinked
                                )
                            }
                        }
                        val postC = updatedTl.clips.firstOrNull { it.id == selClip.id }
                        if (postC != null) {
                            val modeTag = when (dynamicTrimSubMode) {
                                "Slip" -> "SLIP"
                                "Slide" -> "SLIDE"
                                else -> if (abs(curPh - selClip.recordStartFrame) < abs(curPh - selClip.recordEndFrame)) "LEFT_ROLL" else "RIGHT_ROLL"
                            }
                            postTlClipHud = buildLiveTrimHudForClip(updatedTl, postC, modeTag, dynTrimAccumDelta, mediaPoolByIdForHud)
                        }
                        updatedTl
                    }
                }
            )
        }
        postTlClipHud?.let { activeTrimHud = it }
    }

    fun ensureDynamicZoomOnActiveClip() {
        val tl = curState.activeProject.activeTimeline ?: return
        val ph = tl.playheadFrame
        val enabledV = tl.tracks.filter { it.type == TrackType.VIDEO && it.isEnabled }.map { it.index }.toSet()
        val targetClip = tl.clips.firstOrNull { it.id in curState.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
            ?: tl.clips
                .filter { it.trackType == TrackType.VIDEO && it.enabled && it.trackIndex in enabledV && ph in it.recordStartFrame until it.recordEndFrame }
                .maxByOrNull { it.trackIndex }
        if (targetClip != null && !targetClip.properties.dynamicZoomEnabled) {
            curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Enabled Dynamic Zoom") { proj ->
                proj.copy(
                    timelines = proj.timelines.map { t ->
                        if (t.id != tl.id) t else t.copy(
                            clips = t.clips.map { c ->
                                if (c.id == targetClip.id) c.copy(properties = c.properties.copy(dynamicZoomEnabled = true)) else c
                            }
                        )
                    }
                )
            }
        }
    }

    LaunchedEffect(state.viewerOverlayToolMode) {
        if (state.viewerOverlayToolMode == "DynamicZoom") {
            ensureDynamicZoomOnActiveClip()
        }
    }

    fun selectViewerOverlayMode(modeKey: String) {
        curController.updateUi { it.copy(viewerOverlayToolMode = modeKey) }
        if (modeKey == "DynamicZoom") {
            ensureDynamicZoomOnActiveClip()
        }
    }

    fun resolveHoveredTimelineTrack(tl: TimelineModel?, dropPosInRoot: Offset): TimelineTrack? {
        if (tl == null || dropHitState.orderedTracks.isEmpty() || dropHitState.lanesOriginInRoot == Offset.Zero) return null
        val relY = (dropPosInRoot.y - dropHitState.lanesOriginInRoot.y) + dropHitState.vScrollPx.toFloat()
        if (relY < 0f) return null
        var cursorY = 0f
        for (tr in dropHitState.orderedTracks) {
            val hPx = if (tr.type == TrackType.SUBTITLE) dropHitState.subtitleLaneHeightPx else dropHitState.regularLaneHeightPx
            val hasCurve = tl.clips.any { it.trackType == tr.type && it.trackIndex == tr.index && it.showInlineCurves }
            val slotPx = hPx + (if (hasCurve) dropHitState.inlineCurveHeightPx else 0f)
            if (relY >= cursorY && relY < cursorY + slotPx + 1f) {
                return tr
            }
            cursorY += slotPx + 1f
        }
        return null
    }

    fun handleDropPayloadOnTimeline(payload: ResolveDragPayload, dropPosInRoot: Offset) {
        val snapState = curState
        val proj = snapState.activeProject

        // 1. Check Timeline Viewer 7-Zone Edit Drop Overlay first for MediaPoolClip drags! — メディアプールドラッグ時はタイムラインビューアの7ゾーン編集オーバーレイを最優先判定
        if (payload is ResolveDragPayload.MediaPoolClip) {
            val viewerBounds = dropHitState.timelineViewerBoundsInRoot
            val viewerZone = if (viewerBounds != null) resolveViewerDropZone(viewerBounds, dropPosInRoot) else null
            if (viewerZone != null) {
                val item = proj.mediaPool.firstOrNull { it.id == payload.mediaItemId }
                    ?: snapState.powerBinItems.firstOrNull { it.id == payload.mediaItemId }
                    ?: return
                val ensuredTl = proj.activeTimeline ?: curController.ensureActiveTimelineForEdit(item)
                val itemHasVideo = item.type != MediaItemType.AUDIO
                val itemHasAudio = (item.audioChannels > 0 || item.type == MediaItemType.TIMELINE) && item.type in setOf(
                    MediaItemType.VIDEO,
                    MediaItemType.AUDIO,
                    MediaItemType.SUBCLIP,
                    MediaItemType.COMPOUND_CLIP,
                    MediaItemType.MULTICAM_CLIP,
                    MediaItemType.TIMELINE
                )
                val targetVideoTrack = when {
                    !itemHasVideo || payload.insertMode == MediaDragInsertMode.AUDIO_ONLY -> 0
                    else -> snapState.patchedVideoTrackIndex.takeIf { it > 0 } ?: 1
                }
                val targetAudioTrack = when {
                    !itemHasAudio || payload.insertMode == MediaDragInsertMode.VIDEO_ONLY -> 0
                    else -> snapState.patchedAudioTrackIndex.takeIf { it > 0 } ?: 1
                }
                var didChangeDropTl = false
                curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    val withItem = if (p.mediaPool.any { it.id == item.id }) p else p.copy(mediaPool = p.mediaPool + item)
                    val safeFps = withItem.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                    var changed = false
                    val nextTimelines = withItem.timelines.map { tl ->
                        if (tl.id != ensuredTl.id) tl else {
                            val updatedTl = TimelineEditEngine.executeEdit(
                                timeline = tl,
                                mediaItem = item,
                                sourcePlayheadFrame = if (snapState.sourceViewerMediaId == item.id) snapState.sourceViewerFrame else (item.markInFrame ?: 0L),
                                action = viewerZone.action,
                                targetVideoTrack = targetVideoTrack,
                                targetAudioTrack = targetAudioTrack,
                                projectFps = safeFps,
                                mediaPool = withItem.mediaPool
                            )
                            if (updatedTl != tl) changed = true
                            updatedTl
                        }
                    }
                    didChangeDropTl = changed
                    if (!changed && withItem == p) p else withItem.copy(timelines = nextTimelines)
                }
                val dropBanner = when {
                    didChangeDropTl -> "${viewerZone.title} '${item.name}'"
                    viewerZone.action == EditActionType.REPLACE_F11 -> "Insufficient source media handles for Replace (F11)"
                    else -> "No editable clip/range for ${viewerZone.title}"
                }
                curController.updateUi { it.copy(statusBannerMessage = dropBanner) }
                return
            }
        }

        val bounds = dropHitState.timelineBoundsInRoot ?: return
        if (!bounds.contains(dropPosInRoot)) return

        fun snapDropFrameIfEnabled(tl: TimelineModel, rawFrame: Long, pxPerF: Float, snapEnabled: Boolean): Long {
            val safeRaw = rawFrame.coerceAtLeast(0L)
            if (!snapEnabled) return safeRaw
            val snapPts = buildList {
                add(0L)
                add(tl.playheadFrame)
                tl.markInFrame?.let { add(it) }
                tl.markOutFrame?.let { add(it) }
                tl.clips.forEach {
                    add(it.recordStartFrame)
                    add(it.recordEndFrame)
                }
                tl.markers.forEach { add(it.frameId) }
            }
            val rawThresh = 10f / pxPerF.coerceAtLeast(0.01f)
            val thresholdFrames = (if (rawThresh.isFinite()) rawThresh.roundToLong() else 1L).coerceAtLeast(1L)
            val nearest = snapPts.minByOrNull { abs(it - safeRaw) }
            return if (nearest != null && abs(nearest - safeRaw) <= thresholdFrames) nearest else safeRaw
        }

        when (payload) {
            is ResolveDragPayload.MediaPoolClip -> {
                val item = proj.mediaPool.firstOrNull { it.id == payload.mediaItemId }
                    ?: snapState.powerBinItems.firstOrNull { it.id == payload.mediaItemId }
                    ?: return
                val hadTimelineBefore = proj.activeTimeline != null
                val ensuredTl = proj.activeTimeline ?: curController.ensureActiveTimelineForEdit(item)

                val safePx = dropHitState.pxPerFrame.takeIf { it.isFinite() && it > 0.005f } ?: 3.2f
                val rawRelX = (dropPosInRoot.x - dropHitState.lanesOriginInRoot.x) + dropHitState.hScrollPx.toFloat()
                val rawDropFrame = if (!hadTimelineBefore || dropHitState.lanesOriginInRoot == Offset.Zero) {
                    ensuredTl.durationFrames.coerceAtLeast(0L)
                } else {
                    val f = rawRelX / safePx
                    if (f.isFinite()) f.roundToLong().coerceAtLeast(0L) else 0L
                }
                val snappedDropFrame = if (hadTimelineBefore && dropHitState.lanesOriginInRoot != Offset.Zero) {
                    snapDropFrameIfEnabled(ensuredTl, rawDropFrame, safePx, snapState.editSnappingEnabled)
                } else {
                    rawDropFrame
                }
                val dropFrame = if (ensuredTl.clips.isEmpty() && snappedDropFrame <= 24L) 0L else snappedDropFrame

                // Direct Media Pool drag-and-drop places BOTH Video + Audio linked together in 1 drag
                // regardless of whether the cursor releases over V1, A1, or empty timeline space below A1!
                val hoveredTrack = if (hadTimelineBefore) resolveHoveredTimelineTrack(ensuredTl, dropPosInRoot) else null
                val itemHasVideo = item.type != MediaItemType.AUDIO
                val itemHasAudio = item.audioChannels > 0 && item.type in setOf(
                    MediaItemType.VIDEO,
                    MediaItemType.AUDIO,
                    MediaItemType.SUBCLIP,
                    MediaItemType.COMPOUND_CLIP,
                    MediaItemType.MULTICAM_CLIP
                )
                val isPairedVA = payload.insertMode == MediaDragInsertMode.VIDEO_AND_AUDIO && itemHasVideo && itemHasAudio
                val hitVideoTrack = when {
                    !itemHasVideo || payload.insertMode == MediaDragInsertMode.AUDIO_ONLY -> 0
                    hoveredTrack != null && hoveredTrack.type == TrackType.VIDEO && !hoveredTrack.isLocked -> hoveredTrack.index
                    isPairedVA && hoveredTrack != null && hoveredTrack.type == TrackType.AUDIO && !hoveredTrack.isLocked && hoveredTrack.index >= 2 -> hoveredTrack.index
                    else -> snapState.patchedVideoTrackIndex.takeIf { it > 0 } ?: 1
                }
                val hitAudioTrack = when {
                    !itemHasAudio || payload.insertMode == MediaDragInsertMode.VIDEO_ONLY -> 0
                    hoveredTrack != null && hoveredTrack.type == TrackType.AUDIO && !hoveredTrack.isLocked -> hoveredTrack.index
                    isPairedVA && hoveredTrack != null && hoveredTrack.type == TrackType.VIDEO && !hoveredTrack.isLocked && hoveredTrack.index >= 2 -> hoveredTrack.index
                    else -> snapState.patchedAudioTrackIndex.takeIf { it > 0 } ?: 1
                }

                curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Dropped '${item.name}' onto Timeline") { p ->
                    val withItem = if (p.mediaPool.any { it.id == item.id }) p else p.copy(mediaPool = p.mediaPool + item)
                    val safeFps = withItem.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                    withItem.copy(
                        timelines = withItem.timelines.map { tl ->
                            if (tl.id != ensuredTl.id) tl else {
                                var preppedTl = tl
                                while (hitVideoTrack > 0 && preppedTl.tracks.none { it.type == TrackType.VIDEO && it.index == hitVideoTrack }) {
                                    preppedTl = TimelineEditEngine.addTrack(preppedTl, TrackType.VIDEO)
                                }
                                while (hitAudioTrack > 0 && preppedTl.tracks.none { it.type == TrackType.AUDIO && it.index == hitAudioTrack }) {
                                    preppedTl = TimelineEditEngine.addTrack(preppedTl, TrackType.AUDIO)
                                }
                                // Isolate mouse drag-drop from any existing Timeline In/Out marks, then restore marks & playhead!
                                val editedTl = TimelineEditEngine.executeEdit(
                                    timeline = preppedTl.copy(
                                        playheadFrame = dropFrame,
                                        markInFrame = null,
                                        markOutFrame = null
                                    ),
                                    mediaItem = item,
                                    sourcePlayheadFrame = if (snapState.sourceViewerMediaId == item.id) snapState.sourceViewerFrame else (item.markInFrame ?: 0L),
                                    action = if (hadTimelineBefore) EditActionType.OVERWRITE_F10 else EditActionType.APPEND_AT_END_SHIFT_F12,
                                    targetVideoTrack = hitVideoTrack,
                                    targetAudioTrack = hitAudioTrack,
                                    projectFps = safeFps,
                                    mediaPool = withItem.mediaPool
                                )
                                editedTl.copy(
                                    markInFrame = tl.markInFrame,
                                    markOutFrame = tl.markOutFrame,
                                    playheadFrame = if (hadTimelineBefore) tl.playheadFrame else editedTl.playheadFrame
                                )
                            }
                        }
                    )
                }
            }

            is ResolveDragPayload.EffectTemplate -> {
                val ensuredTl = proj.activeTimeline ?: curController.ensureActiveTimelineForEdit(null)
                val safePx = dropHitState.pxPerFrame.takeIf { it.isFinite() && it > 0.005f } ?: 3.2f
                val rawRelX = (dropPosInRoot.x - dropHitState.lanesOriginInRoot.x) + dropHitState.hScrollPx.toFloat()
                val rawDropFrame = if (dropHitState.lanesOriginInRoot == Offset.Zero) {
                    ensuredTl.playheadFrame
                } else {
                    val f = rawRelX / safePx
                    if (f.isFinite()) f.roundToLong().coerceAtLeast(0L) else ensuredTl.playheadFrame
                }
                val dropFrame = if (dropHitState.lanesOriginInRoot == Offset.Zero) {
                    rawDropFrame
                } else {
                    snapDropFrameIfEnabled(ensuredTl, rawDropFrame, safePx, snapState.editSnappingEnabled)
                }
                val hoveredTrack = resolveHoveredTimelineTrack(ensuredTl, dropPosInRoot)

                when (payload.effectId) {
                    "VideoTransition", "AudioTransition" -> {
                        val isAudio = payload.effectId == "AudioTransition"
                        val expectedType = if (isAudio) TrackType.AUDIO else TrackType.VIDEO
                        val trackOverride = hoveredTrack?.takeIf { it.type == expectedType && !it.isLocked }?.index
                        val dur = if (payload.displayName == "Smooth Cut") 6L else 24L
                        curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Dropped ${payload.displayName}") { p ->
                            p.copy(
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != ensuredTl.id) tl else TimelineEditEngine.applyTransitionSmart(
                                        timeline = tl,
                                        transition = TransitionSpec(payload.displayName, dur, "Center"),
                                        targetTrackType = expectedType,
                                        selectedClipIds = emptySet(),
                                        targetCutFrameOverride = dropFrame,
                                        targetTrackIndexOverride = trackOverride
                                    )
                                }
                            )
                        }
                        curController.updateUi {
                            it.copy(statusBannerMessage = "Applied ${payload.displayName} (${dur}f) at cut")
                        }
                    }
                    "Title", "Generator" -> {
                        val targetV = if (hoveredTrack?.type == TrackType.VIDEO && !hoveredTrack.isLocked) {
                            hoveredTrack.index
                        } else {
                            ensuredTl.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == 2 && !it.isLocked }?.index
                                ?: ensuredTl.tracks.filter { it.type == TrackType.VIDEO && !it.isLocked && it.index >= 2 }.minOfOrNull { it.index }
                                ?: 2
                        }
                        val defaultTitleText = when {
                            payload.effectId != "Title" -> ""
                            payload.displayName == "Scroll" -> "Directed by\nDirector Name\n\nColorist\nLead Colorist\n\nSound Mix\nAudio Post Studio"
                            payload.displayName == "Lower Third" -> "Speaker Name\nTitle & Role"
                            else -> payload.displayName
                        }
                        val durFrames = if (payload.displayName == "Scroll") 120L else 72L
                        val projW = curState.activeProject.settings.timelineResolutionWidth.coerceAtLeast(1)
                        val projH = curState.activeProject.settings.timelineResolutionHeight.coerceAtLeast(1)
                        val initialProps = TimelineClipProperties(
                            textContent = defaultTitleText,
                            fontSize = if (payload.displayName == "Scroll") 44f else 64f,
                            textBackgroundOpacity = if (payload.displayName == "Lower Third") 0.65f else 0f
                        )
                        val initialFusionComp = when {
                            payload.displayName.equals("VFX Composition", ignoreCase = true) ||
                                payload.displayName.equals("Node Composition", ignoreCase = true) ||
                                payload.displayName.equals("Fusion Composition", ignoreCase = true) ->
                                FusionComposition.emptyGeneratorComposition()
                            payload.displayName.equals("Text+", ignoreCase = true) ->
                                FusionFlowEngine.syncClipPropsToFusionTextPlus(
                                    initialProps,
                                    FusionComposition.defaultTextPlus(
                                        initialProps.textContent.ifEmpty { "Text+" },
                                        initialProps.fontSize,
                                        projH
                                    ),
                                    projH,
                                    projW
                                )
                            else -> FusionComposition.defaultPassthrough()
                        }
                        val newClip = TimelineClip(
                            id = "tl_gen_${UUID.randomUUID().toString().take(6)}",
                            mediaPoolItemId = null,
                            name = payload.displayName,
                            trackType = TrackType.VIDEO,
                            trackIndex = targetV,
                            recordStartFrame = dropFrame,
                            durationFrames = durFrames,
                            generatorType = payload.displayName,
                            clipColor = if (payload.displayName == "Adjustment Clip") "Purple" else "",
                            properties = initialProps,
                            fusionComposition = initialFusionComp
                        )
                        curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Placed ${payload.displayName} on V$targetV") { p ->
                            p.copy(
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != ensuredTl.id) tl else {
                                        val hasV = tl.tracks.any { it.type == TrackType.VIDEO && it.index == targetV }
                                        val nextTracks = if (hasV) tl.tracks else {
                                            tl.tracks + TimelineTrack(id = "v$targetV", type = TrackType.VIDEO, index = targetV, name = "Video $targetV")
                                        }
                                        val clearedClips = clearSingleTrackRangeForOverwrite(
                                            clips = tl.clips,
                                            trackType = TrackType.VIDEO,
                                            trackIndex = targetV,
                                            rangeStart = dropFrame,
                                            rangeEnd = dropFrame + durFrames
                                        )
                                        tl.copy(tracks = nextTracks, clips = clearedClips + newClip)
                                    }
                                }
                            )
                        }
                        curController.updateUi { it.copy(selectedTimelineClipIds = setOf(newClip.id), selectedEditPoint = null, selectedTimelineGap = null) }
                    }
                    "Subtitle" -> {
                        val stIdx = hoveredTrack?.takeIf { it.type == TrackType.SUBTITLE && !it.isLocked }?.index
                            ?: ensuredTl.tracks.firstOrNull { it.type == TrackType.SUBTITLE && it.isEnabled && !it.isLocked }?.index
                            ?: ensuredTl.tracks.firstOrNull { it.type == TrackType.SUBTITLE && !it.isLocked }?.index ?: 1
                        val subDur = 60L
                        val subClip = TimelineClip(
                            id = "tl_sub_${UUID.randomUUID().toString().take(6)}",
                            mediaPoolItemId = null,
                            name = "Subtitle",
                            trackType = TrackType.SUBTITLE,
                            trackIndex = stIdx,
                            recordStartFrame = dropFrame,
                            durationFrames = subDur,
                            properties = TimelineClipProperties(textContent = "New Caption", subtitleRegion = 1)
                        )
                        curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Dropped Subtitle on ST$stIdx") { p ->
                            p.copy(
                                deliverSettings = p.deliverSettings.copy(exportSubtitle = true),
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != ensuredTl.id) tl else {
                                        val hasSt = tl.tracks.any { it.type == TrackType.SUBTITLE && it.index == stIdx }
                                        val nextTracks = if (hasSt) tl.tracks else {
                                            tl.tracks + TimelineTrack(id = "st$stIdx", type = TrackType.SUBTITLE, index = stIdx, name = "Subtitle $stIdx", isEnabled = true)
                                        }
                                        val clearedClips = clearSingleTrackRangeForOverwrite(
                                            clips = tl.clips,
                                            trackType = TrackType.SUBTITLE,
                                            trackIndex = stIdx,
                                            rangeStart = dropFrame,
                                            rangeEnd = dropFrame + subDur
                                        )
                                        tl.copy(tracks = nextTracks, clips = clearedClips + subClip)
                                    }
                                }
                            )
                        }
                        curController.updateUi { it.copy(selectedTimelineClipIds = setOf(subClip.id), selectedEditPoint = null, selectedTimelineGap = null) }
                    }
                    else -> {
                        if (payload.effectId.startsWith("OGraf:")) {
                            val tplId = payload.effectId.removePrefix("OGraf:")
                            val activePkgs = snapState.installedTemplatePackages.ifEmpty {
                                OgrafAndLottieEngine.builtInStarterPackages()
                            }
                            val manifest = OgrafAndLottieEngine.findTemplateManifest(tplId, activePkgs) ?: return
                            val safeFps = (if (ensuredTl.useCustomSettings) ensuredTl.customFps else proj.settings.timelineFrameRate)
                                .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                            val targetV = if (hoveredTrack?.type == TrackType.VIDEO && !hoveredTrack.isLocked) {
                                hoveredTrack.index
                            } else {
                                ensuredTl.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == 2 && !it.isLocked }?.index
                                    ?: ensuredTl.tracks.filter { it.type == TrackType.VIDEO && !it.isLocked && it.index >= 2 }.minOfOrNull { it.index }
                                    ?: 2
                            }
                            val durFrames = (manifest.defaultClipDurationSeconds() * safeFps).roundToLong().coerceAtLeast(24L)
                            val newClip = TimelineClip(
                                id = "tl_ograf_${UUID.randomUUID().toString().take(6)}",
                                mediaPoolItemId = null,
                                name = manifest.name,
                                trackType = TrackType.VIDEO,
                                trackIndex = targetV,
                                recordStartFrame = dropFrame,
                                durationFrames = durFrames,
                                sourceMaxFrames = durFrames * 4L,
                                generatorType = "OGraf:${manifest.id}",
                                ografTemplateId = manifest.id,
                                ografValues = manifest.defaultValuesMap(),
                                ografScheduledActions = manifest.buildInitialSchedule(durFrames, safeFps)
                            )
                            curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Placed ${manifest.name} on V$targetV") { p ->
                                p.copy(
                                    timelines = p.timelines.map { tl ->
                                        if (tl.id != ensuredTl.id) tl else {
                                            val hasV = tl.tracks.any { it.type == TrackType.VIDEO && it.index == targetV }
                                            val nextTracks = if (hasV) tl.tracks else {
                                                tl.tracks + TimelineTrack(id = "v$targetV", type = TrackType.VIDEO, index = targetV, name = "Video $targetV")
                                            }
                                            val clearedClips = clearSingleTrackRangeForOverwrite(
                                                clips = tl.clips,
                                                trackType = TrackType.VIDEO,
                                                trackIndex = targetV,
                                                rangeStart = dropFrame,
                                                rangeEnd = dropFrame + durFrames
                                            )
                                            tl.copy(tracks = nextTracks, clips = clearedClips + newClip)
                                        }
                                    }
                                )
                            }
                            curController.updateUi { it.copy(selectedTimelineClipIds = setOf(newClip.id), selectedEditPoint = null, selectedTimelineGap = null) }
                            return
                        }

                        val isAudioFx = payload.effectId.equals("AudioFX", ignoreCase = true) ||
                            payload.category.contains("Audio", ignoreCase = true) ||
                            payload.category.contains("Fairlight", ignoreCase = true)
                        val hitClipId = if (isAudioFx) {
                            val unlockedAudio = ensuredTl.tracks.filter { it.type == TrackType.AUDIO && !it.isLocked }.map { it.index }.toSet()
                            when {
                                hoveredTrack?.type == TrackType.AUDIO -> {
                                    if (hoveredTrack.isLocked) null
                                    else ensuredTl.clips.firstOrNull {
                                        it.trackType == TrackType.AUDIO && it.trackIndex == hoveredTrack.index &&
                                            it.enabled && dropFrame in it.recordStartFrame until it.recordEndFrame
                                    }?.id
                                }
                                hoveredTrack == null -> {
                                    ensuredTl.clips
                                        .filter {
                                            it.trackType == TrackType.AUDIO && it.trackIndex in unlockedAudio &&
                                                it.enabled && dropFrame in it.recordStartFrame until it.recordEndFrame
                                        }
                                        .minByOrNull { it.trackIndex }?.id
                                }
                                else -> null
                            }
                        } else {
                            val unlockedVideo = ensuredTl.tracks.filter { it.type == TrackType.VIDEO && !it.isLocked }.map { it.index }.toSet()
                            when {
                                hoveredTrack?.type == TrackType.VIDEO -> {
                                    if (hoveredTrack.isLocked) null
                                    else ensuredTl.clips.firstOrNull {
                                        it.trackType == TrackType.VIDEO && it.trackIndex == hoveredTrack.index &&
                                            it.enabled && dropFrame in it.recordStartFrame until it.recordEndFrame
                                    }?.id
                                }
                                hoveredTrack == null -> {
                                    ensuredTl.clips
                                        .filter {
                                            it.trackType == TrackType.VIDEO && it.trackIndex in unlockedVideo &&
                                                it.enabled && dropFrame in it.recordStartFrame until it.recordEndFrame
                                        }
                                        .maxByOrNull { it.trackIndex }?.id
                                }
                                else -> null
                            }
                        } ?: return

                        val isOgrafFx = payload.category == "OGraf FX"
                        val fx = AppliedEffectInstance(
                            id = "fx_${UUID.randomUUID().toString().take(6)}",
                            effectId = if (isOgrafFx) payload.effectId else payload.displayName.lowercase().replace(' ', '_'),
                            displayName = payload.displayName,
                            category = payload.category,
                            parameters = mapOf("Amount" to if (isOgrafFx) 1.0f else 0.5f, "Blend" to 1.0f)
                        )
                        curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Applied ${payload.displayName}") { p ->
                            p.copy(
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != ensuredTl.id) tl else tl.copy(
                                        clips = tl.clips.map { c -> if (c.id == hitClipId) c.copy(effects = c.effects + fx) else c }
                                    )
                                }
                            )
                        }
                        curController.updateUi {
                            it.copy(
                                selectedTimelineClipIds = setOf(hitClipId),
                                selectedEditPoint = null,
                                selectedTimelineGap = null,
                                editShowInspector = true,
                                editInspectorTab = "Effects"
                            )
                        }
                    }
                }
            }
        }
    }

    val showAnyLeftPanel = state.editShowMediaPool || state.editShowEffects || state.editShowIndex || state.editShowSoundLibrary
    val showAnyRightPanel = state.editShowInspector || state.editShowMetadata || state.editShowMixer

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.GlobalBarBg)
            .onGloballyPositioned { coords -> rootOriginInWindow = coords.positionInRoot() }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Top Page Toolbar (30dp) — 上部ページツールバー（パネル表示切替）
            EditPageTopToolbar(
                state = state,
                controller = controller,
                leftDockFullHeight = leftDockFullHeight,
                onToggleLeftFullHeight = { leftDockFullHeight = !leftDockFullHeight },
                rightDockFullHeight = rightDockFullHeight,
                onToggleRightFullHeight = { rightDockFullHeight = !rightDockFullHeight }
            )
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // 2. Adaptive Multi-Dock Workspace — 可変マルチドック型ワークスペース構造
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
                if (maxWidth <= 2.dp || maxHeight <= 2.dp || !maxWidth.value.isFinite() || !maxHeight.value.isFinite()) {
                    return@BoxWithConstraints
                }
                val isCompactWidth = maxWidth < 1180.dp
                val effectiveSingleViewer = singleViewerMode || isCompactWidth

                Row(modifier = Modifier.fillMaxSize()) {
                    // Full-Height Left Dock (when expanded downward)
                    if (showAnyLeftPanel && leftDockFullHeight) {
                        EditLeftColumnContent(
                            state = state,
                            controller = controller,
                            onDragMoveInRoot = { dragPointerInRoot = it },
                            onCommitDropPayload = ::handleDropPayloadOnTimeline,
                            modifier = Modifier.width(if (isCompactWidth) 260.dp else 320.dp).fillMaxHeight()
                        )
                        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    // Center + non-full-height docks + bottom timeline
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        // Upper Band: [Left Dock?] | [Dual/Single Viewers] | [Right Dock?] — 上段：左ドック｜デュアル/シングルビューア｜右インスペクタドック
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.52f)
                        ) {
                            if (showAnyLeftPanel && !leftDockFullHeight) {
                                EditLeftColumnContent(
                                    state = state,
                                    controller = controller,
                                    onDragMoveInRoot = { dragPointerInRoot = it },
                                    onCommitDropPayload = ::handleDropPayloadOnTimeline,
                                    modifier = Modifier.width(if (isCompactWidth) 250.dp else 310.dp).fillMaxHeight()
                                )
                                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                            }

                            EditDualOrSingleViewerArea(
                                state = state,
                                controller = controller,
                                singleViewerMode = effectiveSingleViewer,
                                onToggleSingleViewer = { singleViewerMode = !singleViewerMode },
                                viewerOverlayMode = viewerOverlayMode,
                                onChangeOverlayMode = ::selectViewerOverlayMode,
                                activeTrimHud = activeTrimHud,
                                dropHitState = dropHitState,
                                dragPointerInRoot = dragPointerInRoot,
                                onDragMoveInRoot = { dragPointerInRoot = it },
                                onCommitDropPayload = ::handleDropPayloadOnTimeline,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )

                            if ((state.editShowInspector || state.editShowMetadata) && !rightDockFullHeight) {
                                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                                EditRightUpperContent(
                                    state = state,
                                    controller = controller,
                                    modifier = Modifier.width(if (isCompactWidth) 260.dp else 316.dp).fillMaxHeight()
                                )
                            }
                        }

                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                        // Edit Mode & 3-Point/4-Point Action Strip (32dp)
                        EditModeActionToolbar(
                            state = state,
                            controller = controller,
                            showKeyframesDock = showKeyframesDock,
                            onToggleKeyframesDock = { showKeyframesDock = !showKeyframesDock },
                            dynamicTrimSubMode = dynamicTrimSubMode,
                            onChangeDynamicTrimSubMode = { dynamicTrimSubMode = it }
                        )

                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                        // Lower Band: [Multi-Track NLE Timeline + optional Keyframe Curve Dock] | [Compact Audio Mixer?] — 下段：マルチトラックNLEタイムライン＋キーフレームドック｜コンパクトミキサー
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.48f)
                        ) {
                            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                EditMultiTrackTimelineArea(
                                    state = state,
                                    controller = controller,
                                    timeline = timeline,
                                    dropHitState = dropHitState,
                                    onUpdateTrimHud = { activeTrimHud = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(if (showKeyframesDock) 0.65f else 1f)
                                )
                                if (showKeyframesDock) {
                                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                                    ResolveDockedKeyframesPanel(
                                        state = state,
                                        controller = controller,
                                        modifier = Modifier.fillMaxWidth().weight(0.35f)
                                    )
                                }
                            }

                            if (state.editShowMixer && !rightDockFullHeight) {
                                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                                ResolveCompactAudioMixer(
                                    state = state,
                                    controller = controller,
                                    modifier = Modifier.width(210.dp).fillMaxHeight()
                                )
                            }
                        }
                    }

                    // Full-Height Right Dock (when expanded downward)
                    if (showAnyRightPanel && rightDockFullHeight) {
                        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                        Column(
                            modifier = Modifier
                                .width(if (isCompactWidth) 268.dp else 324.dp)
                                .fillMaxHeight()
                        ) {
                            if (state.editShowInspector || state.editShowMetadata) {
                                EditRightUpperContent(
                                    state = state,
                                    controller = controller,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(if (state.editShowMixer) 0.64f else 1f)
                                )
                            }
                            if (state.editShowMixer) {
                                if (state.editShowInspector || state.editShowMetadata) {
                                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                                }
                                ResolveCompactAudioMixer(
                                    state = state,
                                    controller = controller,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(if (state.editShowInspector || state.editShowMetadata) 0.36f else 1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Floating Drag Ghost Pill while dragging Media Pool clips or Effects onto Timeline
        val dragPayload = state.activeDragPayload
        if (dragPayload != null) {
            val ghostLabel = when (dragPayload) {
                is ResolveDragPayload.MediaPoolClip -> {
                    val draggedItem = project.mediaPool.firstOrNull { it.id == dragPayload.mediaItemId }
                        ?: state.powerBinItems.firstOrNull { it.id == dragPayload.mediaItemId }
                    val clipName = draggedItem?.name ?: "Media Clip"
                    val isJa = state.userPreferences.uiLanguage.startsWith("ja", ignoreCase = true)
                    val hasBothAV = draggedItem != null &&
                        draggedItem.type != MediaItemType.AUDIO &&
                        draggedItem.audioChannels > 0 &&
                        draggedItem.type in setOf(MediaItemType.VIDEO, MediaItemType.SUBCLIP, MediaItemType.COMPOUND_CLIP, MediaItemType.MULTICAM_CLIP)
                    when (dragPayload.insertMode) {
                        MediaDragInsertMode.VIDEO_ONLY -> if (isJa) "映像のみ配置: $clipName" else "Drop Video Only: $clipName"
                        MediaDragInsertMode.AUDIO_ONLY -> if (isJa) "音声のみ配置: $clipName" else "Drop Audio Only: $clipName"
                        MediaDragInsertMode.VIDEO_AND_AUDIO -> if (hasBothAV) {
                            if (isJa) "映像＋音声を配置: $clipName" else "Drop Video + Audio: $clipName"
                        } else {
                            if (isJa) "クリップを配置: $clipName" else "Drop Clip: $clipName"
                        }
                    }
                }
                is ResolveDragPayload.EffectTemplate -> "Drop ${dragPayload.category}: ${dragPayload.displayName}"
            }
            val relX = (dragPointerInRoot.x - rootOriginInWindow.x + 12f).takeIf { it.isFinite() } ?: 40f
            val relY = (dragPointerInRoot.y - rootOriginInWindow.y - 18f).takeIf { it.isFinite() } ?: 40f
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            relX.roundToInt().coerceAtLeast(0),
                            relY.roundToInt().coerceAtLeast(0)
                        )
                    }
                    .background(ResolveColors.ElevatedCardBg, RoundedCornerShape(4.dp))
                    .border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = ghostLabel,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
            }
        }
    }
}

/**
 * Top 30dp Edit Page panel visibility bar (`Media Pool`, `Effects`, `Index`, `Sound Library`,
 * `Single/Dual Viewer`, `Mixer`, `Metadata`, `Inspector`) with dock height expansion toggles.
 *
 * 【日本語】エディットページ最上部（30dp）のパネル表示切替ツールバーおよび左右ドック全高展開トグル。
 */
@Composable
internal fun EditPageTopToolbar(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    leftDockFullHeight: Boolean,
    onToggleLeftFullHeight: () -> Unit,
    rightDockFullHeight: Boolean,
    onToggleRightFullHeight: () -> Unit
) {
    val project = state.activeProject
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Panel Toggles
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onToggleLeftFullHeight, modifier = Modifier.size(24.dp)) {
                Icon(
                    imageVector = Icons.Default.VerticalSplit,
                    contentDescription = "Expand Left Dock Full Height",
                    tint = if (leftDockFullHeight) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier.size(14.dp)
                )
            }
            ResolveToolbarToggle(
                label = "Media Pool",
                icon = Icons.Default.VideoLibrary,
                active = state.editShowMediaPool,
                onClick = { controller.updateUi { it.copy(editShowMediaPool = !it.editShowMediaPool) } }
            )
            ResolveToolbarToggle(
                label = "Effects",
                icon = Icons.Default.AutoFixHigh,
                active = state.editShowEffects,
                onClick = {
                    controller.updateUi {
                        val next = !it.editShowEffects
                        it.copy(
                            editShowEffects = next,
                            editShowIndex = if (next) false else it.editShowIndex,
                            editShowSoundLibrary = if (next) false else it.editShowSoundLibrary
                        )
                    }
                }
            )
            ResolveToolbarToggle(
                label = "Index",
                icon = Icons.Default.FormatListBulleted,
                active = state.editShowIndex,
                onClick = {
                    controller.updateUi {
                        val next = !it.editShowIndex
                        it.copy(
                            editShowIndex = next,
                            editShowEffects = if (next) false else it.editShowEffects,
                            editShowSoundLibrary = if (next) false else it.editShowSoundLibrary
                        )
                    }
                }
            )
            ResolveToolbarToggle(
                label = "Sound Library",
                icon = Icons.Default.LibraryMusic,
                active = state.editShowSoundLibrary,
                onClick = {
                    controller.updateUi {
                        val next = !it.editShowSoundLibrary
                        it.copy(
                            editShowSoundLibrary = next,
                            editShowEffects = if (next) false else it.editShowEffects,
                            editShowIndex = if (next) false else it.editShowIndex
                        )
                    }
                }
            )
        }

        Spacer(Modifier.weight(1f))

        // Center Project Title + Edited Indicator
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = project.name,
                fontSize = 12.sp,
                color = ResolveColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (state.isEdited) {
                Text(
                    text = "Edited",
                    fontSize = 10.sp,
                    color = ResolveColors.TextMuted
                )
            }
        }

        Spacer(Modifier.weight(1f))

        // Right Panel Toggles + Quick Export
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ResolveToolbarToggle(
                label = "Quick Export",
                icon = Icons.Default.IosShare,
                active = state.showQuickExportDialog,
                onClick = { controller.updateUi { it.copy(showQuickExportDialog = true) } }
            )
            ResolveToolbarToggle(
                label = "Mixer",
                icon = Icons.Default.Tune,
                active = state.editShowMixer,
                onClick = { controller.updateUi { it.copy(editShowMixer = !it.editShowMixer) } }
            )
            ResolveToolbarToggle(
                label = "Metadata",
                icon = Icons.Default.Info,
                active = state.editShowMetadata,
                onClick = {
                    controller.updateUi {
                        val next = !it.editShowMetadata
                        it.copy(editShowMetadata = next, editShowInspector = if (next) false else it.editShowInspector)
                    }
                }
            )
            ResolveToolbarToggle(
                label = "Inspector",
                icon = Icons.Default.Tune,
                active = state.editShowInspector,
                onClick = {
                    controller.updateUi {
                        val next = !it.editShowInspector
                        it.copy(editShowInspector = next, editShowMetadata = if (next) false else it.editShowMetadata)
                    }
                }
            )
            IconButton(onClick = onToggleRightFullHeight, modifier = Modifier.size(24.dp)) {
                Icon(
                    imageVector = Icons.Default.ViewSidebar,
                    contentDescription = "Expand Right Dock Full Height",
                    tint = if (rightDockFullHeight) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/**
 * Upper/lower left dock stack hosting Media Pool, Effects Library, Edit Index, and Sound Library panels.
 *
 * 【日本語】エディットページ左カラムのドックコンテナ（メディアプール・エフェクトライブラリ・編集インデックス・サウンドライブラリ）。
 */
@Composable
internal fun EditLeftColumnContent(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDragMoveInRoot: (Offset) -> Unit,
    onCommitDropPayload: (ResolveDragPayload, Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val hasLowerSlot = state.editShowEffects || state.editShowIndex || state.editShowSoundLibrary
    Column(modifier = modifier) {
        if (state.editShowMediaPool) {
            EditMediaPoolPanel(
                state = state,
                controller = controller,
                onDragMoveInRoot = onDragMoveInRoot,
                onCommitDropPayload = onCommitDropPayload,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(if (hasLowerSlot) 0.54f else 1f)
            )
        }
        if (hasLowerSlot) {
            if (state.editShowMediaPool) {
                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }
            val lowerMod = Modifier
                .fillMaxWidth()
                .weight(if (state.editShowMediaPool) 0.46f else 1f)
            when {
                state.editShowIndex -> EditIndexPanel(state = state, controller = controller, modifier = lowerMod)
                state.editShowSoundLibrary -> EditSoundLibraryPanel(state = state, controller = controller, modifier = lowerMod)
                else -> EditEffectsLibraryPanel(
                    state = state,
                    controller = controller,
                    onDragMoveInRoot = onDragMoveInRoot,
                    onCommitDropPayload = onCommitDropPayload,
                    modifier = lowerMod
                )
            }
        }
    }
}

/**
 * Upper-right dock container hosting Compact Metadata and the 6-tab Editorial Inspector.
 *
 * 【日本語】エディットページ右上のドックコンテナ（コンパクトメタデータおよび6タブ編集インスペクタ）。
 */
@Composable
internal fun EditRightUpperContent(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    if (state.editShowMetadata && !state.editShowInspector) {
        ResolveCompactMetadataPanel(state = state, controller = controller, modifier = modifier)
    } else {
        ResolveNleInspectorPanel(
            state = state,
            controller = controller,
            activeTab = state.editInspectorTab,
            onSelectTab = { tab -> controller.updateUi { it.copy(editInspectorTab = tab) } },
            modifier = modifier
        )
    }
}
