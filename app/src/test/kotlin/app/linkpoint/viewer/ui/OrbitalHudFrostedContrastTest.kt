package app.linkpoint.viewer.ui

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.isOrbitalHudLayout
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import app.linkpoint.viewer.ui.components.calibrateFrostedControlLook
import app.linkpoint.viewer.ui.components.frostedPanelCompositeEnvelope
import app.linkpoint.viewer.ui.components.hudChipBorderColor
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.resolveDesktopSurfaceForegroundColor
import app.linkpoint.viewer.ui.components.resolveFrostedSegmentedBarBorders
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveOrbitalCheckboxColors
import app.linkpoint.viewer.ui.components.resolveOrbitalRadioColors
import app.linkpoint.viewer.ui.components.resolveOrbitalSliderThumbColors
import app.linkpoint.viewer.ui.components.resolveOrbitalSwitchColors
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG 2.2 AA contrast verification for Orbital HUD chrome tokens across all 64 canonical
 * palettes in both frosted (`glassEnabled = true`) and opaque (`glassEnabled = false`) modes.
 */
class OrbitalHudFrostedContrastTest {

    private companion object {
        const val ORBITAL_GLASS_ALPHA = 0.82f
        const val ORBITAL_MODAL_GLASS_ALPHA = 0.88f
        const val ORBITAL_GLASS_REFRACTION = 0.95f
        const val LOGIN_CARD_GLASS_ALPHA = 0.84f
        const val LOGIN_CARD_GLASS_REFRACTION = 1.0f
        const val ORBITAL_CHIP_GLASS_ALPHA = 0.74f
        const val ORBITAL_CHIP_GLASS_REFRACTION = 0.80f
        const val CONTRAST_EPSILON = 0.01
    }

    private fun orbitalFrostedEnvelope(
        baseSurface: Color,
        highlight: Color,
        isLight: Boolean,
        alpha: Float = ORBITAL_GLASS_ALPHA,
        refractionStrength: Float = ORBITAL_GLASS_REFRACTION,
        highContrast: Boolean = false,
    ): List<Color> {
        val tint = ColorContrast.resolveLiquidGlassTintForContrast(
            baseTint = baseSurface,
            alpha = alpha,
            highlight = highlight,
            isLight = isLight,
            highContrast = highContrast,
            refractionStrength = refractionStrength,
        )
        return ColorContrast.liquidGlassCompositeEnvelope(
            tint = tint,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
        )
    }

