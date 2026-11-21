/**
 * BookCut Studio — Script Expression Lexer, Coercions & Inspector/Deliver Dictionary Mappers
 *
 * Shared lexical, dynamic-typing, and domain-mapping helpers for [ResolveScriptingEngine] and [ScriptRuntime]:
 * - Tokenizes Python 3 and Lua expressions ([TokKind], [Tok], [tokenizeExpr]) including multi-char
 *   operators (`==`, `!=`, `~=`, `<=`, `>=`, `//`, `**`, `..`) and escaped string literals
 * - Splits top-level statements (`;`), call arguments (`,`), keywords, and assignment (`=`) outside quotes/brackets
 * - Performs Python/Lua truthiness, numeric (`Long`/`Double`), relational comparison, and iterable coercions
 * - Maps script dictionaries onto [RemoveSilenceOptions], [AutoCaptionOptions], [TimelineClipProperties],
 *   [DeliverRenderSettings], and builds the OpenFX / Transition / Generator / Audio FX catalog
 *
 * 日本語概要:
 * Python 3 / Lua スクリプト評価エンジン向けの字句解析器・動的型変換・設定辞書マッパー群です。
 * - 複数文字演算子（`!=`、`~=`、`//`、`**`、`..`）やエスケープ文字列に対応するトークナイザ（[tokenizeExpr]）
 * - クォートやネスト括弧を考慮したセミコロン文分割・引数分割・代入演算子検出ヘルパー
 * - 真偽値・整数／浮動小数点・比較演算・イテラブル変換などの言語横断型コアーション処理
 * - 無音削除設定、自動字幕設定、クリップインスペクタ属性、デリバー書き出し設定辞書、およびエフェクトカタログ変換
 */
package io.github.bookcut.studio.engine.scripting

import io.github.bookcut.studio.core.model.AutoCaptionOptions
import io.github.bookcut.studio.core.model.CompositeMode
import io.github.bookcut.studio.core.model.DeliverRenderSettings
import io.github.bookcut.studio.core.model.DynamicZoomEase
import io.github.bookcut.studio.core.model.RemoveSilenceOptions
import io.github.bookcut.studio.core.model.RenderJobState
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

internal data class BuiltinFunctionRef(val name: String)

internal enum class TokKind { IDENT, NUMBER, STRING, OP, PUNCT }
internal data class Tok(val kind: TokKind, val text: String) {
    fun isKeyword(kw: String): Boolean = kind == TokKind.IDENT && text == kw
}

/**
 * Lexical scanner converting a Python or Lua expression string into [Tok] tokens.
 *
 * 日本語: Python または Lua の式文字列を演算子・識別子・数値・文字列トークン列へ分解します。
 */
internal fun tokenizeExpr(src: String, isLua: Boolean): List<Tok> {
    val out = ArrayList<Tok>()
    var i = 0
    val n = src.length
    while (i < n) {
        val ch = src[i]
        if (ch.isWhitespace()) {
            i++
            continue
        }
        // Lua [[ ... ]] raw string
        if (isLua && ch == '[' && i + 1 < n && src[i + 1] == '[') {
            val close = src.indexOf("]]", i + 2)
            if (close >= 0) {
                out.add(Tok(TokKind.STRING, src.substring(i + 2, close)))
                i = close + 2
                continue
            }
        }
        // Quoted string
        if (ch == '"' || ch == '\'') {
            // Triple quote check
            if (i + 2 < n && src[i + 1] == ch && src[i + 2] == ch) {
                val triple = "$ch$ch$ch"
                val close = src.indexOf(triple, i + 3)
                if (close >= 0) {
                    out.add(Tok(TokKind.STRING, src.substring(i + 3, close)))
                    i = close + 3
                    continue
                }
            }
            val sb = StringBuilder()
            i++
            while (i < n && src[i] != ch) {
                if (src[i] == '\\' && i + 1 < n) {
                    i++
                    when (src[i]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        else -> sb.append(src[i])
                    }
                } else {
                    sb.append(src[i])
                }
                i++
            }
            if (i < n && src[i] == ch) i++
            out.add(Tok(TokKind.STRING, sb.toString()))
            continue
        }
        // Number
        if (ch.isDigit() || (ch == '.' && i + 1 < n && src[i + 1].isDigit())) {
            val start = i
            var seenDot = false
            while (i < n && (src[i].isDigit() || (!seenDot && src[i] == '.' && !(i + 1 < n && src[i + 1] == '.')))) {
                if (src[i] == '.') seenDot = true
                i++
            }
            out.add(Tok(TokKind.NUMBER, src.substring(start, i)))
            continue
        }
        // Identifier
        if (ch.isLetter() || ch == '_') {
            val start = i
            while (i < n && (src[i].isLetterOrDigit() || src[i] == '_')) i++
            out.add(Tok(TokKind.IDENT, src.substring(start, i)))
            continue
        }
        // Multi-char operators
        val two = if (i + 1 < n) src.substring(i, i + 2) else ""
        if (two in setOf("==", "!=", "~=", "<=", ">=", "//", "..")) {
            out.add(Tok(TokKind.OP, two))
            i += 2
            continue
        }
        if (ch in setOf('+', '-', '*', '/', '%', '<', '>', '#')) {
            out.add(Tok(TokKind.OP, ch.toString()))
            i++
            continue
        }
        out.add(Tok(TokKind.PUNCT, ch.toString()))
        i++
    }
    return out
}

