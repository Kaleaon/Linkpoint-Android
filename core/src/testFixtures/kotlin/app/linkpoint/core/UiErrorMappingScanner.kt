package app.linkpoint.core

import java.io.File

/**
 * Static scanner enforcing Linkpoint's user-facing UI error mapping contract across
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/`:
 *
 * 1. **Zero reflection class names (`::class.simpleName` / `::class.java.simpleName`)**: UI code
 *    and UI-facing controllers must never expose Kotlin/Java reflection class names (e.g.
 *    `err::class.simpleName`, `err::class.java.simpleName`) in user-facing error text. Diagnostic
 *    `Log.*` and `recordBreadcrumb` calls are ignored.
 * 2. **Ratcheted raw `Throwable.message` guardrail**: UI code and UI-facing controllers must route
 *    caught exceptions through `Throwable.toUserFacingError(...)` (or an injected error formatter
 *    backed by it) instead of surfacing raw `Throwable.message` strings directly to users. Only the
 *    documented remaining legacy files in [LEGACY_RAW_MESSAGE_ALLOWLIST] and
 *    [LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST] are permitted, each capped at its exact current
 *    count; adding a new file, exceeding a cap, or leaving a stale entry for an already-clean file
 *    fails CI.
 *
 * Structured domain error objects that expose a `.message` property (such as
 * `ErrorRecoveryComponents.kt` and `WorldChatBar.kt`), `Log.*` diagnostic calls, and boolean
 * predicate checks (`==`, `!=`, `.contains(...)`) are intentionally ignored.
 */
object UiErrorMappingScanner {

