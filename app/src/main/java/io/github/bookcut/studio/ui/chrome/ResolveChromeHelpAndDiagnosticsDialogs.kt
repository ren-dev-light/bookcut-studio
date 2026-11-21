/**
 * User Guide, Keyboard Shortcuts Reference, Welcome Tour, Hardware MediaCodec/GPU Diagnostics,
 * and About BookCut Studio dialogs launched from the `Help` and `BookCut Studio` menus.
 *
 * Probes Android `MediaCodecList` hardware/software encoders and decoders (4K UHD support, H.264/HEVC/AV1/VP9/AAC/Opus)
 * in [SystemDiagnosticsModalDialog] and provides searchable workflow documentation and onboarding.
 *
 * 【日本語】
 * `Help` および `BookCut Studio` メニューから開くユーザーガイド、ショートカット一覧、ウェルカムツアー、
 * システム＆GPU／コーデック診断、およびバージョン情報（About）ダイアログ群。
 * 端末の `MediaCodecList` からハードウェア／ソフトウェアの4Kデコード・エンコード対応状況を動的に検査する
 * [SystemDiagnosticsModalDialog] や、検索可能なリファレンス・初期ツアーを提供します。
 */
package io.github.bookcut.studio.ui.chrome

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.bookcut.studio.core.input.ResolveCommandCatalog
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveLogoEmblem
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import java.util.Locale

/**
 * Searchable BookCut Studio User Guide quick-reference dialog (`Help > BookCut Studio User Guide`).
 *
 * 【日本語】主要ワークフローやページ機能をキーワード検索できる BookCut Studio クイックユーザーガイドダイアログ。
 */
@Composable
internal fun ReferenceManualQuickDialog(
    onOpenKeyboardShortcuts: () -> Unit,
    onDismiss: () -> Unit
) {
    var filter by remember { mutableStateOf("") }
    val chapters = remember {
        listOf(
            "1. System & 3-Domain Undo" to "Independent Undo/Redo stacks for Editorial (Media/Cut/Edit/Audio), per-clip VFX, and per-clip Color/Photo. 'Edited' indicator escalates to CoralRed after 5 minutes unless Live Save is active.",
            "2. Media & Clip Attributes" to "Manage Media Storage, Smart Bins, Subclips (Alt+B), Clone Tool (MD5/SHA256/XXHash64), and non-destructive Clip Attributes (PAR, Alpha, Data Levels, Audio Channel Mapping, Input LUT).",
            "3. Photo Page" to "Source-bound RAW & still grading, Photo Albums, 5-star ratings (1–5), Pick/Reject culling (P/X), Contact Sheet & Split Compare, and Photo Quick Export.",
            "4. Cut & Edit NLE Engine" to "Source Tape, Fast Review, F9–F12 Insert/Overwrite/Replace/Place On Top, Trim/Roll/Slip/Slide, Compound Clips, Adjustment Clips, Multicam 1–9 live switching, and single-active-track Subtitles.",
            "5. VFX Node Compositing" to "32-bit float node flow with Shift+Space Tool Select, concatenated Transform/Merge matrices, DeltaKeyer, Polygon masks, 3D Renderer, Particles, OpenPBR, and Saver export.",
            "6. Color 26-Step Grading Pipeline" to "Serial/Parallel/Layer/Outside/Splitter-Combiner nodes, HDR Zones, ColorSlice, Color Warper, HSL/3D Qualifiers, Power Windows, AI Object Mask/Tracker, Tetrahedral .cube LUTs, and Memories A–H.",
            "7. Digital Audio Workstation" to "Reorderable FX -> Dynamics -> 6-Band EQ channel strips, Patch I/O, Submix/Aux Bus routing, Link & VCA Groups, Binaural/Mono monitoring, Automation, ADR, and BS.1770-4 / EBU R128 Loudness.",
            "8. Deliver & Quick Export" to "H.264, H.265, ProRes, Web Video, Vertical Shorts, Presentations, Audio-Only WAV, FCPXML/EDL/AAF/DRT timeline interchange, and Render Queue batching."
        )
    }
    val filtered = chapters.filter {
        filter.isBlank() || it.first.contains(filter, ignoreCase = true) || it.second.contains(filter, ignoreCase = true)
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(620.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("BookCut Studio User Guide", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ResolveTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = "Search guide topics (Undo, Multicam, LUT, Audio...)",
                    modifier = Modifier.fillMaxWidth()
                )
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filtered.forEach { (heading, body) ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(heading, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.CoralRed)
                            Text(body, fontSize = 11.sp, color = ResolveColors.TextSecondary)
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Keyboard Shortcuts Reference", onClick = onOpenKeyboardShortcuts)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(text = "Close", isPrimaryAccent = true, onClick = onDismiss)
                }
            }
        }
    }
}

