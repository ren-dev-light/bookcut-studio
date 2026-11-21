/*
 * BookCut Studio — Console Scripting, AI Workflows, Audio Transcription, Presets & OGraf/DRFX
 * (core/state/ResolveViewModelAiScriptingAndTemplates.kt)
 *
 * [English]
 * Implements Python/Lua Console Scripting & AI Copilot execution, downloadable Extras catalog
 * management, AI Ripple Delete Silence, automatic subtitle track generation from timeline audio,
 * clip audio transcription, per-section Inspector Presets, cross-project Power Bins, multi-clip
 * independent/relative audio normalization, and `.drfx` / `.ograf` / Lottie template management
 * including custom Workshop template publishing.
 *
 * Automation & Asset Invariants:
 * 1. True-Peak Safe Batch Normalization: Multi-clip BS.1770-4 normalization supports both Independent
 *    and Relative (shared gain delta across selected clips) modes while clamping gain to `-1.0 dBTP`.
 * 2. Persistent Global Assets: Inspector Presets, Power Bin items, and installed/custom template
 *    packages serialize immediately to `presets/` so user assets survive app restarts and projects.
 *
 * [日本語]
 * Python/Lua スクリプトコンソールと AI Copilot 実行、追加パッケージ管理、無音区間のリップル削除、
 * タイムライン音声からの自動字幕生成、クリップ文字起こし、セクション別インスペクタプリセット、
 * プロジェクト横断 Power Bin、複数クリップ一括ラウドネス正規化（個別 / 相対モード）、および
 * `.drfx`・`.ograf`・Lottie テンプレートバンドル入出力と Workshop 公開機能を実装します。
 *
 * 自動処理・アセット管理の不変条件:
 * 1. True Peak 保護付き一括正規化: 複数クリップ正規化では個別モードと相対バランス維持モードの双方に対応し、
 *    BS.1770-4 モード時は `-1.0 dBTP` を超えないようゲイン量を安全に制限します。
 * 2. グローバルアセット永続化: インスペクタプリセット・Power Bin・テンプレートパッケージは変更時に即座に
 *    `presets/` 配下へ JSON 保存され、プロジェクトを跨いで再利用できます。
 */
package io.github.bookcut.studio.core.state

import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.i18n.ResolveI18n
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.DrfxPackageEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =========================================================================
// AI, MCP, SCRIPTING, SILENCE, SUBTITLES, PRESETS, OGRAF & WORKSHOP
// スクリプトコンソール・AI Copilot・無音削除/自動字幕・プリセット・OGraf & Workshop
// =========================================================================

/**
 * Executes Python 3 or Lua code in the embedded [ResolveScriptingEngine] DOM and appends structured
 * output/error entries to the Scripting Console log.
 *
 * 内蔵 [ResolveScriptingEngine] 上で Python 3 / Lua スクリプトを実行し、出力結果をコンソールログへ記録します。
 */
internal fun ResolveViewModelImpl.executeConsoleScriptImpl(language: String, code: String): String {
    val ctx = appContext ?: ResolveApplication.instance
    val trimmedCode = code.trim()
    if (trimmedCode.isEmpty()) return ""
    val beforeLogSize = _uiState.value.consoleLogEntries.size
    val output = runCatching {
        ResolveScriptingEngine.executeScript(language, trimmedCode, this, ctx)
    }.getOrElse { err ->
        "Error: ${err.message ?: err::class.java.simpleName}"
    }
    if (_uiState.value.consoleLogEntries.size == beforeLogSize) {
        val isErr = output.startsWith("Error", ignoreCase = true) ||
            output.startsWith("Traceback", ignoreCase = true) ||
            output.startsWith("SyntaxError", ignoreCase = true)
        val entry = ScriptingConsoleLogEntry(
            timestampMs = System.currentTimeMillis(),
            domain = language.ifBlank { "Py3" },
            isError = isErr,
            text = "> $trimmedCode\n$output"
        )
        _uiState.update { cur ->
            cur.copy(consoleLogEntries = (cur.consoleLogEntries + entry).takeLast(200))
        }
    }
    return output
}

/**
 * Dispatches natural-language editing, grading, audio, or short-form creation prompts to the embedded
 * AI Copilot workflow engine and logs execution summaries.
 *
 * 自然言語プロンプトを AI Copilot ワークフローエンジンへ渡し、自動編集・グレーディング・音声処理を実行します。
 */
internal fun ResolveViewModelImpl.executeAiCopilotPromptImpl(prompt: String): String {
    val ctx = appContext ?: ResolveApplication.instance
    val trimmedPrompt = prompt.trim()
    if (trimmedPrompt.isEmpty()) return ""
    val beforeLogSize = _uiState.value.consoleLogEntries.size
    val output = runCatching {
        ResolveScriptingEngine.executeAiCopilotPrompt(trimmedPrompt, this, ctx)
    }.getOrElse { err ->
        "Error: ${err.message ?: err::class.java.simpleName}"
    }
    val summaryLine = output.lineSequence().firstOrNull { it.isNotBlank() }?.take(110) ?: "AI Copilot completed"
    if (_uiState.value.consoleLogEntries.size == beforeLogSize) {
        val isErr = output.startsWith("Error", ignoreCase = true)
        val entry = ScriptingConsoleLogEntry(
            timestampMs = System.currentTimeMillis(),
            domain = "AI",
            isError = isErr,
            text = "[AI] $trimmedPrompt\n$output"
        )
        _uiState.update { cur ->
            cur.copy(
                consoleLogEntries = (cur.consoleLogEntries + entry).takeLast(200),
                statusBannerMessage = summaryLine
            )
        }
    } else {
        _uiState.update { cur ->
            cur.copy(statusBannerMessage = summaryLine)
        }
    }
    return output
}

internal fun ResolveViewModelImpl.installExtrasPackageImpl(packageName: String) {
    val key = packageName.trim()
    if (key.isEmpty()) return
    var matchedTitle = key
    _uiState.update { cur ->
        val updated = cur.extrasPackages.map { pkg ->
            if (pkg.packageId.equals(key, ignoreCase = true) || pkg.name.equals(key, ignoreCase = true)) {
                matchedTitle = pkg.name
                pkg.copy(status = "installed", progress = 1.0f)
            } else pkg
        }
        cur.copy(
            extrasPackages = updated,
            statusBannerMessage = "Installed Extras Package '$matchedTitle'"
        )
    }
}

