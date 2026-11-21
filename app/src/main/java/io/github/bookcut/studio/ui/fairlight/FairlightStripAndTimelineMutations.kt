/**
 * BookCut Studio — Audio Channel Strip Routing, Automation & Timeline Mutation Helpers (`ui.fairlight`).
 *
 * Provides pure and controller-backed state mutations for channel strip synchronization, FlexBus cycle
 * prevention, Touch/Latch/Trim automation curve recording and live playhead evaluation, Link Group
 * parameter propagation (fader, relative pan, EQ, dynamics, mute/solo), clip splitting, range deletion,
 * clip normalization, track creation/duplication/deletion, and audio clipboard paste.
 *
 * 日本語:
 * BookCut Studio のオーディオチャンネルストリップ配線・オートメーション・タイムライン編集ヘルパー群（`ui.fairlight`）。
 * トラックとストリップの同期、バスルーティングの循環検出、オートメーションカーブの記録と再生ヘッド評価、
 * リンクグループ連動（フェーダー・相対パン・EQ・ダイナミクス・ミュート／ソロ）、クリップ分割・範囲削除・
 * ノーマライズ・トラック追加／複製／削除・ペースト処理を担います。
 */
package io.github.bookcut.studio.ui.fairlight

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.UUID
import kotlin.math.*

/**
 * Ensures every audio track has a synchronized [FairlightChannelStrip] and guarantees `Bus 1` Main existence.
 * 日本語: 全オーディオトラックに対応する [FairlightChannelStrip] とメインバス（`Bus 1`）の整合性を保証します。
 */
fun ensureChannelStripsForTracks(
    existing: List<FairlightChannelStrip>,
    tracks: List<TimelineTrack>
): List<FairlightChannelStrip> {
    val result = existing.toMutableList()
    tracks.filter { it.type == TrackType.AUDIO }.forEach { track ->
        if (result.none { !it.isBus && it.targetTrackOrBusId == track.id }) {
            result.add(
                index = (result.indexOfFirst { it.isBus }).let { if (it >= 0) it else result.size },
                element = FairlightChannelStrip(
                    id = "strip_${track.id}",
                    targetTrackOrBusId = track.id,
                    label = track.name,
                    isBus = false,
                    busFormat = track.audioFormat,
                    isMuted = track.isMuted,
                    isSolo = track.isSolo,
                    isSoloSafe = track.isSoloSafe
                )
            )
        }
    }
    if (result.none { it.isBus && (it.busType == "Main" || it.targetTrackOrBusId == "bus1" || it.label == "Bus 1") }) {
        result.add(
            FairlightChannelStrip(
                id = "strip_bus1",
                targetTrackOrBusId = "bus1",
                label = "Bus 1",
                isBus = true,
                busType = "Main"
            )
        )
    }
    return result
}

/**
 * Synchronizes audio track mute, solo, record-arm, lock, and name states from channel strips back to timeline tracks.
 * 日本語: チャンネルストリップ側のミュート・ソロ・録音待機・ロック・名称をタイムライントラックへ同期します。
 */
internal fun syncTimelineTracksFromStrips(
    timelines: List<TimelineModel>,
    activeTimelineId: String?,
    prevStrips: List<FairlightChannelStrip>,
    nextStrips: List<FairlightChannelStrip>
): List<TimelineModel> {
    if (activeTimelineId == null) return timelines
    val prevByTrackId = prevStrips.filter { !it.isBus }.associateBy { it.targetTrackOrBusId }
    val changedByTrackId = nextStrips.filter { !it.isBus }.mapNotNull { next ->
        val prev = prevByTrackId[next.targetTrackOrBusId]
        if (prev == null ||
            prev.isMuted != next.isMuted ||
            prev.isSolo != next.isSolo ||
            prev.isSoloSafe != next.isSoloSafe
        ) {
            next.targetTrackOrBusId to next
        } else null
    }.toMap()
    if (changedByTrackId.isEmpty()) return timelines
    return timelines.map { tl ->
        if (tl.id != activeTimelineId) tl
        else tl.copy(
            tracks = tl.tracks.map { t ->
                val stripMatch = changedByTrackId[t.id]
                if (t.type == TrackType.AUDIO && stripMatch != null) {
                    t.copy(
                        isMuted = stripMatch.isMuted,
                        isSolo = stripMatch.isSolo,
                        isSoloSafe = stripMatch.isSoloSafe
                    )
                } else t
            }
        )
    }
}

/**
 * Resolves a Submix or Aux bus strip matching a routing token (by strip ID, bus index, or display name).
 * 日本語: ルーティング識別子（ID・バス番号・表示名）に一致する Submix または Aux バスを検索します。
 */
internal fun resolveNonMainBusByToken(
    strips: List<FairlightChannelStrip>,
    token: String
): FairlightChannelStrip? {
    val t = token.trim()
    if (t.isEmpty() ||
        t.equals("Bus 1", ignoreCase = true) ||
        t.equals("Main", ignoreCase = true) ||
        t.equals("Main Out", ignoreCase = true) ||
        t.equals("None", ignoreCase = true) ||
        t.equals("No Output", ignoreCase = true)
    ) {
        return null
    }
    return strips.firstOrNull { b ->
        b.isBus &&
            !b.busType.equals("Main", ignoreCase = true) &&
            !b.label.equals("Bus 1", ignoreCase = true) &&
            (b.id.equals(t, ignoreCase = true) ||
                b.targetTrackOrBusId.equals(t, ignoreCase = true) ||
                b.label.equals(t, ignoreCase = true))
    }
}

