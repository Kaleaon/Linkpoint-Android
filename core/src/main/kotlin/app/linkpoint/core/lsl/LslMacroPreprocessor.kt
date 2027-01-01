package app.linkpoint.core.lsl

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.UUID

/**
 * Pure-Kotlin C/Firestorm-style directive and macro preprocessor for LSL.
 *
 * Supports:
 * - `#include "name"` and `#include <name>` with per-run caching, cycle detection, and depth limit
 * - `#define NAME value` and `#define NAME(a, b) body` (including `#` stringification and `##` pasting)
 * - `#undef NAME`
 * - `#ifdef`, `#ifndef`, `#if`, `#elif`, `#else`, `#endif`
 * - `#warning` and `#error`
 * - Predefined Firestorm macros: `__AGENTID__`, `__AGENTKEY__`, `__AGENTIDRAW__`,
 *   `__AGENTNAME__`, `__ASSETID__`, `__SHORTFILE__`, `__FILE__`, `__LINE__`, `__UNIXTIME__`
 */
internal class LslMacroPreprocessor(
    private val config: LslPreprocessorConfig,
    private val context: LslPreprocessorContext,
    private val includeResolver: LslIncludeResolver,
) {
    private data class MacroDef(
        val name: String,
        val params: List<String>?,
        val body: String,
    )

    private data class ConditionalFrame(
        val parentActive: Boolean,
        var branchTaken: Boolean,
        var currentlyActive: Boolean,
        var seenElse: Boolean = false,
        val startLine: Int,
        val file: String,
    )

    private class ExpansionLimitExceededException(
        val code: LslPreprocessorDiagnosticCode,
        val args: List<String>,
        val diagnosticMessage: String,
        val lineNumber: Int,
        val fileName: String,
    ) : RuntimeException(diagnosticMessage)

    private class IfExpressionParseException(
        val code: LslPreprocessorDiagnosticCode,
        val args: List<String> = emptyList(),
        override val message: String,
    ) : IllegalArgumentException(message)

    internal data class ExpansionOutput(
        val text: String,
        val diagnostics: List<LslPreprocessorDiagnostic>,
        val resolvedIncludes: List<String>,
        val aborted: Boolean = false,
    )

    private val macros = LinkedHashMap<String, MacroDef>()
    private val diagnostics = ArrayList<LslPreprocessorDiagnostic>()
    private val resolvedIncludes = LinkedHashSet<String>()
    private val includeCache = HashMap<String, LslIncludeResult>()
    private val maxExpandedChars: Long = if (config.optimizerEnabled) {
        maxOf(config.maxOutputBytes.toLong() * 4L, MIN_OPTIMIZER_EXPANDED_CHARS)
    } else {
        maxOf(config.maxOutputBytes.toLong() * 2L, MIN_EXPANDED_CHARS)
    }
    private val maxMacroExpansions: Int = MAX_MACRO_EXPANSIONS
    private val maxIncludeExpansions: Int = MAX_INCLUDE_EXPANSIONS
    private var cumulativeExpandedChars: Long = 0L
    private var macroExpansionCount: Int = 0
    private var includeExpansionCount: Int = 0

    suspend fun expand(source: String): ExpansionOutput {
        seedPredefinedMacros()
        val initialCapacity = minOf(
            source.length.toLong(),
            maxExpandedChars,
        ).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val output = StringBuilder(initialCapacity)
        val normalized = source.replace("\r\n", "\n").replace("\r", "\n")
        var aborted = false
        try {
            processFile(
                source = normalized,
                fileName = context.scriptName,
                includeStack = ArrayList<String>().apply { add(context.scriptName) },
                depth = 0,
                output = output,
            )
        } catch (limitExceeded: ExpansionLimitExceededException) {
            aborted = true
            addError(
                code = limitExceeded.code,
                args = limitExceeded.args,
                message = limitExceeded.diagnosticMessage,
                lineNumber = limitExceeded.lineNumber,
                fileName = limitExceeded.fileName,
            )
        }
        return ExpansionOutput(
            text = if (aborted) "" else output.toString(),
            diagnostics = diagnostics.toList(),
            resolvedIncludes = resolvedIncludes.toList(),
            aborted = aborted,
        )
    }

    private fun seedPredefinedMacros() {
        val agentUuid = (context.agentId ?: NIL_UUID).toString()
        val assetUuid = (context.assetId ?: NIL_UUID).toString()
        val escapedAgentName = escapeLslString(context.agentName.orEmpty())
        val shortFile = escapeLslString(context.scriptName)

        macros["__AGENTID__"] = MacroDef("__AGENTID__", null, "\"$agentUuid\"")
        macros["__AGENTKEY__"] = MacroDef("__AGENTKEY__", null, "\"$agentUuid\"")
        macros["__AGENTIDRAW__"] = MacroDef("__AGENTIDRAW__", null, agentUuid)
        macros["__AGENTNAME__"] = MacroDef("__AGENTNAME__", null, "\"$escapedAgentName\"")
        macros["__ASSETID__"] = MacroDef("__ASSETID__", null, "\"$assetUuid\"")
        macros["__SHORTFILE__"] = MacroDef("__SHORTFILE__", null, "\"$shortFile\"")
        macros["__UNIXTIME__"] = MacroDef("__UNIXTIME__", null, context.unixTimeSeconds.toString())
    }

    private suspend fun processFile(
        source: String,
        fileName: String,
        includeStack: MutableList<String>,
        depth: Int,
        output: StringBuilder,
    ) {
        val rawLines = source.split('\n')
        val conditionals = ArrayDeque<ConditionalFrame>()
        var inBlockComment = false
        var lineIndex = 0

        while (lineIndex < rawLines.size) {
            currentCoroutineContext().ensureActive()
            val startLineNumber = lineIndex + 1
            val currentLine = rawLines[lineIndex]
            val trimmedStart = currentLine.trimStart()

            if (!inBlockComment && trimmedStart.startsWith("#")) {
                // Join trailing backslash continuations for directives
                val joined = StringBuilder(trimmedStart)
                var consumedLines = 0
                while (joined.isNotEmpty() && joined[joined.length - 1] == '\\' && lineIndex + 1 < rawLines.size) {
                    joined.setLength(joined.length - 1)
                    lineIndex++
                    consumedLines++
                    joined.append(rawLines[lineIndex])
                }
                handleDirective(
                    directiveLine = joined.toString(),
                    lineNumber = startLineNumber,
                    fileName = fileName,
                    conditionals = conditionals,
                    includeStack = includeStack,
                    depth = depth,
                    output = output,
                )
                repeat(consumedLines) {
                    // Keep line count rough alignment minimal without bloating output
                }
                lineIndex++
                continue
            }

            val isActive = conditionals.lastOrNull()?.currentlyActive ?: true
            if (isActive) {
                val (expandedLine, nextInBlockComment) = expandCodeLine(
                    line = currentLine,
                    lineNumber = startLineNumber,
                    fileName = fileName,
                    startInBlockComment = inBlockComment,
                )
                inBlockComment = nextInBlockComment
                val addedChars = expandedLine.length + if (output.isNotEmpty()) 1 else 0
                recordExpandedChars(addedChars, startLineNumber, fileName)
                if (output.isNotEmpty()) {
                    output.append('\n')
                }
                output.append(expandedLine)
            } else {
                inBlockComment = advanceBlockCommentState(currentLine, inBlockComment)
            }
            lineIndex++
        }

        while (conditionals.isNotEmpty()) {
            val unclosed = conditionals.removeLast()
            diagnostics.add(
                LslPreprocessorDiagnostic(
                    severity = LslPreprocessorDiagnosticSeverity.ERROR,
                    message = "Unterminated conditional directive (missing #endif)",
                    line = unclosed.startLine,
                    col = 1,
                    file = unclosed.file,
                    code = LslPreprocessorDiagnosticCode.UNTERMINATED_CONDITIONAL,
                ),
            )
        }
    }

    private suspend fun handleDirective(
        directiveLine: String,
        lineNumber: Int,
        fileName: String,
        conditionals: ArrayDeque<ConditionalFrame>,
        includeStack: MutableList<String>,
        depth: Int,
        output: StringBuilder,
    ) {
        val withoutHash = directiveLine.removePrefix("#").trimStart()
        if (withoutHash.isEmpty()) return

        val splitIdx = withoutHash.indexOfFirst { it.isWhitespace() || it == '(' || it == '"' || it == '<' }
        val keyword = if (splitIdx < 0) withoutHash else withoutHash.substring(0, splitIdx)
        val rest = if (splitIdx < 0) "" else withoutHash.substring(splitIdx).trim()

        val parentActive = conditionals.lastOrNull()?.currentlyActive ?: true

        when (keyword) {
            "ifdef" -> {
                val name = extractFirstIdentifier(stripComments(rest))
                val cond = parentActive && name != null && isMacroDefined(name)
                if (parentActive && name == null) {
                    addError(
                        code = LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFDEF,
                        message = "Expected macro name after #ifdef",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                }
                conditionals.addLast(
                    ConditionalFrame(
                        parentActive = parentActive,
                        branchTaken = cond,
                        currentlyActive = cond,
                        startLine = lineNumber,
                        file = fileName,
                    ),
                )
            }

            "ifndef" -> {
                val name = extractFirstIdentifier(stripComments(rest))
                val cond = parentActive && name != null && !isMacroDefined(name)
                if (parentActive && name == null) {
                    addError(
                        code = LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFNDEF,
                        message = "Expected macro name after #ifndef",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                }
                conditionals.addLast(
                    ConditionalFrame(
                        parentActive = parentActive,
                        branchTaken = cond,
                        currentlyActive = cond,
                        startLine = lineNumber,
                        file = fileName,
                    ),
                )
            }

            "if" -> {
                val cond = if (parentActive) {
                    evaluateIfExpression(stripComments(rest), lineNumber, fileName) != 0L
                } else {
                    false
                }
                conditionals.addLast(
                    ConditionalFrame(
                        parentActive = parentActive,
                        branchTaken = cond,
                        currentlyActive = cond,
                        startLine = lineNumber,
                        file = fileName,
                    ),
                )
            }

            "elif" -> {
                val top = conditionals.lastOrNull()
                if (top == null) {
                    addError(
                        code = LslPreprocessorDiagnosticCode.UNEXPECTED_ELIF,
                        message = "Unexpected #elif without matching #if",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                    return
                }
                if (top.seenElse) {
                    addError(
                        code = LslPreprocessorDiagnosticCode.ELIF_AFTER_ELSE,
                        message = "#elif cannot follow #else",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                    return
                }
                if (!top.parentActive || top.branchTaken) {
                    top.currentlyActive = false
                } else {
                    val cond = evaluateIfExpression(stripComments(rest), lineNumber, fileName) != 0L
                    top.currentlyActive = cond
                    if (cond) top.branchTaken = true
                }
            }

            "else" -> {
                val top = conditionals.lastOrNull()
                if (top == null) {
                    addError(
                        code = LslPreprocessorDiagnosticCode.UNEXPECTED_ELSE,
                        message = "Unexpected #else without matching #if",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                    return
                }
                if (top.seenElse) {
                    addError(
                        code = LslPreprocessorDiagnosticCode.DUPLICATE_ELSE,
                        message = "Duplicate #else in conditional block",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                    return
                }
                top.seenElse = true
                top.currentlyActive = top.parentActive && !top.branchTaken
                if (top.currentlyActive) top.branchTaken = true
            }

            "endif" -> {
                if (conditionals.isEmpty()) {
                    addError(
                        code = LslPreprocessorDiagnosticCode.UNEXPECTED_ENDIF,
                        message = "Unexpected #endif without matching #if",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                    return
                }
                val _ = conditionals.removeLast()
            }

            else -> {
                if (!parentActive) return
                when (keyword) {
                    "define" -> handleDefine(rest, lineNumber, fileName)

                    "undef" -> {
                        val name = extractFirstIdentifier(stripComments(rest))
                        if (name == null) {
                            addError(
                                code = LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_UNDEF,
                                message = "Expected macro name after #undef",
                                lineNumber = lineNumber,
                                fileName = fileName,
                            )
                        } else {
                            val _ = macros.remove(name)
                        }
                    }

                    "include" -> handleInclude(
                        rest = stripComments(rest).trim(),
                        lineNumber = lineNumber,
                        fileName = fileName,
                        includeStack = includeStack,
                        depth = depth,
                        output = output,
                    )

                    "warning" -> {
                        val userText = stripComments(rest).trim()
                        diagnostics.add(
                            LslPreprocessorDiagnostic(
                                severity = LslPreprocessorDiagnosticSeverity.WARNING,
                                message = userText.ifEmpty { "Warning directive triggered" },
                                line = lineNumber,
                                col = 1,
                                file = fileName,
                                code = LslPreprocessorDiagnosticCode.WARNING_DIRECTIVE,
                                args = if (userText.isNotEmpty()) listOf(userText) else emptyList(),
                            ),
                        )
                    }

                    "error" -> {
                        val userText = stripComments(rest).trim()
                        addError(
                            code = LslPreprocessorDiagnosticCode.ERROR_DIRECTIVE,
                            args = if (userText.isNotEmpty()) listOf(userText) else emptyList(),
                            message = userText.ifEmpty { "Error directive triggered" },
                            lineNumber = lineNumber,
                            fileName = fileName,
                        )
                    }

                    else -> {
                        addError(
                            code = LslPreprocessorDiagnosticCode.UNKNOWN_DIRECTIVE,
                            args = listOf(keyword),
                            message = "Unknown preprocessor directive #$keyword",
                            lineNumber = lineNumber,
                            fileName = fileName,
                        )
                    }
                }
            }
        }
    }

    private fun handleDefine(rest: String, lineNumber: Int, fileName: String) {
        val cleaned = stripComments(rest)
        if (cleaned.isEmpty() || !isIdentStart(cleaned[0])) {
            addError(
                code = LslPreprocessorDiagnosticCode.INVALID_DEFINE_DIRECTIVE,
                message = "Invalid #define directive",
                lineNumber = lineNumber,
                fileName = fileName,
            )
            return
        }
        var idx = 1
        while (idx < cleaned.length && isIdentPart(cleaned[idx])) {
            idx++
        }
        val name = cleaned.substring(0, idx)
        if (idx < cleaned.length && cleaned[idx] == '(') {
            // Function-like macro: no whitespace between name and '('
            val closeParen = cleaned.indexOf(')', idx + 1)
            if (closeParen < 0) {
                addError(
                    code = LslPreprocessorDiagnosticCode.UNTERMINATED_MACRO_PARAM_LIST,
                    args = listOf(name),
                    message = "Unterminated parameter list in #define $name",
                    lineNumber = lineNumber,
                    fileName = fileName,
                )
                return
            }
            val rawParams = cleaned.substring(idx + 1, closeParen).trim()
            val params = if (rawParams.isEmpty()) {
                emptyList()
            } else {
                rawParams.split(',').map { it.trim() }
            }
            if (params.any { it.isEmpty() || !isValidIdentifier(it) }) {
                addError(
                    code = LslPreprocessorDiagnosticCode.INVALID_MACRO_PARAM,
                    args = listOf(name),
                    message = "Invalid macro parameter in #define $name",
                    lineNumber = lineNumber,
                    fileName = fileName,
                )
                return
            }
            val body = cleaned.substring(closeParen + 1).trim()
            macros[name] = MacroDef(name = name, params = params, body = body)
        } else {
            val body = cleaned.substring(idx).trim()
            macros[name] = MacroDef(name = name, params = null, body = body)
        }
    }

    private suspend fun handleInclude(
        rest: String,
        lineNumber: Int,
        fileName: String,
        includeStack: MutableList<String>,
        depth: Int,
        output: StringBuilder,
    ) {
        val includeName = parseIncludeTarget(rest)
        if (includeName.isNullOrBlank()) {
            addError(
                code = LslPreprocessorDiagnosticCode.INVALID_INCLUDE_SYNTAX,
                message = "Invalid #include syntax: expected \"name\" or <name>",
                lineNumber = lineNumber,
                fileName = fileName,
            )
            return
        }

        val normalizedKey = includeName.trim()
        if (includeStack.any { it.equals(normalizedKey, ignoreCase = true) }) {
            val cycle = (includeStack + normalizedKey).joinToString(" -> ")
            addError(
                code = LslPreprocessorDiagnosticCode.CIRCULAR_INCLUDE,
                args = listOf(cycle),
                message = "Circular #include detected: $cycle",
                lineNumber = lineNumber,
                fileName = fileName,
            )
            return
        }
        if (depth >= config.maxIncludeDepth) {
            addError(
                code = LslPreprocessorDiagnosticCode.MAX_INCLUDE_DEPTH_EXCEEDED,
                args = listOf(config.maxIncludeDepth.toString(), normalizedKey),
                message = "Maximum #include depth (${config.maxIncludeDepth}) exceeded while including \"$normalizedKey\"",
                lineNumber = lineNumber,
                fileName = fileName,
            )
            return
        }
        recordIncludeExpansion(normalizedKey, lineNumber, fileName)

        val resolved = includeCache[normalizedKey] ?: includeResolver.resolveInclude(normalizedKey).also {
            includeCache[normalizedKey] = it
        }
        when (resolved) {
            is LslIncludeResult.Found -> {
                val _ = resolvedIncludes.add(resolved.resolvedLabel)
                val includeHeader = "// Included from ${resolved.resolvedLabel}"
                val addedChars = includeHeader.length + if (output.isNotEmpty()) 1 else 0
                recordExpandedChars(addedChars, lineNumber, fileName)
                if (output.isNotEmpty()) {
                    output.append('\n')
                }
                output.append(includeHeader)
                includeStack.add(normalizedKey)
                try {
                    processFile(
                        source = resolved.content.replace("\r\n", "\n").replace("\r", "\n"),
                        fileName = normalizedKey,
                        includeStack = includeStack,
                        depth = depth + 1,
                        output = output,
                    )
                } finally {
                    val _ = includeStack.removeAt(includeStack.lastIndex)
                }
            }

            is LslIncludeResult.NotFound -> {
                if (resolved.searchedLocations.isNotEmpty()) {
                    val locations = resolved.searchedLocations.joinToString(", ")
                    addError(
                        code = LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND_WITH_LOCATIONS,
                        args = listOf(normalizedKey, locations),
                        message = "Unable to resolve #include \"$normalizedKey\" (searched: $locations)",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                } else {
                    addError(
                        code = LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND,
                        args = listOf(normalizedKey),
                        message = "Unable to resolve #include \"$normalizedKey\"",
                        lineNumber = lineNumber,
                        fileName = fileName,
                    )
                }
            }

            is LslIncludeResult.Error -> {
                addError(
                    code = LslPreprocessorDiagnosticCode.INCLUDE_LOAD_FAILED,
                    args = listOf(normalizedKey, resolved.message),
                    message = "Failed to load #include \"$normalizedKey\": ${resolved.message}",
                    lineNumber = lineNumber,
                    fileName = fileName,
                )
            }
        }
    }

    private fun parseIncludeTarget(rest: String): String? {
        if (rest.length < 2) return null
        val open = rest[0]
        val close = when (open) {
            '"' -> '"'
            '<' -> '>'
            else -> return null
        }
        val endIdx = rest.indexOf(close, 1)
        if (endIdx <= 1) return null
        return rest.substring(1, endIdx).trim()
    }

    private fun isMacroDefined(name: String): Boolean = name == "__LINE__" || name == "__FILE__" || macros.containsKey(name)

    private fun expandCodeLine(
        line: String,
        lineNumber: Int,
        fileName: String,
        startInBlockComment: Boolean,
    ): Pair<String, Boolean> {
        val out = StringBuilder(minOf(line.length.toLong(), maxExpandedChars).toInt())
        var inBlockComment = startInBlockComment
        var i = 0
        while (i < line.length) {
            if (inBlockComment) {
                val endIdx = line.indexOf("*/", i)
                if (endIdx < 0) {
                    checkPendingChars(out.length + (line.length - i), lineNumber, fileName)
                    out.append(line, i, line.length)
                    return out.toString() to true
                }
                checkPendingChars(out.length + (endIdx + 2 - i), lineNumber, fileName)
                out.append(line, i, endIdx + 2)
                i = endIdx + 2
                inBlockComment = false
                continue
            }

            val ch = line[i]
            if (ch == '/' && i + 1 < line.length && line[i + 1] == '/') {
                checkPendingChars(out.length + (line.length - i), lineNumber, fileName)
                out.append(line, i, line.length)
                return out.toString() to false
            }
            if (ch == '/' && i + 1 < line.length && line[i + 1] == '*') {
                checkPendingChars(out.length + 2, lineNumber, fileName)
                out.append("/*")
                i += 2
                inBlockComment = true
                continue
            }
            if (ch == '"') {
                val endStr = findStringEnd(line, i)
                checkPendingChars(out.length + (endStr - i), lineNumber, fileName)
                out.append(line, i, endStr)
                i = endStr
                continue
            }

            // Collect a code segment until the next line comment or unterminated block comment.
            // Keep string literals and same-line block comments inside the segment so function-like
            // macro calls such as SAY("hello") or ADD(1, /* comment */ 2) stay intact for expansion.
            val segStart = i
            while (i < line.length) {
                val c = line[i]
                if (c == '"') {
                    i = findStringEnd(line, i)
                    continue
                }
                if (c == '/' && i + 1 < line.length && line[i + 1] == '/') break
                if (c == '/' && i + 1 < line.length && line[i + 1] == '*') {
                    val endComment = line.indexOf("*/", i + 2)
                    if (endComment < 0) break
                    i = endComment + 2
                    continue
                }
                i++
            }
            val segment = line.substring(segStart, i)
            val expandedSegment = expandMacrosInText(segment, lineNumber, fileName, emptySet(), chargeChars = false)
            checkPendingChars(out.length + expandedSegment.length, lineNumber, fileName)
            out.append(expandedSegment)
        }
        return out.toString() to inBlockComment
    }

    private fun expandMacrosInText(
        text: String,
        lineNumber: Int,
        fileName: String,
        expanding: Set<String>,
        chargeChars: Boolean,
    ): String {
        val out = StringBuilder(minOf(text.length.toLong(), maxExpandedChars).toInt())
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '/' && i + 1 < text.length && text[i + 1] == '/') {
                val len = text.length - i
                accountChars(len, out.length, chargeChars, lineNumber, fileName)
                out.append(text, i, text.length)
                i = text.length
                continue
            }
            if (ch == '/' && i + 1 < text.length && text[i + 1] == '*') {
                val endComment = text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 }
                val len = endComment - i
                accountChars(len, out.length, chargeChars, lineNumber, fileName)
                out.append(text, i, endComment)
                i = endComment
                continue
            }
            if (ch == '"') {
                val endStr = findStringEnd(text, i)
                val len = endStr - i
                accountChars(len, out.length, chargeChars, lineNumber, fileName)
                out.append(text, i, endStr)
                i = endStr
                continue
            }
            if (isIdentStart(ch)) {
                var j = i + 1
                while (j < text.length && isIdentPart(text[j])) {
                    j++
                }
                val ident = text.substring(i, j)
                if (ident == "__LINE__") {
                    val lineText = lineNumber.toString()
                    accountChars(lineText.length, out.length, chargeChars, lineNumber, fileName)
                    out.append(lineText)
                    i = j
                    continue
                }
                if (ident == "__FILE__") {
                    val escapedFile = escapeLslString(fileName)
                    accountChars(escapedFile.length + 2, out.length, chargeChars, lineNumber, fileName)
                    out.append('"').append(escapedFile).append('"')
                    i = j
                    continue
                }
                val macro = macros[ident]
                if (macro != null && ident !in expanding) {
                    if (macro.params == null) {
                        recordMacroExpansion(ident, lineNumber, fileName)
                        val expanded = expandMacrosInText(
                            text = macro.body,
                            lineNumber = lineNumber,
                            fileName = fileName,
                            expanding = expanding + ident,
                            chargeChars = true,
                        )
                        if (!chargeChars) {
                            checkPendingChars(out.length + expanded.length, lineNumber, fileName)
                        }
                        out.append(expanded)
                        i = j
                        continue
                    } else {
                        // Function-like macro invocation: skip optional whitespace and inline block comments before '('
                        var k = j
                        while (k < text.length) {
                            if (text[k].isWhitespace()) {
                                k++
                            } else if (text[k] == '/' && k + 1 < text.length && text[k + 1] == '*') {
                                val endComment = text.indexOf("*/", k + 2)
                                if (endComment < 0) break
                                k = endComment + 2
                            } else {
                                break
                            }
                        }
                        if (k < text.length && text[k] == '(') {
                            val parsedArgs = parseMacroCallArgs(text, k)
                            if (parsedArgs != null) {
                                val (args, afterParen) = parsedArgs
                                if (args.size != macro.params.size) {
                                    addError(
                                        code = LslPreprocessorDiagnosticCode.MACRO_ARG_COUNT_MISMATCH,
                                        args = listOf(ident, macro.params.size.toString(), args.size.toString()),
                                        message = "Macro $ident expects ${macro.params.size} argument(s) but got ${args.size}",
                                        lineNumber = lineNumber,
                                        fileName = fileName,
                                    )
                                    val len = afterParen - i
                                    accountChars(len, out.length, chargeChars, lineNumber, fileName)
                                    out.append(text, i, afterParen)
                                } else {
                                    recordMacroExpansion(ident, lineNumber, fileName)
                                    val substituted = substituteFunctionMacro(
                                        macro = macro,
                                        rawArgs = args,
                                        lineNumber = lineNumber,
                                        fileName = fileName,
                                        expanding = expanding,
                                    )
                                    val expanded = expandMacrosInText(
                                        text = substituted,
                                        lineNumber = lineNumber,
                                        fileName = fileName,
                                        expanding = expanding + ident,
                                        chargeChars = true,
                                    )
                                    if (!chargeChars) {
                                        checkPendingChars(out.length + expanded.length, lineNumber, fileName)
                                    }
                                    out.append(expanded)
                                }
                                i = afterParen
                                continue
                            }
                        }
                    }
                }
                accountChars(ident.length, out.length, chargeChars, lineNumber, fileName)
                out.append(ident)
                i = j
                continue
            }
            accountChars(1, out.length, chargeChars, lineNumber, fileName)
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun substituteFunctionMacro(
        macro: MacroDef,
        rawArgs: List<String>,
        lineNumber: Int,
        fileName: String,
        expanding: Set<String>,
    ): String {
        val params = macro.params.orEmpty()
        val rawByParam = HashMap<String, String>(params.size)
        val expandedByParam = HashMap<String, String>(params.size)
        for (idx in params.indices) {
            val param = params[idx]
            val rawArg = rawArgs[idx]
            rawByParam[param] = rawArg
            expandedByParam[param] = expandMacrosInText(rawArg, lineNumber, fileName, expanding, chargeChars = true)
        }

        val body = macro.body
        val out = StringBuilder(minOf(body.length.toLong(), maxExpandedChars).toInt())
        var i = 0
        while (i < body.length) {
            val ch = body[i]
            if (ch == '"') {
                val endStr = findStringEnd(body, i)
                recordExpandedChars(endStr - i, lineNumber, fileName)
                out.append(body, i, endStr)
                i = endStr
                continue
            }
            // Token pasting: ##
            if (ch == '#' && i + 1 < body.length && body[i + 1] == '#') {
                // Trim trailing horizontal whitespace before ##
                while (out.isNotEmpty() && (out[out.length - 1] == ' ' || out[out.length - 1] == '\t')) {
                    out.setLength(out.length - 1)
                }
                i += 2
                while (i < body.length && (body[i] == ' ' || body[i] == '\t')) i++
                if (i < body.length && isIdentStart(body[i])) {
                    var j = i + 1
                    while (j < body.length && isIdentPart(body[j])) j++
                    val rhs = body.substring(i, j)
                    val pasted = rawByParam[rhs] ?: rhs
                    recordExpandedChars(pasted.length, lineNumber, fileName)
                    out.append(pasted)
                    i = j
                }
                continue
            }
            // Stringification: #param
            if (ch == '#') {
                var j = i + 1
                while (j < body.length && (body[j] == ' ' || body[j] == '\t')) j++
                if (j < body.length && isIdentStart(body[j])) {
                    var k = j + 1
                    while (k < body.length && isIdentPart(body[k])) k++
                    val paramName = body.substring(j, k)
                    val rawVal = rawByParam[paramName]
                    if (rawVal != null) {
                        val escaped = escapeLslString(rawVal.trim())
                        recordExpandedChars(escaped.length + 2, lineNumber, fileName)
                        out.append('"').append(escaped).append('"')
                        i = k
                        continue
                    }
                }
            }
            if (isIdentStart(ch)) {
                var j = i + 1
                while (j < body.length && isIdentPart(body[j])) j++
                val ident = body.substring(i, j)
                // Check if followed by ## (use raw arg for pasting)
                var look = j
                while (look < body.length && (body[look] == ' ' || body[look] == '\t')) look++
                val followedByPaste = look + 1 < body.length && body[look] == '#' && body[look + 1] == '#'
                val replacement = if (followedByPaste) rawByParam[ident] else expandedByParam[ident]
                val resolvedToken = replacement ?: ident
                recordExpandedChars(resolvedToken.length, lineNumber, fileName)
                out.append(resolvedToken)
                i = j
                continue
            }
            recordExpandedChars(1, lineNumber, fileName)
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun parseMacroCallArgs(text: String, openParenIndex: Int): Pair<List<String>, Int>? {
        var depth = 0
        var i = openParenIndex + 1
        val args = ArrayList<String>()
        val current = StringBuilder()
        while (i < text.length) {
            val ch = text[i]
            if (ch == '"') {
                val endStr = findStringEnd(text, i)
                current.append(text, i, endStr)
                i = endStr
                continue
            }
            if (ch == '/' && i + 1 < text.length && text[i + 1] == '*') {
                val endComment = text.indexOf("*/", i + 2)
                if (endComment < 0) return null
                current.append(text, i, endComment + 2)
                i = endComment + 2
                continue
            }
            when (ch) {
                '(' -> {
                    depth++
                    current.append(ch)
                }

                ')' -> {
                    if (depth == 0) {
                        val trimmed = current.toString().trim()
                        if (args.isNotEmpty() || trimmed.isNotEmpty()) {
                            args.add(trimmed)
                        }
                        return args to (i + 1)
                    }
                    depth--
                    current.append(ch)
                }

                ',' -> {
                    if (depth == 0) {
                        args.add(current.toString().trim())
                        current.setLength(0)
                    } else {
                        current.append(ch)
                    }
                }

                else -> current.append(ch)
            }
            i++
        }
        return null
    }

    private fun evaluateIfExpression(expr: String, lineNumber: Int, fileName: String): Long {
        if (expr.isBlank()) {
            addError(
                code = LslPreprocessorDiagnosticCode.EMPTY_IF_EXPRESSION,
                message = "Empty #if/#elif expression",
                lineNumber = lineNumber,
                fileName = fileName,
            )
            return 0L
        }
        val withDefined = resolveDefinedOperators(expr)
        val expanded = expandMacrosInText(withDefined, lineNumber, fileName, emptySet(), chargeChars = true)
        val parser = IfExpressionParser(expanded)
        return try {
            parser.parseExpression()
        } catch (err: IfExpressionParseException) {
            addError(
                code = err.code,
                args = err.args,
                message = "Invalid #if/#elif expression: ${err.message}",
                lineNumber = lineNumber,
                fileName = fileName,
            )
            0L
        }
    }

    private fun resolveDefinedOperators(expr: String): String {
        val out = StringBuilder(expr.length)
        var i = 0
        while (i < expr.length) {
            if (isIdentStart(expr[i])) {
                var j = i + 1
                while (j < expr.length && isIdentPart(expr[j])) j++
                val ident = expr.substring(i, j)
                if (ident == "defined") {
                    var k = j
                    while (k < expr.length && expr[k].isWhitespace()) k++
                    val hasParen = k < expr.length && expr[k] == '('
                    if (hasParen) {
                        k++
                        while (k < expr.length && expr[k].isWhitespace()) k++
                    }
                    val nameStart = k
                    while (k < expr.length && isIdentPart(expr[k])) k++
                    val macroName = expr.substring(nameStart, k)
                    if (hasParen) {
                        while (k < expr.length && expr[k].isWhitespace()) k++
                        if (k < expr.length && expr[k] == ')') k++
                    }
                    out.append(if (isMacroDefined(macroName)) "1" else "0")
                    i = k
                    continue
                }
                out.append(ident)
                i = j
            } else {
                out.append(expr[i])
                i++
            }
        }
        return out.toString()
    }

    private fun accountChars(
        delta: Int,
        pendingOutLength: Int,
        chargeChars: Boolean,
        lineNumber: Int,
        fileName: String,
    ) {
        if (chargeChars) {
            recordExpandedChars(delta, lineNumber, fileName)
        } else {
            checkPendingChars(pendingOutLength + delta, lineNumber, fileName)
        }
    }

    private fun recordExpandedChars(chars: Int, lineNumber: Int, fileName: String) {
        if (chars <= 0) return
        cumulativeExpandedChars += chars.toLong()
        if (cumulativeExpandedChars > maxExpandedChars) {
            throw ExpansionLimitExceededException(
                code = LslPreprocessorDiagnosticCode.EXPANSION_CHAR_BUDGET_EXCEEDED,
                args = listOf(maxExpandedChars.toString()),
                diagnosticMessage = "Macro expansion exceeded the $maxExpandedChars-character safety budget",
                lineNumber = lineNumber,
                fileName = fileName,
            )
        }
    }

    private fun checkPendingChars(pendingChars: Int, lineNumber: Int, fileName: String) {
        if (cumulativeExpandedChars + pendingChars.toLong() > maxExpandedChars) {
            throw ExpansionLimitExceededException(
                code = LslPreprocessorDiagnosticCode.EXPANSION_CHAR_BUDGET_EXCEEDED,
                args = listOf(maxExpandedChars.toString()),
                diagnosticMessage = "Macro expansion exceeded the $maxExpandedChars-character safety budget",
                lineNumber = lineNumber,
                fileName = fileName,
            )
        }
    }

    private fun recordMacroExpansion(macroName: String, lineNumber: Int, fileName: String) {
        macroExpansionCount++
        if (macroExpansionCount > maxMacroExpansions) {
            throw ExpansionLimitExceededException(
                code = LslPreprocessorDiagnosticCode.MAX_MACRO_EXPANSIONS_EXCEEDED,
                args = listOf(maxMacroExpansions.toString(), macroName),
                diagnosticMessage = "Maximum macro expansions ($maxMacroExpansions) exceeded while expanding $macroName",
                lineNumber = lineNumber,
                fileName = fileName,
            )
        }
    }

    private fun recordIncludeExpansion(includeName: String, lineNumber: Int, fileName: String) {
        includeExpansionCount++
        if (includeExpansionCount > maxIncludeExpansions) {
            throw ExpansionLimitExceededException(
                code = LslPreprocessorDiagnosticCode.MAX_INCLUDE_EXPANSIONS_EXCEEDED,
                args = listOf(maxIncludeExpansions.toString(), includeName),
                diagnosticMessage = "Maximum total #include expansions ($maxIncludeExpansions) exceeded while including \"$includeName\"",
                lineNumber = lineNumber,
                fileName = fileName,
            )
        }
    }

    private fun addError(
        code: LslPreprocessorDiagnosticCode,
        message: String,
        lineNumber: Int,
        fileName: String,
        args: List<String> = emptyList(),
    ) {
        diagnostics.add(
            LslPreprocessorDiagnostic(
                severity = LslPreprocessorDiagnosticSeverity.ERROR,
                message = message,
                line = lineNumber,
                col = 1,
                file = fileName,
                code = code,
                args = args,
            ),
        )
    }

    private class IfExpressionParser(private val input: String) {
        private var pos = 0

        fun parseExpression(): Long {
            val value = parseTernary(evaluate = true)
            skipWhitespace()
            if (pos < input.length) {
                val token = input.substring(pos).take(16)
                throw IfExpressionParseException(
                    code = LslPreprocessorDiagnosticCode.IF_EXPR_UNEXPECTED_TOKEN,
                    args = listOf(token),
                    message = "Unexpected token '$token'",
                )
            }
            return value
        }

        private fun parseTernary(evaluate: Boolean): Long {
            val cond = parseLogicalOr(evaluate)
            skipWhitespace()
            if (matchChar('?')) {
                val whenTrue = parseTernary(evaluate && cond != 0L)
                skipWhitespace()
                if (!matchChar(':')) {
                    throw IfExpressionParseException(
                        code = LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_TERNARY_COLON,
                        message = "Expected ':' in ternary expression",
                    )
                }
                val whenFalse = parseTernary(evaluate && cond == 0L)
                return if (!evaluate) {
                    0L
                } else if (cond != 0L) {
                    whenTrue
                } else {
                    whenFalse
                }
            }
            return cond
        }

        private fun parseLogicalOr(evaluate: Boolean): Long {
            var left = parseLogicalAnd(evaluate)
            while (true) {
                skipWhitespace()
                if (matchStr("||")) {
                    val right = parseLogicalAnd(evaluate && left == 0L)
                    left = if (evaluate && (left != 0L || right != 0L)) 1L else 0L
                } else {
                    return left
                }
            }
        }

        private fun parseLogicalAnd(evaluate: Boolean): Long {
            var left = parseBitwiseOr(evaluate)
            while (true) {
                skipWhitespace()
                if (matchStr("&&")) {
                    val right = parseBitwiseOr(evaluate && left != 0L)
                    left = if (evaluate && left != 0L && right != 0L) 1L else 0L
                } else {
                    return left
                }
            }
        }

        private fun parseBitwiseOr(evaluate: Boolean): Long {
            var left = parseBitwiseXor(evaluate)
            while (true) {
                skipWhitespace()
                if (peekChar() == '|' && peekStr("||").not()) {
                    pos++
                    val right = parseBitwiseXor(evaluate)
                    left = if (evaluate) left or right else 0L
                } else {
                    return left
                }
            }
        }

        private fun parseBitwiseXor(evaluate: Boolean): Long {
            var left = parseBitwiseAnd(evaluate)
            while (true) {
                skipWhitespace()
                if (matchChar('^')) {
                    val right = parseBitwiseAnd(evaluate)
                    left = if (evaluate) left xor right else 0L
                } else {
                    return left
                }
            }
        }

        private fun parseBitwiseAnd(evaluate: Boolean): Long {
            var left = parseEquality(evaluate)
            while (true) {
                skipWhitespace()
                if (peekChar() == '&' && peekStr("&&").not()) {
                    pos++
                    val right = parseEquality(evaluate)
                    left = if (evaluate) left and right else 0L
                } else {
                    return left
                }
            }
        }

        private fun parseEquality(evaluate: Boolean): Long {
            var left = parseRelational(evaluate)
            while (true) {
                skipWhitespace()
                left = when {
                    matchStr("==") -> {
                        val right = parseRelational(evaluate)
                        if (evaluate && left == right) 1L else 0L
                    }

                    matchStr("!=") -> {
                        val right = parseRelational(evaluate)
                        if (evaluate && left != right) 1L else 0L
                    }

                    else -> return left
                }
            }
        }

        private fun parseRelational(evaluate: Boolean): Long {
            var left = parseShift(evaluate)
            while (true) {
                skipWhitespace()
                left = when {
                    matchStr("<=") -> {
                        val right = parseShift(evaluate)
                        if (evaluate && left <= right) 1L else 0L
                    }

                    matchStr(">=") -> {
                        val right = parseShift(evaluate)
                        if (evaluate && left >= right) 1L else 0L
                    }

                    peekChar() == '<' && !peekStr("<<") -> {
                        pos++
                        val right = parseShift(evaluate)
                        if (evaluate && left < right) 1L else 0L
                    }

                    peekChar() == '>' && !peekStr(">>") -> {
                        pos++
                        val right = parseShift(evaluate)
                        if (evaluate && left > right) 1L else 0L
                    }

                    else -> return left
                }
            }
        }

        private fun parseShift(evaluate: Boolean): Long {
            var left = parseAdditive(evaluate)
            while (true) {
                skipWhitespace()
                left = when {
                    matchStr("<<") -> {
                        val right = parseAdditive(evaluate)
                        if (evaluate) left shl right.toInt() else 0L
                    }

                    matchStr(">>") -> {
                        val right = parseAdditive(evaluate)
                        if (evaluate) left shr right.toInt() else 0L
                    }

                    else -> return left
                }
            }
        }

        private fun parseAdditive(evaluate: Boolean): Long {
            var left = parseMultiplicative(evaluate)
            while (true) {
                skipWhitespace()
                left = when {
                    matchChar('+') -> {
                        val right = parseMultiplicative(evaluate)
                        if (evaluate) left + right else 0L
                    }

                    matchChar('-') -> {
                        val right = parseMultiplicative(evaluate)
                        if (evaluate) left - right else 0L
                    }

                    else -> return left
                }
            }
        }

        private fun parseMultiplicative(evaluate: Boolean): Long {
            var left = parseUnary(evaluate)
            while (true) {
                skipWhitespace()
                left = when {
                    matchChar('*') -> {
                        val right = parseUnary(evaluate)
                        if (evaluate) left * right else 0L
                    }

                    matchChar('/') -> {
                        val rhs = parseUnary(evaluate)
                        if (!evaluate) {
                            0L
                        } else if (rhs == 0L) {
                            throw IfExpressionParseException(
                                code = LslPreprocessorDiagnosticCode.IF_EXPR_DIVISION_BY_ZERO,
                                message = "Division by zero",
                            )
                        } else {
                            left / rhs
                        }
                    }

                    matchChar('%') -> {
                        val rhs = parseUnary(evaluate)
                        if (!evaluate) {
                            0L
                        } else if (rhs == 0L) {
                            throw IfExpressionParseException(
                                code = LslPreprocessorDiagnosticCode.IF_EXPR_MODULO_BY_ZERO,
                                message = "Modulo by zero",
                            )
                        } else {
                            left % rhs
                        }
                    }

                    else -> return left
                }
            }
        }

        private fun parseUnary(evaluate: Boolean): Long {
            skipWhitespace()
            return when {
                matchChar('!') -> {
                    val value = parseUnary(evaluate)
                    if (evaluate && value == 0L) 1L else 0L
                }

                matchChar('~') -> {
                    val value = parseUnary(evaluate)
                    if (evaluate) value.inv() else 0L
                }

                matchChar('+') -> parseUnary(evaluate)

                matchChar('-') -> {
                    val value = parseUnary(evaluate)
                    if (evaluate) -value else 0L
                }

                else -> parsePrimary(evaluate)
            }
        }

        private fun parsePrimary(evaluate: Boolean): Long {
            skipWhitespace()
            if (matchChar('(')) {
                val value = parseTernary(evaluate)
                skipWhitespace()
                if (!matchChar(')')) {
                    throw IfExpressionParseException(
                        code = LslPreprocessorDiagnosticCode.IF_EXPR_MISSING_CLOSING_PAREN,
                        message = "Missing closing ')'",
                    )
                }
                return value
            }
            val start = pos
            if (pos < input.length && input[pos].isDigit()) {
                if (input[pos] == '0' && pos + 1 < input.length && (input[pos + 1] == 'x' || input[pos + 1] == 'X')) {
                    pos += 2
                    val hexStart = pos
                    while (pos < input.length && input[pos].isHexDigit()) pos++
                    val hex = input.substring(hexStart, pos)
                    return hex.toLongOrNull(16) ?: throw IfExpressionParseException(
                        code = LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_HEX_LITERAL,
                        args = listOf(hex),
                        message = "Invalid hex literal 0x$hex",
                    )
                }
                while (pos < input.length && input[pos].isDigit()) pos++
                val num = input.substring(start, pos)
                return num.toLongOrNull() ?: throw IfExpressionParseException(
                    code = LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_INT_LITERAL,
                    args = listOf(num),
                    message = "Invalid integer literal $num",
                )
            }
            if (pos < input.length && isIdentStart(input[pos])) {
                while (pos < input.length && isIdentPart(input[pos])) pos++
                val ident = input.substring(start, pos)
                return when (ident) {
                    "TRUE", "true" -> 1L
                    "FALSE", "false" -> 0L
                    else -> 0L // C preprocessor treats undefined identifiers in #if as 0
                }
            }
            throw IfExpressionParseException(
                code = LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_EXPRESSION,
                message = "Expected expression",
            )
        }

        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun peekChar(): Char? = input.getOrNull(pos)
        private fun peekStr(s: String): Boolean = input.startsWith(s, pos)
        private fun matchChar(c: Char): Boolean {
            if (pos < input.length && input[pos] == c) {
                pos++
                return true
            }
            return false
        }

        private fun matchStr(s: String): Boolean {
            if (input.startsWith(s, pos)) {
                pos += s.length
                return true
            }
            return false
        }

        private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
    }

    companion object {
        private val NIL_UUID: UUID = UUID(0L, 0L)
        private const val MAX_MACRO_EXPANSIONS: Int = 4_096
        private const val MAX_INCLUDE_EXPANSIONS: Int = 64
        private const val MIN_EXPANDED_CHARS: Long = 131_072L
        private const val MIN_OPTIMIZER_EXPANDED_CHARS: Long = 262_144L

        internal fun isIdentStart(c: Char): Boolean = c == '_' || c in 'a'..'z' || c in 'A'..'Z'
        internal fun isIdentPart(c: Char): Boolean = isIdentStart(c) || c in '0'..'9'
        private fun isValidIdentifier(s: String): Boolean = s.isNotEmpty() && isIdentStart(s[0]) && s.all(::isIdentPart)

        private fun extractFirstIdentifier(s: String): String? {
            val trimmed = s.trim()
            if (trimmed.isEmpty() || !isIdentStart(trimmed[0])) return null
            var i = 1
            while (i < trimmed.length && isIdentPart(trimmed[i])) i++
            return trimmed.substring(0, i)
        }

        internal fun findStringEnd(text: String, quoteStart: Int): Int {
            var i = quoteStart + 1
            while (i < text.length) {
                val c = text[i]
                if (c == '\\' && i + 1 < text.length) {
                    i += 2
                    continue
                }
                if (c == '"') return i + 1
                i++
            }
            return text.length
        }

        private fun stripComments(line: String): String {
            val out = StringBuilder(line.length)
            var i = 0
            while (i < line.length) {
                val c = line[i]
                if (c == '"') {
                    val end = findStringEnd(line, i)
                    out.append(line, i, end)
                    i = end
                    continue
                }
                if (c == '/' && i + 1 < line.length && line[i + 1] == '/') {
                    break
                }
                if (c == '/' && i + 1 < line.length && line[i + 1] == '*') {
                    val end = line.indexOf("*/", i + 2)
                    if (end < 0) break
                    out.append(' ')
                    i = end + 2
                    continue
                }
                out.append(c)
                i++
            }
            return out.toString()
        }

        private fun advanceBlockCommentState(line: String, startInBlockComment: Boolean): Boolean {
            var inComment = startInBlockComment
            var i = 0
            while (i < line.length) {
                if (inComment) {
                    val end = line.indexOf("*/", i)
                    if (end < 0) return true
                    i = end + 2
                    inComment = false
                } else {
                    val c = line[i]
                    if (c == '"') {
                        i = findStringEnd(line, i)
                        continue
                    }
                    if (c == '/' && i + 1 < line.length && line[i + 1] == '/') {
                        return false
                    }
                    if (c == '/' && i + 1 < line.length && line[i + 1] == '*') {
                        inComment = true
                        i += 2
                        continue
                    }
                    i++
                }
            }
            return inComment
        }

        private fun escapeLslString(value: String): String = buildString(value.length) {
            for (c in value) {
                when (c) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\t' -> append("\\t")
                    else -> append(c)
                }
            }
        }
    }
}
