/**
 * BookCut Studio — Master Export, Preset Ribbon & Deliver Workspace Shell (`ui.deliver`).
 *
 * Coordinates Page 8 (Deliver Page) layout, built-in mastering & social preset specifications (`Custom`,
 * `YouTube`, `Vimeo`, `TikTok`, `ProRes`, `DNxHR`, `H.264`/`H.265` Masters, `Audio Only`, `FCPXML`,
 * `Premiere XML`, `Pro Tools`), `%Token` filename variables, `BookCutExports` & MediaStore destination
 * formatting, `.drpreset` JSON import/export, and responsive 3-column / narrow-screen workspace orchestration.
 *
 * 日本語:
 * BookCut Studio のマスター書き出し・プリセットリボン・Deliver ワークスペースシェル（`ui.deliver`）。
 * SNS／放送マスター／NLE 交換形式（`FCPXML`・`AAF` 等）の内蔵プリセット定義、`%TimelineName` 等のファイル名トークン、
 * `BookCutExports` および MediaStore 保存先フォーマット、`.drpreset` プリセット書き出し、
 * ならびに Deliver ページ全体のレイアウト制御を担います。
 */
package io.github.bookcut.studio.ui.deliver

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.deliver.MediaStoreExporter
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.json.Json

internal val deliverPresetExportJson = Json {
    prettyPrint = true
    encodeDefaults = true
}

/**
 * UI model holding a generated interchange/metadata file path and text preview for user inspection.
 * 日本語: 書き出された交換形式・メタデータファイルの保存パスとプレビュー文字列を保持するモデル。
 */
internal data class MetadataExportPreview(
    val title: String,
    val savedFilePath: String,
    val content: String
)

/**
 * Specification for a preset tile in the Deliver Preset Ribbon (`YouTube`, `ProRes`, `H.265`, `FCPXML`, etc.).
 * 日本語: Deliver プリセットリボン上の各プリセットタイル定義（ラベル・副題・プリセット種別・4K フラグ）。
 */
internal data class RibbonPresetSpec(
    val label: String,
    val subtitle: String,
    val presetType: DeliverPresetType,
    val is4kUhd: Boolean = false
)

internal val DELIVER_RIBBON_PRESETS: List<RibbonPresetSpec> = listOf(
    RibbonPresetSpec("Custom", "MP4 / MOV", DeliverPresetType.CUSTOM_EXPORT),
    RibbonPresetSpec("YouTube 1080p", "H.264 -14 LUFS", DeliverPresetType.YOUTUBE_1080P),
    RibbonPresetSpec("YouTube 2160p", "3840×2160 UHD", DeliverPresetType.YOUTUBE_2160P, is4kUhd = true),
    RibbonPresetSpec("Vimeo 1080p", "H.264 High", DeliverPresetType.VIMEO_1080P),
    RibbonPresetSpec("Vimeo 2160p", "3840×2160 UHD", DeliverPresetType.VIMEO_2160P, is4kUhd = true),
    RibbonPresetSpec("TikTok / Vertical", "1080×1920", DeliverPresetType.TIKTOK_1080P),
    RibbonPresetSpec("Twitter / X 1080p", "MP4 H.264", DeliverPresetType.TWITTER_1080P),
    RibbonPresetSpec("ProRes Master", "422 HQ MOV", DeliverPresetType.PRORES_422_HQ),
    RibbonPresetSpec("DNxHR", "DNxHR HQX", DeliverPresetType.DNXHR_MASTER),
    RibbonPresetSpec("H.264 Master", "MP4 Master", DeliverPresetType.H264_MASTER),
    RibbonPresetSpec("H.265 Master", "HEVC Master", DeliverPresetType.H265_MASTER),
    RibbonPresetSpec("Audio Only", "WAV / M4A", DeliverPresetType.AUDIO_ONLY),
    RibbonPresetSpec("Final Cut Pro", "FCPXML + Media", DeliverPresetType.FINAL_CUT_PRO_XML),
    RibbonPresetSpec("Premiere XML", "FCPXML 1.10", DeliverPresetType.PREMIERE_XML),
    RibbonPresetSpec("Pro Tools", "AAF + Stems", DeliverPresetType.PRO_TOOLS)
)

