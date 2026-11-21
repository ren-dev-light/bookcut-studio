/**
 * BookCut Studio — Deliver Video, Chapters-from-Markers, Audio & File Settings Tabs (`ui.deliver`).
 *
 * Houses the granular mastering configuration tabs inside Render Settings: `DeliverVideoSettingsTab`
 * (container, codec, resolution, frame rate, bitrate/quality, data levels, color space/gamma tags,
 * subtitle burn-in/sidecar/embedded track options), `DeliverChaptersFromMarkersSection` (MP4 `chpl`
 * chapters & YouTube timestamp `.chapters.txt`), `DeliverAudioSettingsTab` (PCM/AAC/MP3 codec, bit depth,
 * sample rate, bus/track stem routing, loudness normalization), and `DeliverFileSettingsTab`.
 *
 * 日本語:
 * BookCut Studio の Deliver 詳細設定タブ群（ビデオ・チャプター・オーディオ・ファイル設定）（`ui.deliver`）。
 * コンテナ／コーデック／解像度／フレームレート／ビットレート／色空間タグ／字幕出力方式を設定するビデオタブ、
 * タイムラインマーカーから MP4 チャプター（`chpl`）や YouTube タイムスタンプを生成するチャプター設定、
 * 音声コーデック／ビット深度／バス出力を設定するオーディオタブ、およびファイル名規則タブを収録しています。
 */
package io.github.bookcut.studio.ui.deliver

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.LocalResolveUiLang
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.ResolveInterchangeEngine
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Video mastering tab configuring format, codec, resolution, FPS, bitrate, color tags, and subtitle export mode.
 * 日本語: コンテナ形式・映像コーデック・解像度・FPS・ビットレート・色空間タグ・字幕出力方式を設定するビデオタブ。
 */
