/**
 * Photo On-Canvas Crop/Tone/Mask Overlay, Floating Two-Tier HUD, Contact Sheet & Filmstrip (`ui.photo`).
 *
 * Provides `PhotoInteractiveCanvasOverlay` (rule-of-thirds crop handles, tilt rotation drag, radial/graduated
 * mask gizmos, and direct on-image tone/transform scrubbing), `PhotoFloatingTwoTierHud` quick-adjustment bar,
 * `PhotoContactSheetGrid` multi-column culling browser, `PhotoCullingAndVersioningBar` (stars, Pick/Reject flags,
 * color labels, virtual version pills), and `PhotoBottomFilmstripAndFilters` with rating/flag filter criteria.
 *
 * 日本語 (Japanese):
 * BookCut Studio フォトキャンバス操作オーバーレイ・2段フローティングHUD・コンタクトシート・下部フィルムストリップ (`ui.photo`)。
 * 三分割グリッド付きインタラクティブクロップ・傾き補正・マスク操作を担う `PhotoInteractiveCanvasOverlay`、
 * クイック調整用 `PhotoFloatingTwoTierHud`、多列サムネイル一覧 `PhotoContactSheetGrid`、星評価・Pick/Rejectフラグ・
 * 仮想バージョン切替バー `PhotoCullingAndVersioningBar`、およびフィルタリング機能付き下部フィルムストリップを実装します。
 */
package io.github.bookcut.studio.ui.photo

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ============================================================================
// INTERACTIVE ON-CANVAS OVERLAY (`Transform`, `Crop`, `Tone`, `Mask`)
// Strictly uses `pointerInput(Unit)` + `rememberUpdatedState`!
// ============================================================================

/**
 * On-canvas gesture overlay for rule-of-thirds Crop handles, horizon tilt straightening, radial/graduated masks, and direct Tone/Transform scrubbing.
 * 日本語: 三分割グリッド付きクロップ枠・傾き補正ハンドル・段階／円形マスク・画像上トーン操作を提供するインタラクティブオーバーレイ。
 */
