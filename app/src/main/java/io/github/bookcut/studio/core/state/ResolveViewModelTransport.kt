/*
 * BookCut Studio — Playback Transport, J/K/L Dynamic Shuttle & Audio Master-Clock Ticker
 * (core/state/ResolveViewModelTransport.kt)
 *
 * [English]
 * Implements dual-viewer transport routing (Timeline, Source Clip, and Cut Page Source Tape),
 * J/K/L multi-speed forward/reverse shuttle (`-8x` .. `+8x`), Cut Fast Review adaptive speed,
 * 48 kHz master-clock audio/video synchronization (`syncPlaybackTicker`), short-burst audio
 * scrubbing, frame stepping, edit-point navigation, and In/Out range marking.
 *
 * Timing & Concurrency Invariants:
 * 1. Audio-Driven Master Clock: Playback anchors to `RealtimeAudioPlaybackEngine` session IDs so
 *    video playhead frames track real 48 kHz PCM output without wall-clock drift; unrelated UI
 *    state mutations (`updateUi`) short-circuit cleanly without restarting the active clock session.
 * 2. Control Room & Loudness Metering: Real-time stereo blocks apply Control Room dim/mute/mono
 *    folddown and feed ~85 ms peak/gain-reduction/RTA spectrum updates plus BS.1770 loudness history.
 *
 * [日本語]
 * デュアルビューア（タイムライン・ソースクリップ・Cut ページ Source Tape）間のトランスポート制御、
 * J/K/L 可変倍速シャトル再生 (`-8x`〜`+8x`)、Fast Review 適応倍速、48 kHz オーディオマスタークロック同期
 * (`syncPlaybackTicker`)、音声スクラブ、コマ送り、編集点ジャンプ、およびイン/アウト点打刻を実装します。
 *
 * タイミング・並行処理の不変条件:
 * 1. 音声駆動マスタークロック: 映像プレイヘッドは `RealtimeAudioPlaybackEngine` のセッション ID を基準に駆動され、
 *    無関係な UI 更新時には既存の再生クロックを再起動せずロックフリーに継続します。
 * 2. コントロールルーム監視 & メーター更新: 48 kHz ステレオブロックへ Dim / Mute / モノラル合成を適用し、
 *    約 85 ms 周期でピーク・ゲインリダクション・RTA スペクトラム・BS.1770 ラウドネス値を UI 状態へ反映します。
 */
package io.github.bookcut.studio.core.state

import android.os.SystemClock
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveViewModelImpl.PlaybackTransportConfig
import io.github.bookcut.studio.engine.audio.AudioMeterSnapshot
import io.github.bookcut.studio.engine.audio.RealtimeAudioPlaybackEngine
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// =========================================================================
// TRANSPORT, DUAL-VIEWER ROUTING, J/K/L SHUTTLE & REAL-TIME AUDIO
// トランスポート制御・デュアルビューア切替・J/K/L シャトル & リアルタイム音声同期
// =========================================================================

/**
 * Toggles real-time playback (`1x`) or halts active transport on the currently focused viewer
 * (Timeline, Source Clip, or Cut Source Tape), wrapping back to start when parked at the end frame.
 *
 * 現在フォーカスされているビューア（タイムライン・ソースクリップ・Source Tape）の等倍再生開始 / 停止を切り替えます。
 * 終端フレームで停止していた場合は先頭（またはイン点）へ巻き戻してから再生を開始します。
 */
internal fun ResolveViewModelImpl.togglePlayPauseImpl() {
    var stoppedNow = false
    _uiState.update { current ->
        if (current.isPlaying) {
            stoppedNow = true
            current.copy(
                isPlaying = false,
                shuttleSpeed = 0f,
                liveAudioLeftDb = -60f,
                liveAudioRightDb = -60f,
                liveTrackPeaksDb = emptyMap(),
                loudnessReading = current.loudnessReading.copy(isPaused = true)
            )
        } else {
            val proj = current.activeProject
            if (isSourceTapeActive(current)) {
                val segments = buildSourceTapeSegments(current)
                val totalTape = segments.lastOrNull()?.tapeEndFrame ?: 1L
                val maxTapeF = (totalTape - 1L).coerceAtLeast(0L)
                val nextTapeFrame = if (!current.loopPlayback && current.cutSourceTapeFrame >= maxTapeF) 0L else current.cutSourceTapeFrame
                val hit = SourceTapeHelper.resolveAtGlobalFrame(segments, nextTapeFrame)
                current.copy(
                    cutSourceTapeFrame = nextTapeFrame,
                    sourceViewerMediaId = hit?.segment?.item?.id ?: current.sourceViewerMediaId,
                    sourceViewerFrame = hit?.localFrame ?: current.sourceViewerFrame,
                    isPlaying = true,
                    shuttleSpeed = 1f,
                    loudnessReading = current.loudnessReading.copy(isPaused = current.userPausedLoudness)
                )
            } else if (current.isSourceViewerFocused) {
                val media = proj.mediaPool.firstOrNull { it.id == current.sourceViewerMediaId }
                val maxF = ((media?.durationFrames ?: 120L) - 1L).coerceAtLeast(0L)
                val nextSrcFrame = if (!current.loopPlayback && current.sourceViewerFrame >= maxF) 0L else current.sourceViewerFrame
                current.copy(
                    sourceViewerFrame = nextSrcFrame,
                    isPlaying = true,
                    shuttleSpeed = 1f,
                    loudnessReading = current.loudnessReading.copy(isPaused = current.userPausedLoudness)
                )
            } else {
                val tl = proj.activeTimeline
                val updatedProj = if (tl != null && !current.loopPlayback && tl.playheadFrame >= tl.durationFrames.coerceAtLeast(1L)) {
                    val restartFrame = tl.markInFrame?.coerceIn(0L, tl.durationFrames) ?: 0L
                    proj.copy(
                        timelines = proj.timelines.map { if (it.id == tl.id) it.copy(playheadFrame = restartFrame) else it }
                    )
                } else proj
                current.copy(
                    projects = if (updatedProj === proj) current.projects else current.projects.map { if (it.id == updatedProj.id) updatedProj else it },
                    isPlaying = true,
                    shuttleSpeed = 1f,
                    loudnessReading = current.loudnessReading.copy(isPaused = current.userPausedLoudness)
                )
            }
        }
    }
    if (stoppedNow) {
        audioEngine.stopAndFlush()
    }
    syncPlaybackTicker()
}

