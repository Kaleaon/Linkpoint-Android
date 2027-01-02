package app.linkpoint.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Static CI scanner preventing production UI code from bypassing `FrostedSurfaceContentTheme`
 * contrast calibration on Liquid Glass surfaces.
 *
 * Enforces two invariants:
 * 1. Production composables calling `themedLiquidGlass(` outside the self-calibrating / canvas-only
 *    allowlist (`GamepadActionWheelOverlay.kt`, `ThemedFrostedGlassHost.kt`, `ThemedTextFields.kt`,
 *    `WorldRadialPieMenu.kt`) must pair it with `ThemedFrostedGlassHost(` or `FrostedBackdropScope(`.
 * 2. Frosted host composables (`ThemedSurface`, `ThemedCard`, `ThemedClickableSurface`,
 *    `ThemedDialog`, `ThemedAlertDialog`, `ThemedBottomSheet`, `ThemedDockedSheetSurface`,
 *    `ThemedViewportOverlay`, `ThemedDropdownMenu`, `ThemedExposedDropdownMenu`,
 *    `FrostedBackdropScope`, `ThemedFrostedGlassHost`) must not read
 *    an outer `MaterialTheme.colorScheme` or `LocalLinkpointColorScheme.current` variable for the
 *    calibrated foreground tokens (`onSurface`, `onSurfaceVariant`, `primary`, `secondary`,
 *    `tertiary`, `error`, `onPrimaryContainer`, `onSecondaryContainer`, `onTertiaryContainer`,
 *    `onErrorContainer`) inside trailing content lambdas or named slot lambdas (`footer`,
 *    `headerActions`, `actions`, `header`, `title`, `text`, `confirmButton`, `dismissButton`,
 *    `icon`, `content`), while keeping outer `ColorScheme` reads legal for host parameter arguments
 *    (`containerColor`, `border`, `contentColor`) and allowing captures already taken inside an
 *    enclosing frosted host when no deeper recalibration occurs.
 * 3. All UI roots must also avoid reading local `val`/`var` `Color` aliases initialized
 *    from outer `ColorScheme` foreground tokens inside frosted host lambdas, enforced against
 *    a shrinking per-file baseline ratchet manifest (`tools/ci/frosted_calibration_ratchet_baseline.json`).
 */
object FrostedCalibrationScanner {

    enum class ViolationKind {
        UNCALIBRATED_LIQUID_GLASS,
        OUTER_COLOR_SCHEME_CAPTURE,
        ALIASED_OUTER_COLOR_CAPTURE,
    }

    data class Violation(
        val kind: ViolationKind,
        val filePath: String,
        val lineNumber: Int,
        val line: String,
        val detail: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber [$kind]: $detail -> ${line.trim()}"
    }

    val LIQUID_GLASS_ALLOWLIST: Set<String> = setOf(
        "GamepadActionWheelOverlay.kt",
        "ThemedFrostedGlassHost.kt",
        "ThemedTextFields.kt",
        "WorldRadialPieMenu.kt",
    )

    const val RATCHET_MANIFEST_REL_PATH: String = "tools/ci/frosted_calibration_ratchet_baseline.json"
    private const val SCHEMA_VERSION_KEY: String = "schema_version"
    private const val OUTER_COLOR_SCHEME_CAPS_KEY: String = "outer_color_scheme_capture_caps"
    private const val ALIASED_OUTER_COLOR_CAPS_KEY: String = "aliased_outer_color_capture_caps"

    data class RatchetManifest(
        val schemaVersion: Int,
        val outerColorSchemeCaptureCaps: Map<String, Int>,
        val aliasedOuterColorCaptureCaps: Map<String, Int>,
    )

    data class RatchetEvaluation(
        val label: String,
        val unlistedViolations: Map<String, List<Violation>>,
        val exceededCaps: Map<String, Pair<Int, List<Violation>>>,
        val staleCaps: Map<String, Pair<Int, Int>>,
        val invalidCapEntries: List<String>,
    ) {
        val isClean: Boolean
            get() = unlistedViolations.isEmpty() &&
                exceededCaps.isEmpty() &&
                staleCaps.isEmpty() &&
                invalidCapEntries.isEmpty()

        fun formatFailures(): String {
            if (isClean) return "$label: clean"
            val sb = StringBuilder()
            sb.appendLine("$label ratchet check failed ($RATCHET_MANIFEST_REL_PATH):")
            if (unlistedViolations.isNotEmpty()) {
                sb.appendLine("Unlisted files with violations (${unlistedViolations.size}):")
                for ((path, items) in unlistedViolations.toSortedMap()) {
                    sb.appendLine("  $path (${items.size}):")
                    for (item in items) {
                        sb.appendLine("    $item")
                    }
                }
            }
            if (exceededCaps.isNotEmpty()) {
                sb.appendLine("Files exceeding recorded baseline cap (${exceededCaps.size}):")
                for ((path, pair) in exceededCaps.toSortedMap()) {
                    val (cap, items) = pair
                    sb.appendLine("  $path (cap=$cap, actual=${items.size}):")
                    for (item in items) {
                        sb.appendLine("    $item")
                    }
                }
            }
            if (staleCaps.isNotEmpty()) {
                sb.appendLine(
                    "Stale ratchet baseline entries (${staleCaps.size}) — violations dropped below cap; " +
                        "lower or remove these entries in $RATCHET_MANIFEST_REL_PATH:",
                )
                for ((path, pair) in staleCaps.toSortedMap()) {
                    val (cap, actual) = pair
                    val action = if (actual == 0) "remove entry" else "lower cap to $actual"
                    sb.appendLine("  $path (cap=$cap, actual=$actual -> $action)")
                }
            }
            if (invalidCapEntries.isNotEmpty()) {
                sb.appendLine("Invalid manifest entries (${invalidCapEntries.size}):")
                for (entry in invalidCapEntries) {
                    sb.appendLine("  $entry")
                }
            }
            return sb.toString().trimEnd()
        }
    }

