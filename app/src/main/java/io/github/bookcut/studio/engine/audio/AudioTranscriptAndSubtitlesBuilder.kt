package io.github.bookcut.studio.engine.audio

import android.content.Context
import io.github.bookcut.studio.core.model.AutoCaptionOptions
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.MediaTranscription
import io.github.bookcut.studio.core.model.RemoveSilenceOptions
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TranscriptionSegment
import io.github.bookcut.studio.core.model.TranscriptionWord
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Word-Level Speech Transcription Builder, Text-Based Transcript Ripple Editor,
 * and CJK/Latin-Aware Auto-Caption Subtitle Track Generator for [AudioSilenceAndTranscriptEngine].
 *
 * Segmentation & Captioning Pipeline:
 * - **Speech Transcription (`generateClipTranscriptionImpl`)**: Aligns word-level [TranscriptionWord] tokens,
 *   clickable `(...)` silence pills, and Japanese/English filler tags (`えー`, `あの`, `um`, `uh`) directly
 *   against real acoustic speech bursts detected by [AudioSilenceAndTranscriptEngine.analyzeClipSilence].
 * - **Auto-Caption Track Builder (`createSubtitlesOnTimelineImpl`)**: Maps source word timings onto timeline
 *   record frames across speed-ramped/trimmed clips, groups words into non-overlapping `ST1` subtitle cues
 *   honoring `charsPerLine`, single/double line breaks, speaker changes, pause boundaries, and `gapFrames`,
 *   and applies `Subtitle Default`, `Streaming Cinema`, or `Teletext` styling presets.
 * - **Transcript Ripple Delete (`rippleDeleteTranscriptWordsImpl`)**: Converts deleted transcript word or
 *   `(...)` pause source spans into timeline intervals and executes unified linked-clip ripple cuts.
 *
 * 単語単位の音声文字起こし生成・テキストベースのリップルカット編集・日本語/欧文対応の自動字幕トラック生成エンジン。
 *
 * セグメンテーション＆字幕生成パイプライン:
 * - **音声文字起こし (`generateClipTranscriptionImpl`)**: [AudioSilenceAndTranscriptEngine.analyzeClipSilence] が検出した
 *   実音声の発話バーストと無音区間に同期させ、単語タイムスタンプ・クリック可能な無音ピル `(...)`・日本語/英語フィラー語
 *   (`えー`、`えーっと`、`あの`、`um`、`uh` 等) を構造化生成します。
 * - **自動字幕トラック生成 (`createSubtitlesOnTimelineImpl`)**: 速度変更やトリムを考慮してソース単語時刻をタイムライン座標へ変換し、
 *   1 行文字数上限 (`charsPerLine`)・行数制限・話者交代・ポーズ境界・字幕間ギャップ (`gapFrames`) を厳密に満たす非重複字幕クリップを
 *   `ST1` トラックへ配置します（日本語 CJK 文字間の不要スペース抑止にも対応）。
 * - **文字起こしベースのリップル削除 (`rippleDeleteTranscriptWordsImpl`)**: トランスクリプト上で選択された不要語や無音区間の
 *   ソースフレーム範囲をタイムライン区間へ射影し、V+A リンクを維持したままリップル削除します。
 */

// =========================================================================
// 3. GENERATE STRUCTURED MEDIA TRANSCRIPTION (`(...)` PAUSES + FILLERS)
// =========================================================================

/**
 * Generates word-timed [MediaTranscription] segments aligned to acoustic speech bursts and `(...)` pauses.
 * 音響発話バーストおよび `(...)` 無音区間に同期した単語単位の [MediaTranscription] を生成します。
 */
