/**
 * BookCut Studio — Deliver Render Engine Facade, Project `.drp` Codec & Text Timeline Exporters
 *
 * Primary entry point for BookCut Studio's Deliver & Photo export subsystem:
 * - Manages shared multi-threaded YUV420 worker threads and zero-allocation plane scratch buffers
 * - Serializes and deserializes `.drp` project documents via `kotlinx.serialization`
 * - Exports timelines to FCPXML 1.10, CMX 3600 EDL (with `|C:ResolveColor*` marker metadata),
 *   SubRip (`.srt`), and WebVTT (`.vtt`)
 * - Exposes binary/source-compatible 1-line forwarders into the 6 specialized sibling deliver modules
 *   (ISO-BMFF atoms, job orchestrator, hardware `MediaCodec`, fallback muxers, Fairlight audio, and cinema image codecs)
 *
 * 日本語概要:
 * BookCut Studio のデリバー書き出しおよびプロジェクト入出力を統括するコア・ファサードです。
 * - マルチスレッド YUV420 色空間変換ワーカープールおよび再利用プレーンバッファの管理
 * - プロジェクト定義ファイル (`.drp`) の JSON シリアライズ／デシリアライズ
 * - FCPXML 1.10、CMX 3600 EDL（`|C:ResolveColor*` マーカー対応）、SubRip (`.srt`)、WebVTT (`.vtt`) 書き出し
 * - 分割された 6 つの専門モジュール（MP4 アトム注入、レンダーキュー統括、ハードウェアエンコーダ、
 *   フォールバックコンテナ、Fairlight 音声パイプライン、DPX/EXR/TIFF/PNG 静止画コーデック）への 1 行委譲 API
 */
package io.github.bookcut.studio.engine.deliver

import android.content.Context
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.DeliverRenderSettings
import io.github.bookcut.studio.core.model.MarkerModel
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.PhotoDeliverSettings
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.CubeLut3D
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.json.Json

/**
 * Master Deliver & Photo export engine singleton for BookCut Studio.
 *
 * 日本語: 映像・音声・連番静止画・NLE 交換データのレンダリングおよび書き出しを担うシングルトンエンジンです。
 */
object DeliverRenderEngine {

    internal const val AUDIO_STREAM_CHUNK_FRAMES = 4096

    internal val yuvWorkerCount: Int = min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
    internal val yuvWorkerThreadId = AtomicInteger(1)
    internal val yuvWorkerPool: ExecutorService? = if (yuvWorkerCount > 1) {
        Executors.newFixedThreadPool(yuvWorkerCount) { runnable ->
            Thread(runnable, "BookCut-Yuv420Worker-${yuvWorkerThreadId.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY + 1
            }
        }
    } else {
        null
    }

    internal class YuvPlaneScratchPool(
        var yBytes: ByteArray = ByteArray(0),
        var uBytes: ByteArray = ByteArray(0),
        var vBytes: ByteArray = ByteArray(0)
    ) {
        fun ensureCapacities(yCap: Int, uCap: Int, vCap: Int) {
            if (yCap > yBytes.size) yBytes = ByteArray(yCap)
            if (uCap > uBytes.size) uBytes = ByteArray(uCap)
            if (vCap > vBytes.size) vBytes = ByteArray(vCap)
        }
    }

    internal val pooledYuvScratch = AtomicReference<YuvPlaneScratchPool?>(null)

    internal val DEFAULT_FRAME_PROVIDER: (Long, Int, Int) -> IntArray = { _, _, _ -> IntArray(0) }

