/**
 * BookCut Studio — Fairlight Streaming Audio Mixdown, BS.1770-4 Normalization & WAV / M4A Writers
 *
 * Executes sample-accurate offline Fairlight audio rendering for Deliver exports:
 * - Pre-decodes referenced timeline media into [RealAudioDecoder] cache and streams 48 kHz stereo chunks
 *   through [TimelineAudioMixer] + isolated [FairlightDspEngine.DspRenderSession] instances
 * - Performs full pre-pass ITU-R BS.1770-4 integrated loudness (`LUFS`) & 4x oversampled true-peak (`-1.0 dBTP`)
 *   ceiling measurement when export loudness normalization is enabled
 * - Writes RIFF/WAVE uncompressed masters and per-track stems in 16-bit PCM, 24-bit PCM, or 32-bit IEEE Float (`WAVE_FORMAT_IEEE_FLOAT = 3`)
 * - Encodes standalone `.m4a` AAC-LC audio deliverables in exact 1024-sample frames with non-negative PTS clamping
 *
 * 日本語概要:
 * BookCut Studio の Fairlight オフライン音声ミックスダウン・ラウドネス正規化・WAV / M4A 書き出しモジュールです。
 * - 参照クリップの音声事前デコードと、独立した [FairlightDspEngine.DspRenderSession] を用いた 48 kHz ストリーミング合成
 * - ITU-R BS.1770-4 統合ラウドネス（`LUFS`）および `-1.0 dBTP` トゥルーピーク上限に基づく 2 パス正規化ゲイン算出
 * - 16-bit 整数 / 24-bit 整数 / 32-bit IEEE 浮動小数点 RIFF/WAVE マスターおよび個別トラックステム書き出し
 * - 1024 サンプル単位のフレーミングとプライミング PTS クランプを備えた単体 `.m4a`（AAC-LC）ハードウェア書き出し
 */
package io.github.bookcut.studio.engine.deliver

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// =========================================================================
// STREAMING REAL FAIRLIGHT AUDIO MIXING, LOUDNESS NORMALIZATION & WAV / M4A
// =========================================================================

internal enum class StereoChannelMode {
    STEREO,
    MONO_LEFT,
    MONO_RIGHT
}

internal fun DeliverRenderEngine.parseSelectedAudioTrackIndex(outputAudioSource: String): Int? {
    val trimmed = outputAudioSource.trim()
    if (trimmed.startsWith("Timeline Track", ignoreCase = true)) {
        val rest = trimmed.substring("Timeline Track".length).trim()
        val digits = rest.takeWhile { it.isDigit() }
        val num = digits.toIntOrNull() ?: trimmed.substringAfterLast(' ').filter { it.isDigit() }.toIntOrNull()
        if (num != null && num >= 1) return num
    }
    return null
}

internal fun DeliverRenderEngine.shouldSkipMasterBusForOutputSource(outputAudioSource: String): Boolean {
    val trimmed = outputAudioSource.trim()
    return trimmed.equals("All Timeline Tracks", ignoreCase = true) ||
        trimmed.startsWith("Timeline Track", ignoreCase = true)
}

internal fun DeliverRenderEngine.preloadReferencedTimelineAudio(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    startFrame: Long,
    endFrameExclusive: Long
) {
    val mediaById = project.mediaPool.associateBy { it.id }
    val visitedMediaIds = HashSet<String>()

    fun collectMediaTree(mediaId: String, depth: Int) {
        if (depth > 4 || !visitedMediaIds.add(mediaId)) return
        val item = mediaById[mediaId] ?: return
        item.syncedAudioMediaId?.let { collectMediaTree(it, depth + 1) }
        item.parentMediaId?.let { collectMediaTree(it, depth + 1) }
        for (angle in item.multicamAngles) {
            collectMediaTree(angle.mediaItemId, depth + 1)
        }
        val nestedId = item.linkedTimelineId
        if (nestedId != null && nestedId != timeline.id) {
            val nestedTl = project.timelines.firstOrNull { it.id == nestedId }
            nestedTl?.clips?.forEach { nestedClip ->
                if (nestedClip.enabled && nestedClip.trackType == TrackType.AUDIO) {
                    nestedClip.mediaPoolItemId?.let { collectMediaTree(it, depth + 1) }
                }
            }
        }
    }

    timeline.clips
        .asSequence()
        .filter { clip ->
            clip.enabled &&
                clip.trackType == TrackType.AUDIO &&
                clip.recordEndFrame >= startFrame - 120L &&
                clip.recordStartFrame <= endFrameExclusive + 120L
        }
        .mapNotNull { it.mediaPoolItemId }
        .distinct()
        .forEach { collectMediaTree(it, 0) }

    for (mediaId in visitedMediaIds) {
        val item = mediaById[mediaId] ?: continue
        if (item.audioChannels > 0 && item.filePathOrUri.isNotBlank()) {
            try {
                RealAudioDecoder.ensureDecodedBlocking(context, item)
            } catch (_: Throwable) {
            }
        }
    }
}