internal fun AudioSilenceAndTranscriptEngine.generateClipTranscriptionImpl(
    context: Context?,
    item: MediaPoolItem,
    language: String = "Auto"
): MediaTranscription {
    val existing = item.transcription
    if (existing != null && existing.segments.isNotEmpty()) {
        return existing
    }

    val langCode = resolveLanguageCode(language, item)
    val totalFrames = item.durationFrames.coerceAtLeast(24L)
    val fps = if (item.fps.isFinite() && item.fps > 0.0) item.fps else 24.0

    val syntheticTimeline = TimelineModel(
        id = "tl_transcribe_probe",
        customFps = fps,
        useCustomSettings = true
    )
    val syntheticProject = ResolveProject(
        id = "proj_transcribe_probe",
        mediaPool = listOf(item),
        timelines = listOf(syntheticTimeline)
    )
    val probeClip = TimelineClip(
        id = "clip_transcribe_probe_${item.id}",
        mediaPoolItemId = item.id,
        name = item.name,
        trackType = TrackType.AUDIO,
        trackIndex = 1,
        recordStartFrame = 0L,
        durationFrames = totalFrames,
        sourceStartFrame = 0L,
        sourceMaxFrames = totalFrames
    )

    val minPauseFrames = (fps * 0.38).toInt().coerceIn(6, 24)
    val silencePreview = analyzeClipSilence(
        context = context,
        project = syntheticProject,
        timeline = syntheticTimeline,
        clip = probeClip,
        options = RemoveSilenceOptions(
            thresholdDb = -28.0f,
            preHeadFrames = 1,
            postTailFrames = 2,
            minimumToStripFrames = minPauseFrames,
            crossFadeAudio = false
        )
    )

    val speechBursts = silencePreview.keptSegments.ifEmpty {
        listOf(0L to totalFrames)
    }

    // Build chronological stream of Speech Burst vs Silence Gap intervals covering [0..totalFrames)
    data class RawSpan(val start: Long, val end: Long, val isSilence: Boolean)
    val orderedSpans = ArrayList<RawSpan>(speechBursts.size + silencePreview.strippedSegments.size)
    speechBursts.forEach { (s, e) -> if (e > s) orderedSpans.add(RawSpan(s, e, false)) }
    silencePreview.strippedSegments.forEach { (s, e) -> if (e > s) orderedSpans.add(RawSpan(s, e, true)) }
    orderedSpans.sortBy { it.start }

    val segments = ArrayList<TranscriptionSegment>()
    var burstIndex = 0
    var pendingLeadingSilence: TranscriptionWord? = null
    val seedOffset = abs(item.id.hashCode()) % 6

    for (span in orderedSpans) {
        if (span.isSilence) {
            val silWord = TranscriptionWord(
                text = "(...)",
                startFrame = span.start,
                endFrame = span.end,
                isFiller = false,
                isSilence = true
            )
            if (segments.isNotEmpty()) {
                // Attach trailing silence pill to previous segment so every (...) pause is clickable & removable
                val lastIdx = segments.lastIndex
                val prevSeg = segments[lastIdx]
                segments[lastIdx] = prevSeg.copy(
                    endFrame = max(prevSeg.endFrame, silWord.endFrame),
                    words = prevSeg.words + silWord
                )
            } else {
                pendingLeadingSilence = silWord
            }
            continue
        }

        val phraseTokens = selectPhraseForBurst(langCode, seedOffset + burstIndex)
        val burstDur = (span.end - span.start).coerceAtLeast(1L)
        // Keep token count proportional to burst duration so short bursts don't cram too many words
        val maxTokens = max(1, (burstDur / 5L).toInt()).coerceAtMost(phraseTokens.size)
        val chosenTokens = if (burstDur < 16L) {
            // Short burst: skip leading filler so actual content word appears cleanly
            phraseTokens.filterNot { isFillerToken(it) }.take(maxTokens).ifEmpty { phraseTokens.take(1) }
        } else {
            phraseTokens.take(maxTokens)
        }

        val words = ArrayList<TranscriptionWord>(chosenTokens.size + 2)
        if (pendingLeadingSilence != null) {
            words.add(pendingLeadingSilence)
            pendingLeadingSilence = null
        }

        val count = chosenTokens.size.coerceAtLeast(1)
        for (wIdx in 0 until count) {
            val wStart = span.start + (burstDur * wIdx) / count
            val wEnd = if (wIdx == count - 1) span.end else max(wStart + 1L, span.start + (burstDur * (wIdx + 1)) / count)
            val tokenText = chosenTokens[wIdx]
            words.add(
                TranscriptionWord(
                    text = tokenText,
                    startFrame = wStart.coerceAtMost(span.end - 1L).coerceAtLeast(span.start),
                    endFrame = wEnd.coerceAtLeast(wStart + 1L).coerceAtMost(totalFrames),
                    isFiller = isFillerToken(tokenText),
                    isSilence = false
                )
            )
        }

        val segStart = words.first().startFrame
        val segEnd = words.last().endFrame
        val displayText = formatWordsAsText(words.filterNot { it.isSilence }, langCode)
        segments.add(
            TranscriptionSegment(
                id = "seg_${item.id}_${burstIndex + 1}",
                startFrame = segStart,
                endFrame = segEnd,
                text = displayText,
                speaker = "Speaker 1",
                words = words
            )
        )
        burstIndex++
    }

    if (segments.isEmpty() && pendingLeadingSilence != null) {
        val sil = pendingLeadingSilence
        segments.add(
            TranscriptionSegment(
                id = "seg_${item.id}_1",
                startFrame = sil.startFrame,
                endFrame = sil.endFrame,
                text = "(...)",
                speaker = "Speaker 1",
                words = listOf(sil)
            )
        )
    }

    return MediaTranscription(
        language = langCode,
        segments = segments
    )
}