internal fun ResolveViewModelImpl.uninstallExtrasPackageImpl(packageName: String) {
    val key = packageName.trim()
    if (key.isEmpty()) return
    var matchedTitle = key
    _uiState.update { cur ->
        val updated = cur.extrasPackages.map { pkg ->
            if (pkg.packageId.equals(key, ignoreCase = true) || pkg.name.equals(key, ignoreCase = true)) {
                matchedTitle = pkg.name
                pkg.copy(status = "notInstalled", progress = 0f)
            } else pkg
        }
        cur.copy(
            extrasPackages = updated,
            statusBannerMessage = "Uninstalled Extras Package '$matchedTitle'"
        )
    }
}

/**
 * Analyzes timeline clip audio waveforms to detect silent intervals and ripple-deletes them while
 * preserving linked video/audio sync (`Ripple Delete Silence`).
 *
 * タイムライン音声波形から無音区間を検出し、リンクされた映像・音声の同期を保ったままリップル削除します。
 */
internal fun ResolveViewModelImpl.executeRippleDeleteSilenceImpl(
    options: RemoveSilenceOptions,
    targetClipIds: Set<String>
) {
    val ctx = appContext ?: ResolveApplication.instance
    val effectiveIds = targetClipIds.ifEmpty { _uiState.value.selectedTimelineClipIds }
    var strippedRegions = 0
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Ripple Delete Silence") { proj ->
        val tl = proj.activeTimeline ?: return@mutateProject proj
        val (updatedTl, strippedCount) = AudioSilenceAndTranscriptEngine.applyRippleDeleteSilence(
            ctx,
            proj,
            tl,
            effectiveIds,
            options
        )
        strippedRegions = strippedCount
        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it })
    }
    _uiState.update {
        it.copy(
            showRippleDeleteSilenceModal = false,
            statusBannerMessage = "Ripple Delete Silence: stripped $strippedRegions silent span(s)"
        )
    }
}

/**
 * Generates timed subtitle clips on a Subtitle track from timeline dialogue audio (`Create Subtitles from Audio`).
 * タイムライン音声を解析し、タイミング同期された字幕クリップ群を字幕トラックへ自動生成します。
 */
internal fun ResolveViewModelImpl.executeCreateSubtitlesFromAudioImpl(options: AutoCaptionOptions) {
    val ctx = appContext ?: ResolveApplication.instance
    var generatedCount = 0
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created Subtitles from Audio") { proj ->
        val tl = proj.activeTimeline ?: return@mutateProject proj
        val (updatedProj, count) = AudioSilenceAndTranscriptEngine.createSubtitlesOnTimeline(
            ctx,
            proj,
            tl,
            options
        )
        generatedCount = count
        if (count > 0) {
            updatedProj.copy(deliverSettings = updatedProj.deliverSettings.copy(exportSubtitle = true))
        } else {
            updatedProj
        }
    }
    _uiState.update {
        it.copy(
            showCreateSubtitlesFromAudioModal = false,
            statusBannerMessage = "Created $generatedCount subtitle caption(s) from audio"
        )
    }
}

/**
 * Transcribes speech from [mediaIds] into searchable time-aligned transcript segments stored on each [MediaPoolItem].
 * 指定されたメディアクリップの音声を文字起こしし、タイムコード付きのトランスクリプトとして保存します。
 */
internal fun ResolveViewModelImpl.transcribeMediaClipsImpl(mediaIds: Set<String>) {
    val ctx = appContext ?: ResolveApplication.instance
    val snap = _uiState.value
    val projSnap = snap.activeProject
    val effectiveIds = mediaIds.ifEmpty {
        buildSet {
            snap.transcriptionTargetMediaId?.let { add(it) }
            addAll(snap.selectedMediaPoolItemIds)
            projSnap.activeTimeline?.clips
                ?.filter { it.id in snap.selectedTimelineClipIds }
                ?.mapNotNullTo(this) { it.mediaPoolItemId }
            if (isEmpty()) {
                snap.sourceViewerMediaId?.let { add(it) }
            }
        }
    }
    if (effectiveIds.isEmpty()) return
    val langHint = if (ResolveI18n.isJapanese(snap.userPreferences.uiLanguage)) "ja" else "Auto"
    var transcribedCount = 0
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Transcribed Audio Clip(s)") { proj ->
        val updatedPool = proj.mediaPool.map { item ->
            if (item.id !in effectiveIds) item
            else {
                transcribedCount++
                val transcript = AudioSilenceAndTranscriptEngine.generateClipTranscription(ctx, item, langHint)
                item.copy(transcription = transcript)
            }
        }
        proj.copy(mediaPool = updatedPool)
    }
    if (transcribedCount > 0) {
        _uiState.update {
            it.copy(statusBannerMessage = "Transcribed $transcribedCount media clip(s)")
        }
    }
}

/**
 * Captures and persists a reusable per-section [InspectorPreset] (`Transform`, `Crop`, `Composite`, `Speed`, `Audio`, etc.).
 * インスペクタの指定セクション設定を再利用可能な [InspectorPreset] として保存・永続化します。
 */
