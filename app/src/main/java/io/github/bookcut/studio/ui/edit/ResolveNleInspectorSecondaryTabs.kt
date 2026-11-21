/**
 * BookCut Studio — Shared NLE Inspector Constants, Japanese Telop Palette & Secondary Tabs
 * (`ResolveNleInspectorSecondaryTabs.kt`).
 *
 * Defines shared inspector tab descriptors ([InspectorTabSpec]), built-in video/audio transition types,
 * broadcast Japanese Telop color swatches ([TelopColorSwatch], [JAPANESE_TELOP_COLOR_PALETTE]),
 * keyframe curve specs ([CurveParamSpec]), keyframe map helpers, and [NleInspectorSecondaryTabsContent]
 * rendering the `"Audio"`, `"Effects"`, `"Transition"`, `"Image"`, and `"File"` Inspector tabs.
 *
 * 【日本語概要】
 * BookCut Studio — NLEインスペクタ共通定数・日本語テロップ配色パレット＆補助5タブ描画 (`ResolveNleInspectorSecondaryTabs.kt`)。
 * インスペクタのタブ定義 ([InspectorTabSpec])、組み込みトランジション一覧、日本の放送テロップ向けカラーパレット
 * ([TelopColorSwatch], [JAPANESE_TELOP_COLOR_PALETTE])、キーフレーム曲線仕様 ([CurveParamSpec])、
 * および「オーディオ」「エフェクト」「トランジション」「イメージ」「ファイル」の5タブを描画する
 * [NleInspectorSecondaryTabsContent] を提供します。
 */

package io.github.bookcut.studio.ui.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Tab metadata entry for the 6-tab NLE Editorial Inspector (`Video`, `Audio`, `Effects`, `Transition`, `Image`, `File`).
 *
 * 【日本語】6タブNLEインスペクタの各タブID・英日ラベル・アイコンを定義するデータクラス。
 */
internal data class InspectorTabSpec(
    val id: String,
    val labelEn: String,
    val labelJa: String,
    val icon: ImageVector
)

internal val NLE_INSPECTOR_TABS = listOf(
    InspectorTabSpec("Video", "Video", "ビデオ", Icons.Default.Videocam),
    InspectorTabSpec("Audio", "Audio", "オーディオ", Icons.Default.MusicNote),
    InspectorTabSpec("Effects", "Effects", "エフェクト", Icons.Default.AutoFixHigh),
    InspectorTabSpec("Transition", "Transition", "トランジション", Icons.Default.CompareArrows),
    InspectorTabSpec("Image", "Image", "イメージ", Icons.Default.Image),
    InspectorTabSpec("File", "File", "ファイル", Icons.Default.Description)
)

internal val BUILT_IN_TRANSITION_TYPES = listOf(
    "Cross Dissolve",
    "Additive Dissolve",
    "Blur Dissolve",
    "Dip To Color Dissolve",
    "Non-Additive Dissolve",
    "Smooth Cut",
    "Barn Door",
    "Push",
    "Slide",
    "Split",
    "Oval Iris",
    "Diamond Iris",
    "Cross Fade 0 dB",
    "Cross Fade +3 dB",
    "Cross Fade -3 dB"
)

internal val TITLE_FONT_FAMILIES = listOf("Sans-Serif", "Serif", "Monospace", "Cursive")
internal val TITLE_FONT_WEIGHTS = listOf("Regular", "Medium", "SemiBold", "Bold", "Black")

/**
 * Named RGB color swatch used in Title, Japanese Broadcast Telop, Generator, and Dip-to-Color pickers.
 *
 * 【日本語】タイトル、放送用テロップ、ジェネレーター、ディップトゥカラー選択で用いる名前付きカラースウォッチ。
 */
internal data class TelopColorSwatch(
    val name: String,
    val hex: Long,
    val color: Color
)

internal val JAPANESE_TELOP_COLOR_PALETTE = listOf(
    TelopColorSwatch("White", 0xFFFFFFFFL, Color(0xFFFFFFFF)),
    TelopColorSwatch("Black", 0xFF000000L, Color(0xFF000000)),
    TelopColorSwatch("Yellow", 0xFFF1C40FL, Color(0xFFF1C40F)),
    TelopColorSwatch("Coral Red", 0xFFEE5340L, Color(0xFFEE5340)),
    TelopColorSwatch("Crimson", 0xFFD92525L, Color(0xFFD92525)),
    TelopColorSwatch("Royal Blue", 0xFF2858A8L, Color(0xFF2858A8)),
    TelopColorSwatch("Cyan", 0xFF18B5D8L, Color(0xFF18B5D8)),
    TelopColorSwatch("Emerald", 0xFF27AE60L, Color(0xFF27AE60)),
    TelopColorSwatch("Pink", 0xFFFF5E9CL, Color(0xFFFF5E9C)),
    TelopColorSwatch("Purple", 0xFF8E44ADL, Color(0xFF8E44AD)),
    TelopColorSwatch("Orange", 0xFFF39C12L, Color(0xFFF39C12)),
    TelopColorSwatch("Dark Navy", 0xFF141824L, Color(0xFF141824))
)

