package app.linkpoint.viewer.theme

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossWeights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Unit tests for [FrutigerAeroAccessibilityPolicy] and high-contrast rim calibration in
 * [resolveFrutigerAeroGlossWeights].
 */
class FrutigerAeroAccessibilityPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun policyFlagsMatchStandardReducedEffectsAndHighContrastModes() {
        val palette = Palettes.byKey("aero")
        val csStd = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO, highContrast = false)
        val lpStd = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO, csStd, highContrast = false)
        val lookStd = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, csStd, lpStd, highContrast = false)

        val csHc = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO, highContrast = true)
        val lpHc = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO, csHc, highContrast = true)
        val lookHc = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, csHc, lpHc, highContrast = true)

        assertEquals(SurfaceTreatment.GLOSS, lookStd.surfaceTreatment)
        assertEquals(SurfaceTreatment.STANDARD, lookHc.surfaceTreatment)

        val standard = FrutigerAeroAccessibilityPolicy.from(lookStd, glassEnabled = true)
        assertFalse(standard.highContrast)
        assertTrue(standard.glassEnabled)
        assertEquals(ColorContrast.WCAG_AA_TEXT, standard.textFloor, 1e-6)
        assertEquals(ColorContrast.WCAG_AA_CHROME, standard.chromeFloor, 1e-6)
        assertTrue(standard.allowOrbGloss)
        assertFalse(standard.forceOpaqueContainer)

        val reducedEffects = FrutigerAeroAccessibilityPolicy.from(lookStd, glassEnabled = false)
        assertFalse(reducedEffects.highContrast)
        assertFalse(reducedEffects.glassEnabled)
        assertEquals(ColorContrast.WCAG_AA_TEXT, reducedEffects.textFloor, 1e-6)
        assertEquals(ColorContrast.WCAG_AA_CHROME, reducedEffects.chromeFloor, 1e-6)
        assertFalse(reducedEffects.allowOrbGloss)
        assertTrue(reducedEffects.forceOpaqueContainer)

        for (glassEnabled in listOf(true, false)) {
            val hc = FrutigerAeroAccessibilityPolicy.from(lookHc, glassEnabled = glassEnabled)
            assertTrue(hc.highContrast)
            assertEquals(glassEnabled, hc.glassEnabled)
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, hc.textFloor, 1e-6)
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, hc.chromeFloor, 1e-6)
            assertFalse(hc.allowOrbGloss)
            assertTrue(hc.forceOpaqueContainer)
        }

        // Explicit highContrast override must suppress orb gloss and raise contrast floors
        // even when look itself was resolved with highContrast = false.
        val overrideHc = FrutigerAeroAccessibilityPolicy.from(
            look = lookStd,
            glassEnabled = true,
            highContrast = true,
        )
        assertTrue(overrideHc.highContrast)
        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, overrideHc.textFloor, 1e-6)
        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, overrideHc.chromeFloor, 1e-6)
        assertFalse(overrideHc.allowOrbGloss)
        assertTrue(overrideHc.forceOpaqueContainer)
    }

    @Test
    fun nonGlossLayoutPacksNeverEnableAeroOrbGloss() {
        val palette = Palettes.byKey("aero")
        val nonAeroPacks = listOf(
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.PIP_BOY,
            LayoutPacks.STARGATE,
            LayoutPacks.RULE_RAIL,
        )
        for (pack in nonAeroPacks) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, lp, highContrast = false)
            val policy = FrutigerAeroAccessibilityPolicy.from(look, glassEnabled = true)
            assertFalse(
                "Expected allowOrbGloss=false for non-Aero pack ${pack.key}",
                policy.allowOrbGloss,
            )
            assertFalse(policy.forceOpaqueContainer)
        }
    }

    @Test
    fun glossWeightsHonorCustomMinRimRatioAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, cs, lp, highContrast = highContrast)
                val policy = FrutigerAeroAccessibilityPolicy.from(look, glassEnabled = !highContrast)
                val weights = resolveFrutigerAeroGlossWeights(
                    base = cs.surface.copy(alpha = 0.85f),
                    accent = cs.secondary,
                    glassEnabled = policy.allowOrbGloss,
                    minRimRatio = policy.chromeFloor,
                )
                val ratio = ColorContrast.contrastRatio(weights.outerRimColor, weights.effectiveBase.copy(alpha = 1f))
                if (ratio + 0.01 < policy.chromeFloor) {
                    failures += "${palette.key}(hc=$highContrast): rim=${"%.2f".format(ratio)}:1 < ${policy.chromeFloor}:1"
                }
                if (policy.forceOpaqueContainer && weights.effectiveBase.alpha != 1f) {
                    failures += "${palette.key}(hc=$highContrast): expected opaque effectiveBase, got alpha=${weights.effectiveBase.alpha}"
                }
            }
        }
        assertTrue(
            "FrutigerAeroGlossWeights rim contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
