package app.linkpoint.viewer

import java.io.File

/**
 * Static CI guardrail scanner enforcing that responsive internal two-pane branch splits in
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/` preserve pane composition state via
 * `MovableTwoPaneContainer`, `MovableListDetailContainer`, `MovableTwoPaneLayout`, or
 * `movableContentOf`, rather than re-instantiating panes in separate `if`/`else` branches.
 *
 * Placed in `world/src/testFixtures` alongside [TabletLayoutCoverageScanner] so guardrail tests
 * remain fast, self-contained, and compliant with `tools/ci/check_source_scraping_tests.py`.
 */
object ResponsiveTwoPaneMovableScanner {

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Responsive two-pane movable-container guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val BLOCK_COMMENT_RE = Regex("""/\*[\s\S]*?\*/""")
    private val LINE_COMMENT_RE = Regex("""//[^\n]*""")

    /**
     * Responsive split flag assignment or direct condition using `canUseInternalTwoPaneSplit*`,
     * `adaptiveSpec.twoColumn`, or `shouldStackPersistentBothHorizontally`.
     */
    private val SPLIT_FLAG_DECL_RE = Regex(
        """\bval\s+([A-Za-z_]\w*)\s*=\s*[^\n;]*(?:canUseInternalTwoPaneSplit(?:InPane)?|adaptiveSpec\.twoColumn|shouldStackPersistentBothHorizontally)""",
    )

    private val DIRECT_IF_SPLIT_RE = Regex(
        """\bif\s*\([^\n]*(?:canUseInternalTwoPaneSplit(?:InPane)?|adaptiveSpec\.twoColumn|shouldStackPersistentBothHorizontally)[^\n]*\)\s*\{""",
    )

    private val MOVABLE_PRIMITIVE_RE = Regex(
        """\b(?:MovableTwoPaneContainer|MovableListDetailContainer|MovableTwoPaneLayout|MovableFoldableHeaderList|rememberMovableHeaderSlot|rememberMovableSlot|movableContentOf)\b""",
    )

    private val FOLD_SEARCH_HEADER_CALL_RE = Regex(
        """\bshouldFoldSearchFilterHeaderIntoList\s*\(""",
    )

    private val FOLDABLE_HEADER_CONTAINER_RE = Regex(
        """\bMovableFoldableHeaderList\b""",
    )

    private val BRANCH_LAYOUT_CONTAINER_RE = Regex(
        """\b(?:Row|Column|ThemedBottomSheet)\s*\(""",
    )

    private val EXCLUDED_INFRA_FILES = setOf(
        "WindowPosture.kt",
        "FoldableTwoPaneScaffold.kt",
        "ThemedResponsiveContainers.kt",
    )

    /**
     * Legacy read-only / skin-specific files predating the movable-container guardrail.
     * Do NOT add new files here; new responsive two-pane screens must use
     * `MovableTwoPaneContainer`, `MovableListDetailContainer`, `MovableTwoPaneLayout`, or
     * `movableContentOf`.
     */
    private val LEGACY_UNMIGRATED_FILES = setOf(
        "DiagnosticsBreakdownPanels.kt",
    )

    fun resolveRepoRoot(): File = TabletLayoutCoverageScanner.resolveRepoRoot()

    fun stripComments(source: String): String = LINE_COMMENT_RE.replace(BLOCK_COMMENT_RE.replace(source, ""), "")