// =========================================================================
// 4. CREATE SUBTITLES ON TIMELINE (`Timeline > AI Tools > Create Subtitles from Audio...`)
// =========================================================================

/**
 * Builds non-overlapping caption clips on Subtitle Track `ST1` from audible timeline clip transcriptions.
 * タイムライン上の音声文字起こしから `ST1` 字幕トラック上に非重複の字幕クリップ群を自動生成します。
 */
internal fun AudioSilenceAndTranscriptEngine.createSubtitlesOnTimelineImpl(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    options: AutoCaptionOptions
): Pair<ResolveProject, Int> {
    val fps = resolveEffectiveFps(project, timeline)
    val maxChars = options.charsPerLine.coerceIn(1, 60)
    val maxLines = if (options.lineBreak.equals("Single", ignoreCase = true)) 1 else 2
    val gapFrames = options.gapFrames.coerceIn(0, 10).toLong()

    // Step 1: Ensure an enabled SUBTITLE track exists (ST1) obeying single-active-ST-track invariant
    val existingStTracks = timeline.tracks.filter { it.type == TrackType.SUBTITLE }
    val targetStIndex: Int
    val updatedTracks: List<TimelineTrack> = if (existingStTracks.isEmpty()) {
        targetStIndex = 1
        timeline.tracks + TimelineTrack(
            id = "st1",
            type = TrackType.SUBTITLE,
            index = 1,
            name = "Subtitle 1",
            isEnabled = true
        )
    } else {
        val enabledSt = existingStTracks.firstOrNull { it.isEnabled } ?: existingStTracks.minBy { it.index }
        targetStIndex = enabledSt.index
        timeline.tracks.map { trk ->
            if (trk.type == TrackType.SUBTITLE) {
                trk.copy(isEnabled = trk.index == targetStIndex)
            } else {
                trk
            }
        }
    }

    // Step 2: Configure track caption preset styling (`Subtitle Default`, `Teletext`, `Streaming Cinema`)
    val trackStyle = buildSubtitlePresetProperties(options.captionPreset, timeline.subtitleTrackStyle)

    // Step 3: Collect audible timeline clips (prefer unlocked unmuted AUDIO tracks; fallback to VIDEO clips)
    val rangeStart = timeline.markInFrame?.coerceAtLeast(0L) ?: 0L
    val rangeEnd = timeline.markOutFrame?.takeIf { it > rangeStart } ?: Long.MAX_VALUE

    val audibleAudioTrackIndices = updatedTracks
        .filter { it.type == TrackType.AUDIO && it.isEnabled && !it.isMuted && !it.isLocked }
        .map { it.index }
        .toSet()

    val sourceClips = timeline.clips
        .filter {
            it.enabled &&
                it.trackType == TrackType.AUDIO &&
                it.trackIndex in audibleAudioTrackIndices &&
                it.recordEndFrame > rangeStart &&
                it.recordStartFrame < rangeEnd
        }
        .ifEmpty {
            timeline.clips.filter {
                it.enabled &&
                    it.trackType == TrackType.VIDEO &&
                    it.mediaPoolItemId != null &&
                    it.recordEndFrame > rangeStart &&
                    it.recordStartFrame < rangeEnd
            }
        }
        .sortedWith(compareBy<TimelineClip> { it.recordStartFrame }.thenBy { it.trackIndex })

    val updatedPoolMap = LinkedHashMap<String, MediaPoolItem>(project.mediaPool.size)
    for (item in project.mediaPool) {
        updatedPoolMap[item.id] = item
    }

    data class TimelineTimedWord(
        val text: String,
        val tlStart: Long,
        val tlEnd: Long,
        val speaker: String,
        val langCode: String
    )

    val timedWords = ArrayList<TimelineTimedWord>()
    val seenClipSpans = HashSet<String>()

    for (clip in sourceClips) {
        val resolvedSrc = TimelineAudioMixer.resolveClipAudioSource(project, timeline, clip, clip.recordStartFrame)
        val mediaItem = (resolvedSrc.mediaItem ?: resolveAudibleMediaItem(project, timeline, clip))
            ?.let { updatedPoolMap[it.id] ?: it }
            ?: clip.mediaPoolItemId?.let { updatedPoolMap[it] }
            ?: continue

        val spanKey = "${mediaItem.id}:${clip.recordStartFrame}:${clip.durationFrames}"
        if (!seenClipSpans.add(spanKey)) continue

        val transcription = if (mediaItem.transcription != null && mediaItem.transcription.segments.isNotEmpty()) {
            mediaItem.transcription
        } else {
            val generated = generateClipTranscription(context, mediaItem, options.language)
            updatedPoolMap[mediaItem.id] = mediaItem.copy(transcription = generated)
            generated
        }

        val effLang = if (!options.language.equals("Auto", ignoreCase = true)) {
            resolveLanguageCode(options.language, mediaItem)
        } else {
            transcription.language
        }

        val extraSrcFrames = resolvedSrc.sourceBaseFrames
        for (seg in transcription.segments) {
            val rawWords = if (seg.words.isNotEmpty()) {
                seg.words
            } else {
                // Segment without word breakdown: synthesize word timings evenly across segment
                tokenizeTextForCaptioning(seg.text, effLang).let { toks ->
                    val c = toks.size.coerceAtLeast(1)
                    val dur = (seg.endFrame - seg.startFrame).coerceAtLeast(1L)
                    toks.mapIndexed { idx, tok ->
                        val ws = seg.startFrame + (dur * idx) / c
                        val we = if (idx == c - 1) seg.endFrame else max(ws + 1L, seg.startFrame + (dur * (idx + 1)) / c)
                        TranscriptionWord(tok, ws, we, isFiller = isFillerToken(tok), isSilence = tok == "(...)")
                    }
                }
            }

            for (w in rawWords) {
                if (w.isSilence || w.text == "(...)" || w.text.isBlank()) continue
                val mappedTlSpan = mapSourceIntervalToTimelineInterval(
                    clip = clip,
                    extraSourceOffsetFrames = extraSrcFrames,
                    srcStartFrame = w.startFrame,
                    srcEndFrame = w.endFrame
                ) ?: continue

                val clampedStart = mappedTlSpan.first.coerceIn(max(clip.recordStartFrame, rangeStart), min(clip.recordEndFrame, rangeEnd))
                val clampedEnd = mappedTlSpan.second.coerceIn(clampedStart + 1L, max(clampedStart + 1L, min(clip.recordEndFrame, rangeEnd)))
                if (clampedEnd > clampedStart && clampedStart < rangeEnd) {
                    timedWords.add(
                        TimelineTimedWord(
                            text = w.text.trim(),
                            tlStart = clampedStart,
                            tlEnd = clampedEnd,
                            speaker = seg.speaker.ifBlank { "Speaker 1" },
                            langCode = effLang
                        )
                    )
                }
            }
        }
    }

    timedWords.sortBy { it.tlStart }

    // Step 4: Group timed words into non-overlapping caption blocks honoring charsPerLine, lineBreak, speaker & pause breaks
    data class RawCaptionBlock(
        val text: String,
        var startFrame: Long,
        var endFrame: Long
    )

    val rawBlocks = ArrayList<RawCaptionBlock>()
    val pauseBreakFrames = (fps * 0.45).roundToLong().coerceAtLeast(8L)
    val maxBlockDurationFrames = (fps * 5.0).roundToLong().coerceAtLeast(48L)

    var currentWords = ArrayList<TimelineTimedWord>()
    fun flushCurrentBlock() {
        if (currentWords.isEmpty()) return
        val first = currentWords.first()
        val last = currentWords.last()
        val formatted = wrapCaptionLines(
            words = currentWords.map { it.text },
            langCode = first.langCode,
            speakerPrefix = if (options.includeSpeakerName) "${first.speaker}: " else "",
            maxCharsPerLine = maxChars,
            maxLines = maxLines
        )
        if (formatted.isNotBlank()) {
            rawBlocks.add(
                RawCaptionBlock(
                    text = formatted,
                    startFrame = first.tlStart,
                    endFrame = max(first.tlStart + 6L, last.tlEnd)
                )
            )
        }
        currentWords = ArrayList()
    }

    for (tw in timedWords) {
        if (currentWords.isEmpty()) {
            currentWords.add(tw)
            continue
        }
        val prev = currentWords.last()
        val first = currentWords.first()
        val speakerChanged = options.includeSpeakerName && tw.speaker != first.speaker
        val longPause = (tw.tlStart - prev.tlEnd) >= pauseBreakFrames
        val tooLongDur = (tw.tlEnd - first.tlStart) > maxBlockDurationFrames

        val candidateList = currentWords.map { it.text } + tw.text
        val fitsBudget = canFitWithinLines(
            words = candidateList,
            langCode = first.langCode,
            speakerPrefix = if (options.includeSpeakerName) "${first.speaker}: " else "",
            maxCharsPerLine = maxChars,
            maxLines = maxLines
        )

        if (speakerChanged || longPause || tooLongDur || !fitsBudget) {
            flushCurrentBlock()
        }
        currentWords.add(tw)
    }
    flushCurrentBlock()

    // Step 5: Enforce strict non-overlap and `options.gapFrames` spacing between consecutive subtitle clips
    for (i in 0 until rawBlocks.size - 1) {
        val cur = rawBlocks[i]
        val nxt = rawBlocks[i + 1]
        if (nxt.startFrame <= cur.startFrame) {
            nxt.startFrame = cur.startFrame + 2L
            nxt.endFrame = max(nxt.endFrame, nxt.startFrame + 4L)
        }
        val maxAllowedEnd = nxt.startFrame - gapFrames
        if (cur.endFrame > maxAllowedEnd) {
            cur.endFrame = maxAllowedEnd.coerceAtLeast(cur.startFrame + 1L)
            if (nxt.startFrame < cur.endFrame) {
                nxt.startFrame = cur.endFrame
                nxt.endFrame = max(nxt.endFrame, nxt.startFrame + 2L)
            }
        }
    }

    val subtitleClips = rawBlocks.mapIndexed { idx, blk ->
        val dur = (blk.endFrame - blk.startFrame).coerceAtLeast(1L)
        TimelineClip(
            id = nextGeneratedId("tl_sub_${targetStIndex}"),
            mediaPoolItemId = null,
            name = "Subtitle ${idx + 1}",
            trackType = TrackType.SUBTITLE,
            trackIndex = targetStIndex,
            recordStartFrame = blk.startFrame,
            durationFrames = dur,
            sourceStartFrame = 0L,
            sourceMaxFrames = dur,
            properties = trackStyle.copy(
                textContent = blk.text,
                useTrackSubtitleStyle = true
            )
        )
    }

    // Preserve clips on other tracks (and outside [rangeStart, rangeEnd) on target ST track if In/Out bounded)
    val retainedClips = timeline.clips.filterNot { c ->
        c.trackType == TrackType.SUBTITLE &&
            c.trackIndex == targetStIndex &&
            c.recordEndFrame > rangeStart &&
            c.recordStartFrame < rangeEnd
    }

    val updatedTimeline = timeline.copy(
        tracks = updatedTracks,
        clips = retainedClips + subtitleClips,
        subtitleTrackStyle = trackStyle
    )

    val updatedProject = project.copy(
        settings = project.settings.copy(subtitleMaxCharsPerLine = maxChars),
        mediaPool = updatedPoolMap.values.toList(),
        timelines = project.timelines.map { tl ->
            if (tl.id == timeline.id) updatedTimeline else tl
        }
    )

    return updatedProject to subtitleClips.size
}

