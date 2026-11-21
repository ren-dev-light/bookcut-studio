/**
 * Node-Based VFX Compositing, AI Tools, Transcription, AnimCurves, Macros, and EBU OGraf / Motion Graphics
 * Workshop Models for BookCut Studio.
 *
 * Architectural Role:
 * - Defines the 59-tool VFX node graph ([FusionNodeType], [FusionPortRole], [FusionNode], [FusionPipe], [FusionComposition])
 *   spanning 2D/3D compositing, particles, OpenPBR, Delta/Ultra Keyers, Planar Tracking, Expressions, and Macro groups.
 * - Models AI Extras packages ([ExtrasPackageInfo]), Ripple Delete Silence ([RemoveSilenceOptions]), Auto Subtitles
 *   ([AutoCaptionOptions]), word-level [MediaTranscription], Console Scripting logs ([ScriptingConsoleLogEntry]),
 *   [InspectorPreset] snapshots, procedural [AnimCurveModifierSpec] modifiers, and EBU OGraf / Motion Graphics Workshop
 *   template manifests and bundles ([OgrafManifest], [WorkshopLayerElement], [InstalledTemplatePackage]).
 *
 * BookCut Studio ノードベースVFX合成・AI音声認識・AnimCurves・マクロ・OGrafモーショングラフィックスモデル
 *
 * アーキテクチャ上の役割:
 * - 2D/3D合成・パーティクル・キーヤー・トラッカー・エクスプレッション・マクロを網羅する全59種のVFXノードグラフ構造
 *   （[FusionComposition], [FusionNode], [FusionPipe]）を定義します。
 * - AI追加パッケージ管理、無音リップル削除、自動字幕生成、単語単位の音声文字起こし、スクリプトコンソールログ、
 *   インスペクタプリセット、プロシージャルAnimCurvesモディファイア、およびEBU OGraf準拠テンプレート＆ワークショップモデルを保持します。
 */
package io.github.bookcut.studio.core.model

import kotlinx.serialization.Serializable

// ============================================================================
// PAGE 5: VFX NODE COMPOSITING MODELS
// ページ5: VFXノードベースコンポジットモデル
// ============================================================================

/**
 * Complete catalog of 59 node tool operators available on the VFX Page flow graph.
 * VFXページのノードフローグラフで使用可能な全59種のツールノード種別。
 */
@Serializable
enum class FusionNodeType(val label: String, val shortTag: String, val category: String = "Core") {
    MEDIA_IN("MediaIn1", "MI", "I/O"),
    MEDIA_OUT("MediaOut1", "MO", "I/O"),
    LOADER("Loader", "LD", "I/O"),
    SAVER("Saver", "SV", "I/O"),
    MERGE("Merge", "Mrg", "Composite"),
    DISSOLVE("Dissolve", "DX", "Composite"),
    CHANNEL_BOOLEANS("ChannelBooleans", "Bol", "Composite"),
    TRANSFORM("Transform", "XF", "Transform"),
    CROP("Crop", "Crp", "Transform"),
    LETTERBOX("Letterbox", "Lbx", "Transform"),
    CORNER_PIN("CornerPin", "CPn", "Transform"),
    DVE("DVE", "DVE", "Transform"),
    GRID_WARP("GridWarp", "GWrp", "Warp"),
    DISPLACE("Displace", "Dsp", "Warp"),
    TEXT_PLUS("Text+", "Txt+", "Generator"),
    BACKGROUND("Background", "Bg", "Generator"),
    FAST_NOISE("FastNoise", "FN", "Generator"),
    PAINT("Paint", "Pnt", "Paint"),
    COLOR_CORRECTOR("ColorCorrector", "CC", "Color"),
    COLOR_CURVES("ColorCurves", "CCv", "Color"),
    BRIGHTNESS_CONTRAST("BrightnessContrast", "BC", "Color"),
    HUE_CURVES("HueCurves", "HCv", "Color"),
    BLUR("Blur", "Blur", "Filter"),
    DIRECTIONAL_BLUR("DirectionalBlur", "DBlr", "Filter"),
    GLOW("Glow", "Glow", "Filter"),
    SOFT_GLOW("SoftGlow", "SGlo", "Filter"),
    SHARPEN("Sharpen", "Shp", "Filter"),
    DEFOCUS("Defocus", "Dfo", "Filter"),
    SHADOW("Shadow", "Shd", "Effect"),
    VIGNETTE("Vignette", "Vig", "Effect"),
    FILM_GRAIN("FilmGrain", "FGr", "Effect"),
    DELTA_KEYER("DeltaKeyer", "DK", "Matte"),
    CHROMA_KEYER("ChromaKeyer", "CK", "Matte"),
    LUMA_KEYER("LumaKeyer", "LK", "Matte"),
    ULTRA_KEYER("UltraKeyer", "UK", "Matte"),
    MATTE_CONTROL("MatteControl", "Mat", "Matte"),
    RECTANGLE_MASK("Rectangle", "Rec", "Mask"),
    ELLIPSE_MASK("Ellipse", "Elp", "Mask"),
    POLYGON_MASK("Polygon", "Ply", "Mask"),
    BSPLINE_MASK("BSpline", "BSp", "Mask"),
    BITMAP_MASK("Bitmap", "Bmp", "Mask"),
    TRACKER("Tracker", "Trk", "Tracking"),
    PLANAR_TRACKER("PlanarTracker", "PTra", "Tracking"),
    TIME_SPEED("TimeSpeed", "TSp", "Miscellaneous"),
    TIME_STRETCHER("TimeStretcher", "TSt", "Miscellaneous"),
    DUPLICATE("Duplicate", "Dup", "Transform"),
    TRAILS("Trails", "Trl", "Effect"),
    GROUP_MACRO("Group", "Grp", "Macro"),
    SHAPE_3D("Shape3D", "S3D", "3D"),
    IMAGE_PLANE_3D("ImagePlane3D", "IP3D", "3D"),
    MERGE_3D("Merge3D", "M3D", "3D"),
    CAMERA_3D("Camera3D", "Cm3D", "3D"),
    POINT_LIGHT_3D("PointLight", "PL3D", "3D"),
    RENDERER_3D("Renderer3D", "Rn3D", "3D"),
    P_EMITTER("pEmitter", "pEm", "Particles"),
    P_DIRECTIONAL_FORCE("pDirectionalForce", "pDF", "Particles"),
    P_TURBULENCE("pTurbulence", "pTrb", "Particles"),
    P_RENDER("pRender", "pRn", "Particles"),
    OPEN_PBR("OpenPBR", "PBR", "3D")
}