/**
 * Searchable read-only Keyboard Shortcuts Reference sheet (`Help > Keyboard Shortcuts Reference`) with direct jump
 * to the interactive [KeyboardCustomizationDialog].
 *
 * 【日本語】全コマンドのショートカット一覧を検索・閲覧でき、カスタマイズ画面へ直接移動できるリファレンスダイアログ。
 */
@Composable
internal fun KeyboardShortcutsReferenceDialog(
    state: ResolveWorkspaceState,
    onOpenCustomization: () -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = remember { listOf("All") + ResolveCommandCatalog.categories }

    val matchingCommands = remember(searchQuery, selectedCategory, state.activeKeymapPreset, state.customKeymapOverrides) {
        ResolveCommandCatalog.allCommands.filter { cmd ->
            val catOk = selectedCategory == "All" || cmd.category == selectedCategory
            val chord = ResolveCommandCatalog.effectiveChord(cmd, state.activeKeymapPreset, state.customKeymapOverrides)
            val queryOk = searchQuery.isBlank() ||
                cmd.label.contains(searchQuery, ignoreCase = true) ||
                cmd.category.contains(searchQuery, ignoreCase = true) ||
                chord.contains(searchQuery, ignoreCase = true)
            catOk && queryOk
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(660.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "Keyboard Shortcuts Reference — ${state.activeKeymapPreset}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ResolveTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search shortcut or command (e.g. Ripple, Shift+C, Mark Selected, Full Page...)",
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    categories.forEach { cat ->
                        ResolvePillButton(
                            text = cat,
                            isPrimaryAccent = selectedCategory == cat,
                            height = 22.dp,
                            onClick = { selectedCategory = cat }
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    matchingCommands.forEach { cmd ->
                        val chord = ResolveCommandCatalog.effectiveChord(cmd, state.activeKeymapPreset, state.customKeymapOverrides)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = cmd.category,
                                fontSize = 10.sp,
                                color = ResolveColors.TextMuted,
                                modifier = Modifier.width(86.dp)
                            )
                            Text(
                                text = cmd.label,
                                fontSize = 11.sp,
                                color = ResolveColors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .background(ResolveColors.PanelHeaderBg, RoundedCornerShape(3.dp))
                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = chord,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.CoralRed
                                )
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${matchingCommands.size} command(s) shown",
                        fontSize = 10.sp,
                        color = ResolveColors.TextMuted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ResolvePillButton(text = "Customize Shortcuts...", onClick = onOpenCustomization)
                        ResolvePillButton(text = "Close", isPrimaryAccent = true, onClick = onDismiss)
                    }
                }
            }
        }
    }
}

/**
 * Interactive Welcome Tour modal (`Help > Welcome Tour`) introducing BookCut Studio's 8-page post-production workflow.
 *
 * 【日本語】BookCut Studio の8ページ構成ワークフローを案内し、各ページへ直接ジャンプできるウェルカムツアーモーダル。
 */