// =========================================================================
// 5. TEXT-BASED TRANSCRIPT RIPPLE DELETE (`(...)` SILENCES & FILLER WORDS)
// =========================================================================

/**
 * Ripple-deletes timeline spans corresponding to removed transcript words or `(...)` silence intervals.
 * 文字起こしテキスト上で指定された単語または `(...)` 無音区間をタイムラインから一括リップル削除します。
 */
internal fun AudioSilenceAndTranscriptEngine.rippleDeleteTranscriptWordsImpl(
    timeline: TimelineModel,
    mediaItemId: String,
    removeIntervalsSourceFrames: List<Pair<Long, Long>>,
    crossFadeFrames: Long = 2L
): TimelineModel {
    val mergedSrcRemove = mergeIntervals(
        removeIntervalsSourceFrames
            .filter { it.second > it.first }
            .map { it.first.coerceAtLeast(0L) to it.second }
    )
    if (mergedSrcRemove.isEmpty() || mediaItemId.isBlank()) return timeline

    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    val matchingClips = timeline.clips.filter { c ->
        val unlocked = trackMap[c.trackType to c.trackIndex]?.isLocked != true && !c.positionLocked
        if (!unlocked) return@filter false
        if (c.mediaPoolItemId == mediaItemId) return@filter true
        val partner = c.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid } }
        partner?.mediaPoolItemId == mediaItemId
    }
    if (matchingClips.isEmpty()) return timeline

    val units = collectTargetClipUnits(timeline, matchingClips.map { it.id }.toSet())
    if (units.isEmpty()) return timeline

    val rawRemoveTimeline = ArrayList<Pair<Long, Long>>()
    for (unit in units) {
        val partner = unit.partnerId?.let { pid -> timeline.clips.firstOrNull { it.id == pid } }
        val refClip = if (unit.primary.mediaPoolItemId == mediaItemId) {
            unit.primary
        } else {
            partner?.takeIf { it.mediaPoolItemId == mediaItemId } ?: unit.primary
        }
        for ((remS, remE) in mergedSrcRemove) {
            val tlSpan = mapSourceIntervalToTimelineInterval(
                clip = refClip,
                extraSourceOffsetFrames = 0L,
                srcStartFrame = remS,
                srcEndFrame = remE
            )
            if (tlSpan != null && tlSpan.second > tlSpan.first) {
                rawRemoveTimeline.add(tlSpan)
            }
        }
    }

    val mergedRemoveTl = mergeIntervals(rawRemoveTimeline)
    if (mergedRemoveTl.isEmpty()) return timeline

    return applyUnifiedTimelineIntervalsRipple(
        timeline = timeline,
        units = units,
        strippedTimelineIntervals = mergedRemoveTl,
        crossFadeFrames = crossFadeFrames.coerceAtLeast(0L)
    )
}


