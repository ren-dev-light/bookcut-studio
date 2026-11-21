/**
 * Floating Video Scopes Window & Phosphor-Accumulated Scope Bitmap/Vector Renderer (`ui.color`).
 *
 * Provides the draggable `FloatingVideoScopesWindow` overlay and `LiveVideoScopeCanvas`, which
 * synthesizes broadcast-grade graticules (IRE 0..1023 scales, SMPTE vectorscope `[R][Mg][B][Cy][G][Yl]`
 * targets + Skin Tone I-Line, CIE 1931 xy & 1976 u'v' spectral horseshoe loci + reference gamut
 * triangles), additive phosphor trace bitmaps (`packPhosphorScopePixel`), min/max Extents envelopes,
 * and real-time `Display Qualifier Focus` rings synced to the viewer cursor.
 *
 * 日本語 (Japanese):
 * BookCut Studio フローティング・ビデオスコープウィンドウおよび蛍光体蓄積スコープ描画エンジン (`ui.color`)。
 * ドラッグ移動可能な `FloatingVideoScopesWindow` と、放送基準の目盛線（0..1023 IREスケール、ベクトルスコープ6色ターゲットと
 * スキントーンIライン、CIE 1931 xy / 1976 u'v' 馬蹄形スペクトル軌跡と色域三角形）、蛍光体加算合成ビットマップ
 * (`packPhosphorScopePixel`)、Extents包絡線、およびビューアカーソル連動ターゲットリングを描画する `LiveVideoScopeCanvas` を実装します。
 */
package io.github.bookcut.studio.ui.color

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.color.ScopeAnalysisResult
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draggable Floating Video Scopes Window (`Workspace > Video Scopes > On`, `Ctrl+Shift+W`):
 * Supports `1 / 2 / 4`-Up Scope Layouts, `Extents`, `Low Pass Filter`, per-quadrant scope selectors,
 * and live `Display Qualifier Focus` target rings!
 *
 * 日本語: 1/2/4分割レイアウト切替・Extents・ローパスフィルタ・クオリファイアフォーカスリングを備えたドラッグ移動可能なフローティングスコープウィンドウ。
 */
