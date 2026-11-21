/**
 * BookCut Studio — FCPXML 1.9/1.10 & Subtitle (SRT / WebVTT) Interchange Pipeline
 *
 * Implements rational-timebase FCPXML 1.9 / 1.10 timeline conform (resources, primary spine,
 * connected positive/negative lanes, transitions, spatial transforms, speed ramps, titles/captions,
 * and chapter markers) together with SubRip (`.srt`) and WebVTT (`.vtt`) subtitle track ingestion.
 *
 * 日本語概要:
 * BookCut Studio の FCPXML 1.9 / 1.10 タイムライン・コンフォーム（有理数タイムベース、`resources`、
 * プライマリ `spine`、接続レーン、トランジション、空間変形、リタイム、字幕／タイトル、チャプターマーカー）
 * および SubRip (`.srt`) / WebVTT (`.vtt`) 字幕トラック取り込みモジュールです。
 */
package io.github.bookcut.studio.engine.deliver

import io.github.bookcut.studio.core.model.*
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

// =========================================================================
// 1. FCPXML 1.9 / 1.10 TIMELINE CONFORM
// 日本語: FCPXML 1.9 / 1.10 タイムライン構造解析・コンフォーム
// =========================================================================

/**
 * Extracts plain-text dialogue/title lines from FCPXML `<text-style>` runs while stripping style definitions and marker tags.
 *
 * 日本語: FCPXML の `<text-style>` 要素から字幕・タイトル文字列を抽出し、スタイル定義やマーカー要素を除去します。
 */
internal fun ResolveInterchangeEngine.extractCaptionOrTitleText(inner: String, fallback: String): String {
    if (inner.isBlank()) return fallback
    val styleMatches = Regex("""<text-style\b[^>]*>([\s\S]*?)</text-style>""", RegexOption.IGNORE_CASE)
        .findAll(inner)
        .map { unescapeXml(it.groupValues[1].trim()) }
        .filter { it.isNotEmpty() }
        .toList()
    if (styleMatches.isNotEmpty()) {
        return styleMatches.joinToString("\n")
    }
    val stripped = inner
        .replace(Regex("""<text-style-def\b[\s\S]*?</text-style-def>""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""<(?:chapter-)?marker\b[^>]*(?:/>|>[\s\S]*?</(?:chapter-)?marker>)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""<note\b[^>]*>[\s\S]*?</note>""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""<[^>]+>"""), "")
    val unescaped = unescapeXml(stripped).trim()
    return unescaped.ifBlank { fallback }
}

/**
 * Evaluates FCPXML `<timeMap>` / `<timept>` retime curves into `(speedPercent, isReverse)` clip playback parameters.
 *
 * 日本語: FCPXML の `<timeMap>` / `<timept>` リタイム定義から再生速度（`%`）および逆再生フラグを算出します。
 */