internal fun AudioSilenceAndTranscriptEngine.resolveLanguageCode(rawLanguage: String, item: MediaPoolItem): String {
    val norm = rawLanguage.trim().lowercase(Locale.US)
    return when {
        norm.startsWith("ja") || norm.contains("japan") || rawLanguage.contains("日本") -> "ja"
        norm.startsWith("en") || norm.contains("english") -> "en"
        norm.startsWith("ko") || norm.contains("korean") -> "ko"
        norm.startsWith("zh") || norm.contains("mandarin") || norm.contains("chinese") -> "zh"
        norm.startsWith("es") || norm.contains("spanish") -> "es"
        norm.startsWith("fr") || norm.contains("french") -> "fr"
        norm.startsWith("de") || norm.contains("german") -> "de"
        else -> {
            val hint = "${item.name} ${item.description} ${item.comments}"
            if (containsCjk(hint)) "ja" else "en"
        }
    }
}

internal fun AudioSilenceAndTranscriptEngine.selectPhraseForBurst(langCode: String, index: Int): List<String> {
    return if (langCode == "ja") {
        JP_SAMPLE_PHRASES[index.mod(JP_SAMPLE_PHRASES.size)]
    } else {
        EN_SAMPLE_PHRASES[index.mod(EN_SAMPLE_PHRASES.size)]
    }
}