@Composable
internal fun PhotoInteractiveCanvasOverlay(
    activeTool: String,
    selectedPhoto: MediaPoolItem?,
    activeVersion: PhotoGradeVersion,
    onMutateVersion: (String?, (PhotoGradeVersion) -> PhotoGradeVersion) -> Unit
) {
    val latestTool by rememberUpdatedState(activeTool)
    val latestVer by rememberUpdatedState(activeVersion)
    val latestMutate by rememberUpdatedState(onMutateVersion)
    val latestPhoto by rememberUpdatedState(selectedPhoto)

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val toolAtStart = latestTool
                    val startVer = latestVer
                    val srcW = (latestPhoto?.width ?: 1920).coerceAtLeast(200).toFloat()
                    val srcH = (latestPhoto?.height ?: 1280).coerceAtLeast(200).toFloat()

                    // Determine hit zone at drag start so handles never jump mid-drag
                    val crop = startVer.sourceCropping
                    val cLeftPx = (crop.cropLeft / srcW).coerceIn(0f, 0.45f) * w
                    val cRightPx = w - (crop.cropRight / srcW).coerceIn(0f, 0.45f) * w
                    val cTopPx = (crop.cropTop / srcH).coerceIn(0f, 0.45f) * h
                    val cBotPx = h - (crop.cropBottom / srcH).coerceIn(0f, 0.45f) * h
                    val cropCx = (cLeftPx + cRightPx) * 0.5f
                    val tiltStemPos = Offset(cropCx, (cTopPx - 22.dp.toPx()).coerceAtLeast(6f))
                    val hitR = 20.dp.toPx()

                    val cropHandle = if (toolAtStart == "Crop") {
                        when {
                            (down.position - tiltStemPos).getDistance() <= hitR -> "TILT"
                            hypot(down.position.x - cLeftPx, down.position.y - cTopPx) <= hitR -> "TL"
                            hypot(down.position.x - cRightPx, down.position.y - cTopPx) <= hitR -> "TR"
                            hypot(down.position.x - cLeftPx, down.position.y - cBotPx) <= hitR -> "BL"
                            hypot(down.position.x - cRightPx, down.position.y - cBotPx) <= hitR -> "BR"
                            abs(down.position.x - cLeftPx) <= hitR -> "L"
                            abs(down.position.x - cRightPx) <= hitR -> "R"
                            abs(down.position.y - cTopPx) <= hitR -> "T"
                            abs(down.position.y - cBotPx) <= hitR -> "B"
                            else -> "MOVE"
                        }
                    } else ""

                    val transformStemPos = Offset(w * 0.5f, h * 0.36f)
                    val transformHandle = if (toolAtStart == "Transform") {
                        when {
                            (down.position - transformStemPos).getDistance() <= hitR -> "ROTATE"
                            down.position.x < w * 0.12f || down.position.x > w * 0.88f ||
                                down.position.y < h * 0.12f || down.position.y > h * 0.88f -> "SCALE"
                            else -> "PAN"
                        }
                    } else ""

                    val n1Start = startVer.nodeGraph.nodes.firstOrNull()
                    val pwStart = n1Start?.powerWindow
                    val maskRimMode = if (toolAtStart == "Mask" && pwStart != null) {
                        val panOff = if (abs(pwStart.pan) > 1.5f) pwStart.pan / 100f else pwStart.pan
                        val tiltOff = if (abs(pwStart.tilt) > 1.5f) -pwStart.tilt / 100f else -pwStart.tilt
                        val aspectMod = (pwStart.aspect / 50f).coerceIn(0.1f, 4f)
                        val mCx = (pwStart.centerX + panOff) * w
                        val mCy = (pwStart.centerY + tiltOff) * h
                        val mRx = (pwStart.sizeX * aspectMod).coerceAtLeast(0.05f) * w
                        val mRy = pwStart.sizeY.coerceAtLeast(0.05f) * h
                        val dxNorm = (down.position.x - mCx) / mRx.coerceAtLeast(1f)
                        val dyNorm = (down.position.y - mCy) / mRy.coerceAtLeast(1f)
                        abs(kotlin.math.hypot(dxNorm, dyNorm) - 1f) * min(mRx, mRy) <= hitR
                    } else false

                    var prevPos = down.position
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                        if (!ch.pressed) break
                        val step = ch.position - prevPos
                        prevPos = ch.position
                        if (abs(step.x) < 0.1f && abs(step.y) < 0.1f) continue
                        ch.consume()

                        when (toolAtStart) {
                            "Tone" -> {
                                // Reads fresh `latestVer` & `latestMutate` via `rememberUpdatedState`!
                                val cur = latestVer
                                val nextAdj = cur.adjustments.copy(
                                    enabled = true,
                                    temp = (cur.adjustments.temp + step.x * 8f).coerceIn(-4000f, 4000f),
                                    gain = (cur.adjustments.gain - step.y / h).coerceIn(0.1f, 3.0f)
                                )
                                latestMutate(null) { v -> syncVersionAdjustmentsToGraph(v, nextAdj) }
                            }
                            "Crop" -> {
                                val cur = latestVer
                                val cr = cur.sourceCropping
                                val dxSrc = (step.x / w) * srcW
                                val dySrc = (step.y / h) * srcH
                                val maxL = srcW * 0.45f
                                val maxT = srcH * 0.45f
                                when (cropHandle) {
                                    "TILT" -> {
                                        val deg = ((ch.position.x - w * 0.5f) / (w * 0.4f) * 25f).coerceIn(-45f, 45f)
                                        latestMutate(null) { v ->
                                            v.copy(sourceTransform = v.sourceTransform.copy(enabled = true, rotationAngle = deg))
                                        }
                                    }
                                    "TL" -> latestMutate(null) { v ->
                                        v.copy(sourceCropping = cr.copy(
                                            enabled = true,
                                            cropLeft = (cr.cropLeft + dxSrc).coerceIn(0f, maxL),
                                            cropTop = (cr.cropTop + dySrc).coerceIn(0f, maxT)
                                        ))
                                    }
                                    "TR" -> latestMutate(null) { v ->
                                        v.copy(sourceCropping = cr.copy(
                                            enabled = true,
                                            cropRight = (cr.cropRight - dxSrc).coerceIn(0f, maxL),
                                            cropTop = (cr.cropTop + dySrc).coerceIn(0f, maxT)
                                        ))
                                    }
                                    "BL" -> latestMutate(null) { v ->
                                        v.copy(sourceCropping = cr.copy(
                                            enabled = true,
                                            cropLeft = (cr.cropLeft + dxSrc).coerceIn(0f, maxL),
                                            cropBottom = (cr.cropBottom - dySrc).coerceIn(0f, maxT)
                                        ))
                                    }
                                    "BR" -> latestMutate(null) { v ->
                                        v.copy(sourceCropping = cr.copy(
                                            enabled = true,
                                            cropRight = (cr.cropRight - dxSrc).coerceIn(0f, maxL),
                                            cropBottom = (cr.cropBottom - dySrc).coerceIn(0f, maxT)
                                        ))
                                    }
                                    "L" -> latestMutate(null) { v ->
                                        v.copy(sourceCropping = cr.copy(enabled = true, cropLeft = (cr.cropLeft + dxSrc).coerceIn(0f, maxL)))
                                    }
                                    "R" -> latestMutate(null) { v ->
                                        v.copy(sourceCropping = cr.copy(enabled = true, cropRight = (cr.cropRight - dxSrc).coerceIn(0f, maxL)))
                                    }
                                    "T" -> latestMutate(null) { v ->
                                        v.copy(sourceCropping = cr.copy(enabled = true, cropTop = (cr.cropTop + dySrc).coerceIn(0f, maxT)))
                                    }
                                    "B" -> latestMutate(null) { v ->
                                        v.copy(sourceCropping = cr.copy(enabled = true, cropBottom = (cr.cropBottom - dySrc).coerceIn(0f, maxT)))
                                    }
                                    else -> {
                                        latestMutate(null) { v ->
                                            val shiftX = dxSrc.coerceIn(-cr.cropLeft, cr.cropRight)
                                            val shiftY = dySrc.coerceIn(-cr.cropTop, cr.cropBottom)
                                            v.copy(sourceCropping = cr.copy(
                                                enabled = true,
                                                cropLeft = (cr.cropLeft + shiftX).coerceIn(0f, maxL),
                                                cropRight = (cr.cropRight - shiftX).coerceIn(0f, maxL),
                                                cropTop = (cr.cropTop + shiftY).coerceIn(0f, maxT),
                                                cropBottom = (cr.cropBottom - shiftY).coerceIn(0f, maxT)
                                            ))
                                        }
                                    }
                                }
                            }
                            "Transform" -> {
                                val cur = latestVer
                                val xf = cur.sourceTransform
                                when (transformHandle) {
                                    "ROTATE" -> {
                                        val angleDeg = Math.toDegrees(
                                            atan2((ch.position.x - w * 0.5f).toDouble(), (h * 0.5f - ch.position.y).toDouble())
                                        ).toFloat().coerceIn(-180f, 180f)
                                        latestMutate(null) { v ->
                                            v.copy(sourceTransform = xf.copy(enabled = true, rotationAngle = angleDeg))
                                        }
                                    }
                                    "SCALE" -> {
                                        val deltaScale = (step.x - step.y) / max(w, h)
                                        val nextZ = (xf.zoomX + deltaScale * 2f).coerceIn(0.25f, 4.0f)
                                        latestMutate(null) { v ->
                                            v.copy(sourceTransform = xf.copy(
                                                enabled = true,
                                                zoomX = nextZ,
                                                zoomY = if (xf.zoomGang) nextZ else xf.zoomY
                                            ))
                                        }
                                    }
                                    else -> {
                                        latestMutate(null) { v ->
                                            v.copy(sourceTransform = xf.copy(
                                                enabled = true,
                                                panX = (xf.panX + step.x / w).coerceIn(-1f, 1f),
                                                tiltY = (xf.tiltY - step.y / h).coerceIn(-1f, 1f)
                                            ))
                                        }
                                    }
                                }
                            }
                            "Mask" -> {
                                val cur = latestVer
                                val node1 = cur.nodeGraph.nodes.firstOrNull()
                                if (node1 != null) {
                                    val pw = node1.powerWindow
                                    val nextPw = if (maskRimMode) {
                                        val dSize = (step.x - step.y) / min(w, h)
                                        val ns = (pw.sizeX + dSize).coerceIn(0.08f, 1.0f)
                                        pw.copy(enabled = true, sizeX = ns, sizeY = ns)
                                    } else {
                                        pw.copy(
                                            enabled = true,
                                            centerX = (pw.centerX + step.x / w).coerceIn(0.05f, 0.95f),
                                            centerY = (pw.centerY + step.y / h).coerceIn(0.05f, 0.95f)
                                        )
                                    }
                                    val updatedNode1 = node1.copy(powerWindow = nextPw)
                                    latestMutate(null) { v ->
                                        v.copy(nodeGraph = v.nodeGraph.copy(nodes = listOf(updatedNode1) + v.nodeGraph.nodes.drop(1)))
                                    }
                                }
                            }
                        }
                    }
                }
            }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 8f || h <= 8f) return@Canvas

        val srcW = (selectedPhoto?.width ?: 1920).coerceAtLeast(200).toFloat()
        val srcH = (selectedPhoto?.height ?: 1280).coerceAtLeast(200).toFloat()

        when (activeTool) {
            "Crop" -> {
                val cr = activeVersion.sourceCropping
                val left = (cr.cropLeft / srcW).coerceIn(0f, 0.45f) * w
                val right = w - (cr.cropRight / srcW).coerceIn(0f, 0.45f) * w
                val top = (cr.cropTop / srcH).coerceIn(0f, 0.45f) * h
                val bottom = h - (cr.cropBottom / srcH).coerceIn(0f, 0.45f) * h
                val cw = (right - left).coerceAtLeast(16f)
                val ch = (bottom - top).coerceAtLeast(16f)

                // Dimmed matte outside crop bounds
                drawRect(Color(0x99000000), Offset(0f, 0f), Size(w, top))
                drawRect(Color(0x99000000), Offset(0f, bottom), Size(w, h - bottom))
                drawRect(Color(0x99000000), Offset(0f, top), Size(left, ch))
                drawRect(Color(0x99000000), Offset(right, top), Size(w - right, ch))

                // Active Crop Rectangle + Rule-of-Thirds Grid
                drawRect(Color.White, Offset(left, top), Size(cw, ch), style = Stroke(2f))
                drawLine(Color(0x77FFFFFF), Offset(left + cw / 3f, top), Offset(left + cw / 3f, bottom), 1f)
                drawLine(Color(0x77FFFFFF), Offset(left + 2f * cw / 3f, top), Offset(left + 2f * cw / 3f, bottom), 1f)
                drawLine(Color(0x77FFFFFF), Offset(left, top + ch / 3f), Offset(right, top + ch / 3f), 1f)
                drawLine(Color(0x77FFFFFF), Offset(left, top + 2f * ch / 3f), Offset(right, top + 2f * ch / 3f), 1f)

                // 4 Corner + 4 Edge Crop Handles
                val hs = 8.dp.toPx()
                val midX = (left + right) * 0.5f
                val midY = (top + bottom) * 0.5f
                listOf(
                    Offset(left, top), Offset(midX, top), Offset(right, top),
                    Offset(left, midY), Offset(right, midY),
                    Offset(left, bottom), Offset(midX, bottom), Offset(right, bottom)
                ).forEach { pt ->
                    drawRect(ResolveColors.CoralRed, Offset(pt.x - hs * 0.5f, pt.y - hs * 0.5f), Size(hs, hs))
                    drawRect(Color.White, Offset(pt.x - hs * 0.5f, pt.y - hs * 0.5f), Size(hs, hs), style = Stroke(1f))
                }

                // Top Tilt Straighten Handle
                val tiltY = (top - 22.dp.toPx()).coerceAtLeast(6f)
                drawLine(Color(0xFF4098F4), Offset(midX, top), Offset(midX, tiltY), 2f)
                drawCircle(Color(0xFF4098F4), radius = 6.dp.toPx(), center = Offset(midX, tiltY))
                drawCircle(Color.White, radius = 3.dp.toPx(), center = Offset(midX, tiltY))
            }
            "Mask" -> {
                val pw = activeVersion.nodeGraph.nodes.firstOrNull()?.powerWindow
                val panOff = if (pw != null && abs(pw.pan) > 1.5f) pw.pan / 100f else (pw?.pan ?: 0f)
                val tiltOff = if (pw != null && abs(pw.tilt) > 1.5f) -pw.tilt / 100f else -(pw?.tilt ?: 0f)
                val aspectMod = ((pw?.aspect ?: 50f) / 50f).coerceIn(0.1f, 4f)
                val cx = ((pw?.centerX ?: 0.5f) + panOff) * w
                val cy = ((pw?.centerY ?: 0.5f) + tiltOff) * h
                val rx = ((pw?.sizeX ?: 0.35f) * aspectMod).coerceAtLeast(0.05f) * w
                val ry = (pw?.sizeY ?: 0.35f).coerceAtLeast(0.05f) * h
                drawOval(
                    color = Color(0xFF4098F4),
                    topLeft = Offset(cx - rx, cy - ry),
                    size = Size(rx * 2f, ry * 2f),
                    style = Stroke(2f)
                )
                drawOval(
                    color = ResolveColors.CoralRed.copy(alpha = 0.55f),
                    topLeft = Offset(cx - rx * 1.15f, cy - ry * 1.15f),
                    size = Size(rx * 2.3f, ry * 2.3f),
                    style = Stroke(1f)
                )
                drawCircle(Color.White, radius = 5.dp.toPx(), center = Offset(cx, cy))
                drawCircle(ResolveColors.CoralRed, radius = 5.dp.toPx(), center = Offset(cx + rx, cy))
            }
            else -> {
                // Transform / Tone 3x3 Rule-of-Thirds + Stem + Handles
                drawRect(Color.White, Offset.Zero, Size(w, h), style = Stroke(1.5f))
                drawLine(Color(0x66FFFFFF), Offset(w / 3f, 0f), Offset(w / 3f, h), 1f)
                drawLine(Color(0x66FFFFFF), Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), 1f)
                drawLine(Color(0x66FFFFFF), Offset(0f, h / 3f), Offset(w, h / 3f), 1f)
                drawLine(Color(0x66FFFFFF), Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), 1f)

                val cx = w * (0.5f + activeVersion.sourceTransform.anchorX * 0.5f)
                val cy = h * (0.5f - activeVersion.sourceTransform.anchorY * 0.5f)
                drawLine(Color.White, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.5f, h * 0.36f), 1.5f)
                drawCircle(Color(0xFF4098F4), radius = 5f, center = Offset(cx, cy))
                drawCircle(Color(0xFF4098F4), radius = 5f, center = Offset(w * 0.5f, h * 0.36f))
                drawCircle(Color.White, radius = 3.5f, center = Offset(cx, cy))

                val hs = 7f
                listOf(
                    Offset(0f, 0f), Offset(w * 0.5f, 0f), Offset(w, 0f),
                    Offset(0f, h * 0.5f), Offset(w, h * 0.5f),
                    Offset(0f, h), Offset(w * 0.5f, h), Offset(w, h)
                ).forEach { pt ->
                    drawRect(Color(0xFF4098F4), Offset(pt.x - hs * 0.5f, pt.y - hs * 0.5f), Size(hs, hs))
                }
            }
        }
    }
}

