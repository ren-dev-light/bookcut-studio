/**
 * BookCut Studio — Cut Page Transitions/Titles/Effects Drawers, Smart Action Strip & Upper Overview Timeline
 * (`CutToolboxAndOverviewTimeline.kt`).
 *
 * Bundles the creative toolbox drawers, Smart Edit action bar, and full-sequence Upper Overview Timeline:
 * - [CutTransitionsDrawer], [CutTitlesDrawer], [CutEffectsDrawer] + catalog models ([CutTransitionCategory],
 *   [CutTitleTemplate], [CutEffectEntry] including `VFX Composition` & OGraf templates).
 * - [CutContextualActionStrip] & [CutActionButton]: Undo/Redo, all 6 Smart Edit buttons (`Smart Insert`,
 *   `Append`, `Ripple Overwrite`, `Close Up`, `Place on Top`, `Source Overwrite`), permanently visible
 *   `Cut` / `Dissolve` / `Smooth Cut` quick transition pills, and `Boring Detector` jump-cut/long-take highlighter.
 * - [CutUpperOverviewTimeline]: Edge-to-edge full-timeline overview bar with click/drag scrubbing, horizontal
 *   clip move/reorder dragging, Boring Detector hazard ticks, and translucent **Viewport Indicator Box**
 *   reflecting the Lower Detail Timeline's visible frame window.
 *
 * 【日本語概要】
 * BookCut Studio — カットページ・トランジション／タイトル／エフェクトドロワー・スマート編集バー＆上部オーバービュータイムライン
 * (`CutToolboxAndOverviewTimeline.kt`)。
 * - [CutTransitionsDrawer]・[CutTitlesDrawer]・[CutEffectsDrawer]：トランジション、タイトル、映像／音声FX・ジェネレーター（`VFX Composition`・OGraf対応）のドロワー群。
 * - [CutContextualActionStrip]：Undo/Redo、6種のスマート編集ボタン、常時表示の `Cut`／`Dissolve`／`Smooth Cut` トランジションボタン、および長尺カット・ジャンプカットを可視化する `Boring Detector`。
 * - [CutUpperOverviewTimeline]：シーケンス全体を左端から右端まで常時俯瞰し、スクラブ移動・クリップドラッグ並べ替え・下部タイムラインの表示範囲枠（ビューポートボックス）を描画する上部タイムライン。
 */

package io.github.bookcut.studio.ui.cut

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed as lazyListItemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.gfx.ProceduralFrameGenerator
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
import io.github.bookcut.studio.ui.edit.ResolveCompactAudioMixer
import io.github.bookcut.studio.ui.edit.ResolveDockedKeyframesPanel
import io.github.bookcut.studio.ui.edit.ResolveNleInspectorPanel
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import java.util.Locale
import java.util.UUID
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density

/**
 * Grouped transition category (`Dissolve`, `Iris`, `Motion`, `Shape`, `Wipe`) in the Cut Transitions drawer.
 *
 * 【日本語】カットページのトランジションドロワーにおけるカテゴリ別トランジション一覧モデル。
 */
internal data class CutTransitionCategory(
    val category: String,
    val items: List<String>
)

internal val CUT_TRANSITION_CATEGORIES = listOf(
    CutTransitionCategory(
        "Dissolve",
        listOf("Additive Dissolve", "Blur Dissolve", "Cross Dissolve", "Dip To Color Dissolve", "Non-Additive Dissolve", "Smooth Cut")
    ),
    CutTransitionCategory(
        "Iris",
        listOf("Arrow Iris", "Cross Iris", "Diamond Iris", "Eye Iris", "Hexagon Iris", "Oval Iris", "Pentagon Iris", "Square Iris", "Triangle Iris")
    ),
    CutTransitionCategory(
        "Motion",
        listOf("Barn Door", "Push", "Slide", "Split")
    ),
    CutTransitionCategory(
        "Shape",
        listOf("Box", "Heart", "Star", "Triangle Left", "Triangle Right")
    ),
    CutTransitionCategory(
        "Wipe",
        listOf("Band Wipe", "Clock Wipe", "Edge Wipe", "Venetian Blind Wipe")
    )
)

/**
 * Built-in or OGraf title preset exposed in the Cut Page Titles drawer (`Text`, `Text+`, `Lower Thirds`, `Scroll`).
 *
 * 【日本語】カットページのタイトルドロワーに表示される組み込み／OGrafタイトルテンプレート定義。
 */
internal data class CutTitleTemplate(
    val id: String,
    val name: String,
    val generatorType: String,
    val defaultText: String,
    val category: String,
    val ografManifest: OgrafManifest? = null,
    val badge: String? = null
)

internal val CUT_TITLE_TEMPLATES = listOf(
    CutTitleTemplate("title_text", "Text", "Text", "Basic Title", "Titles"),
    CutTitleTemplate("title_text_plus", "Text+", "Text+", "BookCut Studio", "Titles"),
    CutTitleTemplate("title_multitext", "MultiText", "MultiText", "Headline  |  Subhead", "Titles"),
    CutTitleTemplate("title_lower_left", "Left Lower Third", "Lower Third", "Speaker Name — Title", "Lower Thirds"),
    CutTitleTemplate("title_lower_mid", "Middle Lower Third", "Lower Third", "Location — Chapter 1", "Lower Thirds"),
    CutTitleTemplate("title_lower_right", "Right Lower Third", "Lower Third", "Live Feed — Studio A", "Lower Thirds"),
    CutTitleTemplate("title_scroll", "Scroll", "Scroll", "Directed by\nDirector Name\nExecutive Producer\nStudio Production", "VFX Titles"),
    CutTitleTemplate("title_clean", "Clean and Simple", "Text+", "BOOKCUT STUDIO", "VFX Titles")
)

