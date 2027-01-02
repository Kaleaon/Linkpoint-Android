package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LoginHeaderStyle
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.AppearanceLayoutPackSection
import app.linkpoint.viewer.ui.FeaturedDesignCombosStrip
import app.linkpoint.viewer.ui.LoginCardShell
import app.linkpoint.viewer.ui.MaterialYouPaletteTile
import app.linkpoint.viewer.ui.NotificationAlertSeverity
import app.linkpoint.viewer.ui.PaletteRow
import app.linkpoint.viewer.ui.previewCardInnerBorder
import app.linkpoint.viewer.ui.previewCardInnerContainerColor
import app.linkpoint.viewer.ui.previewCardTitleStyle
import app.linkpoint.viewer.ui.previewCardUsesEditorialInkRules
import app.linkpoint.viewer.ui.previewCardUsesHairlineInnerFrame
import app.linkpoint.viewer.ui.resolveChatTranscriptRowSurfaceStyle
import app.linkpoint.viewer.ui.resolveEffectiveTranscriptBodyColor
import app.linkpoint.viewer.ui.resolveLayoutPackTileBorder
import app.linkpoint.viewer.ui.resolveMaterialYouPaletteTileBorder
import app.linkpoint.viewer.ui.resolveNotificationCardSurfaceStyle
import app.linkpoint.viewer.ui.resolvePaletteRowBorder
import app.linkpoint.viewer.ui.resolveQueuedChatRowSurfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun loginCardShellInSwissGridOmitsRedundantTopHairlineRuleAboveForm() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val look = LocalLinkpointLook.current
                Column {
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
                    LoginCardShell(
                        layout = LayoutPacks.SWISS,
                        look = look.copy(loginHeaderStyle = LoginHeaderStyle.NONE),
                        glassEnabled = false,
                        modifier = Modifier
                            .width(300.dp)
                            .testTag("generic_rule_login_shell"),
                    ) {
                        Text(
                            text = "Generic Rule Form Field",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("generic_rule_login_form_field"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val swissShellBounds = composeRule.onNodeWithTag("swiss_login_shell").getUnclippedBoundsInRoot()
        val swissFormBounds = composeRule.onNodeWithTag("swiss_login_form_field").getUnclippedBoundsInRoot()
        assertTrue(
            "Swiss form content must align near left edge (2dp) rather than offset by a 3dp+12dp left bar",
            (swissFormBounds.left - swissShellBounds.left).value <= 4f,
        )

        // Only the non-Swiss/non-Art-Deco CardStyle.RULE shell renders login_card_shell_top_rule.
        val ruleNode = composeRule.onNodeWithTag("login_card_shell_top_rule", useUnmergedTree = true)
        val _ = ruleNode.assertIsDisplayed()
        val _ = ruleNode.assertWidthIsEqualTo(300.dp)
        val _ = ruleNode.assertHeightIsEqualTo(1.dp)

        val ruleBounds = ruleNode.getUnclippedBoundsInRoot()
        val genericFormBounds = composeRule.onNodeWithTag("generic_rule_login_form_field").getUnclippedBoundsInRoot()
        assertTrue(
            "Generic CardStyle.RULE top hairline must sit below the Swiss shell and above the generic form",
            ruleBounds.top >= swissShellBounds.bottom - 1.dp && ruleBounds.bottom <= genericFormBounds.top,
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
        assertNull("Swiss Grid TILE role must omit 4-sided borderColor stroke", tilePolicyBorder)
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

            // 6. TILE routes SolidColor border to 1dp top hairline in CardStyle.RULE; BADGE, PANEL, and VIEWPORT_OVERLAY preserve 4-sided borders
            val (tileStyle, tilePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.TILE,
                border = solidBorder,
                useDefaultBorder = true,
            )
            val tileRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.TILE,
                useDefaultBorder = true,
                border = solidBorder,
                borderColor = null,
                containerColor = tileStyle.containerColor,
                colorScheme = cs,
            )
            assertEquals("${pack.key} TILE must resolve to transparent surface", Color.Transparent, tileStyle.containerColor)
            assertNull("${pack.key} TILE must suppress 4-sided border", tilePolicy.surfaceBorder)
            assertEquals("${pack.key} TILE must draw 1dp top hairline", 1.dp, tileRule.topRuleWidth)
            assertEquals(0.dp, tileRule.bottomRuleWidth)

            for (nonRuleRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
                val (_, nonRulePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = nonRuleRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                )
                val nonRuleStyle = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = nonRuleRole,
                    useDefaultBorder = true,
                    border = solidBorder,
                    borderColor = null,
                    colorScheme = cs,
                )
                assertEquals("${pack.key} $nonRuleRole must preserve 4-sided border", solidBorder, nonRulePolicy.surfaceBorder)
                assertEquals(0.dp, nonRuleStyle.topRuleWidth)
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

            // QueuedChatRow styles (standard and high-contrast)
            for (highContrast in listOf(false, true)) {
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val hcExtra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = highContrast)
                for (status in QueuedChatStatus.entries) {
                    val isFailed = status == QueuedChatStatus.FAILED
                    val rawAccent = if (isFailed) hcCs.error else hcExtra.warn
                    val bubbleBg = if (isFailed) {
                        hcCs.subtleContainerTint(ContainerTone.ERROR, highContrast = highContrast)
                    } else {
                        hcCs.subtleContainerTint(ContainerTone.TERTIARY, alpha = 0.12f, highContrast = highContrast)
                    }
                    val queuedStyle = resolveQueuedChatRowSurfaceStyle(
                        look = hcLook,
                        colorScheme = hcCs,
                        rawAccentColor = rawAccent,
                        bubbleBg = bubbleBg,
                        bubbleBorder = rawAccent.copy(alpha = 0.50f),
                    )
                    val expectedContainer = if (highContrast) hcCs.surface.copy(alpha = 1f) else Color.Transparent
                    assertEquals(expectedContainer, queuedStyle.containerColor)
                    assertEquals(hcLook.cardSurface, queuedStyle.containerColor)
                    assertNull(queuedStyle.border)
                    assertEquals(rawAccent, queuedStyle.borderColor)
                    assertTrue(queuedStyle.useDefaultBorder)
                    val queuedRule = resolveThemedSurfaceRuleStyle(
                        look = hcLook,
                        role = ThemedSurfaceRole.CARD,
                        useDefaultBorder = queuedStyle.useDefaultBorder,
                        border = queuedStyle.border,
                        borderColor = queuedStyle.borderColor,
                        containerColor = queuedStyle.containerColor,
                        colorScheme = hcCs,
                    )
                    assertEquals(hcLook.cardTopRuleWidth, queuedRule.topRuleWidth)
                    assertEquals(0.dp, queuedRule.bottomRuleWidth)
                    assertTrue(
                        ColorContrast.contrastRatio(queuedRule.ruleColor, hcLook.cardContrastSurface) >= hcLook.chromeFloor,
                    )
                }
            }
        }
    }

    @Test
    fun themedClickableSurfaceAndClickableThemedSurfaceApplyRuleHairlinesAndRespectOptOut() {
        val rulePacks = listOf(LayoutPacks.SWISS, LayoutPacks.byKey("art_deco"))
        for (pack in rulePacks) {
            val palette = Palettes.byKey("ink")
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val explicitBorder = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f))

            val (cardStyle, cardPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainer,
                border = explicitBorder,
                useDefaultBorder = true,
                allowRuleBorderRouting = true,
            )
            val cardRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = explicitBorder,
                borderColor = null,
                containerColor = cardStyle.containerColor,
                colorScheme = cs,
                allowRuleBorderRouting = true,
            )
            assertNull("${pack.key}: clickable CARD must suppress 4-sided border", cardPolicy.surfaceBorder)
            assertEquals("${pack.key}: clickable CARD must draw 1dp top hairline", 1.dp, cardRule.topRuleWidth)
            assertEquals("${pack.key}: clickable CARD must not draw bottom hairline", 0.dp, cardRule.bottomRuleWidth)
            assertTrue(
                "${pack.key}: clickable CARD top hairline must meet WCAG AA non-text contrast",
                ColorContrast.contrastRatio(cardRule.ruleColor, cs.surfaceContainer) >= ColorContrast.WCAG_AA_CHROME,
            )

            val (_, optOutPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainer,
                border = explicitBorder,
                useDefaultBorder = true,
                allowRuleBorderRouting = false,
            )
            val optOutRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = explicitBorder,
                borderColor = null,
                containerColor = cs.surfaceContainer,
                colorScheme = cs,
                allowRuleBorderRouting = false,
            )
            assertEquals(explicitBorder, optOutPolicy.surfaceBorder)
            assertEquals(0.dp, optOutRule.topRuleWidth)

            val (_, noDefaultBorderPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainer,
                border = explicitBorder,
                useDefaultBorder = false,
                allowRuleBorderRouting = true,
            )
            val noDefaultBorderRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = false,
                border = explicitBorder,
                borderColor = null,
                containerColor = cs.surfaceContainer,
                colorScheme = cs,
                allowRuleBorderRouting = true,
            )
            assertEquals(explicitBorder, noDefaultBorderPolicy.surfaceBorder)
            assertEquals(0.dp, noDefaultBorderRule.topRuleWidth)

            val (tileStyle, tilePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainer,
                border = explicitBorder,
                useDefaultBorder = true,
                allowRuleBorderRouting = true,
            )
            val tileRule = resolveThemedSurfaceRuleStyle(
                look = look,
                role = ThemedSurfaceRole.TILE,
                useDefaultBorder = true,
                border = explicitBorder,
                borderColor = null,
                containerColor = tileStyle.containerColor,
                colorScheme = cs,
                allowRuleBorderRouting = true,
            )
            assertEquals("${pack.key}: clickable TILE must normalize neutral fill to transparent", Color.Transparent, tileStyle.containerColor)
            assertNull("${pack.key}: clickable TILE must suppress 4-sided border", tilePolicy.surfaceBorder)
            assertEquals("${pack.key}: clickable TILE must draw 1dp top hairline", 1.dp, tileRule.topRuleWidth)

            for (nonRuleRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
                val (_, nonRulePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = nonRuleRole,
                    containerColor = cs.surfaceContainer,
                    border = explicitBorder,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = true,
                )
                val nonRuleStyle = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = nonRuleRole,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = null,
                    containerColor = cs.surfaceContainer,
                    colorScheme = cs,
                    allowRuleBorderRouting = true,
                )
                assertEquals(explicitBorder, nonRulePolicy.surfaceBorder)
                assertEquals(0.dp, nonRuleStyle.topRuleWidth)
            }
        }

        var clickableSurfaceClicks = 0
        var themedSurfaceClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val cs = MaterialTheme.colorScheme
                val solidBorder = BorderStroke(1.dp, cs.primary)
                Column {
                    ThemedClickableSurface(
                        onClick = { clickableSurfaceClicks++ },
                        role = ThemedSurfaceRole.CARD,
                        color = cs.surfaceContainer,
                        border = solidBorder,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_clickable_card_routed"),
                    ) {
                        Text("Routed clickable card")
                    }
                    ThemedClickableSurface(
                        onClick = {},
                        role = ThemedSurfaceRole.CARD,
                        color = cs.surfaceContainer,
                        border = solidBorder,
                        allowRuleBorderRouting = false,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_clickable_card_opt_out"),
                    ) {
                        Text("Opt-out clickable card")
                    }
                    ThemedSurface(
                        onClick = { themedSurfaceClicks++ },
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainer,
                        border = solidBorder,
                        allowRuleBorderRouting = true,
                        modifier = Modifier
                            .width(220.dp)
                            .testTag("swiss_clickable_themed_surface_card"),
                    ) {
                        Text("Clickable ThemedSurface card")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("swiss_clickable_card_routed")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("swiss_clickable_card_opt_out").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_clickable_themed_surface_card")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, clickableSurfaceClicks)
        assertEquals(1, themedSurfaceClicks)
    }

    @Test
    fun filledThemedCardInSwissGridRetainsDensityHorizontalPaddingWhileTransparentUses2dp() {
        val rulePacks = listOf(LayoutPacks.SWISS, LayoutPacks.byKey("art_deco"))
        for (pack in rulePacks) {
            val palette = Palettes.byKey("ink")
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val densityPadding = look.densityTokens.cardContentPadding

            val transparentPadding = resolveThemedCardContentPadding(
                look = look,
                contentPadding = null,
                containerColor = Color.Transparent,
            )
            assertEquals(2.dp, transparentPadding.calculateStartPadding(LayoutDirection.Ltr))
            assertEquals(2.dp, transparentPadding.calculateEndPadding(LayoutDirection.Ltr))

            val zeroAlphaPadding = resolveThemedCardContentPadding(
                look = look,
                contentPadding = null,
                containerColor = cs.primary.copy(alpha = 0f),
            )
            assertEquals(2.dp, zeroAlphaPadding.calculateStartPadding(LayoutDirection.Ltr))
            assertEquals(2.dp, zeroAlphaPadding.calculateEndPadding(LayoutDirection.Ltr))

            val opaqueBannerPadding = resolveThemedCardContentPadding(
                look = look,
                contentPadding = null,
                containerColor = cs.errorContainer,
            )
            assertEquals(densityPadding, opaqueBannerPadding)

            val tintedBannerPadding = resolveThemedCardContentPadding(
                look = look,
                contentPadding = null,
                containerColor = cs.primaryContainer.copy(alpha = 0.35f),
            )
            assertEquals(densityPadding, tintedBannerPadding)

            val explicitPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)
            assertEquals(
                explicitPadding,
                resolveThemedCardContentPadding(
                    look = look,
                    contentPadding = explicitPadding,
                    containerColor = cs.errorContainer,
                ),
            )
        }

        var expectedStartDp = 0f
        var expectedEndDp = 0f
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                expectedStartDp = look.densityTokens.cardContentPadding.calculateStartPadding(LayoutDirection.Ltr).value
                expectedEndDp = look.densityTokens.cardContentPadding.calculateEndPadding(LayoutDirection.Ltr).value
                Column {
                    ThemedCard(
                        containerColor = cs.errorContainer,
                        contentColor = cs.onErrorContainer,
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("swiss_filled_banner_card"),
                    ) {
                        Text(
                            text = "Filled banner body",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("swiss_filled_banner_text"),
                        )
                    }
                    ThemedCard(
                        containerColor = Color.Transparent,
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("swiss_transparent_card"),
                    ) {
                        Text(
                            text = "Transparent body",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("swiss_transparent_card_text"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val filledBounds = composeRule.onNodeWithTag("swiss_filled_banner_card").getUnclippedBoundsInRoot()
        val filledTextBounds = composeRule.onNodeWithTag("swiss_filled_banner_text").getUnclippedBoundsInRoot()
        assertEquals(expectedStartDp, (filledTextBounds.left - filledBounds.left).value, 1f)
        assertEquals(expectedEndDp, (filledBounds.right - filledTextBounds.right).value, 1f)
        assertTrue("Filled banner horizontal inset must exceed 2dp", (filledTextBounds.left - filledBounds.left).value > 4f)

        val transparentBounds = composeRule.onNodeWithTag("swiss_transparent_card").getUnclippedBoundsInRoot()
        val transparentTextBounds = composeRule.onNodeWithTag("swiss_transparent_card_text").getUnclippedBoundsInRoot()
        assertEquals(2f, (transparentTextBounds.left - transparentBounds.left).value, 1f)
        assertEquals(2f, (transparentBounds.right - transparentTextBounds.right).value, 1f)
    }

    @Test
    fun asyncStatusBannersInSwissGridKeepFullPaddingAndSemanticTopHairlineRule() {
        val palette = Palettes.byKey("ink")
        val swissCs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
        val swissExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS)
        val swissLook = LookResolver.resolve(LayoutPacks.SWISS, swissCs, swissExtra)

        val errorBannerRule = resolveThemedCardRuleStyle(
            look = swissLook,
            accentBarColor = swissCs.error,
            containerColor = swissCs.errorContainer,
            colorScheme = swissCs,
            useDefaultBorder = swissLook.look.card == CardStyle.RULE,
            border = null,
        )
        assertEquals(1.dp, errorBannerRule.topRuleWidth)
        assertEquals(0.dp, errorBannerRule.bottomRuleWidth)
        assertTrue(
            "Error banner top hairline must meet WCAG AA non-text contrast against errorContainer",
            ColorContrast.contrastRatio(errorBannerRule.ruleColor, swissCs.errorContainer) >= ColorContrast.WCAG_AA_CHROME,
        )

        val successBannerRule = resolveThemedCardRuleStyle(
            look = swissLook,
            accentBarColor = swissCs.primary,
            containerColor = swissCs.primaryContainer,
            colorScheme = swissCs,
            useDefaultBorder = swissLook.look.card == CardStyle.RULE,
            border = null,
        )
        assertEquals(1.dp, successBannerRule.topRuleWidth)
        assertEquals(0.dp, successBannerRule.bottomRuleWidth)
        assertTrue(
            "Success banner top hairline must meet WCAG AA non-text contrast against primaryContainer",
            ColorContrast.contrastRatio(successBannerRule.ruleColor, swissCs.primaryContainer) >= ColorContrast.WCAG_AA_CHROME,
        )

        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)
        val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra)
        val terminalCustomBorder = terminalLook.borderStroke(color = terminalCs.error.copy(alpha = 0.45f))
        val terminalPolicy = resolveThemedCardSurfacePolicy(
            look = terminalLook,
            colorScheme = terminalCs,
            glassEnabled = false,
            containerColor = terminalCs.errorContainer,
            border = terminalCustomBorder,
            useDefaultBorder = terminalLook.look.card == CardStyle.RULE,
        )
        assertEquals(terminalCustomBorder, terminalPolicy.surfaceBorder)

        var expectedHorizontalInsetDp = 0f
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.SWISS) {
                val look = LocalLinkpointLook.current
                expectedHorizontalInsetDp = look.densityTokens.cardContentPadding.calculateStartPadding(LayoutDirection.Ltr).value
                Column(modifier = Modifier.width(320.dp)) {
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.Error("Grid connection lost"),
                        testTagPrefix = "swiss_async",
                    ) {}
                    LinkpointInlineStatusBanner(
                        feedback = AsyncActionFeedback.Error("Teleport failed"),
                        testTag = "swiss_inline_error_banner",
                    )
                    LinkpointInlineStatusBanner(
                        feedback = AsyncActionFeedback.Success("Parcel saved"),
                        testTag = "swiss_inline_success_banner",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val asyncErrorCard = composeRule.onNodeWithTag("swiss_async_error")
        val _ = asyncErrorCard.assertIsDisplayed()
        val asyncErrorBounds = asyncErrorCard.getUnclippedBoundsInRoot()
        val asyncErrorTextBounds = composeRule.onNodeWithText("Grid connection lost").getUnclippedBoundsInRoot()
        assertTrue(
            "Async failure banner content must keep full density horizontal inset",
            (asyncErrorTextBounds.left - asyncErrorBounds.left).value >= expectedHorizontalInsetDp,
        )

        val inlineErrorCard = composeRule.onNodeWithTag("swiss_inline_error_banner")
        val _ = inlineErrorCard.assertIsDisplayed()
        val inlineErrorBounds = inlineErrorCard.getUnclippedBoundsInRoot()
        val inlineErrorTextBounds = composeRule.onNodeWithText("Teleport failed").getUnclippedBoundsInRoot()
        assertTrue(
            "Inline error banner content must keep full density horizontal inset",
            (inlineErrorTextBounds.left - inlineErrorBounds.left).value >= expectedHorizontalInsetDp,
        )

        val inlineSuccessCard = composeRule.onNodeWithTag("swiss_inline_success_banner")
        val _ = inlineSuccessCard.assertIsDisplayed()
    }

    @Test
    fun appearancePickerSwissPreviewUsesTransparentBorderlessInnerFrameWithoutEditorialMasthead() {
        val palette = Palettes.byKey("ink")
        val swissCs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
        val swissExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS)
        val swissLook = LookResolver.resolve(LayoutPacks.SWISS, swissCs, swissExtra)
        val swissTypography = LayoutPacks.typographyFor(LayoutPacks.SWISS)

        val pressCs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, pressCs, pressExtra)

        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)
        val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra)

        assertTrue(previewCardUsesHairlineInnerFrame(swissLook.previewCardChrome, LayoutPacks.SWISS.navChrome))
        assertTrue(previewCardUsesHairlineInnerFrame(pressLook.previewCardChrome, LayoutPacks.PRESS.navChrome))
        assertFalse(previewCardUsesHairlineInnerFrame(terminalLook.previewCardChrome, LayoutPacks.TERMINAL.navChrome))

        assertFalse(previewCardUsesEditorialInkRules(swissLook.previewCardChrome, LayoutPacks.SWISS.navChrome))
        assertTrue(previewCardUsesEditorialInkRules(pressLook.previewCardChrome, LayoutPacks.PRESS.navChrome))

        val swissUsesHairlineFrame = previewCardUsesHairlineInnerFrame(
            swissLook.previewCardChrome,
            LayoutPacks.SWISS.navChrome,
        )
        assertEquals(Color.Transparent, previewCardInnerContainerColor(swissUsesHairlineFrame, swissCs))
        assertNull(previewCardInnerBorder(swissUsesHairlineFrame, swissLook, swissCs))

        val swissTitleStyle = previewCardTitleStyle(
            useEditorialInkRules = previewCardUsesEditorialInkRules(
                swissLook.previewCardChrome,
                LayoutPacks.SWISS.navChrome,
            ),
            activeLayout = LayoutPacks.SWISS,
            typography = swissTypography,
        )
        assertEquals(swissTypography.labelLarge, swissTitleStyle)
        assertNotEquals(LayoutPacks.editorialMastheadTitleStyle(LayoutPacks.SWISS, swissTypography), swissTitleStyle)

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setLayout(LayoutPacks.SWISS.key)
        app.host.setPalette(palette.key)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.SWISS) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_top_rule").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_swiss_frame").assertIsDisplayed()
        composeRule.onNodeWithTag("appearance_live_preview_editorial_frame").assertDoesNotExist()
    }

    @Test
    fun explicitSolidBorderInPressRoutesToBottomHairlineRuleAndRespectsOptOutAndNonSolidBrushes() {
        val palette = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val look = LookResolver.resolve(LayoutPacks.PRESS, cs, extra)
        val solidBorder = BorderStroke(1.5.dp, cs.primary)
        val gradientBorder = BorderStroke(1.5.dp, Brush.horizontalGradient(listOf(cs.primary, cs.secondary)))

        assertTrue(
            shouldRouteExplicitCardBorderToRule(
                look = look,
                useDefaultBorder = true,
                border = solidBorder,
                allowRuleBorderRouting = true,
            ),
        )
        assertFalse(
            shouldRouteExplicitCardBorderToRule(
                look = look,
                useDefaultBorder = true,
                border = solidBorder,
                allowRuleBorderRouting = false,
            ),
        )
        assertFalse(
            shouldRouteExplicitCardBorderToRule(
                look = look,
                useDefaultBorder = true,
                border = gradientBorder,
                allowRuleBorderRouting = true,
            ),
        )

        val routedCardPolicy = resolveThemedCardSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = false,
            border = solidBorder,
            useDefaultBorder = true,
        )
        assertNull("Press ThemedCard must suppress 4-sided solid border", routedCardPolicy.surfaceBorder)

        val routedCardRule = resolveThemedCardRuleStyle(
            look = look,
            accentBarColor = null,
            containerColor = look.cardSurface,
            colorScheme = cs,
            useDefaultBorder = true,
            border = solidBorder,
        )
        assertEquals(0.dp, routedCardRule.topRuleWidth)
        assertEquals(1.dp, routedCardRule.bottomRuleWidth)
        assertTrue(
            "Press ThemedCard routed bottom hairline must meet WCAG AA non-text contrast",
            ColorContrast.contrastRatio(routedCardRule.ruleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
        )

        val (_, routedSurfacePolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = false,
            role = ThemedSurfaceRole.CARD,
            border = solidBorder,
            useDefaultBorder = true,
        )
        assertNull("Press ThemedSurface(CARD) must suppress 4-sided solid border", routedSurfacePolicy.surfaceBorder)

        val routedSurfaceRule = resolveThemedSurfaceRuleStyle(
            look = look,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = solidBorder,
            borderColor = null,
            containerColor = look.cardSurface,
            colorScheme = cs,
        )
        assertEquals(0.dp, routedSurfaceRule.topRuleWidth)
        assertEquals(1.dp, routedSurfaceRule.bottomRuleWidth)
        assertTrue(
            "Press ThemedSurface(CARD) routed bottom hairline must meet WCAG AA non-text contrast",
            ColorContrast.contrastRatio(routedSurfaceRule.ruleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
        )

        val optOutCardPolicy = resolveThemedCardSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = false,
            border = solidBorder,
            useDefaultBorder = true,
            allowRuleBorderRouting = false,
        )
        assertEquals(solidBorder, optOutCardPolicy.surfaceBorder)
        val optOutCardRule = resolveThemedCardRuleStyle(
            look = look,
            accentBarColor = null,
            containerColor = look.cardSurface,
            colorScheme = cs,
            useDefaultBorder = true,
            border = solidBorder,
            allowRuleBorderRouting = false,
        )
        assertEquals(0.dp, optOutCardRule.topRuleWidth)
        assertEquals(0.dp, optOutCardRule.bottomRuleWidth)

        val gradientCardPolicy = resolveThemedCardSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = false,
            border = gradientBorder,
            useDefaultBorder = true,
        )
        assertEquals(gradientBorder, gradientCardPolicy.surfaceBorder)
        val gradientCardRule = resolveThemedCardRuleStyle(
            look = look,
            accentBarColor = null,
            containerColor = look.cardSurface,
            colorScheme = cs,
            useDefaultBorder = true,
            border = gradientBorder,
        )
        assertEquals(0.dp, gradientCardRule.topRuleWidth)
        assertEquals(0.dp, gradientCardRule.bottomRuleWidth)

        val (pressTileStyle, pressTilePolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = false,
            role = ThemedSurfaceRole.TILE,
            border = solidBorder,
            useDefaultBorder = true,
        )
        assertEquals("Press TILE must keep surfaceContainerLow fill", cs.surfaceContainerLow, pressTileStyle.containerColor)
        assertNull("Press TILE must suppress 4-sided solid border", pressTilePolicy.surfaceBorder)
        val pressTileRule = resolveThemedSurfaceRuleStyle(
            look = look,
            role = ThemedSurfaceRole.TILE,
            useDefaultBorder = true,
            border = solidBorder,
            borderColor = null,
            containerColor = pressTileStyle.containerColor,
            colorScheme = cs,
        )
        assertEquals(0.dp, pressTileRule.topRuleWidth)
        assertEquals(1.dp, pressTileRule.bottomRuleWidth)

        for (nonRuleRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
            val (_, nonRulePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = nonRuleRole,
                border = solidBorder,
                useDefaultBorder = true,
            )
            assertEquals("$nonRuleRole in Press must preserve explicit solid border", solidBorder, nonRulePolicy.surfaceBorder)
            val nonRuleStyle = resolveThemedSurfaceRuleStyle(
                look = look,
                role = nonRuleRole,
                useDefaultBorder = true,
                border = solidBorder,
                borderColor = null,
                colorScheme = cs,
            )
            assertEquals(0.dp, nonRuleStyle.topRuleWidth)
            assertEquals(0.dp, nonRuleStyle.bottomRuleWidth)
        }
    }

    @Test
    fun filledThemedCardInPressRetainsDensityHorizontalPaddingWhileTransparentStaysFlush() {
        val palette = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val look = LookResolver.resolve(LayoutPacks.PRESS, cs, extra)
        val densityPadding = look.densityTokens.cardContentPadding

        val transparentPadding = resolveThemedCardContentPadding(
            look = look,
            contentPadding = null,
            containerColor = Color.Transparent,
        )
        assertEquals(0.dp, transparentPadding.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, transparentPadding.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(4.dp, transparentPadding.calculateTopPadding())
        assertEquals(densityPadding.calculateBottomPadding(), transparentPadding.calculateBottomPadding())

        val zeroAlphaPadding = resolveThemedCardContentPadding(
            look = look,
            contentPadding = null,
            containerColor = cs.primary.copy(alpha = 0f),
        )
        assertEquals(0.dp, zeroAlphaPadding.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, zeroAlphaPadding.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(4.dp, zeroAlphaPadding.calculateTopPadding())

        assertEquals(
            densityPadding,
            resolveThemedCardContentPadding(
                look = look,
                contentPadding = null,
                containerColor = cs.errorContainer,
            ),
        )
        assertEquals(
            densityPadding,
            resolveThemedCardContentPadding(
                look = look,
                contentPadding = null,
                containerColor = cs.primaryContainer.copy(alpha = 0.35f),
            ),
        )

        var expectedStartDp = 0f
        var expectedEndDp = 0f
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.PRESS) {
                val themeCs = MaterialTheme.colorScheme
                val themeLook = LocalLinkpointLook.current
                expectedStartDp = themeLook.densityTokens.cardContentPadding.calculateStartPadding(LayoutDirection.Ltr).value
                expectedEndDp = themeLook.densityTokens.cardContentPadding.calculateEndPadding(LayoutDirection.Ltr).value
                Column {
                    ThemedCard(
                        containerColor = themeCs.errorContainer,
                        contentColor = themeCs.onErrorContainer,
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("press_filled_banner_card"),
                    ) {
                        Text(
                            text = "Press filled banner",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("press_filled_banner_text"),
                        )
                    }
                    ThemedCard(
                        containerColor = Color.Transparent,
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("press_transparent_card"),
                    ) {
                        Text(
                            text = "Press transparent body",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("press_transparent_card_text"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val filledBounds = composeRule.onNodeWithTag("press_filled_banner_card").getUnclippedBoundsInRoot()
        val filledTextBounds = composeRule.onNodeWithTag("press_filled_banner_text").getUnclippedBoundsInRoot()
        assertEquals(expectedStartDp, (filledTextBounds.left - filledBounds.left).value, 1f)
        assertEquals(expectedEndDp, (filledBounds.right - filledTextBounds.right).value, 1f)
        assertTrue("Press filled banner horizontal inset must exceed 4dp", (filledTextBounds.left - filledBounds.left).value > 4f)

        val transparentBounds = composeRule.onNodeWithTag("press_transparent_card").getUnclippedBoundsInRoot()
        val transparentTextBounds = composeRule.onNodeWithTag("press_transparent_card_text").getUnclippedBoundsInRoot()
        assertEquals(0f, (transparentTextBounds.left - transparentBounds.left).value, 0.5f)
        assertEquals(0f, (transparentBounds.right - transparentTextBounds.right).value, 0.5f)
        assertEquals(4f, (transparentTextBounds.top - transparentBounds.top).value, 0.5f)
    }

    @Test
    fun asyncStatusBannersInPressKeepFullPaddingAndSemanticBottomHairlineRule() {
        val palette = Palettes.byKey("ink")
        val pressCs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, pressCs, pressExtra)
        val useRuleBorder = pressLook.look.card == CardStyle.RULE || pressLook.look.card == CardStyle.QUIET
        assertTrue(useRuleBorder)

        val errorBannerRule = resolveThemedCardRuleStyle(
            look = pressLook,
            accentBarColor = pressCs.error,
            containerColor = pressCs.errorContainer,
            colorScheme = pressCs,
            useDefaultBorder = useRuleBorder,
            border = null,
        )
        assertEquals(0.dp, errorBannerRule.topRuleWidth)
        assertEquals(1.dp, errorBannerRule.bottomRuleWidth)
        assertTrue(
            "Press error banner bottom hairline must meet WCAG AA non-text contrast against errorContainer",
            ColorContrast.contrastRatio(errorBannerRule.ruleColor, pressCs.errorContainer) >= ColorContrast.WCAG_AA_CHROME,
        )

        val successBannerRule = resolveThemedCardRuleStyle(
            look = pressLook,
            accentBarColor = pressCs.primary,
            containerColor = pressCs.primaryContainer,
            colorScheme = pressCs,
            useDefaultBorder = useRuleBorder,
            border = null,
        )
        assertEquals(0.dp, successBannerRule.topRuleWidth)
        assertEquals(1.dp, successBannerRule.bottomRuleWidth)
        assertTrue(
            "Press success banner bottom hairline must meet WCAG AA non-text contrast against primaryContainer",
            ColorContrast.contrastRatio(successBannerRule.ruleColor, pressCs.primaryContainer) >= ColorContrast.WCAG_AA_CHROME,
        )

        var expectedHorizontalInsetDp = 0f
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.PRESS) {
                val look = LocalLinkpointLook.current
                expectedHorizontalInsetDp = look.densityTokens.cardContentPadding.calculateStartPadding(LayoutDirection.Ltr).value
                Column(modifier = Modifier.width(320.dp)) {
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.Error("Press grid connection lost"),
                        testTagPrefix = "press_async",
                    ) {}
                    LinkpointInlineStatusBanner(
                        feedback = AsyncActionFeedback.Error("Press teleport failed"),
                        testTag = "press_inline_error_banner",
                    )
                    LinkpointInlineStatusBanner(
                        feedback = AsyncActionFeedback.Success("Press parcel saved"),
                        testTag = "press_inline_success_banner",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val asyncErrorCard = composeRule.onNodeWithTag("press_async_error")
        val _ = asyncErrorCard.assertIsDisplayed()
        val asyncErrorBounds = asyncErrorCard.getUnclippedBoundsInRoot()
        val asyncErrorTextBounds = composeRule.onNodeWithText("Press grid connection lost").getUnclippedBoundsInRoot()
        assertTrue(
            "Press async failure banner content must keep full density horizontal inset",
            (asyncErrorTextBounds.left - asyncErrorBounds.left).value >= expectedHorizontalInsetDp,
        )

        val inlineErrorCard = composeRule.onNodeWithTag("press_inline_error_banner")
        val _ = inlineErrorCard.assertIsDisplayed()
        val inlineErrorBounds = inlineErrorCard.getUnclippedBoundsInRoot()
        val inlineErrorTextBounds = composeRule.onNodeWithText("Press teleport failed").getUnclippedBoundsInRoot()
        assertTrue(
            "Press inline error banner content must keep full density horizontal inset",
            (inlineErrorTextBounds.left - inlineErrorBounds.left).value >= expectedHorizontalInsetDp,
        )

        val inlineSuccessCard = composeRule.onNodeWithTag("press_inline_success_banner")
        val _ = inlineSuccessCard.assertIsDisplayed()
        val inlineSuccessBounds = inlineSuccessCard.getUnclippedBoundsInRoot()
        val inlineSuccessTextBounds = composeRule.onNodeWithText("Press parcel saved").getUnclippedBoundsInRoot()
        assertTrue(
            "Press inline success banner content must keep full density horizontal inset",
            (inlineSuccessTextBounds.left - inlineSuccessBounds.left).value >= expectedHorizontalInsetDp,
        )
    }

    @Test
    fun themedInlineStatusBannerUsesCardTopHairlineInRuleLayoutsAndPreservesTileInOtherPacks() {
        val rulePacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.RULE }
        val nonRulePacks = LayoutPacks.ALL.filter {
            it.look.card != CardStyle.RULE && it.look.card != CardStyle.QUIET
        }
        assertTrue("Expected at least Swiss Grid and Art Deco CardStyle.RULE packs", rulePacks.any { it.key == LayoutPacks.SWISS.key })
        assertTrue("Expected non-rule, non-quiet layout packs", nonRulePacks.isNotEmpty())

        for (pack in rulePacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)

                for (tone in StatusBadgeTone.entries) {
                    val bannerStyle = resolveThemedInlineStatusBannerStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                    )
                    assertEquals("${pack.key}/${palette.key}/$tone must route to CARD role", ThemedSurfaceRole.CARD, bannerStyle.role)
                    assertEquals("${pack.key}/${palette.key}/$tone must use cardShape", look.cardShape, bannerStyle.shape)

                    val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = bannerStyle.role,
                        shape = bannerStyle.shape,
                        containerColor = bannerStyle.containerColor,
                        borderColor = bannerStyle.borderColor,
                    )
                    assertNull(
                        "${pack.key}/${palette.key}/$tone must suppress 4-sided style border",
                        surfaceStyle.border,
                    )
                    assertNull(
                        "${pack.key}/${palette.key}/$tone must suppress 4-sided surfaceBorder",
                        surfacePolicy.surfaceBorder,
                    )
                    if (look.shadowPolicy == ShadowPolicy.NONE) {
                        assertEquals(0.dp, surfacePolicy.tonalElevation)
                        assertEquals(0.dp, surfacePolicy.shadowElevation)
                    }

                    val ruleStyle = resolveThemedSurfaceRuleStyle(
                        look = look,
                        role = bannerStyle.role,
                        useDefaultBorder = true,
                        border = null,
                        borderColor = bannerStyle.borderColor,
                        containerColor = surfaceStyle.containerColor,
                        colorScheme = cs,
                    )
                    assertEquals("${pack.key}/${palette.key}/$tone must draw 1dp top hairline rule", 1.dp, ruleStyle.topRuleWidth)
                    assertEquals("${pack.key}/${palette.key}/$tone must omit bottom rule", 0.dp, ruleStyle.bottomRuleWidth)

                    val contrastBg = if (surfaceStyle.containerColor.alpha < 1f) {
                        surfaceStyle.containerColor.compositeOver(cs.surface)
                    } else {
                        surfaceStyle.containerColor
                    }
                    val ruleContrast = ColorContrast.contrastRatio(ruleStyle.ruleColor, contrastBg)
                    assertTrue(
                        "${pack.key}/${palette.key}/$tone top hairline rule contrast ($ruleContrast) must meet WCAG AA chrome (>= 3.0:1)",
                        ruleContrast >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }

        val inkPalette = Palettes.byKey("ink")
        for (pack in nonRulePacks) {
            val cs = buildLinkpointColorScheme(inkPalette, pack)
            val extra = buildLinkpointExtraColors(inkPalette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            for (tone in StatusBadgeTone.entries) {
                val bannerStyle = resolveThemedInlineStatusBannerStyle(
                    tone = tone,
                    look = look,
                    colorScheme = cs,
                    linkpointColors = extra,
                )
                assertEquals("${pack.key}/$tone must keep TILE role", ThemedSurfaceRole.TILE, bannerStyle.role)
                assertEquals("${pack.key}/$tone must keep tileShape", look.tileShape, bannerStyle.shape)
            }
        }

        var retryClicked = false
        composeRule.setContent {
            LinkpointTheme(palette = inkPalette, layout = LayoutPacks.SWISS) {
                Column(modifier = Modifier.width(300.dp)) {
                    for (tone in StatusBadgeTone.entries) {
                        ThemedInlineStatusBanner(
                            message = "Swiss ${tone.name} banner",
                            tone = tone,
                            modifier = Modifier.testTag("swiss_inline_banner_${tone.name.lowercase()}"),
                            bottomAction = if (tone == StatusBadgeTone.ERROR) {
                                {
                                    ThemedButton(
                                        onClick = { retryClicked = true },
                                        modifier = Modifier.testTag("swiss_inline_banner_retry"),
                                    ) {
                                        Text("Retry")
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (tone in StatusBadgeTone.entries) {
            val _ = composeRule.onNodeWithTag("swiss_inline_banner_${tone.name.lowercase()}")
                .assertIsDisplayed()
        }
        val _ = composeRule.onNodeWithTag("swiss_inline_banner_retry")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertTrue("Expected Swiss Grid banner bottomAction callback to fire", retryClicked)
    }

    @Test
    fun themedInlineStatusBannerUsesCardBottomHairlineInQuietLayoutsAndRendersInPress() {
        val quietPacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.QUIET }
        assertTrue(
            "Expected Press CardStyle.QUIET layout pack",
            quietPacks.any { it.key == LayoutPacks.PRESS.key },
        )

        val neutralFillTones = setOf(
            StatusBadgeTone.WARNING,
            StatusBadgeTone.POSITIVE,
            StatusBadgeTone.NEUTRAL,
        )

        for (pack in quietPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = false)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = false)

                for (tone in StatusBadgeTone.entries) {
                    val bannerStyle = resolveThemedInlineStatusBannerStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key}/$tone must route to CARD role",
                        ThemedSurfaceRole.CARD,
                        bannerStyle.role,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key}/$tone must use cardShape",
                        look.cardShape,
                        bannerStyle.shape,
                    )

                    val resolvedContainer = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = bannerStyle.role,
                        containerColor = bannerStyle.containerColor,
                    )
                    if (tone in neutralFillTones) {
                        assertEquals(
                            "${pack.key}/${palette.key}/$tone must normalize neutral fill to Transparent",
                            Color.Transparent,
                            resolvedContainer,
                        )
                    }

                    val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = bannerStyle.role,
                        shape = bannerStyle.shape,
                        containerColor = bannerStyle.containerColor,
                        borderColor = bannerStyle.borderColor,
                    )
                    assertNull(
                        "${pack.key}/${palette.key}/$tone must suppress 4-sided style border",
                        surfaceStyle.border,
                    )
                    assertNull(
                        "${pack.key}/${palette.key}/$tone must suppress 4-sided surfaceBorder",
                        surfacePolicy.surfaceBorder,
                    )
                    if (tone in neutralFillTones) {
                        assertEquals(
                            "${pack.key}/${palette.key}/$tone surfaceStyle containerColor must be Transparent",
                            Color.Transparent,
                            surfaceStyle.containerColor,
                        )
                    }
                    if (look.shadowPolicy == ShadowPolicy.NONE) {
                        assertEquals(0.dp, surfacePolicy.tonalElevation)
                        assertEquals(0.dp, surfacePolicy.shadowElevation)
                    }

                    val ruleStyle = resolveThemedSurfaceRuleStyle(
                        look = look,
                        role = bannerStyle.role,
                        useDefaultBorder = true,
                        border = null,
                        borderColor = bannerStyle.borderColor,
                        containerColor = surfaceStyle.containerColor,
                        colorScheme = cs,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key}/$tone must omit top rule",
                        0.dp,
                        ruleStyle.topRuleWidth,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key}/$tone must draw 1dp bottom hairline rule",
                        1.dp,
                        ruleStyle.bottomRuleWidth,
                    )

                    val contrastBg = when {
                        surfaceStyle.containerColor == Color.Transparent -> look.cardContrastSurface
                        surfaceStyle.containerColor.alpha < 1f -> surfaceStyle.containerColor.compositeOver(cs.surface)
                        else -> surfaceStyle.containerColor
                    }
                    val ruleContrast = ColorContrast.contrastRatio(ruleStyle.ruleColor, contrastBg)
                    assertTrue(
                        "${pack.key}/${palette.key}/$tone bottom hairline rule contrast ($ruleContrast) must meet WCAG AA chrome (>= 3.0:1)",
                        ruleContrast >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }

        val inkPalette = Palettes.byKey("ink")
        var retryClicked = false
        composeRule.setContent {
            LinkpointTheme(palette = inkPalette, layout = LayoutPacks.PRESS) {
                Column(modifier = Modifier.width(300.dp)) {
                    for (tone in StatusBadgeTone.entries) {
                        ThemedInlineStatusBanner(
                            message = "Press ${tone.name} banner",
                            tone = tone,
                            modifier = Modifier.testTag("press_inline_banner_${tone.name.lowercase()}"),
                            bottomAction = if (tone == StatusBadgeTone.ERROR) {
                                {
                                    ThemedButton(
                                        onClick = { retryClicked = true },
                                        modifier = Modifier.testTag("press_inline_banner_retry"),
                                    ) {
                                        Text("Retry")
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (tone in StatusBadgeTone.entries) {
            val _ = composeRule.onNodeWithTag("press_inline_banner_${tone.name.lowercase()}")
                .assertIsDisplayed()
        }
        val _ = composeRule.onNodeWithTag("press_inline_banner_retry")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertTrue("Expected Press banner bottomAction callback to fire", retryClicked)
    }

    @Test
    fun appearancePickerTilesRouteToHairlineRulesInSwissArtDecoAndPress() {
        val palette = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.SWISS, LayoutPacks.RULE_RAIL, LayoutPacks.PRESS)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val hcLook = LookResolver.resolve(pack, cs, extra, highContrast = true)
            val isRule = pack.look.card == CardStyle.RULE
            val expectedTop = if (isRule) 1.dp else 0.dp
            val expectedBottom = if (pack.look.card == CardStyle.QUIET) 1.dp else 0.dp
            val expectedUnselectedBg = if (isRule) Color.Transparent else cs.surfaceContainerLow
            val selectedTint = cs.subtleContainerTint(ContainerTone.PRIMARY)

            assertEquals("${pack.key} tileSurface", expectedUnselectedBg, look.tileSurface)
            if (isRule) {
                assertEquals("${pack.key} highContrast tileSurface", cs.surface.copy(alpha = 1f), hcLook.tileSurface)
            }

            val tileCases = listOf(
                Triple("LayoutPackTile(unselected)", cs.surfaceContainerLow, resolveLayoutPackTileBorder(pack, look, false, cs)),
                Triple("LayoutPackTile(selected)", selectedTint, resolveLayoutPackTileBorder(pack, look, true, cs)),
                Triple("MaterialYouPaletteTile(unselected)", cs.surfaceContainerLow, resolveMaterialYouPaletteTileBorder(look, false, cs)),
                Triple("MaterialYouPaletteTile(selected)", selectedTint, resolveMaterialYouPaletteTileBorder(look, true, cs)),
                Triple("PaletteRow(unselected)", cs.surfaceContainerLow, resolvePaletteRowBorder(pack, look, false, cs.primary)),
                Triple("PaletteRow(selected)", selectedTint, resolvePaletteRowBorder(pack, look, true, cs.primary)),
            )
            for ((label, container, border) in tileCases) {
                val (style, policy) = resolveThemedSurfacePolicy(look = look, colorScheme = cs, glassEnabled = false, role = ThemedSurfaceRole.TILE, containerColor = container, border = border, useDefaultBorder = true)
                val rule = resolveThemedSurfaceRuleStyle(look = look, role = ThemedSurfaceRole.TILE, useDefaultBorder = true, border = border, borderColor = null, containerColor = style.containerColor, colorScheme = cs)
                assertEquals("${pack.key} $label containerColor", if (container == selectedTint) selectedTint else expectedUnselectedBg, style.containerColor)
                assertNull("${pack.key} $label must suppress 4-sided border", policy.surfaceBorder)
                assertEquals("${pack.key} $label topRuleWidth", expectedTop, rule.topRuleWidth)
                assertEquals("${pack.key} $label bottomRuleWidth", expectedBottom, rule.bottomRuleWidth)
                val contrastBg = when {
                    style.containerColor == Color.Transparent -> look.cardContrastSurface
                    style.containerColor.alpha < 1f -> style.containerColor.compositeOver(cs.surface)
                    else -> style.containerColor
                }
                assertTrue("${pack.key} $label hairline WCAG AA", ColorContrast.contrastRatio(rule.ruleColor, contrastBg) >= ColorContrast.WCAG_AA_CHROME)
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.SWISS) {
                val cs = MaterialTheme.colorScheme
                Column(modifier = Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                    FeaturedDesignCombosStrip(LayoutPacks.SWISS.key, palette.key, onSelectCombo = {})
                    MaterialYouPaletteTile(selected = true, swatches = listOf(cs.background, cs.primary, cs.secondary, cs.tertiary), onClick = {})
                    PaletteRow(palette = palette, groupAccent = cs.primary, selected = false, onClick = {})
                    AppearanceLayoutPackSection(currentLayoutKey = LayoutPacks.SWISS.key, crtEffectsEnabled = false, glassEffectsEnabled = false, onSelectLayout = {})
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_featured_combos").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("palette_${Palettes.MATERIAL_YOU_KEY}").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("palette_${palette.key}").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("layout_pack_${LayoutPacks.SWISS.key}").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun all64PalettesRuleBordersAndInlineStatusBannersCalibrateAgainstHostBackdrops() {
        assertEquals(64, Palettes.ALL.size)
        val packs = listOf(LayoutPacks.RULE_RAIL, LayoutPacks.SWISS, LayoutPacks.PRESS)
        val failures = mutableListOf<String>()
        for (pack in packs) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val hosts = listOf(
                        "surfaceContainer" to cs.surfaceContainer,
                        "surfaceContainerHigh" to cs.surfaceContainerHigh,
                        "surfaceContainerHighest" to cs.surfaceContainerHighest,
                        "errorContainer" to cs.errorContainer,
                    )
                    for ((hostName, hostBackdrop) in hosts) {
                        val defaultSurfaceRule = resolveThemedSurfaceRuleStyle(
                            look = look,
                            role = ThemedSurfaceRole.CARD,
                            useDefaultBorder = true,
                            border = null,
                            borderColor = null,
                            containerColor = Color.Transparent,
                            colorScheme = cs,
                            hostBackdropColor = hostBackdrop,
                        )
                        val defaultSurfaceRatio = ColorContrast.contrastRatio(defaultSurfaceRule.ruleColor, hostBackdrop)
                        if (defaultSurfaceRatio < look.chromeFloor - 0.01) {
                            failures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName defaultSurfaceRule=${"%.2f".format(defaultSurfaceRatio)} < ${look.chromeFloor}"
                        }

                        val defaultCardRule = resolveThemedCardRuleStyle(
                            look = look,
                            accentBarColor = null,
                            containerColor = Color.Transparent,
                            colorScheme = cs,
                            useDefaultBorder = true,
                            border = null,
                            borderColor = null,
                            hostBackdropColor = hostBackdrop,
                        )
                        val defaultCardRatio = ColorContrast.contrastRatio(defaultCardRule.ruleColor, hostBackdrop)
                        if (defaultCardRatio < look.chromeFloor - 0.01) {
                            failures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName defaultCardRule=${"%.2f".format(defaultCardRatio)} < ${look.chromeFloor}"
                        }

                        for (tone in StatusBadgeTone.entries) {
                            val bannerStyle = resolveThemedInlineStatusBannerStyle(
                                tone = tone,
                                look = look,
                                colorScheme = cs,
                                linkpointColors = extra,
                                hostBackdropColor = hostBackdrop,
                            )
                            val normalizedContainer = resolveThemedSurfaceContainerColor(
                                look = look,
                                colorScheme = cs,
                                role = bannerStyle.role,
                                containerColor = bannerStyle.containerColor,
                            )
                            val effectiveBannerBg = resolveEffectiveHostBackdropColor(
                                containerColor = normalizedContainer,
                                parentBackdropColor = hostBackdrop,
                                fallbackSurface = cs.surface,
                            )
                            val textRatio = ColorContrast.contrastRatio(bannerStyle.contentColor, effectiveBannerBg)
                            val iconRatio = ColorContrast.contrastRatio(bannerStyle.iconTint, effectiveBannerBg)
                            if (textRatio < look.textFloor - 0.01) {
                                failures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName/$tone text=${"%.2f".format(textRatio)} < ${look.textFloor}"
                            }
                            if (iconRatio < look.chromeFloor - 0.01) {
                                failures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName/$tone icon=${"%.2f".format(iconRatio)} < ${look.chromeFloor}"
                            }
                            val bannerRule = resolveThemedSurfaceRuleStyle(
                                look = look,
                                role = bannerStyle.role,
                                useDefaultBorder = true,
                                border = null,
                                borderColor = bannerStyle.borderColor,
                                containerColor = normalizedContainer,
                                colorScheme = cs,
                                hostBackdropColor = hostBackdrop,
                            )
                            val ruleRatio = ColorContrast.contrastRatio(bannerRule.ruleColor, effectiveBannerBg)
                            if (ruleRatio < look.chromeFloor - 0.01) {
                                failures += "${pack.key}/${palette.key}/hc=$highContrast/$hostName/$tone rule=${"%.2f".format(ruleRatio)} < ${look.chromeFloor}"
                            }
                        }
                    }
                }
            }
        }
        assertTrue(
            "Host-backdrop rule/banner contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun errorInlineStatusBannerInsideErrorContainerThemedSurfaceMeetsWcagContrastInCompose() {
        val observedTextColors = mutableMapOf<Boolean, Color>()
        val observedBannerBackdrops = mutableMapOf<Boolean, Color>()
        val observedContrastFloors = mutableMapOf<Boolean, Double>()
        val observedOuterContrastLocals = mutableMapOf<Boolean, Color?>()
        val expectedOuterContrastLocals = mutableMapOf<Boolean, Color>()

        composeRule.setContent {
            Column(modifier = Modifier.width(320.dp)) {
                for (highContrast in listOf(false, true)) {
                    LinkpointTheme(
                        palette = Palettes.byKey("deco"),
                        layout = LayoutPacks.RULE_RAIL,
                        highContrastOverride = highContrast,
                    ) {
                        val cs = MaterialTheme.colorScheme
                        val look = LocalLinkpointLook.current
                        expectedOuterContrastLocals[highContrast] = cs.onErrorContainer
                        observedContrastFloors[highContrast] = look.textFloor

                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.errorContainer,
                            modifier = Modifier.testTag("error_container_host_hc_$highContrast"),
                        ) {
                            observedOuterContrastLocals[highContrast] = LocalThemedContainerContrastColor.current
                            val bannerSurface = resolveThemedInlineStatusBannerSurfaceStyle(
                                tone = StatusBadgeTone.ERROR,
                                look = look,
                                colorScheme = cs,
                                linkpointColors = app.linkpoint.viewer.theme.LocalLinkpoint.current,
                            )
                            observedBannerBackdrops[highContrast] = resolveEffectiveHostBackdropColor(
                                containerColor = bannerSurface.containerColor,
                                parentBackdropColor = LocalThemedSurfaceBackdropColor.current,
                                fallbackSurface = cs.surface,
                            )
                            ThemedInlineStatusBanner(
                                message = "Teleport failed ($highContrast)",
                                tone = StatusBadgeTone.ERROR,
                                modifier = Modifier.testTag("error_banner_in_error_container_hc_$highContrast"),
                                trailingAction = {
                                    observedTextColors[highContrast] = LocalContentColor.current
                                    Text("Retry")
                                },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (highContrast in listOf(false, true)) {
            val _ = composeRule.onNodeWithTag("error_banner_in_error_container_hc_$highContrast").assertIsDisplayed()
            assertEquals(
                "Outer errorContainer surface must preserve LocalThemedContainerContrastColor (hc=$highContrast)",
                expectedOuterContrastLocals[highContrast],
                observedOuterContrastLocals[highContrast],
            )
            val textColor = requireNotNull(observedTextColors[highContrast])
            val effectiveBg = requireNotNull(observedBannerBackdrops[highContrast])
            val floor = requireNotNull(observedContrastFloors[highContrast])
            val ratio = ColorContrast.contrastRatio(textColor, effectiveBg)
            assertTrue(
                "deco hc=$highContrast ERROR banner inside errorContainer text contrast $ratio must be >= $floor",
                ratio >= floor - 0.01,
            )
        }
    }
}