/**
 * Node Connector Shapes & Semantic Colors:
 * - Triangles = Inputs (Yellow Primary BG, Green Secondary FG, Blue Effect Mask, Pink Garbage Mask,
 *   White Pre-Mask, Magenta 3D/Particle, Gray Noise Map)
 * - Square = Output
 *
 * VFXノード接続ピンの役割と色分け:
 * - 三角形 = 入力（黄: 背景BG、緑: 前景FG、青: エフェクトマスク、桃: ガベージマスク、白: プリマスク、マゼンタ: 3D/パーティクル）
 * - 四角形 = 出力
 */
@Serializable
enum class FusionPortRole {
    YELLOW_PRIMARY_BG,
    GREEN_SECONDARY_FG,
    BLUE_EFFECT_MASK,
    PINK_GARBAGE_MASK,
    WHITE_PRE_MASK,
    MAGENTA_PARTICLE_3D,
    GRAY_NOISE_MAP,
    OUTPUT_SQUARE
}

/**
 * Single operator node in a [FusionComposition] graph, holding spatial transform, merge, color, text,
 * keyer, mask, keyframe, expression, AnimCurve modifier, and macro sub-graph state.
 *
 * VFXコンポジション内の単一ノードモデル。
 * トランスフォーム・合成・色補正・テキスト・キーヤー・マスク・キーフレーム・数式エクスプレッション・
 * AnimCurvesモディファイア・マクロ内部グラフ設定を保持します。
 */