/**
 * Steps or accelerates reverse J-shuttle playback (`-1x` -> `-2x` -> `-4x` -> `-8x`).
 * J キーによる逆方向シャトル再生を開始・加速します (`-1x` -> `-2x` -> `-4x` -> `-8x`)。
 */
internal fun ResolveViewModelImpl.shuttleReverseJImpl() {
    _uiState.update { current ->
        val curSpeed = current.shuttleSpeed.takeIf { it.isFinite() } ?: 0f
        val nextSpeed = when {
            !current.isPlaying || curSpeed >= 0f -> -1f
            curSpeed > -2f -> -2f
            curSpeed > -4f -> -4f
            else -> -8f
        }
        current.copy(
            isPlaying = true,
            shuttleSpeed = nextSpeed,
            loudnessReading = current.loudnessReading.copy(isPaused = current.userPausedLoudness)
        )
    }
    syncPlaybackTicker()
}

/**
 * Immediately stops J/K/L shuttle transport and flushes the real-time audio playback engine (`K`).
 * K キーによるシャトル再生の即時停止およびオーディオ出力バッファのフラッシュを行います。
 */
internal fun ResolveViewModelImpl.shuttleStopKImpl() {
    audioEngine.stopAndFlush()
    _uiState.update { current ->
        current.copy(
            isPlaying = false,
            shuttleSpeed = 0f,
            liveAudioLeftDb = -60f,
            liveAudioRightDb = -60f,
            liveTrackPeaksDb = emptyMap(),
            loudnessReading = current.loudnessReading.copy(isPaused = true)
        )
    }
    syncPlaybackTicker()
}

/**
 * Steps or accelerates forward L-shuttle playback (`1x` -> `2x` -> `4x` -> `8x`).
 * L キーによる順方向シャトル再生を開始・加速します (`1x` -> `2x` -> `4x` -> `8x`)。
 */
internal fun ResolveViewModelImpl.shuttleForwardLImpl() {
    _uiState.update { current ->
        val curSpeed = current.shuttleSpeed.takeIf { it.isFinite() } ?: 0f
        val nextSpeed = when {
            !current.isPlaying || curSpeed <= 0f -> 1f
            curSpeed < 2f -> 2f
            curSpeed < 4f -> 4f
            else -> 8f
        }
        current.copy(
            isPlaying = true,
            shuttleSpeed = nextSpeed,
            loudnessReading = current.loudnessReading.copy(isPaused = current.userPausedLoudness)
        )
    }
    syncPlaybackTicker()
}

internal fun ResolveViewModelImpl.monotonicNowNs(): Long {
    val elapsed = runCatching { SystemClock.elapsedRealtimeNanos() }.getOrDefault(0L)
    return if (elapsed > 0L) elapsed else System.nanoTime()
}

internal fun ResolveViewModelImpl.isSourceTapeActive(state: ResolveWorkspaceState): Boolean =
    (state.currentPage == ResolvePage.CUT && state.cutViewerMode == "Source Tape") ||
        (state.currentPage == ResolvePage.EDIT && state.activeEditViewer == "Source" && state.editSourceViewerMode == "SourceTape")

internal fun ResolveViewModelImpl.buildSourceTapeSegments(state: ResolveWorkspaceState): List<SourceTapeSegment> {
    val clips = SourceTapeHelper.collectSourceTapeClips(
        project = state.activeProject,
        selectedBinId = state.selectedBinId,
        powerBinItems = state.powerBinItems
    )
    return SourceTapeHelper.buildSegments(clips)
}

internal fun ResolveViewModelImpl.resolveSourceTapeHitAt(state: ResolveWorkspaceState, tapeFrame: Long): SourceTapeHit? {
    val segments = buildSourceTapeSegments(state)
    return SourceTapeHelper.resolveAtGlobalFrame(segments, tapeFrame)
}

internal fun ResolveViewModelImpl.computeFastReviewAdaptiveSpeed(durationFrames: Long, fps: Double): Float {
    val durSec = durationFrames.coerceAtLeast(1L).toDouble() / fps.coerceAtLeast(1.0)
    return when {
        durSec < 5.0 -> 1.0f
        durSec < 15.0 -> 2.0f
        durSec < 30.0 -> 4.0f
        else -> 6.0f
    }
}

internal fun ResolveViewModelImpl.applyControlRoomMonitorGain(
    samples: FloatArray,
    state: ResolveWorkspaceState
): FloatArray {
    if (samples.isEmpty()) return samples
    if (state.fairlightControlRoomMuted) {
        samples.fill(0f)
        return samples
    }
    val dimGain = if (state.editDimAudio) 0.10f else 1.0f
    val crGain = if (abs(state.fairlightControlRoomVolumeDb) > 0.01f) {
        10.0.pow(state.fairlightControlRoomVolumeDb.toDouble() / 20.0).toFloat().coerceIn(0f, 4f)
    } else {
        1f
    }
    val totalGain = crGain * dimGain
    val mono = state.fairlightMonoFolddown
    if (totalGain == 1f && !mono) {
        for (idx in samples.indices) {
            samples[idx] = samples[idx].coerceIn(-1f, 1f)
        }
        return samples
    }
    var i = 0
    while (i + 1 < samples.size) {
        var l = samples[i] * totalGain
        var r = samples[i + 1] * totalGain
        if (mono) {
            val m = 0.5f * (l + r)
            l = m
            r = m
        }
        samples[i] = l.coerceIn(-1f, 1f)
        samples[i + 1] = r.coerceIn(-1f, 1f)
        i += 2
    }
    if (i < samples.size) {
        samples[i] = (samples[i] * totalGain).coerceIn(-1f, 1f)
    }
    return samples
}