/**
 * Returns true if routing `sourceStripId` (via `busDestination` or `auxSends`) to `candidateDestination`
 * would form a cycle in the FlexBus routing graph.
 *
 * 日本語: `sourceStripId` を `candidateDestination` へルーティングした際に FlexBus グラフ内で循環（ループ）が生じる場合 `true` を返します。
 */
internal fun wouldCreateBusCycle(
    strips: List<FairlightChannelStrip>,
    sourceStripId: String,
    candidateDestination: String
): Boolean {
    val sourceBus = strips.firstOrNull { it.id == sourceStripId && it.isBus } ?: return false
    val firstHop = resolveNonMainBusByToken(strips, candidateDestination) ?: return false
    if (firstHop.id == sourceBus.id) return true
    val visited = HashSet<String>()
    val queue = ArrayDeque<FairlightChannelStrip>()
    queue.addLast(firstHop)
    while (queue.isNotEmpty()) {
        val cur = queue.removeFirst()
        if (!visited.add(cur.id)) continue
        if (cur.id == sourceBus.id) return true
        resolveNonMainBusByToken(strips, cur.busDestination)?.let { downstream ->
            if (downstream.id !in visited) queue.addLast(downstream)
        }
        cur.auxSends.forEach { send ->
            resolveNonMainBusByToken(strips, send.busId)?.let { sendTarget ->
                if (sendTarget.id !in visited) queue.addLast(sendTarget)
            }
        }
    }
    return false
}

/**
 * Linearly interpolates a sorted automation keyframe curve at the specified timeline [frame].
 * 日本語: ソート済みオートメーションキーフレーム列から指定フレーム位置の補間値を算出します。
 */
internal fun evaluateAutomationPointsAtFrame(
    points: List<KeyframePoint>?,
    frame: Long
): Float? {
    if (points.isNullOrEmpty()) return null
    val sorted = if (points.size <= 1) points else points.sortedBy { it.frameOffset }
    if (frame <= sorted.first().frameOffset) return sorted.first().value
    if (frame >= sorted.last().frameOffset) return sorted.last().value
    for (i in 0 until sorted.size - 1) {
        val a = sorted[i]
        val b = sorted[i + 1]
        if (frame in a.frameOffset..b.frameOffset) {
            val span = (b.frameOffset - a.frameOffset).toFloat()
            if (span <= 1e-4f) return b.value
            val u = ((frame - a.frameOffset).toFloat() / span).coerceIn(0f, 1f)
            return a.value + (b.value - a.value) * u
        }
    }
    return sorted.last().value
}

/**
 * Playhead-evaluated automation snapshot (`faderDb`, `pan`, `isMuted`) for live console & meter display.
 * 日本語: 現在フレームにおけるオートメーション評価値（フェーダー dB・パン・ミュート状態）のスナップショット。
 */
internal data class LiveStripAutomatedReadout(
    val faderDb: Float,
    val panX: Float,
    val autoMute: Boolean?
)

/**
 * Evaluates active automation curves on [strip] at [playheadFrame] when automation reading is enabled.
 * 日本語: オートメーション読み取り有効時に、再生ヘッド位置におけるストリップのフェーダー・パン・ミュート値を算出します。
 */
internal fun evaluateStripLiveAutomatedState(
    strip: FairlightChannelStrip,
    playheadFrame: Long,
    automationEnabled: Boolean,
    automationMode: String
): LiveStripAutomatedReadout {
    val baseFader = (strip.faderDb.takeIf { it.isFinite() } ?: 0f).coerceIn(-100f, 10f)
    val basePanX = (strip.panX.takeIf { it.isFinite() } ?: 0f).coerceIn(-1f, 1f)
    if (!automationEnabled || automationMode.equals("Off", ignoreCase = true) || strip.automationCurves.isEmpty()) {
        return LiveStripAutomatedReadout(faderDb = baseFader, panX = basePanX, autoMute = null)
    }
    val curveFader = evaluateAutomationPointsAtFrame(
        strip.automationCurves["faderDb"] ?: strip.automationCurves["fader"],
        playheadFrame
    )
    val curveTrim = evaluateAutomationPointsAtFrame(strip.automationCurves["faderTrimDb"], playheadFrame) ?: 0f
    val effFader = ((curveFader ?: baseFader) + curveTrim).coerceIn(-100f, 10f)
    val effPanX = (evaluateAutomationPointsAtFrame(strip.automationCurves["panX"], playheadFrame) ?: basePanX).coerceIn(-1f, 1f)
    val curveMute = evaluateAutomationPointsAtFrame(strip.automationCurves["mute"], playheadFrame)
    return LiveStripAutomatedReadout(
        faderDb = effFader,
        panX = effPanX,
        autoMute = curveMute?.let { it >= 0.5f }
    )
}

/**
 * Applies an atomic single-strip update inside the active project's `fairlightStrips` list.
 * 日本語: アクティブプロジェクト内の単一チャンネルストリップをアトミックに更新します。
 */
internal fun mutateStrip(
    controller: ResolveController,
    currentStrips: List<FairlightChannelStrip>,
    stripId: String,
    bannerMessage: String? = null,
    transform: (FairlightChannelStrip) -> FairlightChannelStrip
) {
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = bannerMessage
    ) { proj ->
        val activeId = proj.activeTimeline?.id
        val base = ensureChannelStripsForTracks(
            if (proj.fairlightStrips.isEmpty()) currentStrips else proj.fairlightStrips,
            proj.activeTimeline?.tracks ?: emptyList()
        )
        val nextStrips = base.map { s -> if (s.id == stripId) transform(s) else s }
        val nextTimelines = syncTimelineTracksFromStrips(proj.timelines, activeId, base, nextStrips)
        proj.copy(
            timelines = nextTimelines,
            fairlightStrips = nextStrips
        )
    }
}