    internal val drpJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
    }

    internal fun sanitizeFps(fps: Double): Double {
        if (!fps.isFinite() || fps <= 0.0) return 24.0
        return when {
            abs(fps - 23.976) < 0.01 -> 24000.0 / 1001.0
            abs(fps - 29.97) < 0.01 -> 30000.0 / 1001.0
            abs(fps - 59.94) < 0.01 -> 60000.0 / 1001.0
            else -> fps
        }
    }

    internal fun resolveFcpxmlFrameRational(fps: Double): Pair<Long, Long> = when {
        abs(fps - 23.976) < 0.03 || abs(fps - (24000.0 / 1001.0)) < 0.03 -> 1001L to 24000L
        abs(fps - 24.0) < 0.02 -> 100L to 2400L
        abs(fps - 25.0) < 0.02 -> 100L to 2500L
        abs(fps - 29.97) < 0.03 || abs(fps - (30000.0 / 1001.0)) < 0.03 -> 1001L to 30000L
        abs(fps - 30.0) < 0.02 -> 100L to 3000L
        abs(fps - 50.0) < 0.02 -> 100L to 5000L
        abs(fps - 59.94) < 0.03 || abs(fps - (60000.0 / 1001.0)) < 0.03 -> 1001L to 60000L
        abs(fps - 60.0) < 0.02 -> 100L to 6000L
        else -> 100L to (fps * 100.0).roundToLong().coerceAtLeast(100L)
    }

    internal fun framesToExactRationalSec(frames: Long, frameNum: Long, frameDen: Long): String =
        if (frames == 0L) "0s" else "${frames * frameNum}/${frameDen.coerceAtLeast(1L)}s"

    /**
     * Normalizes shorthand `%` filename tokens (`%TimelineName`, `%ClipName`, `%FPS`, `%ReelName`, `%Version`)
     * before delegating to [ResolveInterchangeEngine.resolveDeliverFilenameTokens] so both spaced and unspaced
     * metadata variables resolve identically.
     */
    @JvmOverloads
    fun resolveDeliverFilename(
        rawTemplate: String,
        project: ResolveProject,
        timeline: TimelineModel,
        clip: TimelineClip? = null,
        mediaItem: MediaPoolItem? = null,
        clipIndexOneBased: Int = 1,
        width: Int = project.settings.timelineResolutionWidth,
        height: Int = project.settings.timelineResolutionHeight,
        fps: Double = project.settings.timelineFrameRate,
        codec: String = project.deliverSettings.videoCodec,
        filenameDigits: Int = 3
    ): String {
        if (!rawTemplate.contains('%')) return rawTemplate
        val normalized = rawTemplate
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
        return ResolveInterchangeEngine.resolveDeliverFilenameTokens(
            rawTemplate = normalized,
            project = project,
            timeline = timeline,
            clip = clip,
            mediaItem = mediaItem,
            clipIndexOneBased = clipIndexOneBased,
            width = width,
            height = height,
            fps = fps,
            codec = codec,
            filenameDigits = filenameDigits
        )
    }

    /** Serializes/deserializes BookCut Studio Project (.drp JSON format). */
    /** Serializes [project] to pretty-printed `.drp` JSON / プロジェクトを `.drp` JSON 文字列へ変換します。 */
    fun serializeProjectDrp(project: ResolveProject): String =
        drpJson.encodeToString(ResolveProject.serializer(), project)

    /** Deserializes a [ResolveProject] from `.drp` JSON / `.drp` JSON からプロジェクトモデルを復元します。 */
    fun deserializeProjectDrp(drpContent: String): ResolveProject =
        drpJson.decodeFromString(ResolveProject.serializer(), drpContent)

    /** Exports standard interchange formats. */
    /**
     * Exports [timeline] as a spec-compliant FCPXML 1.10 document with exact rational frame durations
     * (`1001/24000s`, `1001/30000s`, etc.), connected video/audio/caption lanes, transforms, and chapter markers.
     *
     * 日本語: タイムラインを正確な有理数フレーム周期（`1001/24000s` 等）、接続ビデオ／音声／字幕レーン、
     * 空間トランスフォーム、チャプターマーカーを含む FCPXML 1.10 ドキュメントとして書き出します。
     */
    fun exportTimelineFcpxml(project: ResolveProject, timeline: TimelineModel): String {
        val width = (if (timeline.useCustomSettings) timeline.customWidth else project.settings.timelineResolutionWidth)
            .coerceAtLeast(1)
        val height = (if (timeline.useCustomSettings) timeline.customHeight else project.settings.timelineResolutionHeight)
            .coerceAtLeast(1)
        val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
        val safeFps = sanitizeFps(rawFps)
        val (frameNum, frameDen) = resolveFcpxmlFrameRational(rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0)
        val frameDurStr = "${frameNum}/${frameDen}s"
        val isDropFrame = project.settings.dropFrameTimecode

        val mediaById = project.mediaPool.associateBy { it.id }
        val referencedMediaIds = timeline.clips.mapNotNull { it.mediaPoolItemId }.distinct()

        val tcStartFrames = TimecodeUtils.parseTimecodeToFrames(timeline.startTimecode, safeFps, isDropFrame)
        val totalFrames = timeline.clips.maxOfOrNull { it.recordEndFrame }?.coerceAtLeast(1L)
            ?: timeline.durationFrames.coerceAtLeast(1L)

        val v1Clips = timeline.clips
            .filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 && it.enabled }
            .sortedBy { it.recordStartFrame }
        val connectedVideoClips = timeline.clips
            .filter { it.trackType == TrackType.VIDEO && it.trackIndex > 1 && it.enabled }
            .sortedWith(compareBy({ it.trackIndex }, { it.recordStartFrame }))
        val audioClips = timeline.clips
            .filter { it.trackType == TrackType.AUDIO && it.enabled }
            .sortedWith(compareBy({ it.trackIndex }, { it.recordStartFrame }))
        val explicitSubTracks = timeline.tracks.filter { it.type == TrackType.SUBTITLE }
        val activeSubtitleTrack = if (explicitSubTracks.isNotEmpty()) {
            explicitSubTracks.firstOrNull { it.isEnabled }
        } else {
            null
        }
        val subtitleClips = if (explicitSubTracks.isEmpty() || activeSubtitleTrack != null) {
            timeline.clips
                .filter {
                    it.trackType == TrackType.SUBTITLE &&
                        (activeSubtitleTrack == null || it.trackIndex == activeSubtitleTrack.index) &&
                        it.enabled
                }
                .sortedBy { it.recordStartFrame }
        } else {
            emptyList()
        }

        fun buildAssetClipChildrenXml(clip: TimelineClip, indent: String): String = buildString {
            if (abs(clip.properties.audioVolumeDb) > 0.01f) {
                appendLine("""$indent<adjust-volume amount="${"%.2f".format(Locale.US, clip.properties.audioVolumeDb)}dB"/>""")
            }
            if (abs(clip.properties.speedPercent - 100f) > 0.05f || clip.properties.reverseSpeed) {
                val signedSpeed = if (clip.properties.reverseSpeed) -abs(clip.properties.speedPercent) else abs(clip.properties.speedPercent)
                val speedRatio = signedSpeed.toDouble() / 100.0
                val srcSpan = (clip.durationFrames.toDouble() * abs(speedRatio)).roundToLong().coerceAtLeast(1L)
                val endValFrames = if (clip.properties.reverseSpeed) 0L else srcSpan
                val startValFrames = if (clip.properties.reverseSpeed) srcSpan else 0L
                val durRat = framesToExactRationalSec(clip.durationFrames, frameNum, frameDen)
                appendLine("""$indent<conform-rate scaleEnabled="1" srcFrameRate="${safeFps.roundToInt().coerceAtLeast(1)}"/>""")
                appendLine("""$indent<timeMap>""")
                appendLine("""$indent  <timept time="0s" value="${framesToExactRationalSec(startValFrames, frameNum, frameDen)}" interp="linear"/>""")
                appendLine("""$indent  <timept time="$durRat" value="${framesToExactRationalSec(endValFrames, frameNum, frameDen)}" interp="linear" speed="${"%.2f".format(Locale.US, signedSpeed)}"/>""")
                appendLine("""$indent</timeMap>""")
            }
            for (cm in clip.markers.sortedBy { it.frameId }) {
                val mStart = framesToExactRationalSec(clip.sourceStartFrame + cm.frameId.coerceAtLeast(0L), frameNum, frameDen)
                val mDur = framesToExactRationalSec(cm.durationFrames.coerceAtLeast(1L), frameNum, frameDen)
                appendLine(
                    """$indent<marker start="$mStart" duration="$mDur" value="${escapeXml(cm.name.ifBlank { cm.color })}" note="${escapeXml(cm.note)}" color="${escapeXml(cm.color)}"/>"""
                )
            }
        }

        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<!DOCTYPE fcpxml>""")
            appendLine("""<fcpxml version="1.10">""")
            appendLine("""  <resources>""")
            appendLine("""    <format id="r1" name="FFVideoFormat${height}p${safeFps.roundToInt().coerceAtLeast(1)}" frameDuration="$frameDurStr" width="$width" height="$height"/>""")
            for ((idx, mediaId) in referencedMediaIds.withIndex()) {
                val item = mediaById[mediaId]
                val assetRefId = "r${idx + 2}"
                val name = escapeXml(item?.name ?: mediaId)
                val uri = escapeXml((item?.filePathOrUri?.ifBlank { "file:///media/$name" }) ?: "file:///media/$name")
                val durFrames = item?.durationFrames?.coerceAtLeast(1L) ?: 240L
                val hasVid = if (item == null || item.type != MediaItemType.AUDIO) "1" else "0"
                val hasAud = if (item != null && item.audioChannels > 0) "1" else "0"
                appendLine(
                    """    <asset id="$assetRefId" name="$name" start="0s" duration="${framesToExactRationalSec(durFrames, frameNum, frameDen)}" hasVideo="$hasVid" hasAudio="$hasAud" format="r1">"""
                )
                appendLine("""      <media-rep kind="original-media" src="$uri"/>""")
                appendLine("""    </asset>""")
            }
            appendLine("""  </resources>""")
            appendLine("""  <library>""")
            appendLine("""    <event name="${escapeXml(project.name)}">""")
            appendLine("""      <project name="${escapeXml(timeline.name)}">""")
            appendLine(
                """        <sequence format="r1" tcStart="${framesToExactRationalSec(tcStartFrames, frameNum, frameDen)}" tcFormat="${if (isDropFrame) "DF" else "NDF"}" duration="${framesToExactRationalSec(totalFrames, frameNum, frameDen)}">"""
            )
            appendLine("""          <spine>""")

            val refIdMap = referencedMediaIds.withIndex().associate { (i, id) -> id to "r${i + 2}" }
            var cursor = 0L
            for ((vIdx, clip) in v1Clips.withIndex()) {
                if (clip.recordStartFrame > cursor) {
                    val gapDur = clip.recordStartFrame - cursor
                    appendLine(
                        """            <gap name="Gap" offset="${framesToExactRationalSec(tcStartFrames + cursor, frameNum, frameDen)}" start="0s" duration="${framesToExactRationalSec(gapDur, frameNum, frameDen)}"/>"""
                    )
                }
                val startTrans = clip.startTransition ?: if (vIdx > 0 && abs(v1Clips[vIdx - 1].recordEndFrame - clip.recordStartFrame) <= 1L) {
                    v1Clips[vIdx - 1].endTransition
                } else null
                if (startTrans != null && startTrans.durationFrames > 0L) {
                    val trDur = startTrans.durationFrames.coerceAtLeast(2L)
                    val trOffFrames = (clip.recordStartFrame - trDur / 2L).coerceAtLeast(0L)
                    appendLine(
                        """            <transition name="${escapeXml(startTrans.type)}" offset="${framesToExactRationalSec(tcStartFrames + trOffFrames, frameNum, frameDen)}" duration="${framesToExactRationalSec(trDur, frameNum, frameDen)}"/>"""
                    )
                }
                val assetRef = clip.mediaPoolItemId?.let { refIdMap[it] }
                val offsetStr = framesToExactRationalSec(tcStartFrames + clip.recordStartFrame, frameNum, frameDen)
                val startStr = framesToExactRationalSec(clip.sourceStartFrame, frameNum, frameDen)
                val durStr = framesToExactRationalSec(clip.durationFrames, frameNum, frameDen)
                if (assetRef != null) {
                    val childXml = buildAssetClipChildrenXml(clip, "              ")
                    if (childXml.isEmpty()) {
                        appendLine(
                            """            <asset-clip name="${escapeXml(clip.name)}" ref="$assetRef" offset="$offsetStr" start="$startStr" duration="$durStr"/>"""
                        )
                    } else {
                        appendLine(
                            """            <asset-clip name="${escapeXml(clip.name)}" ref="$assetRef" offset="$offsetStr" start="$startStr" duration="$durStr">"""
                        )
                        append(childXml)
                        appendLine("""            </asset-clip>""")
                    }
                } else {
                    val titleTxt = clip.properties.textContent.trim()
                    if (titleTxt.isEmpty()) {
                        appendLine(
                            """            <title name="${escapeXml(clip.name)}" offset="$offsetStr" start="$startStr" duration="$durStr"/>"""
                        )
                    } else {
                        appendLine(
                            """            <title name="${escapeXml(clip.name)}" offset="$offsetStr" start="$startStr" duration="$durStr">"""
                        )
                        appendLine("""              <text><text-style ref="ts_ttl">${escapeXml(titleTxt)}</text-style></text>""")
                        appendLine("""            </title>""")
                    }
                }
                cursor = maxOf(cursor, clip.recordEndFrame)
            }

            if (v1Clips.isEmpty()) {
                appendLine(
                    """            <gap name="Gap" offset="${framesToExactRationalSec(tcStartFrames, frameNum, frameDen)}" start="0s" duration="${framesToExactRationalSec(totalFrames, frameNum, frameDen)}"/>"""
                )
            }

            for (vConn in connectedVideoClips) {
                val lane = vConn.trackIndex - 1
                val assetRef = vConn.mediaPoolItemId?.let { refIdMap[it] }
                val offsetStr = framesToExactRationalSec(tcStartFrames + vConn.recordStartFrame, frameNum, frameDen)
                val startStr = framesToExactRationalSec(vConn.sourceStartFrame, frameNum, frameDen)
                val durStr = framesToExactRationalSec(vConn.durationFrames, frameNum, frameDen)
                if (assetRef != null) {
                    val childXml = buildAssetClipChildrenXml(vConn, "              ")
                    if (childXml.isEmpty()) {
                        appendLine(
                            """            <asset-clip name="${escapeXml(vConn.name)}" lane="$lane" ref="$assetRef" offset="$offsetStr" start="$startStr" duration="$durStr"/>"""
                        )
                    } else {
                        appendLine(
                            """            <asset-clip name="${escapeXml(vConn.name)}" lane="$lane" ref="$assetRef" offset="$offsetStr" start="$startStr" duration="$durStr">"""
                        )
                        append(childXml)
                        appendLine("""            </asset-clip>""")
                    }
                } else {
                    val titleTxt = vConn.properties.textContent.trim()
                    if (titleTxt.isEmpty()) {
                        appendLine(
                            """            <title name="${escapeXml(vConn.name)}" lane="$lane" offset="$offsetStr" start="$startStr" duration="$durStr"/>"""
                        )
                    } else {
                        appendLine(
                            """            <title name="${escapeXml(vConn.name)}" lane="$lane" offset="$offsetStr" start="$startStr" duration="$durStr">"""
                        )
                        appendLine("""              <text><text-style ref="ts_ttl">${escapeXml(titleTxt)}</text-style></text>""")
                        appendLine("""            </title>""")
                    }
                }
            }

            for (aClip in audioClips) {
                val lane = -aClip.trackIndex
                val assetRef = aClip.mediaPoolItemId?.let { refIdMap[it] } ?: continue
                val offsetStr = framesToExactRationalSec(tcStartFrames + aClip.recordStartFrame, frameNum, frameDen)
                val startStr = framesToExactRationalSec(aClip.sourceStartFrame, frameNum, frameDen)
                val durStr = framesToExactRationalSec(aClip.durationFrames, frameNum, frameDen)
                val childXml = buildAssetClipChildrenXml(aClip, "              ")
                if (childXml.isEmpty()) {
                    appendLine(
                        """            <asset-clip name="${escapeXml(aClip.name)}" lane="$lane" ref="$assetRef" audioRole="dialogue" offset="$offsetStr" start="$startStr" duration="$durStr"/>"""
                    )
                } else {
                    appendLine(
                        """            <asset-clip name="${escapeXml(aClip.name)}" lane="$lane" ref="$assetRef" audioRole="dialogue" offset="$offsetStr" start="$startStr" duration="$durStr">"""
                    )
                    append(childXml)
                    appendLine("""            </asset-clip>""")
                }
            }

            for ((sIdx, sub) in subtitleClips.withIndex()) {
                val offsetStr = framesToExactRationalSec(tcStartFrames + sub.recordStartFrame, frameNum, frameDen)
                val durStr = framesToExactRationalSec(sub.durationFrames, frameNum, frameDen)
                val subText = sub.properties.textContent.ifBlank { sub.name }
                val styleId = "ts_sub_${sIdx + 1}"
                appendLine(
                    """            <caption name="${escapeXml(sub.name)}" lane="${sub.properties.subtitleRegion.coerceAtLeast(1)}" offset="$offsetStr" duration="$durStr" role="iTT?captionFormat=ITT.en">"""
                )
                appendLine("""              <text><text-style ref="$styleId">${escapeXml(subText)}</text-style></text>""")
                appendLine("""              <text-style-def id="$styleId"><text-style font="Helvetica" fontSize="36" fontColor="1 1 1 1"/></text-style-def>""")
                appendLine("""            </caption>""")
            }

            for (tm in timeline.markers.sortedBy { it.frameId }) {
                val mStart = framesToExactRationalSec(tcStartFrames + tm.frameId.coerceAtLeast(0L), frameNum, frameDen)
                val mDur = framesToExactRationalSec(tm.durationFrames.coerceAtLeast(1L), frameNum, frameDen)
                appendLine(
                    """            <marker start="$mStart" duration="$mDur" value="${escapeXml(tm.name.ifBlank { tm.color })}" note="${escapeXml(tm.note)}" color="${escapeXml(tm.color)}"/>"""
                )
            }

            appendLine("""          </spine>""")
            appendLine("""        </sequence>""")
            appendLine("""      </project>""")
            appendLine("""    </event>""")
            appendLine("""  </library>""")
            append("""</fcpxml>""")
        }
    }

    /**
     * Exports the active video track of [timeline] as a CMX 3600 EDL with reel names, source/record timecodes,
     * `* FROM CLIP NAME`, and `|C:ResolveColor* |M:... |D:...` marker comments.
     *
     * 日本語: アクティブ映像トラックをリール名・ソース／レコード TC・`|C:ResolveColor*` マーカー付きの CMX 3600 EDL へ出力します。
     */
    fun exportTimelineCmx3600Edl(project: ResolveProject, timeline: TimelineModel): String {
        val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
        val safeFps = sanitizeFps(rawFps)
        val isDropFrame = project.settings.dropFrameTimecode
        val mediaById = project.mediaPool.associateBy { it.id }

        // CMX 3600 exports active video track (V1 default, or lowest enabled video track with clips)
        val enabledVideoTracks = timeline.tracks
            .filter { it.type == TrackType.VIDEO && it.isEnabled }
            .sortedBy { it.index }
        val activeVIndex = enabledVideoTracks
            .firstOrNull { trk -> timeline.clips.any { it.trackType == TrackType.VIDEO && it.trackIndex == trk.index && it.enabled } }
            ?.index ?: 1

        val videoEvents = timeline.clips
            .filter { it.trackType == TrackType.VIDEO && it.trackIndex == activeVIndex && it.enabled }
            .sortedBy { it.recordStartFrame }

        return buildString {
            appendLine("TITLE: ${timeline.name}")
            appendLine("FCM: ${if (isDropFrame) "DROP FRAME" else "NON-DROP FRAME"}")
            appendLine()

            var eventNumber = 1
            for (clip in videoEvents) {
                val media = clip.mediaPoolItemId?.let { mediaById[it] }
                val reelRaw = media?.reelName?.ifBlank { "AX" } ?: "AX"
                val reel = reelRaw.take(8).padEnd(8, ' ')
                val srcBaseTc = media?.startTc ?: "01:00:00:00"
                val speedScale = (abs(clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f).toDouble() / 100.0)
                    .coerceAtLeast(0.01)
                val srcSpanFrames = max(1L, (clip.durationFrames.toDouble() * speedScale).roundToLong())

                val srcInTc = TimecodeUtils.framesToTimecode(clip.sourceStartFrame, safeFps, srcBaseTc, isDropFrame)
                val srcOutTc = TimecodeUtils.framesToTimecode(clip.sourceStartFrame + srcSpanFrames, safeFps, srcBaseTc, isDropFrame)
                val recInTc = TimecodeUtils.framesToTimecode(clip.recordStartFrame, safeFps, timeline.startTimecode, isDropFrame)
                val recOutTc = TimecodeUtils.framesToTimecode(clip.recordEndFrame, safeFps, timeline.startTimecode, isDropFrame)

                val transitionCode = if (clip.startTransition != null) {
                    "D    %03d".format(Locale.US, clip.startTransition.durationFrames.coerceIn(1L, 999L))
                } else {
                    "C       "
                }

                val eventNumStr = "%03d".format(Locale.US, eventNumber)
                appendLine("$eventNumStr  $reel V     $transitionCode $srcInTc $srcOutTc $recInTc $recOutTc")
                appendLine("* FROM CLIP NAME: ${clip.name}")
                if (abs(clip.properties.speedPercent - 100.0f) > 0.05f || clip.properties.reverseSpeed) {
                    val dir = if (clip.properties.reverseSpeed) -1.0 else 1.0
                    val m2Fps = (safeFps * (abs(clip.properties.speedPercent) / 100.0) * dir)
                    appendLine("M2   $reel %05.1f                $srcInTc".format(Locale.US, m2Fps))
                }
                appendLine()
                eventNumber++
            }

            // Include Timeline Markers as CMX 3600 locator comments
            for (marker in timeline.markers.sortedBy { it.frameId }) {
                val locTc = TimecodeUtils.framesToTimecode(marker.frameId, safeFps, timeline.startTimecode, isDropFrame)
                val colorTag = marker.color.uppercase(Locale.US).take(8).padEnd(8, ' ')
                appendLine("* LOC: $locTc $colorTag ${marker.name}")
                if (marker.note.isNotBlank()) {
                    appendLine("* COMMENT: ${marker.note}")
                }
            }
        }.trimEnd()
    }

    /**
     * Exports enabled subtitle cues within `[startFrame, endFrameExclusive)` as SubRip (`.srt`) text.
     *
     * 日本語: 指定フレーム範囲内の有効な字幕トラックキューを SubRip (`.srt`) 形式で書き出します。
     */
    @JvmOverloads
    fun exportTimelineSubtitlesSrt(
        timeline: TimelineModel,
        fps: Double,
        startFrame: Long = 0L,
        endFrameExclusive: Long = Long.MAX_VALUE
    ): String {
        val safeFps = sanitizeFps(fps)
        val safeStart = startFrame.coerceAtLeast(0L)
        val safeEnd = max(safeStart + 1L, endFrameExclusive)
        // Export from the single enabled Subtitle track!
        val explicitSubTracks = timeline.tracks.filter { it.type == TrackType.SUBTITLE }
        val activeStTrack = if (explicitSubTracks.isNotEmpty()) {
            explicitSubTracks.firstOrNull { it.isEnabled } ?: return ""
        } else {
            null
        }

        val cues = timeline.clips
            .filter {
                it.trackType == TrackType.SUBTITLE &&
                    (activeStTrack == null || it.trackIndex == activeStTrack.index) &&
                    it.enabled &&
                    it.recordEndFrame > safeStart &&
                    it.recordStartFrame < safeEnd &&
                    it.properties.textContent.ifBlank { it.name }.trim().isNotEmpty()
            }
            .sortedWith(compareBy<TimelineClip> { it.recordStartFrame }.thenBy { it.properties.subtitleRegion })

        if (cues.isEmpty()) return ""

        return buildString {
            cues.forEachIndexed { idx, cue ->
                if (idx > 0) appendLine()
                appendLine(idx + 1)
                val rebasedStart = (cue.recordStartFrame.coerceAtLeast(safeStart) - safeStart).coerceAtLeast(0L)
                val rebasedEnd = (cue.recordEndFrame.coerceAtMost(safeEnd) - safeStart).coerceAtLeast(rebasedStart + 1L)
                val startStr = framesToSrtTimestamp(rebasedStart, safeFps)
                val endStr = framesToSrtTimestamp(rebasedEnd, safeFps)
                appendLine("$startStr --> $endStr")
                appendLine(cue.properties.textContent.ifBlank { cue.name }.trim())
            }
        }.trimEnd()
    }

    /**
     * Exports timeline subtitles in W3C `WEBVTT` format (`HH:MM:SS.mmm --> HH:MM:SS.mmm`).
     */
    /**
     * Exports enabled subtitle cues within `[startFrame, endFrameExclusive)` as WebVTT (`.vtt`) with alignment tags.
     *
     * 日本語: 指定フレーム範囲内の有効な字幕トラックキューを整列属性付きの WebVTT (`.vtt`) 形式で書き出します。
     */
    @JvmOverloads
    fun exportTimelineSubtitlesWebVtt(
        timeline: TimelineModel,
        fps: Double,
        startFrame: Long = 0L,
        endFrameExclusive: Long = Long.MAX_VALUE
    ): String {
        val safeFps = sanitizeFps(fps)
        val safeStart = startFrame.coerceAtLeast(0L)
        val safeEnd = max(safeStart + 1L, endFrameExclusive)
        val explicitSubTracks = timeline.tracks.filter { it.type == TrackType.SUBTITLE }
        val activeStTrack = if (explicitSubTracks.isNotEmpty()) {
            explicitSubTracks.firstOrNull { it.isEnabled } ?: return "WEBVTT"
        } else {
            null
        }

        val cues = timeline.clips
            .filter {
                it.trackType == TrackType.SUBTITLE &&
                    (activeStTrack == null || it.trackIndex == activeStTrack.index) &&
                    it.enabled &&
                    it.recordEndFrame > safeStart &&
                    it.recordStartFrame < safeEnd &&
                    (it.properties.textContent.isNotBlank() || it.name.isNotBlank())
            }
            .sortedWith(compareBy<TimelineClip> { it.recordStartFrame }.thenBy { it.properties.subtitleRegion })

        if (cues.isEmpty()) return "WEBVTT"

        return buildString {
            appendLine("WEBVTT")
            cues.forEachIndexed { idx, cue ->
                appendLine()
                appendLine(idx + 1)
                val rebasedStart = (cue.recordStartFrame.coerceAtLeast(safeStart) - safeStart).coerceAtLeast(0L)
                val rebasedEnd = (cue.recordEndFrame.coerceAtMost(safeEnd) - safeStart).coerceAtLeast(rebasedStart + 1L)
                val startStr = framesToWebVttTimestamp(rebasedStart, safeFps)
                val endStr = framesToWebVttTimestamp(rebasedEnd, safeFps)
                val alignSuffix = when (cue.properties.subtitleRegion) {
                    2 -> " line:10%"
                    3 -> " line:50%"
                    else -> ""
                }
                appendLine("$startStr --> $endStr$alignSuffix")
                appendLine(cue.properties.textContent.ifBlank { cue.name }.trim())
            }
        }.trimEnd()
    }

    internal fun framesToRationalSec(frames: Long, fpsTimes100: Int): String =
        "${frames * 100L}/${fpsTimes100.coerceAtLeast(1)}s"

    internal fun framesToSrtTimestamp(frame: Long, fps: Double): String {
        val safeFps = sanitizeFps(fps)
        val totalMs = ((frame.coerceAtLeast(0L) * 1000.0) / safeFps).roundToLong()
        val ms = totalMs % 1000L
        val totalSec = totalMs / 1000L
        val ss = totalSec % 60L
        val mm = (totalSec / 60L) % 60L
        val hh = totalSec / 3600L
        return "%02d:%02d:%02d,%03d".format(Locale.US, hh, mm, ss, ms)
    }

    internal fun framesToWebVttTimestamp(frame: Long, fps: Double): String {
        val safeFps = sanitizeFps(fps)
        val totalMs = ((frame.coerceAtLeast(0L) * 1000.0) / safeFps).roundToLong()
        val ms = totalMs % 1000L
        val totalSec = totalMs / 1000L
        val ss = totalSec % 60L
        val mm = (totalSec / 60L) % 60L
        val hh = totalSec / 3600L
        return "%02d:%02d:%02d.%03d".format(Locale.US, hh, mm, ss, ms)
    }

    internal fun sanitizeClipStem(raw: String): String {
        val clean = buildString(raw.length) {
            for (ch in raw) {
                when {
                    ch.isLetterOrDigit() || ch == '_' || ch == '-' -> append(ch)
                    ch.isWhitespace() || ch == '.' -> append('_')
                }
            }
        }.trim('_')
        return clean.take(64).ifBlank { "Clip" }
    }

    internal fun escapeXml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    // =========================================================================
    // PUBLIC DELIVER FORWARDERS (DELEGATED TO FEATURE FILES)
    // 日本語: 分割先モジュールへ委譲する1行パブリック互換メソッド群
    // =========================================================================

    fun filterChapterMarkers(
        timeline: TimelineModel,
        startFrame: Long,
        endFrameExclusive: Long,
        markerColorFilter: String
    ): List<MarkerModel> = filterChapterMarkersImpl(timeline, startFrame, endFrameExclusive, markerColorFilter)

    fun formatYouTubeChaptersText(
        timeline: TimelineModel,
        startFrame: Long,
        endFrameExclusive: Long,
        fps: Double,
        markerColorFilter: String
    ): String = formatYouTubeChaptersTextImpl(timeline, startFrame, endFrameExclusive, fps, markerColorFilter)

    fun injectMp4ChplAtomIfNeeded(
        mp4File: File,
        chapters: List<Pair<Long, String>>
    ) = injectMp4ChplAtomIfNeededImpl(mp4File, chapters)

    fun injectMp4EmbeddedCaptionsTrackIfNeeded(
        mp4File: File,
        timeline: TimelineModel,
        startFrame: Long,
        endFrameExclusive: Long,
        fps: Double
    ) = injectMp4EmbeddedCaptionsTrackIfNeededImpl(mp4File, timeline, startFrame, endFrameExclusive, fps)

    fun computePhotoExportDimensions(
        nativeWidth: Int,
        nativeHeight: Int,
        settings: PhotoDeliverSettings
    ): Pair<Int, Int> = computePhotoExportDimensionsImpl(nativeWidth, nativeHeight, settings)

    @JvmOverloads
    fun exportPhotoBitmapToFile(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        settings: PhotoDeliverSettings,
        outputFile: File,
        context: Context? = ResolveApplication.instance,
        safDirectoryUri: String? = null
    ): Boolean = exportPhotoBitmapToFileImpl(argbPixels, width, height, settings, outputFile, context, safDirectoryUri)

    suspend fun renderTimelineToMp4(
        project: ResolveProject,
        timeline: TimelineModel,
        outputFile: File,
        settings: DeliverRenderSettings = project.deliverSettings,
        frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray = DEFAULT_FRAME_PROVIDER,
        onProgress: (progressPercent: Int, fps: Float) -> Unit = { _, _ -> },
        context: Context? = ResolveApplication.instance,
        safDirectoryUri: String? = null,
        customLuts: Map<String, CubeLut3D> = BuiltInLuts.catalog
    ): Result<File> = renderTimelineToMp4Impl(
        project, timeline, outputFile, settings, frameProvider, onProgress, context, safDirectoryUri, customLuts
    )

    suspend fun renderTimelineJob(
        project: ResolveProject,
        timeline: TimelineModel,
        job: RenderQueueJob,
        frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray,
        onProgress: (progressPercent: Int, fps: Float) -> Unit
    ): Result<File> = renderTimelineJobImpl(
        project, timeline, job, frameProvider, onProgress, ResolveApplication.instance, null, BuiltInLuts.catalog
    )

    suspend fun renderQueueJobSuspend(
        project: ResolveProject,
        timeline: TimelineModel,
        job: RenderQueueJob,
        frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray = DEFAULT_FRAME_PROVIDER,
        onProgress: (progressPercent: Int, fps: Float) -> Unit = { _, _ -> },
        context: Context? = ResolveApplication.instance,
        safDirectoryUri: String? = null,
        customLuts: Map<String, CubeLut3D> = BuiltInLuts.catalog
    ): Result<File> = renderQueueJobSuspendImpl(
        project, timeline, job, frameProvider, onProgress, context, safDirectoryUri, customLuts
    )

    suspend fun renderTimelineJob(
        project: ResolveProject,
        timeline: TimelineModel,
        job: RenderQueueJob,
        frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray = DEFAULT_FRAME_PROVIDER,
        onProgress: (progressPercent: Int, fps: Float) -> Unit = { _, _ -> },
        context: Context? = ResolveApplication.instance,
        safDirectoryUri: String? = null,
        customLuts: Map<String, CubeLut3D> = BuiltInLuts.catalog
    ): Result<File> = renderTimelineJobImpl(
        project, timeline, job, frameProvider, onProgress, context, safDirectoryUri, customLuts
    )

    suspend fun writeValidMp4ContainerFallback(
        startFrame: Long,
        endFrameExclusive: Long,
        width: Int,
        height: Int,
        fps: Double,
        outputFile: File,
        frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray,
        onProgress: (progressPercent: Int, fps: Float) -> Unit = { _, _ -> },
        chapters: List<Pair<Long, String>> = emptyList(),
        timelineFps: Double = fps
    ) = writeValidMp4ContainerFallbackImpl(
        startFrame, endFrameExclusive, width, height, fps, outputFile, frameProvider, onProgress, chapters, timelineFps
    )

    fun writeSmpte268mDpx10Bit(
        argb: IntArray,
        width: Int,
        height: Int,
        fps: Double = 24.0,
        timecode: String = "01:00:00:00",
        outFile: File
    ) = writeSmpte268mDpx10BitImpl(argb, width, height, fps, timecode, outFile)

    fun writeOpenExrHalfFloat(
        argb: IntArray,
        width: Int,
        height: Int,
        includeAlpha: Boolean = false,
        outFile: File
    ) = writeOpenExrHalfFloatImpl(argb, width, height, includeAlpha, outFile)

    fun writeBaselineTiffToFile(
        argb: IntArray,
        width: Int,
        height: Int,
        outFile: File,
        includeAlpha: Boolean = false,
        bitsPerChannel: Int = 8,
        dpi: Int = 72,
        premultipliedAlpha: Boolean = false
    ) = writeBaselineTiffToFileImpl(argb, width, height, outFile, includeAlpha, bitsPerChannel, dpi, premultipliedAlpha)
}