internal val FILENAME_TOKEN_CHIPS: List<Pair<String, String>> = listOf(
    "%TimelineName" to "Timeline",
    "%ClipName" to "Clip",
    "%Resolution" to "Res",
    "%FPS" to "FPS",
    "%Codec" to "Codec",
    "%ReelName" to "Reel",
    "%Version" to "Version"
)

internal const val DEFAULT_MEDIASTORE_LOCATION_LABEL = "Movies/BookCut Studio (MediaStore)"

/**
 * Formats raw export directory paths into concise user-readable `BookCutExports` or MediaStore labels.
 * 日本語: 書き出し先ディレクトリパスを `BookCutExports` 等の分かりやすい表示ラベルへ整形します。
 */
internal fun formatDeliverLocationDisplay(rawDir: String, defaultExportDir: String): String {
    val trimmed = rawDir.trim()
    if (trimmed.isEmpty() || trimmed == defaultExportDir || trimmed.endsWith("/BookCutExports") || trimmed.endsWith("/StudioExports")) {
        return DEFAULT_MEDIASTORE_LOCATION_LABEL
    }
    if (trimmed.startsWith("content://", ignoreCase = true)) {
        val decoded = runCatching { Uri.decode(trimmed) }.getOrDefault(trimmed)
        val treePart = decoded.substringAfter("tree/", decoded)
            .substringAfter(':', "")
            .ifBlank { decoded.substringAfterLast('/') }
            .ifBlank { "Selected Folder" }
        return "SAF: $treePart"
    }
    return trimmed
}

/**
 * Formats elapsed or remaining render seconds as `HH:MM:SS` or `MM:SS` for Render Queue telemetry.
 * 日本語: レンダリング経過・残り秒数を `HH:MM:SS` または `MM:SS` 形式へ整形します。
 */
internal fun formatSecondsHhMmSs(totalSeconds: Long): String {
    val clamped = totalSeconds.coerceAtLeast(0L)
    val hh = clamped / 3600L
    val mm = (clamped % 3600L) / 60L
    val ss = clamped % 60L
    return "%02d:%02d:%02d".format(Locale.US, hh, mm, ss)
}

/**
 * Main Deliver Page composable coordinating Render Settings, Graded Program Viewer, Range Timeline, and Render Queue.
 * 日本語: レンダー設定・グレード適用済みビューア・範囲タイムライン・レンダーキューを統合する Deliver ページ本体。
 */