@Serializable
data class FusionNode(
    val id: String,
    val name: String,
    val type: FusionNodeType,
    val gridX: Float,
    val gridY: Float,
    val enabled: Boolean = true,
    val blend: Float = 1f, // Common Settings tab Blend (0..1)
    val multiplyByMask: Boolean = true,
    val applyMaskInverted: Boolean = false,
    val motionBlur: Boolean = false,
    val motionBlurQuality: Int = 4,
    val shutterAngle: Float = 180f,
    // Merge parameters / マージ合成パラメータ
    val mergeApplyMode: String = "Normal", // Normal, Screen, Multiply, Overlay, Darken, Lighten, Difference, Soft Light, Hard Light
    val mergeOperator: String = "Over",    // Over, In, Held Out, Atop, XOr
    val mergeSubtractiveAdditive: Float = 1f,
    val mergeAlphaGain: Float = 1f,
    val mergeBurnIn: Float = 0f,
    // Transform [XF] (0.5, 0.5 center, concatenates across adjacent XF/Merge!) / 2Dアフィン変換
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val size: Float = 1f,
    val sizeY: Float = 1f,
    val useSizeAndAspect: Boolean = true,
    val pivotX: Float = 0.5f,
    val pivotY: Float = 0.5f,
    val angle: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val edgesMode: String = "Canvas", // Canvas, Wrap, Duplicate, Mirror
    val flattenTransform: Boolean = false,
    // CornerPin / Crop / DVE (normalized bottom-left UV: top Y = 1f, bottom Y = 0f) / コーナーピン・DVE
    val cornerTopLeftX: Float = 0f,
    val cornerTopLeftY: Float = 1f,
    val cornerTopRightX: Float = 1f,
    val cornerTopRightY: Float = 1f,
    val cornerBottomLeftX: Float = 0f,
    val cornerBottomLeftY: Float = 0f,
    val cornerBottomRightX: Float = 1f,
    val cornerBottomRightY: Float = 0f,
    // ColorCorrector / BrightnessContrast / Curves / 色補正パラメータ
    val ccLift: Float = 0f,
    val ccGamma: Float = 1f,
    val ccContrast: Float = 1f,
    val ccBrightness: Float = 0f,
    val ccSaturation: Float = 1f,
    val ccHueShift: Float = 0f,
    val preDividePostMultiply: Boolean = false,
    // Text+ / Generator / Filter parameters / テキスト・ジェネレーター・フィルターパラメータ
    val styledText: String = "Title Text",
    val textSize: Float = 0.08f,
    val textFontFamily: String = "Sans-Serif",
    val textBold: Boolean = true,
    val textTracking: Float = 1f,
    val textWriteOnStart: Float = 0f,
    val textWriteOnEnd: Float = 1f,
    val textOutlineWidth: Float = 0f,
    val textOutlineColorHex: Long = 0xFF000000,
    val textDropShadow: Boolean = false,
    val bgType: String = "Solid Color", // Solid Color, Horizontal, Vertical, Four Corner, Radial
    val bgSecondaryColorHex: Long = 0xFF1E3A5F,
    val colorR: Float = 1f,
    val colorG: Float = 1f,
    val colorB: Float = 1f,
    val colorA: Float = 1f,
    val blurSize: Float = 5f,
    val glowStrength: Float = 0.6f,
    val noiseDetail: Float = 4f,
    val noiseContrast: Float = 2f,
    val noiseSeetheRate: Float = 0.05f,
    // Keyers (DeltaKeyer / ChromaKeyer / LumaKeyer) / クロマキー・ルマキー設定
    val keyColorR: Float = 0.05f,
    val keyColorG: Float = 0.78f,
    val keyColorB: Float = 0.15f,
    val keyTolerance: Float = 0.24f,
    val keySoftness: Float = 0.10f,
    val keySpillSuppression: Float = 0.65f,
    // Mask parameters (Rectangle / Ellipse / Polygon / BSpline) / マスク形状設定
    val maskWidth: Float = 0.5f,
    val maskHeight: Float = 0.5f,
    val maskCornerRadius: Float = 0f,
    val maskBorderWidth: Float = 0f,
    val maskSolid: Boolean = true,
    val maskPaintMode: String = "Merge", // Merge, Add, Subtract, Minimum, Maximum, Multiply, Invert
    val maskSoftEdge: Float = 0.02f,
    val maskInvert: Boolean = false,
    val polygonVertices: List<CurveControlPoint> = emptyList(),
    // Time / Animation / Expressions / Versions / 時間制御・キーフレーム・数式・バージョン
    val inFrameOffset: Long = 0L,
    val outFrameOffset: Long? = null,
    val speedFactor: Float = 1f,
    val extraParams: Map<String, Float> = emptyMap(),
    val keyframes: Map<String, List<KeyframePoint>> = emptyMap(),
    val styledTextKeyframes: Map<Long, String> = emptyMap(),
    val expressions: Map<String, String> = emptyMap(), // e.g. "angle" -> "time*2", "centerX" -> "0.5 + 0.1*sin(time*0.1)"
    val activeVersion: Int = 1,
    val versionSnapshots: Map<Int, Map<String, Float>> = emptyMap(),
    val isLocked: Boolean = false,
    val cacheToDisk: Boolean = false,
    // Anim Curves Modifier & Macro Sub-Composition / AnimCurvesモディファイア・マクロ定義
    val animCurves: Map<String, AnimCurveModifierSpec> = emptyMap(),
    val macroExposedInputs: List<MacroExposedInput> = emptyList(),
    val macroSubNodes: List<FusionNode> = emptyList(),
    val macroSubPipes: List<FusionPipe> = emptyList(),
    val textBackgroundEnabled: Boolean = false,
    val textBackgroundColorHex: Long = 0xFF000000,
    val textBackgroundOpacity: Float = 0.7f,
    val textBackgroundCornerRadius: Float = 12f,
    val textBackgroundPaddingX: Float = 20f,
    val textBackgroundPaddingY: Float = 10f,
    val textOuterOutlineEnabled: Boolean = false,
    val textOuterOutlineWidth: Float = 5f,
    val textOuterOutlineColorHex: Long = 0xFFFFFFFF,
    // Multi-source MediaIn / Loader binding, OGraf Loader & Saver export fields / 入出力バインディング・Saver書き出し
    val mediaPoolItemId: String? = null,
    val layerTrackIndex: Int? = null,
    val ografTemplateId: String? = null,
    val ografValues: Map<String, String> = emptyMap(),
    val saverPath: String = "",
    val saverFormat: String = "PNG"
)

/**
 * Directed connection wire between two [FusionNode] instances targeting a specific [FusionPortRole].
 * VFXフローグラフ上で上流ノード出力から下流ノードの特定入力ポートへ接続するパイプ。
 */
@Serializable
data class FusionPipe(
    val id: String,
    val fromNodeId: String,
    val toNodeId: String,
    val toPortRole: FusionPortRole = FusionPortRole.YELLOW_PRIMARY_BG
)

/**
 * Node-based VFX composition graph attached to a timeline clip, Text+ title, generator, or macro template.
 * タイムラインクリップ、Text+タイトル、ジェネレーター、マクロに保持されるVFXノードコンポジション全体。
 */
