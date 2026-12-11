package app.linkpoint.viewer.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CI source-scanning guardrail enforcing Linkpoint's one-design-truth contract across
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/`:
 * - Screens must use `MaterialTheme.shapes` or `LayoutPack` shape helpers instead of
 *   unconditional `RoundedCornerShape(<literal>.dp)` literals (which break 0dp sharp
 *   layout packs such as Metro and Windows 95).
 * - UI files must use `MaterialTheme.colorScheme` and `LocalLinkpoint.current` semantic
 *   tokens (`overlayScrim`, `onOverlayScrim`, `specularHighlight`) instead of raw
 *   `Color.White` or `Color.Black` literals.
 */
class UiSemanticTokenGuardrailTest {

    private fun resolveUiDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/ui directory from ${File(".").absolutePath}")
    }

    private fun listUiKotlinFiles(uiDir: File): List<Pair<String, File>> =
        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { uiDir.toPath().relativize(it.toPath()).toString().replace('\\', '/') to it }
            .sortedBy { it.first }
            .toList()

    /**
     * Low-level procedural artwork/logo shaders and skin-primitive components that legitimately
     * define specular gradient cores or default bevel/gel parameters.
     */
    private val rawBlackWhiteExemptFiles = setOf(
        "crystal/CrystalLoader.kt",
        "crystal/LinkpointCrystal.kt",
        "crystal/TeleportCrystalHero.kt",
        "logo/LinkpointLogo.kt",
        "components/LiquidGlassShaders.kt",
        "components/SkinNativeControls.kt",
        "components/ThemedToolChrome.kt",
    )

    /**
     * Pack-branched shell and chrome files whose `RoundedCornerShape(<literal>.dp)` usages
     * live inside explicit per-`NavChrome` shell or skin definitions.
     */
    private val packBranchedShapeExemptFiles = setOf(
        "ClassicAppShells.kt",
        "DesignPackShells.kt",
        "LoginScreen.kt",
        "MoreScreens.kt",
        "Root.kt",
        "SettingsThemeStyle.kt",
        "components/SkinNativeControls.kt",
        "components/ThemedToolChrome.kt",
    )

    private val rawBlackWhiteRegex = Regex("""\bColor\.(White|Black)\b""")
    private val literalDpRegex = Regex("""\b\d+(\.\d+)?\.dp\b""")

    @Test
    fun noUiScreenIntroducesRawColorWhiteOrColorBlackLiterals() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in rawBlackWhiteExemptFiles) continue
            file.readLines().forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (rawBlackWhiteRegex.containsMatchIn(line)) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden raw Color.White / Color.Black literals under viewer/ui/ " +
                "(use MaterialTheme.colorScheme or LocalLinkpoint.current tokens instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noUiScreenIntroducesUnconditionalRoundedCornerShapeDpLiterals() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in packBranchedShapeExemptFiles) continue
            val lines = file.readLines()
            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                val startCol = line.indexOf("RoundedCornerShape(")
                if (startCol < 0) return@forEachIndexed

                // Collect the full argument list across lines up to the matching closing paren.
                val snippet = StringBuilder()
                var depth = 0
                var started = false
                var lineIdx = idx
                var col = startCol
                loop@ while (lineIdx < lines.size && lineIdx < idx + 12) {
                    val cur = lines[lineIdx]
                    while (col < cur.length) {
                        val ch = cur[col]
                        if (ch == '(') {
                            depth++
                            started = true
                        } else if (ch == ')') {
                            depth--
                            snippet.append(ch)
                            if (started && depth == 0) break@loop
                            col++
                            continue
                        }
                        if (started) snippet.append(ch)
                        col++
                    }
                    snippet.append(' ')
                    lineIdx++
                    col = 0
                }

                if (literalDpRegex.containsMatchIn(snippet)) {
                    // WorldChatBar.kt has legitimate pack-branched NavChrome geometry; allow only
                    // expressions whose opening line directly branches on NavChrome.
                    if (relPath == "WorldChatBar.kt" && trimmed.contains("NavChrome.")) {
                        return@forEachIndexed
                    }
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden unconditional RoundedCornerShape(<literal>.dp) literals under viewer/ui/ " +
                "(use MaterialTheme.shapes or LocalLinkpointLayout.current shape helpers instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }
}
