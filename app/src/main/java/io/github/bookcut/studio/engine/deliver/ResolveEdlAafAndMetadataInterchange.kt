/**
 * BookCut Studio — CMX 3600 EDL, SMPTE XML AAF, CSV/ALE Metadata & Interchange Parsers
 *
 * Houses linear/non-linear conform and logging formats for BookCut Studio:
 * - CMX 3600 Edit Decision List (`.edl`) timeline conform and pipe-delimited `|C:ResolveColor*` marker EDLs
 * - Timeline Markers CSV & chronological Edit Index CSV reporting
 * - SMPTE ST 2001-1 XML AAF (`MasterMob` / `CompositionMob` / `TimelineMobSlot`) round-trip export & import
 * - Media Pool UTF-8 CSV and Avid Log Exchange (`.ale`) metadata round-trip plus shared rational/XML/CSV parsers
 *
 * 日本語概要:
 * BookCut Studio における EDL / AAF / メタデータ交換および共通パーサ群を提供するモジュールです。
 * - CMX 3600 EDL タイムライン読み込み、および `|C:ResolveColor*` パイプ記法対応マーカー EDL 入出力
 * - タイムラインマーカー CSV および時系列 Edit Index CSV レポート出力
 * - SMPTE ST 2001-1 XML AAF 形式による NLE / DAW タイムライン双方向交換
 * - メディアプール CSV および Avid Log Exchange (`.ale`) メタデータ入出力と共通 XML / CSV / 有理数時間パーサ
 */
package io.github.bookcut.studio.engine.deliver

import io.github.bookcut.studio.core.model.*
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// =========================================================================
// 1. CMX 3600 EDL, TIMELINE MARKERS EDL/CSV & EDIT INDEX CSV
// 日本語: CMX 3600 EDL コンフォーム、マーカー EDL/CSV、および Edit Index CSV
// =========================================================================

/**
 * Parsed CMX 3600 EDL comment/locator annotation, supporting both `LOC:` lines and pipe-delimited `|C:...|M:...|D:...` markers.
 *
 * 日本語: CMX 3600 EDL 内の `LOC:` 行およびパイプ区切り `|C:ResolveColor* |M:... |D:...` マーカーを表す中間構造体です。
 */
internal data class EdlParsedLocator(
    val tc: String,
    val color: String,
    val name: String,
    var note: String = "",
    val durationFrames: Long = 1L,
    var customData: String = "",
    val fromResolvePipe: Boolean = false
)

internal fun ResolveInterchangeEngine.normalizeResolveMarkerColor(raw: String): String {
    val cleaned = raw.trim()
        .removePrefix("ResolveColor")
        .removePrefix("RESOLVECOLOR")
        .trim()
    if (cleaned.isEmpty()) return "Blue"
    return cleaned.lowercase(Locale.US).replaceFirstChar { it.uppercase() }
}

/**
 * Parses pipe-delimited EDL marker metadata (`Note |C:ResolveColorBlue |M:Title |D:24`) for NLE round-trip compatibility.
 *
 * 日本語: NLE 互換のパイプ区切り EDL マーカー行（`|C:ResolveColor*` 色指定、`M:` 名前、`D:` フレーム長）を解析します。
 */