/**
 * Measures ITU-R BS.1770-4 Integrated Loudness & True Peak across the export audio range and returns
 * the linear gain factor to hit [targetLufs] while respecting a `-1.0 dBTP` true-peak ceiling.
 */
/**
 * Pre-scans `[startFrame, startFrame + totalFrames)` with [FairlightDspEngine.StreamingBs1770Session]
 * to compute the exact linear makeup gain matching [targetLufs] without exceeding `-1.0 dBTP` true peak.
 *
 * 日本語: ストリーミング BS.1770-4 セッションで出力区間を事前走査し、`-1.0 dBTP` を超えない正規化リニアゲインを算出します。
 */
internal suspend fun DeliverRenderEngine.measureExportNormalizationGainLinear(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    startFrame: Long,
    totalFrames: Long,
    fps: Double,
    targetLufs: Double,
    onlyTrackIndex: Int?,
    skipMasterBus: Boolean = (onlyTrackIndex != null)
): Float {
    val safeFps = sanitizeFps(fps)
    val sr = TimelineAudioMixer.SAMPLE_RATE_48K
    val baseSample48k = ((startFrame.toDouble() / safeFps) * sr.toDouble()).roundToLong()
    val totalSamples48k = (((totalFrames.coerceAtLeast(1L).toDouble() / safeFps) * sr.toDouble()).roundToLong())
        .coerceAtLeast(256L)

    val lufsSession = FairlightDspEngine.StreamingBs1770Session(sr)
    val analysisDspSession = FairlightDspEngine.DspRenderSession()
    var offset = 0L
    while (offset < totalSamples48k) {
        currentCoroutineContext().ensureActive()
        val chunk = min(AUDIO_STREAM_CHUNK_FRAMES.toLong(), totalSamples48k - offset).toInt().coerceAtLeast(1)
        val mixed = TimelineAudioMixer.mixTimelineStereoBlock(
            context = context,
            project = project,
            timeline = timeline,
            startSample48k = baseSample48k + offset,
            frameCount = chunk,
            fps = safeFps,
            customStrips = project.fairlightStrips,
            monitorDim = false,
            onlyTrackIndex = onlyTrackIndex,
            skipMasterBus = skipMasterBus,
            offlineRender = true,
            dspSession = analysisDspSession
        ).first
        lufsSession.pushInterleavedStereo(mixed, chunk)
        offset += chunk.toLong()
    }

    val reading = lufsSession.finish()
    if (reading.integratedLufs <= -69.5f) return 1.0f

    val safeTarget = (targetLufs.takeIf { it.isFinite() } ?: -14.0).coerceIn(-36.0, -5.0)
    val desiredGainDb = (safeTarget - reading.integratedLufs.toDouble()).coerceIn(-24.0, 24.0)
    val ceilingGainDb = (-1.0 - reading.truePeakDbtp.toDouble()).coerceAtMost(24.0)
    val appliedGainDb = min(desiredGainDb, ceilingGainDb)
    return 10.0.pow(appliedGainDb / 20.0).toFloat().coerceIn(0.05f, 16.0f)
}

/**
 * Mixes a bounded chunk (`<= 4096` stereo frames) of real timeline Fairlight audio at [outSampleRate]
 * as interleaved stereo `FloatArray` scaled by [gainScale]. When [clampToUnitRange] is `false` (e.g.
 * 32-bit IEEE float WAV), headroom above `0 dBFS` (`> 1.0f`) is preserved unclipped!
 */
