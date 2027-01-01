package app.linkpoint.core

import java.io.File

/**
 * Static scanner enforcing Linkpoint's user-facing UI error mapping contract across
 * manifest UI source roots, viewer controllers, core/host typed error producers, and
 * UI localization helpers:
 *
 * 1. **Zero reflection class names (`::class.simpleName` / `::class.java.simpleName`)**: UI code
 *    and UI-facing controllers must never expose Kotlin/Java reflection class names (e.g.
 *    `err::class.simpleName`, `err::class.java.simpleName`) in user-facing error text. Diagnostic
 *    `Log.*` and `recordBreadcrumb` calls are ignored.
 * 2. **Zero raw `Throwable.message` in UI & controllers**: UI code and UI-facing controllers must
 *    route caught exceptions through `Throwable.toUserFacingError(...)` (or an injected error
 *    formatter backed by it) instead of surfacing raw `Throwable.message` strings directly to
 *    users. [LEGACY_RAW_MESSAGE_ALLOWLIST] and [LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST] are empty.
 * 3. **Typed error producer guardrail**: Core and host code constructing user-facing `*Error`,
 *    `*FailureReason`, or `*SendFailure` values must not pass raw `Throwable.message` into typed
 *    error fields (ratcheted via [LEGACY_TYPED_ERROR_RAW_MESSAGE_ALLOWLIST] for pre-existing
 *    out-of-scope legacy files).
 * 4. **Localization verbatim `.detail` guardrail**: UI localization helpers must map typed error
 *    variants to localized string resources instead of rendering raw `.detail` payloads verbatim
 *    (ratcheted via [LEGACY_LOCALIZATION_VERBATIM_DETAIL_ALLOWLIST] for pre-existing out-of-scope
 *    legacy files).
 *
 * Structured domain error objects that expose a `.message` property (such as
 * `ErrorRecoveryComponents.kt` and `WorldChatBar.kt`), `Log.*` diagnostic calls, and boolean
 * predicate checks (`==`, `!=`, `.contains(...)`) are intentionally ignored.
 */
object UiErrorMappingScanner {

    enum class ViolationKind {
        CLASS_SIMPLE_NAME,
        RAW_THROWABLE_MESSAGE,
        RAW_MESSAGE_IN_TYPED_ERROR,
        VERBATIM_DETAIL_IN_LOCALIZATION,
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

            ViolationKind.RAW_MESSAGE_IN_TYPED_ERROR ->
                "$filePath:$lineNumber: raw Throwable.message passed into typed *Error/*FailureReason; " +
                    "classify into a typed variant and log raw exception internally -> ${line.trim()}"

