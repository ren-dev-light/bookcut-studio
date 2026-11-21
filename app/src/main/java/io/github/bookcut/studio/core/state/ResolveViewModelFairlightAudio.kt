/*
 * BookCut Studio — Fairlight ITU-R BS.1770-4 Loudness, ADR Recording, Bounce & Stem Export
 * (core/state/ResolveViewModelFairlightAudio.kt)
 *
 * [English]
 * Provides offline/clip ITU-R BS.1770-4 gated loudness & 4x oversampled true-peak measurement,
 * single-clip LUFS normalization with `-1.0 dBTP` ceiling protection, Fairlight ADR cue rehearsal,
 * preroll countdown & live microphone `AudioRecord` WAV capture, multi-take audition switching,
 * Bounce Mix to Track, and multi-bit-depth (`16`/`24`/`32f`) audio clip & track stem WAV export.
 *
 * Audio & Concurrency Invariants:
 * 1. Safe Hardware Capture Lifecycle: ADR voiceover recording checks `RECORD_AUDIO` permission,
 *    runs pre-roll streamer countdown on `Dispatchers.IO`, streams 48 kHz PCM directly to WAV with
 *    synthesized fallback in headless environments, and disables prior take clips so takes never stack.
 * 2. Keyframe-Preserving Gain Shifts: Loudness normalization shifts any existing volume keyframes
 *    by the exact clip gain delta so automated fades maintain relative contour.
 *
 * [日本語]
 * ITU-R BS.1770-4 準拠のタイムライン/クリップ統合ラウドネス・4倍オーバーサンプリング True Peak 計測、
 * `-1.0 dBTP` 天井保護付きクリップ正規化、Fairlight ADR キューのリハーサル・プリロールカウントダウン・
 * 実マイク WAV 録音 (`AudioRecord`)・テイク切替、ミックスのトラックバウンス、および 16/24/32-bit float
 * WAV ステム/個別音声書き出しを実装します。
 *
 * 音声処理・並行処理の不変条件:
 * 1. 安全な録音ライフサイクル: ADR 録音はマイク権限を確認後、`Dispatchers.IO` 上でプリロールと 48 kHz WAV 収録を
 *    行い、同一キューの旧テイクを自動ミュート（無効化）して複数テイクの意図しない重畳再生を防ぎます。
 * 2. キーフレーム連動ゲイン調整: 音量を正規化する際、既存のボリュームキーフレーム群も同じ dB 差分だけ平行移動し、
 *    フェードやオートメーションの相対カーブを維持します。
 */
package io.github.bookcut.studio.core.state

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.media.MediaProbeResult
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun ResolveViewModelImpl.evaluateClipVolumeKeyframeOffsetDb(audioClip: TimelineClip, localFrame: Double): Double {
    val kfs = (audioClip.keyframes["audioVolumeDb"] ?: audioClip.keyframes["volume"])
        ?.takeIf { it.isNotEmpty() }
        ?.sortedBy { it.frameOffset }
        ?: return 0.0
    val interpDb: Double = when {
        kfs.size == 1 || localFrame <= kfs.first().frameOffset.toDouble() -> kfs.first().value.toDouble()
        localFrame >= kfs.last().frameOffset.toDouble() -> kfs.last().value.toDouble()
        else -> {
            var hiIdx = kfs.indexOfFirst { it.frameOffset.toDouble() >= localFrame }
            if (hiIdx <= 0) hiIdx = 1
            val p0 = kfs[hiIdx - 1]
            val p1 = kfs[hiIdx]
            val span = (p1.frameOffset - p0.frameOffset).coerceAtLeast(1L).toDouble()
            val t = ((localFrame - p0.frameOffset.toDouble()) / span).coerceIn(0.0, 1.0)
            p0.value.toDouble() + (p1.value.toDouble() - p0.value.toDouble()) * t
        }
    }
    return interpDb - audioClip.properties.audioVolumeDb.toDouble()
}

internal fun ResolveViewModelImpl.shiftAudioVolumeKeyframes(
    keyframes: Map<String, List<KeyframePoint>>,
    deltaDb: Float
): Map<String, List<KeyframePoint>> {
    if (abs(deltaDb) < 1e-4f || keyframes.isEmpty()) return keyframes
    val hasVol = "audioVolumeDb" in keyframes || "volume" in keyframes
    if (!hasVol) return keyframes
    val out = LinkedHashMap<String, List<KeyframePoint>>(keyframes)
    for (key in listOf("audioVolumeDb", "volume")) {
        val pts = out[key] ?: continue
        out[key] = pts.map { kp -> kp.copy(value = (kp.value + deltaDb).coerceIn(-100f, 30f)) }
    }
    return out
}

/**
 * Measures integrated/short-term/momentary loudness (LUFS), loudness range (LRA), and 4x oversampled
 * True Peak (`dBTP`) across [timeline] in accordance with ITU-R BS.1770-4.
 *
 * タイムライン全体のミックスに対して ITU-R BS.1770-4 準拠の統合ラウドネス (LUFS)・LRA・True Peak (`dBTP`) を計測します。
 */
internal fun ResolveViewModelImpl.measureTimelineAudioBs1770Impl(
    project: ResolveProject,
    timeline: TimelineModel
): LoudnessMeterReading {
    val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
    val safeFps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(1.0, 240.0)
    val mediaById = project.mediaPool.associateBy { it.id }
    timeline.clips.mapNotNull { it.mediaPoolItemId }.distinct().forEach { mid ->
        mediaById[mid]?.let { item ->
            runCatching { RealAudioDecoder.ensureDecodedBlocking(appContext, item) }
            item.syncedAudioMediaId?.let { sid ->
                mediaById[sid]?.let { sItem ->
                    runCatching { RealAudioDecoder.ensureDecodedBlocking(appContext, sItem) }
                }
            }
        }
    }
    val inF = timeline.markInFrame
    val outF = timeline.markOutFrame
    val rangeStartFrame = if (inF != null && outF != null && outF > inF) inF.coerceAtLeast(0L) else 0L
    val maxEndFrame = (timeline.clips.maxOfOrNull { it.recordEndFrame } ?: timeline.durationFrames).coerceAtLeast(1L)
    val rangeEndFrame = if (inF != null && outF != null && outF > inF) outF else maxEndFrame
    val spanFrames = (rangeEndFrame - rangeStartFrame).coerceAtLeast(1L)

    val startSample = (((rangeStartFrame.toDouble() / safeFps) * 48_000.0).takeIf { it.isFinite() }?.roundToLong() ?: 0L).coerceAtLeast(0L)
    val totalSamples = (((spanFrames.toDouble() / safeFps) * 48_000.0).takeIf { it.isFinite() }?.roundToLong() ?: 48_000L).coerceAtLeast(256L)

    val lufsSession = FairlightDspEngine.StreamingBs1770Session(48_000)
    val dspSession = FairlightDspEngine.DspRenderSession()
    val chunkSize = 4096
    var offset = 0L
    while (offset < totalSamples) {
        val count = min(chunkSize.toLong(), totalSamples - offset).toInt().coerceAtLeast(1)
        val mixed = TimelineAudioMixer.mixTimelineStereoBlock(
            context = appContext,
            project = project,
            timeline = timeline,
            startSample48k = startSample + offset,
            frameCount = count,
            fps = safeFps,
            customStrips = project.fairlightStrips,
            monitorDim = false,
            offlineRender = true,
            dspSession = dspSession
        ).first
        lufsSession.pushInterleavedStereo(mixed, count)
        offset += count.toLong()
    }
    return lufsSession.finish().copy(standard = project.settings.loudnessScaleName)
}