@Serializable
data class FusionComposition(
    val nodes: List<FusionNode> = emptyList(),
    val pipes: List<FusionPipe> = emptyList(),
    val viewer1NodeId: String? = "mediain1",
    val viewer2NodeId: String? = "mediaout1",
    val selectedNodeId: String? = "mediain1"
) {
    companion object {
        /**
         * Standard `MediaIn1 -> MediaOut1` identity composition for newly created timeline clips.
         * 新規クリップ用の標準パススルー構成（`MediaIn1 -> MediaOut1`）。
         */
        fun defaultPassthrough(): FusionComposition = FusionComposition(
            nodes = listOf(
                FusionNode(id = "mediain1", name = "MediaIn1", type = FusionNodeType.MEDIA_IN, gridX = 120f, gridY = 140f),
                FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 520f, gridY = 140f)
            ),
            pipes = listOf(
                FusionPipe(id = "pipe_default", fromNodeId = "mediain1", toNodeId = "mediaout1", toPortRole = FusionPortRole.YELLOW_PRIMARY_BG)
            ),
            viewer1NodeId = "mediain1",
            viewer2NodeId = "mediaout1",
            selectedNodeId = "mediain1"
        )

        /**
         * Default `Text1 -> MediaOut1` composition for Text+ titles.
         * Text+ タイトル用の初期ノード構成（`Text1 -> MediaOut1`）。
         */
        fun defaultTextPlus(
            styledText: String = "Text+",
            fontSizePx: Float = 64f,
            frameHeight: Int = 1080
        ): FusionComposition {
            val normSize = (fontSizePx / 1080f).coerceIn(0.008f, 0.5f)
            return FusionComposition(
                nodes = listOf(
                    FusionNode(
                        id = "text1",
                        name = "Text1",
                        type = FusionNodeType.TEXT_PLUS,
                        gridX = 160f,
                        gridY = 140f,
                        styledText = styledText,
                        textSize = normSize,
                        colorR = 1f,
                        colorG = 1f,
                        colorB = 1f,
                        colorA = 1f,
                        textTracking = 1f
                    ),
                    FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 480f, gridY = 140f)
                ),
                pipes = listOf(
                    FusionPipe(id = "pipe_text1_out", fromNodeId = "text1", toNodeId = "mediaout1", toPortRole = FusionPortRole.YELLOW_PRIMARY_BG)
                ),
                viewer1NodeId = null,
                viewer2NodeId = "mediaout1",
                selectedNodeId = "text1"
            )
        }

        /**
         * Standalone `MediaOut1` composition for procedural generators without upstream source media.
         * 入力メディアを持たない単体ジェネレーター用の空コンポジション（`MediaOut1` のみ）。
         */
        fun emptyGeneratorComposition(): FusionComposition = FusionComposition(
            nodes = listOf(
                FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 460f, gridY = 140f)
            ),
            pipes = emptyList(),
            viewer1NodeId = null,
            viewer2NodeId = "mediaout1",
            selectedNodeId = "mediaout1"
        )

        /**
         * Builds a multi-input `MediaIn1..N` + cascaded `Merge1..N-1 -> MediaOut1` tree when combining multiple timeline layers into a VFX Clip.
         * 複数タイムラインレイヤーから新規VFXクリップを生成する際、`MediaIn1..N` を `Merge` チェーンで自動接続したグラフを構築します。
         */
        fun multiLayerFusionClip(layerSpecs: List<Pair<Int, String?>>): FusionComposition {
            if (layerSpecs.size <= 1) {
                val singleTrack = layerSpecs.firstOrNull()?.first
                val singleMediaId = layerSpecs.firstOrNull()?.second
                return FusionComposition(
                    nodes = listOf(
                        FusionNode(
                            id = "mediain1",
                            name = "MediaIn1",
                            type = FusionNodeType.MEDIA_IN,
                            gridX = 120f,
                            gridY = 140f,
                            mediaPoolItemId = singleMediaId,
                            layerTrackIndex = singleTrack
                        ),
                        FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 520f, gridY = 140f)
                    ),
                    pipes = listOf(
                        FusionPipe(id = "pipe_default", fromNodeId = "mediain1", toNodeId = "mediaout1", toPortRole = FusionPortRole.YELLOW_PRIMARY_BG)
                    ),
                    viewer1NodeId = "mediain1",
                    viewer2NodeId = "mediaout1",
                    selectedNodeId = "mediain1"
                )
            }
            val nodes = ArrayList<FusionNode>(layerSpecs.size * 2 + 1)
            val pipes = ArrayList<FusionPipe>(layerSpecs.size * 2)
            val sortedLayers = layerSpecs.sortedBy { it.first }
            val firstSpec = sortedLayers.first()
            nodes.add(
                FusionNode(
                    id = "mediain1",
                    name = "MediaIn1",
                    type = FusionNodeType.MEDIA_IN,
                    gridX = 100f,
                    gridY = 180f,
                    mediaPoolItemId = firstSpec.second,
                    layerTrackIndex = firstSpec.first
                )
            )
            var currentStreamId = "mediain1"
            var lastMergeId = "mediain1"
            for (i in 1 until sortedLayers.size) {
                val spec = sortedLayers[i]
                val mediaIdx = i + 1
                val mediaId = "mediain$mediaIdx"
                val mergeId = "merge$i"
                val colX = 100f + i * 170f
                nodes.add(
                    FusionNode(
                        id = mediaId,
                        name = "MediaIn$mediaIdx",
                        type = FusionNodeType.MEDIA_IN,
                        gridX = colX,
                        gridY = 65f,
                        mediaPoolItemId = spec.second,
                        layerTrackIndex = spec.first
                    )
                )
                nodes.add(
                    FusionNode(
                        id = mergeId,
                        name = "Merge$i",
                        type = FusionNodeType.MERGE,
                        gridX = colX,
                        gridY = 180f
                    )
                )
                pipes.add(
                    FusionPipe(
                        id = "pipe_${currentStreamId}_to_${mergeId}_bg",
                        fromNodeId = currentStreamId,
                        toNodeId = mergeId,
                        toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
                    )
                )
                pipes.add(
                    FusionPipe(
                        id = "pipe_${mediaId}_to_${mergeId}_fg",
                        fromNodeId = mediaId,
                        toNodeId = mergeId,
                        toPortRole = FusionPortRole.GREEN_SECONDARY_FG
                    )
                )
                currentStreamId = mergeId
                lastMergeId = mergeId
            }
            val outX = 100f + sortedLayers.size * 170f
            nodes.add(
                FusionNode(
                    id = "mediaout1",
                    name = "MediaOut1",
                    type = FusionNodeType.MEDIA_OUT,
                    gridX = outX,
                    gridY = 180f
                )
            )
            pipes.add(
                FusionPipe(
                    id = "pipe_${currentStreamId}_to_mediaout1",
                    fromNodeId = currentStreamId,
                    toNodeId = "mediaout1",
                    toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
                )
            )
            return FusionComposition(
                nodes = nodes,
                pipes = pipes,
                viewer1NodeId = "mediain1",
                viewer2NodeId = "mediaout1",
                selectedNodeId = lastMergeId
            )
        }
    }
}

