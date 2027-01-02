package app.linkpoint.core

import java.io.File

/**
 * Static scanner enforcing zero raw Compose `.clickable`, `.combinedClickable`, `.selectable`,
 * and `.toggleable` modifiers, raw Material 3 interactive controls (`Switch`, `Button`,
 * `IconButton`, `FilledTonalButton`, `OutlinedButton`, `TextButton`, `FloatingActionButton`,
 * `SmallFloatingActionButton`, `LargeFloatingActionButton`, `ExtendedFloatingActionButton`,
 * `FilledIconToggleButton`, `FilledTonalIconToggleButton`, `OutlinedIconToggleButton`,
 * `Checkbox`, `RadioButton`, `FilterChip`, `ElevatedFilterChip`, `AssistChip`,
 * `ElevatedAssistChip`, `SuggestionChip`, `ElevatedSuggestionChip`, `LeadingIconTab`, `Slider`,
 * `DropdownMenu`, `DropdownMenuItem`, `AlertDialog`, `ModalBottomSheet`, `NavigationBarItem`,
 * `NavigationRailItem`), interactive `Surface(onClick = ...)` / `Surface(onCheckedChange = ...)` /
 * `Card`/`ElevatedCard`/`OutlinedCard(onClick = ...)`, raw `Popup` / `Dialog`, direct
 * `SkinSlider` calls, unannotated silent `detectTapGestures` / `.onKeyEvent` / `.onPreviewKeyEvent`
 * blocks or handler references, unaudited raw `BackHandler` / `PredictiveBackHandler` calls,
 * unaudited `playInteractionSound = false` / `sound = null` wrapper opt-outs,
 * and `detectTapGestures` chained with `.audioClickable` across
 * `app/src/main/kotlin/app/linkpoint/viewer/` and `wear/src/main/kotlin/app/linkpoint/wear/ui/`.
 *
 * Inside designated audio primitive files, raw underlying Compose calls must carry a narrow
 * line-scoped `// ui-audio-primitive: <reason>` marker on the call line or immediately preceding
 * line rather than exempting entire files. Reviewed silent gesture/key handlers may carry a
 * line-scoped `// ui-audio-quiet: <reason>` marker.
 */
object UiInteractionAudioScanner {

    val ALLOWED_AUDIO_PRIMITIVE_FILES: Set<String> = setOf(
        "components/LinkpointUiAudio.kt",
        "components/AccessibleFocusAndTextField.kt",
        "components/AccessibleToggleAndMenuControls.kt",
        "components/AccessiblePrecisionSliders.kt",
        "components/ThemedControls.kt",
        "components/ThemedSelectionControls.kt",
        "components/ThemedCardsAndClickableSurfaces.kt",
        "components/ThemedDialogsAndMenus.kt",
        "components/ThemedDialog.kt",
        "components/ThemedBottomSheet.kt",
        "components/ThemedHudChip.kt",
        "components/AccessibleModalOverlayHost.kt",
        "components/SkinSliderControl.kt",
    )

