package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import app.linkpoint.viewer.ui.components.resolveBackdropBlurRadiusPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests for palette-level blur/overlay resolution in [LookResolver],
 * [applyLiquidGlassOverlayTint] WCAG 2.2 AA contrast preservation across all 64 palettes,
 * and [UiEffectsPolicy] API 31+ backdrop blur gating.
 */
class LiquidGlassEffectsAndBlurTest {

    @Test
    fun lookResolverPopulatesLiquidGlassAndLiquidGlassDarkEffects() {
        val layout = LayoutPacks.LIQUID_GLASS

        val lightPalette = Palettes.byKey("liquid_glass")
        val lightLook = LookResolver.resolve(
            layout = layout,
            colorScheme = buildLinkpointColorScheme(lightPalette, layout),
            extra = buildLinkpointExtraColors(lightPalette, layout),
            paletteEffects = lightPalette.effects,
        )
        assertTrue(lightLook.paletteBlurEnabled)
        assertEquals(18.0f, lightLook.paletteBlurRadius, 0.001f)
        assertTrue(lightLook.paletteOverlayEnabled)
        assertEquals(Color(0xFFFFFFFF), lightLook.paletteOverlayColor)
        assertEquals(0.24f, lightLook.paletteOverlayOpacity, 0.001f)
        assertEquals("screen", lightLook.paletteOverlayBlendMode)

        val darkPalette = Palettes.byKey("liquid_glass_dark")
        val darkLook = LookResolver.resolve(
            layout = layout,
            colorScheme = buildLinkpointColorScheme(darkPalette, layout),
            extra = buildLinkpointExtraColors(darkPalette, layout),
            paletteEffects = darkPalette.effects,
        )
        assertTrue(darkLook.paletteBlurEnabled)
        assertEquals(18.0f, darkLook.paletteBlurRadius, 0.001f)
        assertTrue(darkLook.paletteOverlayEnabled)
        assertEquals(Color(0xFF5CB8FF), darkLook.paletteOverlayColor)
        assertEquals(0.16f, darkLook.paletteOverlayOpacity, 0.001f)
        assertEquals("screen", darkLook.paletteOverlayBlendMode)
    }

    @Test
    fun lookResolverHandlesNullDisabledEffectsAndCustomThemeForwarding() {
        val layout = LayoutPacks.LIQUID_GLASS
        val darkPalette = Palettes.byKey("liquid_glass_dark")
        val scheme = buildLinkpointColorScheme(darkPalette, layout)
        val extra = buildLinkpointExtraColors(darkPalette, layout)

        val noEffects = LookResolver.resolve(layout, scheme, extra, paletteEffects = null)
        assertFalse(noEffects.paletteBlurEnabled)
        assertEquals(0f, noEffects.paletteBlurRadius, 0.001f)
        assertFalse(noEffects.paletteOverlayEnabled)
        assertEquals(Color.Unspecified, noEffects.paletteOverlayColor)
        assertEquals(0f, noEffects.paletteOverlayOpacity, 0.001f)
        assertNull(noEffects.paletteOverlayBlendMode)

        val disabledEffects = PaletteEffects(
            shadows = ShadowEffect(enabled = true, elevation = 2f, blur = 4f, color = 0x55000000),
            blur = BlurEffect(enabled = false, radius = 18f),
            overlays = OverlayEffect(enabled = false, color = 0xFFFFFFFF, opacity = 0.24f, blendMode = "screen"),
        )
        val disabledLook = LookResolver.resolve(layout, scheme, extra, paletteEffects = disabledEffects)
        assertFalse(disabledLook.paletteBlurEnabled)
        assertEquals(0f, disabledLook.paletteBlurRadius, 0.001f)
        assertFalse(disabledLook.paletteOverlayEnabled)
        assertEquals(0f, disabledLook.paletteOverlayOpacity, 0.001f)
        assertNull(disabledLook.paletteOverlayBlendMode)

        val customTheme = CustomTheme(
            name = "Custom Glass",
        )
        val merged = CustomThemeCodec.mergeWithPalette(darkPalette, customTheme)
        val mergedLook = LookResolver.resolve(
            layout = layout,
            colorScheme = buildLinkpointColorScheme(merged, layout),
            extra = buildLinkpointExtraColors(merged, layout),
            paletteEffects = merged.effects,
        )
        assertTrue(mergedLook.paletteBlurEnabled)
        assertEquals(18.0f, mergedLook.paletteBlurRadius, 0.001f)
        assertTrue(mergedLook.paletteOverlayEnabled)
        assertEquals(Color(0xFF5CB8FF), mergedLook.paletteOverlayColor)
        assertEquals(0.16f, mergedLook.paletteOverlayOpacity, 0.001f)
    }