// ============================================================================
// AI, MCP, SILENCE, TRANSCRIPTION, PRESETS, OGRAF & WORKSHOP MODELS
// AI・MCP・無音削除・文字起こし・インスペクタプリセット・OGraf＆ワークショップモデル
// ============================================================================

/**
 * Downloadable neural model package descriptor managed by the Extras Download Manager.
 * 追加機能ダウンロードマネージャーで管理されるAIモデルパッケージ情報。
 */
@Serializable
data class ExtrasPackageInfo(
    val name: String,
    val packageId: String,
    val description: String,
    val downloadSizeMb: Int = 180,
    val installedSizeMb: Int = 240,
    val status: String = "notInstalled", // notInstalled, downloading, installing, installed
    val progress: Float = 0f,
    val studioOnly: Boolean = true
) {
    companion object {
        fun defaultResolve212Catalog(): List<ExtrasPackageInfo> = listOf(
            ExtrasPackageInfo(
                name = "AI IntelliSearch - Faster",
                packageId = "ai/intellisearch,1.0,faster",
                description = "Fast visual object, scene, and face search across Media Pool clips.",
                downloadSizeMb = 142,
                installedSizeMb = 190
            ),
            ExtrasPackageInfo(
                name = "AI IntelliSearch - Better",
                packageId = "ai/intellisearch,1.0,better",
                description = "High-precision semantic clip indexing and facial recognition.",
                downloadSizeMb = 485,
                installedSizeMb = 620
            ),
            ExtrasPackageInfo(
                name = "AI Slate ID",
                packageId = "ai/slate-id,1.0,default",
                description = "Automatic clapperboard & slate scene/take OCR marker detection.",
                downloadSizeMb = 96,
                installedSizeMb = 128
            ),
            ExtrasPackageInfo(
                name = "Extended AI Transcription Language Support 2",
                packageId = "ai/speech-recognition,2.0,large-v3-turbo",
                description = "Multilingual speech-to-text & auto-captioning across 60 languages (incl. Japanese, English, Korean).",
                downloadSizeMb = 810,
                installedSizeMb = 1040,
                studioOnly = false
            ),
            ExtrasPackageInfo(
                name = "AI Speech Generator",
                packageId = "ai/speech-synthesis,1.0,speech-synthesis",
                description = "Neural text-to-speech voiceover generation for timeline tracks.",
                downloadSizeMb = 310,
                installedSizeMb = 415
            ),
            ExtrasPackageInfo(
                name = "AI Voice Training",
                packageId = "ai/voice-convert,1.0,training",
                description = "Custom voice model training for Audio AI Voice Conversion.",
                downloadSizeMb = 265,
                installedSizeMb = 340
            )
        )
    }
}

/**
 * Parameters for `Clip > Audio Operations > Ripple Delete Silence` (jet-cut automation).
 * 「無音部分をリップル削除」（ジェットカット自動化）のしきい値・前後マージン・最小削除フレーム設定。
 */