/**
 * Applies a strip mutation while honoring Link Group EQ/Dynamics/Fader/Relative-Pan/Mute/Solo propagation!
 *
 * 日本語: リンクグループ設定（EQ・ダイナミクス・フェーダー・相対パン・ミュート／ソロ連動）を維持しながらチャンネルストリップを更新します。
 */
internal fun mutateStripWithLinking(
    controller: ResolveController,
    project: ResolveProject,
    currentStrips: List<FairlightChannelStrip>,
    stripId: String,
    bannerMessage: String? = null,
    faderDeltaDb: Float? = null,
    transform: (FairlightChannelStrip) -> FairlightChannelStrip
) {
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = bannerMessage
    ) { proj ->
        val activeId = proj.activeTimeline?.id
        val base = ensureChannelStripsForTracks(
            if (proj.fairlightStrips.isEmpty()) currentStrips else proj.fairlightStrips,
            proj.activeTimeline?.tracks ?: emptyList()
        )
        val primary = base.firstOrNull { it.id == stripId } ?: return@mutateProject proj
        val updatedPrimary = transform(primary)
        val linkGroup = proj.linkGroups.firstOrNull { g ->
            (primary.linkGroupId != null && g.id == primary.linkGroupId) ||
                primary.targetTrackOrBusId in g.trackIds
        }
        val dPanX = updatedPrimary.panX - primary.panX
        val dPanY = updatedPrimary.panY - primary.panY
        val dPanZ = updatedPrimary.panZ - primary.panZ
        val dSpread = updatedPrimary.spread - primary.spread
        val dDiv = updatedPrimary.divergence - primary.divergence
        val dLfe = updatedPrimary.lfeLevelDb - primary.lfeLevelDb
        val nextStrips = base.map { s ->
            when {
                s.id == stripId -> updatedPrimary
                linkGroup != null && ((s.linkGroupId == linkGroup.id) || (s.targetTrackOrBusId in linkGroup.trackIds)) -> {
                    var linked = s
                    if (faderDeltaDb != null && linkGroup.linkFader) {
                        linked = linked.copy(faderDb = (linked.faderDb + faderDeltaDb).coerceIn(-100f, 10f))
                    }
                    if (linkGroup.linkPan && (
                            dPanX != 0f || dPanY != 0f || dPanZ != 0f ||
                                dSpread != 0f || dDiv != 0f || dLfe != 0f
                            )
                    ) {
                        linked = linked.copy(
                            panX = (linked.panX + dPanX).coerceIn(-1f, 1f),
                            panY = (linked.panY + dPanY).coerceIn(-1f, 1f),
                            panZ = (linked.panZ + dPanZ).coerceIn(-1f, 1f),
                            spread = (linked.spread + dSpread).coerceIn(0f, 1f),
                            divergence = (linked.divergence + dDiv).coerceIn(0f, 1f),
                            lfeLevelDb = (linked.lfeLevelDb + dLfe).coerceIn(-100f, 6f)
                        )
                    }
                    if (linkGroup.linkEq && (updatedPrimary.eqBands != primary.eqBands || updatedPrimary.eqEnabled != primary.eqEnabled || updatedPrimary.eqPersonality != primary.eqPersonality)) {
                        linked = linked.copy(
                            eqEnabled = updatedPrimary.eqEnabled,
                            eqPersonality = updatedPrimary.eqPersonality,
                            eqBands = updatedPrimary.eqBands
                        )
                    }
                    if (linkGroup.linkDynamics && updatedPrimary.dynamics != primary.dynamics) {
                        linked = linked.copy(dynamics = updatedPrimary.dynamics)
                    }
                    if (linkGroup.linkMute && updatedPrimary.isMuted != primary.isMuted) {
                        linked = linked.copy(isMuted = updatedPrimary.isMuted)
                    }
                    if (linkGroup.linkSolo && updatedPrimary.isSolo != primary.isSolo) {
                        linked = linked.copy(isSolo = updatedPrimary.isSolo)
                    }
                    linked
                }
                else -> s
            }
        }
        val nextTimelines = syncTimelineTracksFromStrips(proj.timelines, activeId, base, nextStrips)
        proj.copy(
            timelines = nextTimelines,
            fairlightStrips = nextStrips
        )
    }
}

/**
 * Records Touch/Latch/Trim automation curve keyframes on `strip.automationCurves` when Automation Write is active.
 *
 * 日本語: オートメーション書き込み有効時（Touch／Latch／Trim）、`strip.automationCurves` 上の現在フレームへキーフレームを記録・更新します。
 */
internal fun upsertAutomationPoint(
    curves: Map<String, List<KeyframePoint>>,
    paramKey: String,
    frame: Long,
    value: Float
): Map<String, List<KeyframePoint>> {
    val updated = LinkedHashMap<String, List<KeyframePoint>>(curves)
    val existing = (updated[paramKey] ?: emptyList()).toMutableList()
    val nearIdx = existing.indexOfFirst { abs(it.frameOffset - frame) <= 1L }
    val pt = KeyframePoint(frameOffset = frame.coerceAtLeast(0L), value = value, interpolation = "Linear")
    if (nearIdx >= 0) {
        existing[nearIdx] = pt
    } else {
        existing.add(pt)
        existing.sortBy { it.frameOffset }
    }
    updated[paramKey] = existing
    if (paramKey == "faderDb") {
        updated["fader"] = existing
    }
    return updated
}

