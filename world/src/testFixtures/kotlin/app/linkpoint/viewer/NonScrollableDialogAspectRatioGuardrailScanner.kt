package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner enforcing that [ThemedDialog] calls with
 * `scrollableBody = false`, [ThemedModalDialog] calls (including scrollable `verticalScroll`
 * bodies), [ThemedBottomSheet] calls, and [ModalBottomSheet] calls — along with same-file
 * helper composables reachable from their bodies — do not contain unbounded `.aspectRatio(...)`
 * views that can clip or overflow content or controls on compact landscape phone viewports.
 *
 * Placed in `world/src/testFixtures` alongside [CompactChromeLazyScrollGuardrailScanner] so
 * guardrail tests remain fast, self-contained, and compliant with
 * `tools/ci/check_source_scraping_tests.py`.
 */
object NonScrollableDialogAspectRatioGuardrailScanner {

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Dialog unbounded aspectRatio guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    /**
     * Audited legacy files outside the current fix scope that still contain an unbounded
     * `aspectRatio(...)` inside `ThemedDialog(..., scrollableBody = false)`, `ThemedModalDialog`,
     * `ThemedBottomSheet`, or `ModalBottomSheet` (or their same-file helpers).
     * Stale entries fail the scan once remediated so the allowlist ratchets downward.
     */
    val LEGACY_ALLOWLIST: Set<String> = setOf(
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/ChangeThumbnailSheet.kt",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InventoryTexturePreviewDialog.kt",
        "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/AlphaBodyMapSheet.kt",
    )

    private val THEMED_DIALOG_CALL_RE = Regex("""\bThemedDialog\s*\(""")
    private val THEMED_MODAL_DIALOG_CALL_RE = Regex("""\bThemedModalDialog\s*\(""")
    private val THEMED_BOTTOM_SHEET_CALL_RE = Regex("""\bThemedBottomSheet\s*\(""")
    private val MODAL_BOTTOM_SHEET_CALL_RE = Regex("""\bModalBottomSheet\s*\(""")
    private val SCROLLABLE_BODY_FALSE_RE = Regex("""\bscrollableBody\s*=\s*false\b""")
    private val ASPECT_RATIO_CALL_RE = Regex("""\.\s*aspectRatio\s*\(""")
    private val BOX_WITH_CONSTRAINTS_CALL_RE = Regex("""\bBoxWithConstraints\s*[({]""")
    private val FUNCTION_DECL_RE = Regex("""\bfun\s+(?:<[^>]+>\s*)?(?:[\w.<>,\s?]+\.)?([A-Za-z_]\w*)\s*\(""")
    private val IDENTIFIER_CALL_RE = Regex("""\b([A-Z][A-Za-z0-9_]*)\s*\(""")
    private val HEIGHT_BOUND_MODIFIER_RE = Regex(
        """\.\s*(?:heightIn|height|size|requiredHeight|requiredHeightIn|viewportBoundedAspectRatio|viewportBoundedHeightIn)\s*\(""",
    )

    val EXCLUDED_INFRA_FILES: Set<String> = setOf(
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedDialog.kt",
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedDialogsAndMenus.kt",
    )

    fun scanRepository(
        repoRoot: File = CompactChromeLazyScrollGuardrailScanner.resolveRepoRoot(),
        allowlist: Set<String> = LEGACY_ALLOWLIST,
        excludedInfraFiles: Set<String> = EXCLUDED_INFRA_FILES,
    ): ScanReport {
        val missingInfraViolations = excludedInfraFiles.sorted().mapNotNull { relPath ->
            if (!File(repoRoot, relPath).isFile) {
                "$relPath: stale EXCLUDED_INFRA_FILES entry (file does not exist on disk)"
            } else {
                null
            }
        }
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val fileSources = LinkedHashMap<String, String>()
        for ((relPath, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)) {
            fileSources[relPath] = file.readText()
        }
        val scanReport = scanSources(
            fileSources = fileSources,
            allowlist = allowlist,
            excludedInfraFiles = excludedInfraFiles,
        )
        return ScanReport(missingInfraViolations + scanReport.violations)
    }

    fun scanUiSource(
        relPath: String,
        source: String,
        allowlist: Set<String> = emptySet(),
    ): List<String> = scanSources(mapOf(relPath to source), allowlist).violations