    enum class ViolationKind {
        CLASS_SIMPLE_NAME,
        RAW_THROWABLE_MESSAGE,
    }

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val kind: ViolationKind,
        val line: String,
    ) {
        override fun toString(): String = when (kind) {
            ViolationKind.CLASS_SIMPLE_NAME ->
                "$filePath:$lineNumber: ::class.simpleName / ::class.java.simpleName must not be exposed in UI error text; " +
                    "route through Throwable.toUserFacingError() -> ${line.trim()}"

            ViolationKind.RAW_THROWABLE_MESSAGE ->
                "$filePath:$lineNumber: raw Throwable.message in UI/controller code; " +
                    "route through Throwable.toUserFacingError() -> ${line.trim()}"
        }
    }

    data class DirectoryScanReport(
        val classSimpleNameViolations: List<Violation>,
        val unallowlistedRawMessageViolations: List<Violation>,
        val overCeilingFiles: Map<String, Pair<Int, Int>>,
        val staleAllowlistEntries: Map<String, Pair<Int, Int>>,
    ) {
        val isClean: Boolean
            get() = classSimpleNameViolations.isEmpty() &&
                unallowlistedRawMessageViolations.isEmpty() &&
                overCeilingFiles.isEmpty() &&
                staleAllowlistEntries.isEmpty()

        fun formatFailures(): String = buildString {
            if (classSimpleNameViolations.isNotEmpty()) {
                appendLine("Disallowed ::class.simpleName / ::class.java.simpleName usages:")
                classSimpleNameViolations.forEach { appendLine("  - $it") }
            }
            if (unallowlistedRawMessageViolations.isNotEmpty()) {
                appendLine("Unallowlisted raw Throwable.message usages:")
                unallowlistedRawMessageViolations.forEach { appendLine("  - $it") }
            }
            if (overCeilingFiles.isNotEmpty()) {
                appendLine("Legacy allowlisted files exceeding their raw Throwable.message ceiling:")
                overCeilingFiles.toSortedMap().forEach { (file, counts) ->
                    appendLine("  - $file: observed ${counts.first}, allowed ${counts.second}")
                }
            }
            if (staleAllowlistEntries.isNotEmpty()) {
                appendLine("Stale entries in LEGACY_RAW_MESSAGE_ALLOWLIST (lower or remove them to lock in progress):")
                staleAllowlistEntries.toSortedMap().forEach { (file, counts) ->
                    appendLine("  - $file: observed ${counts.first}, allowed ${counts.second}")
                }
            }
        }.trimEnd()
    }

    /**
     * Ratcheted legacy allowlist of UI files (relative to `app/src/main/kotlin/app/linkpoint/viewer/ui/`)
     * that still read raw `Throwable.message` outside `Log.*` calls, mapped to their exact observed
     * line count. Lower or remove entries as files are migrated to `Throwable.toUserFacingError()`;
     * never add new files or increase ceilings here.
     */
    val LEGACY_RAW_MESSAGE_ALLOWLIST: Map<String, Int> = mapOf(
        "AddCustomGridDialog.kt" to 2,
        "GridSplashPanel.kt" to 2,
        "InventoryMediaPreviewSheet.kt" to 1,
        "MeshAssetIntegrityScannerPanel.kt" to 1,
        "MyEnvironmentsPickerSheet.kt" to 1,
        "NotecardReaderSheet.kt" to 2,
        "OfflineGridCards.kt" to 4,
        "OutfitBomDialogs.kt" to 1,
        "PlacesDrawer.kt" to 2,
        "ChatLogHistorySheet.kt" to 2,
        "ProfileSocialSheets.kt" to 3,
        "ReportAbuseDialog.kt" to 1,
        "SavedOutfitContentsList.kt" to 1,
        "SettingsLocalRegionPanel.kt" to 1,
        "WorldCameraPassthrough.kt" to 1,
        "lens/VisualLensHost.kt" to 1,
        "poser/PoseCaptureDialog.kt" to 3,
        "poser/PoserPublishDialog.kt" to 2,
    )

    /**
     * Ratcheted legacy allowlist of UI-facing controller files directly under
     * `app/linkpoint/viewer/` across manifest viewer roots that still read raw
     * `Throwable.message` outside diagnostic calls, mapped to their exact observed line count.
     */
    val LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST: Map<String, Int> = mapOf(
        "QuickReplyToastController.kt" to 1,
        "ViewerHostMcpController.kt" to 2,
    )

    private const val CENTRAL_ERROR_MAPPER_FILE = "LocalizedCoreMessages.kt"

    private val CLASS_SIMPLE_NAME_REGEX = Regex("""::class(?:\.java)?\.simpleName\b""")
    private val DIAGNOSTIC_CALL_REGEX = Regex("""(?:\bLog\.(?:v|d|i|w|e|wtf)|\brecordBreadcrumb)\s*\(""")
    private val CATCH_BLOCK_REGEX = Regex("""\bcatch\s*\(\s*([A-Za-z_][A-Za-z0-9_]*)\s*:[^)]*\)\s*\{""")
    private val FAILURE_CALLBACK_REGEX = Regex(
        """(?:\.onFailure|\bonFailure\s*=|\bonError\s*=)\s*\{\s*(?:([A-Za-z_][A-Za-z0-9_]*)\s*->)?""",
    )
    private val EXCEPTION_OR_NULL_MESSAGE_REGEX = Regex("""\bexceptionOrNull\s*\(\s*\)\s*\??\.\s*message\b""")
    private val EXCEPTION_OR_NULL_VAL_REGEX = Regex(
        """\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*[^\n]*\.exceptionOrNull\s*\(\s*\)""",
    )
    private val THROWABLE_PARAM_REGEX = Regex(
        """\b([A-Za-z_][A-Za-z0-9_]*)\s*:\s*(?:Throwable|Exception|IOException|IllegalArgumentException|IllegalStateException|RuntimeException)\??\b""",
    )

    fun resolveUiDirs(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveUiDirs(repoRoot)

    fun resolveUiDir(): File = resolveUiDirs().first()

    /**
     * Resolve top-level UI-facing `*Controller.kt` files directly under `app/linkpoint/viewer/`
     * across all manifest viewer roots (e.g. `app`, `viewer-ui-state`, `viewer-host`).
     */
    fun resolveViewerControllerFiles(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<Pair<String, File>> {
        val result = mutableListOf<Pair<String, File>>()
        val seen = HashSet<String>()
        for (viewerRoot in UiSourceRootManifest.resolveViewerRoots(repoRoot)) {
            if (!viewerRoot.isDirectory) continue
            viewerRoot.listFiles()
                ?.filter { it.isFile && it.name.endsWith("Controller.kt") }
                ?.sortedBy { it.name }
                ?.forEach { file ->
                    if (seen.add(file.canonicalPath)) {
                        result += file.name to file
                    }
                }
        }
        return result
    }

    fun scanFiles(
        files: List<Pair<String, File>>,
        allowlist: Map<String, Int>,
    ): DirectoryScanReport {
        val classSimpleNameViolations = mutableListOf<Violation>()
        val unallowlistedRawMessageViolations = mutableListOf<Violation>()
        val overCeilingFiles = linkedMapOf<String, Pair<Int, Int>>()
        val observedCounts = linkedMapOf<String, Int>()

        for ((relativePath, file) in files) {
            val found = scanSource(relativePath, file.readText())
            val simpleNameHits = found.filter { it.kind == ViolationKind.CLASS_SIMPLE_NAME }
            val rawMessageHits = found.filter { it.kind == ViolationKind.RAW_THROWABLE_MESSAGE }

            classSimpleNameViolations += simpleNameHits
            observedCounts[relativePath] = (observedCounts[relativePath] ?: 0) + rawMessageHits.size

            val allowed = allowlist[relativePath]
            when {
                allowed == null && rawMessageHits.isNotEmpty() -> {
                    unallowlistedRawMessageViolations += rawMessageHits
                }

                allowed != null && rawMessageHits.size > allowed -> {
                    overCeilingFiles[relativePath] = rawMessageHits.size to allowed
                }
            }
        }

        val staleAllowlistEntries = linkedMapOf<String, Pair<Int, Int>>()
        for ((relativePath, allowed) in allowlist) {
            val observed = observedCounts[relativePath] ?: 0
            if (observed < allowed) {
                staleAllowlistEntries[relativePath] = observed to allowed
            }
        }

        return DirectoryScanReport(
            classSimpleNameViolations = classSimpleNameViolations,
            unallowlistedRawMessageViolations = unallowlistedRawMessageViolations,
            overCeilingFiles = overCeilingFiles,
            staleAllowlistEntries = staleAllowlistEntries,
        )
    }

    fun scanDirectories(
        uiDirs: List<File> = resolveUiDirs(),
        allowlist: Map<String, Int> = LEGACY_RAW_MESSAGE_ALLOWLIST,
    ): DirectoryScanReport = scanFiles(
        files = UiSourceRootManifest.listKotlinFiles(uiDirs),
        allowlist = allowlist,
    )

    fun scanViewerControllers(
        controllerFiles: List<Pair<String, File>> = resolveViewerControllerFiles(),
        allowlist: Map<String, Int> = LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST,
    ): DirectoryScanReport = scanFiles(
        files = controllerFiles,
        allowlist = allowlist,
    )

    fun scanDirectory(
        uiDir: File,
        allowlist: Map<String, Int> = LEGACY_RAW_MESSAGE_ALLOWLIST,
    ): DirectoryScanReport = scanDirectories(listOf(uiDir), allowlist)

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val masked = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val maskedLines = masked.lines()
        val diagnosticRanges = computeDiagnosticCallRanges(masked)
        val violations = mutableListOf<Violation>()

        fun isInsideDiagnosticCall(offset: Int): Boolean = diagnosticRanges.any { offset in it }

        // 1. Disallow ::class.simpleName and ::class.java.simpleName outside diagnostic calls.
        val simpleNameLines = linkedSetOf<Int>()
        for (match in CLASS_SIMPLE_NAME_REGEX.findAll(masked)) {
            if (isInsideDiagnosticCall(match.range.first)) continue
            simpleNameLines += countNewlinesBefore(masked, match.range.first) + 1
        }
        for (lineNumber in simpleNameLines.sorted()) {
            violations += Violation(
                filePath = filePath,
                lineNumber = lineNumber,
                kind = ViolationKind.CLASS_SIMPLE_NAME,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        if (filePath == CENTRAL_ERROR_MAPPER_FILE) {
            return violations
        }

        // 2. Detect raw Throwable.message reads inside exception scopes.
        val rawMessageLineNumbers = linkedSetOf<Int>()

        fun scanVarMessageInSpan(varName: String, startOffset: Int, endOffset: Int) {
            val escaped = Regex.escape(varName)
            val messageAccessRegex = Regex("""(?<![A-Za-z0-9_.])\b$escaped\s*\??\.\s*message\b""")
            val predicateRegex = Regex(
                """(?<![A-Za-z0-9_.])\b$escaped\s*\??\.\s*message\s*(?:==|!=|\??\.\s*(?:contains|startsWith|endsWith|matches|equals)\s*\()""",
            )
            val safeEnd = endOffset.coerceAtMost(masked.length)
            if (startOffset >= safeEnd) return
            val slice = masked.substring(startOffset, safeEnd)
            for (match in messageAccessRegex.findAll(slice)) {
                val absolutePos = startOffset + match.range.first
                if (isInsideDiagnosticCall(absolutePos)) continue
                val lineNumber = countNewlinesBefore(masked, absolutePos) + 1
                val maskedLine = maskedLines.getOrElse(lineNumber - 1) { "" }
                if (predicateRegex.containsMatchIn(maskedLine)) continue
                rawMessageLineNumbers += lineNumber
            }
        }

        for (match in CATCH_BLOCK_REGEX.findAll(masked)) {
            val varName = match.groupValues[1]
            val braceOpen = match.range.last
            val braceClose = findMatchingBrace(masked, braceOpen)
            scanVarMessageInSpan(varName, braceOpen, braceClose + 1)
        }

        for (match in FAILURE_CALLBACK_REGEX.findAll(masked)) {
            val varName = match.groupValues[1].ifEmpty { "it" }
            val braceOpen = masked.indexOf('{', match.range.first)
            if (braceOpen >= 0) {
                val braceClose = findMatchingBrace(masked, braceOpen)
                scanVarMessageInSpan(varName, braceOpen, braceClose + 1)
            }
        }

        for (match in EXCEPTION_OR_NULL_MESSAGE_REGEX.findAll(masked)) {
            if (isInsideDiagnosticCall(match.range.first)) continue
            val lineNumber = countNewlinesBefore(masked, match.range.first) + 1
            rawMessageLineNumbers += lineNumber
        }

        for (match in EXCEPTION_OR_NULL_VAL_REGEX.findAll(masked)) {
            val varName = match.groupValues[1]
            val endOffset = (match.range.last + 1200).coerceAtMost(masked.length)
            scanVarMessageInSpan(varName, match.range.last + 1, endOffset)
        }

        for (match in THROWABLE_PARAM_REGEX.findAll(masked)) {
            val varName = match.groupValues[1]
            val searchStart = match.range.last + 1
            val searchEnd = (searchStart + 200).coerceAtMost(masked.length)
            val after = masked.substring(searchStart, searchEnd)
            val braceRel = after.indexOf('{')
            val eqRel = after.indexOf('=')
            when {
                braceRel >= 0 && (eqRel < 0 || braceRel < eqRel) -> {
                    val braceOpen = searchStart + braceRel
                    val braceClose = findMatchingBrace(masked, braceOpen)
                    scanVarMessageInSpan(varName, braceOpen, braceClose + 1)
                }

                eqRel >= 0 -> {
                    val eqPos = searchStart + eqRel
                    val nlPos = masked.indexOf('\n', eqPos)
                    val endOffset = if (nlPos >= 0) nlPos else masked.length
                    scanVarMessageInSpan(varName, eqPos, endOffset)
                }
            }
        }

        for (lineNumber in rawMessageLineNumbers.sorted()) {
            violations += Violation(
                filePath = filePath,
                lineNumber = lineNumber,
                kind = ViolationKind.RAW_THROWABLE_MESSAGE,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }

        return violations
    }

    private fun computeDiagnosticCallRanges(masked: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        for (match in DIAGNOSTIC_CALL_REGEX.findAll(masked)) {
            val openParen = match.range.last
            val closeParen = findMatchingParen(masked, openParen)
            ranges += openParen..closeParen
        }
        return ranges
    }

    private fun findMatchingParen(source: String, openIndex: Int): Int {
        var depth = 0
        for (i in openIndex until source.length) {
            when (source[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return source.length - 1
    }

    private fun findMatchingBrace(source: String, openIndex: Int): Int {
        var depth = 0
        for (i in openIndex until source.length) {
            when (source[i]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return source.length - 1
    }

    private fun countNewlinesBefore(source: String, offset: Int): Int {
        var count = 0
        for (i in 0 until offset.coerceAtMost(source.length)) {
            if (source[i] == '\n') count++
        }
        return count
    }

    private fun maskCommentsAndStrings(source: String): String {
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
                        if (source[i] == '\\' && i + 1 < n) {
                            out.append("  ")
                            i += 2
                            continue
                        }
                        if (source[i] == '$' && i + 1 < n && source[i + 1] == '{') {
                            out.append("  ")
                            i += 2
                            var exprDepth = 1
                            while (i < n && exprDepth > 0) {
                                val ec = source[i]
                                when (ec) {
                                    '{' -> {
                                        exprDepth++
                                        out.append(' ')
                                    }

                                    '}' -> {
                                        exprDepth--
                                        out.append(' ')
                                    }

                                    else -> out.append(ec)
                                }
                                i++
                            }
                            continue
                        }
                        if (source[i] == '"') {
                            out.append(' ')
                            i++
                            break
                        }
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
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
