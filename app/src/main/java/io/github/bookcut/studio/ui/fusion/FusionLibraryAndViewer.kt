/**
 * VFX Effects/Templates Library Browser, Auto-Merge Node Insertion & Float32 Interactive Viewer (`ui.fusion`).
 *
 * Provides smart graph insertion helpers (`insertGeneratorNodeWithAutoMerge`, `insertMediaPoolItemIntoComposition`,
 * `insertInstalledTemplateIntoComposition`), the categorized `FusionLeftLibraryColumn` (Tools, Installed
 * Templates, Macros, Media Pool drag/click insertion), and `FusionFloat32ViewerPane` featuring A/B split
 * wipe, RGBA channel isolation, checkerboard alpha backdrop, 2D Transform crosshair handles, Polygon/BSpline
 * Bezier mask vertex editing, and MaskPaint brush strokes.
 *
 * 日本語 (Japanese):
 * BookCut Studio VFXツール／テンプレートライブラリ、自動Merge挿入ヘルパー、およびインタラクティブビューア (`ui.fusion`)。
 * ジェネレータやMediaPool素材・テンプレートを自動 `Merge` 結線付きで合成グラフへ組み込むヘルパー関数群、
 * 左サイドバーの `FusionLeftLibraryColumn`、ならびにA/Bスプリットワイプ・RGBAチャンネル切替・チェッカーボード透過背景・
 * Transformギズモ・ポリゴン／Bスプラインマスク頂点編集・ペイントストロークを備えた `FusionFloat32ViewerPane` を提供します。
 */
package io.github.bookcut.studio.ui.fusion

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed as isPointerShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.fusion.FusionToolSpec
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.channels.Channel

/**
 * Inserts a generator/source [FusionNode] into a [FusionComposition] and automatically splices a `Merge` node into the foreground/background pipe.
 * 日本語: ジェネレータ／ソース系の [FusionNode] をコンポジションへ追加し、既存パイプラインへ自動的に `Merge` ノードを割り込ませて接続します。
 */
internal fun insertGeneratorNodeWithAutoMerge(
    composition: FusionComposition,
    generatorNode: FusionNode
): FusionComposition {
    val existingIds = composition.nodes.map { it.id }.toSet()
    val existingNames = composition.nodes.map { it.name }.toSet()
    val selectedAnchor = composition.nodes.firstOrNull { it.id == composition.selectedNodeId }
        ?: composition.nodes.firstOrNull { it.type == FusionNodeType.MEDIA_IN }
        ?: composition.nodes.lastOrNull()

    if (selectedAnchor == null) {
        return composition.copy(nodes = listOf(generatorNode), selectedNodeId = generatorNode.id)
    }

    if (selectedAnchor.type == FusionNodeType.MEDIA_OUT) {
        val inbound = composition.pipes.lastOrNull {
            it.toNodeId == selectedAnchor.id && it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG
        }
        if (inbound == null) {
            val placed = generatorNode.copy(
                gridX = (selectedAnchor.gridX - 240f).coerceAtLeast(80f),
                gridY = selectedAnchor.gridY
            )
            val directPipe = FusionPipe(
                id = "pipe_${placed.id}_to_${selectedAnchor.id}",
                fromNodeId = placed.id,
                toNodeId = selectedAnchor.id,
                toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
            )
            return composition.copy(
                nodes = composition.nodes + placed,
                pipes = composition.pipes + directPipe,
                selectedNodeId = placed.id
            )
        }
    }

    val anchor = if (selectedAnchor.type == FusionNodeType.MEDIA_OUT) {
        val inbound = composition.pipes.lastOrNull {
            it.toNodeId == selectedAnchor.id && it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG
        }
        inbound?.let { pipe -> composition.nodes.firstOrNull { it.id == pipe.fromNodeId } } ?: selectedAnchor
    } else {
        selectedAnchor
    }

    var mergeSuffix = 1
    while (
        "Merge$mergeSuffix" in existingNames ||
        "merge$mergeSuffix" in existingIds ||
        "merge$mergeSuffix" == generatorNode.id
    ) {
        mergeSuffix++
    }
    val mergeId = "merge$mergeSuffix"
    val mergeName = "Merge$mergeSuffix"
    val insertX = anchor.gridX + 140f
    val insertY = anchor.gridY
    val shiftedNodes = composition.nodes.map { n ->
        if (n.id != anchor.id && n.gridX >= insertX - 40f) n.copy(gridX = n.gridX + 140f) else n
    }
    val placedGen = generatorNode.copy(
        gridX = insertX,
        gridY = (insertY - 95f).coerceAtLeast(20f)
    )
    val mergeNode = FusionNode(
        id = mergeId,
        name = mergeName,
        type = FusionNodeType.MERGE,
        gridX = insertX,
        gridY = insertY
    )
    val rewiredPipes = composition.pipes.map { p ->
        if (p.fromNodeId == anchor.id) p.copy(fromNodeId = mergeId) else p
    }
    val bgPipe = FusionPipe(
        id = "pipe_${anchor.id}_to_${mergeId}_bg",
        fromNodeId = anchor.id,
        toNodeId = mergeId,
        toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
    )
    val fgPipe = FusionPipe(
        id = "pipe_${placedGen.id}_to_${mergeId}_fg",
        fromNodeId = placedGen.id,
        toNodeId = mergeId,
        toPortRole = FusionPortRole.GREEN_SECONDARY_FG
    )
    return composition.copy(
        nodes = shiftedNodes + listOf(placedGen, mergeNode),
        pipes = rewiredPipes + listOf(bgPipe, fgPipe),
        selectedNodeId = placedGen.id
    )
}

internal fun insertMediaPoolItemIntoComposition(
    composition: FusionComposition,
    item: MediaPoolItem
): FusionComposition {
    val existingIds = composition.nodes.map { it.id }.toSet()
    val existingNames = composition.nodes.map { it.name }.toSet()
    var nextIdx = if ("mediain1" !in existingIds && composition.nodes.none { it.type == FusionNodeType.MEDIA_IN }) 1 else 2
    while ("mediain$nextIdx" in existingIds || "MediaIn$nextIdx" in existingNames) {
        nextIdx++
    }
    val mediaNode = FusionNode(
        id = "mediain$nextIdx",
        name = "MediaIn$nextIdx",
        type = FusionNodeType.MEDIA_IN,
        gridX = 220f,
        gridY = 60f,
        mediaPoolItemId = item.id,
        ografTemplateId = item.ografManifest?.id,
        ografValues = item.ografManifest?.defaultValuesMap().orEmpty()
    )
    return insertGeneratorNodeWithAutoMerge(composition, mediaNode)
}