internal val TITLE_TEXT_COLOR_SWATCHES = listOf(
    0xFFFFFFFFL to Color(0xFFFFFFFF),
    0xFFFFD54FL to Color(0xFFFFD54F),
    0xFFFF5252L to Color(0xFFFF5252),
    0xFF4DD0E1L to Color(0xFF4DD0E1),
    0xFF81C784L to Color(0xFF81C784),
    0xFF000000L to Color(0xFF000000)
)

internal val TITLE_STROKE_BG_SWATCHES = listOf(
    0xFF000000L to Color(0xFF000000),
    0xFF1E2229L to Color(0xFF1E2229),
    0xFFE64B3DL to Color(0xFFE64B3D),
    0xFFFFFFFFL to Color(0xFFFFFFFF)
)

internal val GENERATOR_COLOR_SWATCHES = listOf(
    0xFF2858A8L to Color(0xFF2858A8),
    0xFFE86A33L to Color(0xFFE86A33),
    0xFF1F8A70L to Color(0xFF1F8A70),
    0xFF8E44ADL to Color(0xFF8E44AD),
    0xFFE64B3DL to Color(0xFFE64B3D),
    0xFFF4D03FL to Color(0xFFF4D03F),
    0xFFFFFFFFL to Color(0xFFFFFFFF),
    0xFF101216L to Color(0xFF101216)
)

internal val DIP_TO_COLOR_SWATCHES = listOf(
    0xFF000000L to Color(0xFF000000),
    0xFFFFFFFFL to Color(0xFFFFFFFF),
    0xFFE64B3DL to Color(0xFFE64B3D),
    0xFFF4B942L to Color(0xFFF4B942),
    0xFF2458A6L to Color(0xFF2458A6)
)

/**
 * Parameter range specification for the docked Keyframes & Curve Editor panel.
 *
 * 【日本語】ドック型キーフレーム＆カーブエディタで編集可能なパラメータ名・キー・最小／最大値域仕様。
 */
internal data class CurveParamSpec(
    val label: String,
    val key: String,
    val minVal: Float,
    val maxVal: Float,
    val isAudio: Boolean = false
) {
    fun toNormalized(raw: Float): Float {
        val span = (maxVal - minVal).takeIf { it > 0.0001f } ?: 1f
        return ((raw - minVal) / span).coerceIn(0f, 1f)
    }

    fun fromNormalized(norm: Float): Float {
        val n = norm.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        return (minVal + n * (maxVal - minVal)).coerceIn(minVal, maxVal)
    }
}

internal fun buildKeyframeCurveSpecs(tlW: Float, tlH: Float): List<CurveParamSpec> = listOf(
    CurveParamSpec("Opacity", "opacity", 0f, 100f),
    CurveParamSpec("Zoom X", "zoomX", 0.1f, 4.0f),
    CurveParamSpec("Zoom Y", "zoomY", 0.1f, 4.0f),
    CurveParamSpec("Pos X", "positionX", -tlW, tlW),
    CurveParamSpec("Pos Y", "positionY", -tlH, tlH),
    CurveParamSpec("Rotation", "rotationAngle", -360f, 360f),
    CurveParamSpec("Anchor X", "anchorX", -tlW, tlW),
    CurveParamSpec("Anchor Y", "anchorY", -tlH, tlH),
    CurveParamSpec("Pitch", "pitch", -1.5f, 1.5f),
    CurveParamSpec("Yaw", "yaw", -1.5f, 1.5f),
    CurveParamSpec("Crop L", "cropLeft", 0f, tlW),
    CurveParamSpec("Crop R", "cropRight", 0f, tlW),
    CurveParamSpec("Crop T", "cropTop", 0f, tlH),
    CurveParamSpec("Crop B", "cropBottom", 0f, tlH),
    CurveParamSpec("Volume dB", "audioVolumeDb", -60f, 24f, isAudio = true)
)

internal val KEYFRAME_CURVE_SPECS = buildKeyframeCurveSpecs(1920f, 1080f)


/**
 * Returns `true` when [clip] has at least one keyframe point recorded for parameter [key].
 *
 * 【日本語】指定されたパラメータ [key] に1つ以上のキーフレームが記録されているか判定します。
 */
internal fun isParamKeyframed(clip: TimelineClip, key: String): Boolean =
    clip.keyframes[key]?.isNotEmpty() == true

/**
 * Returns `true` when [clip] has a keyframe point at exact clip-local frame [offset] for [key].
 *
 * 【日本語】クリップ内ローカルオフセット [offset] にパラメータ [key] のキーフレームが存在するか判定します。
 */
internal fun isParamAtKeyframe(clip: TimelineClip, key: String, offset: Long): Boolean =
    clip.keyframes[key]?.any { it.frameOffset == offset } == true