    val FROSTED_HOST_COMPOSABLES: Set<String> = setOf(
        "ThemedSurface",
        "ThemedCard",
        "ThemedClickableSurface",
        "ThemedDialog",
        "ThemedAlertDialog",
        "ThemedBottomSheet",
        "ThemedDockedSheetSurface",
        "ThemedViewportOverlay",
        "ThemedDropdownMenu",
        "ThemedExposedDropdownMenu",
        "FrostedBackdropScope",
        "ThemedFrostedGlassHost",
    )

    val FROSTED_HOST_NAMED_SLOTS: Set<String> = setOf(
        "footer",
        "headerActions",
        "actions",
        "header",
        "title",
        "text",
        "confirmButton",
        "dismissButton",
        "icon",
        "content",
    )

    val DIRECT_CALIBRATED_FOREGROUND_TOKENS: Set<String> = setOf(
        "onSurface",
        "onSurfaceVariant",
        "primary",
        "secondary",
        "tertiary",
        "error",
    )

    val ON_CONTAINER_FOREGROUND_TOKENS: Set<String> = setOf(
        "onPrimaryContainer",
        "onSecondaryContainer",
        "onTertiaryContainer",
        "onErrorContainer",
    )

    val CALIBRATED_FOREGROUND_TOKENS: Set<String> =
        DIRECT_CALIBRATED_FOREGROUND_TOKENS + ON_CONTAINER_FOREGROUND_TOKENS