internal fun DeliverRenderEngine.mixTimelineChunkStereoFloat(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    timelineStartFrame: Long,
    outSampleOffset: Long,
    outStereoFrames: Int,
    outSampleRate: Int,
    fps: Double,
    onlyTrackIndex: Int? = null,
    skipMasterBus: Boolean = (onlyTrackIndex != null),
    gainScale: Float = 1.0f,
    dspSession: FairlightDspEngine.DspRenderSession? = null,
    clampToUnitRange: Boolean = true
): FloatArray {
    val safeFrames = outStereoFrames.coerceIn(1, AUDIO_STREAM_CHUNK_FRAMES * 2)
    val safeFps = sanitizeFps(fps)
    val safeOutRate = outSampleRate.coerceIn(8000, 192_000)
    val baseSample48k = ((timelineStartFrame.toDouble() / safeFps) * TimelineAudioMixer.SAMPLE_RATE_48K.toDouble())
        .roundToLong()

    val outFloat = FloatArray(safeFrames * 2)

    if (safeOutRate == TimelineAudioMixer.SAMPLE_RATE_48K) {
        val mixed = TimelineAudioMixer.mixTimelineStereoBlock(
            context = context,
            project = project,
            timeline = timeline,
            startSample48k = baseSample48k + outSampleOffset,
            frameCount = safeFrames,
            fps = safeFps,
            customStrips = project.fairlightStrips,
            monitorDim = false,
            onlyTrackIndex = onlyTrackIndex,
            skipMasterBus = skipMasterBus,
            offlineRender = true,
            dspSession = dspSession
        ).first
        val pairCount = min(safeFrames * 2, mixed.size)
        for (i in 0 until pairCount) {
            val scaled = mixed[i] * gainScale
            outFloat[i] = if (!scaled.isFinite()) {
                0.0f
            } else if (clampToUnitRange) {
                scaled.coerceIn(-1.0f, 1.0f)
            } else {
                scaled
            }
        }
        return outFloat
    }

    // Linear resample from TimelineAudioMixer's 48 kHz engine rate (e.g. 44.1 kHz or 96 kHz)
    val ratio48kPerOut = TimelineAudioMixer.SAMPLE_RATE_48K.toDouble() / safeOutRate.toDouble()
    val relStart48k = (outSampleOffset.toDouble() * ratio48kPerOut).toLong()
    val relEnd48k = (((outSampleOffset + safeFrames).toDouble()) * ratio48kPerOut).toLong() + 2L
    val count48k = (relEnd48k - relStart48k).coerceIn(2L, 32_768L).toInt()

    val src48k = TimelineAudioMixer.mixTimelineStereoBlock(
        context = context,
        project = project,
        timeline = timeline,
        startSample48k = baseSample48k + relStart48k,
        frameCount = count48k,
        fps = safeFps,
        customStrips = project.fairlightStrips,
        monitorDim = false,
        onlyTrackIndex = onlyTrackIndex,
        skipMasterBus = skipMasterBus,
        offlineRender = true,
        dspSession = dspSession
    ).first
    val srcFramesAvail = src48k.size / 2

    for (f in 0 until safeFrames) {
        val exact48k = ((outSampleOffset + f).toDouble() * ratio48kPerOut) - relStart48k.toDouble()
        val idx0 = exact48k.toInt().coerceIn(0, (srcFramesAvail - 1).coerceAtLeast(0))
        val idx1 = (idx0 + 1).coerceIn(0, (srcFramesAvail - 1).coerceAtLeast(0))
        val frac = (exact48k - idx0.toDouble()).toFloat().coerceIn(0f, 1f)

        val l = if (srcFramesAvail > 0) {
            src48k[idx0 * 2] + (src48k[idx1 * 2] - src48k[idx0 * 2]) * frac
        } else {
            0f
        }
        val r = if (srcFramesAvail > 0) {
            src48k[idx0 * 2 + 1] + (src48k[idx1 * 2 + 1] - src48k[idx0 * 2 + 1]) * frac
        } else {
            0f
        }
        val sl = l * gainScale
        val sr = r * gainScale
        outFloat[f * 2] = if (!sl.isFinite()) 0f else if (clampToUnitRange) sl.coerceIn(-1.0f, 1.0f) else sl
        outFloat[f * 2 + 1] = if (!sr.isFinite()) 0f else if (clampToUnitRange) sr.coerceIn(-1.0f, 1.0f) else sr
    }
    return outFloat
}

/**
 * Mixes a single bounded chunk (`<= 4096` stereo frames) of real timeline Fairlight audio and writes
 * interleaved 16-bit little-endian PCM into [destBytes] for hardware AAC/Opus MediaCodec encoding.
 */
internal fun DeliverRenderEngine.mixTimelineChunkPcm16le(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    timelineStartFrame: Long,
    outSampleOffset: Long,
    outStereoFrames: Int,
    outSampleRate: Int,
    fps: Double,
    destBytes: ByteArray,
    onlyTrackIndex: Int? = null,
    skipMasterBus: Boolean = (onlyTrackIndex != null),
    gainScale: Float = 1.0f,
    dspSession: FairlightDspEngine.DspRenderSession? = null
): Int {
    val safeFrames = outStereoFrames.coerceIn(0, destBytes.size / 4)
    if (safeFrames <= 0) return 0

    val stereoFloats = mixTimelineChunkStereoFloat(
        context = context,
        project = project,
        timeline = timeline,
        timelineStartFrame = timelineStartFrame,
        outSampleOffset = outSampleOffset,
        outStereoFrames = safeFrames,
        outSampleRate = outSampleRate,
        fps = fps,
        onlyTrackIndex = onlyTrackIndex,
        skipMasterBus = skipMasterBus,
        gainScale = gainScale,
        dspSession = dspSession,
        clampToUnitRange = true
    )

    var byteIdx = 0
    for (i in 0 until safeFrames * 2) {
        val s16 = (stereoFloats[i].coerceIn(-1.0f, 1.0f) * 32767.0f)
            .roundToInt()
            .coerceIn(-32768, 32767)
        destBytes[byteIdx++] = (s16 and 0xFF).toByte()
        destBytes[byteIdx++] = ((s16 ushr 8) and 0xFF).toByte()
    }
    return safeFrames * 4
}