/**
 * Video FX, Audio FX, Generator (`VFX Composition`, `Adjustment Clip`, test bars), or OGraf entry in the Cut Effects drawer.
 *
 * 【日本語】カットページのエフェクトドロワーに並ぶStudio FX・Audio FX・ジェネレーター・OGraf項目定義。
 */
internal data class CutEffectEntry(
    val id: String,
    val displayName: String,
    val category: String,
    val isGeneratorClip: Boolean = false,
    val ografManifest: OgrafManifest? = null,
    val badge: String? = null
)

internal val CUT_EFFECT_ENTRIES = listOf(
    CutEffectEntry("fx_blur", "Gaussian Blur", "Studio FX"),
    CutEffectEntry("fx_box_blur", "Box Blur", "Studio FX"),
    CutEffectEntry("fx_dir_blur", "Directional Blur", "Studio FX"),
    CutEffectEntry("fx_zoom_blur", "Zoom Blur", "Studio FX"),
    CutEffectEntry("fx_glow", "Glow", "Studio FX"),
    CutEffectEntry("fx_light_rays", "Light Rays", "Studio FX"),
    CutEffectEntry("fx_filmlook", "Film Look Creator", "Studio FX"),
    CutEffectEntry("fx_film_grain", "Film Grain", "Studio FX"),
    CutEffectEntry("fx_vignette", "Vignette", "Studio FX"),
    CutEffectEntry("fx_chrom_ab", "Chromatic Aberration", "Studio FX"),
    CutEffectEntry("fx_prism", "Prism Blur", "Studio FX"),
    CutEffectEntry("fx_mosaic", "Mosaic Blur", "Studio FX"),
    CutEffectEntry("fx_cam_shake", "Camera Shake", "Studio FX"),
    CutEffectEntry("fx_sharpen", "Sharpen", "Studio FX"),
    CutEffectEntry("fx_contrast_pop", "Contrast Pop", "Studio FX"),
    CutEffectEntry("gen_adj", "Adjustment Clip", "Effects", isGeneratorClip = true),
    CutEffectEntry("gen_fusion_comp", "VFX Composition", "Generators", isGeneratorClip = true),
    CutEffectEntry("gen_smpte", "SMPTE Color Bar", "Generators", isGeneratorClip = true),
    CutEffectEntry("gen_ebu", "EBU Color Bar", "Generators", isGeneratorClip = true),
    CutEffectEntry("gen_hdr_bars", "HDR BT.2111 Color Bar", "Generators", isGeneratorClip = true),
    CutEffectEntry("gen_four_grad", "Four Color Gradient", "Generators", isGeneratorClip = true),
    CutEffectEntry("gen_solid", "Solid Color", "Generators", isGeneratorClip = true),
    CutEffectEntry("afx_dial_proc", "Dialogue Processor", "Audio FX"),
    CutEffectEntry("afx_reverb", "Reverb", "Audio FX"),
    CutEffectEntry("afx_limiter", "Limiter", "Audio FX")
)


/**
 * Cut Page Transitions asset drawer supporting instant Smart-Indicator application and drag-to-edit-point.
 *
 * 【日本語】スマートインジケータ位置へのワンクリック適用および編集点へのドラッグ配置に対応したトランジションドロワー。
 */
