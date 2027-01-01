package app.linkpoint.core

import java.io.File

/**
 * Static CI scanner preventing production UI code from painting `Modifier.frutigerAeroGloss(`
 * on a container host without pairing it with `GlossedBackdropScope(` (so child foreground and
 * accent tokens stay calibrated to WCAG 2.2 AA across all 64 canonical palettes).
 */
object AeroGlossCalibrationScanner {

    enum class ViolationKind {
        UNCALIBRATED_AERO_GLOSS,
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

    /**
     * Explicit allowlist of self-calibrating primitives, decorative-only indicators, and shell
     * chrome components whose foregrounds are calibrated directly against peak gloss rather than
     * hosting arbitrary child subtrees via [GlossedBackdropScope].
     */
    val AERO_GLOSS_ALLOWLIST: Set<String> = setOf(
        "AppearanceLivePreviewCard.kt",
        "ClassicFrutigerAeroShell.kt",
        "LoginHeaderAndBanners.kt",
        "SettingsThemeStyleCards.kt",
        "SkinCheckboxControl.kt",
        "SkinRadioControl.kt",
        "SkinSwitchControl.kt",
        "ThemedHudChip.kt",
        "ThemedSegmentedSubViewBar.kt",
    )

    private val AERO_GLOSS_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])frutigerAeroGloss\s*\(""")
    private val GLOSSED_SCOPE_REGEX = Regex("""(?<![A-Za-z0-9_])GlossedBackdropScope\s*\(""")

    fun resolveMainKotlinRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)

    fun scanUncalibratedAeroGlossDirectories(
        mainRoots: List<File> = resolveMainKotlinRoots(),
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        val seenFileNames = HashSet<String>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(mainRoots)) {
            seenFileNames += relativePath.substringAfterLast('/')
            violations += scanUncalibratedAeroGlossSource(relativePath, file.readText())
        }
        for (allowedName in AERO_GLOSS_ALLOWLIST.sorted()) {
            if (allowedName !in seenFileNames) {
                violations += Violation(
                    kind = ViolationKind.UNCALIBRATED_AERO_GLOSS,
                    filePath = allowedName,
                    lineNumber = 1,
                    line = allowedName,
                    detail = "stale AERO_GLOSS_ALLOWLIST entry (file not found in manifest src/main/kotlin roots)",
                )
            }
        }
        return violations
    }

    fun scanUncalibratedAeroGlossSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val fileName = filePath.substringAfterLast('/')
        if (fileName in AERO_GLOSS_ALLOWLIST) {
            return emptyList()
        }
        val sanitized = FrostedCalibrationScanner.maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val violations = mutableListOf<Violation>()
        val functions = FrostedCalibrationScanner.extractTopLevelFunctions(sanitized)

        for (match in AERO_GLOSS_CALL_REGEX.findAll(sanitized)) {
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
            if (!GLOSSED_SCOPE_REGEX.containsMatchIn(scopeText)) {
                val lineNumber = FrostedCalibrationScanner.countNewlinesBefore(source, offset) + 1
                violations += Violation(
                    kind = ViolationKind.UNCALIBRATED_AERO_GLOSS,
                    filePath = filePath,
                    lineNumber = lineNumber,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                    detail = "frutigerAeroGloss( called without GlossedBackdropScope",
                )
            }
        }
        return violations
    }
}