/**
 * Mutates a channel strip parameter while recording automation keyframes if Touch/Latch/Trim write is active.
 * 日本語: Touch／Latch／Trim 書き込みモードに応じてオートメーションキーフレームを記録しながらストリップを更新します。
 */
internal fun mutateStripWithAutomation(
    controller: ResolveController,
    state: ResolveWorkspaceState,
    timeline: TimelineModel,
    currentStrips: List<FairlightChannelStrip>,
    stripId: String,
    autoParam: String,
    autoValue: Float,
    faderDeltaDb: Float? = null,
    transform: (FairlightChannelStrip) -> FairlightChannelStrip
) {
    val mode = state.fairlightAutomationMode
    val isTouch = state.fairlightAutomationEnabled && mode.equals("Touch", ignoreCase = true)
    val isLatch = state.fairlightAutomationEnabled && mode.equals("Latch", ignoreCase = true)
    val isTrim = state.fairlightAutomationEnabled && mode.equals("Trim", ignoreCase = true)
    val writeAuto = isTouch || isLatch || isTrim
    val ph = timeline.playheadFrame
    val effectiveRecordParam = if (isTrim && autoParam == "faderDb") "faderTrimDb" else autoParam

    if (writeAuto) {
        val token = "$stripId::$effectiveRecordParam"
        controller.updateUi { ui ->
            ui.copy(
                adrSessionUi = ui.adrSessionUi.copy(
                    touchedAutomationParams = ui.adrSessionUi.touchedAutomationParams + token,
                    latchedAutomationParams = if (isLatch) ui.adrSessionUi.latchedAutomationParams + token else ui.adrSessionUi.latchedAutomationParams
                )
            )
        }
    }

    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = null
    ) { proj ->
        val activeId = proj.activeTimeline?.id
        val base = ensureChannelStripsForTracks(
            if (proj.fairlightStrips.isEmpty()) currentStrips else proj.fairlightStrips,
            proj.activeTimeline?.tracks ?: emptyList()
        )
        val primary = base.firstOrNull { it.id == stripId } ?: return@mutateProject proj
        val transformedPrimary = transform(primary)
        // In Trim mode on faderDb, preserve base `faderDb` and existing `"faderDb"` curve, writing delta strictly to `"faderTrimDb"`!
        val primaryBaseAtPh = evaluateAutomationPointsAtFrame(
            primary.automationCurves["faderDb"] ?: primary.automationCurves["fader"],
            ph
        ) ?: primary.faderDb
        val primaryTrimDelta = (autoValue - primaryBaseAtPh).coerceIn(-40f, 40f)
        val updatedPrimary = if (writeAuto) {
            if (isTrim && autoParam == "faderDb") {
                transformedPrimary.copy(
                    faderDb = primary.faderDb,
                    automationCurves = upsertAutomationPoint(primary.automationCurves, "faderTrimDb", ph, primaryTrimDelta)
                )
            } else {
                transformedPrimary.copy(
                    automationCurves = upsertAutomationPoint(transformedPrimary.automationCurves, autoParam, ph, autoValue)
                )
            }
        } else {
            transformedPrimary
        }

        val linkGroup = proj.linkGroups.firstOrNull { g ->
            (primary.linkGroupId != null && g.id == primary.linkGroupId) ||
                primary.targetTrackOrBusId in g.trackIds
        }
        val dPanX = transformedPrimary.panX - primary.panX
        val dPanY = transformedPrimary.panY - primary.panY
        val dPanZ = transformedPrimary.panZ - primary.panZ
        val dSpread = transformedPrimary.spread - primary.spread
        val dDiv = transformedPrimary.divergence - primary.divergence
        val dLfe = transformedPrimary.lfeLevelDb - primary.lfeLevelDb

        val nextStrips = base.map { s ->
            when {
                s.id == stripId -> updatedPrimary
                linkGroup != null && ((s.linkGroupId == linkGroup.id) || (s.targetTrackOrBusId in linkGroup.trackIds)) -> {
                    var linked = s
                    if (faderDeltaDb != null && linkGroup.linkFader && !(isTrim && autoParam == "faderDb")) {
                        linked = linked.copy(faderDb = (linked.faderDb + faderDeltaDb).coerceIn(-100f, 10f))
                    }
                    if (linkGroup.linkPan && (
                            dPanX != 0f || dPanY != 0f || dPanZ != 0f ||
                                dSpread != 0f || dDiv != 0f || dLfe != 0f
                            )
                    ) {
                        linked = linked.copy(
                            panX = (linked.panX + dPanX).coerceIn(-1f, 1f),
                            panY = (linked.panY + dPanY).coerceIn(-1f, 1f),
                            panZ = (linked.panZ + dPanZ).coerceIn(-1f, 1f),
                            spread = (linked.spread + dSpread).coerceIn(0f, 1f),
                            divergence = (linked.divergence + dDiv).coerceIn(0f, 1f),
                            lfeLevelDb = (linked.lfeLevelDb + dLfe).coerceIn(-100f, 6f)
                        )
                    }
                    if (writeAuto) {
                        when {
                            autoParam == "faderDb" && linkGroup.linkFader -> {
                                if (isTrim) {
                                    linked = linked.copy(
                                        automationCurves = upsertAutomationPoint(linked.automationCurves, "faderTrimDb", ph, primaryTrimDelta)
                                    )
                                } else {
                                    linked = linked.copy(
                                        automationCurves = upsertAutomationPoint(linked.automationCurves, "faderDb", ph, linked.faderDb)
                                    )
                                }
                            }
                            autoParam == "panX" && linkGroup.linkPan -> {
                                linked = linked.copy(
                                    automationCurves = upsertAutomationPoint(linked.automationCurves, "panX", ph, linked.panX)
                                )
                            }
                            autoParam == "mute" && linkGroup.linkMute -> {
                                linked = linked.copy(
                                    automationCurves = upsertAutomationPoint(linked.automationCurves, "mute", ph, autoValue)
                                )
                            }
                        }
                    }
                    linked
                }
                else -> s
            }
        }
        val nextTimelines = syncTimelineTracksFromStrips(proj.timelines, activeId, base, nextStrips)
        proj.copy(
            timelines = nextTimelines,
            fairlightStrips = nextStrips
        )
    }
}