@Composable
fun DeliverPageScreen(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val context = LocalContext.current
    val project = state.activeProject
    val timeline = project.activeTimeline ?: TimelineModel(id = "tl_fallback")
    val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
    val fps = if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0
    val settings = project.deliverSettings

    var fullHeightRenderQueue by remember { mutableStateOf(true) }
    var editingJobId by remember { mutableStateOf<String?>(null) }
    var dataBurnInTimecode by remember(project.id, project.settings.dataBurnInTimecode) {
        mutableStateOf(project.settings.dataBurnInTimecode)
    }
    var exportPreview by remember { mutableStateOf<MetadataExportPreview?>(null) }
    var timelineZoom by remember { mutableFloatStateOf(1.1f) }

    val defaultExportDir = remember(context) {
        File(context.filesDir, "BookCutExports").apply { mkdirs() }.absolutePath
    }

    val onToggleBurnIn: (Boolean) -> Unit = { enabled ->
        controller.mutateProject(null) { proj ->
            val isCustomMode = proj.deliverSettings.dataBurnInMode.equals("Custom", ignoreCase = true)
            if (isCustomMode) {
                proj.copy(deliverSettings = proj.deliverSettings.copy(dataBurnInTimecode = enabled))
            } else {
                dataBurnInTimecode = enabled
                proj.copy(
                    settings = proj.settings.copy(dataBurnInTimecode = enabled),
                    deliverSettings = proj.deliverSettings.copy(dataBurnInTimecode = enabled)
                )
            }
        }
    }

    val handleQuickInterchangeExport: (String, String, String) -> Unit = { title, fileName, body ->
        val rawDir = settings.targetDirectory.trim()
        val safDir = rawDir.takeIf { it.startsWith("content://", ignoreCase = true) }
        val requestedPath = if (rawDir.isBlank() || safDir != null) {
            "$defaultExportDir/$fileName"
        } else {
            "${rawDir.trimEnd('/')}/$fileName"
        }
        val (savedPath, displayTarget) = runCatching {
            val localFile = MediaStoreExporter.resolveSafeLocalRenderFile(
                context = context,
                requestedOutputPath = requestedPath,
                fallbackFileName = fileName,
                subfolder = settings.fileSubfolder
            )
            localFile.parentFile?.mkdirs()
            localFile.writeText(body, Charsets.UTF_8)
            val published = MediaStoreExporter.publishRenderedFile(
                context = context,
                localFile = localFile,
                safDirectoryUri = safDir,
                subfolderOverride = settings.fileSubfolder
            )
            val openUriOrPath = published.publishedUri ?: localFile.absolutePath
            openUriOrPath to published.displayPath
        }.getOrElse { requestedPath to requestedPath }
        exportPreview = MetadataExportPreview(title = title, savedFilePath = savedPath, content = body)
        controller.updateUi {
            it.copy(
                lastExportedUriOrPath = savedPath,
                statusBannerMessage = "Exported $title -> $displayTarget"
            )
        }
    }

    val onEnableSubtitleExport: () -> Unit = {
        controller.mutateProject(
            domain = null,
            bannerMessage = "Enabled Export Subtitle (${settings.subtitleMode})"
        ) { proj ->
            val updatedDeliver = proj.deliverSettings.copy(exportSubtitle = true)
            val updatedQueue = if (editingJobId != null) {
                proj.renderQueue.map { j ->
                    if (j.id == editingJobId) j.copy(settings = j.settings.copy(exportSubtitle = true)) else j
                }
            } else {
                proj.renderQueue
            }
            proj.copy(
                deliverSettings = updatedDeliver,
                renderQueue = updatedQueue
            )
        }
    }

    // Metadata Export Preview Modal (FCPXML / AAF / CMX 3600 EDL / SRT / VTT)
    val preview = exportPreview
    if (preview != null) {
        MetadataExportPreviewDialog(
            preview = preview,
            onOpenOrShare = { controller.openOrShareExportedFile(preview.savedFilePath) },
            onDismiss = { exportPreview = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.PanelBodyBg)
    ) {
        // 1. Deliver Top Toolbar (30dp, #17181A):
        DeliverTopToolbar(
            state = state,
            fullHeightRenderQueue = fullHeightRenderQueue,
            onToggleFullHeightQueue = { fullHeightRenderQueue = !fullHeightRenderQueue },
            controller = controller
        )
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // 2. Main Deliver Workspace
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            // Left: Render Settings Panel
            if (state.deliverShowRenderSettings) {
                DeliverRenderSettingsPanel(
                    state = state,
                    project = project,
                    timeline = timeline,
                    settings = settings,
                    fps = fps,
                    defaultExportDir = defaultExportDir,
                    editingJobId = editingJobId,
                    onClearEditingJob = { editingJobId = null },
                    dataBurnInTimecode = dataBurnInTimecode,
                    onToggleBurnIn = onToggleBurnIn,
                    controller = controller
                )
                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }

            if (fullHeightRenderQueue) {
                // Center Column: Graded Output Viewer + Optional Clips Strip + Render Range Timeline
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    DeliverGradedViewerPane(
                        state = state,
                        project = project,
                        timeline = timeline,
                        settings = settings,
                        fps = fps,
                        dataBurnInTimecode = dataBurnInTimecode,
                        controller = controller,
                        onEnableSubtitleExport = onEnableSubtitleExport,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.55f)
                    )
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    if (state.deliverShowClips) {
                        DeliverClipsStrip(
                            state = state,
                            project = project,
                            timeline = timeline,
                            fps = fps,
                            controller = controller
                        )
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    DeliverRangeTimelinePane(
                        state = state,
                        project = project,
                        timeline = timeline,
                        settings = settings,
                        fps = fps,
                        zoom = timelineZoom,
                        onZoomChange = { timelineZoom = it },
                        controller = controller,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.45f)
                    )
                }

                // Full-Height Right Render Queue
                if (state.deliverShowRenderQueue) {
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    DeliverRenderQueuePanel(
                        state = state,
                        project = project,
                        timeline = timeline,
                        fps = fps,
                        defaultExportDir = defaultExportDir,
                        editingJobId = editingJobId,
                        onEditJob = { job ->
                            editingJobId = job.id
                            mutateDeliverSettings(controller, "Loaded Job ${job.jobNumber} into Render Settings") {
                                job.settings
                            }
                        },
                        onTriggerMetadataExport = handleQuickInterchangeExport,
                        controller = controller,
                        modifier = Modifier
                            .width(348.dp)
                            .fillMaxHeight()
                    )
                }
            } else {
                // Split Upper-Right Render Queue + Full-Width Bottom Deliver Timeline
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.55f)
                    ) {
                        DeliverGradedViewerPane(
                            state = state,
                            project = project,
                            timeline = timeline,
                            settings = settings,
                            fps = fps,
                            dataBurnInTimecode = dataBurnInTimecode,
                            controller = controller,
                            onEnableSubtitleExport = onEnableSubtitleExport,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        if (state.deliverShowRenderQueue) {
                            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                            DeliverRenderQueuePanel(
                                state = state,
                                project = project,
                                timeline = timeline,
                                fps = fps,
                                defaultExportDir = defaultExportDir,
                                editingJobId = editingJobId,
                                onEditJob = { job ->
                                    editingJobId = job.id
                                    mutateDeliverSettings(controller, "Loaded Job ${job.jobNumber} into Render Settings") {
                                        job.settings
                                    }
                                },
                                onTriggerMetadataExport = handleQuickInterchangeExport,
                                controller = controller,
                                modifier = Modifier
                                    .width(348.dp)
                                    .fillMaxHeight()
                            )
                        }
                    }
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    if (state.deliverShowClips) {
                        DeliverClipsStrip(
                            state = state,
                            project = project,
                            timeline = timeline,
                            fps = fps,
                            controller = controller
                        )
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    DeliverRangeTimelinePane(
                        state = state,
                        project = project,
                        timeline = timeline,
                        settings = settings,
                        fps = fps,
                        zoom = timelineZoom,
                        onZoomChange = { timelineZoom = it },
                        controller = controller,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.45f)
                    )
                }
            }
        }
    }
}