            ViolationKind.VERBATIM_DETAIL_IN_LOCALIZATION ->
                "$filePath:$lineNumber: verbatim .detail rendered in UI localization helper; " +
                    "map typed error variants to localized string resources -> ${line.trim()}"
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
                appendLine("Unallowlisted error-mapping violations:")
                unallowlistedRawMessageViolations.forEach { appendLine("  - $it") }
            }
            if (overCeilingFiles.isNotEmpty()) {
                appendLine("Legacy allowlisted files exceeding their violation ceiling:")
                overCeilingFiles.toSortedMap().forEach { (file, counts) ->
                    appendLine("  - $file: observed ${counts.first}, allowed ${counts.second}")
                }
            }
            if (staleAllowlistEntries.isNotEmpty()) {
                appendLine("Stale allowlist entries (lower or remove them to lock in progress):")
                staleAllowlistEntries.toSortedMap().forEach { (file, counts) ->
                    appendLine("  - $file: observed ${counts.first}, allowed ${counts.second}")
                }
            }
        }.trimEnd()
    }

    /**
     * Legacy allowlist of UI files that read raw `Throwable.message` outside diagnostic calls.
     * Burned down to zero — never add new entries here.
     */
    val LEGACY_RAW_MESSAGE_ALLOWLIST: Map<String, Int> = emptyMap()

    /**
     * Legacy allowlist of UI-facing controller files that read raw `Throwable.message` outside
     * diagnostic calls. Burned down to zero — never add new entries here.
     */
    val LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST: Map<String, Int> = emptyMap()

    /**
     * Ratcheted legacy allowlist of core/host files (repo-relative paths) that still pass raw
     * `Throwable.message` into typed `*Error`/`*FailureReason` constructors. Lower or remove
     * entries as remaining legacy domains are migrated; never add new files or increase ceilings.
     */
    val LEGACY_TYPED_ERROR_RAW_MESSAGE_ALLOWLIST: Map<String, Int> = mapOf(
        "core/src/main/kotlin/app/linkpoint/core/LegacyBakeTracker.kt" to 1,
        "core/src/main/kotlin/app/linkpoint/core/ViewerSessionEstateHandler.kt" to 1,
        "core/src/main/kotlin/app/linkpoint/core/ViewerSessionWearableAssetUploadHandler.kt" to 5,
        "core/src/main/kotlin/app/linkpoint/core/appearance/AppearanceBakeCoordinator.kt" to 1,
        "core/src/main/kotlin/app/linkpoint/core/login/Login.kt" to 1,
        "core/src/main/kotlin/app/linkpoint/core/tools/LovenseEngine.kt" to 1,
        "core/src/main/kotlin/app/linkpoint/core/tools/LovenseStandardApiClient.kt" to 1,
    )

    /**
     * Ratcheted legacy allowlist of UI localization helper files (repo-relative paths) that still
     * render typed error `.detail` strings verbatim. Lower or remove entries as remaining legacy
     * error domains (e.g. LovenseError, server-provided grid messages) are migrated; never add new
     * files or increase ceilings.
     */
    val LEGACY_LOCALIZATION_VERBATIM_DETAIL_ALLOWLIST: Map<String, Int> = mapOf(
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/LocalizedAppearanceAndOutfitMessages.kt" to 5,
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/LocalizedCoreAuthoringAndEstateMessages.kt" to 1,
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/LocalizedCoreMessages.kt" to 9,
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/LocalizedSettingsErrorMessages.kt" to 4,
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/LocalizedUploadAndDeliveryMessages.kt" to 6,
    )

    private const val CENTRAL_ERROR_MAPPER_FILE = "LocalizedRawErrorMessages.kt"

    /**
     * Explicit exclusions for non-UI diagnostic, transport rethrow, and developer MCP JSON tool
     * files under `:viewer-host` so recursive host scanning enforces UI-facing code without false
     * positives.
     */
    val NON_UI_HOST_EXCLUDED_FILES: Set<String> = setOf(
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReporter.kt",
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/AutoBugReportUploader.kt",
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/diagnostics/BugReportExporter.kt",
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/net/Socks5TcpSocketFactory.kt",
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/McpAppTestRunner.kt",
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/McpDiagnosticsAndResourceBuilders.kt",
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/McpInventoryWearableSupport.kt",
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/McpOkHttpRelayClient.kt",
        "viewer-host/src/main/kotlin/app/linkpoint/viewer/McpUiAndWorldToolHandlers.kt",
    )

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
    private val TYPED_ERROR_CTOR_REGEX = Regex(
        """\b[A-Z][A-Za-z0-9_]*(?:Error|FailureReason|SendFailure)\.[A-Z][A-Za-z0-9_]*\s*\(""",
    )
    private val TYPED_ERROR_BRANCH_REGEX = Regex(
        """\bis\s+[A-Z][A-Za-z0-9_]*(?:Error|FailureReason|SendFailure)\.[A-Z][A-Za-z0-9_]*\b""",
    )
    private val DETAIL_ACCESS_REGEX = Regex("""(?<![A-Za-z0-9_])detail\b""")

    fun resolveUiDirs(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveUiDirs(repoRoot)

    fun resolveUiDir(): File = resolveUiDirs().first()

    /**
     * Resolve `.kt` files under `core/src/main/kotlin` and `viewer-host/src/main/kotlin`
     * keyed by repo-relative path for typed error producer scanning.
     */
    fun resolveTypedErrorProducerFiles(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<Pair<String, File>> {
        val roots = listOf(
            File(repoRoot, "core/src/main/kotlin"),
            File(repoRoot, "viewer-host/src/main/kotlin"),
        ).filter { it.isDirectory }
        return UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, roots)
    }

    /**
     * Resolve UI localization helper files (`Localized*.kt` across manifest UI source roots,
     * plus `AccountPrivacySettingsPanel.kt` and `McpBridgeService.kt`) keyed by repo-relative path.
     */
    fun resolveLocalizationHelperFiles(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<Pair<String, File>> {
        val result = mutableListOf<Pair<String, File>>()
        val seen = HashSet<String>()
        for ((relPath, file) in UiSourceRootManifest.listRepoRelativeUiKotlinFiles(repoRoot)) {
            if (file.name.startsWith("Localized") || file.name == "AccountPrivacySettingsPanel.kt") {
                if (seen.add(file.canonicalPath)) {
                    result += relPath to file
                }
            }
        }
        val mcpBridge = File(repoRoot, "viewer-host/src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt")
        if (mcpBridge.isFile && seen.add(mcpBridge.canonicalPath)) {
            result += "viewer-host/src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt" to mcpBridge
        }
        return result.sortedBy { it.first }
    }

    /**
     * Resolve top-level UI-facing `*Controller.kt` files directly under `app/linkpoint/viewer/`
     * across all manifest viewer roots (e.g. `app`, `viewer-ui-state`, `viewer-host`), keyed by
     * repo-relative path.
     */
    fun resolveViewerControllerFiles(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<Pair<String, File>> {
        val canonicalRepoRoot = repoRoot.canonicalFile
        val result = mutableListOf<Pair<String, File>>()
        val seen = HashSet<String>()
        for (viewerRoot in UiSourceRootManifest.resolveViewerRoots(repoRoot)) {
            if (!viewerRoot.isDirectory) continue
            viewerRoot.listFiles()
                ?.filter { it.isFile && it.name.endsWith("Controller.kt") }
                ?.sortedBy { it.name }
                ?.forEach { file ->
                    val canonicalFile = file.canonicalFile
                    if (seen.add(canonicalFile.path)) {
                        val repoRelPath = canonicalFile.relativeTo(canonicalRepoRoot).invariantSeparatorsPath
                        result += repoRelPath to file
                    }
                }
        }
        return result.sortedBy { it.first }
    }

    /**
     * Resolve all UI-facing Kotlin files under `:viewer-host` and `:wear` recursively, keyed by
     * repo-relative path, excluding explicitly listed non-UI diagnostic, transport rethrow, and
     * developer MCP JSON tool files in [NON_UI_HOST_EXCLUDED_FILES].
     */
    fun resolveViewerHostAndWearFiles(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<Pair<String, File>> {
        val roots = listOf(
            File(repoRoot, "viewer-host/src/main/kotlin"),
            File(repoRoot, "wear/src/main/kotlin"),
        ).filter { it.isDirectory }
        return UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, roots)
            .filterNot { (relPath, _) -> relPath in NON_UI_HOST_EXCLUDED_FILES }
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

    fun scanViewerHostAndWear(
        files: List<Pair<String, File>> = resolveViewerHostAndWearFiles(),
        allowlist: Map<String, Int> = emptyMap(),
    ): DirectoryScanReport = scanFiles(
        files = files,
        allowlist = allowlist,
    )

    fun scanDirectory(
        uiDir: File,
        allowlist: Map<String, Int> = LEGACY_RAW_MESSAGE_ALLOWLIST,
    ): DirectoryScanReport = scanDirectories(listOf(uiDir), allowlist)

    /**
     * Scan core and host source files for raw `Throwable.message` values passed into user-facing
     * `*Error`, `*FailureReason`, or `*SendFailure` constructors.
     */
    fun scanTypedErrorProducers(
        files: List<Pair<String, File>> = resolveTypedErrorProducerFiles(),
        allowlist: Map<String, Int> = LEGACY_TYPED_ERROR_RAW_MESSAGE_ALLOWLIST,
    ): DirectoryScanReport = scanCustomFiles(
        files = files,
        allowlist = allowlist,
        scanner = ::scanTypedErrorProducerSource,
    )

    /**
     * Scan UI localization helper files for verbatim `.detail` rendering in typed error branches.
     */
    fun scanLocalizationHelpers(
        files: List<Pair<String, File>> = resolveLocalizationHelperFiles(),
        allowlist: Map<String, Int> = LEGACY_LOCALIZATION_VERBATIM_DETAIL_ALLOWLIST,
    ): DirectoryScanReport = scanCustomFiles(
        files = files,
        allowlist = allowlist,
        scanner = ::scanLocalizationSource,
    )

    private fun scanCustomFiles(
        files: List<Pair<String, File>>,
        allowlist: Map<String, Int>,
        scanner: (String, String) -> List<Violation>,
    ): DirectoryScanReport {
        val unallowlistedViolations = mutableListOf<Violation>()
        val overCeilingFiles = linkedMapOf<String, Pair<Int, Int>>()
        val observedCounts = linkedMapOf<String, Int>()

        for ((relativePath, file) in files) {
            val hits = scanner(relativePath, file.readText())
            observedCounts[relativePath] = (observedCounts[relativePath] ?: 0) + hits.size

            val allowed = allowlist[relativePath]
            when {
                allowed == null && hits.isNotEmpty() -> {
                    unallowlistedViolations += hits
                }

                allowed != null && hits.size > allowed -> {
                    overCeilingFiles[relativePath] = hits.size to allowed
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
            classSimpleNameViolations = emptyList(),
            unallowlistedRawMessageViolations = unallowlistedViolations,
            overCeilingFiles = overCeilingFiles,
            staleAllowlistEntries = staleAllowlistEntries,
        )
    }

    /**
     * Detect raw `Throwable.message` (directly or via a local variable such as `val detail = e.message`)
     * passed into `*Error.*(...)`, `*FailureReason.*(...)`, or `*SendFailure.*(...)` constructors.
     */
    fun scanTypedErrorProducerSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val masked = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val diagnosticRanges = computeDiagnosticCallRanges(masked)
        val violationLines = linkedSetOf<Int>()

        fun isInsideDiagnosticCall(offset: Int): Boolean = diagnosticRanges.any { offset in it }

        fun scanSpanForTypedErrorRawMessage(varName: String, startOffset: Int, endOffset: Int) {
            val safeEnd = endOffset.coerceAtMost(masked.length)
            if (startOffset >= safeEnd) return
            val slice = masked.substring(startOffset, safeEnd)
            val escaped = Regex.escape(varName)
            val rawMsgRegex = Regex(
                """(?<![A-Za-z0-9_.])\b$escaped(?:\s*\??\.\s*firstError)?\s*\??\.\s*message\b""",
            )
            // Track local vals assigned from varName.message (e.g. `val detail = e.message?.takeIf { ... }`)
            val taintedVars = linkedSetOf<String>()
            val valAssignRegex = Regex("""\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=\n]+)?=""")
            for (valMatch in valAssignRegex.findAll(slice)) {
                val rhsStart = valMatch.range.last + 1
                val rhsEnd = findStatementEnd(slice, rhsStart)
                val rhs = slice.substring(rhsStart, rhsEnd)
                if (rawMsgRegex.containsMatchIn(rhs)) {
                    taintedVars += valMatch.groupValues[1]
                }
            }
            val taintedRegex = if (taintedVars.isNotEmpty()) {
                val alternation = taintedVars.joinToString("|") { Regex.escape(it) }
                Regex("""(?<![A-Za-z0-9_.])\b(?:$alternation)\b""")
            } else {
                null
            }

            for (ctorMatch in TYPED_ERROR_CTOR_REGEX.findAll(slice)) {
                val absCtorStart = startOffset + ctorMatch.range.first
                if (isInsideDiagnosticCall(absCtorStart)) continue
                val absOpenParen = startOffset + ctorMatch.range.last
                val absCloseParen = findMatchingParen(masked, absOpenParen)
                val argsSlice = masked.substring(absOpenParen, (absCloseParen + 1).coerceAtMost(masked.length))
                if (rawMsgRegex.containsMatchIn(argsSlice) ||
                    (taintedRegex != null && taintedRegex.containsMatchIn(argsSlice))
                ) {
                    violationLines += countNewlinesBefore(masked, absCtorStart) + 1
                }
            }
        }

        for (match in CATCH_BLOCK_REGEX.findAll(masked)) {
            val varName = match.groupValues[1]
            val braceOpen = match.range.last
            val braceClose = findMatchingBrace(masked, braceOpen)
            scanSpanForTypedErrorRawMessage(varName, braceOpen, braceClose + 1)
        }

        for (match in FAILURE_CALLBACK_REGEX.findAll(masked)) {
            val varName = match.groupValues[1].ifEmpty { "it" }
            val braceOpen = masked.indexOf('{', match.range.first)
            if (braceOpen >= 0) {
                val braceClose = findMatchingBrace(masked, braceOpen)
                scanSpanForTypedErrorRawMessage(varName, braceOpen, braceClose + 1)
            }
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
                    scanSpanForTypedErrorRawMessage(varName, braceOpen, braceClose + 1)
                }

                eqRel >= 0 -> {
                    val eqPos = searchStart + eqRel
                    val endOffset = findStatementEnd(masked, eqPos + 1)
                    scanSpanForTypedErrorRawMessage(varName, eqPos, endOffset)
                }
            }
        }

        return violationLines.sorted().map { lineNumber ->
            Violation(
                filePath = filePath,
                lineNumber = lineNumber,
                kind = ViolationKind.RAW_MESSAGE_IN_TYPED_ERROR,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }
    }

    /**
     * Detect verbatim `.detail` / `detail` reads inside `is *Error.*` / `is *FailureReason.*`
     * branches of UI localization helpers.
     */
    fun scanLocalizationSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val masked = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val diagnosticRanges = computeDiagnosticCallRanges(masked)
        val violationLines = linkedSetOf<Int>()

        fun isInsideDiagnosticCall(offset: Int): Boolean = diagnosticRanges.any { offset in it }

        for (branchMatch in TYPED_ERROR_BRANCH_REGEX.findAll(masked)) {
            val afterMatch = branchMatch.range.last + 1
            // Find `->` on the same branch header (within 120 chars, before `{` or `}` or `;`)
            val arrowIndex = findBranchArrow(masked, afterMatch)
            if (arrowIndex < 0) continue
            val bodyStart = skipWhitespace(masked, arrowIndex + 2)
            if (bodyStart >= masked.length) continue
            val bodyEnd = if (masked[bodyStart] == '{') {
                (findMatchingBrace(masked, bodyStart) + 1).coerceAtMost(masked.length)
            } else {
                findWhenExpressionBranchEnd(masked, bodyStart)
            }
            val bodySlice = masked.substring(bodyStart, bodyEnd)
            for (detailMatch in DETAIL_ACCESS_REGEX.findAll(bodySlice)) {
                val absPos = bodyStart + detailMatch.range.first
                if (isInsideDiagnosticCall(absPos)) continue
                violationLines += countNewlinesBefore(masked, absPos) + 1
            }
        }

        return violationLines.sorted().map { lineNumber ->
            Violation(
                filePath = filePath,
                lineNumber = lineNumber,
                kind = ViolationKind.VERBATIM_DETAIL_IN_LOCALIZATION,
                line = rawLines.getOrElse(lineNumber - 1) { "" },
            )
        }
    }

    private fun findStatementEnd(source: String, startOffset: Int): Int {
        var parenDepth = 0
        var braceDepth = 0
        var i = startOffset
        while (i < source.length) {
            when (source[i]) {
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth-- else return i
                '{' -> braceDepth++
                '}' -> if (braceDepth > 0) braceDepth-- else return i
                '\n' -> if (parenDepth == 0 && braceDepth == 0) return i
            }
            i++
        }
        return source.length
    }

    private fun findBranchArrow(source: String, startOffset: Int): Int {
        val limit = (startOffset + 120).coerceAtMost(source.length - 1)
        var i = startOffset
        while (i < limit) {
            val ch = source[i]
            if (ch == '-' && source[i + 1] == '>') return i
            if (ch == '{' || ch == '}' || ch == ';') return -1
            i++
        }
        return -1
    }

    private fun skipWhitespace(source: String, startOffset: Int): Int {
        var i = startOffset
        while (i < source.length && source[i].isWhitespace()) i++
        return i
    }

    private fun findWhenExpressionBranchEnd(source: String, startOffset: Int): Int {
        var parenDepth = 0
        var braceDepth = 0
        var i = startOffset
        while (i < source.length) {
            when (source[i]) {
                '(' -> parenDepth++

                ')' -> if (parenDepth > 0) parenDepth--

                '{' -> braceDepth++

                '}' -> {
                    if (braceDepth == 0 && parenDepth == 0) return i
                    if (braceDepth > 0) braceDepth--
                }

                '\n' -> if (parenDepth == 0 && braceDepth == 0) {
                    val nextNonWs = skipWhitespace(source, i + 1)
                    if (nextNonWs >= source.length) return i
                    val nextChar = source[nextNonWs]
                    // Continue multiline expression if next line starts with a fluent chain or operator
                    val continuesExpression = nextChar == '.' ||
                        nextChar == '?' ||
                        nextChar == '+' ||
                        (nextChar == ':' && nextNonWs + 1 < source.length && source[nextNonWs + 1] == ':')
                    if (!continuesExpression) {
                        return i
                    }
                }
            }
            i++
        }
        return source.length
    }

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

        if (filePath == CENTRAL_ERROR_MAPPER_FILE || filePath.endsWith("/$CENTRAL_ERROR_MAPPER_FILE")) {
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
