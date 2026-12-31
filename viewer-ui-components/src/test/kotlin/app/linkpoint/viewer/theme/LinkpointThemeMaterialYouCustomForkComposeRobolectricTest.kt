package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LinkpointThemeMaterialYouCustomForkComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun materialYouCustomForkKeepsLiveDynamicBackdropAndBadgeTokensWithContrastSafeOnPrimary() {
        var customTheme by mutableStateOf<CustomTheme?>(null)
        var capturedScheme: ColorScheme? = null
        var capturedExtra: LinkpointColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.MATERIAL_YOU,
                layout = LayoutPacks.M3_EXPRESSIVE,
                customTheme = customTheme,
                colorVisionMode = ColorVisionMode.DEUTERANOPIA,
            ) {
                capturedScheme = MaterialTheme.colorScheme
                capturedExtra = LocalLinkpoint.current
            }
        }
        composeRule.waitForIdle()

        val liveScheme = requireNotNull(capturedScheme)
        val liveExtra = requireNotNull(capturedExtra)

        val livePalette = CustomThemeCodec.paletteFromDynamicColors(
            scheme = liveScheme,
            extra = liveExtra,
            darkTheme = !liveExtra.isLight,
        )
        val forkedColors = CustomThemeCodec.fallbackColorsForPalette(livePalette).toMutableMap().apply {
            put("pri", "#102040")
        }
        customTheme = CustomTheme(
            version = CustomThemeCodec.SCHEMA_VERSION,
            active = true,
            name = "Material You Fork",
            colors = forkedColors,
        )
        composeRule.waitForIdle()

        val forkedScheme = requireNotNull(capturedScheme)
        val forkedExtra = requireNotNull(capturedExtra)

        assertNotNull(forkedScheme)
        assertEquals(liveExtra.sky1, forkedExtra.sky1)
        assertEquals(liveExtra.sky2, forkedExtra.sky2)
        assertEquals(liveExtra.ground, forkedExtra.ground)
        assertEquals(liveExtra.ground2, forkedExtra.ground2)
        assertEquals(liveExtra.badge, forkedExtra.badge)
        assertEquals(liveExtra.onBadge, forkedExtra.onBadge)
        assertEquals(liveExtra.info, forkedExtra.info)

        assertTrue(
            "Expected CVD-adapted status triad to remain distinct after primary override",
            ColorContrast.isStatusTriadDistinct(
                ok = forkedExtra.ok,
                warn = forkedExtra.warn,
                error = forkedScheme.error,
            ),
        )
        assertTrue(
            "Expected forked ok contrast >= 4.5 on surface",
            ColorContrast.contrastRatio(forkedExtra.ok, forkedScheme.surface) + 1e-6 >= ColorContrast.WCAG_AA_TEXT,
        )
        assertTrue(
            "Expected forked error contrast >= 4.5 on surface",
            ColorContrast.contrastRatio(forkedScheme.error, forkedScheme.surface) + 1e-6 >= ColorContrast.WCAG_AA_TEXT,
        )

        val onPriRatio = ColorContrast.contrastRatio(forkedScheme.onPrimary, forkedScheme.primary)
        assertTrue(
            "Expected forked onPrimary/primary contrast >= 4.5, got $onPriRatio",
            onPriRatio + 1e-6 >= ColorContrast.WCAG_AA_TEXT,
        )
    }
}