/**
 * Floating two-tier quick tool HUD beneath the photo canvas for rapid Crop aspect ratios, Transform flips, Tone tweaks, and Mask controls.
 * 日本語: アスペクト比プリセット・回転反転・トーン微調整・マスク切替を素早く行える2段構成フローティングHUD。
 */
@Composable
internal fun PhotoFloatingTwoTierHud(
    activeTool: String,
    selectedPhoto: MediaPoolItem?,
    version: PhotoGradeVersion,
    onSelectTool: (String) -> Unit,
    onMutateVersion: (String?, (PhotoGradeVersion) -> PhotoGradeVersion) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xE01A1B20))
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Tier 1: Mode Switcher (`Transform | Crop | Tone | Mask`)
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                "Transform" to Icons.Default.OpenWith,
                "Crop" to Icons.Default.Crop,
                "Tone" to Icons.Default.Tune,
                "Mask" to Icons.Default.Vignette
            ).forEach { (modeName, icon) ->
                val active = activeTool == modeName
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (active) ResolveColors.ElevatedCardBg else Color.Transparent)
                        .clickable { onSelectTool(modeName) }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(icon, contentDescription = modeName, tint = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                    Text(modeName, fontSize = 10.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted)
                }
            }
        }

        // Tier 2: Contextual Parameter Readouts & Aspect Ratio Preset Pills
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(ResolveColors.CoralRed))
            when (activeTool) {
                "Transform" -> {
                    val xf = version.sourceTransform
                    HudMetricChip("Zoom", "%.2f".format(Locale.US, xf.zoomX))
                    HudMetricChip("Pan", "%.2f".format(Locale.US, xf.panX))
                    HudMetricChip("Tilt", "%.2f".format(Locale.US, xf.tiltY))
                    HudMetricChip("Rot", "%.1f°".format(Locale.US, xf.rotationAngle))
                    Text(
                        text = "Flip H",
                        fontSize = 10.sp,
                        color = if (xf.flipH) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                        modifier = Modifier.clickable {
                            onMutateVersion("Toggled Flip H") { it.copy(sourceTransform = xf.copy(flipH = !xf.flipH)) }
                        }
                    )
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Reset Transform",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(13.dp).clickable {
                            onMutateVersion("Reset Source Transform") { it.copy(sourceTransform = PhotoSourceTransform()) }
                        }
                    )
                }
                "Crop" -> {
                    val srcW = (selectedPhoto?.width ?: 1920).coerceAtLeast(1).toFloat()
                    val srcH = (selectedPhoto?.height ?: 1280).coerceAtLeast(1).toFloat()

                    // Aspect Ratio Preset Pills: Original, 1:1, 4:5, 3:2, 16:9
                    val presets: List<Triple<String, PhotoCropRatio, Float?>> = listOf(
                        Triple("Original", PhotoCropRatio.AS_SHOT, null),
                        Triple("1:1", PhotoCropRatio.RATIO_1_1, 1f),
                        Triple("4:5", PhotoCropRatio.RATIO_4_5, 4f / 5f),
                        Triple("3:2", PhotoCropRatio.RATIO_2_3, if (srcW >= srcH) 3f / 2f else 2f / 3f),
                        Triple("16:9", PhotoCropRatio.RATIO_16_9, 16f / 9f)
                    )
                    presets.forEach { (pillLabel, enumRatio, targetAspect) ->
                        val activeRatio = version.sourceCropping.ratio == enumRatio &&
                            (pillLabel != "Original" || (version.sourceCropping.cropLeft == 0f && version.sourceCropping.cropTop == 0f))
                        ResolvePillButton(
                            text = pillLabel,
                            isPrimaryAccent = activeRatio,
                            height = 20.dp,
                            onClick = {
                                onMutateVersion("Crop Aspect: $pillLabel") { ver ->
                                    if (targetAspect == null) {
                                        ver.copy(sourceCropping = PhotoSourceCropping(enabled = true, ratio = PhotoCropRatio.AS_SHOT))
                                    } else {
                                        val curAspect = srcW / srcH
                                        val (cL, cR, cT, cB) = if (curAspect > targetAspect) {
                                            val keepW = srcH * targetAspect
                                            val trimEach = ((srcW - keepW) * 0.5f).coerceAtLeast(0f)
                                            listOf(trimEach, trimEach, 0f, 0f)
                                        } else {
                                            val keepH = srcW / targetAspect
                                            val trimEach = ((srcH - keepH) * 0.5f).coerceAtLeast(0f)
                                            listOf(0f, 0f, trimEach, trimEach)
                                        }
                                        ver.copy(
                                            sourceCropping = ver.sourceCropping.copy(
                                                enabled = true,
                                                ratio = enumRatio,
                                                cropLeft = cL,
                                                cropRight = cR,
                                                cropTop = cT,
                                                cropBottom = cB
                                            )
                                        )
                                    }
                                }
                            }
                        )
                    }
                    HudMetricChip("Tilt", "%.1f°".format(Locale.US, version.sourceTransform.rotationAngle))
                    HudMetricChip("Soft", "%.0f".format(Locale.US, version.sourceCropping.cropSoftness))
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Reset Crop",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(13.dp).clickable {
                            onMutateVersion("Reset Crop") {
                                it.copy(
                                    sourceCropping = PhotoSourceCropping(),
                                    sourceTransform = it.sourceTransform.copy(rotationAngle = 0f)
                                )
                            }
                        }
                    )
                }
                "Tone" -> {
                    val adj = version.adjustments
                    HudMetricChip("Temp", "%.0f".format(Locale.US, adj.temp))
                    HudMetricChip("Gain", "%.2f".format(Locale.US, adj.gain))
                    HudMetricChip("Contrast", "%.3f".format(Locale.US, adj.contrast))
                    HudMetricChip("Sat", "%.1f".format(Locale.US, adj.saturation))
                }
                "Mask" -> {
                    val node1 = version.nodeGraph.nodes.firstOrNull()
                    val pwEnabled = node1?.powerWindow?.enabled == true
                    ResolvePillButton(
                        text = if (pwEnabled) "Circular Mask: ON" else "Enable Circular Mask",
                        isPrimaryAccent = pwEnabled,
                        height = 20.dp,
                        onClick = {
                            onMutateVersion("Toggled Photo Mask") { ver ->
                                val n1 = ver.nodeGraph.nodes.firstOrNull() ?: return@onMutateVersion ver
                                val updated = n1.copy(
                                    powerWindow = n1.powerWindow.copy(
                                        enabled = !n1.powerWindow.enabled,
                                        shape = PowerWindowShape.CIRCLE
                                    )
                                )
                                ver.copy(nodeGraph = ver.nodeGraph.copy(nodes = listOf(updated) + ver.nodeGraph.nodes.drop(1)))
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun HudMetricChip(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 9.sp, color = ResolveColors.TextMuted)
        Text(value, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextPrimary)
    }
}

// ============================================================================
// CONTACT SHEET GRID (Preserves Native Sensor Aspect Ratio inside Letterboxed Frame!)
// ============================================================================

/**
 * Multi-column contact sheet thumbnail grid supporting star ratings, Pick/Reject badges, multi-selection, and double-click loupe zoom.
 * 日本語: 星レーティング・Pick/Rejectフラグ表示・複数選択・ダブルクリック拡大を備えたコンタクトシート一覧グリッド。
 */
@Composable
internal fun PhotoContactSheetGrid(
    state: ResolveWorkspaceState,
    activeAlbum: PhotoAlbum?,
    photos: List<MediaPoolItem>,
    selectedPhotoIds: Set<String>,
    primarySelectedPhotoId: String?,
    onSelectPhotoWithMods: (MediaPoolItem, Boolean, Boolean) -> Unit,
    onMiddleClickGradeCopy: (MediaPoolItem) -> Unit,
    onDoubleClickOpenSingle: (MediaPoolItem) -> Unit,
    controller: ResolveController
) {
    val context = LocalContext.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 210.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        itemsIndexed(photos, key = { idx, p -> "${idx}_${p.id}" }) { _, photo ->
            val ver = photo.photoVersions.getOrElse(photo.activePhotoVersionIndex.coerceAtLeast(0)) { PhotoGradeVersion() }
            val nativeAspect = (photo.width.coerceAtLeast(1).toFloat() / photo.height.coerceAtLeast(1).toFloat()).coerceIn(0.35f, 3.2f)
            val decW = if (nativeAspect >= 1f) 192 else (192f * nativeAspect).roundToInt().coerceAtLeast(48)
            val decH = if (nativeAspect >= 1f) (192f / nativeAspect).roundToInt().coerceAtLeast(48) else 192

            val fallbackThumb = RealMediaDecoder.rememberMediaThumbnailBitmap(
                item = photo,
                frameIndex = 0L,
                width = decW,
                height = decH
            )
            val gradedThumb by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
                initialValue = null,
                photo.id,
                photo.filePathOrUri,
                photo.proceduralPatternId,
                ver,
                decW,
                decH,
                state.customLutNames,
                state.activeProject.sharedNodes
            ) {
                val sharedNodes = state.activeProject.sharedNodes
                value = withContext(Dispatchers.Default) {
                    val raw = RealMediaDecoder.decodeFramePixels(
                        context = context,
                        item = photo,
                        frameIndex = 0L,
                        width = decW,
                        height = decH,
                        scalingPreset = InputScalingPreset.STRETCH_FRAME_TO_ALL_CORNERS,
                        precision = DecodePrecision.FAST_SCRUB
                    )
                    val graded = ColorGradingEngine.evaluatePhotoVersion(
                        raw,
                        decW,
                        decH,
                        photo.isRawStill,
                        ver,
                        customLuts = controller.customLuts,
                        sharedNodes = sharedNodes
                    )
                    Bitmap.createBitmap(graded, decW, decH, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
            }
            val thumbBmp = gradedThumb ?: fallbackThumb
            val isPrimary = photo.id == primarySelectedPhotoId
            val isMultiSel = photo.id in selectedPhotoIds
            val borderColor = when {
                isPrimary -> ResolveColors.CoralRed
                isMultiSel -> Color(0xFFFF8A65)
                else -> ResolveColors.SubtleBorder
            }
            var cardMenuOpen by remember { mutableStateOf(false) }
            var cardMenuOffset by remember { mutableStateOf(Offset.Zero) }

            Box {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.PanelBodyBg)
                        .border(if (isPrimary || isMultiSel) 2.dp else 1.dp, borderColor, RoundedCornerShape(4.dp))
                        .desktopContextMenu { offset ->
                            if (photo.id !in selectedPhotoIds) {
                                onSelectPhotoWithMods(photo, false, false)
                            }
                            cardMenuOffset = offset
                            cardMenuOpen = true
                        }
                        .photoThumbnailGestures(
                            photo = photo,
                            onSelectWithMods = onSelectPhotoWithMods,
                            onMiddleClickCopy = onMiddleClickGradeCopy,
                            onDoubleClick = { onDoubleClickOpenSingle(photo) }
                        )
                        .padding(6.dp)
                ) {
                    // Letterboxed / Pillarboxed container preserving native `width / height` aspect ratio!
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(132.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFF0E0F12)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = thumbBmp,
                            contentDescription = photo.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        resolveClipColorOrNull(photo.clipColor)?.let { swatch ->
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(photo.name, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${photo.width}×${photo.height}", fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                        if (photo.photoCullState == PhotoCullState.PICK) {
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Default.Favorite, contentDescription = "Pick", tint = Color.White, modifier = Modifier.size(12.dp))
                        } else if (photo.photoCullState == PhotoCullState.REJECT) {
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Default.Cancel, contentDescription = "Rejected", tint = ResolveColors.CoralRed, modifier = Modifier.size(12.dp))
                        }
                        if (photo.photoRatingStars > 0) {
                            Spacer(Modifier.width(4.dp))
                            Text("${photo.photoRatingStars}★", fontSize = 10.sp, color = Color(0xFFF8CD1C))
                        }
                    }
                }

                ResolveCursorContextMenu(
                    expanded = cardMenuOpen,
                    cursorOffsetPx = cardMenuOffset,
                    onDismissRequest = { cardMenuOpen = false },
                    items = buildPhotoThumbnailContextMenuEntries(
                        photo = photo,
                        state = state,
                        activeAlbum = activeAlbum,
                        onMiddleClickGradeCopy = onMiddleClickGradeCopy,
                        controller = controller
                    )
                )
            }
        }
    }
}