/**
 * Updates the active project's `DeliverSettings` state cleanly through [ResolveController].
 * 日本語: アクティブプロジェクトの `DeliverSettings`（書き出し設定）を更新します。
 */
internal fun mutateDeliverSettings(
    controller: ResolveController,
    bannerMessage: String? = null,
    transform: (DeliverRenderSettings) -> DeliverRenderSettings
) {
    controller.mutateProject(
        domain = null,
        bannerMessage = bannerMessage
    ) { proj ->
        proj.copy(deliverSettings = transform(proj.deliverSettings))
    }
}

/**
 * Applies a built-in mastering, social, audio-only, or NLE interchange preset to `DeliverSettings`.
 * 日本語: 選択された内蔵プリセット（SNS・マスター・音声単体・XML/AAF 交換形式）をレンダー設定へ反映します。
 */
internal fun applyBuiltInPreset(
    cur: DeliverRenderSettings,
    preset: DeliverPresetType,
    timelineWidth: Int = 1920,
    timelineHeight: Int = 1080,
    timelineFps: Double = 24.0
): DeliverRenderSettings {
    val isAudioPreset = preset == DeliverPresetType.AUDIO_ONLY
    val isProTools = preset == DeliverPresetType.PRO_TOOLS
    val isPcmAudio = preset == DeliverPresetType.PRORES_422_HQ ||
        preset == DeliverPresetType.DNXHR_MASTER ||
        preset == DeliverPresetType.AUDIO_ONLY ||
        preset == DeliverPresetType.PRO_TOOLS
    val isSocialLoudness = preset == DeliverPresetType.YOUTUBE_1080P ||
        preset == DeliverPresetType.YOUTUBE_2160P ||
        preset == DeliverPresetType.TIKTOK_1080P ||
        preset == DeliverPresetType.TWITTER_1080P
    val inheritsTimelineResolution = preset == DeliverPresetType.H264_MASTER ||
        preset == DeliverPresetType.H265_MASTER ||
        preset == DeliverPresetType.PRORES_422_HQ ||
        preset == DeliverPresetType.DNXHR_MASTER ||
        preset == DeliverPresetType.CUSTOM_EXPORT
    val safeTlW = timelineWidth.coerceIn(256, 3840)
    val safeTlH = timelineHeight.coerceIn(256, 3840)
    val safeTlFps = timelineFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val resolvedWidth = if (inheritsTimelineResolution) safeTlW else preset.defaultWidth
    val resolvedHeight = if (inheritsTimelineResolution) safeTlH else preset.defaultHeight

    return cur.copy(
        preset = preset,
        format = preset.defaultFormat,
        videoCodec = preset.defaultVideoCodec,
        exportVideo = preset.exportVideo,
        exportAudio = preset.exportAudio,
        width = resolvedWidth,
        height = resolvedHeight,
        frameRate = safeTlFps,
        renderSingleClip = if (preset == DeliverPresetType.PRO_TOOLS || preset.isTimelineMetadataExport) true else cur.renderSingleClip,
        audioCodec = if (isPcmAudio) "Linear PCM" else "AAC",
        audioBitDepth = when {
            isProTools || preset == DeliverPresetType.PRORES_422_HQ || preset == DeliverPresetType.DNXHR_MASTER -> 24
            isAudioPreset -> 24
            else -> 16
        },
        outputAudioSource = if (isProTools) "All Timeline Tracks" else "Bus 1 (Main)",
        normalizeAudioOnExport = isSocialLoudness,
        normalizeTargetLufs = if (isSocialLoudness) -14.0 else cur.normalizeTargetLufs,
        automaticQuality = if (preset == DeliverPresetType.CUSTOM_EXPORT) cur.automaticQuality else false,
        qualityBitrateKbps = when (preset) {
            DeliverPresetType.PRORES_422_HQ -> 147_000
            DeliverPresetType.DNXHR_MASTER -> 145_000
            DeliverPresetType.VIMEO_2160P -> 50_000
            DeliverPresetType.YOUTUBE_2160P -> 45_000
            DeliverPresetType.H265_MASTER -> 28_000
            DeliverPresetType.H264_MASTER -> 24_000
            DeliverPresetType.VIMEO_1080P -> 20_000
            DeliverPresetType.YOUTUBE_1080P -> 16_000
            DeliverPresetType.TWITTER_1080P -> 12_000
            DeliverPresetType.TIKTOK_1080P -> 12_000
            else -> 16_000
        }
    )
}

