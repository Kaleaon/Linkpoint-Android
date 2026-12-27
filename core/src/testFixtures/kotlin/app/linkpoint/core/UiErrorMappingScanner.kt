package app.linkpoint.core

import java.io.File

/**
 * Static scanner enforcing Linkpoint's user-facing UI error mapping contract across
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/`:
 *
 * 1. **Zero reflection class names (`::class.simpleName` / `::class.java.simpleName`)**: UI code
 *    must never expose Kotlin or Java reflection class names (e.g. `err::class.simpleName` or
 *    `err::class.java.simpleName`) in user-facing error text. Diagnostic `Log.*` calls are ignored.
 * 2. **Ratcheted raw `Throwable.message` guardrail**: UI code must route caught exceptions through
 *    `Throwable.toUserFacingError(...)` instead of surfacing raw `Throwable.message` strings
 *    directly to users. Only the documented remaining legacy files in [LEGACY_RAW_MESSAGE_ALLOWLIST]
 *    are permitted, each capped at its exact current count; adding a new file, exceeding a cap, or
 *    leaving a stale entry for an already-clean file fails CI.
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
                "$filePath:$lineNumber: raw Throwable.message in UI code; " +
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
                appendLine("Disallowed ::class.simpleName usages in viewer/ui/:")
                classSimpleNameViolations.forEach { appendLine("  - $it") }
            }
            if (unallowlistedRawMessageViolations.isNotEmpty()) {
                appendLine("Unallowlisted raw Throwable.message usages in viewer/ui/:")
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
        "BomLayerManagerTab.kt" to 1,
        "ExperiencesScreen.kt" to 2,
        "GesturesScreen.kt" to 6,
        "GridSplashPanel.kt" to 2,
        "InventoryMediaPreviewSheet.kt" to 1,
        "LandExperiencesPanel.kt" to 3,
        "MeshAssetIntegrityScannerPanel.kt" to 1,
        "MyEnvironmentsPickerSheet.kt" to 1,
        "NotecardReaderSheet.kt" to 2,
        "NotificationCenterUi.kt" to 2,
        "OfflineCompanionHubScreen.kt" to 2,
        "OfflineGridCards.kt" to 6,
        "OutfitBomDialogs.kt" to 1,
        "PlacesDrawer.kt" to 2,
        "PoserDrawer.kt" to 1,
        "PresenceAndLogsUi.kt" to 2,
        "ProfileExtrasDialog.kt" to 8,
        "ProfileExtrasSupport.kt" to 1,
        "ProfileScreen.kt" to 3,
        "ProfileSocialSheets.kt" to 3,
        "ReportAbuseDialog.kt" to 1,
        "SavedOutfitContentsList.kt" to 1,
        "SettingsLocalRegionPanel.kt" to 1,
        "SettingsScreen.kt" to 1,
        "SystemDialogSheetHost.kt" to 1,
        "WorldCameraPassthrough.kt" to 1,
        "WorldGesturesSheet.kt" to 4,
        "lens/VisualLensHost.kt" to 1,
        "poser/PoseCaptureDialog.kt" to 3,
        "poser/PoserPublishDialog.kt" to 2,
    )

    private const val CENTRAL_ERROR_MAPPER_FILE = "LocalizedCoreMessages.kt"

    private val CLASS_SIMPLE_NAME_REGEX = Regex("""::class(?:\.java)?\.simpleName\b""")
    private val LOG_CALL_REGEX = Regex("""\bLog\.(?:v|d|i|w|e|wtf)\s*\(""")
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

    fun resolveUiDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/ui directory from ${File(".").absolutePath}")
    }

    fun resolveViewerDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer"),
            File("app/src/main/kotlin/app/linkpoint/viewer"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer directory from ${File(".").absolutePath}")
    }

    fun scanDirectory(
        uiDir: File,
        allowlist: Map<String, Int> = LEGACY_RAW_MESSAGE_ALLOWLIST,
    ): DirectoryScanReport = scanFiles(
        rootDir = uiDir,
        files = uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .toList(),
        allowlist = allowlist,
    )

    /**
     * Scans top-level UI-facing controller and activity `.kt` files directly under
     * `app/src/main/kotlin/app/linkpoint/viewer/` (excluding subdirectories such as `ui/`).
     */
    fun scanViewerControllers(
        viewerDir: File,
        allowlist: Map<String, Int> = emptyMap(),
    ): DirectoryScanReport = scanFiles(
        rootDir = viewerDir,
        files = viewerDir.listFiles()
            ?.filter { it.isFile && it.extension == "kt" }
            ?.sortedBy { it.path }
            .orEmpty(),
        allowlist = allowlist,
    )

    private fun scanFiles(
        rootDir: File,
        files: List<File>,
        allowlist: Map<String, Int>,
    ): DirectoryScanReport {
        val classSimpleNameViolations = mutableListOf<Violation>()
        val unallowlistedRawMessageViolations = mutableListOf<Violation>()
        val overCeilingFiles = linkedMapOf<String, Pair<Int, Int>>()
        val observedCounts = linkedMapOf<String, Int>()

        files.forEach { file ->
            val relativePath = rootDir.toPath().relativize(file.toPath()).toString().replace('\\', '/')
            val found = scanSource(relativePath, file.readText())
            val simpleNameHits = found.filter { it.kind == ViolationKind.CLASS_SIMPLE_NAME }
            val rawMessageHits = found.filter { it.kind == ViolationKind.RAW_THROWABLE_MESSAGE }

            classSimpleNameViolations += simpleNameHits
            observedCounts[relativePath] = rawMessageHits.size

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

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val masked = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val maskedLines = masked.lines()
        val violations = mutableListOf<Violation>()

        // 1. Disallow ::class.simpleName in user-facing UI code (outside Log.* calls).
        for (idx in maskedLines.indices) {
            val maskedLine = maskedLines[idx]
            if (CLASS_SIMPLE_NAME_REGEX.containsMatchIn(maskedLine) && !LOG_CALL_REGEX.containsMatchIn(maskedLine)) {
                violations += Violation(
                    filePath = filePath,
                    lineNumber = idx + 1,
                    kind = ViolationKind.CLASS_SIMPLE_NAME,
                    line = rawLines.getOrElse(idx) { "" },
                )
            }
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
                val lineNumber = countNewlinesBefore(masked, absolutePos) + 1
                val maskedLine = maskedLines.getOrElse(lineNumber - 1) { "" }
                if (LOG_CALL_REGEX.containsMatchIn(maskedLine)) continue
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
            val lineNumber = countNewlinesBefore(masked, match.range.first) + 1
            val maskedLine = maskedLines.getOrElse(lineNumber - 1) { "" }
            if (!LOG_CALL_REGEX.containsMatchIn(maskedLine)) {
                rawMessageLineNumbers += lineNumber
            }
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