@Composable
fun FloatingVideoScopesWindow(
    scopeData: ScopeAnalysisResult,
    primaryScopeType: ScopeViewType,
    onSelectPrimaryScopeType: (ScopeViewType) -> Unit,
    scopesLayoutCount: Int,
    onChangeScopesLayoutCount: (Int) -> Unit,
    quadrantTypes: List<ScopeViewType>,
    onChangeQuadrantType: (Int, ScopeViewType) -> Unit,
    showExtents: Boolean,
    onToggleExtents: () -> Unit,
    lowPassFilter: Boolean,
    onToggleLowPassFilter: () -> Unit,
    viewerHoveredRgb: Triple<Float, Float, Float>? = null,
    viewerHoveredCoord: Pair<Float, Float>? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    colorizeWaveformParam: Boolean? = null,
    onToggleColorizeWaveformParam: (() -> Unit)? = null,
    vectorscope2xZoomParam: Boolean? = null,
    onToggleVectorscope2xParam: (() -> Unit)? = null,
    cieGamutSpaceParam: ResolveColorSpace? = null,
    onSelectCieGamutSpaceParam: ((ResolveColorSpace) -> Unit)? = null,
    displayQualifierFocusParam: Boolean? = null,
    onToggleDisplayQualifierFocusParam: (() -> Unit)? = null,
    scopeColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    scopeGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4
) {
    var winOffsetX by remember { mutableFloatStateOf(48f) }
    var winOffsetY by remember { mutableFloatStateOf(64f) }
    var localColorizeWaveform by remember { mutableStateOf(true) }
    var localVectorscope2xZoom by remember { mutableStateOf(false) }
    var localCieGamutSpace by remember { mutableStateOf(ResolveColorSpace.REC_709) }
    var localDisplayQualifierFocus by remember { mutableStateOf(true) }

    val colorizeWaveform = colorizeWaveformParam ?: localColorizeWaveform
    val toggleColorizeWaveform: () -> Unit = {
        if (onToggleColorizeWaveformParam != null) onToggleColorizeWaveformParam()
        else localColorizeWaveform = !localColorizeWaveform
    }
    val vectorscope2xZoom = vectorscope2xZoomParam ?: localVectorscope2xZoom
    val toggleVectorscope2x: () -> Unit = {
        if (onToggleVectorscope2xParam != null) onToggleVectorscope2xParam()
        else localVectorscope2xZoom = !localVectorscope2xZoom
    }
    val cieGamutSpace = cieGamutSpaceParam ?: localCieGamutSpace
    val selectCieGamutSpace: (ResolveColorSpace) -> Unit = { cs ->
        if (onSelectCieGamutSpaceParam != null) onSelectCieGamutSpaceParam(cs)
        else localCieGamutSpace = cs
    }
    val displayQualifierFocus = displayQualifierFocusParam ?: localDisplayQualifierFocus
    val toggleDisplayQualifierFocus: () -> Unit = {
        if (onToggleDisplayQualifierFocusParam != null) onToggleDisplayQualifierFocusParam()
        else localDisplayQualifierFocus = !localDisplayQualifierFocus
    }

    Column(
        modifier = modifier
            .offset { IntOffset(winOffsetX.roundToInt(), winOffsetY.roundToInt()) }
            .size(width = 480.dp, height = 340.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(ResolveColors.PanelBodyBg)
            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
    ) {
        // Draggable Window Title Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.PanelHeaderBg)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        winOffsetX = (winOffsetX + dragAmount.x).coerceIn(-240f, 1600f)
                        winOffsetY = (winOffsetY + dragAmount.y).coerceIn(0f, 960f)
                    }
                }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Video Scopes", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                listOf(1, 2, 4).forEach { count ->
                    val active = scopesLayoutCount == count
                    Text(
                        text = "${count}-Up",
                        fontSize = 9.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (active) ResolveColors.ElevatedCardBg else Color.Transparent)
                            .clickable { onChangeScopesLayoutCount(count) }
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
                NodeToolbarChip(
                    label = "Extents",
                    accent = if (showExtents) ResolveColors.FairlightFxAmber else ResolveColors.TextMuted,
                    onClick = onToggleExtents
                )
                NodeToolbarChip(
                    label = "LPF",
                    accent = if (lowPassFilter) ResolveColors.ColorRgbPortGreen else ResolveColors.TextMuted,
                    onClick = onToggleLowPassFilter
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (scopesLayoutCount <= 1) {
                    ScopeViewType.entries.forEach { st ->
                        val active = st == primaryScopeType
                        val lbl = when (st) {
                            ScopeViewType.CIE_CHROMATICITY -> "31"
                            ScopeViewType.CIE_1976_UV -> "76"
                            else -> st.displayName.take(3)
                        }
                        Text(
                            text = lbl,
                            fontSize = 8.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.clickable { onSelectPrimaryScopeType(st) }
                        )
                    }
                }
                Text(
                    text = "×",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextSecondary,
                    modifier = Modifier.clickable { onClose() }.padding(horizontal = 4.dp)
                )
            }
        }

        ScopesMultiGridBody(
            scopesLayoutCount = scopesLayoutCount,
            onChangeScopesLayoutCount = onChangeScopesLayoutCount,
            primaryScopeType = primaryScopeType,
            onSelectPrimaryScopeType = onSelectPrimaryScopeType,
            quadrantTypes = quadrantTypes,
            onChangeQuadrantType = onChangeQuadrantType,
            scopeData = scopeData,
            colorizeWaveform = colorizeWaveform,
            onToggleColorizeWaveform = toggleColorizeWaveform,
            vectorscope2xZoom = vectorscope2xZoom,
            onToggleVectorscope2x = toggleVectorscope2x,
            cieGamutSpace = cieGamutSpace,
            onSelectCieGamutSpace = selectCieGamutSpace,
            showExtents = showExtents,
            onToggleExtents = onToggleExtents,
            lowPassFilter = lowPassFilter,
            onToggleLowPassFilter = onToggleLowPassFilter,
            displayQualifierFocus = displayQualifierFocus,
            onToggleDisplayQualifierFocus = toggleDisplayQualifierFocus,
            viewerHoveredRgb = viewerHoveredRgb,
            viewerHoveredCoord = viewerHoveredCoord,
            scopeColorSpace = scopeColorSpace,
            scopeGamma = scopeGamma,
            modifier = Modifier.weight(1f).fillMaxWidth()
        )
    }
}

/**
 * Packs floating-point RGB phosphor intensities into a tone-mapped 8-bit ARGB scope bitmap pixel.
 * 日本語: 浮動小数点のRGB蛍光体蓄積輝度をトーンマッピングし、8bit ARGBスコープピクセル値へ変換します。
 */
internal fun packPhosphorScopePixel(
    count: Int,
    expectedSmoothHits: Float,
    baseR: Int,
    baseG: Int,
    baseB: Int
): Int {
    if (count <= 0) return 0
    val norm = count.toFloat() / (expectedSmoothHits * 5.2f).coerceAtLeast(1f)
    val energy = sqrt(norm.coerceIn(0f, 1f))
    val alpha = ((0.30f + 0.70f * energy) * 255f).roundToInt().coerceIn(48, 255)
    val hot = ((norm - 0.48f) * 0.46f).coerceIn(0f, 0.50f)
    val r = (baseR + (255 - baseR) * hot).roundToInt().coerceIn(0, 255)
    val g = (baseG + (255 - baseG) * hot).roundToInt().coerceIn(0, 255)
    val b = (baseB + (255 - baseB) * hot).roundToInt().coerceIn(0, 255)
    return (alpha shl 24) or (r shl 16) or (g shl 8) or b
}

/**
 * Hardware-blitted phosphor bitmap + vector graticule `Canvas` rendering Parade, Waveform, Vectorscope, Histogram, CIE 1931 xy, and CIE 1976 u'v'.
 * 日本語: パレード・波形・ベクトルスコープ・ヒストグラム・CIE 1931 xy・CIE 1976 u'v' の蛍光体トレースと基準目盛線を高精度描画するスコープ `Canvas`。
 */