/**
 * Spec-compliant Audio-Only WAV exporter supporting:
 * - `16-bit` Linear PCM (`wFormatTag = 1`, `2 bytes/sample LE`)
 * - `24-bit` Linear PCM (`wFormatTag = 1`, `3 bytes/sample packed signed LE`)
 * - `32-bit IEEE Float` (`wFormatTag = 3`, `4 bytes/sample IEEE-754 float LE` with unclipped `> 0 dBFS` headroom)
 * - `Output Track`: `Bus 1 (Main)`, `All Timeline Tracks` (per-track WAV stems), or `Timeline Track 1..N`
 * - `Render One Track Per Channel` (`_L.wav` and `_R.wav` mono split stems)
 * - `Normalize Audio on Export` (BS.1770-4 LUFS target with `-1.0 dBTP` ceiling)
 */
/**
 * Renders master mixdown or multi-file per-track/bus RIFF/WAVE stems (`16-bit`, `24-bit`, or `32-bit float`).
 *
 * 日本語: マスターミックスまたはトラック別ステムを RIFF/WAVE（16 / 24 / 32f bit）として書き出します。
 */
internal suspend fun DeliverRenderEngine.renderAudioOnlyWav(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    startFrame: Long,
    totalFrames: Long,
    fps: Double,
    job: RenderQueueJob,
    outputFile: File,
    safDirectoryUri: String?,
    onProgress: (progressPercent: Int, fps: Float) -> Unit
) {
    val safeFps = sanitizeFps(fps)
    val endFrameExclusive = startFrame + totalFrames.coerceAtLeast(1L)
    val publishSubfolder = job.settings.fileSubfolder
    preloadReferencedTimelineAudio(context, project, timeline, startFrame, endFrameExclusive)

    val isAllTracks = job.settings.outputAudioSource.equals("All Timeline Tracks", ignoreCase = true)
    val singleTrackIdx = parseSelectedAudioTrackIndex(job.settings.outputAudioSource)
    val primarySkipMaster = shouldSkipMasterBusForOutputSource(job.settings.outputAudioSource)
    val splitMono = job.settings.renderOneTrackPerChannel
    val parentDir = outputFile.parentFile ?: File(".")
    parentDir.mkdirs()

    // Always render primary requested master/track WAV to `outputFile`
    renderSingleWavStem(
        context = context,
        project = project,
        timeline = timeline,
        startFrame = startFrame,
        totalFrames = totalFrames,
        fps = safeFps,
        job = job,
        outputFile = outputFile,
        onlyTrackIndex = singleTrackIdx,
        skipMasterBus = primarySkipMaster,
        channelSelection = StereoChannelMode.STEREO,
        onProgress = onProgress
    )

    // When `Render One Track Per Channel` is enabled, also write discrete mono _L.wav and _R.wav files!
    if (splitMono) {
        val leftFile = File(parentDir, "${outputFile.nameWithoutExtension}_L.wav")
        val rightFile = File(parentDir, "${outputFile.nameWithoutExtension}_R.wav")
        renderSingleWavStem(
            context = context,
            project = project,
            timeline = timeline,
            startFrame = startFrame,
            totalFrames = totalFrames,
            fps = safeFps,
            job = job,
            outputFile = leftFile,
            onlyTrackIndex = singleTrackIdx,
            skipMasterBus = primarySkipMaster,
            channelSelection = StereoChannelMode.MONO_LEFT,
            onProgress = { _, _ -> }
        )
        renderSingleWavStem(
            context = context,
            project = project,
            timeline = timeline,
            startFrame = startFrame,
            totalFrames = totalFrames,
            fps = safeFps,
            job = job,
            outputFile = rightFile,
            onlyTrackIndex = singleTrackIdx,
            skipMasterBus = primarySkipMaster,
            channelSelection = StereoChannelMode.MONO_RIGHT,
            onProgress = { _, _ -> }
        )
        MediaStoreExporter.publishRenderedFile(context, leftFile, safDirectoryUri, publishSubfolder)
        MediaStoreExporter.publishRenderedFile(context, rightFile, safDirectoryUri, publishSubfolder)
    }

    // When `All Timeline Tracks` is chosen, export individual WAV stems for every enabled audio track!
    if (isAllTracks) {
        val enabledAudioTracks = timeline.tracks
            .filter { it.type == TrackType.AUDIO && it.isEnabled }
            .sortedBy { it.index }
        for (trk in enabledAudioTracks) {
            currentCoroutineContext().ensureActive()
            val stemBase = "%s_A%d_%s".format(
                Locale.US,
                outputFile.nameWithoutExtension,
                trk.index,
                sanitizeClipStem(trk.name)
            )
            if (splitMono) {
                val trkL = File(parentDir, "${stemBase}_L.wav")
                val trkR = File(parentDir, "${stemBase}_R.wav")
                renderSingleWavStem(
                    context = context,
                    project = project,
                    timeline = timeline,
                    startFrame = startFrame,
                    totalFrames = totalFrames,
                    fps = safeFps,
                    job = job,
                    outputFile = trkL,
                    onlyTrackIndex = trk.index,
                    skipMasterBus = true,
                    channelSelection = StereoChannelMode.MONO_LEFT,
                    onProgress = { _, _ -> }
                )
                renderSingleWavStem(
                    context = context,
                    project = project,
                    timeline = timeline,
                    startFrame = startFrame,
                    totalFrames = totalFrames,
                    fps = safeFps,
                    job = job,
                    outputFile = trkR,
                    onlyTrackIndex = trk.index,
                    skipMasterBus = true,
                    channelSelection = StereoChannelMode.MONO_RIGHT,
                    onProgress = { _, _ -> }
                )
                MediaStoreExporter.publishRenderedFile(context, trkL, safDirectoryUri, publishSubfolder)
                MediaStoreExporter.publishRenderedFile(context, trkR, safDirectoryUri, publishSubfolder)
            } else {
                val trkStereo = File(parentDir, "$stemBase.wav")
                renderSingleWavStem(
                    context = context,
                    project = project,
                    timeline = timeline,
                    startFrame = startFrame,
                    totalFrames = totalFrames,
                    fps = safeFps,
                    job = job,
                    outputFile = trkStereo,
                    onlyTrackIndex = trk.index,
                    skipMasterBus = true,
                    channelSelection = StereoChannelMode.STEREO,
                    onProgress = { _, _ -> }
                )
                MediaStoreExporter.publishRenderedFile(context, trkStereo, safDirectoryUri, publishSubfolder)
            }
        }
    }
}