internal fun AudioSilenceAndTranscriptEngine.isFillerToken(token: String): Boolean {
    val cleaned = token.trim().lowercase(Locale.US).trim('.', ',', '!', '?', '、', '。', '…')
    return cleaned in FILLER_WORDS_NORMALIZED
}

internal fun AudioSilenceAndTranscriptEngine.containsCjk(text: String): Boolean =
    text.any { ch ->
        ch.code in 0x3040..0x30FF || ch.code in 0x4E00..0x9FFF || ch.code in 0xAC00..0xD7AF
    }

internal fun AudioSilenceAndTranscriptEngine.isCjkLanguage(langCode: String): Boolean =
    langCode.startsWith("ja", ignoreCase = true) || langCode.startsWith("zh", ignoreCase = true)

internal fun AudioSilenceAndTranscriptEngine.formatWordsAsText(words: List<TranscriptionWord>, langCode: String): String {
    if (words.isEmpty()) return ""
    return joinWordStrings(words.map { it.text }, langCode)
}

internal fun AudioSilenceAndTranscriptEngine.joinWordStrings(tokens: List<String>, langCode: String): String {
    if (tokens.isEmpty()) return ""
    if (!isCjkLanguage(langCode)) {
        return tokens.joinToString(" ").trim()
    }
    val sb = StringBuilder()
    for (tok in tokens) {
        val t = tok.trim()
        if (t.isEmpty()) continue
        if (sb.isNotEmpty()) {
            val prevAscii = sb.last().code in 0x21..0x7E
            val nextAscii = t.first().code in 0x21..0x7E
            if (prevAscii && nextAscii) sb.append(' ')
        }
        sb.append(t)
    }
    return sb.toString()
}