    private val LIQUID_GLASS_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])themedLiquidGlass\s*\(""")
    private val CALIBRATED_HOST_REGEX = Regex("""(?<![A-Za-z0-9_])(ThemedFrostedGlassHost|FrostedBackdropScope)\s*\(""")
    private val FROSTED_HOST_CALL_REGEX = Regex(
        """(?<![A-Za-z0-9_.])(${FROSTED_HOST_COMPOSABLES.joinToString("|")})\s*(?=[({])""",
    )
    private val NAMED_ARG_PREFIX_REGEX = Regex("""^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=""")
    private val COLOR_SCHEME_VAL_REGEX = Regex(
        """\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::\s*[A-Za-z0-9_.<>?]+)?\s*=\s*(?:MaterialTheme\.colorScheme|LocalLinkpointColorScheme\.current)\b(?!\s*\.)""",
    )
    private val DIRECT_FOREGROUND_TOKEN_REGEX = Regex(
        """(?<![A-Za-z0-9_.])([A-Za-z_][A-Za-z0-9_]*)\.(${DIRECT_CALIBRATED_FOREGROUND_TOKENS.joinToString("|")})\b""",
    )
    private val FOREGROUND_TOKEN_REGEX = Regex(
        """(?<![A-Za-z0-9_.])([A-Za-z_][A-Za-z0-9_]*)\.(${CALIBRATED_FOREGROUND_TOKENS.joinToString("|")})\b""",
    )
    private val DIRECT_COLOR_SCHEME_FOREGROUND_REGEX = Regex(
        """\b(?:MaterialTheme\.colorScheme|LocalLinkpointColorScheme\.current)\.(${CALIBRATED_FOREGROUND_TOKENS.joinToString("|")})\b""",
    )
    private val LOCAL_VAR_DECL_REGEX = Regex(
        """(?<![A-Za-z0-9_.])\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::\s*([^=\n]+?))?\s*=(?!=)""",
    )
    private val NON_COLOR_INIT_CONTENT_REGEX = Regex(
        """(?<![A-Za-z0-9_.])Modifier(?:\s*\.|\b)|(?<![A-Za-z0-9_])(?:BorderStroke|SpanStyle|TextStyle|ParagraphStyle|AnnotatedString|buildAnnotatedString|panelChromeStyle|resolve[A-Za-z0-9_]*Style)\s*\(|[A-Za-z0-9_]*Transformation\b|\.\s*borderStroke\s*\(|[A-Za-z_][A-Za-z0-9_]*Style\s*\.\s*copy\s*\(""",
    )
    private val MODIFIER_VAR_CHAIN_INIT_REGEX = Regex(
        """^[A-Za-z_][A-Za-z0-9_]*[Mm]odifier\s*\.""",
    )
    private val NON_COLOR_CONSTRUCTOR_INIT_REGEX = Regex(
        """^(?:BorderStroke|Brush\s*\.|TextStyle|SpanStyle|ParagraphStyle|AnnotatedString|buildAnnotatedString|ColorFilter\s*\.|Shadow|PathEffect\s*\.|Stroke|Fill|ButtonDefaults\s*\.|OutlinedButtonDefaults\s*\.|TextButtonDefaults\s*\.|CardDefaults\s*\.|SwitchDefaults\s*\.|CheckboxDefaults\s*\.|RadioButtonDefaults\s*\.|SliderDefaults\s*\.|TextFieldDefaults\s*\.|OutlinedTextFieldDefaults\s*\.|NavigationBarItemDefaults\s*\.|NavigationRailItemDefaults\s*\.|IconButtonDefaults\s*\.|FilterChipDefaults\s*\.|AssistChipDefaults\s*\.|InputChipDefaults\s*\.|SuggestionChipDefaults\s*\.|listOf|mutableListOf|setOf|mutableSetOf|mapOf|mutableMapOf|arrayOf|Pair|Triple)\b""",
    )
    private val NON_COLOR_FACTORY_INIT_REGEX = Regex(
        """^(?:parse[A-Z][A-Za-z0-9_]*|build[A-Z][A-Za-z0-9_]*|format[A-Z][A-Za-z0-9_]*)\s*\(""",
    )
    private val COLOR_TYPE_NAMES: Set<String> = setOf(
        "Color",
        "Color?",
        "androidx.compose.ui.graphics.Color",
        "androidx.compose.ui.graphics.Color?",
    )
    private val FUN_DECL_REGEX = Regex(
        """(?m)^[ \t]*(?:(?:public|internal|private|inline|override|suspend)\s+)*fun\s+(?:<[^>]+>\s+)?(?:([A-Za-z0-9_.]+)\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\(""",
    )

    fun resolveMainKotlinRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)

    fun resolveAppMainRoot(): File = resolveMainKotlinRoots().first()

    fun scanUncalibratedLiquidGlassDirectories(
        mainRoots: List<File> = resolveMainKotlinRoots(),
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        val seenFileNames = HashSet<String>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(mainRoots)) {
            seenFileNames += relativePath.substringAfterLast('/')
            violations += scanUncalibratedLiquidGlassSource(relativePath, file.readText())
        }
        for (allowedName in LIQUID_GLASS_ALLOWLIST.sorted()) {
            if (allowedName !in seenFileNames) {
                violations += Violation(
                    kind = ViolationKind.UNCALIBRATED_LIQUID_GLASS,
                    filePath = allowedName,
                    lineNumber = 1,
                    line = allowedName,
                    detail = "stale LIQUID_GLASS_ALLOWLIST entry (file not found in manifest parent src/main/kotlin roots)",
                )
            }
        }
        return violations
    }

    fun scanUncalibratedLiquidGlassDirectory(mainRoot: File): List<Violation> {
        val violations = mutableListOf<Violation>()
        mainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { file ->
                val relativePath = file.relativeTo(mainRoot).path.replace('\\', '/')
                violations += scanUncalibratedLiquidGlassSource(relativePath, file.readText())
            }
        return violations
    }

    fun loadRatchetManifest(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): RatchetManifest {
        val manifestFile = File(repoRoot, RATCHET_MANIFEST_REL_PATH)
        check(manifestFile.isFile) {
            "Could not locate $RATCHET_MANIFEST_REL_PATH under ${repoRoot.absolutePath}"
        }
        return parseRatchetManifest(manifestFile.readText(Charsets.UTF_8))
    }

    fun parseRatchetManifest(rawJson: String): RatchetManifest {
        val root = Json.parseToJsonElement(rawJson).jsonObject
        val schemaVersion = (root[SCHEMA_VERSION_KEY] as? JsonPrimitive)?.intOrNull
            ?: error("Manifest $RATCHET_MANIFEST_REL_PATH missing integer '$SCHEMA_VERSION_KEY'")
        check(schemaVersion == 1) {
            "Unsupported $RATCHET_MANIFEST_REL_PATH schema_version=$schemaVersion (expected 1)"
        }
        fun parseCaps(key: String): Map<String, Int> {
            val obj = root[key]?.jsonObject
                ?: error("Manifest $RATCHET_MANIFEST_REL_PATH missing '$key' object")
            val caps = LinkedHashMap<String, Int>()
            for ((path, value) in obj) {
                val count = (value as? JsonPrimitive)?.intOrNull
                    ?: error("Manifest '$key' entry '$path' must be an integer, got: $value")
                caps[path.replace('\\', '/')] = count
            }
            return caps
        }
        return RatchetManifest(
            schemaVersion = schemaVersion,
            outerColorSchemeCaptureCaps = parseCaps(OUTER_COLOR_SCHEME_CAPS_KEY),
            aliasedOuterColorCaptureCaps = parseCaps(ALIASED_OUTER_COLOR_CAPS_KEY),
        )
    }

    fun evaluateRatchet(
        label: String,
        violations: List<Violation>,
        recordedCaps: Map<String, Int>,
        existingRepoRelativePaths: Set<String>? = null,
    ): RatchetEvaluation {
        val byFile = violations.groupBy { it.filePath }
        val unlisted = LinkedHashMap<String, List<Violation>>()
        val exceeded = LinkedHashMap<String, Pair<Int, List<Violation>>>()
        val stale = LinkedHashMap<String, Pair<Int, Int>>()
        val invalid = mutableListOf<String>()

        for ((path, cap) in recordedCaps.toSortedMap()) {
            if (cap <= 0) {
                invalid += "$path has non-positive cap=$cap; remove zero/negative entries from $RATCHET_MANIFEST_REL_PATH"
                continue
            }
            if (existingRepoRelativePaths != null && path !in existingRepoRelativePaths) {
                invalid += "$path is listed in $RATCHET_MANIFEST_REL_PATH (cap=$cap) but was not found in scanned UI roots"
                continue
            }
            val actualItems = byFile[path].orEmpty()
            val actualCount = actualItems.size
            when {
                actualCount > cap -> exceeded[path] = cap to actualItems
                actualCount < cap -> stale[path] = cap to actualCount
            }
        }
        for ((path, actualItems) in byFile.toSortedMap()) {
            if (path !in recordedCaps) {
                unlisted[path] = actualItems
            }
        }
        return RatchetEvaluation(
            label = label,
            unlistedViolations = unlisted,
            exceededCaps = exceeded,
            staleCaps = stale,
            invalidCapEntries = invalid,
        )
    }

    fun scanOuterColorSchemeCapturesDirectories(
        mainRoots: List<File> = resolveMainKotlinRoots(),
        includeOnContainerTokens: Boolean = false,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(mainRoots)) {
            violations += scanOuterColorSchemeCapturesSource(
                filePath = relativePath,
                source = file.readText(),
                includeOnContainerTokens = includeOnContainerTokens,
            )
        }
        return violations
    }

    fun scanOuterColorSchemeCapturesRepoRelative(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
        mainRoots: List<File> = resolveMainKotlinRoots(repoRoot),
        includeOnContainerTokens: Boolean = true,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((repoRelativePath, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, mainRoots)) {
            violations += scanOuterColorSchemeCapturesSource(
                filePath = repoRelativePath,
                source = file.readText(),
                includeOnContainerTokens = includeOnContainerTokens,
            )
        }
        return violations
    }

    fun scanAliasedOuterColorCapturesDirectories(
        mainRoots: List<File> = resolveMainKotlinRoots(),
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(mainRoots)) {
            violations += scanAliasedOuterColorCapturesSource(
                filePath = relativePath,
                source = file.readText(),
            )
        }
        return violations
    }

    fun scanAliasedOuterColorCapturesRepoRelative(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
        mainRoots: List<File> = resolveMainKotlinRoots(repoRoot),
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((repoRelativePath, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, mainRoots)) {
            violations += scanAliasedOuterColorCapturesSource(
                filePath = repoRelativePath,
                source = file.readText(),
            )
        }
        return violations
    }

    fun scanGuardedOuterColorSchemeCaptures(
        mainRoots: List<File>,
        guardedTargets: List<Pair<String, String>>,
    ): List<Violation> = guardedTargets.flatMap { (relativePath, functionName) ->
        val file = UiSourceRootManifest.findFileInRoots(relativePath, mainRoots)
        require(file != null) {
            "Missing guarded source file '$relativePath' across manifest roots: ${mainRoots.map { it.path }}"
        }
        scanNamedFunctionOuterColorSchemeCaptures(
            filePath = relativePath,
            source = file.readText(),
            functionName = functionName,
        )
    }

    fun scanGuardedOuterColorSchemeCaptures(
        mainRoot: File,
        guardedTargets: List<Pair<String, String>>,
    ): List<Violation> = scanGuardedOuterColorSchemeCaptures(
        mainRoots = listOf(mainRoot),
        guardedTargets = guardedTargets,
    )

    fun scanGuardedAliasedOuterColorCaptures(
        mainRoots: List<File>,
        guardedTargets: List<Pair<String, String>>,
    ): List<Violation> = guardedTargets.flatMap { (relativePath, functionName) ->
        val file = UiSourceRootManifest.findFileInRoots(relativePath, mainRoots)
        require(file != null) {
            "Missing guarded source file '$relativePath' across manifest roots: ${mainRoots.map { it.path }}"
        }
        scanNamedFunctionAliasedOuterColorCaptures(
            filePath = relativePath,
            source = file.readText(),
            functionName = functionName,
        )
    }

    fun scanGuardedAliasedOuterColorCaptures(
        mainRoot: File,
        guardedTargets: List<Pair<String, String>>,
    ): List<Violation> = scanGuardedAliasedOuterColorCaptures(
        mainRoots = listOf(mainRoot),
        guardedTargets = guardedTargets,
    )

    fun scanGuardedAliasedOuterColorCapturesFiles(
        mainRoots: List<File>,
        guardedRelativePaths: List<String>,
    ): List<Violation> = guardedRelativePaths.flatMap { relativePath ->
        val file = UiSourceRootManifest.findFileInRoots(relativePath, mainRoots)
        require(file != null) {
            "Missing guarded source file '$relativePath' across manifest roots: ${mainRoots.map { it.path }}"
        }
        scanAliasedOuterColorCapturesSource(
            filePath = relativePath,
            source = file.readText(),
        )
    }

    fun scanUncalibratedLiquidGlassSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val fileName = filePath.substringAfterLast('/')
        if (fileName in LIQUID_GLASS_ALLOWLIST) {
            return emptyList()
        }
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val violations = mutableListOf<Violation>()
        val functions = extractTopLevelFunctions(sanitized)

        for (match in LIQUID_GLASS_CALL_REGEX.findAll(sanitized)) {
            val offset = match.range.first
            val prefixStart = (offset - 24).coerceAtLeast(0)
            val prefix = sanitized.substring(prefixStart, offset)
            if (prefix.contains("fun ")) {
                continue
            }
            val enclosing = functions.firstOrNull { offset in it.bodyStart..it.bodyEnd }
            if (enclosing != null && enclosing.receiverType == "Modifier") {
                continue
            }
            val scopeText = if (enclosing != null) {
                sanitized.substring(enclosing.bodyStart, enclosing.bodyEnd + 1)
            } else {
                sanitized
            }
            if (!CALIBRATED_HOST_REGEX.containsMatchIn(scopeText)) {
                val lineNumber = countNewlinesBefore(source, offset) + 1
                violations += Violation(
                    kind = ViolationKind.UNCALIBRATED_LIQUID_GLASS,
                    filePath = filePath,
                    lineNumber = lineNumber,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                    detail = "themedLiquidGlass( called without ThemedFrostedGlassHost or FrostedBackdropScope",
                )
            }
        }
        return violations
    }

    fun scanOuterColorSchemeCapturesSource(
        filePath: String,
        source: String,
        includeOnContainerTokens: Boolean = true,
    ): List<Violation> {
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val functions = extractTopLevelFunctions(sanitized)
        val violations = mutableListOf<Violation>()
        val tokenRegex = if (includeOnContainerTokens) FOREGROUND_TOKEN_REGEX else DIRECT_FOREGROUND_TOKEN_REGEX
        for (fn in functions) {
            violations += scanFunctionRangeForOuterColorSchemeCaptures(
                filePath = filePath,
                source = source,
                sanitized = sanitized,
                rawLines = rawLines,
                rangeStart = fn.bodyStart,
                rangeEnd = fn.bodyEnd,
                tokenRegex = tokenRegex,
            )
        }
        return violations
    }

    fun scanThemedSurfaceOuterColorSchemeCaptures(
        filePath: String,
        source: String,
    ): List<Violation> = scanOuterColorSchemeCapturesSource(filePath, source)

    fun scanNamedFunctionOuterColorSchemeCaptures(
        filePath: String,
        source: String,
        functionName: String,
        includeOnContainerTokens: Boolean = true,
    ): List<Violation> {
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val functions = extractTopLevelFunctions(sanitized).filter { it.name == functionName }
        require(functions.isNotEmpty()) {
            "Expected function $functionName in $filePath"
        }
        val violations = mutableListOf<Violation>()
        val tokenRegex = if (includeOnContainerTokens) FOREGROUND_TOKEN_REGEX else DIRECT_FOREGROUND_TOKEN_REGEX
        for (fn in functions) {
            violations += scanFunctionRangeForOuterColorSchemeCaptures(
                filePath = filePath,
                source = source,
                sanitized = sanitized,
                rawLines = rawLines,
                rangeStart = fn.bodyStart,
                rangeEnd = fn.bodyEnd,
                tokenRegex = tokenRegex,
            )
        }
        return violations
    }

    fun scanAliasedOuterColorCapturesSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val functions = extractTopLevelFunctions(sanitized)
        val violations = mutableListOf<Violation>()
        for (fn in functions) {
            violations += scanFunctionRangeForAliasedOuterColorCaptures(
                filePath = filePath,
                source = source,
                sanitized = sanitized,
                rawLines = rawLines,
                rangeStart = fn.bodyStart,
                rangeEnd = fn.bodyEnd,
            )
        }
        return violations
    }

    fun scanNamedFunctionAliasedOuterColorCaptures(
        filePath: String,
        source: String,
        functionName: String,
    ): List<Violation> {
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val functions = extractTopLevelFunctions(sanitized).filter { it.name == functionName }
        require(functions.isNotEmpty()) {
            "Expected function $functionName in $filePath"
        }
        val violations = mutableListOf<Violation>()
        for (fn in functions) {
            violations += scanFunctionRangeForAliasedOuterColorCaptures(
                filePath = filePath,
                source = source,
                sanitized = sanitized,
                rawLines = rawLines,
                rangeStart = fn.bodyStart,
                rangeEnd = fn.bodyEnd,
            )
        }
        return violations
    }

    private data class BraceSpan(
        val start: Int,
        val end: Int,
    )

    private data class ColorSchemeDecl(
        val varName: String,
        val offset: Int,
        val blockStart: Int,
        val blockEnd: Int,
    )

    private data class LocalVarDecl(
        val varName: String,
        val offset: Int,
        val nameOffset: Int,
        val blockStart: Int,
        val blockEnd: Int,
    )

    private data class AliasedColorDecl(
        val varName: String,
        val offset: Int,
        val blockStart: Int,
        val blockEnd: Int,
        val sourceToken: String,
    )

    private data class SlotLambdaSpan(
        val slotName: String,
        val start: Int,
        val end: Int,
    )

    private data class FrostedHostCall(
        val hostName: String,
        val callOffset: Int,
        val slotLambdas: List<SlotLambdaSpan>,
    )

    private fun extractFrostedHostCalls(
        sanitized: String,
        rangeStart: Int,
        rangeEnd: Int,
    ): List<FrostedHostCall> {
        val fnSlice = sanitized.substring(rangeStart, rangeEnd + 1)
        val hostCalls = mutableListOf<FrostedHostCall>()
        for (match in FROSTED_HOST_CALL_REGEX.findAll(fnSlice)) {
            val callOffset = rangeStart + match.range.first
            val prefixStart = (callOffset - 24).coerceAtLeast(rangeStart)
            val prefix = sanitized.substring(prefixStart, callOffset)
            if (prefix.contains("fun ")) {
                continue
            }
            val hostName = match.groupValues[1]
            val afterName = rangeStart + match.range.last + 1
            if (afterName > rangeEnd) continue

            val slotLambdas = mutableListOf<SlotLambdaSpan>()
            when (sanitized[afterName]) {
                '(' -> {
                    val closeParen = findMatchingDelimiter(sanitized, afterName, '(', ')', rangeEnd)
                    if (closeParen == -1) continue
                    slotLambdas += extractNamedSlotLambdas(sanitized, afterName, closeParen)
                    var trailing = closeParen + 1
                    while (trailing <= rangeEnd && sanitized[trailing].isWhitespace()) {
                        trailing++
                    }
                    if (trailing <= rangeEnd && sanitized[trailing] == '{') {
                        val lambdaEnd = findMatchingDelimiter(sanitized, trailing, '{', '}', rangeEnd)
                        if (lambdaEnd != -1) {
                            slotLambdas += SlotLambdaSpan("content", trailing, lambdaEnd)
                        }
                    }
                }

                '{' -> {
                    val lambdaEnd = findMatchingDelimiter(sanitized, afterName, '{', '}', rangeEnd)
                    if (lambdaEnd != -1) {
                        slotLambdas += SlotLambdaSpan("content", afterName, lambdaEnd)
                    }
                }
            }
            if (slotLambdas.isNotEmpty()) {
                hostCalls += FrostedHostCall(
                    hostName = hostName,
                    callOffset = callOffset,
                    slotLambdas = slotLambdas,
                )
            }
        }
        return hostCalls
    }

    private fun extractColorSchemeDecls(
        sanitized: String,
        rangeStart: Int,
        rangeEnd: Int,
        braceSpans: List<BraceSpan>,
    ): List<ColorSchemeDecl> {
        val fnSlice = sanitized.substring(rangeStart, rangeEnd + 1)
        val colorSchemeDecls = mutableListOf<ColorSchemeDecl>()
        for (declMatch in COLOR_SCHEME_VAL_REGEX.findAll(fnSlice)) {
            val offset = rangeStart + declMatch.range.first
            val varName = declMatch.groupValues[1]
            val enclosing = braceSpans
                .filter { offset in it.start..it.end }
                .minByOrNull { it.end - it.start }
                ?: BraceSpan(rangeStart, rangeEnd)
            colorSchemeDecls += ColorSchemeDecl(
                varName = varName,
                offset = offset,
                blockStart = enclosing.start,
                blockEnd = enclosing.end,
            )
        }
        return colorSchemeDecls
    }

    private fun scanFunctionRangeForOuterColorSchemeCaptures(
        filePath: String,
        source: String,
        sanitized: String,
        rawLines: List<String>,
        rangeStart: Int,
        rangeEnd: Int,
        tokenRegex: Regex = FOREGROUND_TOKEN_REGEX,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        val braceSpans = buildBraceSpans(sanitized, rangeStart, rangeEnd)
        val hostCalls = extractFrostedHostCalls(sanitized, rangeStart, rangeEnd)
        if (hostCalls.isEmpty()) return emptyList()

        val allHostLambdas = hostCalls.flatMap { it.slotLambdas }
        val colorSchemeDecls = extractColorSchemeDecls(sanitized, rangeStart, rangeEnd, braceSpans)
        if (colorSchemeDecls.isEmpty()) return emptyList()

        for (call in hostCalls) {
            // Skip nested frosted hosts inside an already-calibrated outer frosted host lambda;
            // any uncalibrated outer capture from outside the outermost host is already checked
            // by the outermost host's lambda scan, while captures taken inside the outer host
            // remain legal inside nested hosts.
            val nestedInOuterHost = allHostLambdas.any { span ->
                call.callOffset > span.start && call.callOffset < span.end
            }
            if (nestedInOuterHost) continue

            val outerCsVars = colorSchemeDecls
                .filter { decl ->
                    decl.offset < call.callOffset &&
                        call.callOffset in decl.blockStart..decl.blockEnd
                }
                .map { it.varName }
                .toSet()
            if (outerCsVars.isEmpty()) continue

            for (slot in call.slotLambdas) {
                val innerRebinds = colorSchemeDecls.filter { decl ->
                    decl.offset in slot.start..slot.end
                }
                val lambdaBody = sanitized.substring(slot.start + 1, slot.end)
                for (fgMatch in tokenRegex.findAll(lambdaBody)) {
                    val varName = fgMatch.groupValues[1]
                    if (varName !in outerCsVars) continue
                    val absoluteOffset = slot.start + 1 + fgMatch.range.first
                    val isRebound = innerRebinds.any { rebind ->
                        rebind.varName == varName &&
                            rebind.offset < absoluteOffset &&
                            absoluteOffset in rebind.blockStart..rebind.blockEnd
                    }
                    if (isRebound) continue

                    val lineNumber = countNewlinesBefore(source, absoluteOffset) + 1
                    val tokenName = fgMatch.groupValues[2]
                    val slotLabel = if (slot.slotName == "content") {
                        "${call.hostName} content lambda"
                    } else {
                        "${call.hostName} '${slot.slotName}' slot lambda"
                    }
                    violations += Violation(
                        kind = ViolationKind.OUTER_COLOR_SCHEME_CAPTURE,
                        filePath = filePath,
                        lineNumber = lineNumber,
                        line = rawLines.getOrElse(lineNumber - 1) { "" },
                        detail = "outer ColorScheme variable '$varName.$tokenName' read inside $slotLabel; " +
                            "re-read MaterialTheme.colorScheme inside the frosted lambda instead",
                    )
                }
            }
        }
        return violations
    }

    private fun scanFunctionRangeForAliasedOuterColorCaptures(
        filePath: String,
        source: String,
        sanitized: String,
        rawLines: List<String>,
        rangeStart: Int,
        rangeEnd: Int,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        val braceSpans = buildBraceSpans(sanitized, rangeStart, rangeEnd)
        val hostCalls = extractFrostedHostCalls(sanitized, rangeStart, rangeEnd)
        if (hostCalls.isEmpty()) return emptyList()

        val allHostLambdas = hostCalls.flatMap { it.slotLambdas }
        val colorSchemeDecls = extractColorSchemeDecls(sanitized, rangeStart, rangeEnd, braceSpans)
        val colorSchemeOffsets = colorSchemeDecls.map { it.offset }.toSet()

        val fnSlice = sanitized.substring(rangeStart, rangeEnd + 1)
        val allLocalDecls = mutableListOf<LocalVarDecl>()
        val aliasedDecls = mutableListOf<AliasedColorDecl>()

        for (declMatch in LOCAL_VAR_DECL_REGEX.findAll(fnSlice)) {
            val declOffset = rangeStart + declMatch.range.first
            val nameGroup = declMatch.groups[1] ?: continue
            val varName = nameGroup.value
            val nameOffset = rangeStart + nameGroup.range.first
            val enclosing = braceSpans
                .filter { declOffset in it.start..it.end }
                .minByOrNull { it.end - it.start }
                ?: BraceSpan(rangeStart, rangeEnd)
            allLocalDecls += LocalVarDecl(
                varName = varName,
                offset = declOffset,
                nameOffset = nameOffset,
                blockStart = enclosing.start,
                blockEnd = enclosing.end,
            )

            if (declOffset in colorSchemeOffsets) continue

            val initStart = rangeStart + declMatch.range.last + 1
            var firstNonWs = initStart
            while (firstNonWs < enclosing.end && sanitized[firstNonWs].isWhitespace()) {
                firstNonWs++
            }
            if (firstNonWs >= enclosing.end || sanitized[firstNonWs] == '{') {
                // Skip lambda literals (e.g. `val slot: @Composable () -> Unit = { ... }`).
                continue
            }
            val initEnd = findInitializerEnd(sanitized, firstNonWs, enclosing.end)
            if (initEnd <= firstNonWs) continue
            val initText = sanitized.substring(firstNonWs, initEnd)
            val declaredType = declMatch.groups[2]?.value?.trim()
            if (isNonColorLocalDeclaration(declaredType, initText)) continue

            val inScopeCsVars = colorSchemeDecls
                .filter { csDecl ->
                    csDecl.offset < declOffset && declOffset in csDecl.blockStart..csDecl.blockEnd
                }
                .map { it.varName }
                .toSet()

            val directToken = DIRECT_COLOR_SCHEME_FOREGROUND_REGEX.find(initText)?.value
            val csToken = if (directToken == null && inScopeCsVars.isNotEmpty()) {
                FOREGROUND_TOKEN_REGEX.findAll(initText)
                    .firstOrNull { it.groupValues[1] in inScopeCsVars }
                    ?.value
            } else {
                null
            }
            val transitiveAlias = if (directToken == null && csToken == null) {
                val inScopeAliases = aliasedDecls
                    .filter { alias ->
                        alias.offset < declOffset && declOffset in alias.blockStart..alias.blockEnd
                    }
                    .associateBy { it.varName }
                findReferencedAliasInSlice(initText, inScopeAliases.keys)
            } else {
                null
            }

            val sourceToken = directToken ?: csToken ?: transitiveAlias
            if (sourceToken != null) {
                aliasedDecls += AliasedColorDecl(
                    varName = varName,
                    offset = declOffset,
                    blockStart = enclosing.start,
                    blockEnd = enclosing.end,
                    sourceToken = sourceToken,
                )
            }
        }
        if (aliasedDecls.isEmpty()) return emptyList()

        for (call in hostCalls) {
            val nestedInOuterHost = allHostLambdas.any { span ->
                call.callOffset > span.start && call.callOffset < span.end
            }
            if (nestedInOuterHost) continue

            val outerAliasesByName = LinkedHashMap<String, AliasedColorDecl>()
            for (alias in aliasedDecls) {
                if (alias.offset < call.callOffset && call.callOffset in alias.blockStart..alias.blockEnd) {
                    outerAliasesByName[alias.varName] = alias
                }
            }
            if (outerAliasesByName.isEmpty()) continue

            val aliasRefRegex = Regex(
                """(?<![A-Za-z0-9_.])(${outerAliasesByName.keys.joinToString("|") { Regex.escape(it) }})(?![A-Za-z0-9_])""",
            )

            for (slot in call.slotLambdas) {
                val innerDecls = allLocalDecls.filter { decl ->
                    decl.offset in slot.start..slot.end
                }
                val innerDeclNameOffsets = innerDecls.map { it.nameOffset }.toSet()
                val lambdaBody = sanitized.substring(slot.start + 1, slot.end)

                for (refMatch in aliasRefRegex.findAll(lambdaBody)) {
                    val varName = refMatch.groupValues[1]
                    val absoluteOffset = slot.start + 1 + refMatch.range.first
                    val absoluteEnd = slot.start + 1 + refMatch.range.last + 1

                    if (absoluteOffset in innerDeclNameOffsets) continue
                    if (isNamedArgumentOrAssignmentTarget(sanitized, absoluteEnd, slot.end)) continue

                    val isRebound = innerDecls.any { rebind ->
                        rebind.varName == varName &&
                            rebind.offset < absoluteOffset &&
                            absoluteOffset in rebind.blockStart..rebind.blockEnd
                    }
                    if (isRebound) continue

                    val alias = outerAliasesByName[varName] ?: continue
                    val lineNumber = countNewlinesBefore(source, absoluteOffset) + 1
                    val slotLabel = if (slot.slotName == "content") {
                        "${call.hostName} content lambda"
                    } else {
                        "${call.hostName} '${slot.slotName}' slot lambda"
                    }
                    violations += Violation(
                        kind = ViolationKind.ALIASED_OUTER_COLOR_CAPTURE,
                        filePath = filePath,
                        lineNumber = lineNumber,
                        line = rawLines.getOrElse(lineNumber - 1) { "" },
                        detail = "outer aliased Color local '$varName' (from '${alias.sourceToken}') read inside $slotLabel; " +
                            "re-read calibrated MaterialTheme.colorScheme or LocalContentColor.current inside the frosted lambda instead",
                    )
                }
            }
        }
        return violations
    }

    private fun isNonColorLocalDeclaration(
        declaredType: String?,
        initText: String,
    ): Boolean {
        if (!declaredType.isNullOrBlank()) {
            val normalizedType = declaredType.replace(Regex("""\s+"""), "")
            if (normalizedType !in COLOR_TYPE_NAMES) {
                return true
            }
        }
        val trimmedInit = initText.trimStart()
        if (NON_COLOR_INIT_CONTENT_REGEX.containsMatchIn(trimmedInit) ||
            MODIFIER_VAR_CHAIN_INIT_REGEX.containsMatchIn(trimmedInit) ||
            NON_COLOR_CONSTRUCTOR_INIT_REGEX.containsMatchIn(trimmedInit) ||
            NON_COLOR_FACTORY_INIT_REGEX.containsMatchIn(trimmedInit)
        ) {
            return true
        }
        return false
    }

    private fun findInitializerEnd(
        sanitized: String,
        start: Int,
        limit: Int,
    ): Int {
        var i = start
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        while (i < limit) {
            when (val ch = sanitized[i]) {
                '(' -> parenDepth++

                ')' -> {
                    if (parenDepth == 0) return i
                    parenDepth--
                }

                '{' -> braceDepth++

                '}' -> {
                    if (braceDepth == 0) return i
                    braceDepth--
                }

                '[' -> bracketDepth++

                ']' -> {
                    if (bracketDepth == 0) return i
                    bracketDepth--
                }

                ';' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    return i
                }

                '\n' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    if (!continuesOnNextLine(sanitized, i, start, limit)) {
                        return i
                    }
                }
            }
            i++
        }
        return limit
    }

    private fun continuesOnNextLine(
        sanitized: String,
        newlineIndex: Int,
        exprStart: Int,
        limit: Int,
    ): Boolean {
        var prev = newlineIndex - 1
        while (prev >= exprStart && (sanitized[prev] == ' ' || sanitized[prev] == '\t' || sanitized[prev] == '\r')) {
            prev--
        }
        if (prev >= exprStart) {
            val prevCh = sanitized[prev]
            if (prevCh in setOf('=', '?', ':', '+', '-', '*', '/', ',', '|', '&', '>')) {
                return true
            }
        }
        var next = newlineIndex + 1
        while (next < limit && (sanitized[next] == ' ' || sanitized[next] == '\t' || sanitized[next] == '\r')) {
            next++
        }
        if (next >= limit) return false
        val rest = sanitized.substring(next, (next + 6).coerceAtMost(limit))
        if (rest.startsWith(".") || rest.startsWith("?.") || rest.startsWith("?:") ||
            rest.startsWith("||") || rest.startsWith("&&")
        ) {
            return true
        }
        if (rest.startsWith("else") && (rest.length == 4 || (!rest[4].isLetterOrDigit() && rest[4] != '_'))) {
            return true
        }
        return false
    }

    private fun findReferencedAliasInSlice(
        slice: String,
        aliasNames: Set<String>,
    ): String? {
        if (aliasNames.isEmpty()) return null
        val regex = Regex(
            """(?<![A-Za-z0-9_.])(${aliasNames.joinToString("|") { Regex.escape(it) }})(?![A-Za-z0-9_])""",
        )
        for (match in regex.findAll(slice)) {
            val after = match.range.last + 1
            if (!isNamedArgumentOrAssignmentTarget(slice, after, slice.length)) {
                return match.groupValues[1]
            }
        }
        return null
    }

    private fun isNamedArgumentOrAssignmentTarget(
        text: String,
        afterIdentifier: Int,
        limit: Int,
    ): Boolean {
        var i = afterIdentifier
        while (i < limit && (text[i] == ' ' || text[i] == '\t')) {
            i++
        }
        if (i >= limit || text[i] != '=') return false
        return i + 1 >= limit || text[i + 1] != '='
    }

    private fun buildBraceSpans(
        sanitized: String,
        rangeStart: Int,
        rangeEnd: Int,
    ): List<BraceSpan> {
        val stack = ArrayDeque<Int>()
        val spans = mutableListOf<BraceSpan>()
        for (i in rangeStart..rangeEnd) {
            when (sanitized[i]) {
                '{' -> stack.addLast(i)

                '}' -> if (stack.isNotEmpty()) {
                    spans += BraceSpan(stack.removeLast(), i)
                }
            }
        }
        return spans
    }

    private fun extractNamedSlotLambdas(
        sanitized: String,
        openParen: Int,
        closeParen: Int,
    ): List<SlotLambdaSpan> {
        val lambdas = mutableListOf<SlotLambdaSpan>()
        val args = mutableListOf<Pair<Int, Int>>()
        var i = openParen + 1
        var parenDepth = 0
        var braceDepth = 0
        var argStart = i
        while (i < closeParen) {
            when (sanitized[i]) {
                '(' -> parenDepth++

                ')' -> parenDepth--

                '{' -> braceDepth++

                '}' -> braceDepth--

                ',' -> if (parenDepth == 0 && braceDepth == 0) {
                    args += argStart to i
                    argStart = i + 1
                }
            }
            i++
        }
        if (argStart < closeParen) {
            args += argStart to closeParen
        }

        for ((aStart, aEnd) in args) {
            val segment = sanitized.substring(aStart, aEnd)
            val prefixMatch = NAMED_ARG_PREFIX_REGEX.find(segment) ?: continue
            val slotName = prefixMatch.groupValues[1]
            if (slotName !in FROSTED_HOST_NAMED_SLOTS) continue
            var j = aStart + prefixMatch.range.last + 1
            while (j < aEnd) {
                if (sanitized[j] == '{') {
                    val blockEnd = findMatchingDelimiter(sanitized, j, '{', '}', aEnd - 1)
                    if (blockEnd != -1) {
                        lambdas += SlotLambdaSpan(slotName, j, blockEnd)
                        j = blockEnd + 1
                        continue
                    }
                }
                j++
            }
        }
        return lambdas
    }

    internal data class FunctionSpan(
        val name: String,
        val receiverType: String?,
        val bodyStart: Int,
        val bodyEnd: Int,
    )

    internal fun extractTopLevelFunctions(sanitized: String): List<FunctionSpan> {
        val spans = mutableListOf<FunctionSpan>()
        val n = sanitized.length
        for (match in FUN_DECL_REGEX.findAll(sanitized)) {
            val start = match.range.first
            // Skip nested functions inside an already-recorded top-level function body.
            if (spans.any { start in it.bodyStart..it.bodyEnd }) {
                continue
            }
            val openParen = sanitized.indexOf('(', match.range.last)
            if (openParen == -1) continue
            val closeParen = findMatchingDelimiter(sanitized, openParen, '(', ')', n - 1)
            if (closeParen == -1) continue
            var i = closeParen + 1
            while (i < n && sanitized[i] != '{' && sanitized[i] != '=') {
                i++
            }
            if (i >= n || sanitized[i] != '{') continue
            val bodyEnd = findMatchingDelimiter(sanitized, i, '{', '}', n - 1)
            if (bodyEnd == -1) continue
            val receiver = match.groupValues[1].ifBlank { null }
            val name = match.groupValues[2]
            spans += FunctionSpan(
                name = name,
                receiverType = receiver,
                bodyStart = i,
                bodyEnd = bodyEnd,
            )
        }
        return spans
    }

    private fun findMatchingDelimiter(
        text: String,
        openIndex: Int,
        openChar: Char,
        closeChar: Char,
        limit: Int,
    ): Int {
        var depth = 0
        var i = openIndex
        val max = limit.coerceAtMost(text.length - 1)
        while (i <= max) {
            when (text[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    internal fun maskCommentsAndStrings(source: String): String {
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

    internal fun countNewlinesBefore(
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