// ============================================================================
// 4. CULLING, VERSIONING, COPY/PASTE GRADE & 5-STAR RATING BAR
// ============================================================================

/**
 * Culling & non-destructive versioning bar for 1..5 stars, Pick/Reject flags, color tags, and virtual `PhotoGradeVersion` tabs.
 * 日本語: 1〜5つ星評価、採用／除外フラグ、カラーラベル、および非破壊の仮想現像バージョン (`Version 1..N`) を切り替えるセレクトバー。
 */
@Composable
internal fun PhotoCullingAndVersioningBar(
    state: ResolveWorkspaceState,
    selectedPhoto: MediaPoolItem?,
    activeVersion: PhotoGradeVersion,
    filteredPhotos: List<MediaPoolItem>,
    onSelectPhoto: (MediaPoolItem) -> Unit,
    onCopyGrade: () -> Unit,
    onOpenPasteAttributes: () -> Unit,
    controller: ResolveController
) {
    var versionMenuOpen by remember { mutableStateOf(false) }
    var clipColorMenuOpen by remember { mutableStateOf(false) }
    var flagMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .background(ResolveColors.SubToolbarBg)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: On-Canvas Viewer Tools Toggle + Copy Grade / Paste Attributes Batch Controls
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ResolvePlainTooltip(tooltip = "On-Canvas Photo Tools (Transform / Crop / Tone / Mask)") {
                IconButton(
                    onClick = { controller.updateUi { it.copy(photoShowOnCanvasHud = !it.photoShowOnCanvasHud) } },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "On-Canvas Tools",
                        tint = if (state.photoShowOnCanvasHud) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            ResolvePillButton(
                text = "Copy Grade",
                height = 21.dp,
                enabled = selectedPhoto != null,
                onClick = onCopyGrade
            )
            ResolvePillButton(
                text = if (state.selectedMediaPoolItemIds.size > 1) {
                    "Paste Attrs (${state.selectedMediaPoolItemIds.size})"
                } else {
                    "Paste Attrs..."
                },
                isPrimaryAccent = state.clipboardPhotoVersion != null,
                height = 21.dp,
                enabled = selectedPhoto != null,
                onClick = onOpenPasteAttributes
            )
        }

        Spacer(Modifier.weight(1f))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val visibleIdSet = filteredPhotos.map { it.id }.toSet()
            val targetIds = state.selectedMediaPoolItemIds.filter { it in visibleIdSet }.toSet()
                .ifEmpty { setOfNotNull(selectedPhoto?.id?.takeIf { it in visibleIdSet }) }
            val hasTargets = targetIds.isNotEmpty()
            val cull = selectedPhoto?.photoCullState ?: PhotoCullState.NEUTRAL
            Icon(
                imageVector = if (cull == PhotoCullState.PICK) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = "Pick Photo (P)",
                tint = if (cull == PhotoCullState.PICK) Color.White else ResolveColors.TextMuted,
                modifier = Modifier
                    .size(16.dp)
                    .clickable(enabled = hasTargets) {
                        val next = if (cull == PhotoCullState.PICK) PhotoCullState.NEUTRAL else PhotoCullState.PICK
                        updatePhotoItems(targetIds, controller, "Cull state: $next") { it.copy(photoCullState = next) }
                    }
            )
            Icon(
                imageVector = Icons.Default.RadioButtonUnchecked,
                contentDescription = "Neutral Unpick (U)",
                tint = if (cull == PhotoCullState.NEUTRAL) ResolveColors.TextSecondary else ResolveColors.TextMuted,
                modifier = Modifier
                    .size(14.dp)
                    .clickable(enabled = hasTargets) {
                        updatePhotoItems(targetIds, controller, "Cleared Pick/Reject") { it.copy(photoCullState = PhotoCullState.NEUTRAL) }
                    }
            )
            Icon(
                imageVector = Icons.Default.Cancel,
                contentDescription = "Reject Photo (X)",
                tint = if (cull == PhotoCullState.REJECT) ResolveColors.CoralRed else ResolveColors.TextMuted,
                modifier = Modifier
                    .size(16.dp)
                    .clickable(enabled = hasTargets) {
                        val next = if (cull == PhotoCullState.REJECT) PhotoCullState.NEUTRAL else PhotoCullState.REJECT
                        updatePhotoItems(targetIds, controller, "Cull state: $next") { it.copy(photoCullState = next) }
                    }
            )

            Box {
                Row(
                    modifier = Modifier
                        .height(22.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable(enabled = selectedPhoto != null) { versionMenuOpen = true }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(activeVersion.name, fontSize = 10.sp, color = ResolveColors.TextPrimary)
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                }

                DropdownMenu(
                    expanded = versionMenuOpen,
                    onDismissRequest = { versionMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    selectedPhoto?.photoVersions.orEmpty().forEachIndexed { idx, ver ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = ver.name,
                                    fontSize = 11.sp,
                                    color = if (idx == selectedPhoto?.activePhotoVersionIndex) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                )
                            },
                            onClick = {
                                versionMenuOpen = false
                                updatePhotoItem(selectedPhoto?.id, controller, "Switched to ${ver.name}") {
                                    it.copy(activePhotoVersionIndex = idx)
                                }
                            }
                        )
                    }
                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                    DropdownMenuItem(
                        text = { Text("+ New Version", fontSize = 11.sp, color = ResolveColors.CoralRed) },
                        onClick = {
                            versionMenuOpen = false
                            updatePhotoItem(selectedPhoto?.id, controller, "Created new Photo Grade Version") { item ->
                                val nextNum = item.photoVersions.size + 1
                                val cloned = activeVersion.copy(name = "Version $nextNum")
                                val nextList = item.photoVersions + cloned
                                item.copy(photoVersions = nextList, activePhotoVersionIndex = nextList.lastIndex)
                            }
                        }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                val stars = selectedPhoto?.photoRatingStars ?: 0
                if (stars > 0) {
                    Text(
                        text = "0★",
                        fontSize = 9.sp,
                        color = ResolveColors.TextMuted,
                        modifier = Modifier
                            .clickable(enabled = hasTargets) {
                                updatePhotoItems(targetIds, controller, "Rated 0★") {
                                    it.copy(photoRatingStars = 0)
                                }
                            }
                            .padding(end = 2.dp)
                    )
                }
                for (s in 1..5) {
                    Icon(
                        imageVector = if (s <= stars) Icons.Default.Star else Icons.Default.StarBorder,
                        contentDescription = "$s Stars",
                        tint = if (s <= stars) Color(0xFFF8CD1C) else ResolveColors.TextMuted,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable(enabled = hasTargets) {
                                val nextStars = if (stars == s) 0 else s
                                updatePhotoItems(targetIds, controller, "Rated $nextStars★") {
                                    it.copy(photoRatingStars = nextStars)
                                }
                            }
                    )
                }
            }

            Box {
                val curSwatch = ResolveColors.ClipColorPalette[selectedPhoto?.clipColor.orEmpty()] ?: ResolveColors.TextMuted
                Row(
                    modifier = Modifier.clickable(enabled = hasTargets) { clipColorMenuOpen = true },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).border(1.dp, curSwatch, CircleShape).background(curSwatch.copy(alpha = 0.7f)))
                    Icon(Icons.Default.ExpandMore, contentDescription = "Clip Color", tint = ResolveColors.TextMuted, modifier = Modifier.size(12.dp))
                }
                DropdownMenu(
                    expanded = clipColorMenuOpen,
                    onDismissRequest = { clipColorMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf("Orange", "Teal", "Yellow", "Lime", "Violet", "Pink", "").forEach { cName ->
                        DropdownMenuItem(
                            text = { Text(if (cName.isEmpty()) "Clear Clip Color" else cName, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                clipColorMenuOpen = false
                                updatePhotoItems(targetIds, controller, "Updated Photo Clip Color") { it.copy(clipColor = cName) }
                            }
                        )
                    }
                }
            }

            Box {
                Row(
                    modifier = Modifier.clickable(enabled = hasTargets) { flagMenuOpen = true },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.BookmarkBorder,
                        contentDescription = "Photo Flag",
                        tint = selectedPhoto?.flags?.firstOrNull()?.let { ResolveColors.MarkerColorPalette[it] } ?: ResolveColors.TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(12.dp))
                }
                DropdownMenu(
                    expanded = flagMenuOpen,
                    onDismissRequest = { flagMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf("Blue", "Red", "Green", "Yellow", "").forEach { flag ->
                        DropdownMenuItem(
                            text = { Text(if (flag.isEmpty()) "Clear Flags" else "Flag: $flag", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                flagMenuOpen = false
                                updatePhotoItems(targetIds, controller, "Updated Photo Flags") {
                                    it.copy(flags = if (flag.isEmpty()) emptyList() else listOf(flag))
                                }
                            }
                        )
                    }
                }
            }

            val curIdx = filteredPhotos.indexOfFirst { it.id == selectedPhoto?.id }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Previous Photo",
                tint = if (curIdx > 0) ResolveColors.TextPrimary else ResolveColors.TextDisabled,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(enabled = curIdx > 0) { onSelectPhoto(filteredPhotos[curIdx - 1]) }
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Next Photo",
                tint = if (curIdx >= 0 && curIdx < filteredPhotos.lastIndex) ResolveColors.TextPrimary else ResolveColors.TextDisabled,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(enabled = curIdx >= 0 && curIdx < filteredPhotos.lastIndex) { onSelectPhoto(filteredPhotos[curIdx + 1]) }
            )
        }
    }
}

