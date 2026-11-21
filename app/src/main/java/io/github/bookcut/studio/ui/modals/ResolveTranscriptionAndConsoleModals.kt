/**
 * Automated Subtitle Generator, Text-Based Audio Transcription Editor, and Floating Scripting/AI Console.
 *
 * Provides [CreateSubtitlesFromAudioModalDialog] for generating timed subtitle tracks from speech,
 * [AudioTranscriptionModalDialog] for word/segment text-based NLE rough-cut editing (`Insert` / `Append` /
 * speaker search), and [ScriptingAndAiConsoleWindow] supporting Python 3, Lua, and AI Copilot automation.
 *
 * 【日本語】
 * 音声からの自動字幕生成、テキストベース文字起こし編集モーダル、およびフローティング・スクリプティング／AIコンソール。
 * 音声トラックから字幕を生成する [CreateSubtitlesFromAudioModalDialog]、文字起こしテキストからタイムラインへインサート／アペンド編集できる
 * [AudioTranscriptionModalDialog]、および Python 3・Lua・AI Copilot 対応の [ScriptingAndAiConsoleWindow] を提供します。
 */
package io.github.bookcut.studio.ui.modals

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.i18n.LocalResolveUiLang
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.AutoCaptionOptions
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.model.UndoStackDomain
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.LocalTextFieldFocusNotifier
import io.github.bookcut.studio.core.ui.trackResolveTextFieldFocus
import io.github.bookcut.studio.core.ui.ResolveLogoEmblem
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ============================================================================
// 4. CREATE SUBTITLES FROM AUDIO / 音声から字幕を自動生成 (`Timeline > AI Tools > Create Subtitles from Audio...`)
// ============================================================================

/**
 * Create Subtitles from Audio modal (`Timeline > AI Tools > Create Subtitles from Audio...`) configuring
 * language detection, preset formatting (Broadcast, Netflix, Teletext, Custom), max characters per line, and line count.
 *
 * 【日本語】
 * 言語選択、字幕プリセット、1行あたりの最大文字数、行数（シングル／ダブル）を指定して音声トラックから字幕トラックを自動生成するモーダル。
 */
