package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.LoginCardShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CardStyleRuleHairlineComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedCardInSwissGridUses2dpHorizontalPaddingAndPreservesExplicitOverride() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                ThemedCard(
                    modifier = Modifier
                        .width(200.dp)
                        .testTag("swiss_default_card"),
                ) {
                    Text(
                        text = "Swiss Grid Body",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_default_card_text"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("swiss_default_card").getUnclippedBoundsInRoot()
        val textBounds = composeRule.onNodeWithTag("swiss_default_card_text").getUnclippedBoundsInRoot()
        val horizontalInsetStart = textBounds.left - cardBounds.left
        val horizontalInsetEnd = cardBounds.right - textBounds.right

        assertEquals(2f, horizontalInsetStart.value, 1f)
        assertEquals(2f, horizontalInsetEnd.value, 1f)
    }

    @Test
    fun themedCardInSwissGridRespectsExplicitContentPadding() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                ThemedCard(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .width(200.dp)
                        .testTag("swiss_explicit_card"),
                ) {
                    Text(
                        text = "Explicit Padding",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_explicit_card_text"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("swiss_explicit_card").getUnclippedBoundsInRoot()
        val textBounds = composeRule.onNodeWithTag("swiss_explicit_card_text").getUnclippedBoundsInRoot()
        val horizontalInsetStart = textBounds.left - cardBounds.left
        val horizontalInsetEnd = cardBounds.right - textBounds.right

        assertEquals(14f, horizontalInsetStart.value, 1f)
        assertEquals(14f, horizontalInsetEnd.value, 1f)
    }

    @Test
    fun loginCardShellInSwissGridRendersHorizontalTopHairlineRuleAboveForm() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val look = LocalLinkpointLook.current
                LoginCardShell(
                    layout = LayoutPacks.SWISS,
                    look = look,
                    glassEnabled = false,
                    modifier = Modifier
                        .width(300.dp)
                        .testTag("swiss_login_shell"),
                ) {
                    Text(
                        text = "Login Form Field",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_login_form_field"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val ruleNode = composeRule.onNodeWithTag("login_card_shell_top_rule")
        val _ = ruleNode.assertIsDisplayed()
        val _ = ruleNode.assertWidthIsEqualTo(300.dp)
        val _ = ruleNode.assertHeightIsEqualTo(1.dp)

        val ruleBounds = ruleNode.getUnclippedBoundsInRoot()
        val formBounds = composeRule.onNodeWithTag("swiss_login_form_field").getUnclippedBoundsInRoot()
        assertTrue(
            "Top hairline rule must sit above the login form content",
            ruleBounds.bottom <= formBounds.top,
        )
        assertTrue(
            "Form content must align near left edge (2dp) rather than offset by a 3dp+12dp left bar",
            (formBounds.left - ruleBounds.left).value <= 4f,
        )
    }

    @Test
    fun appearancePickerLivePreviewInSwissGridRendersHorizontalTopHairlineRule() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setLayout(LayoutPacks.SWISS.key)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val cardNode = composeRule.onNodeWithTag("appearance_live_preview_card")
        val ruleNode = composeRule.onNodeWithTag("appearance_live_preview_top_rule")
        val _ = cardNode.assertIsDisplayed()
        val _ = ruleNode.assertIsDisplayed()

        val cardBounds = cardNode.getUnclippedBoundsInRoot()
        val ruleBounds = ruleNode.getUnclippedBoundsInRoot()
        assertEquals(1f, ruleBounds.height.value, 0.5f)
        assertEquals(cardBounds.width.value, ruleBounds.width.value, 1f)
        assertEquals(cardBounds.top.value, ruleBounds.top.value, 1f)
    }

    @Test
    fun themedSurfaceCardInSwissGridRoutesBorderColorToTopHairlineWithoutBoxBorder() {
        var cardStyleBorder: BorderStroke? = BorderStroke(1.dp, Color.Magenta)
        var cardPolicyBorder: BorderStroke? = BorderStroke(1.dp, Color.Magenta)
        var cardRuleStyle: ThemedCardRuleStyle? = null
        var tilePolicyBorder: BorderStroke? = null
        var expectedTileStroke: BorderStroke? = null
        var expectedRuleTint = Color.Unspecified
        var contrastBg = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val semanticTint = cs.error
                contrastBg = look.cardContrastSurface
                expectedRuleTint = ColorContrast.ensureMinContrast(
                    semanticTint,
                    contrastBg,
                    ColorContrast.WCAG_AA_CHROME,
                )
                expectedTileStroke = look.borderStroke(semanticTint)

                val (cardStyle, cardPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    borderColor = semanticTint,
                    useDefaultBorder = true,
                )
                cardStyleBorder = cardStyle.border
                cardPolicyBorder = cardPolicy.surfaceBorder
                cardRuleStyle = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = semanticTint,
                    containerColor = cardStyle.containerColor,
                    colorScheme = cs,
                )

                val (_, tilePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.TILE,
                    borderColor = semanticTint,
                    useDefaultBorder = true,
                )
                tilePolicyBorder = tilePolicy.surfaceBorder

                Column {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        borderColor = semanticTint,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_surface_tinted_card"),
                    ) {
                        Text("Tinted Swiss Card")
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        borderColor = semanticTint,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_surface_tinted_tile"),
                    ) {
                        Text("Tinted Swiss Tile")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("swiss_surface_tinted_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_surface_tinted_tile").assertIsDisplayed()

        val resolvedCardRule = requireNotNull(cardRuleStyle)
        assertNull("Swiss Grid CARD ThemedSurface must omit 4-sided style border for borderColor", cardStyleBorder)
        assertNull("Swiss Grid CARD ThemedSurface must omit 4-sided surfaceBorder for borderColor", cardPolicyBorder)
        assertEquals(1.dp, resolvedCardRule.topRuleWidth)
        assertEquals(0.dp, resolvedCardRule.bottomRuleWidth)
        assertEquals(expectedRuleTint, resolvedCardRule.ruleColor)
        assertTrue(
            "Tinted hairline must meet WCAG AA non-text contrast (>= 3.0:1)",
            ColorContrast.contrastRatio(resolvedCardRule.ruleColor, contrastBg) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertEquals("Non-CARD TILE role must preserve 4-sided borderColor stroke", expectedTileStroke, tilePolicyBorder)
    }

    @Test
    fun themedCardInSwissGridRoutesBorderColorToTopHairlineAndPrioritizesAccentBarColor() {
        var borderColorPolicyBorder: BorderStroke? = BorderStroke(1.dp, Color.Magenta)
        var borderColorRule: ThemedCardRuleStyle? = null
        var accentAndBorderRule: ThemedCardRuleStyle? = null
        var expectedBorderTint = Color.Unspecified
        var expectedAccentTint = Color.Unspecified
        var contrastBg = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                contrastBg = look.cardContrastSurface
                expectedBorderTint = ColorContrast.ensureMinContrast(
                    cs.error,
                    contrastBg,
                    ColorContrast.WCAG_AA_CHROME,
                )
                expectedAccentTint = ColorContrast.ensureMinContrast(
                    cs.primary,
                    contrastBg,
                    ColorContrast.WCAG_AA_CHROME,
                )

                val policy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    borderColor = cs.error,
                    useDefaultBorder = true,
                )
                borderColorPolicyBorder = policy.surfaceBorder
                borderColorRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = null,
                    containerColor = look.cardSurface,
                    colorScheme = cs,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = cs.error,
                )
                accentAndBorderRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = cs.primary,
                    containerColor = look.cardSurface,
                    colorScheme = cs,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = cs.error,
                )

                Column {
                    ThemedCard(
                        borderColor = cs.error,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_card_border_color"),
                    ) {
                        Text("Border-tinted ThemedCard")
                    }
                    ThemedCard(
                        accentBarColor = cs.primary,
                        borderColor = cs.error,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_card_accent_and_border_color"),
                    ) {
                        Text("Accent + border ThemedCard")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("swiss_card_border_color").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_card_accent_and_border_color").assertIsDisplayed()

        val resolvedBorderColorRule = requireNotNull(borderColorRule)
        val resolvedAccentAndBorderRule = requireNotNull(accentAndBorderRule)
        assertNull("Swiss Grid ThemedCard must omit 4-sided surfaceBorder for borderColor", borderColorPolicyBorder)
        assertEquals(1.dp, resolvedBorderColorRule.topRuleWidth)
        assertEquals(0.dp, resolvedBorderColorRule.bottomRuleWidth)
        assertEquals(expectedBorderTint, resolvedBorderColorRule.ruleColor)
        assertTrue(
            "Border-tinted ThemedCard hairline must meet WCAG AA non-text contrast (>= 3.0:1)",
            ColorContrast.contrastRatio(resolvedBorderColorRule.ruleColor, contrastBg) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertEquals(1.dp, resolvedAccentAndBorderRule.topRuleWidth)
        assertEquals(expectedAccentTint, resolvedAccentAndBorderRule.ruleColor)
    }

    @Test
    fun themedSurfaceAndThemedCardInSwissGridSuppressHairlinesForExplicitBorderAndOptOut() {
        var explicitSurfaceBorder: BorderStroke? = null
        var explicitSurfaceRule: ThemedCardRuleStyle? = null
        var optOutSurfaceBorder: BorderStroke? = BorderStroke(1.dp, Color.Magenta)
        var optOutSurfaceRule: ThemedCardRuleStyle? = null

        var explicitCardBorder: BorderStroke? = null
        var explicitCardRule: ThemedCardRuleStyle? = null
        var optOutCardBorder: BorderStroke? = BorderStroke(1.dp, Color.Magenta)
        var optOutCardRule: ThemedCardRuleStyle? = null
        var expectedExplicitBorder: BorderStroke? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val explicit = BorderStroke(2.dp, cs.primary)
                expectedExplicitBorder = explicit

                val (_, expSurfPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    border = explicit,
                    useDefaultBorder = true,
                )
                explicitSurfaceBorder = expSurfPolicy.surfaceBorder
                explicitSurfaceRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = explicit,
                    borderColor = null,
                    colorScheme = cs,
                )

                val (_, optOutSurfPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    border = null,
                    borderColor = null,
                    useDefaultBorder = false,
                )
                optOutSurfaceBorder = optOutSurfPolicy.surfaceBorder
                optOutSurfaceRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = false,
                    border = null,
                    borderColor = null,
                    colorScheme = cs,
                )

                val expCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    border = explicit,
                    useDefaultBorder = true,
                )
                explicitCardBorder = expCardPolicy.surfaceBorder
                explicitCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = cs.error,
                    colorScheme = cs,
                    useDefaultBorder = true,
                    border = explicit,
                    borderColor = cs.error,
                )

                val optOutCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    border = null,
                    borderColor = null,
                    useDefaultBorder = false,
                )
                optOutCardBorder = optOutCardPolicy.surfaceBorder
                optOutCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = cs.error,
                    colorScheme = cs,
                    useDefaultBorder = false,
                    border = null,
                    borderColor = cs.error,
                )

                Column {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        border = explicit,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_surface_explicit_border"),
                    ) {
                        Text("Explicit border surface")
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        useDefaultBorder = false,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_surface_opt_out"),
                    ) {
                        Text("Opt-out border surface")
                    }
                    ThemedCard(
                        border = explicit,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_card_explicit_border"),
                    ) {
                        Text("Explicit border card")
                    }
                    ThemedCard(
                        useDefaultBorder = false,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_card_opt_out"),
                    ) {
                        Text("Opt-out border card")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("swiss_surface_explicit_border").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_surface_opt_out").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_card_explicit_border").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_card_opt_out").assertIsDisplayed()

        val resolvedExplicitSurfaceRule = requireNotNull(explicitSurfaceRule)
        val resolvedOptOutSurfaceRule = requireNotNull(optOutSurfaceRule)
        val resolvedExplicitCardRule = requireNotNull(explicitCardRule)
        val resolvedOptOutCardRule = requireNotNull(optOutCardRule)

        assertEquals(expectedExplicitBorder, explicitSurfaceBorder)
        assertEquals(0.dp, resolvedExplicitSurfaceRule.topRuleWidth)
        assertEquals(0.dp, resolvedExplicitSurfaceRule.bottomRuleWidth)
        assertEquals(Color.Transparent, resolvedExplicitSurfaceRule.ruleColor)

        assertNull(optOutSurfaceBorder)
        assertEquals(0.dp, resolvedOptOutSurfaceRule.topRuleWidth)
        assertEquals(0.dp, resolvedOptOutSurfaceRule.bottomRuleWidth)
        assertEquals(Color.Transparent, resolvedOptOutSurfaceRule.ruleColor)

        assertEquals(expectedExplicitBorder, explicitCardBorder)
        assertEquals(0.dp, resolvedExplicitCardRule.topRuleWidth)
        assertEquals(0.dp, resolvedExplicitCardRule.bottomRuleWidth)
        assertEquals(Color.Transparent, resolvedExplicitCardRule.ruleColor)

        assertNull(optOutCardBorder)
        assertEquals(0.dp, resolvedOptOutCardRule.topRuleWidth)
        assertEquals(0.dp, resolvedOptOutCardRule.bottomRuleWidth)
        assertEquals(Color.Transparent, resolvedOptOutCardRule.ruleColor)
    }
}