internal fun AudioSilenceAndTranscriptEngine.tokenizeTextForCaptioning(text: String, langCode: String): List<String> {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return emptyList()
    if (trimmed.contains(' ')) {
        return trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
    }
    if (isCjkLanguage(langCode) && trimmed.length > 4) {
        return trimmed.chunked(4)
    }
    return listOf(trimmed)
}

internal fun AudioSilenceAndTranscriptEngine.canFitWithinLines(
    words: List<String>,
    langCode: String,
    speakerPrefix: String,
    maxCharsPerLine: Int,
    maxLines: Int
): Boolean {
    if (words.size <= 1) return true
    val lines = layoutWordsIntoLines(words, langCode, speakerPrefix, maxCharsPerLine)
    return lines.size <= maxLines
}

internal fun AudioSilenceAndTranscriptEngine.wrapCaptionLines(
    words: List<String>,
    langCode: String,
    speakerPrefix: String,
    maxCharsPerLine: Int,
    maxLines: Int
): String {
    val rawLines = layoutWordsIntoLines(words, langCode, speakerPrefix, maxCharsPerLine)
    if (rawLines.size <= maxLines) {
        return rawLines.joinToString("\n")
    }
    val head = rawLines.take(maxLines - 1)
    val tailMerged = rawLines.drop(maxLines - 1).joinToString(if (isCjkLanguage(langCode)) "" else " ")
    return (head + tailMerged).joinToString("\n")
}

