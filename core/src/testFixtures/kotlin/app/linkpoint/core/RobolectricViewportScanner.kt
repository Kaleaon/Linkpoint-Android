package app.linkpoint.core

import java.io.File
import java.util.Properties
import kotlin.math.ceil

/**
 * Static scanner verifying that Robolectric Compose tests across UI modules do not request a root
 * `Modifier.size(width, height)` larger than their effective Robolectric window bounds.
 *
 * Effective bounds are resolved in Robolectric precedence order:
 * 1. `<module>/src/test/resources/robolectric.properties` (falling back to `320dp x 470dp` when absent)
 * 2. Class-level `@Config(qualifiers = ...)`
 * 3. Method-level `@Config(qualifiers = ...)` (overlays like `+de` / `+night` preserve inherited size)
 * 4. In-method `RuntimeEnvironment.setQualifiers(...)`
 */
object RobolectricViewportScanner {

    val ROBOLECTRIC_FALLBACK_BOUNDS: ViewportBounds = ViewportBounds(widthDp = 320, heightDp = 470)

    data class ViewportBounds(
        val widthDp: Int,
        val heightDp: Int,
    ) {
        override fun toString(): String = "${widthDp}dp x ${heightDp}dp"
    }

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val methodName: String,
        val requestedWidthDp: Int,
        val requestedHeightDp: Int,
        val effectiveBounds: ViewportBounds,
        val recommendedQualifier: String?,
    ) {
        override fun toString(): String {
            val suggestion = recommendedQualifier?.let {
                " Add @Config(qualifiers = \"$it\") or RuntimeEnvironment.setQualifiers(\"$it\")."
            } ?: " Add a canonical @Config(qualifiers = ...) large enough for this viewport."
            return "$filePath:$lineNumber ($methodName): Modifier.size($requestedWidthDp.dp, $requestedHeightDp.dp) " +
                "exceeds effective Robolectric window $effectiveBounds.$suggestion"
        }
    }

    private data class LineContext(
        val methodName: String,
        val effectiveBounds: ViewportBounds,
        val dynamicallyQualified: Boolean,
    )

    private val QUALIFIER_DIMS_REGEX = Regex("""\bw(\d+)dp-h(\d+)dp\b""")
    private val CONFIG_QUALIFIERS_REGEX = Regex("""@Config\s*\([^)]*qualifiers\s*=\s*"([^"]+)"""")
    private val SET_QUALIFIERS_CALL_REGEX = Regex("""RuntimeEnvironment\.setQualifiers\s*\(([^)]*)\)""")
    private val STRING_LITERAL_REGEX = Regex(""""([^"]+)"""")
    private val RUN_WITH_ROBOLECTRIC_REGEX = Regex(
        """@RunWith\s*\(\s*(?:org\.robolectric\.)?RobolectricTestRunner::class\s*\)""",
    )
    private val CLASS_DECL_REGEX = Regex("""^\s*(?:(?:public|internal|private|open|abstract|final)\s+)*class\s+([A-Za-z_][A-Za-z0-9_]*)""")
    private val FUN_DECL_REGEX = Regex("""^\s*(?:(?:public|internal|private|protected|override|suspend|open|final)\s+)*fun\s+(?:`([^`]+)`|([A-Za-z_][A-Za-z0-9_]*))\s*\(""")
    private val MODIFIER_SIZE_CALL_REGEX = Regex(
        """Modifier\.size\s*\(([^)]*)\)""",
        setOf(RegexOption.DOT_MATCHES_ALL),
    )
    private val POSITIONAL_SIZE_ARGS_REGEX = Regex("""^\s*(\d+(?:\.\d+)?)\.dp\s*,\s*(\d+(?:\.\d+)?)\.dp\s*,?\s*$""")
    private val NAMED_WIDTH_HEIGHT_ARGS_REGEX = Regex("""^\s*width\s*=\s*(\d+(?:\.\d+)?)\.dp\s*,\s*height\s*=\s*(\d+(?:\.\d+)?)\.dp\s*,?\s*$""")
    private val NAMED_HEIGHT_WIDTH_ARGS_REGEX = Regex("""^\s*height\s*=\s*(\d+(?:\.\d+)?)\.dp\s*,\s*width\s*=\s*(\d+(?:\.\d+)?)\.dp\s*,?\s*$""")

    /**
     * Explicit legacy baseline of pre-existing non-desktop Robolectric test files (keyed by
     * repository-relative path) that had `Modifier.size` mismatches prior to introducing or
     * broadening this guardrail.
     *
     * Do NOT add new files or desktop test files here; counts are strict upper bounds so legacy
     * files cannot regress while desktop suites and all new tests remain strictly enforced at 0.
     */
    val LEGACY_NON_DESKTOP_BASELINE: Map<String, Int> = mapOf(
        "app/src/test/kotlin/app/linkpoint/viewer/ui/AdaptiveSheetArchetypeMigrationRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/ChatScreenChromeAndDictationRobolectricTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/CompactChromeModalScrollRobolectricTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/CyberpunkShellTelemetryAndChromeRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/DebugSettingsCompactLayoutComposeRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/FrutigerAeroShellGeometryRobolectricTest.kt" to 3,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/Hud2dLayoutEditorComposeRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/HudLoupeAndMacrosComposeRobolectricTest.kt" to 3,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/LcarsWorldFrameAndPillsRobolectricTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/LiquidGlassControlsAndHudComposeRobolectricTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/MacAquaChromeAndGeometryRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/MetroShellCompactChromeRobolectricTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/MoreHubBadgeAndSubtitleAccessibilityComposeRobolectricTest.kt" to 3,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/PlanetScreenAndMyWorldTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/PoserDrawerPositionFlipImportComposeRobolectricTest.kt" to 3,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/PoserDrawerPublishAndCaptureComposeRobolectricTest.kt" to 13,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/PoserSilhouetteAndIkComposeRobolectricTest.kt" to 3,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/ResponsiveShellBreakpointsAndFocusRobolectricTest.kt" to 6,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/SettingsSearchAndRoutingTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/ShellDestinationBadgesRobolectricTest.kt" to 5,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/SoundRadarOverlayComposeRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/SpatialPinUiRobolectricTest.kt" to 5,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/SwissGridShellComposeRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/TabletRailNonOverflowContractRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/VoiceCaptionSpatialOverlayRobolectricTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/WorldHudDrawerParityComposeRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/WorldHudEscapeFocusReturnTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/WorldLagMeterComposeRobolectricTest.kt" to 2,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/WorldMinimapAutopilotHudTest.kt" to 1,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/WorldMinimapParcelInspectionTest.kt" to 5,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/WorldMinimapPerformanceTest.kt" to 4,
        "app/src/test/kotlin/app/linkpoint/viewer/ui/components/LiquidGlassDisabledFallbackRobolectricTest.kt" to 1,
        "feature-build-studio/src/test/kotlin/app/linkpoint/viewer/ui/ViewportGizmoOverlayDeferredReadsRobolectricTest.kt" to 4,
        "feature-world-tools/src/test/kotlin/app/linkpoint/viewer/ui/ProjectedOverlaysDeferredReadsRobolectricTest.kt" to 2,
        "feature-world-tools/src/test/kotlin/app/linkpoint/viewer/ui/VehicleCockpitOverlayComposeRobolectricTest.kt" to 2,
        "feature-world-tools/src/test/kotlin/app/linkpoint/viewer/ui/components/ThemedToolPanelCompactHeightRobolectricTest.kt" to 4,
    )

    fun parseQualifierBounds(qualifiers: String): ViewportBounds? {
        val match = QUALIFIER_DIMS_REGEX.find(qualifiers) ?: return null
        val width = match.groupValues[1].toIntOrNull() ?: return null
        val height = match.groupValues[2].toIntOrNull() ?: return null
        return ViewportBounds(widthDp = width, heightDp = height)
    }

    fun readDefaultBounds(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): ViewportBounds {
        val propsFile = File(repoRoot, "app/src/test/resources/robolectric.properties")
        require(propsFile.isFile) { "Missing robolectric.properties at ${propsFile.path}" }
        val props = Properties().apply { propsFile.inputStream().use { load(it) } }
        val qualifiers = props.getProperty("qualifiers")?.trim().orEmpty()
        return parseQualifierBounds(qualifiers)
            ?: error("Unable to parse default width/height qualifiers from ${propsFile.path}: '$qualifiers'")
    }

    /**
     * Resolve default Robolectric viewport bounds for [moduleDir] from
     * `<module>/src/test/resources/robolectric.properties`, falling back to
     * [ROBOLECTRIC_FALLBACK_BOUNDS] (`320dp x 470dp`) when no properties file or
     * width/height qualifier is declared.
     */
    fun readModuleDefaultBounds(moduleDir: File): ViewportBounds {
        val propsFile = File(moduleDir, "src/test/resources/robolectric.properties")
        if (!propsFile.isFile) {
            return ROBOLECTRIC_FALLBACK_BOUNDS
        }
        val props = Properties().apply { propsFile.inputStream().use { load(it) } }
        val qualifiers = props.getProperty("qualifiers")?.trim().orEmpty()
        if (qualifiers.isEmpty()) {
            return ROBOLECTRIC_FALLBACK_BOUNDS
        }
        return parseQualifierBounds(qualifiers) ?: ROBOLECTRIC_FALLBACK_BOUNDS
    }

    /**
     * Returns true when [source] declares `@RunWith(RobolectricTestRunner::class)` outside comments
     * and string literals.
     */
    fun isRobolectricTestSource(source: String): Boolean {
        val codeOnly = stripCommentsPreservingNewlines(source, stripStringLiterals = true)
        return RUN_WITH_ROBOLECTRIC_REGEX.containsMatchIn(codeOnly)
    }

    fun recommendCanonicalQualifier(
        requestedWidthDp: Int,
        requestedHeightDp: Int,
        canonicalQualifiers: Set<String>,
    ): String? {
        val candidates = canonicalQualifiers.mapNotNull { qualifier ->
            val bounds = parseQualifierBounds(qualifier) ?: return@mapNotNull null
            if (bounds.widthDp >= requestedWidthDp && bounds.heightDp >= requestedHeightDp) {
                qualifier to bounds
            } else {
                null
            }
        }
        return candidates
            .sortedWith(
                compareBy<Pair<String, ViewportBounds>>(
                    { (it.second.widthDp - requestedWidthDp) + (it.second.heightDp - requestedHeightDp) },
                    { it.second.widthDp * it.second.heightDp },
                    { it.first },
                ),
            )
            .firstOrNull()
            ?.first
    }

    fun verifyAppRobolectricViewports(
        canonicalQualifiers: Set<String>,
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
        legacyBaseline: Map<String, Int> = LEGACY_NON_DESKTOP_BASELINE,
    ): List<String> {
        val testRoots = UiSourceRootManifest.resolveTestKotlinRoots(repoRoot)
        require(testRoots.isNotEmpty()) {
            "No UI module src/test/kotlin roots found from ${UiSourceRootManifest.MANIFEST_REL_PATH} under ${repoRoot.path}"
        }

        val errors = mutableListOf<String>()
        for (testRoot in testRoots) {
            // <module>/src/test/kotlin -> <module>
            val moduleDir = testRoot.parentFile?.parentFile?.parentFile
                ?: error("Unable to resolve module directory for test root ${testRoot.path}")
            val defaultBounds = readModuleDefaultBounds(moduleDir)
            val kotlinFiles = UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, listOf(testRoot))

            for ((repoRelPath, file) in kotlinFiles) {
                val source = file.readText()
                if (!isRobolectricTestSource(source)) {
                    continue
                }
                val violations = scanSource(
                    filePath = repoRelPath,
                    source = source,
                    defaultBounds = defaultBounds,
                    canonicalQualifiers = canonicalQualifiers,
                )
                val allowedCount = legacyBaseline[repoRelPath] ?: 0
                if (violations.size > allowedCount) {
                    if (allowedCount == 0) {
                        violations.forEach { errors += it.toString() }
                    } else {
                        errors += "$repoRelPath: found ${violations.size} viewport clamping violation(s), exceeding legacy baseline of $allowedCount:\n" +
                            violations.joinToString("\n") { "  $it" }
                    }
                }
            }
        }

        return errors
    }

    fun scanSource(
        filePath: String,
        source: String,
        defaultBounds: ViewportBounds,
        canonicalQualifiers: Set<String>,
    ): List<Violation> {
        val uncommented = stripCommentsPreservingNewlines(source)
        val lines = uncommented.lines()
        val lineContexts = ArrayList<LineContext>(lines.size)

        var classBounds = defaultBounds
        var currentMethod = "<class>"
        var effectiveBounds = defaultBounds
        var dynamicallyQualified = false
        val pendingAnnotations = mutableListOf<String>()

        for (index in lines.indices) {
            val line = lines[index]
            val trimmed = line.trim()

            if (trimmed.startsWith("@")) {
                pendingAnnotations += trimmed
                lineContexts += LineContext(currentMethod, effectiveBounds, dynamicallyQualified)
                continue
            }

            if (trimmed.isEmpty()) {
                lineContexts += LineContext(currentMethod, effectiveBounds, dynamicallyQualified)
                continue
            }

            val classMatch = CLASS_DECL_REGEX.find(line)
            if (classMatch != null && !trimmed.contains("fun ")) {
                val annotationBlock = pendingAnnotations.joinToString(" ")
                val classConfigBounds = extractConfigBounds(annotationBlock)
                if (classConfigBounds != null) {
                    classBounds = classConfigBounds
                }
                effectiveBounds = classBounds
                dynamicallyQualified = false
                pendingAnnotations.clear()
                lineContexts += LineContext(currentMethod, effectiveBounds, dynamicallyQualified)
                continue
            }

            val funMatch = FUN_DECL_REGEX.find(line)
            if (funMatch != null) {
                val annotationBlock = pendingAnnotations.joinToString(" ")
                val methodName = funMatch.groupValues[1].ifEmpty { funMatch.groupValues[2] }
                currentMethod = methodName
                val methodConfigBounds = extractConfigBounds(annotationBlock)
                effectiveBounds = methodConfigBounds ?: classBounds
                dynamicallyQualified = false
                pendingAnnotations.clear()
                lineContexts += LineContext(currentMethod, effectiveBounds, dynamicallyQualified)
                continue
            }

            if (pendingAnnotations.isNotEmpty()) {
                pendingAnnotations.clear()
            }

            val setQualMatch = SET_QUALIFIERS_CALL_REGEX.find(line)
            if (setQualMatch != null) {
                val argExpr = setQualMatch.groupValues[1].trim()
                val literalMatch = STRING_LITERAL_REGEX.find(argExpr)
                if (literalMatch != null) {
                    val literalBounds = parseQualifierBounds(literalMatch.groupValues[1])
                    if (literalBounds != null) {
                        effectiveBounds = literalBounds
                        dynamicallyQualified = false
                    }
                } else if (argExpr.isNotEmpty()) {
                    dynamicallyQualified = true
                }
            }

            lineContexts += LineContext(currentMethod, effectiveBounds, dynamicallyQualified)
        }

        val lineStartOffsets = computeLineStartOffsets(uncommented)
        val violations = mutableListOf<Violation>()

        for (match in MODIFIER_SIZE_CALL_REGEX.findAll(uncommented)) {
            val (reqWidth, reqHeight) = parseModifierSizeArgs(match.groupValues[1]) ?: continue
            val startLineIndex = findLineIndexForOffset(lineStartOffsets, match.range.first)
            val context = lineContexts[startLineIndex]
            if (!context.dynamicallyQualified &&
                (reqWidth > context.effectiveBounds.widthDp || reqHeight > context.effectiveBounds.heightDp)
            ) {
                violations += Violation(
                    filePath = filePath,
                    lineNumber = startLineIndex + 1,
                    methodName = context.methodName,
                    requestedWidthDp = reqWidth,
                    requestedHeightDp = reqHeight,
                    effectiveBounds = context.effectiveBounds,
                    recommendedQualifier = recommendCanonicalQualifier(
                        requestedWidthDp = reqWidth,
                        requestedHeightDp = reqHeight,
                        canonicalQualifiers = canonicalQualifiers,
                    ),
                )
            }
        }

        return violations
    }

    private fun extractConfigBounds(annotationBlock: String): ViewportBounds? {
        val match = CONFIG_QUALIFIERS_REGEX.find(annotationBlock) ?: return null
        return parseQualifierBounds(match.groupValues[1])
    }

    private fun parseModifierSizeArgs(argsText: String): Pair<Int, Int>? {
        POSITIONAL_SIZE_ARGS_REGEX.matchEntire(argsText)?.let { match ->
            val w = ceil(match.groupValues[1].toDouble()).toInt()
            val h = ceil(match.groupValues[2].toDouble()).toInt()
            return w to h
        }
        NAMED_WIDTH_HEIGHT_ARGS_REGEX.matchEntire(argsText)?.let { match ->
            val w = ceil(match.groupValues[1].toDouble()).toInt()
            val h = ceil(match.groupValues[2].toDouble()).toInt()
            return w to h
        }
        NAMED_HEIGHT_WIDTH_ARGS_REGEX.matchEntire(argsText)?.let { match ->
            val h = ceil(match.groupValues[1].toDouble()).toInt()
            val w = ceil(match.groupValues[2].toDouble()).toInt()
            return w to h
        }
        return null
    }

    private fun computeLineStartOffsets(text: String): IntArray {
        val offsets = mutableListOf(0)
        for (i in text.indices) {
            if (text[i] == '\n') {
                offsets += i + 1
            }
        }
        return offsets.toIntArray()
    }

    private fun findLineIndexForOffset(lineStartOffsets: IntArray, offset: Int): Int {
        var low = 0
        var high = lineStartOffsets.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lineStartOffsets[mid] <= offset) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return high.coerceAtLeast(0)
    }

    private fun stripCommentsPreservingNewlines(
        source: String,
        stripStringLiterals: Boolean = false,
    ): String {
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
                    out.append(if (stripStringLiterals) "   " else "\"\"\"")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append(if (stripStringLiterals) "   " else "\"\"\"")
                            i += 3
                            break
                        }
                        out.append(if (stripStringLiterals && source[i] != '\n') ' ' else source[i])
                        i++
                    }
                }

                ch == '"' -> {
                    out.append(if (stripStringLiterals) ' ' else ch)
                    i++
                    while (i < n) {
                        val cur = source[i]
                        out.append(if (stripStringLiterals && cur != '\n') ' ' else cur)
                        i++
                        if (cur == '\\' && i < n) {
                            out.append(if (stripStringLiterals && source[i] != '\n') ' ' else source[i])
                            i++
                        } else if (cur == '"' || cur == '\n') {
                            break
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
}