    val ALLOWED_WEAR_AUDIO_PRIMITIVE_FILES: Set<String> = setOf(
        "WearUiAudio.kt",
    )

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val modifierName: String,
        val line: String,
        val isWear: Boolean = false,
    ) {
        override fun toString(): String = when {
            modifierName == RAW_SWITCH_VIOLATION ->
                "$filePath:$lineNumber: raw Material 3 Switch(...) bypasses Linkpoint UI interaction audio. " +
                    "Use ThemedSwitch or ThemedSwitchRow -> ${line.trim()}"

            modifierName == CLICKABLE_SURFACE_VIOLATION ->
                "$filePath:$lineNumber: clickable Material 3 Surface(onClick = ...) bypasses Linkpoint UI interaction audio. " +
                    "Use a non-clickable Surface with Modifier.audioClickable/Modifier.audioSelectable " +
                    "or ThemedClickableSurface -> ${line.trim()}"

            modifierName == TOGGLEABLE_SURFACE_VIOLATION ->
                "$filePath:$lineNumber: toggleable Material 3 Surface(onCheckedChange = ...) bypasses Linkpoint UI interaction audio. " +
                    "Use a non-toggleable Surface with Modifier.audioToggleable " +
                    "or ThemedSwitch/ThemedCheckbox -> ${line.trim()}"

            modifierName == CLICKABLE_CARD_VIOLATION ->
                "$filePath:$lineNumber: clickable Material 3 Card(onClick = ...) bypasses Linkpoint UI interaction audio. " +
                    "Use a non-clickable ThemedCard with Modifier.audioClickable/Modifier.audioSelectable " +
                    "or ThemedClickableCard -> ${line.trim()}"

            modifierName == CLICKABLE_ELEVATED_CARD_VIOLATION ->
                "$filePath:$lineNumber: clickable Material 3 ElevatedCard(onClick = ...) bypasses Linkpoint UI interaction audio. " +
                    "Use a non-clickable ThemedCard with Modifier.audioClickable/Modifier.audioSelectable " +
                    "or ThemedClickableCard -> ${line.trim()}"

            modifierName == CLICKABLE_OUTLINED_CARD_VIOLATION ->
                "$filePath:$lineNumber: clickable Material 3 OutlinedCard(onClick = ...) bypasses Linkpoint UI interaction audio. " +
                    "Use a non-clickable ThemedCard with Modifier.audioClickable/Modifier.audioSelectable " +
                    "or ThemedClickableCard -> ${line.trim()}"

            modifierName == SILENT_TAP_GESTURE_VIOLATION ->
                "$filePath:$lineNumber: detectTapGestures block does not dispatch UI interaction audio. " +
                    "Dispatch LocalUiAudioFeedback/LinkpointUiAudio or add a reviewed `// ui-audio-quiet: <reason>` marker -> ${line.trim()}"

            modifierName == SILENT_KEY_EVENT_VIOLATION ->
                "$filePath:$lineNumber: .onKeyEvent/.onPreviewKeyEvent handler does not dispatch UI interaction audio. " +
                    "Dispatch LocalUiAudioFeedback/LinkpointUiAudio or add a reviewed `// ui-audio-quiet: <reason>` marker -> ${line.trim()}"

            modifierName == DOUBLE_FIRING_GESTURE_VIOLATION ->
                "$filePath:$lineNumber: detectTapGestures is chained with .audioClickable/.audioCombinedClickable on the same Modifier chain, " +
                    "causing tap interception or duplicate audio cues. Dispatch audio once in detectTapGestures and expose accessibility via Modifier.semantics -> ${line.trim()}"

            modifierName == CLICKABLE_WEAR_TITLE_CARD_VIOLATION ->
                "$filePath:$lineNumber: clickable Wear TitleCard(onClick = ...) bypasses Wear UI interaction audio. " +
                    "Use WearAudioTitleCard or set enabled = false for display-only cards -> ${line.trim()}"

            modifierName == CLICKABLE_WEAR_CARD_VIOLATION ->
                "$filePath:$lineNumber: clickable Wear Card(onClick = ...) bypasses Wear UI interaction audio. " +
                    "Use WearAudioTitleCard or set enabled = false for display-only cards -> ${line.trim()}"

            modifierName == RAW_CUSTOM_ACCESSIBILITY_ACTION_VIOLATION ->
                if (isWear) {
                    "$filePath:$lineNumber: raw CustomAccessibilityAction(...) bypasses Wear UI interaction audio. " +
                        "Dispatch LocalWearUiAudioFeedback or add a reviewed `// ui-audio-quiet: <reason>` marker -> ${line.trim()}"
                } else {
                    "$filePath:$lineNumber: raw CustomAccessibilityAction(...) bypasses Linkpoint UI interaction audio. " +
                        "Use audioCustomAccessibilityAction(...) or add a reviewed `// ui-audio-quiet: <reason>` marker -> ${line.trim()}"
                }

            modifierName == SILENT_SEMANTICS_CLICK_VIOLATION || modifierName == SILENT_SEMANTICS_LONG_CLICK_VIOLATION -> {
                val actionName = if (modifierName == SILENT_SEMANTICS_LONG_CLICK_VIOLATION) "onLongClick" else "onClick"
                val dispatcher = if (isWear) "LocalWearUiAudioFeedback" else "LocalUiAudioFeedback/LinkpointUiAudio"
                "$filePath:$lineNumber: semantics $actionName action lambda does not dispatch UI interaction audio. " +
                    "Use $actionName(label = ..., action = null) to preserve the underlying audio-wired click handler, " +
                    "dispatch $dispatcher, or add a reviewed `// ui-audio-quiet: <reason>` marker -> ${line.trim()}"
            }

            modifierName == SILENT_BACK_HANDLER_VIOLATION || modifierName == SILENT_PREDICTIVE_BACK_HANDLER_VIOLATION ->
                if (isWear) {
                    "$filePath:$lineNumber: raw $modifierName(...) does not dispatch Wear UI interaction audio. " +
                        "Dispatch LocalWearUiAudioFeedback or add a reviewed `// ui-audio-quiet: <reason>` marker -> ${line.trim()}"
                } else {
                    val replacement = if (modifierName == SILENT_PREDICTIVE_BACK_HANDLER_VIOLATION) {
                        "AudioPredictiveBackHandler"
                    } else {
                        "AudioBackHandler"
                    }
                    "$filePath:$lineNumber: raw $modifierName(...) does not dispatch Linkpoint UI interaction audio. " +
                        "Use $replacement, dispatch LocalUiAudioFeedback/LinkpointUiAudio, or add a reviewed `// ui-audio-quiet: <reason>` marker -> ${line.trim()}"
                }

            modifierName == SILENT_WRAPPER_OPT_OUT_VIOLATION || modifierName == SILENT_SOUND_NULL_VIOLATION -> {
                val dispatcher = if (isWear) "LocalWearUiAudioFeedback" else "LocalUiAudioFeedback/LinkpointUiAudio"
                "$filePath:$lineNumber: $modifierName silences wrapper interaction audio without replacement cue. " +
                    "Remove the opt-out, dispatch $dispatcher in the enclosing call, " +
                    "or add a reviewed `// ui-audio-quiet: <reason>` marker -> ${line.trim()}"
            }

            modifierName == STALE_ALLOWLIST_VIOLATION ->
                "$filePath:$lineNumber: $line"

            modifierName == MODAL_DOUBLE_FIRE_VIOLATION ->
                "$filePath:$lineNumber: modal-opening trigger keeps default interaction audio enabled while opening a sheet/dialog/modal/picker (causing double-fire with DRAWER_OPEN). " +
                    "Pass playInteractionSound = false (or sound = null for audioClickable), or add a reviewed `// ui-audio-modal-intentional: <reason>` marker -> ${line.trim()}"

            isWear && modifierName in WEAR_CONTROL_GUIDANCE ->
                "$filePath:$lineNumber: raw Wear $modifierName(...) bypasses Wear UI interaction audio. " +
                    "Use ${WEAR_CONTROL_GUIDANCE.getValue(modifierName)} -> ${line.trim()}"

            modifierName in RAW_CONTROL_GUIDANCE ->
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
    const val TOGGLEABLE_SURFACE_VIOLATION = "Surface(onCheckedChange)"
    const val CLICKABLE_CARD_VIOLATION = "Card(onClick)"
    const val CLICKABLE_ELEVATED_CARD_VIOLATION = "ElevatedCard(onClick)"
    const val CLICKABLE_OUTLINED_CARD_VIOLATION = "OutlinedCard(onClick)"
    const val RAW_POPUP_VIOLATION = "Popup"
    const val RAW_DIALOG_VIOLATION = "Dialog"
    const val DIRECT_SKIN_SLIDER_VIOLATION = "SkinSlider"
    const val SILENT_TAP_GESTURE_VIOLATION = "detectTapGestures"
    const val SILENT_KEY_EVENT_VIOLATION = "onKeyEvent"
    const val DOUBLE_FIRING_GESTURE_VIOLATION = "detectTapGestures+audioClickable"
    const val CLICKABLE_WEAR_TITLE_CARD_VIOLATION = "TitleCard(onClick)"
    const val CLICKABLE_WEAR_CARD_VIOLATION = "WearCard(onClick)"
    const val RAW_CUSTOM_ACCESSIBILITY_ACTION_VIOLATION = "CustomAccessibilityAction"
    const val SILENT_SEMANTICS_CLICK_VIOLATION = "semantics.onClick"
    const val SILENT_SEMANTICS_LONG_CLICK_VIOLATION = "semantics.onLongClick"
    const val SILENT_BACK_HANDLER_VIOLATION = "BackHandler"
    const val SILENT_PREDICTIVE_BACK_HANDLER_VIOLATION = "PredictiveBackHandler"
    const val SILENT_WRAPPER_OPT_OUT_VIOLATION = "playInteractionSound=false"
    const val SILENT_SOUND_NULL_VIOLATION = "sound=null"
    const val STALE_ALLOWLIST_VIOLATION = "stale-allowlist"
    const val MODAL_DOUBLE_FIRE_VIOLATION = "modal-double-fire"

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
        "FilledIconToggleButton" to "ThemedIconToggleButton or ThemedIconButton",
        "FilledTonalIconToggleButton" to "ThemedIconToggleButton or ThemedIconButton",
        "OutlinedIconToggleButton" to "ThemedIconToggleButton or ThemedIconButton",
        "FloatingActionButton" to "ThemedFloatingActionButton",
        "SmallFloatingActionButton" to "ThemedFloatingActionButton",
        "LargeFloatingActionButton" to "ThemedFloatingActionButton",
        "ExtendedFloatingActionButton" to "ThemedFloatingActionButton",
        "Checkbox" to "ThemedCheckbox or ThemedCheckboxRow",
        "TriStateCheckbox" to "ThemedCheckbox or Modifier.audioToggleable",
        "RadioButton" to "ThemedRadioButton or ThemedRadioRow",
        "FilterChip" to "ThemedFilterChip",
        "ElevatedFilterChip" to "ThemedFilterChip",
        "AssistChip" to "ThemedAssistChip",
        "ElevatedAssistChip" to "ThemedAssistChip",
        "InputChip" to "ThemedFilterChip or ThemedAssistChip",
        "SuggestionChip" to "ThemedAssistChip",
        "ElevatedSuggestionChip" to "ThemedAssistChip",
        "Slider" to "ThemedSlider or ThemedLabeledSlider",
        "RangeSlider" to "ThemedSlider or ThemedLabeledSlider",
        "DropdownMenu" to "ThemedDropdownMenu",
        "DropdownMenuItem" to "ThemedDropdownMenuItem",
        "ExposedDropdownMenuBox" to "ThemedExposedDropdownMenuBox or ThemedDropdownSelector",
        "ExposedDropdownMenu" to "ThemedExposedDropdownMenu",
        "Tab" to "ThemedTab or Modifier.audioSelectable",
        "LeadingIconTab" to "ThemedTab or Modifier.audioSelectable",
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

    val WEAR_CONTROL_GUIDANCE: Map<String, String> = mapOf(
        "Button" to "WearAudioButton",
        "CompactButton" to "WearAudioCompactButton",
        "Chip" to "WearAudioButton or WearAudioCompactButton",
        "ToggleButton" to "WearAudioButton with LocalWearUiAudioFeedback",
        "AlertDialog" to "WearAudioAlertDialog",
        "FilledTonalButton" to "WearAudioButton",
        "OutlinedButton" to "WearAudioButton",
        "ChildButton" to "WearAudioButton or WearAudioCompactButton",
        "IconButton" to "WearAudioCompactButton or WearAudio* wrapper",
        "FilledIconButton" to "WearAudioCompactButton or WearAudio* wrapper",
        "FilledTonalIconButton" to "WearAudioCompactButton or WearAudio* wrapper",
        "OutlinedIconButton" to "WearAudioCompactButton or WearAudio* wrapper",
        "TextButton" to "WearAudioButton or WearAudioCompactButton",
        "SwitchButton" to "WearAudioButton with LocalWearUiAudioFeedback",
        "CheckboxButton" to "WearAudioButton with LocalWearUiAudioFeedback",
        "RadioButton" to "WearAudioButton with LocalWearUiAudioFeedback",
        "SplitSwitchButton" to "WearAudioButton with LocalWearUiAudioFeedback",
        "SplitCheckboxButton" to "WearAudioButton with LocalWearUiAudioFeedback",
        "SplitRadioButton" to "WearAudioButton with LocalWearUiAudioFeedback",
        "IconToggleButton" to "WearAudioCompactButton with LocalWearUiAudioFeedback",
        "TextToggleButton" to "WearAudioCompactButton with LocalWearUiAudioFeedback",
        "Slider" to "WearAudio* wrapper with LocalWearUiAudioFeedback",
    )

    private val PRIMITIVE_MARKER_REGEX = Regex("""//\s*ui-audio-primitive\s*:\s*\S+""")
    private val QUIET_MARKER_REGEX = Regex("""//\s*ui-audio-quiet\s*:\s*\S+""")
    private val MODAL_INTENTIONAL_MARKER_REGEX = Regex("""//\s*ui-audio-modal-intentional\s*:\s*\S+""")
    private val MODAL_TRIGGER_CONTROL_REGEX = Regex(
        """(?<![A-Za-z0-9_])(ThemedButton|ThemedIconButton|ThemedFilledTonalIconButton|ThemedHudIconButton|ThemedFloatingActionButton|ThemedChip|ThemedFilterChip|ThemedAssistChip|ThemedActionChip|ThemedHudChip|ThemedHudActionChip|ThemedDropdownMenuItem|ThemedClickableCard|ThemedClickableSurface|OverflowMenuAction)\s*\(""",
    )
    private val MODAL_TRIGGER_MODIFIER_REGEX = Regex(
        """\.(audioClickable|audioCombinedClickable|themedAudioClickable|themedAudioCombinedClickable)\s*[\(\{]""",
    )
    private val NAMED_ON_CLICK_ARG_REGEX = Regex("""^\s*onClick\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val PLAY_INTERACTION_SOUND_FALSE_REGEX = Regex("""^\s*playInteractionSound\s*=\s*false\s*$""")
    private val SOUND_NULL_REGEX = Regex("""^\s*sound\s*=\s*null\s*$""")
    private val MODAL_VISIBILITY_OPEN_REGEX = Regex(
        """(?<![A-Za-z0-9_])show[A-Za-z0-9_]*(?:Sheet|Dialog|Modal|Picker)\s*=\s*(?:true(?![A-Za-z0-9_])|!)""",
    )
    private val AUDIO_DISPATCH_REGEX = Regex(
        """(?<![A-Za-z0-9_])(?:(?:performUiAudio|currentPerformUiAudio|latestPerformUiAudio|performClickAudio|playSoundEffect)(?:\s*\.\s*invoke)?|(?:LocalUiAudioFeedback|LocalWearUiAudioFeedback)\s*\.\s*current(?:\s*\??\.\s*invoke)?|LinkpointUiAudio\s*\.\s*performToggle)\s*\(|\.\s*let\s*\(\s*(?:performUiAudio|currentPerformUiAudio|latestPerformUiAudio)\s*\)""",
    )
    private val AUDIO_DELEGATION_ARG_REGEX = Regex(
        """(?<![A-Za-z0-9_])performUiAudio\s*=\s*(?:performUiAudio|currentPerformUiAudio|latestPerformUiAudio|(?:LocalUiAudioFeedback|LocalWearUiAudioFeedback)\s*\.\s*current)(?![A-Za-z0-9_])""",
    )
    private val SINGLE_IDENTIFIER_CALL_ARG_REGEX = Regex("""^\s*\(\s*([A-Za-z_][A-Za-z0-9_]*)\s*\)\s*$""")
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
    private val WEAR_CONTROL_REGEX = Regex(
        """(?<![A-Za-z0-9_])(${WEAR_CONTROL_GUIDANCE.keys.joinToString("|")})\s*\(""",
    )
    private val RAW_SURFACE_REGEX = Regex("""(?<![A-Za-z0-9_])Surface\s*\(""")
    private val RAW_CARD_REGEX = Regex("""(?<![A-Za-z0-9_])(Card|ElevatedCard|OutlinedCard)\s*\(""")
    private val WEAR_TITLE_CARD_REGEX = Regex("""(?<![A-Za-z0-9_])TitleCard\s*\(""")
    private val WEAR_CARD_REGEX = Regex("""(?<![A-Za-z0-9_])(Card|AppCard|OutlinedCard)\s*\(""")
    private val TOP_LEVEL_ON_CLICK_REGEX = Regex("""(?<![A-Za-z0-9_])onClick\s*=""")
    private val TOP_LEVEL_ON_CHECKED_CHANGE_REGEX = Regex("""(?<![A-Za-z0-9_])onCheckedChange\s*=""")
    private val TOP_LEVEL_ENABLED_FALSE_REGEX = Regex("""(?<![A-Za-z0-9_])enabled\s*=\s*false(?![A-Za-z0-9_])""")
    private val DETECT_TAP_GESTURES_REGEX = Regex("""(?<![A-Za-z0-9_])detectTapGestures\s*[\(\{]""")
    private val ON_KEY_EVENT_MODIFIER_REGEX = Regex("""\.(?:onKeyEvent|onPreviewKeyEvent)\s*[\(\{]""")
    private val POINTER_INPUT_MODIFIER_REGEX = Regex("""\.pointerInput\s*[\(\{]""")
    private val RAW_CUSTOM_ACCESSIBILITY_ACTION_REGEX = Regex("""(?<![A-Za-z0-9_])CustomAccessibilityAction\s*\(""")
    private val SEMANTICS_BLOCK_REGEX = Regex("""(?<![A-Za-z0-9_])(?:semantics|clearAndSetSemantics)\s*[\(\{]""")
    private val SEMANTICS_CLICK_ACTION_REGEX = Regex("""(?<![A-Za-z0-9_])(onClick|onLongClick)\s*[\(\{]""")
    private val NAMED_ACTION_ARG_REGEX = Regex("""^\s*action\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val RAW_BACK_HANDLER_REGEX = Regex("""(?<![A-Za-z0-9_])(PredictiveBackHandler|BackHandler)\s*[\(\{]""")
    private val WRAPPER_AUDIO_OPT_OUT_REGEX = Regex(
        """(?<![A-Za-z0-9_])(playInteractionSound\s*=\s*false|sound\s*=\s*null)(?![A-Za-z0-9_])""",
    )

    fun resolveViewerRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveViewerRoots(repoRoot)

    fun resolveUiRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveUiDirs(repoRoot)

    fun resolveViewerRoot(): File = resolveViewerRoots().first()

    fun resolveLocalViewerRoot(baseDir: File = File(".")): File {
        val localViewerRoot = File(baseDir, "src/main/kotlin/app/linkpoint/viewer")
        check(localViewerRoot.isDirectory) {
            "Could not locate src/main/kotlin/app/linkpoint/viewer from ${baseDir.absolutePath}"
        }
        return localViewerRoot
    }

    fun resolveUiRoot(): File = resolveUiRoots().first()

    fun resolveWearUiRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/wear/ui"),
            File("wear/src/main/kotlin/app/linkpoint/wear/ui"),
            File("../wear/src/main/kotlin/app/linkpoint/wear/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate wear/src/main/kotlin/app/linkpoint/wear/ui from ${File(".").absolutePath}")
    }

    private fun isAllowedAudioPrimitiveFile(normalizedPath: String): Boolean = normalizedPath in ALLOWED_AUDIO_PRIMITIVE_FILES ||
        (normalizedPath.startsWith("ui/") && normalizedPath.removePrefix("ui/") in ALLOWED_AUDIO_PRIMITIVE_FILES)

    // scanWearDirectory paths are relative to the Wear ui root; no nested alias is valid.
    private fun isAllowedWearAudioPrimitiveFile(normalizedPath: String): Boolean = normalizedPath in ALLOWED_WEAR_AUDIO_PRIMITIVE_FILES

    private fun modulePrefixForRoot(root: File): String? {
        val normalized = root.canonicalFile.invariantSeparatorsPath
        val srcIdx = normalized.indexOf("/src/")
        if (srcIdx <= 0) return null
        val moduleName = normalized.substring(0, srcIdx).substringAfterLast('/')
        return moduleName.takeIf { it.isNotEmpty() }
    }

    fun findMissingAllowedAudioPrimitiveFiles(roots: List<File> = resolveViewerRoots()): List<String> {
        val seenPaths = HashSet<String>()
        for ((relativePath, _) in UiSourceRootManifest.listKotlinFiles(roots)) {
            seenPaths += relativePath
            if (relativePath.startsWith("ui/")) {
                seenPaths += relativePath.removePrefix("ui/")
            }
        }
        return ALLOWED_AUDIO_PRIMITIVE_FILES.sorted().filter { it !in seenPaths }
    }

    fun scanDirectories(roots: List<File> = resolveViewerRoots()): List<Violation> {
        val violations = mutableListOf<Violation>()
        val seenCanonicalFiles = HashSet<String>()
        val seenPaths = HashSet<String>()
        for (root in roots) {
            if (!root.isDirectory) continue
            val modulePrefix = modulePrefixForRoot(root)
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
                .forEach { file ->
                    if (!seenCanonicalFiles.add(file.canonicalPath)) return@forEach
                    val relativePath = file.relativeTo(root).invariantSeparatorsPath
                    seenPaths += relativePath
                    if (relativePath.startsWith("ui/")) {
                        seenPaths += relativePath.removePrefix("ui/")
                    }
                    val qualifiedPath = if (modulePrefix != null) {
                        "$modulePrefix:$relativePath"
                    } else {
                        relativePath
                    }
                    violations += scanSource(relativePath, file.readText()).map { violation ->
                        violation.copy(filePath = qualifiedPath)
                    }
                }
        }
        for (allowedFile in ALLOWED_AUDIO_PRIMITIVE_FILES.sorted()) {
            if (allowedFile !in seenPaths) {
                violations += Violation(
                    filePath = allowedFile,
                    lineNumber = 1,
                    modifierName = STALE_ALLOWLIST_VIOLATION,
                    line = "stale ALLOWED_AUDIO_PRIMITIVE_FILES entry (file not found in manifest roots)",
                )
            }
        }
        return violations
    }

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

    fun scanWearDirectory(wearUiRoot: File): List<Violation> {
        val violations = mutableListOf<Violation>()
        wearUiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.relativeTo(wearUiRoot).path }
            .forEach { file ->
                val relativePath = file.relativeTo(wearUiRoot).path.replace('\\', '/')
                violations += scanWearSource(relativePath, file.readText())
            }
        return violations
    }

    fun scanSource(
        relativePath: String,
        source: String,
    ): List<Violation> {
        val normalizedPath = relativePath.replace('\\', '/')
        val isPrimitiveFile = isAllowedAudioPrimitiveFile(normalizedPath)
        val (sanitized, markers) = maskSourceAndCollectMarkers(source)
        val rawLines = source.lines()
        val indexedViolations = mutableListOf<Pair<Int, Violation>>()
        val isGlanceOnlyClickable = GLANCE_CLICKABLE_IMPORT_REGEX.containsMatchIn(sanitized) &&
            !COMPOSE_CLICKABLE_IMPORT_REGEX.containsMatchIn(sanitized)

        for (match in RAW_MODIFIER_REGEX.findAll(sanitized)) {
            val modifierName = match.groupValues[1]
            if (modifierName == "clickable" && isGlanceOnlyClickable) continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = modifierName,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        for (match in RAW_CONTROL_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            if (isNonComposeQualifiedCallBefore(sanitized, match.range.first)) continue
            val controlName = match.groupValues[1]
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = controlName,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        for (match in RAW_SURFACE_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            if (isNonComposeQualifiedCallBefore(sanitized, match.range.first)) continue
            val openParenIndex = match.range.last
            val topLevelArgs = extractTopLevelArguments(sanitized, openParenIndex) ?: continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            if (TOP_LEVEL_ON_CLICK_REGEX.containsMatchIn(topLevelArgs)) {
                indexedViolations += match.range.first to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = CLICKABLE_SURFACE_VIOLATION,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                )
            } else if (TOP_LEVEL_ON_CHECKED_CHANGE_REGEX.containsMatchIn(topLevelArgs)) {
                indexedViolations += match.range.first to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = TOGGLEABLE_SURFACE_VIOLATION,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                )
            }
        }

        for (match in RAW_CARD_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            if (isNonComposeQualifiedCallBefore(sanitized, match.range.first)) continue
            val cardName = match.groupValues[1]
            val openParenIndex = match.range.last
            val topLevelArgs = extractTopLevelArguments(sanitized, openParenIndex) ?: continue
            if (TOP_LEVEL_ON_CLICK_REGEX.containsMatchIn(topLevelArgs)) {
                val lineNumber = countNewlinesBefore(source, match.range.first) + 1
                if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
                val violationKind = when (cardName) {
                    "ElevatedCard" -> CLICKABLE_ELEVATED_CARD_VIOLATION
                    "OutlinedCard" -> CLICKABLE_OUTLINED_CARD_VIOLATION
                    else -> CLICKABLE_CARD_VIOLATION
                }
                indexedViolations += match.range.first to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = violationKind,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                )
            }
        }

        scanGestureAndKeyRules(
            normalizedPath = normalizedPath,
            source = source,
            sanitized = sanitized,
            rawLines = rawLines,
            markers = markers,
            isPrimitiveFile = isPrimitiveFile,
            isWear = false,
            indexedViolations = indexedViolations,
        )

        scanModalDoubleFireRules(
            normalizedPath = normalizedPath,
            source = source,
            sanitized = sanitized,
            rawLines = rawLines,
            markers = markers,
            indexedViolations = indexedViolations,
        )

        return indexedViolations.sortedBy { it.first }.map { it.second }
    }

    fun scanWearSource(
        relativePath: String,
        source: String,
    ): List<Violation> {
        val normalizedPath = relativePath.replace('\\', '/')
        val isPrimitiveFile = isAllowedWearAudioPrimitiveFile(normalizedPath)
        val (sanitized, markers) = maskSourceAndCollectMarkers(source)
        val rawLines = source.lines()
        val indexedViolations = mutableListOf<Pair<Int, Violation>>()

        for (match in RAW_MODIFIER_REGEX.findAll(sanitized)) {
            val modifierName = match.groupValues[1]
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = modifierName,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
                isWear = true,
            )
        }

        for (match in WEAR_CONTROL_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            if (isNonComposeQualifiedCallBefore(sanitized, match.range.first)) continue
            val controlName = match.groupValues[1]
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = controlName,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
                isWear = true,
            )
        }

        for (match in WEAR_TITLE_CARD_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            if (isNonComposeQualifiedCallBefore(sanitized, match.range.first)) continue
            val openParenIndex = match.range.last
            val topLevelArgs = extractTopLevelArguments(sanitized, openParenIndex) ?: continue
            if (
                TOP_LEVEL_ON_CLICK_REGEX.containsMatchIn(topLevelArgs) &&
                !TOP_LEVEL_ENABLED_FALSE_REGEX.containsMatchIn(topLevelArgs)
            ) {
                val lineNumber = countNewlinesBefore(source, match.range.first) + 1
                if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
                indexedViolations += match.range.first to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = CLICKABLE_WEAR_TITLE_CARD_VIOLATION,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                    isWear = true,
                )
            }
        }

        for (match in WEAR_CARD_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            if (isNonComposeQualifiedCallBefore(sanitized, match.range.first)) continue
            val openParenIndex = match.range.last
            val topLevelArgs = extractTopLevelArguments(sanitized, openParenIndex) ?: continue
            if (
                TOP_LEVEL_ON_CLICK_REGEX.containsMatchIn(topLevelArgs) &&
                !TOP_LEVEL_ENABLED_FALSE_REGEX.containsMatchIn(topLevelArgs)
            ) {
                val lineNumber = countNewlinesBefore(source, match.range.first) + 1
                if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
                indexedViolations += match.range.first to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = CLICKABLE_WEAR_CARD_VIOLATION,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                    isWear = true,
                )
            }
        }

        scanGestureAndKeyRules(
            normalizedPath = normalizedPath,
            source = source,
            sanitized = sanitized,
            rawLines = rawLines,
            markers = markers,
            isPrimitiveFile = isPrimitiveFile,
            isWear = true,
            indexedViolations = indexedViolations,
        )

        return indexedViolations.sortedBy { it.first }.map { it.second }
    }

    private fun scanGestureAndKeyRules(
        normalizedPath: String,
        source: String,
        sanitized: String,
        rawLines: List<String>,
        markers: Map<Int, SourceMarker>,
        isPrimitiveFile: Boolean,
        isWear: Boolean,
        indexedViolations: MutableList<Pair<Int, Violation>>,
    ) {
        for (match in DETECT_TAP_GESTURES_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            val (body, _) = extractCallBody(sanitized, match.range.last) ?: continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (AUDIO_DISPATCH_REGEX.containsMatchIn(body)) continue
            if (hasQuietMarker(markers, lineNumber)) continue
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = SILENT_TAP_GESTURE_VIOLATION,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        for (match in ON_KEY_EVENT_MODIFIER_REGEX.findAll(sanitized)) {
            val (body, _) = extractCallBody(sanitized, match.range.last) ?: continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (hasKeyHandlerAudioDispatch(body)) continue
            if (!body.contains('{') && isLocalAudioDispatchingKeyHandlerRef(sanitized, body)) continue
            if (hasQuietMarker(markers, lineNumber)) continue
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = SILENT_KEY_EVENT_VIOLATION,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        for (match in POINTER_INPUT_MODIFIER_REGEX.findAll(sanitized)) {
            val (body, endIndex) = extractCallBody(sanitized, match.range.last) ?: continue
            val tapMatch = DETECT_TAP_GESTURES_REGEX.find(body) ?: continue
            if (hasChainedAudioClickable(sanitized, match.range.first, endIndex)) {
                val tapOffset = match.range.last + tapMatch.range.first
                val lineNumber = countNewlinesBefore(source, tapOffset) + 1
                indexedViolations += tapOffset to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = DOUBLE_FIRING_GESTURE_VIOLATION,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                    isWear = isWear,
                )
            }
        }

        for (match in RAW_CUSTOM_ACCESSIBILITY_ACTION_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (hasQuietMarker(markers, lineNumber)) continue
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = RAW_CUSTOM_ACCESSIBILITY_ACTION_VIOLATION,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
                isWear = isWear,
            )
        }

        val reportedSemanticsClickOffsets = mutableSetOf<Int>()
        for (match in SEMANTICS_BLOCK_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            val (blockBody, _) = extractCallBody(sanitized, match.range.last) ?: continue
            val blockStartOffset = match.range.last
            var searchFrom = 0
            while (searchFrom < blockBody.length) {
                val clickMatch = SEMANTICS_CLICK_ACTION_REGEX.find(blockBody, searchFrom) ?: break
                val absoluteStart = blockStartOffset + clickMatch.range.first
                val absoluteOpenDelimiter = blockStartOffset + clickMatch.range.last
                if (isDeclarationKeywordBefore(sanitized, absoluteStart) || isNonThisDotQualifiedBefore(sanitized, absoluteStart)) {
                    searchFrom = clickMatch.range.last + 1
                    continue
                }
                val (actionText, callEndAbsolute) = extractSemanticsActionText(sanitized, absoluteOpenDelimiter) ?: run {
                    searchFrom = clickMatch.range.last + 1
                    continue
                }
                searchFrom = (callEndAbsolute - blockStartOffset + 1).coerceAtLeast(clickMatch.range.last + 1)
                if (actionText == null || !reportedSemanticsClickOffsets.add(absoluteStart)) continue
                if (hasKeyHandlerAudioDispatch(actionText)) continue
                val lineNumber = countNewlinesBefore(source, absoluteStart) + 1
                if (hasQuietMarker(markers, lineNumber)) continue
                if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
                val violationKind = if (clickMatch.groupValues[1] == "onLongClick") {
                    SILENT_SEMANTICS_LONG_CLICK_VIOLATION
                } else {
                    SILENT_SEMANTICS_CLICK_VIOLATION
                }
                indexedViolations += absoluteStart to Violation(
                    filePath = normalizedPath,
                    lineNumber = lineNumber,
                    modifierName = violationKind,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                    isWear = isWear,
                )
            }
        }

        for (match in RAW_BACK_HANDLER_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            if (isNonComposeQualifiedCallBefore(sanitized, match.range.first)) continue
            val handlerName = match.groupValues[1]
            val (body, _) = extractCallBody(sanitized, match.range.last) ?: continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (hasKeyHandlerAudioDispatch(body)) continue
            if (hasQuietMarker(markers, lineNumber)) continue
            if (isPrimitiveFile && hasPrimitiveMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = handlerName,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
                isWear = isWear,
            )
        }

        for (match in WRAPPER_AUDIO_OPT_OUT_REGEX.findAll(sanitized)) {
            if (isVariableDeclarationBefore(sanitized, match.range.first)) continue
            val openParenIndex = findEnclosingCallOpenParen(sanitized, match.range.first) ?: continue
            val (enclosingCallBody, _) = extractCallBody(sanitized, openParenIndex) ?: continue
            if (hasKeyHandlerAudioDispatch(enclosingCallBody)) continue
            if (hasModalVisibilityOpenMutation(enclosingCallBody)) continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            val callLineNumber = countNewlinesBefore(source, openParenIndex) + 1
            if (hasQuietMarker(markers, lineNumber) || hasQuietMarker(markers, callLineNumber)) continue
            if (isPrimitiveFile && (hasPrimitiveMarker(markers, lineNumber) || hasPrimitiveMarker(markers, callLineNumber))) {
                continue
            }
            val violationKind = if (match.groupValues[1].startsWith("playInteractionSound")) {
                SILENT_WRAPPER_OPT_OUT_VIOLATION
            } else {
                SILENT_SOUND_NULL_VIOLATION
            }
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = violationKind,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
                isWear = isWear,
            )
        }
    }

    private fun scanModalDoubleFireRules(
        normalizedPath: String,
        source: String,
        sanitized: String,
        rawLines: List<String>,
        markers: Map<Int, SourceMarker>,
        indexedViolations: MutableList<Pair<Int, Violation>>,
    ) {
        for (match in MODAL_TRIGGER_CONTROL_REGEX.findAll(sanitized)) {
            if (isDeclarationKeywordBefore(sanitized, match.range.first)) continue
            if (isNonComposeQualifiedCallBefore(sanitized, match.range.first)) continue
            val openParenIndex = match.range.last
            val closeParenIndex = findMatchingCloseDelimiter(sanitized, openParenIndex) ?: continue
            val args = splitTopLevelArguments(sanitized, openParenIndex, closeParenIndex)
            if (args.any { PLAY_INTERACTION_SOUND_FALSE_REGEX.matches(it) || SOUND_NULL_REGEX.matches(it) }) {
                continue
            }
            val onClickBody = args.firstNotNullOfOrNull { arg ->
                NAMED_ON_CLICK_ARG_REGEX.matchEntire(arg)?.groupValues?.get(1)?.trim()
            } ?: args.firstOrNull()?.takeIf { it.startsWith("{") } ?: continue
            if (!hasModalVisibilityOpenMutation(onClickBody)) continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (hasModalIntentionalMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = MODAL_DOUBLE_FIRE_VIOLATION,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        for (match in MODAL_TRIGGER_MODIFIER_REGEX.findAll(sanitized)) {
            val openDelimIndex = match.range.last
            val onClickBody = when (sanitized[openDelimIndex]) {
                '{' -> {
                    val closeBrace = findMatchingCloseDelimiter(sanitized, openDelimIndex) ?: continue
                    sanitized.substring(openDelimIndex, closeBrace + 1)
                }

                '(' -> {
                    val closeParen = findMatchingCloseDelimiter(sanitized, openDelimIndex) ?: continue
                    val args = splitTopLevelArguments(sanitized, openDelimIndex, closeParen)
                    if (args.any { SOUND_NULL_REGEX.matches(it) || PLAY_INTERACTION_SOUND_FALSE_REGEX.matches(it) }) {
                        continue
                    }
                    val namedOnClick = args.firstNotNullOfOrNull { arg ->
                        NAMED_ON_CLICK_ARG_REGEX.matchEntire(arg)?.groupValues?.get(1)?.trim()
                    }
                    if (namedOnClick != null) {
                        namedOnClick
                    } else {
                        var next = closeParen + 1
                        while (next < sanitized.length && sanitized[next].isWhitespace()) next++
                        if (next < sanitized.length && sanitized[next] == '{') {
                            val closeBrace = findMatchingCloseDelimiter(sanitized, next) ?: continue
                            sanitized.substring(next, closeBrace + 1)
                        } else {
                            continue
                        }
                    }
                }

                else -> continue
            }
            if (!hasModalVisibilityOpenMutation(onClickBody)) continue
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (hasModalIntentionalMarker(markers, lineNumber)) continue
            indexedViolations += match.range.first to Violation(
                filePath = normalizedPath,
                lineNumber = lineNumber,
                modifierName = MODAL_DOUBLE_FIRE_VIOLATION,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }
    }

    private fun hasModalVisibilityOpenMutation(body: String): Boolean = MODAL_VISIBILITY_OPEN_REGEX.findAll(body).any { match ->
        !isValOrVarKeywordBefore(body, match.range.first)
    }

    private fun isValOrVarKeywordBefore(
        sanitized: String,
        startIndex: Int,
    ): Boolean {
        var i = startIndex - 1
        while (i >= 0 && sanitized[i].isWhitespace()) i--
        if (i < 0 || (!sanitized[i].isLetterOrDigit() && sanitized[i] != '_')) return false
        val end = i + 1
        while (i >= 0 && (sanitized[i].isLetterOrDigit() || sanitized[i] == '_')) i--
        val prevWord = sanitized.substring(i + 1, end)
        return prevWord == "val" || prevWord == "var"
    }

    private data class SourceMarker(val comment: String, val standalone: Boolean)

    private data class MaskedAuditSource(val sanitized: String, val markers: Map<Int, SourceMarker>)

    private fun maskSourceAndCollectMarkers(source: String): MaskedAuditSource {
        val markers = mutableMapOf<Int, SourceMarker>()
        val sanitized = KotlinSourceMasking.maskCommentsAndStrings(source, preserveStringDelimiters = false) { start, end ->
            val comment = source.substring(start, end)
            if (
                PRIMITIVE_MARKER_REGEX.matchesAt(comment, 0) ||
                QUIET_MARKER_REGEX.matchesAt(comment, 0) ||
                MODAL_INTENTIONAL_MARKER_REGEX.matchesAt(comment, 0)
            ) {
                val lineStart = if (start == 0) 0 else source.lastIndexOf('\n', startIndex = start - 1) + 1
                markers[countNewlinesBefore(source, start) + 1] = SourceMarker(
                    comment = comment,
                    standalone = source.substring(lineStart, start).isBlank(),
                )
            }
        }
        return MaskedAuditSource(sanitized, markers)
    }

    private fun hasKeyHandlerAudioDispatch(body: String): Boolean = AUDIO_DISPATCH_REGEX.containsMatchIn(body) ||
        AUDIO_DELEGATION_ARG_REGEX.containsMatchIn(body)

    private fun isLocalAudioDispatchingKeyHandlerRef(
        sanitized: String,
        body: String,
    ): Boolean {
        val identifier = SINGLE_IDENTIFIER_CALL_ARG_REGEX.matchEntire(body)?.groupValues?.get(1) ?: return false
        val declarationRegex = Regex("""(?<![A-Za-z0-9_])val\s+${Regex.escape(identifier)}\b[^=\n]*=\s*\{""")
        return declarationRegex.findAll(sanitized).any { declMatch ->
            val (lambdaBody, _) = extractCallBody(sanitized, declMatch.range.last) ?: return@any false
            hasKeyHandlerAudioDispatch(lambdaBody)
        }
    }

    private fun hasPrimitiveMarker(
        markers: Map<Int, SourceMarker>,
        lineNumber: Int,
    ): Boolean = hasMarkerOnLineOrPreceding(markers, lineNumber, PRIMITIVE_MARKER_REGEX)

    private fun hasQuietMarker(
        markers: Map<Int, SourceMarker>,
        lineNumber: Int,
    ): Boolean = hasMarkerOnLineOrPreceding(markers, lineNumber, QUIET_MARKER_REGEX)

    private fun hasModalIntentionalMarker(
        markers: Map<Int, SourceMarker>,
        lineNumber: Int,
    ): Boolean = hasMarkerOnLineOrPreceding(markers, lineNumber, MODAL_INTENTIONAL_MARKER_REGEX)

    private fun hasMarkerOnLineOrPreceding(
        markers: Map<Int, SourceMarker>,
        lineNumber: Int,
        markerRegex: Regex,
    ): Boolean {
        if (markers[lineNumber]?.let { markerRegex.matchesAt(it.comment, 0) } == true) return true
        return markers[lineNumber - 1]?.let { it.standalone && markerRegex.matchesAt(it.comment, 0) } == true
    }

    private fun hasChainedAudioClickable(
        sanitized: String,
        pointerInputDotIndex: Int,
        pointerInputEndIndex: Int,
    ): Boolean {
        // Walk forward along chained `.method(...) { ... }` calls.
        var i = pointerInputEndIndex + 1
        val n = sanitized.length
        while (i < n) {
            while (i < n && sanitized[i].isWhitespace()) i++
            if (i >= n || sanitized[i] != '.') break
            i++
            while (i < n && sanitized[i].isWhitespace()) i++
            val identStart = i
            while (i < n && (sanitized[i].isLetterOrDigit() || sanitized[i] == '_')) i++
            val ident = sanitized.substring(identStart, i)
            if (ident == "audioClickable" || ident == "audioCombinedClickable" || ident == "themedAudioClickable" || ident == "themedAudioCombinedClickable") {
                return true
            }
            while (i < n && sanitized[i].isWhitespace()) i++
            if (i < n && (sanitized[i] == '(' || sanitized[i] == '{')) {
                val (_, callEnd) = extractCallBody(sanitized, i) ?: break
                i = callEnd + 1
            }
        }

        // Walk backward along chained `.method(...) { ... }` calls.
        var back = pointerInputDotIndex - 1
        while (back >= 0) {
            while (back >= 0 && sanitized[back].isWhitespace()) back--
            if (back < 0) break
            // Skip trailing `{ ... }` and/or `( ... )` belonging to the preceding chained call.
            if (sanitized[back] == '}') {
                back = findMatchingOpenDelimiter(sanitized, back, '{', '}') - 1
                if (back < 0) break
                while (back >= 0 && sanitized[back].isWhitespace()) back--
            }
            if (back >= 0 && sanitized[back] == ')') {
                back = findMatchingOpenDelimiter(sanitized, back, '(', ')') - 1
                if (back < 0) break
                while (back >= 0 && sanitized[back].isWhitespace()) back--
            }
            if (back < 0 || (!sanitized[back].isLetterOrDigit() && sanitized[back] != '_')) break
            val identEnd = back + 1
            while (back >= 0 && (sanitized[back].isLetterOrDigit() || sanitized[back] == '_')) back--
            val ident = sanitized.substring(back + 1, identEnd)
            if (ident == "audioClickable" || ident == "audioCombinedClickable" || ident == "themedAudioClickable" || ident == "themedAudioCombinedClickable") {
                return true
            }
            while (back >= 0 && sanitized[back].isWhitespace()) back--
            if (back < 0 || sanitized[back] != '.') break
            back--
        }

        return false
    }

    private fun findMatchingOpenDelimiter(
        sanitized: String,
        closeIndex: Int,
        openChar: Char,
        closeChar: Char,
    ): Int {
        var depth = 0
        var i = closeIndex
        while (i >= 0) {
            when (sanitized[i]) {
                closeChar -> depth++

                openChar -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i--
        }
        return -1
    }

    private fun extractSemanticsActionText(
        sanitized: String,
        openDelimiterIndex: Int,
    ): Pair<String?, Int>? {
        if (openDelimiterIndex !in sanitized.indices) return null
        return when (sanitized[openDelimiterIndex]) {
            '{' -> {
                val closeBrace = findMatchingCloseDelimiter(sanitized, openDelimiterIndex) ?: return null
                sanitized.substring(openDelimiterIndex, closeBrace + 1) to closeBrace
            }

            '(' -> {
                val closeParen = findMatchingCloseDelimiter(sanitized, openDelimiterIndex) ?: return null
                var next = closeParen + 1
                while (next < sanitized.length && sanitized[next].isWhitespace()) next++
                if (next < sanitized.length && sanitized[next] == '{') {
                    val closeBrace = findMatchingCloseDelimiter(sanitized, next) ?: return null
                    sanitized.substring(next, closeBrace + 1) to closeBrace
                } else {
                    val args = splitTopLevelArguments(sanitized, openDelimiterIndex, closeParen)
                    val namedAction = args.firstNotNullOfOrNull { arg ->
                        NAMED_ACTION_ARG_REGEX.matchEntire(arg)?.groupValues?.get(1)?.trim()
                    }
                    if (namedAction != null) {
                        (if (namedAction == "null") null else namedAction) to closeParen
                    } else if (args.size >= 2) {
                        val secondArg = args[1].trim()
                        if (!secondArg.contains('=') || secondArg.startsWith("{")) {
                            (if (secondArg == "null") null else secondArg) to closeParen
                        } else {
                            null to closeParen
                        }
                    } else {
                        null to closeParen
                    }
                }
            }

            else -> null
        }
    }

    private fun splitTopLevelArguments(
        sanitized: String,
        openParenIndex: Int,
        closeParenIndex: Int,
    ): List<String> {
        val args = mutableListOf<String>()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        var argStart = openParenIndex + 1
        for (i in (openParenIndex + 1) until closeParenIndex) {
            when (sanitized[i]) {
                '(' -> parenDepth++

                ')' -> if (parenDepth > 0) parenDepth--

                '{' -> braceDepth++

                '}' -> if (braceDepth > 0) braceDepth--

                '[' -> bracketDepth++

                ']' -> if (bracketDepth > 0) bracketDepth--

                ',' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    val candidate = sanitized.substring(argStart, i).trim()
                    if (candidate.isNotEmpty()) args += candidate
                    argStart = i + 1
                }
            }
        }
        val tail = sanitized.substring(argStart, closeParenIndex).trim()
        if (tail.isNotEmpty()) args += tail
        return args
    }

    private fun isNonThisDotQualifiedBefore(
        sanitized: String,
        startIndex: Int,
    ): Boolean {
        var i = startIndex - 1
        while (i >= 0 && sanitized[i].isWhitespace()) i--
        if (i < 0 || sanitized[i] != '.') return false
        if (i > 0 && sanitized[i - 1] == '.') return false
        var cursor = i - 1
        while (cursor >= 0 && sanitized[cursor].isWhitespace()) cursor--
        if (cursor < 0 || (!sanitized[cursor].isLetterOrDigit() && sanitized[cursor] != '_')) return true
        val identEnd = cursor + 1
        while (cursor >= 0 && (sanitized[cursor].isLetterOrDigit() || sanitized[cursor] == '_')) cursor--
        val qualifier = sanitized.substring(cursor + 1, identEnd)
        return qualifier != "this"
    }

    private fun extractCallBody(
        sanitized: String,
        openDelimiterIndex: Int,
    ): Pair<String, Int>? {
        if (openDelimiterIndex !in sanitized.indices) return null
        val first = sanitized[openDelimiterIndex]
        if (first != '(' && first != '{') return null
        var endIndex = findMatchingCloseDelimiter(sanitized, openDelimiterIndex) ?: return null
        if (first == '(') {
            var next = endIndex + 1
            while (next < sanitized.length && sanitized[next].isWhitespace()) next++
            if (next < sanitized.length && sanitized[next] == '{') {
                endIndex = findMatchingCloseDelimiter(sanitized, next) ?: endIndex
            }
        }
        return sanitized.substring(openDelimiterIndex, endIndex + 1) to endIndex
    }

    private fun findMatchingCloseDelimiter(
        sanitized: String,
        openIndex: Int,
    ): Int? {
        val openChar = sanitized[openIndex]
        val closeChar = when (openChar) {
            '(' -> ')'
            '{' -> '}'
            else -> return null
        }
        var depth = 0
        var i = openIndex
        while (i < sanitized.length) {
            when (sanitized[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return null
    }

    private fun findEnclosingCallOpenParen(
        sanitized: String,
        startIndex: Int,
    ): Int? {
        var parenDepth = 0
        var braceDepth = 0
        var i = startIndex - 1
        while (i >= 0) {
            when (sanitized[i]) {
                ')' -> parenDepth++

                '(' -> if (parenDepth == 0 && braceDepth == 0) {
                    return i
                } else if (parenDepth > 0) {
                    parenDepth--
                }

                '}' -> braceDepth++

                '{' -> if (braceDepth > 0) {
                    braceDepth--
                } else {
                    return null
                }
            }
            i--
        }
        return null
    }

    private fun isVariableDeclarationBefore(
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
        return prevWord == "val" || prevWord == "var"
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

    private fun isNonComposeQualifiedCallBefore(
        sanitized: String,
        startIndex: Int,
    ): Boolean {
        var i = startIndex - 1
        while (i >= 0 && sanitized[i].isWhitespace()) {
            i--
        }
        if (i < 0 || sanitized[i] != '.') {
            return false
        }
        // Ignore Kotlin range operator `..`.
        if (i > 0 && sanitized[i - 1] == '.') {
            return false
        }
        val segments = mutableListOf<String>()
        var cursor = i - 1
        while (cursor >= 0) {
            while (cursor >= 0 && sanitized[cursor].isWhitespace()) {
                cursor--
            }
            if (cursor < 0 || (!sanitized[cursor].isLetterOrDigit() && sanitized[cursor] != '_')) {
                break
            }
            val identEnd = cursor + 1
            while (cursor >= 0 && (sanitized[cursor].isLetterOrDigit() || sanitized[cursor] == '_')) {
                cursor--
            }
            segments += sanitized.substring(cursor + 1, identEnd)
            while (cursor >= 0 && sanitized[cursor].isWhitespace()) {
                cursor--
            }
            if (cursor < 0 || sanitized[cursor] != '.') {
                break
            }
            if (cursor > 0 && sanitized[cursor - 1] == '.') {
                break
            }
            cursor--
        }
        val qualifier = segments.asReversed().joinToString(".")
        return !isTrackedComposeQualifier(qualifier)
    }

    private fun isTrackedComposeQualifier(qualifier: String): Boolean = qualifier == "androidx.compose" ||
        qualifier.startsWith("androidx.compose.") ||
        qualifier == "androidx.activity.compose" ||
        qualifier.startsWith("androidx.activity.compose.") ||
        qualifier == "androidx.wear.compose" ||
        qualifier.startsWith("androidx.wear.compose.") ||
        qualifier == "app.linkpoint.viewer.ui.components" ||
        qualifier.startsWith("app.linkpoint.viewer.ui.components.")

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
}