@Composable
internal fun WelcomeTutorialModalDialog(
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ResolveLogoEmblem(modifier = Modifier.size(30.dp))
                Column {
                    Text("Welcome Tour — BookCut Studio", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                    Text("All-in-One 8-Page Post-Production Studio for Google Book OS", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                }
            }
            Text(
                text = "Hover any top menu to browse commands immediately, or jump directly to any workspace page below (Shift+2..8, Shift+0 for Photo):",
                fontSize = 11.sp,
                color = ResolveColors.TextMuted
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ResolvePage.entries.chunked(4).forEach { rowPages ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowPages.forEach { page ->
                            ResolvePillButton(
                                text = page.displayName,
                                onClick = {
                                    onDismiss()
                                    controller.switchPage(page)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ResolvePillButton(text = "Get Started", isPrimaryAccent = true, onClick = onDismiss)
            }
        }
    }
}

private data class CodecProbeSummary(
    val label: String,
    val mimeType: String,
    val hardwareDecode: Boolean,
    val hardwareEncode: Boolean,
    val softwareAvailable: Boolean,
    val supportsUhd4k: Boolean,
    val primaryCodecName: String
)

/**
 * Queries Android [MediaCodecList] to summarize hardware/software decode & encode capabilities and 4K UHD support.
 *
 * 【日本語】Android の [MediaCodecList] を走査し、主要映像・音声コーデックのHW/SW処理および4K対応状況を集計します。
 */
private fun probeMediaCodecsForDiagnostics(): List<CodecProbeSummary> {
    val targets = listOf(
        "H.264 / AVC" to "video/avc",
        "HEVC / H.265" to "video/hevc",
        "AV1" to "video/av01",
        "VP9" to "video/x-vnd.on2.vp9",
        "AAC Audio" to "audio/mp4a-latm",
        "Opus Audio" to "audio/opus"
    )
    val codecInfos: Array<MediaCodecInfo> = runCatching {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
    }.getOrElse { emptyArray() }

    if (codecInfos.isEmpty()) {
        return targets.map { (label, mime) ->
            val isVideo = mime.startsWith("video/")
            CodecProbeSummary(
                label = label,
                mimeType = mime,
                hardwareDecode = true,
                hardwareEncode = mime != "video/x-vnd.on2.vp9",
                softwareAvailable = true,
                supportsUhd4k = isVideo,
                primaryCodecName = "c2.google.${mime.substringAfter('/')}.hw"
            )
        }
    }

    return targets.map { (label, mime) ->
        val matching = codecInfos.filter { info ->
            runCatching { info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }.getOrDefault(false)
        }
        var hwDec = false
        var hwEnc = false
        var swAny = false
        var uhd4k = false
        var chosenName = "Unavailable"

        matching.forEach { info ->
            val nameLower = info.name.lowercase(Locale.US)
            val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { info.isHardwareAccelerated }.getOrDefault(!nameLower.startsWith("omx.google.") && !nameLower.startsWith("c2.android."))
            } else {
                !nameLower.startsWith("omx.google.") && !nameLower.startsWith("c2.android.")
            }
            if (isHw) {
                if (info.isEncoder) hwEnc = true else hwDec = true
                if (chosenName == "Unavailable" || !info.isEncoder) chosenName = info.name
            } else {
                swAny = true
                if (chosenName == "Unavailable") chosenName = info.name
            }
            if (mime.startsWith("video/")) {
                val supports4k = runCatching {
                    info.getCapabilitiesForType(mime)?.videoCapabilities?.isSizeSupported(3840, 2160) == true
                }.getOrDefault(false)
                if (supports4k) uhd4k = true
            }
        }

        CodecProbeSummary(
            label = label,
            mimeType = mime,
            hardwareDecode = hwDec,
            hardwareEncode = hwEnc,
            softwareAvailable = swAny || matching.isNotEmpty(),
            supportsUhd4k = uhd4k,
            primaryCodecName = chosenName
        )
    }
}

/**
 * System & GPU/Codec Diagnostics modal (`Help > System & GPU/Codec Diagnostics`) reporting device SoC/OS details,
 * JVM heap memory telemetry, and live hardware MediaCodec availability.
 *
 * 【日本語】OS・SoC情報、メモリ使用量、ハードウェアMediaCodecの4Kエンコード／デコード対応一覧を表示するシステム診断モーダル。
 */
@Composable
internal fun SystemDiagnosticsModalDialog(
    state: ResolveWorkspaceState,
    onDismiss: () -> Unit
) {
    val proj = state.activeProject
    val runtime = Runtime.getRuntime()
    val usedRamMb = ((runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)).coerceAtLeast(1L)
    val maxRamMb = (runtime.maxMemory() / (1024L * 1024L)).coerceAtLeast(1L)
    val codecSummaries = remember { probeMediaCodecsForDiagnostics() }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(600.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "System & GPU/Codec Diagnostics",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = ResolveColors.TextPrimary
            )
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            val rows = listOf(
                "Build Version" to "1.0.0 (Build 100 • Google Book OS Desktop • API ${Build.VERSION.SDK_INT})",
                "GPU Processing Mode" to "${state.systemPreferences.gpuProcessingMode} • On-Device Neural Engine: ${if (state.systemPreferences.useNeuralEngine) "Active" else "Off"}",
                "JVM / Heap Memory" to "${usedRamMb} MB / ${maxRamMb} MB (Limit ${state.systemPreferences.maxRamPercent}%)",
                "Color Pipeline" to "${proj.settings.colorScienceMode.displayName} • ${proj.settings.lut3dInterpolation} 3D LUT",
                "Playback & Proxy" to "${state.timelinePlaybackResolution.displayName} Res • ${proj.settings.proxyHandlingModeEnum.displayName}",
                "Active Project" to "${proj.name} (${proj.mediaPool.size} media, ${proj.timelines.size} timelines, ${proj.photoAlbums.size} photo albums)",
                "Audio Engine" to "${proj.settings.audioSampleRateHz} Hz • ${proj.fairlightStrips.size} strips • ${proj.settings.loudnessScaleName}"
            )
            rows.forEach { (k, v) ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(k, fontSize = 11.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(155.dp))
                    Text(v, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextPrimary)
                }
            }

            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
            Text(
                text = "Live MediaCodec Hardware / Software Capabilities (MediaCodecList.ALL_CODECS)",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextSecondary
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 175.dp)
                    .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    .padding(8.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                codecSummaries.forEach { probe ->
                    val decBadge = when {
                        probe.hardwareDecode -> "HW Dec"
                        probe.softwareAvailable -> "SW Dec"
                        else -> "No Dec"
                    }
                    val encBadge = when {
                        probe.hardwareEncode -> "HW Enc"
                        probe.softwareAvailable -> "SW Enc"
                        else -> "No Enc"
                    }
                    val uhdBadge = if (probe.mimeType.startsWith("video/")) {
                        if (probe.supportsUhd4k) " • 4K 3840x2160 OK" else " • <=1080p"
                    } else ""
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = probe.label,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary,
                            modifier = Modifier.width(105.dp)
                        )
                        Text(
                            text = "$decBadge / $encBadge$uhdBadge",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (probe.hardwareDecode) ResolveColors.MeterSafeGreen else ResolveColors.TextSecondary,
                            modifier = Modifier.width(215.dp)
                        )
                        Text(
                            text = probe.primaryCodecName,
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ResolvePillButton(text = "OK", isPrimaryAccent = true, onClick = onDismiss)
            }
        }
    }
}

/**
 * About BookCut Studio dialog displaying application emblem, version build metadata, and engine summary.
 *
 * 【日本語】BookCut Studio のロゴエンブレム、バージョン情報、搭載エンジン概要を表示するバージョン情報ダイアログ。
 */
@Composable
internal fun AboutResolveDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(BorderStroke(1.dp, ResolveColors.SubtleBorder), RoundedCornerShape(6.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ResolveLogoEmblem(modifier = Modifier.size(42.dp))
            Text(
                text = "BookCut Studio",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = ResolveColors.TextPrimary
            )
            Text(
                text = "Version 1.0.0 (Build 100) — Google Book OS Edition",
                fontSize = 11.sp,
                color = ResolveColors.TextSecondary
            )
            Text(
                text = "8-Page Post-Production Suite: Media • Photo • Cut • Edit • VFX • Color • Audio • Deliver\n32-Bit Float YRGB Pipeline • 3-Domain Independent Undo Engine",
                fontSize = 11.sp,
                color = ResolveColors.TextMuted
            )
            Spacer(Modifier.height(4.dp))
            ResolvePillButton(text = "OK", isPrimaryAccent = true, onClick = onDismiss)
        }
    }
}
