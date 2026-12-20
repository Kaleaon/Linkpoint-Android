package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Exhaustive JVM contract tests for Linkpoint's shared [ThemedDialog] and [ThemedBottomSheet]
 * primitives:
 * 1. WCAG 2.2 AA contrast verification (`>= 4.5:1` text, `>= 3.0:1` borders and drag handles)
 *    across all 62 [Palettes.ALL] × 21 [LayoutPacks.ALL] (1,302 combinations).
 * 2. Pack-native sheet top corner geometry ([sheetTopShapeFor]) and drag-handle styling
 *    ([sheetDragHandleStyleFor]) across all 21 layout packs.
 * 3. Source-scanning guardrail preventing any raw Material 3 `AlertDialog` anywhere under
 *    `viewer/ui/` and any raw `ModalBottomSheet` outside `components/ThemedBottomSheet.kt`.
 * 4. Accessibility & composition contract verification for [ThemedDialog], [ThemedBottomSheet],
 *    and [ConfirmDestructiveDialog].
 */
class ThemedModalChromeContractTest {

    private fun resolveUiDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/ui directory from ${File(".").absolutePath}")
    }

    private fun listUiKotlinFiles(uiDir: File): List<Pair<String, File>> = uiDir.walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .map { uiDir.toPath().relativize(it.toPath()).toString().replace('\\', '/') to it }
        .sortedBy { it.first }
        .toList()

    private fun readSourceLines(file: File): List<String> = file.readLines()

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

    private fun assertMinContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val actual = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(actual)}:1 < ${"%.1f".format(minRatio)}:1",
            actual >= minRatio - 0.01,
        )
    }

    @Test
    fun modalChromeTokensMeetWcagAaAcrossAll64PalettesBy21LayoutPacks() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)
        val typography = Typography()

        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, scheme, extra)
                val tokens = modalChromeTokens(
                    pack = pack,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )

                // Shader-backed FROSTED and GLOSS packs must keep Surface transparent while preserving opaqueSurfaceRef
                val treatment = LookResolver.surfaceTreatmentFor(pack)
                if (treatment == SurfaceTreatment.FROSTED || treatment == SurfaceTreatment.GLOSS) {
                    assertEquals(
                        "$tag ($treatment) modal surfaceColor must be Color.Transparent",
                        Color.Transparent,
                        tokens.surfaceColor,
                    )
                } else {
                    assertEquals(
                        "$tag ($treatment) modal surfaceColor must match opaqueSurfaceRef",
                        tokens.opaqueSurfaceRef,
                        tokens.surfaceColor,
                    )
                }
                assertEquals(
                    "$tag opaqueSurfaceRef must remain fully opaque for contrast math",
                    1f,
                    tokens.opaqueSurfaceRef.alpha,
                    0.001f,
                )

                // WCAG 2.2 AA text contrast >= 4.5:1
                assertMinContrast(
                    "$tag content vs surface",
                    tokens.contentColor,
                    tokens.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$tag headerFg vs headerBg",
                    tokens.headerForeground,
                    tokens.headerBackgroundRef,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$tag subtitle vs subtitleBg",
                    tokens.subtitleColor,
                    tokens.subtitleBackgroundRef,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$tag destructiveContent vs destructiveContainer",
                    tokens.destructiveContent,
                    tokens.destructiveContainer,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$tag dismissContent vs surface",
                    tokens.dismissContent,
                    tokens.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_TEXT,
                )

                // WCAG 2.2 AA non-text UI component contrast >= 3.0:1
                assertMinContrast(
                    "$tag borderColor vs surface",
                    tokens.borderColor,
                    tokens.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "$tag dragHandleColor vs surface",
                    tokens.dragHandleColor,
                    tokens.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun sheetTopShapeAndDragHandleMatchEveryLayoutPackFamily() {
        assertEquals(21, LayoutPacks.ALL.size)

        for (pack in LayoutPacks.ALL) {
            val shape = sheetTopShapeFor(pack)
            val handle = sheetDragHandleStyleFor(pack)

            when (pack.look.card) {
                CardStyle.CAP -> {
                    assertTrue("${pack.key} must use RoundedCornerShape", shape is RoundedCornerShape)
                    assertEquals("${pack.key} must use LCARS dual capsule handle", SheetDragHandleStyle.LCARS_DUAL_CAPSULE, handle)
                }

                CardStyle.CHAMFER -> {
                    assertTrue("${pack.key} must use CutCornerShape", shape is CutCornerShape)
                    assertEquals("${pack.key} must use chamfered bar handle", SheetDragHandleStyle.CHAMFERED_BAR, handle)
                }

                CardStyle.FLAT -> {
                    assertEquals("${pack.key} must use sharp RectangleShape", RectangleShape, shape)
                    assertEquals("${pack.key} must use sharp bar handle", SheetDragHandleStyle.SHARP_BAR, handle)
                }

                CardStyle.CRT -> {
                    assertTrue("${pack.key} (CRT) must use RoundedCornerShape", shape is RoundedCornerShape)
                    assertEquals("${pack.key} (CRT) must use terminal rule handle", SheetDragHandleStyle.TERMINAL_RULE, handle)
                }

                CardStyle.BOX -> {
                    if (pack.cornerSmall == 0.dp) {
                        assertEquals("${pack.key} (0dp BOX) must use RectangleShape", RectangleShape, shape)
                    } else {
                        assertTrue("${pack.key} (rounded BOX) must use RoundedCornerShape", shape is RoundedCornerShape)
                    }
                    if (pack.navChrome == NavChrome.PIP_BOY || pack.navChrome == NavChrome.BOTTOM_TERMINAL) {
                        assertEquals("${pack.key} must use terminal rule handle", SheetDragHandleStyle.TERMINAL_RULE, handle)
                    } else if (pack.cornerSmall == 0.dp) {
                        assertEquals("${pack.key} must use sharp bar handle", SheetDragHandleStyle.SHARP_BAR, handle)
                    } else {
                        assertEquals("${pack.key} must use rounded pill handle", SheetDragHandleStyle.ROUNDED_PILL, handle)
                    }
                }

                CardStyle.RULE, CardStyle.QUIET -> {
                    assertTrue("${pack.key} must use RoundedCornerShape", shape is RoundedCornerShape)
                    val expectedHandle = if (pack.isSharpCorners) {
                        SheetDragHandleStyle.SHARP_BAR
                    } else {
                        SheetDragHandleStyle.ROUNDED_PILL
                    }
                    assertEquals(
                        "${pack.key} drag handle must match sharp/rounded corner profile",
                        expectedHandle,
                        handle,
                    )
                }

                CardStyle.BEVEL -> {
                    if (pack.cornerSmall == 0.dp || pack.cornerMedium == 0.dp) {
                        assertEquals("${pack.key} (sharp BEVEL) must use RectangleShape", RectangleShape, shape)
                        assertEquals("${pack.key} (sharp BEVEL) must use sharp bar handle", SheetDragHandleStyle.SHARP_BAR, handle)
                    } else {
                        assertTrue("${pack.key} (rounded BEVEL) must use RoundedCornerShape", shape is RoundedCornerShape)
                        assertEquals("${pack.key} (rounded BEVEL) must use rounded pill handle", SheetDragHandleStyle.ROUNDED_PILL, handle)
                    }
                }

                CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL -> {
                    assertTrue("${pack.key} must use RoundedCornerShape", shape is RoundedCornerShape)
                    assertEquals("${pack.key} must use rounded pill handle", SheetDragHandleStyle.ROUNDED_PILL, handle)
                }
            }
        }
    }

    @Test
    fun noRawMaterial3AlertDialogOrModalBottomSheetRemainsOutsideThemedBottomSheet() {
        val uiDir = resolveUiDir()
        val alertDialogCallRegex = Regex("""\bAlertDialog\s*\(""")
        val alertDialogImportRegex = Regex("""^\s*import\s+androidx\.compose\.material3\.AlertDialog\b""")
        val bottomSheetCallRegex = Regex("""\bModalBottomSheet\s*\(""")
        val bottomSheetImportRegex = Regex("""^\s*import\s+androidx\.compose\.material3\.ModalBottomSheet\b""")
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            readSourceLines(file).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (alertDialogCallRegex.containsMatchIn(line) || alertDialogImportRegex.containsMatchIn(line)) {
                    violations += "$relPath:${idx + 1} (raw AlertDialog): $trimmed"
                }
                if (relPath != "components/ThemedBottomSheet.kt" &&
                    (bottomSheetCallRegex.containsMatchIn(line) || bottomSheetImportRegex.containsMatchIn(line))
                ) {
                    violations += "$relPath:${idx + 1} (raw ModalBottomSheet): $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden raw Material 3 AlertDialog or ModalBottomSheet usage under viewer/ui/ " +
                "(use ThemedDialog or ThemedBottomSheet instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noStructuralControlOverridesPackShapeWithCircleShape() {
        val uiDir = resolveUiDir()
        val controlCallRegex = Regex(
            """(?<![A-Za-z0-9_])(ThemedButton|ThemedTextField|ThemedClickableSurface|Surface)\s*\(""",
        )
        val circleShapeArgRegex = Regex("""\bshape\s*=\s*CircleShape\b""")
        val circleShapeTokenRegex = Regex("""\bCircleShape\b""")

        // Legitimately circular visual elements (map pins, circular radar markers)
        // and out-of-scope legacy surfaces. Avatars, swatches, and pack-gated decorators in
        // VoiceUi.kt, components/ThemedToolChrome.kt, and SettingsThemeStyle.kt use clip/border
        // modifiers rather than structural control shape overrides.
        val circularClickableSurfaceAllowlist = setOf(
            "MapScreen.kt",
        )
        val circularSurfaceAllowlist = setOf(
            "MapScreen.kt",
            "PeopleScreens.kt",
        )

        val matchedCircularClickableSurfaceFiles = mutableSetOf<String>()
        val matchedCircularSurfaceFiles = mutableSetOf<String>()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val lines = readSourceLines(file)
            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (relPath == "SnapshotPreviewSheet.kt" && circleShapeTokenRegex.find(line) != null) {
                    violations += "$relPath:${idx + 1} (CircleShape in SnapshotPreviewSheet): $trimmed"
                }
                val match = controlCallRegex.find(line) ?: return@forEachIndexed
                val controlName = match.groupValues[1]
                val topLevelArgs = extractTopLevelCallArgs(lines, idx, match.range.first)
                if (circleShapeArgRegex.find(topLevelArgs) == null) return@forEachIndexed

                val isAllowed = when (controlName) {
                    "ThemedClickableSurface" -> {
                        if (relPath in circularClickableSurfaceAllowlist) {
                            matchedCircularClickableSurfaceFiles += relPath
                            true
                        } else {
                            false
                        }
                    }

                    "Surface" -> {
                        if (relPath in circularSurfaceAllowlist) {
                            matchedCircularSurfaceFiles += relPath
                            true
                        } else {
                            false
                        }
                    }

                    else -> false
                }
                if (!isAllowed) {
                    violations += "$relPath:${idx + 1} ($controlName shape = CircleShape): $trimmed"
                }
            }
        }

        for (relPath in circularClickableSurfaceAllowlist) {
            if (relPath !in matchedCircularClickableSurfaceFiles) {
                violations += "$relPath: stale circularClickableSurfaceAllowlist entry " +
                    "(0 remaining ThemedClickableSurface shape = CircleShape calls; remove from allowlist)"
            }
        }
        for (relPath in circularSurfaceAllowlist) {
            if (relPath !in matchedCircularSurfaceFiles) {
                violations += "$relPath: stale circularSurfaceAllowlist entry " +
                    "(0 remaining Surface shape = CircleShape calls; remove from allowlist)"
            }
        }

        assertTrue(
            "Found forbidden structural `shape = CircleShape` overrides under viewer/ui/ " +
                "(use LocalLinkpointLook.current.buttonShape / chipShape / badgeShape / inputShape / segShape " +
                "or LocalLinkpointLayout.current.dragHandleShape() instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun themedModalPrimitivesPreserveAccessibilityAndConfirmDestructiveContract() {
        val uiDir = resolveUiDir()
        fun readUiSource(relPath: String): String = File(uiDir, relPath).readText()

        val dialogSrc = readUiSource("components/ThemedDialog.kt")
        val sheetSrc = readUiSource("components/ThemedBottomSheet.kt")
        val confirmSrc = readUiSource("components/ConfirmDestructiveDialog.kt")
        val overlaySrc = readUiSource("components/AccessibleControls.kt")
        val controlsSrc = readUiSource("components/ThemedControls.kt")
        val eventReminderSrc = readUiSource("EventReminderDialog.kt")

        fun assertAllPresent(source: String, requirements: List<Pair<String, String>>) {
            for ((needle, message) in requirements) {
                assertTrue(message, source.contains(needle))
            }
        }

        // ThemedDialog & ThemedModalDialog contracts
        assertAllPresent(
            dialogSrc,
            listOf(
                "LocalLinkpointLook.current" to "ThemedDialog must read LocalLinkpointLook",
                "modalChromeTokens(" to "ThemedDialog must compute modalChromeTokens",
                "accessibleOverlayPane(" to "ThemedDialog must apply accessibleOverlayPane",
                "NonModalPanelFocusEffect(" to "ThemedDialog must run NonModalPanelFocusEffect",
                "linkpointFocusableHeader(" to "ThemedDialog must bind linkpointFocusableHeader",
                ".onPreviewKeyEvent" to "ThemedDialog must intercept Escape via onPreviewKeyEvent",
                "shouldRouteOverlayEscapeToDismissHandler(" to "ThemedDialog must route Escape via shouldRouteOverlayEscapeToDismissHandler",
                "ThemedFlowActionRow(" to "ThemedDialog must use ThemedFlowActionRow for wrapping footers",
                ".imePadding()" to "ThemedDialog must preserve imePadding()",
                "SyncDialogWindowSystemBars()" to "ThemedDialog.kt must sync dialog window system bars",
            ),
        )
        assertTrue(
            "Both ThemedModalDialog and ThemedDialog must invoke SyncDialogWindowSystemBars()",
            dialogSrc.split("SyncDialogWindowSystemBars()").size >= 3,
        )

        // AccessibleModalOverlayHost & ThemedAlertDialog system bar sync contracts
        assertAllPresent(
            overlaySrc,
            listOf(
                "SyncDialogWindowSystemBars()" to "AccessibleModalOverlayHost must invoke SyncDialogWindowSystemBars()",
            ),
        )
        assertAllPresent(
            controlsSrc,
            listOf(
                "ThemedDialog(" to "ThemedAlertDialog must delegate to ThemedDialog (which syncs dialog window system bars)",
            ),
        )
        assertAllPresent(
            eventReminderSrc,
            listOf(
                "ThemedDialog(" to "EventReminderPickerDialog must use ThemedDialog instead of raw Dialog",
            ),
        )

        // ThemedBottomSheet contracts
        assertAllPresent(
            sheetSrc,
            listOf(
                "containerColor = Color.Transparent" to "ThemedBottomSheet must make outer M3 sheet container transparent",
                "dragHandle = null" to "ThemedBottomSheet must replace stock M3 dragHandle with null",
                "ThemedSheetDragHandle(" to "ThemedBottomSheet must render ThemedSheetDragHandle",
                "ThemedToolPanel(" to "ThemedBottomSheet must delegate titled chrome to ThemedToolPanel",
                ".safeBottomBarPadding()" to "ThemedBottomSheet must preserve safeBottomBarPadding()",
                ".imePadding()" to "ThemedBottomSheet must preserve imePadding()",
                "accessibleOverlayPane(" to "ThemedBottomSheet must apply accessibleOverlayPane",
                "isTraversalGroup = true" to "ThemedBottomSheet must set isTraversalGroup = true when paneTitleText is blank",
                "NonModalPanelFocusEffect(" to "ThemedBottomSheet must run NonModalPanelFocusEffect",
                "shouldDismissOverlayOnKeyEvent(" to "ThemedBottomSheet must handle Escape via shouldDismissOverlayOnKeyEvent",
                "LocalPanelHeaderFocusRequester" to "ThemedBottomSheet must provide LocalPanelHeaderFocusRequester when title is null",
                "title: String," to "ThemedBottomSheet must expose a compile-time-safe titled overload with non-null title: String",
                "paneTitleText: String," to "ThemedBottomSheet must expose a compile-time-safe untitled overload with non-null paneTitleText: String",
                "title == null && !delegateHeaderFocus" to "ThemedBottomSheet must not bind headerFocusRequester to the outer container when delegating focus",
                "SyncDialogWindowSystemBars()" to "ThemedBottomSheet must invoke SyncDialogWindowSystemBars()",
            ),
        )

        // ConfirmDestructiveDialog contracts
        assertAllPresent(
            confirmSrc,
            listOf(
                "ThemedDialog(" to "ConfirmDestructiveDialog must wrap ThemedDialog",
                "ThemedButton(" to "ConfirmDestructiveDialog must use ThemedButton",
                "48.dp" to "ConfirmDestructiveDialog must preserve 48.dp min touch height",
            ),
        )
        assertFalse("ConfirmDestructiveDialog must not use raw AlertDialog", confirmSrc.contains("AlertDialog("))
        assertFalse("ConfirmDestructiveDialog must not pin footer buttons with .weight(1f)", confirmSrc.contains(".weight(1f)"))
        assertFalse(
            "ConfirmDestructiveDialog must not use raw Material 3 TextButton",
            Regex("""\bTextButton\s*\(""").containsMatchIn(confirmSrc),
        )
    }

    @Test
    fun everyThemedBottomSheetCallSiteProvidesNonBlankTitleOrPaneTitleText() {
        val uiDir = resolveUiDir()
        val callRegex = Regex("""\bThemedBottomSheet\s*\(""")
        val namedTitleRegex = Regex("""\b(?:title|paneTitleText)\s*=\s*(?!null\b|""\b|"\s*")\S""")
        val violations = mutableListOf<String>()
        var totalCallSites = 0

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath == "components/ThemedBottomSheet.kt") continue
            val content = file.readText()
            for (match in callRegex.findAll(content)) {
                totalCallSites++
                val lineNumber = content.take(match.range.first).count { it == '\n' } + 1
                var depth = 0
                var cursor = match.range.last
                while (cursor < content.length) {
                    when (content[cursor]) {
                        '(' -> depth++

                        ')' -> {
                            depth--
                            if (depth == 0) break
                        }
                    }
                    cursor++
                }
                val argsSlice = content.slice((match.range.last + 1) until cursor)
                if (!namedTitleRegex.containsMatchIn(argsSlice)) {
                    violations += "$relPath:$lineNumber omits a non-blank title or paneTitleText"
                }
            }
        }

        assertTrue("Expected at least 30 ThemedBottomSheet call sites under viewer/ui/", totalCallSites >= 30)
        assertEquals(
            "Every ThemedBottomSheet call site must provide a non-blank title or paneTitleText:\n" +
                violations.joinToString("\n"),
            true,
            violations.isEmpty(),
        )
    }

    @Test
    fun panelAndModalChromeStyleHandleWin95TitlebarBevelSkeuomorphAndPipBoyCrt() {
        val palette = Palettes.ALL.first()
        val typography = Typography()

        val win95Cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val win95Extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
        val win95Panel = panelChromeStyle(LayoutPacks.WIN95, win95Cs.primary, win95Cs, typography, win95Extra)
        assertEquals(RectangleShape, win95Panel.shape)
        assertEquals(win95Cs.primary, win95Panel.headerBackground)
        assertEquals(PanelDividerStyle.NONE, win95Panel.divider)
        assertEquals(PanelCloseStyle.BEVELED_SQUARE, win95Panel.closeStyle)

        val win95Modal = modalChromeTokens(LayoutPacks.WIN95, win95Cs.primary, win95Cs, typography, win95Extra)
        assertEquals(RectangleShape, win95Modal.dialogShape)
        assertEquals(RectangleShape, sheetTopShapeFor(LayoutPacks.WIN95))
        assertEquals(SheetDragHandleStyle.SHARP_BAR, sheetDragHandleStyleFor(LayoutPacks.WIN95))

        val skeuoCs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
        val skeuoPanel = panelChromeStyle(LayoutPacks.SKEUOMORPH, skeuoCs.primary, skeuoCs, typography, skeuoExtra)
        assertTrue(skeuoPanel.shape is RoundedCornerShape)
        assertTrue(sheetTopShapeFor(LayoutPacks.SKEUOMORPH) is RoundedCornerShape)
        assertEquals(SheetDragHandleStyle.ROUNDED_PILL, sheetDragHandleStyleFor(LayoutPacks.SKEUOMORPH))

        val pipBoyCs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val pipBoyExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
        val pipBoyPanel = panelChromeStyle(LayoutPacks.PIP_BOY, pipBoyCs.primary, pipBoyCs, typography, pipBoyExtra)
        assertTrue(pipBoyPanel.shape is RoundedCornerShape)
        assertEquals("[ STATUS ]", pipBoyPanel.formatTitle("status"))
        assertEquals("// telemetry", pipBoyPanel.formatSubtitle("telemetry"))
        assertEquals(PanelSubtitlePlacement.BELOW_HEADER, pipBoyPanel.subtitlePlacement)

        val pipBoyModal = modalChromeTokens(LayoutPacks.PIP_BOY, pipBoyCs.primary, pipBoyCs, typography, pipBoyExtra)
        assertTrue(pipBoyModal.dialogShape is RoundedCornerShape)
        assertTrue(sheetTopShapeFor(LayoutPacks.PIP_BOY) is RoundedCornerShape)
        assertEquals(SheetDragHandleStyle.TERMINAL_RULE, sheetDragHandleStyleFor(LayoutPacks.PIP_BOY))
    }

    @Test
    fun transparentModalSurfacesZeroShadowElevationForAllShadowPolicies() {
        for (policy in ShadowPolicy.entries) {
            val dialogElevation = chromeElevationFor(
                shadowPolicy = policy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                isTransparentSurface = true,
            )
            assertEquals("Dialog $policy transparent surface must zero shadowElevation", 0.dp, dialogElevation.shadow)

            val sheetElevation = chromeElevationFor(
                shadowPolicy = policy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = true,
            )
            assertEquals("Sheet $policy transparent surface must zero shadowElevation", 0.dp, sheetElevation.shadow)
        }
    }
}