internal fun ResolveViewModelImpl.saveInspectorPresetImpl(
    name: String,
    section: InspectorSectionType,
    snapshot: TimelineClipProperties
) {
    val cleanName = name.trim().ifBlank { "${section.label} Preset" }
    val curSnap = _uiState.value
    val effectiveSnapshot = if (section == InspectorSectionType.FULL_CLIP) {
        val tl = curSnap.activeProject.activeTimeline
        val donorVideo = tl?.clips?.firstOrNull {
            it.trackType == TrackType.VIDEO &&
                it.linkedClipId != null &&
                it.id in curSnap.selectedTimelineClipIds
        } ?: tl?.clips?.firstOrNull {
            it.trackType == TrackType.VIDEO &&
                it.linkedClipId != null &&
                it.properties == snapshot
        }
        val linkedAudio = donorVideo?.linkedClipId?.let { lid ->
            tl?.clips?.firstOrNull { it.id == lid && it.trackType == TrackType.AUDIO }
        }
        if (linkedAudio != null) {
            val ap = linkedAudio.properties
            snapshot.copy(
                audioVolumeDb = ap.audioVolumeDb,
                audioPan = ap.audioPan,
                pitchSemitones = ap.pitchSemitones,
                voiceIsolationEnabled = ap.voiceIsolationEnabled,
                voiceIsolationAmount = ap.voiceIsolationAmount,
                dialogueLevelerEnabled = ap.dialogueLevelerEnabled,
                dialogueLevelerBgReduction = ap.dialogueLevelerBgReduction,
                dialogueLevelerSoftness = ap.dialogueLevelerSoftness,
                dialogueLevelerOutputGainDb = ap.dialogueLevelerOutputGainDb,
                elasticWaveEnabled = ap.elasticWaveEnabled,
                elasticWaveMode = ap.elasticWaveMode,
                audioDuckingKeySend = ap.audioDuckingKeySend,
                audioDuckingListen = ap.audioDuckingListen,
                audioDuckingAmountDb = ap.audioDuckingAmountDb
            )
        } else {
            snapshot
        }
    } else {
        snapshot
    }
    val preset = InspectorPreset(
        id = "ipreset_${UUID.randomUUID().toString().take(8)}",
        name = cleanName,
        section = section,
        propertiesSnapshot = effectiveSnapshot,
        createdAtEpochMs = System.currentTimeMillis()
    )
    var nextPresets: List<InspectorPreset> = emptyList()
    _uiState.update { cur ->
        val filtered = cur.inspectorPresets.filterNot {
            it.section == section && it.name.equals(cleanName, ignoreCase = true)
        }
        nextPresets = filtered + preset
        cur.copy(
            inspectorPresets = nextPresets,
            statusBannerMessage = "Saved Inspector Preset '$cleanName' (${section.label})"
        )
    }
    persistInspectorPresets(nextPresets)
}

/**
 * Merges the saved properties of [presetId] onto targeted or selected timeline clips within a single Undo step.
 * 保存済みインスペクタプリセット [presetId] のプロパティを対象タイムラインクリップへ一括適用します。
 */
