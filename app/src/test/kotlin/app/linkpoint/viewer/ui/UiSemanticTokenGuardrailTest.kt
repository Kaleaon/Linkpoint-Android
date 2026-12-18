package app.linkpoint.viewer.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    private fun resolveWidgetsDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/widgets"),
            File("app/src/main/kotlin/app/linkpoint/viewer/widgets"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/widgets directory from ${File(".").absolutePath}")
    }

    private fun listUiKotlinFiles(uiDir: File): List<Pair<String, File>> = uiDir.walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .map { uiDir.toPath().relativize(it.toPath()).toString().replace('\\', '/') to it }
        .sortedBy { it.first }
        .toList()

    /**
     * Low-level procedural artwork/logo shaders that legitimately define specular gradient cores.
     */
    private val rawBlackWhiteExemptFiles = setOf(
        "crystal/CrystalLoader.kt",
        "crystal/LinkpointCrystal.kt",
        "crystal/TeleportCrystalHero.kt",
        "logo/LinkpointLogo.kt",
    )

    /**
     * Pack-branched shell and chrome files whose `RoundedCornerShape(<literal>.dp)` usages
     * live inside explicit per-`NavChrome` shell or skin definitions.
     */
    private val packBranchedShapeExemptFiles = setOf(
        "SettingsThemeStyle.kt",
        "components/SkinNativeControls.kt",
        "components/ThemedBottomSheet.kt",
        "components/ThemedToolChrome.kt",
    )

    /**
     * All UI files have been migrated to [ThemedDialog] and [ThemedBottomSheet]; no legacy
     * unshaped raw modal exemptions remain.
     */
    private val legacyUnshapedModalExemptFiles = emptySet<String>()

    private val rawBlackWhiteRegex = Regex("""\bColor\.(White|Black)\b""")
    private val rawHexColorRegex = Regex("""\bColor\s*\(\s*0[xX][0-9A-Fa-f_]+[lL]?\s*\)""")
    private val inlineColorExemptionRegex = Regex("""//\s*guardrail-allow-hardcoded-color:\s*\S+""")
    private val literalDpRegex = Regex("""\b\d+(\.\d+)?\.dp\b""")
    private val themedButtonCallRegex = Regex("""\bThemedButton\s*\(""")
    private val cornerLargeClampRegex = Regex("""\bcornerLarge\.coerceAtLeast\b""")
    private val integerLiteralArgRegex = Regex("""^\d+$""")
    private val namedPercentArgRegex = Regex(
        """^(?:percent|topStartPercent|topEndPercent|bottomStartPercent|bottomEndPercent)\s*=""",
    )
    private val modalCallRegex = Regex("""\b(ModalBottomSheet|AlertDialog)\s*\(""")
    private val topLevelShapeArgRegex = Regex("""\bshape\s*=""")
    private val rawDialogCallRegex = Regex("""(?<![A-Za-z0-9_])Dialog\s*\(""")
    private val rawDropdownMenuCallRegex = Regex("""(?<![A-Za-z0-9_])(?:Exposed)?DropdownMenu\s*\(""")
    private val circleShapeRegex = Regex("""\bCircleShape\b""")
    private val circleShapeGuardedControlRegex = Regex(
        """(?<![A-Za-z0-9_])(ThemedButton|ThemedClickableSurface|ThemedEntityIconButton|Surface|Box)\s*\(""",
    )
    private val roundedCornerShapeCallRegex = Regex("""\bRoundedCornerShape\s*\(""")
    private val smallShapeOverrideRegex = Regex("""\bshape\s*=\s*MaterialTheme\.shapes\.small\b""")
    private val rawNavigationBarsPaddingRegex = Regex("""\.navigationBarsPadding\s*\(""")
    private val redundantSheetInsetRegex = Regex("""\.(navigationBarsPadding|imePadding)\s*\(""")
    private val themedBottomSheetCallRegex = Regex("""\bThemedBottomSheet\s*\(""")
    private val rawSnackbarHostCallRegex = Regex("""(?<![A-Za-z0-9_])SnackbarHost\s*\(""")
    private val rawSurfaceCallRegex = Regex("""(?<![A-Za-z0-9_])Surface\s*\(""")
    private val materialThemeShapeArgRegex = Regex("""\bshape\s*=\s*MaterialTheme\.shapes\b""")
    private val declarationLineRegex = Regex(
        """^(?:(?:private|internal|public|protected|override|inline|data|sealed|abstract|open)\s+)*(?:fun|class)\b""",
    )
    private val rawMaterial3ControlCallRegex = Regex(
        """(?<![A-Za-z0-9_.])(""" +
            listOf(
                "AlertDialog",
                "AssistChip",
                "Button",
                "Card",
                "Checkbox",
                "CircularProgressIndicator",
                "DropdownMenu",
                "DropdownMenuItem",
                "ElevatedButton",
                "ElevatedCard",
                "ExposedDropdownMenu",
                "ExtendedFloatingActionButton",
                "FilledTonalButton",
                "FilledTonalIconButton",
                "FilterChip",
                "FloatingActionButton",
                "IconButton",
                "IconToggleButton",
                "InputChip",
                "LinearProgressIndicator",
                "ListItem",
                "ModalBottomSheet",
                "OutlinedButton",
                "OutlinedCard",
                "OutlinedTextField",
                "PrimaryTabRow",
                "RadioButton",
                "ScrollableTabRow",
                "SecondaryTabRow",
                "Slider",
                "SmallFloatingActionButton",
                "SnackbarHost",
                "SuggestionChip",
                "Switch",
                "Tab",
                "TabRow",
                "TextButton",
                "TextField",
            ).joinToString("|") +
            """)\s*[({]""",
    )

    private val rawMaterial3ControlExemptFiles = setOf(
        "components/ThemedControls.kt",
        "components/SkinNativeControls.kt",
        "components/ThemedBottomSheet.kt",
        "components/UndoSnackbar.kt",
    )

    private val rawSnackbarHostExemptFiles = setOf(
        "components/UndoSnackbar.kt",
    )

    /**
     * Ratcheted legacy allowlist of UI files that still call raw `Surface(shape = MaterialTheme.shapes.*)`
     * mapped to their maximum allowed occurrence count. Migrate these incrementally to `ThemedSurface`,
     * `ThemedCard`, or `ThemedInlineStatusBanner` and lower/remove entries as files are migrated.
     */
    private val legacyRawSurfaceMaterialShapesAllowlist = mapOf(
        "AreaSearchPanel.kt" to 3,
        "AssetUploadPreviewCards.kt" to 12,
        "AutoReplaceSettingsScreen.kt" to 2,
        "AvatarHealthSheet.kt" to 2,
        "BlockedListScreen.kt" to 2,
        "BodyShapeStudio.kt" to 4,
        "BomLayerCards.kt" to 6,
        "BomLayerManagerTab.kt" to 1,
        "BugReportUi.kt" to 8,
        "BuildStudioAlignTab.kt" to 4,
        "BuildStudioSheet.kt" to 18,
        "BuyLandModal.kt" to 3,
        "CacheSettingsSection.kt" to 4,
        "ChangeThumbnailSheet.kt" to 1,
        "ChatAutoReplaceUi.kt" to 1,
        "ChatRichContent.kt" to 1,
        "ConnectedSessionActions.kt" to 1,
        "ControllerMappingDiagram.kt" to 4,
        "ControlsSettingsScreen.kt" to 1,
        "DeveloperSettingsScreen.kt" to 3,
        "EstateAdminTabs.kt" to 6,
        "EstateTopObjectsSheet.kt" to 1,
        "GestureEditorDialog.kt" to 3,
        "GesturesScreen.kt" to 2,
        "GraphicsSettingsSection.kt" to 4,
        "GridSearchScreen.kt" to 2,
        "GridSplashPanel.kt" to 8,
        "GroupAdminPanels.kt" to 3,
        "GroupLandAndMoneyTab.kt" to 2,
        "HelpAndGridStatusScreen.kt" to 2,
        "InfoScreens.kt" to 7,
        "InventoryAssetPickerSheet.kt" to 3,
        "InventoryDialogs.kt" to 1,
        "InventoryLinkManagerSheet.kt" to 9,
        "InventoryMediaPreviewSheet.kt" to 4,
        "InventorySharePickerSheet.kt" to 3,
        "InventoryShoppingToolsUi.kt" to 2,
        "LindenPaymentModal.kt" to 4,
        "LindenSpendGuardrailUi.kt" to 1,
        "LslScriptEditorDialog.kt" to 1,
        "MapScreen.kt" to 10,
        "McpHudOverlays.kt" to 1,
        "MeshUploadDialog.kt" to 3,
        "MyEnvironmentsPickerSheet.kt" to 1,
        "NotificationCenterUi.kt" to 8,
        "NotificationsAndConnectionSettingsSection.kt" to 4,
        "ObjectBuySheet.kt" to 4,
        "OutfitBomDialogs.kt" to 3,
        "OutfitsAppearanceScreen.kt" to 12,
        "ParcelAdminScreen.kt" to 10,
        "PeopleScreens.kt" to 7,
        "PhototoolsDrawer.kt" to 2,
        "PostDisconnectChatSheet.kt" to 3,
        "PresenceAndLogsUi.kt" to 2,
        "PrivacyShieldBanner.kt" to 1,
        "ProfileExtrasDialog.kt" to 5,
        "ProfileExtrasSupport.kt" to 1,
        "ProfileInventoryTexturePicker.kt" to 1,
        "ProfileScreen.kt" to 1,
        "ProfileSocialSheets.kt" to 1,
        "QuickRoutinesSection.kt" to 5,
        "RegionRestartEvacuationUi.kt" to 2,
        "ReportAbuseDialog.kt" to 3,
        "ResourceInfoComponents.kt" to 2,
        "Root.kt" to 3,
        "RoutinesAndRulesScreen.kt" to 3,
        "SellLandModal.kt" to 2,
        "SharedMediaSheet.kt" to 2,
        "SnapshotPreviewSheet.kt" to 1,
        "SoundScreen.kt" to 1,
        "SystemDialogSheetHost.kt" to 2,
        "VoiceUi.kt" to 4,
        "WardrobeLayerPickerSheet.kt" to 4,
        "WorldActionSheet.kt" to 2,
        "WorldAoDrawer.kt" to 2,
        "WorldChatBar.kt" to 5,
        "WorldMapLandmarksPanel.kt" to 1,
        "WorldMapSimInfoCard.kt" to 2,
        "WorldScreen.kt" to 5,
        "components/AccessibleControls.kt" to 5,
        "components/KeywordAlertBadge.kt" to 1,
        "crystal/TeleportModalSheet.kt" to 2,
    )

    private val shellAndSheetSafeBottomBarFiles = listOf(
        "CanonicalPackShells.kt",
        "ClassicAppShells.kt",
        "DesignPackShells.kt",
        "Root.kt",
        "components/ThemedBottomSheet.kt",
    )

    private val rawDialogExemptFiles = setOf(
        "components/ThemedDialog.kt",
        "components/AccessibleControls.kt",
    )

    private val rawDropdownMenuExemptFiles = setOf(
        "components/ThemedControls.kt",
    )

    private val dockedSheetAndCanonicalShellFiles = listOf(
        "SystemDialogSheetHost.kt",
        "WorldScreen.kt",
        "CanonicalPackShells.kt",
    )

    private fun readSourceLines(file: File): List<String> = file.readLines()

    private fun extractFunctionLines(lines: List<String>, signaturePrefix: String): List<Pair<Int, String>> {
        val startIdx = lines.indexOfFirst { it.trimStart().startsWith(signaturePrefix) }
        if (startIdx < 0) return emptyList()
        val result = mutableListOf<Pair<Int, String>>()
        var braceDepth = 0
        var sawBodyStart = false
        for (i in startIdx until lines.size) {
            val line = lines[i]
            result += (i + 1) to line
            for (ch in line) {
                if (ch == '{') {
                    braceDepth++
                    sawBodyStart = true
                } else if (ch == '}') {
                    braceDepth--
                }
            }
            if (sawBodyStart && braceDepth == 0) break
        }
        return result
    }

    private fun extractTopLevelCallArgs(
        lines: List<String>,
        startLine: Int,
        startCol: Int,
        maxLines: Int = 60,
    ): String {
        val topLevel = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var started = false
        var lineIdx = startLine
        var col = startCol
        loop@ while (lineIdx < lines.size && lineIdx < startLine + maxLines) {
            val cur = lines[lineIdx]
            while (col < cur.length) {
                val ch = cur[col]
                when (ch) {
                    '(' -> {
                        parenDepth++
                        started = true
                    }

                    ')' -> {
                        parenDepth--
                        if (started && parenDepth == 0) break@loop
                    }

                    '{' -> braceDepth++

                    '}' -> if (braceDepth > 0) braceDepth--

                    else -> {
                        if (started && parenDepth == 1 && braceDepth == 0) {
                            topLevel.append(ch)
                        }
                    }
                }
                col++
            }
            if (started && parenDepth == 1 && braceDepth == 0) {
                topLevel.append(' ')
            }
            lineIdx++
            col = 0
        }
        return topLevel.toString()
    }

    private fun extractCallArgs(
        lines: List<String>,
        startLine: Int,
        startCol: Int,
        maxLines: Int = 60,
    ): String {
        val args = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var started = false
        var lineIdx = startLine
        var col = startCol
        loop@ while (lineIdx < lines.size && lineIdx < startLine + maxLines) {
            val cur = lines[lineIdx]
            while (col < cur.length) {
                val ch = cur[col]
                when (ch) {
                    '(' -> {
                        parenDepth++
                        started = true
                        if (parenDepth > 1 && braceDepth == 0) args.append(ch)
                    }

                    ')' -> {
                        parenDepth--
                        if (started && parenDepth == 0) break@loop
                        if (started && braceDepth == 0) args.append(ch)
                    }

                    '{' -> braceDepth++

                    '}' -> if (braceDepth > 0) braceDepth--

                    else -> {
                        if (started && parenDepth >= 1 && braceDepth == 0) {
                            args.append(ch)
                        }
                    }
                }
                col++
            }
            if (started && parenDepth >= 1 && braceDepth == 0) {
                args.append(' ')
            }
            lineIdx++
            col = 0
        }
        return args.toString()
    }

    private fun findHardcodedColorViolations(
        relPath: String,
        lines: List<String>,
        allowFileExemption: Boolean = true,
    ): List<String> {
        if (allowFileExemption && relPath in rawBlackWhiteExemptFiles) return emptyList()
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (inlineColorExemptionRegex.find(line) != null) return@forEachIndexed
            if (rawBlackWhiteRegex.find(line) != null || rawHexColorRegex.find(line) != null) {
                violations += "$relPath:${idx + 1}: $trimmed"
            }
        }
        return violations
    }

    @Test
    fun noUiScreenIntroducesRawColorWhiteOrColorBlackLiterals() {
        val uiDir = resolveUiDir()
        val widgetsDir = resolveWidgetsDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            violations += findHardcodedColorViolations(relPath, readSourceLines(file), allowFileExemption = true)
        }
        for ((relPath, file) in listUiKotlinFiles(widgetsDir)) {
            violations += findHardcodedColorViolations(
                relPath = "widgets/$relPath",
                lines = readSourceLines(file),
                allowFileExemption = false,
            )
        }

        assertTrue(
            "Found forbidden raw Color.White / Color.Black / Color(0x...) literals under viewer/ui/ or viewer/widgets/ " +
                "(use MaterialTheme.colorScheme, LocalLinkpoint.current, or day/night ColorProvider tokens instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun hardcodedColorGuardrailRejectsUnexemptedLiteralsAndAllowsDocumentedLineExemption() {
        val sampleLines = listOf(
            "val a = Color.White",
            "val b = Color.Black.copy(alpha = 0.5f)",
            "val c = Color(0xFF123456)",
            "val d = Color(0xFFFFFFFF) // guardrail-allow-hardcoded-color:",
            "val e = Color(0xFFFFFFFF) // guardrail-allow-hardcoded-color: ISO/IEC 18004 QR quiet zone",
            "// Color(0xFF000000) in comment",
        )
        val violations = findHardcodedColorViolations("SampleScreen.kt", sampleLines, allowFileExemption = false)
        assertTrue(
            "Expected exactly 4 unexempted violations (lines 1-4), got: $violations",
            violations.size == 4,
        )
    }

    @Test
    fun noUiScreenIntroducesUnconditionalRoundedCornerShapeDpLiterals() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in packBranchedShapeExemptFiles) continue
            val lines = readSourceLines(file)
            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                val startCol = roundedCornerShapeCallRegex.find(line)?.range?.first ?: return@forEachIndexed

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

                if (literalDpRegex.find(snippet) != null) {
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

    @Test
    fun noThemedButtonOverridesLookButtonShapeWithMaterialSmall() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val lines = readSourceLines(file)
            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                val match = themedButtonCallRegex.find(line) ?: return@forEachIndexed
                val topLevelArgs = extractTopLevelCallArgs(lines, idx, match.range.first)
                if (smallShapeOverrideRegex.find(topLevelArgs) != null) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        assertTrue(
            "Found ThemedButton calls overriding look.buttonShape with MaterialTheme.shapes.small " +
                "(omit shape so ThemedButton uses LocalLinkpointLook.current.buttonShape):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun findRoundedCornerShapePercentViolations(
        relPath: String,
        lines: List<String>,
        allowFileExemption: Boolean = true,
    ): List<String> {
        val violations = mutableListOf<String>()
        val isShapeExempt = allowFileExemption && relPath in packBranchedShapeExemptFiles
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (cornerLargeClampRegex.find(line) != null) {
                violations += "$relPath:${idx + 1} (cornerLarge clamp): $trimmed"
            }
            if (isShapeExempt) return@forEachIndexed
            var searchFrom = 0
            while (searchFrom < line.length) {
                val match = roundedCornerShapeCallRegex.find(line, searchFrom) ?: break
                val topLevelArgs = extractTopLevelCallArgs(lines, idx, match.range.first, maxLines = 12)
                val hasPercentArg = topLevelArgs
                    .split(',')
                    .map { it.trim() }
                    .any { arg ->
                        arg.isNotEmpty() &&
                            (integerLiteralArgRegex.matches(arg) || namedPercentArgRegex.find(arg) != null)
                    }
                if (hasPercentArg) {
                    violations += "$relPath:${idx + 1} (RoundedCornerShape percent): $trimmed"
                    break
                }
                searchFrom = match.range.last + 1
            }
        }
        return violations
    }

    @Test
    fun noUiFileClampsCornerLargeOrUsesRoundedCornerShape50() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            violations += findRoundedCornerShapePercentViolations(relPath, readSourceLines(file))
        }

        assertTrue(
            "Found forbidden cornerLarge.coerceAtLeast clamps or RoundedCornerShape percent literals/parameters " +
                "(use layout.cornerLarge directly and LocalLinkpointLook.current.badgeShape instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun roundedCornerShapePercentGuardrailRejectsPercentLiteralsAndAllowsDpFloatAndTokens() {
        val sampleLines = listOf(
            "val a = RoundedCornerShape(50)",
            "val b = RoundedCornerShape(25, 25, 0, 0)",
            "val c = RoundedCornerShape(percent = 50)",
            "val d = RoundedCornerShape(topStartPercent = 50, bottomStartPercent = 50)",
            "val e = RoundedCornerShape(12.dp)",
            "val f = RoundedCornerShape(12f)",
            "val g = RoundedCornerShape(layout.cornerSmall / 2)",
            "val h = RoundedCornerShape(topStart = layout.cornerLarge, topEnd = layout.cornerLarge)",
            "// RoundedCornerShape(50) in comment",
        )
        val violations = findRoundedCornerShapePercentViolations(
            relPath = "SampleScreen.kt",
            lines = sampleLines,
            allowFileExemption = false,
        )
        assertTrue(
            "Expected exactly 4 percent violations (lines 1-4), got: $violations",
            violations.size == 4,
        )
    }

    @Test
    fun noAuditedModalBottomSheetOrAlertDialogOmitsShape() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in legacyUnshapedModalExemptFiles) continue
            val lines = readSourceLines(file)
            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                val match = modalCallRegex.find(line) ?: return@forEachIndexed
                val topLevelArgs = extractTopLevelCallArgs(lines, idx, match.range.first)
                if (topLevelShapeArgRegex.find(topLevelArgs) == null) {
                    violations += "$relPath:${idx + 1} (${match.groupValues[1]}): $trimmed"
                }
            }
        }

        assertTrue(
            "Found ModalBottomSheet or AlertDialog calls omitting an explicit shape argument " +
                "(pass RoundedCornerShape(topStart = layout.cornerLarge, topEnd = layout.cornerLarge) " +
                "or LocalLinkpointLook.current.panelShape):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noUiScreenCallsRawDialogOutsideSharedPrimitives() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in rawDialogExemptFiles) continue
            readSourceLines(file).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (rawDialogCallRegex.find(line) != null) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden raw Dialog( calls under viewer/ui/ outside ThemedDialog.kt and " +
                "AccessibleControls.kt (use ThemedDialog or AccessibleModalOverlayHost instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noSharedBadgeOrAudioMuteControlUsesCircleShape() {
        val uiDir = resolveUiDir()
        val controlsFile = File(uiDir, "components/AccessibleControls.kt")
        val lines = readSourceLines(controlsFile)
        val violations = mutableListOf<String>()

        for (fnName in listOf("fun MasterAudioMuteButton(", "fun ThemedStatusBadge(")) {
            val fnLines = extractFunctionLines(lines, fnName)
            assertTrue("Expected to locate $fnName in AccessibleControls.kt", fnLines.isNotEmpty())
            for ((lineNo, line) in fnLines) {
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue
                if (circleShapeRegex.find(line) != null) {
                    violations += "components/AccessibleControls.kt:$lineNo ($fnName): $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden CircleShape inside MasterAudioMuteButton or ThemedStatusBadge " +
                "(use LocalLinkpointLook.current.buttonShape / badgeShape instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noIconButtonWrapperUsesCircleShape() {
        val uiDir = resolveUiDir()
        val controlsFile = File(uiDir, "components/ThemedControls.kt")
        val lines = readSourceLines(controlsFile)
        val violations = mutableListOf<String>()

        for (fnName in listOf("fun ThemedIconButton(", "fun ThemedFilledTonalIconButton(")) {
            val fnLines = extractFunctionLines(lines, fnName)
            assertTrue("Expected to locate $fnName in ThemedControls.kt", fnLines.isNotEmpty())
            for ((lineNo, line) in fnLines) {
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue
                if (circleShapeRegex.find(line) != null) {
                    violations += "components/ThemedControls.kt:$lineNo ($fnName): $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden CircleShape inside ThemedIconButton or ThemedFilledTonalIconButton " +
                "(use LocalLinkpointLook.current.buttonShape instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private val circularClickableSurfaceAllowlist = setOf("MapScreen.kt")
    private val circularSurfaceAllowlist = setOf("MapScreen.kt", "PeopleScreens.kt")

    /**
     * Explicit allowlist of UI files whose `Box` modifier chains legitimately use `CircleShape`
     * for non-badge circular visuals (status/legend dots, color swatches, reticles, circular
     * touch joystick / radial menu, and skin-native radio/switch/slider thumbs).
     */
    private val circularBoxAllowlist = setOf(
        "AssetUploadPreviewCards.kt",
        "BuildStudioAlignTab.kt",
        "BuildStudioSheet.kt",
        "CacheSettingsSection.kt",
        "ChatRichContent.kt",
        "ContactSetsUi.kt",
        "CustomThemeStudioSection.kt",
        "InventoryMediaPreviewSheet.kt",
        "LoginScreen.kt",
        "MoreScreens.kt",
        "ParcelAdminScreen.kt",
        "VirtualTouchJoystick.kt",
        "VoiceUi.kt",
        "WorldRadialPieMenu.kt",
        "WorldScreen.kt",
        "components/LiquidGlassShaders.kt",
        "components/RegionHealthBadge.kt",
        "components/SkinNativeControls.kt",
        "components/ThemedToolChrome.kt",
    )

    private fun findAdHocCircleShapeViolations(
        relPath: String,
        lines: List<String>,
        allowFileAllowlist: Boolean = true,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val match = circleShapeGuardedControlRegex.find(line) ?: return@forEachIndexed
            val controlName = match.groupValues[1]
            val callArgs = extractCallArgs(lines, idx, match.range.first)
            if (circleShapeRegex.find(callArgs) == null) return@forEachIndexed

            val isAllowed = allowFileAllowlist && when (controlName) {
                "ThemedClickableSurface" -> relPath in circularClickableSurfaceAllowlist
                "Surface" -> relPath in circularSurfaceAllowlist
                "Box" -> relPath in circularBoxAllowlist
                else -> false
            }
            if (!isAllowed) {
                violations += "$relPath:${idx + 1} ($controlName CircleShape): $trimmed"
            }
        }
        return violations
    }

    @Test
    fun noThemedControlOrSurfaceUsesAdHocCircleShape() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            violations += findAdHocCircleShapeViolations(relPath, readSourceLines(file))
        }

        assertTrue(
            "Found forbidden ad-hoc CircleShape arguments or modifiers on ThemedButton, " +
                "ThemedClickableSurface, ThemedEntityIconButton, Surface, or Box " +
                "(use LocalLinkpointLook.current.buttonShape or badgeShape instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun circleShapeGuardrailRejectsBoxModifiersAndAllowsBadgeShape() {
        val sampleLines = listOf(
            "Box(modifier = Modifier.size(40.dp).clip(CircleShape)) {}",
            "Box(",
            "    modifier = Modifier",
            "        .size(40.dp)",
            "        .background(cs.secondaryContainer, CircleShape),",
            ") {}",
            "Box(modifier = Modifier.size(40.dp).clip(LocalLinkpointLook.current.badgeShape)) {}",
            "// Box(modifier = Modifier.clip(CircleShape)) {}",
        )
        val violations = findAdHocCircleShapeViolations(
            relPath = "SampleScreen.kt",
            lines = sampleLines,
            allowFileAllowlist = false,
        )
        assertTrue(
            "Expected exactly 2 Box CircleShape violations (lines 1 and 2), got: $violations",
            violations.size == 2,
        )
    }

    @Test
    fun noDockedSheetHostOrCanonicalShellUsesHardcodedRoundedCornerShape() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for (relPath in dockedSheetAndCanonicalShellFiles) {
            val file = File(uiDir, relPath)
            readSourceLines(file).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (roundedCornerShapeCallRegex.find(line) != null) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        assertTrue(
            "Found hardcoded RoundedCornerShape( in docked sheet hosts or CanonicalPackShells.kt " +
                "(use ThemedDockedSheetSurface, sheetTopShapeFor(pack), or LocalLinkpointLook.current.panelShape):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noUiScreenCallsRawDropdownMenuOutsideThemedControls() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in rawDropdownMenuExemptFiles) continue
            readSourceLines(file).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (rawDropdownMenuCallRegex.find(line) != null) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden raw DropdownMenu( or ExposedDropdownMenu( calls under viewer/ui/ " +
                "outside components/ThemedControls.kt (use ThemedDropdownMenu or " +
                "ThemedExposedDropdownMenu instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noShellBottomBarOrThemedBottomSheetUsesRawNavigationBarsPadding() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for (relPath in shellAndSheetSafeBottomBarFiles) {
            val file = File(uiDir, relPath)
            readSourceLines(file).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (rawNavigationBarsPaddingRegex.find(line) != null) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath == "components/ThemedBottomSheet.kt") continue
            val lines = readSourceLines(file)
            var idx = 0
            while (idx < lines.size) {
                val line = lines[idx]
                val trimmed = line.trim()
                if (!trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                    val match = themedBottomSheetCallRegex.find(line)
                    if (match != null) {
                        var parenDepth = 0
                        var sawOpenParen = false
                        var inBody = false
                        var braceDepth = 0
                        var scanLine = idx
                        var startCol = match.range.first
                        while (scanLine < lines.size) {
                            val current = lines[scanLine]
                            val currentTrimmed = current.trim()
                            val isCommentLine = currentTrimmed.startsWith("//") || currentTrimmed.startsWith("*")
                            if (inBody && !isCommentLine && redundantSheetInsetRegex.find(current) != null) {
                                violations += "$relPath:${scanLine + 1} (inside ThemedBottomSheet body): $currentTrimmed"
                            }
                            if (!isCommentLine) {
                                for (col in startCol until current.length) {
                                    val ch = current[col]
                                    if (!inBody) {
                                        if (ch == '(') {
                                            parenDepth++
                                            sawOpenParen = true
                                        } else if (ch == ')') {
                                            parenDepth--
                                        } else if (sawOpenParen && parenDepth == 0 && ch == '{') {
                                            inBody = true
                                            braceDepth = 1
                                        }
                                    } else {
                                        if (ch == '{') {
                                            braceDepth++
                                        } else if (ch == '}') {
                                            braceDepth--
                                            if (braceDepth == 0) break
                                        }
                                    }
                                }
                            }
                            if (inBody && braceDepth == 0) {
                                idx = scanLine
                                break
                            }
                            if (sawOpenParen && parenDepth == 0 && !inBody && scanLine > idx && currentTrimmed.isNotEmpty() && !currentTrimmed.startsWith("{")) {
                                break
                            }
                            scanLine++
                            startCol = 0
                        }
                    }
                }
                idx++
            }
        }

        assertTrue(
            "Found raw .navigationBarsPadding() in shell/sheet primitives or redundant .navigationBarsPadding()/.imePadding() " +
                "inside ThemedBottomSheet caller bodies (use Modifier.safeBottomBarPadding() in shells/ThemedDockedSheetSurface " +
                "and let ThemedBottomSheet own sheet insets):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun findRawMaterial3ControlViolations(
        relPath: String,
        lines: List<String>,
        allowFileExemption: Boolean = true,
    ): List<String> {
        if (allowFileExemption && relPath in rawMaterial3ControlExemptFiles) return emptyList()
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (declarationLineRegex.find(trimmed) != null) return@forEachIndexed
            val match = rawMaterial3ControlCallRegex.find(line) ?: return@forEachIndexed
            violations += "$relPath:${idx + 1} (${match.groupValues[1]}): $trimmed"
        }
        return violations
    }

    @Test
    fun noUiScreenCallsRawMaterial3ControlsOutsideSharedWrappers() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            violations += findRawMaterial3ControlViolations(relPath, readSourceLines(file))
        }

        assertTrue(
            "Found forbidden raw Material 3 control calls under viewer/ui/ outside shared wrapper files " +
                "(components/ThemedControls.kt, components/SkinNativeControls.kt, " +
                "components/ThemedBottomSheet.kt, components/UndoSnackbar.kt); " +
                "use Themed* controls, CrystalLoader, or LinkpointSnackbarHost instead:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun rawMaterial3ControlGuardrailRejectsRawControlsAndAllowsThemedWrappers() {
        val sampleLines = listOf(
            "Button(onClick = {}) { Text(\"Go\") }",
            "IconButton(onClick = {}) { Icon(Icons.Filled.Close, null) }",
            "FilledTonalIconButton(onClick = {}) {}",
            "SnackbarHost(snack)",
            "CircularProgressIndicator(modifier = Modifier.size(18.dp))",
            "Switch(checked = true, onCheckedChange = {})",
            "Card { Text(\"Hello\") }",
            "ThemedButton(onClick = {}) { Text(\"Go\") }",
            "ThemedIconButton(onClick = {}) {}",
            "LinkpointSnackbarHost(snack)",
            "CrystalLoader(modifier = Modifier.size(18.dp), variant = CrystalLoaderVariant.Inline)",
            "// Button(onClick = {}) {} in comment",
        )
        val violations = findRawMaterial3ControlViolations(
            relPath = "SampleScreen.kt",
            lines = sampleLines,
            allowFileExemption = false,
        )
        assertTrue(
            "Expected exactly 7 raw Material 3 control violations (lines 1-7), got: $violations",
            violations.size == 7,
        )
    }

    @Test
    fun noUiScreenCallsRawSnackbarHostOutsideUndoSnackbar() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in rawSnackbarHostExemptFiles) continue
            readSourceLines(file).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (rawSnackbarHostCallRegex.find(line) != null) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden raw SnackbarHost( calls under viewer/ui/ outside components/UndoSnackbar.kt " +
                "(use LinkpointSnackbarHost instead so snackbars inherit active pack chrome and accessibility timeout scaling):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun countRawSurfaceWithMaterialShapes(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val match = rawSurfaceCallRegex.find(line) ?: return@forEachIndexed
            val topLevelArgs = extractTopLevelCallArgs(lines, idx, match.range.first)
            if (materialThemeShapeArgRegex.find(topLevelArgs) != null) {
                hits += (idx + 1) to trimmed
            }
        }
        return hits
    }

    @Test
    fun noNewRawSurfaceWithMaterialThemeShapesOutsideAllowlist() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        val observedCounts = mutableMapOf<String, Int>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val hits = countRawSurfaceWithMaterialShapes(readSourceLines(file))
            if (hits.isEmpty()) continue
            observedCounts[relPath] = hits.size
            val ceiling = legacyRawSurfaceMaterialShapesAllowlist[relPath]
            if (ceiling == null) {
                for ((lineNo, trimmed) in hits) {
                    violations += "$relPath:$lineNo (unlisted raw Surface with MaterialTheme.shapes): $trimmed"
                }
            } else if (hits.size > ceiling) {
                violations += "$relPath: raw Surface(shape = MaterialTheme.shapes.*) count grew from ceiling $ceiling to ${hits.size}"
            }
        }

        for ((relPath, ceiling) in legacyRawSurfaceMaterialShapesAllowlist) {
            val actual = observedCounts[relPath] ?: 0
            if (actual == 0) {
                violations += "$relPath: stale legacy allowlist entry (0 remaining raw Surface calls; remove from allowlist, ceiling was $ceiling)"
            }
        }

        assertTrue(
            "Found new raw Surface(shape = MaterialTheme.shapes.*) calls outside the ratcheted legacy allowlist " +
                "(use ThemedSurface, ThemedCard, or ThemedInlineStatusBanner instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }
}