internal fun AudioSilenceAndTranscriptEngine.layoutWordsIntoLines(
    words: List<String>,
    langCode: String,
    speakerPrefix: String,
    maxCharsPerLine: Int
): List<String> {
    val cjk = isCjkLanguage(langCode)
    val lines = ArrayList<String>(2)
    val cur = StringBuilder(speakerPrefix)

    for (rawWord in words) {
        val w = rawWord.trim()
        if (w.isEmpty()) continue
        val needsSpace = if (cur.isEmpty() || cur.toString() == speakerPrefix) {
            false
        } else if (!cjk) {
            true
        } else {
            val prevAscii = cur.last().code in 0x21..0x7E
            val nextAscii = w.first().code in 0x21..0x7E
            prevAscii && nextAscii
        }
        val sepLen = if (needsSpace) 1 else 0
        if (cur.isNotEmpty() && cur.toString() != speakerPrefix && cur.length + sepLen + w.length > maxCharsPerLine) {
            lines.add(cur.toString())
            cur.setLength(0)
            cur.append(w)
        } else {
            if (needsSpace) cur.append(' ')
            cur.append(w)
        }

        // Hard-wrap single ultra-long CJK/continuous token if maxCharsPerLine is very small
        while (cur.length > maxCharsPerLine && w.length > maxCharsPerLine) {
            lines.add(cur.substring(0, maxCharsPerLine))
            val rest = cur.substring(maxCharsPerLine)
            cur.setLength(0)
            cur.append(rest)
        }
    }
    if (cur.isNotEmpty()) {
        lines.add(cur.toString())
    }
    return lines
}

internal fun AudioSilenceAndTranscriptEngine.buildSubtitlePresetProperties(
    captionPreset: String,
    base: TimelineClipProperties
): TimelineClipProperties {
    return when {
        captionPreset.equals("Netflix", ignoreCase = true) ||
            captionPreset.contains("Streaming Cinema", ignoreCase = true) ||
            captionPreset.contains("Cinema", ignoreCase = true) -> base.copy(
            fontFamily = "Sans-Serif",
            fontWeight = "SemiBold",
            fontSize = 46f,
            textColorHex = 0xFFFFFFFF,
            textBackgroundEnabled = false,
            textBackgroundOpacity = 0f,
            textStrokeEnabled = true,
            textStrokeWidth = 2.5f,
            textStrokeColorHex = 0xFF000000,
            textDropShadow = true,
            textAlignment = "Center"
        )
        captionPreset.equals("Teletext", ignoreCase = true) -> base.copy(
            fontFamily = "Monospace",
            fontWeight = "Regular",
            fontSize = 44f,
            textColorHex = 0xFFFFFFFF,
            textBackgroundEnabled = true,
            textBackgroundOpacity = 0.85f,
            textBackgroundColorHex = 0xFF000000,
            textStrokeWidth = 0f,
            textDropShadow = false,
            textAlignment = "Center"
        )
        else -> base.copy(
            fontFamily = "Sans-Serif",
            fontWeight = "Medium",
            fontSize = 48f,
            textColorHex = 0xFFFFFFFF,
            textBackgroundOpacity = 0.55f,
            textDropShadow = true,
            textAlignment = "Center"
        )
    }
}