/**
 * Resolves the immutable transport target parameters (frame bounds, In/Out loop window, FPS, and
 * adaptive Fast Review speed) for the current workspace state, or returns `null` when stopped.
 *
 * 現在のワークスペース状態から再生対象（Source Tape・ソースビューア・タイムライン）のフレーム範囲、ループ区間、
 * FPS、および Fast Review 実効倍速を解決します（停止時は `null`）。
 */
internal fun ResolveViewModelImpl.resolvePlaybackTransportConfig(state: ResolveWorkspaceState): PlaybackTransportConfig? {
    val baseSpeed = state.shuttleSpeed.takeIf { it.isFinite() } ?: 0f
    if (!state.isPlaying || baseSpeed == 0f) return null

    val proj = state.activeProject
    val isCutTape = isSourceTapeActive(state)

    if (isCutTape) {
        val segments = buildSourceTapeSegments(state)
        val fps = (proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0).coerceIn(12.0, 60.0)
        val totalTapeFrames = (segments.lastOrNull()?.tapeEndFrame ?: 1L).coerceAtLeast(1L)
        val maxFrame = (totalTapeFrames - 1L).coerceAtLeast(0L)
        val hit = SourceTapeHelper.resolveAtGlobalFrame(segments, state.cutSourceTapeFrame)
        val effectiveSpeed = if (state.cutFastReviewActive && baseSpeed == 1f) {
            computeFastReviewAdaptiveSpeed(hit?.segment?.clipDurationFrames ?: 120L, fps)
        } else baseSpeed
        return PlaybackTransportConfig(
            isSourceViewerFocused = true,
            isCutSourceTape = true,
            targetId = "source_tape_${state.selectedBinId}",
            shuttleSpeed = effectiveSpeed,
            loopPlayback = state.loopPlayback,
            minFrame = 0L,
            maxFrame = maxFrame,
            loopStartFrame = 0L,
            loopEndFrame = maxFrame,
            fps = fps
        )
    }

    return if (state.isSourceViewerFocused) {
        val media = proj.mediaPool.firstOrNull { it.id == state.sourceViewerMediaId }
        val rawFps = media?.fps?.takeIf { it.isFinite() && it > 0.0 } ?: proj.settings.timelineFrameRate
        val fps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(12.0, 60.0)
        val maxFrame = ((media?.durationFrames ?: 120L) - 1L).coerceAtLeast(0L)
        val hasRange = media?.markInFrame != null && media.markOutFrame != null
        val lStart = if (hasRange) (media?.markInFrame ?: 0L).coerceIn(0L, maxFrame) else 0L
        val lEnd = if (hasRange) {
            (media?.markOutFrame ?: maxFrame).coerceIn(min(maxFrame, lStart + 1L), maxFrame)
        } else {
            maxFrame
        }
        val effectiveSpeed = if (state.cutFastReviewActive && baseSpeed == 1f) {
            computeFastReviewAdaptiveSpeed(media?.durationFrames ?: 120L, fps)
        } else baseSpeed
        PlaybackTransportConfig(
            isSourceViewerFocused = true,
            isCutSourceTape = false,
            targetId = media?.id ?: "empty_source",
            shuttleSpeed = effectiveSpeed,
            loopPlayback = state.loopPlayback,
            minFrame = 0L,
            maxFrame = maxFrame,
            loopStartFrame = lStart,
            loopEndFrame = lEnd,
            fps = fps
        )
    } else {
        val tl = proj.activeTimeline ?: return null
        val rawFps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
        val fps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(12.0, 60.0)
        val maxFrame = tl.durationFrames.coerceAtLeast(1L)
        val hasRange = tl.markInFrame != null && tl.markOutFrame != null
        val lStart = if (hasRange) (tl.markInFrame ?: 0L).coerceIn(0L, maxFrame) else 0L
        val lEnd = if (hasRange) {
            (tl.markOutFrame ?: maxFrame).coerceIn(min(maxFrame, lStart + 1L), maxFrame)
        } else {
            maxFrame
        }
        val effectiveSpeed = if (state.cutFastReviewActive && baseSpeed == 1f) {
            val activeClip = tl.clips
                .filter { it.trackType == TrackType.VIDEO && it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                .maxByOrNull { it.trackIndex }
            computeFastReviewAdaptiveSpeed(activeClip?.durationFrames ?: 120L, fps)
        } else baseSpeed
        PlaybackTransportConfig(
            isSourceViewerFocused = false,
            isCutSourceTape = false,
            targetId = tl.id,
            shuttleSpeed = effectiveSpeed,
            loopPlayback = state.loopPlayback,
            minFrame = 0L,
            maxFrame = maxFrame,
            loopStartFrame = lStart,
            loopEndFrame = lEnd,
            fps = fps
        )
    }
}

/**
 * Synchronizes the 48 kHz `RealtimeAudioPlaybackEngine` master clock and UI playhead polling coroutine
 * with `_uiState`, avoiding restarts when unrelated UI properties change mid-playback.
 *
 * `_uiState` の再生構成と 48 kHz オーディオマスタークロックおよびプレイヘッド更新コルーチンを同期します。
 * 再生中に無関係な UI 状態が変化した場合はセッションを維持して音切れを防ぎます。
 */
internal fun ResolveViewModelImpl.syncPlaybackTicker(forceReanchor: Boolean = false) {
    val state = _uiState.value
    val desiredConfig = resolvePlaybackTransportConfig(state)
    if (desiredConfig == null) {
        val wasActive = activePlaybackConfig != null || playbackJob?.isActive == true || activeClockSessionId != 0L
        activePlaybackConfig = null
        activeClockSessionId = 0L
        playbackJob?.cancel()
        playbackJob = null
        if (wasActive) {
            audioEngine.stopAndFlush()
            if (state.isPlaying) {
                _uiState.update { it.copy(isPlaying = false, shuttleSpeed = 0f) }
            }
        }
        return
    }

    // Fast lock-free no-op when unrelated UI state changes (hover, selection, fader, Color wheels) while playing!
    if (!forceReanchor &&
        desiredConfig == activePlaybackConfig &&
        playbackJob?.isActive == true &&
        activeClockSessionId != 0L &&
        audioEngine.getActiveMasterClockSessionId() == activeClockSessionId
    ) {
        return
    }

    playbackJob?.cancel()
    scrubJob?.cancel()

    val anchorFrame = when {
        desiredConfig.isCutSourceTape ->
            state.cutSourceTapeFrame.coerceIn(desiredConfig.minFrame, desiredConfig.maxFrame)
        desiredConfig.isSourceViewerFocused ->
            state.sourceViewerFrame.coerceIn(desiredConfig.minFrame, desiredConfig.maxFrame)
        else -> {
            val tl = state.activeProject.timelines.firstOrNull { it.id == desiredConfig.targetId }
            (tl?.playheadFrame ?: 0L).coerceIn(desiredConfig.minFrame, desiredConfig.maxFrame)
        }
    }

    activePlaybackConfig = desiredConfig
    val sessionId = audioEngine.startMasterClockPlayback(
        initialFrame = anchorFrame,
        minFrame = desiredConfig.minFrame,
        maxFrame = desiredConfig.maxFrame,
        loopStartFrame = desiredConfig.loopStartFrame,
        loopEndFrame = desiredConfig.loopEndFrame,
        loopEnabled = desiredConfig.loopPlayback,
        fps = desiredConfig.fps,
        shuttleSpeed = desiredConfig.shuttleSpeed,
        mixBlockProvider = { startSample48k, frameCount, speedRatio ->
            val snapState = _uiState.value
            val snapProj = snapState.activeProject
            val (rawSamples, meterSnap) = if (desiredConfig.isCutSourceTape) {
                val tapeFrameApprox = ((startSample48k.toDouble() / RealtimeAudioPlaybackEngine.SAMPLE_RATE_HZ) * desiredConfig.fps).roundToLong()
                val tapeHit = resolveSourceTapeHitAt(snapState, tapeFrameApprox)
                val tapeItem = tapeHit?.segment?.item
                val localOffsetFrames = tapeHit?.localFrame ?: 0L
                val localSampleStart = ((localOffsetFrames.toDouble() / desiredConfig.fps) * RealtimeAudioPlaybackEngine.SAMPLE_RATE_HZ).roundToLong().coerceAtLeast(0L)
                TimelineAudioMixer.mixSourceMediaStereoBlock(
                    context = appContext,
                    item = tapeItem,
                    startSample48k = localSampleStart,
                    frameCount = frameCount,
                    speedRatio = speedRatio,
                    monitorDim = false
                )
            } else if (desiredConfig.isSourceViewerFocused) {
                val media = snapProj.mediaPool.firstOrNull { it.id == desiredConfig.targetId }
                TimelineAudioMixer.mixSourceMediaStereoBlock(
                    context = appContext,
                    item = media,
                    startSample48k = startSample48k,
                    frameCount = frameCount,
                    speedRatio = speedRatio,
                    monitorDim = false
                )
            } else {
                val tl = snapProj.timelines.firstOrNull { it.id == desiredConfig.targetId }
                    ?: snapProj.activeTimeline
                if (tl != null) {
                    TimelineAudioMixer.mixTimelineStereoBlock(
                        context = appContext,
                        project = snapProj,
                        timeline = tl,
                        startSample48k = startSample48k,
                        frameCount = frameCount,
                        fps = desiredConfig.fps,
                        customStrips = snapProj.fairlightStrips,
                        monitorDim = false,
                        speedRatio = speedRatio
                    )
                } else {
                    FloatArray(frameCount * 2) to AudioMeterSnapshot()
                }
            }
            applyControlRoomMonitorGain(rawSamples, snapState) to meterSnap
        }
    )
    activeClockSessionId = sessionId

    playbackJob = appScope.launch {
        val meterTickMs = 85L
        var lastMeterUpdateMs = 0L
        var lastLoudnessHistoryMs = 0L

        while (isActive) {
            val snap = audioEngine.queryMasterClock() ?: break
            if (snap.sessionId != sessionId) break

            val cur = _uiState.value
            if (!cur.isPlaying || cur.shuttleSpeed == 0f) break

            val prevFrame = when {
                desiredConfig.isCutSourceTape -> cur.cutSourceTapeFrame
                desiredConfig.isSourceViewerFocused -> cur.sourceViewerFrame
                else -> {
                    val tl = cur.activeProject.timelines.firstOrNull { it.id == desiredConfig.targetId } ?: break
                    tl.playheadFrame
                }
            }

            val nowMs = monotonicNowNs() / 1_000_000L
            val frameChanged = snap.currentFrame != prevFrame

            if (!frameChanged && !snap.reachedEnd) {
                delay(12L)
                continue
            }

            val metersDue = lastMeterUpdateMs == 0L || (nowMs - lastMeterUpdateMs) >= meterTickMs
            val loudnessHistoryDue = cur.currentPage == ResolvePage.FAIRLIGHT &&
                (lastLoudnessHistoryMs == 0L || (nowMs - lastLoudnessHistoryMs) >= 250L)

            if (snap.reachedEnd) {
                activePlaybackConfig = null
                activeClockSessionId = 0L
                audioEngine.stopAndFlush()

                if (desiredConfig.isSourceViewerFocused) {
                    _uiState.update { s ->
                        val tapeHit = if (desiredConfig.isCutSourceTape) {
                            resolveSourceTapeHitAt(s, snap.currentFrame)
                        } else null
                        s.copy(
                            cutSourceTapeFrame = if (desiredConfig.isCutSourceTape) snap.currentFrame else s.cutSourceTapeFrame,
                            sourceViewerMediaId = tapeHit?.segment?.item?.id ?: s.sourceViewerMediaId,
                            sourceViewerFrame = if (desiredConfig.isCutSourceTape) (tapeHit?.localFrame ?: 0L) else snap.currentFrame,
                            isPlaying = false,
                            shuttleSpeed = 0f,
                            liveAudioLeftDb = -60f,
                            liveAudioRightDb = -60f,
                            liveTrackPeaksDb = emptyMap(),
                            liveGainReductionDb = emptyMap(),
                            loudnessReading = snap.meterSnapshot.loudness.copy(
                                standard = s.loudnessReading.standard,
                                scaleMode = s.loudnessReading.scaleMode,
                                isPaused = true
                            )
                        )
                    }
                } else {
                    _uiState.update { s ->
                        val activeP = s.activeProject
                        val nextProject = activeP.copy(
                            timelines = activeP.timelines.map { t ->
                                if (t.id == desiredConfig.targetId) t.copy(playheadFrame = snap.currentFrame) else t
                            }
                        )
                        s.copy(
                            projects = s.projects.map { if (it.id == nextProject.id) nextProject else it },
                            isPlaying = false,
                            shuttleSpeed = 0f,
                            liveAudioLeftDb = -60f,
                            liveAudioRightDb = -60f,
                            liveTrackPeaksDb = emptyMap(),
                            liveGainReductionDb = emptyMap(),
                            loudnessReading = snap.meterSnapshot.loudness.copy(
                                standard = s.loudnessReading.standard,
                                scaleMode = s.loudnessReading.scaleMode,
                                isPaused = true
                            )
                        )
                    }
                }
                break
            }

            if (metersDue) {
                lastMeterUpdateMs = nowMs
            }
            if (loudnessHistoryDue) {
                lastLoudnessHistoryMs = nowMs
            }

            if (desiredConfig.isSourceViewerFocused) {
                _uiState.update { s ->
                    val tapeHit = if (desiredConfig.isCutSourceTape) {
                        resolveSourceTapeHitAt(s, snap.currentFrame)
                    } else null
                    val nextLoudness = if (metersDue && !s.loudnessReading.isPaused && !s.userPausedLoudness) {
                        snap.meterSnapshot.loudness.copy(
                            standard = s.loudnessReading.standard,
                            scaleMode = s.loudnessReading.scaleMode,
                            isPaused = false
                        )
                    } else s.loudnessReading
                    s.copy(
                        cutSourceTapeFrame = if (desiredConfig.isCutSourceTape) snap.currentFrame else s.cutSourceTapeFrame,
                        sourceViewerMediaId = tapeHit?.segment?.item?.id ?: s.sourceViewerMediaId,
                        sourceViewerFrame = if (desiredConfig.isCutSourceTape) (tapeHit?.localFrame ?: 0L) else snap.currentFrame,
                        liveAudioLeftDb = if (metersDue) snap.meterSnapshot.masterLeftDb else s.liveAudioLeftDb,
                        liveAudioRightDb = if (metersDue) snap.meterSnapshot.masterRightDb else s.liveAudioRightDb,
                        liveTrackPeaksDb = if (metersDue) emptyMap() else s.liveTrackPeaksDb,
                        loudnessReading = nextLoudness
                    )
                }
            } else {
                _uiState.update { s ->
                    val activeP = s.activeProject
                    val recordLoud = s.currentPage == ResolvePage.FAIRLIGHT &&
                        loudnessHistoryDue &&
                        !s.loudnessReading.isPaused &&
                        !s.userPausedLoudness
                    val nextProject = if (frameChanged || recordLoud) {
                        activeP.copy(
                            timelines = activeP.timelines.map { t ->
                                if (t.id != desiredConfig.targetId) t else {
                                    val nextHist = if (recordLoud) {
                                        val sampleLufs = snap.meterSnapshot.loudness.momentaryLufs.coerceIn(-70f, 0f)
                                        val updatedMap = LinkedHashMap<Long, Float>(t.loudnessHistoryLufs)
                                        updatedMap[snap.currentFrame] = sampleLufs
                                        if (updatedMap.size > 360) {
                                            val trimKeys = updatedMap.keys.take(updatedMap.size - 360)
                                            trimKeys.forEach { updatedMap.remove(it) }
                                        }
                                        updatedMap
                                    } else t.loudnessHistoryLufs
                                    t.copy(
                                        playheadFrame = snap.currentFrame,
                                        loudnessHistoryLufs = nextHist
                                    )
                                }
                            }
                        )
                    } else {
                        activeP
                    }
                    val nextSelection = if (frameChanged && s.selectionFollowsPlayhead) {
                        val tl = nextProject.timelines.firstOrNull { it.id == desiredConfig.targetId }
                        computeSelectionFollowingPlayhead(s, tl, snap.currentFrame)
                    } else s.selectedTimelineClipIds
                    val nextLoudness = if (metersDue && !s.loudnessReading.isPaused && !s.userPausedLoudness) {
                        snap.meterSnapshot.loudness.copy(
                            standard = s.loudnessReading.standard,
                            scaleMode = s.loudnessReading.scaleMode,
                            isPaused = false
                        )
                    } else s.loudnessReading
                    s.copy(
                        projects = if (nextProject === activeP) s.projects else s.projects.map { if (it.id == nextProject.id) nextProject else it },
                        selectedTimelineClipIds = nextSelection,
                        liveAudioLeftDb = if (metersDue) snap.meterSnapshot.masterLeftDb else s.liveAudioLeftDb,
                        liveAudioRightDb = if (metersDue) snap.meterSnapshot.masterRightDb else s.liveAudioRightDb,
                        liveTrackPeaksDb = if (metersDue) snap.meterSnapshot.trackPeaksDb else s.liveTrackPeaksDb,
                        liveGainReductionDb = if (metersDue) snap.meterSnapshot.gainReductionDb else s.liveGainReductionDb,
                        liveEqSpectrumBinsDb = if (metersDue && snap.meterSnapshot.eqSpectrumBinsDb != null) snap.meterSnapshot.eqSpectrumBinsDb else s.liveEqSpectrumBinsDb,
                        loudnessReading = nextLoudness
                    )
                }
            }

            if (frameChanged) {
                val afterUpdate = _uiState.value
                if (afterUpdate.cutFastReviewActive && afterUpdate.isPlaying && afterUpdate.shuttleSpeed == 1f) {
                    val updatedDesired = resolvePlaybackTransportConfig(afterUpdate)
                    if (updatedDesired != null && abs(updatedDesired.shuttleSpeed - desiredConfig.shuttleSpeed) > 0.05f) {
                        syncPlaybackTicker(forceReanchor = true)
                        break
                    }
                }
            }

            delay(12L)
        }
    }
}

internal fun ResolveViewModelImpl.computeSelectionFollowingPlayhead(
    state: ResolveWorkspaceState,
    timeline: TimelineModel?,
    frame: Long
): Set<String> {
    if (!state.selectionFollowsPlayhead || timeline == null) return state.selectedTimelineClipIds
    val activeAtFrame = timeline.clips.filter {
        it.enabled && frame in it.recordStartFrame until it.recordEndFrame
    }
    val primaryClip = if (state.currentPage == ResolvePage.FAIRLIGHT) {
        activeAtFrame.filter { it.trackType == TrackType.AUDIO }.minByOrNull { it.trackIndex }
            ?: activeAtFrame.filter { it.trackType == TrackType.VIDEO }.maxByOrNull { it.trackIndex }
    } else {
        activeAtFrame.filter { it.trackType == TrackType.VIDEO }.maxByOrNull { it.trackIndex }
            ?: activeAtFrame.filter { it.trackType == TrackType.AUDIO }.minByOrNull { it.trackIndex }
    } ?: return state.selectedTimelineClipIds

    return if (state.editLinkedSelection) {
        val linkedIds = timeline.clips
            .filter { it.id == primaryClip.linkedClipId || it.linkedClipId == primaryClip.id }
            .map { it.id }
        (listOf(primaryClip.id) + linkedIds).toSet()
    } else {
        setOf(primaryClip.id)
    }
}

internal fun ResolveViewModelImpl.expandLinkedClipIdsIfEnabled(
    timeline: TimelineModel,
    selectedIds: Set<String>,
    editLinked: Boolean
): Set<String> {
    if (!editLinked || selectedIds.isEmpty()) return selectedIds
    val linked = timeline.clips
        .filter { c -> c.id in selectedIds || (c.linkedClipId != null && c.linkedClipId in selectedIds) }
        .flatMap { c -> listOfNotNull(c.id, c.linkedClipId) }
        .toSet()
    return selectedIds + linked
}

/**
 * Seeks the active timeline playhead to [frame], optionally updating clip selection when
 * `Timeline > Selection Follows Playhead` is enabled and triggering short-burst audio scrub when paused.
 *
 * アクティブタイムラインの再生ヘッドを [frame] へ移動し、停止中は短時間のオーディオスクラブ再生をトリガーします。
 */
internal fun ResolveViewModelImpl.seekTimelineFrameImpl(frame: Long) {
    var clampedTarget: Long? = null
    _uiState.update { current ->
        val proj = current.activeProject
        val tl = proj.activeTimeline ?: return@update current
        val clamped = frame.coerceIn(0L, tl.durationFrames.coerceAtLeast(1L))
        clampedTarget = clamped
        val updatedTl = tl.copy(playheadFrame = clamped)
        val updatedProj = proj.copy(
            timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it }
        )
        current.copy(
            projects = current.projects.map { if (it.id == updatedProj.id) updatedProj else it },
            selectedTimelineClipIds = computeSelectionFollowingPlayhead(current, updatedTl, clamped)
        )
    }
    val targetFrame = clampedTarget ?: return
    val cur = _uiState.value
    if (cur.isPlaying && !cur.isSourceViewerFocused) {
        syncPlaybackTicker(forceReanchor = true)
    } else if (!cur.isPlaying && appContext != null) {
        triggerTimelineScrubAudio(targetFrame)
    }
}