internal fun stripLineComment(line: String, isLua: Boolean): String {
    var inQuote: Char? = null
    var i = 0
    while (i < line.length) {
        val c = line[i]
        if (inQuote != null) {
            if (c == '\\' && i + 1 < line.length) {
                i += 2
                continue
            }
            if (c == inQuote) inQuote = null
        } else {
            if (c == '"' || c == '\'') {
                inQuote = c
            } else if (!isLua && c == '#') {
                return line.substring(0, i)
            } else if (isLua && c == '-' && i + 1 < line.length && line[i + 1] == '-') {
                return line.substring(0, i)
            }
        }
        i++
    }
    return line
}

internal fun bracketBalance(s: String): Int {
    var depth = 0
    var inQuote: Char? = null
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (inQuote != null) {
            if (c == '\\' && i + 1 < s.length) { i += 2; continue }
            if (c == inQuote) inQuote = null
        } else {
            when (c) {
                '"', '\'' -> inQuote = c
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth = (depth - 1).coerceAtLeast(0)
            }
        }
        i++
    }
    return depth
}

internal fun splitTopLevelSemicolons(s: String): List<String> {
    val out = ArrayList<String>()
    var depth = 0
    var inQuote: Char? = null
    var start = 0
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (inQuote != null) {
            if (c == '\\' && i + 1 < s.length) { i += 2; continue }
            if (c == inQuote) inQuote = null
        } else {
            when (c) {
                '"', '\'' -> inQuote = c
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth = (depth - 1).coerceAtLeast(0)
                ';' -> if (depth == 0) {
                    out.add(s.substring(start, i))
                    start = i + 1
                }
            }
        }
        i++
    }
    out.add(s.substring(start))
    return out
}

internal fun splitTopLevelArgs(s: String): List<String> {
    val out = ArrayList<String>()
    var depth = 0
    var inQuote: Char? = null
    var start = 0
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (inQuote != null) {
            if (c == '\\' && i + 1 < s.length) { i += 2; continue }
            if (c == inQuote) inQuote = null
        } else {
            when (c) {
                '"', '\'' -> inQuote = c
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth = (depth - 1).coerceAtLeast(0)
                ',' -> if (depth == 0) {
                    out.add(s.substring(start, i).trim())
                    start = i + 1
                }
            }
        }
        i++
    }
    val tail = s.substring(start).trim()
    if (tail.isNotEmpty()) out.add(tail)
    return out
}

internal fun findKeywordOutsideQuotes(s: String, kw: String): Int {
    var depth = 0
    var inQuote: Char? = null
    var i = 0
    while (i <= s.length - kw.length) {
        val c = s[i]
        if (inQuote != null) {
            if (c == '\\' && i + 1 < s.length) { i += 2; continue }
            if (c == inQuote) inQuote = null
        } else {
            when (c) {
                '"', '\'' -> inQuote = c
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth = (depth - 1).coerceAtLeast(0)
            }
            if (depth == 0 && s.regionMatches(i, kw, 0, kw.length)) return i
        }
        i++
    }
    return -1
}