/**
 * Serializes current `DeliverSettings` into a `.drpreset` JSON file inside app exports storage.
 * 日本語: 現在のレンダー設定を `.drpreset` JSON ファイルとしてシリアライズ保存します。
 */
internal fun exportDeliverPresetDrpresetFile(
    defaultExportDir: String,
    targetDirSetting: String,
    presetName: String,
    presetSettings: DeliverRenderSettings,
    controller: ResolveController,
    context: Context? = null
) {
    val safeStem = presetName.replace(Regex("[^A-Za-z0-9_\\-]"), "_").trim('_').ifBlank { "DeliverPreset" }
    val fileName = "$safeStem.drpreset"
    val trimmedDir = targetDirSetting.trim()
    val safDir = trimmedDir.takeIf { it.startsWith("content://", ignoreCase = true) }
    val requestedPath = if (trimmedDir.isBlank() || safDir != null) {
        "$defaultExportDir/$fileName"
    } else {
        "${trimmedDir.trimEnd('/')}/$fileName"
    }
    val payload = CustomDeliverPreset(
        id = "cpreset_${UUID.randomUUID().toString().take(8)}",
        name = presetName,
        settings = presetSettings
    )
    val jsonBody = runCatching {
        deliverPresetExportJson.encodeToString(CustomDeliverPreset.serializer(), payload)
    }.getOrElse {
        """{"name":"$presetName","format":"${presetSettings.format}","codec":"${presetSettings.videoCodec}","width":${presetSettings.width},"height":${presetSettings.height}}"""
    }
    val (savedPath, displayPath) = runCatching {
        val localFile = MediaStoreExporter.resolveSafeLocalRenderFile(
            context = context,
            requestedOutputPath = requestedPath,
            fallbackFileName = fileName,
            subfolder = presetSettings.fileSubfolder
        )
        localFile.parentFile?.mkdirs()
        localFile.writeText(jsonBody, Charsets.UTF_8)
        val published = MediaStoreExporter.publishRenderedFile(
            context = context,
            localFile = localFile,
            safDirectoryUri = safDir,
            subfolderOverride = presetSettings.fileSubfolder
        )
        (published.publishedUri ?: localFile.absolutePath) to published.displayPath
    }.getOrElse { requestedPath to requestedPath }
    controller.updateUi {
        it.copy(
            lastExportedUriOrPath = savedPath,
            statusBannerMessage = "Exported Preset '$presetName' (.drpreset) -> $displayPath"
        )
    }
}