/**
 * Inserts or replaces a [KeyframePoint] at [offset] inside [map] while preserving existing interpolation mode.
 *
 * 【日本語】既存の補間モード（Smooth等）を維持したまま、キーフレームマップの [offset] 位置へ値を挿入または更新します。
 */
internal fun upsertKeyframeInMap(
    map: Map<String, List<KeyframePoint>>,
    key: String,
    offset: Long,
    value: Float
): Map<String, List<KeyframePoint>> {
    val existingList = map[key].orEmpty()
    val prevInterp = existingList.firstOrNull { it.frameOffset == offset }?.interpolation ?: "Smooth"
    val updated = (existingList.filterNot { it.frameOffset == offset } + KeyframePoint(offset, value, prevInterp))
        .sortedBy { it.frameOffset }
    return map + (key to updated)
}

/**
 * Renders the secondary NLE Inspector tabs (`Audio`, `Effects`, `Transition`, `Image`, `File`),
 * including linked-audio Volume/Pan/Fades/Ducking/Normalize/Pitch/Voice-Isolation/Dialogue-Leveler,
 * Studio FX & OGraf effect stacks, Start/End transition curves, Super Scale & Retime Process, and Clip Color.
 *
 * 【日本語】NLEインスペクタの補助5タブ（「オーディオ」「エフェクト」「トランジション」「イメージ」「ファイル」）を描画します。
 * リンク音声の音量・パン・フェード・ダッキング・正規化・ピッチ・ボイスアイソレーション・ダイアログレベラー、
 * エフェクト＆OGrafパラメータ、前後トランジション設定、スーパースケール＆リタイム補間、ファイル情報・クリップカラーを制御します。
 */
