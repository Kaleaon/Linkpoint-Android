package app.linkpoint.core

import java.io.File

/**
 * Static accessibility scanner verifying that every `Modifier.audioCombinedClickable` call site
 * under `app/src/main/kotlin/app/linkpoint/viewer/ui/` explicitly supplies:
 * 1. A non-null `role = ...` parameter.
 * 2. A non-null `onClickLabel = ...` parameter.
 * 3. A non-null `onLongClickLabel = ...` parameter whenever `onLongClick = ...` is provided and
 *    is not literally `null`.
 * 4. Whenever `onLongClick` is non-null, either `enableLongClickKeypadShortcut` /
 *    `keypadLongClickShortcutEnabled` remains enabled (omitted or literally `true`) or the call
 *    site explicitly declares a focusable companion control via a
 *    `// focusable-companion-control: <control>` or `// keypad-companion-control: <description>`
 *    comment on or immediately above the call.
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
    private val ENABLE_KEYPAD_SHORTCUT_ARG_REGEX = Regex("""\benableLongClickKeypadShortcut\s*=\s*([^\n,]+)""")
    private val COMPANION_CONTROL_MARKER_REGEX = Regex("""//\s*focusable-companion-control:\s*\S+""")
    private val KEYPAD_SHORTCUT_ENABLED_ARG_REGEX = Regex("""\bkeypadLongClickShortcutEnabled\s*=\s*([^\n,]+)""")
    private val KEYPAD_COMPANION_CONTROL_COMMENT_REGEX = Regex("""//\s*keypad-companion-control:\s*\S+""")

    fun resolveUiRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveUiDirs(repoRoot)

    fun resolveUiRoot(): File = resolveUiRoots().first()

    fun scanDirectories(uiRoots: List<File> = resolveUiRoots()): List<Violation> {
        val violations = mutableListOf<Violation>()
        val seenPaths = HashSet<String>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(uiRoots)) {
            seenPaths += relativePath
            violations += scanSource(relativePath, file.readText())
        }
        for (exemptFile in EXEMPT_FILES.sorted()) {
            if (exemptFile !in seenPaths) {
                violations += Violation(
                    filePath = exemptFile,
                    lineNumber = 1,
                    reason = "stale EXEMPT_FILES entry (file not found in manifest ui_kotlin_source_roots)",
                    line = exemptFile,
                )
            }
        }
        return violations
    }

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

                val enableKeypadShortcutMatch = ENABLE_KEYPAD_SHORTCUT_ARG_REGEX.find(argsSlice)
                val disablesKeypadShortcut = enableKeypadShortcutMatch != null && enableKeypadShortcutMatch.groupValues[1].trim() != "true"
                if (disablesKeypadShortcut) {
                    val callEndIndex = (openParenIndex + 1 + argsSlice.length).coerceAtMost(source.length)
                    val endLineNumber = countNewlinesBefore(source, callEndIndex) + 1
                    val searchStartLine = (lineNumber - 4).coerceAtLeast(1)
                    val hasCompanionDeclaration = (searchStartLine..endLineNumber).any { candidateLine ->
                        COMPANION_CONTROL_MARKER_REGEX.containsMatchIn(rawLines.getOrElse(candidateLine - 1) { "" })
                    }
                    if (!hasCompanionDeclaration) {
                        violations += Violation(
                            filePath = normalizedPath,
                            lineNumber = lineNumber,
                            reason = "audioCombinedClickable with non-null onLongClick disables enableLongClickKeypadShortcut " +
                                "without declaring an explicit focusable companion control " +
                                "(add '// focusable-companion-control: <control>' or keep enableLongClickKeypadShortcut = true)",
                            line = rawLine,
                        )
                    }
                }

                val keypadShortcutMatch = KEYPAD_SHORTCUT_ENABLED_ARG_REGEX.find(argsSlice)
                val keypadShortcutDisabledOrConditional =
                    keypadShortcutMatch != null && keypadShortcutMatch.groupValues[1].trim() != "true"
                if (keypadShortcutDisabledOrConditional && !hasCompanionControlDeclaration(rawLines, lineNumber)) {
                    violations += Violation(
                        filePath = normalizedPath,
                        lineNumber = lineNumber,
                        reason = "audioCombinedClickable with non-null onLongClick and keypadLongClickShortcutEnabled != true " +
                            "must declare an explicit focusable companion control via `// keypad-companion-control: <description>`",
                        line = rawLine,
                    )
                }
            }
        }
        return violations
    }

    private fun hasCompanionControlDeclaration(
        rawLines: List<String>,
        callLineNumber: Int,
    ): Boolean {
        val startIdx = (callLineNumber - 4).coerceAtLeast(0)
        val endIdx = (callLineNumber - 1).coerceAtMost(rawLines.lastIndex)
        for (idx in startIdx..endIdx) {
            if (KEYPAD_COMPANION_CONTROL_COMMENT_REGEX.containsMatchIn(rawLines[idx])) {
                return true
            }
        }
        return false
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

    private fun maskCommentsAndStrings(source: String): String = KotlinSourceMasking.maskCommentsAndStrings(source, preserveStringDelimiters = true)
}