internal fun ResolveViewModelImpl.seekSourceFrameImpl(frame: Long) {
    var clampedTarget = 0L
    _uiState.update { current ->
        val media = current.activeProject.mediaPool.firstOrNull { it.id == current.sourceViewerMediaId }
        val maxFrame = ((media?.durationFrames ?: 240L) - 1L).coerceAtLeast(0L)
        clampedTarget = frame.coerceIn(0L, maxFrame)
        val syncedTapeFrame = if (isSourceTapeActive(current) && media != null) {
            val segs = buildSourceTapeSegments(current)
            SourceTapeHelper.globalFrameForClipLocal(segs, media.id, clampedTarget) ?: current.cutSourceTapeFrame
        } else {
            current.cutSourceTapeFrame
        }
        current.copy(
            sourceViewerFrame = clampedTarget,
            cutSourceTapeFrame = syncedTapeFrame
        )
    }
    val cur = _uiState.value
    if (cur.isPlaying && cur.isSourceViewerFocused) {
        syncPlaybackTicker(forceReanchor = true)
    } else if (!cur.isPlaying && appContext != null) {
        triggerSourceScrubAudio(clampedTarget)
    }
}

internal fun ResolveViewModelImpl.seekSourceTapeGlobalFrame(globalFrame: Long) {
    var resolvedLocal = 0L
    var hadSegments = false
    _uiState.update { current ->
        val segments = buildSourceTapeSegments(current)
        val hit = SourceTapeHelper.resolveAtGlobalFrame(segments, globalFrame) ?: return@update current
        hadSegments = true
        resolvedLocal = hit.localFrame
        val clampedGlobal = (hit.segment.tapeStartFrame + hit.localFrame)
            .coerceIn(0L, (hit.totalTapeFrames - 1L).coerceAtLeast(0L))
        current.copy(
            cutSourceTapeFrame = clampedGlobal,
            sourceViewerMediaId = hit.segment.item.id,
            sourceViewerFrame = hit.localFrame
        )
    }
    if (!hadSegments) return
    val cur = _uiState.value
    if (cur.isPlaying && isSourceTapeActive(cur)) {
        syncPlaybackTicker(forceReanchor = true)
    } else if (!cur.isPlaying && appContext != null) {
        triggerSourceScrubAudio(resolvedLocal)
    }
}