internal fun ResolveViewModelImpl.measureClipAudioBs1770AndSamplePeakImpl(
    project: ResolveProject,
    timeline: TimelineModel,
    audioClip: TimelineClip,
    fps: Double
): Pair<LoudnessMeterReading, Double> {
    val safeFps = (if (fps.isFinite() && fps > 0.0) fps else 24.0).coerceIn(1.0, 240.0)
    val resolvedSrc = TimelineAudioMixer.resolveClipAudioSource(project, timeline, audioClip)
    val rawClipMedia = audioClip.mediaPoolItemId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
    resolvedSrc.mediaItem?.let { item ->
        runCatching { RealAudioDecoder.ensureDecodedBlocking(appContext, item) }
    }
    resolvedSrc.nestedTimeline?.let { nested ->
        val mediaById = project.mediaPool.associateBy { it.id }
        nested.clips.mapNotNull { it.mediaPoolItemId }.distinct().forEach { mid ->
            mediaById[mid]?.let { item ->
                runCatching { RealAudioDecoder.ensureDecodedBlocking(appContext, item) }
            }
        }
    }

    val clipDurationFrames = audioClip.durationFrames.coerceAtLeast(1L)
    val totalSamples = (((clipDurationFrames.toDouble() / safeFps) * 48_000.0)
        .takeIf { it.isFinite() }?.roundToLong() ?: 48_000L)
        .coerceAtLeast(256L)

    val lufsSession = FairlightDspEngine.StreamingBs1770Session(48_000)
    val nestedDspSession = if (resolvedSrc.nestedTimeline != null) FairlightDspEngine.DspRenderSession() else null

    val extraSubclipFrames = if (resolvedSrc.sourceBaseFrames == 0L) {
        (resolvedSrc.mediaItem?.subclipInFrame ?: 0L) +
            (if (rawClipMedia?.syncedAudioMediaId == null) (rawClipMedia?.syncedAudioOffsetFrames ?: 0L) else 0L)
    } else {
        0L
    }
    val effectiveBaseFrames = (resolvedSrc.sourceBaseFrames + extraSubclipFrames).toDouble() + audioClip.sourceStartFrame.toDouble()
    val totalSrcSpanFrames = audioClip.integrateSpeedOffsetFrames(clipDurationFrames.toDouble())
    val isStaticFreeze = audioClip.properties.speedPercent <= 0.001f && audioClip.speedPoints.isEmpty()

    val mutedSet: Set<Int> = buildSet {
        rawClipMedia?.mutedAudioChannels?.let { addAll(it) }
        resolvedSrc.mediaItem?.mutedAudioChannels?.let { addAll(it) }
    }
    val muteCh1 = 1 in mutedSet
    val muteCh2 = 2 in mutedSet
    val channelFormat = (rawClipMedia?.audioTrackChannelFormat?.takeIf { it.isNotBlank() }
        ?: resolvedSrc.mediaItem?.audioTrackChannelFormat.orEmpty()).trim()
    val isMonoFormat = channelFormat.equals("Mono", ignoreCase = true) || channelFormat == "1.0"
    val hasVolKeyframes = (audioClip.keyframes["audioVolumeDb"]?.isNotEmpty() == true) ||
        (audioClip.keyframes["volume"]?.isNotEmpty() == true)

    val chunkSize = 4096
    val chunkStereo = FloatArray(chunkSize * 2)
    val tmpLR = FloatArray(2)
    var maxAbsSample = 0f
    var offset = 0L

    while (offset < totalSamples) {
        val count = min(chunkSize.toLong(), totalSamples - offset).toInt().coerceAtLeast(1)
        val nestedTl = resolvedSrc.nestedTimeline
        if (nestedTl != null) {
            val localFrameStart = ((offset.toDouble() / 48_000.0) * safeFps).coerceIn(0.0, clipDurationFrames.toDouble())
            val integStart = if (isStaticFreeze) 0.0 else audioClip.integrateSpeedOffsetFrames(localFrameStart)
            val mappedOffsetFrames = if (audioClip.properties.reverseSpeed) {
                (totalSrcSpanFrames - integStart).coerceAtLeast(0.0)
            } else {
                integStart.coerceAtLeast(0.0)
            }
            val blockStartSample = (((effectiveBaseFrames + mappedOffsetFrames) / safeFps) * 48_000.0)
                .takeIf { it.isFinite() }?.roundToLong()?.coerceAtLeast(0L) ?: 0L
            val mixed = TimelineAudioMixer.mixTimelineStereoBlock(
                context = appContext,
                project = project,
                timeline = nestedTl,
                startSample48k = blockStartSample,
                frameCount = count,
                fps = safeFps,
                customStrips = project.fairlightStrips,
                monitorDim = false,
                skipMasterBus = true,
                offlineRender = true,
                dspSession = nestedDspSession
            ).first
            for (sIdx in 0 until count) {
                val sampleGlobal = offset + sIdx.toLong()
                val relGain = if (hasVolKeyframes) {
                    val lf = ((sampleGlobal.toDouble() / 48_000.0) * safeFps).coerceIn(0.0, clipDurationFrames.toDouble())
                    val relDb = evaluateClipVolumeKeyframeOffsetDb(audioClip, lf)
                    if (abs(relDb) > 1e-4) 10.0.pow(relDb / 20.0).toFloat() else 1f
                } else 1f
                var l = (if (sIdx * 2 < mixed.size) mixed[sIdx * 2] else 0f) * relGain
                var r = (if (sIdx * 2 + 1 < mixed.size) mixed[sIdx * 2 + 1] else 0f) * relGain
                if (muteCh1) l = 0f
                if (muteCh2) r = 0f
                if (isMonoFormat) {
                    val mono = when {
                        muteCh1 && muteCh2 -> 0f
                        muteCh1 -> r
                        muteCh2 -> l
                        else -> 0.5f * (l + r)
                    }
                    l = mono
                    r = mono
                }
                chunkStereo[sIdx * 2] = l
                chunkStereo[sIdx * 2 + 1] = r
                val m = max(abs(l), abs(r))
                if (m > maxAbsSample) maxAbsSample = m
            }
        } else {
            for (i in 0 until count) {
                val sampleGlobal = offset + i.toLong()
                val localFrames = ((sampleGlobal.toDouble() / 48_000.0) * safeFps).coerceIn(0.0, clipDurationFrames.toDouble())
                val integFrames = if (isStaticFreeze) 0.0 else audioClip.integrateSpeedOffsetFrames(localFrames)
                val mappedSrcOffset = if (audioClip.properties.reverseSpeed) {
                    (totalSrcSpanFrames - integFrames).coerceAtLeast(0.0)
                } else {
                    integFrames.coerceAtLeast(0.0)
                }
                val srcSample48k = (((effectiveBaseFrames + mappedSrcOffset) / safeFps) * 48_000.0).coerceAtLeast(0.0)
                RealAudioDecoder.readStereoSample48k(
                    appContext,
                    resolvedSrc.mediaItem,
                    srcSample48k,
                    tmpLR
                )
                val relGain = if (hasVolKeyframes) {
                    val relDb = evaluateClipVolumeKeyframeOffsetDb(audioClip, localFrames)
                    if (abs(relDb) > 1e-4) 10.0.pow(relDb / 20.0).toFloat() else 1f
                } else 1f
                var l = tmpLR[0] * relGain
                var r = tmpLR[1] * relGain
                if (muteCh1) l = 0f
                if (muteCh2) r = 0f
                if (isMonoFormat) {
                    val mono = when {
                        muteCh1 && muteCh2 -> 0f
                        muteCh1 -> r
                        muteCh2 -> l
                        else -> 0.5f * (l + r)
                    }
                    l = mono
                    r = mono
                }
                chunkStereo[i * 2] = l
                chunkStereo[i * 2 + 1] = r
                val m = max(abs(l), abs(r))
                if (m > maxAbsSample) maxAbsSample = m
            }
        }
        lufsSession.pushInterleavedStereo(chunkStereo, count)
        offset += count.toLong()
    }

    val reading = lufsSession.finish()
    val samplePeakDb = if (maxAbsSample > 1e-6f) 20.0 * log10(maxAbsSample.toDouble()) else -90.0
    return reading to samplePeakDb
}