internal fun findTopLevelAssignmentEquals(s: String): Int {
    var depth = 0
    var inQuote: Char? = null
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (inQuote != null) {
            if (c == '\\' && i + 1 < s.length) { i += 2; continue }
            if (c == inQuote) inQuote = null
        } else {
            when (c) {
                '"', '\'' -> inQuote = c
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth = (depth - 1).coerceAtLeast(0)
                '=' -> if (depth == 0) {
                    val prev = s.getOrNull(i - 1)
                    val next = s.getOrNull(i + 1)
                    if (prev != '=' && prev != '!' && prev != '~' && prev != '<' && prev != '>' && next != '=') {
                        return i
                    }
                }
            }
        }
        i++
    }
    return -1
}

internal fun isTruthy(v: Any?): Boolean = when (v) {
    null, Unit -> false
    is Boolean -> v
    is Number -> v.toDouble() != 0.0
    is String -> v.isNotEmpty()
    is Collection<*> -> v.isNotEmpty()
    is Map<*, *> -> v.isNotEmpty()
    else -> true
}

internal fun toLong(v: Any?): Long = when (v) {
    is Number -> v.toLong()
    is Boolean -> if (v) 1L else 0L
    is String -> v.trim().toLongOrNull() ?: v.trim().toDoubleOrNull()?.roundToLong() ?: 0L
    else -> 0L
}

internal fun toDouble(v: Any?): Double = when (v) {
    is Number -> v.toDouble()
    is Boolean -> if (v) 1.0 else 0.0
    is String -> v.trim().toDoubleOrNull() ?: 0.0
    else -> 0.0
}

internal fun compareValues(a: Any?, b: Any?, op: String): Boolean {
    if (op == "==" || op == "!=" || op == "~=") {
        val eq = when {
            a is Number && b is Number -> abs(a.toDouble() - b.toDouble()) < 1e-7
            else -> a == b || (a != null && b != null && a.toString() == b.toString() && (a is String || b is String))
        }
        return if (op == "==") eq else !eq
    }
    val da = toDouble(a)
    val db = toDouble(b)
    return when (op) {
        "<" -> da < db
        "<=" -> da <= db
        ">" -> da > db
        ">=" -> da >= db
        else -> false
    }
}

internal fun toIterableItems(v: Any?): List<Any?> = when (v) {
    is List<*> -> v
    is Set<*> -> v.toList()
    is Map<*, *> -> v.keys.toList()
    is Iterable<*> -> v.toList()
    null -> emptyList()
    else -> listOf(v)
}

internal fun parseTrackType(raw: String?): TrackType? {
    val norm = raw?.trim()?.lowercase(Locale.US) ?: return null
    return when {
        norm.startsWith("video") || norm == "v" -> TrackType.VIDEO
        norm.startsWith("audio") || norm == "a" -> TrackType.AUDIO
        norm.startsWith("sub") || norm == "st" -> TrackType.SUBTITLE
        else -> null
    }
}

/** Parses `RemoveSilence` dictionary keys into [RemoveSilenceOptions] / 無音削除オプション辞書を解析します。 */
internal fun parseRemoveSilenceOptionsImpl(dict: Map<*, *>?): RemoveSilenceOptions {
    if (dict == null) return RemoveSilenceOptions()
    val thresh = (dict["thresholdDb"] ?: dict["threshold"] ?: dict["Threshold"])
        ?.let(::toDouble)?.toFloat() ?: -25.0f
    val pre = (dict["preHeadFrames"] ?: dict["preHead"] ?: dict["PreHead"])
        ?.let(::toLong)?.toInt() ?: 0
    val post = (dict["postTailFrames"] ?: dict["postTail"] ?: dict["PostTail"])
        ?.let(::toLong)?.toInt() ?: 0
    val minStrip = (dict["minimumToStripFrames"] ?: dict["minimumToStrip"] ?: dict["MinimumToStrip"])
        ?.let(::toLong)?.toInt() ?: 24
    val cross = (dict["crossFadeAudio"] ?: dict["crossfade"] ?: dict["CrossfadeAudio"])
        ?.let(::isTruthy) ?: false
    return RemoveSilenceOptions(
        thresholdDb = thresh.coerceIn(-100f, 10f),
        preHeadFrames = pre.coerceAtLeast(0),
        postTailFrames = post.coerceAtLeast(0),
        minimumToStripFrames = minStrip.coerceAtLeast(1),
        crossFadeAudio = cross
    )
}

