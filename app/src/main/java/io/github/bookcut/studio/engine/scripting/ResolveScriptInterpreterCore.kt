/**
 * BookCut Studio — Dual-Syntax Python 3 & Lua Script Interpreter Core (`ScriptRuntime`)
 *
 * Implements the sandboxed in-process interpreter and AST/expression evaluator backing Console Scripting:
 * - Preprocesses comments (`#`, `--`, `--[[...]]`), `import ... as ...` module bindings, and multi-line brackets
 * - Executes Python indentation blocks (`for ... in ...:`, `if`/`elif`/`else:`) and Lua `do ... end` /
 *   `then ... elseif ... else ... end` control-flow structures with a deterministic loop-safety guard
 * - Evaluates expressions via recursive-descent [ScriptRuntime.ExprParser] (boolean `and`/`or`/`not`,
 *   relational `==`/`!=`/`~=`/`in`/`not in`, Lua `..` concat, arithmetic `+`/`-`/`*`/`/`/`//`/`%`/`**`,
 *   Lua `#` length, indexing `[]` with Python 0-based negative & Lua 1-based semantics, `.` and `:` calls)
 * - Hosts the 17 lightweight `internal inner class` DOM handle types whose `call(...)` methods delegate
 *   cleanly to extension modules (`Project`/`Fusion`, `MediaPool`/`Timeline`, `TimelineItem`/`Color`/`Gallery`)
 *
 * 日本語概要:
 * BookCut Studio コンソール用のプロセス内サンドボックス Python 3 / Lua インタープリタ中核（[ScriptRuntime]）です。
 * - コメント除去、`import ... as ...` エイリアス束縛、複数行括弧の結合などの前処理を実行
 * - Python のインデントブロック（`for` / `if` / `elif` / `else`）および Lua の `do ... end` / `then ... end`
 *   制御構造を無限ループ防止カウンタ付きで安全に実行
 * - 再帰下降パーサ `ExprParser` により算術・論理・比較演算、Python 0 始まり（負数添字対応）／Lua 1 始まり添字、
 *   キーワード引数、コレクション組込メソッド、および 17 種の DOM オブジェクト呼び出しを評価
 */
package io.github.bookcut.studio.engine.scripting

import android.content.Context
import io.github.bookcut.studio.core.model.GalleryStill
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.state.ResolveController
import java.util.Locale
import kotlin.math.abs