internal fun insertInstalledTemplateIntoComposition(
    composition: FusionComposition,
    pkg: InstalledTemplatePackage,
    tpl: OgrafManifest
): FusionComposition {
    val macroComp = pkg.fusionMacroComposition
    if (macroComp != null && macroComp.nodes.isNotEmpty()) {
        val inserted = FusionFlowEngine.insertToolAfterSelected(
            composition = composition,
            type = FusionNodeType.GROUP_MACRO,
            customBasePrefix = tpl.name.filter { it.isLetterOrDigit() }.ifEmpty { "Macro" }
        )
        val newId = inserted.selectedNodeId ?: return inserted
        val fallbackSourceId = macroComp.nodes.firstOrNull {
            it.type != FusionNodeType.MEDIA_IN && it.type != FusionNodeType.MEDIA_OUT
        }?.id ?: "tool1"
        val exposed = tpl.properties.map { prop ->
            val parts = prop.key.split("__", limit = 2)
            val matchedNode = if (parts.size == 2) {
                macroComp.nodes.firstOrNull { it.id == parts[0] }
                    ?: macroComp.nodes.firstOrNull { it.id.equals(parts[0], ignoreCase = true) }
            } else null
            val resolvedNodeId = matchedNode?.id
                ?: if (parts.size == 2 && parts[0].isNotBlank()) parts[0] else fallbackSourceId
            val resolvedParamKey = if (parts.size == 2 && parts[1].isNotBlank()) parts[1] else prop.key
            MacroExposedInput(
                inputId = prop.key,
                label = prop.title,
                sourceNodeId = resolvedNodeId,
                sourceParamKey = resolvedParamKey,
                defaultValue = prop.defaultValue,
                minVal = prop.minimum ?: 0f,
                maxVal = prop.maximum ?: 2f
            )
        }
        return inserted.copy(
            nodes = inserted.nodes.map { n ->
                if (n.id == newId) {
                    n.copy(
                        name = tpl.name.take(24),
                        macroSubNodes = macroComp.nodes,
                        macroSubPipes = macroComp.pipes,
                        macroExposedInputs = exposed
                    )
                } else n
            }
        )
    }

    // OGraf / Workshop Template -> insert generator FusionNode(type = BACKGROUND, ografTemplateId, ografValues) auto-merged via Merge!
    val existingIds = composition.nodes.map { it.id }.toSet()
    val existingNames = composition.nodes.map { it.name }.toSet()
    val basePrefix = tpl.name.filter { it.isLetterOrDigit() }.ifEmpty { "OGraf" }.take(18)
    var suffix = 1
    while ("${basePrefix}$suffix" in existingNames || "${basePrefix.lowercase(Locale.US)}$suffix" in existingIds) {
        suffix++
    }
    val ografNode = FusionNode(
        id = "${basePrefix.lowercase(Locale.US)}$suffix",
        name = tpl.name.take(24).ifBlank { "${basePrefix}$suffix" },
        type = FusionNodeType.BACKGROUND,
        gridX = 220f,
        gridY = 60f,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        ografTemplateId = tpl.id,
        ografValues = tpl.defaultValuesMap()
    )
    return insertGeneratorNodeWithAutoMerge(composition, ografNode)
}

/**
 * Categorized VFX library sidebar browsing built-in Tools, Motion Graphics Templates, Macros, and Media Pool items.
 * 日本語: 内蔵VFXツール・テンプレート・マクロ・メディアプール素材をカテゴリ別に一覧・挿入する左ライブラリカラム。
 */