internal fun updatePhotoItems(
    photoIds: Set<String>,
    controller: ResolveController,
    banner: String?,
    transform: (MediaPoolItem) -> MediaPoolItem
) {
    if (photoIds.isEmpty()) return
    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, banner) { proj ->
        proj.copy(mediaPool = proj.mediaPool.map { if (it.id in photoIds) transform(it) else it })
    }
}

internal fun updatePhotoItem(
    photoId: String?,
    controller: ResolveController,
    banner: String?,
    transform: (MediaPoolItem) -> MediaPoolItem
) {
    if (photoId == null) return
    updatePhotoItems(setOf(photoId), controller, banner, transform)
}

// ============================================================================
// 5. BOTTOM NUMBERED FILMSTRIP (Preserves Native Aspect Ratio + Multi-Select + Middle-Click Copy)
// ============================================================================

/**
 * Horizontal photo filmstrip with live star/flag/search filtering and multi-select batch grade actions.
 * 日本語: 星評価・フラグ・キーワードによる絞り込みと複数選択一括操作を備えた下部フィルムストリップ。
 */
@Composable
internal fun PhotoBottomFilmstripAndFilters(
    state: ResolveWorkspaceState,
    activeAlbum: PhotoAlbum?,
    filteredPhotos: List<MediaPoolItem>,
    selectedPhotoIds: Set<String>,
    primarySelectedPhotoId: String?,
    onSelectPhotoWithMods: (MediaPoolItem, Boolean, Boolean) -> Unit,
    onMiddleClickGradeCopy: (MediaPoolItem) -> Unit,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var sortMenuOpen by remember { mutableStateOf(false) }
    val criteria = activeAlbum?.filterCriteria ?: PhotoFilterCriteria()

    val mutateAlbum: ((PhotoAlbum) -> PhotoAlbum) -> Unit = { transform ->
        if (activeAlbum != null) {
            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { proj ->
                proj.copy(
                    photoAlbums = proj.photoAlbums.map { if (it.id == activeAlbum.id) transform(it) else it }
                )
            }
        }
    }

    Row(modifier = modifier.background(Color(0xFF1D1E22))) {
        Column(
            modifier = Modifier
                .width(168.dp)
                .fillMaxHeight()
                .background(Color(0xFF191A1E))
                .padding(8.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (criteria.enabled) ResolveColors.CoralRed else ResolveColors.TextDisabled)
                        .clickable { mutateAlbum { it.copy(filterCriteria = criteria.copy(enabled = !criteria.enabled)) } }
                )
                Spacer(Modifier.width(6.dp))
                Text("Filters", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reset Filters",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier.size(13.dp).clickable {
                        mutateAlbum { it.copy(filterCriteria = PhotoFilterCriteria()) }
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = "Filter Picks Only",
                    tint = if (criteria.enabled && criteria.picksOnly) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier.size(15.dp).clickable {
                        mutateAlbum {
                            val next = !criteria.picksOnly
                            it.copy(filterCriteria = criteria.copy(enabled = true, picksOnly = next))
                        }
                    }
                )
                Icon(
                    imageVector = Icons.Default.Block,
                    contentDescription = "Hide Rejected",
                    tint = if (criteria.enabled && criteria.hideRejected) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier.size(15.dp).clickable {
                        mutateAlbum {
                            val next = !criteria.hideRejected
                            it.copy(filterCriteria = criteria.copy(enabled = true, hideRejected = next))
                        }
                    }
                )
                Text(
                    text = if (criteria.enabled && criteria.minStars > 0) "${criteria.minStars}★+" else "★All",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (criteria.enabled && criteria.minStars > 0) Color(0xFFF8CD1C) else ResolveColors.TextMuted,
                    modifier = Modifier.clickable {
                        val nextMin = when (criteria.minStars) {
                            0 -> 4
                            4 -> 5
                            else -> 0
                        }
                        mutateAlbum { it.copy(filterCriteria = criteria.copy(enabled = nextMin > 0 || criteria.picksOnly, minStars = nextMin)) }
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box {
                    Row(
                        modifier = Modifier.clickable { sortMenuOpen = true },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Sort, contentDescription = "Sort Order", tint = ResolveColors.TextSecondary, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(activeAlbum?.sortOrder?.label ?: "Clip Name", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    }
                    DropdownMenu(
                        expanded = sortMenuOpen,
                        onDismissRequest = { sortMenuOpen = false },
                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                    ) {
                        PhotoSortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = { Text("Sort: ${order.label}", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                onClick = {
                                    sortMenuOpen = false
                                    mutateAlbum { it.copy(sortOrder = order) }
                                }
                            )
                        }
                    }
                }

                Text(
                    text = if (activeAlbum?.ascending != false) "↑ Asc" else "↓ Desc",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted,
                    modifier = Modifier.clickable {
                        mutateAlbum { it.copy(ascending = !it.ascending) }
                    }
                )
            }
        }

        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        LazyRow(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(filteredPhotos, key = { idx, p -> "${idx}_${p.id}" }) { idx, photo ->
                val isPrimary = photo.id == primarySelectedPhotoId
                val isMulti = photo.id in selectedPhotoIds
                val ver = photo.photoVersions.getOrElse(photo.activePhotoVersionIndex.coerceAtLeast(0)) { PhotoGradeVersion() }
                val nativeAspect = (photo.width.coerceAtLeast(1).toFloat() / photo.height.coerceAtLeast(1).toFloat()).coerceIn(0.35f, 3.2f)
                val decW = if (nativeAspect >= 1f) 144 else (144f * nativeAspect).roundToInt().coerceAtLeast(48)
                val decH = if (nativeAspect >= 1f) (144f / nativeAspect).roundToInt().coerceAtLeast(48) else 144

                val fallbackThumb = RealMediaDecoder.rememberMediaThumbnailBitmap(
                    item = photo,
                    frameIndex = 0L,
                    width = decW,
                    height = decH
                )
                val gradedThumb by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
                    initialValue = null,
                    photo.id,
                    photo.filePathOrUri,
                    photo.proceduralPatternId,
                    ver,
                    decW,
                    decH,
                    state.customLutNames,
                    state.activeProject.sharedNodes
                ) {
                    val sharedNodes = state.activeProject.sharedNodes
                    value = withContext(Dispatchers.Default) {
                        val raw = RealMediaDecoder.decodeFramePixels(
                            context = context,
                            item = photo,
                            frameIndex = 0L,
                            width = decW,
                            height = decH,
                            scalingPreset = InputScalingPreset.STRETCH_FRAME_TO_ALL_CORNERS,
                            precision = DecodePrecision.FAST_SCRUB
                        )
                        val graded = ColorGradingEngine.evaluatePhotoVersion(
                            raw,
                            decW,
                            decH,
                            photo.isRawStill,
                            ver,
                            customLuts = controller.customLuts,
                            sharedNodes = sharedNodes
                        )
                        Bitmap.createBitmap(graded, decW, decH, Bitmap.Config.ARGB_8888).asImageBitmap()
                    }
                }
                val thumbBmp = gradedThumb ?: fallbackThumb
                val borderCol = when {
                    isPrimary -> ResolveColors.CoralRed
                    isMulti -> Color(0xFFFF8A65)
                    else -> ResolveColors.SubtleBorder
                }
                var stripMenuOpen by remember { mutableStateOf(false) }
                var stripMenuOffset by remember { mutableStateOf(Offset.Zero) }

                Box {
                    Column(
                        modifier = Modifier
                            .width(126.dp)
                            .desktopContextMenu { offset ->
                                if (photo.id !in selectedPhotoIds) {
                                    onSelectPhotoWithMods(photo, false, false)
                                }
                                stripMenuOffset = offset
                                stripMenuOpen = true
                            }
                            .photoThumbnailGestures(
                                photo = photo,
                                onSelectWithMods = onSelectPhotoWithMods,
                                onMiddleClickCopy = onMiddleClickGradeCopy
                            )
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Box(
                                modifier = Modifier
                                    .background(Color(0xFF2C2D34), RoundedCornerShape(2.dp))
                                    .padding(horizontal = 4.dp)
                            ) {
                                Text("%02d".format(Locale.US, idx + 1), fontSize = 9.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (photo.photoRatingStars > 0) {
                                    Text("${photo.photoRatingStars}★", fontSize = 8.sp, color = Color(0xFFF8CD1C))
                                }
                                Text("V${photo.activePhotoVersionIndex + 1}/${photo.photoVersions.size}", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        // Letterboxed frame preserving native `width / height` aspect ratio (`ContentScale.Fit`)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(76.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0xFF0E0F12))
                                .border(
                                    width = if (isPrimary || isMulti) 2.dp else 1.dp,
                                    color = borderCol,
                                    shape = RoundedCornerShape(3.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = thumbBmp,
                                contentDescription = photo.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (photo.photoCullState == PhotoCullState.PICK) {
                                Icon(
                                    imageVector = Icons.Default.Favorite,
                                    contentDescription = "Pick Heart",
                                    tint = Color.White,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(4.dp)
                                        .size(12.dp)
                                )
                            } else if (photo.photoCullState == PhotoCullState.REJECT) {
                                Icon(
                                    imageVector = Icons.Default.Cancel,
                                    contentDescription = "Rejected",
                                    tint = ResolveColors.CoralRed,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(4.dp)
                                        .size(12.dp)
                                )
                            }
                            resolveClipColorOrNull(photo.clipColor)?.let { swatch ->
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(4.dp)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = if (photo.isRawStill) "RAW" else "STILL",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextSecondary
                            )
                            Text(
                                text = "${photo.width}×${photo.height}",
                                fontSize = 8.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextMuted
                            )
                        }
                    }

                    ResolveCursorContextMenu(
                        expanded = stripMenuOpen,
                        cursorOffsetPx = stripMenuOffset,
                        onDismissRequest = { stripMenuOpen = false },
                        items = buildPhotoThumbnailContextMenuEntries(
                            photo = photo,
                            state = state,
                            activeAlbum = activeAlbum,
                            onMiddleClickGradeCopy = onMiddleClickGradeCopy,
                            controller = controller
                        )
                    )
                }
            }
        }
    }
}

