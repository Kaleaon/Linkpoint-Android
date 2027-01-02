package app.linkpoint.core

import java.io.File

/**
 * Static scanner preventing production code from calling `ThemedTextField(...)` with `isError =`
 * without supplying programmatic error semantics via `errorMessage =` or `linkpointFieldError`.
 *
 * Passing `isError = true` alone only changes the visual border color and omits
 * `SemanticsProperties.Error` and live-region announcements for TalkBack users
 * (WCAG 2.2 SC 3.3.1, SC 4.1.2, SC 4.1.3).
 */
object ThemedTextFieldErrorMessageScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: ThemedTextField sets isError without errorMessage or linkpointFieldError -> ${line.trim()}"
    }

    private val THEMED_TEXT_FIELD_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])ThemedTextField\s*\(""")
    private val FUN_DECL_PREFIX_REGEX = Regex("""\bfun\s+$""")
    private val IS_ERROR_ARG_REGEX = Regex("""\bisError\s*=""")
    private val ERROR_MESSAGE_ARG_REGEX = Regex("""\berrorMessage\s*=""")
    private val FIELD_ERROR_MODIFIER_REGEX = Regex("""\blinkpointFieldError\b""")

    fun resolveMainKotlinRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)

    fun scanDirectories(mainRoots: List<File> = resolveMainKotlinRoots()): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(mainRoots)) {
            violations += scanSource(relativePath, file.readText())
        }
        return violations
    }

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val violations = mutableListOf<Violation>()

        for (match in THEMED_TEXT_FIELD_CALL_REGEX.findAll(sanitized)) {
            val prefixStart = (match.range.first - 16).coerceAtLeast(0)
            val prefix = sanitized.substring(prefixStart, match.range.first)
            if (FUN_DECL_PREFIX_REGEX.containsMatchIn(prefix)) {
                continue
            }
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingParen(sanitized, openParenIdx)
            val callBody = sanitized.substring(openParenIdx, closeParenIdx + 1)
            if (
                IS_ERROR_ARG_REGEX.containsMatchIn(callBody) &&
                !ERROR_MESSAGE_ARG_REGEX.containsMatchIn(callBody) &&
                !FIELD_ERROR_MODIFIER_REGEX.containsMatchIn(callBody)
            ) {
                val lineNumber = countNewlinesBefore(source, match.range.first) + 1
                val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
                violations += Violation(
                    filePath = filePath,
                    lineNumber = lineNumber,
                    line = rawLine,
                )
            }
        }
        return violations
    }

    private fun findMatchingParen(
        text: String,
        openParenIndex: Int,
    ): Int {
        var depth = 0
        for (i in openParenIndex until text.length) {
            when (text[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) {
                        return i
                    }
                }
            }
        }
        return text.lastIndex
    }

    private fun maskCommentsAndStrings(source: String): String {
        val out = StringBuilder(source.length)
        val n = source.length
        var i = 0
        while (i < n) {
            val ch = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                ch == '/' && next == '/' -> {
                    while (i < n && source[i] != '\n') {
                        out.append(' ')
                        i++
                    }
                }

                ch == '/' && next == '*' -> {
                    var depth = 1
                    out.append("  ")
                    i += 2
                    while (i < n && depth > 0) {
                        val cur = source[i]
                        val nxt = if (i + 1 < n) source[i + 1] else '\u0000'
                        when {
                            cur == '/' && nxt == '*' -> {
                                depth++
                                out.append("  ")
                                i += 2
                            }

                            cur == '*' && nxt == '/' -> {
                                depth--
                                out.append("  ")
                                i += 2
                            }

                            else -> {
                                out.append(if (cur == '\n') '\n' else ' ')
                                i++
                            }
                        }
                    }
                }

                ch == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("S  ")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append("   ")
                            i += 3
                            break
                        }
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }

                ch == '"' -> {
                    out.append('S')
                    i++
                    while (i < n) {
                        val cur = source[i]
                        if (cur == '\\' && i + 1 < n) {
                            out.append(' ')
                            out.append(if (source[i + 1] == '\n') '\n' else ' ')
                            i += 2
                        } else if (cur == '"') {
                            out.append(' ')
                            i++
                            break
                        } else {
                            out.append(if (cur == '\n') '\n' else ' ')
                            i++
                        }
                    }
                }

                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun countNewlinesBefore(
        text: String,
        offset: Int,
    ): Int {
        var newlines = 0
        for (i in 0 until offset.coerceAtMost(text.length)) {
            if (text[i] == '\n') newlines++
        }
        return newlines
    }
}