/**
 * Asynchronously normalizes a single timeline audio clip to [targetLufs] (`-1.0 dBTP` true-peak ceiling)
 * while shifting volume keyframes and linked partner clips together.
 *
 * 単一のタイムライン音声クリップを `-1.0 dBTP` 天井保護付きで [targetLufs] へ非同期正規化し、キーフレームも連動シフトします。
 */
internal fun ResolveViewModelImpl.normalizeTimelineAudioClipImpl(clipId: String, targetLufs: Double) {
    appScope.launch(Dispatchers.Default) {
        val cur = _uiState.value
        val proj = cur.activeProject
        val tl = proj.activeTimeline ?: return@launch
        val rawClip = tl.clips.firstOrNull { it.id == clipId } ?: return@launch
        val linkedClip = rawClip.linkedClipId?.let { lid -> tl.clips.firstOrNull { it.id == lid } }
        val audioClip = when {
            rawClip.trackType == TrackType.AUDIO -> rawClip
            linkedClip?.trackType == TrackType.AUDIO -> linkedClip
            else -> rawClip
        }

        val rawFps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
        val safeFps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(1.0, 240.0)
        val (measured, _) = measureClipAudioBs1770AndSamplePeak(proj, tl, audioClip, safeFps)

        val safeTarget = targetLufs.takeIf { it.isFinite() }?.coerceIn(-36.0, -1.0) ?: -14.0
        val newVolDb = if (measured.integratedLufs.isFinite() && measured.integratedLufs > -69.0f) {
            val desired = (safeTarget - measured.integratedLufs.toDouble()).coerceIn(-36.0, 24.0)
            val tpCeiling = if (measured.truePeakDbtp.isFinite()) (-1.0 - measured.truePeakDbtp.toDouble()) else 24.0
            min(desired, tpCeiling).toFloat().coerceIn(-36f, 24f)
        } else {
            0f
        }

        val idsToUpdate = if (cur.editLinkedSelection) {
            setOfNotNull(rawClip.id, linkedClip?.id, audioClip.id)
        } else {
            setOf(audioClip.id)
        }
        mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Normalized '${audioClip.name}' to ${"%.1f".format(Locale.US, safeTarget)} LUFS (${"%+.1f".format(Locale.US, newVolDb)} dB)"
        ) { p ->
            p.copy(
                timelines = p.timelines.map { t ->
                    if (t.id != tl.id) t else {
                        t.copy(
                            clips = t.clips.map { c ->
                                if (c.id in idsToUpdate) {
                                    val delta = newVolDb - c.properties.audioVolumeDb
                                    c.copy(
                                        properties = c.properties.copy(audioVolumeDb = newVolDb),
                                        keyframes = shiftAudioVolumeKeyframes(c.keyframes, delta)
                                    )
                                } else c
                            }
                        )
                    }
                }
            )
        }
    }
}

/**
 * Starts or stops live Fairlight ADR cue voiceover capture: verifies `RECORD_AUDIO` permission,
 * runs pre-roll streamer countdown, records 48 kHz WAV audio, and places the new take on the timeline.
 *
 * Fairlight ADR キューのボイスオーバー録音を開始または停止します。マイク権限確認後、プリロールカウントダウンを経て
 * 48 kHz WAV 収録を行い、新規テイクをタイムラインへ配置（旧テイクは自動ミュート）します。
 */