    @Test
    fun applyLiquidGlassOverlayTintCompositesScreenAndPreservesWcagContrastAcrossAll64Palettes() {
        val darkBase = Color(0xFF1C1C1E).copy(alpha = 0.88f)
        val darkTinted = applyLiquidGlassOverlayTint(
            tint = darkBase,
            overlayColor = Color(0xFF5CB8FF),
            overlayOpacity = 0.16f,
            overlayBlendMode = "screen",
        )
        assertEquals(darkBase.alpha, darkTinted.alpha, 0.0001f)
        assertTrue("Screen overlay should brighten blue channel", darkTinted.blue > darkBase.blue)
        assertTrue("Screen overlay should brighten green channel", darkTinted.green > darkBase.green)

        val unchanged = applyLiquidGlassOverlayTint(
            tint = darkBase,
            overlayColor = Color.Unspecified,
            overlayOpacity = 0.24f,
            overlayBlendMode = "screen",
        )
        assertEquals(darkBase, unchanged)

        val layout = LayoutPacks.LIQUID_GLASS
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(layout, scheme, extra, palette.effects)
            val baseSurface = scheme.surfaceContainerHigh.copy(alpha = 0.88f)
            val tintedSurface = if (look.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = baseSurface,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
            } else {
                baseSurface
            }
            val opaqueRef = tintedSurface.copy(alpha = 1f)
            val textContrast = ColorContrast.contrastRatio(scheme.onSurface, opaqueRef)
            assertTrue(
                "${palette.key} tinted glass text contrast ${"%.2f".format(textContrast)}:1 < 4.5:1",
                textContrast >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )
            val border = ColorContrast.ensureMinContrast(
                fg = scheme.outlineVariant,
                bg = opaqueRef,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val borderContrast = ColorContrast.contrastRatio(border, opaqueRef)
            assertTrue(
                "${palette.key} tinted glass border contrast ${"%.2f".format(borderContrast)}:1 < 3.0:1",
                borderContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )
        }
    }

    @Test
    fun uiEffectsPolicyGatesBackdropBlurOnApiTierPowerTreatmentAndRadius() {
        // API 31+ standard tier + FROSTED + positive radius -> eligible
        assertTrue(
            UiEffectsPolicy.isBackdropBlurEligible(
                sdkInt = 31,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                glassEffectsEnabled = true,
                hardwareTier = DeviceHardwareTier.STANDARD,
                powerOrThermalSuspended = false,
                blurRadius = 18.0f,
            ),
        )
        assertEquals(
            54.0f,
            resolveBackdropBlurRadiusPx(
                active = true,
                sdkInt = 31,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                glassEffectsEnabled = true,
                backdropBlurAllowed = true,
                blurRadiusDp = 18.0f,
                density = 3.0f,
            ),
            0.001f,
        )

        // API 26..30 must bypass blur
        for (api in 26..30) {
            assertFalse(
                "API $api must not enable RenderEffect backdrop blur",
                UiEffectsPolicy.isBackdropBlurEligible(
                    sdkInt = api,
                    surfaceTreatment = SurfaceTreatment.FROSTED,
                    glassEffectsEnabled = true,
                    hardwareTier = DeviceHardwareTier.STANDARD,
                    powerOrThermalSuspended = false,
                    blurRadius = 18.0f,
                ),
            )
            assertEquals(
                0f,
                resolveBackdropBlurRadiusPx(
                    active = true,
                    sdkInt = api,
                    surfaceTreatment = SurfaceTreatment.FROSTED,
                    glassEffectsEnabled = true,
                    backdropBlurAllowed = true,
                    blurRadiusDp = 18.0f,
                    density = 3.0f,
                ),
                0.001f,
            )
        }

        // Constrained hardware tier must bypass blur even if user enabled glassPreference
        val constrainedState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.CONSTRAINED,
            appBatterySaver = false,
            osPowerSaveMode = false,
            thermalThrottling = false,
        )
        assertTrue(constrainedState.glassEffectsEnabled)
        assertEquals(DeviceHardwareTier.CONSTRAINED, constrainedState.hardwareTier)
        assertFalse(constrainedState.backdropBlurAllowed)

        // Power or thermal throttling must bypass blur
        val throttledState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            thermalThrottling = true,
        )
        assertTrue(throttledState.powerOrThermalSuspended)
        assertFalse(throttledState.backdropBlurAllowed)

        // Non-FROSTED treatments, inactive overlays, or zero radius must bypass blur
        for (treatment in listOf(SurfaceTreatment.STANDARD, SurfaceTreatment.GLOSS, SurfaceTreatment.BEVEL)) {
            assertFalse(
                UiEffectsPolicy.isBackdropBlurEligible(
                    sdkInt = 34,
                    surfaceTreatment = treatment,
                    glassEffectsEnabled = true,
                    hardwareTier = DeviceHardwareTier.STANDARD,
                    powerOrThermalSuspended = false,
                    blurRadius = 18.0f,
                ),
            )
        }
        assertEquals(
            0f,
            resolveBackdropBlurRadiusPx(
                active = false,
                sdkInt = 34,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                glassEffectsEnabled = true,
                backdropBlurAllowed = true,
                blurRadiusDp = 18.0f,
                density = 2.0f,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            resolveBackdropBlurRadiusPx(
                active = true,
                sdkInt = 34,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                glassEffectsEnabled = true,
                backdropBlurAllowed = true,
                blurRadiusDp = 0f,
                density = 2.0f,
            ),
            0.001f,
        )
    }

    @Test
    fun bottomDockMacAquaAnd41ChromeEnumsRemainSynchronized() {
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.POLISHED))
        assertEquals(CardStyle.SOFT, LayoutPacks.POLISHED.look.card)
        assertEquals(NavChrome.BOTTOM_DOCK, LayoutPacks.POLISHED.navChrome)

        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, LookResolver.surfaceTreatmentFor(LayoutPacks.MAC_AQUA))
        assertEquals(CardStyle.SOFT, LayoutPacks.MAC_AQUA.look.card)
        assertEquals(NavChrome.MAC_AQUA, LayoutPacks.MAC_AQUA.navChrome)

        assertEquals(7, SliderTrackStyle.entries.size)
        assertEquals(22, LoginHeaderStyle.entries.size)
        assertEquals(12, PreviewCardChrome.entries.size)
        assertEquals(
            41,
            SliderTrackStyle.entries.size + LoginHeaderStyle.entries.size + PreviewCardChrome.entries.size,
        )
    }
}
