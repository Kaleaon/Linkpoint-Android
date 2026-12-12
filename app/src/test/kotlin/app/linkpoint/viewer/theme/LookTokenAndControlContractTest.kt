package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Exhaustive JVM contract tests for Linkpoint's semantic look token architecture:
 * 1. All 17 [LayoutPack] entries declare non-null, valid [LayoutLook] tokens matching `layouts.js`.
 * 2. [LookResolver.resolve] enforces WCAG 2.2 AA contrast (>= 4.5:1 text, >= 3.0:1 chrome) across
 *    all 56 palettes × 17 layout packs (952 combinations).
 * 3. `SkinNativeControls.kt` renders skin-native indicators for all 17 packs with zero stock
 *    Material 3 fallbacks.
 * 4. Screen files under `app/src/main/kotlin/app/linkpoint/viewer/ui/` (excluding `components/`)
 *    contain zero raw Material 3 interactive control imports or call sites.
 * 5. Refactored chrome/screen files consume `LocalLinkpointLook` / `LookResolver`.
 */
class LookTokenAndControlContractTest {

    private fun resolveAppDir(): File {
        val direct = File("src/main/kotlin/app/linkpoint/viewer")
        if (direct.exists()) return File(".")
        val nested = File("app/src/main/kotlin/app/linkpoint/viewer")
        if (nested.exists()) return File("app")
        error("Could not locate app module from ${File(".").absolutePath}")
    }

    private fun readAppSource(relPath: String): String = File(resolveAppDir(), relPath).readText()

    @Test
    fun all21LayoutPacksProvideValidSemanticLookTokensMatchingCanonicalDefinitions() {
        assertEquals(21, LayoutPacks.ALL.size)
        for (pack in LayoutPacks.ALL) {
            assertNotNull("${pack.key} must declare LayoutLook", pack.look)
            assertTrue("${pack.key} gap must be non-negative", pack.look.gap.value >= 0f)
        }

        // Verify canonical packs match linkpoint-design layouts.js
        assertEquals(CardStyle.BOX, LayoutPacks.TERMINAL.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.TERMINAL.look.head)
        assertEquals(SegStyle.FILL, LayoutPacks.TERMINAL.look.seg)
        assertTrue(LayoutPacks.TERMINAL.look.chips)

        assertEquals(CardStyle.BOX, LayoutPacks.PIP_BOY.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.PIP_BOY.look.head)
        assertEquals(SegStyle.FILL, LayoutPacks.PIP_BOY.look.seg)

        assertEquals(CardStyle.RULE, LayoutPacks.SWISS.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.SWISS.look.head)
        assertEquals(SegStyle.TEXT, LayoutPacks.SWISS.look.seg)
        assertFalse(LayoutPacks.SWISS.look.chips)
        assertEquals(16.dp, LayoutPacks.SWISS.look.gap)

        assertEquals(CardStyle.BOX, LayoutPacks.BRUTALIST.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.BRUTALIST.look.head)
        assertEquals(SegStyle.TEXT, LayoutPacks.BRUTALIST.look.seg)
        assertFalse(LayoutPacks.BRUTALIST.look.chips)
        assertEquals(4.dp, LayoutPacks.BRUTALIST.look.gap)

        assertEquals(CardStyle.SOFT, LayoutPacks.SKEUOMORPH.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.SKEUOMORPH.look.head)
        assertEquals(SegStyle.FILL, LayoutPacks.SKEUOMORPH.look.seg)

        assertEquals(CardStyle.CAP, LayoutPacks.LCARS.look.card)
        assertEquals(HeadStyle.SWEEP, LayoutPacks.LCARS.look.head)
        assertEquals(SegStyle.FILL, LayoutPacks.LCARS.look.seg)
        assertTrue(LayoutPacks.LCARS.look.chips)

        assertEquals(CardStyle.FLAT, LayoutPacks.METRO.look.card)
        assertEquals(HeadStyle.PIVOT, LayoutPacks.METRO.look.head)
        assertEquals(SegStyle.PIVOT, LayoutPacks.METRO.look.seg)
        assertFalse(LayoutPacks.METRO.look.chips)
        assertTrue("Metro must use pure-black void background", LayoutPacks.METRO.useVoidBackground)

        assertEquals(CardStyle.RULE, LayoutPacks.RULE_RAIL.look.card)
        assertEquals(HeadStyle.RULE, LayoutPacks.RULE_RAIL.look.head)
        assertEquals(SegStyle.TEXT, LayoutPacks.RULE_RAIL.look.seg)
        assertFalse(LayoutPacks.RULE_RAIL.look.chips)

        assertEquals(CardStyle.QUIET, LayoutPacks.PRESS.look.card)
        assertEquals(HeadStyle.EDITORIAL, LayoutPacks.PRESS.look.head)
        assertEquals(SegStyle.TEXT, LayoutPacks.PRESS.look.seg)
        assertFalse(LayoutPacks.PRESS.look.chips)
        assertNotNull("Press editorial layout must define reading measure", LayoutPacks.PRESS.look.measure)

        assertEquals(CardStyle.SOFT, LayoutPacks.FRUTIGER_AERO.look.card)
        assertEquals(CardStyle.SOFT, LayoutPacks.LIQUID_GLASS.look.card)
        assertEquals(CardStyle.TONAL, LayoutPacks.M3_EXPRESSIVE.look.card)
        assertEquals(CardStyle.CHAMFER, LayoutPacks.STARGATE.look.card)
        assertEquals(CardStyle.CHAMFER, LayoutPacks.CYBERPUNK.look.card)
        assertEquals(4.dp, LayoutPacks.CYBERPUNK.look.gap)

        // Canonical retro_os resolves cleanly alongside saved win95 keys
        assertEquals(LayoutPacks.WIN95, LayoutPacks.byKey("retro_os"))
        assertEquals(LayoutPacks.WIN95, LayoutPacks.byKey("win95"))
        assertTrue(LayoutPacks.isCanonical("retro_os"))
        assertTrue(LayoutPacks.isCanonical("win95"))
        assertEquals(HeadStyle.SWEEP, LayoutPacks.WIN95.look.head)
        assertEquals(CardStyle.BOX, LayoutPacks.WIN95.look.card)
        assertEquals(SegStyle.FILL, LayoutPacks.WIN95.look.seg)
        assertFalse(LayoutPacks.WIN95.look.chips)
        assertEquals(8.dp, LayoutPacks.WIN95.look.gap)
    }

