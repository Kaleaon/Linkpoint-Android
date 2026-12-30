package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.resolveJoystickContrastColors
import app.linkpoint.viewer.ui.resolveMacAquaMenuBarColors
import app.linkpoint.viewer.ui.resolveMacAquaTabGelStyle
import app.linkpoint.viewer.ui.resolveMacAquaTrafficLightGlyphColor
import app.linkpoint.viewer.ui.resolveMacAquaTrafficLightRimColor
import app.linkpoint.viewer.ui.resolveMinimapResidentCalloutChrome
import app.linkpoint.viewer.ui.resolveNearbyChatToastAquaGelEnvelope
import app.linkpoint.viewer.ui.resolveNearbyChatToastAquaGelStyle
import app.linkpoint.viewer.ui.resolveNearbyChatToastColors
import app.linkpoint.viewer.ui.resolveSoundRadarCaptionPillContrastColors
import app.linkpoint.viewer.ui.resolveViewportHoverTooltipFrameStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette contract tests for [MacAquaAccessibilityPolicy] across standard,
 * reduced-effects (`glassEnabled = false`), and High-Contrast (`highContrast = true`) modes.
 */
class MacAquaAccessibilityPolicyTest {

    private val eps = 0.01

    @Test
    fun lookResolverDowngradesAquaPorcelainInHighContrastWhilePreservingRawSurfaceTreatment() {
        assertEquals(
            SurfaceTreatment.AQUA_PORCELAIN,
            LookResolver.surfaceTreatmentFor(LayoutPacks.MAC_AQUA),
        )
        assertEquals(
            SurfaceTreatment.AQUA_PORCELAIN,
            LookResolver.effectiveSurfaceTreatment(LayoutPacks.MAC_AQUA, highContrast = false),
        )
        assertEquals(
            SurfaceTreatment.STANDARD,
            LookResolver.effectiveSurfaceTreatment(LayoutPacks.MAC_AQUA, highContrast = true),
        )
    }

    @Test
    fun chromeSurfaceContainerColorPromotesAquaPorcelainToOpaqueWhenGlassDisabledOrHighContrast() {
        val translucent = Color(red = 0.90f, green = 0.92f, blue = 0.96f, alpha = 0.82f)

        val standard = resolveChromeSurfaceContainerColor(
            fallbackContainerColor = translucent,
            pack = LayoutPacks.MAC_AQUA,
            glassEnabled = true,
            highContrast = false,
        )
        assertEquals(translucent, standard)

        val reducedEffects = resolveChromeSurfaceContainerColor(
            fallbackContainerColor = translucent,
            pack = LayoutPacks.MAC_AQUA,
            glassEnabled = false,
            highContrast = false,
        )
        assertEquals(1f, reducedEffects.alpha, 1e-6f)

        val highContrast = resolveChromeSurfaceContainerColor(
            fallbackContainerColor = translucent,
            pack = LayoutPacks.MAC_AQUA,
            glassEnabled = true,
            highContrast = true,
        )
        assertEquals(1f, highContrast.alpha, 1e-6f)

        val transparentPreserved = resolveChromeSurfaceContainerColor(
            fallbackContainerColor = Color.Transparent,
            pack = LayoutPacks.MAC_AQUA,
            glassEnabled = false,
            highContrast = true,
        )
        assertEquals(Color.Transparent, transparentPreserved)
    }