    fun scanSources(
        fileSources: Map<String, String>,
        allowlist: Set<String> = LEGACY_ALLOWLIST,
        excludedInfraFiles: Set<String> = EXCLUDED_INFRA_FILES,
    ): ScanReport {
        val violations = mutableListOf<String>()
        val matchedAllowlist = mutableSetOf<String>()

        for ((relPath, source) in fileSources.entries.sortedBy { it.key }) {
            if (relPath in excludedInfraFiles) continue
            val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
            val fileViolations = findUnboundedAspectRatioViolations(relPath, masked)
            if (fileViolations.isNotEmpty()) {
                if (relPath in allowlist) {
                    matchedAllowlist += relPath
                } else {
                    violations += fileViolations
                }
            }
        }

        for (relPath in allowlist.sorted()) {
            if (relPath !in matchedAllowlist) {
                violations += "$relPath: stale non-scrollable dialog aspectRatio allowlist entry " +
                    "(0 remaining unbounded aspectRatio calls; remove from allowlist)"
            }
        }

        return ScanReport(violations)
    }

    private fun findUnboundedAspectRatioViolations(
        relPath: String,
        masked: String,
    ): List<String> {
        val violations = mutableListOf<String>()
        val reportedOffsets = mutableSetOf<Int>()
        val bfsSeeds = mutableListOf<Pair<IntRange, String>>()

        for (match in THEMED_DIALOG_CALL_RE.findAll(masked)) {
            val openParen = masked.indexOf('(', match.range.first)
            if (openParen < 0) continue
            val closeParen = findMatchingDelimiter(masked, openParen, '(', ')') ?: continue
            val argsText = masked.substring(openParen + 1, closeParen)
            if (!SCROLLABLE_BODY_FALSE_RE.containsMatchIn(argsText)) continue

            val bodyRange = findDialogBodyBraceRange(masked, closeParen) ?: continue
            bfsSeeds += bodyRange to "ThemedDialog(scrollableBody = false)"
            scanBodyRangeForUnboundedAspectRatio(
                relPath = relPath,
                masked = masked,
                bodyRange = bodyRange,
                contextLabel = "ThemedDialog(scrollableBody = false)",
                reportedOffsets = reportedOffsets,
                violations = violations,
            )
        }

        val unconditionalSurfaces = listOf(
            THEMED_MODAL_DIALOG_CALL_RE to "ThemedModalDialog",
            THEMED_BOTTOM_SHEET_CALL_RE to "ThemedBottomSheet",
            MODAL_BOTTOM_SHEET_CALL_RE to "ModalBottomSheet",
        )
        for ((callRegex, surfaceLabel) in unconditionalSurfaces) {
            for (match in callRegex.findAll(masked)) {
                val openParen = masked.indexOf('(', match.range.first)
                if (openParen < 0) continue
                val closeParen = findMatchingDelimiter(masked, openParen, '(', ')') ?: continue
                val bodyRange = findDialogBodyBraceRange(masked, closeParen) ?: continue
                bfsSeeds += bodyRange to surfaceLabel
                scanBodyRangeForUnboundedAspectRatio(
                    relPath = relPath,
                    masked = masked,
                    bodyRange = bodyRange,
                    contextLabel = surfaceLabel,
                    reportedOffsets = reportedOffsets,
                    violations = violations,
                )
            }
        }

        if (bfsSeeds.isNotEmpty()) {
            val sameFileFunctions = indexSameFileFunctions(masked)
            val queue = ArrayDeque<Pair<IntRange, String>>()
            val visitedFunctions = mutableSetOf<String>()
            bfsSeeds.forEach { queue.addLast(it) }
            while (queue.isNotEmpty()) {
                val (range, ownerLabel) = queue.removeFirst()
                val text = masked.substring(range.first, range.last + 1)
                for (callMatch in IDENTIFIER_CALL_RE.findAll(text)) {
                    val fnName = callMatch.groupValues[1]
                    if (!visitedFunctions.add(fnName)) continue
                    val fnRanges = sameFileFunctions[fnName] ?: continue
                    for (fnRange in fnRanges) {
                        scanBodyRangeForUnboundedAspectRatio(
                            relPath = relPath,
                            masked = masked,
                            bodyRange = fnRange,
                            contextLabel = "$ownerLabel helper $fnName",
                            reportedOffsets = reportedOffsets,
                            violations = violations,
                        )
                        queue.addLast(fnRange to ownerLabel)
                    }
                }
            }
        }

        return violations
    }

