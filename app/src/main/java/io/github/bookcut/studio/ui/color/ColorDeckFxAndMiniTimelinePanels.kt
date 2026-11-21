/**
 * Lower 3-Column Grading Deck, Studio FX Drawer & Color Clips / Mini-Timeline Strips (`ui.color`).
 *
 * Combines the lower 3-column grading deck (`ColorLeftGradingPalette` | `ColorCenterGradingPalette` |
 * `ColorRightScopesPanel`), the `ColorResolveFxDrawer` catalog for node-level optical/stylize effects
 * (Halation, Film Grain, Glow, Vignette, Lens Blur, Sharpen), the scrollable `ColorClipsAndMiniTimelineStrip`
 * thumbnail carousel with multi-track mini-timeline lanes, and the `RainbowGradeBadge` indicator.
 *
 * 日本語 (Japanese):
 * BookCut Studio 下部3カラムグレーディングデッキ・Studio FXドロワー・クリップ帯／ミニタイムライン (`ui.color`)。
 * 左パレット・中央11タブパレット・右スコープ／キーフレームパネルを統合する `ColorLowerGradingDeckRow`、
 * ハレーション・フィルムグレイン・グロー等のノードエフェクトを管理する `ColorResolveFxDrawer`、
 * クリップサムネイル帯とマルチトラック・ミニタイムラインを描画する `ColorClipsAndMiniTimelineStrip` を実装します。
 */
package io.github.bookcut.studio.ui.color

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ScopeAnalysisResult
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.roundToInt

