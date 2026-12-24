package app.linkpoint.core

/**
 * Shared Kotlin lexical masker for static source scanners.
 *
 * Replaces line comments, nested block comments, triple-quoted strings, double-quoted strings,
 * and single-quoted character literals (including `'"'`, `'\"'`, `'\''`, and `'\\'`) with
 * spaces while preserving exact character offsets and `\n` line boundaries.
 */
internal object KotlinSourceMasking {

    fun maskCommentsAndStrings(
        source: String,
        preserveStringDelimiters: Boolean = false,
    ): String {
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
                    out.append(if (preserveStringDelimiters) "\"\"\"" else "   ")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append(if (preserveStringDelimiters) "\"\"\"" else "   ")
                            i += 3
                            break
                        }
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }

                c == '"' -> {
                    out.append(if (preserveStringDelimiters) '"' else ' ')
                    i++
                    while (i < n) {
                        val ch = source[i]
                        if (ch == '\\' && i + 1 < n) {
                            out.append("  ")
                            i += 2
                        } else if (ch == '"') {
                            out.append(if (preserveStringDelimiters) '"' else ' ')
                            i++
                            break
                        } else {
                            out.append(if (ch == '\n') '\n' else ' ')
                            i++
                        }
                    }
                }

                c == '\'' -> {
                    out.append(if (preserveStringDelimiters) '\'' else ' ')
                    i++
                    while (i < n) {
                        val ch = source[i]
                        if (ch == '\\' && i + 1 < n) {
                            out.append("  ")
                            i += 2
                        } else if (ch == '\'') {
                            out.append(if (preserveStringDelimiters) '\'' else ' ')
                            i++
                            break
                        } else if (ch == '\n') {
                            out.append('\n')
                            i++
                            break
                        } else {
                            out.append(' ')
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