/**
 * Applies an editorial mutation to the active timeline with undo-domain history recording.
 * 日本語: Undo 履歴への記録を伴ってアクティブタイムラインの状態を更新します。
 */
internal fun mutateTimeline(
    controller: ResolveController,
    bannerMessage: String? = null,
    transform: (TimelineModel) -> TimelineModel
) {
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = bannerMessage
    ) { proj ->
        val activeId = proj.activeTimeline?.id
        proj.copy(
            timelines = proj.timelines.map { tl -> if (tl.id == activeId) transform(tl) else tl }
        )
    }
}

/**
 * Toggles mute or solo on an audio track while propagating linked group membership across strips and tracks.
 * 日本語: リンクグループ連動を反映しながらオーディオトラックのミュートまたはソロを切り替えます。
 */
internal fun toggleTrackMuteOrSoloLinked(
    controller: ResolveController,
    project: ResolveProject,
    track: TimelineTrack,
    toggleSolo: Boolean
) {
    val linkedTrackIds = project.linkGroups
        .filter { g -> track.id in g.trackIds && (if (toggleSolo) g.linkSolo else g.linkMute) }
        .flatMap { it.trackIds }
        .toSet() + track.id
    val nextVal = if (toggleSolo) !track.isSolo else !track.isMuted
    controller.mutateProject(domain = UndoStackDomain.TIMELINE_EDITORIAL, bannerMessage = null) { proj ->
        val activeId = proj.activeTimeline?.id
        val nextTimelines = proj.timelines.map { tl ->
            if (tl.id != activeId) tl
            else tl.copy(
                tracks = tl.tracks.map { t ->
                    if (t.id in linkedTrackIds) {
                        if (toggleSolo) t.copy(isSolo = nextVal) else t.copy(isMuted = nextVal)
                    } else t
                }
            )
        }
        val activeTracks = nextTimelines.firstOrNull { it.id == activeId }?.tracks ?: emptyList()
        val baseStrips = ensureChannelStripsForTracks(proj.fairlightStrips, activeTracks)
        val nextStrips = baseStrips.map { s ->
            if (!s.isBus && s.targetTrackOrBusId in linkedTrackIds) {
                if (toggleSolo) s.copy(isSolo = nextVal) else s.copy(isMuted = nextVal)
            } else s
        }
        proj.copy(timelines = nextTimelines, fairlightStrips = nextStrips)
    }
}

/**
 * Splits an audio clip at [splitFrame] while preserving fades, clip gain keyframes, and source offsets.
 * 日本語: フェード・クリップゲインキーフレーム・ソースオフセットを維持したまま指定フレームで音声クリップを分割します。
 */
internal fun splitAudioClipAtFrame(
    controller: ResolveController,
    state: ResolveWorkspaceState,
    timeline: TimelineModel,
    clip: TimelineClip,
    rawCutFrame: Long,
    snapEnabled: Boolean = false,
    pxPerFramePx: Float = 2f
) {
    var cutFrame = rawCutFrame
    if (snapEnabled) {
        val snapRadiusFrames = max(2L, (8f / pxPerFramePx.coerceAtLeast(0.2f)).roundToLong()).coerceAtMost(12L)
        val snapCandidates = buildList {
            add(timeline.playheadFrame)
            timeline.markInFrame?.let { add(it) }
            timeline.markOutFrame?.let { add(it) }
            timeline.markers.forEach { add(it.frameId) }
            timeline.clips.forEach { c ->
                if (c.id != clip.id) {
                    add(c.recordStartFrame)
                    add(c.recordEndFrame)
                }
            }
        }
        var bestDist = snapRadiusFrames + 1L
        for (cand in snapCandidates) {
            if (cand <= clip.recordStartFrame || cand >= clip.recordEndFrame) continue
            val d = abs(cand - rawCutFrame)
            if (d <= snapRadiusFrames && d < bestDist) {
                bestDist = d
                cutFrame = cand
            }
        }
    }
    if (cutFrame <= clip.recordStartFrame || cutFrame >= clip.recordEndFrame) {
        if (clip.durationFrames >= 2L) {
            cutFrame = rawCutFrame.coerceIn(clip.recordStartFrame + 1L, clip.recordEndFrame - 1L)
        } else {
            controller.updateUi { it.copy(statusBannerMessage = "Clip '${clip.name}' is 1 frame long and cannot be split") }
            return
        }
    }
    val targets = if (state.editLinkedSelection && clip.linkedClipId != null) {
        setOf(clip.id, clip.linkedClipId)
    } else {
        setOf(clip.id)
    }
    mutateTimeline(controller, "Split audio clip '${clip.name}' at frame $cutFrame") { tl ->
        TimelineEditEngine.bladeSplitAtFrame(tl, cutFrame, targets)
    }
}

/**
 * Splits selected (or all unlocked) audio clips intersecting the current timeline playhead frame.
 * 日本語: 再生ヘッド位置と交差する選択中（または未ロック）の音声クリップを分割します。
 */
