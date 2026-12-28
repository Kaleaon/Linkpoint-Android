package app.linkpoint.core

import java.io.File

/**
 * Static token-based scanner preventing non-live unit tests across `:core`, `:app`, and `:mockgrid`
 * from introducing wall-clock polling loops, standalone `Thread.sleep()` calls, local `eventually` /
 * `waitUntil` / `waitFor` / `awaitUntil` polling helpers, or tight `System.nanoTime()`
 * latency/speedup microbenchmark assertions.
 *
 * Non-live tests must use the shared event-driven harness in [EventDrivenTestHarness.kt]
 * (`TestSignal`, `awaitState`, `awaitStateValue`, `awaitIdle`, `awaitEvent`, `recordIn`,
 * `ScriptedEventQueue`, `FakeSim.awaitPacket`, `FakeSim.awaitState`, `MockGrid.awaitState`, etc.),
 * deterministic synchronization barriers (`CountDownLatch`), or `kotlinx-coroutines-test` `runTest`
 * virtual time. Wall-clock microbenchmarks belong in the `benchmarkTest` source set.
 */
object WallClockPollingScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val reason: String,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: $reason -> ${line.trim()}"
    }

    const val DEFAULT_BASELINE_PATH: String = "tools/ci/wall_clock_polling_baseline.txt"

    const val DEFAULT_REAL_DISPATCHER_BASELINE_PATH: String = "tools/ci/real_dispatcher_test_baseline.txt"

    const val SHORT_REAL_DISPATCHER_DELAY_MAX_MS: Long = 300L

    private val REAL_DISPATCHER_NAMES: Set<String> =
        setOf(
            "Default",
            "IO",
        )

    private val SYNC_GATE_TYPES: Set<String> =
        setOf(
            "CompletableDeferred",
            "CountDownLatch",
            "Channel",
            "Semaphore",
            "CyclicBarrier",
            "Phaser",
            "TestSignal",
        )

    val DEFAULT_EXEMPT_FILES: Set<String> =
        setOf(
            // Live-grid integration tests against real OpenSim / Second Life servers
            "OpenSimLiveTest.kt",
            "OpenSimLiveSessionTest.kt",
            "OpenSimLiveSocialTest.kt",
            "SecondLifeLiveTest.kt",
            "MaterialIdsOpenSimLiveTest.kt",
            // Harness, scanner & guardrail itself
            "EventDrivenTestHarness.kt",
            "WallClockPollingScanner.kt",
            "NoWallClockPollingGuardrailTest.kt",
        )

    private val KOTLIN_TIMING_HELPER_NAMES: Set<String> =
        setOf(
            "measureNanoTime",
            "measureTimeMillis",
            "measureTime",
        )

    private val DURATION_UNIT_SUFFIXES: Set<String> =
        setOf(
            "nanoseconds",
            "microseconds",
            "milliseconds",
            "seconds",
            "minutes",
        )

    private enum class TimingDurationUnit {
        NANOSECONDS,
        MICROSECONDS,
        MILLISECONDS,
        SECONDS,
        MINUTES,
    }

    private val LOCAL_HELPER_NAMES: Set<String> =
        setOf(
            "eventually",
            "eventuallySuspend",
            "waitUntil",
            "waitFor",
            "awaitUntil",
        )

    private val BENCHMARK_METRIC_TOKENS: List<String> =
        listOf(
            "speedup",
            "reductionpct",
            "timereduction",
            "cpupercent",
            "medianms",
            "medianns",
            "medianus",
            "avgblockms",
            "avgms",
            "p95",
            "p99",
            "frametime",
            "mainthreadareasearchms",
            "throughput",
            "opspersec",
            "usperupload",
            "nsperop",
        )

    private val COARSE_BOUND_HINTS: List<String> =
        listOf(
            "timeout",
            "budget",
            "limit",
            "expected",
            "minms",
            "maxms",
            "deadline",
            "ceiling",
        )

    private enum class TokenKind {
        IDENT,
        NUMBER,
        STRING,
        CHAR,
        LPAREN,
        RPAREN,
        LBRACE,
        RBRACE,
        LANGLE,
        RANGLE,
        DOT,
        AT,
        COMMA,
        OPERATOR,
        OTHER,
    }

    private data class Token(
        val kind: TokenKind,
        val text: String,
        val lineNumber: Int,
    )

    fun resolveModuleTestRoot(moduleName: String): File {
        val cwd = File(".").canonicalFile
        val candidates =
            buildList {
                if (cwd.name == moduleName) {
                    add(File("src/test/kotlin"))
                }
                add(File("$moduleName/src/test/kotlin"))
                add(File("..", "$moduleName/src/test/kotlin"))
                add(File("src/test/kotlin"))
            }
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate $moduleName/src/test/kotlin from ${File(".").absolutePath}")
    }

    fun resolveBaselineFile(relativePath: String = DEFAULT_BASELINE_PATH): File {
        val candidates =
            listOf(
                File(relativePath),
                File("..", relativePath),
            )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate baseline file '$relativePath' from ${File(".").absolutePath}")
    }

    fun parseBaseline(baselineFile: File): Pair<Map<String, Int>, List<String>> {
        val errors = mutableListOf<String>()
        val entries = LinkedHashMap<String, Int>()
        val orderedPaths = mutableListOf<String>()

        if (!baselineFile.isFile) {
            errors += "Baseline file '${baselineFile.path}' is missing."
            return entries to errors
        }

        val lines = baselineFile.readLines(Charsets.UTF_8)
        for ((index, rawLine) in lines.withIndex()) {
            val lineNo = index + 1
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            val parts = trimmed.split(Regex("""\s+"""))
            if (parts.size != 2) {
                errors += "${baselineFile.name}:$lineNo: expected '<repo-relative-path> <ceiling>', got '$rawLine'"
                continue
            }
            val path = parts[0]
            val ceiling = parts[1].toIntOrNull()
            if (ceiling == null || ceiling <= 0) {
                errors += "${baselineFile.name}:$lineNo: ceiling for '$path' must be a positive integer, got '${parts[1]}'"
                continue
            }
            if (path in entries) {
                errors += "${baselineFile.name}:$lineNo: duplicate baseline entry '$path'"
                continue
            }
            entries[path] = ceiling
            orderedPaths += path
        }

        if (orderedPaths != orderedPaths.sorted()) {
            errors += "${baselineFile.name}: entries must be sorted alphabetically."
        }

        return entries to errors
    }

    fun verifyModuleAgainstBaseline(
        moduleName: String,
        testRoot: File,
        baselineFile: File = resolveBaselineFile(),
        exemptFiles: Set<String> = DEFAULT_EXEMPT_FILES,
    ): List<String> {
        val (baseline, formatErrors) = parseBaseline(baselineFile)
        val errors = formatErrors.toMutableList()
        if (formatErrors.isNotEmpty() && baseline.isEmpty()) {
            return errors
        }

        val modulePrefix = "$moduleName/src/test/kotlin/"
        val moduleBaseline = baseline.filterKeys { it.startsWith(modulePrefix) }
        val violationsByFile = linkedMapOf<String, List<Violation>>()

        testRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { it.name in exemptFiles }
            .sortedBy { it.path }
            .forEach { file ->
                val relativePath = file.relativeTo(testRoot).path.replace('\\', '/')
                val repoPath = "$modulePrefix$relativePath"
                val fileViolations = scanSource(repoPath, file.readText(Charsets.UTF_8))
                if (fileViolations.isNotEmpty()) {
                    violationsByFile[repoPath] = fileViolations
                }
            }

        for ((repoPath, fileViolations) in violationsByFile) {
            val ceiling = moduleBaseline[repoPath]
            if (ceiling == null) {
                errors +=
                    "Unlisted file '$repoPath' has ${fileViolations.size} violation(s). " +
                    "Use EventDrivenTestHarness helpers (TestSignal, awaitState, awaitIdle), " +
                    "CountDownLatch, or kotlinx-coroutines-test runTest virtual time, or move " +
                    "wall-clock microbenchmarks to benchmarkTest:\n" +
                    fileViolations.joinToString("\n") { "  $it" }
            } else if (fileViolations.size > ceiling) {
                errors +=
                    "Baselined file '$repoPath' increased violations from ceiling $ceiling to ${fileViolations.size}. " +
                    "Do not add new polling loops, standalone Thread.sleep() calls, or tight System.nanoTime() benchmark assertions; " +
                    "use EventDrivenTestHarness helpers (TestSignal, awaitState, awaitIdle), CountDownLatch, " +
                    "or kotlinx-coroutines-test runTest virtual time instead:\n" +
                    fileViolations.joinToString("\n") { "  $it" }
            } else if (fileViolations.size < ceiling) {
                errors +=
                    "Stale baseline entry for '$repoPath' in $DEFAULT_BASELINE_PATH: " +
                    "ceiling is $ceiling but file now has ${fileViolations.size} violation(s). " +
                    "Lower this entry to ${fileViolations.size} so polling debt only shrinks."
            }
        }

        for ((repoPath, ceiling) in moduleBaseline) {
            if (repoPath !in violationsByFile) {
                errors +=
                    "Stale baseline entry for '$repoPath' (ceiling $ceiling) in $DEFAULT_BASELINE_PATH: " +
                    "file now has 0 violations or was removed. " +
                    "Remove this entry so polling debt only shrinks."
            }
        }

        return errors
    }

    fun verifyRealDispatcherBaseline(
        moduleName: String,
        testRoot: File,
        baselineFile: File = resolveBaselineFile(DEFAULT_REAL_DISPATCHER_BASELINE_PATH),
        exemptFiles: Set<String> = DEFAULT_EXEMPT_FILES,
    ): List<String> {
        val (baseline, formatErrors) = parseBaseline(baselineFile)
        val errors = formatErrors.toMutableList()
        if (formatErrors.isNotEmpty() && baseline.isEmpty()) {
            return errors
        }

        val modulePrefix = "$moduleName/src/test/kotlin/"
        val moduleBaseline = baseline.filterKeys { it.startsWith(modulePrefix) }
        val violationsByFile = linkedMapOf<String, List<Violation>>()

        testRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { it.name in exemptFiles }
            .sortedBy { it.path }
            .forEach { file ->
                val relativePath = file.relativeTo(testRoot).path.replace('\\', '/')
                val repoPath = "$modulePrefix$relativePath"
                val fileViolations = scanRealDispatcherSource(repoPath, file.readText(Charsets.UTF_8))
                if (fileViolations.isNotEmpty()) {
                    violationsByFile[repoPath] = fileViolations
                }
            }

        for ((repoPath, fileViolations) in violationsByFile) {
            val ceiling = moduleBaseline[repoPath]
            if (ceiling == null) {
                errors +=
                    "Unlisted file '$repoPath' has ${fileViolations.size} real-dispatcher violation(s). " +
                    "Use kotlinx-coroutines-test runTest virtual time, EventDrivenTestHarness " +
                    "(TestSignal, awaitState, awaitIdle), or a suspending CompletableDeferred gate " +
                    "instead of real Dispatchers.Default/IO timing waits:\n" +
                    fileViolations.joinToString("\n") { "  $it" }
            } else if (fileViolations.size > ceiling) {
                errors +=
                    "Baselined file '$repoPath' increased real-dispatcher violations from ceiling $ceiling to ${fileViolations.size}. " +
                    "Do not add new Dispatchers.Default/IO usages, short real-time delay() waits, or unguarded fetcher.hasAny() assertions; " +
                    "use kotlinx-coroutines-test runTest virtual time, EventDrivenTestHarness, or a suspending CompletableDeferred gate instead:\n" +
                    fileViolations.joinToString("\n") { "  $it" }
            } else if (fileViolations.size < ceiling) {
                errors +=
                    "Stale baseline entry for '$repoPath' in ${baselineFile.name}: " +
                    "ceiling is $ceiling but file now has ${fileViolations.size} real-dispatcher violation(s). " +
                    "Lower this entry to ${fileViolations.size} so real-dispatcher test debt only shrinks."
            }
        }

        for ((repoPath, ceiling) in moduleBaseline) {
            if (repoPath !in violationsByFile) {
                errors +=
                    "Stale baseline entry for '$repoPath' (ceiling $ceiling) in ${baselineFile.name}: " +
                    "file now has 0 real-dispatcher violations or was removed. " +
                    "Remove this entry so real-dispatcher test debt only shrinks."
            }
        }

        return errors
    }

    fun verifyNoVirtualTimeUdpMixing(
        moduleName: String,
        testRoot: File,
        exemptFiles: Set<String> = DEFAULT_EXEMPT_FILES,
    ): List<String> {
        val modulePrefix = "$moduleName/src/test/kotlin/"
        val errors = mutableListOf<String>()

        testRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { it.name in exemptFiles }
            .sortedBy { it.path }
            .forEach { file ->
                val relativePath = file.relativeTo(testRoot).path.replace('\\', '/')
                val repoPath = "$modulePrefix$relativePath"
                val fileViolations = scanVirtualTimeUdpSource(repoPath, file.readText(Charsets.UTF_8))
                if (fileViolations.isNotEmpty()) {
                    errors +=
                        "File '$repoPath' mixes virtual-time test dispatchers with real UDP handshakes " +
                        "(${fileViolations.size} violation(s)). Wrap ViewerSession.connect, logout, and real " +
                        "DatagramSocket/socket waits inside withContext(Dispatchers.Default), and do not wire " +
                        "UnconfinedTestDispatcher/StandardTestDispatcher into Circuit.maintenanceDispatcher " +
                        "in functions that call .connect():\n" +
                        fileViolations.joinToString("\n") { "  $it" }
                }
            }

        return errors
    }

    fun scanVirtualTimeUdpSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val lines = source.lines()
        val tokens = tokenize(source)
        val violations = mutableListOf<Violation>()

        val topLevelFunctions = findTopLevelFunctions(tokens)
        val functionBodyRanges = topLevelFunctions.map { it.second }
        val fileScopeTestDispatchers = collectTestDispatcherVars(tokens, range = tokens.indices, excludeRanges = functionBodyRanges)

        for ((funIndex, bodyRange) in topLevelFunctions) {
            if (isRunTestFunction(tokens, funIndex, bodyRange)) {
                val isolatedRanges = findRealDispatcherWithContextRanges(tokens, bodyRange).map { it.second }
                var idx = bodyRange.first
                while (idx <= bodyRange.last) {
                    if (isolatedRanges.any { idx in it }) {
                        idx++
                        continue
                    }
                    if (
                        idx + 2 <= bodyRange.last &&
                        tokens[idx].kind == TokenKind.DOT &&
                        tokens[idx + 1].kind == TokenKind.IDENT &&
                        tokens[idx + 1].text == "connect" &&
                        tokens[idx + 2].kind == TokenKind.LPAREN
                    ) {
                        val lineNo = tokens[idx + 1].lineNumber
                        violations +=
                            Violation(
                                filePath = filePath,
                                lineNumber = lineNo,
                                reason = "Unisolated .connect() call inside runTest virtual time; wrap in withContext(Dispatchers.Default)",
                                line = lines.getOrElse(lineNo - 1) { "" },
                            )
                        idx += 3
                        continue
                    }
                    if (
                        idx + 1 <= bodyRange.last &&
                        tokens[idx].kind == TokenKind.IDENT &&
                        tokens[idx].text == "DatagramSocket" &&
                        tokens[idx + 1].kind == TokenKind.LPAREN
                    ) {
                        val lineNo = tokens[idx].lineNumber
                        violations +=
                            Violation(
                                filePath = filePath,
                                lineNumber = lineNo,
                                reason = "Unisolated DatagramSocket usage inside runTest virtual time; isolate on Dispatchers.Default",
                                line = lines.getOrElse(lineNo - 1) { "" },
                            )
                        idx += 2
                        continue
                    }
                    idx++
                }
            }

            if (containsConnectCall(tokens, bodyRange)) {
                val testDispatcherVars =
                    fileScopeTestDispatchers +
                        collectTestDispatcherVars(
                            tokens = tokens,
                            range = bodyRange,
                            seedVars = fileScopeTestDispatchers,
                        )
                scanCircuitTestMaintenanceDispatchers(
                    filePath = filePath,
                    lines = lines,
                    tokens = tokens,
                    bodyRange = bodyRange,
                    testDispatcherVars = testDispatcherVars,
                    out = violations,
                )
            }
        }

        return violations.sortedWith(compareBy<Violation>({ it.lineNumber }, { it.reason }))
    }

    private fun containsConnectCall(
        tokens: List<Token>,
        bodyRange: IntRange,
    ): Boolean {
        for (idx in bodyRange.first..(bodyRange.last - 2)) {
            if (
                tokens[idx].kind == TokenKind.DOT &&
                tokens[idx + 1].kind == TokenKind.IDENT &&
                tokens[idx + 1].text == "connect" &&
                tokens[idx + 2].kind == TokenKind.LPAREN
            ) {
                return true
            }
        }
        return false
    }

    private fun collectTestDispatcherVars(
        tokens: List<Token>,
        range: IntRange,
        excludeRanges: List<IntRange> = emptyList(),
        seedVars: Set<String> = emptySet(),
    ): Set<String> {
        val vars = seedVars.toMutableSet()
        var idx = range.first
        while (idx <= range.last) {
            if (excludeRanges.any { idx in it }) {
                idx++
                continue
            }
            if (
                tokens[idx].kind == TokenKind.IDENT &&
                (tokens[idx].text == "val" || tokens[idx].text == "var") &&
                idx + 1 <= range.last &&
                tokens[idx + 1].kind == TokenKind.IDENT
            ) {
                val varName = tokens[idx + 1].text
                var cursor = idx + 2
                // Skip optional explicit type annotation `: Type` before `=`
                while (cursor <= range.last && tokens[cursor].lineNumber == tokens[idx + 1].lineNumber) {
                    if (tokens[cursor].kind == TokenKind.OTHER && tokens[cursor].text == "=") {
                        break
                    }
                    if (tokens[cursor].kind == TokenKind.LBRACE || tokens[cursor].kind == TokenKind.RBRACE) {
                        cursor = range.last + 1
                        break
                    }
                    cursor++
                }
                if (cursor <= range.last && tokens[cursor].kind == TokenKind.OTHER && tokens[cursor].text == "=") {
                    val rhsStart = cursor + 1
                    val rhsEnd = findInitializerEnd(tokens, rhsStart, range.last)
                    val rhsTokens = if (rhsStart <= rhsEnd) tokens.subList(rhsStart, rhsEnd + 1) else emptyList()
                    if (referencesTestDispatcher(rhsTokens, vars)) {
                        vars += varName
                    }
                    idx = rhsEnd + 1
                    continue
                }
            }
            idx++
        }
        return vars
    }

    private fun findInitializerEnd(
        tokens: List<Token>,
        start: Int,
        maxIndex: Int,
    ): Int {
        if (start > maxIndex) return maxIndex
        val startLine = tokens[start].lineNumber
        var parenDepth = 0
        var braceDepth = 0
        var idx = start
        while (idx <= maxIndex) {
            val tok = tokens[idx]
            if (idx > start && parenDepth == 0 && braceDepth == 0 && tok.lineNumber > startLine) {
                break
            }
            when (tok.kind) {
                TokenKind.LPAREN -> parenDepth++
                TokenKind.RPAREN -> if (parenDepth > 0) parenDepth-- else return idx - 1
                TokenKind.LBRACE -> braceDepth++
                TokenKind.RBRACE -> if (braceDepth > 0) braceDepth-- else return idx - 1
                else -> Unit
            }
            idx++
        }
        return (idx - 1).coerceAtLeast(start)
    }

    private fun referencesTestDispatcher(
        exprTokens: List<Token>,
        testDispatcherVars: Set<String>,
    ): Boolean {
        for (i in exprTokens.indices) {
            val tok = exprTokens[i]
            if (tok.kind != TokenKind.IDENT) continue
            if (tok.text == "UnconfinedTestDispatcher" || tok.text == "StandardTestDispatcher") {
                return true
            }
            if (tok.text in testDispatcherVars && (i == 0 || exprTokens[i - 1].kind != TokenKind.DOT)) {
                return true
            }
        }
        return false
    }

    private fun scanCircuitTestMaintenanceDispatchers(
        filePath: String,
        lines: List<String>,
        tokens: List<Token>,
        bodyRange: IntRange,
        testDispatcherVars: Set<String>,
        out: MutableList<Violation>,
    ) {
        var idx = bodyRange.first
        while (idx + 1 <= bodyRange.last) {
            if (
                tokens[idx].kind == TokenKind.IDENT &&
                tokens[idx].text == "Circuit" &&
                tokens[idx + 1].kind == TokenKind.LPAREN
            ) {
                val closeParen = findMatching(tokens, idx + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                if (closeParen != -1 && closeParen <= bodyRange.last) {
                    var argIdx = idx + 2
                    var parenDepth = 0
                    var braceDepth = 0
                    while (argIdx < closeParen) {
                        val tok = tokens[argIdx]
                        if (
                            parenDepth == 0 &&
                            braceDepth == 0 &&
                            tok.kind == TokenKind.IDENT &&
                            tok.text == "maintenanceDispatcher" &&
                            argIdx + 1 < closeParen &&
                            tokens[argIdx + 1].kind == TokenKind.OTHER &&
                            tokens[argIdx + 1].text == "="
                        ) {
                            val valueStart = argIdx + 2
                            var valueEnd = valueStart
                            var valParen = 0
                            var valBrace = 0
                            while (valueEnd < closeParen) {
                                val vt = tokens[valueEnd]
                                if (valParen == 0 && valBrace == 0 && vt.kind == TokenKind.COMMA) {
                                    break
                                }
                                when (vt.kind) {
                                    TokenKind.LPAREN -> valParen++
                                    TokenKind.RPAREN -> if (valParen > 0) valParen--
                                    TokenKind.LBRACE -> valBrace++
                                    TokenKind.RBRACE -> if (valBrace > 0) valBrace--
                                    else -> Unit
                                }
                                valueEnd++
                            }
                            val valueTokens =
                                if (valueStart < valueEnd) tokens.subList(valueStart, valueEnd) else emptyList()
                            if (referencesTestDispatcher(valueTokens, testDispatcherVars)) {
                                val lineNo = tok.lineNumber
                                out +=
                                    Violation(
                                        filePath = filePath,
                                        lineNumber = lineNo,
                                        reason =
                                        "Paused TestDispatcher wired into Circuit.maintenanceDispatcher in function calling .connect(); " +
                                            "omit maintenanceDispatcher or use a real dispatcher",
                                        line = lines.getOrElse(lineNo - 1) { "" },
                                    )
                            }
                            argIdx = valueEnd + 1
                            continue
                        }
                        when (tok.kind) {
                            TokenKind.LPAREN -> parenDepth++
                            TokenKind.RPAREN -> if (parenDepth > 0) parenDepth--
                            TokenKind.LBRACE -> braceDepth++
                            TokenKind.RBRACE -> if (braceDepth > 0) braceDepth--
                            else -> Unit
                        }
                        argIdx++
                    }
                    idx = closeParen + 1
                    continue
                }
            }
            idx++
        }
    }

    fun scanRealDispatcherSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val lines = source.lines()
        val tokens = tokenize(source)
        val violations = mutableListOf<Violation>()

        val topLevelFunctions = findTopLevelFunctions(tokens)
        val isolatedRunTestDispatcherIndices = hashSetOf<Int>()
        for ((funIndex, bodyRange) in topLevelFunctions) {
            if (!isRunTestFunction(tokens, funIndex, bodyRange)) continue
            for ((dispatcherIdx, _) in findRealDispatcherWithContextRanges(tokens, bodyRange)) {
                isolatedRunTestDispatcherIndices += dispatcherIdx
            }
        }

        val realDispatcherIndices = mutableListOf<Int>()
        for (i in 0 until tokens.size - 2) {
            if (
                tokens[i].kind == TokenKind.IDENT &&
                tokens[i].text == "Dispatchers" &&
                tokens[i + 1].kind == TokenKind.DOT &&
                tokens[i + 2].kind == TokenKind.IDENT &&
                tokens[i + 2].text in REAL_DISPATCHER_NAMES
            ) {
                if (i in isolatedRunTestDispatcherIndices) continue
                realDispatcherIndices += i
                val lineNo = tokens[i].lineNumber
                violations +=
                    Violation(
                        filePath = filePath,
                        lineNumber = lineNo,
                        reason = "Real coroutine dispatcher (Dispatchers.${tokens[i + 2].text}) in non-live unit test",
                        line = lines.getOrElse(lineNo - 1) { "" },
                    )
            }
        }

        if (realDispatcherIndices.isEmpty()) {
            return violations
        }

        val hasFileScopeRealDispatcher =
            realDispatcherIndices.any { idx -> topLevelFunctions.none { (_, range) -> idx in range } }

        for ((funIndex, bodyRange) in topLevelFunctions) {
            val fnHasRealDispatcher =
                hasFileScopeRealDispatcher || realDispatcherIndices.any { it in bodyRange }
            if (!fnHasRealDispatcher) continue

            val bodyTokens = tokens.subList(bodyRange.first, bodyRange.last + 1)
            val isRunTest = isRunTestFunction(tokens, funIndex, bodyRange)
            if (!isRunTest) {
                scanShortRealDispatcherDelays(filePath, lines, bodyTokens, violations)
            }
            scanUnguardedFetcherHasAny(filePath, lines, bodyTokens, violations)
        }

        return violations.sortedWith(compareBy<Violation>({ it.lineNumber }, { it.reason }))
    }

    private fun findTopLevelFunctions(tokens: List<Token>): List<Pair<Int, IntRange>> {
        val topLevelFunctions = mutableListOf<Pair<Int, IntRange>>()
        var i = 0
        while (i < tokens.size) {
            if (tokens[i].kind == TokenKind.IDENT && tokens[i].text == "fun") {
                val bodyRange = findFunctionBodyRange(tokens, i)
                if (bodyRange != null) {
                    topLevelFunctions += i to bodyRange
                    i = bodyRange.last + 1
                    continue
                }
            }
            i++
        }
        return topLevelFunctions
    }

    private fun findRealDispatcherWithContextRanges(
        tokens: List<Token>,
        bodyRange: IntRange,
    ): List<Pair<Int, IntRange>> {
        val isolated = mutableListOf<Pair<Int, IntRange>>()
        var i = bodyRange.first
        while (i <= bodyRange.last) {
            if (
                tokens[i].kind == TokenKind.IDENT &&
                tokens[i].text == "withContext" &&
                i + 1 <= bodyRange.last &&
                tokens[i + 1].kind == TokenKind.LPAREN
            ) {
                val closeParen = findMatching(tokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                if (
                    closeParen != -1 &&
                    closeParen + 1 <= bodyRange.last &&
                    tokens[closeParen + 1].kind == TokenKind.LBRACE
                ) {
                    var dispatcherIdx = -1
                    for (j in (i + 2)..(closeParen - 3)) {
                        if (
                            tokens[j].kind == TokenKind.IDENT &&
                            tokens[j].text == "Dispatchers" &&
                            tokens[j + 1].kind == TokenKind.DOT &&
                            tokens[j + 2].kind == TokenKind.IDENT &&
                            tokens[j + 2].text in REAL_DISPATCHER_NAMES
                        ) {
                            dispatcherIdx = j
                            break
                        }
                    }
                    if (dispatcherIdx != -1) {
                        val closeBrace = findMatching(tokens, closeParen + 1, TokenKind.LBRACE, TokenKind.RBRACE)
                        if (closeBrace != -1 && closeBrace <= bodyRange.last) {
                            isolated += dispatcherIdx to ((closeParen + 1)..closeBrace)
                            i = closeBrace + 1
                            continue
                        }
                    }
                }
            }
            i++
        }
        return isolated
    }

    private fun isRunTestFunction(
        tokens: List<Token>,
        funIndex: Int,
        bodyRange: IntRange,
    ): Boolean {
        for (idx in funIndex until bodyRange.first) {
            if (tokens[idx].kind == TokenKind.IDENT && tokens[idx].text == "runTest") {
                return true
            }
        }
        for (idx in bodyRange.first..bodyRange.last) {
            if (
                tokens[idx].kind == TokenKind.IDENT &&
                tokens[idx].text == "runTest" &&
                idx + 1 <= bodyRange.last &&
                (tokens[idx + 1].kind == TokenKind.LBRACE || tokens[idx + 1].kind == TokenKind.LPAREN)
            ) {
                return true
            }
        }
        return false
    }

    private fun scanShortRealDispatcherDelays(
        filePath: String,
        lines: List<String>,
        bodyTokens: List<Token>,
        out: MutableList<Violation>,
    ) {
        var i = 0
        while (i < bodyTokens.size) {
            val tok = bodyTokens[i]
            if (
                tok.kind == TokenKind.IDENT &&
                tok.text == "delay" &&
                i + 1 < bodyTokens.size &&
                bodyTokens[i + 1].kind == TokenKind.LPAREN
            ) {
                val isUnqualified = i == 0 || bodyTokens[i - 1].kind != TokenKind.DOT
                val isKotlinxCoroutinesDelay =
                    i >= 4 &&
                        bodyTokens[i - 4].kind == TokenKind.IDENT &&
                        bodyTokens[i - 4].text == "kotlinx" &&
                        bodyTokens[i - 3].kind == TokenKind.DOT &&
                        bodyTokens[i - 2].kind == TokenKind.IDENT &&
                        bodyTokens[i - 2].text == "coroutines" &&
                        bodyTokens[i - 1].kind == TokenKind.DOT
                if (isUnqualified || isKotlinxCoroutinesDelay) {
                    val closeParen = findMatching(bodyTokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                    if (closeParen != -1) {
                        val argTokens = bodyTokens.subList(i + 2, closeParen)
                        val delayMs = parseShortDelayMillis(argTokens)
                        if (delayMs != null && delayMs <= SHORT_REAL_DISPATCHER_DELAY_MAX_MS) {
                            val lineNo = tok.lineNumber
                            out +=
                                Violation(
                                    filePath = filePath,
                                    lineNumber = lineNo,
                                    reason = "Short real-time delay() (${delayMs}ms) with real dispatcher",
                                    line = lines.getOrElse(lineNo - 1) { "" },
                                )
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }
            i++
        }
    }

    private fun parseShortDelayMillis(argTokens: List<Token>): Long? {
        if (argTokens.size == 1 && argTokens[0].kind == TokenKind.NUMBER) {
            val value = parseNumericValue(argTokens[0].text) ?: return null
            if (value < 0.0) return null
            return value.toLong()
        }
        if (
            argTokens.size == 3 &&
            argTokens[0].kind == TokenKind.NUMBER &&
            argTokens[1].kind == TokenKind.DOT &&
            argTokens[2].kind == TokenKind.IDENT &&
            isDurationUnitSuffix(argTokens[2].text)
        ) {
            val value = parseNumericValue(argTokens[0].text) ?: return null
            if (value < 0.0) return null
            val ms =
                when (detectDurationUnit(listOf(argTokens[2].text))) {
                    TimingDurationUnit.NANOSECONDS -> value / 1_000_000.0
                    TimingDurationUnit.MICROSECONDS -> value / 1_000.0
                    TimingDurationUnit.MILLISECONDS -> value
                    TimingDurationUnit.SECONDS -> value * 1_000.0
                    TimingDurationUnit.MINUTES -> value * 60_000.0
                }
            return ms.toLong()
        }
        return null
    }

    private fun scanUnguardedFetcherHasAny(
        filePath: String,
        lines: List<String>,
        bodyTokens: List<Token>,
        out: MutableList<Violation>,
    ) {
        val hasSyncGate = bodyTokens.any { it.kind == TokenKind.IDENT && it.text in SYNC_GATE_TYPES }
        if (hasSyncGate) return

        var i = 0
        while (i < bodyTokens.size) {
            val tok = bodyTokens[i]
            if (
                tok.kind == TokenKind.IDENT &&
                tok.text == "assertTrue" &&
                i + 1 < bodyTokens.size &&
                bodyTokens[i + 1].kind == TokenKind.LPAREN
            ) {
                val closeParen = findMatching(bodyTokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                if (closeParen != -1) {
                    val argTokens = bodyTokens.subList(i + 2, closeParen)
                    if (containsFetcherHasAnyCall(argTokens)) {
                        val lineNo = tok.lineNumber
                        out +=
                            Violation(
                                filePath = filePath,
                                lineNumber = lineNo,
                                reason = "Unguarded fetcher.hasAny() assertion with real dispatcher",
                                line = lines.getOrElse(lineNo - 1) { "" },
                            )
                    }
                    i = closeParen + 1
                    continue
                }
            }
            i++
        }
    }

    private fun containsFetcherHasAnyCall(tokens: List<Token>): Boolean {
        for (i in 0 until tokens.size - 2) {
            if (
                tokens[i].kind == TokenKind.DOT &&
                tokens[i + 1].kind == TokenKind.IDENT &&
                tokens[i + 1].text == "hasAny" &&
                tokens[i + 2].kind == TokenKind.LPAREN
            ) {
                return true
            }
        }
        return false
    }

    fun scanDirectory(
        testRoot: File,
        exemptFiles: Set<String> = DEFAULT_EXEMPT_FILES,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        testRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { it.name in exemptFiles }
            .sortedBy { it.path }
            .forEach { file ->
                val relativePath = file.relativeTo(testRoot).path.replace('\\', '/')
                violations += scanSource(relativePath, file.readText(Charsets.UTF_8))
            }
        return violations
    }

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val lines = source.lines()
        val tokens = tokenize(source)
        val violations = mutableListOf<Violation>()

        scanLocalHelpers(filePath, lines, tokens, violations)
        val flaggedLoopRanges = scanPollingLoops(filePath, lines, tokens, violations)
        scanStandaloneThreadSleeps(filePath, lines, tokens, flaggedLoopRanges, violations)
        scanNanoTimeBenchmarkAssertions(filePath, lines, tokens, violations)

        return violations.sortedWith(compareBy<Violation>({ it.lineNumber }, { it.reason }))
    }

    private fun scanLocalHelpers(
        filePath: String,
        lines: List<String>,
        tokens: List<Token>,
        out: MutableList<Violation>,
    ) {
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.IDENT && tok.text == "fun") {
                var j = i + 1
                // Skip optional generic type parameter list <...>
                if (j < tokens.size && tokens[j].kind == TokenKind.LANGLE) {
                    val closing = findMatchingAngle(tokens, j)
                    if (closing != -1) {
                        j = closing + 1
                    }
                }
                // Optional receiver type before name: `Receiver.name(`
                while (j + 1 < tokens.size && tokens[j].kind == TokenKind.IDENT && tokens[j + 1].kind == TokenKind.DOT) {
                    j += 2
                }
                if (
                    j + 1 < tokens.size &&
                    tokens[j].kind == TokenKind.IDENT &&
                    tokens[j].text in LOCAL_HELPER_NAMES &&
                    tokens[j + 1].kind == TokenKind.LPAREN
                ) {
                    val lineNo = tok.lineNumber
                    out +=
                        Violation(
                            filePath = filePath,
                            lineNumber = lineNo,
                            reason = "Local polling helper definition",
                            line = lines.getOrElse(lineNo - 1) { "" },
                        )
                }
            }
            i++
        }
    }

    private fun scanPollingLoops(
        filePath: String,
        lines: List<String>,
        tokens: List<Token>,
        out: MutableList<Violation>,
    ): List<IntRange> {
        val flaggedLoopRanges = mutableListOf<IntRange>()
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.IDENT) {
                when (tok.text) {
                    "while" -> {
                        if (i + 1 < tokens.size && tokens[i + 1].kind == TokenKind.LPAREN) {
                            val closeParen = findMatching(tokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                            if (closeParen != -1) {
                                val condTokens = tokens.subList(i + 2, closeParen)
                                val isWallClock = containsWallClockCall(condTokens)
                                val counterCandidates = if (isWallClock) emptySet() else extractComparedCounterIdentifiers(condTokens)
                                if (isWallClock || counterCandidates.isNotEmpty()) {
                                    val bodyRange = extractLoopBodyRange(tokens, closeParen + 1)
                                    val bodyTokens = tokensInRange(tokens, bodyRange)
                                    if (containsSleepOrDelay(bodyTokens)) {
                                        val reason =
                                            when {
                                                isWallClock -> "Wall-clock polling loop with delay()/Thread.sleep()/CountDownLatch.await()"

                                                mutatesAnyIdentifier(bodyTokens, counterCandidates) ->
                                                    "Counter-bounded polling loop with delay()/Thread.sleep()/CountDownLatch.await()"

                                                else -> null
                                            }
                                        if (reason != null) {
                                            flaggedLoopRanges += bodyRange
                                            val lineNo = tok.lineNumber
                                            out +=
                                                Violation(
                                                    filePath = filePath,
                                                    lineNumber = lineNo,
                                                    reason = reason,
                                                    line = lines.getOrElse(lineNo - 1) { "" },
                                                )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    "repeat" -> {
                        val isMemberCall = i > 0 && tokens[i - 1].kind == TokenKind.DOT
                        if (!isMemberCall && i + 1 < tokens.size && tokens[i + 1].kind == TokenKind.LPAREN) {
                            val closeParen = findMatching(tokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                            if (closeParen != -1 && closeParen + 1 < tokens.size && tokens[closeParen + 1].kind == TokenKind.LBRACE) {
                                val closeBrace = findMatching(tokens, closeParen + 1, TokenKind.LBRACE, TokenKind.RBRACE)
                                val bodyEndExclusive = if (closeBrace != -1) closeBrace else tokens.size
                                val bodyRange = (closeParen + 2) until bodyEndExclusive
                                val bodyTokens = tokensInRange(tokens, bodyRange)
                                if (containsSleepOrDelay(bodyTokens) && containsRepeatEarlyExit(bodyTokens)) {
                                    flaggedLoopRanges += bodyRange
                                    val lineNo = tok.lineNumber
                                    out +=
                                        Violation(
                                            filePath = filePath,
                                            lineNumber = lineNo,
                                            reason = "repeat() polling loop with delay()/Thread.sleep() and early exit",
                                            line = lines.getOrElse(lineNo - 1) { "" },
                                        )
                                }
                            }
                        }
                    }

                    "withTimeout", "withTimeoutOrNull" -> {
                        val isCoroutineTimeoutCall = isUnqualifiedOrKotlinxCoroutinesCall(tokens, i)
                        if (isCoroutineTimeoutCall && i + 1 < tokens.size && tokens[i + 1].kind == TokenKind.LPAREN) {
                            val closeParen = findMatching(tokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                            if (closeParen != -1 && closeParen + 1 < tokens.size && tokens[closeParen + 1].kind == TokenKind.LBRACE) {
                                val closeBrace = findMatching(tokens, closeParen + 1, TokenKind.LBRACE, TokenKind.RBRACE)
                                val bodyEndExclusive = if (closeBrace != -1) closeBrace else tokens.size
                                val bodyRange = (closeParen + 2) until bodyEndExclusive
                                val bodyTokens = tokensInRange(tokens, bodyRange)
                                if (containsWhileWithSleepOrDelay(bodyTokens)) {
                                    flaggedLoopRanges += bodyRange
                                    val lineNo = tok.lineNumber
                                    out +=
                                        Violation(
                                            filePath = filePath,
                                            lineNumber = lineNo,
                                            reason = "withTimeout() while-delay/Thread.sleep() polling loop",
                                            line = lines.getOrElse(lineNo - 1) { "" },
                                        )
                                }
                            }
                        }
                    }
                }
            }
            i++
        }
        return flaggedLoopRanges
    }

    private fun scanStandaloneThreadSleeps(
        filePath: String,
        lines: List<String>,
        tokens: List<Token>,
        flaggedLoopRanges: List<IntRange>,
        out: MutableList<Violation>,
    ) {
        var i = 0
        while (i + 3 < tokens.size) {
            if (
                tokens[i].kind == TokenKind.IDENT &&
                tokens[i].text == "Thread" &&
                tokens[i + 1].kind == TokenKind.DOT &&
                tokens[i + 2].kind == TokenKind.IDENT &&
                tokens[i + 2].text == "sleep" &&
                tokens[i + 3].kind == TokenKind.LPAREN
            ) {
                val insideFlaggedLoop = flaggedLoopRanges.any { range -> i in range }
                if (!insideFlaggedLoop) {
                    val lineNo = tokens[i].lineNumber
                    out +=
                        Violation(
                            filePath = filePath,
                            lineNumber = lineNo,
                            reason = "Standalone Thread.sleep() call",
                            line = lines.getOrElse(lineNo - 1) { "" },
                        )
                }
                i += 4
                continue
            }
            i++
        }
    }

    private fun scanNanoTimeBenchmarkAssertions(
        filePath: String,
        lines: List<String>,
        tokens: List<Token>,
        out: MutableList<Violation>,
    ) {
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.IDENT && tok.text == "fun") {
                val bodyRange = findFunctionBodyRange(tokens, i)
                if (bodyRange != null) {
                    val bodyTokens = tokens.subList(bodyRange.first, bodyRange.last + 1)
                    if (containsNanoTimeDelta(bodyTokens)) {
                        scanAssertionsInNanoTimeFunction(filePath, lines, bodyTokens, out)
                    }
                    // Advance past the entire function body so nested local functions are not double-scanned.
                    i = bodyRange.last + 1
                    continue
                }
            }
            i++
        }
    }

    private fun findFunctionBodyRange(
        tokens: List<Token>,
        funIndex: Int,
    ): IntRange? {
        var j = funIndex + 1
        // Skip optional generic parameter list <...>
        if (j < tokens.size && tokens[j].kind == TokenKind.LANGLE) {
            val closing = findMatchingAngle(tokens, j)
            if (closing != -1) j = closing + 1
        }
        // Advance to parameter list '('
        while (j < tokens.size && tokens[j].kind != TokenKind.LPAREN && tokens[j].kind != TokenKind.LBRACE) {
            j++
        }
        if (j >= tokens.size || tokens[j].kind != TokenKind.LPAREN) return null
        val closeParen = findMatching(tokens, j, TokenKind.LPAREN, TokenKind.RPAREN)
        if (closeParen == -1) return null

        var k = closeParen + 1
        while (k < tokens.size) {
            when (tokens[k].kind) {
                TokenKind.LBRACE -> {
                    val closeBrace = findMatching(tokens, k, TokenKind.LBRACE, TokenKind.RBRACE)
                    return if (closeBrace != -1) k..closeBrace else null
                }

                TokenKind.OPERATOR, TokenKind.OTHER -> {
                    if (tokens[k].text == "=") {
                        // Expression-body function, e.g. `fun foo() = runTest { ... }` or `= runBlocking { ... }`
                        var m = k + 1
                        var parenDepth = 0
                        while (m < tokens.size) {
                            when (tokens[m].kind) {
                                TokenKind.LPAREN -> parenDepth++

                                TokenKind.RPAREN -> if (parenDepth > 0) parenDepth-- else return null

                                TokenKind.LBRACE -> {
                                    val closeBrace = findMatching(tokens, m, TokenKind.LBRACE, TokenKind.RBRACE)
                                    return if (closeBrace != -1) m..closeBrace else null
                                }

                                TokenKind.RBRACE -> return null

                                TokenKind.IDENT -> {
                                    if (parenDepth == 0 && (tokens[m].text == "fun" || tokens[m].text == "class")) {
                                        return null
                                    }
                                }

                                else -> Unit
                            }
                            m++
                        }
                        return null
                    }
                }

                TokenKind.RBRACE -> return null

                else -> Unit
            }
            k++
        }
        return null
    }

    private fun containsNanoTimeDelta(tokens: List<Token>): Boolean {
        for (i in tokens.indices) {
            if (
                i + 3 < tokens.size &&
                tokens[i].kind == TokenKind.IDENT &&
                tokens[i].text == "System" &&
                tokens[i + 1].kind == TokenKind.DOT &&
                tokens[i + 2].kind == TokenKind.IDENT &&
                tokens[i + 2].text == "nanoTime" &&
                tokens[i + 3].kind == TokenKind.LPAREN
            ) {
                return true
            }
            if (
                i + 1 < tokens.size &&
                tokens[i].kind == TokenKind.IDENT &&
                tokens[i].text in KOTLIN_TIMING_HELPER_NAMES &&
                (tokens[i + 1].kind == TokenKind.LPAREN || tokens[i + 1].kind == TokenKind.LBRACE) &&
                (i == 0 || tokens[i - 1].kind != TokenKind.IDENT || tokens[i - 1].text != "fun")
            ) {
                return true
            }
        }
        return false
    }

    private fun scanAssertionsInNanoTimeFunction(
        filePath: String,
        lines: List<String>,
        bodyTokens: List<Token>,
        out: MutableList<Violation>,
    ) {
        var i = 0
        while (i < bodyTokens.size) {
            val tok = bodyTokens[i]
            if (
                tok.kind == TokenKind.IDENT &&
                (tok.text == "assertTrue" || tok.text == "assertFalse") &&
                i + 1 < bodyTokens.size &&
                bodyTokens[i + 1].kind == TokenKind.LPAREN
            ) {
                val closeParen = findMatching(bodyTokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                if (closeParen != -1) {
                    val argTokens = bodyTokens.subList(i + 2, closeParen)
                    val conditionTokens = extractLastTopLevelArg(argTokens)
                    if (isTightNanoTimeBenchmarkAssertion(conditionTokens)) {
                        val lineNo = tok.lineNumber
                        out +=
                            Violation(
                                filePath = filePath,
                                lineNumber = lineNo,
                                reason = "Tight System.nanoTime() / Kotlin timing helper latency/speedup benchmark assertion",
                                line = lines.getOrElse(lineNo - 1) { "" },
                            )
                    }
                    i = closeParen + 1
                    continue
                }
            }
            i++
        }
    }

    private fun extractLastTopLevelArg(argTokens: List<Token>): List<Token> {
        var parenDepth = 0
        var braceDepth = 0
        var lastComma = -1
        for (i in argTokens.indices) {
            when (argTokens[i].kind) {
                TokenKind.LPAREN -> parenDepth++

                TokenKind.RPAREN -> parenDepth--

                TokenKind.LBRACE -> braceDepth++

                TokenKind.RBRACE -> braceDepth--

                TokenKind.COMMA -> {
                    if (parenDepth == 0 && braceDepth == 0) {
                        lastComma = i
                    }
                }

                else -> Unit
            }
        }
        return if (lastComma in 0 until argTokens.lastIndex) {
            argTokens.subList(lastComma + 1, argTokens.size)
        } else {
            argTokens
        }
    }

    private fun isTightNanoTimeBenchmarkAssertion(conditionTokens: List<Token>): Boolean {
        val opIndex = conditionTokens.indexOfFirst { it.isComparisonOperator() }
        if (opIndex <= 0 || opIndex >= conditionTokens.lastIndex) return false

        val lhs = conditionTokens.subList(0, opIndex)
        val rhs = conditionTokens.subList(opIndex + 1, conditionTokens.size)
        val allIdents = conditionTokens.filter { it.kind == TokenKind.IDENT }.map { it.text.lowercase() }

        // 1. Any explicit benchmark metric (speedup, reductionPct, cpuPercent, medianMs, avgBlockMs, p95, etc.)
        if (allIdents.any { ident -> BENCHMARK_METRIC_TOKENS.any { hint -> ident.contains(hint) } }) {
            return true
        }

        // 2. Direct comparison between two nanoTime-measured durations (e.g., optimizedNanos < baselineNanos)
        val lhsIdents = lhs.filter { it.kind == TokenKind.IDENT }.map { it.text }
        val rhsIdents = rhs.filter { it.kind == TokenKind.IDENT }.map { it.text }
        val lhsHasDuration = lhsIdents.any(::isDurationIdent)
        val rhsHasDuration = rhsIdents.any(::isDurationIdent)
        val hasCoarseHint = allIdents.any { ident -> COARSE_BOUND_HINTS.any { hint -> ident.contains(hint) } }
        if (lhsHasDuration && rhsHasDuration && !hasCoarseHint) {
            return true
        }

        // 3. Tight numeric threshold on a timing-derived duration (< 100ms / < 100_000us / < 100_000_000ns)
        if (!hasCoarseHint) {
            val numberToken = (rhs.singleOrNull { it.kind == TokenKind.NUMBER } ?: lhs.singleOrNull { it.kind == TokenKind.NUMBER })
            val allDurationIdents = lhsIdents + rhsIdents
            val hasDurationSignal = allDurationIdents.any(::isDurationIdent) || allDurationIdents.any(::isDurationUnitSuffix)
            if (numberToken != null && hasDurationSignal) {
                val threshold = parseNumericValue(numberToken.text)
                if (threshold != null) {
                    val isTight =
                        when (detectDurationUnit(allDurationIdents)) {
                            TimingDurationUnit.NANOSECONDS -> threshold < 100_000_000.0
                            TimingDurationUnit.MICROSECONDS -> threshold < 100_000.0
                            TimingDurationUnit.MILLISECONDS -> threshold < 100.0
                            TimingDurationUnit.SECONDS -> threshold < 0.1
                            TimingDurationUnit.MINUTES -> threshold < (0.1 / 60.0)
                        }
                    if (isTight) return true
                }
            }
        }

        return false
    }

    private fun Token.isComparisonOperator(): Boolean = (kind == TokenKind.LANGLE || kind == TokenKind.RANGLE) ||
        (kind == TokenKind.OPERATOR && (text == "<=" || text == ">="))

    private fun isDurationIdent(ident: String): Boolean {
        val lowerIdent = ident.lowercase()
        if (COARSE_BOUND_HINTS.any { lowerIdent.contains(it) }) return false
        return ident.endsWith("Ms") ||
            lowerIdent == "ms" ||
            lowerIdent.endsWith("_ms") ||
            lowerIdent.endsWith("millis") ||
            lowerIdent == "inwholemilliseconds" ||
            ident.endsWith("Ns") ||
            lowerIdent == "ns" ||
            lowerIdent.endsWith("_ns") ||
            lowerIdent.endsWith("nanos") ||
            lowerIdent == "inwholenanoseconds" ||
            ident.endsWith("Us") ||
            lowerIdent == "us" ||
            lowerIdent.endsWith("_us") ||
            lowerIdent.endsWith("micros") ||
            lowerIdent == "inwholemicroseconds" ||
            lowerIdent == "inwholeseconds" ||
            lowerIdent == "inwholeminutes" ||
            lowerIdent.contains("elapsed") ||
            lowerIdent.contains("latency") ||
            lowerIdent.contains("duration")
    }

    private fun isDurationUnitSuffix(ident: String): Boolean = ident.lowercase() in DURATION_UNIT_SUFFIXES

    private fun detectDurationUnit(idents: List<String>): TimingDurationUnit {
        for (ident in idents) {
            val lower = ident.lowercase()
            when {
                ident.endsWith("Ns") ||
                    lower == "ns" ||
                    lower.endsWith("_ns") ||
                    lower.endsWith("nanos") ||
                    lower.endsWith("nanoseconds") ->
                    return TimingDurationUnit.NANOSECONDS

                ident.endsWith("Us") ||
                    lower == "us" ||
                    lower.endsWith("_us") ||
                    lower.endsWith("micros") ||
                    lower.endsWith("microseconds") ->
                    return TimingDurationUnit.MICROSECONDS

                ident.endsWith("Ms") ||
                    lower == "ms" ||
                    lower.endsWith("_ms") ||
                    lower.endsWith("millis") ||
                    lower.endsWith("milliseconds") ->
                    return TimingDurationUnit.MILLISECONDS

                lower == "seconds" || lower == "inwholeseconds" ->
                    return TimingDurationUnit.SECONDS

                lower == "minutes" || lower == "inwholeminutes" ->
                    return TimingDurationUnit.MINUTES
            }
        }
        return TimingDurationUnit.MILLISECONDS
    }

    private fun parseNumericValue(raw: String): Double? = raw.replace("_", "").trimEnd('L', 'l', 'F', 'f', 'D', 'd').toDoubleOrNull()

    private fun extractLoopBodyRange(
        tokens: List<Token>,
        bodyStart: Int,
    ): IntRange {
        if (bodyStart >= tokens.size) return IntRange.EMPTY
        if (tokens[bodyStart].kind == TokenKind.LBRACE) {
            val closeBrace = findMatching(tokens, bodyStart, TokenKind.LBRACE, TokenKind.RBRACE)
            return if (closeBrace != -1) {
                (bodyStart + 1) until closeBrace
            } else {
                (bodyStart + 1) until tokens.size
            }
        }
        // Single-statement loop body: capture the entire statement on its starting line (extending
        // across balanced parentheses if the call spans lines).
        val startLine = tokens[bodyStart].lineNumber
        var end = bodyStart
        var parenDepth = 0
        while (end < tokens.size) {
            val t = tokens[end]
            if (parenDepth == 0 && t.lineNumber != startLine) break
            when (t.kind) {
                TokenKind.LPAREN -> parenDepth++
                TokenKind.RPAREN -> if (parenDepth > 0) parenDepth-- else break
                TokenKind.RBRACE -> if (parenDepth == 0) break
                else -> Unit
            }
            end++
        }
        return bodyStart until end
    }

    private fun tokensInRange(
        tokens: List<Token>,
        range: IntRange,
    ): List<Token> = if (range.isEmpty()) emptyList() else tokens.subList(range.first, range.last + 1)

    private fun extractLoopBodyTokens(
        tokens: List<Token>,
        bodyStart: Int,
    ): List<Token> = tokensInRange(tokens, extractLoopBodyRange(tokens, bodyStart))

    private fun containsWallClockCall(tokens: List<Token>): Boolean {
        for (i in 0 until tokens.size - 3) {
            if (
                tokens[i].kind == TokenKind.IDENT &&
                tokens[i].text == "System" &&
                tokens[i + 1].kind == TokenKind.DOT &&
                tokens[i + 2].kind == TokenKind.IDENT &&
                (tokens[i + 2].text == "currentTimeMillis" || tokens[i + 2].text == "nanoTime") &&
                tokens[i + 3].kind == TokenKind.LPAREN
            ) {
                return true
            }
        }
        return false
    }

    private fun isUnqualifiedOrKotlinxCoroutinesCall(
        tokens: List<Token>,
        index: Int,
    ): Boolean {
        if (index == 0 || tokens[index - 1].kind != TokenKind.DOT) return true
        return index >= 4 &&
            tokens[index - 4].kind == TokenKind.IDENT &&
            tokens[index - 4].text == "kotlinx" &&
            tokens[index - 3].kind == TokenKind.DOT &&
            tokens[index - 2].kind == TokenKind.IDENT &&
            tokens[index - 2].text == "coroutines" &&
            tokens[index - 1].kind == TokenKind.DOT &&
            (index == 4 || tokens[index - 5].kind != TokenKind.DOT)
    }

    private fun extractComparedCounterIdentifiers(condTokens: List<Token>): Set<String> {
        val candidates = mutableSetOf<String>()
        for (i in condTokens.indices) {
            if (!condTokens[i].isComparisonOperator()) continue
            if (i > 0 && condTokens[i - 1].kind == TokenKind.IDENT) {
                val isMemberAccess = i >= 2 && condTokens[i - 2].kind == TokenKind.DOT
                val name = condTokens[i - 1].text
                if (!isMemberAccess && name != "true" && name != "false" && name != "null") {
                    candidates += name
                }
            }
            if (i + 1 < condTokens.size && condTokens[i + 1].kind == TokenKind.IDENT) {
                val nextKind = condTokens.getOrNull(i + 2)?.kind
                val isCallOrReceiver = nextKind == TokenKind.LPAREN || nextKind == TokenKind.DOT
                val name = condTokens[i + 1].text
                if (!isCallOrReceiver && name != "true" && name != "false" && name != "null") {
                    candidates += name
                }
            }
        }
        return candidates
    }

    private fun mutatesAnyIdentifier(
        bodyTokens: List<Token>,
        candidates: Set<String>,
    ): Boolean {
        for (i in bodyTokens.indices) {
            val tok = bodyTokens[i]
            if (tok.kind != TokenKind.IDENT || tok.text !in candidates) continue
            val isMemberAccess = i > 0 && bodyTokens[i - 1].kind == TokenKind.DOT
            if (isMemberAccess) continue

            // Prefix ++ident / --ident
            if (
                i >= 2 &&
                bodyTokens[i - 2].kind == TokenKind.OTHER &&
                bodyTokens[i - 1].kind == TokenKind.OTHER &&
                (
                    (bodyTokens[i - 2].text == "+" && bodyTokens[i - 1].text == "+") ||
                        (bodyTokens[i - 2].text == "-" && bodyTokens[i - 1].text == "-")
                    ) &&
                (i + 1 >= bodyTokens.size || bodyTokens[i + 1].kind != TokenKind.DOT)
            ) {
                return true
            }

            // Postfix ident++ / ident--
            if (
                i + 2 < bodyTokens.size &&
                bodyTokens[i + 1].kind == TokenKind.OTHER &&
                bodyTokens[i + 2].kind == TokenKind.OTHER &&
                (
                    (bodyTokens[i + 1].text == "+" && bodyTokens[i + 2].text == "+") ||
                        (bodyTokens[i + 1].text == "-" && bodyTokens[i + 2].text == "-")
                    )
            ) {
                return true
            }

            // Compound assignment ident += ... / ident -= ...
            if (
                i + 2 < bodyTokens.size &&
                bodyTokens[i + 1].kind == TokenKind.OTHER &&
                (bodyTokens[i + 1].text == "+" || bodyTokens[i + 1].text == "-") &&
                bodyTokens[i + 2].kind == TokenKind.OTHER &&
                bodyTokens[i + 2].text == "="
            ) {
                return true
            }

            // Plain assignment ident = ... (excluding local val/var declarations and named call arguments)
            if (
                i + 1 < bodyTokens.size &&
                bodyTokens[i + 1].kind == TokenKind.OTHER &&
                bodyTokens[i + 1].text == "="
            ) {
                val prev = bodyTokens.getOrNull(i - 1)
                val isDeclaration = prev?.kind == TokenKind.IDENT && (prev.text == "val" || prev.text == "var")
                val isNamedArg = prev?.kind == TokenKind.LPAREN || prev?.kind == TokenKind.COMMA
                if (!isDeclaration && !isNamedArg) {
                    return true
                }
            }
        }
        return false
    }

    private fun containsSleepOrDelay(tokens: List<Token>): Boolean {
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.IDENT && tok.text == "delay" && i + 1 < tokens.size && tokens[i + 1].kind == TokenKind.LPAREN) {
                if (isUnqualifiedOrKotlinxCoroutinesCall(tokens, i)) {
                    return true
                }
            }
            if (
                i + 3 < tokens.size &&
                tok.kind == TokenKind.IDENT &&
                tok.text == "Thread" &&
                tokens[i + 1].kind == TokenKind.DOT &&
                tokens[i + 2].kind == TokenKind.IDENT &&
                tokens[i + 2].text == "sleep" &&
                tokens[i + 3].kind == TokenKind.LPAREN
            ) {
                return true
            }
            if (
                i > 0 &&
                tokens[i - 1].kind == TokenKind.DOT &&
                tok.kind == TokenKind.IDENT &&
                tok.text == "await" &&
                i + 1 < tokens.size &&
                tokens[i + 1].kind == TokenKind.LPAREN
            ) {
                val closeParen = findMatching(tokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                if (closeParen != -1) {
                    val argTokens = tokens.subList(i + 2, closeParen)
                    if (isTimedAwaitArgs(argTokens)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isTimedAwaitArgs(argTokens: List<Token>): Boolean {
        if (argTokens.isEmpty()) return false
        if (argTokens.any { it.kind == TokenKind.IDENT && it.text == "TimeUnit" }) return true
        var parenDepth = 0
        var braceDepth = 0
        for (tok in argTokens) {
            when (tok.kind) {
                TokenKind.LPAREN -> parenDepth++
                TokenKind.RPAREN -> if (parenDepth > 0) parenDepth--
                TokenKind.LBRACE -> braceDepth++
                TokenKind.RBRACE -> if (braceDepth > 0) braceDepth--
                TokenKind.COMMA -> if (parenDepth == 0 && braceDepth == 0) return true
                else -> {}
            }
        }
        return false
    }

    private fun containsRepeatEarlyExit(tokens: List<Token>): Boolean {
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.IDENT && tok.text == "break") {
                return true
            }
            if (
                i + 2 < tokens.size &&
                tok.kind == TokenKind.IDENT &&
                tok.text == "return" &&
                tokens[i + 1].kind == TokenKind.AT &&
                tokens[i + 2].kind == TokenKind.IDENT &&
                tokens[i + 2].text == "repeat"
            ) {
                return true
            }
        }
        return false
    }

    private fun containsWhileWithSleepOrDelay(tokens: List<Token>): Boolean {
        for (i in tokens.indices) {
            if (
                tokens[i].kind == TokenKind.IDENT &&
                tokens[i].text == "while" &&
                i + 1 < tokens.size &&
                tokens[i + 1].kind == TokenKind.LPAREN
            ) {
                val closeParen = findMatching(tokens, i + 1, TokenKind.LPAREN, TokenKind.RPAREN)
                if (closeParen != -1) {
                    val bodyTokens = extractLoopBodyTokens(tokens, closeParen + 1)
                    if (containsSleepOrDelay(bodyTokens)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun findMatching(
        tokens: List<Token>,
        openIndex: Int,
        openKind: TokenKind,
        closeKind: TokenKind,
    ): Int {
        var depth = 0
        for (i in openIndex until tokens.size) {
            when (tokens[i].kind) {
                openKind -> depth++

                closeKind -> {
                    depth--
                    if (depth == 0) return i
                }

                else -> Unit
            }
        }
        return -1
    }

    private fun findMatchingAngle(
        tokens: List<Token>,
        openIndex: Int,
    ): Int {
        var depth = 0
        for (i in openIndex until tokens.size) {
            when (tokens[i].kind) {
                TokenKind.LANGLE -> depth++

                TokenKind.RANGLE -> {
                    depth--
                    if (depth == 0) return i
                }

                TokenKind.LBRACE, TokenKind.RBRACE -> return -1

                else -> Unit
            }
        }
        return -1
    }

    private fun tokenize(source: String): List<Token> {
        val tokens = ArrayList<Token>(source.length / 4)
        var i = 0
        val n = source.length
        var line = 1

        fun skipStringLiteral(): Int {
            // Assumes source[i] == '"'
            i++
            while (i < n) {
                val ch = source[i]
                when {
                    ch == '\\' -> i += 2

                    ch == '"' -> {
                        i++
                        return i
                    }

                    ch == '$' && i + 1 < n && source[i + 1] == '{' -> {
                        // Skip template expression `{ ... }` with nested quotes/braces
                        i += 2
                        var braceDepth = 1
                        while (i < n && braceDepth > 0) {
                            val tc = source[i]
                            when {
                                tc == '\n' -> {
                                    line++
                                    i++
                                }

                                tc == '"' -> {
                                    val _ = skipStringLiteral()
                                }

                                tc == '{' -> {
                                    braceDepth++
                                    i++
                                }

                                tc == '}' -> {
                                    braceDepth--
                                    i++
                                }

                                else -> i++
                            }
                        }
                    }

                    ch == '\n' -> {
                        line++
                        i++
                    }

                    else -> i++
                }
            }
            return i
        }

        while (i < n) {
            val ch = source[i]
            when {
                ch == '\n' -> {
                    line++
                    i++
                }

                ch.isWhitespace() -> i++

                // Line comment //
                ch == '/' && i + 1 < n && source[i + 1] == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') i++
                }

                // Nested block comment /* ... */
                ch == '/' && i + 1 < n && source[i + 1] == '*' -> {
                    var depth = 1
                    i += 2
                    while (i < n && depth > 0) {
                        when {
                            source[i] == '\n' -> {
                                line++
                                i++
                            }

                            source[i] == '/' && i + 1 < n && source[i + 1] == '*' -> {
                                depth++
                                i += 2
                            }

                            source[i] == '*' && i + 1 < n && source[i + 1] == '/' -> {
                                depth--
                                i += 2
                            }

                            else -> i++
                        }
                    }
                }

                // Raw triple-quoted string """ ... """
                ch == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    val startLine = line
                    i += 3
                    while (i < n) {
                        if (source[i] == '\n') {
                            line++
                            i++
                        } else if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            i += 3
                            break
                        } else {
                            i++
                        }
                    }
                    tokens += Token(TokenKind.STRING, "\"\"", startLine)
                }

                // Standard string literal "..."
                ch == '"' -> {
                    val startLine = line
                    val _ = skipStringLiteral()
                    tokens += Token(TokenKind.STRING, "\"\"", startLine)
                }

                // Char literal '...'
                ch == '\'' -> {
                    val startLine = line
                    i++
                    while (i < n) {
                        if (source[i] == '\\') {
                            i += 2
                        } else if (source[i] == '\'') {
                            i++
                            break
                        } else {
                            if (source[i] == '\n') line++
                            i++
                        }
                    }
                    tokens += Token(TokenKind.CHAR, "''", startLine)
                }

                // Backtick-quoted Kotlin identifier `...`
                ch == '`' -> {
                    val startLine = line
                    val start = i
                    i++
                    while (i < n && source[i] != '`' && source[i] != '\n') i++
                    if (i < n && source[i] == '`') i++
                    tokens += Token(TokenKind.IDENT, source.substring(start, i), startLine)
                }

                ch.isLetter() || ch == '_' -> {
                    val start = i
                    i++
                    while (i < n && (source[i].isLetterOrDigit() || source[i] == '_')) i++
                    tokens += Token(TokenKind.IDENT, source.substring(start, i), line)
                }

                ch.isDigit() -> {
                    val start = i
                    i++
                    while (i < n && (source[i].isDigit() || source[i] == '_')) i++
                    if (i + 1 < n && source[i] == '.' && source[i + 1].isDigit()) {
                        i++
                        while (i < n && (source[i].isDigit() || source[i] == '_')) i++
                    }
                    if (i < n && source[i] in "LlFfDd") i++
                    tokens += Token(TokenKind.NUMBER, source.substring(start, i), line)
                }

                ch == '(' -> {
                    tokens += Token(TokenKind.LPAREN, "(", line)
                    i++
                }

                ch == ')' -> {
                    tokens += Token(TokenKind.RPAREN, ")", line)
                    i++
                }

                ch == '{' -> {
                    tokens += Token(TokenKind.LBRACE, "{", line)
                    i++
                }

                ch == '}' -> {
                    tokens += Token(TokenKind.RBRACE, "}", line)
                    i++
                }

                ch == '.' -> {
                    tokens += Token(TokenKind.DOT, ".", line)
                    i++
                }

                ch == '@' -> {
                    tokens += Token(TokenKind.AT, "@", line)
                    i++
                }

                ch == ',' -> {
                    tokens += Token(TokenKind.COMMA, ",", line)
                    i++
                }

                (ch == '<' || ch == '>' || ch == '=' || ch == '!') && i + 1 < n && source[i + 1] == '=' -> {
                    tokens += Token(TokenKind.OPERATOR, source.substring(i, i + 2), line)
                    i += 2
                }

                ch == '<' -> {
                    tokens += Token(TokenKind.LANGLE, "<", line)
                    i++
                }

                ch == '>' -> {
                    tokens += Token(TokenKind.RANGLE, ">", line)
                    i++
                }

                else -> {
                    tokens += Token(TokenKind.OTHER, ch.toString(), line)
                    i++
                }
            }
        }
        return tokens
    }
}