@Composable
internal fun FusionLeftLibraryColumn(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    project: ResolveProject,
    onAddMediaItemAsNode: (MediaPoolItem) -> Unit,
    onInsertToolSpec: (FusionToolSpec) -> Unit,
    onInsertTemplateMacro: (InstalledTemplatePackage, OgrafManifest) -> Unit = { _, _ -> },
    onToolDragStart: (FusionToolSpec, Offset) -> Unit = { _, _ -> },
    onToolDragMove: (Offset) -> Unit = {},
    onToolDragEnd: (FusionToolSpec, Offset) -> Unit = { _, _ -> },
    onToolDragCancel: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .width(236.dp)
            .fillMaxHeight()
            .background(ResolveColors.PanelBodyBg)
    ) {
        if (state.fusionShowMediaPool) {
            Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val poolItems = remember(project.mediaPool, project.activeTimelineId) {
                    project.mediaPool.filter { item ->
                        item.type != MediaItemType.AUDIO &&
                            item.type != MediaItemType.PHOTO_ALBUM &&
                            !(item.type == MediaItemType.TIMELINE && item.linkedTimelineId == project.activeTimelineId)
                    }
                }
                ResolvePanelHeader(
                    title = rStr("Media Pool", "メディアプール"),
                    subtitle = "${poolItems.size} ${rStr("Clips", "クリップ")}"
                )
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(poolItems, key = { idx, item -> "${idx}_${item.id}" }) { _, item ->
                        val itemThumb = RealMediaDecoder.rememberMediaThumbnailBitmap(
                            item = item,
                            frameIndex = item.posterFrame ?: item.subclipInFrame,
                            width = 48,
                            height = 28
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(ResolveColors.SubToolbarBg)
                                .clickable { onAddMediaItemAsNode(item) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Image(
                                bitmap = itemThumb,
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(width = 36.dp, height = 20.dp).clip(RoundedCornerShape(2.dp))
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = item.name,
                                fontSize = 10.5.sp,
                                color = ResolveColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(ResolveColors.CoralRedDim)
                                    .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                                    .clickable { onAddMediaItemAsNode(item) }
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "+ MediaIn",
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ResolveColors.TextPrimary
                                )
                            }
                        }
                    }
                }
            }
            if (state.fusionShowEffects) {
                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }
        }

        if (state.fusionShowEffects) {
            var effectsSubTab by remember { mutableStateOf("Tools") } // "Tools" | "Templates"
            var searchText by remember { mutableStateOf("") }
            val grouped = remember {
                FusionFlowEngine.ALL_TOOLS.groupBy { it.category }
            }
            val activePackages = remember(state.installedTemplatePackages) {
                val byId = LinkedHashMap<String, InstalledTemplatePackage>()
                state.installedTemplatePackages.forEach { byId[it.packageId] = it }
                OgrafAndLottieEngine.builtInStarterPackages().forEach { starter ->
                    if (!byId.containsKey(starter.packageId)) {
                        byId[starter.packageId] = starter
                    }
                }
                byId.values.filter { !it.archived }
            }

            Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                ResolvePanelHeader(title = rStr("Effects", "エフェクト"), subtitle = "Tools | Templates") {
                    Text(
                        text = rStr("Packages", "管理"),
                        fontSize = 9.5.sp,
                        color = ResolveColors.CoralRed,
                        modifier = Modifier
                            .clickable { controller.updateUi { it.copy(showPackageManagerModal = true) } }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }

                // Interactive Tools | Templates Sub-Tab Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "Tools" to rStr("Tools", "ツール"),
                        "Templates" to rStr("Templates", "テンプレート")
                    ).forEach { (key, label) ->
                        val active = effectsSubTab == key
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.28f) else ResolveColors.PanelHeaderBg)
                                .border(
                                    0.5.dp,
                                    if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                    RoundedCornerShape(3.dp)
                                )
                                .clickable { effectsSubTab = key },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted
                            )
                        }
                    }
                }

                Box(modifier = Modifier.padding(6.dp)) {
                    ResolveTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        placeholder = if (effectsSubTab == "Tools") {
                            rStr("Search all 73 Tools...", "全73ツールを検索...")
                        } else {
                            rStr("Search Templates & Macros...", "テンプレート・マクロを検索...")
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (effectsSubTab == "Tools") {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        grouped.forEach { (catName, specs) ->
                            val filtered = specs.filter {
                                searchText.isBlank() ||
                                    it.label.contains(searchText, ignoreCase = true) ||
                                    it.shortCode.contains(searchText, ignoreCase = true) ||
                                    it.keywords.contains(searchText, ignoreCase = true)
                            }
                            if (filtered.isNotEmpty()) {
                                item(key = "cat_$catName") {
                                    Text(
                                        text = catName,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.TextMuted,
                                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                    )
                                }
                                items(filtered, key = { it.id }) { spec ->
                                    var toolRowMenuOpen by remember { mutableStateOf(false) }
                                    var toolRowMenuOffset by remember { mutableStateOf(Offset.Zero) }
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(25.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(ResolveColors.ElevatedCardBg)
                                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                                .clickable { onInsertToolSpec(spec) }
                                                .desktopContextMenu { offsetPx ->
                                                    toolRowMenuOffset = offsetPx
                                                    toolRowMenuOpen = true
                                                }
                                                .fusionDraggableToolChip(
                                                    spec = spec,
                                                    onDragStartRoot = onToolDragStart,
                                                    onDragMoveRoot = onToolDragMove,
                                                    onDragEndRoot = onToolDragEnd,
                                                    onDragCancel = onToolDragCancel
                                                )
                                                .padding(horizontal = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(spec.label, fontSize = 11.sp, color = ResolveColors.TextPrimary, maxLines = 1)
                                            Text(
                                                text = "[${spec.shortCode}]",
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = ResolveColors.TextMuted
                                            )
                                        }
                                        ResolveCursorContextMenu(
                                            expanded = toolRowMenuOpen,
                                            cursorOffsetPx = toolRowMenuOffset,
                                            onDismissRequest = { toolRowMenuOpen = false },
                                            items = listOf(
                                                ResolveContextMenuEntry(
                                                    label = rStr("Add Tool to Composition", "コンポジションにツールを追加"),
                                                    onClick = { onInsertToolSpec(spec) }
                                                )
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Templates & Macros Sub-Tab
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ResolvePillButton(
                            text = rStr("+ Workshop", "+ ワークショップ"),
                            onClick = {
                                controller.updateUi {
                                    it.copy(showMotionGraphicsWorkshopModal = true, editingWorkshopTemplateId = null)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            height = 22.dp
                        )
                        ResolvePillButton(
                            text = rStr("+ Macro", "+ マクロ作成"),
                            onClick = {
                                controller.updateUi { it.copy(showCreateMacroModal = true) }
                            },
                            modifier = Modifier.weight(1f),
                            height = 22.dp
                        )
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        activePackages.forEach { pkg ->
                            val matchingTemplates = pkg.templates.filter { tpl ->
                                searchText.isBlank() ||
                                    tpl.name.contains(searchText, ignoreCase = true) ||
                                    tpl.category.contains(searchText, ignoreCase = true) ||
                                    pkg.packageName.contains(searchText, ignoreCase = true)
                            }
                            if (matchingTemplates.isNotEmpty()) {
                                item(key = "pkg_${pkg.packageId}") {
                                    Text(
                                        text = "${pkg.packageName} (${pkg.sourceFormat})",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.FusionPipeYellowBg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 5.dp, bottom = 1.dp)
                                    )
                                }
                                items(matchingTemplates, key = { "${pkg.packageId}_${it.id}" }) { tpl ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(ResolveColors.ElevatedCardBg)
                                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                            .clickable { onInsertTemplateMacro(pkg, tpl) }
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = tpl.name,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = ResolveColors.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${tpl.category} • ${tpl.properties.size} params",
                                                fontSize = 9.sp,
                                                color = ResolveColors.TextMuted,
                                                maxLines = 1
                                            )
                                        }
                                        Text(
                                            text = rStr("+ Add", "+ 追加"),
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = ResolveColors.CoralRed
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// FLOAT32 VIEWER WITH CHROME, CHECKERBOARD, GAIN/GAMMA, WIPE, ROI & GIZMOS
// =========================================================================

/**
 * Interactive VFX viewer pane supporting Dual `[1]`/`[2]` routing, A/B wipe, RGBA channel views, Transform gizmos, Bezier mask vertices, and paint strokes.
 * 日本語: `[1]`/`[2]` 出力表示、A/Bワイプ比較、RGBAチャンネル表示、Transformハンドル、ベジェマスク頂点編集、ペイント描画に対応するVFXビューア。
 */
@Composable
internal fun FusionFloat32ViewerPane(
    viewerIndex: Int,
    title: String,
    pixels: IntArray,
    comparePixels: IntArray,
    evalW: Int,
    evalH: Int,
    projW: Int,
    projH: Int,
    dualViewerMode: Boolean,
    selectedNode: FusionNode?,
    resolvedNode: FusionNode?,
    localFrame: Long,
    onUpdateSelectedNode: (FusionNode) -> Unit,
    onToggleDualViewer: () -> Unit,
    onPixelHover: (Float, Float, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var zoomMode by remember { mutableStateOf("Fit") }
    var channelMode by remember { mutableStateOf("Color") } // Color, Red, Green, Blue, Alpha
    var checkerboardUnderlay by remember { mutableStateOf(true) }
    var viewerGain by remember { mutableFloatStateOf(1.0f) }
    var viewerGamma by remember { mutableFloatStateOf(1.0f) }
    var showGainGammaBar by remember { mutableStateOf(false) }
    var splitWipeActive by remember { mutableStateOf(false) }
    var splitWipeFrac by remember { mutableFloatStateOf(0.5f) }
    var roiEnabled by remember { mutableStateOf(false) }
    var showSubview by remember { mutableStateOf(false) }
    var showGizmos by remember { mutableStateOf(true) }

    val safeEvalW = evalW.coerceAtLeast(1)
    val safeEvalH = evalH.coerceAtLeast(1)

    val displayPixels = remember(
        pixels,
        comparePixels,
        safeEvalW,
        safeEvalH,
        channelMode,
        checkerboardUnderlay,
        viewerGain,
        viewerGamma,
        splitWipeActive,
        splitWipeFrac,
        roiEnabled
    ) {
        val total = safeEvalW * safeEvalH
        val needProcess = channelMode != "Color" ||
            checkerboardUnderlay ||
            abs(viewerGain - 1f) > 1e-3f ||
            abs(viewerGamma - 1f) > 1e-3f ||
            splitWipeActive ||
            roiEnabled
        if (!needProcess && pixels.size >= total) {
            pixels
        } else {
            val invGamma = 1.0 / viewerGamma.coerceIn(0.2f, 3.0f).toDouble()
            val wipeCol = (splitWipeFrac.coerceIn(0f, 1f) * safeEvalW).roundToInt()
            IntArray(total) { idx ->
                val x = idx % safeEvalW
                val y = idx / safeEvalW
                if (roiEnabled) {
                    val nx = x.toFloat() / safeEvalW
                    val ny = y.toFloat() / safeEvalH
                    if (nx < 0.15f || nx > 0.85f || ny < 0.15f || ny > 0.85f) {
                        return@IntArray 0xFF101012.toInt()
                    }
                }
                val srcArr = if (splitWipeActive && x > wipeCol && comparePixels.size >= total) comparePixels else pixels
                val c = if (idx in srcArr.indices) srcArr[idx] else 0xFF000000.toInt()
                val a = (c ushr 24) and 0xFF
                var rf = ((c ushr 16) and 0xFF) / 255f
                var gf = ((c ushr 8) and 0xFF) / 255f
                var bf = (c and 0xFF) / 255f
                val af = a / 255f

                if (checkerboardUnderlay && a < 255 && channelMode != "Alpha") {
                    val cell = (((x / 8) + (y / 8)) and 1) == 0
                    val chk = if (cell) 0.22f else 0.14f
                    rf = rf * af + chk * (1f - af)
                    gf = gf * af + chk * (1f - af)
                    bf = bf * af + chk * (1f - af)
                }

                if (abs(viewerGain - 1f) > 1e-3f || abs(viewerGamma - 1f) > 1e-3f) {
                    rf = max(0f, rf * viewerGain).toDouble().pow(invGamma).toFloat()
                    gf = max(0f, gf * viewerGain).toDouble().pow(invGamma).toFloat()
                    bf = max(0f, bf * viewerGain).toDouble().pow(invGamma).toFloat()
                }

                val r8 = (rf * 255f).roundToInt().coerceIn(0, 255)
                val g8 = (gf * 255f).roundToInt().coerceIn(0, 255)
                val b8 = (bf * 255f).roundToInt().coerceIn(0, 255)
                when (channelMode) {
                    "Red" -> (0xFF shl 24) or (r8 shl 16) or (r8 shl 8) or r8
                    "Green" -> (0xFF shl 24) or (g8 shl 16) or (g8 shl 8) or g8
                    "Blue" -> (0xFF shl 24) or (b8 shl 16) or (b8 shl 8) or b8
                    "Alpha" -> (0xFF shl 24) or (a shl 16) or (a shl 8) or a
                    else -> (0xFF shl 24) or (r8 shl 16) or (g8 shl 8) or b8
                }
            }
        }
    }

    val imageBitmap = remember(displayPixels, safeEvalW, safeEvalH) {
        Bitmap.createBitmap(displayPixels, safeEvalW, safeEvalH, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    // Updated-state holders so `pointerInput(Unit)` NEVER restarts when frames evaluate!
    val latestDisplayPixels by rememberUpdatedState(displayPixels)
    val latestEvalW by rememberUpdatedState(safeEvalW)
    val latestEvalH by rememberUpdatedState(safeEvalH)
    val latestSelectedNode by rememberUpdatedState(selectedNode)
    val latestResolvedNode by rememberUpdatedState(resolvedNode)
    val latestLocalFrame by rememberUpdatedState(localFrame)
    val latestOnUpdateNode by rememberUpdatedState(onUpdateSelectedNode)
    val latestOnPixelHover by rememberUpdatedState(onPixelHover)
    val latestShowGizmos by rememberUpdatedState(showGizmos)
    val latestSplitWipeActive by rememberUpdatedState(splitWipeActive)
    val latestSplitWipeFrac by rememberUpdatedState(splitWipeFrac)
    val aspect = (projW.coerceAtLeast(1).toFloat() / projH.coerceAtLeast(1).toFloat()).coerceIn(0.05f, 20f)
    val latestAspect by rememberUpdatedState(aspect)
    val latestZoomMode by rememberUpdatedState(zoomMode)

    Column(modifier = modifier.background(ResolveColors.ViewerSurround)) {
        // Viewer Chrome Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(ResolveColors.SubToolbarBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Zoom Mode: Fit / 50% / 100% / 200%
            var zoomMenuOpen by remember { mutableStateOf(false) }
            Box {
                Text(
                    text = "$zoomMode v",
                    fontSize = 10.sp,
                    color = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .clickable { zoomMenuOpen = true }
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
                DropdownMenu(
                    expanded = zoomMenuOpen,
                    onDismissRequest = { zoomMenuOpen = false },
                    containerColor = ResolveColors.PanelHeaderBg
                ) {
                    listOf("Fit", "50%", "100%", "200%").forEach { z ->
                        DropdownMenuItem(
                            text = { Text(z, fontSize = 11.sp, color = if (z == zoomMode) ResolveColors.CoralRed else ResolveColors.TextPrimary) },
                            onClick = { zoomMode = z; zoomMenuOpen = false }
                        )
                    }
                }
            }

            // Channel Selector: Color / Red / Green / Blue / Alpha
            var chanMenuOpen by remember { mutableStateOf(false) }
            Box {
                val chanCol = when (channelMode) {
                    "Red" -> ResolveColors.ScopeRed
                    "Green" -> ResolveColors.ScopeGreen
                    "Blue" -> ResolveColors.ScopeBlue
                    "Alpha" -> Color.White
                    else -> ResolveColors.TextSecondary
                }
                Text(
                    text = channelMode,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = chanCol,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .clickable { chanMenuOpen = true }
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
                DropdownMenu(
                    expanded = chanMenuOpen,
                    onDismissRequest = { chanMenuOpen = false },
                    containerColor = ResolveColors.PanelHeaderBg
                ) {
                    listOf("Color", "Red", "Green", "Blue", "Alpha").forEach { ch ->
                        DropdownMenuItem(
                            text = { Text(ch, fontSize = 11.sp, color = if (ch == channelMode) ResolveColors.CoralRed else ResolveColors.TextPrimary) },
                            onClick = { channelMode = ch; chanMenuOpen = false }
                        )
                    }
                }
            }

            // Checkerboard Underlay Toggle
            ViewerTinyToggleChip("Chk", checkerboardUnderlay) { checkerboardUnderlay = !checkerboardUnderlay }
            // Gain/Gamma LUT Sliders Toggle
            ViewerTinyToggleChip("Gain/γ", showGainGammaBar || abs(viewerGain - 1f) > 1e-2f || abs(viewerGamma - 1f) > 1e-2f) {
                showGainGammaBar = !showGainGammaBar
            }
            // A/B Split Wipe Toggle
            ViewerTinyToggleChip("A/B", splitWipeActive) { splitWipeActive = !splitWipeActive }
            // Region of Interest (RoI)
            ViewerTinyToggleChip("RoI", roiEnabled) { roiEnabled = !roiEnabled }
            // On-Screen Controls / Gizmos Toggle
            ViewerTinyToggleChip("Controls", showGizmos) { showGizmos = !showGizmos }
            // Subview Histogram
            ViewerTinyToggleChip("SubV", showSubview) { showSubview = !showSubview }

            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(8.dp))

            if (viewerIndex == 2) {
                Icon(
                    imageVector = Icons.Default.GridView,
                    contentDescription = "Dual/Single Viewer Toggle",
                    tint = if (dualViewerMode) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                    modifier = Modifier.size(15.dp).clickable(onClick = onToggleDualViewer)
                )
            }
        }

        // Expandable Gain (0..4) & Gamma (0.2..3) Viewer LUT Slider Strip
        if (showGainGammaBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.weight(1f)) {
                    ResolveParameterSlider(
                        label = "Gain",
                        value = viewerGain,
                        valueRange = 0f..4f,
                        onValueChange = { viewerGain = it },
                        defaultValue = 1f
                    )
                }
                Box(Modifier.weight(1f)) {
                    ResolveParameterSlider(
                        label = "Gamma",
                        value = viewerGamma,
                        valueRange = 0.2f..3f,
                        onValueChange = { viewerGamma = it },
                        defaultValue = 1f
                    )
                }
            }
        }

        var viewerMenuOpen by remember { mutableStateOf(false) }
        var viewerMenuOffset by remember { mutableStateOf(Offset.Zero) }

        // Viewer Canvas + Interactive On-Screen Gizmos (`pointerInput(Unit)` — NEVER restarts on new pixels!)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(ResolveColors.ViewerSurround)
                .desktopContextMenu { offsetPx ->
                    viewerMenuOffset = offsetPx
                    viewerMenuOpen = true
                }
                .pointerInput(Unit) {
                    fun computeImageRect(boxW: Float, boxH: Float): Rect =
                        computeFusionViewerImageRect(
                            boxW = boxW,
                            boxH = boxH,
                            zoom = latestZoomMode,
                            asp = latestAspect,
                            padX = 4.dp.toPx(),
                            padY = 14.dp.toPx()
                        )

                    fun posToFusionUv(pos: Offset, rect: Rect): Pair<Float, Float> {
                        val u = ((pos.x - rect.left) / rect.width.coerceAtLeast(1f)).coerceIn(-0.5f, 1.5f)
                        val v = (1f - (pos.y - rect.top) / rect.height.coerceAtLeast(1f)).coerceIn(-0.5f, 1.5f)
                        return u to v
                    }

                    fun fusionUvToPos(u: Float, v: Float, rect: Rect): Offset = Offset(
                        x = rect.left + u * rect.width,
                        y = rect.top + (1f - v) * rect.height
                    )

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                        val boxW = size.width.toFloat().coerceAtLeast(1f)
                        val boxH = size.height.toFloat().coerceAtLeast(1f)
                        val imgRect = computeImageRect(boxW, boxH)
                        val hitRadius = 14.dp.toPx()

                        // Sample eyedropper immediately on press
                        fun reportHover(p: Offset) {
                            val u = ((p.x - imgRect.left) / imgRect.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val v = (1f - (p.y - imgRect.top) / imgRect.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val ew = latestEvalW
                            val eh = latestEvalH
                            val px = (u * (ew - 1)).roundToInt().coerceIn(0, ew - 1)
                            val py = ((1f - v) * (eh - 1)).roundToInt().coerceIn(0, eh - 1)
                            val arr = latestDisplayPixels
                            val idx = py * ew + px
                            val argb = if (idx in arr.indices) arr[idx] else 0xFF000000.toInt()
                            latestOnPixelHover(u, v, argb)
                        }
                        reportHover(down.position)

                        // Determine active drag target: Split Wipe, CornerPin corner, Polygon vertex, Angle handle, Size handle, or Center!
                        var dragMode = 0
                        // 0=Eyedropper only, 1=SplitWipe, 2=CenterXY, 3=AngleRing, 4=SizeBox, 10..13=CornerPin/PlanarCorner, 100+i=PolygonVertex
                        val wipeX = imgRect.left + latestSplitWipeFrac * imgRect.width
                        if (latestSplitWipeActive && abs(down.position.x - wipeX) <= hitRadius) {
                            dragMode = 1
                        } else if (latestShowGizmos) {
                            val sel = latestResolvedNode ?: latestSelectedNode
                            if (sel != null) {
                                when (sel.type) {
                                    FusionNodeType.CORNER_PIN, FusionNodeType.PLANAR_TRACKER -> {
                                        val corners = listOf(
                                            fusionUvToPos(sel.cornerTopLeftX, sel.cornerTopLeftY, imgRect),
                                            fusionUvToPos(sel.cornerTopRightX, sel.cornerTopRightY, imgRect),
                                            fusionUvToPos(sel.cornerBottomRightX, sel.cornerBottomRightY, imgRect),
                                            fusionUvToPos(sel.cornerBottomLeftX, sel.cornerBottomLeftY, imgRect)
                                        )
                                        val hitIdx = corners.indexOfFirst { (it - down.position).getDistance() <= hitRadius * 1.25f }
                                        if (hitIdx >= 0) {
                                            dragMode = 10 + hitIdx
                                        } else if (sel.type == FusionNodeType.PLANAR_TRACKER) {
                                            val cPos = fusionUvToPos(sel.centerX, sel.centerY, imgRect)
                                            if ((cPos - down.position).getDistance() <= hitRadius * 1.35f) dragMode = 2
                                        }
                                    }
                                    FusionNodeType.POLYGON_MASK, FusionNodeType.BSPLINE_MASK -> {
                                        val rawNode = latestSelectedNode ?: sel
                                        val verts = rawNode.polygonVertices.ifEmpty { FusionFlowEngine.defaultPolygonVertices() }
                                        val worldScreenPts = verts.map { pt ->
                                            val (wu, wv) = polygonVertexToWorldUv(pt, sel, latestAspect)
                                            fusionUvToPos(wu, wv, imgRect)
                                        }
                                        val hitV = worldScreenPts.indexOfFirst { p ->
                                            (p - down.position).getDistance() <= hitRadius
                                        }
                                        val shiftHeld = currentEvent.keyboardModifiers.isPointerShiftPressed
                                        if (shiftHeld) {
                                            if (hitV >= 0 && verts.size > 3) {
                                                val reduced = verts.toMutableList().also { it.removeAt(hitV) }
                                                latestOnUpdateNode(rawNode.copy(polygonVertices = reduced))
                                                down.consume()
                                                return@awaitEachGesture
                                            } else if (worldScreenPts.size >= 3) {
                                                var bestEdgeIdx = -1
                                                var bestEdgeDist = hitRadius * 1.35f
                                                for (ei in worldScreenPts.indices) {
                                                    val pA = worldScreenPts[ei]
                                                    val pB = worldScreenPts[(ei + 1) % worldScreenPts.size]
                                                    val d = pointToSegmentDist(down.position, pA, pB)
                                                    if (d <= bestEdgeDist) {
                                                        bestEdgeDist = d
                                                        bestEdgeIdx = ei
                                                    }
                                                }
                                                if (bestEdgeIdx >= 0) {
                                                    val (clickU, clickV) = posToFusionUv(down.position, imgRect)
                                                    val insertedPt = worldUvToPolygonVertex(clickU, clickV, sel, latestAspect)
                                                    val expanded = verts.toMutableList().also { it.add(bestEdgeIdx + 1, insertedPt) }
                                                    latestOnUpdateNode(rawNode.copy(polygonVertices = expanded))
                                                    dragMode = 100 + bestEdgeIdx + 1
                                                }
                                            }
                                        } else if (hitV >= 0) {
                                            dragMode = 100 + hitV
                                        } else {
                                            val cPos = fusionUvToPos(sel.centerX, sel.centerY, imgRect)
                                            val ringR = min(imgRect.width, imgRect.height) * 0.14f * sel.size.coerceIn(0.3f, 2.5f)
                                            val angRad = (-sel.angle * Math.PI / 180.0)
                                            val angTip = Offset(
                                                cPos.x + (ringR * 1.35f * cos(angRad)).toFloat(),
                                                cPos.y + (ringR * 1.35f * sin(angRad)).toFloat()
                                            )
                                            val sizeCorner = Offset(cPos.x + ringR, cPos.y - ringR)
                                            when {
                                                (angTip - down.position).getDistance() <= hitRadius -> dragMode = 3
                                                (sizeCorner - down.position).getDistance() <= hitRadius -> dragMode = 4
                                                (cPos - down.position).getDistance() <= hitRadius * 1.3f -> dragMode = 2
                                            }
                                        }
                                    }
                                    FusionNodeType.TRANSFORM, FusionNodeType.MERGE, FusionNodeType.TEXT_PLUS,
                                    FusionNodeType.DVE, FusionNodeType.DUPLICATE, FusionNodeType.TRACKER,
                                    FusionNodeType.RECTANGLE_MASK,
                                    FusionNodeType.ELLIPSE_MASK, FusionNodeType.BACKGROUND, FusionNodeType.GLOW -> {
                                        val cPos = fusionUvToPos(sel.centerX, sel.centerY, imgRect)
                                        val ringR = min(imgRect.width, imgRect.height) * 0.14f * sel.size.coerceIn(0.3f, 2.5f)
                                        val angRad = (-sel.angle * Math.PI / 180.0)
                                        val angTip = Offset(
                                            cPos.x + (ringR * 1.35f * cos(angRad)).toFloat(),
                                            cPos.y + (ringR * 1.35f * sin(angRad)).toFloat()
                                        )
                                        val sizeCorner = Offset(cPos.x + ringR, cPos.y - ringR)
                                        when {
                                            (angTip - down.position).getDistance() <= hitRadius -> dragMode = 3
                                            (sizeCorner - down.position).getDistance() <= hitRadius -> dragMode = 4
                                            (cPos - down.position).getDistance() <= hitRadius * 1.35f -> dragMode = 2
                                        }
                                    }
                                    else -> {}
                                }
                            }
                        }

                        if (dragMode != 0) down.consume()

                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                            if (!ch.pressed) break
                            val curRect = computeImageRect(size.width.toFloat().coerceAtLeast(1f), size.height.toFloat().coerceAtLeast(1f))
                            reportHover(ch.position)

                            if (dragMode != 0) {
                                ch.consume()
                                val (u, v) = posToFusionUv(ch.position, curRect)
                                val raw = latestSelectedNode
                                if (dragMode == 1) {
                                    splitWipeFrac = u.coerceIn(0.02f, 0.98f)
                                } else if (raw != null) {
                                    val frame = latestLocalFrame
                                    when {
                                        dragMode == 2 -> {
                                            val n1 = applyAnimatedParamEdit(raw, "centerX", u, frame) { n, x -> n.copy(centerX = x) }
                                            val n2 = applyAnimatedParamEdit(n1, "centerY", v, frame) { n, y -> n.copy(centerY = y) }
                                            latestOnUpdateNode(n2)
                                        }
                                        dragMode == 3 -> {
                                            val cPos = fusionUvToPos(
                                                (latestResolvedNode ?: raw).centerX,
                                                (latestResolvedNode ?: raw).centerY,
                                                curRect
                                            )
                                            val deg = (-atan2(ch.position.y - cPos.y, ch.position.x - cPos.x) * 180f / Math.PI.toFloat())
                                            val n1 = applyAnimatedParamEdit(raw, "angle", deg, frame) { n, a -> n.copy(angle = a) }
                                            latestOnUpdateNode(n1)
                                        }
                                        dragMode == 4 -> {
                                            val cPos = fusionUvToPos(
                                                (latestResolvedNode ?: raw).centerX,
                                                (latestResolvedNode ?: raw).centerY,
                                                curRect
                                            )
                                            val baseR = (min(curRect.width, curRect.height) * 0.14f * 1.414f).coerceAtLeast(8f)
                                            val newSize = ((ch.position - cPos).getDistance() / baseR).coerceIn(0.05f, 4f)
                                            if (raw.type == FusionNodeType.RECTANGLE_MASK || raw.type == FusionNodeType.ELLIPSE_MASK) {
                                                val mw = (abs(u - raw.centerX) * 2f).coerceIn(0.02f, 1f)
                                                val mh = (abs(v - raw.centerY) * 2f).coerceIn(0.02f, 1f)
                                                latestOnUpdateNode(raw.copy(maskWidth = mw, maskHeight = mh))
                                            } else {
                                                val n1 = applyAnimatedParamEdit(raw, "size", newSize, frame) { n, s -> n.copy(size = s) }
                                                latestOnUpdateNode(n1)
                                            }
                                        }
                                        dragMode in 10..13 -> {
                                            val cu = u.coerceIn(-0.25f, 1.25f)
                                            val cv = v.coerceIn(-0.25f, 1.25f)
                                            val updated = when (dragMode - 10) {
                                                0 -> raw.copy(cornerTopLeftX = cu, cornerTopLeftY = cv)
                                                1 -> raw.copy(cornerTopRightX = cu, cornerTopRightY = cv)
                                                2 -> raw.copy(cornerBottomRightX = cu, cornerBottomRightY = cv)
                                                else -> raw.copy(cornerBottomLeftX = cu, cornerBottomLeftY = cv)
                                            }
                                            latestOnUpdateNode(updated)
                                        }
                                        dragMode >= 100 -> {
                                            val vIdx = dragMode - 100
                                            val curVerts = raw.polygonVertices.ifEmpty { FusionFlowEngine.defaultPolygonVertices() }.toMutableList()
                                            if (vIdx in curVerts.indices) {
                                                val xformRef = latestResolvedNode ?: raw
                                                curVerts[vIdx] = worldUvToPolygonVertex(u, v, xformRef, latestAspect)
                                                latestOnUpdateNode(raw.copy(polygonVertices = curVerts))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Move) {
                                val pos = event.changes.firstOrNull()?.position ?: continue
                                if (size.width > 0 && size.height > 0 && pos.x.isFinite() && pos.y.isFinite()) {
                                    val imgRect = computeFusionViewerImageRect(
                                        boxW = size.width.toFloat().coerceAtLeast(1f),
                                        boxH = size.height.toFloat().coerceAtLeast(1f),
                                        zoom = latestZoomMode,
                                        asp = latestAspect,
                                        padX = 4.dp.toPx(),
                                        padY = 14.dp.toPx()
                                    )
                                    val nx = ((pos.x - imgRect.left) / imgRect.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    val ny = (1f - (pos.y - imgRect.top) / imgRect.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    val ew = latestEvalW
                                    val eh = latestEvalH
                                    val px = (nx * (ew - 1)).roundToInt().coerceIn(0, ew - 1)
                                    val py = ((1f - ny) * (eh - 1)).roundToInt().coerceIn(0, eh - 1)
                                    val arr = latestDisplayPixels
                                    val sampleIdx = py * ew + px
                                    val sampleArgb = if (sampleIdx in arr.indices) arr[sampleIdx] else 0xFF000000.toInt()
                                    latestOnPixelHover(nx, ny, sampleArgb)
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val scaleModifier = when (zoomMode) {
                "200%" -> Modifier.fillMaxSize()
                "100%" -> Modifier.fillMaxHeight(0.94f)
                "50%" -> Modifier.fillMaxSize(0.55f)
                else -> Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 14.dp)
            }
            Image(
                bitmap = imageBitmap,
                contentDescription = "Node Viewer $viewerIndex",
                contentScale = if (zoomMode == "200%") ContentScale.Crop else ContentScale.Fit,
                filterQuality = FilterQuality.Medium,
                modifier = scaleModifier.aspectRatio(aspect)
            )

            // On-Viewer Interactive Gizmos & Split Wipe Overlay Canvas
            if (showGizmos || splitWipeActive || roiEnabled) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val imgRect = computeFusionViewerImageRect(
                        boxW = size.width,
                        boxH = size.height,
                        zoom = zoomMode,
                        asp = aspect,
                        padX = 4.dp.toPx(),
                        padY = 14.dp.toPx()
                    )
                    val left = imgRect.left
                    val top = imgRect.top
                    val fitW = imgRect.width
                    val fitH = imgRect.height
                    fun uvToPx(u: Float, v: Float): Offset = Offset(left + u * fitW, top + (1f - v) * fitH)

                    if (splitWipeActive) {
                        val wx = left + splitWipeFrac * fitW
                        drawLine(Color.White, Offset(wx, top), Offset(wx, top + fitH), 1.5f)
                        drawCircle(ResolveColors.CoralRed, 5.dp.toPx(), Offset(wx, top + fitH * 0.5f))
                    }

                    if (roiEnabled) {
                        drawRect(
                            color = ResolveColors.FusionPipeYellowBg,
                            topLeft = Offset(left + fitW * 0.15f, top + fitH * 0.15f),
                            size = Size(fitW * 0.70f, fitH * 0.70f),
                            style = Stroke(width = 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))
                        )
                    }

                    val sel = resolvedNode ?: selectedNode
                    if (showGizmos && sel != null) {
                        when (sel.type) {
                            FusionNodeType.CORNER_PIN -> {
                                val tl = uvToPx(sel.cornerTopLeftX, sel.cornerTopLeftY)
                                val tr = uvToPx(sel.cornerTopRightX, sel.cornerTopRightY)
                                val br = uvToPx(sel.cornerBottomRightX, sel.cornerBottomRightY)
                                val bl = uvToPx(sel.cornerBottomLeftX, sel.cornerBottomLeftY)
                                val path = Path().apply {
                                    moveTo(tl.x, tl.y); lineTo(tr.x, tr.y); lineTo(br.x, br.y); lineTo(bl.x, bl.y); close()
                                }
                                drawPath(path, ResolveColors.FusionPortGreenFg, style = Stroke(width = 1.5f))
                                listOf(tl, tr, br, bl).forEach { pt ->
                                    drawRect(Color.White, Offset(pt.x - 4.dp.toPx(), pt.y - 4.dp.toPx()), Size(8.dp.toPx(), 8.dp.toPx()))
                                    drawRect(ResolveColors.CoralRed, Offset(pt.x - 3.dp.toPx(), pt.y - 3.dp.toPx()), Size(6.dp.toPx(), 6.dp.toPx()))
                                }
                            }
                            FusionNodeType.POLYGON_MASK, FusionNodeType.BSPLINE_MASK -> {
                                val verts = (selectedNode?.polygonVertices ?: sel.polygonVertices)
                                    .ifEmpty { FusionFlowEngine.defaultPolygonVertices() }
                                if (verts.size >= 3) {
                                    val path = Path()
                                    val screenPts = verts.map { pt ->
                                        val (wu, wv) = polygonVertexToWorldUv(pt, sel, aspect)
                                        uvToPx(wu, wv)
                                    }
                                    screenPts.forEachIndexed { idx, p ->
                                        if (idx == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                                    }
                                    path.close()
                                    drawPath(path, ResolveColors.FusionPortBlueMask, style = Stroke(width = 1.6f))
                                    screenPts.forEach { p ->
                                        drawCircle(Color.White, 4.5.dp.toPx(), p)
                                        drawCircle(ResolveColors.CoralRed, 3.dp.toPx(), p)
                                    }
                                    val c = uvToPx(sel.centerX, sel.centerY)
                                    val ringR = min(fitW, fitH) * 0.14f * sel.size.coerceIn(0.3f, 2.5f)
                                    val angRad = (-sel.angle * Math.PI / 180.0)
                                    val angTip = Offset(
                                        c.x + (ringR * 1.35f * cos(angRad)).toFloat(),
                                        c.y + (ringR * 1.35f * sin(angRad)).toFloat()
                                    )
                                    drawLine(ResolveColors.FusionPortGreenFg, c, angTip, 1.3f)
                                    drawCircle(ResolveColors.FusionPortGreenFg, 3.5.dp.toPx(), angTip)
                                    drawCircle(ResolveColors.CoralRed, 3.5.dp.toPx(), c)
                                }
                            }
                            FusionNodeType.TRACKER, FusionNodeType.PLANAR_TRACKER -> {
                                val c = uvToPx(sel.centerX, sel.centerY)
                                val patW = fitW * 0.09f
                                val patH = fitH * 0.09f
                                val srchW = fitW * 0.20f
                                val srchH = fitH * 0.20f
                                if (sel.type == FusionNodeType.PLANAR_TRACKER) {
                                    val tl = uvToPx(sel.cornerTopLeftX, sel.cornerTopLeftY)
                                    val tr = uvToPx(sel.cornerTopRightX, sel.cornerTopRightY)
                                    val br = uvToPx(sel.cornerBottomRightX, sel.cornerBottomRightY)
                                    val bl = uvToPx(sel.cornerBottomLeftX, sel.cornerBottomLeftY)
                                    val quad = Path().apply {
                                        moveTo(tl.x, tl.y); lineTo(tr.x, tr.y); lineTo(br.x, br.y); lineTo(bl.x, bl.y); close()
                                    }
                                    drawPath(quad, ResolveColors.FusionPortGreenFg, style = Stroke(width = 1.5f))
                                    listOf(tl, tr, br, bl).forEach { pt ->
                                        drawRect(Color.White, Offset(pt.x - 4.dp.toPx(), pt.y - 4.dp.toPx()), Size(8.dp.toPx(), 8.dp.toPx()))
                                        drawRect(ResolveColors.CoralRed, Offset(pt.x - 3.dp.toPx(), pt.y - 3.dp.toPx()), Size(6.dp.toPx(), 6.dp.toPx()))
                                    }
                                }
                                drawRect(
                                    ResolveColors.FusionPortGreenFg,
                                    Offset(c.x - patW * 0.5f, c.y - patH * 0.5f),
                                    Size(patW, patH),
                                    style = Stroke(width = 1.5f)
                                )
                                drawRect(
                                    Color.White.copy(alpha = 0.75f),
                                    Offset(c.x - srchW * 0.5f, c.y - srchH * 0.5f),
                                    Size(srchW, srchH),
                                    style = Stroke(width = 1.1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))
                                )
                                drawLine(ResolveColors.CoralRed, Offset(c.x - 8f, c.y), Offset(c.x + 8f, c.y), 1.5f)
                                drawLine(ResolveColors.CoralRed, Offset(c.x, c.y - 8f), Offset(c.x, c.y + 8f), 1.5f)
                            }
                            FusionNodeType.RECTANGLE_MASK, FusionNodeType.ELLIPSE_MASK -> {
                                val c = uvToPx(sel.centerX, sel.centerY)
                                val rw = (sel.maskWidth * sel.size * fitW).coerceAtLeast(2f)
                                val rh = (sel.maskHeight * sel.size * fitH).coerceAtLeast(2f)
                                withTransform({
                                    if (abs(sel.angle) > 1e-3f) {
                                        rotate(degrees = -sel.angle, pivot = c)
                                    }
                                }) {
                                    if (sel.type == FusionNodeType.RECTANGLE_MASK) {
                                        val crPx = (sel.maskCornerRadius.coerceIn(0f, 1f) * min(rw, rh) * 0.5f)
                                        drawRoundRect(
                                            color = ResolveColors.FusionPortBlueMask,
                                            topLeft = Offset(c.x - rw * 0.5f, c.y - rh * 0.5f),
                                            size = Size(rw, rh),
                                            cornerRadius = CornerRadius(crPx, crPx),
                                            style = Stroke(width = 1.5f)
                                        )
                                    } else {
                                        drawOval(
                                            color = ResolveColors.FusionPortBlueMask,
                                            topLeft = Offset(c.x - rw * 0.5f, c.y - rh * 0.5f),
                                            size = Size(rw, rh),
                                            style = Stroke(width = 1.5f)
                                        )
                                    }
                                }
                                val ringR = min(fitW, fitH) * 0.14f * sel.size.coerceIn(0.3f, 2.5f)
                                val angRad = (-sel.angle * Math.PI / 180.0)
                                val angTip = Offset(
                                    c.x + (ringR * 1.35f * cos(angRad)).toFloat(),
                                    c.y + (ringR * 1.35f * sin(angRad)).toFloat()
                                )
                                drawLine(ResolveColors.FusionPortGreenFg, c, angTip, 1.4f)
                                drawCircle(ResolveColors.FusionPortGreenFg, 4.dp.toPx(), angTip)
                                drawCircle(ResolveColors.CoralRed, 4.dp.toPx(), c)
                            }
                            FusionNodeType.TRANSFORM, FusionNodeType.MERGE, FusionNodeType.TEXT_PLUS,
                            FusionNodeType.DVE, FusionNodeType.DUPLICATE -> {
                                val c = uvToPx(sel.centerX, sel.centerY)
                                val ringR = min(fitW, fitH) * 0.14f * sel.size.coerceIn(0.3f, 2.5f)
                                val angRad = (-sel.angle * Math.PI / 180.0)
                                val angTip = Offset(
                                    c.x + (ringR * 1.35f * cos(angRad)).toFloat(),
                                    c.y + (ringR * 1.35f * sin(angRad)).toFloat()
                                )
                                val sizeCorner = Offset(c.x + ringR, c.y - ringR)

                                // Bounding Size Box
                                drawRect(
                                    color = Color.White.copy(alpha = 0.35f),
                                    topLeft = Offset(c.x - ringR, c.y - ringR),
                                    size = Size(ringR * 2f, ringR * 2f),
                                    style = Stroke(width = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))
                                )
                                drawRect(
                                    color = ResolveColors.FusionPipeYellowBg,
                                    topLeft = Offset(sizeCorner.x - 4.dp.toPx(), sizeCorner.y - 4.dp.toPx()),
                                    size = Size(8.dp.toPx(), 8.dp.toPx())
                                )
                                // Angle Ring & Handle
                                drawCircle(
                                    color = ResolveColors.FusionPortGreenFg.copy(alpha = 0.85f),
                                    radius = ringR,
                                    center = c,
                                    style = Stroke(width = 1.4f)
                                )
                                drawLine(ResolveColors.FusionPortGreenFg, c, angTip, 1.6f)
                                drawCircle(ResolveColors.FusionPortGreenFg, 4.5.dp.toPx(), angTip)
                                // Center X/Y Crosshair
                                val chLen = 10.dp.toPx()
                                drawLine(ResolveColors.CoralRed, Offset(c.x - chLen, c.y), Offset(c.x + chLen, c.y), 2f)
                                drawLine(ResolveColors.CoralRed, Offset(c.x, c.y - chLen), Offset(c.x, c.y + chLen), 2f)
                                drawCircle(Color.White, 3.dp.toPx(), c)
                            }
                            else -> {}
                        }
                    }
                }
            }

            // [Main]: 1920x1080 float32 badge
            Text(
                text = "[Main]: ${projW}x${projH} float32",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextSecondary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )

            // Subview PiP Histogram
            if (showSubview) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .size(width = 128.dp, height = 74.dp)
                        .background(Color(0xDD08080A), RoundedCornerShape(4.dp))
                        .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .padding(4.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val binsR = IntArray(64)
                        val binsG = IntArray(64)
                        val binsB = IntArray(64)
                        val step = (displayPixels.size / 1024).coerceAtLeast(1)
                        var i = 0
                        while (i < displayPixels.size) {
                            val px = displayPixels[i]
                            binsR[((px ushr 16) and 0xFF) / 4]++
                            binsG[((px ushr 8) and 0xFF) / 4]++
                            binsB[(px and 0xFF) / 4]++
                            i += step
                        }
                        val maxCount = maxOf(
                            binsR.maxOrNull() ?: 1,
                            binsG.maxOrNull() ?: 1,
                            binsB.maxOrNull() ?: 1
                        ).coerceAtLeast(1)

                        fun drawHistChannel(bins: IntArray, col: Color) {
                            val path = Path()
                            for (b in 0 until 64) {
                                val x = (b / 63f) * size.width
                                val y = size.height - (bins[b].toFloat() / maxCount) * (size.height - 6f)
                                if (b == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(path, col, style = Stroke(width = 1.3f))
                        }
                        drawHistChannel(binsR, ResolveColors.ScopeRed)
                        drawHistChannel(binsG, ResolveColors.ScopeGreen)
                        drawHistChannel(binsB, ResolveColors.ScopeBlue)
                    }
                    Text(
                        text = "Subview: Histogram",
                        fontSize = 8.sp,
                        color = ResolveColors.TextMuted,
                        modifier = Modifier.align(Alignment.TopStart)
                    )
                }
            }

            ResolveCursorContextMenu(
                expanded = viewerMenuOpen,
                cursorOffsetPx = viewerMenuOffset,
                onDismissRequest = { viewerMenuOpen = false },
                items = listOf(
                    ResolveContextMenuEntry(
                        label = "Fit",
                        isChecked = zoomMode == "Fit",
                        onClick = { zoomMode = "Fit" }
                    ),
                    ResolveContextMenuEntry(
                        label = "50%",
                        isChecked = zoomMode == "50%",
                        onClick = { zoomMode = "50%" }
                    ),
                    ResolveContextMenuEntry(
                        label = "100%",
                        isChecked = zoomMode == "100%",
                        onClick = { zoomMode = "100%" }
                    ),
                    ResolveContextMenuEntry(
                        label = "200%",
                        isChecked = zoomMode == "200%",
                        isDividerAfter = true,
                        onClick = { zoomMode = "200%" }
                    ),
                    ResolveContextMenuEntry(
                        label = "Channel",
                        isDividerAfter = true,
                        children = listOf(
                            ResolveContextMenuEntry(
                                label = "RGB Color",
                                isChecked = channelMode == "Color",
                                onClick = { channelMode = "Color" }
                            ),
                            ResolveContextMenuEntry(
                                label = "Red",
                                isChecked = channelMode == "Red",
                                onClick = { channelMode = "Red" }
                            ),
                            ResolveContextMenuEntry(
                                label = "Green",
                                isChecked = channelMode == "Green",
                                onClick = { channelMode = "Green" }
                            ),
                            ResolveContextMenuEntry(
                                label = "Blue",
                                isChecked = channelMode == "Blue",
                                onClick = { channelMode = "Blue" }
                            ),
                            ResolveContextMenuEntry(
                                label = "Alpha",
                                isChecked = channelMode == "Alpha",
                                onClick = { channelMode = "Alpha" }
                            )
                        )
                    ),
                    ResolveContextMenuEntry(
                        label = "Checker Underlay",
                        isChecked = checkerboardUnderlay,
                        onClick = { checkerboardUnderlay = !checkerboardUnderlay }
                    ),
                    ResolveContextMenuEntry(
                        label = "Show Controls",
                        shortcut = "Ctrl+K",
                        isChecked = showGizmos,
                        isDividerAfter = true,
                        onClick = { showGizmos = !showGizmos }
                    ),
                    ResolveContextMenuEntry(
                        label = "Reset Gain / Gamma",
                        onClick = {
                            viewerGain = 1.0f
                            viewerGamma = 1.0f
                        }
                    )
                )
            )
        }
    }
}

/**
 * Computes the letterbox/pillarbox-accurate image [Rect] inside the VFX viewer container [boxW]x[boxH].
 * VFX ビューア外枠 [boxW]x[boxH] 内におけるレターボックス／ピラーボックス補正済みの実映像描画領域 [Rect] を算出します。
 */
internal fun computeFusionViewerImageRect(
    boxW: Float,
    boxH: Float,
    zoom: String,
    asp: Float,
    padX: Float,
    padY: Float
): Rect {
    val (availW, availH) = when (zoom) {
        "200%" -> boxW.coerceAtLeast(8f) to boxH.coerceAtLeast(8f)
        "100%" -> boxW.coerceAtLeast(8f) to (boxH * 0.94f).coerceAtLeast(8f)
        "50%" -> (boxW * 0.55f).coerceAtLeast(8f) to (boxH * 0.55f).coerceAtLeast(8f)
        else -> (boxW - padX * 2f).coerceAtLeast(8f) to (boxH - padY * 2f).coerceAtLeast(8f)
    }
    val fitW: Float
    val fitH: Float
    if (availW / availH > asp) {
        fitH = availH
        fitW = fitH * asp
    } else {
        fitW = availW
        fitH = fitW / asp
    }
    val left = (boxW - fitW) * 0.5f
    val top = (boxH - fitH) * 0.5f
    return Rect(left, top, left + fitW, top + fitH)
}

@Composable
internal fun ViewerTinyToggleChip(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 9.5.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        color = if (active) ResolveColors.FusionPipeYellowBg else ResolveColors.TextMuted,
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(if (active) ResolveColors.ElevatedCardBg else ResolveColors.InputFieldBg)
            .border(0.5.dp, if (active) ResolveColors.FusionPipeYellowBg.copy(alpha = 0.55f) else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 2.dp)
    )
}