internal fun ResolveViewModelImpl.applyInspectorPresetImpl(presetId: String, targetClipIds: Set<String>) {
    val snapState = _uiState.value
    val preset = snapState.inspectorPresets.firstOrNull {
        it.id == presetId || it.name.equals(presetId, ignoreCase = true)
    } ?: return
    val tlSnap = snapState.activeProject.activeTimeline ?: return
    val resolvedIds = targetClipIds.ifEmpty { snapState.selectedTimelineClipIds }.ifEmpty {
        val atPh = tlSnap.clips
            .filter { it.enabled && tlSnap.playheadFrame in it.recordStartFrame until it.recordEndFrame }
            .sortedWith(
                compareBy<TimelineClip> { if (it.trackType == TrackType.VIDEO) 0 else 1 }
                    .thenByDescending { it.trackIndex }
            )
            .firstOrNull()
        setOfNotNull(atPh?.id)
    }
    if (resolvedIds.isEmpty()) return

    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Applied Inspector Preset '${preset.name}' to ${resolvedIds.size} clip(s)"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        var workingTl = curTl
        val donor = preset.propertiesSnapshot

        if (preset.section == InspectorSectionType.FULL_CLIP) {
            for (cid in resolvedIds) {
                val liveClip = workingTl.clips.firstOrNull { it.id == cid } ?: continue
                if (abs(donor.speedPercent - liveClip.properties.speedPercent) > 0.01f ||
                    donor.reverseSpeed != liveClip.properties.reverseSpeed
                ) {
                    workingTl = TimelineEditEngine.retimeClip(
                        timeline = workingTl,
                        clipId = cid,
                        newSpeedPercent = donor.speedPercent,
                        reverseSpeed = donor.reverseSpeed,
                        rippleTimeline = false
                    )
                }
            }
        }

        val linkedAudioPartnerIds: Set<String> = if (preset.section == InspectorSectionType.FULL_CLIP) {
            workingTl.clips
                .filter { it.id in resolvedIds && it.trackType == TrackType.VIDEO }
                .mapNotNull { it.linkedClipId }
                .filter { lid -> lid !in resolvedIds && workingTl.clips.any { c -> c.id == lid && c.trackType == TrackType.AUDIO } }
                .toSet()
        } else {
            emptySet()
        }

        val updatedTl = workingTl.copy(
            clips = workingTl.clips.map { clip ->
                when {
                    clip.id in resolvedIds -> {
                        val rawMerged = mergeInspectorSectionProperties(
                            base = clip.properties,
                            section = preset.section,
                            donor = donor
                        )
                        val maxDur = clip.durationFrames.coerceAtLeast(0L)
                        val clampedIn = rawMerged.fadeInFrames.coerceIn(0L, maxDur)
                        val clampedOut = rawMerged.fadeOutFrames.coerceIn(0L, (maxDur - clampedIn).coerceAtLeast(0L))
                        val finalProps = rawMerged.copy(fadeInFrames = clampedIn, fadeOutFrames = clampedOut)
                        val isTextPlusClip = clip.generatorType.equals("Text+", ignoreCase = true) ||
                            clip.fusionComposition.nodes.any { it.type == FusionNodeType.TEXT_PLUS }
                        val nextComp = if (isTextPlusClip &&
                            (preset.section == InspectorSectionType.TEXT_PLUS || preset.section == InspectorSectionType.FULL_CLIP)
                        ) {
                            FusionFlowEngine.syncClipPropsToFusionTextPlus(
                                props = finalProps,
                                comp = clip.fusionComposition,
                                frameHeight = 1080,
                                frameWidth = 1920
                            )
                        } else {
                            clip.fusionComposition
                        }
                        clip.copy(properties = finalProps, fusionComposition = nextComp)
                    }
                    clip.id in linkedAudioPartnerIds -> {
                        val ap = clip.properties.copy(
                            audioVolumeDb = donor.audioVolumeDb,
                            audioPan = donor.audioPan,
                            pitchSemitones = donor.pitchSemitones,
                            voiceIsolationEnabled = donor.voiceIsolationEnabled,
                            voiceIsolationAmount = donor.voiceIsolationAmount,
                            dialogueLevelerEnabled = donor.dialogueLevelerEnabled,
                            dialogueLevelerBgReduction = donor.dialogueLevelerBgReduction,
                            dialogueLevelerSoftness = donor.dialogueLevelerSoftness,
                            dialogueLevelerOutputGainDb = donor.dialogueLevelerOutputGainDb,
                            elasticWaveEnabled = donor.elasticWaveEnabled,
                            elasticWaveMode = donor.elasticWaveMode,
                            audioDuckingKeySend = donor.audioDuckingKeySend,
                            audioDuckingListen = donor.audioDuckingListen,
                            audioDuckingAmountDb = donor.audioDuckingAmountDb
                        )
                        val maxDur = clip.durationFrames.coerceAtLeast(0L)
                        val clampedIn = ap.fadeInFrames.coerceIn(0L, maxDur)
                        val clampedOut = ap.fadeOutFrames.coerceIn(0L, (maxDur - clampedIn).coerceAtLeast(0L))
                        clip.copy(properties = ap.copy(fadeInFrames = clampedIn, fadeOutFrames = clampedOut))
                    }
                    else -> clip
                }
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

internal fun ResolveViewModelImpl.mergeInspectorSectionProperties(
    base: TimelineClipProperties,
    section: InspectorSectionType,
    donor: TimelineClipProperties
): TimelineClipProperties = when (section) {
    InspectorSectionType.TRANSFORM -> base.copy(
        transformEnabled = donor.transformEnabled,
        zoomX = donor.zoomX,
        zoomY = donor.zoomY,
        zoomGang = donor.zoomGang,
        positionX = donor.positionX,
        positionY = donor.positionY,
        rotationAngle = donor.rotationAngle,
        anchorX = donor.anchorX,
        anchorY = donor.anchorY,
        pitch = donor.pitch,
        yaw = donor.yaw,
        flipH = donor.flipH,
        flipV = donor.flipV
    )
    InspectorSectionType.CROPPING -> base.copy(
        croppingEnabled = donor.croppingEnabled,
        cropLeft = donor.cropLeft,
        cropRight = donor.cropRight,
        cropTop = donor.cropTop,
        cropBottom = donor.cropBottom,
        cropSoftness = donor.cropSoftness,
        retainImagePosition = donor.retainImagePosition
    )
    InspectorSectionType.DYNAMIC_ZOOM -> base.copy(
        dynamicZoomEnabled = donor.dynamicZoomEnabled,
        dynamicZoomEase = donor.dynamicZoomEase,
        dynamicZoomStartLeft = donor.dynamicZoomStartLeft,
        dynamicZoomStartTop = donor.dynamicZoomStartTop,
        dynamicZoomStartRight = donor.dynamicZoomStartRight,
        dynamicZoomStartBottom = donor.dynamicZoomStartBottom,
        dynamicZoomEndLeft = donor.dynamicZoomEndLeft,
        dynamicZoomEndTop = donor.dynamicZoomEndTop,
        dynamicZoomEndRight = donor.dynamicZoomEndRight,
        dynamicZoomEndBottom = donor.dynamicZoomEndBottom
    )
    InspectorSectionType.COMPOSITE -> base.copy(
        compositeEnabled = donor.compositeEnabled,
        compositeMode = donor.compositeMode,
        opacity = donor.opacity
    )
    InspectorSectionType.SPEED_CHANGE -> base.copy(
        speedPercent = donor.speedPercent,
        reverseSpeed = donor.reverseSpeed,
        pitchCorrection = donor.pitchCorrection,
        retimeProcess = donor.retimeProcess
    )
    InspectorSectionType.STABILIZATION -> base.copy(
        stabilizationEnabled = donor.stabilizationEnabled,
        stabilizationMode = donor.stabilizationMode
    )
    InspectorSectionType.LENS_CORRECTION -> base.copy(
        lensDistortion = donor.lensDistortion,
        inputScalingOverride = donor.inputScalingOverride,
        superScaleMode = donor.superScaleMode
    )
    InspectorSectionType.TEXT_PLUS -> base.copy(
        textContent = base.textContent.ifBlank { donor.textContent },
        fontFamily = donor.fontFamily,
        fontWeight = donor.fontWeight,
        fontItalic = donor.fontItalic,
        fontSize = donor.fontSize,
        textColorHex = donor.textColorHex,
        textFillEnabled = donor.textFillEnabled,
        textFillOpacity = donor.textFillOpacity,
        textStrokeEnabled = donor.textStrokeEnabled,
        textStrokeWidth = donor.textStrokeWidth,
        textStrokeColorHex = donor.textStrokeColorHex,
        textStrokeOpacity = donor.textStrokeOpacity,
        textStrokeSoftness = donor.textStrokeSoftness,
        textOuterStrokeEnabled = donor.textOuterStrokeEnabled,
        textOuterStrokeWidth = donor.textOuterStrokeWidth,
        textOuterStrokeColorHex = donor.textOuterStrokeColorHex,
        textOuterStrokeOpacity = donor.textOuterStrokeOpacity,
        textDropShadow = donor.textDropShadow,
        textShadowColorHex = donor.textShadowColorHex,
        textShadowOpacity = donor.textShadowOpacity,
        textShadowOffsetX = donor.textShadowOffsetX,
        textShadowOffsetY = donor.textShadowOffsetY,
        textShadowBlur = donor.textShadowBlur,
        textBackgroundEnabled = donor.textBackgroundEnabled,
        textBackgroundOpacity = donor.textBackgroundOpacity,
        textBackgroundColorHex = donor.textBackgroundColorHex,
        textBackgroundCornerRadius = donor.textBackgroundCornerRadius,
        textBackgroundPaddingX = donor.textBackgroundPaddingX,
        textBackgroundPaddingY = donor.textBackgroundPaddingY,
        textBackgroundOffsetX = donor.textBackgroundOffsetX,
        textBackgroundOffsetY = donor.textBackgroundOffsetY,
        textBackgroundPerLine = donor.textBackgroundPerLine,
        textTracking = donor.textTracking,
        textAlignment = donor.textAlignment
    )
    InspectorSectionType.AUDIO_VOLUME_PAN -> base.copy(
        audioVolumeDb = donor.audioVolumeDb,
        audioPan = donor.audioPan,
        pitchSemitones = donor.pitchSemitones,
        fadeInFrames = donor.fadeInFrames,
        fadeOutFrames = donor.fadeOutFrames,
        fadeInCurve = donor.fadeInCurve,
        fadeOutCurve = donor.fadeOutCurve,
        elasticWaveEnabled = donor.elasticWaveEnabled,
        elasticWaveMode = donor.elasticWaveMode,
        audioDuckingKeySend = donor.audioDuckingKeySend,
        audioDuckingListen = donor.audioDuckingListen,
        audioDuckingAmountDb = donor.audioDuckingAmountDb
    )
    InspectorSectionType.AUDIO_VOICE_DIALOGUE -> base.copy(
        voiceIsolationEnabled = donor.voiceIsolationEnabled,
        voiceIsolationAmount = donor.voiceIsolationAmount,
        dialogueLevelerEnabled = donor.dialogueLevelerEnabled,
        dialogueLevelerBgReduction = donor.dialogueLevelerBgReduction,
        dialogueLevelerSoftness = donor.dialogueLevelerSoftness,
        dialogueLevelerOutputGainDb = donor.dialogueLevelerOutputGainDb
    )
    InspectorSectionType.EFFECTS -> base.copy(
        superScaleMode = donor.superScaleMode,
        lensDistortion = donor.lensDistortion
    )
    InspectorSectionType.FULL_CLIP -> donor.copy(
        textContent = base.textContent.ifBlank { donor.textContent }
    )
}

internal fun ResolveViewModelImpl.deleteInspectorPresetImpl(presetId: String) {
    var nextPresets: List<InspectorPreset> = emptyList()
    _uiState.update { cur ->
        nextPresets = cur.inspectorPresets.filterNot { it.id == presetId }
        cur.copy(
            inspectorPresets = nextPresets,
            statusBannerMessage = "Deleted Inspector Preset"
        )
    }
    persistInspectorPresets(nextPresets)
}

/**
 * Promotes a timeline clip (including generator, title, or OGraf configuration) into cross-project Power Bins.
 * タイムライン上のクリップ（ジェネレータ・タイトル・OGraf 設定を含む）をプロジェクト横断の Power Bin へ登録します。
 */
internal fun ResolveViewModelImpl.saveTimelineClipToPowerBinsImpl(clipId: String) {
    val snap = _uiState.value
    val proj = snap.activeProject
    val tl = proj.activeTimeline ?: return
    val clip = tl.clips.firstOrNull { it.id == clipId }
        ?: tl.clips.firstOrNull { it.id in snap.selectedTimelineClipIds }
        ?: return
    val backingMedia = clip.mediaPoolItemId?.let { mid ->
        proj.mediaPool.firstOrNull { it.id == mid }
            ?: snap.powerBinItems.firstOrNull { it.id == mid }
    }
    val ografManifest = clip.ografTemplateId?.let { tid ->
        snap.installedTemplatePackages.asSequence()
            .flatMap { it.templates.asSequence() }
            .firstOrNull { it.id == tid }
    } ?: backingMedia?.ografManifest

    val itemType = when {
        clip.ografTemplateId != null || ografManifest != null -> MediaItemType.OGRAF
        clip.generatorType == "Text+" || clip.trackType == TrackType.SUBTITLE -> MediaItemType.TITLE
        clip.generatorType != null -> MediaItemType.GENERATOR
        else -> backingMedia?.type ?: MediaItemType.VIDEO
    }
    val powerItem = MediaPoolItem(
        id = "pbin_${UUID.randomUUID().toString().take(8)}",
        binId = "power_master",
        name = clip.name.ifBlank { "Power Bin Template" },
        filePathOrUri = backingMedia?.filePathOrUri.orEmpty(),
        type = itemType,
        width = proj.settings.timelineResolutionWidth,
        height = proj.settings.timelineResolutionHeight,
        fps = proj.settings.timelineFrameRate,
        durationFrames = clip.durationFrames.coerceAtLeast(1L),
        videoCodec = when (itemType) {
            MediaItemType.OGRAF -> "OGraf Template"
            MediaItemType.TITLE -> "VFX Text+ Template"
            MediaItemType.GENERATOR -> clip.generatorType ?: "Generator Template"
            else -> backingMedia?.videoCodec ?: "Power Bin Clip"
        },
        clipColor = clip.clipColor,
        templateClipProperties = clip.properties,
        templateFusionComposition = clip.fusionComposition,
        templateGeneratorType = clip.generatorType,
        ografManifest = ografManifest,
        lottieJsonPayload = backingMedia?.lottieJsonPayload
    )
    var updatedPowerBins: List<MediaPoolItem> = emptyList()
    _uiState.update { cur ->
        updatedPowerBins = cur.powerBinItems + powerItem
        cur.copy(
            powerBinItems = updatedPowerBins,
            showPowerBins = true,
            statusBannerMessage = "Saved '${powerItem.name}' to Power Bins"
        )
    }
    persistPowerBinItems(updatedPowerBins)
}

internal fun ResolveViewModelImpl.normalizeSelectedAudioClipsImpl(
    clipIds: Set<String>,
    mode: String,
    targetLevel: Double,
    relativeMode: Boolean
) {
    appScope.launch(Dispatchers.Default) {
        normalizeSelectedAudioClipsSuspend(
            clipIds = clipIds,
            mode = mode,
            targetLevel = targetLevel,
            relativeMode = relativeMode
        )
    }
}

/**
 * Normalizes multiple selected audio clips on `Dispatchers.Default` in either `Independent` or
 * `Relative` mode across ITU-R BS.1770-4 LUFS (`-1.0 dBTP` ceiling), Sample Peak, or True Peak targets.
 *
 * 選択された複数の音声クリップを個別モードまたは相対バランス維持モードで一括正規化します
 * （ITU-R BS.1770-4 LUFS / Sample Peak / True Peak 対応）。
 */
internal suspend fun ResolveViewModelImpl.normalizeSelectedAudioClipsSuspendImpl(
    clipIds: Set<String>,
    mode: String,
    targetLevel: Double,
    relativeMode: Boolean
) = withContext(Dispatchers.Default) {
    val cur = _uiState.value
    val proj = cur.activeProject
    val tl = proj.activeTimeline ?: return@withContext
    val baseIds = clipIds.ifEmpty { cur.selectedTimelineClipIds }
    val resolvedAudioClips = LinkedHashMap<String, TimelineClip>()
    for (c in tl.clips) {
        if (c.id in baseIds) {
            val linked = c.linkedClipId?.let { lid -> tl.clips.firstOrNull { it.id == lid } }
            val aud = when {
                c.trackType == TrackType.AUDIO -> c
                linked?.trackType == TrackType.AUDIO -> linked
                else -> c
            }
            resolvedAudioClips[aud.id] = aud
        }
    }
    if (resolvedAudioClips.isEmpty()) {
        tl.clips.filter { it.trackType == TrackType.AUDIO && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
            .ifEmpty { tl.clips.filter { it.trackType == TrackType.AUDIO } }
            .forEach { resolvedAudioClips[it.id] = it }
    }
    if (resolvedAudioClips.isEmpty()) return@withContext

    val rawFps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
    val safeFps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(1.0, 240.0)
    val isSamplePeakMode = mode.contains("Sample", ignoreCase = true)
    val isTruePeakMode = mode.contains("True", ignoreCase = true)
    val safeTarget = targetLevel.takeIf { it.isFinite() }?.coerceIn(-60.0, 6.0)
        ?: if (isSamplePeakMode || isTruePeakMode) -1.0 else -14.0

    data class ClipMeasurement(
        val audioClip: TimelineClip,
        val partnerIds: Set<String>,
        val rawMetricDb: Double,
        val rawTruePeakDbtp: Double
    )

    val measurements = ArrayList<ClipMeasurement>(resolvedAudioClips.size)
    for (audioClip in resolvedAudioClips.values) {
        val linked = audioClip.linkedClipId?.let { lid -> tl.clips.firstOrNull { it.id == lid } }
        val (bs1770, samplePeakDb) = measureClipAudioBs1770AndSamplePeak(proj, tl, audioClip, safeFps)
        val truePeakDbtp = if (bs1770.truePeakDbtp.isFinite()) bs1770.truePeakDbtp.toDouble() else samplePeakDb
        val rawMetric = when {
            isSamplePeakMode -> samplePeakDb
            isTruePeakMode -> truePeakDbtp
            bs1770.integratedLufs.isFinite() && bs1770.integratedLufs > -69.0f -> bs1770.integratedLufs.toDouble()
            else -> -24.0
        }
        val partnerIds = if (cur.editLinkedSelection) {
            setOfNotNull(audioClip.id, linked?.id)
        } else {
            setOf(audioClip.id)
        }
        measurements.add(
            ClipMeasurement(
                audioClip = audioClip,
                partnerIds = partnerIds,
                rawMetricDb = rawMetric,
                rawTruePeakDbtp = truePeakDbtp
            )
        )
    }

    val targetGainByClipId = LinkedHashMap<String, Float>()
    if (relativeMode && measurements.size > 1) {
        val loudestEffective = measurements.maxOf { m ->
            m.rawMetricDb + m.audioClip.properties.audioVolumeDb.toDouble()
        }
        var sharedDelta = safeTarget - loudestEffective
        // Enforce -1.0 dBTP True-Peak ceiling ONLY in BS.1770-4 LUFS mode
        if (!isSamplePeakMode && !isTruePeakMode) {
            val maxSafeDeltaForTruePeak = measurements.minOf { m ->
                -1.0 - (m.rawTruePeakDbtp + m.audioClip.properties.audioVolumeDb.toDouble())
            }
            sharedDelta = min(sharedDelta, maxSafeDeltaForTruePeak)
        }
        for (m in measurements) {
            val nextVol = (m.audioClip.properties.audioVolumeDb.toDouble() + sharedDelta)
                .toFloat()
                .coerceIn(-100f, 30f)
            m.partnerIds.forEach { pid -> targetGainByClipId[pid] = nextVol }
        }
    } else {
        for (m in measurements) {
            val desiredVol = safeTarget - m.rawMetricDb
            val clampedVol = if (!isSamplePeakMode && !isTruePeakMode) {
                val maxVolByTruePeak = -1.0 - m.rawTruePeakDbtp
                min(desiredVol, maxVolByTruePeak)
            } else {
                desiredVol
            }
            val nextVol = clampedVol.toFloat().coerceIn(-100f, 30f)
            m.partnerIds.forEach { pid -> targetGainByClipId[pid] = nextVol }
        }
    }

    val unitStr = when {
        isSamplePeakMode -> "dBFS"
        isTruePeakMode -> "dBTP"
        else -> "LUFS"
    }
    val relLabel = if (relativeMode) "Relative" else "Independent"
    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Normalized ${measurements.size} clip(s) to ${"%.1f".format(Locale.US, safeTarget)} $unitStr ($mode, $relLabel)"
    ) { p ->
        p.copy(
            timelines = p.timelines.map { t ->
                if (t.id != tl.id) t
                else t.copy(
                    clips = t.clips.map { c ->
                        val assigned = targetGainByClipId[c.id]
                        if (assigned != null) {
                            val delta = assigned - c.properties.audioVolumeDb
                            c.copy(
                                properties = c.properties.copy(audioVolumeDb = assigned),
                                keyframes = shiftAudioVolumeKeyframes(c.keyframes, delta)
                            )
                        } else c
                    }
                )
            }
        )
    }
}

internal fun ResolveViewModelImpl.requestImportTemplateBundleImpl() {
    val hook = onImportTemplateBundleRequested
    if (hook != null) {
        hook.invoke()
    } else {
        _uiState.update {
            it.copy(statusBannerMessage = "Select a .drfx, .ograf, .lottie, .json, or .setting template bundle to import")
        }
    }
}

internal fun ResolveViewModelImpl.requestExportTemplateBundleImpl(packageId: String, asDrfx: Boolean) {
    val pkg = _uiState.value.installedTemplatePackages.firstOrNull { it.packageId == packageId }
        ?: _uiState.value.installedTemplatePackages.firstOrNull()
        ?: return
    val safeStem = pkg.packageName.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "TemplateBundle" }
    val result = if (asDrfx) {
        val outFile = File(exportsDir, "$safeStem.drfx")
        DrfxPackageEngine.exportAsDrfxBundle(pkg, outFile)
    } else {
        val manifest = pkg.templates.firstOrNull()
        if (manifest == null) {
            Result.failure(IllegalStateException("Package '${pkg.packageName}' has no OGraf manifest to export"))
        } else {
            val outFile = File(exportsDir, "$safeStem.ograf")
            DrfxPackageEngine.exportAsOgrafArchive(manifest, outFile)
        }
    }
    result.fold(
        onSuccess = { outFile ->
            onExportTemplateBundleRequested?.invoke(outFile.name, outFile)
            _uiState.update {
                it.copy(
                    lastExportedUriOrPath = outFile.absolutePath,
                    statusBannerMessage = "Exported template bundle '${outFile.name}'"
                )
            }
        },
        onFailure = { err ->
            _uiState.update {
                it.copy(statusBannerMessage = "Failed to export template bundle: ${err.message}")
            }
        }
    )
}

/**
 * Imports a `.drfx`, `.ograf`, or `.zip` motion-graphics template bundle into `templates/` and registers it in the catalog.
 * `.drfx` / `.ograf` / `.zip` テンプレートバンドルを展開・検証し、テンプレートカタログへ登録します。
 */
internal fun ResolveViewModelImpl.importTemplateBundleFileImpl(
    file: File,
    addOgrafToMediaPool: Boolean = file.name.endsWith(".ograf", ignoreCase = true)
): Result<InstalledTemplatePackage> {
    val res = DrfxPackageEngine.importBundleFile(file, templatesDir)
    return registerImportedTemplateBundleResult(res, addOgrafToMediaPool)
}

internal fun ResolveViewModelImpl.registerImportedTemplateBundleResultImpl(
    res: Result<InstalledTemplatePackage>,
    addOgrafToMediaPool: Boolean = false
): Result<InstalledTemplatePackage> {
    res.onSuccess { importedPkg ->
        var nextList: List<InstalledTemplatePackage> = emptyList()
        _uiState.update { cur ->
            val filtered = cur.installedTemplatePackages.filterNot { it.packageId == importedPkg.packageId }
            nextList = filtered + importedPkg
            cur.copy(
                installedTemplatePackages = nextList,
                statusBannerMessage = "Installed Template Bundle '${importedPkg.packageName}' (${importedPkg.templates.size} graphic(s))"
            )
        }
        persistTemplatePackages(nextList)

        if (addOgrafToMediaPool && importedPkg.templates.isNotEmpty()) {
            val manifest = importedPkg.templates.first()
            val proj = _uiState.value.activeProject
            val fps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            val durFrames = (manifest.defaultClipDurationSeconds() * fps).roundToLong().coerceAtLeast(24L)
            val item = MediaPoolItem(
                id = "media_ograf_${UUID.randomUUID().toString().take(8)}",
                binId = SourceTapeHelper.writableTargetBinId(_uiState.value.selectedBinId, proj.bins),
                name = manifest.name,
                filePathOrUri = importedPkg.installedFilePath,
                type = MediaItemType.OGRAF,
                width = proj.settings.timelineResolutionWidth,
                height = proj.settings.timelineResolutionHeight,
                fps = fps,
                durationFrames = durFrames,
                videoCodec = "EBU OGraf v1.0",
                audioChannels = 0,
                ografManifest = manifest
            )
            mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Imported OGraf '${manifest.name}'") { p ->
                p.copy(mediaPool = p.mediaPool + item)
            }
            _uiState.update {
                it.copy(
                    selectedMediaPoolItemIds = setOf(item.id),
                    sourceViewerMediaId = item.id,
                    sourceViewerFrame = 0L
                )
            }
        }
    }.onFailure { err ->
        _uiState.update {
            it.copy(statusBannerMessage = "Template import failed: ${err.message}")
        }
    }
    return res
}

internal fun ResolveViewModelImpl.importOgrafManifestFromJsonImpl(
    displayName: String,
    uriOrPath: String,
    jsonText: String
): MediaPoolItem? {
    val fallbackTitle = displayName.substringBeforeLast('.').ifBlank { "OGraf Graphic" }
    val manifest = OgrafAndLottieEngine.parseOgrafManifestJson(jsonText, fallbackTitle) ?: return null
    val pkg = InstalledTemplatePackage(
        packageId = "ograf_pkg_${manifest.id}",
        packageName = manifest.name,
        author = manifest.author,
        version = manifest.version,
        sourceFormat = "OGraf",
        templates = listOf(manifest),
        installedFilePath = uriOrPath
    )
    var nextList: List<InstalledTemplatePackage> = emptyList()
    _uiState.update { cur ->
        val filtered = cur.installedTemplatePackages.filterNot { it.packageId == pkg.packageId }
        nextList = filtered + pkg
        cur.copy(installedTemplatePackages = nextList)
    }
    persistTemplatePackages(nextList)

    val proj = _uiState.value.activeProject
    val fps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val durFrames = (manifest.defaultClipDurationSeconds() * fps).roundToLong().coerceAtLeast(24L)
    val item = MediaPoolItem(
        id = "media_ograf_${UUID.randomUUID().toString().take(8)}",
        binId = SourceTapeHelper.writableTargetBinId(_uiState.value.selectedBinId, proj.bins),
        name = manifest.name,
        filePathOrUri = uriOrPath,
        type = MediaItemType.OGRAF,
        width = proj.settings.timelineResolutionWidth,
        height = proj.settings.timelineResolutionHeight,
        fps = fps,
        nativeFps = fps,
        durationFrames = durFrames,
        videoCodec = "EBU OGraf v1.0",
        audioChannels = 0,
        ografManifest = manifest
    )
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Imported OGraf '${manifest.name}'") { p ->
        p.copy(mediaPool = p.mediaPool + item)
    }
    _uiState.update {
        it.copy(
            selectedMediaPoolItemIds = setOf(item.id),
            sourceViewerMediaId = item.id,
            sourceViewerFrame = 0L
        )
    }
    return item
}