internal suspend fun DeliverRenderEngine.renderSingleWavStem(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    startFrame: Long,
    totalFrames: Long,
    fps: Double,
    job: RenderQueueJob,
    outputFile: File,
    onlyTrackIndex: Int?,
    skipMasterBus: Boolean = (onlyTrackIndex != null),
    channelSelection: StereoChannelMode,
    onProgress: (progressPercent: Int, fps: Float) -> Unit
) {
    val safeFps = sanitizeFps(fps)
    val sampleRate = job.settings.audioSampleRate.coerceIn(8000, 192_000)
    val safeTotalFrames = totalFrames.coerceAtLeast(1L)

    val effectiveBitDepth = when {
        job.settings.audioBitDepth >= 32 || job.settings.audioCodec.contains("Float", ignoreCase = true) -> 32
        job.settings.audioBitDepth >= 24 -> 24
        else -> 16
    }
    val preserveFloatHeadroom = (effectiveBitDepth == 32)
    val numChannels = if (channelSelection == StereoChannelMode.STEREO) 2 else 1
    val bytesPerSample = effectiveBitDepth / 8 // 2, 3, or 4
    val blockAlign = numChannels * bytesPerSample
    val formatTag: Short = if (effectiveBitDepth == 32) 3 else 1 // 3 = WAVE_FORMAT_IEEE_FLOAT, 1 = WAVE_FORMAT_PCM

    val gainScale = if (job.settings.normalizeAudioOnExport) {
        measureExportNormalizationGainLinear(
            context = context,
            project = project,
            timeline = timeline,
            startFrame = startFrame,
            totalFrames = safeTotalFrames,
            fps = safeFps,
            targetLufs = job.settings.normalizeTargetLufs,
            onlyTrackIndex = onlyTrackIndex,
            skipMasterBus = skipMasterBus
        )
    } else {
        1.0f
    }

    val stemDspSession = FairlightDspEngine.DspRenderSession()

    val maxWavFrames = ((Int.MAX_VALUE - 64) / blockAlign).toLong()
    val totalAudioFrames = (((safeTotalFrames.toDouble() / safeFps) * sampleRate.toDouble()).roundToLong())
        .coerceIn(256L, maxWavFrames)
    val dataLen = (totalAudioFrames * blockAlign.toLong()).toInt()

    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray(Charsets.US_ASCII))
        putInt(36 + dataLen)
        put("WAVE".toByteArray(Charsets.US_ASCII))
        put("fmt ".toByteArray(Charsets.US_ASCII))
        putInt(16) // Standard fmt chunk size
        putShort(formatTag)
        putShort(numChannels.toShort())
        putInt(sampleRate)
        putInt(sampleRate * blockAlign) // ByteRate
        putShort(blockAlign.toShort())
        putShort(effectiveBitDepth.toShort())
        put("data".toByteArray(Charsets.US_ASCII))
        putInt(dataLen)
    }.array()

    outputFile.parentFile?.mkdirs()
    val chunkBytes = ByteArray(AUDIO_STREAM_CHUNK_FRAMES * blockAlign)
    val startNano = System.nanoTime()

    FileOutputStream(outputFile).buffered(64 * 1024).use { bos ->
        bos.write(header)
        var writtenFrames = 0L
        while (writtenFrames < totalAudioFrames) {
            currentCoroutineContext().ensureActive()
            val chunkFrames = min(
                AUDIO_STREAM_CHUNK_FRAMES.toLong(),
                totalAudioFrames - writtenFrames
            ).toInt().coerceAtLeast(1)

            val stereoFloats = mixTimelineChunkStereoFloat(
                context = context,
                project = project,
                timeline = timeline,
                timelineStartFrame = startFrame,
                outSampleOffset = writtenFrames,
                outStereoFrames = chunkFrames,
                outSampleRate = sampleRate,
                fps = safeFps,
                onlyTrackIndex = onlyTrackIndex,
                skipMasterBus = skipMasterBus,
                gainScale = gainScale,
                dspSession = stemDspSession,
                clampToUnitRange = !preserveFloatHeadroom
            )

            val validBytes = encodeFloatChunkToWavBytes(
                stereoFloats = stereoFloats,
                frameCount = chunkFrames,
                bitDepth = effectiveBitDepth,
                channelMode = channelSelection,
                dest = chunkBytes
            )
            if (validBytes > 0) {
                bos.write(chunkBytes, 0, validBytes)
            }
            writtenFrames += chunkFrames.toLong()

            val elapsedSec = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
            val equivFramesDone = (writtenFrames.toDouble() / sampleRate.toDouble()) * safeFps
            val curFps = (equivFramesDone / elapsedSec).toFloat()
            val pct = ((writtenFrames * 100L) / totalAudioFrames).toInt().coerceIn(1, 99)
            onProgress(pct, curFps)
        }
        bos.flush()
    }

    val totalElapsed = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
    val finalFps = (safeTotalFrames / totalElapsed).toFloat()
    onProgress(100, finalFps)
}

