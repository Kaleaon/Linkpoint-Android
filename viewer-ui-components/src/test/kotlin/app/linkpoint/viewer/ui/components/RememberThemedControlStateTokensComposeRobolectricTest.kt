package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ChipColors
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RememberThemedControlStateTokensComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rememberThemedControlStateTokens_propagatesFrostedBackdropAndReducedTransparency() {
        var glassEnabled by mutableStateOf(true)
        var inFrostedHost by mutableStateOf(true)
        var observedTokens: ThemedControlStateTokens? = null
        var expectedTokens: ThemedControlStateTokens? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("aurora"),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(
                    LocalFrostedBackdropHost provides inFrostedHost,
                    LocalGlassEffectsEnabled provides glassEnabled,
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    val expectedFrosted = glassEnabled && inFrostedHost
                    expectedTokens = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = false,
                        frostedBackdrop = expectedFrosted,
                        isLight = lp.isLight,
                        specularHighlight = lp.specularHighlight,
                        glassEnabled = glassEnabled,
                    )
                    observedTokens = rememberThemedControlStateTokens()
                }
            }
        }

        composeRule.waitForIdle()
        val frostedTokens = observedTokens
        assertNotNull(frostedTokens)
        assertEquals(expectedTokens, frostedTokens)

        // Reduced transparency disables both glassEnabled and frostedBackdrop immediately.
        glassEnabled = false
        composeRule.waitForIdle()
        val reducedTransparencyTokens = observedTokens
        assertNotNull(reducedTransparencyTokens)
        assertEquals(expectedTokens, reducedTransparencyTokens)
        assertNotEquals(frostedTokens, reducedTransparencyTokens)

        // Re-enabling glass outside a frosted host resolves non-frosted glass tokens.
        inFrostedHost = false
        glassEnabled = true
        composeRule.waitForIdle()
        assertEquals(expectedTokens, observedTokens)
    }

    @Test
    fun buttonsIconButtonsAndTextFieldHelpers_honorFrostedBackdropAndReducedTransparency() {
        var glassEnabled by mutableStateOf(true)
        var expectedTokens: ThemedControlStateTokens? = null
        var buttonColors: ButtonColors? = null
        var iconButtonColors: IconButtonColors? = null
        var containerOutlinedColors: ButtonColors? = null
        var containerOutlinedBorder: BorderStroke? = null
        var textFieldColors: TextFieldColors? = null
        var renderedDisabledButtonContent: Color? = null
        var renderedDisabledIconContent: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("aurora"),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(
                    LocalFrostedBackdropHost provides true,
                    LocalGlassEffectsEnabled provides glassEnabled,
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    expectedTokens = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = false,
                        frostedBackdrop = glassEnabled,
                        isLight = lp.isLight,
                        specularHighlight = lp.specularHighlight,
                        glassEnabled = glassEnabled,
                    )
                    buttonColors = resolveThemedButtonColors(
                        variant = ThemedButtonVariant.OUTLINED,
                        look = look,
                        colorScheme = cs,
                    )
                    iconButtonColors = resolveThemedIconButtonColors(
                        look = look,
                        colorScheme = cs,
                    )
                    containerOutlinedColors = themedContainerOutlinedButtonColors(
                        contentColor = look.outlinedButtonContent,
                        look = look,
                        colorScheme = cs,
                    )
                    containerOutlinedBorder = themedContainerOutlinedButtonBorder(
                        borderColor = look.outlinedButtonBorder,
                        enabled = false,
                        look = look,
                        colorScheme = cs,
                    )
                    textFieldColors = resolveThemedTextFieldColors(
                        look = look,
                        colorScheme = cs,
                    )
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = false,
                        playInteractionSound = false,
                    ) {
                        renderedDisabledButtonContent = LocalContentColor.current
                        Text("Disabled Outlined")
                    }
                    ThemedIconButton(
                        onClick = {},
                        enabled = false,
                        playInteractionSound = false,
                    ) {
                        renderedDisabledIconContent = LocalContentColor.current
                        Text("X")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val frostedExpected = requireNotNull(expectedTokens)
        assertEquals(frostedExpected.buttonOutlinedDisabledContentColor, buttonColors?.disabledContentColor)
        assertEquals(frostedExpected.iconButtonDisabledContentColor, iconButtonColors?.disabledContentColor)
        assertEquals(frostedExpected.buttonOutlinedDisabledContentColor, containerOutlinedColors?.disabledContentColor)
        assertEquals(
            frostedExpected.buttonOutlinedDisabledBorderColor,
            (containerOutlinedBorder?.brush as? SolidColor)?.value,
        )
        assertEquals(frostedExpected.disabledSupportingTextColor, textFieldColors?.disabledSupportingTextColor)
        assertEquals(frostedExpected.errorSupportingTextColor, textFieldColors?.errorSupportingTextColor)
        assertEquals(frostedExpected.buttonOutlinedDisabledContentColor, renderedDisabledButtonContent)
        assertEquals(frostedExpected.iconButtonDisabledContentColor, renderedDisabledIconContent)

        // Toggle reduced transparency and verify every helper and control updates immediately.
        glassEnabled = false
        composeRule.waitForIdle()
        val opaqueExpected = requireNotNull(expectedTokens)
        assertEquals(opaqueExpected.buttonOutlinedDisabledContentColor, buttonColors?.disabledContentColor)
        assertEquals(opaqueExpected.iconButtonDisabledContentColor, iconButtonColors?.disabledContentColor)
        assertEquals(opaqueExpected.buttonOutlinedDisabledContentColor, containerOutlinedColors?.disabledContentColor)
        assertEquals(
            opaqueExpected.buttonOutlinedDisabledBorderColor,
            (containerOutlinedBorder?.brush as? SolidColor)?.value,
        )
        assertEquals(opaqueExpected.disabledSupportingTextColor, textFieldColors?.disabledSupportingTextColor)
        assertEquals(opaqueExpected.errorSupportingTextColor, textFieldColors?.errorSupportingTextColor)
        assertEquals(opaqueExpected.buttonOutlinedDisabledContentColor, renderedDisabledButtonContent)
        assertEquals(opaqueExpected.iconButtonDisabledContentColor, renderedDisabledIconContent)
    }

    @Test
    fun themedChipAndChipHelpers_preserveAccentOverrideWithFrostedAndReducedTransparencyCalibration() {
        var glassEnabled by mutableStateOf(true)
        var baseTokens: ThemedControlStateTokens? = null
        var accentTokens: ThemedControlStateTokens? = null
        var expectedAccentTokens: ThemedControlStateTokens? = null
        var filterChipColors: SelectableChipColors? = null
        var expectedFilterChipColors: SelectableChipColors? = null
        var filterChipBorder: BorderStroke? = null
        var assistChipColors: ChipColors? = null
        var assistChipBorder: BorderStroke? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("aurora"),
                layout = LayoutPacks.SWISS,
            ) {
                CompositionLocalProvider(
                    LocalFrostedBackdropHost provides true,
                    LocalGlassEffectsEnabled provides glassEnabled,
                ) {
                    val baseLook = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    val accent = cs.error
                    val accentLook = resolveThemedChipAccentLook(baseLook, cs, accent)

                    baseTokens = rememberThemedControlStateTokens(look = baseLook, colorScheme = cs)
                    accentTokens = rememberThemedControlStateTokens(look = accentLook, colorScheme = cs)
                    val resolvedExpectedAccentTokens = ThemedControlStateTokens.resolve(
                        look = accentLook,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = false,
                        frostedBackdrop = glassEnabled,
                        isLight = lp.isLight,
                        specularHighlight = lp.specularHighlight,
                        glassEnabled = glassEnabled,
                    )
                    expectedAccentTokens = resolvedExpectedAccentTokens
                    filterChipColors = resolveThemedFilterChipColors(
                        selected = true,
                        look = accentLook,
                        colorScheme = cs,
                    )
                    expectedFilterChipColors = resolveThemedFilterChipColors(
                        selected = true,
                        look = accentLook,
                        colorScheme = cs,
                        stateTokens = resolvedExpectedAccentTokens,
                    )
                    filterChipBorder = resolveThemedFilterChipBorder(
                        enabled = false,
                        selected = true,
                        look = accentLook,
                        colorScheme = cs,
                    )
                    assistChipColors = resolveThemedAssistChipColors(
                        look = accentLook,
                        colorScheme = cs,
                        active = true,
                    )
                    assistChipBorder = resolveThemedAssistChipBorder(
                        enabled = false,
                        look = accentLook,
                        colorScheme = cs,
                        active = true,
                    )
                    ThemedChip(
                        label = "Accent Chip",
                        onClick = {},
                        selected = true,
                        enabled = false,
                        accent = accent,
                        playInteractionSound = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val frostedAccentExpected = requireNotNull(expectedAccentTokens)
        assertEquals(frostedAccentExpected, accentTokens)
        assertNotEquals(
            baseTokens?.chipDisabledSelectedContainerColor,
            accentTokens?.chipDisabledSelectedContainerColor,
        )
        assertEquals(expectedFilterChipColors, filterChipColors)
        assertEquals(
            frostedAccentExpected.chipDisabledSelectedBorderColor,
            (filterChipBorder?.brush as? SolidColor)?.value,
        )
        assertEquals(
            frostedAccentExpected.chipDisabledSelectedContainerColor,
            assistChipColors?.disabledContainerColor,
        )
        assertEquals(
            frostedAccentExpected.chipDisabledSelectedContentColor,
            assistChipColors?.disabledLabelColor,
        )
        assertEquals(
            frostedAccentExpected.chipDisabledSelectedBorderColor,
            (assistChipBorder?.brush as? SolidColor)?.value,
        )

        // Toggle reduced transparency and verify accent-overridden tokens update cleanly.
        glassEnabled = false
        composeRule.waitForIdle()
        val opaqueAccentExpected = requireNotNull(expectedAccentTokens)
        assertEquals(opaqueAccentExpected, accentTokens)
        assertEquals(expectedFilterChipColors, filterChipColors)
        assertEquals(
            opaqueAccentExpected.chipDisabledSelectedBorderColor,
            (filterChipBorder?.brush as? SolidColor)?.value,
        )
        assertEquals(
            opaqueAccentExpected.chipDisabledSelectedContainerColor,
            assistChipColors?.disabledContainerColor,
        )
        assertEquals(
            opaqueAccentExpected.chipDisabledSelectedBorderColor,
            (assistChipBorder?.brush as? SolidColor)?.value,
        )
    }
}
