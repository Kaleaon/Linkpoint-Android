package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.chromeSurfaceUsesShaderBackdrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM accessibility matrix tests for PSP XMB split chrome helpers in
 * `AdaptiveNonWorldSplitHost.kt` across all `(glassEnabled, highContrast)` states.
 */
class PspXmbSplitChromePolicyTest {

    @Test
    fun resolvePspXmbFrostedSplitChrome_gatesOnGlassEnabledAndHighContrast() {
        val pspXmb = LayoutPacks.PSP_XMB

        assertTrue(
            "Standard PSP XMB (glass enabled, normal contrast) should use frosted split chrome",
            resolvePspXmbFrostedSplitChrome(
                pack = pspXmb,
                glassEnabled = true,
                highContrast = false,
            ),
        )
        assertFalse(
            "High Contrast with glass enabled must fall back to opaque split chrome fills",
            resolvePspXmbFrostedSplitChrome(
                pack = pspXmb,
                glassEnabled = true,
                highContrast = true,
            ),
        )
        assertFalse(
            "Reduced Transparency with normal contrast must fall back to opaque split chrome fills",
            resolvePspXmbFrostedSplitChrome(
                pack = pspXmb,
                glassEnabled = false,
                highContrast = false,
            ),
        )
        assertFalse(
            "High Contrast with Reduced Transparency must fall back to opaque split chrome fills",
            resolvePspXmbFrostedSplitChrome(
                pack = pspXmb,
                glassEnabled = false,
                highContrast = true,
            ),
        )
    }

    @Test
    fun resolvePspXmbFrostedSplitChrome_staysAlignedWithShaderBackdropPolicy() {
        for (glassEnabled in listOf(false, true)) {
            for (highContrast in listOf(false, true)) {
                val useFrosted = resolvePspXmbFrostedSplitChrome(
                    pack = LayoutPacks.PSP_XMB,
                    glassEnabled = glassEnabled,
                    highContrast = highContrast,
                )
                val usesShader = chromeSurfaceUsesShaderBackdrop(
                    pack = LayoutPacks.PSP_XMB,
                    glassEnabled = glassEnabled,
                    highContrast = highContrast,
                )
                assertEquals(
                    "PSP_XMB frosted split chrome must match chromeSurfaceUsesShaderBackdrop for glassEnabled=$glassEnabled, highContrast=$highContrast",
                    usesShader,
                    useFrosted,
                )
            }
        }
    }

    @Test
    fun resolveNonWorldSplitHingeSpacerColor_keepsPspXmbTransparentOutsideHighContrast() {
        assertEquals(
            "Normal contrast PSP XMB should keep hinge spacer transparent over silk wave backdrop",
            Color.Transparent,
            resolveNonWorldSplitHingeSpacerColor(
                navChrome = NavChrome.PSP_XMB,
                highContrast = false,
            ),
        )
        assertEquals(
            "High Contrast PSP XMB should defer to FoldableTwoPaneScaffold opaque background",
            Color.Unspecified,
            resolveNonWorldSplitHingeSpacerColor(
                navChrome = NavChrome.PSP_XMB,
                highContrast = true,
            ),
        )
    }

    @Test
    fun nonPspPacks_neverEnablePspXmbFrostedSplitChromeOrTransparentHingeSpacer() {
        val nonPspPacks = LayoutPacks.ALL.filter { it.navChrome != NavChrome.PSP_XMB }
        assertTrue("Expected non-PSP layout packs as control cases", nonPspPacks.isNotEmpty())

        for (pack in nonPspPacks) {
            for (glassEnabled in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    assertFalse(
                        "${pack.key} must not enable PSP XMB frosted split chrome (glassEnabled=$glassEnabled, highContrast=$highContrast)",
                        resolvePspXmbFrostedSplitChrome(
                            pack = pack,
                            glassEnabled = glassEnabled,
                            highContrast = highContrast,
                        ),
                    )
                }
            }
            for (highContrast in listOf(false, true)) {
                assertEquals(
                    "${pack.key} must keep Color.Unspecified hinge spacer (highContrast=$highContrast)",
                    Color.Unspecified,
                    resolveNonWorldSplitHingeSpacerColor(
                        navChrome = pack.navChrome,
                        highContrast = highContrast,
                    ),
                )
            }
        }
    }
}