internal fun ResolveViewModelImpl.importLottieFromJsonImpl(
    displayName: String,
    uriOrPath: String,
    jsonText: String
): MediaPoolItem? {
    if (!OgrafAndLottieEngine.isLottieJson(jsonText)) return null
    val defaultFps = _uiState.value.activeProject.settings.timelineFrameRate
        .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val probe = OgrafAndLottieEngine.parseLottieDimensionsAndDuration(jsonText, defaultFps)
    val width = (probe?.width ?: 1920).coerceAtLeast(16)
    val height = (probe?.height ?: 1080).coerceAtLeast(16)
    val fps = (probe?.fps?.takeIf { it.isFinite() && it > 0.0 } ?: defaultFps)
    val durFrames = (probe?.durationFrames ?: (3.0 * fps).roundToLong()).coerceAtLeast(1L)

    val item = MediaPoolItem(
        id = "media_lottie_${UUID.randomUUID().toString().take(8)}",
        binId = SourceTapeHelper.writableTargetBinId(_uiState.value.selectedBinId, _uiState.value.activeProject.bins),
        name = displayName.ifBlank { "Lottie_Animation.json" },
        filePathOrUri = uriOrPath,
        type = MediaItemType.LOTTIE,
        width = width,
        height = height,
        fps = fps,
        nativeFps = fps,
        durationFrames = durFrames,
        videoCodec = "Lottie Vector JSON",
        audioChannels = 0,
        lottieJsonPayload = jsonText
    )
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Imported Lottie Vector '${item.name}' (${width}x${height})") { p ->
        p.copy(mediaPool = p.mediaPool + item)
    }
    _uiState.update {
        it.copy(
            selectedMediaPoolItemIds = setOf(item.id),
            sourceViewerMediaId = item.id,
            sourceViewerFrame = 0L
        )
    }
    return item
}