    /**
     * Scans a single Kotlin UI source file for unguarded responsive two-pane branch splits.
     */
    fun scanUiSource(fileName: String, source: String): List<String> {
        if (fileName in EXCLUDED_INFRA_FILES) return emptyList()
        val code = stripComments(source)
        val violations = mutableListOf<String>()

        // 1. Check direct `if (windowLayoutClass.canUseInternalTwoPaneSplit...()) { ... } else { ... }`
        for (match in DIRECT_IF_SPLIT_RE.findAll(code)) {
            val prefix = code.substring((match.range.first - 6).coerceAtLeast(0), match.range.first)
            if (prefix.trimEnd().endsWith("=")) continue
            val windowStart = (match.range.first - 1200).coerceAtLeast(0)
            val windowEnd = (match.range.last + 2500).coerceAtMost(code.length)
            val snippet = code.substring(windowStart, windowEnd)
            val branchSlice = code.substring(match.range.first, windowEnd)
            if (BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(branchSlice) &&
                !MOVABLE_PRIMITIVE_RE.containsMatchIn(snippet)
            ) {
                violations += "$fileName splits responsive two-pane layout in a direct conditional " +
                    "branch without MovableTwoPaneContainer, MovableListDetailContainer, " +
                    "MovableTwoPaneLayout, or movableContentOf."
            }
        }

        // 2. Check `val flag = ...canUseInternalTwoPaneSplit...` followed by `if (flag) { ... Row/Column/ThemedBottomSheet ... } else { ... }`
        for (decl in SPLIT_FLAG_DECL_RE.findAll(code)) {
            val flagName = decl.groupValues[1]
            val afterDecl = code.substring(decl.range.first, (decl.range.first + 4500).coerceAtMost(code.length))
            val ifFlagRe = Regex("""\bif\s*\(\s*!?\s*${Regex.escape(flagName)}(?:\s*&&[^)]*)?\)\s*\{""")
            val ifMatch = ifFlagRe.find(afterDecl) ?: continue
            val branchRegion = afterDecl.substring(ifMatch.range.first)
            val hasElse = Regex("""\}\s*else\b""").containsMatchIn(branchRegion)
            if (hasElse &&
                BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(branchRegion) &&
                !MOVABLE_PRIMITIVE_RE.containsMatchIn(afterDecl)
            ) {
                violations += "$fileName branches on responsive split flag '$flagName' across " +
                    "conditional Row/Column/ThemedBottomSheet branches without " +
                    "MovableTwoPaneContainer, MovableListDetailContainer, MovableTwoPaneLayout, " +
                    "or movableContentOf."
            }
        }

        return violations.distinct()
    }

    /**
     * Scans a single Kotlin UI source file for unguarded `shouldFoldSearchFilterHeaderIntoList`
     * usage that does not delegate header folding to `MovableFoldableHeaderList`.
     */
    fun scanFoldableSearchHeaderSource(fileName: String, source: String): List<String> {
        if (fileName in EXCLUDED_INFRA_FILES) return emptyList()
        val code = stripComments(source)
        if (!FOLD_SEARCH_HEADER_CALL_RE.containsMatchIn(code)) return emptyList()
        return if (FOLDABLE_HEADER_CONTAINER_RE.containsMatchIn(code)) {
            emptyList()
        } else {
            listOf(
                "$fileName calls shouldFoldSearchFilterHeaderIntoList without using " +
                    "MovableFoldableHeaderList to preserve search focus and scroll state.",
            )
        }
    }

    /**
     * Verifies that `Root.kt` wraps `LoginScreen` in `movableContentOf` across `loginSplitMode`
     * branches so switching between `DESKTOP_FLOATERS` and full-screen preserves login form state.
     */
    fun scanRootLoginSplit(rootSource: String): List<String> {
        val code = stripComments(rootSource)
        val loginSplitIdx = code.indexOf("loginSplitMode == SplitCockpitMode.DESKTOP_FLOATERS")
        if (loginSplitIdx < 0) return emptyList()
        val windowStart = (loginSplitIdx - 600).coerceAtLeast(0)
        val windowEnd = (loginSplitIdx + 600).coerceAtMost(code.length)
        val window = code.substring(windowStart, windowEnd)
        return if (window.contains("movableContentOf")) {
            emptyList()
        } else {
            listOf(
                "Root.kt switches LoginScreen across loginSplitMode == SplitCockpitMode.DESKTOP_FLOATERS " +
                    "without wrapping it in movableContentOf.",
            )
        }
    }

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val uiDir = File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui")
        require(uiDir.isDirectory) { "Missing UI source directory: ${uiDir.absolutePath}" }
        val violations = mutableListOf<String>()

        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.name }
            .forEach { file ->
                if (file.name in LEGACY_UNMIGRATED_FILES) return@forEach
                val source = file.readText()
                violations += scanUiSource(file.name, source)
                violations += scanFoldableSearchHeaderSource(file.name, source)
                if (file.name == "Root.kt" || file.name == "RootDestinationRouting.kt") {
                    violations += scanRootLoginSplit(source)
                }
            }

        return ScanReport(violations = violations)
    }
}