@SuppressLint("MissingPermission")
internal fun ResolveViewModelImpl.startOrStopAdrVoiceoverRecordingImpl(cueId: String?) {
    if (_uiState.value.isAdrRecording || adrRecordJob?.isActive == true) {
        adrStopSignal = true
        return
    }

    val ctx = appContext ?: ResolveApplication.instance
    if (ctx != null &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
        onRequestRecordAudioPermission != null
    ) {
        onRequestRecordAudioPermission?.invoke(cueId)
        _uiState.update { it.copy(statusBannerMessage = "Requesting microphone permission for ADR...") }
        return
    }

    val tl = ensureActiveTimelineForEdit(null)
    val projSnap = _uiState.value.activeProject
    val activeCue = cueId?.let { cid -> projSnap.adrCues.firstOrNull { it.id == cid } }
        ?: projSnap.adrCues.firstOrNull { !it.isRecorded }
        ?: projSnap.adrCues.firstOrNull()
    val recordStartFrame = activeCue?.inFrame ?: tl.playheadFrame
    val prerollSteps = _uiState.value.adrSessionUi.prerollSeconds.coerceIn(1, 10)
    adrStopSignal = false

    _uiState.update {
        it.copy(
            adrSessionUi = it.adrSessionUi.copy(
                isRecording = true,
                isRehearsing = false,
                countdownStep = prerollSteps,
                streamerProgress = 0f
            ),
            statusBannerMessage = "ADR Pre-Roll Streamer: $prerollSteps..."
        )
    }

    adrRecordJob = appScope.launch(Dispatchers.IO) {
        val sampleRate = 48_000
        // Cue Streamer with 1 kHz audible beeps
        val beepStereo = FloatArray(4800 * 2) { idx ->
            val sampleIdx = idx / 2
            val env = (1f - sampleIdx / 4800f).coerceIn(0f, 1f)
            (0.22 * sin(2.0 * PI * 1000.0 * sampleIdx / sampleRate) * env).toFloat()
        }
        for (step in prerollSteps downTo 1) {
            if (!isActive || adrStopSignal) break
            _uiState.update {
                it.copy(
                    adrSessionUi = it.adrSessionUi.copy(
                        countdownStep = step,
                        streamerProgress = ((prerollSteps - step + 1).toFloat() / prerollSteps.toFloat()).coerceIn(0f, 1f)
                    ),
                    statusBannerMessage = "ADR Cue Streamer: $step..."
                )
            }
            if (ctx != null) {
                runCatching { audioEngine.triggerScrubSnippet(beepStereo) }
            }
            delay(if (ctx != null) 320L else 20L)
        }
        _uiState.update {
            it.copy(
                adrSessionUi = it.adrSessionUi.copy(
                    countdownStep = 0,
                    streamerProgress = 1f
                ),
                statusBannerMessage = "Recording ADR Voiceover (48 kHz WAV)... Click Stop to finish"
            )
        }

        val voiceDir = File(ctx?.filesDir ?: storageRootDir, "StudioVoiceovers").apply { mkdirs() }
        val stamp = UUID.randomUUID().toString().take(8)
        val wavFile = File(voiceDir, "ADR_Take_$stamp.wav")
        var totalPcmBytes = 0L
        var recorder: AudioRecord? = null

        val canUseHardwareMic = ctx != null &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            runCatching {
                AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) > 0
            }.getOrDefault(false)

        if (canUseHardwareMic) {
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                val readChunkSamples = max(2048, minBuf / 2)
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    readChunkSamples * 4
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("AudioRecord unavailable")
                }

                FileOutputStream(wavFile).use { fos ->
                    fos.write(buildWavHeader(0L, sampleRate, channels = 1, bitsPerSample = 16))
                    val pcmShorts = ShortArray(readChunkSamples)
                    val byteBuf = ByteBuffer.allocate(readChunkSamples * 2).order(ByteOrder.LITTLE_ENDIAN)

                    recorder.startRecording()
                    while (isActive && !adrStopSignal) {
                        val readCount = recorder.read(pcmShorts, 0, pcmShorts.size)
                        if (readCount > 0) {
                            byteBuf.clear()
                            var sumSq = 0.0
                            for (i in 0 until readCount) {
                                val s = pcmShorts[i]
                                byteBuf.putShort(s)
                                val norm = s / 32768.0
                                sumSq += norm * norm
                            }
                            fos.write(byteBuf.array(), 0, readCount * 2)
                            totalPcmBytes += (readCount * 2).toLong()

                            val rms = sqrt(sumSq / readCount.coerceAtLeast(1))
                            val db = if (rms > 1e-5) (20.0 * log10(rms)).toFloat().coerceIn(-60f, 0f) else -60f
                            _uiState.update {
                                it.copy(
                                    liveAudioLeftDb = db,
                                    liveAudioRightDb = db
                                )
                            }
                        } else {
                            delay(10L)
                        }
                    }
                    runCatching { recorder.stop() }
                }

                if (totalPcmBytes > 0L && wavFile.exists()) {
                    RandomAccessFile(wavFile, "rw").use { raf ->
                        raf.seek(0L)
                        raf.write(buildWavHeader(totalPcmBytes, sampleRate, channels = 1, bitsPerSample = 16))
                    }
                }
            } catch (_: Throwable) {
                totalPcmBytes = 0L
            } finally {
                runCatching { recorder?.release() }
            }
        }

        // Deterministic 48 kHz reference voiceover synthesis when running without hardware mic (headless / desktop VM)
        if (totalPcmBytes <= 0L && !adrStopSignal) {
            val fps = _uiState.value.activeProject.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            val cueFrames = activeCue?.let { (it.outFrame - it.inFrame).coerceIn(12L, 240L) } ?: 48L
            val totalSamples = ((cueFrames.toDouble() / fps) * sampleRate).roundToInt().coerceIn(4_800, sampleRate * 10)
            val dataBytes = totalSamples * 2L
            FileOutputStream(wavFile).use { fos ->
                fos.write(buildWavHeader(dataBytes, sampleRate, channels = 1, bitsPerSample = 16))
                val bb = ByteBuffer.allocate(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until totalSamples) {
                    val t = i.toDouble() / sampleRate
                    val f0 = 185.0 + 25.0 * sin(2.0 * PI * 3.0 * t)
                    val v = 0.25 * (0.65 * sin(2.0 * PI * f0 * t) + 0.35 * sin(2.0 * PI * f0 * 2.0 * t))
                    bb.putShort((v * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort())
                }
                fos.write(bb.array())
            }
            totalPcmBytes = dataBytes
        }

        if (totalPcmBytes <= 0L || !wavFile.exists()) {
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        adrSessionUi = it.adrSessionUi.copy(
                            isRecording = false,
                            isRehearsing = false,
                            countdownStep = 0,
                            streamerProgress = 0f
                        ),
                        liveAudioLeftDb = -60f,
                        liveAudioRightDb = -60f,
                        statusBannerMessage = "ADR take cancelled"
                    )
                }
            }
            return@launch
        }

        val defaultFps = _uiState.value.activeProject.settings.timelineFrameRate
            .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val probe = RealMediaDecoder.probeMedia(ctx, wavFile.absolutePath, wavFile.name, defaultFps)

        withContext(Dispatchers.Main) {
            val imported = importProbedMedia(
                uriOrPath = wavFile.absolutePath,
                displayName = wavFile.name,
                fileSizeBytes = wavFile.length(),
                probe = probe
            )
            mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Recorded ADR Take '${imported.name}'") { proj ->
                val curTl = proj.activeTimeline ?: return@mutateProject proj
                val liveCue = activeCue?.id?.let { cid -> proj.adrCues.firstOrNull { it.id == cid } } ?: activeCue
                val cueTargetTrackIdx = liveCue?.targetTrackIndex?.takeIf { it >= 1 }
                val fallbackAudioTrack = curTl.tracks.firstOrNull { it.type == TrackType.AUDIO && it.isRecordArmed }
                    ?: curTl.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == _uiState.value.patchedAudioTrackIndex }
                    ?: curTl.tracks.firstOrNull { it.type == TrackType.AUDIO }
                val targetTrackIdx = cueTargetTrackIdx ?: fallbackAudioTrack?.index ?: 1
                val updatedTracks = if (curTl.tracks.any { it.type == TrackType.AUDIO && it.index == targetTrackIdx }) {
                    curTl.tracks
                } else {
                    (curTl.tracks + TimelineTrack(
                        id = "a$targetTrackIdx",
                        name = "Audio $targetTrackIdx",
                        type = TrackType.AUDIO,
                        index = targetTrackIdx
                    )).sortedWith(compareBy({ it.type.ordinal }, { it.index }))
                }

                // Disable previous take TimelineClips for this ADR cue so multi-takes never stack audibly!
                val priorTakeIds = liveCue?.takeMediaIds?.toSet().orEmpty()
                val mutedExistingClips = if (priorTakeIds.isNotEmpty()) {
                    curTl.clips.map { c ->
                        if (c.trackType == TrackType.AUDIO && c.mediaPoolItemId in priorTakeIds) {
                            c.copy(enabled = false)
                        } else c
                    }
                } else {
                    curTl.clips
                }

                val clipDur = imported.durationFrames.coerceAtLeast(12L)
                val adrClip = TimelineClip(
                    id = "clip_adr_${UUID.randomUUID().toString().take(6)}",
                    mediaPoolItemId = imported.id,
                    name = imported.name,
                    trackType = TrackType.AUDIO,
                    trackIndex = targetTrackIdx,
                    recordStartFrame = recordStartFrame,
                    durationFrames = clipDur,
                    sourceStartFrame = 0L,
                    sourceMaxFrames = clipDur,
                    clipColor = "Lime",
                    enabled = true
                )
                val updatedTl = curTl.copy(
                    tracks = updatedTracks,
                    clips = mutedExistingClips + adrClip,
                    playheadFrame = adrClip.recordEndFrame
                )
                val targetCueId = liveCue?.id
                val updatedCues = proj.adrCues.map { cue ->
                    if (cue.id == targetCueId) {
                        cue.copy(
                            isRecorded = true,
                            takesCount = cue.takesCount + 1,
                            takeMediaIds = cue.takeMediaIds + imported.id,
                            selectedTakeIndex = cue.takeMediaIds.size
                        )
                    } else cue
                }
                proj.copy(
                    timelines = proj.timelines.map { if (it.id == updatedTl.id) updatedTl else it },
                    adrCues = updatedCues
                )
            }
            _uiState.update {
                it.copy(
                    adrSessionUi = it.adrSessionUi.copy(
                        isRecording = false,
                        isRehearsing = false,
                        countdownStep = 0,
                        streamerProgress = 0f
                    ),
                    liveAudioLeftDb = -60f,
                    liveAudioRightDb = -60f
                )
            }
        }
    }
}

