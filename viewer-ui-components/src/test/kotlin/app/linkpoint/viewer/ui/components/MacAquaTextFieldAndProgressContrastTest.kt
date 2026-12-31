package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG 2.2 AA and High Contrast unit tests for [resolveMacAquaTextFieldColors] and
 * [resolveMacAquaProgressColors] across all 64 canonical palettes in light, dark, glass-on,
 * glass-off, standard, and high-contrast configurations.
 */
class MacAquaTextFieldAndProgressContrastTest {

    @Test
    fun resolveMacAquaTextFieldColorsMeetsWcagAndHighContrastFloorsAcrossAll64Palettes() {
        val aqua = LayoutPacks.MAC_AQUA
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val hostSurface = cs.surface.copy(alpha = 1f)

            for (glassEnabled in listOf(true, false)) {
                for (highContrast in listOf(false, true)) {
                    val policy = MacAquaAccessibilityPolicy.from(
                        highContrast = highContrast,
                        glassEnabled = glassEnabled,
                    )
                    val textFloor = policy.textFloor
                    val chromeFloor = policy.chromeFloor
                    val colors = resolveMacAquaTextFieldColors(
                        look = look,
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        glassEnabled = glassEnabled,
                        highContrast = highContrast,
                    )

                    val tag = "${palette.key} (glass=$glassEnabled, hc=$highContrast)"

                    // Text contrast against well container
                    assertContrast(tag, "textColor", colors.textColor, colors.containerColor, textFloor)
                    assertContrast(tag, "placeholderColor", colors.placeholderColor, colors.containerColor, textFloor)
                    assertContrast(tag, "errorTextColor", colors.errorTextColor, colors.errorContainerColor, textFloor)
                    assertContrast(tag, "errorPlaceholderColor", colors.errorPlaceholderColor, colors.errorContainerColor, textFloor)

                    // External label and supporting text contrast against host surface
                    assertContrast(tag, "focusedLabelColor", colors.focusedLabelColor, hostSurface, textFloor)
                    assertContrast(tag, "unfocusedLabelColor", colors.unfocusedLabelColor, hostSurface, textFloor)
                    assertContrast(tag, "errorLabelColor", colors.errorLabelColor, hostSurface, textFloor)
                    assertContrast(tag, "supportingTextColor", colors.supportingTextColor, hostSurface, textFloor)
                    assertContrast(tag, "errorSupportingTextColor", colors.errorSupportingTextColor, hostSurface, textFloor)

                    // Disabled text / labels / icons / borders meet chrome floor
                    assertContrast(tag, "disabledTextColor", colors.disabledTextColor, colors.disabledContainerColor, chromeFloor)
                    assertContrast(tag, "disabledPlaceholderColor", colors.disabledPlaceholderColor, colors.disabledContainerColor, chromeFloor)
                    assertContrast(tag, "disabledLabelColor", colors.disabledLabelColor, hostSurface, chromeFloor)
                    assertContrast(tag, "disabledSupportingTextColor", colors.disabledSupportingTextColor, hostSurface, chromeFloor)

                    // Borders meet chrome floor against both container and host surface
                    assertContrast(tag, "unfocusedBorderColor vs container", colors.unfocusedBorderColor, colors.containerColor, chromeFloor)
                    assertContrast(tag, "unfocusedBorderColor vs surface", colors.unfocusedBorderColor, hostSurface, chromeFloor)
                    assertContrast(tag, "focusedBorderColor vs container", colors.focusedBorderColor, colors.containerColor, chromeFloor)
                    assertContrast(tag, "focusedBorderColor vs surface", colors.focusedBorderColor, hostSurface, chromeFloor)
                    assertContrast(tag, "disabledBorderColor vs container", colors.disabledBorderColor, colors.disabledContainerColor, chromeFloor)
                    assertContrast(tag, "disabledBorderColor vs surface", colors.disabledBorderColor, hostSurface, chromeFloor)
                    assertContrast(tag, "errorBorderColor vs container", colors.errorBorderColor, colors.errorContainerColor, chromeFloor)
                    assertContrast(tag, "errorBorderColor vs surface", colors.errorBorderColor, hostSurface, chromeFloor)

                    // Icons and cursors meet chrome floor
                    assertContrast(tag, "leadingIconColor", colors.leadingIconColor, colors.containerColor, chromeFloor)
                    assertContrast(tag, "disabledIconColor", colors.disabledIconColor, colors.disabledContainerColor, chromeFloor)
                    assertContrast(tag, "errorIconColor", colors.errorIconColor, colors.errorContainerColor, chromeFloor)
                    assertContrast(tag, "cursorColor", colors.cursorColor, colors.containerColor, chromeFloor)
                    assertContrast(tag, "errorCursorColor", colors.errorCursorColor, colors.errorContainerColor, chromeFloor)

                    // Policy-gated reduced-effects / High-Contrast opaque fallback invariants
                    if (!policy.allowGelSpecular) {
                        assertEquals("$tag containerColor must be opaque", 1f, colors.containerColor.alpha, 1e-6f)
                        assertEquals("$tag disabledContainerColor must be opaque", 1f, colors.disabledContainerColor.alpha, 1e-6f)
                        assertEquals("$tag errorContainerColor must be opaque", 1f, colors.errorContainerColor.alpha, 1e-6f)
                        assertEquals("$tag innerShadowColor must be transparent when specular disallowed", 0f, colors.innerShadowColor.alpha, 1e-6f)
                        assertEquals("$tag bottomCatchlightColor must be transparent when specular disallowed", 0f, colors.bottomCatchlightColor.alpha, 1e-6f)
                        assertEquals("$tag focusHaloColor must be opaque when specular disallowed", 1f, colors.focusHaloColor.alpha, 1e-6f)
                        assertEquals("$tag errorFocusHaloColor must be opaque when specular disallowed", 1f, colors.errorFocusHaloColor.alpha, 1e-6f)
                        assertContrast(tag, "opaque focusHaloColor", colors.focusHaloColor, hostSurface, chromeFloor)
                        assertContrast(tag, "opaque errorFocusHaloColor", colors.errorFocusHaloColor, hostSurface, chromeFloor)
                    } else {
                        assertTrue("$tag innerShadowColor should be visible when specular allowed", colors.innerShadowColor.alpha > 0f)
                        assertTrue("$tag focusHaloColor should be translucent when specular allowed", colors.focusHaloColor.alpha in 0.1f..0.9f)
                    }
                }
            }
        }
    }

    @Test
    fun resolveMacAquaProgressColorsMeetsWcagChromeFloorsAndOpaqueFallbacksAcrossAll64Palettes() {
        val aqua = LayoutPacks.MAC_AQUA
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val hostSurface = cs.surface.copy(alpha = 1f)

            for (glassEnabled in listOf(true, false)) {
                for (highContrast in listOf(false, true)) {
                    val policy = MacAquaAccessibilityPolicy.from(
                        highContrast = highContrast,
                        glassEnabled = glassEnabled,
                    )
                    val chromeFloor = policy.chromeFloor
                    val colors = resolveMacAquaProgressColors(
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        color = cs.primary,
                        trackColor = lp.trackFill,
                        glassEnabled = glassEnabled,
                        highContrast = highContrast,
                    )

                    val tag = "${palette.key} (glass=$glassEnabled, hc=$highContrast)"

                    assertContrast(tag, "trackBorder vs trackFill", colors.trackBorder, colors.trackFill, chromeFloor)
                    assertContrast(tag, "trackBorder vs hostSurface", colors.trackBorder, hostSurface, chromeFloor)
                    assertContrast(tag, "activeFlatFill vs trackFill", colors.activeFlatFill, colors.trackFill, chromeFloor)
                    assertContrast(tag, "activeFlatFill vs hostSurface", colors.activeFlatFill, hostSurface, chromeFloor)
                    assertContrast(tag, "activeGel.base vs trackFill", colors.activeGel.base.copy(alpha = 1f), colors.trackFill, chromeFloor)
                    assertContrast(tag, "activeGel.base vs hostSurface", colors.activeGel.base.copy(alpha = 1f), hostSurface, chromeFloor)

                    assertEquals("$tag stripeColor must be opaque", 1f, colors.stripeColor.alpha, 1e-6f)
                    val compositedStripe = ColorContrast.compositeOver(colors.stripeColor, colors.activeFlatFill)
                    assertContrast(tag, "composited stripeColor vs activeFlatFill", compositedStripe, colors.activeFlatFill, chromeFloor)

                    if (!policy.allowGelSpecular) {
                        assertEquals("$tag trackFill must be opaque", 1f, colors.trackFill.alpha, 1e-6f)
                        assertEquals("$tag trackBorder must be opaque", 1f, colors.trackBorder.alpha, 1e-6f)
                        assertEquals("$tag trackInnerShadow must be transparent", 0f, colors.trackInnerShadow.alpha, 1e-6f)
                        assertEquals("$tag activeFlatFill must be opaque", 1f, colors.activeFlatFill.alpha, 1e-6f)
                        assertEquals("$tag activeGel.highlight must be transparent", 0f, colors.activeGel.highlight.alpha, 1e-6f)
                        val flatPalette = macAquaGelColorStops(
                            base = colors.activeGel.base,
                            highlight = colors.activeGel.highlight,
                            glassEnabled = policy.allowGelSpecular,
                        )
                        assertEquals(colors.activeGel.base, flatPalette.flatFillColor)
                        assertTrue(flatPalette.specularStops.isEmpty())
                    } else {
                        assertTrue("$tag trackInnerShadow should be visible when specular allowed", colors.trackInnerShadow.alpha > 0f)
                        val gelPalette = macAquaGelColorStops(
                            base = colors.activeGel.base,
                            highlight = colors.activeGel.highlight,
                            glassEnabled = policy.allowGelSpecular,
                        )
                        assertTrue(gelPalette.bodyStops.isNotEmpty())
                        assertTrue(gelPalette.specularStops.isNotEmpty())
                    }
                }
            }
        }
    }

    private fun assertContrast(
        tag: String,
        tokenName: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg.copy(alpha = 1f), bg.copy(alpha = 1f))
        assertTrue(
            "$tag $tokenName contrast $ratio < $minRatio",
            ratio >= minRatio - 0.01,
        )
    }
}