    private fun assertMinContrast(
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1",
            ratio >= minRatio - CONTRAST_EPSILON,
        )
    }

    @Test
    fun orbitalCanopySubtitleColor_meetsWcagAaInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("stargate_atlantis", "metro_magenta", "bauhaus")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)

            val singleArgOpaque = resolveOrbitalCanopySubtitleColor(scheme)
            val explicitOpaque = resolveOrbitalCanopySubtitleColor(
                colorScheme = scheme,
                glassEnabled = false,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            assertEquals(
                "${palette.key} single-arg resolveOrbitalCanopySubtitleColor must match glassEnabled=false",
                singleArgOpaque,
                explicitOpaque,
            )
            assertMinContrast(
                "${palette.key} opaque canopy subtitle vs surfaceContainerHigh",
                singleArgOpaque,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )

            val frostedSubtitle = resolveOrbitalCanopySubtitleColor(
                colorScheme = scheme,
                glassEnabled = true,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val envelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            assertEquals(4, envelope.size)
            assertMinContrast(
                "${palette.key} frosted canopy subtitle vs opaque surfaceContainerHigh",
                frostedSubtitle,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted canopy subtitle vs envelope[$idx]",
                    frostedSubtitle,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalHudFrostedLookTokens_meetWcagAaTextAndChromeContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("emerald", "cobalt", "stargate_atlantis")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val capsuleEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val railEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainer,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val accentBorder = resolveOrbitalCapsuleBorderColor(scheme)

            // Canopy title (liquidGlassForeground) >= 4.5:1 over frosted canopy envelope
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted canopy title vs canopy envelope[$idx]",
                    look.liquidGlassForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // Inactive dock & rail tabs (liquidGlassSecondaryForeground) >= 4.5:1
            assertMinContrast(
                "${palette.key} frosted inactive rail/dock tab vs opaque surfaceContainerHigh",
                look.liquidGlassSecondaryForeground,
                scheme.surfaceContainerHigh.copy(alpha = 1f),
                ColorContrast.WCAG_AA_TEXT,
            )
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted inactive dock/rail tab vs capsule envelope[$idx]",
                    look.liquidGlassSecondaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
            assertMinContrast(
                "${palette.key} frosted inactive rail tab vs opaque surfaceContainer",
                look.liquidGlassSecondaryForeground,
                scheme.surfaceContainer.copy(alpha = 1f),
                ColorContrast.WCAG_AA_TEXT,
            )
            railEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted inactive rail tab vs rail envelope[$idx]",
                    look.liquidGlassSecondaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // Inactive nav pill borders (liquidGlassRimBorder) >= 3.0:1
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted inactive dock/rail pill border vs capsule envelope[$idx]",
                    look.liquidGlassRimBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
            railEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted inactive rail pill border vs rail envelope[$idx]",
                    look.liquidGlassRimBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            // Active nav pill, capsule border & canopy/rail beacon dots (resolveOrbitalCapsuleBorderColor) >= 3.0:1
            assertMinContrast(
                "${palette.key} active pill border / canopy & rail beacon vs surfaceContainerHigh",
                accentBorder,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} rail beacon dot vs opaque surfaceContainer",
                accentBorder,
                scheme.surfaceContainer,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} active pill border vs background",
                accentBorder,
                scheme.background,
                ColorContrast.WCAG_AA_CHROME,
            )
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} active dock/rail pill border / canopy & rail beacon vs capsule envelope[$idx]",
                    accentBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
            railEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} active rail pill border / rail beacon vs rail envelope[$idx]",
                    accentBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalRailDividersAndActivePills_meetWcagAaInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("liquid_glass_dark", "emerald", "cobalt", "stargate_atlantis")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val opaqueRailSurfaceHigh = scheme.surfaceContainerHigh.copy(alpha = 1f)
            val opaqueRailSurface = scheme.surfaceContainer.copy(alpha = 1f)
            val opaqueBackground = scheme.background.copy(alpha = 1f)
            val railEnvelopeHigh = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val railEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainer,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )

            val frostedHeaderDivider = resolveOrbitalRailDividerColor(
                colorScheme = scheme,
                look = look,
                glassEnabled = true,
            )
            assertEquals(
                "${palette.key} frosted rail header divider must use look.liquidGlassRimBorder",
                look.liquidGlassRimBorder,
                frostedHeaderDivider,
            )
            assertMinContrast(
                "${palette.key} frosted rail header divider vs opaque surfaceContainerHigh",
                frostedHeaderDivider,
                opaqueRailSurfaceHigh,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} frosted rail header divider vs opaque surfaceContainer",
                frostedHeaderDivider,
                opaqueRailSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            railEnvelopeHigh.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted rail header divider vs surfaceContainerHigh envelope[$idx]",
                    frostedHeaderDivider,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
            railEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted rail header divider vs rail envelope[$idx]",
                    frostedHeaderDivider,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            val opaqueHeaderDivider = resolveOrbitalRailDividerColor(
                colorScheme = scheme,
                look = look,
                glassEnabled = false,
            )
            assertMinContrast(
                "${palette.key} opaque rail header divider vs opaque surfaceContainerHigh",
                opaqueHeaderDivider,
                opaqueRailSurfaceHigh,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} opaque rail header divider vs opaque surfaceContainer",
                opaqueHeaderDivider,
                opaqueRailSurface,
                ColorContrast.WCAG_AA_CHROME,
            )

            val frostedVerticalDivider = resolveOrbitalRailDividerColor(
                colorScheme = scheme,
                look = look,
                glassEnabled = true,
                onBackground = true,
            )
            assertMinContrast(
                "${palette.key} frosted vertical rail divider vs background",
                frostedVerticalDivider,
                opaqueBackground,
                ColorContrast.WCAG_AA_CHROME,
            )

            val opaqueVerticalDivider = resolveOrbitalRailDividerColor(
                colorScheme = scheme,
                look = look,
                glassEnabled = false,
                onBackground = true,
            )
            assertMinContrast(
                "${palette.key} opaque vertical rail divider vs background",
                opaqueVerticalDivider,
                opaqueBackground,
                ColorContrast.WCAG_AA_CHROME,
            )

            val activePillColors = scheme.opaqueContainerColors(ContainerTone.PRIMARY)
            assertEquals(
                "${palette.key} active pill container must be opaque",
                1f,
                activePillColors.container.alpha,
                0.001f,
            )
            assertMinContrast(
                "${palette.key} active pill onPrimaryContainer vs opaque primaryContainer",
                scheme.onPrimaryContainer,
                activePillColors.container,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} active pill content vs opaque primaryContainer",
                activePillColors.content,
                activePillColors.container,
                ColorContrast.WCAG_AA_TEXT,
            )

            val opaqueActivePillBorder = resolveOrbitalActiveNavPillBorderColor(scheme, look)
            assertEquals(
                "${palette.key} opaque active pill border must match themedBorder(containerColor = primaryContainer)",
                resolveThemedBorderSpec(
                    look = look,
                    color = resolveOrbitalCapsuleBorderColor(scheme),
                    containerColor = activePillColors.container,
                ).color,
                opaqueActivePillBorder,
            )
            assertMinContrast(
                "${palette.key} opaque active pill border vs opaque primaryContainer",
                opaqueActivePillBorder,
                activePillColors.container,
                ColorContrast.WCAG_AA_CHROME,
            )

            val frostedSpec = resolveFrostedSurfaceTreatment(
                resolvedContainer = scheme.surfaceContainerHigh,
                isLight = extra.isLight,
                colorScheme = scheme,
                rawContentColor = scheme.onSurface,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
            val frostedLook = calibrateFrostedControlLook(
                look = look,
                frostedSpec = frostedSpec,
                colorScheme = scheme,
            )
            val frostedActivePillBorder = resolveOrbitalActiveNavPillBorderColor(scheme, frostedLook)
            assertEquals(
                "${palette.key} frosted active pill border must match themedBorder(containerColor = primaryContainer)",
                resolveThemedBorderSpec(
                    look = frostedLook,
                    color = resolveOrbitalCapsuleBorderColor(scheme),
                    containerColor = activePillColors.container,
                ).color,
                frostedActivePillBorder,
            )
            assertMinContrast(
                "${palette.key} frosted active pill border vs opaque primaryContainer",
                frostedActivePillBorder,
                activePillColors.container,
                ColorContrast.WCAG_AA_CHROME,
            )

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalHudFrostedModalsAndSheets_meetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf(
            "liquid_glass_dark",
            "stargate_atlantis",
            "emerald",
            "aurora",
            "noir",
        )
        val typography = Typography()
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL, scheme)
            val look = LookResolver.resolve(
                LayoutPacks.ORBITAL,
                scheme,
                extra,
                palette.effects,
                palette.desktopAdaptation,
            )

            val frostedTokens = modalChromeTokens(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = look,
                glassEnabled = true,
            )
            assertEquals("${palette.key} frosted Orbital modal surfaceColor must be Transparent", Color.Transparent, frostedTokens.surfaceColor)
            assertNull("${palette.key} frosted Orbital modal border must be null", frostedTokens.border)

            val rawBaseTint = if (look.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = frostedTokens.opaqueSurfaceRef,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
            } else {
                frostedTokens.opaqueSurfaceRef
            }
            val modalTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = rawBaseTint,
                alpha = ORBITAL_MODAL_GLASS_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ORBITAL_GLASS_REFRACTION,
            )
            val bodyEnvelope = listOf(frostedTokens.opaqueSurfaceRef) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = modalTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ORBITAL_GLASS_REFRACTION,
            )
            val orbitalHeaderOverlay = frostedTokens.panelStyle.headerBackground
            assertTrue(
                "${palette.key} Orbital modal headerBackground must remain translucent (<= 10% tint), was ${orbitalHeaderOverlay.alpha}",
                orbitalHeaderOverlay.alpha in 0f..0.105f,
            )
            val headerEnvelope = bodyEnvelope.map { bg -> ColorContrast.compositeOver(orbitalHeaderOverlay, bg) }

            bodyEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} Orbital modal contentColor vs body[$idx]", frostedTokens.contentColor, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal dismissContent vs body[$idx]", frostedTokens.dismissContent, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal borderColor vs body[$idx]", frostedTokens.borderColor, bg, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("${palette.key} Orbital sheet dragHandleColor vs body[$idx]", frostedTokens.dragHandleColor, bg, ColorContrast.WCAG_AA_CHROME)
            }
            headerEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} Orbital modal headerForeground vs header[$idx]", frostedTokens.headerForeground, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal panelStyle.titleColor vs header[$idx]", frostedTokens.panelStyle.titleColor, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal subtitleColor vs header[$idx]", frostedTokens.subtitleColor, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal panelStyle.headerSubtitleColor vs header[$idx]", frostedTokens.panelStyle.headerSubtitleColor, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal panelStyle.closeIconTint vs header[$idx]", frostedTokens.panelStyle.closeIconTint, bg, ColorContrast.WCAG_AA_CHROME)
            }

            // Opaque fallback when glassEnabled = false
            val opaqueTokens = modalChromeTokens(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = look,
                glassEnabled = false,
            )
            assertEquals("${palette.key} opaque Orbital modal surfaceColor must match opaqueSurfaceRef", opaqueTokens.opaqueSurfaceRef, opaqueTokens.surfaceColor)
            assertMinContrast("${palette.key} opaque Orbital modal contentColor vs surface", opaqueTokens.contentColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("${palette.key} opaque Orbital modal headerForeground vs headerBg", opaqueTokens.headerForeground, opaqueTokens.headerBackgroundRef, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("${palette.key} opaque Orbital modal subtitleColor vs subtitleBg", opaqueTokens.subtitleColor, opaqueTokens.subtitleBackgroundRef, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("${palette.key} opaque Orbital modal dismissContent vs surface", opaqueTokens.dismissContent, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("${palette.key} opaque Orbital modal borderColor vs surface", opaqueTokens.borderColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("${palette.key} opaque Orbital sheet dragHandleColor vs surface", opaqueTokens.dragHandleColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME)

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalLoginBeaconColor_meetsWcagAaInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("stargate_atlantis", "noir", "liquid_glass")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val opaqueCardSurface = look.cardSurface.copy(alpha = 1f)

            val singleArgOpaque = resolveOrbitalLoginBeaconColor(scheme)
            val explicitOpaque = resolveOrbitalLoginBeaconColor(
                colorScheme = scheme,
                opaqueCardSurface = opaqueCardSurface,
                glassEnabled = false,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            assertEquals(
                "${palette.key} single-arg resolveOrbitalLoginBeaconColor must match glassEnabled=false",
                singleArgOpaque,
                explicitOpaque,
            )
            assertMinContrast(
                "${palette.key} opaque login beacon vs cardSurface",
                singleArgOpaque,
                opaqueCardSurface,
                ColorContrast.WCAG_AA_TEXT,
            )

            val frostedBeacon = resolveOrbitalLoginBeaconColor(
                colorScheme = scheme,
                opaqueCardSurface = opaqueCardSurface,
                glassEnabled = true,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val envelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                alpha = LOGIN_CARD_GLASS_ALPHA,
                refractionStrength = LOGIN_CARD_GLASS_REFRACTION,
            )
            assertEquals(4, envelope.size)
            assertMinContrast(
                "${palette.key} frosted login beacon vs opaque cardSurface",
                frostedBeacon,
                opaqueCardSurface,
                ColorContrast.WCAG_AA_TEXT,
            )
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted login beacon vs envelope[$idx]",
                    frostedBeacon,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalSnackbarStyle_meetsWcagAaInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val overlayRegressionPalettes = setOf(
            "liquid_glass",
            "liquid_sky",
            "aero",
            "solarpunk",
        )
        val auditRegressionPalettes = setOf(
            "retro_os",
            "metro_zune",
            "liquid_glass_dark",
            "metro_magenta",
            "lcars_picard",
            "aurora",
        ) + overlayRegressionPalettes
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            if (palette.key in overlayRegressionPalettes) {
                assertTrue(
                    "${palette.key} must have paletteOverlayEnabled = true for overlay calibration test",
                    look.paletteOverlayEnabled,
                )
            }
            val style = resolveLinkpointSnackbarStyle(look, scheme)

            val frostedSpec = resolveFrostedSurfaceTreatment(
                resolvedContainer = style.containerColor,
                isLight = ColorContrast.isLightSurface(style.containerColor),
                colorScheme = scheme,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
                minTextContrast = look.textFloor,
                minChromeContrast = look.chromeFloor,
            )
            val envelope = frostedSpec.compositeEnvelope
            assertEquals(5, envelope.size)

            // Opaque inverseSurface contrast
            assertMinContrast(
                "${palette.key} snackbar message vs opaque inverseSurface",
                style.contentColor,
                style.containerColor,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} snackbar action vs opaque inverseSurface",
                style.actionContentColor,
                style.containerColor,
                ColorContrast.WCAG_AA_TEXT,
            )

            // Frosted composite envelope contrast
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} snackbar message vs frosted envelope[$idx]",
                    style.contentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} snackbar action vs frosted envelope[$idx]",
                    style.actionContentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // Border contrast (when present) against opaque container and frosted envelope
            val borderColor = (style.border?.brush as? SolidColor)?.value
            if (borderColor != null) {
                assertMinContrast(
                    "${palette.key} snackbar border vs opaque inverseSurface",
                    borderColor,
                    style.containerColor,
                    ColorContrast.WCAG_AA_CHROME,
                )
                envelope.forEachIndexed { idx, bg ->
                    assertMinContrast(
                        "${palette.key} snackbar border vs frosted envelope[$idx]",
                        borderColor,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun lookResolverOrbitalTokens_meetWcagAaOverFrostedCardAndChipEnvelopesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("stargate_atlantis", "emerald", "liquid_glass_dark")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val cardEnvelope = orbitalFrostedEnvelope(
                baseSurface = look.cardSurface.copy(alpha = 1f),
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            val chipEnvelope = orbitalFrostedEnvelope(
                baseSurface = look.chipInactiveContainer.copy(alpha = 1f),
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                alpha = ORBITAL_CHIP_GLASS_ALPHA,
                refractionStrength = ORBITAL_CHIP_GLASS_REFRACTION,
            )

            assertMinContrast(
                "${palette.key} LookResolver.textButtonContent vs cardSurface",
                look.textButtonContent,
                look.cardSurface,
                ColorContrast.WCAG_AA_TEXT,
            )
            cardEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} LookResolver.textButtonContent vs frostedCardEnvelope[$idx]",
                    look.textButtonContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            assertMinContrast(
                "${palette.key} LookResolver.chipInactiveContent vs chipInactiveContainer",
                look.chipInactiveContent,
                look.chipInactiveContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            cardEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} LookResolver.chipInactiveContent vs frostedCardEnvelope[$idx]",
                    look.chipInactiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
            chipEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} LookResolver.chipInactiveContent vs frostedChipEnvelope[$idx]",
                    look.chipInactiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            assertMinContrast(
                "${palette.key} LookResolver.chipBorderColor vs chipInactiveContainer",
                look.chipBorderColor,
                look.chipInactiveContainer,
                ColorContrast.WCAG_AA_CHROME,
            )
            chipEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} LookResolver.chipBorderColor vs frostedChipEnvelope[$idx]",
                    look.chipBorderColor,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun themedToolPanelChrome_meetsWcagAaInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val typography = Typography()
        val auditRegressionPalettes = setOf("liquid_glass_dark", "emerald", "stargate_atlantis")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val resolved = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val panelEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val opaqueHeaderBg = ColorContrast.blend(scheme.surfaceContainerHigh, scheme.primary, 0.10f)

            val frostedStyle = panelChromeStyle(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = true,
            )
            val frostedHeaderEnvelope = panelEnvelope + panelEnvelope.map { bg ->
                ColorContrast.compositeOver(frostedStyle.headerBackground, bg)
            }

            assertMinContrast(
                "${palette.key} frosted panel title vs opaqueHeaderBg",
                frostedStyle.titleColor,
                opaqueHeaderBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} frosted panel subtitle vs opaqueHeaderBg",
                frostedStyle.subtitleColor,
                opaqueHeaderBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} frosted panel headerSubtitle vs opaqueHeaderBg",
                frostedStyle.headerSubtitleColor,
                opaqueHeaderBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} frosted panel closeIconTint vs opaqueHeaderBg",
                frostedStyle.closeIconTint,
                opaqueHeaderBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} frosted panel leadingBadgeColor vs opaqueHeaderBg",
                frostedStyle.leadingBadgeColor,
                opaqueHeaderBg,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} frosted panel bodyContentColor vs surfaceContainerHigh",
                frostedStyle.bodyContentColor,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )

            frostedHeaderEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted panel title vs headerEnvelope[$idx]",
                    frostedStyle.titleColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frosted panel subtitle vs headerEnvelope[$idx]",
                    frostedStyle.subtitleColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frosted panel headerSubtitle vs headerEnvelope[$idx]",
                    frostedStyle.headerSubtitleColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frosted panel closeIconTint vs headerEnvelope[$idx]",
                    frostedStyle.closeIconTint,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frosted panel leadingBadgeColor vs headerEnvelope[$idx]",
                    frostedStyle.leadingBadgeColor,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
            panelEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted panel bodyContentColor vs panelEnvelope[$idx]",
                    frostedStyle.bodyContentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            val opaqueStyle = panelChromeStyle(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = false,
            )
            val opaquePanelSurface = resolved.panelSurface.copy(alpha = 1f)
            val opaquePanelHeaderBg = ColorContrast.compositeOver(opaqueStyle.headerBackground, opaquePanelSurface)
            assertEquals(
                "${palette.key} opaque panel should retain 0.10f header tint",
                scheme.primary.copy(alpha = 0.10f),
                opaqueStyle.headerBackground,
            )
            assertMinContrast(
                "${palette.key} opaque panel title vs opaquePanelHeaderBg",
                opaqueStyle.titleColor,
                opaquePanelHeaderBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque panel subtitle vs opaquePanelHeaderBg",
                opaqueStyle.subtitleColor,
                opaquePanelHeaderBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque panel headerSubtitle vs opaquePanelHeaderBg",
                opaqueStyle.headerSubtitleColor,
                opaquePanelHeaderBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque panel closeIconTint vs opaquePanelHeaderBg",
                opaqueStyle.closeIconTint,
                opaquePanelHeaderBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque panel leadingBadgeColor vs opaquePanelHeaderBg",
                opaqueStyle.leadingBadgeColor,
                opaquePanelHeaderBg,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} opaque panel bodyContentColor vs panelSurface",
                opaqueStyle.bodyContentColor,
                opaquePanelSurface,
                ColorContrast.WCAG_AA_TEXT,
            )

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun themedHudSurfaceAndHudChip_meetWcagAaInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val typography = Typography()
        val auditRegressionPalettes = setOf("emerald", "navy", "liquid_glass_dark")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val resolved = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val panelEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val chipEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                alpha = ORBITAL_CHIP_GLASS_ALPHA,
                refractionStrength = ORBITAL_CHIP_GLASS_REFRACTION,
            )

            // ThemedHudSurface frosted & opaque
            val (frostedSurfaceFg, frostedSurfaceRefBg) = hudSurfaceColors(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = true,
            )
            assertEquals(scheme.surfaceContainerHigh, frostedSurfaceRefBg)
            assertMinContrast(
                "${palette.key} frosted hudSurfaceColors vs surfaceContainerHigh",
                frostedSurfaceFg,
                frostedSurfaceRefBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            panelEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted hudSurfaceColors vs panelEnvelope[$idx]",
                    frostedSurfaceFg,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            val (opaqueSurfaceFg, opaqueSurfaceRefBg) = hudSurfaceColors(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = false,
            )
            assertEquals(scheme.surfaceContainerHigh, opaqueSurfaceRefBg)
            assertMinContrast(
                "${palette.key} opaque hudSurfaceColors vs surfaceContainerHigh",
                opaqueSurfaceFg,
                opaqueSurfaceRefBg,
                ColorContrast.WCAG_AA_TEXT,
            )

            // ThemedHudChip inactive foreground & rim border (frosted & opaque)
            val (frostedChipFg, frostedChipRefBg) = hudChipColors(
                active = false,
                accent = scheme.primary,
                navChrome = NavChrome.ORBITAL_HUD,
                colorScheme = scheme,
                extra = extra,
                glassEnabled = true,
            )
            assertEquals(scheme.surfaceContainerHigh, frostedChipRefBg)
            assertMinContrast(
                "${palette.key} frosted hudChipColors vs surfaceContainerHigh",
                frostedChipFg,
                frostedChipRefBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            chipEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted hudChipColors vs chipEnvelope[$idx]",
                    frostedChipFg,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            val (opaqueChipFg, opaqueChipRefBg) = hudChipColors(
                active = false,
                accent = scheme.primary,
                navChrome = NavChrome.ORBITAL_HUD,
                colorScheme = scheme,
                extra = extra,
                glassEnabled = false,
            )
            assertEquals(scheme.surfaceContainerHigh, opaqueChipRefBg)
            assertMinContrast(
                "${palette.key} opaque hudChipColors vs surfaceContainerHigh",
                opaqueChipFg,
                opaqueChipRefBg,
                ColorContrast.WCAG_AA_TEXT,
            )

            val frostedChipBorder = hudChipBorderColor(
                active = false,
                accent = scheme.primary,
                navChrome = NavChrome.ORBITAL_HUD,
                colorScheme = scheme,
                extra = extra,
                glassEnabled = true,
            )
            assertMinContrast(
                "${palette.key} frosted hudChipBorderColor vs surfaceContainerHigh",
                frostedChipBorder,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_CHROME,
            )
            chipEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted hudChipBorderColor vs chipEnvelope[$idx]",
                    frostedChipBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            val opaqueChipBorder = hudChipBorderColor(
                active = false,
                accent = scheme.primary,
                navChrome = NavChrome.ORBITAL_HUD,
                colorScheme = scheme,
                extra = extra,
                glassEnabled = false,
            )
            assertMinContrast(
                "${palette.key} opaque hudChipBorderColor vs surfaceContainerHigh",
                opaqueChipBorder,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_CHROME,
            )

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalFrostedSegmentedSubViewBar_meetsWcagAaTextAndBorderContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf("stargate_atlantis", "calm", "cobalt", "paper", "liquid_glass_dark")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            val activeEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.segActiveContainer,
                alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA,
                highlight = extra.specularHighlight,
                isLight = ColorContrast.isLightSurface(look.segActiveContainer),
                refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            val inactiveEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.segInactiveContainer,
                alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            val borders = resolveFrostedSegmentedBarBorders(
                look = look,
                primary = scheme.primary,
                outlineVariant = scheme.outlineVariant,
            )

            assertEquals(5, activeEnvelope.size)
            assertEquals(5, inactiveEnvelope.size)

            activeEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} segActiveContent vs $surfaceLabel",
                    look.segActiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frostedActiveBorder vs $surfaceLabel",
                    borders.activeBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            inactiveEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} segInactiveContent vs $surfaceLabel",
                    look.segInactiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frostedOuterBorder vs $surfaceLabel",
                    borders.outerBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            // Opaque non-frosted layout pack verification
            val opaqueScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val opaqueExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
            val opaqueLook = LookResolver.resolve(LayoutPacks.DEFAULT, opaqueScheme, opaqueExtra, palette.effects)
            val opaqueActiveBg = if (opaqueLook.segActiveContainer == Color.Transparent) {
                opaqueScheme.surface
            } else {
                opaqueLook.segActiveContainer
            }
            val opaqueInactiveBg = if (opaqueLook.segInactiveContainer == Color.Transparent) {
                opaqueScheme.surface
            } else {
                opaqueLook.segInactiveContainer
            }
            assertMinContrast(
                "${palette.key} opaque segActiveContent",
                opaqueLook.segActiveContent,
                opaqueActiveBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque segInactiveContent",
                opaqueLook.segInactiveContent,
                opaqueInactiveBg,
                ColorContrast.WCAG_AA_TEXT,
            )

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalFrostedTextField_meetsWcagAaTextAndBorderContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf("stargate_atlantis", "calm", "cobalt", "paper", "liquid_glass_dark")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            val inputEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.inputContainer,
                alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            assertEquals(5, inputEnvelope.size)

            inputEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} inputTextColor vs $surfaceLabel",
                    look.inputTextColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} inputPlaceholderColor vs $surfaceLabel",
                    look.inputPlaceholderColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} inputFocusedLabelColor vs $surfaceLabel",
                    look.inputFocusedLabelColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} inputSupportingTextColor vs $surfaceLabel",
                    look.inputSupportingTextColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} inputFocusedBorder vs $surfaceLabel",
                    look.inputFocusedBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "${palette.key} inputUnfocusedBorder vs $surfaceLabel",
                    look.inputUnfocusedBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            // Opaque mode verification
            val opaqueScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val opaqueExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
            val opaqueLook = LookResolver.resolve(LayoutPacks.DEFAULT, opaqueScheme, opaqueExtra, palette.effects)
            assertMinContrast(
                "${palette.key} opaque inputTextColor",
                opaqueLook.inputTextColor,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque inputPlaceholderColor",
                opaqueLook.inputPlaceholderColor,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque inputFocusedLabelColor",
                opaqueLook.inputFocusedLabelColor,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque inputSupportingTextColor",
                opaqueLook.inputSupportingTextColor,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque inputFocusedBorder",
                opaqueLook.inputFocusedBorder,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} opaque inputUnfocusedBorder",
                opaqueLook.inputUnfocusedBorder,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_CHROME,
            )

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalFrostedTabRow_meetsWcagAaTextAndDividerContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf("stargate_atlantis", "calm", "cobalt", "paper", "liquid_glass_dark")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            val tabRowStyle = resolveThemedTabRowStyle(look)
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            val tabEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = tabRowStyle.containerColor,
                alpha = ColorContrast.LIQUID_GLASS_TAB_ROW_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_TAB_ROW_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            assertEquals(5, tabEnvelope.size)

            tabEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} tab contentColor vs $surfaceLabel",
                    tabRowStyle.contentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} tab unselectedContentColor vs $surfaceLabel",
                    tabRowStyle.unselectedContentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} tab dividerColor vs $surfaceLabel",
                    tabRowStyle.dividerColor,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            // Opaque mode verification
            val opaqueScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val opaqueExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
            val opaqueLook = LookResolver.resolve(LayoutPacks.DEFAULT, opaqueScheme, opaqueExtra, palette.effects)
            val opaqueTabStyle = resolveThemedTabRowStyle(opaqueLook)
            assertMinContrast(
                "${palette.key} opaque tab contentColor",
                opaqueTabStyle.contentColor,
                opaqueTabStyle.containerColor,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque tab unselectedContentColor",
                opaqueTabStyle.unselectedContentColor,
                opaqueTabStyle.containerColor,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque tab dividerColor",
                opaqueTabStyle.dividerColor,
                opaqueTabStyle.containerColor,
                ColorContrast.WCAG_AA_CHROME,
            )

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun resolveFrostedSurfaceTreatment_calibratesOnSurfaceOnSurfaceVariantAndPrimaryAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("stargate_atlantis", "noir")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            val spec = resolveFrostedSurfaceTreatment(
                resolvedContainer = scheme.hudOverlaySurface(look),
                isLight = extra.isLight,
                colorScheme = scheme,
                frostedRimBorderColor = scheme.hudOverlayBorderColor(look),
                rawContentColor = scheme.onSurface,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )

            assertEquals(5, spec.compositeEnvelope.size)
            spec.compositeEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} frosted contentColor vs $surfaceLabel",
                    spec.contentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frosted onSurface vs $surfaceLabel",
                    spec.onSurface,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frosted onSurfaceVariant vs $surfaceLabel",
                    spec.onSurfaceVariant,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frosted primary vs $surfaceLabel",
                    spec.primary,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frosted rimBorderColor vs $surfaceLabel",
                    spec.rimBorderColor,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalBeaconControls_meetWcagContrastAndAlignmentInFrostedPanelCardAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf(
            "stargate_atlantis",
            "liquid_glass_dark",
            "noir",
            "liquid_glass",
            "aero_aurora",
            "lcars_blue",
        )
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            val highContrastLook = LookResolver.resolve(
                LayoutPacks.ORBITAL,
                scheme,
                extra,
                palette.effects,
                highContrast = true,
            )
            assertTrue(
                "${palette.key} highContrast controlBorderWidth must be >= 2.dp",
                highContrastLook.controlBorderWidth >= 2.dp,
            )

            // 1. Baseline LookResolver frosted card envelope calibration
            val baselineFrostedCardEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.cardContrastSurface,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
            baselineFrostedCardEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} baseline look.controlTrackOn vs cardEnvelope[$idx]",
                    look.controlTrackOn,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "${palette.key} baseline look.controlBorder vs cardEnvelope[$idx]",
                    look.controlBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
            assertMinContrast(
                "${palette.key} baseline look.controlThumbOn vs controlTrackOn",
                look.controlThumbOn,
                look.controlTrackOn,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertEquals(
                "${palette.key} baseline look.frostedCardEnvelope must match frostedControlCompositeEnvelope",
                baselineFrostedCardEnvelope,
                look.frostedCardEnvelope,
            )
            assertTrue(
                "${palette.key} highContrastLook.frostedCardEnvelope must be empty when frosted glass is disabled",
                highContrastLook.frostedCardEnvelope.isEmpty(),
            )
            val baselineRadioOn = resolveOrbitalRadioColors(
                resolved = look,
                activeSurface = look.cardContrastSurface,
                selected = true,
                surfaceEnvelope = look.frostedCardEnvelope,
            )
            look.frostedCardEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                val compositedRingBg = ColorContrast.compositeOver(baselineRadioOn.ringFill, bg)
                assertMinContrast(
                    "${palette.key} baseline radio inner dot vs composited ring fill on $surfaceLabel",
                    baselineRadioOn.dotFill,
                    compositedRingBg,
                    look.chromeFloor,
                )
            }

            // 2. Frosted panel & frosted card modes via FrostedSurfaceTreatmentSpec + calibrateFrostedControlLook
            val frostedModes = listOf(
                "frosted_panel" to scheme.hudOverlaySurface(look),
                "frosted_card" to look.cardContrastSurface,
            )
            for ((modeLabel, containerTint) in frostedModes) {
                val spec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = containerTint,
                    isLight = extra.isLight,
                    colorScheme = scheme,
                    rawContentColor = scheme.onSurface,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
                val calibratedLook = calibrateFrostedControlLook(
                    look = look,
                    frostedSpec = spec,
                    colorScheme = scheme,
                )
                assertEquals(
                    "${palette.key} $modeLabel controlTrackOn must align with frostedSpec.primary",
                    spec.primary,
                    calibratedLook.controlTrackOn,
                )
                assertEquals(
                    "${palette.key} $modeLabel calibratedLook.frostedCardEnvelope must align with frostedSpec.compositeEnvelope",
                    spec.compositeEnvelope,
                    calibratedLook.frostedCardEnvelope,
                )
                assertMinContrast(
                    "${palette.key} $modeLabel controlThumbOn vs controlTrackOn",
                    calibratedLook.controlThumbOn,
                    calibratedLook.controlTrackOn,
                    ColorContrast.WCAG_AA_TEXT,
                )

                val switchOn = resolveOrbitalSwitchColors(calibratedLook, extra.specularHighlight, checked = true)
                val switchOff = resolveOrbitalSwitchColors(calibratedLook, extra.specularHighlight, checked = false)
                assertEquals("${palette.key} $modeLabel switch active fill == border", switchOn.trackFill, switchOn.border)
                assertMinContrast(
                    "${palette.key} $modeLabel switch thumbOn vs trackOn",
                    switchOn.thumbFill,
                    switchOn.trackFill,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} $modeLabel switch thumbBorder vs trackOn",
                    ColorContrast.compositeOver(switchOn.thumbBorder, switchOn.thumbFill),
                    switchOn.trackFill,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertEquals(
                    "${palette.key} $modeLabel switch unchecked thumbBorder must be transparent",
                    Color.Transparent,
                    switchOff.thumbBorder,
                )

                val checkboxOn = resolveOrbitalCheckboxColors(calibratedLook, scheme, checked = true)
                val checkboxOff = resolveOrbitalCheckboxColors(calibratedLook, scheme, checked = false)
                assertEquals("${palette.key} $modeLabel checkbox active fill == border", checkboxOn.boxFill, checkboxOn.border)
                assertMinContrast(
                    "${palette.key} $modeLabel checkbox checkTint vs boxFill",
                    checkboxOn.checkTint,
                    checkboxOn.boxFill,
                    ColorContrast.WCAG_AA_TEXT,
                )

                val radioOn = resolveOrbitalRadioColors(
                    resolved = calibratedLook,
                    activeSurface = containerTint,
                    selected = true,
                    surfaceEnvelope = spec.compositeEnvelope,
                )
                val radioOnDefaultSurface = resolveOrbitalRadioColors(
                    resolved = calibratedLook,
                    activeSurface = calibratedLook.cardContrastSurface,
                    selected = true,
                )
                val radioOff = resolveOrbitalRadioColors(
                    resolved = calibratedLook,
                    activeSurface = containerTint,
                    selected = false,
                    surfaceEnvelope = spec.compositeEnvelope,
                )
                assertEquals("${palette.key} $modeLabel radio selected ringBorder == controlTrackOn", calibratedLook.controlTrackOn, radioOn.ringBorder)

                val sliderThumb = resolveOrbitalSliderThumbColors(
                    resolved = calibratedLook,
                    specularHighlight = extra.specularHighlight,
                    activeTrack = scheme.primary,
                )
                assertEquals("${palette.key} $modeLabel slider thumb fill == controlTrackOn", calibratedLook.controlTrackOn, sliderThumb.fill)
                assertMinContrast(
                    "${palette.key} $modeLabel slider thumb border vs fill",
                    sliderThumb.border,
                    sliderThumb.fill,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "${palette.key} $modeLabel slider thumb border vs primary track",
                    sliderThumb.border,
                    scheme.primary,
                    ColorContrast.WCAG_AA_CHROME,
                )

                spec.compositeEnvelope.forEachIndexed { idx, bg ->
                    val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                    assertMinContrast(
                        "${palette.key} $modeLabel switch active track vs $surfaceLabel",
                        switchOn.trackFill,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "${palette.key} $modeLabel switch inactive border vs $surfaceLabel",
                        switchOff.border,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "${palette.key} $modeLabel checkbox active box vs $surfaceLabel",
                        checkboxOn.boxFill,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "${palette.key} $modeLabel checkbox inactive border vs $surfaceLabel",
                        checkboxOff.border,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "${palette.key} $modeLabel radio selected ringBorder vs $surfaceLabel",
                        radioOn.ringBorder,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "${palette.key} $modeLabel radio unselected ringBorder vs $surfaceLabel",
                        radioOff.ringBorder,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    val compositedRingBg = ColorContrast.compositeOver(radioOn.ringFill, bg)
                    assertMinContrast(
                        "${palette.key} $modeLabel radio inner dot vs composited ring fill on $surfaceLabel",
                        radioOn.dotFill,
                        compositedRingBg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "${palette.key} $modeLabel radio inner dot (default surface) vs composited ring fill on $surfaceLabel",
                        radioOnDefaultSurface.dotFill,
                        compositedRingBg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "${palette.key} $modeLabel slider thumb fill vs $surfaceLabel",
                        sliderThumb.fill,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            // 3. Opaque mode (glassEnabled = false) against cardContrastSurface
            val opaqueSurface = look.cardContrastSurface.copy(alpha = 1f)
            val opaqueSwitchOn = resolveOrbitalSwitchColors(look, extra.specularHighlight, checked = true)
            val opaqueSwitchOff = resolveOrbitalSwitchColors(look, extra.specularHighlight, checked = false)
            assertEquals("${palette.key} opaque switch active fill == border", opaqueSwitchOn.trackFill, opaqueSwitchOn.border)
            assertMinContrast("${palette.key} opaque switch active track", opaqueSwitchOn.trackFill, opaqueSurface, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("${palette.key} opaque switch inactive border", opaqueSwitchOff.border, opaqueSurface, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("${palette.key} opaque switch thumbOn", opaqueSwitchOn.thumbFill, opaqueSwitchOn.trackFill, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast(
                "${palette.key} opaque switch thumbBorder vs trackOn",
                ColorContrast.compositeOver(opaqueSwitchOn.thumbBorder, opaqueSwitchOn.thumbFill),
                opaqueSwitchOn.trackFill,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "${palette.key} opaque switch unchecked thumbBorder must be transparent",
                Color.Transparent,
                opaqueSwitchOff.thumbBorder,
            )

            val opaqueCheckboxOn = resolveOrbitalCheckboxColors(look, scheme, checked = true)
            val opaqueCheckboxOff = resolveOrbitalCheckboxColors(look, scheme, checked = false)
            assertEquals("${palette.key} opaque checkbox active fill == border", opaqueCheckboxOn.boxFill, opaqueCheckboxOn.border)
            assertMinContrast("${palette.key} opaque checkbox active box", opaqueCheckboxOn.boxFill, opaqueSurface, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("${palette.key} opaque checkbox inactive border", opaqueCheckboxOff.border, opaqueSurface, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("${palette.key} opaque checkbox checkTint", opaqueCheckboxOn.checkTint, opaqueCheckboxOn.boxFill, ColorContrast.WCAG_AA_TEXT)

            val opaqueRadioOn = resolveOrbitalRadioColors(look, activeSurface = opaqueSurface, selected = true)
            val opaqueRadioOff = resolveOrbitalRadioColors(look, activeSurface = opaqueSurface, selected = false)
            assertMinContrast("${palette.key} opaque radio selected ringBorder", opaqueRadioOn.ringBorder, opaqueSurface, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("${palette.key} opaque radio unselected ringBorder", opaqueRadioOff.ringBorder, opaqueSurface, ColorContrast.WCAG_AA_CHROME)
            val opaqueCompositedRingBg = ColorContrast.compositeOver(opaqueRadioOn.ringFill, opaqueSurface)
            assertMinContrast(
                "${palette.key} opaque radio inner dot vs composited ring fill",
                opaqueRadioOn.dotFill,
                opaqueCompositedRingBg,
                ColorContrast.WCAG_AA_CHROME,
            )

            val opaqueSliderThumb = resolveOrbitalSliderThumbColors(
                resolved = look,
                specularHighlight = extra.specularHighlight,
                activeTrack = scheme.primary,
            )
            assertMinContrast("${palette.key} opaque slider thumb", opaqueSliderThumb.fill, opaqueSurface, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast(
                "${palette.key} opaque slider thumb border vs fill",
                opaqueSliderThumb.border,
                opaqueSliderThumb.fill,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} opaque slider thumb border vs primary track",
                opaqueSliderThumb.border,
                scheme.primary,
                ColorContrast.WCAG_AA_CHROME,
            )

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalHudResolvers_meetHighContrastFloorsInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val hcTextFloor = ColorContrast.WCAG_HIGH_CONTRAST_TEXT
        val hcChromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL, scheme = scheme, highContrast = true)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, highContrast = true)
            val opaqueCardSurface = look.cardSurface.copy(alpha = 1f)
            val opaqueRailSurfaceHigh = scheme.surfaceContainerHigh.copy(alpha = 1f)
            val opaqueRailSurface = scheme.surfaceContainer.copy(alpha = 1f)
            val opaqueBackground = scheme.background.copy(alpha = 1f)

            val capsuleEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                highContrast = true,
            )
            val railEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainer,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                highContrast = true,
            )
            val loginEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                alpha = LOGIN_CARD_GLASS_ALPHA,
                refractionStrength = LOGIN_CARD_GLASS_REFRACTION,
                highContrast = true,
            )

            // 1. resolveOrbitalCanopySubtitleColor >= 7.0:1 (opaque + frosted)
            val opaqueSubtitle = resolveOrbitalCanopySubtitleColor(
                colorScheme = scheme,
                glassEnabled = false,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                highContrast = true,
            )
            assertMinContrast(
                "${palette.key} HC opaque canopy subtitle vs surfaceContainerHigh",
                opaqueSubtitle,
                opaqueRailSurfaceHigh,
                hcTextFloor,
            )
            val frostedSubtitle = resolveOrbitalCanopySubtitleColor(
                colorScheme = scheme,
                glassEnabled = true,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                highContrast = true,
            )
            assertMinContrast(
                "${palette.key} HC frosted canopy subtitle vs opaque surfaceContainerHigh",
                frostedSubtitle,
                opaqueRailSurfaceHigh,
                hcTextFloor,
            )
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} HC frosted canopy subtitle vs capsule envelope[$idx]",
                    frostedSubtitle,
                    bg,
                    hcTextFloor,
                )
            }

            // 2. resolveOrbitalCapsuleBorderColor >= 4.5:1 (opaque + frosted capsule & rail envelopes)
            val accentBorder = resolveOrbitalCapsuleBorderColor(scheme, highContrast = true)
            assertMinContrast(
                "${palette.key} HC capsule border vs surfaceContainerHigh",
                accentBorder,
                opaqueRailSurfaceHigh,
                hcChromeFloor,
            )
            assertMinContrast(
                "${palette.key} HC capsule border vs surfaceContainer",
                accentBorder,
                opaqueRailSurface,
                hcChromeFloor,
            )
            assertMinContrast(
                "${palette.key} HC capsule border vs background",
                accentBorder,
                opaqueBackground,
                hcChromeFloor,
            )
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} HC capsule border vs capsule envelope[$idx]",
                    accentBorder,
                    bg,
                    hcChromeFloor,
                )
            }
            railEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} HC capsule border vs rail envelope[$idx]",
                    accentBorder,
                    bg,
                    hcChromeFloor,
                )
            }

            // 3. resolveOrbitalRailDividerColor >= 4.5:1 (opaque + frosted, rail + background)
            val opaqueHeaderDivider = resolveOrbitalRailDividerColor(
                colorScheme = scheme,
                look = look,
                glassEnabled = false,
            )
            assertMinContrast(
                "${palette.key} HC opaque rail header divider vs surfaceContainerHigh",
                opaqueHeaderDivider,
                opaqueRailSurfaceHigh,
                hcChromeFloor,
            )
            assertMinContrast(
                "${palette.key} HC opaque rail header divider vs surfaceContainer",
                opaqueHeaderDivider,
                opaqueRailSurface,
                hcChromeFloor,
            )
            val frostedHeaderDivider = resolveOrbitalRailDividerColor(
                colorScheme = scheme,
                look = look,
                glassEnabled = true,
            )
            assertEquals(
                "${palette.key} HC frosted rail header divider must use look.liquidGlassRimBorder",
                look.liquidGlassRimBorder,
                frostedHeaderDivider,
            )
            assertMinContrast(
                "${palette.key} HC frosted rail header divider vs surfaceContainerHigh",
                frostedHeaderDivider,
                opaqueRailSurfaceHigh,
                hcChromeFloor,
            )
            val opaqueVerticalDivider = resolveOrbitalRailDividerColor(
                colorScheme = scheme,
                look = look,
                glassEnabled = false,
                onBackground = true,
            )
            assertMinContrast(
                "${palette.key} HC opaque vertical rail divider vs background",
                opaqueVerticalDivider,
                opaqueBackground,
                hcChromeFloor,
            )
            val frostedVerticalDivider = resolveOrbitalRailDividerColor(
                colorScheme = scheme,
                look = look,
                glassEnabled = true,
                onBackground = true,
            )
            assertMinContrast(
                "${palette.key} HC frosted vertical rail divider vs background",
                frostedVerticalDivider,
                opaqueBackground,
                hcChromeFloor,
            )

            // 4. resolveOrbitalLoginBeaconColor >= 7.0:1 (opaque + frosted)
            val opaqueBeacon = resolveOrbitalLoginBeaconColor(
                colorScheme = scheme,
                opaqueCardSurface = opaqueCardSurface,
                glassEnabled = false,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                highContrast = true,
            )
            assertMinContrast(
                "${palette.key} HC opaque login beacon vs cardSurface",
                opaqueBeacon,
                opaqueCardSurface,
                hcTextFloor,
            )
            val frostedBeacon = resolveOrbitalLoginBeaconColor(
                colorScheme = scheme,
                opaqueCardSurface = opaqueCardSurface,
                glassEnabled = true,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                highContrast = true,
            )
            assertMinContrast(
                "${palette.key} HC frosted login beacon vs opaque cardSurface",
                frostedBeacon,
                opaqueCardSurface,
                hcTextFloor,
            )
            loginEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} HC frosted login beacon vs login envelope[$idx]",
                    frostedBeacon,
                    bg,
                    hcTextFloor,
                )
            }

            // 5. resolveOrbitalSliderThumbColors >= 4.5:1 (fill vs cardContrastSurface, border vs fill & primary track)
            val hcSliderThumb = resolveOrbitalSliderThumbColors(
                resolved = look,
                specularHighlight = extra.specularHighlight,
                activeTrack = scheme.primary,
            )
            assertMinContrast(
                "${palette.key} HC slider thumb fill vs cardContrastSurface",
                hcSliderThumb.fill,
                look.cardContrastSurface.copy(alpha = 1f),
                hcChromeFloor,
            )
            assertMinContrast(
                "${palette.key} HC slider thumb border vs fill",
                hcSliderThumb.border,
                hcSliderThumb.fill,
                hcChromeFloor,
            )
            assertMinContrast(
                "${palette.key} HC slider thumb border vs primary track",
                hcSliderThumb.border,
                scheme.primary,
                hcChromeFloor,
            )

            // 6. resolveOrbitalSwitchColors >= 7.0:1 thumbFill and >= 4.5:1 thumbBorder vs trackFill
            val hcSwitchOn = resolveOrbitalSwitchColors(look, extra.specularHighlight, checked = true)
            val hcSwitchOff = resolveOrbitalSwitchColors(look, extra.specularHighlight, checked = false)
            assertMinContrast(
                "${palette.key} HC switch thumbOn vs trackOn",
                hcSwitchOn.thumbFill,
                hcSwitchOn.trackFill,
                hcTextFloor,
            )
            assertMinContrast(
                "${palette.key} HC switch thumbBorder vs trackOn",
                ColorContrast.compositeOver(hcSwitchOn.thumbBorder, hcSwitchOn.thumbFill),
                hcSwitchOn.trackFill,
                hcChromeFloor,
            )
            assertEquals(
                "${palette.key} HC switch unchecked thumbBorder must be transparent",
                Color.Transparent,
                hcSwitchOff.thumbBorder,
            )
        }
    }

    @Test
    fun orbitalHudResolvers_clampSyntheticUnclampedColorSchemesToHighContrastFloors() {
        val hcTextFloor = ColorContrast.WCAG_HIGH_CONTRAST_TEXT
        val hcChromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME
        val syntheticCases = listOf(
            "synthetic_dark" to darkColorScheme(
                primary = Color(0xFF4B5563),
                onSurface = Color(0xFFE5E7EB),
                background = Color(0xFF1A1D24),
                surface = Color(0xFF1F232B),
                surfaceContainerLow = Color(0xFF222730),
                surfaceContainer = Color(0xFF262B36),
                surfaceContainerHigh = Color(0xFF2B313D),
                outlineVariant = Color(0xFF3E4554),
            ),
            "synthetic_light" to lightColorScheme(
                primary = Color(0xFF9CA3AF),
                onSurface = Color(0xFF111827),
                background = Color(0xFFF3F4F6),
                surface = Color(0xFFEBECEF),
                surfaceContainerLow = Color(0xFFE5E7EB),
                surfaceContainer = Color(0xFFE0E2E7),
                surfaceContainerHigh = Color(0xFFDADCE2),
                outlineVariant = Color(0xFFBFC4CE),
            ),
        )

        for ((label, scheme) in syntheticCases) {
            val isLight = ColorContrast.relativeLuminance(scheme.surfaceContainerHigh) >= 0.35
            val highlight = ColorContrast.defaultLiquidGlassHighlight(scheme.onSurface, isLight)
            val basePalette = Palettes.dynamicFallbackFor(darkTheme = !isLight)
            val extra = buildLinkpointExtraColors(
                palette = basePalette,
                layout = LayoutPacks.ORBITAL,
                scheme = scheme,
                highContrast = true,
            )
            val look = LookResolver.resolve(
                layout = LayoutPacks.ORBITAL,
                colorScheme = scheme,
                extra = extra,
                highContrast = true,
            )

            // Verify synthetic inputs are intentionally unclamped before resolution.
            assertTrue(
                "$label primary should start below 4.5:1 against surfaceContainerHigh",
                ColorContrast.contrastRatio(scheme.primary, scheme.surfaceContainerHigh) < ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "$label outlineVariant should start below 3.0:1 against surfaceContainerHigh",
                ColorContrast.contrastRatio(scheme.outlineVariant, scheme.surfaceContainerHigh) < ColorContrast.WCAG_AA_CHROME,
            )

            val capsuleEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = highlight,
                isLight = isLight,
                highContrast = true,
            )
            val railEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainer,
                highlight = highlight,
                isLight = isLight,
                highContrast = true,
            )
            val loginEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = highlight,
                isLight = isLight,
                alpha = LOGIN_CARD_GLASS_ALPHA,
                refractionStrength = LOGIN_CARD_GLASS_REFRACTION,
                highContrast = true,
            )

            // 1. Canopy subtitle >= 7.0:1 (opaque + frosted)
            val opaqueSubtitle = resolveOrbitalCanopySubtitleColor(
                colorScheme = scheme,
                glassEnabled = false,
                highlight = highlight,
                isLight = isLight,
                highContrast = true,
            )
            assertMinContrast("$label HC opaque canopy subtitle", opaqueSubtitle, scheme.surfaceContainerHigh, hcTextFloor)

            val frostedSubtitle = resolveOrbitalCanopySubtitleColor(
                colorScheme = scheme,
                glassEnabled = true,
                highlight = highlight,
                isLight = isLight,
                highContrast = true,
            )
            assertMinContrast("$label HC frosted canopy subtitle vs opaque", frostedSubtitle, scheme.surfaceContainerHigh, hcTextFloor)
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("$label HC frosted canopy subtitle vs envelope[$idx]", frostedSubtitle, bg, hcTextFloor)
            }

            // 2. Capsule border >= 4.5:1 (opaque + frosted capsule & rail envelopes)
            val accentBorder = resolveOrbitalCapsuleBorderColor(scheme, highContrast = true)
            assertMinContrast("$label HC capsule border vs surfaceContainerHigh", accentBorder, scheme.surfaceContainerHigh, hcChromeFloor)
            assertMinContrast("$label HC capsule border vs surfaceContainer", accentBorder, scheme.surfaceContainer, hcChromeFloor)
            assertMinContrast("$label HC capsule border vs background", accentBorder, scheme.background, hcChromeFloor)
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("$label HC capsule border vs capsule envelope[$idx]", accentBorder, bg, hcChromeFloor)
            }
            railEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("$label HC capsule border vs rail envelope[$idx]", accentBorder, bg, hcChromeFloor)
            }

            // 3. Rail divider >= 4.5:1 (opaque + frosted, rail + background)
            val opaqueDivider = resolveOrbitalRailDividerColor(scheme, look, glassEnabled = false)
            assertMinContrast("$label HC opaque rail divider vs surfaceContainerHigh", opaqueDivider, scheme.surfaceContainerHigh, hcChromeFloor)
            assertMinContrast("$label HC opaque rail divider vs surfaceContainer", opaqueDivider, scheme.surfaceContainer, hcChromeFloor)

            val frostedDivider = resolveOrbitalRailDividerColor(scheme, look, glassEnabled = true)
            assertMinContrast("$label HC frosted rail divider vs surfaceContainerHigh", frostedDivider, scheme.surfaceContainerHigh, hcChromeFloor)

            val opaqueBgDivider = resolveOrbitalRailDividerColor(scheme, look, glassEnabled = false, onBackground = true)
            assertMinContrast("$label HC opaque bg divider vs background", opaqueBgDivider, scheme.background, hcChromeFloor)

            val frostedBgDivider = resolveOrbitalRailDividerColor(scheme, look, glassEnabled = true, onBackground = true)
            assertMinContrast("$label HC frosted bg divider vs background", frostedBgDivider, scheme.background, hcChromeFloor)

            // 4. Login beacon >= 7.0:1 (opaque + frosted)
            val opaqueCardSurface = scheme.surfaceContainerLow.copy(alpha = 1f)
            val opaqueBeacon = resolveOrbitalLoginBeaconColor(
                colorScheme = scheme,
                opaqueCardSurface = opaqueCardSurface,
                glassEnabled = false,
                highlight = highlight,
                isLight = isLight,
                highContrast = true,
            )
            assertMinContrast("$label HC opaque login beacon", opaqueBeacon, opaqueCardSurface, hcTextFloor)

            val frostedBeacon = resolveOrbitalLoginBeaconColor(
                colorScheme = scheme,
                opaqueCardSurface = opaqueCardSurface,
                glassEnabled = true,
                highlight = highlight,
                isLight = isLight,
                highContrast = true,
            )
            assertMinContrast("$label HC frosted login beacon vs opaque card", frostedBeacon, opaqueCardSurface, hcTextFloor)
            loginEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("$label HC frosted login beacon vs envelope[$idx]", frostedBeacon, bg, hcTextFloor)
            }

            // Default highContrast=false single-arg compatibility check
            assertEquals(
                "$label default resolveOrbitalCanopySubtitleColor must match highContrast=false",
                resolveOrbitalCanopySubtitleColor(scheme),
                resolveOrbitalCanopySubtitleColor(scheme, highContrast = false),
            )
            assertEquals(
                "$label default resolveOrbitalCapsuleBorderColor must match highContrast=false",
                resolveOrbitalCapsuleBorderColor(scheme),
                resolveOrbitalCapsuleBorderColor(scheme, highContrast = false),
            )
            assertEquals(
                "$label default resolveOrbitalLoginBeaconColor must match highContrast=false",
                resolveOrbitalLoginBeaconColor(scheme),
                resolveOrbitalLoginBeaconColor(scheme, highContrast = false),
            )
        }
    }

    @Test
    fun orbitalRadioColors_enforceHighContrastChromeFloorOnLowHeadroomCustomPalette() {
        val palette = Palettes.ALL.first { it.key == "stargate_atlantis" }
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
        val highContrastLook = LookResolver.resolve(
            LayoutPacks.ORBITAL,
            scheme,
            extra,
            palette.effects,
            highContrast = true,
        )
        assertEquals(
            "High-contrast mode must raise chromeFloor to WCAG_AA_TEXT (4.5:1)",
            ColorContrast.WCAG_AA_TEXT,
            highContrastLook.chromeFloor,
            0.001,
        )
        assertTrue(
            "High-contrast mode must disable frostedCardEnvelope",
            highContrastLook.frostedCardEnvelope.isEmpty(),
        )

        // Simulate a custom palette with low-headroom accent that passes 3.0:1 (~3.4:1)
        // against the opaque card surface, but falls short of the 4.5:1 high-contrast floor.
        val opaqueSurface = Color(0xFF1E222B)
        val lowHeadroomAccent = Color(0xFF6B80A3)
        val customHighContrastLook = highContrastLook.copy(
            cardContrastSurface = opaqueSurface,
            controlTrackOn = lowHeadroomAccent,
        )

        val resolved = resolveOrbitalRadioColors(
            resolved = customHighContrastLook,
            activeSurface = customHighContrastLook.cardContrastSurface,
            selected = true,
            surfaceEnvelope = customHighContrastLook.frostedCardEnvelope,
        )
        val compositedRingBg = ColorContrast.compositeOver(resolved.ringFill, opaqueSurface)
        assertTrue(
            "Raw low-headroom accent should start below 4.5:1 against composited ring background",
            ColorContrast.contrastRatio(lowHeadroomAccent, compositedRingBg) < ColorContrast.WCAG_AA_TEXT,
        )
        assertMinContrast(
            "High-contrast orbital radio dotFill must meet resolved.chromeFloor (4.5:1)",
            resolved.dotFill,
            compositedRingBg,
            customHighContrastLook.chromeFloor,
        )
    }

    @Test
    fun orbitalHudPanelsAndModals_meetHighContrastFloorInOpaqueAndFrostedModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf("emerald", "stargate_atlantis", "cobalt")
        val typography = Typography()
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL, scheme)
            val highContrastLook = LookResolver.resolve(
                layout = LayoutPacks.ORBITAL,
                colorScheme = scheme,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, highContrastLook.textFloor, 0.001)
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, highContrastLook.chromeFloor, 0.001)

            // 1. Orbital HUD tool panel: runtime High Contrast (opaque panelSurface for both glassEnabled = false and true)
            val opaquePanelSurface = highContrastLook.panelSurface.copy(alpha = 1f)
            for (glassEnabled in listOf(false, true)) {
                val opaquePanel = panelChromeStyle(
                    pack = LayoutPacks.ORBITAL,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = highContrastLook,
                    glassEnabled = glassEnabled,
                )
                val anchorInk = ColorContrast.anchorInk(extra.isLight)
                val fullTintFeasible = ColorContrast.contrastRatio(
                    anchorInk,
                    ColorContrast.compositeOver(scheme.primary.copy(alpha = 0.10f), opaquePanelSurface),
                ) >= highContrastLook.textFloor
                if (fullTintFeasible) {
                    assertEquals(
                        "${palette.key} HC runtime panel (glassEnabled=$glassEnabled) should retain 0.10f header tint",
                        scheme.primary.copy(alpha = 0.10f),
                        opaquePanel.headerBackground,
                    )
                } else {
                    assertTrue(
                        "${palette.key} HC runtime panel (glassEnabled=$glassEnabled) should retain visible header tint (alpha=${opaquePanel.headerBackground.alpha})",
                        opaquePanel.headerBackground.alpha >= 0.05f,
                    )
                }
                val opaqueHeaderBg = ColorContrast.compositeOver(opaquePanel.headerBackground, opaquePanelSurface)
                assertMinContrast(
                    "${palette.key} HC opaque panel (glassEnabled=$glassEnabled) titleColor",
                    opaquePanel.titleColor,
                    opaqueHeaderBg,
                    highContrastLook.textFloor,
                )
                assertMinContrast(
                    "${palette.key} HC opaque panel (glassEnabled=$glassEnabled) bodyContentColor",
                    opaquePanel.bodyContentColor,
                    opaquePanelSurface,
                    highContrastLook.textFloor,
                )
                assertMinContrast(
                    "${palette.key} HC opaque panel (glassEnabled=$glassEnabled) subtitleColor",
                    opaquePanel.subtitleColor,
                    opaqueHeaderBg,
                    highContrastLook.textFloor,
                )
                assertMinContrast(
                    "${palette.key} HC opaque panel (glassEnabled=$glassEnabled) headerSubtitleColor",
                    opaquePanel.headerSubtitleColor,
                    opaqueHeaderBg,
                    highContrastLook.textFloor,
                )
                assertMinContrast(
                    "${palette.key} HC opaque panel (glassEnabled=$glassEnabled) closeIconTint",
                    opaquePanel.closeIconTint,
                    opaqueHeaderBg,
                    highContrastLook.textFloor,
                )
                assertMinContrast(
                    "${palette.key} HC opaque panel (glassEnabled=$glassEnabled) leadingBadgeColor",
                    opaquePanel.leadingBadgeColor,
                    opaqueHeaderBg,
                    highContrastLook.chromeFloor,
                )
            }

            // 2. Orbital HUD tool panel: direct frosted path (highContrast = true, surfaceTreatment = FROSTED, glassEnabled = true)
            val directFrostedHighContrastLook = highContrastLook.copy(surfaceTreatment = SurfaceTreatment.FROSTED)
            val frostedPanel = panelChromeStyle(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = directFrostedHighContrastLook,
                glassEnabled = true,
            )
            val panelEnvelope = frostedPanelCompositeEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                colorScheme = scheme,
                extra = extra,
                minTextContrast = directFrostedHighContrastLook.textFloor,
            )
            val frostedHeaderBg = ColorContrast.compositeOver(frostedPanel.headerBackground, scheme.surfaceContainerHigh)
            val panelHeaderEnvelope = listOf(frostedHeaderBg) + panelEnvelope + panelEnvelope.map { bg ->
                ColorContrast.compositeOver(frostedPanel.headerBackground, bg)
            }
            assertMinContrast("${palette.key} HC frosted panel bodyContentColor vs surface", frostedPanel.bodyContentColor, scheme.surfaceContainerHigh, highContrastLook.textFloor)
            panelEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} HC frosted panel bodyContentColor vs panel[$idx]", frostedPanel.bodyContentColor, bg, highContrastLook.textFloor)
            }
            panelHeaderEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} HC frosted panel titleColor vs header[$idx]", frostedPanel.titleColor, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted panel subtitleColor vs header[$idx]", frostedPanel.subtitleColor, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted panel headerSubtitleColor vs header[$idx]", frostedPanel.headerSubtitleColor, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted panel closeIconTint vs header[$idx]", frostedPanel.closeIconTint, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted panel leadingBadgeColor vs header[$idx]", frostedPanel.leadingBadgeColor, bg, highContrastLook.chromeFloor)
            }

            // 3. Orbital HUD modal: runtime High Contrast (both glassEnabled = false and true)
            for (glassEnabled in listOf(false, true)) {
                val opaqueModal = modalChromeTokens(
                    pack = LayoutPacks.ORBITAL,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = highContrastLook,
                    glassEnabled = glassEnabled,
                )
                val modalAnchorInk = ColorContrast.anchorInk(extra.isLight)
                val modalFullTintFeasible = ColorContrast.contrastRatio(
                    modalAnchorInk,
                    ColorContrast.compositeOver(scheme.primary.copy(alpha = 0.10f), opaquePanelSurface),
                ) >= highContrastLook.textFloor
                if (modalFullTintFeasible) {
                    assertEquals(
                        "${palette.key} HC runtime modal (glassEnabled=$glassEnabled) should retain 0.10f header tint",
                        scheme.primary.copy(alpha = 0.10f),
                        opaqueModal.panelStyle.headerBackground,
                    )
                } else {
                    assertTrue(
                        "${palette.key} HC runtime modal (glassEnabled=$glassEnabled) should retain visible header tint (alpha=${opaqueModal.panelStyle.headerBackground.alpha})",
                        opaqueModal.panelStyle.headerBackground.alpha >= 0.05f,
                    )
                }
                assertMinContrast("${palette.key} HC opaque modal (glassEnabled=$glassEnabled) contentColor", opaqueModal.contentColor, opaqueModal.opaqueSurfaceRef, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque modal (glassEnabled=$glassEnabled) headerForeground", opaqueModal.headerForeground, opaqueModal.headerBackgroundRef, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque modal (glassEnabled=$glassEnabled) panelStyle.titleColor", opaqueModal.panelStyle.titleColor, opaqueModal.headerBackgroundRef, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque modal (glassEnabled=$glassEnabled) subtitleColor", opaqueModal.subtitleColor, opaqueModal.subtitleBackgroundRef, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque modal (glassEnabled=$glassEnabled) panelStyle.headerSubtitleColor", opaqueModal.panelStyle.headerSubtitleColor, opaqueModal.subtitleBackgroundRef, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque modal (glassEnabled=$glassEnabled) dismissContent", opaqueModal.dismissContent, opaqueModal.opaqueSurfaceRef, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque modal (glassEnabled=$glassEnabled) borderColor", opaqueModal.borderColor, opaqueModal.opaqueSurfaceRef, highContrastLook.chromeFloor)
                assertMinContrast("${palette.key} HC opaque modal (glassEnabled=$glassEnabled) dragHandleColor", opaqueModal.dragHandleColor, opaqueModal.opaqueSurfaceRef, highContrastLook.chromeFloor)
            }

            // 4. Orbital HUD modal: direct frosted path (highContrast = true, surfaceTreatment = FROSTED, glassEnabled = true)
            val frostedModal = modalChromeTokens(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = directFrostedHighContrastLook,
                glassEnabled = true,
            )
            val rawModalBaseTint = if (directFrostedHighContrastLook.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = frostedModal.opaqueSurfaceRef,
                    overlayColor = directFrostedHighContrastLook.paletteOverlayColor,
                    overlayOpacity = directFrostedHighContrastLook.paletteOverlayOpacity,
                    overlayBlendMode = directFrostedHighContrastLook.paletteOverlayBlendMode,
                )
            } else {
                frostedModal.opaqueSurfaceRef
            }
            val modalTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = rawModalBaseTint,
                alpha = ORBITAL_MODAL_GLASS_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ORBITAL_GLASS_REFRACTION,
                minTextContrast = directFrostedHighContrastLook.textFloor,
            )
            val modalBodyEnvelope = listOf(frostedModal.opaqueSurfaceRef) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = modalTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ORBITAL_GLASS_REFRACTION,
            )
            val modalHeaderEnvelope = modalBodyEnvelope.map { bg ->
                ColorContrast.compositeOver(frostedModal.panelStyle.headerBackground, bg)
            }
            modalBodyEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} HC frosted modal contentColor vs body[$idx]", frostedModal.contentColor, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted modal dismissContent vs body[$idx]", frostedModal.dismissContent, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted modal borderColor vs body[$idx]", frostedModal.borderColor, bg, highContrastLook.chromeFloor)
                assertMinContrast("${palette.key} HC frosted modal dragHandleColor vs body[$idx]", frostedModal.dragHandleColor, bg, highContrastLook.chromeFloor)
            }
            modalHeaderEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} HC frosted modal headerForeground vs header[$idx]", frostedModal.headerForeground, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted modal panelStyle.titleColor vs header[$idx]", frostedModal.panelStyle.titleColor, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted modal subtitleColor vs header[$idx]", frostedModal.subtitleColor, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted modal panelStyle.headerSubtitleColor vs header[$idx]", frostedModal.panelStyle.headerSubtitleColor, bg, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC frosted modal closeIconTint vs header[$idx]", frostedModal.panelStyle.closeIconTint, bg, highContrastLook.chromeFloor)
            }

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun desktopChromeBarsAndControls_meetHighContrastFloorInOpaqueAndFrostedModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val pack = LayoutPacks.LIQUID_GLASS
        val barConfigs = listOf(
            Triple("DesktopMenuBar", ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA, ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION),
            Triple("DesktopTaskbar", ColorContrast.LIQUID_GLASS_DOCK_ALPHA, ColorContrast.LIQUID_GLASS_DOCK_REFRACTION),
        )

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val highContrastLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, highContrastLook.textFloor, 0.001)
            val overlayColor = if (highContrastLook.paletteOverlayEnabled) highContrastLook.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (highContrastLook.paletteOverlayEnabled) highContrastLook.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (highContrastLook.paletteOverlayEnabled) highContrastLook.paletteOverlayBlendMode else null

            for ((barName, alpha, refraction) in barConfigs) {
                // 1. Runtime High Contrast opaque fallback (glassEnabled = false)
                val opaqueColors = resolveDesktopBarForegroundColors(
                    surfaceTreatment = highContrastLook.surfaceTreatment,
                    barContainerColor = cs.surfaceContainer,
                    colorScheme = cs,
                    specularHighlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    glassEnabled = false,
                    frostedAlpha = alpha,
                    frostedRefractionStrength = refraction,
                    paletteOverlayColor = overlayColor,
                    paletteOverlayOpacity = overlayOpacity,
                    paletteOverlayBlendMode = overlayBlendMode,
                    minTextContrast = highContrastLook.textFloor,
                )
                assertMinContrast("${palette.key} HC opaque $barName primaryText", opaqueColors.primaryText, cs.surfaceContainer, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque $barName secondaryText", opaqueColors.secondaryText, cs.surfaceContainer, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque $barName accentText", opaqueColors.accentText, cs.surfaceContainer, highContrastLook.textFloor)
                assertMinContrast("${palette.key} HC opaque $barName expandedContent", opaqueColors.expandedContent, cs.primaryContainer, highContrastLook.textFloor)

                // 2. Direct frosted path (SurfaceTreatment.FROSTED, glassEnabled = true, minTextContrast = 7.0:1)
                val frostedColors = resolveDesktopBarForegroundColors(
                    surfaceTreatment = SurfaceTreatment.FROSTED,
                    barContainerColor = cs.surfaceContainerHigh,
                    colorScheme = cs,
                    specularHighlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    glassEnabled = true,
                    frostedAlpha = alpha,
                    frostedRefractionStrength = refraction,
                    paletteOverlayColor = overlayColor,
                    paletteOverlayOpacity = overlayOpacity,
                    paletteOverlayBlendMode = overlayBlendMode,
                    minTextContrast = highContrastLook.textFloor,
                )
                val barEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = cs.surfaceContainerHigh,
                    alpha = alpha,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = refraction,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                    minTextContrast = highContrastLook.textFloor,
                )
                val expandedEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = cs.primaryContainer,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                    minTextContrast = highContrastLook.textFloor,
                )
                barEnvelope.forEachIndexed { idx, bg ->
                    assertMinContrast("${palette.key} HC frosted $barName primaryText vs env[$idx]", frostedColors.primaryText, bg, highContrastLook.textFloor)
                    assertMinContrast("${palette.key} HC frosted $barName secondaryText vs env[$idx]", frostedColors.secondaryText, bg, highContrastLook.textFloor)
                    assertMinContrast("${palette.key} HC frosted $barName accentText vs env[$idx]", frostedColors.accentText, bg, highContrastLook.textFloor)
                }
                expandedEnvelope.forEachIndexed { idx, bg ->
                    assertMinContrast("${palette.key} HC frosted $barName expandedContent vs env[$idx]", frostedColors.expandedContent, bg, highContrastLook.textFloor)
                }
            }

            // 3. Internal frosted control helper (e.g., inline chat input) at highContrastLook.textFloor
            val inputText = resolveDesktopSurfaceForegroundColor(
                surfaceTreatment = SurfaceTreatment.FROSTED,
                containerColor = highContrastLook.inputContainer,
                colorScheme = cs,
                specularHighlight = extra.specularHighlight,
                isLight = extra.isLight,
                glassEnabled = true,
                preferred = cs.onSurface,
                alternate = cs.onBackground,
                minRatio = highContrastLook.textFloor,
                frostedAlpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                frostedRefractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                paletteOverlayColor = overlayColor,
                paletteOverlayOpacity = overlayOpacity,
                paletteOverlayBlendMode = overlayBlendMode,
            )
            val inputEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = highContrastLook.inputContainer,
                alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
                minTextContrast = highContrastLook.textFloor,
            )
            inputEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} HC frosted desktop input text vs env[$idx]", inputText, bg, highContrastLook.textFloor)
            }
        }
    }

    @Test
    fun orbitalDualRingColors_meetWcagAaAndHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        for (highContrast in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL, cs, highContrast = highContrast)
                val radarSurface = cs.surfaceContainerLow.copy(alpha = 1f)
                val colors = resolveOrbitalDualRingColors(
                    primary = cs.primary,
                    secondary = cs.secondary,
                    reticleHalo = extra.reticleHalo,
                    radarSurfaceColor = radarSurface,
                    highContrast = highContrast,
                )

                assertEquals(
                    "${palette.key} Orbital dual-ring halo must be opaque (highContrast=$highContrast)",
                    1f,
                    colors.halo.alpha,
                    0.0001f,
                )
                assertEquals(
                    "${palette.key} Orbital dual-ring innerRing must be opaque (highContrast=$highContrast)",
                    1f,
                    colors.innerRing.alpha,
                    0.0001f,
                )
                assertEquals(
                    "${palette.key} Orbital dual-ring outerRing must be opaque (highContrast=$highContrast)",
                    1f,
                    colors.outerRing.alpha,
                    0.0001f,
                )

                assertMinContrast(
                    "${palette.key} Orbital innerRing vs halo (highContrast=$highContrast)",
                    colors.innerRing,
                    colors.halo,
                    minRatio,
                )
                assertMinContrast(
                    "${palette.key} Orbital outerRing vs halo (highContrast=$highContrast)",
                    colors.outerRing,
                    colors.halo,
                    minRatio,
                )

                val backdrops = listOf(
                    "surfaceContainerLow" to radarSurface,
                    "#000000" to ColorContrast.BLACK,
                    "#FFFFFF" to ColorContrast.WHITE,
                )
                for ((label, bg) in backdrops) {
                    val haloVsBg = ColorContrast.contrastRatio(colors.halo, bg)
                    val innerEffective = maxOf(haloVsBg, ColorContrast.contrastRatio(colors.innerRing, bg))
                    val outerEffective = maxOf(haloVsBg, ColorContrast.contrastRatio(colors.outerRing, bg))
                    assertTrue(
                        "${palette.key} Orbital innerRing effective contrast ${"%.2f".format(innerEffective)}:1 < ${"%.1f".format(minRatio)}:1 vs $label (highContrast=$highContrast)",
                        innerEffective >= minRatio - CONTRAST_EPSILON,
                    )
                    assertTrue(
                        "${palette.key} Orbital outerRing effective contrast ${"%.2f".format(outerEffective)}:1 < ${"%.1f".format(minRatio)}:1 vs $label (highContrast=$highContrast)",
                        outerEffective >= minRatio - CONTRAST_EPSILON,
                    )
                }
            }
        }
    }

    @Test
    fun frostedSurfaceTreatment_calibratesLinkpointTokensAndOutlinesAcrossAll64PalettesInAaAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                for (pack in frostedPacks) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val spec = resolveFrostedSurfaceTreatment(
                        resolvedContainer = look.cardSurface,
                        isLight = extra.isLight,
                        colorScheme = cs,
                        rawContentColor = cs.onSurface,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        linkpointColors = extra,
                        highContrast = highContrast,
                    )
                    val calibratedLp = requireNotNull(spec.linkpointColors) {
                        "${palette.key}/${pack.key} must return calibrated LinkpointColors"
                    }
                    val envelope = spec.compositeEnvelope
                    assertEquals(5, envelope.size)

                    envelope.forEachIndexed { idx, bg ->
                        val tag = "${palette.key}/${pack.key} (hc=$highContrast) env[$idx]"
                        assertMinContrast("$tag outline", spec.outline, bg, chromeFloor)
                        assertMinContrast("$tag outlineVariant", spec.outlineVariant, bg, chromeFloor)
                        assertMinContrast("$tag LocalLinkpoint.ok", calibratedLp.ok, bg, textFloor)
                        assertMinContrast("$tag LocalLinkpoint.warn", calibratedLp.warn, bg, textFloor)
                        assertMinContrast("$tag LocalLinkpoint.info", calibratedLp.info, bg, textFloor)
                        assertMinContrast("$tag LocalLinkpoint.mutedOnSurface", calibratedLp.mutedOnSurface, bg, textFloor)
                        assertMinContrast("$tag LocalLinkpoint.mutedTabOnBackground", calibratedLp.mutedTabOnBackground, bg, textFloor)
                    }
                }
            }
        }
    }

    @Test
    fun frostedStatusBadgeCardAndTeleportMilestones_meetWcagAaAndHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, cs, extra, palette.effects, highContrast = highContrast)
                val spec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = look.cardSurface,
                    isLight = extra.isLight,
                    colorScheme = cs,
                    rawContentColor = cs.onSurface,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    linkpointColors = extra,
                    highContrast = highContrast,
                )
                val calibratedLp = requireNotNull(spec.linkpointColors)
                val envelope = spec.compositeEnvelope

                for (tone in StatusBadgeTone.entries) {
                    val expectedAlpha = when {
                        highContrast -> 1f
                        tone == StatusBadgeTone.NEUTRAL -> 0.35f
                        else -> 0.16f
                    }
                    val badge = AccessibleControlsDefaults.resolveStatusBadgeColors(
                        tone = tone,
                        surface = cs.surface,
                        surfaceVariant = cs.surfaceVariant,
                        onSurface = spec.onSurface,
                        onSurfaceVariant = spec.onSurfaceVariant,
                        primary = spec.primary,
                        error = spec.error,
                        ok = calibratedLp.ok,
                        warn = calibratedLp.warn,
                        outlineVariant = spec.outlineVariant,
                        highContrast = highContrast,
                        backgroundEnvelope = envelope,
                    )
                    assertEquals(
                        "${palette.key} badge $tone alpha (hc=$highContrast)",
                        expectedAlpha,
                        badge.containerColor.alpha,
                        0.001f,
                    )
                    val badgeFillStops = if (highContrast) {
                        listOf(badge.containerColor.copy(alpha = 1f))
                    } else {
                        envelope.map { ColorContrast.compositeOver(badge.containerColor, it) }
                    }
                    badgeFillStops.forEachIndexed { idx, bg ->
                        val tag = "${palette.key} badge/$tone (hc=$highContrast) fill[$idx]"
                        assertMinContrast("$tag text", badge.textTint, bg, textFloor)
                        assertMinContrast("$tag icon", badge.iconTint, bg, chromeFloor)
                        assertMinContrast("$tag border vs fill", badge.borderColor, bg, chromeFloor)
                    }
                    envelope.forEachIndexed { idx, bg ->
                        assertMinContrast(
                            "${palette.key} badge/$tone (hc=$highContrast) border vs env[$idx]",
                            badge.borderColor,
                            bg,
                            chromeFloor,
                        )
                    }

                    val card = AccessibleControlsDefaults.resolveStatusCardColors(
                        tone = tone,
                        parentSurface = cs.surfaceContainerHigh,
                        surfaceVariant = cs.surfaceVariant,
                        onSurface = spec.onSurface,
                        onSurfaceVariant = spec.onSurfaceVariant,
                        primary = spec.primary,
                        error = spec.error,
                        ok = calibratedLp.ok,
                        warn = calibratedLp.warn,
                        outlineVariant = spec.outlineVariant,
                        highContrast = highContrast,
                        backgroundEnvelope = envelope,
                    )
                    assertEquals(
                        "${palette.key} card $tone alpha (hc=$highContrast)",
                        expectedAlpha,
                        card.containerColor.alpha,
                        0.001f,
                    )
                    val cardFillStops = if (highContrast) {
                        listOf(card.containerColor.copy(alpha = 1f))
                    } else {
                        envelope.map { ColorContrast.compositeOver(card.containerColor, it) }
                    }
                    cardFillStops.forEachIndexed { idx, bg ->
                        val tag = "${palette.key} card/$tone (hc=$highContrast) fill[$idx]"
                        assertMinContrast("$tag primaryText", card.primaryTextColor, bg, textFloor)
                        assertMinContrast("$tag titleAccent", card.titleAccentColor, bg, textFloor)
                        assertMinContrast("$tag secondaryText", card.secondaryTextColor, bg, textFloor)
                        assertMinContrast("$tag icon", card.iconTint, bg, chromeFloor)
                        assertMinContrast("$tag border vs fill", card.borderColor, bg, chromeFloor)
                    }
                    envelope.forEachIndexed { idx, bg ->
                        assertMinContrast(
                            "${palette.key} card/$tone (hc=$highContrast) border vs env[$idx]",
                            card.borderColor,
                            bg,
                            chromeFloor,
                        )
                    }
                }

                for (reached in listOf(false, true)) {
                    for (isFailed in listOf(false, true)) {
                        val milestone = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                            reached = reached,
                            isFailed = isFailed,
                            surface = cs.surface,
                            surfaceVariant = cs.surfaceVariant,
                            onSurface = spec.onSurface,
                            onSurfaceVariant = spec.onSurfaceVariant,
                            primary = spec.primary,
                            error = spec.error,
                            outlineVariant = spec.outlineVariant,
                            highContrast = highContrast,
                            backgroundEnvelope = envelope,
                        )
                        val expectedItemAlpha = when {
                            !reached -> 0f
                            highContrast -> 1f
                            else -> 0.5f
                        }
                        assertEquals(
                            "${palette.key} milestone reached=$reached failed=$isFailed alpha (hc=$highContrast)",
                            expectedItemAlpha,
                            milestone.itemBackground.alpha,
                            0.005f,
                        )
                        val milestoneFillStops = when {
                            !reached -> envelope
                            highContrast -> listOf(milestone.itemBackground.copy(alpha = 1f))
                            else -> envelope.map { ColorContrast.compositeOver(milestone.itemBackground, it) }
                        }
                        milestoneFillStops.forEachIndexed { idx, bg ->
                            val tag = "${palette.key} milestone(reached=$reached,failed=$isFailed,hc=$highContrast) fill[$idx]"
                            assertMinContrast("$tag text", milestone.textTint, bg, textFloor)
                            assertMinContrast("$tag icon", milestone.iconTint, bg, chromeFloor)
                            assertMinContrast("$tag border vs fill", milestone.borderColor, bg, chromeFloor)
                        }
                        envelope.forEachIndexed { idx, bg ->
                            assertMinContrast(
                                "${palette.key} milestone(reached=$reached,failed=$isFailed,hc=$highContrast) border vs env[$idx]",
                                milestone.borderColor,
                                bg,
                                chromeFloor,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun orbitalFloaterBorderAndBeacon_meetChromeFloorAndStayDistinctAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        assertTrue(isOrbitalHudLayout(LayoutPacks.ORBITAL))
        for (pack in LayoutPacks.ALL) {
            if (pack != LayoutPacks.ORBITAL) {
                assertFalse("${pack.key} must not match isOrbitalHudLayout", isOrbitalHudLayout(pack))
            }
        }

        // Verify non-Orbital packs do not set isOrbitalHudChrome or orbitalBeaconColor.
        val nonOrbitalPalette = Palettes.byKey("liquid_glass")
        for (pack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.POLISHED, LayoutPacks.PSP_XMB, LayoutPacks.STARGATE, LayoutPacks.DEFAULT)) {
            val scheme = buildLinkpointColorScheme(nonOrbitalPalette, pack)
            val extra = buildLinkpointExtraColors(nonOrbitalPalette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
            assertFalse("${pack.key} must not enable isOrbitalHudChrome", chrome.isOrbitalHudChrome)
            assertEquals("${pack.key} must keep orbitalBeaconColor unspecified", Color.Unspecified, chrome.orbitalBeaconColor)
        }

        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val textFloor = ColorContrast.textFloor(highContrast)
            for (palette in Palettes.ALL) {
                val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
                val look = LookResolver.resolve(
                    layout = LayoutPacks.ORBITAL,
                    colorScheme = scheme,
                    extra = extra,
                    highContrast = highContrast,
                )
                for (isShaded in listOf(false, true)) {
                    val activeChrome = look.resolveFloaterChrome(isActive = true, isShaded = isShaded)
                    val inactiveChrome = look.resolveFloaterChrome(isActive = false, isShaded = isShaded)
                    val label = "${palette.key}(hc=$highContrast,shaded=$isShaded)"

                    assertTrue("$label active must enable isOrbitalHudChrome", activeChrome.isOrbitalHudChrome)
                    assertTrue("$label inactive must enable isOrbitalHudChrome", inactiveChrome.isOrbitalHudChrome)
                    assertNotEquals(
                        "$label active orbitalBeaconColor must be specified",
                        Color.Unspecified,
                        activeChrome.orbitalBeaconColor,
                    )
                    assertNotEquals(
                        "$label inactive orbitalBeaconColor must be specified",
                        Color.Unspecified,
                        inactiveChrome.orbitalBeaconColor,
                    )

                    val activeBorderColor = (activeChrome.border?.brush as? SolidColor)?.value
                    val inactiveBorderColor = (inactiveChrome.border?.brush as? SolidColor)?.value
                    assertNotNull("$label active border must use SolidColor", activeBorderColor)
                    assertNotNull("$label inactive border must use SolidColor", inactiveBorderColor)
                    assertNotEquals(
                        "$label active and inactive Orbital floater borders must be distinct",
                        activeBorderColor,
                        inactiveBorderColor,
                    )

                    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
                    val cardEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                        baseSurface = activeChrome.windowSurface,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                        minTextContrast = textFloor,
                    )
                    val panelEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                        baseSurface = activeChrome.windowSurface,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                        refractionStrength = ORBITAL_GLASS_REFRACTION,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                        minTextContrast = textFloor,
                    )
                    val borderBackgrounds = listOf(activeChrome.windowSurface.copy(alpha = 1f)) + cardEnvelope + panelEnvelope

                    for ((stateName, borderColor, chrome) in listOf(
                        Triple("active", requireNotNull(activeBorderColor), activeChrome),
                        Triple("inactive", requireNotNull(inactiveBorderColor), inactiveChrome),
                    )) {
                        borderBackgrounds.forEachIndexed { idx, bg ->
                            assertMinContrast(
                                "$label $stateName border vs windowBg[$idx]",
                                borderColor,
                                bg,
                                chromeFloor,
                            )
                        }

                        val opaqueTitleBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                        val opaqueTitleTint = chrome.titleBarBackground.copy(alpha = 1f)
                        val beaconBackgrounds = buildList {
                            add(opaqueTitleBg)
                            add(opaqueTitleTint)
                            if (!highContrast) {
                                val frostedTitleAlpha = chrome.titleBarBackground.alpha.coerceIn(0.72f, 0.90f)
                                addAll(
                                    ColorContrast.frostedControlCompositeEnvelope(
                                        baseSurface = opaqueTitleTint,
                                        alpha = frostedTitleAlpha,
                                        highlight = extra.specularHighlight,
                                        isLight = extra.isLight,
                                        refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                                        overlayColor = overlayColor,
                                        overlayOpacity = overlayOpacity,
                                        overlayBlendMode = overlayBlendMode,
                                        minTextContrast = textFloor,
                                    ),
                                )
                                if (chrome.titleBarBackground.alpha < 0.999f) {
                                    borderBackgrounds.forEach { bg ->
                                        add(ColorContrast.compositeOver(chrome.titleBarBackground, bg))
                                    }
                                }
                            }
                        }
                        beaconBackgrounds.forEachIndexed { idx, bg ->
                            assertMinContrast(
                                "$label $stateName orbitalBeaconColor vs titleBg[$idx]",
                                chrome.orbitalBeaconColor,
                                bg,
                                chromeFloor,
                            )
                        }
                    }
                }
            }
        }
    }
}
