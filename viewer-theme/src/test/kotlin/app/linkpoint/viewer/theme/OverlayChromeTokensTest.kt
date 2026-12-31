package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive unit contract tests for [OverlayHeaderPaddingTokens] and [DialogFooterChromeTokens]
 * across all 21 [NavChrome] layout packs.
 */
class OverlayChromeTokensTest {

    @Test
    fun all21NavChromePacksResolveOverlayHeaderPaddingAndDialogFooterChrome() {
        assertEquals("Expected all 21 NavChrome packs", 21, NavChrome.entries.size)
        assertEquals("Expected all 21 LayoutPacks", 21, LayoutPacks.ALL.size)

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val resolved = LookResolver.resolve(pack, scheme, extra)

            val header = LookResolver.overlayHeaderPaddingFor(pack)
            assertEquals("${pack.key}: ResolvedLook.overlayHeaderPadding must match LookResolver", header, resolved.overlayHeaderPadding)
            assertTrue("${pack.key}: header start padding must be positive", header.start > 0.dp)
            assertTrue("${pack.key}: header end padding must be positive", header.end > 0.dp)
            assertTrue("${pack.key}: header top padding must be positive", header.top > 0.dp)
            assertTrue("${pack.key}: header bottom padding must be positive", header.bottom > 0.dp)

            val footer = LookResolver.dialogFooterChromeFor(pack)
            assertEquals("${pack.key}: ResolvedLook.dialogFooterChrome must match LookResolver", footer, resolved.dialogFooterChrome)
            assertEquals("${pack.key}: dialogFooterChromeFor(navChrome) must match layout overload", footer, LookResolver.dialogFooterChromeFor(pack.navChrome))
            assertTrue("${pack.key}: horizontalInsetOffset must be non-negative", footer.horizontalInsetOffset >= 0.dp)
        }
    }

    @Test
    fun swissGridTokensEnforce16dpModularGridFlatTransparentFooterAndHairlineDivider() {
        val swiss = LayoutPacks.SWISS
        val header = LookResolver.overlayHeaderPaddingFor(swiss)
        assertEquals("Swiss Grid header start padding must align on 16.dp modular grid", 16.dp, header.start)
        assertEquals(6.dp, header.end)
        assertEquals(8.dp, header.top)
        assertEquals(6.dp, header.bottom)

        val density = LookResolver.densityTokensFor(swiss)
        assertEquals("Swiss Grid header start must match density screenPadding", density.screenPadding, header.start)

        val footer = LookResolver.dialogFooterChromeFor(swiss)
        assertTrue("Swiss Grid dialog footer must show top hairline divider", footer.showDivider)
        assertEquals(DialogFooterDividerKind.SWISS_HAIRLINE, footer.dividerKind)
        assertEquals(DialogFooterBackgroundRole.TRANSPARENT, footer.backgroundRole)
        assertEquals("Swiss Grid dialog footer must apply 0.dp extra horizontal inset offset", 0.dp, footer.horizontalInsetOffset)

        // Guardrail: Swiss Grid preserves STANDARD ChromeProfile and flatOverlayChrome.
        assertEquals(ChromeProfile.STANDARD, LookResolver.chromeProfileFor(swiss))
        assertTrue(LookResolver.isFlatOverlayChrome(swiss))
    }

    @Test
    fun nonSwissPacksPreserveExactHeaderPaddingAndDialogFooterChromePolicies() {
        // Art Deco (LEFT_RAIL) shares CardStyle.RULE with Swiss Grid, keeps 12.dp header start and 2.dp footer inset,
        // and uses the gilded Art Deco rule divider over a transparent footer.
        val artDecoHeader = LookResolver.overlayHeaderPaddingFor(LayoutPacks.RULE_RAIL)
        assertEquals(OverlayHeaderPaddingTokens(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp), artDecoHeader)
        val artDecoFooter = LookResolver.dialogFooterChromeFor(LayoutPacks.RULE_RAIL)
        assertTrue(artDecoFooter.showDivider)
        assertEquals(DialogFooterDividerKind.ART_DECO_RULE, artDecoFooter.dividerKind)
        assertEquals(DialogFooterBackgroundRole.TRANSPARENT, artDecoFooter.backgroundRole)
        assertEquals(2.dp, artDecoFooter.horizontalInsetOffset)

        // Cyberpunk keeps 12.dp header start and 2.dp footer inset, and uses the Cyberpunk telemetry rule over a transparent footer.
        val cyberpunkHeader = LookResolver.overlayHeaderPaddingFor(LayoutPacks.CYBERPUNK)
        assertEquals(OverlayHeaderPaddingTokens(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp), cyberpunkHeader)
        val cyberpunkFooter = LookResolver.dialogFooterChromeFor(LayoutPacks.CYBERPUNK)
        assertTrue(cyberpunkFooter.showDivider)
        assertEquals(DialogFooterDividerKind.CYBERPUNK_RULE, cyberpunkFooter.dividerKind)
        assertEquals(DialogFooterBackgroundRole.TRANSPARENT, cyberpunkFooter.backgroundRole)
        assertEquals(2.dp, cyberpunkFooter.horizontalInsetOffset)

        // Stargate Command keeps 12.dp header start and 2.dp footer inset, and uses the Stargate tactical chevron rule over a transparent footer.
        val stargateHeader = LookResolver.overlayHeaderPaddingFor(LayoutPacks.STARGATE)
        assertEquals(OverlayHeaderPaddingTokens(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp), stargateHeader)
        val stargateFooter = LookResolver.dialogFooterChromeFor(LayoutPacks.STARGATE)
        assertTrue(stargateFooter.showDivider)
        assertEquals(DialogFooterDividerKind.STARGATE_RULE, stargateFooter.dividerKind)
        assertEquals(DialogFooterBackgroundRole.TRANSPARENT, stargateFooter.backgroundRole)
        assertEquals(2.dp, stargateFooter.horizontalInsetOffset)

        // Guardrail: all 15 non-custom-rule packs retain NONE divider and SURFACE_DIM_TINT background.
        val customRuleNavChromes = setOf(
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.BRUTALIST,
            NavChrome.SWISS_GRID,
            NavChrome.LEFT_RAIL,
            NavChrome.CYBERPUNK,
            NavChrome.STARGATE_COMMAND,
        )
        val defaultFooterPacks = NavChrome.entries.filterNot { it in customRuleNavChromes }
        assertEquals("Expected 15 default-footer NavChrome packs", 15, defaultFooterPacks.size)
        for (navChrome in defaultFooterPacks) {
            val defaultFooter = LookResolver.dialogFooterChromeFor(navChrome)
            assertFalse("$navChrome must not show a token footer divider", defaultFooter.showDivider)
            assertEquals("$navChrome must keep NONE dividerKind", DialogFooterDividerKind.NONE, defaultFooter.dividerKind)
            assertEquals("$navChrome must keep SURFACE_DIM_TINT backgroundRole", DialogFooterBackgroundRole.SURFACE_DIM_TINT, defaultFooter.backgroundRole)
            assertEquals("$navChrome must keep 2.dp horizontalInsetOffset", 2.dp, defaultFooter.horizontalInsetOffset)
        }

        // Brutalist keeps 12.dp header start, Brutalist footer divider, transparent footer, and 2.dp inset offset.
        val brutalistHeader = LookResolver.overlayHeaderPaddingFor(LayoutPacks.BRUTALIST)
        assertEquals(OverlayHeaderPaddingTokens(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp), brutalistHeader)
        val brutalistFooter = LookResolver.dialogFooterChromeFor(LayoutPacks.BRUTALIST)
        assertTrue(brutalistFooter.showDivider)
        assertEquals(DialogFooterDividerKind.BRUTALIST, brutalistFooter.dividerKind)
        assertEquals(DialogFooterBackgroundRole.TRANSPARENT, brutalistFooter.backgroundRole)
        assertEquals(2.dp, brutalistFooter.horizontalInsetOffset)

        // Press (BOTTOM_EDITORIAL) keeps 12.dp header start, editorial divider, surfaceDim tint, and 2.dp inset offset.
        val pressHeader = LookResolver.overlayHeaderPaddingFor(LayoutPacks.PRESS)
        assertEquals(OverlayHeaderPaddingTokens(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp), pressHeader)
        val pressFooter = LookResolver.dialogFooterChromeFor(LayoutPacks.PRESS)
        assertTrue(pressFooter.showDivider)
        assertEquals(DialogFooterDividerKind.EDITORIAL, pressFooter.dividerKind)
        assertEquals(DialogFooterBackgroundRole.SURFACE_DIM_TINT, pressFooter.backgroundRole)
        assertEquals(2.dp, pressFooter.horizontalInsetOffset)

        // Liquid Glass keeps 16.dp header start, no divider, surfaceDim tint, and 2.dp inset offset.
        val liquidGlassHeader = LookResolver.overlayHeaderPaddingFor(LayoutPacks.LIQUID_GLASS)
        assertEquals(OverlayHeaderPaddingTokens(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), liquidGlassHeader)
        val liquidGlassFooter = LookResolver.dialogFooterChromeFor(LayoutPacks.LIQUID_GLASS)
        assertFalse(liquidGlassFooter.showDivider)
        assertEquals(DialogFooterDividerKind.NONE, liquidGlassFooter.dividerKind)
        assertEquals(DialogFooterBackgroundRole.SURFACE_DIM_TINT, liquidGlassFooter.backgroundRole)
        assertEquals(2.dp, liquidGlassFooter.horizontalInsetOffset)

        // Compact retro & LCARS header paddings preserved.
        assertEquals(
            OverlayHeaderPaddingTokens(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            LookResolver.overlayHeaderPaddingFor(NavChrome.WIN95_CLASSIC),
        )
        assertEquals(
            OverlayHeaderPaddingTokens(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
            LookResolver.overlayHeaderPaddingFor(NavChrome.WINAMP_CLASSIC),
        )
        assertEquals(
            OverlayHeaderPaddingTokens(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            LookResolver.overlayHeaderPaddingFor(NavChrome.COMPACT_DOCK),
        )
        val compactLcars = LookResolver.lcarsTokensFor(LayoutPacks.LCARS.copy(densityProfile = DensityProfile.COMPACT))
        assertEquals(
            OverlayHeaderPaddingTokens(
                start = compactLcars.toolHeaderHorizontalPadding,
                end = compactLcars.toolHeaderHorizontalPadding,
                top = compactLcars.toolHeaderVerticalPadding,
                bottom = compactLcars.toolHeaderVerticalPadding,
            ),
            LookResolver.overlayHeaderPaddingFor(LayoutPacks.LCARS.copy(densityProfile = DensityProfile.COMPACT)),
        )
    }
}
