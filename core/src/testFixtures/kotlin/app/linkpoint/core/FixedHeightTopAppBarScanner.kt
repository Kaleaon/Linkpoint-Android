package app.linkpoint.core

import java.io.File

/**
 * Static scanner preventing `:app` production code from introducing bare Material 3
 * `TopAppBar(` calls.
 *
 * Material 3's `TopAppBar` locks `expandedHeight` to 64dp by default, which clips stacked
 * title + subtitle headers vertically at 2.0x accessibility font scale. Use the adaptive
 * `ShellHeaderRow` instead so headers grow vertically to fit scaled text.
 */
object FixedHeightTopAppBarScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: bare TopAppBar( call locks height to 64dp and clips scaled headers. " +
            "Use adaptive ShellHeaderRow instead -> ${line.trim()}"
    }

    private val TOP_APP_BAR_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])TopAppBar\s*\(""")
    private val FUN_DECL_PREFIX_REGEX = Regex("""\bfun\s+$""")

    fun resolveAppMainRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin"),
            File("app/src/main/kotlin"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/kotlin from ${File(".").absolutePath}")
    }

    fun scanDirectory(mainRoot: File): List<Violation> {
        val violations = mutableListOf<Violation>()
        mainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { file ->
                val relativePath = file.relativeTo(mainRoot).path.replace('\\', '/')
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

        for (match in TOP_APP_BAR_CALL_REGEX.findAll(sanitized)) {
            val prefixStart = (match.range.first - 16).coerceAtLeast(0)
            val prefix = sanitized.substring(prefixStart, match.range.first)
            if (FUN_DECL_PREFIX_REGEX.containsMatchIn(prefix)) {
                continue
            }
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
            violations += Violation(
                filePath = filePath,
                lineNumber = lineNumber,
                line = rawLine,
            )
        }
        return violations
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