@Composable
internal fun DeliverVideoSettingsTab(
    project: ResolveProject,
    timeline: TimelineModel,
    fps: Double,
    settings: DeliverRenderSettings,
    dataBurnInTimecode: Boolean,
    onToggleBurnIn: (Boolean) -> Unit,
    controller: ResolveController
) {
    val isVertical = settings.height > settings.width
    val upperFormat = settings.format.trim().uppercase(Locale.US)
    val supportsChaptersContainer = upperFormat == "MP4" ||
        upperFormat.startsWith("QUICKTIME") ||
        upperFormat == "MOV" ||
        upperFormat.startsWith("MKV") ||
        upperFormat == "MATROSKA" ||
        upperFormat == "WEBM"

    val formatDisplay = when (settings.format) {
        "QuickTime" -> "QuickTime (.mov)"
        "AAC", "M4A" -> "AAC (.m4a)"
        "FCPXML" -> "AAF / FCPXML"
        "AAF" -> "AAF / FCPXML"
        "VTT", "WEBVTT" -> "WebVTT (.vtt)"
        else -> settings.format
    }

    val codecOptions = remember(settings.format) {
        val up = settings.format.uppercase(Locale.US)
        when {
            up.contains("PNG") -> listOf("PNG 8-bit", "PNG 16-bit")
            up.contains("TIFF") -> listOf("TIFF Uncompressed 8-bit", "TIFF Uncompressed 16-bit")
            up.contains("JPEG") || up.contains("JPG") -> listOf("JPEG")
            up.contains("DPX") -> listOf("DPX 10-bit RGB")
            up.contains("EXR") -> listOf("EXR 16-bit Half Float")
            up == "WAV" -> listOf("Linear PCM", "IEEE Float")
            up.startsWith("AAC") || up == "M4A" -> listOf("AAC")
            up.contains("FCPXML") || up == "AAF" -> listOf("XML", "EDL/AAF")
            up == "WEBM" -> listOf("VP9", "AV1")
            up.startsWith("MKV") || up == "MATROSKA" -> listOf("H.264", "H.265 / HEVC", "VP9", "AV1")
            else -> listOf(
                "H.264",
                "H.265 / HEVC",
                "VP9",
                "AV1",
                "Apple ProRes 422 HQ",
                "Apple ProRes 4444",
                "DNxHR HQX",
                "Uncompressed"
            )
        }
    }

    val supportsAlpha = remember(settings.format, settings.videoCodec) {
        val f = settings.format.uppercase(Locale.US)
        val c = settings.videoCodec.uppercase(Locale.US)
        f.contains("PNG") || f.contains("TIFF") || f.contains("EXR") ||
            c.contains("4444") || c.contains("UNCOMPRESSED") || c.contains("DNXHR")
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Format is always accessible at top so user can switch cleanly between video/audio/sequence/XML formats
        DeliverDropdownRow(
            label = "Format",
            current = formatDisplay,
            options = listOf(
                "MP4",
                "QuickTime (.mov)",
                "MKV",
                "WebM",
                "WAV",
                "AAC (.m4a)",
                "PNG Sequence",
                "TIFF Sequence",
                "JPEG Sequence",
                "DPX Sequence",
                "EXR Sequence",
                "AAF / FCPXML",
                "EDL",
                "SRT",
                "WebVTT (.vtt)"
            ),
            onSelect = { selected ->
                val canonicalFormat = when (selected) {
                    "QuickTime (.mov)" -> "QuickTime"
                    "AAC (.m4a)" -> "AAC"
                    "AAF / FCPXML" -> "FCPXML"
                    "WebVTT (.vtt)" -> "VTT"
                    else -> selected
                }
                val isAudioOnlyFmt = canonicalFormat == "WAV" || canonicalFormat == "AAC"
                mutateDeliverSettings(controller) { cur ->
                    val nextCodec = when (canonicalFormat) {
                        "PNG Sequence" -> "PNG 8-bit"
                        "TIFF Sequence" -> "TIFF Uncompressed 8-bit"
                        "JPEG Sequence" -> "JPEG"
                        "DPX Sequence" -> "DPX 10-bit RGB"
                        "EXR Sequence" -> "EXR 16-bit Half Float"
                        "WebM" -> "VP9"
                        "WAV" -> "Linear PCM"
                        "AAC" -> "AAC"
                        "FCPXML" -> "XML"
                        else -> if (cur.videoCodec in listOf(
                                "XML", "EDL/AAF", "Linear PCM", "AAC", "PNG 8-bit", "PNG 16-bit",
                                "TIFF Uncompressed 8-bit", "TIFF Uncompressed 16-bit", "JPEG",
                                "DPX 10-bit RGB", "EXR 16-bit Half Float"
                            )
                        ) {
                            "H.264"
                        } else {
                            cur.videoCodec
                        }
                    }
                    cur.copy(
                        preset = if (cur.preset.isTimelineMetadataExport && canonicalFormat != "FCPXML") {
                            DeliverPresetType.CUSTOM_EXPORT
                        } else cur.preset,
                        format = canonicalFormat,
                        videoCodec = nextCodec,
                        exportVideo = !isAudioOnlyFmt,
                        exportAudio = if (isAudioOnlyFmt) true else cur.exportAudio,
                        audioCodec = if (canonicalFormat == "WAV") "Linear PCM" else if (canonicalFormat == "AAC") "AAC" else cur.audioCodec
                    )
                }
            }
        )

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Checkbox(
                checked = settings.exportVideo,
                onCheckedChange = { ch -> mutateDeliverSettings(controller) { it.copy(exportVideo = ch) } },
                modifier = Modifier.size(16.dp),
                colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
            )
            Text(
                text = rStr("Export Video", "ビデオを書き出し"),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = ResolveColors.TextPrimary
            )
        }

        if (settings.exportVideo) {
            DeliverDropdownRow(
                label = "Codec",
                current = settings.videoCodec,
                options = codecOptions,
                onSelect = { cdc ->
                    val normalizedCodec = if (cdc == "H.265 / HEVC") "H.265" else cdc
                    mutateDeliverSettings(controller) { it.copy(videoCodec = normalizedCodec) }
                }
            )

            // Render at Source Resolution (especially useful in Individual Clips mode)
            Row(
                modifier = Modifier.padding(start = 82.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Checkbox(
                    checked = settings.renderAtSourceResolution,
                    onCheckedChange = { srcRes ->
                        mutateDeliverSettings(controller) { it.copy(renderAtSourceResolution = srcRes) }
                    },
                    modifier = Modifier.size(15.dp)
                )
                Text("Render at source resolution", fontSize = 10.sp, color = ResolveColors.TextSecondary)
            }

            if (!settings.renderAtSourceResolution) {
                DeliverDropdownRow(
                    label = "Resolution",
                    current = "${settings.width} x ${settings.height}",
                    options = listOf(
                        "1920 x 1080 HD",
                        "3840 x 2160 Ultra HD",
                        "1280 x 720 HD",
                        "1080 x 1920 Vertical",
                        "2160 x 3840 Vertical 4K"
                    ),
                    onSelect = { res ->
                        val nums = Regex("\\d+").findAll(res).mapNotNull { it.value.toIntOrNull() }.toList()
                        mutateDeliverSettings(controller) {
                            it.copy(
                                width = nums.getOrElse(0) { 1920 },
                                height = nums.getOrElse(1) { 1080 }
                            )
                        }
                    }
                )

                Row(
                    modifier = Modifier.padding(start = 82.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Checkbox(
                        checked = isVertical,
                        onCheckedChange = { makeVert ->
                            mutateDeliverSettings(controller) { cur ->
                                val longSide = max(cur.width, cur.height)
                                val shortSide = min(cur.width, cur.height)
                                if (makeVert) cur.copy(width = shortSide, height = longSide)
                                else cur.copy(width = longSide, height = shortSide)
                            }
                        },
                        modifier = Modifier.size(15.dp)
                    )
                    Text("Use vertical resolution", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                }
            }

            val safeSettingFps = settings.frameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            DeliverDropdownRow(
                label = "Frame rate",
                current = if (safeSettingFps % 1.0 == 0.0) "${safeSettingFps.toInt()}" else "$safeSettingFps",
                options = listOf("23.976", "24", "25", "29.97", "30", "50", "59.94", "60"),
                onSelect = { fr ->
                    mutateDeliverSettings(controller) { it.copy(frameRate = fr.toDoubleOrNull() ?: 24.0) }
                }
            )

            // Chapters from Markers control directly under Frame rate
            if (supportsChaptersContainer) {
                DeliverChaptersFromMarkersSection(
                    timeline = timeline,
                    fps = fps,
                    settings = settings,
                    controller = controller
                )
            }

            // Quality: Automatic (Best/High/Medium) vs Restrict to (Kb/s)
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Quality", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(74.dp))
                DeliverRadioOption(
                    label = "Automatic",
                    selected = settings.automaticQuality,
                    onClick = { mutateDeliverSettings(controller) { it.copy(automaticQuality = true) } }
                )
                DeliverRadioOption(
                    label = "Restrict to",
                    selected = !settings.automaticQuality,
                    onClick = { mutateDeliverSettings(controller) { it.copy(automaticQuality = false) } }
                )
            }

            if (settings.automaticQuality) {
                DeliverDropdownRow(
                    label = "Quality Tier",
                    current = settings.qualityTier,
                    options = listOf("Best", "High", "Medium", "Least"),
                    onSelect = { tier ->
                        val tierKbps = when (tier) {
                            "Best" -> 28_000
                            "High" -> 16_000
                            "Medium" -> 10_000
                            else -> 5_000
                        }
                        mutateDeliverSettings(controller) {
                            it.copy(qualityTier = tier, qualityBitrateKbps = tierKbps)
                        }
                    }
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Limit", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(80.dp))
                    ResolveTextField(
                        value = settings.qualityBitrateKbps.toString(),
                        onValueChange = { txt ->
                            val parsed = txt.filter { it.isDigit() }.take(7).toIntOrNull()
                            if (parsed != null) {
                                mutateDeliverSettings(controller) {
                                    it.copy(qualityBitrateKbps = parsed.coerceIn(500, 500_000))
                                }
                            }
                        },
                        monospace = true,
                        modifier = Modifier.weight(1f)
                    )
                    Text("Kb/s", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                }
                val safeBitrateMbps = ((settings.qualityBitrateKbps / 1000f).takeIf { it.isFinite() } ?: 16f).coerceIn(1f, 160f)
                ResolveParameterSlider(
                    label = "Bitrate Mb/s",
                    value = safeBitrateMbps,
                    valueRange = 1f..160f,
                    onValueChange = { mbps ->
                        if (mbps.isFinite()) {
                            val kbps = (mbps * 1000f).roundToInt().coerceIn(500, 500_000)
                            mutateDeliverSettings(controller) { it.copy(qualityBitrateKbps = kbps) }
                        }
                    },
                    defaultValue = 16f,
                    decimals = 1
                )
            }

            // Keyframe Interval (GOP)
            ResolveParameterSlider(
                label = "Keyframes (f)",
                value = settings.keyframeIntervalFrames.coerceIn(1, 240).toFloat(),
                valueRange = 1f..240f,
                onValueChange = { kf ->
                    mutateDeliverSettings(controller) {
                        it.copy(keyframeIntervalFrames = kf.roundToInt().coerceIn(1, 240))
                    }
                },
                defaultValue = 24f,
                decimals = 0
            )

            // Export Alpha (ProRes 4444 / Uncompressed / DNxHR / PNG / TIFF / EXR)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = settings.exportAlpha && supportsAlpha,
                    enabled = supportsAlpha,
                    onCheckedChange = { alpha ->
                        mutateDeliverSettings(controller) { it.copy(exportAlpha = alpha) }
                    },
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = if (supportsAlpha) "Export Alpha" else "Export Alpha (ProRes 4444 / PNG / TIFF / EXR)",
                    fontSize = 10.sp,
                    color = if (supportsAlpha) ResolveColors.TextPrimary else ResolveColors.TextDisabled
                )
            }
            if (settings.exportAlpha && supportsAlpha) {
                DeliverDropdownRow(
                    label = "Alpha Mode",
                    current = settings.alphaMode,
                    options = listOf("Straight", "Premultiplied"),
                    onSelect = { mode -> mutateDeliverSettings(controller) { it.copy(alphaMode = mode) } }
                )
            }

            // Subtitle Settings (placed above Advanced Settings and auto-expanded when timeline has subtitles)
            val hasTimelineSubtitleClips = remember(timeline.clips) {
                timeline.clips.any { it.trackType == TrackType.SUBTITLE }
            }
            key(hasTimelineSubtitleClips) {
                ResolveInspectorSection(
                    title = rStr("Subtitle Settings", "字幕設定"),
                    enabled = settings.exportSubtitle,
                    onToggleEnabled = { en -> mutateDeliverSettings(controller) { it.copy(exportSubtitle = en) } },
                    initiallyExpanded = hasTimelineSubtitleClips || settings.exportSubtitle
                ) {
                    DeliverCheckOptionRow(
                        label = rStr("Export Subtitle", "字幕を書き出し"),
                        checked = settings.exportSubtitle,
                        onCheckedChange = { en -> mutateDeliverSettings(controller) { it.copy(exportSubtitle = en) } }
                    )
                    if (settings.exportSubtitle) {
                        val effectiveSubMode = if (
                            !settings.renderSingleClip &&
                            settings.subtitleMode.contains("Burn", ignoreCase = true)
                        ) {
                            "As separate SRT file"
                        } else {
                            settings.subtitleMode
                        }
                        DeliverDropdownRow(
                            label = rStr("Format", "フォーマット"),
                            current = effectiveSubMode,
                            options = listOf(
                                "Burn into video",
                                "As separate SRT file",
                                "As separate VTT file",
                                "Embedded captions"
                            ),
                            disabledOptions = if (!settings.renderSingleClip) setOf("Burn into video") else emptySet(),
                            onSelect = { m ->
                                if (settings.renderSingleClip || !m.contains("Burn", ignoreCase = true)) {
                                    mutateDeliverSettings(controller) { it.copy(subtitleMode = m) }
                                }
                            }
                        )
                        if (!settings.renderSingleClip) {
                            Text(
                                text = rStr(
                                    "Burn into video is disabled in Individual Clips mode (exports per-clip sidecar .srt/.vtt).",
                                    "個別クリップ書き出し時は「映像に焼き込み」は無効です（クリップ別の .srt/.vtt を出力）"
                                ),
                                fontSize = 9.sp,
                                color = ResolveColors.TextDisabled
                            )
                        }
                    }
                }
            }

            // Collapsible Advanced Settings
            ResolveInspectorSection(
                title = rStr("Advanced Settings", "詳細設定"),
                initiallyExpanded = false
            ) {
                val dataLevelDisplay = when {
                    settings.dataLevels.startsWith("Video", ignoreCase = true) -> "Video (16-235)"
                    settings.dataLevels.startsWith("Full", ignoreCase = true) -> "Full (0-255)"
                    else -> "Auto"
                }
                DeliverDropdownRow(
                    label = "Data Levels",
                    current = dataLevelDisplay,
                    options = listOf("Auto", "Video (16-235)", "Full (0-255)"),
                    onSelect = { sel ->
                        val canonical = when {
                            sel.startsWith("Video") -> "Video"
                            sel.startsWith("Full") -> "Full"
                            else -> "Auto"
                        }
                        mutateDeliverSettings(controller) { it.copy(dataLevels = canonical) }
                    }
                )
                DeliverDropdownRow(
                    label = "Color Space",
                    current = settings.outputColorSpaceTag.ifBlank { "Same as Project" },
                    options = listOf("Same as Project", "Rec.709", "Rec.2020", "sRGB", "P3-D65"),
                    onSelect = { cs ->
                        mutateDeliverSettings(controller) { it.copy(outputColorSpaceTag = cs) }
                    }
                )
                DeliverDropdownRow(
                    label = "Gamma Tag",
                    current = settings.outputGammaTag.ifBlank { "Same as Project" },
                    options = listOf("Same as Project", "Gamma 2.4", "Rec.709-A", "sRGB", "ST2084 (PQ)", "HLG"),
                    onSelect = { gt ->
                        mutateDeliverSettings(controller) { it.copy(outputGammaTag = gt) }
                    }
                )
                DeliverDropdownRow(
                    label = "Flat Pass",
                    current = settings.flatPassMode.ifBlank { "Off" },
                    options = listOf("Off", "With Clip Settings", "Always On"),
                    onSelect = { fp ->
                        mutateDeliverSettings(controller) { it.copy(flatPassMode = fp) }
                    }
                )

                DeliverCheckOptionRow(
                    label = "Use render cached images",
                    checked = settings.useRenderCachedImages,
                    onCheckedChange = { cached ->
                        mutateDeliverSettings(controller) { it.copy(useRenderCachedImages = cached) }
                    }
                )
                DeliverCheckOptionRow(
                    label = "Use Proxy Media",
                    checked = settings.useProxyMedia,
                    onCheckedChange = { useProxy ->
                        mutateDeliverSettings(controller) { it.copy(useProxyMedia = useProxy) }
                    }
                )
                DeliverCheckOptionRow(
                    label = "Use Optimized Media",
                    checked = settings.useOptimizedMedia,
                    onCheckedChange = { useOpt ->
                        mutateDeliverSettings(controller) { it.copy(useOptimizedMedia = useOpt) }
                    }
                )
                DeliverCheckOptionRow(
                    label = "Force sizing to highest quality",
                    checked = settings.forceSizingHighestQuality,
                    onCheckedChange = { hi ->
                        mutateDeliverSettings(controller) { it.copy(forceSizingHighestQuality = hi) }
                    }
                )
                DeliverCheckOptionRow(
                    label = "Force debayer to highest quality",
                    checked = settings.forceDebayerHighestQuality,
                    onCheckedChange = { hi ->
                        mutateDeliverSettings(controller) { it.copy(forceDebayerHighestQuality = hi) }
                    }
                )

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                DeliverDropdownRow(
                    label = "Data Burn-In",
                    current = settings.dataBurnInMode,
                    options = listOf("Same as Project", "None", "Custom"),
                    onSelect = { m -> mutateDeliverSettings(controller) { it.copy(dataBurnInMode = m) } }
                )
                if (settings.dataBurnInMode != "None") {
                    val isCustomBurnInMode = settings.dataBurnInMode.equals("Custom", ignoreCase = true)
                    DeliverCheckOptionRow(
                        label = "Burn-In Record Timecode",
                        checked = if (isCustomBurnInMode) settings.dataBurnInTimecode else (dataBurnInTimecode || settings.dataBurnInTimecode),
                        onCheckedChange = onToggleBurnIn
                    )
                    DeliverCheckOptionRow(
                        label = "Burn-In Clip Name",
                        checked = settings.dataBurnInClipName,
                        onCheckedChange = { en ->
                            mutateDeliverSettings(controller) { it.copy(dataBurnInClipName = en) }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Marker-to-Chapter export section configuring color-filtered MP4 `chpl` chapters and YouTube timestamp files.
 * 日本語: タイムラインマーカーから MP4 チャプター（`chpl`）および YouTube タイムスタンプを生成する設定セクション。
 */
@Composable
internal fun DeliverChaptersFromMarkersSection(
    timeline: TimelineModel,
    fps: Double,
    settings: DeliverRenderSettings,
    controller: ResolveController
) {
    val context = LocalContext.current
    val isJa = LocalResolveUiLang.current.isJa
    var colorDropdownOpen by remember { mutableStateOf(false) }

    val exportStartFrame = remember(timeline.markInFrame, settings.renderEntireTimeline) {
        if (!settings.renderEntireTimeline && timeline.markInFrame != null) {
            timeline.markInFrame.coerceAtLeast(0L)
        } else {
            0L
        }
    }
    val exportEndFrameExclusive = remember(
        timeline.durationFrames,
        timeline.clips,
        timeline.markOutFrame,
        settings.renderEntireTimeline,
        exportStartFrame
    ) {
        val totalTimelineFrames = timeline.clips.maxOfOrNull { it.recordEndFrame }?.coerceAtLeast(1L)
            ?: timeline.durationFrames.coerceAtLeast(1L)
        when {
            settings.renderEntireTimeline || timeline.markOutFrame == null -> maxOf(totalTimelineFrames, exportStartFrame + 1L)
            timeline.markOutFrame >= exportStartFrame -> maxOf(timeline.markOutFrame, exportStartFrame + 1L)
            else -> maxOf(totalTimelineFrames, exportStartFrame + 1L)
        }
    }
    // Always use timeline FPS (never output settings.frameRate) because marker frameIds live in timeline frames!
    val timelineFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0

    val matchingMarkers = remember(
        timeline.markers,
        exportStartFrame,
        exportEndFrameExclusive,
        settings.chapterMarkerColor
    ) {
        DeliverRenderEngine.filterChapterMarkers(
            timeline = timeline,
            startFrame = exportStartFrame,
            endFrameExclusive = exportEndFrameExclusive,
            markerColorFilter = settings.chapterMarkerColor
        )
    }

    val hasExplicitStartMarker = remember(matchingMarkers, exportStartFrame, timelineFps) {
        matchingMarkers.firstOrNull()?.let { first ->
            val relSec = ((first.frameId - exportStartFrame).coerceAtLeast(0L).toDouble() / timelineFps).toLong()
            relSec == 0L
        } == true
    }

    val chaptersText = remember(
        timeline.markers,
        exportStartFrame,
        exportEndFrameExclusive,
        timelineFps,
        settings.chapterMarkerColor
    ) {
        DeliverRenderEngine.formatYouTubeChaptersText(
            timeline = timeline,
            startFrame = exportStartFrame,
            endFrameExclusive = exportEndFrameExclusive,
            fps = timelineFps,
            markerColorFilter = settings.chapterMarkerColor
        )
    }
    val chapterLines = remember(chaptersText) {
        if (chaptersText.isBlank()) emptyList() else chaptersText.lines()
    }

    val markerColorOptions = listOf("Blue", "Cyan", "Green", "Yellow", "Red", "Pink", "Purple", "All")
    val activeColorName = settings.chapterMarkerColor.ifBlank { "Blue" }
    val swatchColor = when (activeColorName.lowercase(Locale.US)) {
        "blue" -> Color(0xFF3A82F6)
        "cyan" -> Color(0xFF18B5D8)
        "green" -> Color(0xFF27AE60)
        "yellow" -> Color(0xFFF1C40F)
        "red" -> Color(0xFFE64B3D)
        "pink" -> Color(0xFFFF5E9C)
        "purple" -> Color(0xFF8E44AD)
        else -> ResolveColors.FairlightEqCyan
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Inline Video tab row: `[ ] Chapters from Markers   [● Blue v]`
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Checkbox(
                    checked = settings.chaptersFromMarkers,
                    onCheckedChange = { en ->
                        mutateDeliverSettings(controller) { it.copy(chaptersFromMarkers = en) }
                    },
                    modifier = Modifier.size(15.dp),
                    colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                )
                Text(
                    text = rStr("Chapters from Markers", "マーカーからチャプターを作成"),
                    fontSize = 10.sp,
                    color = ResolveColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box {
                Row(
                    modifier = Modifier
                        .width(106.dp)
                        .height(24.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { colorDropdownOpen = true }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(0.5.dp, Color(0x66FFFFFF), CircleShape)
                        )
                        Text(
                            text = rAuto(activeColorName),
                            fontSize = 10.sp,
                            color = ResolveColors.TextPrimary,
                            maxLines = 1
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = null,
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                }
                DropdownMenu(
                    expanded = colorDropdownOpen,
                    onDismissRequest = { colorDropdownOpen = false },
                    containerColor = ResolveColors.PanelHeaderBg
                ) {
                    markerColorOptions.forEach { col ->
                        DropdownMenuItem(
                            text = {
                                Text(rAuto(col), fontSize = 11.sp, color = ResolveColors.TextPrimary)
                            },
                            onClick = {
                                mutateDeliverSettings(controller) { it.copy(chapterMarkerColor = col) }
                                colorDropdownOpen = false
                            }
                        )
                    }
                }
            }
        }

        if (settings.chaptersFromMarkers) {
            if (!hasExplicitStartMarker) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0x2EF39C12))
                        .border(0.6.dp, Color(0xAAFFB74D), RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = Color(0xFFFFB74D),
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = rStr(
                            "No 00:00 marker at start — '00:00 Intro' auto-prepended on export.",
                            "先頭 00:00 にマーカーがないため書き出し時に「00:00 Intro」を自動補完します。"
                        ),
                        fontSize = 9.sp,
                        color = Color(0xFFFFCA7A),
                        modifier = Modifier.weight(1f)
                    )
                    ResolvePillButton(
                        text = rStr("+ Add 00:00 Marker", "+ 00:00 追加"),
                        height = 21.dp,
                        onClick = {
                            val targetColor = if (activeColorName.equals("All", ignoreCase = true)) "Blue" else activeColorName
                            val tlId = timeline.id
                            controller.mutateProject(null, "Added 00:00 Intro Chapter Marker") { proj ->
                                proj.copy(
                                    timelines = proj.timelines.map { tl ->
                                        if (tl.id == tlId) {
                                            val filtered = tl.markers.filterNot { it.frameId == exportStartFrame }
                                            tl.copy(
                                                markers = (filtered + MarkerModel(
                                                    frameId = exportStartFrame,
                                                    color = targetColor,
                                                    name = "Intro"
                                                )).sortedBy { it.frameId }
                                            )
                                        } else tl
                                    }
                                )
                            }
                        }
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(ResolveColors.InputFieldBg)
                    .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (chapterLines.isEmpty()) {
                            rStr("Detected Chapters (0)", "検出されたチャプター (0件)")
                        } else {
                            rStr(
                                "Detected Chapters (${chapterLines.size})",
                                "検出されたチャプター (${chapterLines.size}件)"
                            )
                        },
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextSecondary
                    )
                    Text(
                        text = "chpl + .chapters.txt",
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.FairlightEqCyan
                    )
                }

                if (chapterLines.isEmpty()) {
                    Text(
                        text = rStr(
                            "No matching $activeColorName timeline markers in export range. Press M on the timeline to add chapter markers.",
                            "書き出し範囲内に一致するタイムラインマーカー（$activeColorName）がありません。タイムライン上で M キーを押して追加できます。"
                        ),
                        fontSize = 9.sp,
                        color = ResolveColors.TextMuted
                    )
                } else {
                    val prependedSyntheticZero = !hasExplicitStartMarker && matchingMarkers.isNotEmpty()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 116.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        chapterLines.forEachIndexed { idx, line ->
                            val markerFrame = when {
                                prependedSyntheticZero && idx == 0 -> exportStartFrame
                                prependedSyntheticZero -> matchingMarkers.getOrNull(idx - 1)?.frameId
                                else -> matchingMarkers.getOrNull(idx)?.frameId
                            }
                            Text(
                                text = line,
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(2.dp))
                                    .clickable(enabled = markerFrame != null) {
                                        if (markerFrame != null) {
                                            controller.seekTimelineFrame(markerFrame)
                                        }
                                    }
                                    .padding(vertical = 1.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ResolvePillButton(
                    text = rStr("Copy YouTube Chapters", "YouTubeチャプターをコピー"),
                    isPrimaryAccent = chapterLines.isNotEmpty(),
                    enabled = chapterLines.isNotEmpty(),
                    height = 25.dp,
                    onClick = {
                        val clipboard = runCatching {
                            context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        }.getOrNull()
                        runCatching {
                            clipboard?.setPrimaryClip(ClipData.newPlainText("YouTube Chapters", chaptersText))
                        }
                        val confirmMsg = if (isJa) {
                            "YouTubeチャプター（${chapterLines.size}件）をクリップボードにコピーしました"
                        } else {
                            "Copied ${chapterLines.size} YouTube chapters to clipboard"
                        }
                        runCatching {
                            Toast.makeText(context, confirmMsg, Toast.LENGTH_SHORT).show()
                        }
                        controller.updateUi { it.copy(statusBannerMessage = confirmMsg) }
                    }
                )
            }
        }
    }
}

/**
 * Audio mastering tab configuring codec (`Linear PCM`, `AAC`, `MP3`), sample rate, bit depth, bus stems, and loudness target.
 * 日本語: 音声コーデック・サンプルレート・ビット深度・出力バス／ステム・ラウドネス正規化を設定するオーディオタブ。
 */
@Composable
internal fun DeliverAudioSettingsTab(
    timeline: TimelineModel,
    settings: DeliverRenderSettings,
    controller: ResolveController
) {
    val audioTrackOptions = remember(timeline.tracks) {
        val trackItems = timeline.tracks
            .filter { it.type == TrackType.AUDIO }
            .sortedBy { it.index }
            .map { "Timeline Track ${it.index}" }
        listOf("Bus 1 (Main)", "All Timeline Tracks") + trackItems.ifEmpty { listOf("Timeline Track 1") }
    }

    val bitDepthLabel = when (settings.audioBitDepth) {
        32 -> "32-bit Float"
        24 -> "24-bit"
        else -> "16-bit"
    }

    val sampleRateLabel = when (settings.audioSampleRate) {
        44100 -> "44.1 kHz (44100)"
        96000 -> "96 kHz (96000)"
        else -> "48 kHz (48000)"
    }

    val normStandardLabel = when {
        abs(settings.normalizeTargetLufs - (-14.0)) < 0.25 -> "YouTube / Spotify (-14 LUFS)"
        abs(settings.normalizeTargetLufs - (-23.0)) < 0.25 -> "EBU R128 (-23 LUFS)"
        abs(settings.normalizeTargetLufs - (-24.0)) < 0.25 -> "ITU-R BS.1770-4 / ATSC (-24 LUFS)"
        abs(settings.normalizeTargetLufs - (-27.0)) < 0.25 -> "Streaming Cinema (-27 LUFS)"
        else -> "Custom (${"%.1f".format(Locale.US, settings.normalizeTargetLufs)} LUFS)"
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Checkbox(
                checked = settings.exportAudio,
                onCheckedChange = { ch -> mutateDeliverSettings(controller) { it.copy(exportAudio = ch) } },
                modifier = Modifier.size(16.dp),
                colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
            )
            Text(
                text = rStr("Export Audio", "オーディオを書き出し"),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = ResolveColors.TextPrimary
            )
        }

        if (settings.exportAudio) {
            DeliverDropdownRow(
                label = "Codec",
                current = if (settings.audioCodec == "Linear PCM") "Linear PCM (WAV)" else settings.audioCodec,
                options = listOf("AAC", "Linear PCM (WAV)"),
                onSelect = { c ->
                    val canonical = if (c.startsWith("Linear PCM")) "Linear PCM" else "AAC"
                    mutateDeliverSettings(controller) { cur ->
                        val nextFormat = if (!cur.exportVideo) {
                            if (canonical == "AAC") "M4A" else "WAV"
                        } else {
                            cur.format
                        }
                        val nextBitDepth = if (!cur.exportVideo && canonical == "AAC" && cur.audioBitDepth > 16) {
                            16
                        } else {
                            cur.audioBitDepth
                        }
                        cur.copy(
                            audioCodec = canonical,
                            format = nextFormat,
                            audioBitDepth = nextBitDepth
                        )
                    }
                }
            )
            DeliverDropdownRow(
                label = "Sample Rate",
                current = sampleRateLabel,
                options = listOf("44.1 kHz (44100)", "48 kHz (48000)", "96 kHz (96000)"),
                onSelect = { sr ->
                    val hz = when {
                        sr.contains("44100") -> 44100
                        sr.contains("96000") -> 96000
                        else -> 48000
                    }
                    mutateDeliverSettings(controller) { it.copy(audioSampleRate = hz) }
                }
            )
            DeliverDropdownRow(
                label = "Bit Depth",
                current = bitDepthLabel,
                options = listOf("16-bit", "24-bit", "32-bit Float"),
                onSelect = { bd ->
                    val depth = when {
                        bd.startsWith("32") -> 32
                        bd.startsWith("24") -> 24
                        else -> 16
                    }
                    mutateDeliverSettings(controller) {
                        val switchToPcm = depth >= 24 && it.audioCodec == "AAC" && !it.exportVideo
                        it.copy(
                            audioBitDepth = depth,
                            audioCodec = if (switchToPcm) "Linear PCM" else it.audioCodec,
                            format = if (switchToPcm) "WAV" else it.format
                        )
                    }
                }
            )
            DeliverDropdownRow(
                label = "Output Track",
                current = settings.outputAudioSource,
                options = audioTrackOptions,
                onSelect = { src -> mutateDeliverSettings(controller) { it.copy(outputAudioSource = src) } }
            )

            DeliverCheckOptionRow(
                label = "Render one track per channel (_L / _R)",
                checked = settings.renderOneTrackPerChannel,
                onCheckedChange = { split ->
                    mutateDeliverSettings(controller) { it.copy(renderOneTrackPerChannel = split) }
                }
            )

            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            ResolveInspectorSection(
                title = "Audio Normalization",
                enabled = settings.normalizeAudioOnExport,
                onToggleEnabled = { en -> mutateDeliverSettings(controller) { it.copy(normalizeAudioOnExport = en) } },
                initiallyExpanded = true
            ) {
                DeliverCheckOptionRow(
                    label = "Normalize Audio on Export (-1.0 dBTP ceiling)",
                    checked = settings.normalizeAudioOnExport,
                    onCheckedChange = { en ->
                        mutateDeliverSettings(controller) { it.copy(normalizeAudioOnExport = en) }
                    }
                )
                if (settings.normalizeAudioOnExport) {
                    DeliverDropdownRow(
                        label = "Standard",
                        current = normStandardLabel,
                        options = listOf(
                            "YouTube / Spotify (-14 LUFS)",
                            "EBU R128 (-23 LUFS)",
                            "ITU-R BS.1770-4 / ATSC (-24 LUFS)",
                            "Streaming Cinema (-27 LUFS)"
                        ),
                        onSelect = { std ->
                            val target = when {
                                std.contains("-14") -> -14.0
                                std.contains("-23") -> -23.0
                                std.contains("-24") -> -24.0
                                std.contains("-27") -> -27.0
                                else -> -14.0
                            }
                            mutateDeliverSettings(controller) { it.copy(normalizeTargetLufs = target) }
                        }
                    )
                    ResolveParameterSlider(
                        label = "Target LUFS",
                        value = settings.normalizeTargetLufs.toFloat().coerceIn(-36f, -6f),
                        valueRange = -36f..-6f,
                        onValueChange = { v ->
                            mutateDeliverSettings(controller) {
                                it.copy(normalizeTargetLufs = v.toDouble().coerceIn(-36.0, -6.0))
                            }
                        },
                        defaultValue = -14f,
                        decimals = 1
                    )
                }
            }
        }
    }
}

/**
 * File naming & folder structure tab supporting custom `%Token` templates, source-name preservation, and digit suffixes.
 * 日本語: `%TimelineName` 等のトークン命名規則・元ファイル名維持・連番桁数などを設定するファイルタブ。
 */
@Composable
internal fun DeliverFileSettingsTab(
    project: ResolveProject,
    timeline: TimelineModel,
    previewClip: TimelineClip?,
    previewMedia: MediaPoolItem?,
    settings: DeliverRenderSettings,
    fps: Double,
    controller: ResolveController
) {
    val renderSpeedLabel = when {
        settings.renderSpeedLimitPercent >= 100 -> "Maximum"
        settings.renderSpeedLimitPercent >= 75 -> "75%"
        settings.renderSpeedLimitPercent >= 50 -> "50%"
        else -> "25%"
    }

    val namingMode = when {
        settings.useSourceName -> "Source name"
        settings.useTimelineNameToken -> "Timeline name"
        else -> "Custom name"
    }

    val rawTemplateForPreview = when {
        settings.useSourceName -> "%Source Name"
        settings.useTimelineNameToken -> "%Timeline Name"
        else -> settings.customFileName.ifBlank { "%TimelineName" }
    }

    val resolvedPreviewStem = remember(
        rawTemplateForPreview,
        settings.filePrefix,
        settings.fileSuffix,
        settings.filenameDigits,
        settings.width,
        settings.height,
        settings.frameRate,
        settings.videoCodec,
        project.name,
        timeline.name,
        timeline.startTimecode,
        previewClip,
        previewMedia
    ) {
        val normalized = "${settings.filePrefix}${rawTemplateForPreview}${settings.fileSuffix}"
            .replace("%TimelineName", "%Timeline Name", ignoreCase = true)
            .replace("%ProjectName", "%Project Name", ignoreCase = true)
            .replace("%ClipName", "%Clip Name", ignoreCase = true)
            .replace("%SourceName", "%Source Name", ignoreCase = true)
            .replace("%ClipNumber", "%Clip Number", ignoreCase = true)
            .replace("%FrameRate", "%Frame Rate", ignoreCase = true)
            .replace("%FPS", "%Frame Rate", ignoreCase = true)
            .replace("%ReelName", "%Reel Name", ignoreCase = true)
            .replace("%VersionName", "%Version Name", ignoreCase = true)
            .replace(Regex("(?i)%Version(?!\\s*Name)"), "%Version Name")
        ResolveInterchangeEngine.resolveDeliverFilenameTokens(
            rawTemplate = normalized,
            project = project,
            timeline = timeline,
            clip = previewClip,
            mediaItem = previewMedia,
            clipIndexOneBased = 1,
            width = settings.width,
            height = settings.height,
            fps = settings.frameRate.takeIf { it.isFinite() && it > 0.0 } ?: fps,
            codec = settings.videoCodec,
            filenameDigits = settings.filenameDigits.coerceIn(3, 8)
        )
    }
    val previewExt = extensionForFormat(
        format = settings.format,
        preset = settings.preset,
        videoCodec = settings.videoCodec,
        exportVideo = settings.exportVideo,
        audioCodec = settings.audioCodec
    )
    val subPathPrefix = if (settings.fileSubfolder.isNotBlank()) "${settings.fileSubfolder.trim('/')}/" else ""

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DeliverDropdownRow(
            label = "Filename uses",
            current = namingMode,
            options = listOf("Custom name", "Source name", "Timeline name"),
            onSelect = { mode ->
                mutateDeliverSettings(controller) { cur ->
                    when (mode) {
                        "Source name" -> cur.copy(useSourceName = true, useTimelineNameToken = false)
                        "Timeline name" -> cur.copy(useSourceName = false, useTimelineNameToken = true)
                        else -> cur.copy(
                            useSourceName = false,
                            useTimelineNameToken = false,
                            customFileName = if (cur.customFileName.isBlank()) "%TimelineName" else cur.customFileName
                        )
                    }
                }
            }
        )

        if (!settings.useSourceName && !settings.useTimelineNameToken) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Custom name", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(80.dp))
                ResolveTextField(
                    value = settings.customFileName,
                    onValueChange = { nm -> mutateDeliverSettings(controller) { it.copy(customFileName = nm) } },
                    placeholder = "%TimelineName_%Resolution",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Clickable `%` Metadata Variable Chips
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Insert % Metadata Variable:", fontSize = 9.sp, color = ResolveColors.TextMuted)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FILENAME_TOKEN_CHIPS.forEach { (token, _) ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(ResolveColors.TokenChipBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(10.dp))
                            .clickable {
                                mutateDeliverSettings(controller) { cur ->
                                    val base = if (cur.useTimelineNameToken || cur.useSourceName) "" else cur.customFileName
                                    val sep = if (base.isEmpty() || base.endsWith("_") || base.endsWith("-")) "" else "_"
                                    cur.copy(
                                        useTimelineNameToken = false,
                                        useSourceName = false,
                                        customFileName = "$base$sep$token"
                                    )
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = token,
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextPrimary
                        )
                    }
                }
            }
        }

        // Live Resolved Filename Preview Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(ResolveColors.SubToolbarBg)
                .border(0.6.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text("Resolved Filename Preview", fontSize = 8.sp, color = ResolveColors.TextMuted)
            Text(
                text = "$subPathPrefix$resolvedPreviewStem.$previewExt",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = ResolveColors.FairlightEqCyan,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Prefix / Suffix", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(80.dp))
            ResolveTextField(
                value = settings.filePrefix,
                onValueChange = { p -> mutateDeliverSettings(controller) { it.copy(filePrefix = p) } },
                placeholder = "Prefix_",
                modifier = Modifier.weight(1f)
            )
            ResolveTextField(
                value = settings.fileSuffix,
                onValueChange = { s -> mutateDeliverSettings(controller) { it.copy(fileSuffix = s) } },
                placeholder = "_Suffix",
                modifier = Modifier.weight(1f)
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Subfolder", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(80.dp))
            ResolveTextField(
                value = settings.fileSubfolder,
                onValueChange = { sub -> mutateDeliverSettings(controller) { it.copy(fileSubfolder = sub) } },
                placeholder = "Optional subfolder",
                modifier = Modifier.weight(1f)
            )
        }

        DeliverCheckOptionRow(
            label = "Use unique filenames",
            checked = settings.useUniqueFilenames,
            onCheckedChange = { uniq -> mutateDeliverSettings(controller) { it.copy(useUniqueFilenames = uniq) } }
        )

        ResolveParameterSlider(
            label = "Digits in Name",
            value = settings.filenameDigits.coerceIn(3, 8).toFloat(),
            valueRange = 3f..8f,
            onValueChange = { d ->
                mutateDeliverSettings(controller) { it.copy(filenameDigits = d.roundToInt().coerceIn(3, 8)) }
            },
            defaultValue = 4f,
            decimals = 0
        )

        ResolveParameterSlider(
            label = "Handles (f)",
            value = settings.frameHandles.coerceIn(0, 120).toFloat(),
            valueRange = 0f..120f,
            onValueChange = { h ->
                mutateDeliverSettings(controller) { it.copy(frameHandles = h.roundToInt().coerceIn(0, 120)) }
            },
            defaultValue = 0f,
            decimals = 0
        )

        DeliverDropdownRow(
            label = "Render speed",
            current = renderSpeedLabel,
            options = listOf("Maximum", "75%", "50%", "25%"),
            onSelect = { sel ->
                val pct = when {
                    sel.startsWith("75") -> 75
                    sel.startsWith("50") -> 50
                    sel.startsWith("25") -> 25
                    else -> 100
                }
                mutateDeliverSettings(controller) { it.copy(renderSpeedLimitPercent = pct) }
            }
        )
    }
}

/**
 * Compact labeled checkbox row shared across Deliver Video, Audio, and File settings tabs.
 * 日本語: Deliver 設定タブ共通のラベル付きチェックボックス行コンポーネント。
 */
@Composable
internal fun DeliverCheckOptionRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.size(15.dp),
            colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
        )
        Text(rAuto(label), fontSize = 10.sp, color = ResolveColors.TextPrimary)
    }
}

/**
 * Compact labeled dropdown selector row shared across Deliver settings tabs.
 * 日本語: Deliver 設定タブ共通のラベル付きドロップダウン選択行コンポーネント。
 */
@Composable
internal fun DeliverDropdownRow(
    label: String,
    current: String,
    options: List<String>,
    disabledOptions: Set<String> = emptySet(),
    onSelect: (String) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(rAuto(label), fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(80.dp))
        Box(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(25.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.InputFieldBg)
                    .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable { open = true }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = rAuto(current),
                    fontSize = 10.sp,
                    color = ResolveColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = ResolveColors.TextSecondary, modifier = Modifier.size(14.dp))
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                containerColor = ResolveColors.PanelHeaderBg
            ) {
                options.forEach { opt ->
                    val isOptEnabled = opt !in disabledOptions
                    DropdownMenuItem(
                        enabled = isOptEnabled,
                        text = {
                            Text(
                                text = rAuto(opt),
                                fontSize = 11.sp,
                                color = if (isOptEnabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled
                            )
                        },
                        onClick = {
                            if (isOptEnabled) {
                                onSelect(opt)
                                open = false
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Compact custom-drawn radio button option used inside Deliver settings groups.
 * 日本語: Deliver 設定グループ内で使用されるコンパクトなラジオボタン選択肢コンポーネント。
 */
@Composable
internal fun DeliverRadioOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(13.dp)
                .clip(CircleShape)
                .border(1.dp, if (selected) ResolveColors.CoralRed else ResolveColors.TextMuted, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(ResolveColors.CoralRed)
                )
            }
        }
        Text(rAuto(label), fontSize = 10.sp, color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextSecondary)
    }
}