internal fun ResolveViewModelImpl.triggerTimelineScrubAudio(frame: Long) {
    scrubJob?.cancel()
    scrubJob = appScope.launch(Dispatchers.Default) {
        val cur = _uiState.value
        val proj = cur.activeProject
        val tl = proj.activeTimeline ?: return@launch
        val rawFps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
        val fps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(12.0, 60.0)
        val startSample48k = (((frame.toDouble() / fps) * RealtimeAudioPlaybackEngine.SAMPLE_RATE_HZ)
            .takeIf { it.isFinite() }?.roundToLong() ?: 0L).coerceAtLeast(0L)
        val (samples, snap) = TimelineAudioMixer.mixTimelineStereoBlock(
            context = appContext,
            project = proj,
            timeline = tl,
            startSample48k = startSample48k,
            frameCount = RealtimeAudioPlaybackEngine.SCRUB_DURATION_FRAMES,
            fps = fps,
            customStrips = proj.fairlightStrips,
            monitorDim = false
        )
        audioEngine.triggerScrubSnippet(applyControlRoomMonitorGain(samples, cur))
        _uiState.update {
            it.copy(
                liveAudioLeftDb = snap.masterLeftDb,
                liveAudioRightDb = snap.masterRightDb,
                liveTrackPeaksDb = snap.trackPeaksDb,
                loudnessReading = it.loudnessReading.copy(
                    momentaryLufs = snap.loudness.momentaryLufs,
                    truePeakDbtp = max(it.loudnessReading.truePeakDbtp, snap.loudness.truePeakDbtp),
                    isPaused = true
                )
            )
        }
    }
}

