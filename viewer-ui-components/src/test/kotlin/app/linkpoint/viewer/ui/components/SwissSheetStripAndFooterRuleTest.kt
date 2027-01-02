package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SwissSheetStripAndFooterRuleTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun footerDividerStyleResolvesToSingleForSwissGridAndDoubleEditorialForPress() {
        assertEquals(
            ThemedDividerStyle.DOUBLE_EDITORIAL,
            resolveToolChromeFooterDividerStyle(NavChrome.BOTTOM_EDITORIAL),
        )
        assertEquals(
            ThemedDividerStyle.SINGLE,
            resolveToolChromeFooterDividerStyle(NavChrome.SWISS_GRID),
        )
        for (navChrome in NavChrome.entries.filter { it != NavChrome.SWISS_GRID && it != NavChrome.BOTTOM_EDITORIAL }) {
            assertEquals(
                "Expected SUBTLE footer divider for $navChrome",
                ThemedDividerStyle.SUBTLE,
                resolveToolChromeFooterDividerStyle(navChrome),
            )
        }
    }

    @Test
    fun toolPanelFooterDividerHonorsNoneForM3ExpressiveAndPreservesOtherPacks() {
        val palette = Palettes.ALL.first()

        fun resolvePanelDividerFor(pack: app.linkpoint.viewer.theme.LayoutPack): ToolChromeFooterDivider {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = androidx.compose.material3.Typography(),
                extra = extra,
                resolvedLook = look,
            )
            return resolveToolPanelFooterDivider(
                dividerStyle = style.divider,
                navChrome = pack.navChrome,
            )
        }

        assertEquals(ToolChromeFooterDivider.None, resolvePanelDividerFor(LayoutPacks.M3_EXPRESSIVE))
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SINGLE),
            resolvePanelDividerFor(LayoutPacks.SWISS),
        )
        assertEquals(
            ToolChromeFooterDivider.ArtDecoRule,
            resolvePanelDividerFor(LayoutPacks.RULE_RAIL),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.DOUBLE_EDITORIAL),
            resolvePanelDividerFor(LayoutPacks.PRESS),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SUBTLE),
            resolvePanelDividerFor(LayoutPacks.TERMINAL),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SUBTLE),
            resolvePanelDividerFor(LayoutPacks.PIP_BOY),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SUBTLE),
            resolvePanelDividerFor(LayoutPacks.BRUTALIST),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SUBTLE),
            resolvePanelDividerFor(LayoutPacks.CYBERPUNK),
        )
        assertEquals(
            ToolChromeFooterDivider.StargateRule,
            resolvePanelDividerFor(LayoutPacks.STARGATE),
        )
    }

    @Test
    fun untitledBottomSheetFooterDividerHonorsNoneForM3ExpressiveAndPreservesTerminalAndStyledPacks() {
        val palette = Palettes.ALL.first()

        fun resolveSheetDividerFor(pack: app.linkpoint.viewer.theme.LayoutPack): ToolChromeFooterDivider {
            val look = resolveLookFor(pack, palette)
            return resolveUntitledBottomSheetFooterDivider(
                dividerKind = look.dialogFooterChrome.dividerKind,
                chromeProfile = look.chromeProfile,
                navChrome = pack.navChrome,
            )
        }

        assertEquals(ToolChromeFooterDivider.None, resolveSheetDividerFor(LayoutPacks.M3_EXPRESSIVE))
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SINGLE),
            resolveSheetDividerFor(LayoutPacks.SWISS),
        )
        assertEquals(
            ToolChromeFooterDivider.ArtDecoRule,
            resolveSheetDividerFor(LayoutPacks.RULE_RAIL),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.DOUBLE_EDITORIAL),
            resolveSheetDividerFor(LayoutPacks.PRESS),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SUBTLE),
            resolveSheetDividerFor(LayoutPacks.TERMINAL),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SUBTLE),
            resolveSheetDividerFor(LayoutPacks.PIP_BOY),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SUBTLE),
            resolveSheetDividerFor(LayoutPacks.BRUTALIST),
        )
        assertEquals(
            ToolChromeFooterDivider.Horizontal(ThemedDividerStyle.SUBTLE),
            resolveSheetDividerFor(LayoutPacks.CYBERPUNK),
        )
        assertEquals(
            ToolChromeFooterDivider.StargateRule,
            resolveSheetDividerFor(LayoutPacks.STARGATE),
        )
    }

    @Test
    fun swissFooterDividerResolvesTo1dpStandardAndAtLeast2dpHighContrast() {
        val pack = LayoutPacks.SWISS
        val palette = Palettes.ALL.first()

        val standardCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val standardExtra = buildLinkpointExtraColors(palette, pack, standardCs, highContrast = false)
        val standardLook = LookResolver.resolve(pack, standardCs, standardExtra, highContrast = false)
        val standardDivider = resolveThemedDividerStyle(
            look = standardLook,
            style = resolveToolChromeFooterDividerStyle(pack.navChrome),
            surfaceColor = standardLook.panelSurface,
            highContrast = false,
        )
        assertEquals(1.dp, standardDivider.thickness)

        val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
        val hcDivider = resolveThemedDividerStyle(
            look = hcLook,
            style = resolveToolChromeFooterDividerStyle(pack.navChrome),
            surfaceColor = hcLook.panelSurface,
            highContrast = true,
        )
        assertTrue(
            "Expected High Contrast Swiss footer divider >= 2.dp, got ${hcDivider.thickness}",
            hcDivider.thickness >= 2.dp,
        )
        val ratio = ColorContrast.contrastRatio(hcDivider.color, hcLook.panelSurface.copy(alpha = 1f))
        assertTrue(
            "Expected High Contrast Swiss footer divider contrast >= 4.5:1, got $ratio",
            ratio >= 4.5 - 0.01,
        )
    }

    @Test
    fun stargateFooterRuleMeetsHighContrastStrokeAndContrastInLightAndDarkPalettes() {
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }
        val pack = LayoutPacks.STARGATE

        val hcStrokeWidth = resolveStargateTacticalStrokeWidth(highContrast = true, baseWidth = 1.5.dp)
        assertTrue(
            "Expected High Contrast Stargate footer rule stroke >= 2.dp, got $hcStrokeWidth",
            hcStrokeWidth >= 2.dp,
        )

        for (palette in listOf(lightPalette, darkPalette)) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = true)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = true)
            val panelSurface = look.panelSurface.copy(alpha = 1f)
            val tactical = stargateTacticalColors(
                colorScheme = cs,
                accentColor = cs.primary,
                surfaceBackground = panelSurface,
                highContrast = true,
            )
            val dividerRatio = ColorContrast.contrastRatio(tactical.divider, panelSurface)
            assertTrue(
                "Expected High Contrast Stargate footer rule (${palette.key}) contrast >= 4.5:1, got $dividerRatio",
                dividerRatio >= 4.5 - 0.01,
            )
        }
    }

    @Test
    fun standaloneTopStripTokensRemainIntactForSwissTopPivotAndPipBoy() {
        val palette = Palettes.ALL.first()

        val swissLook = resolveLookFor(LayoutPacks.SWISS, palette)
        assertEquals(4.dp, swissLook.toolPanelChrome.topStripHeight)

        val metroLook = resolveLookFor(LayoutPacks.METRO, palette)
        assertEquals(4.dp, metroLook.toolPanelChrome.topStripHeight)

        val pipBoyLook = resolveLookFor(LayoutPacks.PIP_BOY, palette)
        assertEquals(2.dp, pipBoyLook.toolPanelChrome.topStripHeight)
    }

    @Test
    fun swissTopStripColorMeetsChromeFloorInLightAndDarkHighContrastModes() {
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }
        val pack = LayoutPacks.SWISS

        for (palette in listOf(lightPalette, darkPalette)) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = true)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = true)
            val expectedFloor = maxOf(look.chromeFloor, ColorContrast.WCAG_AA_CHROME)

            val panelSurface = look.panelSurface.copy(alpha = 1f)
            val clampedPanelStrip = resolveHudSurfaceTopStripColor(
                accentColor = cs.primary,
                surfaceBackground = panelSurface,
                chromeFloor = look.chromeFloor,
            )
            val panelRatio = ColorContrast.contrastRatio(clampedPanelStrip, panelSurface)
            assertTrue(
                "Expected High Contrast Swiss panel top strip (${palette.key}) contrast >= $expectedFloor, got $panelRatio",
                panelRatio >= expectedFloor - 0.01,
            )

            val dialogTokens = modalChromeTokens(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = androidx.compose.material3.Typography(),
                extra = extra,
                resolvedLook = look,
            )
            val dialogSurface = dialogTokens.opaqueSurfaceRef.copy(alpha = 1f)
            val clampedDialogStrip = resolveHudSurfaceTopStripColor(
                accentColor = cs.primary,
                surfaceBackground = dialogSurface,
                chromeFloor = look.chromeFloor,
            )
            val dialogRatio = ColorContrast.contrastRatio(clampedDialogStrip, dialogSurface)
            assertTrue(
                "Expected High Contrast Swiss dialog top strip (${palette.key}) contrast >= $expectedFloor, got $dialogRatio",
                dialogRatio >= expectedFloor - 0.01,
            )
        }
    }

    private fun resolveLookFor(
        pack: app.linkpoint.viewer.theme.LayoutPack,
        palette: app.linkpoint.viewer.theme.PaletteDef,
    ) = run {
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
        LookResolver.resolve(pack, cs, extra, highContrast = false)
    }
}