@Composable
fun CreateSubtitlesFromAudioModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showCreateSubtitlesFromAudioModal = false) } }
) {
    val context = LocalContext.current
    val isJa = LocalResolveUiLang.current.isJa

    val languages = remember {
        listOf("Auto", "Japanese", "English", "Korean", "Mandarin Simplified", "Spanish", "French", "German")
    }
    val presets = remember {
        listOf("Subtitle Default", "Streaming Cinema", "Teletext")
    }

    var selectedLanguage by remember { mutableStateOf(if (isJa) "Japanese" else "Auto") }
    var languageMenuExpanded by remember { mutableStateOf(false) }
    var captionPreset by remember { mutableStateOf("Subtitle Default") }
    var charsPerLine by remember { mutableIntStateOf(if (isJa) 20 else 42) }
    var lineBreak by remember { mutableStateOf("Single") } // Single, Double
    var gapFrames by remember { mutableIntStateOf(0) }
    var extendedLanguageSupport by remember {
        mutableStateOf(
            state.extrasPackages.any {
                it.name.contains("Transcription", ignoreCase = true) && it.status == "installed"
            }
        )
    }
    var includeSpeakerName by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 480.dp, max = 600.dp)
                .fillMaxWidth(0.84f)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp)),
            shape = RoundedCornerShape(8.dp),
            color = ResolveColors.PanelBodyBg
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ModalTitleHeader(
                    title = rStr("Create Subtitles from Audio", "オーディオから字幕を作成"),
                    subtitle = state.activeProject.activeTimeline?.name ?: "Timeline 1",
                    onClose = onDismiss
                )
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Language Dropdown Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = rStr("Language", "言語"),
                            fontSize = 11.sp,
                            color = ResolveColors.TextSecondary,
                            modifier = Modifier.width(140.dp)
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp)
                                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(4.dp))
                                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                    .clickable { languageMenuExpanded = true }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = selectedLanguage,
                                    fontSize = 11.sp,
                                    color = ResolveColors.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text("▾", fontSize = 11.sp, color = ResolveColors.TextMuted)
                            }
                            DropdownMenu(
                                expanded = languageMenuExpanded,
                                onDismissRequest = { languageMenuExpanded = false },
                                containerColor = ResolveColors.PanelHeaderBg
                            ) {
                                languages.forEach { lang ->
                                    DropdownMenuItem(
                                        text = { Text(lang, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                        onClick = {
                                            selectedLanguage = lang
                                            if (lang == "Japanese" && charsPerLine == 42) charsPerLine = 20
                                            languageMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Caption Preset Chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = rStr("Caption Preset", "キャプションプリセット"),
                            fontSize = 11.sp,
                            color = ResolveColors.TextSecondary,
                            modifier = Modifier.width(140.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            presets.forEach { preset ->
                                SmallFilterChip(
                                    label = preset,
                                    active = captionPreset == preset,
                                    onClick = { captionPreset = preset }
                                )
                            }
                        }
                    }

                    // Maximum Characters per Line + Quick 20 (JP YouTube) Chip
                    ResolveParameterSlider(
                        label = rStr("Max Chars/Line", "1行の最大文字数"),
                        value = charsPerLine.toFloat(),
                        valueRange = 1f..60f,
                        onValueChange = { charsPerLine = it.roundToInt().coerceIn(1, 60) },
                        defaultValue = 42f,
                        decimals = 0
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Spacer(Modifier.width(140.dp))
                        SmallFilterChip(
                            label = "20 (JP YouTube)",
                            active = charsPerLine == 20,
                            onClick = { charsPerLine = 20 }
                        )
                        SmallFilterChip(
                            label = "14 (9:16 Short)",
                            active = charsPerLine == 14,
                            onClick = { charsPerLine = 14 }
                        )
                        SmallFilterChip(
                            label = "42 (Default)",
                            active = charsPerLine == 42,
                            onClick = { charsPerLine = 42 }
                        )
                    }

                    // Lines: Single / Double
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = rStr("Lines", "行数"),
                            fontSize = 11.sp,
                            color = ResolveColors.TextSecondary,
                            modifier = Modifier.width(140.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallFilterChip(
                                label = rStr("Single", "1行 (Single)"),
                                active = lineBreak == "Single",
                                onClick = { lineBreak = "Single" }
                            )
                            SmallFilterChip(
                                label = rStr("Double", "2行 (Double)"),
                                active = lineBreak == "Double",
                                onClick = { lineBreak = "Double" }
                            )
                        }
                    }

                    // Gap Between Subtitles (0..10 frames)
                    ResolveParameterSlider(
                        label = rStr("Gap (frames)", "字幕間のギャップ"),
                        value = gapFrames.toFloat(),
                        valueRange = 0f..10f,
                        onValueChange = { gapFrames = it.roundToInt().coerceIn(0, 10) },
                        defaultValue = 0f,
                        decimals = 0
                    )

                    // Checkboxes: Extended Language Support & Include Speaker Name
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { extendedLanguageSupport = !extendedLanguageSupport },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = extendedLanguageSupport,
                            onCheckedChange = { extendedLanguageSupport = it },
                            colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = rStr("Extended Language Support (60 Languages)", "拡張言語サポート（60言語パック）"),
                            fontSize = 11.sp,
                            color = ResolveColors.TextPrimary
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { includeSpeakerName = !includeSpeakerName },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = includeSpeakerName,
                            onCheckedChange = { includeSpeakerName = it },
                            colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = rStr("Include Speaker Name", "話者名を含める"),
                            fontSize = 11.sp,
                            color = ResolveColors.TextPrimary
                        )
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    ResolvePillButton(
                        text = rStr("Cancel", "キャンセル"),
                        onClick = onDismiss
                    )
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = rStr("Create", "作成"),
                        isPrimaryAccent = true,
                        onClick = {
                            val opts = AutoCaptionOptions(
                                language = selectedLanguage,
                                captionPreset = captionPreset,
                                charsPerLine = charsPerLine,
                                lineBreak = lineBreak,
                                gapFrames = gapFrames,
                                extendedLanguageSupport = extendedLanguageSupport,
                                includeSpeakerName = includeSpeakerName
                            )
                            val beforeRev = controller.uiState.value.undoRevision
                            controller.executeCreateSubtitlesFromAudio(opts)
                            if (controller.uiState.value.undoRevision == beforeRev) {
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Created Subtitles from Audio"
                                ) { p ->
                                    val curTl = p.activeTimeline ?: return@mutateProject p
                                    AudioSilenceAndTranscriptEngine.createSubtitlesOnTimeline(
                                        context = context,
                                        project = p,
                                        timeline = curTl,
                                        options = opts
                                    ).first
                                }
                            }
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}

// ============================================================================
// 5. AUDIO TRANSCRIPTION TEXT-BASED EDITOR / 音声文字起こしテキストベース編集 (`Timeline > AI Tools > Audio Transcription`)
// ============================================================================

/**
 * Text-Based Audio Transcription Editor (`Timeline > AI Tools > Audio Transcription`) enabling transcript search,
 * filler-word/silence filtering, click-to-seek timecode sync, and `Insert` / `Append` text-driven timeline assembly.
 *
 * 【日本語】
 * 音声文字起こし結果の検索、フィラー・無音区間フィルタリング、単語クリックによるプレイヘッド同期、
 * 選択テキスト範囲のタイムラインへのインサート／アペンド編集を行うテキストベース編集モーダル。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioTranscriptionModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showAudioTranscriptionModal = false) } }
) {
    val context = LocalContext.current
    val isJa = LocalResolveUiLang.current.isJa
    val project = state.activeProject
    val timeline = project.activeTimeline

    val audiblePoolItems = remember(project.mediaPool) {
        project.mediaPool.filter {
            it.type == MediaItemType.VIDEO || it.type == MediaItemType.AUDIO || it.type == MediaItemType.MULTICAM_CLIP
        }
    }

    var activeMediaId by remember(state.transcriptionTargetMediaId, audiblePoolItems) {
        val initial = state.transcriptionTargetMediaId
            ?: state.sourceViewerMediaId?.takeIf { sid -> audiblePoolItems.any { it.id == sid } }
            ?: state.selectedMediaPoolItemIds.firstOrNull { sid -> audiblePoolItems.any { it.id == sid } }
            ?: timeline?.clips?.firstOrNull { it.id in state.selectedTimelineClipIds }?.mediaPoolItemId
            ?: audiblePoolItems.firstOrNull()?.id
            ?: ""
        mutableStateOf(initial)
    }

    val currentMediaItem: MediaPoolItem? = project.mediaPool.firstOrNull { it.id == activeMediaId }
        ?: audiblePoolItems.firstOrNull()

    // Auto-transcribe immediately when opening on an untranscribed clip
    LaunchedEffect(currentMediaItem?.id) {
        val item = currentMediaItem ?: return@LaunchedEffect
        if (item.transcription == null) {
            controller.transcribeMediaClips(setOf(item.id))
            val refreshed = controller.uiState.value.activeProject.mediaPool.firstOrNull { it.id == item.id }
            if (refreshed?.transcription == null) {
                val generated = AudioSilenceAndTranscriptEngine.generateClipTranscription(context, item, "Auto")
                controller.mutateProject(null) { p ->
                    p.copy(mediaPool = p.mediaPool.map { if (it.id == item.id) it.copy(transcription = generated) else it })
                }
            }
        }
    }

    var searchQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var selectedStartFrame by remember(currentMediaItem?.id) { mutableStateOf<Long?>(null) }
    var selectedEndFrame by remember(currentMediaItem?.id) { mutableStateOf<Long?>(null) }

    val transcript = currentMediaItem?.transcription
    val allWords = remember(transcript) {
        transcript?.segments?.flatMap { it.words }.orEmpty()
    }
    val silenceWordsCount = allWords.count { it.isSilence || it.text == "(...)" }
    val fillerWordsCount = allWords.count { it.isFiller }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 580.dp, max = 780.dp)
                .fillMaxWidth(0.92f)
                .heightIn(min = 420.dp, max = 640.dp)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp)),
            shape = RoundedCornerShape(8.dp),
            color = ResolveColors.PanelBodyBg
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ModalTitleHeader(
                    title = rStr("Audio Transcription", "オーディオ文字起こし"),
                    subtitle = currentMediaItem?.name ?: rStr("No Audible Clip", "音声クリップなし"),
                    onClose = onDismiss
                )
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

                // Clip Selector + 1-Click Silence & Filler Removal Bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (audiblePoolItems.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = rStr("Clip:", "クリップ:"),
                                fontSize = 10.sp,
                                color = ResolveColors.TextMuted
                            )
                            audiblePoolItems.forEach { item ->
                                SmallFilterChip(
                                    label = item.name,
                                    active = item.id == currentMediaItem?.id,
                                    onClick = { activeMediaId = item.id }
                                )
                            }
                        }
                    }

                    // Search & Replace Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ResolveTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = rStr("Search transcript...", "文字起こしを検索..."),
                            modifier = Modifier.weight(1f)
                        )
                        ResolveTextField(
                            value = replaceQuery,
                            onValueChange = { replaceQuery = it },
                            placeholder = rStr("Replace with...", "置換後の語句..."),
                            modifier = Modifier.weight(1f)
                        )
                        ResolvePillButton(
                            text = rStr("Replace All", "すべて置換"),
                            height = 26.dp,
                            enabled = searchQuery.isNotBlank() && currentMediaItem != null && transcript != null,
                            onClick = {
                                val item = currentMediaItem ?: return@ResolvePillButton
                                val tr = transcript ?: return@ResolvePillButton
                                val updatedSegs = tr.segments.map { seg ->
                                    val newWords = seg.words.map { w ->
                                        if (w.text.contains(searchQuery, ignoreCase = true)) {
                                            w.copy(text = w.text.replace(searchQuery, replaceQuery, ignoreCase = true))
                                        } else w
                                    }
                                    seg.copy(
                                        words = newWords,
                                        text = seg.text.replace(searchQuery, replaceQuery, ignoreCase = true)
                                    )
                                }
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Updated Transcript Text"
                                ) { p ->
                                    p.copy(
                                        mediaPool = p.mediaPool.map {
                                            if (it.id == item.id) it.copy(transcription = tr.copy(segments = updatedSegs)) else it
                                        }
                                    )
                                }
                            }
                        )
                    }

                    // 1-Click Remove (...) Silences & Remove Filler Words Buttons
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ResolvePillButton(
                            text = if (isJa) "無音 (...) を一括リップル削除 ($silenceWordsCount)"
                            else "Remove All (...) Silences ($silenceWordsCount)",
                            height = 25.dp,
                            isPrimaryAccent = silenceWordsCount > 0,
                            enabled = silenceWordsCount > 0 && currentMediaItem != null,
                            onClick = {
                                val item = currentMediaItem ?: return@ResolvePillButton
                                val tr = transcript ?: return@ResolvePillButton
                                val intervals = tr.segments.flatMap { it.words }
                                    .filter { it.isSilence || it.text == "(...)" }
                                    .map { it.startFrame to it.endFrame }
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Removed ${intervals.size} (...) silence gaps"
                                ) { p ->
                                    val curTl = p.activeTimeline
                                    val nextTl = if (curTl != null) {
                                        AudioSilenceAndTranscriptEngine.rippleDeleteTranscriptWords(
                                            timeline = curTl,
                                            mediaItemId = item.id,
                                            removeIntervalsSourceFrames = intervals,
                                            crossFadeFrames = 2L
                                        )
                                    } else null
                                    val cleanedSegs = tr.segments.map { s ->
                                        s.copy(words = s.words.filterNot { it.isSilence || it.text == "(...)" })
                                    }
                                    p.copy(
                                        mediaPool = p.mediaPool.map {
                                            if (it.id == item.id) it.copy(transcription = tr.copy(segments = cleanedSegs)) else it
                                        },
                                        timelines = if (nextTl != null) {
                                            p.timelines.map { if (it.id == nextTl.id) nextTl else it }
                                        } else p.timelines
                                    )
                                }
                            }
                        )

                        ResolvePillButton(
                            text = if (isJa) "フィラー語 (えー/あの/um) を一括削除 ($fillerWordsCount)"
                            else "Remove Filler Words ($fillerWordsCount)",
                            height = 25.dp,
                            enabled = fillerWordsCount > 0 && currentMediaItem != null,
                            onClick = {
                                val item = currentMediaItem ?: return@ResolvePillButton
                                val tr = transcript ?: return@ResolvePillButton
                                val intervals = tr.segments.flatMap { it.words }
                                    .filter { it.isFiller }
                                    .map { it.startFrame to it.endFrame }
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Removed ${intervals.size} filler words"
                                ) { p ->
                                    val curTl = p.activeTimeline
                                    val nextTl = if (curTl != null) {
                                        AudioSilenceAndTranscriptEngine.rippleDeleteTranscriptWords(
                                            timeline = curTl,
                                            mediaItemId = item.id,
                                            removeIntervalsSourceFrames = intervals,
                                            crossFadeFrames = 2L
                                        )
                                    } else null
                                    val cleanedSegs = tr.segments.map { s ->
                                        val kept = s.words.filterNot { it.isFiller }
                                        s.copy(
                                            words = kept,
                                            text = kept.filterNot { it.isSilence }.joinToString(if (tr.language == "ja") "" else " ") { it.text }
                                        )
                                    }
                                    p.copy(
                                        mediaPool = p.mediaPool.map {
                                            if (it.id == item.id) it.copy(transcription = tr.copy(segments = cleanedSegs)) else it
                                        },
                                        timelines = if (nextTl != null) {
                                            p.timelines.map { if (it.id == nextTl.id) nextTl else it }
                                        } else p.timelines
                                    )
                                }
                            }
                        )
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

                // Word-Level Clickable Transcript Segments Body
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (transcript == null || transcript.segments.isEmpty()) {
                        Text(
                            text = rStr("No speech segments detected.", "音声セグメントが見つかりません。"),
                            fontSize = 12.sp,
                            color = ResolveColors.TextMuted
                        )
                    } else {
                        val fps = currentMediaItem?.fps?.takeIf { it > 0.0 } ?: 24.0
                        for (seg in transcript.segments) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ResolveColors.SubToolbarBg, RoundedCornerShape(6.dp))
                                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = TimecodeUtils.framesToTimecode(seg.startFrame, fps, currentMediaItem.startTc),
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.CoralRed
                                    )
                                    BadgeTag(
                                        text = seg.speaker,
                                        bgColor = ResolveColors.TokenChipBg,
                                        fgColor = ResolveColors.TextSecondary
                                    )
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    val wordsToShow = seg.words.ifEmpty {
                                        listOf(
                                            io.github.bookcut.studio.core.model.TranscriptionWord(
                                                text = seg.text,
                                                startFrame = seg.startFrame,
                                                endFrame = seg.endFrame
                                            )
                                        )
                                    }
                                    for (word in wordsToShow) {
                                        val isSearchHit = searchQuery.isNotBlank() &&
                                            word.text.contains(searchQuery, ignoreCase = true)
                                        val inSelectedRange = selectedStartFrame != null &&
                                            selectedEndFrame != null &&
                                            word.startFrame >= selectedStartFrame!! &&
                                            word.endFrame <= selectedEndFrame!!

                                        val chipBg = when {
                                            inSelectedRange -> ResolveColors.CoralRed.copy(alpha = 0.38f)
                                            isSearchHit -> Color(0xFF1E5631)
                                            word.isSilence || word.text == "(...)" -> Color(0xFF3A2324)
                                            word.isFiller -> Color(0xFF473B16)
                                            else -> ResolveColors.InputFieldBg
                                        }
                                        val chipBorder = when {
                                            inSelectedRange -> ResolveColors.CoralRed
                                            word.isSilence || word.text == "(...)" -> ResolveColors.CoralRed.copy(alpha = 0.65f)
                                            word.isFiller -> ResolveColors.MeterWarnYellow.copy(alpha = 0.8f)
                                            else -> ResolveColors.SubtleBorder
                                        }
                                        val chipTextCol = when {
                                            word.isSilence || word.text == "(...)" -> Color(0xFFFF9E94)
                                            word.isFiller -> ResolveColors.MeterWarnYellow
                                            else -> ResolveColors.TextPrimary
                                        }

                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(chipBg)
                                                .border(1.dp, chipBorder, RoundedCornerShape(4.dp))
                                                .clickable {
                                                    // Toggle/extend selection range + seek Source & Timeline playhead!
                                                    if (selectedStartFrame == null || (selectedEndFrame != null && selectedEndFrame != selectedStartFrame)) {
                                                        selectedStartFrame = word.startFrame
                                                        selectedEndFrame = word.endFrame
                                                    } else {
                                                        val a = min(selectedStartFrame!!, word.startFrame)
                                                        val b = max(selectedEndFrame ?: word.endFrame, word.endFrame)
                                                        selectedStartFrame = a
                                                        selectedEndFrame = b
                                                    }
                                                    controller.seekSourceFrame(word.startFrame)
                                                    // Also seek active timeline playhead if clip is on timeline
                                                    val matchingTlClip = timeline?.clips?.firstOrNull { c ->
                                                        c.mediaPoolItemId == currentMediaItem.id &&
                                                            word.startFrame >= c.sourceStartFrame &&
                                                            word.startFrame < c.sourceStartFrame + c.durationFrames
                                                    }
                                                    if (matchingTlClip != null) {
                                                        val tlFrame = matchingTlClip.recordStartFrame +
                                                            (word.startFrame - matchingTlClip.sourceStartFrame)
                                                        controller.seekTimelineFrame(tlFrame)
                                                    }
                                                }
                                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                        ) {
                                            Text(
                                                text = word.text,
                                                fontSize = 11.sp,
                                                fontFamily = if (word.isSilence) FontFamily.Monospace else FontFamily.SansSerif,
                                                color = chipTextCol
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ResolvePillButton(
                        text = rStr("Insert", "インサート"),
                        enabled = currentMediaItem != null,
                        onClick = {
                            val item = currentMediaItem ?: return@ResolvePillButton
                            val inF = selectedStartFrame ?: 0L
                            val outF = selectedEndFrame ?: item.durationFrames
                            val subMarked = item.copy(markInFrame = inF, markOutFrame = max(inF + 1L, outF))
                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Inserted Transcript Selection"
                            ) { p ->
                                val tl = p.activeTimeline ?: return@mutateProject p
                                val nextTl = TimelineEditEngine.executeEdit(
                                    timeline = tl,
                                    mediaItem = subMarked,
                                    action = EditActionType.INSERT_F9,
                                    projectFps = p.settings.timelineFrameRate,
                                    mediaPool = p.mediaPool
                                )
                                p.copy(timelines = p.timelines.map { if (it.id == tl.id) nextTl else it })
                            }
                        }
                    )
                    ResolvePillButton(
                        text = rStr("Append", "末尾に追加"),
                        enabled = currentMediaItem != null,
                        onClick = {
                            val item = currentMediaItem ?: return@ResolvePillButton
                            val inF = selectedStartFrame ?: 0L
                            val outF = selectedEndFrame ?: item.durationFrames
                            val subMarked = item.copy(markInFrame = inF, markOutFrame = max(inF + 1L, outF))
                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Appended Transcript Selection"
                            ) { p ->
                                val tl = p.activeTimeline ?: return@mutateProject p
                                val nextTl = TimelineEditEngine.executeEdit(
                                    timeline = tl,
                                    mediaItem = subMarked,
                                    action = EditActionType.APPEND_AT_END_SHIFT_F12,
                                    projectFps = p.settings.timelineFrameRate,
                                    mediaPool = p.mediaPool
                                )
                                p.copy(timelines = p.timelines.map { if (it.id == tl.id) nextTl else it })
                            }
                        }
                    )
                    ResolvePillButton(
                        text = rStr("Create Subtitles...", "字幕を作成..."),
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    showAudioTranscriptionModal = false,
                                    showCreateSubtitlesFromAudioModal = true
                                )
                            }
                        }
                    )
                    Spacer(Modifier.weight(1f))
                    ResolvePillButton(
                        text = rStr("Close", "閉じる"),
                        isPrimaryAccent = true,
                        onClick = onDismiss
                    )
                }
            }
        }
    }
}

// ============================================================================
// 6. DRAGGABLE FLOATING CONSOLE / フローティングコンソール (`Workspace > Console`: Py3 / Lua / AI Copilot)
// ============================================================================

/**
 * Non-blocking draggable Console & AI Copilot window (`Workspace > Console`) with interactive `Py3`, `Lua`,
 * and `AI` tabs, command history (`Up`/`Down`), live workspace object inspection, and log copy/clear controls.
 *
 * 【日本語】
 * `Py3`・`Lua` スクリプト実行環境と `AI` コパイロット統合を備えたドラッグ移動可能なフローティングコンソールウィンドウ（`Workspace > Console`）。
 */
@Composable
fun ScriptingAndAiConsoleWindow(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onClose: () -> Unit = { controller.updateUi { it.copy(showScriptingConsoleWindow = false) } }
) {
    val context = LocalContext.current
    val isJa = LocalResolveUiLang.current.isJa
    val focusNotifier = LocalTextFieldFocusNotifier.current

    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    var activeModeTab by remember { mutableStateOf("AI") } // "Py3", "Lua", "AI"
    var logFilter by remember { mutableStateOf("All") } // "All", "Warnings", "Errors"
    var commandInput by remember { mutableStateOf("") }
    val logScrollState = rememberScrollState()

    val filteredLogs = remember(state.consoleLogEntries, logFilter) {
        state.consoleLogEntries.filter { entry ->
            when (logFilter) {
                "Errors" -> entry.isError || entry.domain.equals("Error", ignoreCase = true)
                "Warnings" -> entry.domain.equals("Warning", ignoreCase = true) || entry.text.contains("warn", ignoreCase = true)
                else -> true
            }
        }
    }

    LaunchedEffect(filteredLogs.size) {
        logScrollState.animateScrollTo(logScrollState.maxValue)
    }

    fun submitCommand(rawCmd: String) {
        val trimmed = rawCmd.trim()
        if (trimmed.isEmpty()) return
        val beforeCount = controller.uiState.value.consoleLogEntries.size
        when (activeModeTab) {
            "Py3" -> {
                val res = controller.executeConsoleScript("Py3", trimmed)
                if (controller.uiState.value.consoleLogEntries.size == beforeCount && res.isBlank()) {
                    ResolveScriptingEngine.executeScript("Py3", trimmed, controller, context)
                }
            }
            "Lua" -> {
                val res = controller.executeConsoleScript("Lua", trimmed)
                if (controller.uiState.value.consoleLogEntries.size == beforeCount && res.isBlank()) {
                    ResolveScriptingEngine.executeScript("Lua", trimmed, controller, context)
                }
            }
            else -> {
                val res = controller.executeAiCopilotPrompt(trimmed)
                if (controller.uiState.value.consoleLogEntries.size == beforeCount && res.isBlank()) {
                    ResolveScriptingEngine.executeAiCopilotPrompt(trimmed, controller, context)
                }
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomEnd
    ) {
        Surface(
            modifier = Modifier
                .padding(end = 20.dp, bottom = 46.dp)
                .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
                .widthIn(min = 500.dp, max = 720.dp)
                .fillMaxWidth(0.68f)
                .height(410.dp)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp)),
            shape = RoundedCornerShape(8.dp),
            color = ResolveColors.PanelBodyBg,
            shadowElevation = 14.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Draggable Title Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .background(ResolveColors.GlobalBarBg)
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                dragOffsetX = (dragOffsetX + dragAmount.x).coerceIn(-900f, 300f)
                                dragOffsetY = (dragOffsetY + dragAmount.y).coerceIn(-600f, 200f)
                            }
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Terminal,
                        contentDescription = null,
                        tint = ResolveColors.CoralRed,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = rStr("Console — Scripting & AI Copilot", "コンソール — スクリプト＆AIコパイロット"),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.mcpServerRunning) {
                        BadgeTag(
                            text = "MCP :${state.systemPreferences.mcpServerPort}",
                            bgColor = Color(0xFF193C28),
                            fgColor = ResolveColors.MeterSafeGreen
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Console",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable(onClick = onClose)
                    )
                }

                // Tabs (`Py3`, `Lua`, `AI Copilot (Claude / MCP)`) + Log Filters (`All`, `Warnings`, `Errors`) + `Clear`
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Py3" to "Py3",
                        "Lua" to "Lua",
                        "AI" to rStr("AI Copilot (Claude / MCP)", "AIコパイロット (Claude / MCP)")
                    ).forEach { (tabId, label) ->
                        SmallFilterChip(
                            label = label,
                            active = activeModeTab == tabId,
                            accent = tabId == "AI",
                            onClick = { activeModeTab = tabId }
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    listOf(
                        "All" to rStr("All", "すべて"),
                        "Warnings" to rStr("Warnings", "警告"),
                        "Errors" to rStr("Errors", "エラー")
                    ).forEach { (flt, label) ->
                        SmallFilterChip(
                            label = label,
                            active = logFilter == flt,
                            onClick = { logFilter = flt }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.InputFieldBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .clickable {
                                controller.updateUi { it.copy(consoleLogEntries = emptyList()) }
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "Clear",
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = rStr("Clear", "消去"),
                            fontSize = 10.sp,
                            color = ResolveColors.TextSecondary
                        )
                    }
                }

                // 1-Click AKIYA MOVIE AI Skill Chips (or Quick Script Snippets in Py3/Lua)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.SubToolbarBg)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (activeModeTab == "AI") {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = ResolveColors.CoralRed,
                            modifier = Modifier.size(13.dp)
                        )
                        val aiSkillChips = listOf(
                            rStr("Prep Bins", "ビン自動整理") to "/prep-bins",
                            rStr("Cut Silence + Fillers", "無音＋フィラー削除") to "/cut-silence /remove-fillers",
                            rStr("Auto JP Subtitles", "日本語字幕(20字)") to "/auto-subtitles jp",
                            rStr("Translate EN Track", "英語字幕トラック追加") to "/translate-en",
                            rStr("9:16 Vertical Short", "9:16縦型ショート変換") to "/make-vertical-short",
                            rStr("YouTube -14 LUFS Finish", "YouTube仕上げ(-14LUFS)") to "/punch-in-zooms /add-chapters /youtube-finish"
                        )
                        for ((chipLabel, skillPrompt) in aiSkillChips) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(ResolveColors.TokenChipBg)
                                    .border(0.5.dp, ResolveColors.CoralRed.copy(alpha = 0.55f), RoundedCornerShape(50))
                                    .clickable { submitCommand(skillPrompt) }
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = chipLabel,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = ResolveColors.TextPrimary
                                )
                            }
                        }
                    } else if (activeModeTab == "Py3") {
                        val pySnippets = listOf(
                            "Version & Timeline" to "print(resolve.GetProductName(), resolve.GetVersionString(), project.GetCurrentTimeline().GetName())",
                            "Ripple Delete Silence" to "for c in project.GetCurrentTimeline().GetItemListInTrack('audio', 1):\n    c.RippleDeleteSilence({'thresholdDb': -25.0, 'crossFadeAudio': True})",
                            "Create JP Subtitles" to "project.GetCurrentTimeline().CreateSubtitlesFromAudio({'language': 'Japanese', 'charsPerLine': 20})",
                            "Render Preset & Queue" to "project.LoadRenderPreset('YouTube 1080p'); jid = project.AddRenderJob(); project.StartRendering(jid); print(project.GetRenderJobStatus(jid))",
                            "CustomData Marker" to "tl = project.GetCurrentTimeline(); tl.AddMarker(0, 'Blue', '00:00 Intro', 'Chapter 1', 1, 'ch_01'); print(tl.GetMarkerByCustomData('ch_01'))"
                        )
                        pySnippets.forEach { (lbl, snippet) ->
                            SmallFilterChip(label = lbl, active = false, onClick = { commandInput = snippet })
                        }
                    } else {
                        val luaSnippets = listOf(
                            "Timeline Info" to "tl = resolve:GetProjectManager():GetCurrentProject():GetCurrentTimeline(); print(tl:GetName(), tl:GetEndFrame())",
                            "Add Blue Marker" to "tl = resolve:GetProjectManager():GetCurrentProject():GetCurrentTimeline(); tl:AddMarker(0, 'Blue', '00:00 Opening', 'Lua Marker', 1, 'lua_01'); print(tl:GetMarkerByCustomData('lua_01'))",
                            "Render Formats" to "proj = resolve:GetProjectManager():GetCurrentProject(); print(proj:GetRenderFormats(), proj:GetCurrentRenderFormatAndCodec())"
                        )
                        luaSnippets.forEach { (lbl, snippet) ->
                            SmallFilterChip(label = lbl, active = false, onClick = { commandInput = snippet })
                        }
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                // Monospace Output Log (`state.consoleLogEntries`)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF121316))
                        .verticalScroll(logScrollState)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (filteredLogs.isEmpty()) {
                        Text(
                            text = when (activeModeTab) {
                                "Py3" -> "BookCut Studio 1.0.0 Python 3 Console ready. Preloaded: resolve, projectManager, project, mediaPool, timeline"
                                "Lua" -> "BookCut Studio 1.0.0 Lua Console ready. Try: print(resolve:GetVersionString())"
                                else -> rStr(
                                    "AI Copilot ready. Click a 1-click skill chip above or type a natural-language instruction (EN / 日本語).",
                                    "AIコパイロット準備完了。上のスキルチップをクリックするか、自然な日本語・英語で編集指示を入力してください。"
                                )
                            },
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextMuted
                        )
                    } else {
                        val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
                        for (entry in filteredLogs) {
                            val domainColor = when {
                                entry.isError -> ResolveColors.CoralRed
                                entry.domain == "AI" -> Color(0xFF6EE7B7)
                                entry.domain == "MCP" -> Color(0xFF67E8F9)
                                entry.domain == "Lua" -> Color(0xFF93C5FD)
                                else -> Color(0xFFFDE68A)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "[${timeFmt.format(Date(entry.timestampMs))} ${entry.domain}]",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = domainColor
                                )
                                Text(
                                    text = entry.text,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (entry.isError) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

                // Interactive Command / Prompt Input Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = when (activeModeTab) {
                            "Py3" -> "Py3>"
                            "Lua" -> "Lua>"
                            else -> "AI✨>"
                        },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.CoralRed
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .background(ResolveColors.InputFieldBg, RoundedCornerShape(4.dp))
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (commandInput.isEmpty()) {
                            Text(
                                text = when (activeModeTab) {
                                    "Py3" -> "resolve.GetCurrentPage()  # Enter to execute"
                                    "Lua" -> "print(resolve:GetVersionString())"
                                    else -> rStr(
                                        "e.g. Cut silence, add 20-char Japanese subtitles, and prep for YouTube...",
                                        "例：無音とフィラーをカットして、20文字の日本語字幕とチャプターを追加してYouTube仕上げ..."
                                    )
                                },
                                fontSize = 11.sp,
                                color = ResolveColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = commandInput,
                            onValueChange = { commandInput = it },
                            singleLine = true,
                            cursorBrush = SolidColor(ResolveColors.CoralRed),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    val cmd = commandInput
                                    commandInput = ""
                                    submitCommand(cmd)
                                }
                            ),
                            textStyle = TextStyle(
                                fontSize = 11.sp,
                                fontFamily = if (activeModeTab == "AI") FontFamily.SansSerif else FontFamily.Monospace,
                                color = ResolveColors.TextPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onPreviewKeyEvent { kev ->
                                    if (kev.type == KeyEventType.KeyDown && kev.key == Key.Enter) {
                                        val cmd = commandInput
                                        commandInput = ""
                                        submitCommand(cmd)
                                        true
                                    } else false
                                }
                                .trackResolveTextFieldFocus()
                        )
                    }

                    ResolvePillButton(
                        text = if (activeModeTab == "AI") rStr("Run AI", "AI実行") else rStr("Execute", "実行"),
                        height = 28.dp,
                        isPrimaryAccent = true,
                        enabled = commandInput.isNotBlank(),
                        onClick = {
                            val cmd = commandInput
                            commandInput = ""
                            submitCommand(cmd)
                        }
                    )
                }
            }
        }
    }
}

