package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HairlineChipTabTokensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveHairlineChipTabTokensScalesUnderlineWidthInHighContrast() {
        val palette = Palettes.byKey("material_design_light")
        val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, stdScheme, highContrast = false)
        val stdLook = LookResolver.resolve(
            layout = LayoutPacks.SWISS,
            colorScheme = stdScheme,
            extra = stdExtra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = false,
        )

        val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, hcScheme, highContrast = true)
        val hcLook = LookResolver.resolve(
            layout = LayoutPacks.SWISS,
            colorScheme = hcScheme,
            extra = hcExtra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = true,
        )

        val stdTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = true,
            look = stdLook,
            colorScheme = stdScheme,
        )
        assertEquals(2.dp, stdTokens.underlineWidth)
        assertNotNull(stdTokens.underlineColor)

        val hcViaLookTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = true,
            look = hcLook,
            colorScheme = hcScheme,
        )
        assertEquals(3.dp, hcViaLookTokens.underlineWidth)
        assertNotNull(hcViaLookTokens.underlineColor)

        val hcViaParamTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = true,
            look = stdLook,
            colorScheme = stdScheme,
            highContrast = true,
        )
        assertEquals(3.dp, hcViaParamTokens.underlineWidth)

        val hcViaBothTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = true,
            look = hcLook,
            colorScheme = hcScheme,
            highContrast = true,
        )
        assertEquals(3.dp, hcViaBothTokens.underlineWidth)

        val unselectedTokens = resolveHairlineChipTabTokens(
            selected = false,
            enabled = true,
            look = hcLook,
            colorScheme = hcScheme,
        )
        assertNull(unselectedTokens.underlineColor)
        assertEquals(3.dp, unselectedTokens.underlineWidth)
    }

    @Test
    fun resolveHairlineChipTabTokensForwardsCustomAccentAndPreservesDefaultFallback() {
        val palette = Palettes.byKey("material_design_light")
        val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, stdScheme, highContrast = false)
        val stdLook = LookResolver.resolve(
            layout = LayoutPacks.SWISS,
            colorScheme = stdScheme,
            extra = stdExtra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = false,
        )
        val customAccent = Color(0xFFD93025)

        val defaultAccentTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = true,
            look = stdLook,
            colorScheme = stdScheme,
            highContrast = false,
            accent = stdScheme.primary.takeIf { it != stdScheme.primary },
        )
        assertEquals(stdLook.chipActiveContainer, defaultAccentTokens.underlineColor)
        assertEquals(2.dp, defaultAccentTokens.underlineWidth)

        val customAccentStdTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = true,
            look = stdLook,
            colorScheme = stdScheme,
            highContrast = false,
            accent = customAccent.takeIf { it != stdScheme.primary },
        )
        assertEquals(customAccent, customAccentStdTokens.underlineColor)
        assertEquals(2.dp, customAccentStdTokens.underlineWidth)

        val customAccentHcTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = true,
            look = stdLook,
            colorScheme = stdScheme,
            highContrast = true,
            accent = customAccent.takeIf { it != stdScheme.primary },
        )
        assertEquals(customAccent, customAccentHcTokens.underlineColor)
        assertEquals(3.dp, customAccentHcTokens.underlineWidth)

        val disabledCustomAccentTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = false,
            look = stdLook,
            colorScheme = stdScheme,
            highContrast = true,
            accent = customAccent.takeIf { it != stdScheme.primary },
        )
        assertEquals(3.dp, disabledCustomAccentTokens.underlineWidth)
        assertTrue(disabledCustomAccentTokens.underlineColor != customAccent)
    }

    @Test
    fun directConstructorDefaultsUnderlineWidthTo2dp() {
        val tokens = HairlineChipTabTokens(
            containerColor = Color.Transparent,
            contentColor = Color.Black,
            underlineColor = Color.Red,
            shape = RectangleShape,
        )
        assertEquals(2.dp, tokens.underlineWidth)
    }

    @Test
    fun hairlineRoutingGatesToNonToggleableTabsInChipDisabledPacks() {
        assertTrue(
            shouldRouteThemedChipToHairlineTab(
                chipsEnabled = false,
                role = Role.Tab,
                checked = null,
            ),
        )
        assertFalse(
            shouldRouteThemedChipToHairlineTab(
                chipsEnabled = true,
                role = Role.Tab,
                checked = null,
            ),
        )
        assertFalse(
            shouldRouteThemedChipToHairlineTab(
                chipsEnabled = false,
                role = Role.Tab,
                checked = true,
            ),
        )
        assertFalse(
            shouldRouteThemedChipToHairlineTab(
                chipsEnabled = false,
                role = Role.Tab,
                checked = false,
            ),
        )
        for (nonTabRole in listOf(null, Role.Button, Role.Checkbox, Role.Switch, Role.RadioButton)) {
            assertFalse(
                "Expected role=$nonTabRole to stay on framed FilterChip/AssistChip path",
                shouldRouteThemedChipToHairlineTab(
                    chipsEnabled = false,
                    role = nonTabRole,
                    checked = null,
                ),
            )
            assertFalse(
                "Expected checked role=$nonTabRole to stay on framed FilterChip path",
                shouldRouteThemedChipToHairlineTab(
                    chipsEnabled = false,
                    role = nonTabRole,
                    checked = true,
                ),
            )
        }
    }
}
