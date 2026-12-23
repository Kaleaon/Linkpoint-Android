package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MetallicVariant
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.SettingsThemeStyle
import app.linkpoint.viewer.ui.resolveFeaturedComboChipShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArtDecoChromeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveArtDecoMetallicStyleReadsPaletteDecoGoldAndDegradesForAccessibility() {
        val decoPalette = Palettes.byKey("deco")
        val metallic = decoPalette.effects?.metallic
        assertNotNull("paletteDeco must define MetallicEffect", metallic)
        val fallbackAccent = Color(0xFFE8BD38)

        val standard = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = false,
            highContrast = false,
        )
        assertTrue("Standard mode must use metallic gold gradient", standard.useGradient)
        assertEquals(MetallicVariant.GOLD, standard.variant)
        assertEquals(Color(0xFFD4AF37), standard.solidColor)
        assertTrue("Expected multi-stop metallic gradient", standard.gradientStops.size >= 4)
        assertTrue("Expected highlight stop #FFD700", Color(0xFFFFD700) in standard.gradientStops)
        assertTrue("Expected shadow stop #B8860B", Color(0xFFB8860B) in standard.gradientStops)
        assertTrue("Expected shimmer stop #FFF8DC", Color(0xFFFFF8DC) in standard.gradientStops)

        val reduced = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = true,
            highContrast = false,
        )
        assertFalse("Reduced motion must degrade gradient to solid accent gold", reduced.useGradient)
        assertEquals(Color(0xFFD4AF37), reduced.solidColor)
        assertEquals(listOf(Color(0xFFD4AF37)), reduced.gradientStops)

        val highContrast = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = false,
            highContrast = true,
        )
        assertFalse("High contrast must degrade gradient to solid accent gold", highContrast.useGradient)
        assertEquals(Color(0xFFD4AF37), highContrast.solidColor)
        assertEquals(listOf(Color(0xFFD4AF37)), highContrast.gradientStops)

        val noMetallic = resolveArtDecoMetallicStyle(
            metallic = null,
            fallbackAccent = fallbackAccent,
            reducedMotion = false,
            highContrast = false,
        )
        assertFalse(noMetallic.useGradient)
        assertNull(noMetallic.variant)
        assertEquals(fallbackAccent, noMetallic.solidColor)

        val inactiveAccent = Color(0xFF8C7D5A)
        val unfocused = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = inactiveAccent,
            reducedMotion = false,
            highContrast = false,
            isFocused = false,
        )
        assertFalse("Unfocused Art Deco chrome must disable metallic gradient", unfocused.useGradient)
        assertNull("Unfocused Art Deco chrome must clear metallic variant", unfocused.variant)
        assertEquals(0f, unfocused.intensity, 0.0001f)
        assertEquals(inactiveAccent, unfocused.solidColor)
        assertEquals(listOf(inactiveAccent), unfocused.gradientStops)
        assertEquals(inactiveAccent.copy(alpha = 0.55f), unfocused.subtleColor)

        val unfocusedHighContrast = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = inactiveAccent,
            reducedMotion = false,
            highContrast = true,
            isFocused = false,
        )
        assertFalse(unfocusedHighContrast.useGradient)
        assertNull(unfocusedHighContrast.variant)
        assertEquals(0f, unfocusedHighContrast.intensity, 0.0001f)
        assertEquals(inactiveAccent, unfocusedHighContrast.solidColor)
        assertEquals(
            "High contrast must keep full solidColor opacity on the unfocused outer hairline",
            inactiveAccent,
            unfocusedHighContrast.subtleColor,
        )
        assertEquals(
            "High contrast must keep full solidColor opacity on the focused outer hairline",
            Color(0xFFD4AF37),
            highContrast.subtleColor,
        )
    }

    @Test
    fun artDecoFeaturedComboSelectsRuleRailAndDecoAndRendersSteppedPreviewChrome() {
        assertEquals(
            PreviewCardChrome.ART_DECO_STEPPED,
            LookResolver.previewCardChromeFor(LayoutPacks.RULE_RAIL),
        )
        assertEquals(
            PreviewCardChrome.SWISS_HAIRLINE,
            LookResolver.previewCardChromeFor(LayoutPacks.SWISS),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        app.host.setPalette("ink")

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsState()
            val layoutKey by app.host.layout.collectAsState()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("featured_combo_art_deco_gold")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(LayoutPacks.RULE_RAIL.key, app.host.layout.value)
        assertEquals("deco", app.host.palette.value)

        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertExists()
    }

    @Test
    fun artDecoSteppedFrameAndRuleHeaderDividerRenderWithoutClipping() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .artDecoSteppedFrame()
                        .padding(12.dp)
                        .testTag("art_deco_stepped_container"),
                ) {
                    ArtDecoRuleHeaderDivider(
                        modifier = Modifier.testTag("art_deco_rule_header_divider"),
                    )
                    Text("Art Deco Header")
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("art_deco_stepped_container").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_rule_header_divider").assertIsDisplayed()
    }

    @Test
    fun artDecoToolPanelClearsDiamondFromSemanticsAndRendersSteppedRuleDivider() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                ThemedToolPanel(
                    title = "Inventory",
                    onClose = {},
                ) {
                    Text("Art Deco Panel Body")
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("INVENTORY").assertIsDisplayed()
        val _ = composeRule.onAllNodes(hasText("◆", substring = true), useUnmergedTree = false)
            .assertCountEquals(0)
        val _ = composeRule.onAllNodes(hasText("◆", substring = true), useUnmergedTree = true)
            .assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("panel_art_deco_rule_divider")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)
    }

    @Test
    fun artDecoFeaturedComboChipUsesRectangleShapeUnderRoundedActiveLayouts() {
        val artDecoCombo = LayoutPacks.FEATURED_COMBOS.first { it.id == "art_deco_gold" }
        val artDecoLayout = LayoutPacks.byKey(artDecoCombo.layoutKey)

        for (roundedActiveLayout in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.M3_EXPRESSIVE)) {
            assertEquals(
                "Art Deco stepped chip must resolve RectangleShape even when ${roundedActiveLayout.key} is active",
                RectangleShape,
                resolveFeaturedComboChipShape(
                    activeLayout = roundedActiveLayout,
                    comboLayout = artDecoLayout,
                ),
            )
            assertEquals(
                "Stepped chip must guard against non-zero cornerSmall on stepped packs",
                RectangleShape,
                resolveFeaturedComboChipShape(
                    activeLayout = roundedActiveLayout,
                    comboLayout = artDecoLayout.copy(cornerSmall = 12.dp),
                ),
            )
            assertEquals(
                "Non-stepped featured chips must keep the active layout button shape",
                SettingsThemeStyle.buttonShape(roundedActiveLayout),
                resolveFeaturedComboChipShape(
                    activeLayout = roundedActiveLayout,
                    comboLayout = LayoutPacks.TERMINAL,
                ),
            )
        }
    }

    @Test
    fun artDecoFeaturedComboChipRendersWithTouchTargetUnderLiquidGlassAndSelectsRuleRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setLayout(LayoutPacks.LIQUID_GLASS.key)
        app.host.setPalette("liquid_glass")

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsState()
            val layoutKey by app.host.layout.collectAsState()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("featured_combo_art_deco_gold")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(LayoutPacks.RULE_RAIL.key, app.host.layout.value)
        assertEquals("deco", app.host.palette.value)
    }

    @Test
    fun artDecoResolvesSquareStatusDotAndHudIndicatorShapesWhileRoundedPacksStayCircular() {
        val decoPalette = Palettes.byKey("deco")
        val artDecoLook = LookResolver.resolve(
            layout = LayoutPacks.RULE_RAIL,
            colorScheme = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL),
            extra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL),
        )
        assertEquals(RectangleShape, artDecoLook.statusDotShape)
        assertEquals(RectangleShape, artDecoLook.hudStatusIndicatorShape)

        val liquidGlassPalette = Palettes.byKey("liquid_glass")
        val liquidGlassLook = LookResolver.resolve(
            layout = LayoutPacks.LIQUID_GLASS,
            colorScheme = buildLinkpointColorScheme(liquidGlassPalette, LayoutPacks.LIQUID_GLASS),
            extra = buildLinkpointExtraColors(liquidGlassPalette, LayoutPacks.LIQUID_GLASS),
        )
        assertEquals(CircleShape, liquidGlassLook.statusDotShape)
        assertEquals(CircleShape, liquidGlassLook.hudStatusIndicatorShape)

        for (pack in LayoutPacks.ALL) {
            val resolved = LookResolver.resolve(
                layout = pack,
                colorScheme = buildLinkpointColorScheme(decoPalette, pack),
                extra = buildLinkpointExtraColors(decoPalette, pack),
            )
            val expected = if (pack.cornerProfile == CornerProfile.SHARP) RectangleShape else CircleShape
            assertEquals(
                "Pack ${pack.key} statusDotShape must follow CornerProfile.SHARP",
                expected,
                resolved.statusDotShape,
            )
            val expectedHudShape = when {
                LookResolver.usesWireframeHudChrome(pack) || pack.look.card == CardStyle.CHAMFER -> resolved.badgeShape
                pack.look.card == CardStyle.RULE -> resolved.statusDotShape
                else -> CircleShape
            }
            assertEquals(
                "Pack ${pack.key} hudStatusIndicatorShape must match wireframe/chamfer badgeShape, rule statusDotShape, or CircleShape",
                expectedHudShape,
                resolved.hudStatusIndicatorShape,
            )
        }
    }
}
