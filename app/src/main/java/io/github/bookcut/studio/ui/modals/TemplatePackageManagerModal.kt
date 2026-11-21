/**
 * Motion Graphics Template & Package Manager modal (`.drfx` / `.ograf` / `.setting` / `.lottie`)
 * and shared workshop palette/ease/backdrop utilities for BookCut Studio.
 *
 * Lists installed title, lower-third, transition, generator, and broadcast graphics packages with category
 * filtering, one-click timeline insertion, custom Workshop launch, package import/uninstall, and `.drfx` bundle export.
 *
 * 【日本語】
 * モーショングラフィックスのテンプレート＆パッケージ管理モーダル（`.drfx` / `.ograf` / `.setting` / `.lottie` 対応）
 * およびワークショップ共通のスウォッチ・イージング・プレビュー背景ユーティリティ。
 * インストール済みタイトル・テロップ・トランジション・ジェネレーターの一覧と検索、タイムラインへの挿入、
 * テンプレートワークショップ起動、パッケージのインポート／削除／`.drfx` 書き出しを提供します。
 */
package io.github.bookcut.studio.ui.modals

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolvePanelHeader
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import kotlin.math.roundToInt

internal val WORKSHOP_SWATCHES = listOf(
    "#FFFFFF", "#EE5340", "#D92525", "#F5A623", "#3AD29F",
    "#3DA5F5", "#00E4F9", "#8E44AD", "#111622", "#000000"
)

internal val WORKSHOP_INTRO_MOTIONS = listOf(
    "None", "SlideUp", "SlideLeft", "PopScale", "WipeReveal", "KineticStagger", "FadeBlur"
)

internal val WORKSHOP_HOLD_MOTIONS = listOf(
    "None", "SubtleFloat", "PulseGlow", "TickerScroll"
)

internal val WORKSHOP_OUTRO_MOTIONS = listOf(
    "None", "SlideDown", "SlideRight", "PopOut", "WipeHide", "FadeBlur"
)

internal val WORKSHOP_EASE_CHOICES = listOf(
    AnimEasePreset.NONE to "Linear",
    AnimEasePreset.SINE to "Sine",
    AnimEasePreset.CUBIC to "Cubic",
    AnimEasePreset.EXPO to "Expo",
    AnimEasePreset.BACK to "Back",
    AnimEasePreset.ELASTIC to "Elastic",
    AnimEasePreset.BOUNCE to "Bounce"
)

internal fun createSafeImageBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    return try {
        Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)?.asImageBitmap()
            ?: ImageBitmap(w, h)
    } catch (_: Throwable) {
        ImageBitmap(w, h)
    }
}

internal fun parseHexToComposeColor(hex: String, fallback: Color = Color.White): Color {
    val clean = hex.trim().removePrefix("#")
    val parsed = clean.toLongOrNull(16) ?: return fallback
    return when (clean.length) {
        6 -> Color(0xFF000000L or parsed)
        8 -> {
            val rgb = (parsed ushr 8) and 0xFFFFFFL
            val a = parsed and 0xFFL
            Color((a shl 24) or rgb)
        }
        else -> fallback
    }
}

internal fun buildPreviewPlateBackdrop(width: Int, height: Int, showPlate: Boolean): IntArray {
    val total = width * height
    return IntArray(total) { idx ->
        val x = idx % width
        val y = idx / width
        if (showPlate) {
            val u = x.toFloat() / width.coerceAtLeast(1)
            val v = y.toFloat() / height.coerceAtLeast(1)
            val r = (24f + 42f * u + 22f * (1f - v)).roundToInt().coerceIn(0, 255)
            val g = (30f + 38f * (1f - v)).roundToInt().coerceIn(0, 255)
            val b = (48f + 64f * v).roundToInt().coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        } else {
            val cell = (((x / 10) + (y / 10)) and 1) == 0
            if (cell) 0xFF23252C.toInt() else 0xFF191B20.toInt()
        }
    }
}

