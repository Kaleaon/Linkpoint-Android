package app.linkpoint.viewer.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedSurfaceTintComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedSurfaceTintUsesLocalThemedContainerBackgroundColorInBrutalistMode() {
        var brutalistFill = Color.Unspecified
        var brutalistFg = Color.Unspecified
        var brutalistHostBg = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                CompositionLocalProvider(
                    LocalContentColor provides cs.onPrimary,
                    LocalThemedContainerBackgroundColor provides cs.primary,
                ) {
                    brutalistFg = LocalContentColor.current
                    brutalistHostBg = cs.primary
                    brutalistFill = cs.themedSurfaceTint(brutalistFg, alpha = 0.12f)
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(1f, brutalistFill.alpha, 0.0001f)
        assertEquals(brutalistHostBg.copy(alpha = 1f), brutalistFill)
        assertTrue(
            "Brutalist header tint fill must meet 4.5:1 against onPrimary",
            ColorContrast.contrastRatio(brutalistFg, brutalistFill) >= ColorContrast.WCAG_AA_TEXT,
        )
    }

    @Test
    fun themedSurfaceTintRespectsThemedToolPanelHeaderActionsInHighContrastMode() {
        var hcFill = Color.Unspecified
        var hcFg = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
                highContrastOverride = true,
            ) {
                val cs = MaterialTheme.colorScheme
                ThemedToolPanel(
                    title = "Cockpit",
                    accentColor = cs.primary,
                    onClose = {},
                    headerActions = {
                        hcFg = LocalContentColor.current
                        hcFill = cs.themedSurfaceTint(hcFg, alpha = 0.12f)
                    },
                ) {}
            }
        }
        composeRule.waitForIdle()

        assertEquals(1f, hcFill.alpha, 0.0001f)
        assertTrue(
            "High Contrast panel header action tint must meet 7.0:1 against header content tint",
            ColorContrast.contrastRatio(hcFg, hcFill) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )
    }

    @Test
    fun themedSurfaceTintClampsOverHostBackdropInStandardMode() {
        var standardFill = Color.Unspecified
        var standardFg = Color.Unspecified
        var standardHostBg = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                CompositionLocalProvider(
                    LocalContentColor provides cs.onPrimary,
                    LocalThemedContainerBackgroundColor provides cs.primary,
                ) {
                    standardFg = LocalContentColor.current
                    standardHostBg = cs.primary
                    standardFill = cs.themedSurfaceTint(standardFg, alpha = 0.18f)
                }
            }
        }
        composeRule.waitForIdle()

        val composited = ColorContrast.compositeOver(standardFill, standardHostBg)
        assertTrue(
            "Standard mode themedSurfaceTint over primary host backdrop must meet 4.5:1",
            ColorContrast.contrastRatio(standardFg, composited) >= ColorContrast.WCAG_AA_TEXT,
        )
    }

    @Test
    fun terminalModeResolvesOpaqueSubtleContainerSurfaceAndBorderTints() {
        var terminalErrorContainer = Color.Unspecified
        var expectedErrorContainer = Color.Unspecified
        var terminalSurfaceTint = Color.Unspecified
        var terminalBorderTint = Color.Unspecified
        var standardErrorContainer = Color.Unspecified
        var standardBorderTint = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                expectedErrorContainer = cs.errorContainer
                terminalErrorContainer = cs.themedSubtleContainerTint(ContainerTone.ERROR)
                terminalSurfaceTint = cs.themedSurfaceTint(cs.primary, alpha = 0.16f)
                terminalBorderTint = cs.themedBorderTint(cs.primary, alpha = 0.45f)
                LinkpointStateBlock(
                    kind = StateBlockKind.ERROR,
                    title = "Connection failed",
                    message = "Unable to reach region host.",
                )
            }
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                standardErrorContainer = cs.themedSubtleContainerTint(ContainerTone.ERROR)
                standardBorderTint = cs.themedBorderTint(cs.primary, alpha = 0.45f)
            }
        }
        composeRule.waitForIdle()

        assertEquals(1f, terminalErrorContainer.alpha, 0.0001f)
        assertEquals(expectedErrorContainer, terminalErrorContainer)
        assertEquals(1f, terminalSurfaceTint.alpha, 0.0001f)
        assertEquals(1f, terminalBorderTint.alpha, 0.0001f)

        assertTrue("Standard themedSubtleContainerTint must stay translucent", standardErrorContainer.alpha < 1f)
        assertTrue("Standard themedBorderTint must stay translucent", standardBorderTint.alpha < 1f)
    }
}