    @Test
    fun lookResolverEnforcesWcagContrastAcrossAll56PalettesBy17LayoutPacks() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, scheme, extra)

                assertEquals(layout.look, resolved.look)
                assertEquals(layout.key, resolved.layoutKey)

                // Text contrast >= 4.5:1
                assertMinContrast("$tag cardContent vs cardSurface", resolved.cardContentColor, resolved.cardSurface, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag headerFg vs headerBg", resolved.headerForeground, resolved.headerBackground, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag primaryButton", resolved.primaryButtonContent, resolved.primaryButtonContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag tonalButton", resolved.tonalButtonContent, resolved.tonalButtonContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag outlinedButton vs cardSurface", resolved.outlinedButtonContent, resolved.cardSurface, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag textButton vs cardSurface", resolved.textButtonContent, resolved.cardSurface, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag chipActive", resolved.chipActiveContent, resolved.chipActiveContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag chipInactive", resolved.chipInactiveContent, resolved.chipInactiveContainer, ColorContrast.WCAG_AA_TEXT)
                val segActiveBgRef = if (resolved.segActiveContainer == Color.Transparent) scheme.surface else resolved.segActiveContainer
                val segInactiveBgRef = if (resolved.segInactiveContainer == Color.Transparent) scheme.surface else resolved.segInactiveContainer
                assertMinContrast("$tag segActive", resolved.segActiveContent, segActiveBgRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag segInactive", resolved.segInactiveContent, segInactiveBgRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag inputText vs inputContainer", resolved.inputTextColor, resolved.inputContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag inputPlaceholder vs inputContainer", resolved.inputPlaceholderColor, resolved.inputContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag controlThumbOn vs trackOn", resolved.controlThumbOn, resolved.controlTrackOn, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag controlThumbOff vs trackOff", resolved.controlThumbOff, resolved.controlTrackOff, ColorContrast.WCAG_AA_TEXT)

                // Chrome contrast >= 3.0:1
                assertMinContrast("$tag outlinedButtonBorder vs cardSurface", resolved.outlinedButtonBorder, resolved.cardSurface, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag chipBorder vs chipInactiveContainer", resolved.chipBorderColor, resolved.chipInactiveContainer, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag inputFocusedBorder vs inputContainer", resolved.inputFocusedBorder, resolved.inputContainer, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag inputUnfocusedBorder vs inputContainer", resolved.inputUnfocusedBorder, resolved.inputContainer, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag controlBorder vs cardSurface", resolved.controlBorder, resolved.cardSurface, ColorContrast.WCAG_AA_CHROME)
            }
        }
    }

    @Test
    fun skinNativeControlsHaveZeroMaterial3FallbackBranches() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/SkinNativeControls.kt")
        assertFalse("SkinNativeControls must not import Material 3 Switch", src.contains("import androidx.compose.material3.Switch"))
        assertFalse("SkinNativeControls must not import Material 3 Checkbox", src.contains("import androidx.compose.material3.Checkbox"))
        assertFalse("SkinNativeControls must not import Material 3 RadioButton", src.contains("import androidx.compose.material3.RadioButton"))
        assertFalse("SkinNativeControls must not call stock Switch(", Regex("""(?<![A-Za-z0-9_])Switch\s*\(""").containsMatchIn(src))
        assertFalse("SkinNativeControls must not call stock Checkbox(", Regex("""(?<![A-Za-z0-9_])Checkbox\s*\(""").containsMatchIn(src))
        assertFalse("SkinNativeControls must not call stock RadioButton(", Regex("""(?<![A-Za-z0-9_])RadioButton\s*\(""").containsMatchIn(src))
        assertFalse("SkinSlider must not guard custom chrome behind usesCustomChrome fallback", src.contains("usesCustomChrome"))
        assertTrue("SkinNativeControls must consume LocalLinkpointLook", src.contains("LocalLinkpointLook"))
    }

    @Test
    fun screenFilesHaveZeroRawMaterial3ControlImportsOrCallSites() {
        val uiDir = File(resolveAppDir(), "src/main/kotlin/app/linkpoint/viewer/ui")
        val forbiddenWidgets = listOf(
            "Button",
            "FilledTonalButton",
            "OutlinedButton",
            "TextButton",
            "ElevatedButton",
            "OutlinedTextField",
            "TextField",
            "FilterChip",
            "AssistChip",
            "InputChip",
            "SuggestionChip",
            "Switch",
            "Slider",
            "Checkbox",
            "RadioButton",
        )
        val importPattern = Regex("""^\s*import\s+androidx\.compose\.material3\.(${forbiddenWidgets.joinToString("|")})\s*$""", RegexOption.MULTILINE)
        val callPattern = Regex("""(?<![A-Za-z0-9_.])(${forbiddenWidgets.joinToString("|")})\s*\(""")

        val violations = mutableListOf<String>()
        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { it.path.contains("${File.separator}components${File.separator}") }
            .forEach { file ->
                val rel = file.relativeTo(uiDir).path
                val src = file.readText()
                importPattern.findAll(src).forEach { match ->
                    violations += "$rel: forbidden M3 import '${match.groupValues[1]}'"
                }
                // Strip single-line comments before checking call sites
                val codeOnly = src.lines().joinToString("\n") { line ->
                    val idx = line.indexOf("//")
                    if (idx >= 0) line.substring(0, idx) else line
                }
                callPattern.findAll(codeOnly).forEach { match ->
                    violations += "$rel: forbidden raw M3 call '${match.groupValues[1]}('"
                }
            }

        assertTrue(
            "Screen files must use themed control wrappers instead of raw Material 3 controls:\n${violations.take(25).joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun refactoredChromeAndScreensUseLocalLinkpointLookAndLookResolver() {
        val chrome = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedToolChrome.kt")
        assertTrue("ThemedToolChrome must use LocalLinkpointLook", chrome.contains("LocalLinkpointLook"))
        assertTrue("ThemedToolChrome must delegate to LookResolver", chrome.contains("LookResolver."))

        val more = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt")
        assertTrue("MoreScreens must use LocalLinkpointLook", more.contains("LocalLinkpointLook"))

        val chatBar = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt")
        assertTrue("WorldChatBar must use LocalLinkpointLook", chatBar.contains("LocalLinkpointLook"))

        val settingsStyle = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/SettingsThemeStyle.kt")
        assertTrue("SettingsThemeStyle must delegate to LookResolver", settingsStyle.contains("LookResolver."))

        val cockpit = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveSplitCockpit.kt")
        assertTrue("AdaptiveSplitCockpit must use LocalLinkpointLook", cockpit.contains("LocalLinkpointLook"))
        assertFalse("AdaptiveSplitCockpit must not switch on navChrome", cockpit.contains("when (pack.navChrome)"))

        val segBar = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedSegmentedSubViewBar.kt")
        assertTrue("ThemedSegmentedSubViewBar must import LocalLinkpointLook", segBar.contains("import app.linkpoint.viewer.theme.LocalLinkpointLook"))
        assertTrue("ThemedSegmentedSubViewBar must import SegStyle", segBar.contains("import app.linkpoint.viewer.theme.SegStyle"))
        assertFalse("ThemedSegmentedSubViewBar must not switch on navChrome", segBar.contains("when (navChrome)"))

        val chat = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt")
        assertTrue("ChatScreen must gate thread strips on look.chips", chat.contains("look.chips"))
    }

    @Test
    fun allTenSemanticResolvedLookTokensHaveVerifiedUiConsumers() {
        val uiDir = File(resolveAppDir(), "src/main/kotlin/app/linkpoint/viewer/ui")
        val allUiSource = uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        val requiredTokens = listOf(
            "cardAccentBarWidth",
            "cardAccentBarColor",
            "cardTopRuleWidth",
            "cardBottomRuleWidth",
            "segShape",
            "segActiveContainer",
            "segActiveContent",
            "segInactiveContainer",
            "segInactiveContent",
            "measure",
        )
        for (token in requiredTokens) {
            assertTrue(
                "ResolvedLook.$token must be consumed under viewer/ui/",
                Regex("""\.$token\b""").containsMatchIn(allUiSource),
            )
        }
    }

    private fun assertMinContrast(
        label: String,
        fg: androidx.compose.ui.graphics.Color,
        bg: androidx.compose.ui.graphics.Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ratio ${"%.2f".format(ratio)}:1 is below ${"%.1f".format(minRatio)}:1",
            ratio >= minRatio - 0.01,
        )
    }
}
