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
        "ElevatedButton" to "ThemedButton",
        "IconToggleButton" to "ThemedIconToggleButton or ThemedIconButton",
        "FilledIconButton" to "ThemedIconButton",
        "FilledTonalIconButton" to "ThemedIconButton",
        "OutlinedIconButton" to "ThemedIconButton",
        "FloatingActionButton" to "ThemedFloatingActionButton",
        "Checkbox" to "ThemedCheckbox or ThemedCheckboxRow",
        "TriStateCheckbox" to "ThemedCheckbox or Modifier.audioToggleable",
        "RadioButton" to "ThemedRadioButton or ThemedRadioRow",
        "FilterChip" to "ThemedFilterChip",
        "AssistChip" to "ThemedAssistChip",
        "InputChip" to "ThemedFilterChip or ThemedAssistChip",
        "SuggestionChip" to "ThemedAssistChip",
        "Slider" to "ThemedSlider or ThemedLabeledSlider",
        "RangeSlider" to "ThemedSlider or ThemedLabeledSlider",
        "DropdownMenu" to "ThemedDropdownMenu",
        "DropdownMenuItem" to "ThemedDropdownMenuItem",
        "ExposedDropdownMenuBox" to "ThemedExposedDropdownMenuBox or ThemedDropdownSelector",
        "ExposedDropdownMenu" to "ThemedExposedDropdownMenu",
        "Tab" to "ThemedTab or Modifier.audioSelectable",
        "SegmentedButton" to "ThemedFilterChip or ThemedButton",
        "AlertDialog" to "ThemedDialog",
        "BasicAlertDialog" to "ThemedDialog or ThemedAlertDialog",
        "ModalBottomSheet" to "ThemedBottomSheet",
        "NavigationBarItem" to "ThemedNavigationBarItem",
        "NavigationRailItem" to "ThemedNavigationRailItem",
        "NavigationDrawerItem" to "ThemedNavigationDrawerItem or Modifier.audioSelectable",
        RAW_POPUP_VIOLATION to "ThemedPopup or ThemedDropdownMenu",
        RAW_DIALOG_VIOLATION to "ThemedDialog",
        DIRECT_SKIN_SLIDER_VIOLATION to "ThemedSlider or ThemedLabeledSlider",
    )

    private val RAW_MODIFIER_REGEX = Regex("""\.(clickable|combinedClickable|selectable|toggleable)\s*[\(\{]""")
    private val GLANCE_CLICKABLE_IMPORT_REGEX = Regex(
        """^\s*import\s+androidx\.glance\.action\.clickable\b""",
        RegexOption.MULTILINE,
    )
    private val COMPOSE_CLICKABLE_IMPORT_REGEX = Regex(
        """^\s*import\s+androidx\.compose\.foundation\.(clickable|\*)""",
        RegexOption.MULTILINE,
    )
    private val RAW_CONTROL_REGEX = Regex(
        """(?<![A-Za-z0-9_])(${(setOf(RAW_SWITCH_VIOLATION) + RAW_CONTROL_GUIDANCE.keys).joinToString("|")})\s*\(""",
    )
    private val RAW_SURFACE_REGEX = Regex("""(?<![A-Za-z0-9_])Surface\s*\(""")
    private val RAW_CARD_REGEX = Regex("""(?<![A-Za-z0-9_])Card\s*\(""")
    private val TOP_LEVEL_ON_CLICK_REGEX = Regex("""(?<![A-Za-z0-9_])onClick\s*=""")

    fun resolveViewerRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer"),
            File("app/src/main/kotlin/app/linkpoint/viewer"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/kotlin/app/linkpoint/viewer from ${File(".").absolutePath}")
    }

    fun resolveUiRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/kotlin/app/linkpoint/viewer/ui from ${File(".").absolutePath}")
    }

    private fun isAllowedAudioPrimitiveFile(normalizedPath: String): Boolean = normalizedPath in ALLOWED_AUDIO_PRIMITIVE_FILES ||
        (normalizedPath.startsWith("ui/") && normalizedPath.removePrefix("ui/") in ALLOWED_AUDIO_PRIMITIVE_FILES)

    fun scanDirectory(root: File): List<Violation> {
        val violations = mutableListOf<Violation>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.relativeTo(root).path }
            .forEach { file ->
                val relativePath = file.relativeTo(root).path.replace('\\', '/')
                violations += scanSource(relativePath, file.readText())
            }
        return violations
    }

    fun scanSource(
        relativePath: String,
        source: String,
    ): List<Violation> {
        val normalizedPath = relativePath.replace('\\', '/')
        if (isAllowedAudioPrimitiveFile(normalizedPath)) {
            return emptyList()
        }
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val indexedViolations = mutableListOf<Pair<Int, Violation>>()
        val isGlanceOnlyClickable = GLANCE_CLICKABLE_IMPORT_REGEX.containsMatchIn(sanitized) &&
            !COMPOSE_CLICKABLE_IMPORT_REGEX.containsMatchIn(sanitized)

        for (match in RAW_MODIFIER_REGEX.findAll(sanitized)) {
            val modifierName = match.groupValues[1]
            if (modifierName == "clickable" && isGlanceOnlyClickable) continue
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

    private fun maskCommentsAndStrings(source: String): String = KotlinSourceMasking.maskCommentsAndStrings(source, preserveStringDelimiters = false)
}