@Composable
internal fun LiveVideoScopeCanvas(
    scopeType: ScopeViewType,
    data: ScopeAnalysisResult,
    colorizeWaveform: Boolean = false,
    vectorscope2xZoom: Boolean = false,
    cieGamutSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    showExtents: Boolean = false,
    viewerHoveredRgb: Triple<Float, Float, Float>? = null,
    viewerHoveredCoord: Pair<Float, Float>? = null,
    scopeColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    scopeGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4
) {
    val traceBitmap: ImageBitmap? = remember(data, scopeType, colorizeWaveform, vectorscope2xZoom) {
        when (scopeType) {
            ScopeViewType.PARADE -> {
                val cols = data.paradeCols.coerceAtLeast(1)
                val bins = data.paradeBins.coerceAtLeast(1)
                if (data.paradeR.isEmpty() || data.paradeG.isEmpty() || data.paradeB.isEmpty()) null
                else {
                    val bmpW = cols * 3
                    val bmpH = bins
                    val buf = IntArray(bmpW * bmpH)
                    fun renderThird(arr: IntArray, thirdIdx: Int, baseR: Int, baseG: Int, baseB: Int) {
                        val xOff = thirdIdx * cols
                        for (cx in 0 until cols) {
                            var colSum = 0
                            for (by in 0 until bins) {
                                val idx = by * cols + cx
                                if (idx < arr.size) colSum += arr[idx]
                            }
                            val expectedSmooth = (colSum / 88f).coerceAtLeast(1f)
                            for (by in 0 until bins) {
                                val idx = by * cols + cx
                                val c = if (idx < arr.size) arr[idx] else 0
                                if (c > 0) {
                                    val py = (bmpH - 1 - by).coerceIn(0, bmpH - 1)
                                    buf[py * bmpW + xOff + cx] = packPhosphorScopePixel(c, expectedSmooth, baseR, baseG, baseB)
                                }
                            }
                        }
                    }
                    renderThird(data.paradeR, 0, 236, 62, 58)
                    renderThird(data.paradeG, 1, 58, 224, 72)
                    renderThird(data.paradeB, 2, 68, 122, 255)
                    Bitmap.createBitmap(buf, bmpW, bmpH, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
            }

            ScopeViewType.WAVEFORM -> {
                val cols = data.paradeCols.coerceAtLeast(1)
                val bins = data.paradeBins.coerceAtLeast(1)
                if (colorizeWaveform) {
                    if (data.paradeR.isEmpty() || data.paradeG.isEmpty() || data.paradeB.isEmpty()) null
                    else {
                        val buf = IntArray(cols * bins)
                        for (cx in 0 until cols) {
                            var colSum = 0
                            for (by in 0 until bins) {
                                val idx = by * cols + cx
                                if (idx < data.paradeR.size) colSum += data.paradeR[idx]
                            }
                            val expectedSmooth = (colSum / 88f).coerceAtLeast(1f)
                            val denom = (expectedSmooth * 5.2f).coerceAtLeast(1f)
                            for (by in 0 until bins) {
                                val idx = by * cols + cx
                                val cr = if (idx < data.paradeR.size) data.paradeR[idx] else 0
                                val cg = if (idx < data.paradeG.size) data.paradeG[idx] else 0
                                val cb = if (idx < data.paradeB.size) data.paradeB[idx] else 0
                                if (cr > 0 || cg > 0 || cb > 0) {
                                    val er = if (cr > 0) (0.30f + 0.70f * sqrt((cr / denom).coerceIn(0f, 1f))) else 0f
                                    val eg = if (cg > 0) (0.30f + 0.70f * sqrt((cg / denom).coerceIn(0f, 1f))) else 0f
                                    val eb = if (cb > 0) (0.30f + 0.70f * sqrt((cb / denom).coerceIn(0f, 1f))) else 0f
                                    // Additive RGB overlay sums aligned channels to pure White
                                    val outR = (er * 242f + eg * 24f + eb * 24f).roundToInt().coerceIn(0, 255)
                                    val outG = (eg * 232f + er * 22f + eb * 34f).roundToInt().coerceIn(0, 255)
                                    val outB = (eb * 255f + er * 20f + eg * 28f).roundToInt().coerceIn(0, 255)
                                    val outA = (maxOf(er, eg, eb) * 255f).roundToInt().coerceIn(48, 255)
                                    val py = (bins - 1 - by).coerceIn(0, bins - 1)
                                    buf[py * cols + cx] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                                }
                            }
                        }
                        Bitmap.createBitmap(buf, cols, bins, Bitmap.Config.ARGB_8888).asImageBitmap()
                    }
                } else {
                    if (data.waveformLuma.isEmpty()) null
                    else {
                        val buf = IntArray(cols * bins)
                        for (cx in 0 until cols) {
                            var colSum = 0
                            for (by in 0 until bins) {
                                val idx = by * cols + cx
                                if (idx < data.waveformLuma.size) colSum += data.waveformLuma[idx]
                            }
                            val expectedSmooth = (colSum / 88f).coerceAtLeast(1f)
                            for (by in 0 until bins) {
                                val idx = by * cols + cx
                                val c = if (idx < data.waveformLuma.size) data.waveformLuma[idx] else 0
                                if (c > 0) {
                                    val py = (bins - 1 - by).coerceIn(0, bins - 1)
                                    buf[py * cols + cx] = packPhosphorScopePixel(c, expectedSmooth, 232, 226, 206)
                                }
                            }
                        }
                        Bitmap.createBitmap(buf, cols, bins, Bitmap.Config.ARGB_8888).asImageBitmap()
                    }
                }
            }

            ScopeViewType.VECTORSCOPE -> {
                val dim = data.vectorscopeDim.coerceAtLeast(2)
                if (data.vectorscopeBins.isEmpty()) null
                else {
                    val buf = IntArray(dim * dim)
                    var nonZero = 0
                    var sumHits = 0L
                    for (v in data.vectorscopeBins) {
                        if (v > 0) {
                            nonZero++
                            sumHits += v
                        }
                    }
                    val meanHits = if (nonZero > 0) (sumHits.toFloat() / nonZero.toFloat()).coerceAtLeast(1f) else 1f
                    val halfVec = (dim / 2).toFloat()
                    val vecScale = (dim - 4).coerceAtLeast(1).toFloat()
                    if (!vectorscope2xZoom) {
                        for (vy in 0 until dim) {
                            for (vx in 0 until dim) {
                                val idx = vy * dim + vx
                                val c = if (idx < data.vectorscopeBins.size) data.vectorscopeBins[idx] else 0
                                if (c > 0) {
                                    val cb = (vx - halfVec) / vecScale
                                    val cr = (halfVec - vy) / vecScale
                                    val tintR = (215f + cr * 165f).roundToInt().coerceIn(120, 255)
                                    val tintB = (210f + cb * 175f).roundToInt().coerceIn(120, 255)
                                    val tintG = (225f - 70f * cr - 35f * cb).roundToInt().coerceIn(120, 255)
                                    buf[vy * dim + vx] = packPhosphorScopePixel(c, meanHits, tintR, tintG, tintB)
                                }
                            }
                        }
                    } else {
                        // Inverse bilinear sampling at 2x zoom so there are zero 1px checkerboard gaps!
                        for (dy in 0 until dim) {
                            val fy = (dy - halfVec) * 0.5f + halfVec
                            val y0 = kotlin.math.floor(fy).toInt()
                            val y1 = y0 + 1
                            if (y1 < 0 || y0 >= dim) continue
                            val wy = (fy - y0).coerceIn(0f, 1f)
                            val cy0 = y0.coerceIn(0, dim - 1)
                            val cy1 = y1.coerceIn(0, dim - 1)
                            for (dx in 0 until dim) {
                                val fx = (dx - halfVec) * 0.5f + halfVec
                                val x0 = kotlin.math.floor(fx).toInt()
                                val x1 = x0 + 1
                                if (x1 < 0 || x0 >= dim) continue
                                val wx = (fx - x0).coerceIn(0f, 1f)
                                val cx0 = x0.coerceIn(0, dim - 1)
                                val cx1 = x1.coerceIn(0, dim - 1)
                                val v00 = data.vectorscopeBins.getOrElse(cy0 * dim + cx0) { 0 }
                                val v10 = data.vectorscopeBins.getOrElse(cy0 * dim + cx1) { 0 }
                                val v01 = data.vectorscopeBins.getOrElse(cy1 * dim + cx0) { 0 }
                                val v11 = data.vectorscopeBins.getOrElse(cy1 * dim + cx1) { 0 }
                                if (v00 == 0 && v10 == 0 && v01 == 0 && v11 == 0) continue
                                val interp = (v00 * (1f - wx) + v10 * wx) * (1f - wy) +
                                    (v01 * (1f - wx) + v11 * wx) * wy
                                val effCount = kotlin.math.ceil(interp.toDouble()).toInt()
                                if (effCount > 0) {
                                    val cb = (fx - halfVec) / vecScale
                                    val cr = (halfVec - fy) / vecScale
                                    val tintR = (215f + cr * 165f).roundToInt().coerceIn(120, 255)
                                    val tintB = (210f + cb * 175f).roundToInt().coerceIn(120, 255)
                                    val tintG = (225f - 70f * cr - 35f * cb).roundToInt().coerceIn(120, 255)
                                    buf[dy * dim + dx] = packPhosphorScopePixel(effCount, meanHits, tintR, tintG, tintB)
                                }
                            }
                        }
                    }
                    Bitmap.createBitmap(buf, dim, dim, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
            }

            else -> null
        }
    }

    val focus = remember(viewerHoveredRgb, viewerHoveredCoord, scopeColorSpace, scopeGamma) {
        val rgb = viewerHoveredRgb
        if (rgb == null) null
        else VideoScopesEngine.projectRgbToScopeFocus(
            r01 = rgb.first,
            g01 = rgb.second,
            b01 = rgb.third,
            normX = viewerHoveredCoord?.first ?: 0.5f,
            colorSpace = scopeColorSpace,
            gamma = scopeGamma
        )
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        if (size.width <= 8f || size.height <= 8f) return@Canvas
        val isPolarOrCie = scopeType == ScopeViewType.VECTORSCOPE ||
            scopeType == ScopeViewType.CIE_CHROMATICITY ||
            scopeType == ScopeViewType.CIE_1976_UV
        val leftPad = if (isPolarOrCie || size.width < 180.dp.toPx()) 0f else 28.dp.toPx()
        val plotW = (size.width - leftPad).coerceAtLeast(16f)
        val plotH = size.height.coerceAtLeast(16f)

        fun drawFocusRing(pt: Offset, ringColor: Color = Color(0xFFFFEB3B)) {
            val rPx = 5.5.dp.toPx()
            drawCircle(Color.Black.copy(alpha = 0.85f), radius = rPx + 1.5f, center = pt, style = Stroke(width = 2.4f))
            drawCircle(ringColor, radius = rPx, center = pt, style = Stroke(width = 1.6f))
            drawCircle(Color.White, radius = 1.6.dp.toPx(), center = pt)
        }

        if (!isPolarOrCie) {
            // 9 horizontal 10-bit graticule lines (0..1023)
            for (g in 0..8) {
                val y = (g / 8f) * plotH
                drawLine(
                    color = ResolveColors.ScopeGraticule,
                    start = Offset(leftPad, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f
                )
            }
        }

        when (scopeType) {
            ScopeViewType.PARADE -> {
                if (traceBitmap != null) {
                    drawImage(
                        image = traceBitmap,
                        dstOffset = IntOffset(leftPad.roundToInt(), 0),
                        dstSize = IntSize(plotW.roundToInt().coerceAtLeast(1), plotH.roundToInt().coerceAtLeast(1)),
                        filterQuality = FilterQuality.Low
                    )
                }
                if (showExtents && data.paradeCols > 1 && data.paradeBins > 1) {
                    val cols = data.paradeCols
                    val maxBin = (data.paradeBins - 1).coerceAtLeast(1).toFloat()
                    val thirdW = plotW / 3f
                    fun drawExtentEnvelope(arr: IntArray, thirdIdx: Int, col: Color) {
                        if (arr.size < cols) return
                        val path = Path()
                        var started = false
                        val xBase = leftPad + thirdIdx * thirdW
                        for (cx in 0 until cols) {
                            val b = arr[cx]
                            if (b in 0 until data.paradeBins) {
                                val px = xBase + (cx.toFloat() / (cols - 1).coerceAtLeast(1)) * thirdW
                                val py = plotH - (b.toFloat() / maxBin) * plotH
                                if (!started) {
                                    path.moveTo(px, py)
                                    started = true
                                } else {
                                    path.lineTo(px, py)
                                }
                            }
                        }
                        if (started) drawPath(path, col, style = Stroke(width = 1.3f))
                    }
                    drawExtentEnvelope(data.paradeMaxR, 0, Color(0xFFFF8A80))
                    drawExtentEnvelope(data.paradeMinR, 0, Color(0xFFFF8A80).copy(alpha = 0.75f))
                    drawExtentEnvelope(data.paradeMaxG, 1, Color(0xFF9CFF9E))
                    drawExtentEnvelope(data.paradeMinG, 1, Color(0xFF9CFF9E).copy(alpha = 0.75f))
                    drawExtentEnvelope(data.paradeMaxB, 2, Color(0xFF82B1FF))
                    drawExtentEnvelope(data.paradeMinB, 2, Color(0xFF82B1FF).copy(alpha = 0.75f))
                }
                if (focus != null) {
                    val thirdW = plotW / 3f
                    drawFocusRing(Offset(leftPad + focus.normX * thirdW, (1f - focus.r01) * plotH), ResolveColors.ScopeRed)
                    drawFocusRing(Offset(leftPad + thirdW + focus.normX * thirdW, (1f - focus.g01) * plotH), ResolveColors.ScopeGreen)
                    drawFocusRing(Offset(leftPad + 2f * thirdW + focus.normX * thirdW, (1f - focus.b01) * plotH), ResolveColors.ScopeBlue)
                }
            }

            ScopeViewType.WAVEFORM -> {
                if (traceBitmap != null) {
                    drawImage(
                        image = traceBitmap,
                        dstOffset = IntOffset(leftPad.roundToInt(), 0),
                        dstSize = IntSize(plotW.roundToInt().coerceAtLeast(1), plotH.roundToInt().coerceAtLeast(1)),
                        filterQuality = FilterQuality.Low
                    )
                }
                if (showExtents && data.paradeCols > 1 && data.paradeBins > 1) {
                    val cols = data.paradeCols
                    val maxBin = (data.paradeBins - 1).coerceAtLeast(1).toFloat()
                    fun drawWaveEnvelope(arr: IntArray, col: Color) {
                        if (arr.size < cols) return
                        val path = Path()
                        var started = false
                        for (cx in 0 until cols) {
                            val b = arr[cx]
                            if (b in 0 until data.paradeBins) {
                                val px = leftPad + (cx.toFloat() / (cols - 1).coerceAtLeast(1)) * plotW
                                val py = plotH - (b.toFloat() / maxBin) * plotH
                                if (!started) {
                                    path.moveTo(px, py)
                                    started = true
                                } else {
                                    path.lineTo(px, py)
                                }
                            }
                        }
                        if (started) drawPath(path, col, style = Stroke(width = 1.4f))
                    }
                    drawWaveEnvelope(data.waveformMaxY, Color(0xFFFFD54F))
                    drawWaveEnvelope(data.waveformMinY, Color(0xFFFFD54F).copy(alpha = 0.75f))
                }
                if (focus != null) {
                    val fx = leftPad + focus.normX * plotW
                    drawFocusRing(Offset(fx, (1f - focus.luma01) * plotH))
                }
            }

            ScopeViewType.VECTORSCOPE -> {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val radius = (min(size.width, size.height) * 0.45f).coerceAtLeast(4f)

                // Outer graticule rings & crosshairs
                drawCircle(ResolveColors.ScopeGraticule, radius = radius, center = Offset(cx, cy), style = Stroke(1.2f))
                drawCircle(ResolveColors.ScopeGraticule, radius = radius * 0.5f, center = Offset(cx, cy), style = Stroke(0.8f))
                drawLine(ResolveColors.ScopeGraticule, Offset(cx - radius, cy), Offset(cx + radius, cy), 1f)
                drawLine(ResolveColors.ScopeGraticule, Offset(cx, cy - radius), Offset(cx, cy + radius), 1f)

                // Skin Tone Indicator I-Line (~123 deg in Cb/Cr vectorscope: upper-left quadrant between R & Yl!)
                val iLineRad = Math.toRadians(-123.0)
                drawLine(
                    color = Color(0xFFD9A679).copy(alpha = 0.85f),
                    start = Offset(cx, cy),
                    end = Offset(
                        cx + (radius * cos(iLineRad)).toFloat(),
                        cy + (radius * sin(iLineRad)).toFloat()
                    ),
                    strokeWidth = 1.6f
                )

                // 6 Broadcast Rec.709 75% Chrominance Target Boxes (R, Mg, B, Cy, G, Yl — scaled by 2x when zoomed!)
                val vDimSafe = data.vectorscopeDim.coerceAtLeast(16)
                val vecScaleRatio = (vDimSafe - 4).toFloat() / vDimSafe.toFloat()
                val z = if (vectorscope2xZoom) 2f else 1f
                val cbCrToRadius = vecScaleRatio * 2f * z
                val rec709Targets75 = listOf(
                    Triple(0.75f, 0f, 0f) to ResolveColors.ScopeRed,        // Red
                    Triple(0.75f, 0f, 0.75f) to Color(0xFFE056FD),          // Magenta
                    Triple(0f, 0f, 0.75f) to ResolveColors.ScopeBlue,       // Blue
                    Triple(0f, 0.75f, 0.75f) to Color(0xFF00E4F9),          // Cyan
                    Triple(0f, 0.75f, 0f) to ResolveColors.ScopeGreen,      // Green
                    Triple(0.75f, 0.75f, 0f) to Color(0xFFF8CD1C)           // Yellow
                )
                clipRect(0f, 0f, size.width, size.height) {
                    rec709Targets75.forEach { (rgb75, col) ->
                        val (tr, tg, tb) = rgb75
                        val ty709 = 0.2126f * tr + 0.7152f * tg + 0.0722f * tb
                        val tCb = (tb - ty709) / 1.8556f
                        val tCr = (tr - ty709) / 1.5748f
                        val tx = cx + tCb * cbCrToRadius * radius
                        val ty = cy - tCr * cbCrToRadius * radius
                        drawRect(
                            color = col.copy(alpha = 0.85f),
                            topLeft = Offset(tx - 4.dp.toPx(), ty - 4.dp.toPx()),
                            size = Size(8.dp.toPx(), 8.dp.toPx()),
                            style = Stroke(1.2f)
                        )
                    }
                }

                if (traceBitmap != null) {
                    val boxSide = (radius * 2f).roundToInt().coerceAtLeast(4)
                    drawImage(
                        image = traceBitmap,
                        dstOffset = IntOffset((cx - radius).roundToInt(), (cy - radius).roundToInt()),
                        dstSize = IntSize(boxSide, boxSide),
                        filterQuality = FilterQuality.Low
                    )
                }

                if (focus != null) {
                    val tx = (cx + focus.vecCb * cbCrToRadius * radius).coerceIn(0f, size.width)
                    val ty = (cy - focus.vecCr * cbCrToRadius * radius).coerceIn(0f, size.height)
                    drawFocusRing(Offset(tx, ty))
                }
            }

            ScopeViewType.HISTOGRAM -> {
                val refPeak = VideoScopesEngine.computeHistogramReferencePeak(
                    data.histogramR,
                    data.histogramG,
                    data.histogramB,
                    data.histogramLuma
                )
                fun drawCurve(hist: IntArray, col: Color, fillAlpha: Float) {
                    if (hist.isEmpty()) return
                    val strokePath = Path()
                    val fillPath = Path()
                    val count = min(256, hist.size)
                    fillPath.moveTo(leftPad, plotH)
                    for (i in 0 until count) {
                        val v = if (i < hist.size) hist[i] else 0
                        val x = leftPad + (i / 255f) * plotW
                        val normH = (v.toFloat() / refPeak).coerceIn(0f, 1f)
                        val y = plotH - normH * (plotH - 2f)
                        if (i == 0) strokePath.moveTo(x, y) else strokePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    fillPath.lineTo(leftPad + plotW, plotH)
                    fillPath.close()
                    if (fillAlpha > 0f) {
                        drawPath(fillPath, col.copy(alpha = fillAlpha))
                    }
                    drawPath(strokePath, col, style = Stroke(width = 1.3f))
                }
                drawCurve(data.histogramLuma, ResolveColors.ScopeLuma.copy(alpha = 0.65f), 0.08f)
                drawCurve(data.histogramR, ResolveColors.ScopeRed, 0.14f)
                drawCurve(data.histogramG, ResolveColors.ScopeGreen, 0.14f)
                drawCurve(data.histogramB, ResolveColors.ScopeBlue, 0.14f)

                if (focus != null) {
                    val lx = leftPad + focus.luma01 * plotW
                    drawLine(Color(0xAAFFEB3B), Offset(lx, 0f), Offset(lx, plotH), 1.3f)
                    drawFocusRing(Offset(lx, plotH * 0.5f))
                }
            }

            ScopeViewType.CIE_CHROMATICITY -> {
                // CIE 1931 xy Chromaticity Diagram
                val pad = 14.dp.toPx()
                val cw = (size.width - pad * 1.6f).coerceAtLeast(16f)
                val ch = (size.height - pad * 1.4f).coerceAtLeast(16f)
                val ox = pad
                val oy = 4.dp.toPx()

                fun mapCie(x: Float, y: Float): Offset = Offset(
                    x = ox + (x / VideoScopesEngine.CIE_MAX_X).coerceIn(0f, 1.05f) * cw,
                    y = oy + ch - (y / VideoScopesEngine.CIE_MAX_Y).coerceIn(0f, 1.05f) * ch
                )

                for (gx in 0..8) {
                    drawLine(ResolveColors.ScopeGraticule.copy(alpha = 0.45f), mapCie(gx * 0.1f, 0f), mapCie(gx * 0.1f, 0.9f), 0.8f)
                }
                for (gy in 0..9) {
                    drawLine(ResolveColors.ScopeGraticule.copy(alpha = 0.45f), mapCie(0f, gy * 0.1f), mapCie(0.85f, gy * 0.1f), 0.8f)
                }

                val locus = VideoScopesEngine.SPECTRAL_LOCUS_XY
                if (locus.size >= 4) {
                    val path = Path()
                    for (k in locus.indices step 2) {
                        val pt = mapCie(locus[k], locus[k + 1])
                        if (k == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                    }
                    path.close()
                    drawPath(path, Color(0xFF9EA0AA), style = Stroke(width = 1.3f))
                }

                val tri = ColorScienceEngine.gamutTriangleChromaticities(cieGamutSpace)
                val rPt = mapCie(tri[0], tri[1])
                val gPt = mapCie(tri[2], tri[3])
                val bPt = mapCie(tri[4], tri[5])
                val triPath = Path().apply {
                    moveTo(rPt.x, rPt.y)
                    lineTo(gPt.x, gPt.y)
                    lineTo(bPt.x, bPt.y)
                    close()
                }
                drawPath(triPath, Color(0xFFD8BA5A).copy(alpha = 0.85f), style = Stroke(width = 1.3f))
                drawCircle(ResolveColors.ScopeRed, 3.dp.toPx(), rPt)
                drawCircle(ResolveColors.ScopeGreen, 3.dp.toPx(), gPt)
                drawCircle(ResolveColors.ScopeBlue, 3.dp.toPx(), bPt)

                val d65 = mapCie(0.3127f, 0.3290f)
                val cross = 5.dp.toPx()
                drawLine(Color.White.copy(alpha = 0.85f), Offset(d65.x - cross, d65.y), Offset(d65.x + cross, d65.y), 1.2f)
                drawLine(Color.White.copy(alpha = 0.85f), Offset(d65.x, d65.y - cross), Offset(d65.x, d65.y + cross), 1.2f)

                val cDim = data.cieDim.coerceAtLeast(2)
                if (data.cie1931Bins.isNotEmpty()) {
                    var nonZero = 0
                    var sumV = 0L
                    for (v in data.cie1931Bins) if (v > 0) { nonZero++; sumV += v }
                    val meanBin = if (nonZero > 0) (sumV.toFloat() / nonZero.toFloat()).coerceAtLeast(1f) else 1f
                    val dotSz = (cw / cDim.toFloat()).coerceAtLeast(1.6f)
                    for (cyIdx in 0 until cDim) {
                        for (cxIdx in 0 until cDim) {
                            val idx = cyIdx * cDim + cxIdx
                            val count = if (idx in data.cie1931Bins.indices) data.cie1931Bins[idx] else 0
                            if (count > 0) {
                                val chX = (cxIdx.toFloat() / (cDim - 1)) * VideoScopesEngine.CIE_MAX_X
                                val chY = (cyIdx.toFloat() / (cDim - 1)) * VideoScopesEngine.CIE_MAX_Y
                                val pt = mapCie(chX, chY)
                                val energy = sqrt((count.toFloat() / (meanBin * 4f)).coerceIn(0f, 1f))
                                val alpha = (0.35f + 0.65f * energy).coerceIn(0f, 1f)
                                val dotCol = Color(
                                    red = (chX * 1.45f).coerceIn(0.25f, 1f),
                                    green = (chY * 1.35f).coerceIn(0.25f, 1f),
                                    blue = ((1f - chX - chY) * 1.55f).coerceIn(0.25f, 1f),
                                    alpha = alpha
                                )
                                drawRect(dotCol, Offset(pt.x - dotSz * 0.5f, pt.y - dotSz * 0.5f), Size(dotSz, dotSz))
                            }
                        }
                    }
                }

                if (focus != null) {
                    drawFocusRing(mapCie(focus.cieX, focus.cieY))
                }
            }

            ScopeViewType.CIE_1976_UV -> {
                // CIE 1976 UCS u'v' Chromaticity Diagram
                val pad = 14.dp.toPx()
                val cw = (size.width - pad * 1.6f).coerceAtLeast(16f)
                val ch = (size.height - pad * 1.4f).coerceAtLeast(16f)
                val ox = pad
                val oy = 4.dp.toPx()

                fun mapUv(u: Float, v: Float): Offset = Offset(
                    x = ox + (u / VideoScopesEngine.CIE_MAX_U).coerceIn(0f, 1.05f) * cw,
                    y = oy + ch - (v / VideoScopesEngine.CIE_MAX_V).coerceIn(0f, 1.05f) * ch
                )

                for (gu in 0..6) {
                    drawLine(ResolveColors.ScopeGraticule.copy(alpha = 0.45f), mapUv(gu * 0.1f, 0f), mapUv(gu * 0.1f, 0.65f), 0.8f)
                }
                for (gv in 0..6) {
                    drawLine(ResolveColors.ScopeGraticule.copy(alpha = 0.45f), mapUv(0f, gv * 0.1f), mapUv(0.65f, gv * 0.1f), 0.8f)
                }

                val locusUv = VideoScopesEngine.SPECTRAL_LOCUS_UV
                if (locusUv.size >= 4) {
                    val path = Path()
                    for (k in locusUv.indices step 2) {
                        val pt = mapUv(locusUv[k], locusUv[k + 1])
                        if (k == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                    }
                    path.close()
                    drawPath(path, Color(0xFF8FD3E8), style = Stroke(width = 1.3f))
                }

                val tri = ColorScienceEngine.gamutTriangleChromaticities(cieGamutSpace)
                val rUv = VideoScopesEngine.xyToUvPrime(tri[0], tri[1])
                val gUv = VideoScopesEngine.xyToUvPrime(tri[2], tri[3])
                val bUv = VideoScopesEngine.xyToUvPrime(tri[4], tri[5])
                val rPt = mapUv(rUv.first, rUv.second)
                val gPt = mapUv(gUv.first, gUv.second)
                val bPt = mapUv(bUv.first, bUv.second)
                val triPath = Path().apply {
                    moveTo(rPt.x, rPt.y)
                    lineTo(gPt.x, gPt.y)
                    lineTo(bPt.x, bPt.y)
                    close()
                }
                drawPath(triPath, Color(0xFFD8BA5A).copy(alpha = 0.85f), style = Stroke(width = 1.3f))
                drawCircle(ResolveColors.ScopeRed, 3.dp.toPx(), rPt)
                drawCircle(ResolveColors.ScopeGreen, 3.dp.toPx(), gPt)
                drawCircle(ResolveColors.ScopeBlue, 3.dp.toPx(), bPt)

                val d65Uv = VideoScopesEngine.xyToUvPrime(0.3127f, 0.3290f)
                val d65 = mapUv(d65Uv.first, d65Uv.second)
                val cross = 5.dp.toPx()
                drawLine(Color.White.copy(alpha = 0.85f), Offset(d65.x - cross, d65.y), Offset(d65.x + cross, d65.y), 1.2f)
                drawLine(Color.White.copy(alpha = 0.85f), Offset(d65.x, d65.y - cross), Offset(d65.x, d65.y + cross), 1.2f)

                val cDim = data.cieDim.coerceAtLeast(2)
                if (data.cie1976Bins.isNotEmpty()) {
                    var nonZero = 0
                    var sumV = 0L
                    for (v in data.cie1976Bins) if (v > 0) { nonZero++; sumV += v }
                    val meanBin = if (nonZero > 0) (sumV.toFloat() / nonZero.toFloat()).coerceAtLeast(1f) else 1f
                    val dotSz = (cw / cDim.toFloat()).coerceAtLeast(1.6f)
                    for (cvIdx in 0 until cDim) {
                        for (cuIdx in 0 until cDim) {
                            val idx = cvIdx * cDim + cuIdx
                            val count = if (idx in data.cie1976Bins.indices) data.cie1976Bins[idx] else 0
                            if (count > 0) {
                                val chU = (cuIdx.toFloat() / (cDim - 1)) * VideoScopesEngine.CIE_MAX_U
                                val chV = (cvIdx.toFloat() / (cDim - 1)) * VideoScopesEngine.CIE_MAX_V
                                val pt = mapUv(chU, chV)
                                val energy = sqrt((count.toFloat() / (meanBin * 4f)).coerceIn(0f, 1f))
                                val alpha = (0.35f + 0.65f * energy).coerceIn(0f, 1f)
                                val dotCol = Color(
                                    red = (chU * 1.85f).coerceIn(0.25f, 1f),
                                    green = (chV * 1.55f).coerceIn(0.25f, 1f),
                                    blue = ((1f - chU - chV * 0.85f) * 1.45f).coerceIn(0.25f, 1f),
                                    alpha = alpha
                                )
                                drawRect(dotCol, Offset(pt.x - dotSz * 0.5f, pt.y - dotSz * 0.5f), Size(dotSz, dotSz))
                            }
                        }
                    }
                }

                if (focus != null) {
                    drawFocusRing(mapUv(focus.cieUPrime, focus.cieVPrime))
                }
            }
        }
    }
}