/** Parses `CreateSubtitlesFromAudio` dictionary keys into [AutoCaptionOptions] / 自動字幕オプション辞書を解析します。 */
internal fun parseAutoCaptionOptionsImpl(dict: Map<*, *>?): AutoCaptionOptions {
    if (dict == null) return AutoCaptionOptions()
    val lang = (dict["language"] ?: dict["languageId"] ?: dict["Language"])?.toString() ?: "Auto"
    val preset = (dict["captionPreset"] ?: dict["preset"] ?: dict["CaptionPreset"])?.toString() ?: "Subtitle Default"
    val chars = (dict["charsPerLine"] ?: dict["charactersPerLine"] ?: dict["maxCharsPerLine"])
        ?.let(::toLong)?.toInt() ?: 42
    val lines = (dict["lineBreak"] ?: dict["lines"] ?: dict["LineBreak"])?.toString()?.let {
        if (it == "2" || it.equals("Double", true)) "Double" else "Single"
    } ?: "Single"
    val gap = (dict["gapFrames"] ?: dict["gap"] ?: dict["Gap"])
        ?.let(::toLong)?.toInt() ?: 0
    val extLang = (dict["extendedLanguageSupport"] ?: dict["ExtendedLanguageSupport"])?.let(::isTruthy) ?: false
    val incSpeaker = (dict["includeSpeakerName"] ?: dict["IncludeSpeakerName"])?.let(::isTruthy) ?: false
    return AutoCaptionOptions(
        language = lang,
        captionPreset = preset,
        charsPerLine = chars.coerceIn(1, 60),
        lineBreak = lines,
        gapFrames = gap.coerceIn(0, 10),
        extendedLanguageSupport = extLang,
        includeSpeakerName = incSpeaker
    )
}