@Serializable
data class RemoveSilenceOptions(
    val thresholdDb: Float = -25.0f, // Default: -25.0 (-100.0 .. +10.0 dB)
    val preHeadFrames: Int = 0,
    val postTailFrames: Int = 0,
    val minimumToStripFrames: Int = 24,
    val crossFadeAudio: Boolean = false
)

/**
 * Configuration for `Timeline > AI Tools > Create Subtitles from Audio`.
 * 「オーディオから字幕を作成」ダイアログの言語・文字数上限・行数・間隔オプション。
 */
@Serializable
data class AutoCaptionOptions(
    val language: String = "Auto", // Auto, Japanese, English, Korean, Mandarin Simplified, Spanish, French, German...
    val captionPreset: String = "Subtitle Default", // Subtitle Default, Teletext, Netflix
    val charsPerLine: Int = 42, // 1..60 (Japanese tutorials commonly use 18..22)
    val lineBreak: String = "Single", // Single, Double
    val gapFrames: Int = 0, // 0..10
    val extendedLanguageSupport: Boolean = false,
    val includeSpeakerName: Boolean = false
)

/**
 * Word-level or filler/silence token aligned to source media frame offsets for text-based editing.
 * テキストベース編集で使用される単語単位（フィラー・無音トークン含む）のフレーム同期データ。
 */
@Serializable
data class TranscriptionWord(
    val text: String,
    val startFrame: Long,
    val endFrame: Long,
    val isFiller: Boolean = false,
    val isSilence: Boolean = false
)

/**
 * Speaker-attributed sentence/utterance segment within a [MediaTranscription].
 * 話者ラベルと単語タイムスタンプ列を持つ文字起こしセグメント。
 */
@Serializable
data class TranscriptionSegment(
    val id: String,
    val startFrame: Long,
    val endFrame: Long,
    val text: String,
    val speaker: String = "Speaker 1",
    val words: List<TranscriptionWord> = emptyList()
)

/**
 * Complete speech-to-text transcript attached to a [MediaPoolItem].
 * メディアプール素材に紐付く音声文字起こしデータ全体。
 */
@Serializable
data class MediaTranscription(
    val language: String = "ja",
    val segments: List<TranscriptionSegment> = emptyList()
)

/**
 * Log line emitted by Python/Lua scripting, AI Copilot workflows, or the local MCP server (`Workspace > Console`).
 * スクリプト実行（Python/Lua）・AIアシスタント・MCPサーバーからコンソールへ出力されるログエントリ。
 */
@Serializable
data class ScriptingConsoleLogEntry(
    val timestampMs: Long,
    val domain: String = "Py3", // Py3, Lua, AI, MCP, Warning, Error
    val isError: Boolean = false,
    val text: String
)

/**
 * Target Inspector category for reusable [InspectorPreset] snapshots.
 * インスペクタプリセットの保存対象セクション種別。
 */
@Serializable
enum class InspectorSectionType(val label: String) {
    TRANSFORM("Transform"),
    CROPPING("Cropping"),
    DYNAMIC_ZOOM("Dynamic Zoom"),
    COMPOSITE("Composite"),
    SPEED_CHANGE("Speed Change"),
    STABILIZATION("Stabilization"),
    LENS_CORRECTION("Lens Correction"),
    TEXT_PLUS("Text+"),
    AUDIO_VOLUME_PAN("Volume and Pan"),
    AUDIO_VOICE_DIALOGUE("Voice & Dialogue"),
    EFFECTS("Effects"),
    FULL_CLIP("Full Clip Inspector")
}

/**
 * User-saved Inspector parameter preset applicable to any clip's matching [InspectorSectionType].
 * 任意のクリップへ再利用適用できるユーザー保存インスペクタプリセット。
 */
@Serializable
data class InspectorPreset(
    val id: String,
    val name: String,
    val section: InspectorSectionType,
    val propertiesSnapshot: TimelineClipProperties,
    val createdAtEpochMs: Long = 0L
)

/**
 * Normalized time driver (`0..1`) for VFX `AnimCurves` procedural modifiers (auto-stretches to clip duration!).
 * VFX `AnimCurves` モディファイアの正規化時間ソース（クリップ尺変更に自動追従する Duration 等）。
 */
@Serializable
enum class AnimCurveSource(val label: String) {
    DURATION("Duration"),
    TRANSITION("Transition"),
    CUSTOM("Custom")
}

/**
 * Interpolation family for an [AnimCurveModifierSpec].
 * `AnimCurves` モディファイアの補間カーブ方式。
 */
@Serializable
enum class AnimCurveType(val label: String) {
    LINEAR("Linear"),
    EASING("Easing"),
    CUSTOM("Custom")
}

/**
 * Standard Robert Penner analytical easing functions for AnimCurves and Motion Graphics Workshop layers.
 * AnimCurves およびモーショングラフィックス・ワークショップ共通の標準イージング関数プリセット。
 */