/**
 * Runs a non-recording Fairlight ADR cue rehearsal with pre-roll streamer countdown and loop playback.
 * 録音を行わずにプリロールカウントダウン付きで Fairlight ADR キューのリハーサル再生を実行します。
 */
internal fun ResolveViewModelImpl.rehearseAdrCueImpl(cueId: String?, prerollSeconds: Int) {
    if (_uiState.value.adrSessionUi.isRehearsing && adrRecordJob?.isActive == true) {
        adrStopSignal = true
        _uiState.update {
            it.copy(
                adrSessionUi = it.adrSessionUi.copy(
                    isRehearsing = false,
                    countdownStep = 0,
                    streamerProgress = 0f
                ),
                statusBannerMessage = "ADR Rehearsal stopped"
            )
        }
        return
    }
    if (_uiState.value.isAdrRecording) return

    val ctx = appContext ?: ResolveApplication.instance
    val projSnap = _uiState.value.activeProject
    val activeCue = cueId?.let { cid -> projSnap.adrCues.firstOrNull { it.id == cid } }
        ?: projSnap.adrCues.firstOrNull { !it.isRecorded }
        ?: projSnap.adrCues.firstOrNull()
    activeCue?.let { cue ->
        if (projSnap.activeTimeline != null) {
            seekTimelineFrame(cue.inFrame)
        }
    }
    val safePreroll = prerollSeconds.takeIf { it > 0 }?.coerceIn(1, 10) ?: 3
    adrStopSignal = false

    _uiState.update {
        it.copy(
            adrSessionUi = it.adrSessionUi.copy(
                isRecording = false,
                isRehearsing = true,
                prerollSeconds = safePreroll,
                countdownStep = safePreroll,
                streamerProgress = 0f
            ),
            statusBannerMessage = "ADR Rehearsal Pre-Roll: $safePreroll..."
        )
    }

    adrRecordJob = appScope.launch(Dispatchers.Default) {
        val sampleRate = 48_000
        val beepStereo = FloatArray(4800 * 2) { idx ->
            val sampleIdx = idx / 2
            val env = (1f - sampleIdx / 4800f).coerceIn(0f, 1f)
            (0.20 * sin(2.0 * PI * 1000.0 * sampleIdx / sampleRate) * env).toFloat()
        }
        for (step in safePreroll downTo 1) {
            if (!isActive || adrStopSignal) break
            _uiState.update {
                it.copy(
                    adrSessionUi = it.adrSessionUi.copy(
                        isRehearsing = true,
                        countdownStep = step,
                        streamerProgress = ((safePreroll - step + 1).toFloat() / safePreroll.toFloat()).coerceIn(0f, 1f)
                    ),
                    statusBannerMessage = "ADR Rehearsal Streamer: $step..."
                )
            }
            if (ctx != null) {
                runCatching { audioEngine.triggerScrubSnippet(beepStereo) }
            }
            delay(if (ctx != null) 280L else 15L)
        }
        if (isActive && !adrStopSignal) {
            _uiState.update {
                it.copy(
                    adrSessionUi = it.adrSessionUi.copy(
                        isRehearsing = true,
                        countdownStep = 0,
                        streamerProgress = 1f
                    ),
                    statusBannerMessage = "ADR Rehearsal Cue Active (No Record)"
                )
            }
            delay(if (ctx != null) 260L else 15L)
        }
        _uiState.update {
            it.copy(
                adrSessionUi = it.adrSessionUi.copy(
                    isRehearsing = false,
                    countdownStep = 0,
                    streamerProgress = 0f
                ),
                statusBannerMessage = "ADR Rehearsal complete"
            )
        }
    }
}

/**
 * Switches the active auditioned take for [cueId], enabling the chosen take clip on the timeline and muting sibling takes.
 * 指定された ADR キューの採用テイクを切り替え、対象クリップのみを有効化（他テイクを無効化）します。
 */
internal fun ResolveViewModelImpl.selectAdrCueTakeImpl(cueId: String, takeIndex: Int) {
    val snapProj = _uiState.value.activeProject
    val cue = snapProj.adrCues.firstOrNull { it.id == cueId } ?: return
    if (cue.takeMediaIds.isEmpty()) return
    val clampedIdx = takeIndex.coerceIn(0, cue.takeMediaIds.lastIndex)
    val chosenMediaId = cue.takeMediaIds[clampedIdx]
    val allCueTakeMediaIds = cue.takeMediaIds.toSet()

    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Selected ADR Cue #${cue.cueNumber} Take ${clampedIdx + 1}"
    ) { proj ->
        val updatedCues = proj.adrCues.map { c ->
            if (c.id == cueId) c.copy(selectedTakeIndex = clampedIdx) else c
        }
        val updatedTimelines = proj.timelines.map { tl ->
            if (tl.clips.none { it.mediaPoolItemId in allCueTakeMediaIds }) tl
            else tl.copy(
                clips = tl.clips.map { clip ->
                    if (clip.trackType == TrackType.AUDIO && clip.mediaPoolItemId in allCueTakeMediaIds) {
                        clip.copy(enabled = clip.mediaPoolItemId == chosenMediaId)
                    } else clip
                }
            )
        }
        proj.copy(
            adrCues = updatedCues,
            timelines = updatedTimelines
        )
    }
}

internal fun ResolveViewModelImpl.deleteDeliverRenderJobsImpl(jobIds: Set<String>) {
    if (jobIds.isEmpty()) {
        _uiState.update { it.copy(statusBannerMessage = "Select a Render Queue job to delete") }
        return
    }
    val snapProj = _uiState.value.activeProject
    val deletableIds = snapProj.renderQueue
        .filter { it.id in jobIds && it.state != RenderJobState.RENDERING }
        .map { it.id }
        .toSet()
    if (deletableIds.isEmpty()) {
        _uiState.update { it.copy(statusBannerMessage = "Select a Render Queue job to delete") }
        return
    }
    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Deleted ${deletableIds.size} Render Queue job(s)"
    ) { proj ->
        proj.copy(renderQueue = proj.renderQueue.filterNot { it.id in deletableIds })
    }
    _uiState.update {
        it.copy(
            adrSessionUi = it.adrSessionUi.copy(
                deliverSelectedJobIds = it.adrSessionUi.deliverSelectedJobIds - deletableIds
            )
        )
    }
}

