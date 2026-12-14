package app.linkpoint.core

import java.io.File

/**
 * Static scanner preventing non-live unit tests across `:core`, `:app`, and `:mockgrid` from
 * reintroducing wall-clock polling loops or local `eventually` / `waitUntil` / `waitFor` /
 * `awaitUntil` polling helpers.
 *
 * Non-live tests must use the shared event-driven harness in [EventDrivenTestHarness.kt]
 * (`awaitState`, `awaitStateValue`, `awaitEvent`, `recordIn`, `TestSignal`, `ScriptedEventQueue`,
 * `FakeSim.awaitPacket`, `FakeSim.awaitState`, `MockGrid.awaitState`, etc.) or deterministic
 * executor barriers.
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

    private val LOCAL_HELPER_REGEX =
        Regex(
            """^\s*(?:private\s+|internal\s+|protected\s+)?(?:suspend\s+)?fun\s+(?:<[^>]+>\s+)?(eventually|eventuallySuspend|waitUntil|waitFor|awaitUntil)\s*\(""",
        )

    private val WHILE_WALL_CLOCK_REGEX =
        Regex(
            """\bwhile\s*\([^)]*(?:System\.currentTimeMillis\s*\(\)|System\.nanoTime\s*\(\))""",
        )

    private val SLEEP_OR_DELAY_REGEX =
        Regex("""\b(?:delay|Thread\.sleep)\s*\(""")

    fun resolveModuleTestRoot(moduleName: String): File {
        val candidates =
            listOf(
                File("src/test/kotlin"),
                File("$moduleName/src/test/kotlin"),
            )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate $moduleName/src/test/kotlin from ${File(".").absolutePath}")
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
                val relativePath = file.relativeTo(testRoot).path
                violations += scanSource(relativePath, file.readText())
            }
        return violations
    }

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        val lines = source.lines()

        var inBlockComment = false
        for (index in lines.indices) {
            val raw = lines[index]
            val stripped = stripComments(raw, inBlockComment)
            inBlockComment = stripped.second
            val code = stripped.first

            if (LOCAL_HELPER_REGEX.containsMatchIn(code)) {
                violations +=
                    Violation(
                        filePath = filePath,
                        lineNumber = index + 1,
                        reason = "Local polling helper definition",
                        line = raw,
                    )
            }

            if (WHILE_WALL_CLOCK_REGEX.containsMatchIn(code)) {
                val loopBlock = extractLoopBody(lines, index)
                if (SLEEP_OR_DELAY_REGEX.containsMatchIn(loopBlock)) {
                    violations +=
                        Violation(
                            filePath = filePath,
                            lineNumber = index + 1,
                            reason = "Wall-clock polling loop with delay()/Thread.sleep()",
                            line = raw,
                        )
                }
            }
        }
        return violations
    }

    private fun stripComments(
        line: String,
        initiallyInBlockComment: Boolean,
    ): Pair<String, Boolean> {
        val out = StringBuilder(line.length)
        var inBlock = initiallyInBlockComment
        var i = 0
        while (i < line.length) {
            if (inBlock) {
                if (i + 1 < line.length && line[i] == '*' && line[i + 1] == '/') {
                    inBlock = false
                    i += 2
                } else {
                    i++
                }
            } else {
                if (i + 1 < line.length && line[i] == '/' && line[i + 1] == '/') {
                    break
                } else if (i + 1 < line.length && line[i] == '/' && line[i + 1] == '*') {
                    inBlock = true
                    i += 2
                } else {
                    out.append(line[i])
                    i++
                }
            }
        }
        return out.toString() to inBlock
    }

    private fun extractLoopBody(
        lines: List<String>,
        startIndex: Int,
    ): String {
        val sb = StringBuilder()
        var depth = 0
        var sawOpenBrace = false
        for (i in startIndex until minOf(lines.size, startIndex + 40)) {
            val line = lines[i]
            sb.append(line).append('\n')
            for (ch in line) {
                if (ch == '{') {
                    depth++
                    sawOpenBrace = true
                } else if (ch == '}') {
                    depth--
                }
            }
            if (sawOpenBrace && depth <= 0) break
        }
        return sb.toString()
    }
}