internal fun ResolveViewModelImpl.triggerSourceScrubAudio(frame: Long) {
    scrubJob?.cancel()
    scrubJob = appScope.launch(Dispatchers.Default) {
        val cur = _uiState.value
        val proj = cur.activeProject
        val media = proj.mediaPool.firstOrNull { it.id == cur.sourceViewerMediaId } ?: return@launch
        val rawFps = media.fps.takeIf { it.isFinite() && it > 0.0 } ?: proj.settings.timelineFrameRate
        val fps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(12.0, 60.0)
        val startSample48k = (((frame.toDouble() / fps) * RealtimeAudioPlaybackEngine.SAMPLE_RATE_HZ)
            .takeIf { it.isFinite() }?.roundToLong() ?: 0L).coerceAtLeast(0L)
        val (samples, snap) = TimelineAudioMixer.mixSourceMediaStereoBlock(
            context = appContext,
            item = media,
            startSample48k = startSample48k,
            frameCount = RealtimeAudioPlaybackEngine.SCRUB_DURATION_FRAMES,
            speedRatio = 1.0,
            monitorDim = false
        )
        audioEngine.triggerScrubSnippet(applyControlRoomMonitorGain(samples, cur))
        _uiState.update {
            it.copy(
                liveAudioLeftDb = snap.masterLeftDb,
                liveAudioRightDb = snap.masterRightDb,
                loudnessReading = it.loudnessReading.copy(
                    momentaryLufs = snap.loudness.momentaryLufs,
                    truePeakDbtp = max(it.loudnessReading.truePeakDbtp, snap.loudness.truePeakDbtp),
                    isPaused = true
                )
            )
        }
    }
}