// ============================================================================
// 1. TEMPLATE & PACKAGE MANAGER MODAL / テンプレート＆パッケージ管理モーダル (`.drfx` / `.ograf` / `.setting`)
// ============================================================================

/**
 * Template & Package Manager hub modal browsing installed `.drfx`, `.ograf`, `.setting`, and `.lottie` packages,
 * launching the Motion Graphics Workshop, inserting templates onto the active timeline, and exporting bundles.
 *
 * 【日本語】
 * インストール済みの `.drfx` / `.ograf` / `.setting` / `.lottie` パッケージの検索・カテゴリ絞り込み、タイムライン挿入、
 * テンプレートワークショップの起動、パッケージのインポート・書き出し・削除を行うパッケージ管理モーダル。
 */
@Composable
fun TemplatePackageManagerModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showPackageManagerModal = false) } }
) {
    val mergedPackages = remember(state.installedTemplatePackages) {
        val map = LinkedHashMap<String, InstalledTemplatePackage>()
        state.installedTemplatePackages.forEach { map[it.packageId] = it }
        OgrafAndLottieEngine.builtInStarterPackages().forEach { starter ->
            if (!map.containsKey(starter.packageId)) {
                map[starter.packageId] = starter
            }
        }
        map.values.toList()
    }

    var activeFilter by remember { mutableStateOf("All") }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPkgId by remember(mergedPackages.size) {
        mutableStateOf(mergedPackages.firstOrNull()?.packageId ?: "")
    }

    val filterTabs = listOf(
        "All" to rStr("All", "すべて"),
        "Active" to rStr("Active", "有効"),
        "Archived" to rStr("Archived", "アーカイブ済"),
        "Titles" to rStr("Titles", "タイトル"),
        "Lower Thirds" to rStr("Lower Thirds", "ローワーサード"),
        "Callouts" to rStr("Callouts", "コールアウト"),
        "Graphs" to rStr("Graphs", "グラフ"),
        "Effects" to rStr("Effects", "エフェクト")
    )

    val filteredPackages = remember(mergedPackages, activeFilter, searchQuery) {
        mergedPackages.filter { pkg ->
            val matchesFilter = when (activeFilter) {
                "All" -> true
                "Active" -> !pkg.archived
                "Archived" -> pkg.archived
                else -> pkg.templates.any { it.category.equals(activeFilter, ignoreCase = true) }
            }
            val q = searchQuery.trim()
            val matchesSearch = q.isEmpty() ||
                pkg.packageName.contains(q, ignoreCase = true) ||
                pkg.author.contains(q, ignoreCase = true) ||
                pkg.templates.any { it.name.contains(q, ignoreCase = true) || it.category.contains(q, ignoreCase = true) }
            matchesFilter && matchesSearch
        }
    }

    val selectedPackage = filteredPackages.firstOrNull { it.packageId == selectedPkgId }
        ?: filteredPackages.firstOrNull()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.88f)
                .clip(RoundedCornerShape(8.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
        ) {
            // Top Window Header
            ResolvePanelHeader(
                title = rStr("Template & Package Manager", "テンプレート＆パッケージマネージャー"),
                subtitle = rStr(
                    "OGraf v1.0 • DRFX Bundles • Node Macros • Template Workshop",
                    "OGraf v1.0 • DRFXバンドル • ノードマクロ • テンプレートワークショップ"
                )
            ) {
                ResolvePillButton(
                    text = rStr("+ Import .drfx / .ograf / .setting", "+ 読み込み (.drfx / .ograf / .setting)"),
                    onClick = { controller.requestImportTemplateBundle() },
                    height = 22.dp
                )
                Spacer(Modifier.width(6.dp))
                ResolvePillButton(
                    text = rStr("+ New in Workshop", "+ ワークショップで新規作成"),
                    isPrimaryAccent = true,
                    onClick = {
                        controller.updateUi {
                            it.copy(
                                showPackageManagerModal = false,
                                showMotionGraphicsWorkshopModal = true,
                                editingWorkshopTemplateId = null
                            )
                        }
                    },
                    height = 22.dp
                )
                Spacer(Modifier.width(10.dp))
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier.size(16.dp).clickable(onClick = onDismiss)
                )
            }

            // Filter Pills & Search Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.SubToolbarBg)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    filterTabs.forEach { (key, label) ->
                        val active = activeFilter == key
                        Box(
                            modifier = Modifier
                                .height(24.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.28f) else ResolveColors.PanelHeaderBg)
                                .border(
                                    0.5.dp,
                                    if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { activeFilter = key }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 10.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) ResolveColors.TextPrimary else ResolveColors.TextSecondary
                            )
                        }
                    }
                }
                ResolveTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = rStr("Filter packages or templates...", "パッケージ・テンプレート検索..."),
                    modifier = Modifier.width(220.dp)
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Main Split Body: Left Package List | Right Package Details & Live Template Previews
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Left Package Column
                Column(
                    modifier = Modifier
                        .width(310.dp)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelHeaderBg)
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filteredPackages, key = { it.packageId }) { pkg ->
                            val isSelected = pkg.packageId == selectedPackage?.packageId
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (isSelected) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                                    .border(
                                        if (isSelected) 1.5.dp else 0.5.dp,
                                        if (isSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                        RoundedCornerShape(5.dp)
                                    )
                                    .clickable { selectedPkgId = pkg.packageId }
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = pkg.packageName,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (pkg.archived) ResolveColors.TextMuted else ResolveColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    WorkshopBadgePill(
                                        text = pkg.sourceFormat,
                                        color = if (pkg.sourceFormat == "OGraf") ResolveColors.FairlightEqCyan else ResolveColors.FusionPipeYellowBg
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "v${pkg.version}",
                                        fontSize = 9.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextMuted
                                    )
                                    Text(
                                        text = rStr("${pkg.templates.size} templates", "${pkg.templates.size} テンプレート"),
                                        fontSize = 9.5.sp,
                                        color = ResolveColors.TextSecondary
                                    )
                                    if (pkg.archived) {
                                        WorkshopBadgePill(rStr("ARCHIVED", "無効"), ResolveColors.TextMuted)
                                    } else {
                                        WorkshopBadgePill(rStr("ACTIVE", "有効"), ResolveColors.MeterSafeGreen)
                                    }
                                }
                            }
                        }
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // Right Package Inspector & Template Cards
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelBodyBg)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (selectedPackage == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = rStr("No matching template packages.", "一致するテンプレートパッケージがありません。"),
                                fontSize = 12.sp,
                                color = ResolveColors.TextMuted
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = selectedPackage.packageName,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ResolveColors.TextPrimary
                                )
                                Text(
                                    text = "${selectedPackage.author}  •  v${selectedPackage.version}  •  ${selectedPackage.templates.size} ${rStr("Templates", "テンプレート")}",
                                    fontSize = 11.sp,
                                    color = ResolveColors.TextSecondary
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ResolvePillButton(
                                    text = rStr("Export .drfx", ".drfx書き出し"),
                                    onClick = { controller.requestExportTemplateBundle(selectedPackage.packageId, asDrfx = true) },
                                    height = 24.dp
                                )
                                ResolvePillButton(
                                    text = rStr("Export .ograf", ".ograf書き出し"),
                                    onClick = { controller.requestExportTemplateBundle(selectedPackage.packageId, asDrfx = false) },
                                    height = 24.dp
                                )
                                ResolvePillButton(
                                    text = if (selectedPackage.archived) {
                                        rStr("Enable Package", "有効化")
                                    } else {
                                        rStr("Archive", "アーカイブ")
                                    },
                                    onClick = { controller.toggleTemplatePackageArchived(selectedPackage.packageId) },
                                    height = 24.dp
                                )
                                ResolvePillButton(
                                    text = rStr("Uninstall", "削除"),
                                    onClick = { controller.uninstallTemplatePackage(selectedPackage.packageId) },
                                    height = 24.dp
                                )
                            }
                        }

                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                        val visibleTemplates = selectedPackage.templates.filter { tpl ->
                            activeFilter in setOf("All", "Active", "Archived") ||
                                tpl.category.equals(activeFilter, ignoreCase = true)
                        }

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(visibleTemplates, key = { it.id }) { tpl ->
                                val thumbBmp = remember(tpl.id, tpl.builtInRendererStyle) {
                                    val w = 176
                                    val h = 99
                                    val bg = buildPreviewPlateBackdrop(w, h, showPlate = true)
                                    val durF = 96L
                                    val px = OgrafAndLottieEngine.renderOgrafFrame(
                                        manifest = tpl,
                                        values = tpl.defaultValuesMap(),
                                        scheduledActions = tpl.buildInitialSchedule(durF, 24.0),
                                        localFrame = 48L,
                                        clipDurationFrames = durF,
                                        fps = 24.0,
                                        width = w,
                                        height = h,
                                        backgroundArgb = bg
                                    )
                                    createSafeImageBitmap(px, w, h)
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(ResolveColors.ElevatedCardBg)
                                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Image(
                                        bitmap = thumbBmp,
                                        contentDescription = tpl.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(width = 148.dp, height = 84.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = tpl.name,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = ResolveColors.TextPrimary
                                            )
                                            WorkshopBadgePill(tpl.category, ResolveColors.VideoTrackBar)
                                        }
                                        if (tpl.description.isNotBlank()) {
                                            Text(
                                                text = tpl.description,
                                                fontSize = 10.sp,
                                                color = ResolveColors.TextSecondary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = rStr(
                                                "Duration ${tpl.defaultClipDurationSeconds()}s  •  ${tpl.properties.size} GDD Schema Controls  •  ${tpl.actionDurations.size} Actions",
                                                "長さ ${tpl.defaultClipDurationSeconds()}秒  •  ${tpl.properties.size} GDDプロパティ  •  ${tpl.actionDurations.size} アクション"
                                            ),
                                            fontSize = 9.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = ResolveColors.TextMuted
                                        )
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        ResolvePillButton(
                                            text = rStr("Insert on Timeline", "タイムラインに配置"),
                                            isPrimaryAccent = true,
                                            onClick = {
                                                controller.publishWorkshopTemplate(
                                                    manifest = tpl,
                                                    packageName = selectedPackage.packageName,
                                                    insertOnTimeline = true
                                                )
                                                onDismiss()
                                            },
                                            height = 24.dp
                                        )
                                        ResolvePillButton(
                                            text = rStr("Edit in Workshop", "ワークショップで編集"),
                                            onClick = {
                                                controller.updateUi {
                                                    it.copy(
                                                        showPackageManagerModal = false,
                                                        showMotionGraphicsWorkshopModal = true,
                                                        editingWorkshopTemplateId = tpl.id
                                                    )
                                                }
                                            },
                                            height = 24.dp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = rStr(
                        "${mergedPackages.size} Package(s) Installed  •  Compatible with EBU OGraf v1.0 (.ograf) & .drfx template bundles",
                        "${mergedPackages.size} パッケージ導入済  •  EBU OGraf v1.0 (.ograf) および .drfx テンプレート互換"
                    ),
                    fontSize = 10.sp,
                    color = ResolveColors.TextMuted
                )
                ResolvePillButton(text = rStr("Close", "閉じる"), onClick = onDismiss, height = 25.dp)
            }
        }
    }
}

/**
 * Compact tinted badge pill displaying format or category tags across Workshop and Macro modals.
 *
 * 【日本語】ワークショップおよびマクロモーダル内で形式やカテゴリを示すコンパクトなバッジピル。
 */
@Composable
internal fun WorkshopBadgePill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(color.copy(alpha = 0.20f))
            .border(0.5.dp, color.copy(alpha = 0.65f), RoundedCornerShape(3.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 8.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = color
        )
    }
}