internal fun applyClipPropertyUpdate(
    pr: TimelineClipProperties,
    rawKey: String,
    rawVal: Any?
): TimelineClipProperties {
    val fVal = toDouble(rawVal).toFloat()
    return when (rawKey.trim().lowercase(Locale.US)) {
        "pan", "positionx" -> pr.copy(positionX = fVal)
        "tilt", "positiony" -> pr.copy(positionY = fVal)
        "zoomx" -> pr.copy(zoomX = fVal.coerceAtLeast(0.01f), zoomY = if (pr.zoomGang) fVal.coerceAtLeast(0.01f) else pr.zoomY)
        "zoomy" -> pr.copy(zoomY = fVal.coerceAtLeast(0.01f), zoomX = if (pr.zoomGang) fVal.coerceAtLeast(0.01f) else pr.zoomX)
        "zoomgang" -> pr.copy(zoomGang = isTruthy(rawVal))
        "rotationangle", "rotation" -> pr.copy(rotationAngle = fVal)
        "anchorpointx", "anchorx" -> pr.copy(anchorX = fVal)
        "anchorpointy", "anchory" -> pr.copy(anchorY = fVal)
        "pitch" -> pr.copy(pitch = fVal)
        "yaw" -> pr.copy(yaw = fVal)
        "flipx", "fliph" -> pr.copy(flipH = isTruthy(rawVal))
        "flipy", "flipv" -> pr.copy(flipV = isTruthy(rawVal))
        "cropleft" -> pr.copy(croppingEnabled = true, cropLeft = fVal.coerceAtLeast(0f))
        "cropright" -> pr.copy(croppingEnabled = true, cropRight = fVal.coerceAtLeast(0f))
        "croptop" -> pr.copy(croppingEnabled = true, cropTop = fVal.coerceAtLeast(0f))
        "cropbottom" -> pr.copy(croppingEnabled = true, cropBottom = fVal.coerceAtLeast(0f))
        "cropsoftness" -> pr.copy(croppingEnabled = true, cropSoftness = fVal)
        "cropretain" -> pr.copy(retainImagePosition = isTruthy(rawVal))
        "opacity" -> pr.copy(opacity = fVal.coerceIn(0f, 100f))
        "compositemode" -> {
            // Accept numeric ordinal constants (`COMPOSITE_*` `0..31`) in addition to string displayName/enum name
            // 数値オーディナル定数（`COMPOSITE_*` `0..31`）および表示名／列挙子名の双方を解決
            val ordIdx = (rawVal as? Number)?.toInt() ?: rawVal?.toString()?.trim()?.toIntOrNull()
            val cm = (if (ordIdx != null) CompositeMode.entries.getOrNull(ordIdx) else null)
                ?: CompositeMode.entries.firstOrNull {
                    it.displayName.equals(rawVal?.toString(), true) || it.name.equals(rawVal?.toString(), true)
                }
                ?: pr.compositeMode
            pr.copy(compositeMode = cm)
        }
        "dynamiczoomenabled" -> pr.copy(dynamicZoomEnabled = isTruthy(rawVal))
        "dynamiczoomease" -> {
            // Accept numeric ordinal constants (`DYNAMIC_ZOOM_EASE_*` `0..3`) in addition to string label/enum name
            // 数値オーディナル定数（`DYNAMIC_ZOOM_EASE_*` `0..3`）およびラベル名／列挙子名の双方を解決
            val ordIdx = (rawVal as? Number)?.toInt() ?: rawVal?.toString()?.trim()?.toIntOrNull()
            val ez = (if (ordIdx != null) DynamicZoomEase.entries.getOrNull(ordIdx) else null)
                ?: DynamicZoomEase.entries.firstOrNull {
                    it.label.equals(rawVal?.toString(), true) || it.name.equals(rawVal?.toString(), true)
                }
                ?: pr.dynamicZoomEase
            pr.copy(dynamicZoomEnabled = true, dynamicZoomEase = ez)
        }
        "distortion", "lensdistortion" -> pr.copy(lensDistortion = fVal)
        "volume", "audiovolume", "audiovolumedb" -> pr.copy(audioVolumeDb = fVal.coerceIn(-100f, 30f))
        "audiopan" -> pr.copy(audioPan = fVal.coerceIn(-100f, 100f))
        "voiceisolation", "audiovoiceisolationenabled" -> pr.copy(voiceIsolationEnabled = isTruthy(rawVal))
        "dialogueleveler", "audiodialoguelevelerenabled" -> pr.copy(dialogueLevelerEnabled = isTruthy(rawVal))
        "fadein", "fadeinframes" -> pr.copy(fadeInFrames = toLong(rawVal).coerceAtLeast(0L))
        "fadeout", "fadeoutframes" -> pr.copy(fadeOutFrames = toLong(rawVal).coerceAtLeast(0L))
        "text", "textcontent" -> pr.copy(textContent = rawVal?.toString().orEmpty())
        "fontsize" -> pr.copy(fontSize = fVal.coerceIn(8f, 300f))
        else -> pr
    }
}

internal fun canonicalRenderFormatKey(rawFormat: String): String =
    when (rawFormat.trim().lowercase(Locale.US)) {
        "mp4" -> "MP4"
        "quicktime", "mov" -> "QuickTime"
        "mkv" -> "MKV"
        "wav", "audio" -> "WAV"
        "png", "png sequence" -> "PNG"
        "tiff", "tif", "tiff sequence" -> "TIFF"
        "dpx", "dpx sequence" -> "DPX"
        "exr", "openexr" -> "EXR"
        "fcpxml", "xml" -> "FCPXML"
        "edl" -> "EDL"
        "aaf" -> "AAF"
        "srt" -> "SRT"
        "vtt", "webvtt" -> "VTT"
        else -> rawFormat.trim().ifBlank { "MP4" }
    }

/** Maps a render format identifier to its canonical container extension / フォーマット名から拡張子を解決します。 */
internal fun resolveDeliverFormatExtensionImpl(rawFormat: String): String =
    when (rawFormat.trim().lowercase(Locale.US)) {
        "mp4" -> "mp4"
        "quicktime", "mov" -> "mov"
        "mkv" -> "mkv"
        "wav" -> "wav"
        "aac", "m4a" -> "m4a"
        "png", "png sequence" -> "png"
        "tiff", "tif", "tiff sequence" -> "tif"
        "dpx", "dpx sequence" -> "dpx"
        "exr", "openexr" -> "exr"
        "fcpxml", "xml" -> "fcpxml"
        "edl" -> "edl"
        "aaf" -> "aaf"
        "srt" -> "srt"
        "vtt", "webvtt" -> "vtt"
        else -> "mp4"
    }

