package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ThemedSurfaceTopRuleSuppressionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun resolveLook(pack: LayoutPack, highContrast: Boolean = false) = Palettes.ALL.first().let { palette ->
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
        val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
        Triple(cs, LookResolver.resolve(pack, cs, extra, highContrast = highContrast), palette)
    }

    @Test
    fun swissTopRuleSuppressionZeroesTopRuleWidthWhileDefaultKeepsTopRule() {
        for (highContrast in listOf(false, true)) {
            val (cs, look, _) = resolveLook(LayoutPacks.SWISS, highContrast = highContrast)
            assertEquals(CardStyle.RULE, look.look.card)

            val defaultRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = null,
                borderColor = null,
                containerColor = cs.surfaceContainerLow,
                colorScheme = cs,
            )
            assertTrue(
                "Expected non-zero default top rule width for SWISS (hc=$highContrast)",
                defaultRule.topRuleWidth > 0.dp,
            )

            val suppressedRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = null,
                borderColor = null,
                containerColor = cs.surfaceContainerLow,
                colorScheme = cs,
                suppressTopRule = true,
            )
            assertEquals(0.dp, suppressedRule.topRuleWidth)
            assertEquals(look.cardBottomRuleWidth, suppressedRule.bottomRuleWidth)
            assertEquals(Color.Transparent, suppressedRule.ruleColor)
        }
    }

    @Test
    fun suppressTopRulePreservesBottomRuleWidthWhenPresent() {
        val (pressCs, pressLook, _) = resolveLook(LayoutPacks.PRESS)
        assertTrue("Press must define a bottom rule", pressLook.cardBottomRuleWidth > 0.dp)

        val pressSuppressed = resolveThemedSurfaceRuleStyle(
            look = pressLook,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = null,
            containerColor = pressCs.surfaceContainerLow,
            colorScheme = pressCs,
            suppressTopRule = true,
        )
        assertEquals(0.dp, pressSuppressed.topRuleWidth)
        assertEquals(pressLook.cardBottomRuleWidth, pressSuppressed.bottomRuleWidth)
        assertTrue(pressSuppressed.ruleColor != Color.Transparent)

        val (swissCs, swissLook, _) = resolveLook(LayoutPacks.SWISS)
        val dualRuleLook = swissLook.copy(
            cardTopRuleWidth = 1.dp,
            cardBottomRuleWidth = 2.dp,
        )
        val dualSuppressed = resolveThemedSurfaceRuleStyle(
            look = dualRuleLook,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = null,
            containerColor = swissCs.surfaceContainerLow,
            colorScheme = swissCs,
            suppressTopRule = true,
        )
        assertEquals(0.dp, dualSuppressed.topRuleWidth)
        assertEquals(2.dp, dualSuppressed.bottomRuleWidth)
        assertTrue(dualSuppressed.ruleColor != Color.Transparent)
    }

    @Test
    fun nonRulePacksKeepDefaultSurfaceBordersIntactWhenTopRuleSuppressed() {
        val nonRulePacks = listOf(
            LayoutPacks.CYBERPUNK,
            LayoutPacks.BRUTALIST,
            LayoutPacks.LIQUID_GLASS,
        )
        for (pack in nonRulePacks) {
            val (cs, look, _) = resolveLook(pack)
            val (_, policy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.surfaceContainerLow,
                contentColor = cs.onSurface,
                border = null,
                useDefaultBorder = true,
                allowSurfaceTreatment = true,
            )
            assertNotNull(
                "Expected ${pack.key} to retain its surface border via resolveThemedSurfacePolicy",
                policy.surfaceBorder,
            )

            val ruleStyle = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = null,
                borderColor = null,
                containerColor = cs.surfaceContainerLow,
                colorScheme = cs,
                suppressTopRule = true,
            )
            assertEquals(0.dp, ruleStyle.topRuleWidth)
            assertEquals(0.dp, ruleStyle.bottomRuleWidth)
        }
    }
}
