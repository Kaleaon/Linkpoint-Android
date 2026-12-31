package app.linkpoint.core

import java.io.File

/**
 * Static guardrail scanner ensuring `ThemedSurface(..., useDefaultBorder = false)` calls across
 * `viewer-ui-components/src/main/kotlin` and `app/src/main/kotlin` explicitly declare their
 * Brutalist border intent via `allowBorderlessInBrutalist = ...` or supply a non-null `border`
 * (or `borderColor`) argument.
 *
 * In Brutalist mode, `ThemedSurface` enforces a four-sided 1dp default border whenever `border`
 * is `null` and `allowBorderlessInBrutalist` is `false`, even when `useDefaultBorder = false`.
 * Shared chrome primitives that draw their own single hairline divider or remain intentionally
 * transparent when idle must pass `allowBorderlessInBrutalist` explicitly so they do not render
 * spurious box borders or double hairlines.
 */
object BrutalistBorderlessSurfaceScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: ThemedSurface(..., useDefaultBorder = false) omits " +
            "allowBorderlessInBrutalist and does not supply a non-null border -> ${line.trim()}"
    }

    /**
     * Ratcheted per-file ceiling for pre-existing `:app` surfaces (such as cards, badges, and
     * tiles) that intentionally rely on Brutalist's forced 1dp default border while remaining
     * borderless in non-Brutalist packs.
     *
     * `viewer-ui-components` has zero allowlisted files. Any new `ThemedSurface(..., useDefaultBorder = false)`
     * call in either module must pass `allowBorderlessInBrutalist` explicitly (either `true`, `false`,
     * or a boolean expression) or supply a non-null `border` / `borderColor`.
     */
    val LEGACY_APP_FORCED_BORDER_ALLOWLIST: Map<String, Int> = linkedMapOf(
        "app/linkpoint/viewer/ui/AttachmentOccupancyUi.kt" to 1,
        "app/linkpoint/viewer/ui/BomLayerCards.kt" to 1,
        "app/linkpoint/viewer/ui/ChatIntelligenceUi.kt" to 2,
        "app/linkpoint/viewer/ui/ChatLocalSection.kt" to 1,
        "app/linkpoint/viewer/ui/ChatMessagesSection.kt" to 1,
        "app/linkpoint/viewer/ui/ChatScreen.kt" to 2,
        "app/linkpoint/viewer/ui/ChatVoiceBar.kt" to 1,
        "app/linkpoint/viewer/ui/ContactSheetStudioComponents.kt" to 1,
        "app/linkpoint/viewer/ui/FavoritesBar.kt" to 1,
        "app/linkpoint/viewer/ui/GroupChatPanels.kt" to 1,
        "app/linkpoint/viewer/ui/GroupNoticeCard.kt" to 1,
        "app/linkpoint/viewer/ui/GroupRoleAndBanDialogs.kt" to 1,
        "app/linkpoint/viewer/ui/GroupsChat.kt" to 1,
        "app/linkpoint/viewer/ui/InventoryActionSheetHeaderAndClipboard.kt" to 1,
        "app/linkpoint/viewer/ui/InventoryContentListSection.kt" to 1,
        "app/linkpoint/viewer/ui/LindenSpendGuardrailUi.kt" to 4,
        "app/linkpoint/viewer/ui/LslScriptEditorToolbars.kt" to 1,
        "app/linkpoint/viewer/ui/MarketplaceListingsView.kt" to 1,
        "app/linkpoint/viewer/ui/McpControlCenterScreen.kt" to 3,
        "app/linkpoint/viewer/ui/MetroMoreTileGrid.kt" to 1,
        "app/linkpoint/viewer/ui/NotificationBellAndToastHost.kt" to 1,
        "app/linkpoint/viewer/ui/NotificationCardActionRows.kt" to 2,
        "app/linkpoint/viewer/ui/NotificationCenterUi.kt" to 1,
        "app/linkpoint/viewer/ui/ObjectBuySheet.kt" to 1,
        "app/linkpoint/viewer/ui/OutfitTagsUi.kt" to 1,
        "app/linkpoint/viewer/ui/ParcelAdminScreen.kt" to 1,
        "app/linkpoint/viewer/ui/ParcelAdminTabs.kt" to 1,
        "app/linkpoint/viewer/ui/PeopleScreens.kt" to 1,
        "app/linkpoint/viewer/ui/PocketModeCommuterDeck.kt" to 4,
        "app/linkpoint/viewer/ui/PresenceSettingsDialog.kt" to 1,
        "app/linkpoint/viewer/ui/RecentPeopleScreen.kt" to 1,
        "app/linkpoint/viewer/ui/RootModalAndOverlayHosts.kt" to 2,
        "app/linkpoint/viewer/ui/WorldHudTopOverlay.kt" to 1,
        "app/linkpoint/viewer/ui/WorldMapSimInfoCard.kt" to 1,
    )

    private val THEMED_SURFACE_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])ThemedSurface\s*\(""")
    private val FUN_DECL_PREFIX_REGEX = Regex("""\bfun\s+$""")
    private val USE_DEFAULT_BORDER_FALSE_ARG_REGEX = Regex("""^useDefaultBorder\s*=\s*false$""")
    private val ALLOW_BORDERLESS_ARG_REGEX = Regex("""^allowBorderlessInBrutalist\s*=""")
    private val BORDER_ARG_REGEX = Regex("""^border\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val BORDER_COLOR_ARG_REGEX = Regex("""^borderColor\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)

    fun resolveViewerUiComponentsMainRoot(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): File = File(repoRoot, "viewer-ui-components/src/main/kotlin")

    fun resolveAppMainRoot(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): File = File(repoRoot, "app/src/main/kotlin")

    fun scanViewerUiComponents(
        mainRoot: File = resolveViewerUiComponentsMainRoot(),
    ): List<Violation> {
        check(mainRoot.isDirectory) {
            "Expected viewer-ui-components main root at ${mainRoot.absolutePath}"
        }
        val violations = mutableListOf<Violation>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(listOf(mainRoot))) {
            violations += scanSource("viewer-ui-components/src/main/kotlin/$relativePath", file.readText())
        }
        return violations
    }

    fun scanAppMain(
        mainRoot: File = resolveAppMainRoot(),
        allowlist: Map<String, Int> = LEGACY_APP_FORCED_BORDER_ALLOWLIST,
    ): List<Violation> {
        check(mainRoot.isDirectory) {
            "Expected app main root at ${mainRoot.absolutePath}"
        }
        val violations = mutableListOf<Violation>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(listOf(mainRoot))) {
            val fileViolations = scanSource("app/src/main/kotlin/$relativePath", file.readText())
            val maxAllowed = allowlist[relativePath] ?: 0
            if (fileViolations.size > maxAllowed) {
                violations += fileViolations
            }
        }
        return violations
    }

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val masked = KotlinSourceMasking.maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val lineStarts = computeLineStartOffsets(source)
        val violations = mutableListOf<Violation>()

        for (match in THEMED_SURFACE_CALL_REGEX.findAll(masked)) {
            val callStart = match.range.first
            val prefixStart = (callStart - 16).coerceAtLeast(0)
            val prefix = masked.substring(prefixStart, callStart)
            if (FUN_DECL_PREFIX_REGEX.containsMatchIn(prefix)) {
                continue
            }
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingCloseParen(masked, openParenIdx) ?: continue
            val argsMasked = masked.substring(openParenIdx + 1, closeParenIdx)
            val topLevelArgs = splitTopLevelArgs(argsMasked)

            val disablesDefaultBorder = topLevelArgs.any { USE_DEFAULT_BORDER_FALSE_ARG_REGEX.matches(it) }
            if (!disablesDefaultBorder) {
                continue
            }

            val hasExplicitBrutalistOpt = topLevelArgs.any { ALLOW_BORDERLESS_ARG_REGEX.containsMatchIn(it) }
            if (hasExplicitBrutalistOpt) {
                continue
            }

            val hasVerifiedNonNullBorder = topLevelArgs.any { arg ->
                val borderMatch = BORDER_ARG_REGEX.matchEntire(arg)
                val borderColorMatch = BORDER_COLOR_ARG_REGEX.matchEntire(arg)
                when {
                    borderMatch != null -> borderMatch.groupValues[1].trim() != "null"
                    borderColorMatch != null -> borderColorMatch.groupValues[1].trim() != "null"
                    else -> false
                }
            }
            if (hasVerifiedNonNullBorder) {
                continue
            }

            val lineNumber = lineNumberForOffset(lineStarts, callStart)
            val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
            violations += Violation(
                filePath = filePath,
                lineNumber = lineNumber,
                line = rawLine,
            )
        }
        return violations
    }

    private fun splitTopLevelArgs(argsText: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        for (ch in argsText) {
            when (ch) {
                '(' -> parenDepth++

                ')' -> parenDepth--

                '{' -> braceDepth++

                '}' -> braceDepth--

                '[' -> bracketDepth++

                ']' -> bracketDepth--

                ',' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    val trimmed = current.toString().trim()
                    if (trimmed.isNotEmpty()) {
                        result += trimmed
                    }
                    current.setLength(0)
                    continue
                }
            }
            current.append(ch)
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) {
            result += tail
        }
        return result
    }

    private fun findMatchingCloseParen(text: String, openParenIdx: Int): Int? {
        var depth = 0
        for (i in openParenIdx until text.length) {
            when (text[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun computeLineStartOffsets(source: String): IntArray {
        val starts = ArrayList<Int>(256)
        starts.add(0)
        for (i in source.indices) {
            if (source[i] == '\n') {
                starts.add(i + 1)
            }
        }
        return starts.toIntArray()
    }

    private fun lineNumberForOffset(lineStarts: IntArray, offset: Int): Int {
        var low = 0
        var high = lineStarts.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lineStarts[mid] <= offset) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return high + 1
    }
}