internal fun ResolveInterchangeEngine.parseResolvePipeMarkerLine(line: String, fallbackTc: String): EdlParsedLocator? {
    if (!line.contains("|C:", ignoreCase = true) || !line.contains("|M:", ignoreCase = true)) return null
    val cIdx = line.indexOf("|C:", ignoreCase = true)
    val notePart = if (cIdx > 0) line.substring(0, cIdx).trim() else ""
    val colorRaw = Regex("""\|C:([^|]+)""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.trim().orEmpty()
    val nameRaw = Regex("""\|M:([^|]+)""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.trim().orEmpty()
    val durRaw = Regex("""\|D:(\d+)""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 1L
    return EdlParsedLocator(
        tc = fallbackTc,
        color = normalizeResolveMarkerColor(colorRaw),
        name = nameRaw.ifBlank { "Marker" },
        note = notePart,
        durationFrames = durRaw.coerceAtLeast(1L),
        fromResolvePipe = true
    )
}

/**
 * Imports a CMX 3600 Edit Decision List (`TITLE:`, `FCM:`, 8-digit reel tokens, `V`/`A`/`AA`/`B` track channels,
 * `C` cuts, `D nnn` dissolves, `M2` motion speed effects, `* FROM CLIP NAME`, and `LOC:` / `|C:` markers).
 *
 * 日本語: CMX 3600 規格の EDL テキスト（`TITLE:`、`FCM:` ドロップフレーム設定、カット `C`、ディゾルブ `D`、
 * `M2` モーション速度効果、`* FROM CLIP NAME`、`LOC:` / `|C:` マーカー）をタイムラインへコンフォームします。
 */
internal fun ResolveInterchangeEngine.importTimelineCmx3600EdlImpl(
    project: ResolveProject,
    edlContent: String,
    fallbackName: String = "Imported EDL"
): ResolveProject {
    val fps = project.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    var title = fallbackName.substringBeforeLast('.').ifBlank { "Imported EDL" }
    var isDropFrame = project.settings.dropFrameTimecode
    val lines = edlContent.lines()

    data class EdlRawEvent(
        val eventNum: Int,
        val reel: String,
        val trackCode: String,
        val editType: String,
        val transitionFrames: Long,
        val srcInTc: String,
        val srcOutTc: String,
        val recInTc: String,
        val recOutTc: String,
        var clipName: String = "",
        var m2Fps: Double? = null,
        val markers: MutableList<EdlParsedLocator> = ArrayList()
    )

    val events = ArrayList<EdlRawEvent>()
    val standaloneLocators = ArrayList<EdlParsedLocator>()
    var lastLocator: EdlParsedLocator? = null

    val eventRegex = Regex(
        """^\s*(\d+)\s+(\S+)\s+(\S+)\s+(C|D|W\d+)\s+(?:(\d+)\s+)?(\d{2}:\d{2}:\d{2}[:;]\d{2})\s+(\d{2}:\d{2}:\d{2}[:;]\d{2})\s+(\d{2}:\d{2}:\d{2}[:;]\d{2})\s+(\d{2}:\d{2}:\d{2}[:;]\d{2})""",
        RegexOption.IGNORE_CASE
    )
    val m2Regex = Regex(
        """^M2\s+\S+\s+([+-]?\d+(?:\.\d+)?)""",
        RegexOption.IGNORE_CASE
    )

    for (rawLine in lines) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        if (line.startsWith("TITLE:", ignoreCase = true)) {
            title = line.substringAfter(':').trim().ifBlank { title }
            continue
        }
        if (line.startsWith("FCM:", ignoreCase = true)) {
            isDropFrame = line.contains("DROP", ignoreCase = true) && !line.contains("NON-DROP", ignoreCase = true)
            continue
        }
        val m = eventRegex.find(line)
        if (m != null) {
            val num = m.groupValues[1].toIntOrNull() ?: (events.size + 1)
            val reel = m.groupValues[2]
            val trackCode = m.groupValues[3].uppercase(Locale.US)
            val editType = m.groupValues[4].uppercase(Locale.US)
            val transFrames = m.groupValues[5].toLongOrNull() ?: 0L
            val srcIn = m.groupValues[6]
            val srcOut = m.groupValues[7]
            val recIn = m.groupValues[8]
            val recOut = m.groupValues[9]
            if (srcIn.contains(';') || recIn.contains(';')) isDropFrame = true
            if (!reel.equals("BL", ignoreCase = true)) {
                events.add(EdlRawEvent(num, reel, trackCode, editType, transFrames, srcIn, srcOut, recIn, recOut))
            }
            lastLocator = null
            continue
        }

        val m2Match = m2Regex.find(line)
        if (m2Match != null) {
            val speedFps = m2Match.groupValues[1].toDoubleOrNull()
            if (speedFps != null) {
                events.lastOrNull()?.m2Fps = speedFps
            }
            continue
        }

        if (line.contains("|C:", ignoreCase = true) && line.contains("|M:", ignoreCase = true)) {
            val lastEv = events.lastOrNull()
            val parsed = parseResolvePipeMarkerLine(line, lastEv?.recInTc ?: "01:00:00:00")
            if (parsed != null) {
                if (lastEv != null) {
                    lastEv.markers.add(parsed)
                } else {
                    standaloneLocators.add(parsed)
                }
                lastLocator = parsed
            }
            continue
        }

        when {
            line.startsWith("* FROM CLIP NAME:", ignoreCase = true) ||
                line.startsWith("* TO CLIP NAME:", ignoreCase = true) -> {
                val cname = line.substringAfter(':').trim()
                if (cname.isNotEmpty()) {
                    events.lastOrNull()?.clipName = cname
                }
            }
            line.startsWith("* LOC:", ignoreCase = true) -> {
                val parts = line.substring("* LOC:".length).trim().split(Regex("\\s+"), limit = 3)
                if (parts.isNotEmpty()) {
                    val locTc = parts[0]
                    if (locTc.contains(';')) isDropFrame = true
                    val locColor = normalizeResolveMarkerColor(parts.getOrNull(1) ?: "Blue")
                    val locName = parts.getOrNull(2)?.trim().orEmpty().ifBlank { "EDL Marker" }
                    val lastEv = events.lastOrNull()
                    val duplicateOfPipe = lastEv?.markers?.any {
                        it.fromResolvePipe &&
                            it.tc.replace(';', ':') == locTc.replace(';', ':') &&
                            it.name.equals(locName, ignoreCase = true)
                    } == true
                    if (!duplicateOfPipe) {
                        val loc = EdlParsedLocator(tc = locTc, color = locColor, name = locName)
                        if (lastEv != null) {
                            lastEv.markers.add(loc)
                        } else {
                            standaloneLocators.add(loc)
                        }
                        lastLocator = loc
                    }
                }
            }
            line.startsWith("* COMMENT:", ignoreCase = true) -> {
                val comm = line.substringAfter(':').trim()
                if (comm.isNotEmpty() && lastLocator != null && lastLocator.note.isEmpty()) {
                    lastLocator.note = comm
                }
            }
            line.startsWith("* CUSTOM DATA:", ignoreCase = true) -> {
                val cd = line.substringAfter(':').trim()
                if (cd.isNotEmpty() && lastLocator != null) {
                    lastLocator.customData = cd
                }
            }
        }
    }

    val allTcStrings = buildList {
        events.forEach { add(it.recInTc) }
        standaloneLocators.forEach { add(it.tc) }
    }
    val oneHourFrames = TimecodeUtils.parseTimecodeToFrames("01:00:00:00", fps, isDropFrame)
    val minRecFrames = allTcStrings.minOfOrNull { TimecodeUtils.parseTimecodeToFrames(it, fps, isDropFrame) }
        ?: oneHourFrames
    val baseTcStr = if (minRecFrames >= oneHourFrames) {
        if (isDropFrame) "01:00:00;00" else "01:00:00:00"
    } else {
        if (isDropFrame) "00:00:00;00" else "00:00:00:00"
    }
    val baseOffsetFrames = TimecodeUtils.parseTimecodeToFrames(baseTcStr, fps, isDropFrame)

    val addedMedia = ArrayList<MediaPoolItem>()
    val clips = ArrayList<TimelineClip>()
    val markers = ArrayList<MarkerModel>()
    var maxAudioTrack = 1

    fun appendLocatorAsMarker(loc: EdlParsedLocator) {
        val mFrame = (TimecodeUtils.parseTimecodeToFrames(loc.tc, fps, isDropFrame) - baseOffsetFrames).coerceAtLeast(0L)
        markers.add(
            MarkerModel(
                frameId = mFrame,
                durationFrames = loc.durationFrames.coerceAtLeast(1L),
                color = loc.color.ifBlank { "Blue" },
                name = loc.name.ifBlank { "EDL Marker" },
                note = loc.note,
                customData = loc.customData
            )
        )
    }

    for (loc in standaloneLocators) {
        appendLocatorAsMarker(loc)
    }

    for (ev in events) {
        for (loc in ev.markers) {
            appendLocatorAsMarker(loc)
        }

        val recStart = (TimecodeUtils.parseTimecodeToFrames(ev.recInTc, fps, isDropFrame) - baseOffsetFrames).coerceAtLeast(0L)
        val recEnd = (TimecodeUtils.parseTimecodeToFrames(ev.recOutTc, fps, isDropFrame) - baseOffsetFrames).coerceAtLeast(recStart)
        val dur = (recEnd - recStart)

        // Skip standalone Resolve Marker EDL placeholder events so marker-only EDLs don't create bogus video clips
        val isMarkerOnlyPlaceholder = ev.clipName.isEmpty() &&
            ev.markers.any { it.fromResolvePipe } &&
            ev.srcInTc.replace(';', ':') == ev.recInTc.replace(';', ':') &&
            ev.reel.all { it.isDigit() }
        if (dur <= 0L || isMarkerOnlyPlaceholder) continue

        val m2SpeedPct = ev.m2Fps?.let { rawM2 ->
            if (abs(rawM2) > 0.05) ((abs(rawM2) / fps) * 100.0).toFloat().coerceIn(1f, 10000f) else 100f
        } ?: 100f
        val m2Reverse = (ev.m2Fps ?: fps) < 0.0
        val clipProps = if (abs(m2SpeedPct - 100f) > 0.05f || m2Reverse) {
            TimelineClipProperties(speedPercent = m2SpeedPct, reverseSpeed = m2Reverse)
        } else {
            TimelineClipProperties()
        }

        val srcInFrames = TimecodeUtils.parseTimecodeToFrames(ev.srcInTc, fps, isDropFrame)
        val srcSpanFrames = ceil(dur.toDouble() * (m2SpeedPct.toDouble() / 100.0)).toLong().coerceAtLeast(dur)
        val displayName = ev.clipName.ifBlank { ev.reel }
        val matchedMedia = project.mediaPool.firstOrNull {
            it.name.equals(displayName, ignoreCase = true) ||
                it.name.substringBeforeLast('.').equals(displayName.substringBeforeLast('.'), ignoreCase = true)
        } ?: addedMedia.firstOrNull {
            it.name.equals(displayName, ignoreCase = true)
        } ?: MediaPoolItem(
            id = "media_${UUID.randomUUID().toString().take(8)}",
            name = displayName,
            reelName = ev.reel,
            type = if (ev.trackCode.startsWith("A") && !ev.trackCode.contains("V")) MediaItemType.AUDIO else MediaItemType.VIDEO,
            width = project.settings.timelineResolutionWidth,
            height = project.settings.timelineResolutionHeight,
            fps = fps,
            durationFrames = maxOf(srcInFrames + srcSpanFrames + 48L, 240L)
        ).also { addedMedia.add(it) }

        val transition = if (ev.editType == "D" && ev.transitionFrames > 0L) {
            TransitionSpec(type = "Cross Dissolve", durationFrames = ev.transitionFrames)
        } else null

        val hasVid = ev.trackCode.contains("V") || ev.trackCode == "B"
        val hasAud = ev.trackCode.contains("A") || ev.trackCode == "B"
        val audTrack = when {
            ev.trackCode.contains("A2") -> 2
            ev.trackCode.contains("A3") -> 3
            ev.trackCode.contains("A4") -> 4
            else -> 1
        }
        maxAudioTrack = maxOf(maxAudioTrack, audTrack)

        val vClipId = if (hasVid) "clip_edl_v_${UUID.randomUUID().toString().take(8)}" else null
        val aClipId = if (hasAud) "clip_edl_a_${UUID.randomUUID().toString().take(8)}" else null

        if (vClipId != null) {
            clips.add(
                TimelineClip(
                    id = vClipId,
                    mediaPoolItemId = matchedMedia.id,
                    name = displayName,
                    trackType = TrackType.VIDEO,
                    trackIndex = 1,
                    recordStartFrame = recStart,
                    durationFrames = dur,
                    sourceStartFrame = srcInFrames.coerceIn(0L, matchedMedia.durationFrames),
                    sourceMaxFrames = matchedMedia.durationFrames,
                    linkedClipId = aClipId,
                    startTransition = transition,
                    properties = clipProps
                )
            )
        }
        if (aClipId != null) {
            clips.add(
                TimelineClip(
                    id = aClipId,
                    mediaPoolItemId = matchedMedia.id,
                    name = displayName,
                    trackType = TrackType.AUDIO,
                    trackIndex = audTrack,
                    recordStartFrame = recStart,
                    durationFrames = dur,
                    sourceStartFrame = srcInFrames.coerceIn(0L, matchedMedia.durationFrames),
                    sourceMaxFrames = matchedMedia.durationFrames,
                    linkedClipId = vClipId,
                    startTransition = transition?.copy(type = "Cross Fade 0 dB"),
                    properties = clipProps
                )
            )
        }
    }

    val uniqueTlName = makeUniqueTimelineName(project, title)
    val newTlId = "tl_${UUID.randomUUID().toString().take(8)}"
    val tracks = buildList {
        add(TimelineTrack(id = "v1", name = "Video 1", type = TrackType.VIDEO, index = 1))
        for (a in 1..maxAudioTrack) add(TimelineTrack(id = "a$a", name = "Audio $a", type = TrackType.AUDIO, index = a))
    }
    val newTl = TimelineModel(
        id = newTlId,
        name = uniqueTlName,
        startTimecode = baseTcStr,
        tracks = tracks,
        clips = clips,
        markers = markers.sortedBy { it.frameId }
    )
    val tlPoolItem = MediaPoolItem(
        id = "media_tl_${UUID.randomUUID().toString().take(6)}",
        name = uniqueTlName,
        type = MediaItemType.TIMELINE,
        width = project.settings.timelineResolutionWidth,
        height = project.settings.timelineResolutionHeight,
        fps = fps,
        durationFrames = newTl.durationFrames,
        linkedTimelineId = newTlId
    )
    return project.copy(
        mediaPool = project.mediaPool + addedMedia + tlPoolItem,
        timelines = project.timelines + newTl,
        activeTimelineId = newTlId
    )
}

/**
 * Exports standalone Timeline Markers EDL (`File > Export > Timeline Markers to EDL...`).
 */
/**
 * Exports timeline markers as a CMX 3600 Marker EDL with `|C:ResolveColor* |M:<name> |D:<dur>` metadata lines.
 *
 * 日本語: タイムラインマーカーをパイプ区切りカラー・デュレーション情報付きの CMX 3600 マーカー EDL として出力します。
 */
@JvmOverloads
internal fun ResolveInterchangeEngine.exportTimelineMarkersEdlImpl(
    project: ResolveProject,
    timeline: TimelineModel,
    markerColorFilter: String? = null
): String {
    val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
    val safeFps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val isDropFrame = project.settings.dropFrameTimecode
    val normFilter = markerColorFilter?.trim().orEmpty()
    val matchAll = normFilter.isEmpty() || normFilter.equals("All", ignoreCase = true)
    val filtered = timeline.markers
        .filter { matchAll || it.color.trim().equals(normFilter, ignoreCase = true) }
        .sortedBy { it.frameId }

    return buildString {
        appendLine("TITLE: ${timeline.name}")
        appendLine("FCM: ${if (isDropFrame) "DROP FRAME" else "NON-DROP FRAME"}")
        appendLine()
        filtered.forEachIndexed { idx, m ->
            val evNum = "%03d".format(Locale.US, idx + 1)
            val dur = m.durationFrames.coerceAtLeast(1L)
            val recIn = TimecodeUtils.framesToTimecode(m.frameId, safeFps, timeline.startTimecode, isDropFrame)
            val recOut = TimecodeUtils.framesToTimecode(m.frameId + dur, safeFps, timeline.startTimecode, isDropFrame)
            val resolveColor = normalizeResolveMarkerColor(m.color)
            val upperColor = resolveColor.uppercase(Locale.US).take(8).padEnd(8, ' ')
            val cleanName = m.name.replace('|', '/').replace('\n', ' ').trim().ifBlank { "Marker ${idx + 1}" }
            val cleanNote = m.note.replace('|', '/').replace('\n', ' ').trim()
            val notePrefix = if (cleanNote.isNotEmpty()) "$cleanNote " else ""

            appendLine("$evNum  001      V     C        $recIn $recOut $recIn $recOut")
            appendLine("${notePrefix}|C:ResolveColor$resolveColor |M:$cleanName |D:$dur")
            appendLine("* LOC: $recIn $upperColor $cleanName")
            if (m.customData.isNotBlank()) {
                appendLine("* CUSTOM DATA: ${m.customData.replace('\n', ' ').trim()}")
            }
            appendLine()
        }
    }.trimEnd()
}

/**
 * Imports Timeline Markers from either a pipe-delimited Markers EDL (`|C:ResolveColor... |M:... |D:...`)
 * or a CMX 3600 `* LOC:` EDL, returning markers rebased relative to [startTc].
 */
/**
 * Parses timeline markers from a CMX 3600 Marker EDL relative to [startTc] at [fps].
 *
 * 日本語: CMX 3600 マーカー EDL から開始タイムコード [startTc] 基準でマーカー一覧を復元します。
 */
@JvmOverloads
internal fun ResolveInterchangeEngine.importTimelineMarkersEdlImpl(
    edlText: String,
    fps: Double,
    startTc: String = "01:00:00:00"
): List<MarkerModel> {
    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    var isDropFrame = startTc.contains(';')
    val eventRegex = Regex(
        """^\s*(\d+)\s+(\S+)\s+(\S+)\s+(C|D|W\d+)\s+(?:(\d+)\s+)?(\d{2}:\d{2}:\d{2}[:;]\d{2})\s+(\d{2}:\d{2}:\d{2}[:;]\d{2})\s+(\d{2}:\d{2}:\d{2}[:;]\d{2})\s+(\d{2}:\d{2}:\d{2}[:;]\d{2})""",
        RegexOption.IGNORE_CASE
    )

    val collected = ArrayList<EdlParsedLocator>()
    var currentEventRecIn: String? = null
    var lastLoc: EdlParsedLocator? = null

    for (rawLine in edlText.lines()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        if (line.startsWith("FCM:", ignoreCase = true)) {
            isDropFrame = line.contains("DROP", ignoreCase = true) && !line.contains("NON-DROP", ignoreCase = true)
            continue
        }
        val evMatch = eventRegex.find(line)
        if (evMatch != null) {
            currentEventRecIn = evMatch.groupValues[8]
            if (currentEventRecIn.contains(';')) isDropFrame = true
            lastLoc = null
            continue
        }
        if (line.contains("|C:", ignoreCase = true) && line.contains("|M:", ignoreCase = true)) {
            val parsed = parseResolvePipeMarkerLine(line, currentEventRecIn ?: startTc)
            if (parsed != null) {
                collected.add(parsed)
                lastLoc = parsed
            }
            continue
        }
        when {
            line.startsWith("* LOC:", ignoreCase = true) -> {
                val parts = line.substring("* LOC:".length).trim().split(Regex("\\s+"), limit = 3)
                if (parts.isNotEmpty()) {
                    val locTc = parts[0]
                    if (locTc.contains(';')) isDropFrame = true
                    val locColor = normalizeResolveMarkerColor(parts.getOrNull(1) ?: "Blue")
                    val locName = parts.getOrNull(2)?.trim().orEmpty().ifBlank { "Marker" }
                    val isDup = collected.any {
                        it.fromResolvePipe &&
                            it.tc.replace(';', ':') == locTc.replace(';', ':') &&
                            it.name.equals(locName, ignoreCase = true)
                    }
                    if (!isDup) {
                        val loc = EdlParsedLocator(tc = locTc, color = locColor, name = locName)
                        collected.add(loc)
                        lastLoc = loc
                    }
                }
            }
            line.startsWith("* COMMENT:", ignoreCase = true) -> {
                val comm = line.substringAfter(':').trim()
                if (comm.isNotEmpty() && lastLoc != null && lastLoc.note.isEmpty()) {
                    lastLoc.note = comm
                }
            }
            line.startsWith("* CUSTOM DATA:", ignoreCase = true) -> {
                val cd = line.substringAfter(':').trim()
                if (cd.isNotEmpty() && lastLoc != null) {
                    lastLoc.customData = cd
                }
            }
        }
    }

    val baseOffset = TimecodeUtils.parseTimecodeToFrames(startTc, safeFps, isDropFrame)
    return collected.map { loc ->
        val absFrames = TimecodeUtils.parseTimecodeToFrames(loc.tc, safeFps, isDropFrame)
        MarkerModel(
            frameId = (absFrames - baseOffset).coerceAtLeast(0L),
            durationFrames = loc.durationFrames.coerceAtLeast(1L),
            color = loc.color.ifBlank { "Blue" },
            name = loc.name.ifBlank { "Marker" },
            note = loc.note,
            customData = loc.customData
        )
    }.sortedBy { it.frameId }
}

/**
 * Exports Timeline Markers CSV (`"#","Timecode In","Timecode Out","Duration","Color","Name","Notes","Keywords"`).
 */
/**
 * Exports timeline markers to a 10-column Edit Index / Marker CSV table.
 *
 * 日本語: タイムラインマーカーを 10 列構成の CSV テーブルとしてエクスポートします。
 */
@JvmOverloads
internal fun ResolveInterchangeEngine.exportTimelineMarkersCsvImpl(
    project: ResolveProject,
    timeline: TimelineModel,
    markerColorFilter: String? = null
): String {
    val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
    val safeFps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val isDropFrame = project.settings.dropFrameTimecode
    val normFilter = markerColorFilter?.trim().orEmpty()
    val matchAll = normFilter.isEmpty() || normFilter.equals("All", ignoreCase = true)
    val filtered = timeline.markers
        .filter { matchAll || it.color.trim().equals(normFilter, ignoreCase = true) }
        .sortedBy { it.frameId }

    fun quoteCsvCell(v: String): String = "\"${v.replace("\"", "\"\"")}\""

    return buildString {
        appendLine("\"#\",\"Timecode In\",\"Timecode Out\",\"Duration\",\"Color\",\"Name\",\"Notes\",\"Keywords\"")
        filtered.forEachIndexed { idx, m ->
            val dur = m.durationFrames.coerceAtLeast(1L)
            val tcIn = TimecodeUtils.framesToTimecode(m.frameId, safeFps, timeline.startTimecode, isDropFrame)
            val tcOut = TimecodeUtils.framesToTimecode(m.frameId + dur, safeFps, timeline.startTimecode, isDropFrame)
            val durTc = TimecodeUtils.framesToTimecode(dur, safeFps, "00:00:00:00", isDropFrame)
            val keywords = if (m.customData.startsWith("keywords:", ignoreCase = true)) {
                m.customData.substringAfter(':').trim()
            } else {
                ""
            }
            val cols = listOf(
                (idx + 1).toString(),
                tcIn,
                tcOut,
                durTc,
                m.color.ifBlank { "Blue" },
                m.name,
                m.note,
                keywords
            )
            appendLine(cols.joinToString(",") { quoteCsvCell(it) })
        }
    }.trimEnd()
}

/**
 * Exports Edit Index CSV (`"#","Reel","V/A","Trans","Dur","Source In","Source Out","Record In","Record Out","Name","Comments","Marker"`).
 */
/**
 * Exports all enabled timeline edit events in chronological record-frame order as an Edit Index CSV.
 *
 * 日本語: 有効トラック上の全クリップ編集イベントをレコードイン順の Edit Index CSV としてエクスポートします。
 */
internal fun ResolveInterchangeEngine.exportTimelineEditIndexCsvImpl(
    project: ResolveProject,
    timeline: TimelineModel
): String {
    val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
    val safeFps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val isDropFrame = project.settings.dropFrameTimecode
    val mediaById = project.mediaPool.associateBy { it.id }

    val disabledTracks = timeline.tracks
        .filter { !it.isEnabled }
        .map { it.type to it.index }
        .toSet()

    fun trackSortOrder(t: TrackType): Int = when (t) {
        TrackType.VIDEO -> 0
        TrackType.AUDIO -> 1
        TrackType.SUBTITLE -> 2
    }

    val sortedClips = timeline.clips
        .filter { it.enabled && (it.trackType to it.trackIndex) !in disabledTracks }
        .sortedWith(
            compareBy<TimelineClip> { it.recordStartFrame }
                .thenBy { trackSortOrder(it.trackType) }
                .thenBy { it.trackIndex }
        )

    fun quoteCsvCell(v: String): String = "\"${v.replace("\"", "\"\"")}\""

    return buildString {
        appendLine("\"#\",\"Reel\",\"V/A\",\"Trans\",\"Dur\",\"Source In\",\"Source Out\",\"Record In\",\"Record Out\",\"Name\",\"Comments\",\"Marker\"")
        sortedClips.forEachIndexed { idx, clip ->
            val media = clip.mediaPoolItemId?.let { mediaById[it] }
            val reel = media?.reelName?.ifBlank { "AX" } ?: "AX"
            val vaCode = when (clip.trackType) {
                TrackType.VIDEO -> "V${clip.trackIndex}"
                TrackType.AUDIO -> "A${clip.trackIndex}"
                TrackType.SUBTITLE -> "ST${clip.trackIndex}"
            }
            val transName = clip.startTransition?.type ?: "Cut"
            val clipDur = clip.durationFrames.coerceAtLeast(1L)
            val durTc = TimecodeUtils.framesToTimecode(clipDur, safeFps, "00:00:00:00", isDropFrame)
            val srcFps = media?.fps?.takeIf { it.isFinite() && it > 0.0 } ?: safeFps
            val srcBaseTc = media?.startTc?.ifBlank { "01:00:00:00" } ?: "00:00:00:00"
            val speedScale = (abs(clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f).toDouble() / 100.0)
                .coerceAtLeast(0.01)
            val srcSpan = maxOf(1L, (clipDur.toDouble() * speedScale).roundToLong())
            val srcInTc = TimecodeUtils.framesToTimecode(clip.sourceStartFrame, srcFps, srcBaseTc, isDropFrame)
            val srcOutTc = TimecodeUtils.framesToTimecode(clip.sourceStartFrame + srcSpan, srcFps, srcBaseTc, isDropFrame)
            val recInTc = TimecodeUtils.framesToTimecode(clip.recordStartFrame, safeFps, timeline.startTimecode, isDropFrame)
            val recOutTc = TimecodeUtils.framesToTimecode(clip.recordEndFrame, safeFps, timeline.startTimecode, isDropFrame)
            val displayName = if (clip.trackType == TrackType.SUBTITLE && clip.properties.textContent.isNotBlank()) {
                clip.properties.textContent.replace('\n', ' ')
            } else {
                clip.name
            }
            val comments = media?.comments.orEmpty()
            val overlappingMarkers = buildList {
                timeline.markers
                    .filter { it.frameId in clip.recordStartFrame until clip.recordEndFrame }
                    .forEach { m -> add("${m.color}: ${m.name}".trimEnd(':', ' ')) }
                clip.markers.forEach { m -> add("${m.color}: ${m.name}".trimEnd(':', ' ')) }
            }.joinToString("; ")

            val cols = listOf(
                (idx + 1).toString(),
                reel,
                vaCode,
                transName,
                durTc,
                srcInTc,
                srcOutTc,
                recInTc,
                recOutTc,
                displayName,
                comments,
                overlappingMarkers
            )
            appendLine(cols.joinToString(",") { quoteCsvCell(it) })
        }
    }.trimEnd()
}

// =========================================================================
// 2. AVID / PRO TOOLS AAF & MEDIA POOL CSV / ALE METADATA INTERCHANGE
// 日本語: SMPTE XML AAF タイムライン交換およびメディアプール CSV / ALE メタデータ入出力
// =========================================================================

/**
 * Exports [timeline] as a SMPTE ST 2001-1 XML AAF document (`<AAF>`, `<Header>`, `<MasterMob>`,
 * `<CompositionMob>`, `<TimelineMobSlot>`, `<SourceClip>`, and `<Marker>` elements) for NLE/DAW interchange.
 *
 * 日本語: タイムラインを SMPTE ST 2001-1 準拠の XML AAF（`MasterMob`、`CompositionMob`、`TimelineMobSlot`、
 * `SourceClip`、`Marker`）として出力し、外部 NLE や Pro Tools 等の DAW との交換を可能にします。
 */
internal fun ResolveInterchangeEngine.exportTimelineAafImpl(project: ResolveProject, timeline: TimelineModel): String {
    val fps = (if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate)
        .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val editRate = when {
        abs(fps - 23.976) < 0.03 || abs(fps - (24000.0 / 1001.0)) < 0.03 -> "24000/1001"
        abs(fps - 29.97) < 0.03 || abs(fps - (30000.0 / 1001.0)) < 0.03 -> "30000/1001"
        abs(fps - 59.94) < 0.03 || abs(fps - (60000.0 / 1001.0)) < 0.03 -> "60000/1001"
        fps % 1.0 == 0.0 -> "${fps.roundToInt()}/1"
        else -> "${(fps * 1000.0).roundToInt()}/1000"
    }
    val mediaById = project.mediaPool.associateBy { it.id }

    return buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<AAF xmlns="http://www.smpte-ra.org/schemas/2001-2/2007/aaf" version="1.1" generator="BookCut Studio 1.0.0">""")
        appendLine("""  <Header projectName="${escapeXml(project.name)}" timelineName="${escapeXml(timeline.name)}" editRate="$editRate" startTimecode="${escapeXml(timeline.startTimecode)}"/>""")
        appendLine("""  <EssenceList>""")
        val refIds = timeline.clips.mapNotNull { it.mediaPoolItemId }.distinct()
        for (mid in refIds) {
            val item = mediaById[mid] ?: continue
            appendLine(
                """    <MasterMob mobId="${escapeXml(item.id)}" name="${escapeXml(item.name)}" uri="${escapeXml(item.filePathOrUri)}" durationFrames="${item.durationFrames}" width="${item.width}" height="${item.height}" audioChannels="${item.audioChannels}" sampleRate="${item.audioSampleRate}"/>"""
            )
        }
        appendLine("""  </EssenceList>""")
        appendLine("""  <CompositionMob name="${escapeXml(timeline.name)}" startTimecode="${escapeXml(timeline.startTimecode)}" editRate="$editRate">""")
        for (track in timeline.tracks) {
            val trackClips = timeline.clips
                .filter { it.trackType == track.type && it.trackIndex == track.index && it.enabled }
                .sortedBy { it.recordStartFrame }
            appendLine("""    <TimelineMobSlot slotName="${escapeXml(track.name)}" trackType="${track.type.name}" trackIndex="${track.index}" editRate="$editRate">""")
            for (clip in trackClips) {
                val startTrAttr = clip.startTransition?.let {
                    """ startTransitionType="${escapeXml(it.type)}" startTransitionDuration="${it.durationFrames}""""
                }.orEmpty()
                val endTrAttr = clip.endTransition?.let {
                    """ endTransitionType="${escapeXml(it.type)}" endTransitionDuration="${it.durationFrames}""""
                }.orEmpty()
                val linkAttr = clip.linkedClipId?.takeIf { it.isNotBlank() }?.let {
                    """ linkedClipId="${escapeXml(it)}""""
                }.orEmpty()
                val retimeAttr = if (abs(clip.properties.speedPercent - 100f) > 0.01f || clip.properties.reverseSpeed) {
                    """ speedPercent="${clip.properties.speedPercent}" reverseSpeed="${clip.properties.reverseSpeed}""""
                } else ""
                val textAttr = if (clip.properties.textContent.isNotBlank()) {
                    """ textContent="${escapeXml(clip.properties.textContent)}""""
                } else ""
                appendLine(
                    """      <SourceClip id="${escapeXml(clip.id)}" name="${escapeXml(clip.name)}" mobRef="${escapeXml(clip.mediaPoolItemId.orEmpty())}" recordStart="${clip.recordStartFrame}" duration="${clip.durationFrames}" sourceStart="${clip.sourceStartFrame}" gainDb="${clip.properties.audioVolumeDb}" pan="${clip.properties.audioPan}" fadeIn="${clip.properties.fadeInFrames}" fadeOut="${clip.properties.fadeOutFrames}"$linkAttr$startTrAttr$endTrAttr$retimeAttr$textAttr/>"""
                )
            }
            appendLine("""    </TimelineMobSlot>""")
        }
        if (timeline.markers.isNotEmpty()) {
            appendLine("""    <Markers>""")
            for (m in timeline.markers.sortedBy { it.frameId }) {
                appendLine(
                    """      <Marker frameId="${m.frameId}" duration="${m.durationFrames}" color="${escapeXml(m.color)}" name="${escapeXml(m.name)}" note="${escapeXml(m.note)}" customData="${escapeXml(m.customData)}"/>"""
                )
            }
            appendLine("""    </Markers>""")
        }
        appendLine("""  </CompositionMob>""")
        appendLine("""</AAF>""")
    }
}