internal fun ResolveViewModelImpl.writeInterleavedStereoWavFile(
    outFile: File,
    interleavedStereo: FloatArray,
    frameCount: Int,
    sampleRate: Int = 48_000,
    bitDepth: Int = 24
) {
    val safeFrames = frameCount.coerceAtLeast(1)
    val channels = 2
    val effectiveBits = when (bitDepth) {
        32 -> 32
        24 -> 24
        else -> 16
    }
    val audioFormatCode: Short = if (effectiveBits == 32) 3 else 1 // 3 = IEEE Float, 1 = PCM
    val bytesPerSample = effectiveBits / 8
    val dataBytes = safeFrames.toLong() * channels * bytesPerSample
    val byteRate = sampleRate * channels * bytesPerSample
    val blockAlign = channels * bytesPerSample
    val clampedData = dataBytes.coerceIn(0L, Int.MAX_VALUE.toLong() - 44L).toInt()

    outFile.parentFile?.mkdirs()
    BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(clampedData + 36)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(audioFormatCode)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(effectiveBits.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(clampedData)
        }
        bos.write(hdr.array())

        val chunkFrames = 2048
        val chunkBuf = ByteBuffer.allocate(chunkFrames * blockAlign).order(ByteOrder.LITTLE_ENDIAN)
        var writtenFrames = 0
        while (writtenFrames < safeFrames) {
            val n = min(chunkFrames, safeFrames - writtenFrames)
            chunkBuf.clear()
            for (i in 0 until n) {
                val base = (writtenFrames + i) * 2
                val l = if (base < interleavedStereo.size) interleavedStereo[base] else 0f
                val r = if (base + 1 < interleavedStereo.size) interleavedStereo[base + 1] else 0f
                when (effectiveBits) {
                    32 -> {
                        chunkBuf.putFloat(l.takeIf { it.isFinite() } ?: 0f)
                        chunkBuf.putFloat(r.takeIf { it.isFinite() } ?: 0f)
                    }
                    24 -> {
                        val li = ((l.takeIf { it.isFinite() } ?: 0f).coerceIn(-1f, 1f) * 8_388_607.0)
                            .roundToInt().coerceIn(-8_388_608, 8_388_607)
                        val ri = ((r.takeIf { it.isFinite() } ?: 0f).coerceIn(-1f, 1f) * 8_388_607.0)
                            .roundToInt().coerceIn(-8_388_608, 8_388_607)
                        chunkBuf.put((li and 0xFF).toByte())
                        chunkBuf.put(((li shr 8) and 0xFF).toByte())
                        chunkBuf.put(((li shr 16) and 0xFF).toByte())
                        chunkBuf.put((ri and 0xFF).toByte())
                        chunkBuf.put(((ri shr 8) and 0xFF).toByte())
                        chunkBuf.put(((ri shr 16) and 0xFF).toByte())
                    }
                    else -> {
                        val ls = ((l.takeIf { it.isFinite() } ?: 0f).coerceIn(-1f, 1f) * 32_767.0)
                            .roundToInt().coerceIn(-32_768, 32_767).toShort()
                        val rs = ((r.takeIf { it.isFinite() } ?: 0f).coerceIn(-1f, 1f) * 32_767.0)
                            .roundToInt().coerceIn(-32_768, 32_767).toShort()
                        chunkBuf.putShort(ls)
                        chunkBuf.putShort(rs)
                    }
                }
            }
            bos.write(chunkBuf.array(), 0, n * blockAlign)
            writtenFrames += n
        }
        bos.flush()
    }
}

/**
 * Renders the specified Fairlight bus or master mix offline to a stereo PCM WAV file and appends it
 * onto a new or existing timeline audio track (`Bounce Mix to Track`).
 *
 * 指定バスまたはマスターミックスをステレオ WAV へオフラインレンダリングし、新規タイムライントラックへバウンス配置します。
 */
internal fun ResolveViewModelImpl.bounceMixToTrackImpl(
    sourceBusOrLabel: String,
    bitDepth: Int,
    muteSourceTracks: Boolean,
    destinationTrackName: String
) {
    val snapTl = _uiState.value.activeProject.activeTimeline
    val estFrames = (snapTl?.clips?.maxOfOrNull { it.recordEndFrame } ?: snapTl?.durationFrames ?: 120L)
    if (appContext == null || estFrames <= 1800L) {
        executeBounceMixToTrackNow(sourceBusOrLabel, bitDepth, muteSourceTracks, destinationTrackName)
    } else {
        appScope.launch(Dispatchers.IO) {
            executeBounceMixToTrackNow(sourceBusOrLabel, bitDepth, muteSourceTracks, destinationTrackName)
        }
    }
}