    private fun scanBodyRangeForUnboundedAspectRatio(
        relPath: String,
        masked: String,
        bodyRange: IntRange,
        contextLabel: String,
        reportedOffsets: MutableSet<Int>,
        violations: MutableList<String>,
    ) {
        val bodyText = masked.substring(bodyRange.first, bodyRange.last + 1)
        val boxRanges = findBoxWithConstraintsBodyRanges(bodyText)

        for (arMatch in ASPECT_RATIO_CALL_RE.findAll(bodyText)) {
            val offsetInBody = arMatch.range.first
            if (boxRanges.any { offsetInBody in it }) continue
            val chainContext = extractModifierChainContext(bodyText, offsetInBody)
            if (HEIGHT_BOUND_MODIFIER_RE.containsMatchIn(chainContext)) continue

            val absoluteOffset = bodyRange.first + offsetInBody
            if (!reportedOffsets.add(absoluteOffset)) continue

            val lineNumber = lineNumberAt(masked, absoluteOffset)
            violations += "$relPath:$lineNumber: unbounded aspectRatio(...) inside " +
                "$contextLabel; wrap in BoxWithConstraints or apply " +
                "an explicit height constraint (heightIn/height/viewportBoundedAspectRatio)"
        }
    }

    private fun indexSameFileFunctions(masked: String): Map<String, List<IntRange>> {
        val result = mutableMapOf<String, MutableList<IntRange>>()
        for (match in FUNCTION_DECL_RE.findAll(masked)) {
            val fnName = match.groupValues[1]
            val openParen = masked.indexOf('(', match.range.first)
            if (openParen < 0) continue
            val closeParen = findMatchingDelimiter(masked, openParen, '(', ')') ?: continue
            var i = closeParen + 1
            while (i < masked.length && masked[i] != '{' && masked[i] != '=' && masked[i] != '\n') {
                i++
            }
            while (i < masked.length && masked[i].isWhitespace()) i++
            if (i < masked.length && masked[i] == '{') {
                val closeBrace = findMatchingDelimiter(masked, i, '{', '}') ?: continue
                result.getOrPut(fnName) { mutableListOf() }.add(i..closeBrace)
            }
        }
        return result
    }

    private fun findDialogBodyBraceRange(source: String, closeParen: Int): IntRange? {
        var i = closeParen + 1
        while (i < source.length && source[i].isWhitespace()) i++
        if (i < source.length && source[i] == '{') {
            val closeBrace = findMatchingDelimiter(source, i, '{', '}') ?: return null
            return i..closeBrace
        }
        return null
    }

    private fun findBoxWithConstraintsBodyRanges(body: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        for (match in BOX_WITH_CONSTRAINTS_CALL_RE.findAll(body)) {
            val triggerChar = body[match.range.last]
            val openBrace = if (triggerChar == '{') {
                match.range.last
            } else {
                val closeParen = findMatchingDelimiter(body, match.range.last, '(', ')') ?: continue
                var i = closeParen + 1
                while (i < body.length && body[i].isWhitespace()) i++
                if (i < body.length && body[i] == '{') i else continue
            }
            val closeBrace = findMatchingDelimiter(body, openBrace, '{', '}') ?: continue
            ranges += openBrace..closeBrace
        }
        return ranges
    }

    /**
     * Extracts the surrounding modifier expression around `.aspectRatio(...)` (bounded by
     * enclosing comma/brace/semicolon delimiters at paren depth 0) so height modifiers chained
     * before or after `.aspectRatio(...)` are recognized.
     */
    private fun extractModifierChainContext(body: String, aspectRatioOffset: Int): String {
        var start = aspectRatioOffset
        var parenDepth = 0
        while (start > 0) {
            val c = body[start - 1]
            when (c) {
                ')' -> parenDepth++

                '(' -> {
                    if (parenDepth == 0) break
                    parenDepth--
                }

                ',', '{', '}', ';' -> if (parenDepth == 0) break
            }
            start--
        }

        var end = aspectRatioOffset
        parenDepth = 0
        while (end < body.length) {
            val c = body[end]
            when (c) {
                '(' -> parenDepth++

                ')' -> {
                    if (parenDepth == 0) break
                    parenDepth--
                }

                ',', '{', '}', ';' -> if (parenDepth == 0) break
            }
            end++
        }

        return body.substring(start, end)
    }

    private fun findMatchingDelimiter(source: String, openIndex: Int, open: Char, close: Char): Int? {
        var depth = 0
        for (i in openIndex until source.length) {
            when (source[i]) {
                open -> depth++

                close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun lineNumberAt(source: String, offset: Int): Int {
        var line = 1
        val limit = offset.coerceAtMost(source.length)
        for (i in 0 until limit) {
            if (source[i] == '\n') line++
        }
        return line
    }
}
