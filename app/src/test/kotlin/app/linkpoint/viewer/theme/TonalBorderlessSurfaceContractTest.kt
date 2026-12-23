package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.PanelDividerStyle
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveSegmentedSubViewBarBorder
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.resolveNearbyChatToastBorder
import app.linkpoint.viewer.ui.resolveShellChromeElevation
import app.linkpoint.viewer.ui.resolveWorldChatBarBorder
import app.linkpoint.viewer.ui.resolveWorldChatBarSurfaceConfig
import app.linkpoint.viewer.ui.resolveWorldChatBarTonalElevation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral contract tests verifying that [CardStyle.TONAL] / [NavChrome.M3_EXPRESSIVE]
 * overlay surfaces, panels, bars, and controls resolve borderless at the token root while
 * preserving borders, dividers, focus rings, and elevation rules across all non-tonal packs.
 */
class TonalBorderlessSurfaceContractTest {

    @Test
    fun lookResolverPanelBorderIsNullForTonalAndPreservedForNonTonalPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)

            when (pack.look.card) {
                CardStyle.TONAL -> {
                    assertNull("${pack.key} cardBorder must be null", resolved.cardBorder)
                    assertNull("${pack.key} panelBorder must be null", resolved.panelBorder)
                }

                CardStyle.FLAT, CardStyle.CAP -> {
                    assertNull("${pack.key} panelBorder must remain null", resolved.panelBorder)
                }

                CardStyle.BEVEL -> {
                    val isSharpBevel = pack.navChrome == NavChrome.WIN95_CLASSIC || pack.navChrome == NavChrome.WINAMP_CLASSIC
                    if (isSharpBevel) {
                        assertNull("${pack.key} sharp bevel panelBorder must be null", resolved.panelBorder)
                    } else {
                        assertNotNull("${pack.key} non-sharp bevel panelBorder must remain non-null", resolved.panelBorder)
                    }
                }

                CardStyle.BOX, CardStyle.CRT, CardStyle.CHAMFER,
                CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED,
                -> {
                    assertNotNull("${pack.key} panelBorder must remain non-null", resolved.panelBorder)
                }

                CardStyle.RULE, CardStyle.QUIET -> {
                    if (pack.borderWidth > 0.dp) {
                        assertNotNull("${pack.key} panelBorder must remain non-null", resolved.panelBorder)
                    } else {
                        assertNull("${pack.key} panelBorder must be null when borderWidth is 0.dp", resolved.panelBorder)
                    }
                }
            }
        }
    }

    @Test
    fun panelSurfaceAndDropdownMenuInheritNullBorderForTonalPack() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.M3_EXPRESSIVE
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val resolved = LookResolver.resolve(pack, cs, extra)

        val panelStyle = resolveThemedSurfaceStyle(
            look = resolved,
            colorScheme = cs,
            role = ThemedSurfaceRole.PANEL,
        )
        assertNull("ThemedSurface(PANEL) must be borderless for M3_EXPRESSIVE", panelStyle.border)

        val dropdownStyle = resolveThemedDropdownContainerStyle(resolved)
        assertNull("ThemedDropdownMenu must be borderless for M3_EXPRESSIVE", dropdownStyle.border)
    }

    @Test
    fun modalChromeTokensOmitBorderForTonalAndPreserveNonBeveledNonTonalPacks() {
        val palette = Palettes.ALL.first()
        val typography = Typography()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val tokens = modalChromeTokens(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )

            val expectNullBorder = pack.navChrome == NavChrome.WINAMP_CLASSIC ||
                pack.navChrome == NavChrome.WIN95_CLASSIC ||
                pack.navChrome == NavChrome.STARGATE_COMMAND ||
                LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED ||
                LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.GLOSS ||
                pack.look.card == CardStyle.TONAL

            if (expectNullBorder) {
                assertNull("${pack.key} modal border must be null", tokens.border)
            } else {
                assertNotNull("${pack.key} modal border must be preserved", tokens.border)
            }
        }
    }

    @Test
    fun segmentedSubViewBarOmitsFallbackBorderForTonalAndPreservesNonTonalFillPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val border = resolveSegmentedSubViewBarBorder(resolved)

            when (pack.look.seg) {
                SegStyle.FILL -> {
                    if (pack.look.card == CardStyle.TONAL || resolved.usesRetroBevelChrome()) {
                        assertNull("${pack.key} SegStyle.FILL must omit flat border for TONAL/retro-bevel", border)
                    } else {
                        assertNotNull("${pack.key} non-tonal SegStyle.FILL must keep border", border)
                    }
                }

                SegStyle.PIVOT, SegStyle.TEXT -> {
                    assertNull("${pack.key} ${pack.look.seg} must remain borderless", border)
                }
            }
        }
    }

    @Test
    fun toolChromePanelStyleUsesNullBorderAndNoDividerForTonal() {
        val palette = Palettes.ALL.first()
        val typography = Typography()
        val pack = LayoutPacks.M3_EXPRESSIVE
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val resolved = LookResolver.resolve(pack, cs, extra)
        val style = panelChromeStyle(
            pack = pack,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = typography,
            extra = extra,
            resolvedLook = resolved,
        )

        assertNull("M3_EXPRESSIVE floating tool panel must be borderless", style.border)
        assertEquals(
            "M3_EXPRESSIVE floating tool panel must omit header divider",
            PanelDividerStyle.NONE,
            style.divider,
        )
    }

    @Test
    fun worldChatBarIsBorderlessUnfocusedPreservesFocusBorderAndAppliesTonalElevationForM3Expressive() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)

            val unfocusedBorder = resolveWorldChatBarBorder(pack, resolved, inputFocused = false)
            val focusedBorder = resolveWorldChatBarBorder(pack, resolved, inputFocused = true)
            val unfocusedSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = pack.navChrome,
                look = resolved,
                inputFocused = false,
                glassEnabled = true,
            )
            val focusedSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = pack.navChrome,
                look = resolved,
                inputFocused = true,
                glassEnabled = true,
            )
            val tonalElevation = resolveWorldChatBarTonalElevation(pack, resolved)
            val toastBorder = resolveNearbyChatToastBorder(pack, resolved, borderAlpha = 0.55f)
            val shellChromeTonalElevation = resolveShellChromeElevation(resolved.shadowPolicy, resolved.cardTonalElevation)
            val shellChromeShadowElevation = resolveShellChromeElevation(resolved.shadowPolicy, resolved.cardElevation)

            if (pack.navChrome == NavChrome.M3_EXPRESSIVE) {
                assertNull("M3_EXPRESSIVE WorldChatBar must be borderless when unfocused", unfocusedBorder)
                assertNotNull("M3_EXPRESSIVE WorldChatBar must preserve focus border when focused", focusedBorder)
                assertNull("M3_EXPRESSIVE WorldChatBar surface config must be borderless when unfocused", unfocusedSurface.border)
                assertNotNull("M3_EXPRESSIVE WorldChatBar surface config must preserve focus border when focused", focusedSurface.border)
                assertEquals(
                    "M3_EXPRESSIVE WorldChatBar must apply 0.dp tonalElevation to avoid double-tinting",
                    0.dp,
                    tonalElevation,
                )
                assertEquals(
                    "M3_EXPRESSIVE shell chrome tonalElevation must resolve to 0.dp",
                    0.dp,
                    shellChromeTonalElevation,
                )
                assertEquals(
                    "M3_EXPRESSIVE shell chrome shadowElevation must preserve cardElevation",
                    resolved.cardElevation,
                    shellChromeShadowElevation,
                )
                assertTrue("M3_EXPRESSIVE cardElevation must be positive", resolved.cardElevation > 0.dp)
                assertNull("M3_EXPRESSIVE NearbyChatOverlayStrip toast pills must be borderless", toastBorder)
            } else {
                if (pack.navChrome == NavChrome.STARGATE_COMMAND) {
                    assertNull(
                        "STARGATE_COMMAND WorldChatBar unfocused border must be null (framed by stargateTacticalFrame)",
                        unfocusedBorder,
                    )
                    assertNull(
                        "STARGATE_COMMAND WorldChatBar focused border must be null (framed by stargateTacticalFrame)",
                        focusedBorder,
                    )
                    assertNull(
                        "STARGATE_COMMAND NearbyChatOverlayStrip toast pills must be borderless (framed by stargateTacticalFrame)",
                        toastBorder,
                    )
                } else {
                    assertNotNull("${pack.key} WorldChatBar unfocused border must be preserved", unfocusedBorder)
                    assertNotNull("${pack.key} WorldChatBar focused border must be preserved", focusedBorder)
                    assertNotNull("${pack.key} NearbyChatOverlayStrip toast pill border must be preserved", toastBorder)
                }
                val expectedTonal = if (
                    pack.navChrome == NavChrome.BOTTOM_DOCK ||
                    pack.navChrome == NavChrome.SKEUOMORPH
                ) {
                    resolved.cardTonalElevation
                } else {
                    0.dp
                }
                assertEquals("${pack.key} WorldChatBar tonalElevation", expectedTonal, tonalElevation)
            }
        }
    }
}