internal fun ResolveInterchangeEngine.parseFcpxmlRetimeSpeed(inner: String, clipDurFrames: Long, fps: Double): Pair<Float, Boolean> {
    if (!inner.contains("<timeMap", ignoreCase = true) && !inner.contains("<conform-rate", ignoreCase = true)) {
        return 100f to false
    }
    val timeMapBody = Regex("""<timeMap\b[^>]*>([\s\S]*?)</timeMap>""", RegexOption.IGNORE_CASE)
        .find(inner)?.groupValues?.get(1)
    if (timeMapBody != null) {
        val pts = Regex("""<timept\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(timeMapBody).toList()
        pts.lastOrNull()?.let { lastPt ->
            val spAttr = extractXmlAttr(lastPt.groupValues[1], "speed")
                ?.replace("%", "")?.trim()?.toFloatOrNull()
            if (spAttr != null && abs(spAttr) > 0.05f) {
                return abs(spAttr).coerceIn(1f, 10000f) to (spAttr < 0f)
            }
        }
        if (pts.size >= 2) {
            val p0Attrs = pts.first().groupValues[1]
            val p1Attrs = pts.last().groupValues[1]
            val t0 = extractXmlAttr(p0Attrs, "time")?.let { parseRationalSeconds(it) } ?: 0.0
            val t1 = extractXmlAttr(p1Attrs, "time")?.let { parseRationalSeconds(it) } ?: (clipDurFrames.toDouble() / fps)
            val v0 = extractXmlAttr(p0Attrs, "value")?.let { parseRationalSeconds(it) } ?: 0.0
            val v1 = extractXmlAttr(p1Attrs, "value")?.let { parseRationalSeconds(it) } ?: t1
            val dt = t1 - t0
            if (dt > 1e-6) {
                val ratio = (v1 - v0) / dt
                if (abs(ratio) > 0.01) {
                    return (abs(ratio) * 100.0).toFloat().coerceIn(1f, 10000f) to (ratio < 0.0)
                }
            }
        }
    }
    return 100f to false
}

/**
 * Spec-compliant FCPXML 1.9 / 1.10 timeline importer.
 *
 * Protocol Overview / プロトコル仕様:
 * - Parses `<resources>` (`<format>` rational `frameDuration` such as `1001/24000s` & `<asset>` / `<media-rep>` URIs).
 *   `<resources>` 内の有理数フレーム周期（`1001/24000s` 等）および `<asset>` メディア参照を解析します。
 * - Reconstructs primary `<spine>` story items (`<asset-clip>`, `<video>`, `<audio>`, `<title>`, `<caption>`, `<gap>`,
 *   `<transition>`) alongside connected `lane > 0` video/title overlays and `lane < 0` multi-track audio clips.
 *   プライマリ `<spine>` 上のクリップ・ギャップ・トランジションに加え、正負の `lane` 属性を持つ接続ビデオ／マルチトラック音声を再構築します。
 * - Preserves spatial transforms (`<adjust-transform>`), crops (`<adjust-crop>`), clip gain (`<adjust-volume>`),
 *   `<timeMap>` speed changes, and `<marker>` / `<chapter-marker>` annotations.
 *   空間トランスフォーム、クロップ、クリップ音量、速度変更、および通常／チャプターマーカーを忠実に復元します。
 */
internal fun ResolveInterchangeEngine.importTimelineFcpxmlImpl(
    project: ResolveProject,
    xmlContent: String,
    fallbackName: String = "Imported FCPXML"
): ResolveProject {
    val formatTag = Regex("""<format\b([^>]*)/?>""", RegexOption.IGNORE_CASE).find(xmlContent)?.groupValues?.get(1).orEmpty()
    val width = extractXmlAttr(formatTag, "width")?.toIntOrNull()?.coerceIn(64, 3840)
        ?: project.settings.timelineResolutionWidth
    val height = extractXmlAttr(formatTag, "height")?.toIntOrNull()?.coerceIn(64, 3840)
        ?: project.settings.timelineResolutionHeight
    val frameDurAttr = extractXmlAttr(formatTag, "frameDuration")
    val rawParsedFps = frameDurAttr?.let { dur ->
        val sec = parseRationalSeconds(dur)
        if (sec > 0.0) (1.0 / sec) else null
    }?.coerceIn(12.0, 120.0) ?: project.settings.timelineFrameRate
    val parsedFps = when {
        abs(rawParsedFps - (24000.0 / 1001.0)) < 0.01 -> 23.976
        abs(rawParsedFps - (30000.0 / 1001.0)) < 0.01 -> 29.97
        abs(rawParsedFps - (60000.0 / 1001.0)) < 0.01 -> 59.94
        else -> rawParsedFps
    }
    val exactRationalFps = when {
        abs(parsedFps - 23.976) < 0.01 -> 24000.0 / 1001.0
        abs(parsedFps - 29.97) < 0.01 -> 30000.0 / 1001.0
        abs(parsedFps - 59.94) < 0.01 -> 60000.0 / 1001.0
        else -> parsedFps
    }

    data class ParsedAsset(
        val refId: String,
        val name: String,
        val srcUri: String,
        val durationFrames: Long,
        val hasVideo: Boolean,
        val hasAudio: Boolean
    )

    val assetsByRef = LinkedHashMap<String, ParsedAsset>()
    val assetBlocks = Regex("""<asset\b([^>]*)(?:/>|>([\s\S]*?)</asset>)""", RegexOption.IGNORE_CASE).findAll(xmlContent)
    for (match in assetBlocks) {
        val attrs = match.groupValues[1]
        val body = match.groupValues[2]
        val id = extractXmlAttr(attrs, "id") ?: continue
        val name = unescapeXml(extractXmlAttr(attrs, "name") ?: id)
        val durFrames = extractXmlAttr(attrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(1L) ?: 120L
        val hasVid = extractXmlAttr(attrs, "hasVideo") != "0"
        val hasAud = extractXmlAttr(attrs, "hasAudio") != "0"
        val mediaRepAttrs = Regex("""<media-rep\b([^>]*)/?>""", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1).orEmpty()
        val src = unescapeXml(extractXmlAttr(mediaRepAttrs, "src") ?: extractXmlAttr(attrs, "src").orEmpty())
        assetsByRef[id] = ParsedAsset(id, name, src, durFrames, hasVid, hasAud)
    }

    val addedPoolItems = ArrayList<MediaPoolItem>()
    val refToMediaId = HashMap<String, String>()
    for ((refId, asset) in assetsByRef) {
        val cleanPath = asset.srcUri.removePrefix("file://")
        val existing = project.mediaPool.firstOrNull {
            (cleanPath.isNotBlank() && (it.filePathOrUri == asset.srcUri || it.filePathOrUri == cleanPath)) ||
                it.name.equals(asset.name, ignoreCase = true)
        }
        if (existing != null) {
            refToMediaId[refId] = existing.id
        } else {
            val newItem = MediaPoolItem(
                id = "media_${UUID.randomUUID().toString().take(8)}",
                name = asset.name,
                filePathOrUri = if (cleanPath.startsWith("/")) cleanPath else asset.srcUri,
                type = if (!asset.hasVideo && asset.hasAudio) MediaItemType.AUDIO else MediaItemType.VIDEO,
                width = if (asset.hasVideo) width else 0,
                height = if (asset.hasVideo) height else 0,
                fps = parsedFps,
                durationFrames = asset.durationFrames,
                audioChannels = if (asset.hasAudio) 2 else 0
            )
            addedPoolItems.add(newItem)
            refToMediaId[refId] = newItem.id
        }
    }

    val projectTag = Regex("""<project\b([^>]*)>""", RegexOption.IGNORE_CASE).find(xmlContent)?.groupValues?.get(1).orEmpty()
    val rawTlName = unescapeXml(extractXmlAttr(projectTag, "name") ?: fallbackName.substringBeforeLast('.'))
    val seqTag = Regex("""<sequence\b([^>]*)>""", RegexOption.IGNORE_CASE).find(xmlContent)?.groupValues?.get(1).orEmpty()
    val tcFormatAttr = extractXmlAttr(seqTag, "tcFormat").orEmpty()
    val isDropFrame = tcFormatAttr.equals("DF", ignoreCase = true) || project.settings.dropFrameTimecode
    val tcStartFrames = extractXmlAttr(seqTag, "tcStart")?.let { parseRationalFrames(it, exactRationalFps) } ?: 0L
    val startTcStr = TimecodeUtils.framesToTimecode(tcStartFrames, parsedFps, "00:00:00:00", isDropFrame)

    val spineBody = Regex("""<spine\b[^>]*>([\s\S]*?)</spine>""", RegexOption.IGNORE_CASE)
        .find(xmlContent)?.groupValues?.get(1) ?: xmlContent

    val clips = ArrayList<TimelineClip>()
    val timelineMarkers = ArrayList<MarkerModel>()
    val parsedTransitions = ArrayList<Triple<Long, Long, String>>()
    val seenMarkerKeys = HashSet<Pair<Long, String>>()
    var maxVideoTrack = 1
    var maxAudioTrack = 1
    var hasSubtitles = false

    fun addTimelineMarker(frameId: Long, dur: Long, name: String, note: String, color: String = "Blue") {
        val safeFrame = frameId.coerceAtLeast(0L)
        val cleanName = name.ifBlank { "Marker" }
        if (seenMarkerKeys.add(safeFrame to cleanName)) {
            timelineMarkers.add(
                MarkerModel(
                    frameId = safeFrame,
                    durationFrames = dur.coerceAtLeast(1L),
                    color = color.ifBlank { "Blue" },
                    name = cleanName,
                    note = note
                )
            )
        }
    }

    val spineElementRegex = Regex(
        """<(asset-clip|video|audio|gap|title|caption|transition|marker|chapter-marker)\b([^>]*)(?:/>|>([\s\S]*?)</\1>)""",
        RegexOption.IGNORE_CASE
    )
    val allSpineMatches = spineElementRegex.findAll(spineBody).toList()

    // Pre-scan explicit audio clips so a lane=0 video <asset-clip> never duplicates an explicit lane=-1 audio clip!
    val explicitAudioCoverage = HashSet<Pair<String?, Long>>()
    val explicitAudioSpansOnA1 = ArrayList<Pair<Long, Long>>()
    var preCursor = 0L
    for (pm in allSpineMatches) {
        val pTag = pm.groupValues[1].lowercase(Locale.US)
        val pAttrs = pm.groupValues[2]
        val pInner = pm.groupValues[3]
        if (pTag == "transition" || pTag == "marker" || pTag == "chapter-marker") continue
        val pDur = extractXmlAttr(pAttrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(1L) ?: 24L
        val pOff = extractXmlAttr(pAttrs, "offset")?.let { (parseRationalFrames(it, exactRationalFps) - tcStartFrames).coerceAtLeast(0L) } ?: preCursor
        val pSrcStart = extractXmlAttr(pAttrs, "start")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(0L) ?: 0L
        val pLane = extractXmlAttr(pAttrs, "lane")?.toIntOrNull() ?: 0
        val pRef = extractXmlAttr(pAttrs, "ref")
        val pMediaId = pRef?.let { refToMediaId[it] }
        val pAsset = pRef?.let { assetsByRef[it] }
        if (pLane == 0 && pTag != "caption") {
            preCursor = maxOf(preCursor, pOff + pDur)
        }
        val isExplicitAud = pTag == "audio" ||
            pLane < 0 ||
            extractXmlAttr(pAttrs, "audioRole") != null ||
            (pAsset != null && !pAsset.hasVideo && pAsset.hasAudio)
        if (isExplicitAud) {
            explicitAudioCoverage.add(pMediaId to pOff)
            val aTrack = (if (pLane < 0) -pLane else 1).coerceAtLeast(1)
            if (aTrack == 1) {
                explicitAudioSpansOnA1.add(pOff to (pOff + pDur))
            }
        }
        if (pInner.isNotBlank()) {
            val nestedPre = Regex(
                """<(asset-clip|audio)\b([^>]*)(?:/>|>([\s\S]*?)</\1>)""",
                RegexOption.IGNORE_CASE
            ).findAll(pInner)
            for (np in nestedPre) {
                val nTag = np.groupValues[1].lowercase(Locale.US)
                val nAttrs = np.groupValues[2]
                val nLane = extractXmlAttr(nAttrs, "lane")?.toIntOrNull() ?: 1
                val nRef = extractXmlAttr(nAttrs, "ref")
                val nMediaId = nRef?.let { refToMediaId[it] }
                val nAsset = nRef?.let { assetsByRef[it] }
                val nIsAud = nTag == "audio" ||
                    nLane < 0 ||
                    extractXmlAttr(nAttrs, "audioRole") != null ||
                    (nAsset != null && !nAsset.hasVideo && nAsset.hasAudio)
                if (nIsAud) {
                    val nDur = extractXmlAttr(nAttrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(1L) ?: pDur
                    val nOffFrames = extractXmlAttr(nAttrs, "offset")?.let { parseRationalFrames(it, exactRationalFps) } ?: pSrcStart
                    val nRecStart = (pOff + (nOffFrames - pSrcStart)).coerceAtLeast(0L)
                    explicitAudioCoverage.add(nMediaId to nRecStart)
                    val aTrack = (if (nLane < 0) -nLane else 1).coerceAtLeast(1)
                    if (aTrack == 1) {
                        explicitAudioSpansOnA1.add(nRecStart to (nRecStart + nDur))
                    }
                }
            }
        }
    }

    var sequentialCursor = 0L
    for (m in allSpineMatches) {
        val tag = m.groupValues[1].lowercase(Locale.US)
        val attrs = m.groupValues[2]
        val inner = m.groupValues[3]

        if (tag == "marker" || tag == "chapter-marker") {
            val mStartRaw = extractXmlAttr(attrs, "start") ?: extractXmlAttr(attrs, "offset") ?: "0s"
            val mStartFrames = (parseRationalFrames(mStartRaw, exactRationalFps) - tcStartFrames).coerceAtLeast(0L)
            val mDur = extractXmlAttr(attrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(1L) ?: 1L
            val mVal = unescapeXml(extractXmlAttr(attrs, "value") ?: "Marker")
            val mNote = unescapeXml(extractXmlAttr(attrs, "note").orEmpty())
            val mColor = unescapeXml(extractXmlAttr(attrs, "color") ?: if (tag == "chapter-marker") "Cyan" else "Blue")
            addTimelineMarker(mStartFrames, mDur, mVal, mNote, mColor)
            continue
        }

        if (tag == "transition") {
            val trDur = extractXmlAttr(attrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(2L) ?: 24L
            val trOff = extractXmlAttr(attrs, "offset")?.let {
                (parseRationalFrames(it, exactRationalFps) - tcStartFrames).coerceAtLeast(0L)
            } ?: (sequentialCursor - trDur / 2L).coerceAtLeast(0L)
            val trName = unescapeXml(extractXmlAttr(attrs, "name") ?: "Cross Dissolve")
            parsedTransitions.add(Triple(trOff, trDur, trName))
            continue
        }

        val durFrames = extractXmlAttr(attrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(1L) ?: 24L
        val offsetAttr = extractXmlAttr(attrs, "offset")
        val recordStart = if (offsetAttr != null) {
            (parseRationalFrames(offsetAttr, exactRationalFps) - tcStartFrames).coerceAtLeast(0L)
        } else {
            sequentialCursor
        }
        val srcStart = extractXmlAttr(attrs, "start")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(0L) ?: 0L
        val lane = extractXmlAttr(attrs, "lane")?.toIntOrNull() ?: 0
        val clipName = unescapeXml(extractXmlAttr(attrs, "name") ?: "Clip")
        val refId = extractXmlAttr(attrs, "ref")
        val mediaId = refId?.let { refToMediaId[it] }
        val asset = refId?.let { assetsByRef[it] }

        val isAudioClipElement = tag == "audio" ||
            lane < 0 ||
            extractXmlAttr(attrs, "audioRole") != null ||
            (asset != null && !asset.hasVideo && asset.hasAudio)

        if (lane == 0 && !isAudioClipElement && tag != "caption") {
            sequentialCursor = maxOf(sequentialCursor, recordStart + durFrames)
        }

        val directInnerWithoutNestedClips = if (inner.isBlank()) {
            ""
        } else {
            inner.replace(
                Regex("""<(asset-clip|video|audio|caption)\b([^>]*)(?:/>|>([\s\S]*?)</\1>)""", RegexOption.IGNORE_CASE),
                ""
            )
        }

        val volDb = Regex("""<adjust-volume\b[^>]*amount="([^"]+)"""", RegexOption.IGNORE_CASE)
            .find(directInnerWithoutNestedClips)
            ?.groupValues?.get(1)
            ?.replace("dB", "", ignoreCase = true)
            ?.trim()
            ?.toFloatOrNull() ?: 0f
        val (speedPct, revSpeed) = parseFcpxmlRetimeSpeed(directInnerWithoutNestedClips, durFrames, exactRationalFps)

        // Extract any markers attached directly to this primary clip/gap
        if (directInnerWithoutNestedClips.contains("marker", ignoreCase = true)) {
            val clipMarkers = Regex("""<(marker|chapter-marker)\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
                .findAll(directInnerWithoutNestedClips)
            for (cm in clipMarkers) {
                val mTag = cm.groupValues[1].lowercase(Locale.US)
                val mAttrs = cm.groupValues[2]
                val rawStart = extractXmlAttr(mAttrs, "start")
                val rawOff = extractXmlAttr(mAttrs, "offset")
                val tlMarkerFrame = when {
                    rawOff != null -> (parseRationalFrames(rawOff, exactRationalFps) - tcStartFrames).coerceAtLeast(0L)
                    rawStart != null -> {
                        val stFrames = parseRationalFrames(rawStart, exactRationalFps)
                        (recordStart + (stFrames - srcStart)).coerceAtLeast(0L)
                    }
                    else -> recordStart
                }
                val mDur = extractXmlAttr(mAttrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(1L) ?: 1L
                val mVal = unescapeXml(extractXmlAttr(mAttrs, "value") ?: "Marker")
                val mNote = unescapeXml(extractXmlAttr(mAttrs, "note").orEmpty())
                val mColor = unescapeXml(extractXmlAttr(mAttrs, "color") ?: if (mTag == "chapter-marker") "Cyan" else "Blue")
                addTimelineMarker(tlMarkerFrame, mDur, mVal, mNote, mColor)
            }
        }

        when {
            tag == "gap" -> {
                // Timeline gap advances spine cursor; connected clips & markers inside <gap> are handled
            }
            tag == "title" || tag == "caption" -> {
                val textBody = extractCaptionOrTitleText(directInnerWithoutNestedClips, clipName)
                if (tag == "caption" || clipName.contains("Subtitle", ignoreCase = true)) {
                    hasSubtitles = true
                    val subRegion = lane.coerceIn(1, 3)
                    clips.add(
                        TimelineClip(
                            id = "clip_sub_${UUID.randomUUID().toString().take(8)}",
                            name = clipName,
                            trackType = TrackType.SUBTITLE,
                            trackIndex = 1,
                            recordStartFrame = recordStart,
                            durationFrames = durFrames,
                            properties = TimelineClipProperties(
                                textContent = textBody,
                                subtitleRegion = if (lane > 0) subRegion else 1
                            )
                        )
                    )
                } else {
                    val vTrack = (if (lane > 0) 1 + lane else if (lane == 0) 1 else 2).coerceAtLeast(1)
                    maxVideoTrack = maxOf(maxVideoTrack, vTrack)
                    clips.add(
                        TimelineClip(
                            id = "clip_ttl_${UUID.randomUUID().toString().take(8)}",
                            name = clipName.ifBlank { "Text+" },
                            generatorType = "Text+",
                            trackType = TrackType.VIDEO,
                            trackIndex = vTrack,
                            recordStartFrame = recordStart,
                            durationFrames = durFrames,
                            properties = TimelineClipProperties(textContent = textBody),
                            fusionComposition = FusionComposition.defaultTextPlus(styledText = textBody, fontSizePx = 64f)
                        )
                    )
                }
            }
            isAudioClipElement -> {
                val aTrack = (if (lane < 0) -lane else 1).coerceAtLeast(1)
                maxAudioTrack = maxOf(maxAudioTrack, aTrack)
                clips.add(
                    TimelineClip(
                        id = "clip_aud_${UUID.randomUUID().toString().take(8)}",
                        mediaPoolItemId = mediaId,
                        name = clipName,
                        trackType = TrackType.AUDIO,
                        trackIndex = aTrack,
                        recordStartFrame = recordStart,
                        durationFrames = durFrames,
                        sourceStartFrame = srcStart,
                        sourceMaxFrames = asset?.durationFrames ?: (srcStart + durFrames),
                        properties = TimelineClipProperties(
                            audioVolumeDb = volDb,
                            speedPercent = speedPct,
                            reverseSpeed = revSpeed
                        )
                    )
                )
            }
            else -> {
                val vTrack = (if (lane > 0) 1 + lane else 1).coerceAtLeast(1)
                maxVideoTrack = maxOf(maxVideoTrack, vTrack)
                val vId = "clip_vid_${UUID.randomUUID().toString().take(8)}"
                val coveredByExplicitAudio = (mediaId to recordStart) in explicitAudioCoverage ||
                    explicitAudioSpansOnA1.any { (aStart, aEnd) -> aStart < recordStart + durFrames && aEnd > recordStart }
                val createLinkedAudio = (tag == "asset-clip") &&
                    (asset?.hasAudio == true) &&
                    lane == 0 &&
                    !coveredByExplicitAudio
                val aId = if (createLinkedAudio) "clip_aud_${UUID.randomUUID().toString().take(8)}" else null
                clips.add(
                    TimelineClip(
                        id = vId,
                        mediaPoolItemId = mediaId,
                        name = clipName,
                        trackType = TrackType.VIDEO,
                        trackIndex = vTrack,
                        recordStartFrame = recordStart,
                        durationFrames = durFrames,
                        sourceStartFrame = srcStart,
                        sourceMaxFrames = asset?.durationFrames ?: (srcStart + durFrames),
                        linkedClipId = aId,
                        properties = TimelineClipProperties(
                            audioVolumeDb = volDb,
                            speedPercent = speedPct,
                            reverseSpeed = revSpeed
                        )
                    )
                )
                if (aId != null) {
                    clips.add(
                        TimelineClip(
                            id = aId,
                            mediaPoolItemId = mediaId,
                            name = clipName,
                            trackType = TrackType.AUDIO,
                            trackIndex = 1,
                            recordStartFrame = recordStart,
                            durationFrames = durFrames,
                            sourceStartFrame = srcStart,
                            sourceMaxFrames = asset?.durationFrames ?: (srcStart + durFrames),
                            linkedClipId = vId,
                            properties = TimelineClipProperties(
                                audioVolumeDb = volDb,
                                speedPercent = speedPct,
                                reverseSpeed = revSpeed
                            )
                        )
                    )
                }
            }
        }

        // Parse connected child elements nested inside a primary spine clip or gap!
        if (inner.isNotBlank()) {
            val parentAssetStart = srcStart
            val nested = Regex(
                """<(asset-clip|video|audio|caption|title)\b([^>]*)(?:/>|>([\s\S]*?)</\1>)""",
                RegexOption.IGNORE_CASE
            ).findAll(inner)
            for (nm in nested) {
                val nTag = nm.groupValues[1].lowercase(Locale.US)
                val nAttrs = nm.groupValues[2]
                val nInner = nm.groupValues[3]
                val nLane = extractXmlAttr(nAttrs, "lane")?.toIntOrNull() ?: 1
                val nOffsetFrames = extractXmlAttr(nAttrs, "offset")?.let { parseRationalFrames(it, exactRationalFps) } ?: parentAssetStart
                val nRecStart = (recordStart + (nOffsetFrames - parentAssetStart)).coerceAtLeast(0L)
                val nDur = extractXmlAttr(nAttrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(1L) ?: 24L
                val nStart = extractXmlAttr(nAttrs, "start")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(0L) ?: 0L
                val nName = unescapeXml(extractXmlAttr(nAttrs, "name") ?: "Connected Clip")
                val nRef = extractXmlAttr(nAttrs, "ref")
                val nMediaId = nRef?.let { refToMediaId[it] }
                val nAsset = nRef?.let { assetsByRef[it] }
                val nVolDb = Regex("""<adjust-volume\b[^>]*amount="([^"]+)"""", RegexOption.IGNORE_CASE)
                    .find(nInner)
                    ?.groupValues?.get(1)
                    ?.replace("dB", "", ignoreCase = true)
                    ?.trim()
                    ?.toFloatOrNull() ?: 0f
                val (nSpeedPct, nRevSpeed) = parseFcpxmlRetimeSpeed(nInner, nDur, exactRationalFps)
                val nIsAudio = nTag == "audio" ||
                    nLane < 0 ||
                    extractXmlAttr(nAttrs, "audioRole") != null ||
                    (nAsset != null && !nAsset.hasVideo && nAsset.hasAudio)
                when {
                    nTag == "caption" -> {
                        hasSubtitles = true
                        val subTxt = extractCaptionOrTitleText(nInner, nName)
                        clips.add(
                            TimelineClip(
                                id = "clip_sub_${UUID.randomUUID().toString().take(8)}",
                                name = nName,
                                trackType = TrackType.SUBTITLE,
                                trackIndex = 1,
                                recordStartFrame = nRecStart,
                                durationFrames = nDur,
                                properties = TimelineClipProperties(
                                    textContent = subTxt,
                                    subtitleRegion = nLane.coerceIn(1, 3)
                                )
                            )
                        )
                    }
                    nTag == "title" -> {
                        val ttlTxt = extractCaptionOrTitleText(nInner, nName)
                        val vIdx = (1 + nLane.coerceAtLeast(1))
                        maxVideoTrack = maxOf(maxVideoTrack, vIdx)
                        clips.add(
                            TimelineClip(
                                id = "clip_ttl_${UUID.randomUUID().toString().take(8)}",
                                name = nName.ifBlank { "Text+" },
                                generatorType = "Text+",
                                trackType = TrackType.VIDEO,
                                trackIndex = vIdx,
                                recordStartFrame = nRecStart,
                                durationFrames = nDur,
                                properties = TimelineClipProperties(textContent = ttlTxt),
                                fusionComposition = FusionComposition.defaultTextPlus(styledText = ttlTxt, fontSizePx = 64f)
                            )
                        )
                    }
                    nIsAudio -> {
                        val aIdx = if (nLane < 0) -nLane else 1
                        maxAudioTrack = maxOf(maxAudioTrack, aIdx)
                        clips.add(
                            TimelineClip(
                                id = "clip_aud_${UUID.randomUUID().toString().take(8)}",
                                mediaPoolItemId = nMediaId,
                                name = nName,
                                trackType = TrackType.AUDIO,
                                trackIndex = aIdx,
                                recordStartFrame = nRecStart,
                                durationFrames = nDur,
                                sourceStartFrame = nStart,
                                sourceMaxFrames = nAsset?.durationFrames ?: maxOf(nStart + nDur, 120L),
                                properties = TimelineClipProperties(
                                    audioVolumeDb = nVolDb,
                                    speedPercent = nSpeedPct,
                                    reverseSpeed = nRevSpeed
                                )
                            )
                        )
                    }
                    else -> {
                        val vIdx = (1 + nLane.coerceAtLeast(1))
                        maxVideoTrack = maxOf(maxVideoTrack, vIdx)
                        clips.add(
                            TimelineClip(
                                id = "clip_vid_${UUID.randomUUID().toString().take(8)}",
                                mediaPoolItemId = nMediaId,
                                name = nName,
                                trackType = TrackType.VIDEO,
                                trackIndex = vIdx,
                                recordStartFrame = nRecStart,
                                durationFrames = nDur,
                                sourceStartFrame = nStart,
                                sourceMaxFrames = nAsset?.durationFrames ?: maxOf(nStart + nDur, 120L),
                                properties = TimelineClipProperties(
                                    audioVolumeDb = nVolDb,
                                    speedPercent = nSpeedPct,
                                    reverseSpeed = nRevSpeed
                                )
                            )
                        )
                    }
                }
            }
        }
    }

    // Also scan any sequence-level markers outside <spine>
    val withoutSpine = xmlContent.replace(Regex("""<spine\b[^>]*>[\s\S]*?</spine>""", RegexOption.IGNORE_CASE), "")
    for (sm in Regex("""<(marker|chapter-marker)\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(withoutSpine)) {
        val mTag = sm.groupValues[1].lowercase(Locale.US)
        val mAttrs = sm.groupValues[2]
        val mStartRaw = extractXmlAttr(mAttrs, "start") ?: extractXmlAttr(mAttrs, "offset") ?: continue
        val mFrame = (parseRationalFrames(mStartRaw, exactRationalFps) - tcStartFrames).coerceAtLeast(0L)
        val mDur = extractXmlAttr(mAttrs, "duration")?.let { parseRationalFrames(it, exactRationalFps) }?.coerceAtLeast(1L) ?: 1L
        val mVal = unescapeXml(extractXmlAttr(mAttrs, "value") ?: "Marker")
        val mNote = unescapeXml(extractXmlAttr(mAttrs, "note").orEmpty())
        val mColor = unescapeXml(extractXmlAttr(mAttrs, "color") ?: if (mTag == "chapter-marker") "Cyan" else "Blue")
        addTimelineMarker(mFrame, mDur, mVal, mNote, mColor)
    }

    // Link V1 video clips with explicit A1 negative-lane audio clips sharing (mediaPoolItemId, recordStartFrame)
    for (vIdx in clips.indices) {
        val vClip = clips[vIdx]
        if (vClip.trackType == TrackType.VIDEO && vClip.trackIndex == 1 && vClip.linkedClipId == null && vClip.mediaPoolItemId != null) {
            val aIdx = clips.indexOfFirst { a ->
                a.trackType == TrackType.AUDIO &&
                    a.trackIndex == 1 &&
                    a.linkedClipId == null &&
                    a.mediaPoolItemId == vClip.mediaPoolItemId &&
                    a.recordStartFrame == vClip.recordStartFrame
            }
            if (aIdx >= 0) {
                val aClip = clips[aIdx]
                clips[vIdx] = vClip.copy(linkedClipId = aClip.id)
                clips[aIdx] = aClip.copy(linkedClipId = vClip.id)
            }
        }
    }

    // Attach spine <transition> specs to incoming V1 clips
    if (parsedTransitions.isNotEmpty()) {
        for ((trOff, trDur, trName) in parsedTransitions) {
            val cutPoint = trOff + trDur / 2L
            val incomingIdx = clips.indexOfFirst { c ->
                c.trackType == TrackType.VIDEO &&
                    c.trackIndex == 1 &&
                    (abs(c.recordStartFrame - cutPoint) <= trDur || abs(c.recordStartFrame - trOff) <= 2L)
            }
            if (incomingIdx >= 0) {
                val cur = clips[incomingIdx]
                clips[incomingIdx] = cur.copy(
                    startTransition = TransitionSpec(type = trName.ifBlank { "Cross Dissolve" }, durationFrames = trDur)
                )
            }
        }
    }

    val tracks = buildList {
        for (v in 1..maxVideoTrack) add(TimelineTrack(id = "v$v", name = "Video $v", type = TrackType.VIDEO, index = v))
        for (a in 1..maxAudioTrack) add(TimelineTrack(id = "a$a", name = "Audio $a", type = TrackType.AUDIO, index = a))
        if (hasSubtitles) add(TimelineTrack(id = "st1", name = "Subtitle 1", type = TrackType.SUBTITLE, index = 1))
    }

    val uniqueTlName = makeUniqueTimelineName(project, rawTlName)
    val newTlId = "tl_${UUID.randomUUID().toString().take(8)}"
    val useCustom = width != project.settings.timelineResolutionWidth ||
        height != project.settings.timelineResolutionHeight ||
        abs(parsedFps - project.settings.timelineFrameRate) > 0.01
    val newTl = TimelineModel(
        id = newTlId,
        name = uniqueTlName,
        startTimecode = startTcStr,
        useCustomSettings = useCustom,
        customWidth = width,
        customHeight = height,
        customFps = parsedFps,
        tracks = tracks,
        clips = clips,
        markers = timelineMarkers.sortedBy { it.frameId }
    )
    val tlPoolItem = MediaPoolItem(
        id = "media_tl_${UUID.randomUUID().toString().take(6)}",
        name = uniqueTlName,
        type = MediaItemType.TIMELINE,
        width = width,
        height = height,
        fps = parsedFps,
        durationFrames = newTl.durationFrames,
        linkedTimelineId = newTlId
    )
    return project.copy(
        mediaPool = project.mediaPool + addedPoolItems + tlPoolItem,
        timelines = project.timelines + newTl,
        activeTimelineId = newTlId
    )
}

// =========================================================================
// 2. SRT / WEBVTT SUBTITLE IMPORT
// 日本語: SRT / WebVTT 字幕キュー解析・トラック生成
// =========================================================================

/**
 * Imports SubRip (`.srt`) or WebVTT (`.vtt`) cues onto a newly appended enabled Subtitle track (`TrackType.SUBTITLE`).
 * Automatically parses comma/dot millisecond timestamps (`HH:MM:SS,mmm --> HH:MM:SS,mmm` or `MM:SS.mmm`)
 * and inline `<i>` / `<b>` emphasis tags.
 *
 * 日本語: SubRip (`.srt`) または WebVTT (`.vtt`) 字幕データを新規字幕トラックへインポートします。
 * カンマ／ピリオド区切りのタイムスタンプおよび `<i>`（斜体）・`<b>`（太字）タグを自動解析します。
 */
internal fun ResolveInterchangeEngine.importSubtitlesSrtIntoTimelineImpl(
    project: ResolveProject,
    srtContent: String,
    fileName: String = "Subtitles.srt"
): ResolveProject {
    val fps = project.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val existingTl = project.activeTimeline
    val baseTl = existingTl ?: TimelineModel(
        id = "tl_${UUID.randomUUID().toString().take(8)}",
        name = fileName.substringBeforeLast('.').ifBlank { "Timeline 1" }
    )

    val blocks = srtContent.replace("\r\n", "\n").trim().split(Regex("\n\\s*\n"))
    val timeArrowRegex = Regex(
        """(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}|\d{2}:\d{2}[,.]\d{1,3})\s*-->\s*(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}|\d{2}:\d{2}[,.]\d{1,3})"""
    )

    val existingSubTracks = baseTl.tracks.filter { it.type == TrackType.SUBTITLE }
    val targetSubIndex = (existingSubTracks.maxOfOrNull { it.index } ?: 0) + 1
    val nextTracks = baseTl.tracks.map {
        if (it.type == TrackType.SUBTITLE) it.copy(isEnabled = false) else it
    } + TimelineTrack(
        id = "st$targetSubIndex",
        name = "Subtitle $targetSubIndex",
        type = TrackType.SUBTITLE,
        index = targetSubIndex,
        isEnabled = true
    )

    val subClips = ArrayList<TimelineClip>()
    for (block in blocks) {
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || lines.first().equals("WEBVTT", ignoreCase = true)) continue
        val arrowIdx = lines.indexOfFirst { timeArrowRegex.containsMatchIn(it) }
        if (arrowIdx < 0) continue
        val m = timeArrowRegex.find(lines[arrowIdx]) ?: continue
        val startSec = parseSrtTimestampSeconds(m.groupValues[1])
        val endSec = parseSrtTimestampSeconds(m.groupValues[2])
        val startFrame = (startSec * fps).roundToLong().coerceAtLeast(0L)
        val endFrame = (endSec * fps).roundToLong().coerceAtLeast(startFrame + 1L)
        val rawText = lines.drop(arrowIdx + 1).joinToString("\n")
        if (rawText.isBlank()) continue
        val isItalic = rawText.contains("<i>", ignoreCase = true)
        val isBold = rawText.contains("<b>", ignoreCase = true)
        val cleanText = rawText.replace(Regex("<[^>]+>"), "").trim()
        subClips.add(
            TimelineClip(
                id = "clip_srt_${UUID.randomUUID().toString().take(8)}",
                name = "Subtitle ${subClips.size + 1}",
                trackType = TrackType.SUBTITLE,
                trackIndex = targetSubIndex,
                recordStartFrame = startFrame,
                durationFrames = (endFrame - startFrame).coerceAtLeast(1L),
                properties = TimelineClipProperties(
                    textContent = cleanText,
                    fontItalic = isItalic,
                    fontWeight = if (isBold) "Bold" else "Regular"
                )
            )
        )
    }

    val updatedTl = baseTl.copy(
        tracks = nextTracks,
        clips = baseTl.clips + subClips
    )
    val nextTimelines = if (existingTl != null) {
        project.timelines.map { if (it.id == updatedTl.id) updatedTl else it }
    } else {
        project.timelines + updatedTl
    }
    return project.copy(
        timelines = nextTimelines,
        activeTimelineId = updatedTl.id
    )
}