    @Test
    fun policyFlagsMatchStandardReducedEffectsAndHighContrastModes() {
        val palette = Palettes.byKey("aqua_pinstripe")
        val csStd = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA, highContrast = false)
        val lpStd = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA, csStd, highContrast = false)
        val lookStd = LookResolver.resolve(LayoutPacks.MAC_AQUA, csStd, lpStd, highContrast = false)

        val csHc = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA, highContrast = true)
        val lpHc = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA, csHc, highContrast = true)
        val lookHc = LookResolver.resolve(LayoutPacks.MAC_AQUA, csHc, lpHc, highContrast = true)

        val standard = MacAquaAccessibilityPolicy.from(lookStd, glassEnabled = true)
        assertFalse(standard.highContrast)
        assertTrue(standard.glassEnabled)
        assertEquals(ColorContrast.WCAG_AA_TEXT, standard.textFloor, 1e-6)
        assertEquals(ColorContrast.WCAG_AA_CHROME, standard.chromeFloor, 1e-6)
        assertTrue(standard.allowPinstripe)
        assertTrue(standard.allowPorcelainHighlights)
        assertTrue(standard.allowGelSpecular)
        assertFalse(standard.forceOpaqueContainer)

        val reduced = MacAquaAccessibilityPolicy.from(lookStd, glassEnabled = false)
        assertFalse(reduced.highContrast)
        assertFalse(reduced.glassEnabled)
        assertEquals(ColorContrast.WCAG_AA_TEXT, reduced.textFloor, 1e-6)
        assertEquals(ColorContrast.WCAG_AA_CHROME, reduced.chromeFloor, 1e-6)
        assertFalse(reduced.allowPinstripe)
        assertFalse(reduced.allowPorcelainHighlights)
        assertFalse(reduced.allowGelSpecular)
        assertTrue(reduced.forceOpaqueContainer)

        for (glassEnabled in listOf(true, false)) {
            val hc = MacAquaAccessibilityPolicy.from(lookHc, glassEnabled = glassEnabled)
            assertTrue(hc.highContrast)
            assertEquals(7.0, hc.textFloor, 1e-6)
            assertEquals(4.5, hc.chromeFloor, 1e-6)
            assertFalse(hc.allowPinstripe)
            assertFalse(hc.allowPorcelainHighlights)
            assertFalse(hc.allowGelSpecular)
            assertTrue(hc.forceOpaqueContainer)
        }
    }

    @Test
    fun all64PalettesMeetPolicyContrastFloorsAcrossStandardReducedEffectsAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val aqua = LayoutPacks.MAC_AQUA
        val modes = listOf(
            Pair(false, true),
            Pair(false, false),
            Pair(true, true),
            Pair(true, false),
        )
        val failures = mutableListOf<String>()

        fun check(label: String, fg: Color, bg: Color, floor: Double) {
            val ratio = ColorContrast.contrastRatio(fg, bg)
            if (ratio + eps < floor) {
                failures += "$label: ${"%.2f".format(ratio)}:1 < ${"%.2f".format(floor)}:1"
            }
        }

        for (palette in Palettes.ALL) {
            for ((highContrast, glassEnabled) in modes) {
                val tag = "${palette.key}[hc=$highContrast,glass=$glassEnabled]"
                val cs = buildLinkpointColorScheme(palette, aqua, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, aqua, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aqua, cs, lp, highContrast = highContrast)
                val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
                val stateTokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)

                if (highContrast) {
                    assertEquals("$tag must downgrade surfaceTreatment to STANDARD", SurfaceTreatment.STANDARD, look.surfaceTreatment)
                } else {
                    assertEquals("$tag must preserve AQUA_PORCELAIN", SurfaceTreatment.AQUA_PORCELAIN, look.surfaceTreatment)
                }

                // 1. Menu bar colors
                val menuBar = resolveMacAquaMenuBarColors(cs, policy)
                val menuBase = cs.surfaceContainerHigh.copy(alpha = 1f)
                check("$tag menuBar.contentColor", menuBar.contentColor, menuBase, policy.textFloor)
                check("$tag menuBar.secondaryContentColor", menuBar.secondaryContentColor, menuBase, policy.textFloor)
                check("$tag menuBar.balanceColor", menuBar.balanceColor, menuBase, policy.textFloor)

                // 2. Desktop taskbar SAY & control gels
                val sayGel = resolveDesktopChatSayAquaGelStyle(cs, lp.specularHighlight, policy)
                check("$tag sayGel base", requireNotNull(sayGel.contentColor), sayGel.base.copy(alpha = 1f), policy.textFloor)
                check("$tag sayGel peak", requireNotNull(sayGel.contentColor), sayGel.specularPeakSurface, policy.textFloor)
                if (!policy.allowGelSpecular) {
                    assertEquals("$tag sayGel highlight must be transparent", Color.Transparent, sayGel.highlight)
                }

                val controlGel = resolveMacAquaControlGelColors(cs, lp.specularHighlight, policy)
                check("$tag controlGel base", controlGel.contentColor, controlGel.base.copy(alpha = 1f), policy.textFloor)
                check(
                    "$tag controlGel peak",
                    controlGel.contentColor,
                    macAquaGelSpecularPeak(controlGel.base, controlGel.highlight, glassEnabled = policy.allowGelSpecular),
                    policy.textFloor,
                )

                // 3. Shell tab gel (rail & dock)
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
                check("$tag railTab text", railTab.contentColor, railTab.base.copy(alpha = 1f), policy.textFloor)
                check("$tag railTab dot", railTab.activeDotColor, railTab.base.copy(alpha = 1f), policy.chromeFloor)
                check("$tag dockTab text", dockTab.contentColor, dockTab.base.copy(alpha = 1f), policy.textFloor)
                check("$tag dockTab dot", dockTab.activeDotColor, dockTab.base.copy(alpha = 1f), policy.chromeFloor)
                if (policy.forceOpaqueContainer) {
                    assertEquals("$tag dockTab must promote to opaque", 1f, dockTab.base.alpha, 1e-6f)
                }

                // 4. Button gel & segmented tab gel & HUD chip gel
                val btnGel = resolveMacAquaButtonGelStyle(
                    containerColor = look.primaryButtonContainer,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                    foreground = look.primaryButtonContent,
                    alternateForeground = cs.onSurface,
                    pressed = false,
                )
                check("$tag btnGel", requireNotNull(btnGel.contentColor), btnGel.specularPeakSurface, policy.textFloor)

                val segTab = resolveMacAquaSegmentedTabGel(
                    containerColor = look.segActiveContainer,
                    contentColor = look.segActiveContent,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    onSurface = cs.onSurface,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                    enabled = true,
                    surface = cs.surface,
                )
                check("$tag segTab", requireNotNull(segTab.contentColor), segTab.specularPeakSurface, policy.textFloor)

                val hudChip = resolveMacAquaHudChipGel(
                    accent = cs.primary,
                    preferredForeground = cs.onPrimary,
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    policy = policy,
                    enabled = true,
                )
                check("$tag hudChip", requireNotNull(hudChip.contentColor), hudChip.specularPeakSurface, policy.textFloor)

                // 5. Skin native controls (switch, checkbox, radio, slider orb)
                val sw = resolveMacAquaSwitchColors(
                    resolved = look,
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    switchUncheckedOutlineColor = stateTokens.switchUncheckedOutlineColor,
                    checked = true,
                    glassEnabled = glassEnabled,
                    policy = policy,
                )
                check("$tag switch thumbTop", sw.thumbTopFill, sw.checkedTrackGel.specularPeakSurface, policy.chromeFloor)
                check("$tag switch uncheckedBorder", sw.uncheckedTrackBorder, sw.uncheckedTrackFill.copy(alpha = 1f), policy.chromeFloor)

                val cb = resolveMacAquaCheckboxColors(cs, lp.specularHighlight, policy)
                check("$tag checkbox checkTint", cb.checkTint, cb.checkedGel.specularPeakSurface, policy.chromeFloor)
                check("$tag checkbox uncheckedBorder", cb.uncheckedBorder, cb.uncheckedFill.copy(alpha = 1f), policy.chromeFloor)

                val radio = resolveMacAquaRadioColors(cs, lp.specularHighlight, policy)
                check("$tag radio dotColor", radio.dotColor, radio.selectedGel.specularPeakSurface, policy.chromeFloor)
                check("$tag radio unselectedBorder", radio.unselectedBorder, radio.unselectedFill.copy(alpha = 1f), policy.chromeFloor)

                val orb = resolveMacAquaSliderOrbColors(cs, lp.specularHighlight, policy)
                check("$tag sliderOrb border", orb.border, orb.orbGel.specularPeakSurface, policy.chromeFloor)

                // 6. Traffic-light rim
                val rimBg = cs.surfaceContainerHigh.copy(alpha = 1f)
                val rimColor = resolveMacAquaTrafficLightRimColor(cs.outline, rimBg, policy)
                check("$tag trafficLightRim", rimColor, rimBg, policy.chromeFloor)

                // 7. World overlays (tooltip, minimap callout, sound radar, joystick, nearby chat toast)
                val tooltip = resolveViewportHoverTooltipFrameStyle(aqua, look, cs, lp, glassEnabled = glassEnabled)
                if (policy.forceOpaqueContainer) {
                    assertEquals("$tag tooltip must be opaque", 1f, tooltip.fillColor.alpha, 1e-6f)
                }
                if (highContrast) {
                    assertFalse("$tag tooltip must disable Aqua porcelain in high contrast", tooltip.useAquaPorcelain)
                }

                val callout = resolveMinimapResidentCalloutChrome(aqua, look, cs, lp, glassEnabled = glassEnabled)
                if (policy.forceOpaqueContainer) {
                    assertEquals("$tag callout must be opaque", 1f, callout.containerColor.alpha, 1e-6f)
                }
                if (highContrast) {
                    assertFalse(
                        "$tag callout must disable Aqua porcelain in high contrast",
                        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN,
                    )
                }

                val radarPill = resolveSoundRadarCaptionPillContrastColors(
                    colorScheme = cs,
                    extra = lp,
                    look = look,
                    glassEnabled = glassEnabled,
                    highContrast = highContrast,
                )
                if (policy.forceOpaqueContainer) {
                    assertEquals("$tag radarPill must be opaque", 1f, radarPill.fill.alpha, 1e-6f)
                }
                check("$tag radarPill speakerText", radarPill.speakerText, radarPill.fill.copy(alpha = 1f), policy.textFloor)
                check("$tag radarPill distanceText", radarPill.distanceText, radarPill.fill.copy(alpha = 1f), policy.textFloor)
                check("$tag radarPill captionText", radarPill.captionText, radarPill.fill.copy(alpha = 1f), policy.textFloor)

                val joystick = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = lp,
                    isPressed = true,
                    isRunDetent = false,
                    opaqueBaseFill = !glassEnabled,
                    look = look,
                )
                check("$tag joystick outerBorder", joystick.outerBorder, joystick.baseFill.copy(alpha = 1f), policy.chromeFloor)
                check("$tag joystick outerHalo", joystick.outerHalo, joystick.baseFill.copy(alpha = 1f), policy.chromeFloor)

                val toastEnvelope = resolveNearbyChatToastAquaGelEnvelope(cs, look, lp, policy = policy)
                val toastColors = resolveNearbyChatToastColors(cs, look, lp, glassEnabled = glassEnabled, highContrast = highContrast)
                if (policy.forceOpaqueContainer) {
                    val toastGel = resolveNearbyChatToastAquaGelStyle(
                        containerColor = look.panelSurface,
                        colorScheme = cs,
                        extra = lp,
                        policy = policy,
                    )
                    assertEquals("$tag toast container must be opaque", 1f, toastGel.base.alpha, 1e-6f)
                    for (bg in toastEnvelope) {
                        assertEquals("$tag toast envelope must be opaque", 1f, bg.alpha, 1e-6f)
                    }
                }
                for (bg in toastEnvelope) {
                    check("$tag toast body", toastColors.body, bg, policy.textFloor)
                    check("$tag toast sender", toastColors.sender, bg, policy.textFloor)
                }
            }
        }

        assertTrue(
            "MacAquaAccessibilityPolicy contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun trafficLightGlyphsMeetChromeFloorAcrossAllPalettesAndModes() {
        val aqua = LayoutPacks.MAC_AQUA
        val modes = listOf(
            Triple("standard", false, true),
            Triple("reducedEffects", false, false),
            Triple("highContrast", true, true),
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, highContrast, glassEnabled) in modes) {
                val cs = buildLinkpointColorScheme(palette, aqua, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, aqua, highContrast = highContrast)
                val look = LookResolver.resolve(aqua, cs, lp, highContrast = highContrast)
                val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
                for ((dotName, dotColor) in listOf(
                    "close" to cs.error,
                    "minimise" to lp.warn,
                    "shade" to lp.ok,
                    "unfocused" to cs.outlineVariant,
                )) {
                    val bg = dotColor.copy(alpha = 1f)
                    val glyphColor = resolveMacAquaTrafficLightGlyphColor(
                        dotColor = dotColor,
                        preferred = cs.onSurface,
                        policy = policy,
                    )
                    val ratio = ColorContrast.contrastRatio(glyphColor, bg)
                    if (ratio + eps < policy.chromeFloor) {
                        failures += "${palette.key}[$modeName] $dotName glyph: ratio=%.2f < %.2f".format(
                            ratio,
                            policy.chromeFloor,
                        )
                    }
                }
            }
        }
        assertTrue(
            "Traffic-light glyph contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
