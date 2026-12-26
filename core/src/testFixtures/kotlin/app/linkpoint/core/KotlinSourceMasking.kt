package app.linkpoint.core

/**
 * Shared Kotlin lexical masker for static source scanners.
 *
 * Replaces line comments, nested block comments, triple-quoted strings (including trailing runs
 * of four or more quotes and nested `${...}` template expressions), double-quoted strings
 * (including nested `${...}` template expressions), and single-quoted character literals
 * (including `'"'`, `'\"'`, `'\''`, and `'\\'`) with spaces while preserving exact character
 * offsets and `\n` line boundaries.
 */
object KotlinSourceMasking {

    fun maskCommentsAndStrings(
        source: String,
        preserveStringDelimiters: Boolean = false,
    ): String = maskCommentsAndStrings(source, preserveStringDelimiters, onLineComment = null)

    /**
     * Reports actual source line comments while masking. Comments inside strings, string
     * templates and block comments are deliberately not surfaced to annotation consumers.
     */
    internal fun maskCommentsAndStrings(
        source: String,
        preserveStringDelimiters: Boolean,
        onLineComment: ((start: Int, endExclusive: Int) -> Unit)?,
    ): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            i = when {
                c == '/' && next == '/' -> {
                    val end = maskLineComment(source, i, out)
                    onLineComment?.invoke(i, end)
                    end
                }

                c == '/' && next == '*' -> maskBlockComment(source, i, out)

                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' ->
                    maskTripleQuotedString(source, i, out, preserveStringDelimiters)

                c == '"' -> maskDoubleQuotedString(source, i, out, preserveStringDelimiters)

                c == '\'' -> maskCharLiteral(source, i, out, preserveStringDelimiters)

                else -> {
                    out.append(c)
                    i + 1
                }
            }
        }
        return out.toString()
    }

    private fun maskLineComment(
        source: String,
        start: Int,
        out: StringBuilder,
    ): Int {
        val n = source.length
        out.append("  ")
        var i = start + 2
        while (i < n && source[i] != '\n') {
            out.append(' ')
            i++
        }
        return i
    }

    private fun maskBlockComment(
        source: String,
        start: Int,
        out: StringBuilder,
    ): Int {
        val n = source.length
        out.append("  ")
        var i = start + 2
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
        return i
    }

    private fun maskTripleQuotedString(
        source: String,
        start: Int,
        out: StringBuilder,
        preserveStringDelimiters: Boolean,
    ): Int {
        val n = source.length
        out.append(if (preserveStringDelimiters) "\"\"\"" else "   ")
        var i = start + 3
        while (i < n) {
            val ch = source[i]
            if (ch == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                var runEnd = i + 3
                while (runEnd < n && source[runEnd] == '"') {
                    runEnd++
                }
                val contentQuotes = (runEnd - i) - 3
                repeat(contentQuotes) { out.append(' ') }
                out.append(if (preserveStringDelimiters) "\"\"\"" else "   ")
                return runEnd
            } else if (ch == '$' && i + 1 < n && source[i + 1] == '{') {
                out.append("  ")
                i = maskTemplateExpression(source, i + 2, out)
            } else {
                out.append(if (ch == '\n') '\n' else ' ')
                i++
            }
        }
        return i
    }

    private fun maskDoubleQuotedString(
        source: String,
        start: Int,
        out: StringBuilder,
        preserveStringDelimiters: Boolean,
    ): Int {
        val n = source.length
        out.append(if (preserveStringDelimiters) '"' else ' ')
        var i = start + 1
        while (i < n) {
            val ch = source[i]
            if (ch == '\\' && i + 1 < n) {
                out.append(' ')
                out.append(if (source[i + 1] == '\n') '\n' else ' ')
                i += 2
            } else if (ch == '$' && i + 1 < n && source[i + 1] == '{') {
                out.append("  ")
                i = maskTemplateExpression(source, i + 2, out)
            } else if (ch == '"') {
                out.append(if (preserveStringDelimiters) '"' else ' ')
                return i + 1
            } else {
                out.append(if (ch == '\n') '\n' else ' ')
                i++
            }
        }
        return i
    }

    private fun maskTemplateExpression(
        source: String,
        start: Int,
        out: StringBuilder,
    ): Int {
        val n = source.length
        var i = start
        var braceDepth = 1
        while (i < n && braceDepth > 0) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            i = when {
                c == '/' && next == '/' -> maskLineComment(source, i, out)

                c == '/' && next == '*' -> maskBlockComment(source, i, out)

                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' ->
                    maskTripleQuotedString(source, i, out, preserveStringDelimiters = false)

                c == '"' -> maskDoubleQuotedString(source, i, out, preserveStringDelimiters = false)

                c == '\'' -> maskCharLiteral(source, i, out, preserveStringDelimiters = false)

                c == '{' -> {
                    braceDepth++
                    out.append(' ')
                    i + 1
                }

                c == '}' -> {
                    braceDepth--
                    out.append(' ')
                    i + 1
                }

                c == '\n' -> {
                    out.append('\n')
                    i + 1
                }

                else -> {
                    out.append(' ')
                    i + 1
                }
            }
        }
        return i
    }

    private fun maskCharLiteral(
        source: String,
        start: Int,
        out: StringBuilder,
        preserveStringDelimiters: Boolean,
    ): Int {
        val n = source.length
        out.append(if (preserveStringDelimiters) '\'' else ' ')
        var i = start + 1
        while (i < n) {
            val ch = source[i]
            if (ch == '\\' && i + 1 < n) {
                out.append(' ')
                out.append(if (source[i + 1] == '\n') '\n' else ' ')
                i += 2
            } else if (ch == '\'') {
                out.append(if (preserveStringDelimiters) '\'' else ' ')
                return i + 1
            } else if (ch == '\n') {
                out.append('\n')
                return i + 1
            } else {
                out.append(' ')
                i++
            }
        }
        return i
    }
}
