package app.linkpoint.core

import java.io.File

/**
 * Static scanner enforcing zero raw Compose `.clickable`, `.combinedClickable`, `.selectable`,
 * and `.toggleable` modifiers, raw Material 3 interactive controls (`Switch`, `Button`,
 * `IconButton`, `FilledTonalButton`, `OutlinedButton`, `TextButton`, `FloatingActionButton`,
 * `Checkbox`, `RadioButton`, `FilterChip`, `AssistChip`, `Slider`, `DropdownMenu`,
 * `DropdownMenuItem`, `AlertDialog`, `ModalBottomSheet`, `NavigationBarItem`,
 * `NavigationRailItem`), clickable `Surface(onClick = ...)` / `Card(onClick = ...)`, raw
 * `Popup` / `Dialog`, and direct `SkinSlider` calls across
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/` outside the allowlisted audio primitive files.
 *
 * Interactive controls in screen and component code must route through `Modifier.audioClickable`,
 * `Modifier.audioCombinedClickable`, `Modifier.audioSelectable`, `Modifier.audioToggleable`,
 * or shared themed primitives (`ThemedButton`, `ThemedIconButton`, `ThemedSwitch`,
 * `ThemedCheckbox`, `ThemedSlider`, `ThemedPopup`, `ThemedDialog`, `ThemedBottomSheet`,
 * `ThemedDropdownMenu`, `ThemedNavigationBarItem`, `ThemedNavigationRailItem`, etc.) so every
 * tap, selection, toggle, slider detent, and overlay transition emits consistent semantic UI
 * interaction audio.
 */
object UiInteractionAudioScanner {