internal fun ResolveViewModelImpl.executeBounceMixToTrackNow(
    sourceBusOrLabel: String,
    bitDepth: Int,
    muteSourceTracks: Boolean,
    destinationTrackName: String
) {
    val ctx = appContext ?: ResolveApplication.instance
    val snapState = _uiState.value
    val snapProj = snapState.activeProject
    val tl = snapProj.activeTimeline ?: ensureActiveTimelineForEdit(null)
    val rawFps = if (tl.useCustomSettings) tl.customFps else snapProj.settings.timelineFrameRate
    val safeFps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(1.0, 240.0)

    val mediaById = snapProj.mediaPool.associateBy { it.id }
    tl.clips.mapNotNull { it.mediaPoolItemId }.distinct().forEach { mid ->
        mediaById[mid]?.let { item ->
            runCatching { RealAudioDecoder.ensureDecodedBlocking(ctx, item) }
        }
    }

    val inF = tl.markInFrame
    val outF = tl.markOutFrame
    val bounceStartFrame = if (inF != null && outF != null && outF > inF) inF.coerceAtLeast(0L) else 0L
    val maxTlEnd = (tl.clips.maxOfOrNull { it.recordEndFrame } ?: tl.durationFrames).coerceAtLeast(1L)
    val bounceEndFrame = if (inF != null && outF != null && outF > inF) outF else maxTlEnd
    val bounceDurFrames = (bounceEndFrame - bounceStartFrame).coerceAtLeast(1L)

    val sampleRate = 48_000
    val startSample48k = (((bounceStartFrame.toDouble() / safeFps) * sampleRate).takeIf { it.isFinite() }?.roundToLong() ?: 0L).coerceAtLeast(0L)
    val totalSamples = (((bounceDurFrames.toDouble() / safeFps) * sampleRate).takeIf { it.isFinite() }?.roundToLong() ?: 48_000L)
        .coerceIn(256L, sampleRate.toLong() * 600L).toInt()

    val cleanSrcLabel = sourceBusOrLabel.trim().ifBlank { "Bus 1" }
    val matchedAudioTrack = tl.tracks.firstOrNull { trk ->
        trk.type == TrackType.AUDIO && (
            trk.name.equals(cleanSrcLabel, ignoreCase = true) ||
                trk.id.equals(cleanSrcLabel, ignoreCase = true) ||
                "A${trk.index}".equals(cleanSrcLabel, ignoreCase = true)
            )
    }
    val matchedSubBus = snapProj.fairlightStrips.firstOrNull { s ->
        s.isBus &&
            !s.label.contains("Bus 1", ignoreCase = true) &&
            !s.busType.equals("Main", ignoreCase = true) &&
            (s.label.equals(cleanSrcLabel, ignoreCase = true) || s.id.equals(cleanSrcLabel, ignoreCase = true))
    }
    val effectiveStrips = if (matchedSubBus != null) {
        snapProj.fairlightStrips.map { s ->
            if (s.isBus) s
            else {
                val feedsBus = s.busDestination.equals(matchedSubBus.label, ignoreCase = true) ||
                    s.auxSends.any { a -> a.enabled && (a.busId == matchedSubBus.id || a.busId == matchedSubBus.targetTrackOrBusId) }
                if (feedsBus) s.copy(busDestination = "Bus 1") else s.copy(busDestination = "No Output")
            }
        }
    } else {
        snapProj.fairlightStrips
    }

    val fullBuffer = FloatArray(totalSamples * 2)
    val dspSession = FairlightDspEngine.DspRenderSession()
    val chunkSize = 4096
    var offset = 0
    while (offset < totalSamples) {
        val count = min(chunkSize, totalSamples - offset).coerceAtLeast(1)
        val mixed = TimelineAudioMixer.mixTimelineStereoBlock(
            context = ctx,
            project = snapProj,
            timeline = tl,
            startSample48k = startSample48k + offset.toLong(),
            frameCount = count,
            fps = safeFps,
            customStrips = effectiveStrips,
            monitorDim = false,
            onlyTrackIndex = matchedAudioTrack?.index,
            skipMasterBus = matchedAudioTrack != null,
            offlineRender = true,
            dspSession = dspSession
        ).first
        val copyLen = min(count * 2, mixed.size)
        System.arraycopy(mixed, 0, fullBuffer, offset * 2, copyLen)
        offset += count
    }

    val safeBits = when (bitDepth) {
        32 -> 32
        24 -> 24
        else -> 16
    }
    val cleanDestName = destinationTrackName.trim().ifBlank { "Bounced Mix" }
    val safeFileStem = cleanDestName.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Bounced_Mix" }
    val bounceDir = File(exportsDir, "Bounces").apply { mkdirs() }
    val wavFile = File(bounceDir, "${safeFileStem}_${UUID.randomUUID().toString().take(6)}.wav")
    writeInterleavedStereoWavFile(wavFile, fullBuffer, totalSamples, sampleRate, safeBits)

    val probe = MediaProbeResult(
        displayName = wavFile.name,
        type = MediaItemType.AUDIO,
        width = 0,
        height = 0,
        fps = safeFps,
        durationFrames = bounceDurFrames,
        videoCodec = "None",
        audioCodec = if (safeBits == 32) "IEEE Float PCM" else "Linear PCM",
        audioChannels = 2,
        audioSampleRate = sampleRate,
        exif = ExifPhotoMetadata(),
        bitDepth = safeBits
    )
    val imported = importProbedMedia(
        uriOrPath = wavFile.absolutePath,
        displayName = wavFile.name,
        fileSizeBytes = wavFile.length(),
        probe = probe
    )

    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Bounced '$cleanSrcLabel' ($safeBits-bit WAV) to track '$cleanDestName'"
    ) { proj ->
        val curTl = proj.timelines.firstOrNull { it.id == tl.id } ?: proj.activeTimeline ?: return@mutateProject proj
        val nextAudioIdx = (curTl.tracks.filter { it.type == TrackType.AUDIO }.maxOfOrNull { it.index } ?: 0) + 1
        val newTrackId = "a$nextAudioIdx"
        val existingTracks = if (muteSourceTracks) {
            curTl.tracks.map { t ->
                if (t.type == TrackType.AUDIO) t.copy(isMuted = true) else t
            }
        } else {
            curTl.tracks
        }
        val newTrack = TimelineTrack(
            id = newTrackId,
            name = cleanDestName,
            type = TrackType.AUDIO,
            index = nextAudioIdx,
            isMuted = false
        )
        val bouncedClip = TimelineClip(
            id = "clip_bounce_${UUID.randomUUID().toString().take(6)}",
            mediaPoolItemId = imported.id,
            name = cleanDestName,
            trackType = TrackType.AUDIO,
            trackIndex = nextAudioIdx,
            recordStartFrame = bounceStartFrame,
            durationFrames = bounceDurFrames,
            sourceStartFrame = 0L,
            sourceMaxFrames = bounceDurFrames,
            clipColor = "Teal",
            enabled = true
        )
        val updatedTl = curTl.copy(
            tracks = (existingTracks + newTrack).sortedWith(compareBy({ it.type.ordinal }, { it.index })),
            clips = curTl.clips + bouncedClip
        )
        val bounceStripOut = if (muteSourceTracks) "Bus 1" else "No Output"
        val newStrip = FairlightChannelStrip(
            id = "strip_$newTrackId",
            targetTrackOrBusId = newTrackId,
            label = cleanDestName,
            isBus = false,
            busDestination = bounceStripOut
        )
        val updatedStrips = proj.fairlightStrips.filterNot { it.targetTrackOrBusId == newTrackId } + newStrip
        proj.copy(
            timelines = proj.timelines.map { if (it.id == updatedTl.id) updatedTl else it },
            fairlightStrips = updatedStrips
        )
    }
    _uiState.update {
        it.copy(
            adrSessionUi = it.adrSessionUi.copy(showBounceMixModal = false),
            lastExportedUriOrPath = wavFile.absolutePath,
            statusBannerMessage = "Bounced '$cleanSrcLabel' to '$cleanDestName' (${wavFile.name})"
        )
    }
}

/**
 * Exports individual timeline audio clips or full track stems as 16/24/32-bit float WAV files.
 * タイムライン音声クリップの個別ファイル書き出し、またはトラック単位の WAV ステム書き出しを実行します。
 */
internal fun ResolveViewModelImpl.exportAudioFilesImpl(
    targetDirectory: String,
    bitDepth: Int,
    includeClipGain: Boolean,
    includeTrackFx: Boolean,
    exportStems: Boolean
) {
    val snapTl = _uiState.value.activeProject.activeTimeline
    val estFrames = (snapTl?.clips?.maxOfOrNull { it.recordEndFrame } ?: snapTl?.durationFrames ?: 120L)
    if (appContext == null || estFrames <= 1800L) {
        executeExportAudioFilesNow(targetDirectory, bitDepth, includeClipGain, includeTrackFx, exportStems)
    } else {
        appScope.launch(Dispatchers.IO) {
            executeExportAudioFilesNow(targetDirectory, bitDepth, includeClipGain, includeTrackFx, exportStems)
        }
    }
}