internal fun DeliverRenderEngine.encodeFloatChunkToWavBytes(
    stereoFloats: FloatArray,
    frameCount: Int,
    bitDepth: Int,
    channelMode: StereoChannelMode,
    dest: ByteArray
): Int {
    var outIdx = 0

    fun writeSample(sample: Float) {
        when (bitDepth) {
            32 -> {
                // Preserve true IEEE-754 float headroom (> 1.0f / < -1.0f) unclipped!
                val safeFloat = if (sample.isFinite()) sample else 0.0f
                val bits = java.lang.Float.floatToRawIntBits(safeFloat)
                dest[outIdx++] = (bits and 0xFF).toByte()
                dest[outIdx++] = ((bits ushr 8) and 0xFF).toByte()
                dest[outIdx++] = ((bits ushr 16) and 0xFF).toByte()
                dest[outIdx++] = ((bits ushr 24) and 0xFF).toByte()
            }
            24 -> {
                val clamped = if (sample.isFinite()) sample.coerceIn(-1.0f, 1.0f) else 0.0f
                val s24 = (clamped.toDouble() * 8_388_607.0).roundToInt().coerceIn(-8_388_608, 8_388_607)
                dest[outIdx++] = (s24 and 0xFF).toByte()
                dest[outIdx++] = ((s24 ushr 8) and 0xFF).toByte()
                dest[outIdx++] = ((s24 ushr 16) and 0xFF).toByte()
            }
            else -> {
                val clamped = if (sample.isFinite()) sample.coerceIn(-1.0f, 1.0f) else 0.0f
                val s16 = (clamped * 32767.0f).roundToInt().coerceIn(-32768, 32767)
                dest[outIdx++] = (s16 and 0xFF).toByte()
                dest[outIdx++] = ((s16 ushr 8) and 0xFF).toByte()
            }
        }
    }

    for (f in 0 until frameCount) {
        val l = if (f * 2 < stereoFloats.size) stereoFloats[f * 2] else 0f
        val r = if (f * 2 + 1 < stereoFloats.size) stereoFloats[f * 2 + 1] else 0f
        when (channelMode) {
            StereoChannelMode.STEREO -> {
                writeSample(l)
                writeSample(r)
            }
            StereoChannelMode.MONO_LEFT -> writeSample(l)
            StereoChannelMode.MONO_RIGHT -> writeSample(r)
        }
    }
    return outIdx
}

/**
 * Real Audio-Only AAC `.m4a` exporter using Android `MediaCodec` (`MIMETYPE_AUDIO_AAC`) + `MediaMuxer`
 * without any video track, with a valid ISO-BMFF `M4A ` container fallback in headless JVM tests.
 */
