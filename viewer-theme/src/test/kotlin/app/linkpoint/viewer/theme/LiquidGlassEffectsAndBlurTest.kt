package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurElement
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurNode
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import app.linkpoint.viewer.ui.components.resolveBackdropBlurRadiusPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.graphics.BlurEffect as ComposeBlurEffect
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect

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
        assertEquals(15, PreviewCardChrome.entries.size)
        assertEquals(
            44,
            SliderTrackStyle.entries.size + LoginHeaderStyle.entries.size + PreviewCardChrome.entries.size,
        )
    }

    @Test
    fun all64PalettesMeetWcagContrastAgainstRuntimeCompositedLiquidGlassEnvelopes() {
        val layout = LayoutPacks.LIQUID_GLASS
        val darkScreenOverlayPalettes = mapOf(
            "aurora" to (Color(0xFF8CCBFF) to 0.18f),
            "stargate_atlantis" to (Color(0xFF6FCFE8) to 0.18f),
            "liquid_glass_dark" to (Color(0xFF5CB8FF) to 0.16f),
            "aero_aurora" to (Color(0xFF56DCFF) to 0.16f),
        )

        fun runtimeEnvelope(
            look: ResolvedLook,
            extra: LinkpointColors,
            baseSurface: Color,
            alpha: Float,
            refractionStrength: Float,
        ): List<Color> {
            val rawBaseTint = if (look.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = baseSurface,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
            } else {
                baseSurface
            }
            val resolvedTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = rawBaseTint,
                alpha = alpha,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
            return listOf(baseSurface.copy(alpha = 1f)) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = resolvedTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
        }

        fun assertMinContrast(
            paletteKey: String,
            tokenName: String,
            fg: Color,
            surfaces: List<Color>,
            minRatio: Double,
        ) {
            val worst = surfaces.minOf { ColorContrast.contrastRatio(fg, it) }
            assertTrue(
                "$paletteKey $tokenName worst-case contrast ${"%.2f".format(worst)}:1 < $minRatio:1",
                worst >= minRatio - 0.01,
            )
        }

        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(layout, scheme, extra, palette.effects)

            darkScreenOverlayPalettes[palette.key]?.let { (expectedColor, expectedOpacity) ->
                assertTrue("${palette.key} must keep overlay enabled", look.paletteOverlayEnabled)
                assertEquals("${palette.key} overlay color must remain unchanged", expectedColor, look.paletteOverlayColor)
                assertEquals("${palette.key} overlay opacity must remain unchanged", expectedOpacity, look.paletteOverlayOpacity, 0.0001f)
                assertEquals("${palette.key} overlay blendMode must remain screen", "screen", look.paletteOverlayBlendMode)
            }

            val chromeEnvelope = buildList {
                addAll(
                    runtimeEnvelope(
                        look = look,
                        extra = extra,
                        baseSurface = scheme.surfaceContainerHigh,
                        alpha = ColorContrast.LIQUID_GLASS_RAIL_ALPHA,
                        refractionStrength = ColorContrast.LIQUID_GLASS_RAIL_REFRACTION,
                    ),
                )
                addAll(
                    runtimeEnvelope(
                        look = look,
                        extra = extra,
                        baseSurface = scheme.surfaceContainerHigh,
                        alpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                        refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                    ),
                )
                addAll(
                    runtimeEnvelope(
                        look = look,
                        extra = extra,
                        baseSurface = scheme.surfaceContainerHigh,
                        alpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                        refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                    ),
                )
            }
            assertMinContrast(palette.key, "liquidGlassForeground", look.liquidGlassForeground, chromeEnvelope, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(
                palette.key,
                "liquidGlassSecondaryForeground",
                look.liquidGlassSecondaryForeground,
                chromeEnvelope,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(palette.key, "liquidGlassRimBorder", look.liquidGlassRimBorder, chromeEnvelope, ColorContrast.WCAG_AA_CHROME)

            val frostedCardEnvelope = runtimeEnvelope(
                look = look,
                extra = extra,
                baseSurface = look.cardContrastSurface,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            assertMinContrast(palette.key, "cardContentColor", look.cardContentColor, frostedCardEnvelope, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(palette.key, "textButtonContent", look.textButtonContent, frostedCardEnvelope, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(
                palette.key,
                "chipInactiveContent",
                look.chipInactiveContent,
                listOf(look.chipInactiveContainer) + frostedCardEnvelope,
                ColorContrast.WCAG_AA_TEXT,
            )
            val cardBorderColor = (look.cardBorder?.brush as? SolidColor)?.value
            assertTrue("${palette.key} frosted card must have solid cardBorder", cardBorderColor != null)
            assertMinContrast(palette.key, "cardBorder", cardBorderColor!!, frostedCardEnvelope, ColorContrast.WCAG_AA_CHROME)

            val outlinedButtonEnvelope = runtimeEnvelope(
                look = look,
                extra = extra,
                baseSurface = scheme.surfaceContainerHigh,
                alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
            )
            assertMinContrast(
                palette.key,
                "outlinedButtonContent",
                look.outlinedButtonContent,
                outlinedButtonEnvelope,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                palette.key,
                "outlinedButtonBorder",
                look.outlinedButtonBorder,
                outlinedButtonEnvelope,
                ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun nonFrostedLayoutPackPreservesOpaqueSecondaryControlClamping() {
        val layout = LayoutPacks.SWISS
        val palette = Palettes.byKey("liquid_glass_dark")
        val scheme = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        val look = LookResolver.resolve(layout, scheme, extra, palette.effects)

        assertEquals(
            ColorContrast.ensureMinContrast(scheme.primary, look.cardContrastSurface, ColorContrast.WCAG_AA_TEXT),
            look.textButtonContent,
        )
        assertEquals(
            ColorContrast.ensureMinContrast(scheme.onSurface, look.chipInactiveContainer, ColorContrast.WCAG_AA_TEXT),
            look.chipInactiveContent,
        )
    }

    @Test
    fun polishedGlassFrostedTokensMeetCompositeEnvelopeContrastAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val layout = LayoutPacks.POLISHED
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(layout))

        fun runtimeEnvelope(
            look: ResolvedLook,
            extra: LinkpointColors,
            baseSurface: Color,
            alpha: Float,
            refractionStrength: Float,
        ): List<Color> {
            val baseWithOverlay = if (look.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = baseSurface,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
            } else {
                baseSurface
            }
            val resolvedTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = baseWithOverlay,
                alpha = alpha,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
            return listOf(baseSurface.copy(alpha = 1f)) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = resolvedTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
        }

        fun assertMinContrast(
            paletteKey: String,
            tokenName: String,
            fg: Color,
            surfaces: List<Color>,
            minRatio: Double,
        ) {
            val worst = surfaces.minOf { ColorContrast.contrastRatio(fg, it) }
            assertTrue(
                "$paletteKey POLISHED $tokenName worst-case contrast ${"%.2f".format(worst)}:1 < $minRatio:1",
                worst >= minRatio - 0.01,
            )
        }

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(layout, scheme, extra, palette.effects)

            val cardEnvelope = runtimeEnvelope(
                look = look,
                extra = extra,
                baseSurface = look.cardContrastSurface,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            assertMinContrast(palette.key, "cardContentColor", look.cardContentColor, cardEnvelope, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(palette.key, "textButtonContent", look.textButtonContent, cardEnvelope, ColorContrast.WCAG_AA_TEXT)

            val chipEnvelope = runtimeEnvelope(
                look = look,
                extra = extra,
                baseSurface = look.chipInactiveContainer,
                alpha = 0.76f,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            ) + cardEnvelope
            assertMinContrast(palette.key, "chipInactiveContent", look.chipInactiveContent, chipEnvelope, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(palette.key, "chipBorderColor", look.chipBorderColor, chipEnvelope, ColorContrast.WCAG_AA_CHROME)

            val segRefBg = if (look.segInactiveContainer == Color.Transparent) scheme.surface else look.segInactiveContainer
            val segEnvelope = runtimeEnvelope(
                look = look,
                extra = extra,
                baseSurface = segRefBg,
                alpha = 0.72f,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            ) + cardEnvelope
            assertMinContrast(palette.key, "segInactiveContent", look.segInactiveContent, segEnvelope, ColorContrast.WCAG_AA_TEXT)

            val inputEnvelope = runtimeEnvelope(
                look = look,
                extra = extra,
                baseSurface = look.inputContainer,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            ) + cardEnvelope
            assertMinContrast(palette.key, "inputTextColor", look.inputTextColor, inputEnvelope, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(palette.key, "inputPlaceholderColor", look.inputPlaceholderColor, inputEnvelope, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(palette.key, "inputFocusedBorder", look.inputFocusedBorder, inputEnvelope, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast(palette.key, "inputUnfocusedBorder", look.inputUnfocusedBorder, inputEnvelope, ColorContrast.WCAG_AA_CHROME)

            val outlinedButtonEnvelope = runtimeEnvelope(
                look = look,
                extra = extra,
                baseSurface = scheme.surfaceContainerHigh,
                alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
            )
            assertMinContrast(palette.key, "outlinedButtonContent", look.outlinedButtonContent, outlinedButtonEnvelope, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(palette.key, "outlinedButtonBorder", look.outlinedButtonBorder, outlinedButtonEnvelope, ColorContrast.WCAG_AA_CHROME)
        }
    }

    @Test
    fun frostedLayoutsResolveFallbackBlurAcrossAllCanonicalPalettesAndMaterialYou() {
        val frostedLayouts = listOf(
            LayoutPacks.LIQUID_GLASS to LookResolver.DEFAULT_FROSTED_BACKDROP_BLUR_RADIUS_DP,
            LayoutPacks.POLISHED to LookResolver.DEFAULT_SOFT_FROSTED_BACKDROP_BLUR_RADIUS_DP,
            LayoutPacks.ORBITAL to 14f,
            LayoutPacks.PSP_XMB to 12f,
        )
        assertEquals(
            setOf(NavChrome.LIQUID_GLASS, NavChrome.BOTTOM_DOCK, NavChrome.ORBITAL_HUD, NavChrome.PSP_XMB),
            frostedLayouts.map { (layout, _) -> layout.navChrome }.toSet(),
        )
        assertEquals(16f, LookResolver.DEFAULT_FROSTED_BACKDROP_BLUR_RADIUS_DP, 0.001f)
        assertEquals(10f, LookResolver.DEFAULT_SOFT_FROSTED_BACKDROP_BLUR_RADIUS_DP, 0.001f)
        val allPalettes = Palettes.ALL + Palettes.MATERIAL_YOU
        val explicitBlurPalettes = Palettes.ALL.filter { it.effects?.blur?.enabled == true }
        assertEquals("Expected 8 canonical palettes with explicit enabled BlurEffect", 8, explicitBlurPalettes.size)

        for ((layout, expectedFallbackBlur) in frostedLayouts) {
            assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(layout))
            for (palette in allPalettes) {
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, scheme, extra, palette.effects)

                assertTrue(
                    "${layout.key}/${palette.key} must resolve positive backdropBlurRadiusDp",
                    look.backdropBlurRadiusDp > 0f,
                )

                val declaredBlur = palette.effects?.blur
                if (declaredBlur != null && declaredBlur.enabled) {
                    assertTrue(
                        "${palette.key} explicit blur radius ${declaredBlur.radius} expected in 12f..18f",
                        declaredBlur.radius in 12f..18f,
                    )
                    assertEquals(
                        "${layout.key}/${palette.key} must preserve explicit BlurEffect radius",
                        declaredBlur.radius,
                        look.backdropBlurRadiusDp,
                        0.001f,
                    )
                    assertTrue(look.paletteBlurEnabled)
                    assertEquals(declaredBlur.radius, look.paletteBlurRadius, 0.001f)
                } else {
                    assertEquals(
                        "${layout.key}/${palette.key} must fall back to pack default frosted blur radius",
                        expectedFallbackBlur,
                        look.backdropBlurRadiusDp,
                        0.001f,
                    )
                    assertFalse(look.paletteBlurEnabled)
                    assertEquals(0f, look.paletteBlurRadius, 0.001f)
                }
            }
        }
    }

    @Test
    fun frostedFallbackRespectsExplicitOptOutHighContrastAndNonFrostedLayouts() {
        val frostedLayout = LayoutPacks.LIQUID_GLASS
        val materialYou = Palettes.MATERIAL_YOU
        val scheme = buildLinkpointColorScheme(materialYou, frostedLayout)
        val extra = buildLinkpointExtraColors(materialYou, frostedLayout)

        // Explicit BlurEffect(enabled = false) opts out even under FROSTED layout
        val disabledBlurEffects = PaletteEffects(
            shadows = ShadowEffect(enabled = false, elevation = 0f, blur = 0f, color = 0),
            blur = BlurEffect(enabled = false, radius = 18f),
        )
        val optedOutLook = LookResolver.resolve(frostedLayout, scheme, extra, paletteEffects = disabledBlurEffects)
        assertFalse(optedOutLook.paletteBlurEnabled)
        assertEquals(0f, optedOutLook.paletteBlurRadius, 0.001f)
        assertEquals(0f, optedOutLook.backdropBlurRadiusDp, 0.001f)

        // High Contrast disables backdropBlurRadiusDp across all 64 canonical palettes and Material You
        for (palette in Palettes.ALL + Palettes.MATERIAL_YOU) {
            val hcScheme = buildLinkpointColorScheme(palette, frostedLayout, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, frostedLayout, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = frostedLayout,
                colorScheme = hcScheme,
                extra = hcExtra,
                paletteEffects = palette.effects,
                highContrast = true,
            )
            assertEquals(
                "${palette.key} must disable backdropBlurRadiusDp in high contrast",
                0f,
                hcLook.backdropBlurRadiusDp,
                0.001f,
            )
        }

        // High Contrast disables backdropBlurRadiusDp across soft-card frosted packs too
        for (layout in listOf(LayoutPacks.POLISHED, LayoutPacks.ORBITAL, LayoutPacks.PSP_XMB)) {
            val hcLook = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(materialYou, layout, highContrast = true),
                extra = buildLinkpointExtraColors(materialYou, layout, highContrast = true),
                paletteEffects = materialYou.effects,
                highContrast = true,
            )
            assertEquals(
                "${layout.key} must disable backdropBlurRadiusDp in high contrast",
                0f,
                hcLook.backdropBlurRadiusDp,
                0.001f,
            )
        }

        // Non-frosted layouts resolve 0f when paletteEffects?.blur is null
        val nonFrostedLayouts = listOf(
            LayoutPacks.SWISS to SurfaceTreatment.STANDARD,
            LayoutPacks.WIN95 to SurfaceTreatment.BEVEL,
            LayoutPacks.FRUTIGER_AERO to SurfaceTreatment.GLOSS,
            LayoutPacks.MAC_AQUA to SurfaceTreatment.AQUA_PORCELAIN,
        )
        for ((layout, expectedTreatment) in nonFrostedLayouts) {
            assertEquals(expectedTreatment, LookResolver.surfaceTreatmentFor(layout))
            val nonFrostedLook = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(materialYou, layout),
                extra = buildLinkpointExtraColors(materialYou, layout),
                paletteEffects = materialYou.effects,
            )
            assertEquals(
                "${layout.key} ($expectedTreatment) must resolve 0f backdropBlurRadiusDp when blur is null",
                0f,
                nonFrostedLook.backdropBlurRadiusDp,
                0.001f,
            )
        }
    }

    @Test
    fun softCardPacksResolveCanonicalShadowElevationAndAccentBarWidthAndRespectShadowPolicyNone() {
        val expectedElevations = listOf(
            LayoutPacks.POLISHED to 4.dp,
            LayoutPacks.PSP_XMB to 4.dp,
            LayoutPacks.MAC_AQUA to 4.dp,
            LayoutPacks.ORBITAL to 8.dp,
            LayoutPacks.LIQUID_GLASS to 6.dp,
        )
        val palette = Palettes.MATERIAL_YOU
        for ((layout, expectedElevation) in expectedElevations) {
            assertEquals(
                "${layout.key} card shadow elevation must be $expectedElevation",
                expectedElevation,
                resolveCardShadowElevation(layout),
            )
            assertEquals(
                "${layout.key} with ShadowPolicy.NONE must resolve 0.dp",
                0.dp,
                resolveCardShadowElevation(layout.copy(shadowPolicy = ShadowPolicy.NONE)),
            )
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(palette, layout),
                extra = buildLinkpointExtraColors(palette, layout),
                paletteEffects = palette.effects,
            )
            assertEquals(expectedElevation, look.cardShadowElevation)
            if (layout.look.card == CardStyle.SOFT) {
                assertEquals("${layout.key} cardAccentBarWidth must be 3.dp", 3.dp, look.cardAccentBarWidth)
            }
        }
        val metroLook = LookResolver.resolve(
            layout = LayoutPacks.METRO,
            colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.METRO),
            extra = buildLinkpointExtraColors(palette, LayoutPacks.METRO),
            paletteEffects = palette.effects,
        )
        assertEquals("Metro CardStyle.FLAT cardAccentBarWidth must remain 4.dp", 4.dp, metroLook.cardAccentBarWidth)
    }

    @Test
    fun liquidGlassBackdropBlurElementComparesFieldsByValue() {
        val base = LiquidGlassBackdropBlurElement(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 18f,
        )
        val identical = LiquidGlassBackdropBlurElement(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 18f,
        )
        assertEquals(base, identical)
        assertEquals(base.hashCode(), identical.hashCode())
        assertNotEquals(base, base.copy(active = false))
        assertNotEquals(base, base.copy(surfaceTreatment = SurfaceTreatment.STANDARD))
        assertNotEquals(base, base.copy(glassEffectsEnabled = false))
        assertNotEquals(base, base.copy(backdropBlurAllowed = false))
        assertNotEquals(base, base.copy(blurRadiusDp = 12f))
    }

    @Test
    fun liquidGlassBackdropBlurNodeCachesRenderEffectAndClearsOnDeactivationOrDetach() {
        val allocatedRadii = mutableListOf<Float>()
        val node = LiquidGlassBackdropBlurNode(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 16f,
            sdkInt = UiEffectsPolicy.MIN_BACKDROP_BLUR_API,
            renderEffectFactory = { radiusPx ->
                allocatedRadii += radiusPx
                ComposeBlurEffect(radiusX = radiusPx, radiusY = radiusPx)
            },
        )
        val scope = RecordingGraphicsLayerScope(density = 2.0f)

        // First layer pass allocates once for 16dp @ 2x = 32px
        assertTrue(node.isBlurEligible())
        with(node) { scope.applyLayerBlock() }
        assertEquals(listOf(32f), allocatedRadii)
        val firstEffect = scope.renderEffect
        assertTrue(firstEffect != null)

        // Repeated pass with identical inputs reuses cached RenderEffect without reallocating
        with(node) { scope.applyLayerBlock() }
        assertEquals(listOf(32f), allocatedRadii)
        assertSame(firstEffect, scope.renderEffect)

        // No-op update keeps cached RenderEffect intact
        node.update(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 16f,
        )
        with(node) { scope.applyLayerBlock() }
        assertEquals(listOf(32f), allocatedRadii)
        assertSame(firstEffect, scope.renderEffect)

        // Changing blurRadiusDp reallocates for 24dp @ 2x = 48px
        node.update(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 24f,
        )
        with(node) { scope.applyLayerBlock() }
        assertEquals(listOf(32f, 48f), allocatedRadii)
        val secondEffect = scope.renderEffect
        assertNotSame(firstEffect, secondEffect)

        // Changing density at runtime alters pixel radius (24dp @ 3x = 72px) and reallocates
        scope.density = 3.0f
        with(node) { scope.applyLayerBlock() }
        assertEquals(listOf(32f, 48f, 72f), allocatedRadii)
        val thirdEffect = scope.renderEffect
        assertNotSame(secondEffect, thirdEffect)

        // Deactivating clears cached RenderEffect and suppresses blur eligibility
        node.update(
            active = false,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 24f,
        )
        assertFalse(node.isBlurEligible())
        with(node) { scope.applyLayerBlock() }
        assertNull(scope.renderEffect)
        assertEquals(listOf(32f, 48f, 72f), allocatedRadii)

        // Reactivating allocates a fresh RenderEffect because deactivation cleared the cache
        node.update(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 24f,
        )
        assertTrue(node.isBlurEligible())
        with(node) { scope.applyLayerBlock() }
        assertEquals(listOf(32f, 48f, 72f, 72f), allocatedRadii)
        val fourthEffect = scope.renderEffect
        assertNotSame(thirdEffect, fourthEffect)

        // Detaching clears the cached RenderEffect so a subsequent layer pass reallocates cleanly
        node.onDetach()
        with(node) { scope.applyLayerBlock() }
        assertEquals(listOf(32f, 48f, 72f, 72f, 72f), allocatedRadii)
        assertNotSame(fourthEffect, scope.renderEffect)

        // API < 31 node is ineligible and never allocates a RenderEffect
        val preApi31Allocations = mutableListOf<Float>()
        val preApi31Node = LiquidGlassBackdropBlurNode(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 16f,
            sdkInt = UiEffectsPolicy.MIN_BACKDROP_BLUR_API - 1,
            renderEffectFactory = { radiusPx ->
                preApi31Allocations += radiusPx
                ComposeBlurEffect(radiusX = radiusPx, radiusY = radiusPx)
            },
        )
        assertFalse(preApi31Node.isBlurEligible())
        with(preApi31Node) { scope.applyLayerBlock() }
        assertNull(scope.renderEffect)
        assertTrue(preApi31Allocations.isEmpty())
    }

    private class RecordingGraphicsLayerScope(
        override var density: Float,
    ) : GraphicsLayerScope by GraphicsLayerScope() {
        override var renderEffect: ComposeRenderEffect? = null
    }
}