internal fun splitAudioClipAtPlayhead(
    controller: ResolveController,
    state: ResolveWorkspaceState,
    timeline: TimelineModel,
    clip: TimelineClip
) {
    val ph = timeline.playheadFrame
    if (ph <= clip.recordStartFrame || ph >= clip.recordEndFrame) {
        controller.updateUi { it.copy(statusBannerMessage = "Move playhead inside '${clip.name}' to split audio clip") }
        return
    }
    splitAudioClipAtFrame(
        controller = controller,
        state = state,
        timeline = timeline,
        clip = clip,
        rawCutFrame = ph,
        snapEnabled = false
    )
}

/**
 * Lifts or ripple-deletes the active audio range selection (`[startFrame, endFrame)`) while honoring Sync Lock.
 * 日本語: シンクロック設定を考慮しつつ、選択中のオーディオ範囲（`[startFrame, endFrame)`）を削除します。
 */
internal fun deleteActiveFairlightRange(
    controller: ResolveController,
    range: FairlightTimeRange,
    ripple: Boolean
) {
    if (range.endFrame <= range.startFrame) return
    val label = if (ripple) {
        "Ripple deleted Audio range [${range.startFrame}..${range.endFrame}]"
    } else {
        "Deleted Audio range [${range.startFrame}..${range.endFrame}]"
    }
    mutateTimeline(controller, label) { tl ->
        TimelineEditEngine.deleteFairlightRange(tl, range, ripple = ripple)
    }
    controller.updateUi { it.copy(fairlightRangeSelection = null) }
}

/**
 * Evaluates a clip's static volume plus keyframed clip-gain curve (in dB) at [localFrame].
 * 日本語: クリップ内ローカルフレーム位置におけるクリップ音量（基本値＋ゲインキーフレーム補間 dB）を計算します。
 */
internal fun evaluateClipVolumeDbAtLocalFrame(
    keyframes: List<KeyframePoint>,
    localFrame: Long,
    fallbackDb: Float
): Float {
    if (keyframes.isEmpty()) return fallbackDb
    val sorted = keyframes.sortedBy { it.frameOffset }
    if (localFrame <= sorted.first().frameOffset) return sorted.first().value
    if (localFrame >= sorted.last().frameOffset) return sorted.last().value
    for (i in 0 until sorted.size - 1) {
        val a = sorted[i]
        val b = sorted[i + 1]
        if (localFrame in a.frameOffset..b.frameOffset) {
            val span = (b.frameOffset - a.frameOffset).toFloat().coerceAtLeast(1f)
            val t = ((localFrame - a.frameOffset).toFloat() / span).coerceIn(0f, 1f)
            return a.value + (b.value - a.value) * t
        }
    }
    return fallbackDb
}

/**
 * Normalizes a timeline audio clip's peak or target level by adjusting its clip volume dB offset.
 * 日本語: 音声クリップのピーク解析に基づきターゲットレベルへクリップ音量（dB）をノーマライズします。
 */
internal fun normalizeAudioClip(
    controller: ResolveController,
    project: ResolveProject,
    clipId: String
) {
    val targetLufs = (project.settings.targetLoudnessLufs.takeIf { it.isFinite() } ?: -14.0).coerceIn(-60.0, 0.0)
    controller.normalizeTimelineAudioClip(clipId, targetLufs)
}

/**
 * Appends a new mono/stereo/surround audio track and its paired [FairlightChannelStrip] to the active timeline.
 * 日本語: 指定チャンネル構成の新規オーディオトラックと対応するチャンネルストリップを追加します。
 */
internal fun addFairlightAudioTrack(
    controller: ResolveController,
    timeline: TimelineModel,
    currentStrips: List<FairlightChannelStrip>,
    audioFormat: String = "2.0",
    formatLabel: String = "Stereo"
) {
    val nextIndex = (timeline.tracks.filter { it.type == TrackType.AUDIO }.maxOfOrNull { it.index } ?: 0) + 1
    val usedIds = timeline.tracks.map { it.id }.toSet()
    val newTrackId = if ("a$nextIndex" !in usedIds) "a$nextIndex" else "a${nextIndex}_${UUID.randomUUID().toString().take(4)}"
    val newTrack = TimelineTrack(
        id = newTrackId,
        type = TrackType.AUDIO,
        index = nextIndex,
        name = "Audio $nextIndex",
        audioFormat = audioFormat
    )
    val newStrip = FairlightChannelStrip(
        id = "strip_$newTrackId",
        targetTrackOrBusId = newTrackId,
        label = "Audio $nextIndex",
        isBus = false,
        busFormat = audioFormat
    )
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Added $formatLabel Audio Track $nextIndex"
    ) { proj ->
        val activeId = proj.activeTimeline?.id
        val baseStrips = ensureChannelStripsForTracks(
            if (proj.fairlightStrips.isEmpty()) currentStrips else proj.fairlightStrips,
            proj.activeTimeline?.tracks ?: timeline.tracks
        )
        val busIdx = baseStrips.indexOfFirst { it.isBus }.let { if (it >= 0) it else baseStrips.size }
        val updatedStrips = baseStrips.toMutableList().apply { add(busIdx, newStrip) }
        proj.copy(
            timelines = proj.timelines.map { tl ->
                if (tl.id == activeId) tl.copy(tracks = tl.tracks + newTrack) else tl
            },
            fairlightStrips = updatedStrips
        )
    }
}

/**
 * Clones an existing audio track (including all clips and channel strip DSP settings) directly below the source track.
 * 日本語: 既存オーディオトラック（全クリップおよびストリップ DSP 設定を含む）を直下へ複製します。
 */