/** Formats [RenderJobState] into Scripting API job status strings / レンダージョブ状態文字列へ変換します。 */
internal fun formatBlackmagicJobStatusImpl(state: RenderJobState): String = when (state) {
    RenderJobState.COMPLETED -> "Complete"
    RenderJobState.RENDERING -> "Rendering"
    RenderJobState.READY -> "Ready"
    RenderJobState.FAILED -> "Failed"
    RenderJobState.CANCELLED -> "Cancelled"
}

/** Applies `Project.SetRenderSettings(dict)` entries onto [DeliverRenderSettings] / レンダー設定辞書を反映します。 */
internal fun applyRenderSettingsDict(
    base: DeliverRenderSettings,
    dict: Map<*, *>
): DeliverRenderSettings {
    var cur = base
    var explicitSelectAllFrames: Boolean? = null
    var sawMarkRange = false

    for ((rawK, rawV) in dict) {
        val k = rawK?.toString()?.trim().orEmpty()
        val vStr = rawV?.toString()?.trim().orEmpty()
        cur = when (k) {
            "TargetDir" -> cur.copy(targetDirectory = vStr)
            "CustomName" -> cur.copy(
                customFileName = vStr,
                useTimelineNameToken = vStr.isBlank()
            )
            "UniqueFilenameStyle" -> cur.copy(
                useUniqueFilenames = vStr == "1" ||
                    vStr.equals("Prefix", ignoreCase = true) ||
                    vStr.equals("Suffix", ignoreCase = true) ||
                    (rawV !is String && isTruthy(rawV))
            )
            "SelectAllFrames" -> {
                val all = isTruthy(rawV)
                explicitSelectAllFrames = all
                cur.copy(renderEntireTimeline = all)
            }
            "MarkIn", "MarkOut" -> {
                sawMarkRange = true
                cur
            }
            "FormatWidth" -> cur.copy(width = (toLong(rawV).toInt().takeIf { it > 0 } ?: cur.width).coerceIn(64, 3840))
            "FormatHeight" -> cur.copy(height = (toLong(rawV).toInt().takeIf { it > 0 } ?: cur.height).coerceIn(64, 3840))
            "FrameRate" -> cur.copy(frameRate = (toDouble(rawV).takeIf { it > 0.0 } ?: cur.frameRate).coerceIn(12.0, 60.0))
            "VideoQuality" -> {
                val qNum = toLong(rawV)
                if (vStr.equals("Automatic", ignoreCase = true) || (qNum == 0L && vStr == "0")) {
                    cur.copy(automaticQuality = true)
                } else if (qNum > 0L) {
                    val kbps = (if (qNum > 200_000L) qNum / 1000L else qNum).toInt().coerceIn(500, 200_000)
                    cur.copy(automaticQuality = false, qualityBitrateKbps = kbps)
                } else {
                    cur
                }
            }
            "ExportVideo" -> cur.copy(exportVideo = isTruthy(rawV))
            "ExportAudio" -> cur.copy(exportAudio = isTruthy(rawV))
            "ExportSubtitle" -> cur.copy(exportSubtitle = isTruthy(rawV))
            "SubtitleFormat" -> cur.copy(
                subtitleMode = when {
                    vStr.equals("BurnIn", ignoreCase = true) || vStr.contains("Burn", ignoreCase = true) ->
                        "Burn into video"
                    vStr.equals("VTT", ignoreCase = true) || vStr.equals("WebVTT", ignoreCase = true) || vStr.contains("VTT", ignoreCase = true) ->
                        "As separate VTT file"
                    vStr.equals("SRT", ignoreCase = true) || vStr.equals("SeparateFile", ignoreCase = true) ||
                        vStr.contains("Separate", ignoreCase = true) || vStr.contains("SRT", ignoreCase = true) ->
                        "As separate SRT file"
                    vStr.equals("EmbeddedCaptions", ignoreCase = true) || vStr.contains("Embed", ignoreCase = true) ->
                        "Embedded captions"
                    else -> "Embedded captions"
                }
            )
            "AudioCodec" -> {
                val mappedAudio = when (vStr.lowercase(Locale.US)) {
                    "linearpcm", "linear pcm", "pcm" -> "Linear PCM"
                    "aac" -> "AAC"
                    else -> vStr.ifBlank { cur.audioCodec }
                }
                cur.copy(audioCodec = mappedAudio)
            }
            "AudioBitDepth" -> {
                val bd = toLong(rawV).toInt()
                cur.copy(audioBitDepth = if (bd in setOf(16, 24, 32)) bd else cur.audioBitDepth)
            }
            "AudioSampleRate" -> {
                val sr = toLong(rawV).toInt()
                cur.copy(audioSampleRate = if (sr >= 8_000) sr else cur.audioSampleRate)
            }
            "VideoCodec" -> {
                val mappedV = when (vStr.lowercase(Locale.US)) {
                    "h264", "h.264" -> "H.264"
                    "h265", "h.265", "hevc" -> "H.265"
                    "prores422hq", "prores" -> "Apple ProRes 422 HQ"
                    "dnxhrhqx", "dnxhr" -> "DNxHR HQX"
                    else -> vStr.ifBlank { cur.videoCodec }
                }
                cur.copy(videoCodec = mappedV)
            }
            "Format" -> cur.copy(format = canonicalRenderFormatKey(vStr))
            "NormalizeAudio" -> cur.copy(normalizeAudioOnExport = isTruthy(rawV))
            "TargetLoudness" -> cur.copy(normalizeTargetLufs = toDouble(rawV).takeIf { it != 0.0 || vStr == "0" || vStr == "0.0" } ?: cur.normalizeTargetLufs)
            "ExportChapterMarkers", "ChaptersFromMarkers" -> cur.copy(chaptersFromMarkers = isTruthy(rawV))
            "ChapterMarkerColor" -> cur.copy(chapterMarkerColor = vStr.ifBlank { cur.chapterMarkerColor })
            "SingleClip" -> cur.copy(renderSingleClip = isTruthy(rawV))
            "RenderMode" -> {
                val isSingle = !(vStr.contains("Individual", ignoreCase = true) || vStr == "0")
                cur.copy(renderSingleClip = isSingle)
            }
            else -> cur
        }
    }
    if (sawMarkRange && explicitSelectAllFrames == null) {
        cur = cur.copy(renderEntireTimeline = false)
    }
    return cur
}