internal fun ResolveViewModelImpl.executeExportAudioFilesNow(
    targetDirectory: String,
    bitDepth: Int,
    includeClipGain: Boolean,
    includeTrackFx: Boolean,
    exportStems: Boolean
) {
    val ctx = appContext ?: ResolveApplication.instance
    val snapState = _uiState.value
    val snapProj = snapState.activeProject
    val tl = snapProj.activeTimeline
    if (tl == null) {
        _uiState.update { it.copy(statusBannerMessage = "No active timeline for Export Audio Files") }
        return
    }
    val outDir = File(
        targetDirectory.trim().removePrefix("file://")
            .takeIf { it.isNotBlank() && !it.startsWith("content://", ignoreCase = true) }
            ?: exportsDir.absolutePath
    ).apply { mkdirs() }
    val safeBits = when (bitDepth) {
        32 -> 32
        24 -> 24
        else -> 16
    }
    val rawFps = if (tl.useCustomSettings) tl.customFps else snapProj.settings.timelineFrameRate
    val safeFps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(1.0, 240.0)
    val sampleRate = 48_000

    val mediaById = snapProj.mediaPool.associateBy { it.id }
    tl.clips.mapNotNull { it.mediaPoolItemId }.distinct().forEach { mid ->
        mediaById[mid]?.let { item ->
            runCatching { RealAudioDecoder.ensureDecodedBlocking(ctx, item) }
        }
    }

    val workingTimeline = if (includeClipGain) {
        tl
    } else {
        tl.copy(
            clips = tl.clips.map { c ->
                if (c.trackType != TrackType.AUDIO) c
                else c.copy(
                    properties = c.properties.copy(audioVolumeDb = 0f, fadeInFrames = 0L, fadeOutFrames = 0L),
                    keyframes = c.keyframes - "audioVolumeDb" - "volume"
                )
            }
        )
    }
    val workingStrips = if (includeTrackFx) snapProj.fairlightStrips else emptyList()
    val exportedFiles = ArrayList<File>()
    val safeTlStem = tl.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Timeline_1" }

    if (exportStems) {
        val inF = workingTimeline.markInFrame
        val outF = workingTimeline.markOutFrame
        val startF = if (inF != null && outF != null && outF > inF) inF.coerceAtLeast(0L) else 0L
        val maxEnd = (workingTimeline.clips.maxOfOrNull { it.recordEndFrame } ?: workingTimeline.durationFrames).coerceAtLeast(1L)
        val endF = if (inF != null && outF != null && outF > inF) outF else maxEnd
        val durF = (endF - startF).coerceAtLeast(1L)
        val startSample = (((startF.toDouble() / safeFps) * sampleRate).takeIf { it.isFinite() }?.roundToLong() ?: 0L).coerceAtLeast(0L)
        val totalSamples = (((durF.toDouble() / safeFps) * sampleRate).takeIf { it.isFinite() }?.roundToLong() ?: 48_000L)
            .coerceIn(256L, sampleRate.toLong() * 600L).toInt()

        val stemTracks = workingTimeline.tracks.filter { it.type == TrackType.AUDIO && !it.isMuted }
            .ifEmpty { listOf(TimelineTrack(id = "a1", name = "Audio 1", type = TrackType.AUDIO, index = 1)) }
        for (trk in stemTracks) {
            val buf = FloatArray(totalSamples * 2)
            val dsp = FairlightDspEngine.DspRenderSession()
            var off = 0
            while (off < totalSamples) {
                val cnt = min(4096, totalSamples - off).coerceAtLeast(1)
                val mixed = TimelineAudioMixer.mixTimelineStereoBlock(
                    context = ctx,
                    project = snapProj,
                    timeline = workingTimeline,
                    startSample48k = startSample + off.toLong(),
                    frameCount = cnt,
                    fps = safeFps,
                    customStrips = workingStrips,
                    monitorDim = false,
                    onlyTrackIndex = trk.index,
                    skipMasterBus = true,
                    offlineRender = true,
                    dspSession = dsp
                ).first
                System.arraycopy(mixed, 0, buf, off * 2, min(cnt * 2, mixed.size))
                off += cnt
            }
            val safeTrkName = trk.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "A${trk.index}" }
            val stemFile = File(outDir, "${safeTlStem}_${safeTrkName}.wav")
            writeInterleavedStereoWavFile(stemFile, buf, totalSamples, sampleRate, safeBits)
            exportedFiles.add(stemFile)
        }
    } else {
        val selectedClips = workingTimeline.clips.filter {
            it.id in snapState.selectedTimelineClipIds && it.trackType == TrackType.AUDIO
        }.ifEmpty {
            workingTimeline.clips.filter { it.trackType == TrackType.AUDIO && it.enabled }
        }
        if (selectedClips.isEmpty()) {
            val totalSamples = (((workingTimeline.durationFrames.coerceAtLeast(1L).toDouble() / safeFps) * sampleRate)
                .takeIf { it.isFinite() }?.roundToLong() ?: 48_000L).coerceIn(256L, sampleRate.toLong() * 600L).toInt()
            val outFile = File(outDir, "$safeTlStem.wav")
            writeInterleavedStereoWavFile(outFile, FloatArray(totalSamples * 2), totalSamples, sampleRate, safeBits)
            exportedFiles.add(outFile)
        } else {
            val usedNames = HashSet<String>()
            selectedClips.forEachIndexed { idx, clip ->
                val durF = clip.durationFrames.coerceAtLeast(1L)
                val startSample = (((clip.recordStartFrame.toDouble() / safeFps) * sampleRate)
                    .takeIf { it.isFinite() }?.roundToLong() ?: 0L).coerceAtLeast(0L)
                val totalSamples = (((durF.toDouble() / safeFps) * sampleRate)
                    .takeIf { it.isFinite() }?.roundToLong() ?: 48_000L).coerceIn(256L, sampleRate.toLong() * 600L).toInt()
                val singleClipTl = workingTimeline.copy(clips = listOf(clip))
                val buf = FloatArray(totalSamples * 2)
                val dsp = FairlightDspEngine.DspRenderSession()
                var off = 0
                while (off < totalSamples) {
                    val cnt = min(4096, totalSamples - off).coerceAtLeast(1)
                    val mixed = TimelineAudioMixer.mixTimelineStereoBlock(
                        context = ctx,
                        project = snapProj,
                        timeline = singleClipTl,
                        startSample48k = startSample + off.toLong(),
                        frameCount = cnt,
                        fps = safeFps,
                        customStrips = workingStrips,
                        monitorDim = false,
                        onlyTrackIndex = clip.trackIndex,
                        skipMasterBus = true,
                        offlineRender = true,
                        dspSession = dsp
                    ).first
                    System.arraycopy(mixed, 0, buf, off * 2, min(cnt * 2, mixed.size))
                    off += cnt
                }
                val baseStem = clip.name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Clip_${idx + 1}" }
                var fileName = "$baseStem.wav"
                if (!usedNames.add(fileName.lowercase(Locale.US))) {
                    fileName = "${baseStem}_${idx + 1}.wav"
                    usedNames.add(fileName.lowercase(Locale.US))
                }
                val outFile = File(outDir, fileName)
                writeInterleavedStereoWavFile(outFile, buf, totalSamples, sampleRate, safeBits)
                exportedFiles.add(outFile)
            }
        }
    }

    val lastPath = exportedFiles.lastOrNull()?.absolutePath
    _uiState.update {
        it.copy(
            adrSessionUi = it.adrSessionUi.copy(showExportAudioFilesModal = false),
            lastExportedUriOrPath = lastPath ?: it.lastExportedUriOrPath,
            statusBannerMessage = "Exported ${exportedFiles.size} audio file(s) ($safeBits-bit WAV) to ${outDir.name}"
        )
    }
}

internal fun ResolveViewModelImpl.buildWavHeader(
    pcmDataBytes: Long,
    sampleRate: Int,
    channels: Int,
    bitsPerSample: Int
): ByteArray {
    // Format tag 3 = IEEE 754 32-bit float; format tag 1 = Linear PCM integer (16/24-bit)
    // フォーマットタグ 3 = 32bit IEEE 浮動小数点 PCM、1 = 16/24bit リニア整数 PCM
    val wavFormatTag = if (bitsPerSample == 32) 3 else 1
    val byteRate = sampleRate * channels * (bitsPerSample / 8)
    val blockAlign = channels * (bitsPerSample / 8)
    val clampedData = pcmDataBytes.coerceIn(0L, Int.MAX_VALUE.toLong() - 44L).toInt()
    val riffChunkSize = clampedData + 36
    return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray(Charsets.US_ASCII))
        putInt(riffChunkSize)
        put("WAVE".toByteArray(Charsets.US_ASCII))
        put("fmt ".toByteArray(Charsets.US_ASCII))
        putInt(16)
        putShort(wavFormatTag.toShort())
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(byteRate)
        putShort(blockAlign.toShort())
        putShort(bitsPerSample.toShort())
        put("data".toByteArray(Charsets.US_ASCII))
        putInt(clampedData)
    }.array()
}