// ============================================================================
// SHARED INTERNAL MODAL CHROME & CLIPBOARD HELPERS / AI・コンソール共通モーダルヘッダー＆クリップボード補助
// ============================================================================

/**
 * Branded modal header bar with [ResolveLogoEmblem], title, optional subtitle, and close button shared across AI & Scripting modals.
 *
 * 【日本語】AI・スクリプティング系モーダルで共通使用される、エンブレム・タイトル・サブタイトル・閉じるボタン付きヘッダーバー。
 */
@Composable
internal fun ModalTitleHeader(
    title: String,
    subtitle: String? = null,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(ResolveColors.PanelHeaderBg)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ResolveLogoEmblem(modifier = Modifier.size(16.dp))
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextPrimary
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = "•  $subtitle",
                fontSize = 11.sp,
                color = ResolveColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Close",
            tint = ResolveColors.TextSecondary,
            modifier = Modifier
                .size(16.dp)
                .clickable(onClick = onClose)
        )
    }
}

/**
 * Compact tinted status pill badge used for package status, MCP state, and transcript tags.
 *
 * 【日本語】パッケージ状態やMCP接続ステータス、文字起こしタグ表示に用いられる小型ステータスバッジ。
 */
@Composable
internal fun BadgeTag(
    text: String,
    bgColor: Color,
    fgColor: Color
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = fgColor
        )
    }
}

/**
 * Selectable filter pill chip used across console runtime tabs, AI provider selectors, and transcription filters.
 *
 * 【日本語】コンソールの言語切り替えやAIプロバイダー選択、文字起こしフィルタで共有される選択式フィルタチップ。
 */
@Composable
internal fun SmallFilterChip(
    label: String,
    active: Boolean,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        active && accent -> ResolveColors.CoralRedDim
        active -> ResolveColors.ElevatedCardBg
        else -> ResolveColors.InputFieldBg
    }
    val border = when {
        active -> ResolveColors.CoralRed
        else -> ResolveColors.SubtleBorder
    }
    Box(
        modifier = Modifier
            .height(22.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .border(BorderStroke(1.dp, border), RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
            maxLines = 1
        )
    }
}

internal fun copyTextToClipboard(context: Context, label: String, text: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}