/** Builds the scripting catalog of video, transition, generator, and audio effects / 組込エフェクト一覧を構築します。 */
internal fun buildResolveEffectsCatalog(filterType: String): List<Map<String, String>> {
    val all = buildList {
        // Video Transitions
        listOf("Cross Dissolve", "Additive Dissolve", "Dip To Color Dissolve", "Smooth Cut", "Barn Door")
            .forEach { add(linkedMapOf("name" to it, "category" to "Video Transition")) }
        // Audio Transitions
        listOf("Cross Fade +3 dB", "Cross Fade 0 dB", "Cross Fade -3 dB")
            .forEach { add(linkedMapOf("name" to it, "category" to "Audio Transition")) }
        // Titles & Generators
        listOf("Text+", "Subtitle", "Lower Third")
            .forEach { add(linkedMapOf("name" to it, "category" to "Title")) }
        listOf("Solid Color", "Adjustment Clip", "SMPTE Color Bar", "Four Color Gradient")
            .forEach { add(linkedMapOf("name" to it, "category" to "Generator")) }
        // Studio FX
        listOf("Color Space Transform", "Glow", "Gaussian Blur", "Lens Reflections", "Vignette", "Film Grain")
            .forEach { add(linkedMapOf("name" to it, "category" to "Studio FX")) }
        // Audio FX
        FairlightDspEngine.FAIRLIGHT_FX_CATALOG
            .forEach { add(linkedMapOf("name" to it, "category" to "Audio FX")) }
    }
    val ft = filterType.trim().lowercase(Locale.US)
    return when {
        ft == "all" || ft.isBlank() -> all
        ft.contains("audio") || ft.contains("fairlight") ->
            all.filter { it["category"]?.contains("Audio", true) == true }
        ft.contains("studio fx") || ft.contains("resolve fx") ->
            all.filter { it["category"] == "Studio FX" }
        ft.contains("video") || ft.contains("ofx") || ft == "fx" ->
            all.filter { it["category"] == "Studio FX" || it["category"] == "Video Transition" }
        ft.contains("trans") -> all.filter { it["category"]?.contains("Transition", true) == true }
        ft.contains("title") -> all.filter { it["category"] == "Title" }
        ft.contains("gen") -> all.filter { it["category"] == "Generator" }
        else -> all
    }
}