@Composable
internal fun ColumnScope.ColorLowerGradingDeckRow(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel?,
    activeClip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    playheadFrame: Long,
    localFrame: Long,
    projW: Int,
    projH: Int,
    evalW: Int,
    evalH: Int,
    cleanNodeInputPixels: IntArray,
    scopeAnalysis: ScopeAnalysisResult,
    inputScopeAnalysis: ScopeAnalysisResult,
    scopeColorSpace: ResolveColorSpace,
    scopeGamma: ResolveGammaCurve,
    resolvedClipGradePair: Pair<ColorNodeGraph, ColorSizingSpec>?,
    activeGraph: ColorNodeGraph,
    activeNode: ColorNode,
    latestActiveNodeRef: State<ColorNode>,
    allReferenceStills: List<GalleryStill>,
    chartCorners: List<CurveControlPoint>,
    effectiveHighlightMode: HighlightViewMode,
    isHighlightOn: Boolean,
    onUpdateActiveNode: (ColorNode, String?) -> Unit,
    onCycleHighlightMode: () -> Unit,
    onShotMatchStill: (GalleryStill) -> Unit
) {
    // 4. Lower 3-Column Grading Deck: Left Palette | Center Palette (11 Tabs) | Right Scopes
    Row(
        modifier = Modifier
            .weight(0.39f)
            .fillMaxWidth()
    ) {
        ColorLeftGradingPalette(
            activeTab = state.colorLeftPaletteTab,
            onSelectTab = { tab -> controller.updateUi { it.copy(colorLeftPaletteTab = tab) } },
            node = activeNode,
            onUpdateNode = { onUpdateActiveNode(it, null) },
            onResetNode = {
                val curNode = latestActiveNodeRef.value
                onUpdateActiveNode(
                    ColorNode(
                        id = curNode.id,
                        nodeNumber = curNode.nodeNumber,
                        label = curNode.label,
                        nodeColor = curNode.nodeColor,
                        type = curNode.type,
                        splitterMode = curNode.splitterMode,
                        useOfxAlpha = curNode.useOfxAlpha,
                        gridX = curNode.gridX,
                        gridY = curNode.gridY
                    ),
                    "Reset Node ${curNode.nodeNumber}"
                )
            },
            modifier = Modifier.weight(1.08f).fillMaxHeight(),
            onAutoColor = {
                val curNode = latestActiveNodeRef.value
                val autoNode = ColorGradingEngine.computeAutoColorNode(cleanNodeInputPixels, evalW, evalH, curNode)
                onUpdateActiveNode(autoNode, "Applied Auto Color Balance")
            },
            activePickerMode = state.colorQualifierPickerMode,
            onSelectPickerMode = { pm ->
                controller.updateUi {
                    it.copy(
                        colorQualifierPickerMode = pm,
                        colorQualifierEyedropperActive = pm != "Select"
                    )
                }
            },
            printerLightScale = state.colorPrinterLightStepScale,
            onChangePrinterLightScale = { sc -> controller.updateUi { it.copy(colorPrinterLightStepScale = sc) } },
            printerHotkeysOn = state.colorPrinterLightsHotkeysEnabled,
            onTogglePrinterHotkeys = { controller.updateUi { it.copy(colorPrinterLightsHotkeysEnabled = !it.colorPrinterLightsHotkeysEnabled) } },
            mediaItem = mediaItem,
            onUpdateMediaColorSpace = { sp, gm ->
                val mid = mediaItem?.id ?: return@ColorLeftGradingPalette
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Input Profile: ${sp.displayName} / ${gm.displayName}") { proj ->
                    proj.copy(
                        mediaPool = proj.mediaPool.map { m ->
                            if (m.id == mid) m.copy(inputColorSpace = sp, inputGamma = gm) else m
                        }
                    )
                }
            },
            galleryStills = allReferenceStills,
            onShotMatchStill = onShotMatchStill,
            isChartOverlayActive = state.colorViewerOverlayMode == "ColorChart",
            onToggleChartOverlay = {
                controller.updateUi {
                    it.copy(colorViewerOverlayMode = if (it.colorViewerOverlayMode == "ColorChart") "Window" else "ColorChart")
                }
            },
            onMatchColorChart = { srcGm, tgtCs, tgtGm, tempK ->
                val curNode = latestActiveNodeRef.value
                val matched = ColorGradingEngine.computeColorChartMatchNode(
                    sourcePixels = cleanNodeInputPixels,
                    width = evalW,
                    height = evalH,
                    baseNode = curNode,
                    chartCorners = chartCorners,
                    sourceGamma = srcGm,
                    targetColorSpace = tgtCs,
                    targetGamma = tgtGm,
                    colorTempKelvin = tempK
                )
                onUpdateActiveNode(matched, "Matched 24-Patch ColorChecker (${tgtCs.displayName})")
            }
        )

        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        ColorCenterGradingPalette(
            activeTab = state.colorCenterPaletteTab,
            onSelectTab = { tab -> controller.updateUi { it.copy(colorCenterPaletteTab = tab) } },
            node = activeNode,
            scopeData = scopeAnalysis,
            highlightMatte = isHighlightOn,
            onToggleHighlightMatte = onCycleHighlightMode,
            onUpdateNode = { onUpdateActiveNode(it, null) },
            modifier = Modifier.weight(1.18f).fillMaxHeight(),
            qualifierEyedropperActive = state.colorQualifierEyedropperActive,
            onToggleQualifierEyedropper = {
                controller.updateUi { it.copy(colorQualifierEyedropperActive = !it.colorQualifierEyedropperActive) }
            },
            showPowerWindowOverlay = state.colorShowPowerWindowOverlay,
            onTogglePowerWindowOverlay = {
                controller.updateUi { it.copy(colorShowPowerWindowOverlay = !it.colorShowPowerWindowOverlay) }
            },
            activeClip = activeClip,
            mediaItem = mediaItem,
            playheadFrame = playheadFrame,
            inputScalingPreset = project.settings.inputMismatchBehavior,
            onSeekFrame = { controller.seekTimelineFrame(it) },
            highlightMode = effectiveHighlightMode,
            onCycleHighlightMode = onCycleHighlightMode,
            qualifierPickerMode = state.colorQualifierPickerMode,
            onSelectQualifierPickerMode = { pm ->
                controller.updateUi {
                    it.copy(
                        colorQualifierPickerMode = pm,
                        colorQualifierEyedropperActive = true
                    )
                }
            },
            sizingMode = state.colorSizingMode,
            onSelectSizingMode = { sm -> controller.updateUi { it.copy(colorSizingMode = sm) } },
            editClipProps = activeClip?.properties,
            onUpdateEditClipProps = { newProps ->
                val cid = activeClip?.id ?: return@ColorCenterGradingPalette
                val tid = timeline?.id ?: return@ColorCenterGradingPalette
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(clips = tl.clips.map { c -> if (c.id == cid) c.copy(properties = newProps) else c })
                        }
                    )
                }
            },
            inputSizing = resolvedClipGradePair?.second ?: activeClip?.inputSizing ?: ColorSizingSpec(),
            onUpdateInputSizing = { newSpec ->
                val cid = activeClip?.id ?: return@ColorCenterGradingPalette
                val tid = timeline?.id ?: return@ColorCenterGradingPalette
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(
                                clips = tl.clips.map { c ->
                                    if (c.id != cid) c
                                    else {
                                        val clampedLocalF = (tl.playheadFrame - c.recordStartFrame)
                                            .coerceIn(0L, (c.durationFrames - 1L).coerceAtLeast(0L))
                                        val updatedKfs = when {
                                            c.colorKeyframes.isEmpty() -> c.colorKeyframes
                                            c.colorKeyframes.any { it.localFrameOffset == clampedLocalF } -> {
                                                c.colorKeyframes.map { s ->
                                                    if (s.localFrameOffset == clampedLocalF) s.copy(inputSizing = newSpec) else s
                                                }
                                            }
                                            else -> {
                                                val curMedia = proj.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }
                                                val (effGraphAtF, _) = ColorGradingEngine.resolveEffectiveClipGrade(c, curMedia, clampedLocalF)
                                                val prevSnap = c.colorKeyframes.lastOrNull { it.localFrameOffset <= clampedLocalF }
                                                    ?: c.colorKeyframes.first()
                                                (c.colorKeyframes + ColorKeyframeSnapshot(
                                                    localFrameOffset = clampedLocalF,
                                                    isDynamic = prevSnap.isDynamic,
                                                    graph = effGraphAtF,
                                                    inputSizing = newSpec
                                                )).sortedBy { it.localFrameOffset }
                                            }
                                        }
                                        c.copy(inputSizing = newSpec, colorKeyframes = updatedKfs)
                                    }
                                }
                            )
                        }
                    )
                }
            },
            outputSizing = timeline?.outputSizing ?: ColorSizingSpec(),
            outputBlankingRatio = timeline?.outputBlankingRatio ?: 0f,
            onUpdateOutputSizing = { newSpec, newBlanking ->
                val tid = timeline?.id ?: return@ColorCenterGradingPalette
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl else tl.copy(outputSizing = newSpec, outputBlankingRatio = newBlanking)
                        }
                    )
                }
            },
            referenceSizing = state.colorReferenceSizing,
            onUpdateReferenceSizing = { refSpec -> controller.updateUi { it.copy(colorReferenceSizing = refSpec) } },
            inputScopeData = inputScopeAnalysis,
            onStabilizeClip = { trackerSpec ->
                val cid = activeClip?.id ?: return@ColorCenterGradingPalette
                val tid = timeline?.id ?: return@ColorCenterGradingPalette
                val curNode = latestActiveNodeRef.value
                if (activeClip.isNodeGraphLocked || curNode.isLocked) {
                    controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
                    return@ColorCenterGradingPalette
                }
                val previewGraphWithTrack = activeGraph.copy(
                    nodes = activeGraph.nodes.map { if (it.id == curNode.id) it.copy(tracker = trackerSpec) else it }
                )
                val previewSnaps = ColorGradingEngine.buildStabilizedSnapshotsFromTrack(
                    baseGraph = previewGraphWithTrack,
                    baseInputSizing = activeClip.inputSizing,
                    targetNodeId = curNode.id,
                    trackerSpec = trackerSpec
                )
                if (previewSnaps.isEmpty()) {
                    controller.updateUi { it.copy(statusBannerMessage = "Track clip motion first before Stabilizing") }
                } else {
                    controller.mutateProject(
                        UndoStackDomain.COLOR_AND_PHOTO,
                        "Stabilized Clip (${trackerSpec.stabilizerMode}: ${previewSnaps.size} keyframes)"
                    ) { proj ->
                        var updatedRemoteGraph: ColorNodeGraph? = null
                        var remoteMediaId: String? = null
                        val nextTimelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(
                                clips = tl.clips.map { c ->
                                    if (c.id != cid) c
                                    else {
                                        val cMedia = proj.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }
                                        val liveBaseGraph = if (c.useRemoteGrades && cMedia?.remoteColorNodeGraph != null) {
                                            cMedia.remoteColorNodeGraph
                                        } else {
                                            c.colorNodeGraph
                                        }
                                        val targetId = if (liveBaseGraph.nodes.any { it.id == curNode.id }) {
                                            curNode.id
                                        } else {
                                            liveBaseGraph.selectedNodeId ?: liveBaseGraph.nodes.firstOrNull()?.id ?: curNode.id
                                        }
                                        val graphWithTrack = liveBaseGraph.copy(
                                            nodes = liveBaseGraph.nodes.map { n ->
                                                if (n.id == targetId) n.copy(tracker = trackerSpec) else n
                                            }
                                        )
                                        val stabilizedSnaps = ColorGradingEngine.buildStabilizedSnapshotsFromTrack(
                                            baseGraph = graphWithTrack,
                                            baseInputSizing = c.inputSizing,
                                            targetNodeId = targetId,
                                            trackerSpec = trackerSpec
                                        ).ifEmpty { previewSnaps }
                                        if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                                            remoteMediaId = c.mediaPoolItemId
                                            updatedRemoteGraph = graphWithTrack
                                        }
                                        c.copy(
                                            colorNodeGraph = graphWithTrack,
                                            extraGradeVersions = c.extraGradeVersions + (c.activeGradeVersionName to graphWithTrack),
                                            colorKeyframes = stabilizedSnaps
                                        )
                                    }
                                }
                            )
                        }
                        val rmId = remoteMediaId
                        val rmGraph = updatedRemoteGraph
                        val nextPool = if (rmId != null && rmGraph != null) {
                            proj.mediaPool.map { m ->
                                if (m.id == rmId) m.copy(remoteColorNodeGraph = rmGraph) else m
                            }
                        } else proj.mediaPool
                        proj.copy(mediaPool = nextPool, timelines = nextTimelines)
                    }
                }
            }
        )

        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        ColorRightScopesPanel(
            activeRightTab = state.colorRightPanelTab,
            onSelectRightTab = { tab -> controller.updateUi { it.copy(colorRightPanelTab = tab) } },
            scopeType = state.colorScopeType,
            onSelectScopeType = { st -> controller.updateUi { it.copy(colorScopeType = st) } },
            scopeData = scopeAnalysis,
            clip = activeClip,
            mediaItem = mediaItem,
            graph = activeGraph,
            projectSettings = project.settings,
            modifier = Modifier.weight(0.92f).fillMaxHeight(),
            currentLocalFrame = localFrame,
            onAddClipKeyframe = { paramKey, kfVal, interp ->
                val cid = activeClip?.id ?: return@ColorRightScopesPanel
                val tid = timeline?.id ?: return@ColorRightScopesPanel
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Added $interp Keyframe ($paramKey)") { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(
                                clips = tl.clips.map { c ->
                                    if (c.id != cid) c
                                    else {
                                        val curList = c.keyframes[paramKey].orEmpty().filterNot { it.frameOffset == localFrame }
                                        val nextList = (curList + KeyframePoint(frameOffset = localFrame, value = kfVal, interpolation = interp)).sortedBy { it.frameOffset }
                                        c.copy(keyframes = c.keyframes + (paramKey to nextList))
                                    }
                                }
                            )
                        }
                    )
                }
            },
            onClearClipKeyframes = { paramKey ->
                val cid = activeClip?.id ?: return@ColorRightScopesPanel
                val tid = timeline?.id ?: return@ColorRightScopesPanel
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Cleared Keyframes ($paramKey)") { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(clips = tl.clips.map { c -> if (c.id != cid) c else c.copy(keyframes = c.keyframes - paramKey) })
                        }
                    )
                }
            },
            scopesLayoutCount = state.colorScopesLayoutCount,
            onChangeScopesLayoutCount = { cnt -> controller.updateUi { it.copy(colorScopesLayoutCount = cnt) } },
            quadrantTypes = state.colorScopeQuadrantTypes,
            onChangeQuadrantType = { qIdx, st ->
                controller.updateUi { cur ->
                    val padded = List(4) { i -> cur.colorScopeQuadrantTypes.getOrElse(i) { ScopeViewType.entries[i % ScopeViewType.entries.size] } }
                    cur.copy(colorScopeQuadrantTypes = padded.mapIndexed { i, old -> if (i == qIdx) st else old })
                }
            },
            showExtents = state.colorScopeExtents,
            onToggleExtents = { controller.updateUi { it.copy(colorScopeExtents = !it.colorScopeExtents) } },
            lowPassFilter = state.colorScopeLowPassFilter,
            onToggleLowPassFilter = { controller.updateUi { it.copy(colorScopeLowPassFilter = !it.colorScopeLowPassFilter) } },
            onOpenFloatingScopes = { controller.updateUi { it.copy(showFloatingScopesWindow = !it.showFloatingScopesWindow) } },
            viewerHoveredRgb = state.viewerHoveredRgb,
            viewerHoveredCoord = state.viewerHoveredCoord,
            onToggleRemoteGrades = { enableRemote ->
                val cid = activeClip?.id ?: return@ColorRightScopesPanel
                val tid = timeline?.id ?: return@ColorRightScopesPanel
                val mid = activeClip.mediaPoolItemId
                controller.mutateProject(
                    UndoStackDomain.COLOR_AND_PHOTO,
                    if (enableRemote) "Switched Clip to Remote Grades" else "Switched Clip to Local Grades"
                ) { proj ->
                    val curPoolItem = proj.mediaPool.firstOrNull { it.id == mid }
                    val remoteSeed = curPoolItem?.remoteColorNodeGraph ?: activeGraph
                    val nextPool = if (enableRemote && mid != null && curPoolItem?.remoteColorNodeGraph == null) {
                        proj.mediaPool.map { m -> if (m.id == mid) m.copy(remoteColorNodeGraph = remoteSeed) else m }
                    } else proj.mediaPool
                    proj.copy(
                        mediaPool = nextPool,
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(
                                clips = tl.clips.map { c ->
                                    if (c.id != cid) c
                                    else c.copy(
                                        useRemoteGrades = enableRemote,
                                        colorNodeGraph = if (enableRemote) remoteSeed else c.colorNodeGraph
                                    )
                                }
                            )
                        }
                    )
                }
            },
            onAddColorKeyframeSnapshot = { isDynamic ->
                val cid = activeClip?.id ?: return@ColorRightScopesPanel
                val tid = timeline?.id ?: return@ColorRightScopesPanel
                val curSizing = resolvedClipGradePair?.second ?: activeClip.inputSizing
                val snap = ColorKeyframeSnapshot(
                    localFrameOffset = localFrame,
                    isDynamic = isDynamic,
                    graph = activeGraph,
                    inputSizing = curSizing
                )
                controller.mutateProject(
                    UndoStackDomain.COLOR_AND_PHOTO,
                    "Added ${if (isDynamic) "Dynamic" else "Static"} Color Keyframe (+$localFrame)"
                ) { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(
                                clips = tl.clips.map { c ->
                                    if (c.id != cid) c
                                    else {
                                        val kept = c.colorKeyframes.filterNot { it.localFrameOffset == localFrame }
                                        c.copy(colorKeyframes = (kept + snap).sortedBy { it.localFrameOffset })
                                    }
                                }
                            )
                        }
                    )
                }
            },
            onDeleteColorKeyframeSnapshot = { targetLocalFrame ->
                val cid = activeClip?.id ?: return@ColorRightScopesPanel
                val tid = timeline?.id ?: return@ColorRightScopesPanel
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Deleted Color Keyframe (+$targetLocalFrame)") { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(
                                clips = tl.clips.map { c ->
                                    if (c.id != cid) c
                                    else c.copy(colorKeyframes = c.colorKeyframes.filterNot { it.localFrameOffset == targetLocalFrame })
                                }
                            )
                        }
                    )
                }
            },
            onMoveColorKeyframeSnapshot = { fromFrame, toFrame ->
                val cid = activeClip?.id ?: return@ColorRightScopesPanel
                val tid = timeline?.id ?: return@ColorRightScopesPanel
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tid) tl
                            else tl.copy(
                                clips = tl.clips.map { c ->
                                    if (c.id != cid) c
                                    else {
                                        val moving = c.colorKeyframes.firstOrNull { it.localFrameOffset == fromFrame } ?: return@map c
                                        val rest = c.colorKeyframes.filterNot { it.localFrameOffset == fromFrame || it.localFrameOffset == toFrame }
                                        c.copy(colorKeyframes = (rest + moving.copy(localFrameOffset = toFrame)).sortedBy { it.localFrameOffset })
                                    }
                                }
                            )
                        }
                    )
                }
            },
            onSeekLocalFrame = { targetLocal ->
                if (activeClip != null) {
                    controller.seekTimelineFrame(activeClip.recordStartFrame + targetLocal.coerceIn(0L, (activeClip.durationFrames - 1L).coerceAtLeast(0L)))
                }
            },
            colorizeWaveformParam = state.colorWaveformColorize,
            onToggleColorizeWaveformParam = { controller.updateUi { it.copy(colorWaveformColorize = !it.colorWaveformColorize) } },
            vectorscope2xZoomParam = state.colorVectorscope2xZoom,
            onToggleVectorscope2xParam = { controller.updateUi { it.copy(colorVectorscope2xZoom = !it.colorVectorscope2xZoom) } },
            cieGamutSpaceParam = state.colorCieGamutOverlay,
            onSelectCieGamutSpaceParam = { cs -> controller.updateUi { it.copy(colorCieGamutOverlay = cs) } },
            displayQualifierFocusParam = state.colorScopesDisplayQualifierFocus,
            onToggleDisplayQualifierFocusParam = {
                controller.updateUi {
                    it.copy(colorPhotoUi = it.colorPhotoUi.copy(scopesDisplayQualifierFocus = !it.colorScopesDisplayQualifierFocus))
                }
            },
            scopeColorSpace = scopeColorSpace,
            scopeGamma = scopeGamma,
            timelineResolutionOverride = projW to projH
        )
    }
}