/**
 * Returns the canonical lowercase file extension (`mp4`, `mov`, `wav`, `fcpxml`, etc.) for an export format.
 * 日本語: 指定された書き出しフォーマットに対応する標準ファイル拡張子を返します。
 */
internal fun extensionForFormat(
    format: String,
    preset: DeliverPresetType,
    videoCodec: String = "",
    exportVideo: Boolean = true,
    audioCodec: String = ""
): String {
    val norm = format.trim().uppercase(Locale.US)
    if (!exportVideo && audioCodec.contains("AAC", ignoreCase = true)) {
        return "m4a"
    }
    return when {
        preset == DeliverPresetType.AVID_AAF || preset == DeliverPresetType.PRO_TOOLS || norm == "AAF" -> "aaf"
        norm == "AAF / FCPXML" || norm == "FCPXML" || norm == "XML" ->
            if (videoCodec.contains("AAF", ignoreCase = true)) "aaf" else "fcpxml"
        preset == DeliverPresetType.FINAL_CUT_PRO_XML -> "fcpxml"
        preset == DeliverPresetType.PREMIERE_XML -> "fcpxml"
        norm.startsWith("QUICKTIME") || norm == "MOV" -> "mov"
        norm.startsWith("MKV") || norm == "MATROSKA" -> "mkv"
        norm == "WEBM" -> "webm"
        norm.startsWith("AAC") || norm == "M4A" -> "m4a"
        norm == "WAV" -> "wav"
        norm == "PNG SEQUENCE" || norm == "PNG" -> "png"
        norm == "TIFF SEQUENCE" || norm == "TIFF" || norm == "TIF" -> "tif"
        norm == "JPEG SEQUENCE" || norm == "JPG SEQUENCE" || norm == "JPEG" || norm == "JPG" -> "jpg"
        norm == "DPX SEQUENCE" || norm == "DPX" -> "dpx"
        norm == "EXR SEQUENCE" || norm == "OPENEXR" || norm == "EXR" -> "exr"
        norm == "EDL" -> "edl"
        norm == "SRT" || norm.startsWith("SRT ") -> "srt"
        norm == "VTT" || norm == "WEBVTT" || norm.startsWith("WEBVTT") -> "vtt"
        norm == "IMF" -> "mxf"
        else -> "mp4"
    }
}

/**
 * Top toolbar of the Deliver Page providing Render Settings / Clips / Queue visibility toggles and preset export.
 * 日本語: パネル表示切替およびカスタムプリセット保存操作を備えた Deliver ページ上部ツールバー。
 */
@Composable
internal fun DeliverTopToolbar(
    state: ResolveWorkspaceState,
    fullHeightRenderQueue: Boolean,
    onToggleFullHeightQueue: () -> Unit,
    controller: ResolveController
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ResolveToolbarToggle(
                label = "Render Settings",
                icon = Icons.Default.Settings,
                active = state.deliverShowRenderSettings,
                onClick = {
                    controller.updateUi { it.copy(deliverShowRenderSettings = !it.deliverShowRenderSettings) }
                }
            )
            Text(
                text = "Tape",
                fontSize = 11.sp,
                color = ResolveColors.TextDisabled,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            ResolveToolbarToggle(
                label = "Clips",
                icon = Icons.Default.Movie,
                active = state.deliverShowClips,
                onClick = {
                    controller.updateUi { it.copy(deliverShowClips = !it.deliverShowClips) }
                }
            )
        }

        Spacer(Modifier.weight(1f))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = state.activeProject.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (state.isEdited) {
                Text("Edited", fontSize = 10.sp, color = ResolveColors.TextMuted)
            }
        }

        Spacer(Modifier.weight(1f))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ResolveToolbarToggle(
                label = "Render Queue",
                icon = Icons.Default.Menu,
                active = state.deliverShowRenderQueue,
                onClick = {
                    controller.updateUi { it.copy(deliverShowRenderQueue = !it.deliverShowRenderQueue) }
                }
            )
            Box(
                modifier = Modifier
                    .height(22.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (fullHeightRenderQueue) ResolveColors.ElevatedCardBg else Color.Transparent)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable(onClick = onToggleFullHeightQueue)
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (fullHeightRenderQueue) "Full" else "Split",
                    fontSize = 9.sp,
                    color = if (fullHeightRenderQueue) ResolveColors.TextPrimary else ResolveColors.TextMuted
                )
            }
        }
    }
}