internal class ScriptRuntime(
    val isLua: Boolean,
    val controller: ResolveController,
    val context: Context?
) {
    val outputLines = ArrayList<String>()
    val variables = LinkedHashMap<String, Any?>()
    internal var loopSafetyCounter = 0

    val resolveObj = ScriptResolve()
    val bmdModule = ScriptBmdModule()

    init {
        variables["bookcut"] = bmdModule
        variables["BookCutScript"] = bmdModule
        variables["studio"] = resolveObj
        variables["bmd"] = bmdModule
        variables["dvr_script"] = bmdModule
        variables["DaVinciResolveScript"] = bmdModule
        variables["resolve"] = resolveObj
        variables["app"] = ScriptAppWrapper()
        variables["projectManager"] = ScriptProjectManager()
        variables["project"] = ScriptProject(controller.uiState.value.activeProject.id)
        variables["mediaPool"] = ScriptMediaPool()
        controller.uiState.value.activeProject.activeTimeline?.let { tl ->
            variables["timeline"] = ScriptTimeline(tl.id)
        }
        if (isLua) {
            variables["string"] = ScriptLuaStringLib()
            variables["table"] = ScriptLuaTableLib()
        }
    }

    /**
     * Preprocesses, groups multi-line statements, executes top-level Python/Lua blocks, and formats stdout/REPL output.
     *
     * 日本語: コード前処理・複数行結合・ブロック実行を行い、`print` 出力または最終式評価結果を返します。
     */
    fun run(rawCode: String): String {
        val cleanedLines = preprocessLines(rawCode)
        val statements = groupMultiLineStatements(cleanedLines)
        val exprOutputs = ArrayList<String>()
        executeBlock(statements, 0, statements.size) { v ->
            if (v != null && v !is Unit) {
                exprOutputs.add(formatValue(v))
            }
        }

        return when {
            outputLines.isNotEmpty() -> outputLines.joinToString("\n")
            exprOutputs.isNotEmpty() -> exprOutputs.joinToString("\n")
            else -> "OK"
        }
    }

    private fun preprocessLines(rawCode: String): List<Pair<Int, String>> {
        val normalized = rawCode.replace("\r\n", "\n").replace('\r', '\n')
        val withoutBlockComments = if (isLua) {
            normalized.replace(Regex("--\\[\\[[\\s\\S]*?]]"), "")
        } else {
            normalized
        }
        val out = ArrayList<Pair<Int, String>>()
        for (rawLine in withoutBlockComments.split('\n')) {
            val strippedComment = stripLineComment(rawLine, isLua)
            val indent: Int = strippedComment.takeWhile { it == ' ' || it == '\t' }
                .fold(0) { acc, ch -> acc + if (ch == '\t') 4 else 1 }
            val trimmed = strippedComment.trim()
            if (trimmed.isEmpty()) continue
            if (!isLua && (trimmed.startsWith("import ") || trimmed.startsWith("from "))) {
                // Support `import DaVinciResolveScript as xyz` alias binding!
                val asMatch = Regex("^import\\s+\\S+\\s+as\\s+([A-Za-z_][A-Za-z0-9_]*)$").find(trimmed)
                if (asMatch != null) {
                    variables[asMatch.groupValues[1]] = bmdModule
                }
                continue
            }
            out.add(indent to trimmed)
        }
        return out
    }

    private fun groupMultiLineStatements(lines: List<Pair<Int, String>>): List<Pair<Int, String>> {
        val merged = ArrayList<Pair<Int, String>>(lines.size)
        var i = 0
        while (i < lines.size) {
            val (baseIndent, firstText) = lines[i]
            val sb = StringBuilder(firstText)
            var depth = bracketBalance(firstText)
            while (depth > 0 && i + 1 < lines.size) {
                i++
                sb.append(' ').append(lines[i].second)
                depth = bracketBalance(sb.toString())
            }
            val combined = sb.toString()
            for (sub in splitTopLevelSemicolons(combined)) {
                val t = sub.trim()
                if (t.isEmpty()) continue
                if (isLua) {
                    for (luaClause in expandInlineLuaClauses(t)) {
                        if (luaClause.isNotEmpty()) merged.add(baseIndent to luaClause)
                    }
                } else {
                    merged.add(baseIndent to t)
                }
            }
            i++
        }
        return merged
    }

    /**
     * Splits compact single-line or hybrid Lua clauses (`if ... then a = 1 elseif ... then a = 2 end`,
     * `for _, x in ipairs(t) do x:SetProperty(...) end`) into normalized block header/body/`end` lines
     * while respecting string literals and nested `()` / `[]` / `{}` delimiters.
     *
     * 日本語: 引用符や括弧（`()` / `[]` / `{}`）の外側に現れる Lua ブロック制御語（`then`, `do`, `elseif`, `else`, `end`）を走査し、
     * 1行記述や混在記述の Lua 制御構文を正規化された複数ステートメントへ展開します。
     */
    private fun expandInlineLuaClauses(rawStmt: String): List<String> {
        fun Char.isIdentPart(): Boolean = isLetterOrDigit() || this == '_'
        val result = ArrayList<String>(4)
        val buf = StringBuilder()
        var i = 0
        val n = rawStmt.length
        var quote: Char? = null
        var bracketDepth = 0
        var prevNonSpace = '\u0000'

        while (i < n) {
            val ch = rawStmt[i]
            if (quote != null) {
                buf.append(ch)
                if (ch == '\\' && i + 1 < n) {
                    i++
                    buf.append(rawStmt[i])
                } else if (ch == quote) {
                    quote = null
                }
                i++
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
                buf.append(ch)
                prevNonSpace = ch
                i++
                continue
            }
            when (ch) {
                '(', '[', '{' -> {
                    bracketDepth++
                    buf.append(ch)
                    prevNonSpace = ch
                    i++
                    continue
                }
                ')', ']', '}' -> {
                    bracketDepth = (bracketDepth - 1).coerceAtLeast(0)
                    buf.append(ch)
                    prevNonSpace = ch
                    i++
                    continue
                }
            }
            if (bracketDepth == 0 && ch.isLetter() && prevNonSpace != '.' && prevNonSpace != ':') {
                val prevOk = i == 0 || !rawStmt[i - 1].isIdentPart()
                if (prevOk) {
                    val wordEnd = run {
                        var k = i
                        while (k < n && rawStmt[k].isIdentPart()) k++
                        k
                    }
                    val word = rawStmt.substring(i, wordEnd)
                    when (word) {
                        "then", "do" -> {
                            buf.append(word)
                            val header = buf.toString().trim()
                            if (header.isNotEmpty()) result.add(header)
                            buf.clear()
                            prevNonSpace = word.last()
                            i = wordEnd
                            continue
                        }
                        "elseif" -> {
                            val preceding = buf.toString().trim()
                            if (preceding.isNotEmpty()) result.add(preceding)
                            buf.clear()
                            buf.append(word)
                            prevNonSpace = word.last()
                            i = wordEnd
                            continue
                        }
                        "else", "end" -> {
                            val preceding = buf.toString().trim()
                            if (preceding.isNotEmpty()) result.add(preceding)
                            buf.clear()
                            result.add(word)
                            prevNonSpace = word.last()
                            i = wordEnd
                            continue
                        }
                    }
                }
            }
            buf.append(ch)
            if (!ch.isWhitespace()) prevNonSpace = ch
            i++
        }
        val tail = buf.toString().trim()
        if (tail.isNotEmpty()) result.add(tail)
        return result
    }

    private fun executeBlock(
        stmts: List<Pair<Int, String>>,
        startIdx: Int,
        endIdx: Int,
        onLastExpr: (Any?) -> Unit = {}
    ) {
        var idx = startIdx
        while (idx < endIdx) {
            if (++loopSafetyCounter > 8_000) {
                throw IllegalStateException("Script exceeded maximum loop iteration limit")
            }
            val (indent, line) = stmts[idx]

            // 1. Python `for ... in ...:`
            if (!isLua && line.startsWith("for ") && line.endsWith(":")) {
                val bodyEnd = findPythonIndentedBlockEnd(stmts, idx + 1, endIdx, indent)
                val header = line.removePrefix("for ").removeSuffix(":").trim()
                val inPos = findKeywordOutsideQuotes(header, " in ")
                if (inPos > 0) {
                    val targetVars = header.substring(0, inPos).split(',').map { it.trim() }
                    val iterVal = evalExpr(header.substring(inPos + 4).trim())
                    for (elem in toIterableItems(iterVal)) {
                        bindLoopVars(targetVars, elem)
                        executeBlock(stmts, idx + 1, bodyEnd)
                    }
                }
                idx = bodyEnd
                continue
            }

            // 2. Python `if ...:` / `elif ...:` / `else:`
            if (!isLua && line.startsWith("if ") && line.endsWith(":")) {
                idx = executePythonIfChain(stmts, idx, endIdx, indent)
                continue
            }

            // 3. Lua `for ... do ... end`
            if (isLua && line.startsWith("for ") && (line.endsWith(" do") || line.contains(" do "))) {
                val endLineIdx = findLuaMatchingEnd(stmts, idx, endIdx)
                executeLuaForLoop(stmts, idx, endLineIdx)
                idx = endLineIdx + 1
                continue
            }

            // 4. Lua `if ... then ... end`
            if (isLua && line.startsWith("if ") && (line.endsWith(" then") || line.contains(" then "))) {
                val endLineIdx = findLuaMatchingEnd(stmts, idx, endIdx)
                executeLuaIfChain(stmts, idx, endLineIdx)
                idx = endLineIdx + 1
                continue
            }

            if (isLua && (line == "end" || line == "else" || line.startsWith("elseif "))) {
                idx++
                continue
            }

            // 5. Assignment vs Expression Statement
            val cleanStmt = if (isLua && line.startsWith("local ")) line.removePrefix("local ").trim() else line
            if (cleanStmt == "return" || cleanStmt.startsWith("return ")) {
                val retExpr = cleanStmt.removePrefix("return").trim()
                if (retExpr.isNotEmpty()) {
                    onLastExpr(evalExpr(retExpr))
                }
                return
            }

            val assignEqIdx = findTopLevelAssignmentEquals(cleanStmt)
            if (assignEqIdx > 0) {
                val lhs = cleanStmt.substring(0, assignEqIdx).trim()
                val rhs = cleanStmt.substring(assignEqIdx + 1).trim()
                val value = evalExpr(rhs)
                assignLhs(lhs, value)
                onLastExpr(null)
            } else {
                val v = evalExpr(cleanStmt)
                onLastExpr(v)
            }
            idx++
        }
    }

    private fun findPythonIndentedBlockEnd(
        stmts: List<Pair<Int, String>>,
        fromIdx: Int,
        limitIdx: Int,
        parentIndent: Int
    ): Int {
        var k = fromIdx
        while (k < limitIdx && stmts[k].first > parentIndent) {
            k++
        }
        return k
    }

    private fun executePythonIfChain(
        stmts: List<Pair<Int, String>>,
        ifStartIdx: Int,
        limitIdx: Int,
        baseIndent: Int
    ): Int {
        var cur = ifStartIdx
        var branchTaken = false

        while (cur < limitIdx) {
            val (ind, text) = stmts[cur]
            if (ind != baseIndent) break
            val isFirst = cur == ifStartIdx
            val isElif = !isFirst && text.startsWith("elif ") && text.endsWith(":")
            val isElse = !isFirst && text == "else:"
            if (!isFirst && !isElif && !isElse) break

            val bodyEnd = findPythonIndentedBlockEnd(stmts, cur + 1, limitIdx, baseIndent)
            if (!branchTaken) {
                val condTrue = if (isElse) {
                    true
                } else {
                    val condStr = if (isFirst) {
                        text.removePrefix("if ").removeSuffix(":").trim()
                    } else {
                        text.removePrefix("elif ").removeSuffix(":").trim()
                    }
                    isTruthy(evalExpr(condStr))
                }
                if (condTrue) {
                    branchTaken = true
                    executeBlock(stmts, cur + 1, bodyEnd)
                }
            }
            cur = bodyEnd
        }
        return cur
    }

    private fun findLuaMatchingEnd(
        stmts: List<Pair<Int, String>>,
        openIdx: Int,
        limitIdx: Int
    ): Int {
        var depth = 1
        var k = openIdx + 1
        while (k < limitIdx) {
            val t = stmts[k].second
            if ((t.startsWith("for ") && t.endsWith(" do")) ||
                (t.startsWith("if ") && t.endsWith(" then")) ||
                (t.startsWith("while ") && t.endsWith(" do")) ||
                t.startsWith("function ")
            ) {
                depth++
            } else if (t == "end" || t.endsWith(" end")) {
                depth--
                if (depth == 0) return k
            }
            k++
        }
        return (limitIdx - 1).coerceAtLeast(openIdx)
    }

    private fun executeLuaForLoop(
        stmts: List<Pair<Int, String>>,
        openIdx: Int,
        endIdx: Int
    ) {
        val line = stmts[openIdx].second
        val header = line.removePrefix("for ").removeSuffix(" do").trim()
        val inPos = findKeywordOutsideQuotes(header, " in ")
        if (inPos > 0) {
            val vars = header.substring(0, inPos).split(',').map { it.trim() }
            val iterVal = evalExpr(header.substring(inPos + 4).trim())
            val items = toIterableItems(iterVal)
            items.forEachIndexed { zeroIdx, elem ->
                if (vars.size >= 2 && elem !is Pair<*, *> && elem !is Map.Entry<*, *>) {
                    variables[vars[0]] = (zeroIdx + 1).toLong()
                    variables[vars[1]] = elem
                } else {
                    bindLoopVars(vars, elem)
                }
                executeBlock(stmts, openIdx + 1, endIdx)
            }
            return
        }

        val eqPos = findTopLevelAssignmentEquals(header)
        if (eqPos > 0) {
            val varName = header.substring(0, eqPos).trim()
            val parts = splitTopLevelArgs(header.substring(eqPos + 1))
            val startNum = toLong(evalExpr(parts.getOrElse(0) { "1" }))
            val endNum = toLong(evalExpr(parts.getOrElse(1) { "0" }))
            val stepNum = if (parts.size >= 3) toLong(evalExpr(parts[2])).let { if (it == 0L) 1L else it } else 1L
            var cur = startNum
            while (if (stepNum > 0) cur <= endNum else cur >= endNum) {
                variables[varName] = cur
                executeBlock(stmts, openIdx + 1, endIdx)
                cur += stepNum
            }
        }
    }

    private fun executeLuaIfChain(
        stmts: List<Pair<Int, String>>,
        openIdx: Int,
        endIdx: Int
    ) {
        data class LuaBranch(val condExpr: String?, val bodyStart: Int, val bodyEnd: Int)
        val branches = ArrayList<LuaBranch>()
        var curCond: String? = stmts[openIdx].second.removePrefix("if ").removeSuffix(" then").trim()
        var curBodyStart = openIdx + 1
        var depth = 0

        for (k in (openIdx + 1) until endIdx) {
            val t = stmts[k].second
            if ((t.startsWith("for ") && t.endsWith(" do")) || (t.startsWith("if ") && t.endsWith(" then"))) {
                depth++
            } else if (t == "end") {
                depth = (depth - 1).coerceAtLeast(0)
            } else if (depth == 0 && t.startsWith("elseif ") && t.endsWith(" then")) {
                branches.add(LuaBranch(curCond, curBodyStart, k))
                curCond = t.removePrefix("elseif ").removeSuffix(" then").trim()
                curBodyStart = k + 1
            } else if (depth == 0 && t == "else") {
                branches.add(LuaBranch(curCond, curBodyStart, k))
                curCond = null
                curBodyStart = k + 1
            }
        }
        branches.add(LuaBranch(curCond, curBodyStart, endIdx))

        for (b in branches) {
            val ok = b.condExpr == null || isTruthy(evalExpr(b.condExpr))
            if (ok) {
                executeBlock(stmts, b.bodyStart, b.bodyEnd)
                break
            }
        }
    }

    private fun bindLoopVars(vars: List<String>, elem: Any?) {
        if (vars.isEmpty()) return
        if (vars.size == 1) {
            variables[vars[0]] = elem
            return
        }
        when (elem) {
            is Map.Entry<*, *> -> {
                variables[vars[0]] = elem.key
                variables[vars[1]] = elem.value
            }
            is Pair<*, *> -> {
                variables[vars[0]] = elem.first
                variables[vars[1]] = elem.second
            }
            is List<*> -> {
                vars.forEachIndexed { idx, v -> variables[v] = elem.getOrNull(idx) }
            }
            else -> {
                variables[vars[0]] = elem
            }
        }
    }

    private fun assignLhs(lhs: String, value: Any?) {
        if (lhs.contains(',') && !lhs.contains('[')) {
            val names = lhs.split(',').map { it.trim() }
            val listVal = (value as? List<*>) ?: listOf(value)
            names.forEachIndexed { index, name ->
                if (name.isNotEmpty()) variables[name] = listVal.getOrNull(index)
            }
            return
        }
        if (lhs.endsWith("]") && lhs.contains("[")) {
            val openIdx = lhs.lastIndexOf('[')
            val targetObj = evalExpr(lhs.substring(0, openIdx).trim())
            val keyVal = evalExpr(lhs.substring(openIdx + 1, lhs.length - 1).trim())
            if (targetObj is MutableMap<*, *>) {
                @Suppress("UNCHECKED_CAST")
                (targetObj as MutableMap<Any?, Any?>)[keyVal] = value
                return
            }
            if (targetObj is MutableList<*>) {
                @Suppress("UNCHECKED_CAST")
                val mList = targetObj as MutableList<Any?>
                val rawIdx = toLong(keyVal).toInt()
                val adjIdx = if (isLua) rawIdx - 1 else rawIdx
                if (adjIdx in mList.indices) mList[adjIdx] = value
                else if (adjIdx == mList.size) mList.add(value)
                return
            }
        }
        variables[lhs] = value
    }

    // =====================================================================
    // EXPRESSION TOKENIZER & RECURSIVE-DESCENT EVALUATOR
    // =====================================================================

    fun evalExpr(exprStr: String): Any? {
        val trimmed = exprStr.trim()
        if (trimmed.isEmpty()) return null
        val tokens = tokenizeExpr(trimmed, isLua)
        if (tokens.isEmpty()) return null
        val parser = ExprParser(tokens)
        return parser.parseOr()
    }

    /**
     * Recursive-descent Pratt/precedence parser for Python 3 & Lua 5 expressions.
     *
     * 日本語: 演算子優先順位に従い Python 3 および Lua 5 の式トークン列を評価する再帰下降パーサです。
     */
    private inner class ExprParser(private val tokens: List<Tok>) {
        private var pos = 0

        private fun peek(): Tok? = tokens.getOrNull(pos)
        private fun consume(): Tok = tokens[pos++]

        fun parseOr(): Any? {
            var left = parseAnd()
            while (peek()?.isKeyword("or") == true) {
                consume()
                val right = parseAnd()
                left = if (isTruthy(left)) left else right
            }
            return left
        }

        private fun parseAnd(): Any? {
            var left = parseNot()
            while (peek()?.isKeyword("and") == true) {
                consume()
                val right = parseNot()
                left = if (!isTruthy(left)) left else right
            }
            return left
        }

        private fun parseNot(): Any? {
            if (peek()?.isKeyword("not") == true) {
                consume()
                return !isTruthy(parseNot())
            }
            return parseComparison()
        }

        private fun evalMembership(needle: Any?, container: Any?): Boolean = when (container) {
            is Map<*, *> -> container.containsKey(needle) || (needle != null && container.keys.any { it?.toString() == needle.toString() })
            is Collection<*> -> container.contains(needle) || (needle != null && container.any { it?.toString() == needle.toString() })
            is Array<*> -> container.contains(needle)
            is CharSequence -> needle != null && container.contains(needle.toString())
            else -> false
        }

        private fun parseComparison(): Any? {
            var left = parseConcatAndAdditive()
            while (true) {
                val cur = peek()
                if (cur?.isKeyword("in") == true) {
                    consume()
                    val right = parseConcatAndAdditive()
                    left = evalMembership(left, right)
                    continue
                }
                if (cur?.isKeyword("not") == true && tokens.getOrNull(pos + 1)?.isKeyword("in") == true) {
                    consume()
                    consume()
                    val right = parseConcatAndAdditive()
                    left = !evalMembership(left, right)
                    continue
                }
                val op = cur?.takeIf {
                    it.kind == TokKind.OP && it.text in setOf("==", "!=", "~=", "<=", ">=", "<", ">")
                }?.text ?: break
                consume()
                val right = parseConcatAndAdditive()
                left = compareValues(left, right, op)
            }
            return left
        }

        private fun parseConcatAndAdditive(): Any? {
            var left = parseMultiplicative()
            while (true) {
                val op = peek()?.takeIf {
                    it.kind == TokKind.OP && (it.text == "+" || it.text == "-" || it.text == "..")
                }?.text ?: break
                consume()
                val right = parseMultiplicative()
                left = when (op) {
                    ".." -> "${formatScalarForConcat(left)}${formatScalarForConcat(right)}"
                    "+" -> {
                        if (left is String || right is String) {
                            "${formatScalarForConcat(left)}${formatScalarForConcat(right)}"
                        } else if (left is List<*> && right is List<*>) {
                            ArrayList<Any?>().apply { addAll(left); addAll(right) }
                        } else if (left is Double || right is Double || left is Float || right is Float) {
                            toDouble(left) + toDouble(right)
                        } else {
                            toLong(left) + toLong(right)
                        }
                    }
                    "-" -> {
                        if (left is Double || right is Double || left is Float || right is Float) {
                            toDouble(left) - toDouble(right)
                        } else {
                            toLong(left) - toLong(right)
                        }
                    }
                    else -> left
                }
            }
            return left
        }

        private fun parseMultiplicative(): Any? {
            var left = parseUnary()
            while (true) {
                val op = peek()?.takeIf {
                    it.kind == TokKind.OP && (it.text == "*" || it.text == "/" || it.text == "//" || it.text == "%")
                }?.text ?: break
                consume()
                val right = parseUnary()
                left = when (op) {
                    "*" -> {
                        if (left is Double || right is Double || left is Float || right is Float) {
                            toDouble(left) * toDouble(right)
                        } else {
                            toLong(left) * toLong(right)
                        }
                    }
                    "/" -> {
                        val denom = toDouble(right).let { if (abs(it) < 1e-12) 1.0 else it }
                        toDouble(left) / denom
                    }
                    "//" -> {
                        val denom = toLong(right).let { if (it == 0L) 1L else it }
                        toLong(left) / denom
                    }
                    "%" -> {
                        val denom = toLong(right).let { if (it == 0L) 1L else it }
                        toLong(left) % denom
                    }
                    else -> left
                }
            }
            return left
        }

        private fun parseUnary(): Any? {
            val t = peek()
            if (t != null && t.kind == TokKind.OP) {
                when (t.text) {
                    "-" -> {
                        consume()
                        val v = parseUnary()
                        return if (v is Double || v is Float) -toDouble(v) else -toLong(v)
                    }
                    "+" -> {
                        consume()
                        return parseUnary()
                    }
                    "#" -> {
                        consume()
                        val v = parseUnary()
                        return when (v) {
                            is Collection<*> -> v.size.toLong()
                            is Map<*, *> -> v.size.toLong()
                            is CharSequence -> v.length.toLong()
                            else -> 0L
                        }
                    }
                }
            }
            return parsePostfix()
        }

        private fun parsePostfix(): Any? {
            var cur = parsePrimary()
            while (true) {
                val next = peek() ?: break
                when {
                    next.kind == TokKind.PUNCT && (
                        next.text == "." ||
                            (isLua && next.text == ":" && tokens.getOrNull(pos + 1)?.kind == TokKind.IDENT && tokens.getOrNull(pos + 2)?.text == "(")
                        ) -> {
                        consume()
                        val memberTok = peek() ?: break
                        consume()
                        val memberName = memberTok.text
                        if (peek()?.let { it.kind == TokKind.PUNCT && it.text == "(" } == true) {
                            val (posArgs, kwArgs) = parseCallArgList()
                            cur = invokeMemberCall(cur, memberName, posArgs, kwArgs)
                        } else {
                            cur = readMemberProperty(cur, memberName)
                        }
                    }
                    next.kind == TokKind.PUNCT && next.text == "[" -> {
                        consume()
                        val idxVal = parseOr()
                        if (peek()?.text == "]") consume()
                        cur = indexInto(cur, idxVal)
                    }
                    next.kind == TokKind.PUNCT && next.text == "(" -> {
                        val (posArgs, kwArgs) = parseCallArgList()
                        cur = invokeCallable(cur, posArgs, kwArgs)
                    }
                    else -> break
                }
            }
            return cur
        }

        private fun parsePrimary(): Any? {
            val t = peek() ?: return null
            return when (t.kind) {
                TokKind.STRING -> {
                    consume()
                    t.text
                }
                TokKind.NUMBER -> {
                    consume()
                    if (t.text.contains('.') || t.text.contains('e', true)) {
                        t.text.toDoubleOrNull() ?: 0.0
                    } else {
                        t.text.toLongOrNull() ?: 0L
                    }
                }
                TokKind.IDENT -> {
                    consume()
                    when (t.text) {
                        "True", "true" -> true
                        "False", "false" -> false
                        "None", "nil", "null" -> null
                        else -> {
                            if (variables.containsKey(t.text)) {
                                variables[t.text]
                            } else {
                                BuiltinFunctionRef(t.text)
                            }
                        }
                    }
                }
                TokKind.PUNCT -> {
                    when (t.text) {
                        "(" -> {
                            consume()
                            val inner = parseOr()
                            if (peek()?.text == ")") consume()
                            inner
                        }
                        "[" -> parseListLiteral()
                        "{" -> parseBraceLiteral()
                        else -> {
                            consume()
                            null
                        }
                    }
                }
                TokKind.OP -> {
                    consume()
                    null
                }
            }
        }

        private fun parseListLiteral(): MutableList<Any?> {
            consume() // '['
            val out = ArrayList<Any?>()
            while (peek() != null && peek()?.text != "]") {
                out.add(parseOr())
                if (peek()?.text == ",") consume() else break
            }
            if (peek()?.text == "]") consume()
            return out
        }

        private fun parseBraceLiteral(): Any {
            consume() // '{'
            if (peek()?.text == "}") {
                consume()
                return LinkedHashMap<Any, Any?>()
            }
            val entries = ArrayList<Pair<Any?, Any?>>()
            var hasAnyKeyValue = false

            while (peek() != null && peek()?.text != "}") {
                // Check Lua `[expr] = val` or `ident = val` or Python `expr : val`
                val firstTok = peek()
                if (isLua && firstTok?.text == "[") {
                    consume()
                    val k = parseOr()
                    if (peek()?.text == "]") consume()
                    if (peek()?.text == "=") {
                        consume()
                        hasAnyKeyValue = true
                        entries.add(k to parseOr())
                    } else {
                        entries.add(null to k)
                    }
                } else if (firstTok?.kind == TokKind.IDENT && tokens.getOrNull(pos + 1)?.text == "=") {
                    val keyName = consume().text
                    consume() // '='
                    hasAnyKeyValue = true
                    entries.add(keyName to parseOr())
                } else {
                    val firstVal = parseOr()
                    if (peek()?.text == ":" || peek()?.text == "=") {
                        consume()
                        hasAnyKeyValue = true
                        entries.add(firstVal to parseOr())
                    } else {
                        entries.add(null to firstVal)
                    }
                }
                if (peek()?.text == "," || peek()?.text == ";") consume() else break
            }
            if (peek()?.text == "}") consume()

            if (!hasAnyKeyValue) {
                return ArrayList<Any?>(entries.map { it.second })
            }
            val map = LinkedHashMap<Any, Any?>(entries.size)
            var autoIndex = 1L
            for ((k, v) in entries) {
                if (k != null) {
                    map[k] = v
                } else {
                    map[autoIndex++] = v
                }
            }
            return map
        }

        private fun parseCallArgList(): Pair<List<Any?>, Map<String, Any?>> {
            consume() // '('
            val posArgs = ArrayList<Any?>()
            val kwArgs = LinkedHashMap<String, Any?>()
            while (peek() != null && peek()?.text != ")") {
                val t0 = peek()
                if (t0?.kind == TokKind.IDENT && tokens.getOrNull(pos + 1)?.text == "=") {
                    val k = consume().text
                    consume() // '='
                    kwArgs[k] = parseOr()
                } else {
                    posArgs.add(parseOr())
                }
                if (peek()?.text == ",") consume() else break
            }
            if (peek()?.text == ")") consume()
            return posArgs to kwArgs
        }
    }

    private fun invokeCallable(
        fnTarget: Any?,
        posArgs: List<Any?>,
        kwArgs: Map<String, Any?>
    ): Any? {
        val name = (fnTarget as? BuiltinFunctionRef)?.name ?: return null
        return when (name) {
            "print" -> {
                val sep = (kwArgs["sep"] as? String) ?: if (isLua) "\t" else " "
                outputLines.add(posArgs.joinToString(sep) { formatValue(it, quoteTopString = false) })
                Unit
            }
            "Resolve", "GetResolve" -> resolveObj
            "len" -> {
                val v = posArgs.firstOrNull()
                when (v) {
                    is Collection<*> -> v.size.toLong()
                    is Map<*, *> -> v.size.toLong()
                    is CharSequence -> v.length.toLong()
                    else -> 0L
                }
            }
            "str", "tostring" -> formatValue(posArgs.firstOrNull(), quoteTopString = false)
            "int" -> toLong(posArgs.firstOrNull())
            "float", "tonumber" -> toDouble(posArgs.firstOrNull())
            "bool" -> isTruthy(posArgs.firstOrNull())
            "type" -> when (posArgs.firstOrNull()) {
                null -> if (isLua) "nil" else "NoneType"
                is Boolean -> if (isLua) "boolean" else "bool"
                is Number -> if (isLua) "number" else "int"
                is String -> if (isLua) "string" else "str"
                is List<*>, is Map<*, *> -> if (isLua) "table" else "dict"
                else -> "userdata"
            }
            "ipairs" -> toIterableItems(posArgs.firstOrNull())
            "pairs" -> {
                val v = posArgs.firstOrNull()
                if (v is Map<*, *>) v.entries.toList() else toIterableItems(v)
            }
            "enumerate" -> {
                val items = toIterableItems(posArgs.firstOrNull())
                val startIdx = toLong(posArgs.getOrNull(1) ?: 0L)
                items.mapIndexed { idx, el -> (startIdx + idx) to el }
            }
            "range" -> {
                val (start, stop, step) = when (posArgs.size) {
                    1 -> Triple(0L, toLong(posArgs[0]), 1L)
                    2 -> Triple(toLong(posArgs[0]), toLong(posArgs[1]), 1L)
                    else -> Triple(toLong(posArgs.getOrNull(0)), toLong(posArgs.getOrNull(1)), toLong(posArgs.getOrNull(2)).let { if (it == 0L) 1L else it })
                }
                val out = ArrayList<Long>()
                var c = start
                while ((if (step > 0) c < stop else c > stop) && out.size < 5000) {
                    out.add(c)
                    c += step
                }
                out
            }
            "dict" -> LinkedHashMap<Any, Any?>(kwArgs)
            "list" -> ArrayList<Any?>(toIterableItems(posArgs.firstOrNull()))
            else -> null
        }
    }

    private fun readMemberProperty(target: Any?, name: String): Any? {
        if (target == null) return null
        if (target is ScriptResolve) {
            return when (name) {
                "EXPORT_AAF" -> "AAF"
                "EXPORT_DRT" -> "DRT"
                "EXPORT_EDL" -> "EDL"
                "EXPORT_CSV" -> "EXPORT_CSV"
                "EXPORT_TEXT_CSV" -> "EXPORT_TEXT_CSV"
                "EXPORT_TEXT_TAB", "EXPORT_ALE" -> "ALE"
                "EXPORT_ALE_CDL" -> "ALE_CDL"
                "EXPORT_FCP_7_XML", "EXPORT_FCPXML_1_8", "EXPORT_FCPXML_1_9", "EXPORT_FCPXML_1_10", "EXPORT_FCPXML_1_11" -> "FCPXML"
                "EXPORT_SRT" -> "SRT"
                "EXPORT_VTT", "EXPORT_WEBVTT" -> "VTT"
                "EXPORT_OTIO" -> "OTIO"
                "EXPORT_NONE" -> "NONE"
                "EXPORT_TIMELINE_MARKERS" -> "TIMELINE_MARKERS"
                "EXPORT_CDL" -> "CDL"
                "EXPORT_SDL" -> "SDL"
                "EXPORT_MISSING_CLIPS" -> "MISSING_CLIPS"
                "EXPORT_AAF_NEW" -> "AAF_NEW"
                "EXPORT_AAF_EXISTING" -> "AAF_EXISTING"
                "KEYFRAME_MODE_ALL" -> 0L
                "KEYFRAME_MODE_COLOR" -> 1L
                "KEYFRAME_MODE_SIZING" -> 2L
                "EXPORT_LUT_17PTCUBE" -> 0L
                "EXPORT_LUT_33PTCUBE" -> 1L
                "EXPORT_LUT_65PTCUBE" -> 2L
                // 32 Layer Composite Mode ordinal constants matching `CompositeMode.entries` (`0L..31L`)
                // `CompositeMode.entries` の定義順（`0L..31L`）と 1 対 1 で対応する 32 種の合成モード定数
                "COMPOSITE_NORMAL" -> 0L
                "COMPOSITE_ADD" -> 1L
                "COMPOSITE_SUBTRACT" -> 2L
                "COMPOSITE_DIFF" -> 3L
                "COMPOSITE_MULTIPLY" -> 4L
                "COMPOSITE_SCREEN" -> 5L
                "COMPOSITE_OVERLAY" -> 6L
                "COMPOSITE_HARDLIGHT" -> 7L
                "COMPOSITE_SOFTLIGHT" -> 8L
                "COMPOSITE_DARKEN" -> 9L
                "COMPOSITE_LIGHTEN" -> 10L
                "COMPOSITE_COLOR_DODGE" -> 11L
                "COMPOSITE_COLOR_BURN" -> 12L
                "COMPOSITE_EXCLUSION" -> 13L
                "COMPOSITE_HUE" -> 14L
                "COMPOSITE_SATURATE" -> 15L
                "COMPOSITE_COLORIZE" -> 16L
                "COMPOSITE_LUMA_MASK" -> 17L
                "COMPOSITE_DIVIDE" -> 18L
                "COMPOSITE_LINEAR_DODGE" -> 19L
                "COMPOSITE_LINEAR_BURN" -> 20L
                "COMPOSITE_LINEAR_LIGHT" -> 21L
                "COMPOSITE_VIVID_LIGHT" -> 22L
                "COMPOSITE_PIN_LIGHT" -> 23L
                "COMPOSITE_HARD_MIX" -> 24L
                "COMPOSITE_LIGHTER_COLOR" -> 25L
                "COMPOSITE_DARKER_COLOR" -> 26L
                "COMPOSITE_FOREGROUND" -> 27L
                "COMPOSITE_ALPHA" -> 28L
                "COMPOSITE_INVERTED_ALPHA" -> 29L
                "COMPOSITE_LUM" -> 30L
                "COMPOSITE_INVERTED_LUM" -> 31L
                // 4 Dynamic Zoom Ease ordinal constants matching `DynamicZoomEase.entries` (`0L..3L`)
                // `DynamicZoomEase.entries` の定義順（`0L..3L`）と対応するダイナミックズーム補間定数
                "DYNAMIC_ZOOM_EASE_LINEAR" -> 0L
                "DYNAMIC_ZOOM_EASE_IN" -> 1L
                "DYNAMIC_ZOOM_EASE_OUT" -> 2L
                "DYNAMIC_ZOOM_EASE_IN_AND_OUT" -> 3L
                else -> null
            }
        }
        if (target is ScriptFusionTool) {
            return target.getProperty(name)
        }
        if (target is Map<*, *>) {
            return lookupMapEntry(target, name)
        }
        return null
    }

    /**
     * Dispatches `.method(...)` and Lua `:method(...)` invocations across all 17 Scripting DOM handles and built-in types.
     *
     * 日本語: 17 種類のスクリプト DOM オブジェクトおよび Map / List / String 組込メソッド呼び出しを振り分けます。
     */
    private fun invokeMemberCall(
        target: Any?,
        method: String,
        posArgs: List<Any?>,
        kwArgs: Map<String, Any?>
    ): Any? {
        if (target == null) return null
        val effectiveArgs = if (kwArgs.isNotEmpty() && posArgs.none { it is Map<*, *> }) {
            posArgs + LinkedHashMap<String, Any?>(kwArgs)
        } else {
            posArgs
        }

        return when (target) {
            is ScriptBmdModule -> target.call(method, effectiveArgs)
            is ScriptAppWrapper -> target.call(method)
            is ScriptResolve -> target.call(method, effectiveArgs)
            is ScriptProjectManager -> target.call(method, effectiveArgs)
            is ScriptProject -> target.call(method, effectiveArgs)
            is ScriptMediaPool -> target.call(method, effectiveArgs)
            is ScriptFolder -> target.call(method)
            is ScriptMediaPoolItem -> target.call(method, effectiveArgs)
            is ScriptTimeline -> target.call(method, effectiveArgs)
            is ScriptTimelineItem -> target.call(method, effectiveArgs)
            is ScriptGraph -> target.call(method, effectiveArgs)
            is ScriptGallery -> target.call(method, effectiveArgs)
            is ScriptGalleryStillAlbum -> target.call(method, effectiveArgs)
            is ScriptGalleryStill -> target.call(method, effectiveArgs)
            is ScriptFusion -> target.call(method)
            is ScriptFusionComp -> target.call(method, effectiveArgs)
            is ScriptFusionTool -> target.call(method, effectiveArgs)
            is ScriptLuaStringLib -> target.call(method, posArgs)
            is ScriptLuaTableLib -> target.call(method, posArgs)
            is Map<*, *> -> invokeMapBuiltinMethod(target, method, posArgs)
            is MutableList<*> -> invokeListBuiltinMethod(target, method, posArgs)
            is String -> invokeStringBuiltinMethod(target, method, posArgs)
            else -> null
        }
    }

    private fun invokeMapBuiltinMethod(map: Map<*, *>, method: String, args: List<Any?>): Any? =
        when (method) {
            "keys" -> map.keys.toList()
            "values" -> map.values.toList()
            "items" -> map.entries.toList()
            "get" -> lookupMapEntry(map, args.getOrNull(0)) ?: args.getOrNull(1)
            else -> null
        }

    @Suppress("UNCHECKED_CAST")
    private fun invokeListBuiltinMethod(list: MutableList<*>, method: String, args: List<Any?>): Any? =
        when (method) {
            "append", "add" -> {
                (list as MutableList<Any?>).add(args.firstOrNull())
                Unit
            }
            "clear" -> {
                list.clear()
                Unit
            }
            else -> null
        }

    private fun invokeStringBuiltinMethod(s: String, method: String, args: List<Any?>): Any? =
        when (method) {
            "upper" -> s.uppercase(Locale.US)
            "lower" -> s.lowercase(Locale.US)
            "strip", "trim" -> s.trim()
            "startswith" -> s.startsWith(args.firstOrNull()?.toString().orEmpty())
            "endswith" -> s.endsWith(args.firstOrNull()?.toString().orEmpty())
            "replace" -> s.replace(
                args.getOrNull(0)?.toString().orEmpty(),
                args.getOrNull(1)?.toString().orEmpty()
            )
            "split" -> {
                val delim = args.firstOrNull()?.toString()
                if (delim.isNullOrEmpty()) s.split(Regex("\\s+")) else s.split(delim)
            }
            else -> null
        }

    private fun indexInto(target: Any?, idxVal: Any?): Any? {
        if (target == null) return null
        return when (target) {
            is List<*> -> {
                val raw = toLong(idxVal).toInt()
                val resolved = when {
                    isLua -> raw - 1
                    raw < 0 -> target.size + raw
                    else -> raw
                }
                target.getOrNull(resolved)
            }
            is Map<*, *> -> lookupMapEntry(target, idxVal)
            is String -> {
                val raw = toLong(idxVal).toInt()
                val resolved = if (isLua) raw - 1 else if (raw < 0) target.length + raw else raw
                target.getOrNull(resolved)?.toString()
            }
            else -> null
        }
    }

    private fun lookupMapEntry(map: Map<*, *>, key: Any?): Any? {
        if (map.containsKey(key)) return map[key]
        if (key is Number) {
            val asLong = key.toLong()
            val asInt = key.toInt()
            val asStr = asLong.toString()
            return map[asLong] ?: map[asInt] ?: map[asStr]
        }
        val keyStr = key?.toString() ?: return null
        map[keyStr]?.let { return it }
        keyStr.toLongOrNull()?.let { l -> map[l]?.let { return it } }
        return map.entries.firstOrNull { it.key?.toString().equals(keyStr, ignoreCase = true) }?.value
    }

    // =====================================================================
    // BOOKCUT STUDIO SCRIPTING DOM HANDLE SHELLS (DELEGATED TO DOM FILES)
    // 日本語: 各ドメイン拡張関数へディスパッチする軽量 inner class ハンドル群
    // =====================================================================

    internal inner class ScriptBmdModule {
        fun call(method: String, args: List<Any?>): Any? = evalScriptBmdModuleCall(method, args)
        override fun toString(): String = "<bookcut scripting module>"
    }

    internal inner class ScriptAppWrapper {
        fun call(method: String): Any? = evalScriptAppWrapperCall(method)
    }

    internal inner class ScriptFusion {
        fun call(method: String): Any? = evalScriptFusionCall(method)
        override fun toString(): String = "VFX Compositor (1.0.0)"
    }

    internal inner class ScriptFusionComp(val timelineId: String, val clipId: String) {
        fun call(method: String, args: List<Any?>): Any? =
            evalScriptFusionCompCall(timelineId, clipId, method, args)
        override fun toString(): String = "Composition ($clipId)"
    }

    internal inner class ScriptFusionTool(val timelineId: String, val clipId: String, val nodeId: String) {
        fun getProperty(prop: String): Any? =
            evalScriptFusionToolGetProperty(timelineId, clipId, nodeId, prop)
        fun call(method: String, args: List<Any?>): Any? =
            evalScriptFusionToolCall(timelineId, clipId, nodeId, method, args)
        override fun toString(): String =
            "FusionTool (${resolveScriptFusionNode(timelineId, clipId, nodeId)?.name ?: nodeId})"
    }

    internal inner class ScriptResolve {
        fun call(method: String, args: List<Any?>): Any? = evalScriptResolveCall(method, args)
        override fun toString(): String = "BookCut Studio (1.0.0)"
    }

    internal inner class ScriptProjectManager {
        fun call(method: String, args: List<Any?>): Any? = evalScriptProjectManagerCall(method, args)
        override fun toString(): String = "ProjectManager"
    }

    internal inner class ScriptProject(val projectId: String) {
        fun call(method: String, args: List<Any?>): Any? = evalScriptProjectCall(projectId, method, args)
        override fun toString(): String = "Project (${resolveScriptProject(projectId).name})"
    }

    internal inner class ScriptMediaPool {
        fun call(method: String, args: List<Any?>): Any? = evalScriptMediaPoolCall(method, args)
        override fun toString(): String = "MediaPool"
    }

    internal inner class ScriptFolder(val binId: String) {
        fun call(method: String): Any? = evalScriptFolderCall(binId, method)
        override fun toString(): String = "Folder ($binId)"
    }

    internal inner class ScriptMediaPoolItem(val mediaId: String) {
        fun call(method: String, args: List<Any?>): Any? = evalScriptMediaPoolItemCall(mediaId, method, args)
        override fun toString(): String =
            "MediaPoolItem (${resolveScriptMediaPoolItem(mediaId)?.name ?: mediaId})"
    }

    internal inner class ScriptTimeline(val timelineId: String) {
        fun call(method: String, args: List<Any?>): Any? = evalScriptTimelineCall(timelineId, method, args)
        override fun toString(): String =
            "Timeline (${resolveScriptTimeline(timelineId)?.name ?: timelineId})"
    }

    internal inner class ScriptTimelineItem(val timelineId: String, val clipId: String) {
        fun call(method: String, args: List<Any?>): Any? =
            evalScriptTimelineItemCall(timelineId, clipId, method, args)
        override fun toString(): String =
            "TimelineItem (${resolveScriptTimelineClip(timelineId, clipId)?.name ?: clipId})"
    }

    internal inner class ScriptGraph(
        val timelineId: String,
        val clipId: String,
        val layerIdx: Int = 1
    ) {
        fun call(method: String, args: List<Any?>): Any? =
            evalScriptGraphCall(timelineId, clipId, layerIdx, method, args)
        override fun toString(): String = "Graph (Layer $layerIdx)"
    }

    internal inner class ScriptGallery(val projectId: String) {
        internal var currentStillAlbumName: String = "Stills 1"
        fun call(method: String, args: List<Any?>): Any? =
            evalScriptGalleryCall(this, projectId, method, args)
        override fun toString(): String = "Gallery (${resolveScriptProject(projectId).name})"
    }

    internal inner class ScriptGalleryStillAlbum(
        val projectId: String,
        var albumName: String,
        val isPowerGrade: Boolean
    ) {
        fun call(method: String, args: List<Any?>): Any? =
            evalScriptGalleryStillAlbumCall(projectId, albumName, isPowerGrade, method, args)
        override fun toString(): String = "GalleryStillAlbum ($albumName)"
    }

    internal inner class ScriptGalleryStill(val projectId: String, val stillId: String) {
        fun call(method: String, args: List<Any?>): Any? =
            evalScriptGalleryStillCall(projectId, stillId, method, args)
        override fun toString(): String = "GalleryStill ($stillId)"
    }

    /**
     * Standard Lua `string.*` library (`find`, `lower`, `upper`, `len`, `sub`, `gsub`, `rep`) for Console parity.
     * コンソール互換のための標準 Lua `string.*` ライブラリ実装。
     */
    internal inner class ScriptLuaStringLib {
        fun call(method: String, args: List<Any?>): Any? {
            val s = args.getOrNull(0)?.toString().orEmpty()
            return when (method) {
                "find" -> {
                    val needle = args.getOrNull(1)?.toString().orEmpty()
                    val init1 = if (args.size >= 3) toLong(args[2]).toInt() else 1
                    val start0 = (if (init1 < 0) s.length + init1 else init1 - 1).coerceIn(0, s.length)
                    val found = if (needle.isEmpty()) start0 else s.indexOf(needle, startIndex = start0)
                    if (found >= 0) (found + 1).toLong() else null
                }
                "lower" -> s.lowercase(Locale.US)
                "upper" -> s.uppercase(Locale.US)
                "len" -> s.length.toLong()
                "sub" -> {
                    if (s.isEmpty()) "" else {
                        val rawI = if (args.size >= 2) toLong(args[1]).toInt() else 1
                        val rawJ = if (args.size >= 3) toLong(args[2]).toInt() else s.length
                        val start0 = (if (rawI < 0) s.length + rawI else rawI - 1).coerceAtLeast(0)
                        val endIncl0 = (if (rawJ < 0) s.length + rawJ else rawJ - 1).coerceAtMost(s.length - 1)
                        if (start0 <= endIncl0 && start0 < s.length) s.substring(start0, endIncl0 + 1) else ""
                    }
                }
                "gsub" -> {
                    val pat = args.getOrNull(1)?.toString().orEmpty()
                    val repl = args.getOrNull(2)?.toString().orEmpty()
                    if (pat.isEmpty()) s else s.replace(pat, repl)
                }
                "rep" -> {
                    val count = toLong(args.getOrNull(1) ?: 0L).toInt().coerceIn(0, 4096)
                    s.repeat(count)
                }
                else -> null
            }
        }
    }

    /**
     * Standard Lua `table.*` library (`insert`, `concat`) for Console parity.
     * コンソール互換のための標準 Lua `table.*` ライブラリ実装。
     */
    internal inner class ScriptLuaTableLib {
        @Suppress("UNCHECKED_CAST")
        fun call(method: String, args: List<Any?>): Any? = when (method) {
            "insert" -> {
                val tbl = args.getOrNull(0) as? MutableList<Any?>
                if (tbl != null) {
                    if (args.size >= 3) {
                        val idx0 = (toLong(args[1]).toInt() - 1).coerceIn(0, tbl.size)
                        tbl.add(idx0, args[2])
                    } else {
                        tbl.add(args.getOrNull(1))
                    }
                }
                Unit
            }
            "concat" -> {
                val items = toIterableItems(args.getOrNull(0))
                val sep = args.getOrNull(1)?.toString().orEmpty()
                items.joinToString(sep) { formatScalarForConcat(it) }
            }
            else -> null
        }
    }

    // =====================================================================
    // VALUE FORMATTING & CONVERSION HELPERS
    // =====================================================================

    fun formatValue(v: Any?, quoteTopString: Boolean = false): String = when (v) {
        null, Unit -> if (isLua) "nil" else "None"
        is Boolean -> if (isLua) v.toString() else if (v) "True" else "False"
        is Float -> if (v % 1.0f == 0.0f) "${v.toLong()}.0" else v.toString()
        is Double -> if (v % 1.0 == 0.0) "${v.toLong()}.0" else v.toString()
        is String -> if (quoteTopString) "'$v'" else v
        is List<*> -> {
            val inner = v.joinToString(", ") { formatValue(it, quoteTopString = true) }
            if (isLua) "{$inner}" else "[$inner]"
        }
        is Map<*, *> -> {
            val inner = v.entries.joinToString(", ") { (k, mv) ->
                if (isLua) "${k} = ${formatValue(mv, quoteTopString = true)}"
                else "${formatValue(k, quoteTopString = true)}: ${formatValue(mv, quoteTopString = true)}"
            }
            "{$inner}"
        }
        else -> v.toString()
    }

    private fun formatScalarForConcat(v: Any?): String =
        formatValue(v, quoteTopString = false)
}
