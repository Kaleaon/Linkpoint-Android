package app.linkpoint.core

import java.io.File

/**
 * Static accessibility scanner verifying that every `Modifier.audioCombinedClickable` call site
 * under `app/src/main/kotlin/app/linkpoint/viewer/ui/` explicitly supplies:
 * 1. A non-null `role = ...` parameter.
 * 2. A non-null `onClickLabel = ...` parameter.
 * 3. A non-null `onLongClickLabel = ...` parameter whenever `onLongClick = ...` is provided and
 *    is not literally `null`.
 */
object ClickableSemanticsScanner {

    val EXEMPT_FILES: Set<String> = setOf(
        "components/LinkpointUiAudio.kt",
    )

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val reason: String,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: $reason -> ${line.trim()}"
    }

    private val AUDIO_COMBINED_CLICKABLE_REGEX = Regex("""\.audioCombinedClickable\s*\(""")
    private val ROLE_ARG_REGEX = Regex("""\brole\s*=\s*([^\n,]+)""")
    private val ON_CLICK_LABEL_ARG_REGEX = Regex("""\bonClickLabel\s*=\s*([^\n,]+)""")
    private val ON_LONG_CLICK_ARG_REGEX = Regex("""\bonLongClick\s*=\s*([^\n,]+)""")
    private val ON_LONG_CLICK_LABEL_ARG_REGEX = Regex("""\bonLongClickLabel\s*=\s*([^\n,]+)""")

    fun resolveUiRoot(): File = UiInteractionAudioScanner.resolveUiRoot()

    fun scanDirectory(uiRoot: File): List<Violation> {
        val violations = mutableListOf<Violation>()
        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.relativeTo(uiRoot).path }
            .forEach { file ->
                val relativePath = file.relativeTo(uiRoot).path.replace('\\', '/')
                violations += scanSource(relativePath, file.readText())
            }
        return violations
    }

    fun scanSource(
        relativePath: String,
        source: String,
    ): List<Violation> {
        val normalizedPath = relativePath.replace('\\', '/')
        if (normalizedPath in EXEMPT_FILES) {
            return emptyList()
        }
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val violations = mutableListOf<Violation>()

        for (match in AUDIO_COMBINED_CLICKABLE_REGEX.findAll(sanitized)) {
            val openParenIndex = match.range.last
            val argsSlice = extractBalancedParentheses(sanitized, openParenIndex)
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }

            val roleMatch = ROLE_ARG_REGEX.find(argsSlice)
            if (roleMatch == null || roleMatch.groupValues[1].trim() == "null") {
                violations += Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    reason = "audioCombinedClickable must specify an explicit non-null role (e.g. role = Role.Button)",
                    line = rawLine,
                )
            }

            val onClickLabelMatch = ON_CLICK_LABEL_ARG_REGEX.find(argsSlice)
            if (onClickLabelMatch == null || onClickLabelMatch.groupValues[1].trim() == "null") {
                violations += Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    reason = "audioCombinedClickable must specify an explicit non-null onClickLabel",
                    line = rawLine,
                )
            }

            val onLongClickMatch = ON_LONG_CLICK_ARG_REGEX.find(argsSlice)
            val hasNonNullLongClick = onLongClickMatch != null && onLongClickMatch.groupValues[1].trim() != "null"
            if (hasNonNullLongClick) {
                val onLongClickLabelMatch = ON_LONG_CLICK_LABEL_ARG_REGEX.find(argsSlice)
                if (onLongClickLabelMatch == null || onLongClickLabelMatch.groupValues[1].trim() == "null") {
                    violations += Violation(
                        filePath = normalizedPath,
                        lineNumber = lineNumber,
                        reason = "audioCombinedClickable with non-null onLongClick must specify a non-null onLongClickLabel",
                        line = rawLine,
                    )
                }
            }
        }
        return violations
    }

    private fun extractBalancedParentheses(
        source: String,
        openParenIndex: Int,
    ): String {
        if (openParenIndex !in source.indices || source[openParenIndex] != '(') {
            return ""
        }
        var depth = 0
        var i = openParenIndex
        while (i < source.length) {
            when (source[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) {
                        return source.substring(openParenIndex + 1, i)
                    }
                }
            }
            i++
        }
        return source.substring(openParenIndex + 1)
    }

    private fun countNewlinesBefore(
        source: String,
        index: Int,
    ): Int {
        var count = 0
        for (i in 0 until index.coerceAtMost(source.length)) {
            if (source[i] == '\n') count++
        }
        return count
    }

    private fun maskCommentsAndStrings(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                c == '/' && next == '/' -> {
                    out.append("  ")
                    i += 2
                    while (i < n && source[i] != '\n') {
                        out.append(' ')
                        i++
                    }
                }

                c == '/' && next == '*' -> {
                    out.append("  ")
                    i += 2
                    var depth = 1
                    while (i < n && depth > 0) {
                        when {
                            source[i] == '/' && i + 1 < n && source[i + 1] == '*' -> {
                                depth++
                                out.append("  ")
                                i += 2
                            }

                            source[i] == '*' && i + 1 < n && source[i + 1] == '/' -> {
                                depth--
                                out.append("  ")
                                i += 2
                            }

                            source[i] == '\n' -> {
                                out.append('\n')
                                i++
                            }

                            else -> {
                                out.append(' ')
                                i++
                            }
                        }
                    }
                }

                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("\"\"\"")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append("\"\"\"")
                            i += 3
                            break
                        }
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }

                c == '"' -> {
                    out.append('"')
                    i++
                    while (i < n) {
                        val ch = source[i]
                        if (ch == '\\' && i + 1 < n) {
                            out.append("  ")
                            i += 2
                        } else if (ch == '"') {
                            out.append('"')
                            i++
                            break
                        } else {
                            out.append(if (ch == '\n') '\n' else ' ')
                            i++
                        }
                    }
                }

                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }
}