internal fun ResolveViewModelImpl.stepFramesImpl(delta: Long) {
    val cur = _uiState.value
    if (isSourceTapeActive(cur)) {
        seekSourceTapeGlobalFrame(cur.cutSourceTapeFrame + delta)
    } else if (cur.isSourceViewerFocused) {
        seekSourceFrame(cur.sourceViewerFrame + delta)
    } else {
        val tl = cur.activeProject.activeTimeline ?: return
        seekTimelineFrame(tl.playheadFrame + delta)
    }
}

internal fun ResolveViewModelImpl.jumpPrevEditPointImpl() {
    val cur = _uiState.value
    if (isSourceTapeActive(cur)) {
        val segments = buildSourceTapeSegments(cur)
        val hit = SourceTapeHelper.resolveAtGlobalFrame(segments, cur.cutSourceTapeFrame) ?: return
        val targetGlobal = if (hit.localFrame > 0L) {
            hit.segment.tapeStartFrame
        } else {
            segments.getOrNull(hit.segmentIndex - 1)?.tapeStartFrame ?: 0L
        }
        seekSourceTapeGlobalFrame(targetGlobal)
        return
    }
    val tl = cur.activeProject.activeTimeline ?: return
    val points = collectEditPoints(tl)
    val prev = points.filter { it < tl.playheadFrame }.maxOrNull() ?: 0L
    seekTimelineFrame(prev)
}

internal fun ResolveViewModelImpl.jumpNextEditPointImpl() {
    val cur = _uiState.value
    if (isSourceTapeActive(cur)) {
        val segments = buildSourceTapeSegments(cur)
        val hit = SourceTapeHelper.resolveAtGlobalFrame(segments, cur.cutSourceTapeFrame) ?: return
        val targetGlobal = segments.getOrNull(hit.segmentIndex + 1)?.tapeStartFrame
            ?: (hit.totalTapeFrames - 1L).coerceAtLeast(0L)
        seekSourceTapeGlobalFrame(targetGlobal)
        return
    }
    val tl = cur.activeProject.activeTimeline ?: return
    val points = collectEditPoints(tl)
    val next = points.filter { it > tl.playheadFrame }.minOrNull() ?: tl.durationFrames
    seekTimelineFrame(next)
}

internal fun ResolveViewModelImpl.collectEditPoints(timeline: TimelineModel): List<Long> {
    val set = sortedSetOf(0L, timeline.durationFrames)
    timeline.clips.forEach { c ->
        set.add(c.recordStartFrame)
        set.add(c.recordEndFrame)
    }
    timeline.markers.forEach { m -> set.add(m.frameId) }
    return set.toList()
}

