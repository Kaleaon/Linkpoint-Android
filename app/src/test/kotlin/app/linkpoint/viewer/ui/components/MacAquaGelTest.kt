package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.resolveMacAquaTabGelStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacAquaGelTest {

    private val baseRgb = Color(red = 0.16f, green = 0.48f, blue = 0.92f, alpha = 1.0f)
    private val highlight = Color.White
    private val alphaTolerance = 1f / 255f

    @Test
    fun opaqueBaseWithGlassEnabledPreservesExactReferenceAlphas() {
        val palette = macAquaGelColorStops(
            base = baseRgb,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(3, palette.bodyStops.size)
        assertEquals(0.0f, palette.bodyStops[0].first, 1e-6f)
        assertEquals(0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(0.55f, palette.bodyStops[1].first, 1e-6f)
        assertEquals(1.0f, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(1.0f, palette.bodyStops[2].first, 1e-6f)
        assertEquals(0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(2, palette.specularStops.size)
        assertEquals(0.46f, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f, palette.specularStops[1].alpha, alphaTolerance)

        assertEquals(2, palette.bottomBounceStops.size)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun nearOpaqueDockAlphaScalesAllStopsProportionally() {
        val base = baseRgb.copy(alpha = 0.92f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(base.alpha * 0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(base.alpha, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(base.alpha * 0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(0.46f * base.alpha, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f * base.alpha, palette.specularStops[1].alpha, alphaTolerance)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f * base.alpha, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun disabledChipAlphaScalesAllStopsWithoutClobberingAlpha() {
        val base = baseRgb.copy(alpha = 0.38f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(base.alpha * 0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(base.alpha, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(base.alpha * 0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(0.46f * base.alpha, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f * base.alpha, palette.specularStops[1].alpha, alphaTolerance)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f * base.alpha, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun zeroAlphaBaseResolvesEveryStopAndHighlightToZero() {
        val base = baseRgb.copy(alpha = 0.0f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        for ((_, color) in palette.bodyStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
        for (color in palette.specularStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
        for (color in palette.bottomBounceStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
    }

    @Test
    fun glassDisabledReturnsFlatBaseFillAndOmitsSpecularHighlights() {
        for (alpha in listOf(1.0f, 0.92f, 0.38f, 0.0f)) {
            val base = baseRgb.copy(alpha = alpha)
            val palette = macAquaGelColorStops(
                base = base,
                highlight = highlight,
                glassEnabled = false,
            )

            assertEquals(base, palette.flatFillColor)
            assertTrue(palette.bodyStops.isEmpty())
            assertTrue(palette.specularStops.isEmpty())
            assertTrue(palette.bottomBounceStops.isEmpty())
        }
    }

    @Test
    fun resolveMacAquaButtonGelStyleAttenuatesLightContainersAndDeepensWhenPressedAcrossAllPalettes() {
        val aqua = LayoutPacks.MAC_AQUA
        assertEquals(64, Palettes.ALL.size)
        var sawLightContainer = false
        var sawDarkContainer = false

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)

            val variants = listOf(
                Triple("PRIMARY", look.primaryButtonContainer, look.primaryButtonContent),
                Triple("TONAL", look.tonalButtonContainer, look.tonalButtonContent),
            )

            for ((label, containerColor, contentColor) in variants) {
                val unpressed = resolveMacAquaButtonGelStyle(
                    containerColor = containerColor,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                    foreground = contentColor,
                    alternateForeground = cs.onSurface,
                    pressed = false,
                )
                val pressed = resolveMacAquaButtonGelStyle(
                    containerColor = containerColor,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                    foreground = contentColor,
                    alternateForeground = cs.onSurface,
                    pressed = true,
                )

                assertEquals(
                    "Default Aqua button gel corner radius must be 999.dp (${palette.key} $label)",
                    999.dp,
                    unpressed.cornerRadius,
                )
                assertEquals(
                    "Pressed Aqua button gel corner radius must match 999.dp (${palette.key} $label)",
                    999.dp,
                    pressed.cornerRadius,
                )

                val containerLum = ColorContrast.relativeLuminance(containerColor)
                if (containerLum >= 0.45) {
                    sawLightContainer = true
                    assertTrue(
                        "Light $label container (${palette.key}) must attenuate specular highlight alpha",
                        unpressed.highlight.alpha < lp.specularHighlight.alpha,
                    )
                    assertNotEquals(
                        "Light $label container (${palette.key}) must ground gel base",
                        containerColor,
                        unpressed.base,
                    )
                    assertTrue(
                        "Grounded light $label container (${palette.key}) must lower luminance",
                        ColorContrast.relativeLuminance(unpressed.base) < containerLum,
                    )
                } else {
                    sawDarkContainer = true
                    assertTrue(
                        "Non-light $label container (${palette.key}) highlight alpha must not exceed specularHighlight",
                        unpressed.highlight.alpha <= lp.specularHighlight.alpha + alphaTolerance,
                    )
                    assertEquals(
                        "Non-light $label container (${palette.key}) preserves unpressed gel base",
                        containerColor,
                        unpressed.base,
                    )
                }

                // Pressed feedback deepens gel base and caps specular highlight to pressed ceiling.
                val maxPressedAlpha = if (containerLum >= 0.45) {
                    lp.specularHighlight.alpha * 0.50f * 0.60f
                } else {
                    lp.specularHighlight.alpha * 0.60f
                }
                assertTrue(
                    "Pressed $label (${palette.key}) highlight alpha must not exceed pressed ceiling",
                    pressed.highlight.alpha <= maxPressedAlpha + alphaTolerance,
                )
                if (ColorContrast.relativeLuminance(unpressed.base) > 0.001) {
                    assertTrue(
                        "Pressed $label (${palette.key}) must deepen gel base luminance",
                        ColorContrast.relativeLuminance(pressed.base) < ColorContrast.relativeLuminance(unpressed.base),
                    )
                }

                // WCAG 2.2 AA contrast check against both base and specularPeakSurface.
                val unpressedFg = requireNotNull(unpressed.contentColor) {
                    "Unpressed $label (${palette.key}) must resolve contentColor"
                }
                val pressedFg = requireNotNull(pressed.contentColor) {
                    "Pressed $label (${palette.key}) must resolve contentColor"
                }
                assertEquals(
                    macAquaGelSpecularPeak(unpressed.base, unpressed.highlight),
                    unpressed.specularPeakSurface,
                )
                assertEquals(
                    macAquaGelSpecularPeak(pressed.base, pressed.highlight),
                    pressed.specularPeakSurface,
                )
                assertTrue(
                    "Unpressed $label (${palette.key}) must meet WCAG 2.2 AA contrast over base",
                    ColorContrast.contrastRatio(unpressedFg, unpressed.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Unpressed $label (${palette.key}) must meet WCAG 2.2 AA contrast over specularPeakSurface",
                    ColorContrast.contrastRatio(unpressedFg, unpressed.specularPeakSurface) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Pressed $label (${palette.key}) must meet WCAG 2.2 AA contrast over base",
                    ColorContrast.contrastRatio(pressedFg, pressed.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Pressed $label (${palette.key}) must meet WCAG 2.2 AA contrast over specularPeakSurface",
                    ColorContrast.contrastRatio(pressedFg, pressed.specularPeakSurface) >= ColorContrast.WCAG_AA_TEXT,
                )

                // Reduced glass effects fallback produces a flat fill matching the resolved gel base.
                val flatPalette = macAquaGelColorStops(
                    base = unpressed.base,
                    highlight = unpressed.highlight,
                    glassEnabled = false,
                )
                assertEquals(unpressed.base, flatPalette.flatFillColor)
                assertTrue(flatPalette.specularStops.isEmpty())
            }
        }

        assertTrue("Expected at least one light button container in Palettes.ALL", sawLightContainer)
        assertTrue("Expected at least one dark button container in Palettes.ALL", sawDarkContainer)
    }

    @Test
    fun resolveMacAquaButtonGelStyleHonorsCustomColorHueAndTranslucentAlpha() {
        val destructiveRed = Color(red = 0.78f, green = 0.16f, blue = 0.18f, alpha = 0.85f)
        val primaryBlue = Color(red = 0.16f, green = 0.48f, blue = 0.92f, alpha = 1.0f)
        val scrim = Color(red = 0f, green = 0f, blue = 0f, alpha = 1f)

        val policy = MacAquaAccessibilityPolicy.from(highContrast = false, glassEnabled = true)
        val unpressed = resolveMacAquaButtonGelStyle(
            containerColor = destructiveRed,
            primary = primaryBlue,
            scrim = scrim,
            specularHighlight = highlight,
            policy = policy,
            pressed = false,
            cornerRadius = 12.dp,
        )
        val pressed = resolveMacAquaButtonGelStyle(
            containerColor = destructiveRed,
            primary = primaryBlue,
            scrim = scrim,
            specularHighlight = highlight,
            policy = policy,
            pressed = true,
            cornerRadius = 12.dp,
        )

        assertEquals(destructiveRed, unpressed.base)
        assertEquals(12.dp, unpressed.cornerRadius)
        assertEquals(destructiveRed.alpha, pressed.base.alpha, alphaTolerance)
        assertTrue(ColorContrast.relativeLuminance(pressed.base) < ColorContrast.relativeLuminance(unpressed.base))
        assertTrue(pressed.highlight.alpha < unpressed.highlight.alpha)
    }

    @Test
    fun aquaGelNativeControlsMeetWcagChromeContrastAndOpaqueFallbacksAcrossAll64Palettes() {
        val aqua = LayoutPacks.MAC_AQUA
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val stateTokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)

            for (glassEnabled in listOf(true, false)) {
                val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
                for (checked in listOf(true, false)) {
                    val sw = resolveMacAquaSwitchColors(
                        resolved = look,
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        switchUncheckedOutlineColor = stateTokens.switchUncheckedOutlineColor,
                        checked = checked,
                        glassEnabled = glassEnabled,
                        policy = policy,
                    )
                    val trackBase = if (checked) sw.checkedTrackGel.base.copy(alpha = 1f) else sw.uncheckedTrackFill.copy(alpha = 1f)
                    val trackPeak = if (checked && glassEnabled) sw.checkedTrackGel.specularPeakSurface else trackBase

                    assertTrue(
                        "Switch thumb top contrast < 3.0 on ${palette.key} (checked=$checked, glass=$glassEnabled)",
                        ColorContrast.contrastRatio(sw.thumbTopFill, trackBase) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "Switch thumb top peak contrast < 3.0 on ${palette.key} (checked=$checked, glass=$glassEnabled)",
                        ColorContrast.contrastRatio(sw.thumbTopFill, trackPeak) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "Switch thumb bottom contrast < 3.0 on ${palette.key} (checked=$checked, glass=$glassEnabled)",
                        ColorContrast.contrastRatio(sw.thumbBottomFill, trackBase) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "Switch thumb bottom peak contrast < 3.0 on ${palette.key} (checked=$checked, glass=$glassEnabled)",
                        ColorContrast.contrastRatio(sw.thumbBottomFill, trackPeak) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "Switch thumb border contrast < 3.0 on ${palette.key} (checked=$checked, glass=$glassEnabled)",
                        ColorContrast.contrastRatio(sw.thumbBorder, trackBase) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "Switch unchecked border contrast < 3.0 on ${palette.key} (glass=$glassEnabled)",
                        ColorContrast.contrastRatio(sw.uncheckedTrackBorder, sw.uncheckedTrackFill.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    if (!glassEnabled) {
                        assertEquals("Switch unchecked fill must be opaque (${palette.key})", 1f, sw.uncheckedTrackFill.alpha, 1e-6f)
                        assertEquals("Switch unchecked border must be opaque (${palette.key})", 1f, sw.uncheckedTrackBorder.alpha, 1e-6f)
                        assertEquals("Switch thumb top must be opaque (${palette.key})", 1f, sw.thumbTopFill.alpha, 1e-6f)
                        assertEquals("Switch thumb bottom must be opaque (${palette.key})", 1f, sw.thumbBottomFill.alpha, 1e-6f)
                        assertEquals("Switch thumb border must be opaque (${palette.key})", 1f, sw.thumbBorder.alpha, 1e-6f)
                        val flatTrack = macAquaGelColorStops(sw.checkedTrackGel.base, sw.checkedTrackGel.highlight, glassEnabled = false)
                        assertEquals(1f, flatTrack.flatFillColor!!.alpha, 1e-6f)
                        assertTrue(flatTrack.specularStops.isEmpty())
                    }
                }

                val cb = resolveMacAquaCheckboxColors(
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                )
                val cbPeak = if (glassEnabled) cb.checkedGel.specularPeakSurface else cb.checkedGel.base.copy(alpha = 1f)
                assertTrue(
                    "Checkbox check contrast vs base < 3.0 on ${palette.key} (glass=$glassEnabled)",
                    ColorContrast.contrastRatio(cb.checkTint, cb.checkedGel.base) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Checkbox check contrast vs specular peak < 3.0 on ${palette.key} (glass=$glassEnabled)",
                    ColorContrast.contrastRatio(cb.checkTint, cbPeak) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Checkbox unchecked border contrast < 3.0 on ${palette.key} (glass=$glassEnabled)",
                    ColorContrast.contrastRatio(cb.uncheckedBorder, cb.uncheckedFill.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
                )
                if (!glassEnabled) {
                    assertEquals("Checkbox unchecked fill must be opaque (${palette.key})", 1f, cb.uncheckedFill.alpha, 1e-6f)
                    assertEquals("Checkbox unchecked border must be opaque (${palette.key})", 1f, cb.uncheckedBorder.alpha, 1e-6f)
                }

                val radio = resolveMacAquaRadioColors(
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                )
                val radioPeak = if (glassEnabled) radio.selectedGel.specularPeakSurface else radio.selectedGel.base.copy(alpha = 1f)
                assertTrue(
                    "Radio dot contrast vs base < 3.0 on ${palette.key} (glass=$glassEnabled)",
                    ColorContrast.contrastRatio(radio.dotColor, radio.selectedGel.base) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Radio dot contrast vs specular peak < 3.0 on ${palette.key} (glass=$glassEnabled)",
                    ColorContrast.contrastRatio(radio.dotColor, radioPeak) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Radio unselected border contrast < 3.0 on ${palette.key} (glass=$glassEnabled)",
                    ColorContrast.contrastRatio(radio.unselectedBorder, radio.unselectedFill.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
                )
                if (!glassEnabled) {
                    assertEquals("Radio unselected fill must be opaque (${palette.key})", 1f, radio.unselectedFill.alpha, 1e-6f)
                    assertEquals("Radio unselected border must be opaque (${palette.key})", 1f, radio.unselectedBorder.alpha, 1e-6f)
                }

                val orb = resolveMacAquaSliderOrbColors(
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                )
                val orbPeak = if (glassEnabled) orb.orbGel.specularPeakSurface else orb.orbGel.base.copy(alpha = 1f)
                assertTrue(
                    "Slider orb border contrast vs base < 3.0 on ${palette.key} (glass=$glassEnabled)",
                    ColorContrast.contrastRatio(orb.border, orb.orbGel.base) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Slider orb border contrast vs specular peak < 3.0 on ${palette.key} (glass=$glassEnabled)",
                    ColorContrast.contrastRatio(orb.border, orbPeak) >= ColorContrast.WCAG_AA_CHROME,
                )
                if (!glassEnabled) {
                    assertEquals("Slider orb base must be opaque (${palette.key})", 1f, orb.orbGel.base.alpha, 1e-6f)
                    assertEquals("Slider orb border must be opaque (${palette.key})", 1f, orb.border.alpha, 1e-6f)
                }
            }
        }
    }

    @Test
    fun aquaGelSegmentedTabsAndHudChipsMeetWcagTextContrastAndPreserveDisabledAlphaAcrossAll64Palettes() {
        val aqua = LayoutPacks.MAC_AQUA
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)

            val enabledTab = resolveMacAquaSegmentedTabGel(
                containerColor = look.segActiveContainer,
                contentColor = look.segActiveContent,
                primary = cs.primary,
                scrim = cs.scrim,
                onSurface = cs.onSurface,
                specularHighlight = lp.specularHighlight,
                policy = policy,
                enabled = true,
            )
            val tabFg = enabledTab.contentColor!!
            assertTrue(
                "Segmented tab text contrast vs base < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(tabFg, enabledTab.base) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Segmented tab text contrast vs specular peak < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(tabFg, enabledTab.specularPeakSurface) >= ColorContrast.WCAG_AA_TEXT,
            )
            val disabledTab = resolveMacAquaSegmentedTabGel(
                containerColor = look.segActiveContainer,
                contentColor = look.segActiveContent,
                primary = cs.primary,
                scrim = cs.scrim,
                onSurface = cs.onSurface,
                specularHighlight = lp.specularHighlight,
                policy = policy,
                enabled = false,
                surface = cs.surface,
            )
            val disabledTabFg = disabledTab.contentColor!!
            assertEquals(1f, disabledTab.base.alpha, alphaTolerance)
            assertEquals(1f, disabledTabFg.alpha, alphaTolerance)
            assertTrue(
                "Disabled segmented tab base should remain distinct from enabled base on ${palette.key}",
                disabledTab.base != enabledTab.base,
            )
            assertTrue(
                "Disabled segmented tab contrast vs base < 3.0 on ${palette.key}",
                ColorContrast.contrastRatio(disabledTabFg, disabledTab.base) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Disabled segmented tab contrast vs specular peak < 3.0 on ${palette.key}",
                ColorContrast.contrastRatio(disabledTabFg, disabledTab.specularPeakSurface) >= ColorContrast.WCAG_AA_CHROME,
            )

            val (chipFg, _) = hudChipColors(
                active = true,
                accent = cs.primary,
                navChrome = aqua.navChrome,
                colorScheme = cs,
                extra = lp,
            )
            val enabledChip = resolveMacAquaHudChipGel(
                accent = cs.primary,
                preferredForeground = chipFg,
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                policy = policy,
                enabled = true,
            )
            val resolvedChipFg = enabledChip.contentColor!!
            assertTrue(
                "HUD chip text contrast vs base < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(resolvedChipFg, enabledChip.base) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "HUD chip text contrast vs specular peak < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(resolvedChipFg, enabledChip.specularPeakSurface) >= ColorContrast.WCAG_AA_TEXT,
            )
            val disabledChip = resolveMacAquaHudChipGel(
                accent = cs.primary,
                preferredForeground = chipFg,
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                policy = policy,
                enabled = false,
            )
            val disabledChipFg = disabledChip.contentColor!!
            assertEquals(1f, disabledChip.base.alpha, alphaTolerance)
            assertEquals(1f, disabledChipFg.alpha, alphaTolerance)
            assertTrue(
                "Disabled HUD chip base should remain distinct from enabled base on ${palette.key}",
                disabledChip.base != enabledChip.base,
            )
            assertTrue(
                "Disabled HUD chip contrast vs base < 3.0 on ${palette.key}",
                ColorContrast.contrastRatio(disabledChipFg, disabledChip.base) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Disabled HUD chip contrast vs specular peak < 3.0 on ${palette.key}",
                ColorContrast.contrastRatio(disabledChipFg, disabledChip.specularPeakSurface) >= ColorContrast.WCAG_AA_CHROME,
            )

            val flatChip = macAquaGelColorStops(enabledChip.base, enabledChip.highlight, glassEnabled = false)
            assertEquals(enabledChip.base, flatChip.flatFillColor)
            assertEquals(1f, flatChip.flatFillColor!!.alpha, 1e-6f)
            assertTrue(flatChip.specularStops.isEmpty())
        }
    }

    @Test
    fun aquaGelSegmentedTabsHonorHighContrastDisabledAlphaAnd45To1FloorAcrossAll64Palettes() {
        val aqua = LayoutPacks.MAC_AQUA
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val standardPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)
            val highContrastPolicy = MacAquaAccessibilityPolicy.from(
                LookResolver.resolve(aqua, cs, lp, highContrast = true),
                glassEnabled = true,
            )

            val enabledTab = resolveMacAquaSegmentedTabGel(
                containerColor = look.segActiveContainer,
                contentColor = look.segActiveContent,
                primary = cs.primary,
                scrim = cs.scrim,
                onSurface = cs.onSurface,
                specularHighlight = lp.specularHighlight,
                policy = highContrastPolicy,
                enabled = true,
                surface = cs.surface,
            )
            val standardDisabledTab = resolveMacAquaSegmentedTabGel(
                containerColor = look.segActiveContainer,
                contentColor = look.segActiveContent,
                primary = cs.primary,
                scrim = cs.scrim,
                onSurface = cs.onSurface,
                specularHighlight = lp.specularHighlight,
                policy = standardPolicy,
                enabled = false,
                surface = cs.surface,
            )
            val highContrastDisabledTab = resolveMacAquaSegmentedTabGel(
                containerColor = look.segActiveContainer,
                contentColor = look.segActiveContent,
                primary = cs.primary,
                scrim = cs.scrim,
                onSurface = cs.onSurface,
                specularHighlight = lp.specularHighlight,
                policy = highContrastPolicy,
                enabled = false,
                surface = cs.surface,
            )

            val expectedHcBase = ColorContrast.blend(
                cs.surface.copy(alpha = 1f),
                enabledTab.base.copy(alpha = 1f),
                ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA,
            )
            assertEquals(
                "High-contrast disabled tab base must blend at HIGH_CONTRAST_DISABLED_ALPHA on ${palette.key}",
                expectedHcBase,
                highContrastDisabledTab.base,
            )
            assertTrue(
                "High-contrast disabled tab base must differ from standard 0.45f base on ${palette.key}",
                highContrastDisabledTab.base != standardDisabledTab.base,
            )

            val hcFg = highContrastDisabledTab.contentColor!!
            assertTrue(
                "High-contrast disabled segmented tab contrast vs base < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(hcFg, highContrastDisabledTab.base) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "High-contrast disabled segmented tab contrast vs specular peak < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(hcFg, highContrastDisabledTab.specularPeakSurface) >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun resolveMacAquaButtonGelStyleCoversChipsTabsAndTonalIconButtonsAcrossAllPalettes() {
        val aqua = LayoutPacks.MAC_AQUA
        assertEquals(64, Palettes.ALL.size)
        var sawLightContainer = false
        var sawDarkContainer = false

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)
            val tabRowStyle = resolveThemedTabRowStyle(look)

            val controls = listOf(
                Triple("CHIP_ACTIVE", look.chipActiveContainer, look.chipActiveContent) to 999.dp,
                Triple("TONAL_ICON_BUTTON", cs.secondaryContainer, cs.onSecondaryContainer) to 999.dp,
                Triple("TAB_SELECTED", cs.primaryContainer, tabRowStyle.contentColor) to aqua.navIndicatorRadius.topStart,
            )

            for ((triple, expectedRadius) in controls) {
                val (label, containerColor, preferredContent) = triple
                val unpressed = resolveMacAquaButtonGelStyle(
                    containerColor = containerColor,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                    foreground = preferredContent,
                    alternateForeground = cs.onSurface,
                    pressed = false,
                    cornerRadius = expectedRadius,
                )
                val pressed = resolveMacAquaButtonGelStyle(
                    containerColor = containerColor,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                    foreground = preferredContent,
                    alternateForeground = cs.onSurface,
                    pressed = true,
                    cornerRadius = expectedRadius,
                )

                assertEquals(
                    "$label (${palette.key}) unpressed cornerRadius must match $expectedRadius",
                    expectedRadius,
                    unpressed.cornerRadius,
                )
                assertEquals(
                    "$label (${palette.key}) pressed cornerRadius must match $expectedRadius",
                    expectedRadius,
                    pressed.cornerRadius,
                )

                val containerLum = ColorContrast.relativeLuminance(containerColor)
                if (containerLum >= 0.45) {
                    sawLightContainer = true
                    assertTrue(
                        "Light $label (${palette.key}) must attenuate specular highlight alpha",
                        unpressed.highlight.alpha < lp.specularHighlight.alpha,
                    )
                    assertNotEquals(
                        "Light $label (${palette.key}) must ground gel base",
                        containerColor,
                        unpressed.base,
                    )
                    assertTrue(
                        "Grounded light $label (${palette.key}) must lower luminance",
                        ColorContrast.relativeLuminance(unpressed.base) < containerLum,
                    )
                } else {
                    sawDarkContainer = true
                    assertTrue(
                        "Non-light $label (${palette.key}) highlight alpha must not exceed specularHighlight",
                        unpressed.highlight.alpha <= lp.specularHighlight.alpha + alphaTolerance,
                    )
                    assertEquals(
                        "Non-light $label (${palette.key}) preserves unpressed gel base",
                        containerColor,
                        unpressed.base,
                    )
                }

                val maxPressedAlpha = if (containerLum >= 0.45) {
                    lp.specularHighlight.alpha * 0.50f * 0.60f
                } else {
                    lp.specularHighlight.alpha * 0.60f
                }
                assertTrue(
                    "Pressed $label (${palette.key}) highlight alpha must not exceed pressed ceiling",
                    pressed.highlight.alpha <= maxPressedAlpha + alphaTolerance,
                )
                if (ColorContrast.relativeLuminance(unpressed.base) > 0.001) {
                    assertTrue(
                        "Pressed $label (${palette.key}) must deepen gel base luminance",
                        ColorContrast.relativeLuminance(pressed.base) < ColorContrast.relativeLuminance(unpressed.base),
                    )
                }

                val unpressedFg = requireNotNull(unpressed.contentColor) {
                    "Unpressed $label (${palette.key}) must resolve contentColor"
                }
                val pressedFg = requireNotNull(pressed.contentColor) {
                    "Pressed $label (${palette.key}) must resolve contentColor"
                }
                assertEquals(
                    macAquaGelSpecularPeak(unpressed.base, unpressed.highlight),
                    unpressed.specularPeakSurface,
                )
                assertEquals(
                    macAquaGelSpecularPeak(pressed.base, pressed.highlight),
                    pressed.specularPeakSurface,
                )
                assertTrue(
                    "Unpressed $label (${palette.key}) must meet WCAG 2.2 AA contrast over base",
                    ColorContrast.contrastRatio(unpressedFg, unpressed.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Unpressed $label (${palette.key}) must meet WCAG 2.2 AA contrast over specularPeakSurface",
                    ColorContrast.contrastRatio(unpressedFg, unpressed.specularPeakSurface) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Pressed $label (${palette.key}) must meet WCAG 2.2 AA contrast over base",
                    ColorContrast.contrastRatio(pressedFg, pressed.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Pressed $label (${palette.key}) must meet WCAG 2.2 AA contrast over specularPeakSurface",
                    ColorContrast.contrastRatio(pressedFg, pressed.specularPeakSurface) >= ColorContrast.WCAG_AA_TEXT,
                )

                val flatPalette = macAquaGelColorStops(
                    base = unpressed.base,
                    highlight = unpressed.highlight,
                    glassEnabled = false,
                )
                assertEquals(unpressed.base, flatPalette.flatFillColor)
                assertTrue(flatPalette.bodyStops.isEmpty())
                assertTrue(flatPalette.specularStops.isEmpty())
                assertTrue(flatPalette.bottomBounceStops.isEmpty())
            }
        }

        assertTrue("Expected at least one light control container in Palettes.ALL", sawLightContainer)
        assertTrue("Expected at least one dark control container in Palettes.ALL", sawDarkContainer)
    }

    @Test
    fun resolveMacAquaButtonGelStyleCalibratesCustomLowContrastForeground() {
        val customAmber = Color(red = 0.88f, green = 0.70f, blue = 0.14f, alpha = 1.0f)
        val lowContrastPreferred = Color(red = 0.96f, green = 0.96f, blue = 0.96f, alpha = 1.0f)
        val style = resolveMacAquaButtonGelStyle(
            containerColor = customAmber,
            primary = baseRgb,
            scrim = Color.Black,
            specularHighlight = highlight,
            policy = MacAquaAccessibilityPolicy.from(highContrast = false, glassEnabled = true),
            foreground = lowContrastPreferred,
            alternateForeground = Color.Black,
            pressed = false,
            cornerRadius = 10.dp,
        )

        val resolvedFg = requireNotNull(style.contentColor)
        assertNotNull(style.specularPeakSurface)
        assertNotEquals(lowContrastPreferred, resolvedFg)
        assertTrue(
            "Calibrated custom foreground must meet WCAG 2.2 AA over base",
            ColorContrast.contrastRatio(resolvedFg, style.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
        )
        assertTrue(
            "Calibrated custom foreground must meet WCAG 2.2 AA over specularPeakSurface",
            ColorContrast.contrastRatio(resolvedFg, style.specularPeakSurface) >= ColorContrast.WCAG_AA_TEXT,
        )
    }

    @Test
    fun resolveMacAquaControlCornerRadiusPreservesCustomRoundedShapesAndRectangleShape() {
        val defaultCapsule = RoundedCornerShape(999.dp)
        val fallback = LayoutPacks.MAC_AQUA.cornerSmall

        assertEquals(
            999.dp,
            resolveMacAquaControlCornerRadius(
                shape = null,
                defaultShape = defaultCapsule,
                fallbackCornerRadius = fallback,
            ),
        )
        assertEquals(
            999.dp,
            resolveMacAquaControlCornerRadius(
                shape = defaultCapsule,
                defaultShape = defaultCapsule,
                fallbackCornerRadius = fallback,
            ),
        )
        assertEquals(
            999.dp,
            resolveMacAquaControlCornerRadius(
                shape = CircleShape,
                defaultShape = defaultCapsule,
                fallbackCornerRadius = fallback,
            ),
        )
        assertEquals(
            8.dp,
            resolveMacAquaControlCornerRadius(
                shape = RoundedCornerShape(8.dp),
                defaultShape = defaultCapsule,
                fallbackCornerRadius = fallback,
            ),
        )
        assertEquals(
            12.dp,
            resolveMacAquaControlCornerRadius(
                shape = RoundedCornerShape(12.dp),
                defaultShape = defaultCapsule,
                fallbackCornerRadius = fallback,
            ),
        )
        assertEquals(
            0.dp,
            resolveMacAquaControlCornerRadius(
                shape = RectangleShape,
                defaultShape = defaultCapsule,
                fallbackCornerRadius = fallback,
            ),
        )
        assertEquals(
            fallback,
            resolveMacAquaControlCornerRadius(
                shape = RoundedCornerShape(topStart = 12.dp, topEnd = 4.dp, bottomEnd = 12.dp, bottomStart = 4.dp),
                defaultShape = defaultCapsule,
                fallbackCornerRadius = fallback,
            ),
        )
    }

    @Test
    fun shouldSuppressThemedFilterChipBorderSuppressesSelectedAquaGelOnly() {
        assertTrue(
            shouldSuppressThemedFilterChipBorder(
                isRetroBevel = false,
                useFrostedGlass = false,
                useAeroGloss = false,
                useAquaSelectedGel = true,
            ),
        )
        assertFalse(
            shouldSuppressThemedFilterChipBorder(
                isRetroBevel = false,
                useFrostedGlass = false,
                useAeroGloss = false,
                useAquaSelectedGel = false,
            ),
        )
    }

    @Test
    fun taskbarSayControlAndShellTabGelsMeetWcagSpecularPeakContrastAcrossAll64Palettes() {
        val aqua = LayoutPacks.MAC_AQUA
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)

            // 1. Desktop taskbar SAY pill
            val sayGel = resolveDesktopChatSayAquaGelStyle(
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                policy = policy,
            )
            assertEquals("SAY gel cornerRadius must be 999.dp (${palette.key})", 999.dp, sayGel.cornerRadius)
            val sayFg = requireNotNull(sayGel.contentColor) { "SAY gel contentColor must be resolved (${palette.key})" }
            val sayPeak = macAquaGelSpecularPeak(sayGel.base, sayGel.highlight)
            assertEquals(sayPeak, sayGel.specularPeakSurface)
            assertTrue(
                "SAY text contrast vs base < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(sayFg, sayGel.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "SAY text contrast vs specular peak < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(sayFg, sayPeak) >= ColorContrast.WCAG_AA_TEXT,
            )

            // 2. Desktop taskbar active window pills and toggle buttons
            val controlGel = resolveMacAquaControlGelColors(
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                policy = policy,
            )
            val controlPeak = macAquaGelSpecularPeak(controlGel.base, controlGel.highlight)
            assertTrue(
                "Taskbar control contrast vs base < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(controlGel.contentColor, controlGel.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Taskbar control contrast vs specular peak < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(controlGel.contentColor, controlPeak) >= ColorContrast.WCAG_AA_TEXT,
            )

            // 3. MacAquaShell rail (baseAlpha = 1f) and dock (baseAlpha = 0.92f) active tabs
            val railTab = resolveMacAquaTabGelStyle(
                layout = aqua,
                primaryContainer = cs.primaryContainer,
                primary = cs.primary,
                specularHighlight = lp.specularHighlight,
                onPrimaryContainer = cs.onPrimaryContainer,
                onPrimary = cs.onPrimary,
                scrim = cs.scrim,
                policy = policy,
            )
            val dockTab = resolveMacAquaTabGelStyle(
                layout = aqua,
                primaryContainer = cs.primaryContainer,
                primary = cs.primary,
                specularHighlight = lp.specularHighlight,
                onPrimaryContainer = cs.onPrimaryContainer,
                onPrimary = cs.onPrimary,
                scrim = cs.scrim,
                policy = policy,
                baseAlpha = 0.92f,
            )
            assertEquals(aqua.navIndicatorRadius.topStart, railTab.cornerRadius)
            assertEquals(aqua.navIndicatorRadius.topStart, dockTab.cornerRadius)
            assertEquals(1f, railTab.base.alpha, alphaTolerance)
            assertEquals(0.92f, dockTab.base.alpha, alphaTolerance)

            val railPeak = macAquaGelSpecularPeak(railTab.base, railTab.highlight)
            assertTrue(
                "Rail tab contrast vs base < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(railTab.contentColor, railTab.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Rail tab contrast vs specular peak < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(railTab.contentColor, railPeak) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Rail tab activeDotColor contrast < 3.0 on ${palette.key}",
                ColorContrast.contrastRatio(railTab.activeDotColor, railTab.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )

            val dockPeak = macAquaGelSpecularPeak(dockTab.base, dockTab.highlight)
            assertTrue(
                "Dock tab contrast vs base < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(dockTab.contentColor, dockTab.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Dock tab contrast vs specular peak < 4.5 on ${palette.key}",
                ColorContrast.contrastRatio(dockTab.contentColor, dockPeak) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Dock tab activeDotColor contrast < 3.0 on ${palette.key}",
                ColorContrast.contrastRatio(dockTab.activeDotColor, dockTab.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun resolveMacAquaHudChipCornerRadiusDerivesRadiusFromShape() {
        assertEquals(8.dp, resolveMacAquaHudChipCornerRadius(RoundedCornerShape(8.dp)))
        assertEquals(0.dp, resolveMacAquaHudChipCornerRadius(RectangleShape))
        assertEquals(999.dp, resolveMacAquaHudChipCornerRadius(CircleShape))
        assertEquals(
            4.dp,
            resolveMacAquaHudChipCornerRadius(
                RoundedCornerShape(topStart = 12.dp, topEnd = 6.dp, bottomEnd = 4.dp, bottomStart = 8.dp),
            ),
        )
        assertEquals(
            0.dp,
            resolveMacAquaHudChipCornerRadius(
                RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            ),
        )
        val customShape = GenericShape { _, _ -> }
        assertEquals(24.dp, resolveMacAquaHudChipCornerRadius(customShape))
        assertEquals(10.dp, resolveMacAquaHudChipCornerRadius(customShape, fallback = 10.dp))
    }

    @Test
    fun resolveMacAquaHudChipGelPropagatesCornerRadiusAndGlassPolicy() {
        val aqua = LayoutPacks.MAC_AQUA
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, aqua)
        val lp = buildLinkpointExtraColors(palette, aqua)

        val enabledGlass = resolveMacAquaHudChipGel(
            accent = cs.primary,
            preferredForeground = cs.onPrimary,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            enabled = true,
            glassEnabled = true,
            cornerRadius = 8.dp,
        )
        assertEquals(8.dp, enabledGlass.cornerRadius)

        val disabledGlass = resolveMacAquaHudChipGel(
            accent = cs.primary,
            preferredForeground = cs.onPrimary,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            enabled = false,
            glassEnabled = true,
            cornerRadius = 8.dp,
        )
        assertEquals(8.dp, disabledGlass.cornerRadius)

        val enabledFlat = resolveMacAquaHudChipGel(
            accent = cs.primary,
            preferredForeground = cs.onPrimary,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            enabled = true,
            glassEnabled = false,
            cornerRadius = 8.dp,
        )
        assertEquals(8.dp, enabledFlat.cornerRadius)
        assertEquals(0f, enabledFlat.highlight.alpha, 1e-6f)
        assertEquals(enabledFlat.base, enabledFlat.specularPeakSurface)

        val disabledFlat = resolveMacAquaHudChipGel(
            accent = cs.primary,
            preferredForeground = cs.onPrimary,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            enabled = false,
            glassEnabled = false,
            cornerRadius = 8.dp,
        )
        assertEquals(8.dp, disabledFlat.cornerRadius)
        assertEquals(0f, disabledFlat.highlight.alpha, 1e-6f)
        assertEquals(disabledFlat.base, disabledFlat.specularPeakSurface)
    }
}
