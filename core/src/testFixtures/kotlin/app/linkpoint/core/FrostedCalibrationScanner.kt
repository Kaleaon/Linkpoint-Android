package app.linkpoint.core

import java.io.File

/**
 * Static CI scanner preventing production UI code from bypassing `FrostedSurfaceContentTheme`
 * contrast calibration on Liquid Glass surfaces.
 *
 * Enforces two invariants:
 * 1. Production composables calling `themedLiquidGlass(` outside the self-calibrating / canvas-only
 *    allowlist (`GamepadActionWheelOverlay.kt`, `ThemedSurfacesAndCards.kt`, `ThemedTextFields.kt`,
 *    `WorldRadialPieMenu.kt`) must pair it with `ThemedFrostedGlassHost(` or `FrostedBackdropScope(`.
 * 2. Frosted host composables (`ThemedSurface`, `ThemedCard`, `ThemedClickableSurface`,
 *    `ThemedDialog`, `ThemedAlertDialog`, `ThemedBottomSheet`, `ThemedDropdownMenu`,
 *    `ThemedExposedDropdownMenu`, `FrostedBackdropScope`, `ThemedFrostedGlassHost`) must not read
 *    an outer `MaterialTheme.colorScheme` or `LocalLinkpointColorScheme.current` variable for the
 *    six recalibrated foreground tokens (`onSurface`, `onSurfaceVariant`, `primary`, `secondary`,
 *    `tertiary`, `error`) inside trailing content lambdas or named slot lambdas (`footer`,
 *    `headerActions`, `actions`, `header`, `title`, `text`, `confirmButton`, `dismissButton`,
 *    `icon`, `content`), while keeping outer `ColorScheme` reads legal for host parameter arguments
 *    (`containerColor`, `border`, `contentColor`) and allowing captures already taken inside an
 *    enclosing frosted host when no deeper recalibration occurs.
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
        "GamepadActionWheelOverlay.kt",
        "ThemedSurfacesAndCards.kt",
        "ThemedTextFields.kt",
        "WorldRadialPieMenu.kt",
    )

    val FROSTED_HOST_COMPOSABLES: Set<String> = setOf(
        "ThemedSurface",
        "ThemedCard",
        "ThemedClickableSurface",
        "ThemedDialog",
        "ThemedAlertDialog",
        "ThemedBottomSheet",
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

    val CALIBRATED_FOREGROUND_TOKENS: Set<String> = setOf(
        "onSurface",
        "onSurfaceVariant",
        "primary",
        "secondary",
        "tertiary",
        "error",
    )

    private val LIQUID_GLASS_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])themedLiquidGlass\s*\(""")
    private val CALIBRATED_HOST_REGEX = Regex("""(?<![A-Za-z0-9_])(ThemedFrostedGlassHost|FrostedBackdropScope)\s*\(""")
    private val FROSTED_HOST_CALL_REGEX = Regex(
        """(?<![A-Za-z0-9_.])(${FROSTED_HOST_COMPOSABLES.joinToString("|")})\s*(?=[({])""",
    )
    private val NAMED_ARG_PREFIX_REGEX = Regex("""^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=""")
    private val COLOR_SCHEME_VAL_REGEX = Regex(
        """\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::\s*[A-Za-z0-9_.<>?]+)?\s*=\s*(?:MaterialTheme\.colorScheme|LocalLinkpointColorScheme\.current)\b""",
    )
    private val FOREGROUND_TOKEN_REGEX = Regex(
        """(?<![A-Za-z0-9_.])([A-Za-z_][A-Za-z0-9_]*)\.(${CALIBRATED_FOREGROUND_TOKENS.joinToString("|")})\b""",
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

    fun scanOuterColorSchemeCapturesDirectories(
        mainRoots: List<File> = resolveMainKotlinRoots(),
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(mainRoots)) {
            violations += scanOuterColorSchemeCapturesSource(relativePath, file.readText())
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

    fun scanOuterColorSchemeCapturesSource(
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

    fun scanThemedSurfaceOuterColorSchemeCaptures(
        filePath: String,
        source: String,
    ): List<Violation> = scanOuterColorSchemeCapturesSource(filePath, source)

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
        val braceSpans = buildBraceSpans(sanitized, rangeStart, rangeEnd)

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
        if (hostCalls.isEmpty()) return emptyList()

        val allHostLambdas = hostCalls.flatMap { it.slotLambdas }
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
                for (fgMatch in FOREGROUND_TOKEN_REGEX.findAll(lambdaBody)) {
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