/**
 * Sets the In point (`I`) on either the focused Source clip (converting Source Tape hits to clip-local
 * frames) or the active Timeline, clearing stale Out points that precede the new In mark.
 *
 * フォーカス中のソースクリップまたはアクティブタイムラインの現在位置にイン点 (`I`) を打刻します。
 */
internal fun ResolveViewModelImpl.markInImpl() {
    val cur = _uiState.value
    if (isSourceTapeActive(cur)) {
        val hit = resolveSourceTapeHitAt(cur, cur.cutSourceTapeFrame) ?: return
        val mediaId = hit.segment.item.id
        val inFrame = hit.localFrame
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked Source In at frame $inFrame") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { item ->
                    if (item.id == mediaId) {
                        val validOut = item.markOutFrame?.takeIf { it > inFrame }
                        item.copy(markInFrame = inFrame, markOutFrame = validOut)
                    } else item
                }
            )
        }
        _uiState.update { it.copy(sourceViewerMediaId = mediaId, sourceViewerFrame = inFrame) }
    } else if (cur.isSourceViewerFocused) {
        val mediaId = cur.sourceViewerMediaId ?: return
        val inFrame = cur.sourceViewerFrame
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked Source In at frame $inFrame") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { item ->
                    if (item.id == mediaId) {
                        val validOut = item.markOutFrame?.takeIf { it > inFrame }
                        item.copy(markInFrame = inFrame, markOutFrame = validOut)
                    } else item
                }
            )
        }
    } else {
        val tl = cur.activeProject.activeTimeline ?: return
        val inFrame = tl.playheadFrame
        val onDeliver = cur.currentPage == ResolvePage.DELIVER
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked Timeline In at frame $inFrame") { proj ->
            proj.copy(
                timelines = proj.timelines.map { t ->
                    if (t.id == tl.id) {
                        val validOut = t.markOutFrame?.takeIf { it > inFrame }
                        t.copy(markInFrame = inFrame, markOutFrame = validOut)
                    } else t
                },
                deliverSettings = if (onDeliver) {
                    proj.deliverSettings.copy(renderEntireTimeline = false)
                } else proj.deliverSettings
            )
        }
    }
}

internal fun ResolveViewModelImpl.markOutImpl() {
    val cur = _uiState.value
    if (isSourceTapeActive(cur)) {
        val hit = resolveSourceTapeHitAt(cur, cur.cutSourceTapeFrame) ?: return
        val mediaId = hit.segment.item.id
        val outFrame = hit.localFrame
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked Source Out at frame $outFrame") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { item ->
                    if (item.id == mediaId) {
                        val maxDur = item.durationFrames.coerceAtLeast(1L)
                        val exclusiveOut = (outFrame + 1L).coerceIn(1L, maxDur)
                        val validIn = item.markInFrame?.takeIf { it < exclusiveOut }
                        item.copy(markInFrame = validIn, markOutFrame = exclusiveOut)
                    } else item
                }
            )
        }
        _uiState.update { it.copy(sourceViewerMediaId = mediaId, sourceViewerFrame = outFrame) }
    } else if (cur.isSourceViewerFocused) {
        val mediaId = cur.sourceViewerMediaId ?: return
        val outFrame = cur.sourceViewerFrame
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked Source Out at frame $outFrame") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { item ->
                    if (item.id == mediaId) {
                        val maxDur = item.durationFrames.coerceAtLeast(1L)
                        val exclusiveOut = (outFrame + 1L).coerceIn(1L, maxDur)
                        val validIn = item.markInFrame?.takeIf { it < exclusiveOut }
                        item.copy(markInFrame = validIn, markOutFrame = exclusiveOut)
                    } else item
                }
            )
        }
    } else {
        val tl = cur.activeProject.activeTimeline ?: return
        val outFrame = tl.playheadFrame
        val exclusiveOut = (outFrame + 1L).coerceAtLeast(1L)
        val onDeliver = cur.currentPage == ResolvePage.DELIVER
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked Timeline Out at frame $outFrame") { proj ->
            proj.copy(
                timelines = proj.timelines.map { t ->
                    if (t.id == tl.id) {
                        val validIn = t.markInFrame?.takeIf { it < exclusiveOut }
                        t.copy(markInFrame = validIn, markOutFrame = exclusiveOut)
                    } else t
                },
                deliverSettings = if (onDeliver) {
                    proj.deliverSettings.copy(renderEntireTimeline = false)
                } else proj.deliverSettings
            )
        }
    }
}

internal fun ResolveViewModelImpl.clearMarkInOutImpl() {
    val cur = _uiState.value
    if (isSourceTapeActive(cur)) {
        val hit = resolveSourceTapeHitAt(cur, cur.cutSourceTapeFrame) ?: return
        val mediaId = hit.segment.item.id
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Source In/Out") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map {
                    if (it.id == mediaId) it.copy(markInFrame = null, markOutFrame = null) else it
                }
            )
        }
        _uiState.update { it.copy(sourceViewerMediaId = mediaId, sourceViewerFrame = hit.localFrame) }
    } else if (cur.isSourceViewerFocused) {
        val mediaId = cur.sourceViewerMediaId ?: return
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Source In/Out") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map {
                    if (it.id == mediaId) it.copy(markInFrame = null, markOutFrame = null) else it
                }
            )
        }
    } else {
        val tl = cur.activeProject.activeTimeline ?: return
        val onDeliver = cur.currentPage == ResolvePage.DELIVER
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Timeline In/Out") { proj ->
            proj.copy(
                timelines = proj.timelines.map {
                    if (it.id == tl.id) it.copy(markInFrame = null, markOutFrame = null) else it
                },
                deliverSettings = if (onDeliver) {
                    proj.deliverSettings.copy(renderEntireTimeline = true)
                } else proj.deliverSettings
            )
        }
    }
}