@Serializable
enum class AnimEasePreset(val label: String) {
    NONE("None"),
    SINE("Sine"),
    QUAD("Quad"),
    CUBIC("Cubic"),
    QUART("Quart"),
    QUINT("Quint"),
    EXPO("Expo"),
    CIRC("Circ"),
    BACK("Back"),
    ELASTIC("Elastic"),
    BOUNCE("Bounce")
}

/**
 * Procedural `AnimCurves` modifier specification driving a [FusionNode] parameter without hardcoded frame keyframes.
 * フレーム番号固定のキーフレームを使わず、クリップ尺に応じてパラメータを自動アニメーションさせる AnimCurves 仕様。
 */
@Serializable
data class AnimCurveModifierSpec(
    val source: AnimCurveSource = AnimCurveSource.DURATION,
    val curveType: AnimCurveType = AnimCurveType.EASING,
    val easeIn: AnimEasePreset = AnimEasePreset.NONE,
    val easeOut: AnimEasePreset = AnimEasePreset.CUBIC,
    val customPoints: List<CurveControlPoint> = listOf(
        CurveControlPoint(0f, 0f),
        CurveControlPoint(0.35f, 0.85f),
        CurveControlPoint(1f, 1f)
    ),
    val mirror: Boolean = false,
    val invert: Boolean = false,
    val scale: Float = 1f,
    val offset: Float = 0f,
    val clipLow: Boolean = false,
    val clipHigh: Boolean = false,
    val timeScale: Float = 1f,
    val timeOffset: Float = 0f
)

/**
 * Exposed Inspector control mapping for a VFX Macro (`GROUP_MACRO`) or `.setting` / `.drfx` template.
 * VFXマクロ（`GROUP_MACRO`）および `.drfx` テンプレートでエディットページのインスペクタに公開する入力定義。
 */
@Serializable
data class MacroExposedInput(
    val inputId: String,
    val label: String,
    val sourceNodeId: String,
    val sourceParamKey: String,
    val defaultValue: String = "",
    val minVal: Float = 0f,
    val maxVal: Float = 1f
)

/**
 * Graphics Data Definition (GDD) schema property exposed by an EBU [OgrafManifest] template.
 * EBU OGraf モーショングラフィックステンプレートがインスペクタへ公開するGDDプロパティスキーマ。
 */
@Serializable
data class OgrafPropertySpec(
    val key: String,
    val title: String,
    val type: String = "string", // string, number, integer, boolean
    val gddType: String = "single-line", // single-line, multi-line, color-rrggbb, color-rrggbbaa, select, percentage, duration-ms
    val defaultValue: String = "",
    val minimum: Float? = null,
    val maximum: Float? = null,
    val enumValues: List<String> = emptyList(),
    val enumLabels: List<String> = emptyList()
)

/**
 * Custom triggerable state-change action declared by an EBU [OgrafManifest] graphic.
 * OGraf グラフィック内で任意のタイミングに発火可能なカスタムアクション定義。
 */
@Serializable
data class OgrafCustomActionSpec(
    val id: String,
    val name: String,
    val description: String = "",
    val durationMs: Long = 400L
)

/**
 * Nominal transition duration in milliseconds for `playAction`, `stopAction`, `updateAction`, or `customAction`.
 * OGraf のイン（Play）・アウト（Stop）・更新アクションの標準所要時間（ミリ秒）。
 */
@Serializable
data class OgrafActionDuration(
    val type: String, // playAction, stopAction, updateAction, customAction
    val durationMs: Long,
    val customActionId: String? = null
)

/**
 * Timeline-scheduled OGraf action cue on a placed graphic clip (`isAutoStop = true` stays pinned to clip tail on trim).
 * タイムライン上のOGrafクリップにスケジュール配置されたアクション（`isAutoStop = true` はトリム時に自動で末尾へ追従）。
 */
@Serializable
data class OgrafScheduledAction(
    val id: String,
    val type: String, // playAction, stopAction, customAction
    val customActionId: String? = null,
    val name: String = "",
    val frameOffset: Long = 0L,
    val durationMs: Long = 500L,
    val isAutoStop: Boolean = false
)

/**
 * Visual layer primitive authored in the BookCut Motion Graphics Workshop (`Text`, `PillBox`, `ScoreBar`, etc.).
 * モーショングラフィックス・ワークショップで構築されるビジュアルレイヤー要素（テキスト・座布団ピル・スコアバー・イン／アウト演出）。
 */
