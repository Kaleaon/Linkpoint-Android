package app.linkpoint.core

import java.io.File

/**
 * Static scanner preventing `:app` Compose UI screens from introducing unallowlisted
 * `.copy(alpha = ...)` attenuation on semantic text or icon foreground tokens, including
 * disabled states.
 *
 * Alpha-blended foregrounds undermine the opaque contrast clamping enforced by
 * `buildLinkpointColorScheme` and `ThemedControlStateTokens`, dropping below WCAG AA
 * (4.5:1 text / 3.0:1 non-text icons and disabled controls) across Linkpoint's 128 palette
 * modes (64 canonical palettes × standard & OLED void).
 *
 * Borders, dividers, surface tints, and canvas overlays are permitted.
 */
object ActiveForegroundAlphaScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: unallowlisted alpha attenuation on foreground token. " +
            "Use an opaque contrast-clamped MaterialTheme.colorScheme role or ThemedControlStateTokens instead -> ${line.trim()}"
    }

    /**
     * Ratcheted legacy allowlist for unrelated out-of-scope UI files that still have
     * pre-existing foreground alpha usages. Capped at exact current counts so no new
     * active foreground alpha can be introduced anywhere; zero allowance for any of the
     * audited contrast-fix files (except ChatScreen's unrelated historical body text).
     */
    val LEGACY_ALLOWLIST: Map<String, Int> = emptyMap()

    private const val SEMANTIC_FOREGROUND_TOKENS =
        "onPrimary|onPrimaryContainer|onSecondary|onSecondaryContainer|onTertiary|onTertiaryContainer|" +
            "onSurface|onSurfaceVariant|onBackground|onError|onErrorContainer|inverseOnSurface|" +
            "primary|secondary|tertiary|error"

    private const val FOREGROUND_VAR_NAMES =
        "senderColor|bodyColor|textColor|labelColor|titleColor|subtitleColor|secondaryColor|" +
            "subColor|iconTint|iconColor|contentColor|foregroundColor"

    private val INLINE_EXEMPTION_REGEX = Regex("""//\s*guardrail-allow-foreground-alpha:\s*\S+""")

    private val FOREGROUND_TOKEN_ALPHA_PREFIX_REGEX = Regex(
        """\b(?:$SEMANTIC_FOREGROUND_TOKENS)\.copy\s*\(\s*alpha\s*=\s*""",
    )

    private val PROPERTY_FOREGROUND_ALPHA_PREFIX_REGEX = Regex(
        """\.(?:$FOREGROUND_VAR_NAMES)\.copy\s*\(\s*alpha\s*=\s*""",
    )

    private val IDENTIFIER_ALPHA_PREFIX_REGEX = Regex(
        """\b([A-Za-z_][A-Za-z0-9_]*)\.copy\s*\(\s*alpha\s*=\s*""",
    )

    private val FLOAT_LITERAL_REGEX = Regex("""\b([0-9]+(?:\.[0-9]+)?)f?\b""")

    private val SEMANTIC_FOREGROUND_REF_REGEX = Regex(
        """\.(?:$SEMANTIC_FOREGROUND_TOKENS|$FOREGROUND_VAR_NAMES)\b""",
    )

    private val LOCAL_VAL_DECL_REGEX = Regex(
        """\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=]+)?=\s*(.*)$""",
    )

    private val MULTILINE_BRANCH_RHS_REGEX = Regex("""\b(?:when|if)\b""")

    private val FUNCTION_DECL_REGEX = Regex(
        """^\s*(?:(?:private|internal|public|protected|inline|override|suspend)\s+)*fun\b""",
    )

    private val DIRECT_FOREGROUND_PARAM_REGEX = Regex(
        """\b(?:color|tint|contentColor)\s*=""",
    )

    private val DIRECT_FOREGROUND_PARAM_IF_REGEX = Regex(
        """\b(?:color|tint|contentColor)\s*=\s*if\b""",
    )

    private val DIRECT_FOREGROUND_PARAM_WHEN_REGEX = Regex(
        """\b(?:color|tint|contentColor)\s*=\s*when\b""",
    )

    private val NAMED_PARAM_IF_REGEX = Regex(
        """\b[A-Za-z_][A-Za-z0-9_]*\s*=\s*if\b""",
    )

    private val NAMED_PARAM_WHEN_REGEX = Regex(
        """\b[A-Za-z_][A-Za-z0-9_]*\s*=\s*when\b""",
    )

    private val WHEN_BRANCH_REGEX = Regex("""->""")

    private val FOREGROUND_VAR_WHEN_REGEX = Regex(
        """\bval\s+(?:$FOREGROUND_VAR_NAMES)\s*=\s*when\b""",
    )

    private val FOREGROUND_VAR_IF_REGEX = Regex(
        """\bval\s+(?:$FOREGROUND_VAR_NAMES)\s*=\s*if\b""",
    )

    private val NON_FOREGROUND_LINE_REGEX = Regex(
        """\b(?:HorizontalDivider|VerticalDivider|BorderStroke|drawRect|drawPath|drawCircle|drawLine|drawArc|drawRoundRect|containerColor|trackColor|indicatorColor|cursorColor|borderColor|glowColor|guideColor|cornerColor|chatRingColor|shoutRingColor|propertyLineColor|auctionFillColor|objectDotColor|selfColor|groupColor|otherColor)\b|\.(?:border|background)\s*\(""",
    )

    private val FOREGROUND_ENCLOSING_CALL_NAMES = setOf(
        "Text",
        "Icon",
        "BasicText",
        "ShellTitleHeading",
        "ThemedSectionTitle",
    )

    private val PASCAL_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])([A-Z][A-Za-z0-9_]*)\s*\(""")

    fun resolveUiRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveUiDirs(repoRoot)

    fun resolveAppUiRoot(): File = resolveUiRoots().first()

    fun scanDirectories(
        uiRoots: List<File> = resolveUiRoots(),
        allowlist: Map<String, Int> = LEGACY_ALLOWLIST,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        val observedCounts = linkedMapOf<String, Int>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(uiRoots)) {
            val found = scanSource(relativePath, file.readText())
            observedCounts[relativePath] = (observedCounts[relativePath] ?: 0) + found.size
            val allowedCount = allowlist[relativePath] ?: 0
            if (found.size > allowedCount) {
                violations += found
            }
        }
        for ((relativePath, allowedCount) in allowlist) {
            val observed = observedCounts[relativePath] ?: 0
            if (observed < allowedCount) {
                violations += Violation(
                    filePath = relativePath,
                    lineNumber = 1,
                    line = "stale allowlist entry (observed=$observed, allowed=$allowedCount; tighten or remove from LEGACY_ALLOWLIST)",
                )
            }
        }
        return violations
    }

    fun scanDirectory(
        uiRoot: File,
        allowlist: Map<String, Int> = LEGACY_ALLOWLIST,
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { file ->
                val relativePath = file.relativeTo(uiRoot).path.replace('\\', '/')
                val found = scanSource(relativePath, file.readText())
                val allowedCount = allowlist[relativePath] ?: 0
                if (found.size > allowedCount) {
                    violations += found
                }
            }
        return violations
    }

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val rawLines = source.lines()
        val violations = mutableListOf<Violation>()
        var inBlockComment = false
        val foregroundAliases = mutableSetOf<String>()
        var pendingAlias: String? = null
        var pendingBraceDepth = 0
        var pendingSeenBrace = false

        rawLines.forEachIndexed { idx, rawLine ->
            val trimmed = rawLine.trim()
            if (inBlockComment) {
                if (trimmed.contains("*/")) {
                    inBlockComment = false
                }
                return@forEachIndexed
            }
            if (trimmed.startsWith("/*")) {
                if (!trimmed.contains("*/")) {
                    inBlockComment = true
                }
                return@forEachIndexed
            }
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                return@forEachIndexed
            }

            val codeLine = rawLine.substringBefore("//")
            if (FUNCTION_DECL_REGEX.containsMatchIn(codeLine)) {
                foregroundAliases.clear()
                pendingAlias = null
                pendingBraceDepth = 0
                pendingSeenBrace = false
            }

            if (pendingAlias != null) {
                if (SEMANTIC_FOREGROUND_REF_REGEX.containsMatchIn(codeLine)) {
                    foregroundAliases += pendingAlias
                }
                val opens = codeLine.count { it == '{' }
                val closes = codeLine.count { it == '}' }
                if (opens > 0) {
                    pendingSeenBrace = true
                }
                pendingBraceDepth += opens - closes
                if (pendingSeenBrace && pendingBraceDepth <= 0) {
                    pendingAlias = null
                    pendingBraceDepth = 0
                    pendingSeenBrace = false
                }
            }

            val valMatch = LOCAL_VAL_DECL_REGEX.find(codeLine)
            if (valMatch != null) {
                val varName = valMatch.groupValues[1]
                val rhs = valMatch.groupValues[2]
                if (SEMANTIC_FOREGROUND_REF_REGEX.containsMatchIn(rhs)) {
                    foregroundAliases += varName
                } else if (MULTILINE_BRANCH_RHS_REGEX.containsMatchIn(rhs) || rhs.isBlank()) {
                    pendingAlias = varName
                    val opens = rhs.count { it == '{' }
                    val closes = rhs.count { it == '}' }
                    pendingSeenBrace = opens > 0
                    pendingBraceDepth = opens - closes
                    if (pendingSeenBrace && pendingBraceDepth <= 0) {
                        pendingAlias = null
                    }
                }
            }

            if (INLINE_EXEMPTION_REGEX.containsMatchIn(rawLine)) {
                return@forEachIndexed
            }

            if (NON_FOREGROUND_LINE_REGEX.containsMatchIn(codeLine)) {
                return@forEachIndexed
            }

            val isActiveForeground = when {
                DIRECT_FOREGROUND_PARAM_REGEX.containsMatchIn(codeLine) -> isInsideForegroundComposableCall(rawLines, idx)
                WHEN_BRANCH_REGEX.containsMatchIn(codeLine) -> isInsideForegroundWhenBlock(rawLines, idx)
                FOREGROUND_VAR_IF_REGEX.containsMatchIn(codeLine) -> true
                else -> isInsideForegroundIfBlock(rawLines, idx)
            }
            if (!isActiveForeground) {
                return@forEachIndexed
            }

            val alphaValue = findForegroundAlphaValue(
                codeLine = codeLine,
                foregroundAliases = foregroundAliases,
                allowUnresolvedAlias = true,
            ) ?: return@forEachIndexed
            if (alphaValue >= 1.0f) {
                return@forEachIndexed
            }

            violations += Violation(
                filePath = filePath,
                lineNumber = idx + 1,
                line = rawLine,
            )
        }
        return violations
    }

    private fun findForegroundAlphaValue(
        codeLine: String,
        foregroundAliases: Set<String>,
        allowUnresolvedAlias: Boolean,
    ): Float? {
        for (match in FOREGROUND_TOKEN_ALPHA_PREFIX_REGEX.findAll(codeLine)) {
            extractMinAlphaFromCall(codeLine, match.range.last + 1)?.let { return it }
        }
        for (match in PROPERTY_FOREGROUND_ALPHA_PREFIX_REGEX.findAll(codeLine)) {
            extractMinAlphaFromCall(codeLine, match.range.last + 1)?.let { return it }
        }
        for (match in IDENTIFIER_ALPHA_PREFIX_REGEX.findAll(codeLine)) {
            val identifier = match.groupValues[1]
            if (allowUnresolvedAlias || identifier in foregroundAliases) {
                extractMinAlphaFromCall(codeLine, match.range.last + 1)?.let { return it }
            }
        }
        return null
    }

    private fun extractMinAlphaFromCall(codeLine: String, startIndex: Int): Float? {
        var depth = 1
        var i = startIndex
        while (i < codeLine.length && depth > 0) {
            when (codeLine[i]) {
                '(' -> depth++
                ')' -> depth--
                ',' -> if (depth == 1) break
            }
            if (depth > 0) i++
        }
        val alphaExpr = codeLine.substring(startIndex, i)
        return FLOAT_LITERAL_REGEX.findAll(alphaExpr)
            .mapNotNull { it.groupValues[1].toFloatOrNull() }
            .minOrNull()
    }

    private fun isInsideForegroundComposableCall(lines: List<String>, lineIdx: Int): Boolean {
        val start = (lineIdx - 16).coerceAtLeast(0)
        for (i in lineIdx downTo start) {
            val code = lines[i].substringBefore("//")
            val calls = PASCAL_CALL_REGEX.findAll(code).toList()
            if (calls.isNotEmpty()) {
                val callName = calls.first().groupValues[1]
                return callName in FOREGROUND_ENCLOSING_CALL_NAMES
            }
        }
        return false
    }

    private fun isInsideForegroundWhenBlock(lines: List<String>, lineIdx: Int): Boolean {
        val start = (lineIdx - 20).coerceAtLeast(0)
        for (i in lineIdx downTo start) {
            val code = lines[i].substringBefore("//")
            if (FOREGROUND_VAR_WHEN_REGEX.containsMatchIn(code)) {
                return true
            }
            if (DIRECT_FOREGROUND_PARAM_WHEN_REGEX.containsMatchIn(code)) {
                return isInsideForegroundComposableCall(lines, i)
            }
            if (code.trimStart().startsWith("val ") && code.contains("= when")) {
                return false
            }
            if (NAMED_PARAM_WHEN_REGEX.containsMatchIn(code)) {
                return false
            }
        }
        return false
    }

    private fun isInsideForegroundIfBlock(lines: List<String>, lineIdx: Int): Boolean {
        val start = (lineIdx - 12).coerceAtLeast(0)
        for (i in lineIdx downTo start) {
            val code = lines[i].substringBefore("//")
            if (FOREGROUND_VAR_IF_REGEX.containsMatchIn(code)) {
                return true
            }
            if (DIRECT_FOREGROUND_PARAM_IF_REGEX.containsMatchIn(code)) {
                return isInsideForegroundComposableCall(lines, i)
            }
            val trimmed = code.trim()
            if (DIRECT_FOREGROUND_PARAM_REGEX.containsMatchIn(code) && trimmed.endsWith("=")) {
                val nextNonBlank = ((i + 1)..lineIdx).firstOrNull { lines[it].substringBefore("//").isNotBlank() }
                if (nextNonBlank != null && lines[nextNonBlank].substringBefore("//").trimStart().startsWith("if")) {
                    return isInsideForegroundComposableCall(lines, i)
                }
            }
            if (code.trimStart().startsWith("val ") && code.contains("= if")) {
                return false
            }
            if (NAMED_PARAM_IF_REGEX.containsMatchIn(code)) {
                return false
            }
        }
        return false
    }
}