@Composable
internal fun CutTransitionsDrawer(
    selectedType: String,
    favoriteEffectIds: Set<String> = emptySet(),
    controller: ResolveController,
    onSelectAndApply: (String, Boolean) -> Unit,
    onCommitDrop: (ResolveDragPayload, Offset) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var subTab by remember { mutableStateOf("Video") }
    val audioCategory = remember {
        CutTransitionCategory("Cross Fade", listOf("Cross Fade +3 dB", "Cross Fade 0 dB", "Cross Fade -3 dB"))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            listOf("Video", "Audio", "Favorites").forEach { tab ->
                Text(
                    text = tab,
                    fontSize = 11.sp,
                    fontWeight = if (subTab == tab) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (subTab == tab) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                    modifier = Modifier.clickable { subTab = tab }
                )
            }
            Spacer(Modifier.weight(1f))
            ResolveTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = "Search",
                modifier = Modifier.width(120.dp)
            )
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val baseCategories = when (subTab) {
                "Audio" -> listOf(audioCategory)
                "Favorites" -> (CUT_TRANSITION_CATEGORIES + audioCategory).mapNotNull { cat ->
                    val favItems = cat.items.filter { itemName ->
                        itemName in favoriteEffectIds || favoriteEffectIds.any { it.equals(itemName, ignoreCase = true) }
                    }
                    if (favItems.isEmpty()) null else CutTransitionCategory(cat.category, favItems)
                }
                else -> CUT_TRANSITION_CATEGORIES
            }

            val visibleCategories = baseCategories.mapNotNull { cat ->
                val filtered = cat.items.filter { search.isBlank() || it.contains(search, ignoreCase = true) }
                if (filtered.isEmpty()) null else CutTransitionCategory(cat.category, filtered)
            }

            if (visibleCategories.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (subTab == "Favorites") {
                            "No favorite transitions yet. Tap ★ on any transition to pin it here."
                        } else {
                            "No matching transitions."
                        },
                        fontSize = 10.5.sp,
                        color = ResolveColors.TextMuted
                    )
                }
            }

            visibleCategories.forEach { cat ->
                val isAudioItemCat = cat.category == "Cross Fade"
                Text(
                    text = cat.category,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextSecondary
                )
                cat.items.chunked(3).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowItems.forEach { itemName ->
                            val isSelected = selectedType == itemName
                            val isDefault = itemName == "Cross Dissolve" || itemName == "Cross Fade 0 dB"
                            val isFav = itemName in favoriteEffectIds || favoriteEffectIds.any { it.equals(itemName, ignoreCase = true) }
                            val payloadCat = if (isAudioItemCat) "Audio Transition" else "Video Transition"
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isSelected) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                                    .border(
                                        width = 0.5.dp,
                                        color = if (isSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                        shape = RoundedCornerShape(3.dp)
                                    )
                                    .cutPayloadDragSource(
                                        payload = ResolveDragPayload.EffectTemplate(itemName, itemName, payloadCat),
                                        controller = controller,
                                        onCommitDrop = onCommitDrop
                                    )
                                    .clickable { onSelectAndApply(itemName, isAudioItemCat) }
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (isDefault) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .size(3.dp, 9.dp)
                                            .background(ResolveColors.CoralRed)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CompareArrows,
                                        contentDescription = null,
                                        tint = ResolveColors.TextMuted,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = itemName,
                                        fontSize = 10.sp,
                                        color = ResolveColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = if (isFav) "Remove Favorite" else "Add Favorite",
                                        tint = if (isFav) Color(0xFFF59E0B) else ResolveColors.TextDisabled,
                                        modifier = Modifier
                                            .size(11.dp)
                                            .clickable {
                                                controller.updateUi { ui ->
                                                    val nextFavs = if (isFav) {
                                                        ui.favoriteEffectIds.filterNot { it.equals(itemName, ignoreCase = true) }.toSet()
                                                    } else {
                                                        ui.favoriteEffectIds + itemName
                                                    }
                                                    ui.copy(favoriteEffectIds = nextFavs)
                                                }
                                            }
                                    )
                                }
                            }
                        }
                        repeat(3 - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Cut Page Titles asset drawer (`Titles`, `Lower Thirds`, `VFX Titles`, `OGraf`) with one-click `V2` placement and drag support.
 *
 * 【日本語】ワンクリックでの上位トラック配置およびドラッグ配置に対応したカットページ用タイトルドロワー。
 */
@Composable
internal fun CutTitlesDrawer(
    templates: List<CutTitleTemplate>,
    selectedTemplate: CutTitleTemplate?,
    controller: ResolveController,
    onSelectTemplate: (CutTitleTemplate) -> Unit,
    onQuickPlaceTitle: (CutTitleTemplate) -> Unit,
    onCommitDrop: (ResolveDragPayload, Offset) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        ResolvePanelHeader(
            title = "Titles",
            subtitle = "Text+ / OGraf / Workshop (${templates.size})",
            trailing = {
                Box(
                    modifier = Modifier
                        .height(20.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.CoralRedDim)
                        .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                        .clickable {
                            controller.updateUi {
                                it.copy(
                                    editingWorkshopTemplateId = null,
                                    showMotionGraphicsWorkshopModal = true
                                )
                            }
                        }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = rStr("+ Workshop", "+ ワークショップ"),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                }
            }
        )
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 140.dp),
            contentPadding = PaddingValues(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(templates, key = { idx, item -> "${idx}_${item.id}" }) { _, tmpl ->
                val active = selectedTemplate?.id == tmpl.id
                val currentTmpl by rememberUpdatedState(tmpl)
                val currentSelect by rememberUpdatedState(onSelectTemplate)
                val currentPlace by rememberUpdatedState(onQuickPlaceTitle)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (active) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                        .border(1.dp, if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .cutPayloadDragSource(
                            payload = ResolveDragPayload.EffectTemplate(tmpl.id, tmpl.name, "Title"),
                            controller = controller,
                            onCommitDrop = onCommitDrop
                        )
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { currentSelect(currentTmpl) },
                                onDoubleTap = { currentPlace(currentTmpl) }
                            )
                        }
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tmpl.name,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (tmpl.badge != null) {
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (tmpl.badge == "Workshop") Color(0x33EE5340) else Color(0x33F59E0B))
                                    .border(0.5.dp, if (tmpl.badge == "Workshop") ResolveColors.CoralRed else Color(0xFFF59E0B), RoundedCornerShape(3.dp))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = tmpl.badge,
                                    fontSize = 7.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (tmpl.badge == "Workshop") ResolveColors.CoralRed else Color(0xFFFBBF24)
                                )
                            }
                        } else {
                            Text(tmpl.category, fontSize = 9.sp, color = ResolveColors.TextMuted)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .background(Color(0xFF141518), RoundedCornerShape(3.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            tmpl.defaultText.replace("\n", " • "),
                            fontSize = 10.sp,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Cut Page Effects & Generators drawer (`Studio FX`, `Generators`, `Audio FX`, `OGraf`) with search and drag/apply.
 *
 * 【日本語】検索フィルタ・選択クリップへの即時適用・ドラッグ配置を備えたエフェクト＆ジェネレータードロワー。
 */
@Composable
internal fun CutEffectsDrawer(
    entries: List<CutEffectEntry>,
    selectedEntry: CutEffectEntry,
    controller: ResolveController,
    onSelectEntry: (CutEffectEntry) -> Unit,
    onDoubleClickApply: (CutEffectEntry) -> Unit,
    onCommitDrop: (ResolveDragPayload, Offset) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        ResolvePanelHeader(title = "Effects", subtitle = "Studio FX / OGraf / Generators / Audio FX")
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            entries.groupBy { it.category }.forEach { (cat, items) ->
                Text(cat, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                items.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        pair.forEach { entry ->
                            val active = selectedEntry.id == entry.id
                            val currentEntry by rememberUpdatedState(entry)
                            val currentSelect by rememberUpdatedState(onSelectEntry)
                            val currentDoubleApply by rememberUpdatedState(onDoubleClickApply)

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (active) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                                    .border(0.5.dp, if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                    .cutPayloadDragSource(
                                        payload = ResolveDragPayload.EffectTemplate(entry.id, entry.displayName, entry.category),
                                        controller = controller,
                                        onCommitDrop = onCommitDrop
                                    )
                                    .pointerInput(Unit) {
                                        detectTapGestures(
                                            onTap = { currentSelect(currentEntry) },
                                            onDoubleTap = { currentDoubleApply(currentEntry) }
                                        )
                                    }
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.AutoFixHigh, null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                                    Text(
                                        text = entry.displayName,
                                        fontSize = 10.sp,
                                        color = ResolveColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (entry.badge != null) {
                                        Text(
                                            text = entry.badge,
                                            fontSize = 7.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = ResolveColors.CoralRed
                                        )
                                    }
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * Middle Contextual Action Strip:
 * Includes Undo/Redo, the 6 Smart Edit buttons, permanently visible **`Cut` / `Dissolve` / `Smooth Cut`**
 * transition quick buttons, contextual `[Apply]` when Effects drawer is open, and `Boring Detector`.
 *
 * 【日本語】Undo/Redo、6種のスマート編集ボタン、常時アクセスの `Cut`／`Dissolve`／`Smooth Cut` トランジションボタン、および `Boring Detector` を統合した中央アクションストリップ。
 */
@Composable
internal fun CutContextualActionStrip(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    boringDetectorEnabled: Boolean,
    onToggleBoringDetector: () -> Unit,
    onSmartEdit: (EditActionType, String) -> Unit,
    onQuickCutHard: () -> Unit,
    onQuickDissolve: () -> Unit,
    onQuickSmoothCut: () -> Unit,
    onApplyEffect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(ResolveColors.SubToolbarBg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        ResolvePlainTooltip("Undo (Ctrl+Z)") {
            Icon(
                imageVector = Icons.Default.Undo,
                contentDescription = "Undo",
                tint = if (controller.canUndo()) ResolveColors.TextSecondary else ResolveColors.TextDisabled,
                modifier = Modifier
                    .size(15.dp)
                    .clickable(enabled = controller.canUndo()) { controller.undo() }
            )
        }
        ResolvePlainTooltip("Redo (Ctrl+Shift+Z)") {
            Icon(
                imageVector = Icons.Default.Redo,
                contentDescription = "Redo",
                tint = if (controller.canRedo()) ResolveColors.TextSecondary else ResolveColors.TextDisabled,
                modifier = Modifier
                    .size(15.dp)
                    .clickable(enabled = controller.canRedo()) { controller.redo() }
            )
        }

        Spacer(Modifier.width(6.dp))

        // 6 Smart Edit Buttons
        CutActionButton(
            label = "Smart Insert",
            icon = Icons.Default.ArrowDownward,
            onClick = { onSmartEdit(EditActionType.SMART_INSERT, "Smart Insert") }
        )
        CutActionButton(
            label = "Append",
            icon = Icons.Default.PlaylistAdd,
            onClick = { onSmartEdit(EditActionType.APPEND_AT_END_SHIFT_F12, "Append") }
        )
        CutActionButton(
            label = "Ripple Overwrite",
            icon = Icons.Default.FindReplace,
            onClick = { onSmartEdit(EditActionType.RIPPLE_OVERWRITE_SHIFT_F10, "Ripple Overwrite") }
        )
        CutActionButton(
            label = "Close Up",
            icon = Icons.Default.CenterFocusStrong,
            onClick = { onSmartEdit(EditActionType.CLOSE_UP, "Close Up (1.5x)") }
        )
        CutActionButton(
            label = "Place On Top",
            icon = Icons.Default.Layers,
            onClick = { onSmartEdit(EditActionType.PLACE_ON_TOP_F12, "Place On Top") }
        )
        CutActionButton(
            label = "Source Overwrite",
            icon = Icons.Default.Schedule,
            onClick = { onSmartEdit(EditActionType.SOURCE_OVERWRITE, "Source Overwrite") }
        )

        VerticalDivider(
            color = ResolveColors.SubtleBorder,
            thickness = 1.dp,
            modifier = Modifier.height(18.dp).padding(horizontal = 2.dp)
        )

        // Permanently visible Quick Transition Buttons (`Cut`, `Dissolve`, `Smooth Cut`)
        CutActionButton(
            label = "Cut",
            icon = Icons.Default.VerticalSplit,
            isAccent = state.cutLeftDrawer == "Transitions",
            onClick = onQuickCutHard
        )
        CutActionButton(
            label = "Dissolve",
            icon = Icons.Default.CompareArrows,
            isAccent = state.cutLeftDrawer == "Transitions",
            onClick = onQuickDissolve
        )
        CutActionButton(
            label = "Smooth Cut",
            icon = Icons.Default.BlurLinear,
            isAccent = state.cutLeftDrawer == "Transitions",
            onClick = onQuickSmoothCut
        )

        if (state.cutLeftDrawer == "Effects") {
            VerticalDivider(
                color = ResolveColors.SubtleBorder,
                thickness = 1.dp,
                modifier = Modifier.height(18.dp).padding(horizontal = 2.dp)
            )
            CutActionButton("Apply FX", Icons.Default.AutoFixHigh, isAccent = true, onClick = onApplyEffect)
        }

        VerticalDivider(
            color = ResolveColors.SubtleBorder,
            thickness = 1.dp,
            modifier = Modifier.height(18.dp).padding(horizontal = 2.dp)
        )

        CutActionButton(
            label = rAuto("Ripple Delete Silence..."),
            icon = Icons.Default.GraphicEq,
            onClick = { controller.updateUi { it.copy(showRippleDeleteSilenceModal = true) } }
        )
        CutActionButton(
            label = rAuto("Create Subtitles from Audio..."),
            icon = Icons.Default.Subtitles,
            onClick = { controller.updateUi { it.copy(showCreateSubtitlesFromAudioModal = true) } }
        )

        Spacer(Modifier.width(8.dp))

        ResolvePlainTooltip("Boring Detector (>15s shots gray, <=2f jump cuts red)") {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (boringDetectorEnabled) ResolveColors.CoralRedDim else Color.Transparent)
                    .border(0.5.dp, if (boringDetectorEnabled) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable(onClick = onToggleBoringDetector)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "Boring Detector",
                    fontSize = 9.sp,
                    color = if (boringDetectorEnabled) ResolveColors.CoralRed else ResolveColors.TextMuted
                )
            }
        }
    }
}

/**
 * Compact labeled action button inside [CutContextualActionStrip] for Smart Edits and quick transitions.
 *
 * 【日本語】中央アクションストリップ内のスマート編集およびクイックトランジション用ボタン。
 */
@Composable
internal fun CutActionButton(
    label: String,
    icon: ImageVector,
    isAccent: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .height(25.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (isAccent) ResolveColors.CoralRedDim else ResolveColors.PanelBodyBg)
            .border(
                width = 0.5.dp,
                color = if (isAccent) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                shape = RoundedCornerShape(4.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (isAccent) ResolveColors.CoralRed else ResolveColors.TextSecondary,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = label,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            color = ResolveColors.TextPrimary,
            maxLines = 1
        )
    }
}

/**
 * Interactive Cut Upper Full-Extent Overview Timeline:
 * - Always spans 100% of the timeline edge-to-edge (`01:00:00:00` to end).
 * - Click or drag on ruler / empty space to scrub playhead (`pointerInput(Unit)` + `rememberUpdatedState`).
 * - Drag any clip bar horizontally to move / reorder it along the timeline!
 * - Renders a crisp translucent **Viewport Indicator Box** showing the Lower Timeline's visible frame window.
 *
 * 【日本語】タイムライン開始から終端までを常時100%幅で俯瞰表示する上部オーバービュータイムライン。ルーラースクラブ、クリップのドラッグ移動／並べ替え、および下部詳細タイムラインの表示範囲を示す半透明ビューポート枠を描画します。
 */
@Composable
internal fun CutUpperOverviewTimeline(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    boringDetectorEnabled: Boolean,
    lowerVisibleHalfFrames: Long,
    fps: Double,
    onReportCanvasBounds: (Rect) -> Unit = {}
) {
    val timeline = state.activeProject.activeTimeline
    val totalFrames = (timeline?.durationFrames ?: 240L).coerceAtLeast(24L)
    val playhead = timeline?.playheadFrame ?: 0L
    val textMeasurer = rememberTextMeasurer()

    val currentTimeline by rememberUpdatedState(timeline)
    val currentTotalFrames by rememberUpdatedState(totalFrames)
    val currentLinkedSelection by rememberUpdatedState(state.editLinkedSelection)
    val currentCutRippleOn by rememberUpdatedState(state.cutRippleOn)
    val currentSelectedIds by rememberUpdatedState(state.selectedTimelineClipIds)
    val currentReportBounds by rememberUpdatedState(onReportCanvasBounds)

    var upperAltDown by remember { mutableStateOf(false) }
    var dragPreviewClipId by remember { mutableStateOf<String?>(null) }
    var dragDeltaFrames by remember { mutableLongStateOf(0L) }
    var dragTargetVideoTrack by remember { mutableIntStateOf(1) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(Color(0xFF1B1C20))
    ) {
        Row(
            modifier = Modifier
                .width(96.dp)
                .fillMaxHeight()
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            ResolvePlainTooltip("Create New Timeline") {
                Icon(
                    imageVector = Icons.Default.PostAdd,
                    contentDescription = "New Timeline",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable { controller.updateUi { it.copy(showNewTimelineDialog = true) } }
                )
            }
            ResolvePlainTooltip("Delete All Gaps") {
                Icon(
                    imageVector = Icons.Default.SpaceBar,
                    contentDescription = "Delete Gaps",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable {
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted timeline gaps") { proj ->
                                val tl = proj.activeTimeline ?: return@mutateProject proj
                                val compacted = TimelineEditEngine.deleteAllGaps(tl)
                                proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) compacted else it })
                            }
                        }
                )
            }
            Text("FULL", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = ResolveColors.CoralRed)
        }

        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clipToBounds()
                .onGloballyPositioned { coords ->
                    currentReportBounds(coords.boundsInRoot())
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            upperAltDown = ev.keyboardModifiers.isAltPressed
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        val w = size.width
                        if (w <= 0 || !pos.x.isFinite() || !pos.y.isFinite()) return@detectTapGestures
                        val tot = currentTotalFrames.coerceAtLeast(1L)
                        val targetF = ((pos.x / w).coerceIn(0f, 1f) * tot).roundToLong()
                        val tl = currentTimeline
                        if (tl != null && pos.y >= 14f) {
                            val hit = tl.clips
                                .filter { c -> c.enabled && targetF in c.recordStartFrame until c.recordEndFrame }
                                .maxByOrNull { if (it.trackType == TrackType.VIDEO) 100 + it.trackIndex else it.trackIndex }
                            if (hit != null) {
                                val effLinked = currentLinkedSelection && !upperAltDown
                                val sel = TimelineEditEngine.expandWithLinkedIfEnabled(tl, setOf(hit.id), effLinked)
                                controller.updateUi {
                                    it.copy(selectedTimelineClipIds = sel, selectedEditPoint = null)
                                }
                            }
                        }
                        controller.seekTimelineFrame(targetF)
                    }
                }
                .pointerInput(Unit) {
                    var draggingClipId: String? = null
                    var dragClipInitialStart = 0L
                    var dragClipTrackType = TrackType.VIDEO
                    var dragClipTrackIndex = 1
                    var dragLinkedVideoId: String? = null
                    var dragLinkedOn = true
                    var accumDxPx = 0f

                    detectDragGestures(
                        onDragStart = { startPos ->
                            val w = size.width
                            val tot = currentTotalFrames.coerceAtLeast(1L)
                            val tl = currentTimeline
                            draggingClipId = null
                            dragLinkedVideoId = null
                            dragLinkedOn = currentLinkedSelection && !upperAltDown
                            accumDxPx = 0f
                            dragPreviewClipId = null
                            dragDeltaFrames = 0L
                            if (w > 0 && startPos.x.isFinite() && startPos.y.isFinite()) {
                                val fAtDown = ((startPos.x / w).coerceIn(0f, 1f) * tot).roundToLong()
                                val hitClip = if (tl != null && startPos.y in 15f..(size.height - 2f)) {
                                    tl.clips
                                        .filter { it.enabled && fAtDown in it.recordStartFrame until it.recordEndFrame }
                                        .maxByOrNull { if (it.trackType == TrackType.VIDEO) 100 + it.trackIndex else it.trackIndex }
                                } else null

                                if (hitClip != null && !hitClip.positionLocked && tl != null) {
                                    draggingClipId = hitClip.id
                                    dragClipInitialStart = hitClip.recordStartFrame
                                    dragClipTrackType = hitClip.trackType
                                    dragClipTrackIndex = hitClip.trackIndex
                                    dragLinkedVideoId = if (hitClip.trackType == TrackType.AUDIO && dragLinkedOn) {
                                        hitClip.linkedClipId
                                    } else null
                                    val initVTrack = if (hitClip.trackType == TrackType.VIDEO) hitClip.trackIndex else 1
                                    dragPreviewClipId = hitClip.id
                                    dragDeltaFrames = 0L
                                    dragTargetVideoTrack = initVTrack
                                    val sel = if (hitClip.id in currentSelectedIds && currentSelectedIds.size > 1) {
                                        TimelineEditEngine.expandWithLinkedIfEnabled(tl, currentSelectedIds, dragLinkedOn)
                                    } else {
                                        TimelineEditEngine.expandWithLinkedIfEnabled(tl, setOf(hitClip.id), dragLinkedOn)
                                    }
                                    controller.updateUi {
                                        it.copy(selectedTimelineClipIds = sel, selectedEditPoint = null)
                                    }
                                } else {
                                    controller.seekTimelineFrame(fAtDown)
                                }
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val w = size.width
                            if (w <= 0 || !dragAmount.x.isFinite()) return@detectDragGestures
                            val tot = currentTotalFrames.coerceAtLeast(1L)
                            val cid = draggingClipId
                            if (cid != null) {
                                accumDxPx += dragAmount.x
                                dragDeltaFrames = ((accumDxPx / w) * tot).roundToLong()
                                if (change.position.y.isFinite() && (dragClipTrackType == TrackType.VIDEO || dragLinkedVideoId != null)) {
                                    dragTargetVideoTrack = if (change.position.y < 22f) 2 else 1
                                }
                            } else if (change.position.x.isFinite()) {
                                val targetF = ((change.position.x / w).coerceIn(0f, 1f) * tot).roundToLong()
                                controller.seekTimelineFrame(targetF)
                            }
                        },
                        onDragEnd = {
                            val cid = draggingClipId
                            val deltaF = dragDeltaFrames
                            val targetVTrack = dragTargetVideoTrack
                            val targetStart = (dragClipInitialStart + deltaF).coerceAtLeast(0L)
                            if (cid != null && (deltaF != 0L || (dragClipTrackType == TrackType.VIDEO && targetVTrack != dragClipTrackIndex))) {
                                val reorderId = if (dragClipTrackType == TrackType.VIDEO) cid else dragLinkedVideoId
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Reordered clip on Cut Timeline") { proj ->
                                    val tl = proj.activeTimeline ?: return@mutateProject proj
                                    val usePrimaryRippleReorder = currentCutRippleOn &&
                                        dragLinkedOn &&
                                        targetVTrack == 1 &&
                                        dragClipTrackIndex == 1 &&
                                        reorderId != null
                                    val reordered = if (usePrimaryRippleReorder && reorderId != null) {
                                        TimelineEditEngine.reorderClipRippleOnCutTimeline(
                                            timeline = tl,
                                            clipId = reorderId,
                                            targetRecordFrame = targetStart,
                                            targetVideoTrackIndex = 1
                                        )
                                    } else {
                                        val dstIdx = if (dragClipTrackType == TrackType.VIDEO) targetVTrack else dragClipTrackIndex
                                        TimelineEditEngine.moveClip(
                                            timeline = tl,
                                            clipId = cid,
                                            newStartFrame = targetStart,
                                            newTrackIndex = dstIdx,
                                            moveLinked = dragLinkedOn
                                        )
                                    }
                                    proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) reordered else it })
                                }
                            }
                            draggingClipId = null
                            dragPreviewClipId = null
                            dragDeltaFrames = 0L
                        },
                        onDragCancel = {
                            draggingClipId = null
                            dragPreviewClipId = null
                            dragDeltaFrames = 0L
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 8f) return@Canvas
            val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            val startTc = timeline?.startTimecode ?: "01:00:00:00"

            // Top ruler ticks
            for (i in 0..4) {
                val frac = i / 4f
                val tx = (w * frac).coerceIn(2f, (w - 64f).coerceAtLeast(2f))
                val tickFrame = (totalFrames * frac).roundToLong()
                drawLine(ResolveColors.SubtleBorder, Offset(w * frac, 0f), Offset(w * frac, 10f), 1f)
                if (i < 4) {
                    safeDrawText(
                        textMeasurer = textMeasurer,
                        text = TimecodeUtils.framesToTimecode(tickFrame, safeFps, startTc),
                        topLeft = Offset(tx + 2f, 1f),
                        style = TextStyle(
                            color = ResolveColors.TextMuted,
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        maxWidthPx = (w - tx - 4f)
                    )
                }
            }

            // Video Clip Bars (`V1` & `V2..Vn`) + Audio Clip Bars (`A1..An`)
            val boringMaxFrames = (safeFps * 15.0).roundToLong().coerceAtLeast(1L)
            val videoClips = timeline?.clips?.filter { it.trackType == TrackType.VIDEO && it.enabled }.orEmpty()
            for (clip in videoClips) {
                val x0 = (clip.recordStartFrame.toFloat() / totalFrames.toFloat()) * w
                val cw = ((clip.durationFrames.toFloat() / totalFrames.toFloat()) * w).coerceAtLeast(3f)
                val barY = if (clip.trackIndex >= 2) 15f else 25f
                val barH = if (clip.trackIndex >= 2) 8f else 11f
                val barColor = when {
                    boringDetectorEnabled && clip.durationFrames <= 2L -> ResolveColors.MeterClipRed
                    boringDetectorEnabled && clip.durationFrames >= boringMaxFrames -> Color(0xFFB5B7BE)
                    clip.id in state.selectedTimelineClipIds -> ResolveColors.VideoTrackBar
                    else -> ResolveColors.VideoClipFill
                }
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(x0, barY),
                    size = Size((cw - 1.5f).coerceAtLeast(2f), barH),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            }

            val audioClips = timeline?.clips?.filter { it.trackType == TrackType.AUDIO && it.enabled }.orEmpty()
            for (aClip in audioClips) {
                val x0 = (aClip.recordStartFrame.toFloat() / totalFrames.toFloat()) * w
                val cw = ((aClip.durationFrames.toFloat() / totalFrames.toFloat()) * w).coerceAtLeast(3f)
                drawRoundRect(
                    color = if (aClip.id in state.selectedTimelineClipIds) ResolveColors.AudioTrackBar else ResolveColors.AudioClipFill,
                    topLeft = Offset(x0, 38f),
                    size = Size((cw - 1.5f).coerceAtLeast(2f), 8f),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            }

            // Transition badges on Upper Overview Strip (drawn AFTER all clip bars!)
            val sortedOverviewByTrack = videoClips.groupBy { it.trackIndex }
            for ((vIdx, trkClips) in sortedOverviewByTrack) {
                val sortedTrk = trkClips.sortedBy { it.recordStartFrame }
                val barY = if (vIdx >= 2) 15f else 25f
                val barH = if (vIdx >= 2) 8f else 11f
                fun drawOverviewTrBadge(tr: TransitionSpec, cutF: Long, standaloneEnd: Boolean, hasPartner: Boolean, ownerId: String) {
                    val cutX = (cutF.toFloat() / totalFrames.toFloat()) * w
                    val trW = ((tr.durationFrames.toFloat() / totalFrames.toFloat()) * w).coerceAtLeast(6f)
                    val alignLower = tr.alignment.trim().lowercase(Locale.US)
                    val bx = when {
                        standaloneEnd && !hasPartner -> cutX - trW
                        !hasPartner && cutF == 0L -> cutX
                        alignLower == "left" || alignLower.startsWith("start") -> cutX
                        alignLower == "right" || alignLower.startsWith("end") -> cutX - trW
                        else -> cutX - trW * 0.5f
                    }.coerceIn(0f, (w - trW).coerceAtLeast(0f))
                    val bh = (barH - 2f).coerceAtLeast(4f)
                    val by = barY + 1f
                    val isActive = ownerId in state.selectedTimelineClipIds ||
                        (state.selectedEditPoint?.let { it.trackType == TrackType.VIDEO && it.trackIndex == vIdx && abs(it.cutFrame - cutF) <= 2L } == true)
                    drawRoundRect(
                        color = Color(0xE0262932),
                        topLeft = Offset(bx, by),
                        size = Size(trW, bh),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                    drawLine(Color(0xAAFFFFFF), Offset(bx + 1f, by + 1f), Offset(bx + trW - 1f, by + bh - 1f), 0.9f)
                    drawLine(Color(0xAAFFFFFF), Offset(bx + 1f, by + bh - 1f), Offset(bx + trW - 1f, by + 1f), 0.9f)
                    drawRoundRect(
                        color = if (isActive) ResolveColors.CoralRed else Color(0xEEFFFFFF),
                        topLeft = Offset(bx, by),
                        size = Size(trW, bh),
                        cornerRadius = CornerRadius(2f, 2f),
                        style = Stroke(width = 1.2f)
                    )
                }
                for (i in sortedTrk.indices) {
                    val c = sortedTrk[i]
                    val prevC = sortedTrk.getOrNull(i - 1)
                    val nextC = sortedTrk.getOrNull(i + 1)
                    val abutsPrev = prevC != null && abs(c.recordStartFrame - prevC.recordEndFrame) <= 1L
                    val abutsNext = nextC != null && abs(nextC.recordStartFrame - c.recordEndFrame) <= 1L
                    c.startTransition?.let { tr ->
                        drawOverviewTrBadge(tr, c.recordStartFrame, standaloneEnd = false, hasPartner = abutsPrev, ownerId = c.id)
                    }
                    c.endTransition?.let { tr ->
                        if (!abutsNext || nextC?.startTransition == null) {
                            drawOverviewTrBadge(tr, c.recordEndFrame, standaloneEnd = true, hasPartner = abutsNext, ownerId = c.id)
                        }
                    }
                }
            }

            // Live non-destructive drag reorder ghost on Upper Overview Timeline
            val previewClip = dragPreviewClipId?.let { pid -> timeline?.clips?.firstOrNull { it.id == pid } }
            if (previewClip != null) {
                val previewStart = (previewClip.recordStartFrame + dragDeltaFrames).coerceAtLeast(0L)
                val gx0 = ((previewStart.toFloat() / totalFrames.toFloat()) * w).coerceIn(0f, w)
                val gcw = ((previewClip.durationFrames.toFloat() / totalFrames.toFloat()) * w).coerceAtLeast(4f)
                val gBarY = when {
                    previewClip.trackType == TrackType.AUDIO && previewClip.linkedClipId == null -> 38f
                    dragTargetVideoTrack >= 2 -> 15f
                    else -> 25f
                }
                val gBarH = if (gBarY == 25f) 11f else 8f
                drawRoundRect(
                    color = ResolveColors.CoralRed.copy(alpha = 0.45f),
                    topLeft = Offset(gx0, gBarY),
                    size = Size(gcw, gBarH),
                    cornerRadius = CornerRadius(2f, 2f)
                )
                drawRoundRect(
                    color = ResolveColors.CoralRed,
                    topLeft = Offset(gx0, gBarY),
                    size = Size(gcw, gBarH),
                    cornerRadius = CornerRadius(2f, 2f),
                    style = Stroke(width = 1.5f)
                )
            }

            // Crisp Viewport Indicator Box showing the Lower Detail Timeline's visible frame window
            val vpStartF = (playhead - lowerVisibleHalfFrames).coerceAtLeast(0L)
            val vpEndF = (playhead + lowerVisibleHalfFrames).coerceAtMost(totalFrames)
            val vpX0 = ((vpStartF.toFloat() / totalFrames.toFloat()) * w).coerceIn(0f, w)
            val vpX1 = ((vpEndF.toFloat() / totalFrames.toFloat()) * w).coerceIn(vpX0 + 8f, w)
            val vpW = (vpX1 - vpX0).coerceAtLeast(8f)
            drawRoundRect(
                color = Color(0x1FFFFFFF),
                topLeft = Offset(vpX0, 12f),
                size = Size(vpW, h - 13f),
                cornerRadius = CornerRadius(3f, 3f)
            )
            drawRoundRect(
                color = Color(0xAAFFFFFF),
                topLeft = Offset(vpX0, 12f),
                size = Size(vpW, h - 13f),
                cornerRadius = CornerRadius(3f, 3f),
                style = Stroke(width = 1.2f)
            )

            // Coral-Red Playhead
            val phX = ((playhead.toFloat() / totalFrames.toFloat()) * w).coerceIn(0f, w)
            drawLine(ResolveColors.CoralRed, Offset(phX, 8f), Offset(phX, h), 2f)
            val capPath = Path().apply {
                moveTo(phX - 5f, 3f)
                lineTo(phX + 5f, 3f)
                lineTo(phX, 10f)
                close()
            }
            drawPath(capPath, ResolveColors.CoralRed)
        }
    }
}