@Composable
internal fun NleInspectorSecondaryTabsContent(
    activeTab: String,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel?,
    selectedClip: TimelineClip,
    linkedAudioClip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    props: TimelineClipProperties,
    playheadFrame: Long,
    activeAudioTargetIds: () -> Set<String>,
    presetsFor: (InspectorSectionType) -> List<InspectorPreset>,
    onMutateSelectedClip: (String?, (TimelineClip) -> TimelineClip) -> Unit,
    onMutateAudioClipAndProps: (String?, (TimelineClip) -> TimelineClip) -> Unit
) {
    fun mutateSelectedClip(banner: String? = null, mutator: (TimelineClip) -> TimelineClip) {
        onMutateSelectedClip(banner, mutator)
    }
    fun mutateProps(mutator: (TimelineClipProperties) -> TimelineClipProperties) {
        mutateSelectedClip(null) { c -> c.copy(properties = mutator(c.properties)) }
    }
    fun mutateAudioClipAndProps(banner: String? = null, mutator: (TimelineClip) -> TimelineClip) {
        onMutateAudioClipAndProps(banner, mutator)
    }
    fun mutateAudioProps(banner: String? = null, mutator: (TimelineClipProperties) -> TimelineClipProperties) {
        mutateAudioClipAndProps(banner) { c -> c.copy(properties = mutator(c.properties)) }
    }

    when (activeTab) {
                // Audio Tab: Volume/Pan, Fades, Ducking, Normalize, Pitch, Voice AI — オーディオタブ
                "Audio" -> {
                    val audioClip = linkedAudioClip ?: selectedClip
                    val aProps = audioClip.properties
                    val audioLocalOffset = (playheadFrame - audioClip.recordStartFrame)
                        .coerceIn(0L, audioClip.durationFrames.coerceAtLeast(0L))
                    val isVolKeyframed = isParamKeyframed(audioClip, "audioVolumeDb")
                    val isVolAtKf = isParamAtKeyframe(audioClip, "audioVolumeDb", audioLocalOffset)
                    val dispVolDb = if (isVolKeyframed) {
                        TimelineFrameCompositor.evaluateClipKeyframedValue(audioClip, "audioVolumeDb", aProps.audioVolumeDb, playheadFrame)
                    } else {
                        aProps.audioVolumeDb
                    }

                    ResolveInspectorSection(
                        title = "Volume and Pan",
                        initiallyExpanded = true,
                        presets = presetsFor(InspectorSectionType.AUDIO_VOLUME_PAN),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.AUDIO_VOLUME_PAN, aProps) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeAudioTargetIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = {
                            mutateAudioClipAndProps("Reset Audio Volume & Pan") { c ->
                                c.copy(
                                    properties = c.properties.copy(audioVolumeDb = 0f, audioPan = 0f),
                                    keyframes = c.keyframes - "audioVolumeDb" - "volume"
                                )
                            }
                        }
                    ) {
                        ResolveParameterSlider(
                            label = "Volume (dB)",
                            value = dispVolDb,
                            valueRange = -100f..30f,
                            onValueChange = { v ->
                                mutateAudioClipAndProps { c ->
                                    val cOff = (playheadFrame - c.recordStartFrame).coerceIn(0L, c.durationFrames.coerceAtLeast(0L))
                                    val nextKfs = if (c.keyframes["audioVolumeDb"]?.isNotEmpty() == true) {
                                        upsertKeyframeInMap(c.keyframes, "audioVolumeDb", cOff, v)
                                    } else {
                                        c.keyframes
                                    }
                                    c.copy(properties = c.properties.copy(audioVolumeDb = v), keyframes = nextKfs)
                                }
                            },
                            defaultValue = 0f,
                            decimals = 2,
                            isKeyframed = isVolKeyframed,
                            isAtKeyframe = isVolAtKf,
                            onToggleKeyframe = {
                                mutateAudioClipAndProps("Toggled Audio Volume keyframe") { c ->
                                    val cOff = (playheadFrame - c.recordStartFrame).coerceIn(0L, c.durationFrames.coerceAtLeast(0L))
                                    val existing = c.keyframes["audioVolumeDb"].orEmpty()
                                    val nextMap = if (existing.any { it.frameOffset == cOff }) {
                                        val rem = existing.filterNot { it.frameOffset == cOff }
                                        if (rem.isEmpty()) c.keyframes - "audioVolumeDb" else c.keyframes + ("audioVolumeDb" to rem)
                                    } else {
                                        upsertKeyframeInMap(c.keyframes, "audioVolumeDb", cOff, dispVolDb)
                                    }
                                    c.copy(keyframes = nextMap)
                                }
                            }
                        )
                        ResolveParameterSlider(
                            label = "Pan",
                            value = aProps.audioPan,
                            valueRange = -100f..100f,
                            onValueChange = { v -> mutateAudioProps { it.copy(audioPan = v) } },
                            defaultValue = 0f,
                            decimals = 1
                        )
                        val targetLufs = project.settings.targetLoudnessLufs.takeIf { it.isFinite() } ?: -14.0
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ResolvePillButton(
                                text = String.format(Locale.US, "Normalize Audio (%.1f LUFS)", targetLufs),
                                height = 22.dp,
                                onClick = {
                                    controller.updateUi { it.copy(showNormalizeAudioModalGlobal = true) }
                                }
                            )
                            if (linkedAudioClip != null && selectedClip.trackType == TrackType.VIDEO) {
                                Text(
                                    text = "Linked A${linkedAudioClip.trackIndex}",
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.MeterSafeGreen
                                )
                            }
                        }
                    }

                    // Beginner-friendly Auto Ducking (BGM under Voice) section
                    ResolveInspectorSection(
                        title = rStr("Auto Ducking (BGM under Voice)", "オートダッキング (声の下でBGMを下げる)"),
                        enabled = aProps.audioDuckingKeySend || aProps.audioDuckingListen,
                        onToggleEnabled = { en ->
                            mutateAudioProps {
                                if (!en) it.copy(audioDuckingKeySend = false, audioDuckingListen = false)
                                else it.copy(audioDuckingListen = true)
                            }
                        },
                        initiallyExpanded = true,
                        onReset = {
                            mutateAudioProps {
                                it.copy(
                                    audioDuckingKeySend = false,
                                    audioDuckingListen = false,
                                    audioDuckingAmountDb = 14f
                                )
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = rStr("Key Voice Track", "キー音声トラック (声)"),
                                fontSize = 10.sp,
                                color = ResolveColors.TextSecondary
                            )
                            SmallToggleChip(
                                label = if (aProps.audioDuckingKeySend) rStr("Send [ON]", "送信 [ON]") else rStr("Send", "送信"),
                                active = aProps.audioDuckingKeySend,
                                onClick = {
                                    mutateAudioProps {
                                        val nextSend = !it.audioDuckingKeySend
                                        it.copy(
                                            audioDuckingKeySend = nextSend,
                                            audioDuckingListen = if (nextSend) false else it.audioDuckingListen
                                        )
                                    }
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = rStr("Duck BGM Under Voice", "声に合わせてBGMを下げる"),
                                fontSize = 10.sp,
                                color = ResolveColors.TextSecondary
                            )
                            SmallToggleChip(
                                label = if (aProps.audioDuckingListen) rStr("Listen [ON]", "受信 [ON]") else rStr("Listen", "受信"),
                                active = aProps.audioDuckingListen,
                                onClick = {
                                    mutateAudioProps {
                                        val nextListen = !it.audioDuckingListen
                                        it.copy(
                                            audioDuckingListen = nextListen,
                                            audioDuckingKeySend = if (nextListen) false else it.audioDuckingKeySend
                                        )
                                    }
                                }
                            )
                        }
                        ResolveParameterSlider(
                            label = rStr("Duck Amount (dB)", "ダッキング量 (dB)"),
                            value = aProps.audioDuckingAmountDb,
                            valueRange = 0f..36f,
                            onValueChange = { v ->
                                mutateAudioProps { it.copy(audioDuckingAmountDb = v.coerceIn(0f, 36f)) }
                            },
                            defaultValue = 14f,
                            decimals = 1
                        )
                    }

                    ResolveInspectorSection(
                        title = "Pitch & Elastic Wave",
                        initiallyExpanded = true,
                        onReset = {
                            mutateAudioProps {
                                it.copy(
                                    pitchSemitones = 0f,
                                    elasticWaveEnabled = false,
                                    elasticWaveMode = "General Purpose"
                                )
                            }
                        }
                    ) {
                        ResolveParameterSlider(
                            label = "Semitones",
                            value = aProps.pitchSemitones,
                            valueRange = -24f..24f,
                            onValueChange = { v -> mutateAudioProps { it.copy(pitchSemitones = v) } },
                            defaultValue = 0f,
                            decimals = 1
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Elastic Wave Retime", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                            SmallToggleChip(
                                label = if (aProps.elasticWaveEnabled) "Enabled" else "Off",
                                active = aProps.elasticWaveEnabled,
                                onClick = { mutateAudioProps { it.copy(elasticWaveEnabled = !it.elasticWaveEnabled) } }
                            )
                        }
                        if (aProps.elasticWaveEnabled) {
                            val ewModes = listOf("General Purpose", "Voice")
                            InspectorDropdownRow(
                                label = "Algorithm",
                                selectedLabel = aProps.elasticWaveMode,
                                options = ewModes,
                                onSelectIndex = { idx ->
                                    val m = ewModes.getOrElse(idx) { "General Purpose" }
                                    mutateAudioProps { it.copy(elasticWaveMode = m) }
                                }
                            )
                        }
                    }

                    // AI Voice Isolation & Dialogue Leveler
                    ResolveInspectorSection(
                        title = "Voice Isolation",
                        enabled = aProps.voiceIsolationEnabled,
                        onToggleEnabled = { en -> mutateAudioProps { it.copy(voiceIsolationEnabled = en) } },
                        initiallyExpanded = true,
                        presets = presetsFor(InspectorSectionType.AUDIO_VOICE_DIALOGUE),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.AUDIO_VOICE_DIALOGUE, aProps) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeAudioTargetIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = { mutateAudioProps { it.copy(voiceIsolationEnabled = false, voiceIsolationAmount = 50) } }
                    ) {
                        ResolveParameterSlider(
                            label = "Amount %",
                            value = aProps.voiceIsolationAmount.toFloat(),
                            valueRange = 0f..100f,
                            onValueChange = { v ->
                                val safeAmt = v.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(0, 100) ?: 50
                                mutateAudioProps { it.copy(voiceIsolationEnabled = true, voiceIsolationAmount = safeAmt) }
                            },
                            defaultValue = 50f,
                            decimals = 0
                        )
                    }

                    ResolveInspectorSection(
                        title = "Dialogue Leveler",
                        enabled = aProps.dialogueLevelerEnabled,
                        onToggleEnabled = { en -> mutateAudioProps { it.copy(dialogueLevelerEnabled = en) } },
                        initiallyExpanded = true,
                        presets = presetsFor(InspectorSectionType.AUDIO_VOICE_DIALOGUE),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.AUDIO_VOICE_DIALOGUE, aProps) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeAudioTargetIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = {
                            mutateAudioProps {
                                it.copy(
                                    dialogueLevelerEnabled = false,
                                    dialogueLevelerBgReduction = true,
                                    dialogueLevelerSoftness = 50f,
                                    dialogueLevelerOutputGainDb = 0f
                                )
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Background Reduction", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                            SmallToggleChip(
                                label = if (aProps.dialogueLevelerBgReduction) "On" else "Off",
                                active = aProps.dialogueLevelerBgReduction,
                                onClick = {
                                    mutateAudioProps {
                                        it.copy(
                                            dialogueLevelerEnabled = true,
                                            dialogueLevelerBgReduction = !it.dialogueLevelerBgReduction
                                        )
                                    }
                                }
                            )
                        }
                        ResolveParameterSlider(
                            label = "Softness",
                            value = aProps.dialogueLevelerSoftness,
                            valueRange = 0f..100f,
                            onValueChange = { v ->
                                val safeSoft = v.takeIf { it.isFinite() }?.coerceIn(0f, 100f) ?: 50f
                                mutateAudioProps {
                                    it.copy(dialogueLevelerEnabled = true, dialogueLevelerSoftness = safeSoft)
                                }
                            },
                            defaultValue = 50f,
                            decimals = 0,
                            enabled = true
                        )
                        ResolveParameterSlider(
                            label = "Output Gain (dB)",
                            value = aProps.dialogueLevelerOutputGainDb,
                            valueRange = -12f..12f,
                            onValueChange = { v ->
                                val safeGain = v.takeIf { it.isFinite() }?.coerceIn(-12f, 12f) ?: 0f
                                mutateAudioProps {
                                    it.copy(dialogueLevelerEnabled = true, dialogueLevelerOutputGainDb = safeGain)
                                }
                            },
                            defaultValue = 0f,
                            decimals = 1,
                            enabled = true
                        )
                    }

                    fun mutateAudioOnlyClipFades(mutator: (TimelineClip) -> TimelineClip) {
                        val allIds = activeAudioTargetIds()
                        if (allIds.isEmpty()) return
                        val tlId = timeline?.id ?: return
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != tlId) tl else {
                                        val audioOnly = allIds.filter { id ->
                                            tl.clips.any { it.id == id && it.trackType == TrackType.AUDIO }
                                        }.toSet()
                                        val effIds = audioOnly.ifEmpty { allIds }
                                        tl.copy(
                                            clips = tl.clips.map { c -> if (c.id in effIds) mutator(c) else c }
                                        )
                                    }
                                }
                            )
                        }
                    }

                    ResolveInspectorSection(
                        title = "Clip Fades",
                        initiallyExpanded = true,
                        onReset = {
                            mutateAudioOnlyClipFades { c ->
                                c.copy(
                                    properties = c.properties.copy(
                                        fadeInFrames = 0L,
                                        fadeOutFrames = 0L,
                                        fadeInCurve = 0f,
                                        fadeOutCurve = 0f
                                    )
                                )
                            }
                        }
                    ) {
                        val aMaxFade = (linkedAudioClip ?: selectedClip).durationFrames.coerceAtLeast(1L).toFloat()
                        ResolveParameterSlider(
                            label = "Fade In (f)",
                            value = aProps.fadeInFrames.toFloat().coerceIn(0f, aMaxFade),
                            valueRange = 0f..aMaxFade,
                            onValueChange = { v ->
                                val safeF = v.takeIf { it.isFinite() }?.roundToLong()?.coerceAtLeast(0L) ?: 0L
                                mutateAudioOnlyClipFades { c ->
                                    val maxAllowed = (c.durationFrames - c.properties.fadeOutFrames).coerceAtLeast(0L)
                                    c.copy(properties = c.properties.copy(fadeInFrames = safeF.coerceIn(0L, maxAllowed)))
                                }
                            },
                            defaultValue = 0f,
                            decimals = 0
                        )
                        ResolveParameterSlider(
                            label = "Fade In Curve",
                            value = aProps.fadeInCurve,
                            valueRange = -1f..1f,
                            onValueChange = { v -> mutateAudioOnlyClipFades { c -> c.copy(properties = c.properties.copy(fadeInCurve = v)) } },
                            defaultValue = 0f,
                            decimals = 2
                        )
                        ResolveParameterSlider(
                            label = "Fade Out (f)",
                            value = aProps.fadeOutFrames.toFloat().coerceIn(0f, aMaxFade),
                            valueRange = 0f..aMaxFade,
                            onValueChange = { v ->
                                val safeF = v.takeIf { it.isFinite() }?.roundToLong()?.coerceAtLeast(0L) ?: 0L
                                mutateAudioOnlyClipFades { c ->
                                    val maxAllowed = (c.durationFrames - c.properties.fadeInFrames).coerceAtLeast(0L)
                                    c.copy(properties = c.properties.copy(fadeOutFrames = safeF.coerceIn(0L, maxAllowed)))
                                }
                            },
                            defaultValue = 0f,
                            decimals = 0
                        )
                        ResolveParameterSlider(
                            label = "Fade Out Curve",
                            value = aProps.fadeOutCurve,
                            valueRange = -1f..1f,
                            onValueChange = { v -> mutateAudioOnlyClipFades { c -> c.copy(properties = c.properties.copy(fadeOutCurve = v)) } },
                            defaultValue = 0f,
                            decimals = 2
                        )
                    }
                }

                // Effects Tab: Applied Studio FX, Audio FX & OGraf Parameters (including linked audio FX) — エフェクトタブ（リンク音声エフェクト含む）
                "Effects" -> {
                    val combinedEffects: List<Pair<String, AppliedEffectInstance>> = buildList {
                        selectedClip.effects.forEach { add(selectedClip.id to it) }
                        if (linkedAudioClip != null && linkedAudioClip.id != selectedClip.id) {
                            linkedAudioClip.effects.forEach { add(linkedAudioClip.id to it) }
                        }
                    }

                    fun mutateOwnerClipEffects(
                        ownerClipId: String,
                        banner: String? = null,
                        mutator: (TimelineClip) -> TimelineClip
                    ) {
                        val tlId = timeline?.id ?: return
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, banner) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != tlId) tl else tl.copy(
                                        clips = tl.clips.map { c ->
                                            if (c.id == ownerClipId) mutator(c) else c
                                        }
                                    )
                                }
                            )
                        }
                    }

                    if (combinedEffects.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No effects applied to ${selectedClip.name}.\nDrag or click an effect in Effects Library to apply.",
                                fontSize = 11.sp,
                                color = ResolveColors.TextMuted,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        combinedEffects.forEach { (ownerClipId, fx) ->
                            fun updateFxParam(paramKey: String, value: Float) {
                                mutateOwnerClipEffects(ownerClipId) { clip ->
                                    clip.copy(
                                        effects = clip.effects.map {
                                            if (it.id == fx.id) it.copy(parameters = it.parameters + (paramKey to value)) else it
                                        }
                                    )
                                }
                            }

                            ResolveInspectorSection(
                                title = "${fx.displayName} (${fx.category})",
                                enabled = fx.enabled,
                                onToggleEnabled = { en ->
                                    mutateOwnerClipEffects(ownerClipId) { clip ->
                                        clip.copy(effects = clip.effects.map { if (it.id == fx.id) it.copy(enabled = en) else it })
                                    }
                                },
                                initiallyExpanded = true,
                                onReset = {
                                    mutateOwnerClipEffects(ownerClipId, "Reset ${fx.displayName}") { clip ->
                                        clip.copy(
                                            effects = clip.effects.map {
                                                if (it.id == fx.id) it.copy(parameters = mapOf("Amount" to 0.5f, "Blend" to 1f)) else it
                                            }
                                        )
                                    }
                                }
                            ) {
                                val intensity = fx.parameters["Amount"] ?: 0.5f
                                val blend = fx.parameters["Blend"] ?: 1f
                                val fxKeyLower = "${fx.displayName} ${fx.effectId}".lowercase(Locale.US)

                                ResolveParameterSlider(
                                    label = "Amount",
                                    value = intensity,
                                    valueRange = 0f..1f,
                                    onValueChange = { v -> updateFxParam("Amount", v) },
                                    defaultValue = 0.5f,
                                    decimals = 2
                                )
                                ResolveParameterSlider(
                                    label = "Global Blend",
                                    value = blend,
                                    valueRange = 0f..1f,
                                    onValueChange = { v -> updateFxParam("Blend", v) },
                                    defaultValue = 1.0f,
                                    decimals = 2
                                )

                                if (fxKeyLower.contains("directional")) {
                                    ResolveParameterSlider(
                                        label = "Blur Angle",
                                        value = fx.parameters["Angle"] ?: 0f,
                                        valueRange = -180f..180f,
                                        onValueChange = { v -> updateFxParam("Angle", v) },
                                        defaultValue = 0f,
                                        decimals = 1
                                    )
                                }
                                if (fxKeyLower.contains("glow") || fxKeyLower.contains("ray") || fxKeyLower.contains("halation")) {
                                    ResolveParameterSlider(
                                        label = "Shine Threshold",
                                        value = fx.parameters["Threshold"] ?: 0.55f,
                                        valueRange = 0.05f..0.98f,
                                        onValueChange = { v -> updateFxParam("Threshold", v) },
                                        defaultValue = 0.55f,
                                        decimals = 2
                                    )
                                }
                                if (fxKeyLower.contains("vignette")) {
                                    ResolveParameterSlider(
                                        label = "Softness",
                                        value = fx.parameters["Softness"] ?: 0.45f,
                                        valueRange = 0.05f..1.0f,
                                        onValueChange = { v -> updateFxParam("Softness", v) },
                                        defaultValue = 0.45f,
                                        decimals = 2
                                    )
                                    ResolveParameterSlider(
                                        label = "Roundness",
                                        value = fx.parameters["Roundness"] ?: 0.80f,
                                        valueRange = 0.20f..1.50f,
                                        onValueChange = { v -> updateFxParam("Roundness", v) },
                                        defaultValue = 0.80f,
                                        decimals = 2
                                    )
                                }
                                if (fxKeyLower.contains("shadow")) {
                                    ResolveParameterSlider(
                                        label = "Offset X",
                                        value = fx.parameters["Offset X"] ?: 0.025f,
                                        valueRange = -0.10f..0.10f,
                                        onValueChange = { v -> updateFxParam("Offset X", v) },
                                        defaultValue = 0.025f,
                                        decimals = 3
                                    )
                                    ResolveParameterSlider(
                                        label = "Offset Y",
                                        value = fx.parameters["Offset Y"] ?: 0.030f,
                                        valueRange = -0.10f..0.10f,
                                        onValueChange = { v -> updateFxParam("Offset Y", v) },
                                        defaultValue = 0.030f,
                                        decimals = 3
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    Text(
                                        text = "Remove Effect",
                                        fontSize = 10.sp,
                                        color = ResolveColors.CoralRed,
                                        modifier = Modifier.clickable {
                                            mutateOwnerClipEffects(ownerClipId, "Removed ${fx.displayName}") { clip ->
                                                clip.copy(effects = clip.effects.filterNot { it.id == fx.id })
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Transition Tab: Incoming (Start) & Outgoing (End) Transition Controls — トランジションタブ
                "Transition" -> {
                    ResolveInspectorSection(
                        title = "Start Transition (In)",
                        enabled = selectedClip.startTransition != null,
                        onToggleEnabled = { en ->
                            mutateSelectedClip {
                                it.copy(startTransition = if (en) TransitionSpec() else null)
                            }
                        },
                        initiallyExpanded = true
                    ) {
                        val st = selectedClip.startTransition
                        if (st == null) {
                            ResolvePillButton(
                                text = "+ Add Cross Dissolve (In)",
                                onClick = {
                                    mutateSelectedClip("Added Start Cross Dissolve") {
                                        it.copy(startTransition = TransitionSpec("Cross Dissolve", 24L, "Center"))
                                    }
                                },
                                height = 24.dp
                            )
                        } else {
                            TransitionSpecControlsBlock(
                                spec = st,
                                onUpdate = { next -> mutateSelectedClip { it.copy(startTransition = next) } }
                            )
                        }
                    }

                    ResolveInspectorSection(
                        title = "End Transition (Out)",
                        enabled = selectedClip.endTransition != null,
                        onToggleEnabled = { en ->
                            mutateSelectedClip {
                                it.copy(endTransition = if (en) TransitionSpec() else null)
                            }
                        },
                        initiallyExpanded = true
                    ) {
                        val et = selectedClip.endTransition
                        if (et == null) {
                            ResolvePillButton(
                                text = "+ Add Cross Dissolve (Out)",
                                onClick = {
                                    mutateSelectedClip("Added End Cross Dissolve") {
                                        it.copy(endTransition = TransitionSpec("Cross Dissolve", 24L, "Center"))
                                    }
                                },
                                height = 24.dp
                            )
                        } else {
                            TransitionSpecControlsBlock(
                                spec = et,
                                onUpdate = { next -> mutateSelectedClip { it.copy(endTransition = next) } }
                            )
                        }
                    }
                }

                // Image Tab: Input Scaling, Super Scale & Retime Process — イメージ（スケーリング・補間）タブ
                "Image" -> {
                    ResolveInspectorSection(
                        title = "Retime and Scaling",
                        initiallyExpanded = true,
                        onReset = {
                            mutateProps {
                                it.copy(
                                    inputScalingOverride = null,
                                    superScaleMode = "None",
                                    retimeProcess = "Project Settings"
                                )
                            }
                        }
                    ) {
                        val scalingOptions = remember {
                            listOf("Project Settings") + InputScalingPreset.entries.map { it.displayName }
                        }
                        val currentScalingLabel = props.inputScalingOverride?.displayName ?: "Project Settings"
                        InspectorDropdownRow(
                            label = "Scaling",
                            selectedLabel = currentScalingLabel,
                            options = scalingOptions,
                            onSelectIndex = { idx ->
                                val overridePreset = if (idx <= 0) null else InputScalingPreset.entries.getOrNull(idx - 1)
                                mutateProps { it.copy(inputScalingOverride = overridePreset) }
                            }
                        )
                        val ssOpts = listOf("None", "Auto", "2x", "2x Enhanced", "3x", "4x")
                        InspectorDropdownRow(
                            label = "Super Scale",
                            selectedLabel = props.superScaleMode.ifBlank { "None" },
                            options = ssOpts,
                            onSelectIndex = { idx ->
                                val chosen = ssOpts.getOrElse(idx) { "None" }
                                mutateProps { it.copy(superScaleMode = chosen) }
                            }
                        )
                        val retimeOpts = listOf("Project Settings", "Nearest", "Frame Blend", "Optical Flow")
                        InspectorDropdownRow(
                            label = "Retime Process",
                            selectedLabel = props.retimeProcess,
                            options = retimeOpts,
                            onSelectIndex = { idx ->
                                val chosen = retimeOpts.getOrElse(idx) { "Project Settings" }
                                mutateProps { it.copy(retimeProcess = chosen) }
                            }
                        )
                    }
                }

                // File Tab: Clip Name, Source Codec/TC Metadata & Clip Color Swatches — ファイル＆クリップカラータブ
                "File" -> {
                    ResolveInspectorSection(title = "Clip Instance & Source Details", initiallyExpanded = true) {
                        Text("Clip Name", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        ResolveTextField(
                            value = selectedClip.name,
                            onValueChange = { newName ->
                                mutateSelectedClip { it.copy(name = newName) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        MetadataKvLine("Resolution", "${mediaItem?.width ?: project.settings.timelineResolutionWidth} x ${mediaItem?.height ?: project.settings.timelineResolutionHeight}")
                        MetadataKvLine("Frame Rate", "${mediaItem?.fps ?: project.settings.timelineFrameRate} fps")
                        MetadataKvLine("Video Codec", mediaItem?.videoCodec ?: (selectedClip.generatorType ?: "Synthetic"))
                        MetadataKvLine("Audio Channels", "${mediaItem?.audioChannels ?: 2} ch @ ${mediaItem?.audioSampleRate ?: 48000} Hz")
                        MetadataKvLine("Duration", "${selectedClip.durationFrames} frames")
                        if (mediaItem?.proxyFilePath?.isNotBlank() == true) {
                            MetadataKvLine("Proxy Media", "Linked")
                        }

                        Spacer(Modifier.height(6.dp))
                        Text("Clip Color (Instance)", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            ResolveColors.ClipColorPalette.forEach { (name, swatch) ->
                                val active = selectedClip.clipColor == name
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(if (active) 2.dp else 0.5.dp, if (active) Color.White else ResolveColors.SubtleBorder, CircleShape)
                                        .clickable {
                                            mutateSelectedClip("Set Clip Color: $name") {
                                                it.copy(clipColor = if (active) "" else name)
                                            }
                                        }
                                )
                            }
                        }
                    }
                }
    }
}
