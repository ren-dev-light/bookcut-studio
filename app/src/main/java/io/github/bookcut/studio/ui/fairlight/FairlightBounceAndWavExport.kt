/**
 * BookCut Studio — 48 kHz WAV Rendering, Clip/Mix Bounce & Bus Creation Pipeline (`ui.fairlight`).
 *
 * Implements offline 48 kHz PCM/IEEE-Float WAV rendering across timeline ranges, in-place clip bounce,
 * full bus/submix bounce-to-track with double-mix (`+6 dB`) protection, stem/track batch audio file
 * export, and Submix/Aux bus insertion before the Main bus.
 *
 * 日本語:
 * BookCut Studio の 48 kHz WAV レンダリング・クリップ／ミックスバウンス・バス生成パイプライン（`ui.fairlight`）。
 * タイムライン範囲のオフライン WAV 書き出し（16/24-bit PCM および 32-bit Float）、クリップのインプレースバウンス、
 * 二重ミックス（`+6 dB`）防止機能付きのトラックへのミックスバウンス、オーディオファイル一括書き出し、
 * および Submix／Aux バスの追加処理を提供します。
 */
package io.github.bookcut.studio.ui.fairlight

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.*
import kotlinx.coroutines.launch

/**
 * Resolves and creates the writable `FairlightBounces` directory for rendered WAV clips and mix bounces.
 * 日本語: バウンス済み WAV ファイルを保存する `FairlightBounces` ディレクトリを解決・作成します。
 */
internal fun resolveFairlightBouncesDirectory(context: Context): File {
    val base = runCatching { context.getExternalFilesDir(null) }.getOrNull()
        ?: runCatching { context.filesDir }.getOrNull()
        ?: File(System.getProperty("java.io.tmpdir", "/tmp"))
    return File(base, "Bounces").apply { runCatching { mkdirs() } }
}

internal fun writeLittleEndianInt(buf: ByteArray, offset: Int, value: Int) {
    buf[offset] = (value and 0xFF).toByte()
    buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
    buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
}

internal fun writeLittleEndianShort(buf: ByteArray, offset: Int, value: Int) {
    buf[offset] = (value and 0xFF).toByte()
    buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
}

/**
 * Ensures real PCM audio buffers are decoded and cached for all media clips referenced by [timeline].
 * 日本語: タイムライン内で参照される全メディアの実 PCM 音声デコードキャッシュを事前準備します。
 */
internal fun ensureResolvedAudioDecodedForTimeline(
    context: Context,
    project: ResolveProject,
    timeline: TimelineModel,
    clips: List<TimelineClip>,
    visitedTimelines: MutableSet<String> = HashSet()
) {
    if (!visitedTimelines.add(timeline.id)) return
    for (clip in clips) {
        if (!clip.enabled || clip.trackType != TrackType.AUDIO) continue
        val resolved = TimelineAudioMixer.resolveClipAudioSource(project, timeline, clip)
        if (resolved.mediaItem != null) {
            runCatching { RealAudioDecoder.ensureDecodedBlocking(context, resolved.mediaItem) }
        }
        val nestedTl = resolved.nestedTimeline
        if (nestedTl != null) {
            ensureResolvedAudioDecodedForTimeline(
                context = context,
                project = project,
                timeline = nestedTl,
                clips = nestedTl.clips,
                visitedTimelines = visitedTimelines
            )
        }
    }
}

/**
 * Offline-renders `[startFrame, endFrame)` through `TimelineAudioMixer` into a 48 kHz PCM or 32-bit Float WAV file.
 * 日本語: 指定フレーム範囲のタイムライン音声をミキシングし、48 kHz（16/24-bit PCM または 32-bit Float）WAV ファイルへ書き出します。
 */
