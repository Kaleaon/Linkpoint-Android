package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.ChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceDecorationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM accessibility matrix tests for frosted split chrome and PSP XMB hinge spacer helpers in
 * `AdaptiveNonWorldSplitHost.kt` across all `(glassEnabled, highContrast)` states and layout packs.
 */
class PspXmbSplitChromePolicyTest {

    private val expectedFrostedNavChromes = setOf(
        NavChrome.LIQUID_GLASS,
        NavChrome.BOTTOM_DOCK,
        NavChrome.ORBITAL_HUD,
        NavChrome.PSP_XMB,
    )

    @Test
    fun resolveFrostedSplitChrome_gatesAllFrostedPacksOnGlassEnabledAndHighContrast() {
        val frostedPacks = LayoutPacks.ALL.filter { it.navChrome in expectedFrostedNavChromes }
        assertEquals(
            "Expected all four frosted layout packs (LIQUID_GLASS, BOTTOM_DOCK, ORBITAL_HUD, PSP_XMB)",
            expectedFrostedNavChromes,
            frostedPacks.map { it.navChrome }.toSet(),
        )

        for (pack in frostedPacks) {
            assertTrue(
                "${pack.key} (glass enabled, normal contrast) should use frosted split chrome",
                resolveFrostedSplitChrome(
                    pack = pack,
                    glassEnabled = true,
                    highContrast = false,
                ),
            )
            assertFalse(
                "${pack.key} High Contrast with glass enabled must fall back to opaque split chrome fills",
                resolveFrostedSplitChrome(
                    pack = pack,
                    glassEnabled = true,
                    highContrast = true,
                ),
            )
            assertFalse(
                "${pack.key} Reduced Transparency with normal contrast must fall back to opaque split chrome fills",
                resolveFrostedSplitChrome(
                    pack = pack,
                    glassEnabled = false,
                    highContrast = false,
                ),
            )
            assertFalse(
                "${pack.key} High Contrast with Reduced Transparency must fall back to opaque split chrome fills",
                resolveFrostedSplitChrome(
                    pack = pack,
                    glassEnabled = false,
                    highContrast = true,
                ),
            )
        }
    }

    @Test
    fun resolveFrostedSplitChrome_staysAlignedWithChromeSurfaceDecorationKindAcrossAllPacks() {
        for (pack in LayoutPacks.ALL) {
            for (glassEnabled in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    val useFrosted = resolveFrostedSplitChrome(
                        pack = pack,
                        glassEnabled = glassEnabled,
                        highContrast = highContrast,
                    )
                    val isFrostedDecoration = resolveChromeSurfaceDecorationKind(
                        pack = pack,
                        glassEnabled = glassEnabled,
                        highContrast = highContrast,
                    ) == ChromeSurfaceDecorationKind.FROSTED
                    assertEquals(
                        "${pack.key} frosted split chrome must match ChromeSurfaceDecorationKind.FROSTED for glassEnabled=$glassEnabled, highContrast=$highContrast",
                        isFrostedDecoration,
                        useFrosted,
                    )
                }
            }
        }
    }

    @Test
    fun nonFrostedPacks_includingFrutigerAero_neverEnableFrostedSplitChrome() {
        val nonFrostedPacks = LayoutPacks.ALL.filter { it.navChrome !in expectedFrostedNavChromes }
        assertTrue("Expected non-frosted layout packs as control cases", nonFrostedPacks.isNotEmpty())
        assertTrue(
            "Expected FRUTIGER_AERO (GLOSS) in non-frosted control cases",
            nonFrostedPacks.any { it.navChrome == NavChrome.FRUTIGER_AERO },
        )

        for (pack in nonFrostedPacks) {
            for (glassEnabled in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    assertFalse(
                        "${pack.key} must not enable frosted split chrome (glassEnabled=$glassEnabled, highContrast=$highContrast)",
                        resolveFrostedSplitChrome(
                            pack = pack,
                            glassEnabled = glassEnabled,
                            highContrast = highContrast,
                        ),
                    )
                }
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
    fun nonPspPacks_neverEnableTransparentHingeSpacer() {
        val nonPspPacks = LayoutPacks.ALL.filter { it.navChrome != NavChrome.PSP_XMB }
        assertTrue("Expected non-PSP layout packs as control cases", nonPspPacks.isNotEmpty())

        for (pack in nonPspPacks) {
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