@Serializable
data class WorkshopLayerElement(
    val id: String,
    val layerType: String = "Text", // Text, PillBox, AccentBar, CalloutPointer, ScoreBar, ProgressGraph
    val name: String = "Headline",
    val textValue: String = "MOTION GRAPHICS",
    val boundPropertyKey: String = "",
    val xNorm: Float = 0.5f,
    val yNorm: Float = 0.80f,
    val widthNorm: Float = 0.56f,
    val heightNorm: Float = 0.11f,
    val fontSizeSp: Float = 52f,
    val fontFamily: String = "Sans-Serif",
    val bold: Boolean = true,
    val fillColorHex: String = "#FFFFFF",
    val secondaryColorHex: String = "#EE5340",
    val useGradient: Boolean = false,
    val strokeColorHex: String = "#000000",
    val strokeWidth: Float = 0f,
    val bgColorHex: String = "#141820",
    val bgOpacity: Float = 0.88f,
    val cornerRadius: Float = 10f,
    val shadowOpacity: Float = 0.55f,
    val glowStrength: Float = 0f,
    val introMotion: String = "SlideUp", // None, SlideUp, SlideLeft, PopScale, WipeReveal, KineticStagger, FadeBlur
    val holdMotion: String = "None",     // None, SubtleFloat, PulseGlow, TickerScroll
    val outroMotion: String = "SlideDown", // None, SlideDown, SlideRight, PopOut, WipeHide, FadeBlur
    val introEase: AnimEasePreset = AnimEasePreset.CUBIC,
    val outroEase: AnimEasePreset = AnimEasePreset.CUBIC,
    val staggerDelayMs: Long = 0L,
    val numericValue: Float = 75f,
    val numericMax: Float = 100f
)

/**
 * EBU OGraf `.ograf.json` manifest and Workshop layer composition describing a reusable broadcast/social graphic template.
 * EBU OGraf マニフェストおよびワークショップレイヤー構成を保持する再利用可能なモーショングラフィックス定義。
 */
@Serializable
data class OgrafManifest(
    val id: String,
    val name: String,
    val description: String = "",
    val author: String = "BookCut Studio",
    val version: String = "1.0.0",
    val category: String = "Titles", // Titles, Lower Thirds, Callouts, Kinetic, Graphs, Effects, Generators, Transitions
    val durationSeconds: Double = 5.0,
    val supportsNonRealTime: Boolean = true,
    val properties: List<OgrafPropertySpec> = emptyList(),
    val actionDurations: List<OgrafActionDuration> = listOf(
        OgrafActionDuration("playAction", 800L),
        OgrafActionDuration("stopAction", 500L)
    ),
    val customActions: List<OgrafCustomActionSpec> = emptyList(),
    val builtInRendererStyle: String = "WorkshopLayers", // BreakingNews, SportMatchResult, WorkshopLayers, ClipEffectPunch
    val workshopLayers: List<WorkshopLayerElement> = emptyList(),
    val rawJavaScriptSource: String = ""
) {
    fun defaultClipDurationSeconds(): Double {
        val playMs = actionDurations.firstOrNull { it.type == "playAction" }?.durationMs?.takeIf { it > 0L } ?: 0L
        val stopMs = actionDurations.firstOrNull { it.type == "stopAction" }?.durationMs?.takeIf { it > 0L } ?: 0L
        val minActSec = (playMs + stopMs) / 1000.0
        val declared = if (durationSeconds > 0.0) durationSeconds else 10.0
        return kotlin.math.max(declared, minActSec).coerceAtLeast(1.0)
    }

    fun defaultValuesMap(): Map<String, String> =
        properties.associate { it.key to it.defaultValue }

    /**
     * Generates the default `Play` (at frame 0) and auto-pinned `Stop` (at clip tail) schedule for a new timeline instance.
     * タイムライン配置時に先頭の `Play` アクションと末尾自動追従の `Stop` アクションの初期スケジュールを生成します。
     */
    fun buildInitialSchedule(clipDurationFrames: Long, fps: Double): List<OgrafScheduledAction> {
        val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val list = ArrayList<OgrafScheduledAction>(2)
        val playSpec = actionDurations.firstOrNull { it.type == "playAction" }
        list.add(
            OgrafScheduledAction(
                id = "act_play_0",
                type = "playAction",
                name = "Play",
                frameOffset = 0L,
                durationMs = playSpec?.durationMs ?: 800L,
                isAutoStop = false
            )
        )
        val stopSpec = actionDurations.firstOrNull { it.type == "stopAction" }
        if (stopSpec != null) {
            val stopFrames = if (stopSpec.durationMs < 0L) {
                1L
            } else {
                kotlin.math.ceil((stopSpec.durationMs / 1000.0) * safeFps).toLong().coerceAtLeast(1L)
            }
            val stopStart = (clipDurationFrames - stopFrames).coerceAtLeast(0L)
            list.add(
                OgrafScheduledAction(
                    id = "act_stop_auto",
                    type = "stopAction",
                    name = "Stop",
                    frameOffset = stopStart,
                    durationMs = stopSpec.durationMs.coerceAtLeast(100L),
                    isAutoStop = true
                )
            )
        }
        return list
    }
}

/**
 * Installed `.drfx`, `.ograf`, `.setting`, or Workshop template bundle managed by the Template & Package Manager.
 * テンプレート＆パッケージマネージャーで管理されるインストール済みバンドル（`.drfx` / `.ograf` / `.setting` / Workshop）。
 */
@Serializable
data class InstalledTemplatePackage(
    val packageId: String,
    val packageName: String,
    val author: String = "BookCut Workshop",
    val version: String = "1.0.0",
    val sourceFormat: String = "OGraf", // DRFX, OGraf, Setting, Workshop
    val archived: Boolean = false,
    val templates: List<OgrafManifest> = emptyList(),
    val fusionMacroComposition: FusionComposition? = null,
    val installedFilePath: String = ""
)