internal fun duplicateFairlightAudioTrack(
    controller: ResolveController,
    timeline: TimelineModel,
    currentStrips: List<FairlightChannelStrip>,
    sourceTrack: TimelineTrack,
    sourceStrip: FairlightChannelStrip?
) {
    val nextIndex = (timeline.tracks.filter { it.type == TrackType.AUDIO }.maxOfOrNull { it.index } ?: 0) + 1
    val usedIds = timeline.tracks.map { it.id }.toSet()
    val newTrackId = if ("a$nextIndex" !in usedIds) "a$nextIndex" else "a${nextIndex}_${UUID.randomUUID().toString().take(4)}"
    val dupName = "${sourceTrack.name} Copy"
    val dupTrack = sourceTrack.copy(
        id = newTrackId,
        index = nextIndex,
        name = dupName
    )
    val dupStrip = (sourceStrip ?: FairlightChannelStrip(
        id = "strip_$newTrackId",
        targetTrackOrBusId = newTrackId,
        label = dupName,
        isBus = false,
        busFormat = sourceTrack.audioFormat
    )).copy(
        id = "strip_$newTrackId",
        targetTrackOrBusId = newTrackId,
        label = dupName,
        linkGroupId = null,
        inserts = sourceStrip?.inserts?.map { it.copy(id = "flfx_${UUID.randomUUID().toString().take(6)}") }.orEmpty()
    )
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Duplicated Track '${sourceTrack.name}' -> '$dupName'"
    ) { proj ->
        val activeId = proj.activeTimeline?.id
        val baseStrips = ensureChannelStripsForTracks(
            if (proj.fairlightStrips.isEmpty()) currentStrips else proj.fairlightStrips,
            proj.activeTimeline?.tracks ?: timeline.tracks
        )
        val busIdx = baseStrips.indexOfFirst { it.isBus }.let { if (it >= 0) it else baseStrips.size }
        val updatedStrips = baseStrips.toMutableList().apply { add(busIdx, dupStrip) }
        proj.copy(
            timelines = proj.timelines.map { tl ->
                if (tl.id == activeId) {
                    val clonedClips = tl.clips
                        .filter { it.trackType == TrackType.AUDIO && it.trackIndex == sourceTrack.index }
                        .map { c ->
                            c.copy(
                                id = "tl_clip_a${nextIndex}_${UUID.randomUUID().toString().take(6)}",
                                trackIndex = nextIndex,
                                linkedClipId = null
                            )
                        }
                    tl.copy(tracks = tl.tracks + dupTrack, clips = tl.clips + clonedClips)
                } else tl
            },
            fairlightStrips = updatedStrips
        )
    }
}

/**
 * Removes an audio track and its paired channel strip from the active timeline and project.
 * 日本語: 指定されたオーディオトラックと対応するチャンネルストリップを削除します。
 */
internal fun deleteFairlightAudioTrack(
    controller: ResolveController,
    timeline: TimelineModel,
    currentStrips: List<FairlightChannelStrip>,
    targetTrack: TimelineTrack
) {
    val audioTrackCount = timeline.tracks.count { it.type == TrackType.AUDIO }
    if (audioTrackCount <= 1) {
        controller.updateUi { it.copy(statusBannerMessage = "Cannot delete the last remaining audio track") }
        return
    }
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Deleted Audio Track '${targetTrack.name}'"
    ) { proj ->
        val activeId = proj.activeTimeline?.id
        val updatedTimelines = proj.timelines.map { tl ->
            if (tl.id != activeId) tl else {
                val keptTracks = tl.tracks.filterNot { it.id == targetTrack.id }.map { t ->
                    if (t.type == TrackType.AUDIO && t.index > targetTrack.index) {
                        t.copy(index = t.index - 1)
                    } else t
                }
                val keptClips = tl.clips.filterNot {
                    it.trackType == TrackType.AUDIO && it.trackIndex == targetTrack.index
                }.map { c ->
                    if (c.trackType == TrackType.AUDIO && c.trackIndex > targetTrack.index) {
                        c.copy(trackIndex = c.trackIndex - 1)
                    } else c
                }
                tl.copy(tracks = keptTracks, clips = keptClips)
            }
        }
        val activeAfter = updatedTimelines.firstOrNull { it.id == activeId }
        val baseStrips = if (proj.fairlightStrips.isEmpty()) currentStrips else proj.fairlightStrips
        val filteredStrips = baseStrips.filterNot { !it.isBus && it.targetTrackOrBusId == targetTrack.id }
        val syncedStrips = if (activeAfter != null) {
            ensureChannelStripsForTracks(filteredStrips, activeAfter.tracks)
        } else filteredStrips
        val updatedGroups = proj.linkGroups.mapNotNull { g ->
            val rem = g.trackIds.filterNot { it == targetTrack.id }
            if (rem.isEmpty()) null else g.copy(trackIds = rem)
        }
        proj.copy(
            timelines = updatedTimelines,
            fairlightStrips = syncedStrips,
            linkGroups = updatedGroups
        )
    }
}

/**
 * Purges all unlocked audio tracks containing zero clips while keeping at least one audio track intact.
 * 日本語: 最低 1 トラックを残しつつ、クリップが存在しない空の未ロック音声トラックを一括削除します。
 */
