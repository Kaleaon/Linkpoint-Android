package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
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
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.LoginCardShell
import app.linkpoint.viewer.ui.NotificationAlertSeverity
import app.linkpoint.viewer.ui.resolveChatTranscriptRowSurfaceStyle
import app.linkpoint.viewer.ui.resolveEffectiveTranscriptBodyColor
import app.linkpoint.viewer.ui.resolveNotificationCardSurfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    fun themedSurfaceAndThemedCardInRuleLayoutsRouteSolidBorderAndRespectOptOutAndGradientBrushes() {
        val rulePacks = listOf(LayoutPacks.SWISS, LayoutPacks.byKey("art_deco"))
        for (pack in rulePacks) {
            val palette = Palettes.byKey("ink")
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val solidBorder = BorderStroke(2.dp, cs.primary)
            val gradientBorder = BorderStroke(2.dp, Brush.linearGradient(listOf(cs.primary, cs.secondary)))
            val expectedPrimaryTint = ColorContrast.ensureMinContrast(
                cs.primary,
                look.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            val expectedAccentTint = ColorContrast.ensureMinContrast(
                cs.error,
                look.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )

            // 1. SolidColor BorderStroke routes to top hairline rule with surfaceBorder == null
            val (routedSurfaceStyle, routedSurfacePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                border = solidBorder,
                useDefaultBorder = true,
            )
            val routedSurfaceRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = solidBorder,
                borderColor = null,
                colorScheme = cs,
            )
            assertNull("${pack.key}: CARD ThemedSurface must omit style border for routed SolidColor", routedSurfaceStyle.border)
            assertNull("${pack.key}: CARD ThemedSurface must omit surfaceBorder for routed SolidColor", routedSurfacePolicy.surfaceBorder)
            assertEquals(1.dp, routedSurfaceRule.topRuleWidth)
            assertEquals(0.dp, routedSurfaceRule.bottomRuleWidth)
            assertEquals(expectedPrimaryTint, routedSurfaceRule.ruleColor)
            assertTrue(
                ColorContrast.contrastRatio(routedSurfaceRule.ruleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
            )

            val routedCardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = solidBorder,
                useDefaultBorder = true,
            )
            val routedCardRule = resolveThemedCardRuleStyle(
                look = look,
                accentBarColor = null,
                colorScheme = cs,
                useDefaultBorder = true,
                border = solidBorder,
                borderColor = null,
            )
            assertNull("${pack.key}: ThemedCard must omit surfaceBorder for routed SolidColor", routedCardPolicy.surfaceBorder)
            assertEquals(1.dp, routedCardRule.topRuleWidth)
            assertEquals(0.dp, routedCardRule.bottomRuleWidth)
            assertEquals(expectedPrimaryTint, routedCardRule.ruleColor)

            // 2. accentBarColor takes precedence over routed SolidColor BorderStroke
            val accentOverSolidRule = resolveThemedCardRuleStyle(
                look = look,
                accentBarColor = cs.error,
                colorScheme = cs,
                useDefaultBorder = true,
                border = solidBorder,
                borderColor = cs.secondary,
            )
            assertEquals(1.dp, accentOverSolidRule.topRuleWidth)
            assertEquals(0.dp, accentOverSolidRule.bottomRuleWidth)
            assertEquals(expectedAccentTint, accentOverSolidRule.ruleColor)

            // 3. Explicit opt-out (allowRuleBorderRouting = false) preserves 4-sided border and zeroes rule
            val (_, optOutRoutingSurfacePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                border = solidBorder,
                useDefaultBorder = true,
                allowRuleBorderRouting = false,
            )
            val optOutRoutingSurfaceRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = solidBorder,
                borderColor = null,
                colorScheme = cs,
                allowRuleBorderRouting = false,
            )
            assertEquals(solidBorder, optOutRoutingSurfacePolicy.surfaceBorder)
            assertEquals(0.dp, optOutRoutingSurfaceRule.topRuleWidth)
            assertEquals(Color.Transparent, optOutRoutingSurfaceRule.ruleColor)

            val optOutRoutingCardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = solidBorder,
                useDefaultBorder = true,
                allowRuleBorderRouting = false,
            )
            val optOutRoutingCardRule = resolveThemedCardRuleStyle(
                look = look,
                accentBarColor = cs.error,
                colorScheme = cs,
                useDefaultBorder = true,
                border = solidBorder,
                borderColor = cs.error,
                allowRuleBorderRouting = false,
            )
            assertEquals(solidBorder, optOutRoutingCardPolicy.surfaceBorder)
            assertEquals(0.dp, optOutRoutingCardRule.topRuleWidth)
            assertEquals(Color.Transparent, optOutRoutingCardRule.ruleColor)

            // 4. Non-SolidColor gradient Brush preserves 4-sided border and zeroes rule
            val (_, gradientSurfacePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                border = gradientBorder,
                useDefaultBorder = true,
            )
            val gradientSurfaceRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = gradientBorder,
                borderColor = null,
                colorScheme = cs,
            )
            assertEquals(gradientBorder, gradientSurfacePolicy.surfaceBorder)
            assertEquals(0.dp, gradientSurfaceRule.topRuleWidth)
            assertEquals(Color.Transparent, gradientSurfaceRule.ruleColor)

            val gradientCardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = gradientBorder,
                useDefaultBorder = true,
            )
            val gradientCardRule = resolveThemedCardRuleStyle(
                look = look,
                accentBarColor = cs.error,
                colorScheme = cs,
                useDefaultBorder = true,
                border = gradientBorder,
                borderColor = cs.error,
            )
            assertEquals(gradientBorder, gradientCardPolicy.surfaceBorder)
            assertEquals(0.dp, gradientCardRule.topRuleWidth)
            assertEquals(Color.Transparent, gradientCardRule.ruleColor)

            // 5. useDefaultBorder = false suppresses rules and keeps explicit border untouched
            val (_, noDefaultBorderSurfacePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                border = solidBorder,
                useDefaultBorder = false,
            )
            val noDefaultBorderSurfaceRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = false,
                border = solidBorder,
                borderColor = null,
                colorScheme = cs,
            )
            assertEquals(solidBorder, noDefaultBorderSurfacePolicy.surfaceBorder)
            assertEquals(0.dp, noDefaultBorderSurfaceRule.topRuleWidth)
            assertEquals(Color.Transparent, noDefaultBorderSurfaceRule.ruleColor)

            // 6. Non-CARD roles (BADGE, PANEL, TILE) preserve 4-sided SolidColor borders
            for (nonCardRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.TILE)) {
                val (_, nonCardPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = nonCardRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                )
                val nonCardRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = nonCardRole,
                    useDefaultBorder = true,
                    border = solidBorder,
                    borderColor = null,
                    colorScheme = cs,
                )
                assertEquals("${pack.key} $nonCardRole must preserve 4-sided border", solidBorder, nonCardPolicy.surfaceBorder)
                assertEquals(0.dp, nonCardRule.topRuleWidth)
            }
        }

        // Compose smoke test for routed SolidColor, opt-out, and gradient brush
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val cs = MaterialTheme.colorScheme
                val solid = BorderStroke(1.dp, cs.primary)
                val gradient = BorderStroke(1.dp, Brush.linearGradient(listOf(cs.primary, cs.secondary)))
                Column {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        border = solid,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_surface_routed_solid"),
                    ) {
                        Text("Routed solid border surface")
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        border = solid,
                        allowRuleBorderRouting = false,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_surface_opt_out_routing"),
                    ) {
                        Text("Opt-out routing surface")
                    }
                    ThemedCard(
                        border = solid,
                        accentBarColor = cs.error,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_card_routed_solid_accent"),
                    ) {
                        Text("Routed solid + accent card")
                    }
                    ThemedCard(
                        border = gradient,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_card_gradient_border"),
                    ) {
                        Text("Gradient border card")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("swiss_surface_routed_solid").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_surface_opt_out_routing").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_card_routed_solid_accent").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_card_gradient_border").assertIsDisplayed()
    }

    @Test
    fun notificationCardAndChatTranscriptRowsUseRuleGroundAndTopHairlineInSwissAndArtDeco() {
        val rulePacks = listOf(LayoutPacks.SWISS, LayoutPacks.byKey("art_deco"))
        for (pack in rulePacks) {
            val palette = Palettes.byKey("ink")
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            // NotificationCard styles
            val unreadNotif = resolveNotificationCardSurfaceStyle(
                look = look,
                colorScheme = cs,
                isActive = true,
                isUnread = true,
                isCautionCard = false,
                alertSeverity = null,
            )
            assertEquals(Color.Transparent, unreadNotif.containerColor)
            assertNull(unreadNotif.border)
            assertEquals(cs.primary, unreadNotif.accentBarColor)
            val unreadNotifRule = resolveThemedCardRuleStyle(
                look = look,
                accentBarColor = unreadNotif.accentBarColor,
                containerColor = unreadNotif.containerColor,
                colorScheme = cs,
                border = unreadNotif.border,
            )
            assertEquals(1.dp, unreadNotifRule.topRuleWidth)
            assertEquals(0.dp, unreadNotifRule.bottomRuleWidth)
            assertTrue(
                ColorContrast.contrastRatio(unreadNotifRule.ruleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
            )

            val cautionNotif = resolveNotificationCardSurfaceStyle(
                look = look,
                colorScheme = cs,
                isActive = true,
                isUnread = true,
                isCautionCard = true,
                alertSeverity = NotificationAlertSeverity.CRITICAL,
            )
            assertEquals(Color.Transparent, cautionNotif.containerColor)
            assertNull(cautionNotif.border)
            assertEquals(cs.error, cautionNotif.accentBarColor)

            // ChatTranscriptRow styles
            val alertStyle = KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = extra.warn,
                baseSurface = cs.surfaceContainer,
                onSurface = cs.onSurface,
            )
            val standardChat = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = cs.surfaceContainer,
                bubbleBorder = cs.outlineVariant.copy(alpha = 0.45f),
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isActiveSearchMessage = false,
            )
            assertEquals(Color.Transparent, standardChat.containerColor)
            assertNull(standardChat.border)
            assertNull(standardChat.borderColor)
            assertTrue(standardChat.useDefaultBorder)
            val standardChatRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = standardChat.useDefaultBorder,
                border = standardChat.border,
                borderColor = standardChat.borderColor,
                containerColor = standardChat.containerColor,
                colorScheme = cs,
            )
            assertEquals(1.dp, standardChatRule.topRuleWidth)
            assertEquals(0.dp, standardChatRule.bottomRuleWidth)
            assertEquals(look.headerDividerColor, standardChatRule.ruleColor)

            val keywordChat = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = alertStyle.bubbleSurface,
                bubbleBorder = alertStyle.bubbleBorder,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = false,
                isActiveSearchMessage = false,
            )
            assertEquals(Color.Transparent, keywordChat.containerColor)
            assertNull(keywordChat.border)
            assertNotNull(keywordChat.borderColor)
            assertTrue(keywordChat.useDefaultBorder)
            val keywordChatRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = keywordChat.useDefaultBorder,
                border = keywordChat.border,
                borderColor = keywordChat.borderColor,
                containerColor = keywordChat.containerColor,
                colorScheme = cs,
            )
            assertEquals(1.dp, keywordChatRule.topRuleWidth)
            assertTrue(
                ColorContrast.contrastRatio(keywordChatRule.ruleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
            val keywordBodyColor = resolveEffectiveTranscriptBodyColor(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = false,
            )
            assertTrue(
                ColorContrast.contrastRatio(keywordBodyColor, cs.surface) >= ColorContrast.WCAG_AA_TEXT,
            )

            val activeSearchChat = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = cs.surfaceContainer,
                bubbleBorder = cs.outlineVariant.copy(alpha = 0.45f),
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isActiveSearchMessage = true,
            )
            assertEquals(Color.Transparent, activeSearchChat.containerColor)
            assertNull(activeSearchChat.border)
            assertEquals(cs.secondary, activeSearchChat.borderColor)
            val activeSearchRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = activeSearchChat.useDefaultBorder,
                border = activeSearchChat.border,
                borderColor = activeSearchChat.borderColor,
                containerColor = activeSearchChat.containerColor,
                colorScheme = cs,
            )
            assertEquals(1.dp, activeSearchRule.topRuleWidth)
            assertTrue(
                ColorContrast.contrastRatio(activeSearchRule.ruleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }
}
