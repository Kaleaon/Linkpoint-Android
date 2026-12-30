package app.linkpoint.core

import java.io.File

/**
 * Static CI scanner preventing `:app` production code from bypassing `FrostedSurfaceContentTheme`
 * contrast calibration on Liquid Glass surfaces.
 *
 * Enforces two invariants:
 * 1. Production composables calling `themedLiquidGlass(` outside the self-calibrating / canvas-only
 *    allowlist (`ThemedSurfacesAndCards.kt`, `ThemedTextFields.kt`, `WorldRadialPieMenu.kt`) must
 *    pair it with `ThemedFrostedGlassHost(` or `FrostedBackdropScope(`.
 * 2. `ThemedSurface(...) { ... }` content lambdas must not read an outer
 *    `MaterialTheme.colorScheme` variable for foreground tokens (`onSurface`, `onSurfaceVariant`,
 *    `primary`, `secondary`, `tertiary`, `error`), while keeping outer `MaterialTheme.colorScheme`
 *    reads legal for `ThemedSurface(...)` parameter arguments (`containerColor`, `border`, etc.).
 */
object FrostedCalibrationScanner {

    enum class ViolationKind {
        UNCALIBRATED_LIQUID_GLASS,
        OUTER_COLOR_SCHEME_CAPTURE,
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
        "ThemedSurfacesAndCards.kt",
        "ThemedTextFields.kt",
        "WorldRadialPieMenu.kt",
    )

    private val LIQUID_GLASS_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])themedLiquidGlass\s*\(""")
    private val CALIBRATED_HOST_REGEX = Regex("""(?<![A-Za-z0-9_])(ThemedFrostedGlassHost|FrostedBackdropScope)\s*\(""")
    private val THEMED_SURFACE_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])ThemedSurface\s*\(""")
    private val COLOR_SCHEME_VAL_REGEX = Regex("""\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*MaterialTheme\.colorScheme\b""")
    private val FOREGROUND_TOKEN_REGEX = Regex(
        """\b([A-Za-z_][A-Za-z0-9_]*)\.(onSurface|onSurfaceVariant|primary|secondary|tertiary|error)\b""",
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

    fun scanThemedSurfaceOuterColorSchemeCaptures(
        filePath: String,
        source: String,
    ): List<Violation> {
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val functions = extractTopLevelFunctions(sanitized)
        val violations = mutableListOf<Violation>()
        for (fn in functions) {
            violations += scanFunctionRangeForOuterColorSchemeCaptures(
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

    fun scanNamedFunctionOuterColorSchemeCaptures(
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
            violations += scanFunctionRangeForOuterColorSchemeCaptures(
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

    private fun scanFunctionRangeForOuterColorSchemeCaptures(
        filePath: String,
        source: String,
        sanitized: String,
        rawLines: List<String>,
        rangeStart: Int,
        rangeEnd: Int,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        val fnSlice = sanitized.substring(rangeStart, rangeEnd + 1)

        for (match in THEMED_SURFACE_CALL_REGEX.findAll(fnSlice)) {
            val callOffset = rangeStart + match.range.first
            val openParen = sanitized.indexOf('(', callOffset)
            if (openParen == -1 || openParen > rangeEnd) continue
            val closeParen = findMatchingDelimiter(sanitized, openParen, '(', ')', rangeEnd)
            if (closeParen == -1) continue

            var lambdaStart = closeParen + 1
            while (lambdaStart <= rangeEnd && sanitized[lambdaStart].isWhitespace()) {
                lambdaStart++
            }
            if (lambdaStart > rangeEnd || sanitized[lambdaStart] != '{') continue
            val lambdaEnd = findMatchingDelimiter(sanitized, lambdaStart, '{', '}', rangeEnd)
            if (lambdaEnd == -1) continue

            val beforeCall = sanitized.substring(rangeStart, callOffset)
            val outerCsVars = COLOR_SCHEME_VAL_REGEX.findAll(beforeCall)
                .map { it.groupValues[1] }
                .toSet()
            if (outerCsVars.isEmpty()) continue

            val lambdaBody = sanitized.substring(lambdaStart + 1, lambdaEnd)
            val reboundVars = COLOR_SCHEME_VAL_REGEX.findAll(lambdaBody)
                .map { it.groupValues[1] }
                .toSet()
            val uncalibratedOuterVars = outerCsVars - reboundVars
            if (uncalibratedOuterVars.isEmpty()) continue

            for (fgMatch in FOREGROUND_TOKEN_REGEX.findAll(lambdaBody)) {
                val varName = fgMatch.groupValues[1]
                if (varName !in uncalibratedOuterVars) continue
                val absoluteOffset = lambdaStart + 1 + fgMatch.range.first
                val lineNumber = countNewlinesBefore(source, absoluteOffset) + 1
                val tokenName = fgMatch.groupValues[2]
                violations += Violation(
                    kind = ViolationKind.OUTER_COLOR_SCHEME_CAPTURE,
                    filePath = filePath,
                    lineNumber = lineNumber,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                    detail = "outer MaterialTheme.colorScheme variable '$varName.$tokenName' read inside ThemedSurface content lambda; " +
                        "read MaterialTheme.colorScheme inside the content lambda instead",
                )
            }
        }
        return violations
    }

    private data class FunctionSpan(
        val name: String,
        val receiverType: String?,
        val bodyStart: Int,
        val bodyEnd: Int,
    )

    private fun extractTopLevelFunctions(sanitized: String): List<FunctionSpan> {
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

    private fun countNewlinesBefore(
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