/**
 * Publishes an authored [OgrafManifest] into a persistent custom Workshop template package and
 * optionally inserts a ready-to-play graphic instance onto the active timeline.
 *
 * 作成した [OgrafManifest] をカスタム Workshop テンプレートパッケージとして保存・公開し、
 * オプションで現在のタイムラインへ即座に配置します。
 */
internal fun ResolveViewModelImpl.publishWorkshopTemplateImpl(
    manifest: OgrafManifest,
    packageName: String = "Template Workshop Custom",
    insertOnTimeline: Boolean = false,
    fusionMacroComposition: FusionComposition? = null,
    sourceFormat: String = "Workshop"
) {
    val cleanPkgName = packageName.trim().ifBlank { "Template Workshop Custom" }
    val pkgId = "workshop_pkg_${cleanPkgName.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_")}"
    var nextPackages: List<InstalledTemplatePackage> = emptyList()
    _uiState.update { cur ->
        val existingPkg = cur.installedTemplatePackages.firstOrNull { it.packageId == pkgId }
        val effectiveSourceFormat = sourceFormat.trim().ifBlank { existingPkg?.sourceFormat ?: "Workshop" }
        val effectiveMacroComposition = fusionMacroComposition ?: existingPkg?.fusionMacroComposition
        val updatedPkg = if (existingPkg != null) {
            val mergedTemplates = existingPkg.templates.filterNot { it.id == manifest.id } + manifest
            existingPkg.copy(
                packageName = cleanPkgName,
                sourceFormat = effectiveSourceFormat,
                templates = mergedTemplates,
                fusionMacroComposition = effectiveMacroComposition,
                archived = false
            )
        } else {
            InstalledTemplatePackage(
                packageId = pkgId,
                packageName = cleanPkgName,
                author = manifest.author,
                version = manifest.version,
                sourceFormat = effectiveSourceFormat,
                archived = false,
                templates = listOf(manifest),
                fusionMacroComposition = effectiveMacroComposition
            )
        }
        nextPackages = cur.installedTemplatePackages.filterNot { it.packageId == pkgId } + updatedPkg
        cur.copy(
            installedTemplatePackages = nextPackages,
            statusBannerMessage = "Published '${manifest.name}' to '$cleanPkgName'"
        )
    }
    persistTemplatePackages(nextPackages)

    if (insertOnTimeline) {
        val baseTl = ensureActiveTimelineForEdit(null)
        val fps = _uiState.value.activeProject.settings.timelineFrameRate
            .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val durFrames = (manifest.defaultClipDurationSeconds() * fps).roundToLong().coerceAtLeast(24L)
        val schedule = manifest.buildInitialSchedule(durFrames, fps)
        val newClipId = "ograf_${UUID.randomUUID().toString().take(8)}"

        mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Inserted Workshop Graphic '${manifest.name}' on Timeline"
        ) { proj ->
            val curTl = proj.activeTimeline ?: baseTl
            val ph = curTl.playheadFrame
            val endF = ph + durFrames
            val vTracks = curTl.tracks.filter { it.type == TrackType.VIDEO }.sortedBy { it.index }
            val occupiedMax = curTl.clips
                .filter { it.trackType == TrackType.VIDEO && it.recordStartFrame < endF && it.recordEndFrame > ph }
                .maxOfOrNull { it.trackIndex } ?: 0
            val targetTrackIdx = maxOf(2, occupiedMax + 1)
            val updatedTracks = if (vTracks.any { it.index == targetTrackIdx }) {
                curTl.tracks
            } else {
                (curTl.tracks + TimelineTrack(
                    id = "v$targetTrackIdx",
                    type = TrackType.VIDEO,
                    index = targetTrackIdx,
                    name = "Video $targetTrackIdx"
                )).sortedWith(compareBy({ it.type.ordinal }, { it.index }))
            }
            val newClip = TimelineClip(
                id = newClipId,
                mediaPoolItemId = null,
                name = manifest.name,
                trackType = TrackType.VIDEO,
                trackIndex = targetTrackIdx,
                recordStartFrame = ph,
                durationFrames = durFrames,
                sourceStartFrame = 0L,
                sourceMaxFrames = durFrames * 8L,
                clipColor = "Violet",
                generatorType = "OGraf:${manifest.id}",
                ografTemplateId = manifest.id,
                ografValues = manifest.defaultValuesMap(),
                ografScheduledActions = schedule
            )
            val updatedTl = curTl.copy(tracks = updatedTracks, clips = curTl.clips + newClip)
            proj.copy(
                timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it },
                activeTimelineId = curTl.id
            )
        }
        _uiState.update { it.copy(selectedTimelineClipIds = setOf(newClipId)) }
    }
}