    val ALLOWED_AUDIO_PRIMITIVE_FILES: Set<String> = setOf(
        "components/LinkpointUiAudio.kt",
        "components/AccessibleControls.kt",
        "components/ThemedControls.kt",
        "components/ThemedDialog.kt",
        "components/ThemedBottomSheet.kt",
        "components/AccessibleModalOverlayHost.kt",
        "components/SkinNativeControls.kt",
    )

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val modifierName: String,
        val line: String,
    ) {
        override fun toString(): String = when (modifierName) {
            RAW_SWITCH_VIOLATION ->
                "$filePath:$lineNumber: raw Material 3 Switch(...) bypasses Linkpoint UI interaction audio. " +
                    "Use ThemedSwitch or ThemedSwitchRow -> ${line.trim()}"

            CLICKABLE_SURFACE_VIOLATION ->
                "$filePath:$lineNumber: clickable Material 3 Surface(onClick = ...) bypasses Linkpoint UI interaction audio. " +
                    "Use a non-clickable Surface with Modifier.audioClickable/Modifier.audioSelectable " +
                    "or ThemedClickableSurface -> ${line.trim()}"

            CLICKABLE_CARD_VIOLATION ->
                "$filePath:$lineNumber: clickable Material 3 Card(onClick = ...) bypasses Linkpoint UI interaction audio. " +
                    "Use a non-clickable ThemedCard with Modifier.audioClickable/Modifier.audioSelectable " +
                    "or ThemedClickableCard -> ${line.trim()}"

            in RAW_CONTROL_GUIDANCE ->
                "$filePath:$lineNumber: raw $modifierName(...) bypasses Linkpoint UI interaction audio. " +
                    "Use ${RAW_CONTROL_GUIDANCE.getValue(modifierName)} -> ${line.trim()}"

            else ->
                "$filePath:$lineNumber: raw .$modifierName(...) bypasses Linkpoint UI interaction audio. " +
                    "Use Modifier.audio${modifierName.replaceFirstChar { it.uppercaseChar() }} " +
                    "or a shared Themed* control -> ${line.trim()}"
        }
    }

    const val RAW_SWITCH_VIOLATION = "Switch"
    const val CLICKABLE_SURFACE_VIOLATION = "Surface(onClick)"
    const val CLICKABLE_CARD_VIOLATION = "Card(onClick)"
    const val RAW_POPUP_VIOLATION = "Popup"
    const val RAW_DIALOG_VIOLATION = "Dialog"
    const val DIRECT_SKIN_SLIDER_VIOLATION = "SkinSlider"

    val RAW_CONTROL_GUIDANCE: Map<String, String> = mapOf(
        "Button" to "ThemedButton",
        "IconButton" to "ThemedIconButton",
        "FilledTonalButton" to "ThemedButton",
        "OutlinedButton" to "ThemedButton(variant = ThemedButtonVariant.OUTLINED)",
        "TextButton" to "ThemedButton(variant = ThemedButtonVariant.TEXT)",
        "FloatingActionButton" to "ThemedFloatingActionButton",
        "Checkbox" to "ThemedCheckbox or ThemedCheckboxRow",
        "RadioButton" to "ThemedRadioButton or ThemedRadioRow",
        "FilterChip" to "ThemedFilterChip",
        "AssistChip" to "ThemedAssistChip",
        "Slider" to "ThemedSlider or ThemedLabeledSlider",
        "DropdownMenu" to "ThemedDropdownMenu",
        "DropdownMenuItem" to "ThemedDropdownMenuItem",
        "AlertDialog" to "ThemedDialog",
        "ModalBottomSheet" to "ThemedBottomSheet",
        "NavigationBarItem" to "ThemedNavigationBarItem",
        "NavigationRailItem" to "ThemedNavigationRailItem",
        RAW_POPUP_VIOLATION to "ThemedPopup or ThemedDropdownMenu",
        RAW_DIALOG_VIOLATION to "ThemedDialog",
        DIRECT_SKIN_SLIDER_VIOLATION to "ThemedSlider or ThemedLabeledSlider",
    )

    private val RAW_MODIFIER_REGEX = Regex("""\.(clickable|combinedClickable|selectable|toggleable)\s*[\(\{]""")
    private val RAW_CONTROL_REGEX = Regex(
        """(?<![A-Za-z0-9_])(${(setOf(RAW_SWITCH_VIOLATION) + RAW_CONTROL_GUIDANCE.keys).joinToString("|")})\s*\(""",
    )
    private val RAW_SURFACE_REGEX = Regex("""(?<![A-Za-z0-9_])Surface\s*\(""")
    private val RAW_CARD_REGEX = Regex("""(?<![A-Za-z0-9_])Card\s*\(""")
    private val TOP_LEVEL_ON_CLICK_REGEX = Regex("""(?<![A-Za-z0-9_])onClick\s*=""")

    fun resolveUiRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/kotlin/app/linkpoint/viewer/ui from ${File(".").absolutePath}")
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
        if (normalizedPath in ALLOWED_AUDIO_PRIMITIVE_FILES) {
            return emptyList()
        }
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val indexedViolations = mutableListOf<Pair<Int, Violation>>()

        for (match in RAW_MODIFIER_REGEX.findAll(sanitized)) {
            val modifierName = match.groupValues[1]
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = modifierName,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        for (match in RAW_CONTROL_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            val controlName = match.groupValues[1]
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = controlName,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        for (match in RAW_SURFACE_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            val openParenIndex = match.range.last
            val topLevelArgs = extractTopLevelArguments(sanitized, openParenIndex) ?: continue
            if (TOP_LEVEL_ON_CLICK_REGEX.containsMatchIn(topLevelArgs)) {
                val lineNumber = countNewlinesBefore(source, match.range.first) + 1
                indexedViolations += match.range.first to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = CLICKABLE_SURFACE_VIOLATION,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                )
            }
        }

        for (match in RAW_CARD_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            val openParenIndex = match.range.last
            val topLevelArgs = extractTopLevelArguments(sanitized, openParenIndex) ?: continue
            if (TOP_LEVEL_ON_CLICK_REGEX.containsMatchIn(topLevelArgs)) {
                val lineNumber = countNewlinesBefore(source, match.range.first) + 1
                indexedViolations += match.range.first to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = CLICKABLE_CARD_VIOLATION,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                )
            }
        }

        return indexedViolations.sortedBy { it.first }.map { it.second }
    }

    private fun isDeclarationKeywordBefore(
        sanitized: String,
        startIndex: Int,
    ): Boolean {
        var i = startIndex - 1
        while (i >= 0 && sanitized[i].isWhitespace()) {
            i--
        }
        if (i < 0 || (!sanitized[i].isLetterOrDigit() && sanitized[i] != '_')) {
            return false
        }
        val end = i + 1
        while (i >= 0 && (sanitized[i].isLetterOrDigit() || sanitized[i] == '_')) {
            i--
        }
        val prevWord = sanitized.substring(i + 1, end)
        return prevWord == "fun" || prevWord == "class"
    }

    private fun extractTopLevelArguments(
        sanitized: String,
        openParenIndex: Int,
    ): String? {
        if (openParenIndex !in sanitized.indices || sanitized[openParenIndex] != '(') {
            return null
        }
        val out = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var i = openParenIndex
        while (i < sanitized.length) {
            when (val ch = sanitized[i]) {
                '(' -> {
                    parenDepth++
                    if (parenDepth > 1) out.append(' ')
                }

                ')' -> {
                    parenDepth--
                    if (parenDepth == 0) {
                        return out.toString()
                    }
                    out.append(' ')
                }

                '{' -> {
                    braceDepth++
                    out.append(' ')
                }

                '}' -> {
                    if (braceDepth > 0) braceDepth--
                    out.append(' ')
                }

                else -> {
                    if (parenDepth == 1 && braceDepth == 0) {
                        out.append(ch)
                    } else {
                        out.append(' ')
                    }
                }
            }
            i++
        }
        return out.toString()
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
                    out.append("   ")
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

                c == '"' -> {
                    out.append(' ')
                    i++
                    while (i < n) {
                        val ch = source[i]
                        if (ch == '\\' && i + 1 < n) {
                            out.append("  ")
                            i += 2
                        } else if (ch == '"') {
                            out.append(' ')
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