internal fun renderTimelineAudioRangeToWav48k(
    context: Context,
    outFile: File,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    startFrame: Long,
    endFrame: Long,
    fps: Double,
    skipMasterBus: Boolean = false,
    bitDepth: Int = 24,
    onlyTrackIndex: Int? = null
): File {
    val safeFps = (fps.takeIf { it.isFinite() && fps > 0.0 } ?: 24.0).coerceIn(1.0, 240.0)
    val sampleRate = TimelineAudioMixer.SAMPLE_RATE_48K
    val safeStartFrame = startFrame.coerceAtLeast(0L)
    val safeEndFrame = endFrame.coerceAtLeast(safeStartFrame + 1L)
    val startSample48k = ((safeStartFrame.toDouble() / safeFps) * sampleRate.toDouble())
        .roundToLong()
        .coerceAtLeast(0L)

    val numChannels = 2
    val safeBitDepth = when (bitDepth) {
        16 -> 16
        32 -> 32
        else -> 24
    }
    val wavFormatTag = if (safeBitDepth == 32) 3 else 1 // 3 = IEEE Float, 1 = Linear PCM
    val blockAlign = numChannels * (safeBitDepth / 8)
    val maxWavFrames = ((Int.MAX_VALUE - 64).toLong() / blockAlign.toLong()).coerceAtLeast(480L)
    val totalStereoSamples = (((safeEndFrame - safeStartFrame).toDouble() / safeFps) * sampleRate.toDouble())
        .roundToLong()
        .coerceIn(480L, maxWavFrames)

    val byteRate = sampleRate * blockAlign
    val dataBytes = (totalStereoSamples * blockAlign.toLong()).coerceAtMost((Int.MAX_VALUE - 44).toLong()).toInt()
    val riffChunkSize = 36 + dataBytes

    val header = ByteArray(44)
    header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
    writeLittleEndianInt(header, 4, riffChunkSize)
    header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
    header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
    writeLittleEndianInt(header, 16, 16)
    writeLittleEndianShort(header, 20, wavFormatTag)
    writeLittleEndianShort(header, 22, numChannels)
    writeLittleEndianInt(header, 24, sampleRate)
    writeLittleEndianInt(header, 28, byteRate)
    writeLittleEndianShort(header, 32, blockAlign)
    writeLittleEndianShort(header, 34, safeBitDepth)
    header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
    writeLittleEndianInt(header, 40, dataBytes)

    outFile.parentFile?.mkdirs()
    val bounceSession = FairlightDspEngine.DspRenderSession()
    BufferedOutputStream(FileOutputStream(outFile), 32_768).use { bos ->
        bos.write(header)
        val blockFrames = 4096
        val pcmChunk = ByteArray(blockFrames * blockAlign)
        var rendered = 0L
        while (rendered < totalStereoSamples) {
            val chunkFrames = min(blockFrames.toLong(), totalStereoSamples - rendered).toInt()
            val (stereoFloat, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = context,
                project = project,
                timeline = timeline,
                startSample48k = startSample48k + rendered,
                frameCount = chunkFrames,
                fps = safeFps,
                customStrips = strips,
                monitorDim = false,
                speedRatio = 1.0,
                automationOverrideEnabled = null,
                onlyTrackIndex = onlyTrackIndex,
                skipMasterBus = skipMasterBus,
                offlineRender = true,
                dspSession = bounceSession
            )
            var byteIdx = 0
            val sampleFloats = chunkFrames * 2
            when (safeBitDepth) {
                32 -> {
                    for (i in 0 until sampleFloats) {
                        val raw = if (i < stereoFloat.size && stereoFloat[i].isFinite()) {
                            stereoFloat[i].coerceIn(-64f, 64f)
                        } else 0f
                        val bits = raw.toRawBits()
                        pcmChunk[byteIdx] = (bits and 0xFF).toByte()
                        pcmChunk[byteIdx + 1] = ((bits ushr 8) and 0xFF).toByte()
                        pcmChunk[byteIdx + 2] = ((bits ushr 16) and 0xFF).toByte()
                        pcmChunk[byteIdx + 3] = ((bits ushr 24) and 0xFF).toByte()
                        byteIdx += 4
                    }
                }
                24 -> {
                    for (i in 0 until sampleFloats) {
                        val raw = if (i < stereoFloat.size && stereoFloat[i].isFinite()) stereoFloat[i] else 0f
                        val pcm24 = (raw.coerceIn(-1f, 1f) * 8_388_607f).roundToInt().coerceIn(-8_388_608, 8_388_607)
                        pcmChunk[byteIdx] = (pcm24 and 0xFF).toByte()
                        pcmChunk[byteIdx + 1] = ((pcm24 ushr 8) and 0xFF).toByte()
                        pcmChunk[byteIdx + 2] = ((pcm24 ushr 16) and 0xFF).toByte()
                        byteIdx += 3
                    }
                }
                else -> {
                    for (i in 0 until sampleFloats) {
                        val raw = if (i < stereoFloat.size && stereoFloat[i].isFinite()) stereoFloat[i] else 0f
                        val pcm16 = (raw.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                        pcmChunk[byteIdx] = (pcm16 and 0xFF).toByte()
                        pcmChunk[byteIdx + 1] = ((pcm16 ushr 8) and 0xFF).toByte()
                        byteIdx += 2
                    }
                }
            }
            bos.write(pcmChunk, 0, byteIdx)
            rendered += chunkFrames.toLong()
        }
        bos.flush()
    }
    return outFile
}

/**
 * Bounces a single timeline audio clip in-place to a rendered 48 kHz WAV file and relinks the clip.
 * 日本語: 単一オーディオクリップを 48 kHz WAV へインプレースバウンスし、タイムライン上のクリップを差し替えます。
 */
internal fun bounceFairlightAudioClipToFile(
    context: Context,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    track: TimelineTrack,
    clip: TimelineClip,
    fps: Double,
    includeTrackFx: Boolean = false,
    includeTrackFaderAndVca: Boolean = false,
    bitDepth: Int = 24
) {
    val appCtx = context.applicationContext ?: context
    controller.updateUi { it.copy(statusBannerMessage = "Bouncing clip '${clip.name}'...") }
    fairlightBounceScope.launch {
        runCatching {
            ensureResolvedAudioDecodedForTimeline(appCtx, project, timeline, listOf(clip))
            val safeClipStem = clip.name.replace(Regex("[^A-Za-z0-9_\\-]"), "_").trim('_').ifBlank { "AudioClip" }
            val stamp = (System.currentTimeMillis() % 1_000_000L)
            val outFile = File(resolveFairlightBouncesDirectory(appCtx), "${safeClipStem}_${stamp}.wav")
            val soloTrack = track.copy(isMuted = false, isSolo = false)
            // Do NOT bake Track Fader, Pan, Automation, Aux Sends, or VCA into a single-clip bounce unless requested!
            val cleanStrips = strips.map { s ->
                if (!s.isBus && s.targetTrackOrBusId == soloTrack.id) {
                    var neutralized = s.copy(
                        isMuted = false,
                        isSolo = false,
                        busDestination = "Bus 1",
                        auxSends = emptyList(),
                        faderDb = if (includeTrackFaderAndVca) s.faderDb else 0f,
                        panX = if (includeTrackFaderAndVca) s.panX else 0f,
                        panY = if (includeTrackFaderAndVca) s.panY else 0f,
                        panZ = if (includeTrackFaderAndVca) s.panZ else 0f,
                        spread = if (includeTrackFaderAndVca) s.spread else 0f,
                        divergence = if (includeTrackFaderAndVca) s.divergence else 0f,
                        lfeLevelDb = if (includeTrackFaderAndVca) s.lfeLevelDb else -100f,
                        vcaGroupId = if (includeTrackFaderAndVca) s.vcaGroupId else null,
                        automationCurves = if (includeTrackFaderAndVca) s.automationCurves else emptyMap()
                    )
                    if (!includeTrackFx) {
                        neutralized = neutralized.copy(
                            polarityInverted = false,
                            trimGainDb = 0f,
                            inserts = emptyList(),
                            eqEnabled = false,
                            dynamics = s.dynamics.copy(enabled = false),
                            voiceIsolationEnabled = false,
                            dialogueLevelerEnabled = false
                        )
                    }
                    neutralized
                } else s
            }
            val cleanProject = if (includeTrackFaderAndVca) project else project.copy(vcaGroups = emptyList())
            val soloTimeline = timeline.copy(
                id = "${timeline.id}_bounceclip_${clip.id}",
                tracks = listOf(soloTrack),
                clips = listOf(clip.copy(enabled = true))
            )
            renderTimelineAudioRangeToWav48k(
                context = appCtx,
                outFile = outFile,
                project = cleanProject,
                timeline = soloTimeline,
                strips = cleanStrips,
                startFrame = clip.recordStartFrame,
                endFrame = (clip.recordEndFrame).coerceAtLeast(clip.recordStartFrame + 1L),
                fps = fps,
                skipMasterBus = true,
                bitDepth = bitDepth
            )
            val fmtLabel = if (bitDepth == 32) "32-bit Float" else "$bitDepth-bit"
            controller.updateUi {
                it.copy(
                    lastExportedUriOrPath = outFile.absolutePath,
                    statusBannerMessage = "Bounced clip '${clip.name}' (48kHz $fmtLabel WAV): ${outFile.absolutePath}"
                )
            }
        }.onFailure { err ->
            controller.updateUi {
                it.copy(statusBannerMessage = "Failed to bounce clip '${clip.name}': ${err.message ?: "I/O error"}")
            }
        }
    }
}

/**
 * Bounces a selected bus mix across the active range onto a new or existing timeline audio track.
 * 日本語: 選択バスのミックス音声を指定範囲でレンダリングし、新規または既存のオーディオトラックへ配置します。
 */
internal fun bounceFairlightMixToTrack(
    context: Context,
    controller: ResolveController,
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    fps: Double,
    sourceBusOrLabel: String = "Bus 1",
    bitDepth: Int = 24,
    muteSourceTracks: Boolean = true,
    routeBouncedToNoOutput: Boolean = false,
    destinationTrackName: String = "Bounced Mix"
) {
    val appCtx = context.applicationContext ?: context
    val selectedBinSnap = SourceTapeHelper.writableTargetBinId(state.selectedBinId, project.bins)
    val safeBitDepth = when (bitDepth) {
        16 -> 16
        32 -> 32
        else -> 24
    }
    val safeDestName = destinationTrackName.trim().ifBlank { "Bounced Mix" }
    controller.updateUi { it.copy(statusBannerMessage = "Bouncing '$sourceBusOrLabel' to Track '$safeDestName'...") }
    fairlightBounceScope.launch {
        runCatching {
            ensureResolvedAudioDecodedForTimeline(appCtx, project, timeline, timeline.clips)
            val safeFps = (fps.takeIf { it.isFinite() && fps > 0.0 } ?: 24.0).coerceIn(1.0, 240.0)
            val hasMarkRange = timeline.markInFrame != null || timeline.markOutFrame != null
            val startF = if (hasMarkRange) (timeline.markInFrame ?: 0L).coerceAtLeast(0L) else 0L
            val defaultEnd = (timeline.clips.maxOfOrNull { it.recordEndFrame } ?: timeline.durationFrames).coerceAtLeast(24L)
            val endF = (if (hasMarkRange) (timeline.markOutFrame ?: defaultEnd) else defaultEnd).coerceAtLeast(startF + 1L)
            val bounceDurationFrames = (endF - startF).coerceAtLeast(1L)

            val selectedSubBus = resolveNonMainBusByToken(strips, sourceBusOrLabel)
            val isMainBusBounce = selectedSubBus == null

            val renderStrips = if (selectedSubBus != null) {
                strips.map { s ->
                    when {
                        s.id == selectedSubBus.id -> s.copy(isMuted = false, isSolo = true, busDestination = "Bus 1")
                        s.isBus && !s.busType.equals("Main", ignoreCase = true) -> s.copy(isSolo = false)
                        else -> s
                    }
                }
            } else {
                strips
            }

            val safeTlStem = timeline.name.replace(Regex("[^A-Za-z0-9_\\-]"), "_").trim('_').ifBlank { "Timeline" }
            val safeBusStem = sourceBusOrLabel.replace(Regex("[^A-Za-z0-9_\\-]"), "_").trim('_').ifBlank { "Bus1" }
            val stamp = (System.currentTimeMillis() % 1_000_000L)
            val outFile = File(resolveFairlightBouncesDirectory(appCtx), "Bounced_${safeBusStem}_${safeTlStem}_${stamp}.wav")

            val mixTimeline = timeline.copy(id = "${timeline.id}_bouncemix")
            renderTimelineAudioRangeToWav48k(
                context = appCtx,
                outFile = outFile,
                project = project,
                timeline = mixTimeline,
                strips = renderStrips,
                startFrame = startF,
                endFrame = endF,
                fps = safeFps,
                skipMasterBus = !isMainBusBounce,
                bitDepth = safeBitDepth
            )

            val newMediaId = "media_bouncemix_${UUID.randomUUID().toString().take(8)}"
            val newMediaItem = MediaPoolItem(
                id = newMediaId,
                binId = selectedBinSnap,
                name = outFile.name,
                filePathOrUri = outFile.absolutePath,
                type = MediaItemType.AUDIO,
                durationFrames = bounceDurationFrames,
                fps = safeFps,
                audioCodec = if (safeBitDepth == 32) "IEEE Float PCM" else "Linear PCM",
                audioChannels = 2,
                audioSampleRate = TimelineAudioMixer.SAMPLE_RATE_48K,
                bitDepth = safeBitDepth,
                audioTrackChannelFormat = "Stereo"
            )
            runCatching { RealAudioDecoder.ensureDecodedBlocking(appCtx, newMediaItem) }

            val newClipId = "tl_clip_bounced_${UUID.randomUUID().toString().take(6)}"
            controller.mutateProject(
                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                bannerMessage = "Bounced '$sourceBusOrLabel' to Track '$safeDestName' (${outFile.name})"
            ) { proj ->
                val activeId = proj.activeTimeline?.id
                var targetTrackId = "a_bounced"
                val shouldSoloBounced = !routeBouncedToNoOutput && !muteSourceTracks
                val updatedTimelines = proj.timelines.map { tl ->
                    if (tl.id != activeId) tl else {
                        val existingDest = tl.tracks.firstOrNull {
                            it.type == TrackType.AUDIO && it.name.equals(safeDestName, ignoreCase = true)
                        }
                        val (destIdx, baseTracks) = if (existingDest != null) {
                            targetTrackId = existingDest.id
                            existingDest.index to tl.tracks
                        } else {
                            val nextIdx = (tl.tracks.filter { it.type == TrackType.AUDIO }.maxOfOrNull { it.index } ?: 0) + 1
                            val usedIds = tl.tracks.map { it.id }.toSet()
                            targetTrackId = if ("a$nextIdx" !in usedIds) "a$nextIdx" else "a${nextIdx}_${UUID.randomUUID().toString().take(4)}"
                            val bouncedTrack = TimelineTrack(
                                id = targetTrackId,
                                type = TrackType.AUDIO,
                                index = nextIdx,
                                name = safeDestName,
                                audioFormat = "2.0",
                                isSolo = shouldSoloBounced
                            )
                            nextIdx to (tl.tracks + bouncedTrack)
                        }
                        // Prevent +6 dB double-summing when bouncing mix onto an active audio track!
                        val adjustedTracks = baseTracks.map { t ->
                            when {
                                t.type != TrackType.AUDIO -> t
                                t.id == targetTrackId -> t.copy(isMuted = false, isSolo = shouldSoloBounced)
                                muteSourceTracks && !routeBouncedToNoOutput -> {
                                    if (selectedSubBus == null) {
                                        t.copy(isMuted = true)
                                    } else {
                                        val ts = proj.fairlightStrips.firstOrNull { !it.isBus && it.targetTrackOrBusId == t.id }
                                        val feedsSub = ts != null && (
                                            ts.busDestination.equals(selectedSubBus.id, ignoreCase = true) ||
                                                ts.busDestination.equals(selectedSubBus.targetTrackOrBusId, ignoreCase = true) ||
                                                ts.busDestination.equals(selectedSubBus.label, ignoreCase = true)
                                            )
                                        if (feedsSub) t.copy(isMuted = true) else t
                                    }
                                }
                                else -> t
                            }
                        }
                        val bouncedClip = TimelineClip(
                            id = newClipId,
                            mediaPoolItemId = newMediaId,
                            name = safeDestName,
                            trackType = TrackType.AUDIO,
                            trackIndex = destIdx,
                            recordStartFrame = startF,
                            durationFrames = bounceDurationFrames,
                            sourceStartFrame = 0L,
                            sourceMaxFrames = bounceDurationFrames
                        )
                        val nonOverlappingClips = tl.clips.filterNot {
                            it.trackType == TrackType.AUDIO &&
                                it.trackIndex == destIdx &&
                                it.recordStartFrame < endF &&
                                it.recordEndFrame > startF
                        }
                        tl.copy(
                            tracks = adjustedTracks,
                            clips = nonOverlappingClips + bouncedClip
                        )
                    }
                }
                val activeAfter = updatedTimelines.firstOrNull { it.id == activeId }
                val mutedIds = activeAfter?.tracks?.filter { it.type == TrackType.AUDIO && it.isMuted }?.map { it.id }?.toSet().orEmpty()
                val baseStrips = ensureChannelStripsForTracks(
                    if (proj.fairlightStrips.isEmpty()) strips else proj.fairlightStrips,
                    activeAfter?.tracks ?: timeline.tracks
                ).map { s ->
                    when {
                        !s.isBus && s.targetTrackOrBusId == targetTrackId -> {
                            s.copy(
                                label = safeDestName,
                                busFormat = "2.0",
                                isMuted = false,
                                isSolo = shouldSoloBounced,
                                busDestination = if (routeBouncedToNoOutput) "No Output" else "Bus 1"
                            )
                        }
                        !s.isBus && s.targetTrackOrBusId in mutedIds -> s.copy(isMuted = true)
                        else -> s
                    }
                }
                proj.copy(
                    mediaPool = proj.mediaPool + newMediaItem,
                    timelines = updatedTimelines,
                    fairlightStrips = baseStrips
                )
            }
            val fmtLabel = if (safeBitDepth == 32) "32-bit Float" else "$safeBitDepth-bit"
            controller.updateUi {
                it.copy(
                    selectedTimelineClipIds = setOf(newClipId),
                    lastExportedUriOrPath = outFile.absolutePath,
                    statusBannerMessage = "Bounced '$sourceBusOrLabel' ($fmtLabel WAV) to '$safeDestName': ${outFile.absolutePath}"
                )
            }
        }.onFailure { err ->
            controller.updateUi {
                it.copy(statusBannerMessage = "Failed to Bounce Mix to Track: ${err.message ?: "I/O error"}")
            }
        }
    }
}

/**
 * Batch-exports timeline audio tracks or clips as discrete WAV stems to the target output folder.
 * 日本語: タイムライン上のオーディオトラックまたはクリップを個別の WAV ステムファイルとして一括書き出しします。
 */
internal fun exportFairlightAudioFilesFallback(
    context: Context,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    fps: Double,
    targetDirectory: String,
    bitDepth: Int,
    includeClipGain: Boolean,
    includeTrackFx: Boolean,
    exportStems: Boolean
) {
    val appCtx = context.applicationContext ?: context
    controller.updateUi { it.copy(statusBannerMessage = "Exporting Audio Files...") }
    fairlightBounceScope.launch {
        runCatching {
            ensureResolvedAudioDecodedForTimeline(appCtx, project, timeline, timeline.clips)
            val outDir = if (targetDirectory.isNotBlank()) {
                File(targetDirectory).apply { runCatching { mkdirs() } }
            } else {
                File(resolveFairlightBouncesDirectory(appCtx).parentFile ?: resolveFairlightBouncesDirectory(appCtx), "AudioExports")
                    .apply { runCatching { mkdirs() } }
            }
            var exportedCount = 0
            var lastPath = outDir.absolutePath
            val audioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }.sortedBy { it.index }
            val audioClips = timeline.clips.filter { it.trackType == TrackType.AUDIO && it.enabled }

            for (clip in audioClips) {
                val tr = audioTracks.firstOrNull { it.index == clip.trackIndex } ?: continue
                val exportClip = if (includeClipGain) {
                    clip
                } else {
                    clip.copy(
                        properties = clip.properties.copy(
                            audioVolumeDb = 0f,
                            fadeInFrames = 0L,
                            fadeOutFrames = 0L
                        ),
                        keyframes = clip.keyframes - "audioVolumeDb" - "volumeDb"
                    )
                }
                val soloTrack = tr.copy(isMuted = false, isSolo = false)
                val cleanStrips = strips.map { s ->
                    if (!s.isBus && s.targetTrackOrBusId == soloTrack.id) {
                        val base = s.copy(
                            isMuted = false,
                            isSolo = false,
                            busDestination = "Bus 1",
                            auxSends = emptyList(),
                            faderDb = 0f,
                            panX = 0f,
                            panY = 0f,
                            panZ = 0f,
                            vcaGroupId = null,
                            automationCurves = emptyMap()
                        )
                        if (includeTrackFx) base else base.copy(
                            polarityInverted = false,
                            trimGainDb = 0f,
                            inserts = emptyList(),
                            eqEnabled = false,
                            dynamics = s.dynamics.copy(enabled = false),
                            voiceIsolationEnabled = false,
                            dialogueLevelerEnabled = false
                        )
                    } else s
                }
                val safeStem = clip.name.replace(Regex("[^A-Za-z0-9_\\-]"), "_").trim('_').ifBlank { "Clip" }
                val outFile = File(outDir, "A${tr.index}_${safeStem}_${clip.recordStartFrame}.wav")
                renderTimelineAudioRangeToWav48k(
                    context = appCtx,
                    outFile = outFile,
                    project = project.copy(vcaGroups = emptyList()),
                    timeline = timeline.copy(
                        id = "${timeline.id}_expclip_${clip.id}",
                        tracks = listOf(soloTrack),
                        clips = listOf(exportClip)
                    ),
                    strips = cleanStrips,
                    startFrame = exportClip.recordStartFrame,
                    endFrame = exportClip.recordEndFrame.coerceAtLeast(exportClip.recordStartFrame + 1L),
                    fps = fps,
                    skipMasterBus = true,
                    bitDepth = bitDepth
                )
                lastPath = outFile.absolutePath
                exportedCount++
            }

            if (exportStems) {
                val endF = (timeline.clips.maxOfOrNull { it.recordEndFrame } ?: timeline.durationFrames).coerceAtLeast(24L)
                for (tr in audioTracks) {
                    if (audioClips.none { it.trackIndex == tr.index }) continue
                    val safeTrackName = tr.name.replace(Regex("[^A-Za-z0-9_\\-]"), "_").trim('_').ifBlank { "Audio_${tr.index}" }
                    val stemFile = File(outDir, "Stem_A${tr.index}_${safeTrackName}.wav")
                    renderTimelineAudioRangeToWav48k(
                        context = appCtx,
                        outFile = stemFile,
                        project = project,
                        timeline = timeline.copy(id = "${timeline.id}_expstem_${tr.index}"),
                        strips = strips,
                        startFrame = 0L,
                        endFrame = endF,
                        fps = fps,
                        skipMasterBus = true,
                        bitDepth = bitDepth,
                        onlyTrackIndex = tr.index
                    )
                    lastPath = stemFile.absolutePath
                    exportedCount++
                }
            }

            controller.updateUi {
                it.copy(
                    lastExportedUriOrPath = lastPath,
                    statusBannerMessage = "Exported $exportedCount Audio WAV file(s) to ${outDir.absolutePath}"
                )
            }
        }.onFailure { err ->
            controller.updateUi {
                it.copy(statusBannerMessage = "Export Audio Files failed: ${err.message ?: "I/O error"}")
            }
        }
    }
}