/**
 * Imports a SMPTE ST 2001-1 XML AAF composition, reconstructing media pool master mobs, track slots, clip gain/pan, and markers.
 *
 * 日本語: SMPTE ST 2001-1 XML AAF ドキュメントを読み込み、マスターモブ、トラックスロット、クリップ音量／パン、マーカーを復元します。
 */
internal fun ResolveInterchangeEngine.importTimelineAafImpl(
    project: ResolveProject,
    aafContent: String,
    fallbackName: String = "Imported AAF"
): ResolveProject {
    val headerAttrs = Regex("""<Header\b([^>]*)/?>""", RegexOption.IGNORE_CASE).find(aafContent)?.groupValues?.get(1).orEmpty()
    val compAttrs = Regex("""<CompositionMob\b([^>]*)>""", RegexOption.IGNORE_CASE).find(aafContent)?.groupValues?.get(1).orEmpty()
    val rawName = unescapeXml(
        extractXmlAttr(compAttrs, "name")
            ?: extractXmlAttr(headerAttrs, "timelineName")
            ?: fallbackName.substringBeforeLast('.')
    )
    val startTc = unescapeXml(extractXmlAttr(compAttrs, "startTimecode") ?: "01:00:00:00")
    val editRateStr = extractXmlAttr(compAttrs, "editRate") ?: extractXmlAttr(headerAttrs, "editRate")
    val rawFps = editRateStr?.let { er ->
        val parts = er.split("/")
        if (parts.size == 2) {
            val n = parts[0].toDoubleOrNull() ?: 24000.0
            val d = parts[1].toDoubleOrNull()?.takeIf { it > 0.0 } ?: 1000.0
            (n / d).coerceIn(12.0, 120.0)
        } else er.toDoubleOrNull()
    } ?: project.settings.timelineFrameRate
    val fps = when {
        abs(rawFps - (24000.0 / 1001.0)) < 0.01 -> 23.976
        abs(rawFps - (30000.0 / 1001.0)) < 0.01 -> 29.97
        abs(rawFps - (60000.0 / 1001.0)) < 0.01 -> 59.94
        else -> rawFps
    }

    val mobMap = HashMap<String, String>()
    val addedMedia = ArrayList<MediaPoolItem>()
    val mobMatches = Regex("""<MasterMob\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(aafContent)
    for (m in mobMatches) {
        val attrs = m.groupValues[1]
        val mobId = extractXmlAttr(attrs, "mobId") ?: continue
        val name = unescapeXml(extractXmlAttr(attrs, "name") ?: mobId)
        val uri = unescapeXml(extractXmlAttr(attrs, "uri").orEmpty())
        val dur = extractXmlAttr(attrs, "durationFrames")?.toLongOrNull()?.coerceAtLeast(1L) ?: 120L
        val w = extractXmlAttr(attrs, "width")?.toIntOrNull() ?: 1920
        val h = extractXmlAttr(attrs, "height")?.toIntOrNull() ?: 1080
        val ach = extractXmlAttr(attrs, "audioChannels")?.toIntOrNull() ?: 2
        val existing = project.mediaPool.firstOrNull {
            it.id == mobId || (uri.isNotBlank() && it.filePathOrUri == uri) || it.name.equals(name, ignoreCase = true)
        }
        if (existing != null) {
            mobMap[mobId] = existing.id
        } else {
            val item = MediaPoolItem(
                id = "media_${UUID.randomUUID().toString().take(8)}",
                name = name,
                filePathOrUri = uri,
                type = if (w == 0 && ach > 0) MediaItemType.AUDIO else MediaItemType.VIDEO,
                width = w,
                height = h,
                fps = fps,
                durationFrames = dur,
                audioChannels = ach
            )
            addedMedia.add(item)
            mobMap[mobId] = item.id
        }
    }

    val tracks = ArrayList<TimelineTrack>()
    val stagedClips = ArrayList<Pair<String?, TimelineClip>>()
    val clipIdMap = HashMap<String, String>()
    val slotMatches = Regex("""<TimelineMobSlot\b([^>]*)>([\s\S]*?)</TimelineMobSlot>""", RegexOption.IGNORE_CASE).findAll(aafContent)
    for (sm in slotMatches) {
        val sAttrs = sm.groupValues[1]
        val sBody = sm.groupValues[2]
        val slotName = unescapeXml(extractXmlAttr(sAttrs, "slotName") ?: "Track 1")
        val tType = runCatching {
            TrackType.valueOf(extractXmlAttr(sAttrs, "trackType") ?: "AUDIO")
        }.getOrDefault(TrackType.AUDIO)
        val tIdx = extractXmlAttr(sAttrs, "trackIndex")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val trackId = "${tType.name.first().lowercaseChar()}$tIdx"
        if (tracks.none { it.type == tType && it.index == tIdx }) {
            tracks.add(TimelineTrack(id = trackId, name = slotName, type = tType, index = tIdx))
        }

        val srcClips = Regex("""<SourceClip\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(sBody)
        for (cm in srcClips) {
            val cAttrs = cm.groupValues[1]
            val origClipId = extractXmlAttr(cAttrs, "id")?.takeIf { it.isNotBlank() }
            val rawLinkedClipId = extractXmlAttr(cAttrs, "linkedClipId")?.takeIf { it.isNotBlank() }
            val newClipId = "clip_aaf_${UUID.randomUUID().toString().take(8)}"
            if (origClipId != null) {
                clipIdMap[origClipId] = newClipId
            }
            val cName = unescapeXml(extractXmlAttr(cAttrs, "name") ?: "AAF Clip")
            val mobRef = extractXmlAttr(cAttrs, "mobRef")?.takeIf { it.isNotBlank() }
            val recStart = extractXmlAttr(cAttrs, "recordStart")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val dur = extractXmlAttr(cAttrs, "duration")?.toLongOrNull()?.coerceAtLeast(1L) ?: 24L
            val srcStart = extractXmlAttr(cAttrs, "sourceStart")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val gainDb = extractXmlAttr(cAttrs, "gainDb")?.toFloatOrNull() ?: 0f
            val pan = extractXmlAttr(cAttrs, "pan")?.toFloatOrNull() ?: 0f
            val fadeIn = extractXmlAttr(cAttrs, "fadeIn")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val fadeOut = extractXmlAttr(cAttrs, "fadeOut")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val speedPct = extractXmlAttr(cAttrs, "speedPercent")?.toFloatOrNull()?.coerceIn(1f, 10000f) ?: 100f
            val revSpeed = extractXmlAttr(cAttrs, "reverseSpeed")?.toBooleanStrictOrNull() ?: false
            val txtContent = unescapeXml(extractXmlAttr(cAttrs, "textContent").orEmpty())
            val startTrType = extractXmlAttr(cAttrs, "startTransitionType")?.let(::unescapeXml)?.takeIf { it.isNotBlank() }
            val startTrDur = extractXmlAttr(cAttrs, "startTransitionDuration")?.toLongOrNull() ?: 0L
            val endTrType = extractXmlAttr(cAttrs, "endTransitionType")?.let(::unescapeXml)?.takeIf { it.isNotBlank() }
            val endTrDur = extractXmlAttr(cAttrs, "endTransitionDuration")?.toLongOrNull() ?: 0L
            val startTr = if (startTrType != null && startTrDur > 0L) TransitionSpec(type = startTrType, durationFrames = startTrDur) else null
            val endTr = if (endTrType != null && endTrDur > 0L) TransitionSpec(type = endTrType, durationFrames = endTrDur) else null

            stagedClips.add(
                rawLinkedClipId to TimelineClip(
                    id = newClipId,
                    mediaPoolItemId = mobRef?.let { mobMap[it] ?: it },
                    name = cName,
                    trackType = tType,
                    trackIndex = tIdx,
                    recordStartFrame = recStart,
                    durationFrames = dur,
                    sourceStartFrame = srcStart,
                    sourceMaxFrames = maxOf(srcStart + dur, 120L),
                    startTransition = startTr,
                    endTransition = endTr,
                    properties = TimelineClipProperties(
                        audioVolumeDb = gainDb,
                        audioPan = pan,
                        fadeInFrames = fadeIn,
                        fadeOutFrames = fadeOut,
                        speedPercent = speedPct,
                        reverseSpeed = revSpeed,
                        textContent = txtContent
                    )
                )
            )
        }
    }

    val clips = stagedClips.map { (rawLink, clip) ->
        val mappedLink = rawLink?.let { clipIdMap[it] ?: it }
        clip.copy(linkedClipId = mappedLink)
    }

    val importedMarkers = Regex("""<Marker\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
        .findAll(aafContent)
        .map { mm ->
            val ma = mm.groupValues[1]
            MarkerModel(
                frameId = extractXmlAttr(ma, "frameId")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                durationFrames = extractXmlAttr(ma, "duration")?.toLongOrNull()?.coerceAtLeast(1L) ?: 1L,
                color = unescapeXml(extractXmlAttr(ma, "color") ?: "Blue"),
                name = unescapeXml(extractXmlAttr(ma, "name") ?: "Marker"),
                note = unescapeXml(extractXmlAttr(ma, "note").orEmpty()),
                customData = unescapeXml(extractXmlAttr(ma, "customData").orEmpty())
            )
        }
        .sortedBy { it.frameId }
        .toList()

    if (tracks.isEmpty()) {
        tracks.add(TimelineTrack(id = "v1", name = "Video 1", type = TrackType.VIDEO, index = 1))
        tracks.add(TimelineTrack(id = "a1", name = "Audio 1", type = TrackType.AUDIO, index = 1))
    }

    val uniqueTlName = makeUniqueTimelineName(project, rawName)
    val newTlId = "tl_${UUID.randomUUID().toString().take(8)}"
    val useCustom = abs(fps - project.settings.timelineFrameRate) > 0.01
    val newTl = TimelineModel(
        id = newTlId,
        name = uniqueTlName,
        startTimecode = startTc,
        useCustomSettings = useCustom,
        customWidth = project.settings.timelineResolutionWidth,
        customHeight = project.settings.timelineResolutionHeight,
        customFps = fps,
        tracks = tracks,
        clips = clips,
        markers = importedMarkers
    )
    val tlPoolItem = MediaPoolItem(
        id = "media_tl_${UUID.randomUUID().toString().take(6)}",
        name = uniqueTlName,
        type = MediaItemType.TIMELINE,
        width = project.settings.timelineResolutionWidth,
        height = project.settings.timelineResolutionHeight,
        fps = fps,
        durationFrames = newTl.durationFrames,
        linkedTimelineId = newTlId
    )
    return project.copy(
        mediaPool = project.mediaPool + addedMedia + tlPoolItem,
        timelines = project.timelines + newTl,
        activeTimelineId = newTlId
    )
}

// =========================================================================
// 8. METADATA CSV & AVID LOG EXCHANGE (.ALE) EXPORT / IMPORT
// =========================================================================

/**
 * Exports Media Pool clip slate, timecode, resolution, audio channel, and camera metadata as UTF-8 CSV.
 *
 * 日本語: メディアプール内のスレート情報（シーン／ショット／テイク）、タイムコード、解像度、音声仕様を CSV 出力します。
 */
internal fun ResolveInterchangeEngine.exportMediaPoolMetadataCsvImpl(project: ResolveProject, binId: String? = null): String {
    val items = project.mediaPool.filter {
        it.type != MediaItemType.TIMELINE &&
            it.type != MediaItemType.PHOTO_ALBUM &&
            (binId == null || it.binId == binId)
    }
    return buildString {
        appendLine("File Name,Clip Name,Start TC,End TC,FPS,Resolution,Codec,Scene,Shot,Take,Good Take,Angle,Description,Comments,Keywords,Clip Color")
        for (item in items) {
            val endTc = TimecodeUtils.framesToTimecode(item.durationFrames, item.fps, item.startTc)
            val row = listOf(
                item.filePathOrUri.substringAfterLast('/').ifBlank { item.name },
                item.name,
                item.startTc,
                endTc,
                "%.3f".format(Locale.US, item.fps).trimEnd('0').trimEnd('.'),
                "${item.width}x${item.height}",
                item.videoCodec,
                item.scene,
                item.shot,
                item.take,
                if (item.goodTake) "1" else "0",
                item.cameraAngle,
                item.description,
                item.comments,
                item.keywords.joinToString(";"),
                item.clipColor
            )
            appendLine(row.joinToString(",") { escapeCsv(it) })
        }
    }
}

/**
 * Exports Media Pool clip metadata in authentic Avid Log Exchange (`.ale`) tab-delimited
 * `Heading` / `Column` / `Data` table format.
 */
/**
 * Exports Media Pool metadata in Avid Log Exchange (`.ale`) `Heading` / `Column` / `Data` tab-delimited format.
 *
 * 日本語: メディアプールのメタデータを Avid Log Exchange (`.ale`) 形式（`Heading` / `Column` / `Data` タブ区切り構造）で出力します。
 */
internal fun ResolveInterchangeEngine.exportMediaPoolMetadataAleImpl(project: ResolveProject, binId: String? = null): String {
    val items = project.mediaPool.filter {
        it.type != MediaItemType.TIMELINE &&
            it.type != MediaItemType.PHOTO_ALBUM &&
            (binId == null || it.binId == binId)
    }
    val safeFps = project.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val vFmt = when {
        project.settings.timelineResolutionHeight >= 2160 -> "2160"
        project.settings.timelineResolutionHeight >= 1080 -> "1080"
        project.settings.timelineResolutionHeight >= 720 -> "720"
        else -> "${project.settings.timelineResolutionHeight.coerceAtLeast(480)}"
    }
    val aFmt = "${(project.settings.audioSampleRateHz.coerceAtLeast(44100) / 1000)}khz"
    val fpsHeader = "%.3f".format(Locale.US, safeFps).trimEnd('0').trimEnd('.')

    fun cleanAleCell(v: String): String =
        v.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim()

    return buildString {
        appendLine("Heading")
        appendLine("FIELD_DELIM\tTABS")
        appendLine("VIDEO_FORMAT\t$vFmt")
        appendLine("AUDIO_FORMAT\t$aFmt")
        appendLine("FPS\t$fpsHeader")
        appendLine()
        appendLine("Column")
        appendLine(
            listOf(
                "Name",
                "File Name",
                "Tracks",
                "Start",
                "End",
                "FPS",
                "Duration",
                "Reel",
                "Scene",
                "Shot",
                "Take",
                "Good Take",
                "Angle",
                "Resolution",
                "Codec",
                "Description",
                "Comments",
                "Keywords",
                "Clip Color"
            ).joinToString("\t")
        )
        appendLine()
        appendLine("Data")
        for (item in items) {
            val itemFps = item.fps.takeIf { it.isFinite() && it > 0.0 } ?: safeFps
            val startTc = item.startTc.ifBlank { "01:00:00:00" }
            val endTc = TimecodeUtils.framesToTimecode(item.durationFrames.coerceAtLeast(1L), itemFps, startTc)
            val durTc = TimecodeUtils.framesToTimecode(item.durationFrames.coerceAtLeast(1L), itemFps, "00:00:00:00")
            val tracksCode = when {
                item.type == MediaItemType.AUDIO -> "A1A2"
                item.audioChannels >= 2 -> "VA1A2"
                item.audioChannels == 1 -> "VA1"
                else -> "V"
            }
            val cols = listOf(
                item.name,
                item.filePathOrUri.substringAfterLast('/').ifBlank { item.name },
                tracksCode,
                startTc,
                endTc,
                "%.3f".format(Locale.US, itemFps).trimEnd('0').trimEnd('.'),
                durTc,
                item.reelName,
                item.scene,
                item.shot,
                item.take,
                if (item.goodTake) "Y" else "N",
                item.cameraAngle,
                "${item.width}x${item.height}",
                item.videoCodec,
                item.description,
                item.comments,
                item.keywords.joinToString(";"),
                item.clipColor
            )
            appendLine(cols.joinToString("\t") { cleanAleCell(it) })
        }
    }.trimEnd()
}

/**
 * Merges slate/clip metadata from either a UTF-8 CSV file or an Avid `.ale` log into matching Media Pool items.
 *
 * 日本語: CSV または Avid `.ale` ログからスレート情報・コメント・キーワード・クリップカラーを読み取り、既存メディア項目へ統合します。
 */
internal fun ResolveInterchangeEngine.importMediaPoolMetadataCsvOrAleImpl(
    project: ResolveProject,
    content: String,
    fileName: String = "Metadata.csv"
): ResolveProject {
    val isAle = fileName.endsWith(".ale", ignoreCase = true) ||
        (content.contains("Heading") && content.contains("Column") && content.contains("Data"))

    val rows: List<Map<String, String>> = if (isAle) {
        parseAleRows(content)
    } else {
        parseCsvRows(content)
    }
    if (rows.isEmpty()) return project

    val updatedPool = project.mediaPool.toMutableList()
    for (row in rows) {
        val fileKey = (row["file name"] ?: row["name"] ?: row["clip name"] ?: "").trim()
        if (fileKey.isEmpty()) continue
        val startTc = (row["start tc"] ?: row["start"] ?: "01:00:00:00").trim()
        val scene = (row["scene"] ?: "").trim()
        val shot = (row["shot"] ?: "").trim()
        val take = (row["take"] ?: "").trim()
        val good = (row["good take"] ?: row["circled"] ?: "").trim().let {
            it == "1" || it.equals("true", true) || it.equals("yes", true) || it == "Y"
        }
        val angle = (row["angle"] ?: row["camera"] ?: "").trim()
        val desc = (row["description"] ?: "").trim()
        val comm = (row["comments"] ?: "").trim()
        val kw = (row["keywords"] ?: "").split(';', ',').map { it.trim() }.filter { it.isNotEmpty() }
        val color = (row["clip color"] ?: "").trim()

        val matchIdx = updatedPool.indexOfFirst {
            it.name.equals(fileKey, ignoreCase = true) ||
                it.filePathOrUri.substringAfterLast('/').equals(fileKey, ignoreCase = true) ||
                it.name.substringBeforeLast('.').equals(fileKey.substringBeforeLast('.'), ignoreCase = true)
        }
        if (matchIdx >= 0) {
            val cur = updatedPool[matchIdx]
            updatedPool[matchIdx] = cur.copy(
                scene = scene.ifEmpty { cur.scene },
                shot = shot.ifEmpty { cur.shot },
                take = take.ifEmpty { cur.take },
                goodTake = good || cur.goodTake,
                cameraAngle = angle.ifEmpty { cur.cameraAngle },
                description = desc.ifEmpty { cur.description },
                comments = comm.ifEmpty { cur.comments },
                keywords = if (kw.isNotEmpty()) (cur.keywords + kw).distinct() else cur.keywords,
                clipColor = color.ifEmpty { cur.clipColor }
            )
        } else {
            val fps = (row["fps"] ?: "").toDoubleOrNull()?.takeIf { it > 0.0 } ?: project.settings.timelineFrameRate
            updatedPool.add(
                MediaPoolItem(
                    id = "media_${UUID.randomUUID().toString().take(8)}",
                    name = fileKey,
                    type = MediaItemType.VIDEO,
                    startTc = startTc.ifBlank { "01:00:00:00" },
                    fps = fps,
                    scene = scene,
                    shot = shot,
                    take = take,
                    goodTake = good,
                    cameraAngle = angle,
                    description = desc,
                    comments = comm,
                    keywords = kw,
                    clipColor = color.ifBlank { "Blue" }
                )
            )
        }
    }
    return project.copy(mediaPool = updatedPool)
}

// =========================================================================
// 3. SHARED RATIONAL, XML, CSV & ALE PARSING HELPERS
// 日本語: 有理数秒・XML属性・CSVクォート・ALEテーブル共通パーサ群
// =========================================================================

internal fun ResolveInterchangeEngine.makeUniqueTimelineName(project: ResolveProject, baseName: String): String {
    val clean = baseName.trim().ifBlank { "Imported Timeline" }
    val existing = project.timelines.map { it.name }.toSet()
    if (clean !in existing) return clean
    var n = 2
    while ("$clean $n" in existing) n++
    return "$clean $n"
}

internal fun ResolveInterchangeEngine.sanitizeFileName(raw: String): String =
    raw.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "media.bin" }

internal fun ResolveInterchangeEngine.extractXmlAttr(tagAttrs: String, attrName: String): String? {
    val m = Regex("""\b$attrName\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(tagAttrs)
    return m?.groupValues?.get(1)
}

internal fun ResolveInterchangeEngine.parseRationalSeconds(raw: String): Double {
    val cleaned = raw.trim().removeSuffix("s").removeSuffix("S")
    if (cleaned.contains('/')) {
        val parts = cleaned.split('/')
        val num = parts[0].trim().toDoubleOrNull() ?: 0.0
        val den = parts.getOrNull(1)?.trim()?.toDoubleOrNull()?.takeIf { it != 0.0 } ?: 1.0
        return num / den
    }
    return cleaned.toDoubleOrNull() ?: 0.0
}

internal fun ResolveInterchangeEngine.parseRationalFrames(raw: String, fps: Double): Long =
    (parseRationalSeconds(raw) * fps).roundToLong()

internal fun ResolveInterchangeEngine.parseSrtTimestampSeconds(raw: String): Double {
    val norm = raw.trim().replace(',', '.')
    val parts = norm.split(':')
    return when (parts.size) {
        3 -> {
            val hh = parts[0].toDoubleOrNull() ?: 0.0
            val mm = parts[1].toDoubleOrNull() ?: 0.0
            val ss = parts[2].toDoubleOrNull() ?: 0.0
            hh * 3600.0 + mm * 60.0 + ss
        }
        2 -> {
            val mm = parts[0].toDoubleOrNull() ?: 0.0
            val ss = parts[1].toDoubleOrNull() ?: 0.0
            mm * 60.0 + ss
        }
        else -> 0.0
    }
}

internal fun ResolveInterchangeEngine.escapeXml(s: String): String = s
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")

internal fun ResolveInterchangeEngine.unescapeXml(s: String): String = s
    .replace("&quot;", "\"")
    .replace("&apos;", "'")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&amp;", "&")

internal fun ResolveInterchangeEngine.escapeCsv(s: String): String =
    if (s.contains(',') || s.contains('"') || s.contains('\n')) {
        "\"${s.replace("\"", "\"\"")}\""
    } else s