internal fun deleteEmptyFairlightAudioTracks(
    controller: ResolveController,
    timeline: TimelineModel,
    currentStrips: List<FairlightChannelStrip>
) {
    val populatedAudioIndices = timeline.clips
        .filter { it.trackType == TrackType.AUDIO }
        .map { it.trackIndex }
        .toSet()
    val audioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }.sortedBy { it.index }
    val emptyTracks = audioTracks.filter { !it.isLocked && it.index !in populatedAudioIndices }
    if (emptyTracks.isEmpty()) {
        controller.updateUi { it.copy(statusBannerMessage = "No empty audio tracks to delete") }
        return
    }
    // Always preserve at least one audio track if every audio track is empty
    val tracksToDelete = if (emptyTracks.size >= audioTracks.size) {
        emptyTracks.drop(1)
    } else {
        emptyTracks
    }
    if (tracksToDelete.isEmpty()) {
        controller.updateUi { it.copy(statusBannerMessage = "Cannot delete the only remaining audio track") }
        return
    }
    val deleteIds = tracksToDelete.map { it.id }.toSet()
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Deleted ${tracksToDelete.size} empty audio track(s)"
    ) { proj ->
        val activeId = proj.activeTimeline?.id
        val updatedTimelines = proj.timelines.map { tl ->
            if (tl.id != activeId) tl else {
                val survivingAudio = tl.tracks
                    .filter { it.type == TrackType.AUDIO && it.id !in deleteIds }
                    .sortedBy { it.index }
                val indexRemap = survivingAudio.mapIndexed { i, t -> t.index to (i + 1) }.toMap()
                val nextTracks = tl.tracks.filterNot { it.id in deleteIds }.map { t ->
                    if (t.type == TrackType.AUDIO) {
                        t.copy(index = indexRemap[t.index] ?: t.index)
                    } else t
                }
                val nextClips = tl.clips.mapNotNull { c ->
                    if (c.trackType != TrackType.AUDIO) c else {
                        val mappedIdx = indexRemap[c.trackIndex]
                        mappedIdx?.let { c.copy(trackIndex = it) }
                    }
                }
                tl.copy(tracks = nextTracks, clips = nextClips)
            }
        }
        val activeAfter = updatedTimelines.firstOrNull { it.id == activeId }
        val baseStrips = (if (proj.fairlightStrips.isEmpty()) currentStrips else proj.fairlightStrips)
            .filterNot { !it.isBus && it.targetTrackOrBusId in deleteIds }
        val syncedStrips = if (activeAfter != null) {
            ensureChannelStripsForTracks(baseStrips, activeAfter.tracks)
        } else baseStrips
        val updatedGroups = proj.linkGroups.mapNotNull { g ->
            val rem = g.trackIds.filterNot { it in deleteIds }
            if (rem.isEmpty()) null else g.copy(trackIds = rem)
        }
        proj.copy(
            timelines = updatedTimelines,
            fairlightStrips = syncedStrips,
            linkGroups = updatedGroups
        )
    }
}

/**
 * Pastes copied audio clips onto the target track starting at [insertFrame] without overlapping downstream clips.
 * 日本語: クリップボード内の音声クリップを指定フレーム位置へペースト配置します。
 */
internal fun pasteClipboardAudioClipsAtFrame(
    controller: ResolveController,
    clipboardClips: List<TimelineClip>,
    targetTrackIndex: Int,
    insertFrame: Long
) {
    if (clipboardClips.isEmpty()) return
    val safeStart = insertFrame.coerceAtLeast(0L)
    val audioOrAll = clipboardClips.filter { it.trackType == TrackType.AUDIO }.ifEmpty { clipboardClips }
    val minStart = audioOrAll.minOf { it.recordStartFrame }
    val newIds = mutableSetOf<String>()
    mutateTimeline(controller, "Pasted ${audioOrAll.size} audio clip(s) at frame $safeStart") { tl ->
        val pasted = audioOrAll.map { src ->
            val newId = "tl_clip_a${targetTrackIndex}_${UUID.randomUUID().toString().take(6)}"
            newIds.add(newId)
            val offset = (src.recordStartFrame - minStart).coerceAtLeast(0L)
            src.copy(
                id = newId,
                trackType = TrackType.AUDIO,
                trackIndex = targetTrackIndex,
                recordStartFrame = safeStart + offset,
                linkedClipId = null
            )
        }
        // Trim or remove overlapped segments cleanly via overwrite semantics on targetTrackIndex
        var updatedTl = tl
        pasted.forEach { pc ->
            val pStart = pc.recordStartFrame
            val pEnd = pc.recordEndFrame
            val trimmedExisting = ArrayList<TimelineClip>(updatedTl.clips.size + 2)
            updatedTl.clips.forEach { existing ->
                if (existing.trackType != TrackType.AUDIO || existing.trackIndex != targetTrackIndex) {
                    trimmedExisting.add(existing)
                } else if (existing.recordEndFrame <= pStart || existing.recordStartFrame >= pEnd) {
                    trimmedExisting.add(existing)
                } else {
                    if (existing.recordStartFrame < pStart) {
                        trimmedExisting.add(existing.copy(durationFrames = pStart - existing.recordStartFrame))
                    }
                    if (existing.recordEndFrame > pEnd) {
                        val cutDelta = pEnd - existing.recordStartFrame
                        trimmedExisting.add(
                            existing.copy(
                                id = "${existing.id}_tail_${UUID.randomUUID().toString().take(4)}",
                                recordStartFrame = pEnd,
                                durationFrames = existing.recordEndFrame - pEnd,
                                sourceStartFrame = existing.sourceStartFrame + cutDelta
                            )
                        )
                    }
                }
            }
            trimmedExisting.add(pc)
            updatedTl = updatedTl.copy(clips = trimmedExisting)
        }
        updatedTl
    }
    if (newIds.isNotEmpty()) {
        controller.updateUi { it.copy(selectedTimelineClipIds = newIds) }
    }
}