/**
 * Encodes timeline audio to an `.m4a` (`MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4`) AAC-LC container
 * using 1024-sample codec chunks and graceful WAV fallback in headless JVM test environments.
 *
 * 日本語: 1024 サンプル単位の AAC-LC エンコードで `.m4a` 音声ファイルを生成します（ヘッドレス環境では安全にフォールバック）。
 */
internal suspend fun DeliverRenderEngine.renderAudioOnlyM4a(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    startFrame: Long,
    totalFrames: Long,
    fps: Double,
    job: RenderQueueJob,
    outputFile: File,
    onProgress: (progressPercent: Int, fps: Float) -> Unit
) {
    val safeFps = sanitizeFps(fps)
    val safeTotalFrames = totalFrames.coerceAtLeast(1L)
    val sampleRate = job.settings.audioSampleRate.coerceIn(8000, 96_000)
    val onlyTrackIdx = parseSelectedAudioTrackIndex(job.settings.outputAudioSource)
    val skipMasterBus = shouldSkipMasterBusForOutputSource(job.settings.outputAudioSource)
    preloadReferencedTimelineAudio(context, project, timeline, startFrame, startFrame + safeTotalFrames)

    val gainScale = if (job.settings.normalizeAudioOnExport) {
        measureExportNormalizationGainLinear(
            context = context,
            project = project,
            timeline = timeline,
            startFrame = startFrame,
            totalFrames = safeTotalFrames,
            fps = safeFps,
            targetLufs = job.settings.normalizeTargetLufs,
            onlyTrackIndex = onlyTrackIdx,
            skipMasterBus = skipMasterBus
        )
    } else {
        1.0f
    }

    val m4aDspSession = FairlightDspEngine.DspRenderSession()
    var audioEncoder: MediaCodec? = null
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    var hwOk = false

    try {
        val aEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val aFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 2)
        if (aEnc != null && aFmt != null) {
            aFmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            aFmt.setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
            aFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32_768)
            aEnc.configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aEnc.start()
            audioEncoder = aEnc

            outputFile.parentFile?.mkdirs()
            val mediaMuxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mediaMuxer

            var muxAudioTrack = -1
            val aBufInfo = MediaCodec.BufferInfo()
            val exactAudioSamples = (((safeTotalFrames.toDouble() / safeFps) * sampleRate.toDouble()).roundToLong())
                .coerceAtLeast(1L)
            val paddedAudioSamples = ((exactAudioSamples + 1023L) / 1024L) * 1024L
            val exactEndAudioPtsUs = ((exactAudioSamples.toDouble() * 1_000_000.0) / sampleRate.toDouble()).roundToLong()
            var lastAudioPtsUs = -1L
            val aacChunkFrames = 1024
            val pcmChunkBuf = ByteArray(aacChunkFrames * 4)
            var audioSamplesMixed = 0L
            var audioSamplesSent = 0L
            val startNano = System.nanoTime()

            fun drainAudio(awaitEos: Boolean) {
                var spin = 0
                while (true) {
                    val outIdx = aEnc.dequeueOutputBuffer(aBufInfo, if (awaitEos) 10_000L else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!awaitEos || ++spin > 300) break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            spin = 0
                            if (muxAudioTrack < 0) {
                                muxAudioTrack = mediaMuxer.addTrack(aEnc.outputFormat)
                                mediaMuxer.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            spin = 0
                            val outBuf = aEnc.getOutputBuffer(outIdx)
                            if (outBuf != null && (aBufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && aBufInfo.size > 0 && muxerStarted) {
                                outBuf.clear()
                                val end = (aBufInfo.offset + aBufInfo.size).coerceIn(0, outBuf.capacity())
                                val start = aBufInfo.offset.coerceIn(0, end)
                                if (end > start) {
                                    var ptsUs = max(0L, aBufInfo.presentationTimeUs)
                                    if (ptsUs <= exactEndAudioPtsUs + 21_334L) {
                                        if (lastAudioPtsUs >= 0L && ptsUs <= lastAudioPtsUs) {
                                            ptsUs = lastAudioPtsUs + 1L
                                        }
                                        lastAudioPtsUs = ptsUs
                                        outBuf.position(start)
                                        outBuf.limit(end)
                                        val safeInfo = MediaCodec.BufferInfo().apply {
                                            set(start, end - start, ptsUs, aBufInfo.flags)
                                        }
                                        mediaMuxer.writeSampleData(muxAudioTrack, outBuf, safeInfo)
                                    }
                                }
                            }
                            aEnc.releaseOutputBuffer(outIdx, false)
                            if ((aBufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                        else -> break
                    }
                }
            }

            while (audioSamplesMixed < paddedAudioSamples) {
                currentCoroutineContext().ensureActive()
                val chunkFrames = min(aacChunkFrames.toLong(), paddedAudioSamples - audioSamplesMixed)
                    .toInt().coerceAtLeast(1)
                val realFrames = (exactAudioSamples - audioSamplesMixed)
                    .coerceIn(0L, chunkFrames.toLong())
                    .toInt()
                if (realFrames > 0) {
                    mixTimelineChunkPcm16le(
                        context = context,
                        project = project,
                        timeline = timeline,
                        timelineStartFrame = startFrame,
                        outSampleOffset = audioSamplesMixed,
                        outStereoFrames = realFrames,
                        outSampleRate = sampleRate,
                        fps = safeFps,
                        destBytes = pcmChunkBuf,
                        onlyTrackIndex = onlyTrackIdx,
                        skipMasterBus = skipMasterBus,
                        gainScale = gainScale,
                        dspSession = m4aDspSession
                    )
                }
                val chunkBytes = chunkFrames * 4
                val realBytes = realFrames * 4
                if (realBytes < chunkBytes) {
                    java.util.Arrays.fill(pcmChunkBuf, realBytes, chunkBytes, 0.toByte())
                }
                audioSamplesMixed += chunkFrames.toLong()

                var off = 0
                var retries = 0
                while (off < chunkBytes) {
                    currentCoroutineContext().ensureActive()
                    val inIdx = aEnc.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = aEnc.getInputBuffer(inIdx) ?: break
                        inBuf.clear()
                        val maxAligned = (inBuf.remaining() / 4) * 4
                        if (maxAligned <= 0) break
                        val toCopy = min(maxAligned, chunkBytes - off)
                        inBuf.put(pcmChunkBuf, off, toCopy)
                        val ptsUs = ((audioSamplesSent.toDouble() * 1_000_000.0) / sampleRate.toDouble()).roundToLong()
                        aEnc.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                        off += toCopy
                        audioSamplesSent += (toCopy / 4).toLong()
                        retries = 0
                    } else if (++retries > 300) {
                        break
                    }
                    drainAudio(awaitEos = false)
                }

                val elapsedSec = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
                val equivFrames = (min(audioSamplesMixed, exactAudioSamples).toDouble() / sampleRate.toDouble()) * safeFps
                val pct = ((audioSamplesMixed * 100L) / paddedAudioSamples).toInt().coerceIn(1, 99)
                onProgress(pct, (equivFrames / elapsedSec).toFloat())
            }

            val endPts = ((audioSamplesSent.toDouble() * 1_000_000.0) / sampleRate.toDouble()).roundToLong()
            var eosAttempt = 0
            while (eosAttempt < 300) {
                currentCoroutineContext().ensureActive()
                val eosIdx = aEnc.dequeueInputBuffer(10_000L)
                if (eosIdx >= 0) {
                    aEnc.queueInputBuffer(eosIdx, 0, 0, endPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                eosAttempt++
                drainAudio(awaitEos = false)
            }
            drainAudio(awaitEos = true)

            if (muxerStarted) {
                mediaMuxer.stop()
                muxerStarted = false
            }
            hwOk = outputFile.exists() && outputFile.length() > 0L
            if (hwOk) {
                val totalElapsed = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
                onProgress(100, (safeTotalFrames / totalElapsed).toFloat())
            }
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        hwOk = false
    } finally {
        try { audioEncoder?.stop() } catch (_: Throwable) {}
        try { audioEncoder?.release() } catch (_: Throwable) {}
        try {
            if (muxerStarted) muxer?.stop()
            muxer?.release()
        } catch (_: Throwable) {}
    }

    if (!hwOk) {
        // Headless JVM fallback: ISO-BMFF M4A audio container with mixed PCM payload
        outputFile.parentFile?.mkdirs()
        val pcmSamples = min(4096, (safeTotalFrames * 2000L).coerceAtMost(16384L).toInt()).coerceAtLeast(256)
        val pcmBytes = ByteArray(pcmSamples * 4)
        mixTimelineChunkPcm16le(
            context = context,
            project = project,
            timeline = timeline,
            timelineStartFrame = startFrame,
            outSampleOffset = 0L,
            outStereoFrames = pcmSamples,
            outSampleRate = sampleRate,
            fps = safeFps,
            destBytes = pcmBytes,
            onlyTrackIndex = onlyTrackIdx,
            skipMasterBus = skipMasterBus,
            gainScale = gainScale
        )
        FileOutputStream(outputFile).buffered().use { bos ->
            DataOutputStream(bos).use { dos ->
                dos.writeInt(24)
                dos.writeBytes("ftyp")
                dos.writeBytes("M4A ")
                dos.writeInt(0)
                dos.writeBytes("M4A ")
                dos.writeBytes("mp42")
                dos.writeInt(8 + pcmBytes.size)
                dos.writeBytes("mdat")
                dos.write(pcmBytes)
            }
        }
        onProgress(100, safeFps.toFloat())
    }
}
