package app.linkpoint.viewer.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SystemHighContrastComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkpointThemePropagatesHighContrastAndDisablesGlassAndBlur() {
        var highContrastOverride by mutableStateOf<Boolean?>(null)
        val effectsAllowingGlass = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            appBatterySaver = false,
            hardwareTier = DeviceHardwareTier.STANDARD,
            motionProfile = MotionProfile.STANDARD,
        )

        var observedHighContrast = true
        var observedGlass = false
        var observedBlur = false
        var observedLook: ResolvedLook? = null
        var observedTokens: ThemedControlStateTokens? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aero"),
                layout = LayoutPacks.byKey("liquid_glass"),
                glassEffectsEnabled = true,
                uiEffectsState = effectsAllowingGlass,
                highContrastOverride = highContrastOverride,
            ) {
                observedHighContrast = LocalHighContrastEnabled.current
                observedGlass = LocalGlassEffectsEnabled.current
                observedBlur = LocalBackdropBlurEnabled.current
                observedLook = LocalLinkpointLook.current
                observedTokens = rememberThemedControlStateTokens()
            }
        }

        composeRule.waitForIdle()
        assertFalse("Default high contrast must be false when system contrast is standard", observedHighContrast)
        assertTrue("Glass effects must stay enabled when high contrast is off", observedGlass)
        assertTrue("Backdrop blur must stay enabled when high contrast is off", observedBlur)
        assertEquals(ThemedControlStateTokens.DISABLED_ALPHA, observedTokens?.disabledAlpha ?: 0f, 0.0001f)

        highContrastOverride = true
        composeRule.waitForIdle()
        assertTrue("LocalHighContrastEnabled must reflect highContrastOverride=true", observedHighContrast)
        assertFalse("Glass effects must be disabled when high contrast is active", observedGlass)
        assertFalse("Backdrop blur must be disabled when high contrast is active", observedBlur)
        val hcLook = requireNotNull(observedLook)
        assertEquals(1.0f, hcLook.cardSurface.alpha, 0.0001f)
        assertEquals(1.0f, hcLook.panelSurface.alpha, 0.0001f)
        assertEquals(1.0f, hcLook.hudOverlaySurfaceAlpha, 0.0001f)
        assertTrue(hcLook.controlBorderWidth >= 2.dp)
        assertFalse(hcLook.paletteBlurEnabled)
        val hcTokens = requireNotNull(observedTokens)
        assertTrue(hcTokens.disabledAlpha > ThemedControlStateTokens.DISABLED_ALPHA)
        assertTrue(hcTokens.disabledAlpha < 1.0f)

        highContrastOverride = false
        composeRule.waitForIdle()
        assertFalse("LocalHighContrastEnabled must recompose back to false", observedHighContrast)
        assertTrue("Glass effects must re-enable when high contrast turns off", observedGlass)
        assertTrue("Backdrop blur must re-enable when high contrast turns off", observedBlur)
        assertEquals(ThemedControlStateTokens.DISABLED_ALPHA, observedTokens.disabledAlpha, 0.0001f)
    }
}