internal fun ResolveInterchangeEngine.parseCsvLine(line: String): List<String> {
    val out = ArrayList<String>()
    val sb = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                sb.append('"')
                i++
            }
            c == '"' -> inQuotes = !inQuotes
            c == ',' && !inQuotes -> {
                out.add(sb.toString())
                sb.setLength(0)
            }
            else -> sb.append(c)
        }
        i++
    }
    out.add(sb.toString())
    return out
}

internal fun ResolveInterchangeEngine.parseCsvRows(content: String): List<Map<String, String>> {
    val lines = content.replace("\r\n", "\n").lines().filter { it.isNotBlank() }
    if (lines.size < 2) return emptyList()
    val headers = parseCsvLine(lines.first()).map { it.trim().removePrefix("\uFEFF").lowercase(Locale.US) }
    return lines.drop(1).map { line ->
        val cols = parseCsvLine(line)
        headers.mapIndexed { idx, h -> h to cols.getOrElse(idx) { "" } }.toMap()
    }
}

internal fun ResolveInterchangeEngine.parseAleRows(content: String): List<Map<String, String>> {
    val lines = content.replace("\r\n", "\n").lines()
    val colIdx = lines.indexOfFirst { it.trim().equals("Column", ignoreCase = true) }
    val dataIdx = lines.indexOfFirst { it.trim().equals("Data", ignoreCase = true) }
    if (colIdx < 0 || dataIdx <= colIdx) return emptyList()
    val headerLine = lines.subList(colIdx + 1, dataIdx).firstOrNull { it.isNotBlank() } ?: return emptyList()
    val headers = headerLine.split('\t').map { it.trim().lowercase(Locale.US) }
    return lines.drop(dataIdx + 1)
        .filter { it.isNotBlank() }
        .map { line ->
            val cols = line.split('\t')
            headers.mapIndexed { idx, h -> h to cols.getOrElse(idx) { "" } }.toMap()
        }
}
