package app.linkpoint.core

import java.io.File

/**
 * Structural static guardrail scanner ensuring non-test composables across all UI module roots
 * declared in `tools/ci/ui_token_exemption_manifest.json` do not hand-roll collapsible accordion
 * headers by pairing `LinkpointIcons.Nav.ExpandLess` and `LinkpointIcons.Nav.ExpandMore` with raw
 * `Text(...)` outside [app.linkpoint.viewer.ui.components.ThemedAccordionSection] or
 * [app.linkpoint.viewer.ui.components.ThemedAccordionHeader].
 *
 * Pre-existing non-accordion / HUD / entity-row sites are tracked in [EXEMPT_NON_ACCORDION_FILES]
 * as a ratchet allowlist (verified for staleness by unit tests) so newly written and migrated
 * collapsible sections must always use `ThemedAccordionSection` or `ThemedAccordionHeader`.
 */
object ThemedAccordionHeaderGuardrailScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: " +
            "Hand-rolled collapsible header pairs LinkpointIcons.Nav.ExpandLess/ExpandMore with raw Text. " +
            "Use ThemedAccordionSection or ThemedAccordionHeader instead -> ${line.trim()}"
    }

    private const val ACCORDION_COMPONENT_FILE_SUFFIX = "/ThemedAccordionSection.kt"
    private const val THEME_MODULE_PREFIX = "viewer-theme/"

    /**
     * Ratchet allowlist of pre-existing non-accordion sites (HUD overlays, entity list cards,
     * dropdown pickers, and dialog sub-disclosures). None of the migrated accordion files may
     * appear here, and any file migrated in the future must be removed from this set.
     */
    val EXEMPT_NON_ACCORDION_FILES: Set<String> = setOf(
        "app/src/main/kotlin/app/linkpoint/viewer/ui/ImMerchantContextBar.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryGridAndRecents.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/ProfileCards.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/SoundUiSoundsTab.kt",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/OutfitLookbookSheet.kt",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/SavedOutfitLookbookCard.kt",
        "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/SettingsThemeStyleCards.kt",
        "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/PresenceSettingsDialog.kt",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldLagMeterOverlay.kt",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldPerformanceOverlay.kt",
        "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/RegionRestartEvacuationUi.kt",
        "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/components/ParcelAudioBar.kt",
    )

    private val EXPAND_LESS_REGEX = Regex("""(?<![A-Za-z0-9_.])LinkpointIcons\.Nav\.ExpandLess\b""")
    private val EXPAND_MORE_REGEX = Regex("""(?<![A-Za-z0-9_.])LinkpointIcons\.Nav\.ExpandMore\b""")
    private val RAW_TEXT_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])Text\s*\(""")
    private val BUTTON_WRAPPER_REGEX = Regex("""(?<![A-Za-z0-9_.])(ThemedButton|ThemedIconButton)\s*\(""")
    private val ROW_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])Row\b""")

    fun resolveMainKotlinRoots(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<File> = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)

    fun scanManifestUiModules(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<Violation> {
        val mainRoots = resolveMainKotlinRoots(repoRoot)
        check(mainRoots.isNotEmpty()) {
            "Expected at least one main Kotlin root from ${UiSourceRootManifest.MANIFEST_REL_PATH} under ${repoRoot.absolutePath}"
        }
        val violations = mutableListOf<Violation>()
        for ((repoRelativePath, file) in UiSourceRootManifest.listRepoRelativeMainKotlinFiles(repoRoot)) {
            if (isAlwaysSkippedFile(repoRelativePath) || repoRelativePath in EXEMPT_NON_ACCORDION_FILES) {
                continue
            }
            violations += scanSource(repoRelativePath, file.readText())
        }
        return violations
    }

    fun findStaleExemptions(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<String> {
        val filesByRelPath = UiSourceRootManifest.listRepoRelativeMainKotlinFiles(repoRoot).toMap()
        return EXEMPT_NON_ACCORDION_FILES.sorted().filter { relPath ->
            val file = filesByRelPath[relPath]
            file == null || scanSource(relPath, file.readText()).isEmpty()
        }
    }

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val masked = KotlinSourceMasking.maskCommentsAndStrings(source)
        val buttonRanges = findCallTrailingLambdaRanges(masked, BUTTON_WRAPPER_REGEX)
        val rawLines = source.lines()
        val lineStarts = computeLineStartOffsets(source)
        val violations = mutableListOf<Violation>()
        val reportedOffsets = mutableSetOf<Int>()

        for (expandLessMatch in EXPAND_LESS_REGEX.findAll(masked)) {
            val matchOffset = expandLessMatch.range.first
            if (buttonRanges.any { matchOffset in it }) {
                continue
            }
            // Check that ExpandMore appears near ExpandLess (e.g., if (expanded) ExpandLess else ExpandMore).
            val pairWindowStart = (matchOffset - 160).coerceAtLeast(0)
            val pairWindowEnd = (expandLessMatch.range.last + 160).coerceAtMost(masked.length)
            val pairWindow = masked.substring(pairWindowStart, pairWindowEnd)
            if (!EXPAND_MORE_REGEX.containsMatchIn(pairWindow)) {
                continue
            }

            // Check whether a raw Text(...) call is paired in the same enclosing Row { ... } block
            // or nearby header block (outside ThemedButton / ThemedIconButton).
            val enclosingRowRange = findInnermostEnclosingRowRange(masked, matchOffset)
            val searchRegion = if (enclosingRowRange != null) {
                masked.substring(enclosingRowRange.first, enclosingRowRange.last + 1)
            } else {
                val fallbackStart = (matchOffset - 800).coerceAtLeast(0)
                val fallbackEnd = (expandLessMatch.range.last + 200).coerceAtMost(masked.length)
                masked.substring(fallbackStart, fallbackEnd)
            }
            if (!RAW_TEXT_CALL_REGEX.containsMatchIn(searchRegion)) {
                continue
            }
            if (!reportedOffsets.add(matchOffset)) {
                continue
            }
            val lineNumber = lineNumberForOffset(lineStarts, matchOffset)
            val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
            violations += Violation(
                filePath = filePath,
                lineNumber = lineNumber,
                line = rawLine,
            )
        }
        return violations
    }

    private fun isAlwaysSkippedFile(repoRelativePath: String): Boolean = repoRelativePath.endsWith(ACCORDION_COMPONENT_FILE_SUFFIX) ||
        repoRelativePath == "ThemedAccordionSection.kt" ||
        repoRelativePath.startsWith(THEME_MODULE_PREFIX)

    private fun findCallTrailingLambdaRanges(
        masked: String,
        callRegex: Regex,
    ): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        for (match in callRegex.findAll(masked)) {
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingDelimiter(masked, openParenIdx, '(', ')') ?: continue
            val bodyOpenIdx = skipWhitespace(masked, closeParenIdx + 1)
            if (bodyOpenIdx >= masked.length || masked[bodyOpenIdx] != '{') {
                continue
            }
            val bodyCloseIdx = findMatchingDelimiter(masked, bodyOpenIdx, '{', '}') ?: continue
            ranges += bodyOpenIdx..bodyCloseIdx
        }
        return ranges
    }

    private fun findInnermostEnclosingRowRange(
        masked: String,
        offset: Int,
    ): IntRange? {
        var best: IntRange? = null
        for (rowMatch in ROW_CALL_REGEX.findAll(masked)) {
            var cursor = skipWhitespace(masked, rowMatch.range.last + 1)
            if (cursor < masked.length && masked[cursor] == '(') {
                val closeParen = findMatchingDelimiter(masked, cursor, '(', ')') ?: continue
                cursor = skipWhitespace(masked, closeParen + 1)
            }
            if (cursor >= masked.length || masked[cursor] != '{') {
                continue
            }
            val openBrace = cursor
            val closeBrace = findMatchingDelimiter(masked, openBrace, '{', '}') ?: continue
            if (offset in openBrace..closeBrace) {
                val candidate = openBrace..closeBrace
                if (best == null || (candidate.last - candidate.first) < (best.last - best.first)) {
                    best = candidate
                }
            }
        }
        return best
    }

    private fun skipWhitespace(
        text: String,
        startIdx: Int,
    ): Int {
        var idx = startIdx
        while (idx < text.length && text[idx].isWhitespace()) {
            idx++
        }
        return idx
    }

    private fun findMatchingDelimiter(
        text: String,
        openIdx: Int,
        openChar: Char,
        closeChar: Char,
    ): Int? {
        var depth = 0
        for (i in openIdx until text.length) {
            when (text[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) {
                        return i
                    }
                }
            }
        }
        return null
    }

    private fun computeLineStartOffsets(source: String): IntArray {
        val starts = mutableListOf(0)
        for (i in source.indices) {
            if (source[i] == '\n') {
                starts += i + 1
            }
        }
        return starts.toIntArray()
    }

    private fun lineNumberForOffset(
        lineStarts: IntArray,
        offset: Int,
    ): Int {
        var low = 0
        var high = lineStarts.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lineStarts[mid] <= offset) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return high + 1
    }
}