/**
 * Appends a new `Submix` or `Aux` bus strip immediately before the Main output bus.
 * 日本語: 新規 `Submix` または `Aux` バスストリップを生成し、メインバスの直前に挿入します。
 */
internal fun addFairlightBus(
    controller: ResolveController,
    currentStrips: List<FairlightChannelStrip>,
    busType: String // "Submix" or "Aux"
) {
    val existingCount = currentStrips.count { it.isBus && it.busType.equals(busType, ignoreCase = true) }
    val nextNum = existingCount + 1
    val busId = "strip_${busType.lowercase(Locale.US)}_$nextNum"
    val newBus = FairlightChannelStrip(
        id = busId,
        targetTrackOrBusId = "${busType.lowercase(Locale.US)}$nextNum",
        label = "$busType $nextNum",
        isBus = true,
        busType = busType,
        busDestination = "Bus 1"
    )
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Created FlexBus $busType $nextNum -> Bus 1"
    ) { proj ->
        val base = ensureChannelStripsForTracks(
            if (proj.fairlightStrips.isEmpty()) currentStrips else proj.fairlightStrips,
            proj.activeTimeline?.tracks ?: emptyList()
        )
        // Insert Submix/Aux bus right before Main Bus 1
        val mainBusIdx = base.indexOfLast { it.isBus && (it.busType == "Main" || it.label == "Bus 1") }
            .let { if (it >= 0) it else base.size }
        val updated = base.toMutableList().apply { add(mainBusIdx, newBus) }
        proj.copy(fairlightStrips = updated)
    }
}