/**
 * Studio FX drawer for attaching and tuning per-node optical and film-emulation effects (Halation, Film Grain, Glow, Vignette, Blur, Sharpen).
 * 日本語: ハレーション・フィルムグレイン・グロー・ビネット等のノード単位エフェクトを追加・調整するStudio FXドロワー。
 */
@Composable
internal fun ColorResolveFxDrawer(
    activeNode: ColorNode,
    onUpdateNode: (ColorNode, String?) -> Unit,
    onApplyQuickFx: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val fxGroups = listOf(
        "Studio FX Color" to listOf("Color Space Transform", "Dehaze", "Contrast Pop"),
        "Studio FX Film & Light" to listOf("Halation", "Film Grain", "Glow", "Vignette"),
        "Studio FX Blur" to listOf("Gaussian Blur")
    )
    val activeFxCount = (if (activeNode.cst.enabled) 1 else 0) + activeNode.nodeEffects.size
    var selectedTab by remember { mutableStateOf("Library") }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        ResolvePanelHeader(title = "Effects", subtitle = "Node ${activeNode.nodeNumber}")
        // Library | Settings Tab Switcher (Studio FX Inspector)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                "Library" to "Library",
                "Settings" to if (activeFxCount > 0) "Settings ($activeFxCount)" else "Settings"
            ).forEach { (tabKey, tabLabel) ->
                val isSel = selectedTab == tabKey
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (isSel) ResolveColors.CoralRed.copy(alpha = 0.85f) else ResolveColors.ElevatedCardBg)
                        .clickable { selectedTab = tabKey },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tabLabel,
                        fontSize = 9.sp,
                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSel) Color.White else ResolveColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        if (selectedTab == "Library") {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                fxGroups.forEachIndexed { gIdx, (group, itemsList) ->
                    item(key = "grp_${gIdx}_$group") {
                        Text(group, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextMuted, modifier = Modifier.padding(top = 4.dp))
                    }
                    itemsIndexed(itemsList, key = { idx, fx -> "${gIdx}_${idx}_$fx" }) { _, fx ->
                        val isAlreadyOnNode = when (fx) {
                            "Color Space Transform" -> activeNode.cst.enabled
                            "Halation" -> activeNode.nodeEffects.any { it.effectId == "halation" }
                            "Film Grain" -> activeNode.nodeEffects.any { it.effectId == "film_grain" }
                            "Glow" -> activeNode.nodeEffects.any { it.effectId == "glow" }
                            "Dehaze" -> activeNode.nodeEffects.any { it.effectId == "dehaze" }
                            "Gaussian Blur" -> activeNode.nodeEffects.any { it.effectId == "gaussian_blur" }
                            "Contrast Pop" -> activeNode.nodeEffects.any { it.effectId == "contrast_pop" }
                            "Vignette" -> activeNode.nodeEffects.any { it.effectId == "vignette" }
                            else -> false
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(25.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(ResolveColors.ElevatedCardBg)
                                .border(
                                    width = if (isAlreadyOnNode) 0.8.dp else 0.dp,
                                    color = if (isAlreadyOnNode) ResolveColors.ColorRgbPortGreen else Color.Transparent,
                                    shape = RoundedCornerShape(3.dp)
                                )
                                .clickable {
                                    onApplyQuickFx(fx)
                                    if (fx in setOf(
                                            "Color Space Transform",
                                            "Halation",
                                            "Film Grain",
                                            "Glow",
                                            "Dehaze",
                                            "Gaussian Blur",
                                            "Contrast Pop",
                                            "Vignette"
                                        )
                                    ) {
                                        selectedTab = "Settings"
                                    }
                                }
                                .padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(fx, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (isAlreadyOnNode) {
                                Text("ON", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = ResolveColors.ColorRgbPortGreen)
                            }
                        }
                    }
                }
            }
        } else {
            // Settings Tab: Editable Sliders & Selectors for Active CST + Every Node Studio FX Instance
            if (!activeNode.cst.enabled && activeNode.nodeEffects.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "No Studio FX applied on Node ${activeNode.nodeNumber}",
                            fontSize = 10.sp,
                            color = ResolveColors.TextDisabled
                        )
                        ResolvePillButton(
                            text = "Browse Library",
                            isPrimaryAccent = true,
                            height = 22.dp,
                            onClick = { selectedTab = "Library" }
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (activeNode.cst.enabled) {
                        item(key = "cst_inspector_card") {
                            val cst = activeNode.cst
                            val csList = listOf(
                                ResolveColorSpace.USE_TIMELINE,
                                ResolveColorSpace.DAVINCI_WIDE_GAMUT,
                                ResolveColorSpace.ACES_AP0,
                                ResolveColorSpace.ACES_AP1,
                                ResolveColorSpace.REC_2020,
                                ResolveColorSpace.REC_709,
                                ResolveColorSpace.DCI_P3_D65,
                                ResolveColorSpace.SONY_SGAMUT3_CINE,
                                ResolveColorSpace.ARRI_WIDE_GAMUT_4
                            )
                            val gmList = listOf(
                                ResolveGammaCurve.USE_TIMELINE,
                                ResolveGammaCurve.DAVINCI_INTERMEDIATE,
                                ResolveGammaCurve.ACES_CCT,
                                ResolveGammaCurve.LINEAR,
                                ResolveGammaCurve.GAMMA_2_4,
                                ResolveGammaCurve.REC_709_SCENE,
                                ResolveGammaCurve.SONY_SLOG3,
                                ResolveGammaCurve.ARRI_LOGC4,
                                ResolveGammaCurve.BMD_FILM_GEN5,
                                ResolveGammaCurve.ST2084_PQ,
                                ResolveGammaCurve.HLG
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(ResolveColors.SubToolbarBg)
                                    .border(1.dp, ResolveColors.FairlightEqCyan.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                                    .padding(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Color Space Transform", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ResolveColors.FairlightEqCyan)
                                    Text(
                                        text = "Remove",
                                        fontSize = 8.sp,
                                        color = ResolveColors.CoralRed,
                                        modifier = Modifier.clickable {
                                            onUpdateNode(activeNode.copy(cst = cst.copy(enabled = false)), "Disabled CST")
                                        }
                                    )
                                }
                                Text(
                                    text = "In CS: ${cst.inputColorSpace.displayName}",
                                    fontSize = 9.sp,
                                    color = ResolveColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(ResolveColors.ElevatedCardBg)
                                        .clickable {
                                            val next = csList[(csList.indexOf(cst.inputColorSpace).coerceAtLeast(0) + 1) % csList.size]
                                            onUpdateNode(activeNode.copy(cst = cst.copy(inputColorSpace = next)), null)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                                Text(
                                    text = "In Gm: ${cst.inputGamma.displayName}",
                                    fontSize = 9.sp,
                                    color = ResolveColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(ResolveColors.ElevatedCardBg)
                                        .clickable {
                                            val next = gmList[(gmList.indexOf(cst.inputGamma).coerceAtLeast(0) + 1) % gmList.size]
                                            onUpdateNode(activeNode.copy(cst = cst.copy(inputGamma = next)), null)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                                Text(
                                    text = "Out CS: ${cst.outputColorSpace.displayName}",
                                    fontSize = 9.sp,
                                    color = ResolveColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(ResolveColors.ElevatedCardBg)
                                        .clickable {
                                            val next = csList[(csList.indexOf(cst.outputColorSpace).coerceAtLeast(0) + 1) % csList.size]
                                            onUpdateNode(activeNode.copy(cst = cst.copy(outputColorSpace = next)), null)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                                Text(
                                    text = "Out Gm: ${cst.outputGamma.displayName}",
                                    fontSize = 9.sp,
                                    color = ResolveColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(ResolveColors.ElevatedCardBg)
                                        .clickable {
                                            val next = gmList[(gmList.indexOf(cst.outputGamma).coerceAtLeast(0) + 1) % gmList.size]
                                            onUpdateNode(activeNode.copy(cst = cst.copy(outputGamma = next)), null)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "TM:${cst.toneMapping.displayName.take(6)}",
                                        fontSize = 8.sp,
                                        color = ResolveColors.TextSecondary,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(ResolveColors.ElevatedCardBg)
                                            .clickable {
                                                val tms = ToneMappingMethod.entries
                                                val next = tms[(tms.indexOf(cst.toneMapping) + 1) % tms.size]
                                                onUpdateNode(activeNode.copy(cst = cst.copy(toneMapping = next)), null)
                                            }
                                            .padding(horizontal = 3.dp, vertical = 2.dp)
                                    )
                                    Text(
                                        text = "GM:${cst.gamutMapping.displayName.take(6)}",
                                        fontSize = 8.sp,
                                        color = ResolveColors.TextSecondary,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(ResolveColors.ElevatedCardBg)
                                            .clickable {
                                                val gms = GamutMappingMethod.entries
                                                val next = gms[(gms.indexOf(cst.gamutMapping) + 1) % gms.size]
                                                onUpdateNode(activeNode.copy(cst = cst.copy(gamutMapping = next)), null)
                                            }
                                            .padding(horizontal = 3.dp, vertical = 2.dp)
                                    )
                                }
                                ResolveParameterSlider(
                                    label = "Max In Nits",
                                    value = cst.maxInputNits,
                                    valueRange = 100f..4000f,
                                    defaultValue = 1000f,
                                    decimals = 0,
                                    onValueChange = { v -> onUpdateNode(activeNode.copy(cst = cst.copy(maxInputNits = v)), null) }
                                )
                                ResolveParameterSlider(
                                    label = "Max Out Nits",
                                    value = cst.maxOutputNits,
                                    valueRange = 100f..4000f,
                                    defaultValue = 100f,
                                    decimals = 0,
                                    onValueChange = { v -> onUpdateNode(activeNode.copy(cst = cst.copy(maxOutputNits = v)), null) }
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onUpdateNode(activeNode.copy(cst = cst.copy(chromaticAdaptation = !cst.chromaticAdaptation)), null)
                                        },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Chromatic Adaptation", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                                    Text(
                                        text = if (cst.chromaticAdaptation) "ON" else "OFF",
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (cst.chromaticAdaptation) ResolveColors.ColorRgbPortGreen else ResolveColors.TextMuted
                                    )
                                }
                            }
                        }
                    }

                    itemsIndexed(activeNode.nodeEffects, key = { i, fx -> "fx_cfg_${i}_${fx.id}" }) { _, fx ->
                        fun updateFxParam(key: String, value: Float) {
                            val updatedList = activeNode.nodeEffects.map { item ->
                                if (item.id == fx.id) item.copy(parameters = item.parameters + (key to value)) else item
                            }
                            onUpdateNode(activeNode.copy(nodeEffects = updatedList), null)
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(ResolveColors.SubToolbarBg)
                                .border(
                                    width = 0.8.dp,
                                    color = if (fx.enabled) ResolveColors.ColorRgbPortGreen else ResolveColors.SubtleBorder,
                                    shape = RoundedCornerShape(4.dp)
                                )
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable {
                                        val updatedList = activeNode.nodeEffects.map { item ->
                                            if (item.id == fx.id) item.copy(enabled = !item.enabled) else item
                                        }
                                        onUpdateNode(activeNode.copy(nodeEffects = updatedList), null)
                                    }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(if (fx.enabled) ResolveColors.CoralRed else ResolveColors.TextDisabled)
                                    )
                                    Text(
                                        text = fx.displayName,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (fx.enabled) ResolveColors.TextPrimary else ResolveColors.TextMuted
                                    )
                                }
                                Text(
                                    text = "×",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ResolveColors.CoralRed,
                                    modifier = Modifier.clickable {
                                        onUpdateNode(
                                            activeNode.copy(nodeEffects = activeNode.nodeEffects.filterNot { it.id == fx.id }),
                                            "Removed ${fx.displayName}"
                                        )
                                    }
                                )
                            }

                            ResolveParameterSlider(
                                label = "Strength",
                                value = fx.parameters["strength"] ?: 0.45f,
                                valueRange = 0f..1f,
                                defaultValue = 0.45f,
                                enabled = fx.enabled,
                                onValueChange = { updateFxParam("strength", it) }
                            )
                            if ("threshold" in fx.parameters || fx.effectId in setOf("halation", "glow")) {
                                ResolveParameterSlider(
                                    label = "Threshold",
                                    value = fx.parameters["threshold"] ?: 0.60f,
                                    valueRange = 0f..1f,
                                    defaultValue = 0.60f,
                                    enabled = fx.enabled,
                                    onValueChange = { updateFxParam("threshold", it) }
                                )
                            }
                            if ("radius" in fx.parameters || fx.effectId in setOf("vignette", "halation", "glow", "gaussian_blur")) {
                                ResolveParameterSlider(
                                    label = "Radius",
                                    value = fx.parameters["radius"] ?: 0.50f,
                                    valueRange = 0.05f..1.50f,
                                    defaultValue = 0.50f,
                                    enabled = fx.enabled,
                                    onValueChange = { updateFxParam("radius", it) }
                                )
                            }
                            ResolveParameterSlider(
                                label = "Blend",
                                value = fx.parameters["blend"] ?: 1.0f,
                                valueRange = 0f..1f,
                                defaultValue = 1.0f,
                                enabled = fx.enabled,
                                onValueChange = { updateFxParam("blend", it) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Expandable clip thumbnail carousel and multi-track Color mini-timeline strip with grade status badges and right-click grade actions.
 * 日本語: グレード状態バッジやコンテキストメニューを備えたクリップサムネイル一覧およびマルチトラック・ミニタイムライン帯。
 */
@Composable
internal fun ColorClipsAndMiniTimelineStrip(
    state: ResolveWorkspaceState,
    showClips: Boolean,
    showMiniTimeline: Boolean,
    clips: List<TimelineClip>,
    timeline: TimelineModel?,
    project: ResolveProject,
    customLutNames: List<String>,
    controller: ResolveController,
    activeClip: TimelineClip?,
    activeClipId: String?,
    activeGalleryAlbum: String = "Stills 1",
    onSelectClip: (TimelineClip) -> Unit,
    onSeekFrame: (Long) -> Unit,
    onSwitchOrAddVersion: (String, Boolean) -> Unit,
    onSaveOrLoadMemory: (String, Boolean) -> Unit,
    onApplyClipsPrior: (Int) -> Unit,
    onExportCubeLut: () -> Unit
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxWidth().background(ResolveColors.SubToolbarBg)) {
        // Compact Grade Management Strip: Grade Versions | Memories A-H | 1/2 Prior | Ripple | .cube LUT Export
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(23.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                val verNames = activeClip?.gradeVersionNames?.ifEmpty { listOf("Version 1") } ?: listOf("Version 1")
                val curVer = activeClip?.activeGradeVersionName ?: "Version 1"
                verNames.take(4).forEach { vn ->
                    val sel = vn == curVer && activeClip?.useRemoteGrades != true
                    Text(
                        text = vn.replace("Version ", "V"),
                        fontSize = 8.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        color = if (sel) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (sel) ResolveColors.ElevatedCardBg else Color.Transparent)
                            .clickable { onSwitchOrAddVersion(vn, false) }
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = "+Ver",
                    fontSize = 8.sp,
                    color = ResolveColors.ColorRgbPortGreen,
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(ResolveColors.ElevatedCardBg)
                        .clickable { onSwitchOrAddVersion("Version ${verNames.size + 1}", true) }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )

                Text("|", fontSize = 8.sp, color = ResolveColors.SubtleBorder)

                listOf("A", "B", "C", "D", "E", "F", "G", "H").forEach { slot ->
                    val hasMem = project.colorMemories.containsKey(slot)
                    Text(
                        text = if (hasMem) "M$slot*" else "M$slot",
                        fontSize = 8.sp,
                        fontWeight = if (hasMem) FontWeight.Bold else FontWeight.Normal,
                        color = if (hasMem) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(2.dp))
                            .background(ResolveColors.ElevatedCardBg)
                            .clickable { onSaveOrLoadMemory(slot, !hasMem) }
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                    if (hasMem) {
                        Text(
                            text = "Sv$slot",
                            fontSize = 7.sp,
                            color = ResolveColors.TextMuted,
                            modifier = Modifier.clickable { onSaveOrLoadMemory(slot, true) }
                        )
                    }
                }

                Text("|", fontSize = 8.sp, color = ResolveColors.SubtleBorder)

                Text(
                    text = "1 Prior (=)",
                    fontSize = 8.sp,
                    color = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(ResolveColors.ElevatedCardBg)
                        .clickable { onApplyClipsPrior(1) }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
                Text(
                    text = "2 Prior (-)",
                    fontSize = 8.sp,
                    color = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(ResolveColors.ElevatedCardBg)
                        .clickable { onApplyClipsPrior(2) }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
                Text(
                    text = "Ripple",
                    fontSize = 8.sp,
                    fontWeight = if (state.colorRippleNodeChanges) FontWeight.Bold else FontWeight.Normal,
                    color = if (state.colorRippleNodeChanges) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(ResolveColors.ElevatedCardBg)
                        .clickable {
                            controller.updateUi {
                                val next = !it.colorRippleNodeChanges
                                it.copy(
                                    colorPhotoUi = it.colorPhotoUi.copy(rippleNodeChanges = next),
                                    statusBannerMessage = if (next) "Ripple Node Changes ON" else "Ripple Node Changes OFF"
                                )
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }

            Text(
                text = ".cube Export",
                fontSize = 8.sp,
                color = ResolveColors.FairlightFxAmber,
                modifier = Modifier
                    .clip(RoundedCornerShape(2.dp))
                    .background(ResolveColors.ElevatedCardBg)
                    .clickable { onExportCubeLut() }
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }

        if (showClips) {
            val tlFps = resolveEffectiveTimelineFps(project, timeline)
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(clips, key = { idx, c -> "${idx}_${c.id}" }) { idx, clip ->
                    val isSelected = clip.id == activeClipId || clip.id in state.selectedTimelineClipIds
                    val item = project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
                    val effectiveClipGraph = remember(
                        clip.colorNodeGraph,
                        clip.useRemoteGrades,
                        item?.remoteColorNodeGraph,
                        clip.colorKeyframes,
                        project.sharedNodes
                    ) {
                        resolveGraphSharedNodes(
                            ColorGradingEngine.resolveEffectiveClipGrade(clip, item, 0L).first,
                            project.sharedNodes
                        )
                    }
                    val isGraded = effectiveClipGraph.isNonUnityGraded()
                    val srcFrame = clip.computeSourceFrameAt(clip.recordStartFrame)
                    val thumb = remember(
                        clip.id,
                        clip.colorGroupId,
                        clip.inputSizing,
                        item?.id,
                        item?.filePathOrUri,
                        item?.proceduralPatternId,
                        item?.photoVersions,
                        item?.activePhotoVersionIndex,
                        srcFrame,
                        effectiveClipGraph,
                        project.colorGroups,
                        project.sharedNodes,
                        project.settings,
                        customLutNames
                    ) {
                        val (src, alreadyWorking) = TimelineFrameCompositor.decodeColorPageClipSourcePixels(
                            context,
                            project,
                            timeline,
                            clip,
                            item,
                            clip.recordStartFrame,
                            96,
                            54,
                            customLuts = controller.customLuts
                        )
                        val out = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                            sourcePixels = src,
                            width = 96,
                            height = 54,
                            project = project,
                            clip = clip,
                            mediaItem = item,
                            customLuts = controller.customLuts,
                            applyRcmOutputTransform = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
                                !(clip.bypassColorManagement || item?.bypassColorManagement == true),
                            localClipFrame = 0L,
                            alreadyInTimelineWorkingSpace = alreadyWorking
                        )
                        createSafeColorBitmap(out, 96, 54)
                    }
                    val tc = TimecodeUtils.framesToTimecode(clip.recordStartFrame, tlFps, "00:00:00:00")
                    var contextMenuOpen by remember(clip.id) { mutableStateOf(false) }
                    var contextMenuOffset by remember(clip.id) { mutableStateOf(Offset.Zero) }

                    Box {
                        Column(
                            modifier = Modifier
                                .width(114.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(ResolveColors.PanelBodyBg)
                                .border(
                                    width = if (isSelected) 1.5.dp else 0.5.dp,
                                    color = if (isSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                    shape = RoundedCornerShape(3.dp)
                                )
                                .middleClickCopyClipGrade(
                                    donorClip = clip,
                                    activeClip = activeClip,
                                    timelineId = timeline?.id,
                                    project = project,
                                    controller = controller
                                )
                                .desktopContextMenu { off ->
                                    contextMenuOffset = off
                                    contextMenuOpen = true
                                }
                                .clickable { onSelectClip(clip) }
                                .padding(3.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "%02d  %s%s".format(idx + 1, if (clip.isNodeGraphLocked) "🔒" else "", tc),
                                    fontSize = 8.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextSecondary,
                                    maxLines = 1
                                )
                                Text(
                                    text = if (clip.useRemoteGrades) "R·V${clip.trackIndex}" else "V${clip.trackIndex}",
                                    fontSize = 8.sp,
                                    color = if (clip.useRemoteGrades) ResolveColors.FairlightFxAmber else ResolveColors.TextMuted
                                )
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = clip.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(2.dp))
                                )
                                if (clip.clipColor.isNotBlank()) {
                                    resolveClipColorOrNull(clip.clipColor)?.let { cc ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(2.5.dp)
                                                .align(Alignment.TopCenter)
                                                .background(cc)
                                        )
                                    }
                                }
                                if (isGraded) {
                                    RainbowGradeBadge(modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp))
                                }
                            }
                            Text(item?.videoCodec ?: "H.264 High L4.0", fontSize = 8.sp, color = ResolveColors.TextMuted, maxLines = 1)
                        }
                        ClipThumbnailGradeContextMenu(
                            expanded = contextMenuOpen,
                            cursorOffsetPx = contextMenuOffset,
                            onDismiss = { contextMenuOpen = false },
                            clickedClip = clip,
                            activeClip = activeClip,
                            timelineId = timeline?.id,
                            project = project,
                            state = state,
                            controller = controller,
                            activeGalleryAlbum = activeGalleryAlbum
                        )
                    }
                }
            }
        }

        if (showMiniTimeline && timeline != null) {
            val totalFrames = timeline.durationFrames.coerceAtLeast(1L)
            val latestTotalFrames by rememberUpdatedState(totalFrames)
            val latestOnSeekFrame by rememberUpdatedState(onSeekFrame)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(Color(0xFF1C1C21))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                            fun seekAtX(x: Float) {
                                if (size.width > 0 && x.isFinite()) {
                                    val tf = latestTotalFrames.coerceAtLeast(1L)
                                    val rawF = (x / size.width).coerceIn(0f, 1f) * tf
                                    val f = if (rawF.isFinite()) rawF.roundToInt().toLong() else 0L
                                    latestOnSeekFrame(f.coerceIn(0L, tf - 1L))
                                }
                            }
                            down.consume()
                            seekAtX(down.position.x)
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                if (!ch.pressed) break
                                ch.consume()
                                seekAtX(ch.position.x)
                            }
                        }
                    }
                    .padding(horizontal = 8.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.width <= 4f || size.height <= 4f) return@Canvas
                    val hMid = size.height * 0.55f
                    clips.forEach { c ->
                        val sx = (c.recordStartFrame.toFloat() / totalFrames) * size.width
                        val sw = (c.durationFrames.toFloat() / totalFrames) * size.width
                        drawRect(
                            color = if (c.id == activeClipId) ResolveColors.VideoTrackBar else ResolveColors.VideoClipFill,
                            topLeft = Offset(sx, hMid - 5f),
                            size = Size((sw - 2f).coerceAtLeast(4f), 10f)
                        )
                    }
                    val px = (timeline.playheadFrame.toFloat() / totalFrames) * size.width
                    drawLine(ResolveColors.CoralRed, Offset(px, 0f), Offset(px, size.height), 2f)
                }
                Text("V1", fontSize = 8.sp, color = ResolveColors.TextMuted, modifier = Modifier.align(Alignment.CenterStart))
            }
        }
    }
}

/**
 * Compact multi-color badge indicating active node/LUT/curve grading on a clip tile.
 * 日本語: クリップにカラーグレードやLUTが適用されていることを示すレインボーバッジ。
 */
@Composable
internal fun RainbowGradeBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(
                Brush.sweepGradient(
                    listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                )
            )
            .border(0.5.dp, Color.Black, CircleShape)
    )
}

