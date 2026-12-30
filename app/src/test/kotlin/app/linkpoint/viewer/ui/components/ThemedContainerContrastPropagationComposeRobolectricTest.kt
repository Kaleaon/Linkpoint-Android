package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.DefaultCreationPermissionsDialog
import app.linkpoint.viewer.ui.PerformanceDeckScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Compose Robolectric regression tests verifying:
 * 1. [ThemedButtonVariant.TEXT] and [ThemedButtonVariant.TONAL] container-contrast adaptation inside
 *    LCARS `HeadStyle.SWEEP` [PanelChromeHeader] (enabled, disabled, explicit caller override, and
 *    standard transparent header preservation).
 * 2. Production header `TEXT` Reset actions (`HudToolbarToyboxSheet`,
 *    `DefaultCreationPermissionsDialog`, `PerformanceDeckScreen`, and Camera Controls
 *    `ThemedToolPanel` pattern) render visibly with high contrast on LCARS sweep headers.
 * 3. [ThemedCard] and [ThemedClickableSurface] propagate [LocalThemedContainerContrastColor] and
 *    [LocalThemedContainerBackgroundColor] on semantic containers (both frosted and non-frosted)
 *    and reset stale outer contrast tokens to `null` on neutral surfaces.
 */
@RunWith(RobolectricTestRunner::class)
class ThemedContainerContrastPropagationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lcarsSweepHeaderTextAndTonalButtonsAdaptContrastInNormalMode() {
        verifySweepHeaderButtons(highContrast = false)
    }

    @Test
    fun lcarsSweepHeaderTextAndTonalButtonsAdaptContrastInHighContrastMode() {
        verifySweepHeaderButtons(highContrast = true)
    }

    private fun verifySweepHeaderButtons(highContrast: Boolean) {
        var headerBg: Color? = null
        var enabledTextColor: Color? = null
        var disabledTextColor: Color? = null
        var explicitOverrideTextColor: Color? = null
        var expectedOverrideColor: Color? = null
        var tonalContentColor: Color? = null
        var disabledOutlinedContentColor: Color? = null
        var explicitOverrideOutlinedDisabledColor: Color? = null
        var expectedOverrideOutlinedDisabledColor: Color? = null
        var disabledOutlinedBorderColor: Color? = null
        var disabledCloseTintColor: Color? = null
        var adaptedTonalPair: Pair<Color, Color>? = null
        var defaultTonalFill: Color? = null
        var expectedChromeFloor = 0.0
        var expectedTextFloor = 0.0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = highContrast)
                val style = panelChromeStyle(
                    pack = LayoutPacks.LCARS,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    extra = lp,
                    resolvedLook = look,
                )
                headerBg = style.headerBackground
                expectedChromeFloor = look.chromeFloor
                expectedTextFloor = look.textFloor
                expectedOverrideColor = cs.tertiary
                expectedOverrideOutlinedDisabledColor = calibrateThemedButtonColors(
                    colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = cs.tertiary),
                    variant = ThemedButtonVariant.OUTLINED,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                ).disabledContentColor
                defaultTonalFill = look.tonalButtonContainer
                adaptedTonalPair = resolvePanelHeaderContainerContrastColor(style)?.let { contrast ->
                    resolveThemedContainerTonalButtonColors(
                        containerContrastColor = contrast,
                        containerBackgroundColor = style.headerBackground,
                        look = look,
                        colorScheme = cs,
                        stateTokens = stateTokens,
                    )
                }
                disabledOutlinedBorderColor = resolvePanelHeaderContainerContrastColor(style)?.let { contrast ->
                    resolveThemedContainerOutlinedButtonBorder(
                        borderColor = contrast,
                        enabled = false,
                        isRetroBevel = false,
                        look = look,
                        stateTokens = stateTokens,
                        containerBackgroundColor = style.headerBackground,
                    )?.let { (it.brush as SolidColor).value }
                }
                disabledCloseTintColor = resolveToolPanelCloseIconTint(
                    tint = style.closeIconTint,
                    closeEnabled = false,
                    closeStyle = style.closeStyle,
                    stateTokens = stateTokens,
                    hostBackgroundColor = style.headerBackground.takeIf { !style.useMacAquaPinstripeHeader },
                )

                PanelChromeHeader(
                    title = "Camera Controls",
                    accentColor = cs.primary,
                    style = style,
                    onClose = {},
                    closeTestTag = "sweep_close_disabled",
                    playCloseSound = false,
                    closeEnabled = false,
                    headerActions = {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TEXT,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sweep_text_enabled"),
                        ) {
                            enabledTextColor = LocalContentColor.current
                            Text("Reset")
                        }
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.TEXT,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sweep_text_disabled"),
                        ) {
                            disabledTextColor = LocalContentColor.current
                            Text("Disabled")
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TEXT,
                            colors = ButtonDefaults.textButtonColors(contentColor = cs.tertiary),
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sweep_text_override"),
                        ) {
                            explicitOverrideTextColor = LocalContentColor.current
                            Text("Custom")
                        }
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.OUTLINED,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sweep_outlined_disabled"),
                        ) {
                            disabledOutlinedContentColor = LocalContentColor.current
                            Text("Reset")
                        }
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.OUTLINED,
                            colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = cs.tertiary),
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sweep_outlined_override"),
                        ) {
                            explicitOverrideOutlinedDisabledColor = LocalContentColor.current
                            Text("Custom")
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TONAL,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sweep_tonal_enabled"),
                        ) {
                            tonalContentColor = LocalContentColor.current
                            Text("Tonal")
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sweep_text_enabled").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sweep_text_disabled").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sweep_text_override").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sweep_outlined_disabled").assertIsDisplayed().assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sweep_outlined_override").assertIsDisplayed().assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sweep_tonal_enabled").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sweep_close_disabled").assertIsDisplayed().assertIsNotEnabled().assertHeightIsAtLeast(48.dp)

        val bg = requireNotNull(headerBg)
        val enabledFg = requireNotNull(enabledTextColor)
        val disabledFg = requireNotNull(disabledTextColor)
        val overrideFg = requireNotNull(explicitOverrideTextColor)
        val disabledOutlinedFg = requireNotNull(disabledOutlinedContentColor)
        val overrideOutlinedDisabledFg = requireNotNull(explicitOverrideOutlinedDisabledColor)
        val disabledOutlinedBorder = requireNotNull(disabledOutlinedBorderColor)
        val disabledCloseTint = requireNotNull(disabledCloseTintColor)
        val tonalFg = requireNotNull(tonalContentColor)

        val enabledRatio = ColorContrast.contrastRatio(enabledFg, bg)
        assertTrue(
            "Enabled TEXT header button must meet text floor $expectedTextFloor (got ${"%.2f".format(enabledRatio)}:1, highContrast=$highContrast)",
            enabledRatio >= expectedTextFloor,
        )
        val disabledRatio = ColorContrast.contrastRatio(disabledFg, bg)
        assertTrue(
            "Disabled TEXT header button must meet chrome floor $expectedChromeFloor (got ${"%.2f".format(disabledRatio)}:1, highContrast=$highContrast)",
            disabledRatio >= expectedChromeFloor,
        )
        val disabledOutlinedRatio = ColorContrast.contrastRatio(disabledOutlinedFg, bg)
        assertTrue(
            "Disabled OUTLINED header button content must meet chrome floor $expectedChromeFloor " +
                "(got ${"%.2f".format(disabledOutlinedRatio)}:1, highContrast=$highContrast)",
            disabledOutlinedRatio >= expectedChromeFloor,
        )
        val disabledOutlinedBorderRatio = ColorContrast.contrastRatio(disabledOutlinedBorder, bg)
        assertTrue(
            "Disabled OUTLINED header button border must meet chrome floor $expectedChromeFloor " +
                "(got ${"%.2f".format(disabledOutlinedBorderRatio)}:1, highContrast=$highContrast)",
            disabledOutlinedBorderRatio >= expectedChromeFloor,
        )
        val disabledCloseRatio = ColorContrast.contrastRatio(disabledCloseTint, bg)
        assertTrue(
            "Disabled header close icon tint must meet chrome floor $expectedChromeFloor " +
                "(got ${"%.2f".format(disabledCloseRatio)}:1, highContrast=$highContrast)",
            disabledCloseRatio >= expectedChromeFloor,
        )
        assertEquals(
            "Explicit caller colors override must not be replaced by container contrast (highContrast=$highContrast)",
            expectedOverrideColor,
            overrideFg,
        )
        assertEquals(
            "Explicit caller disabled outlined colors override must not be replaced by container contrast (highContrast=$highContrast)",
            expectedOverrideOutlinedDisabledColor,
            overrideOutlinedDisabledFg,
        )

        val adaptedTonal = adaptedTonalPair
        val tonalSurface = adaptedTonal?.first ?: requireNotNull(defaultTonalFill)
        val tonalFillRatio = ColorContrast.contrastRatio(tonalSurface, bg)
        val tonalTextRatio = ColorContrast.contrastRatio(tonalFg, tonalSurface)
        assertTrue(
            "TONAL header button fill must meet chrome floor $expectedChromeFloor (got ${"%.2f".format(tonalFillRatio)}:1, highContrast=$highContrast)",
            tonalFillRatio >= expectedChromeFloor,
        )
        assertTrue(
            "TONAL header button label must meet text floor $expectedTextFloor (got ${"%.2f".format(tonalTextRatio)}:1, highContrast=$highContrast)",
            tonalTextRatio >= expectedTextFloor,
        )
    }

    @Test
    fun standardTransparentPanelHeaderPreservesDefaultTextAndTonalButtonColors() {
        var expectedTextContent: Color? = null
        var observedTextContent: Color? = null
        var expectedTonalContent: Color? = null
        var observedTonalContent: Color? = null
        var expectedDisabledOutlinedContent: Color? = null
        var observedDisabledOutlinedContent: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.DEFAULT,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = false)
                val style = panelChromeStyle(
                    pack = LayoutPacks.DEFAULT,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    extra = lp,
                    resolvedLook = look,
                )
                expectedTextContent = look.textButtonContent
                expectedTonalContent = look.tonalButtonContent
                expectedDisabledOutlinedContent = stateTokens.buttonOutlinedDisabledContentColor

                PanelChromeHeader(
                    title = "Standard Header",
                    accentColor = cs.primary,
                    style = style,
                    headerActions = {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TEXT,
                            playInteractionSound = false,
                        ) {
                            observedTextContent = LocalContentColor.current
                            Text("Reset")
                        }
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.OUTLINED,
                            playInteractionSound = false,
                        ) {
                            observedDisabledOutlinedContent = LocalContentColor.current
                            Text("Disabled")
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TONAL,
                            playInteractionSound = false,
                        ) {
                            observedTonalContent = LocalContentColor.current
                            Text("Action")
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "Transparent panel header must not alter TEXT button content color",
            expectedTextContent,
            observedTextContent,
        )
        assertEquals(
            "Transparent panel header must not alter disabled OUTLINED button content color",
            expectedDisabledOutlinedContent,
            observedDisabledOutlinedContent,
        )
        assertEquals(
            "Transparent panel header must not alter TONAL button content color",
            expectedTonalContent,
            observedTonalContent,
        )
    }

    @Test
    fun defaultCreationPermissionsDialogRendersResetButtonInLcarsSweepHeader() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
                highContrastOverride = false,
            ) {
                DefaultCreationPermissionsDialog(
                    permissions = DefaultCreationPermissions.DEFAULT,
                    onDismiss = {},
                    onSave = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("default_perms_reset").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun performanceDeckScreenRendersTipJarResetButtonInLcarsSweepHeader() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
                highContrastOverride = false,
            ) {
                PerformanceDeckScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("performance_deck_tip_reset_btn").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun cameraControlsAndHudToolbarToyboxHeaderResetButtonsMeetLcarsSweepContrast() {
        var camResetFg: Color? = null
        var camHeaderBg: Color? = null
        var toyboxResetDisabledFg: Color? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                camHeaderBg = panelChromeStyle(
                    pack = LayoutPacks.LCARS,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    extra = lp,
                    resolvedLook = look,
                ).headerBackground

                Column {
                    ThemedToolPanel(
                        title = "Camera Controls",
                        accentColor = cs.primary,
                        onClose = {},
                        playCloseSound = false,
                        headerActions = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.TEXT,
                                playInteractionSound = false,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("world_cam_reset_default"),
                            ) {
                                camResetFg = LocalContentColor.current
                                Icon(
                                    imageVector = LinkpointIcons.Action.Restart,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Reset")
                            }
                        },
                    ) {
                        Text("Camera body")
                    }
                    ThemedToolPanel(
                        title = "HUD Toolbar Buttons",
                        accentColor = cs.primary,
                        onClose = {},
                        playCloseSound = false,
                        headerActions = {
                            ThemedButton(
                                onClick = {},
                                enabled = false,
                                variant = ThemedButtonVariant.TEXT,
                                playInteractionSound = false,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("hud_toolbar_toybox_reset"),
                            ) {
                                toyboxResetDisabledFg = LocalContentColor.current
                                Text("Reset")
                            }
                        },
                    ) {
                        Text("Toybox body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_cam_reset_default").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("hud_toolbar_toybox_reset").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val bg = requireNotNull(camHeaderBg)
        assertTrue(
            "Camera Controls Reset TEXT button must meet 4.5:1 against LCARS sweep header",
            ColorContrast.contrastRatio(requireNotNull(camResetFg), bg) >= ColorContrast.WCAG_AA_TEXT,
        )
        assertTrue(
            "Disabled Toybox Reset TEXT button must meet 3.0:1 against LCARS sweep header",
            ColorContrast.contrastRatio(requireNotNull(toyboxResetDisabledFg), bg) >= ColorContrast.WCAG_AA_CHROME,
        )
    }

    @Test
    fun themedCardAndClickableSurfacePropagateSemanticContrastAndResetOnLcars() {
        verifyCardAndClickableSurfacePropagation(LayoutPacks.LCARS)
    }

    @Test
    fun themedCardAndClickableSurfacePropagateSemanticContrastAndResetOnLiquidGlass() {
        verifyCardAndClickableSurfacePropagation(LayoutPacks.LIQUID_GLASS)
    }

    private fun verifyCardAndClickableSurfacePropagation(layout: LayoutPack) {
        var semanticCardContrast: Color? = null
        var semanticCardBg: Color? = null
        var expectedPrimaryContrast: Color? = null
        var expectedPrimaryBg: Color? = null
        var neutralNestedCardContrast: Color? = Color.Magenta
        var neutralNestedCardBg: Color? = Color.Magenta

        var semanticClickableContrast: Color? = null
        var semanticClickableBg: Color? = null
        var expectedSecondaryContrast: Color? = null
        var expectedSecondaryBg: Color? = null
        var neutralNestedClickableContrast: Color? = Color.Magenta
        var neutralNestedClickableBg: Color? = Color.Magenta

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = layout,
            ) {
                val cs = MaterialTheme.colorScheme
                expectedPrimaryContrast = cs.onPrimaryContainer
                expectedPrimaryBg = cs.primaryContainer
                expectedSecondaryContrast = cs.onSecondaryContainer
                expectedSecondaryBg = cs.secondaryContainer

                Column {
                    ThemedCard(containerColor = cs.primaryContainer) {
                        semanticCardContrast = LocalThemedContainerContrastColor.current
                        semanticCardBg = LocalThemedContainerBackgroundColor.current
                        ThemedCard {
                            neutralNestedCardContrast = LocalThemedContainerContrastColor.current
                            neutralNestedCardBg = LocalThemedContainerBackgroundColor.current
                        }
                    }

                    ThemedClickableSurface(
                        onClick = {},
                        color = cs.secondaryContainer,
                        playInteractionSound = false,
                    ) {
                        semanticClickableContrast = LocalThemedContainerContrastColor.current
                        semanticClickableBg = LocalThemedContainerBackgroundColor.current
                        ThemedClickableSurface(
                            onClick = {},
                            playInteractionSound = false,
                        ) {
                            neutralNestedClickableContrast = LocalThemedContainerContrastColor.current
                            neutralNestedClickableBg = LocalThemedContainerBackgroundColor.current
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotNull("${layout.key}: semantic ThemedCard must propagate contrast color", semanticCardContrast)
        assertEquals("${layout.key}: semantic ThemedCard contrast color", expectedPrimaryContrast, semanticCardContrast)
        assertEquals("${layout.key}: semantic ThemedCard background color", expectedPrimaryBg, semanticCardBg)
        assertNull("${layout.key}: neutral nested ThemedCard must reset contrast color to null", neutralNestedCardContrast)
        assertNull("${layout.key}: neutral nested ThemedCard must reset background color to null", neutralNestedCardBg)

        assertNotNull("${layout.key}: semantic ThemedClickableSurface must propagate contrast color", semanticClickableContrast)
        assertEquals("${layout.key}: semantic ThemedClickableSurface contrast color", expectedSecondaryContrast, semanticClickableContrast)
        assertEquals("${layout.key}: semantic ThemedClickableSurface background color", expectedSecondaryBg, semanticClickableBg)
        assertNull("${layout.key}: neutral nested ThemedClickableSurface must reset contrast color to null", neutralNestedClickableContrast)
        assertNull("${layout.key}: neutral nested ThemedClickableSurface must reset background color to null", neutralNestedClickableBg)
    }

    @Test
    fun neutralThemedCardResetsOuterHeaderContainerContrastLocals() {
        var insideNeutralCardContrast: Color? = Color.Magenta
        var insideNeutralCardBg: Color? = Color.Magenta

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                val cs = MaterialTheme.colorScheme
                CompositionLocalProvider(
                    LocalThemedContainerContrastColor provides cs.onPrimary,
                    LocalThemedContainerBackgroundColor provides cs.primary,
                ) {
                    ThemedCard {
                        insideNeutralCardContrast = LocalThemedContainerContrastColor.current
                        insideNeutralCardBg = LocalThemedContainerBackgroundColor.current
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNull("Neutral ThemedCard must clear stale outer container contrast", insideNeutralCardContrast)
        assertNull("Neutral ThemedCard must clear stale outer container background", insideNeutralCardBg)
    }

    @Test
    fun disabledOutlinedButtonInsideSemanticCardCalibratesAgainstCardBackground() {
        var cardBg: Color? = null
        var disabledOutlinedContent: Color? = null
        var expectedChromeFloor = 0.0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("liquid_glass_dark"),
                layout = LayoutPacks.LCARS,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                cardBg = cs.primaryContainer
                expectedChromeFloor = look.chromeFloor

                ThemedCard(containerColor = cs.primaryContainer) {
                    ThemedButton(
                        onClick = {},
                        enabled = false,
                        variant = ThemedButtonVariant.OUTLINED,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("semantic_card_outlined_disabled"),
                    ) {
                        disabledOutlinedContent = LocalContentColor.current
                        Text("Unavailable")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("semantic_card_outlined_disabled")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertHeightIsAtLeast(48.dp)

        val ratio = ColorContrast.contrastRatio(requireNotNull(disabledOutlinedContent), requireNotNull(cardBg))
        assertTrue(
            "Disabled OUTLINED button inside semantic ThemedCard must meet chrome floor $expectedChromeFloor (got ${"%.2f".format(ratio)}:1)",
            ratio >= expectedChromeFloor,
        )
    }
}