internal fun ResolveViewModelImpl.toggleTemplatePackageArchivedImpl(packageId: String) {
    var nextPackages: List<InstalledTemplatePackage> = emptyList()
    var banner = "Updated Template Package"
    _uiState.update { cur ->
        nextPackages = cur.installedTemplatePackages.map { pkg ->
            if (pkg.packageId == packageId) {
                val nextArch = !pkg.archived
                banner = if (nextArch) "Archived '${pkg.packageName}'" else "Restored '${pkg.packageName}'"
                pkg.copy(archived = nextArch)
            } else pkg
        }
        cur.copy(
            installedTemplatePackages = nextPackages,
            statusBannerMessage = banner
        )
    }
    persistTemplatePackages(nextPackages)
}

internal fun ResolveViewModelImpl.uninstallTemplatePackageImpl(packageId: String) {
    val target = _uiState.value.installedTemplatePackages.firstOrNull { it.packageId == packageId } ?: return
    if (target.installedFilePath.isNotBlank()) {
        runCatching {
            val f = File(target.installedFilePath)
            if (f.exists() && f.canonicalPath.startsWith(templatesDir.canonicalPath)) {
                f.deleteRecursively()
            }
        }
    }
    var nextPackages: List<InstalledTemplatePackage> = emptyList()
    _uiState.update { cur ->
        nextPackages = cur.installedTemplatePackages.filterNot { it.packageId == packageId }
        cur.copy(
            installedTemplatePackages = nextPackages,
            statusBannerMessage = "Uninstalled '${target.packageName}'"
        )
    }
    persistTemplatePackages(nextPackages)
}
