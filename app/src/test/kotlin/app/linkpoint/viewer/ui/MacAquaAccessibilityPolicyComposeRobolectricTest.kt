package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Offline Compose Robolectric verification of [MacAquaAccessibilityPolicy] across
 * [macAquaPinstripe], [macAquaPorcelainSurface], [macAquaGel], [MacAquaTrafficLightOrbButton],
 * and [DesktopMenuBar] under standard, reduced-effects, and High-Contrast modes.
 */
@RunWith(RobolectricTestRunner::class)
class MacAquaAccessibilityPolicyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aquaModifiersAndTrafficLightsTransitionCleanlyAcrossStandardReducedEffectsAndHighContrast() {
        var highContrast by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var capturedPolicy: MacAquaAccessibilityPolicy? = null
        var capturedTreatment: SurfaceTreatment? = null
        var capturedMenuColors: MacAquaMenuBarColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    val hc = LocalHighContrastEnabled.current
                    val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
                    assertEquals(highContrast, hc)
                    capturedPolicy = policy
                    capturedTreatment = look.surfaceTreatment
                    capturedMenuColors = resolveMacAquaMenuBarColors(cs, policy)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(120.dp, 36.dp)
                                .macAquaPinstripe()
                                .testTag("aqua_pinstripe_box"),
                        ) {
                            Text("Pinstripe")
                        }
                        Box(
                            modifier = Modifier
                                .size(120.dp, 48.dp)
                                .macAquaPorcelainSurface(cornerRadius = 12.dp)
                                .testTag("aqua_porcelain_box"),
                        ) {
                            Text("Porcelain")
                        }
                        Box(
                            modifier = Modifier
                                .size(120.dp, 40.dp)
                                .macAquaGel(base = cs.primary, highlight = lp.specularHighlight)
                                .testTag("aqua_gel_box"),
                        ) {
                            Text("Gel")
                        }
                        MacAquaTrafficLightOrbButton(
                            dotColor = cs.error,
                            rimBackground = cs.surfaceContainerHigh,
                            contentDescription = "Close",
                            onClick = {},
                            modifier = Modifier.testTag("aqua_traffic_light_close"),
                        )
                    }
                }
            }
        }

        // 1. Standard mode: AQUA_PORCELAIN with pinstripe, porcelain highlights, and gel specular enabled
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("aqua_pinstripe_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_porcelain_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_gel_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_traffic_light_close").assertIsDisplayed()
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, capturedTreatment)
        val stdPolicy = requireNotNull(capturedPolicy)
        assertTrue(stdPolicy.allowPinstripe)
        assertTrue(stdPolicy.allowPorcelainHighlights)
        assertTrue(stdPolicy.allowGelSpecular)
        assertEquals(ColorContrast.WCAG_AA_TEXT, stdPolicy.textFloor, 1e-6)
        assertNotNull(capturedMenuColors)

        // 2. Reduced-effects mode: glassEnabled = false disables decorative effects while keeping AA floors
        glassEnabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("aqua_pinstripe_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_porcelain_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_gel_box").assertIsDisplayed()
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, capturedTreatment)
        val reducedPolicy = requireNotNull(capturedPolicy)
        assertFalse(reducedPolicy.allowPinstripe)
        assertFalse(reducedPolicy.allowPorcelainHighlights)
        assertFalse(reducedPolicy.allowGelSpecular)
        assertTrue(reducedPolicy.forceOpaqueContainer)
        assertEquals(ColorContrast.WCAG_AA_TEXT, reducedPolicy.textFloor, 1e-6)

        // 3. High-Contrast mode: downgrades AQUA_PORCELAIN -> STANDARD and raises floors to 7.0 / 4.5
        glassEnabled = true
        highContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("aqua_pinstripe_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_porcelain_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_gel_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_traffic_light_close").assertIsDisplayed()
        assertEquals(SurfaceTreatment.STANDARD, capturedTreatment)
        val hcPolicy = requireNotNull(capturedPolicy)
        assertFalse(hcPolicy.allowPinstripe)
        assertFalse(hcPolicy.allowPorcelainHighlights)
        assertFalse(hcPolicy.allowGelSpecular)
        assertTrue(hcPolicy.forceOpaqueContainer)
        assertEquals(7.0, hcPolicy.textFloor, 1e-6)
        assertEquals(4.5, hcPolicy.chromeFloor, 1e-6)
    }
}
