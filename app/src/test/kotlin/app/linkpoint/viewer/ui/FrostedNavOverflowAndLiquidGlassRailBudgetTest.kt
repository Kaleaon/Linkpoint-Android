package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CanonicalPalettes
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import app.linkpoint.viewer.ui.components.resolveLiquidGlassPolarity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests verifying WCAG 2.2 AA non-text contrast (>= 3.0:1) across all 64 canonical
 * palettes for frosted and opaque [AdaptiveCompactNavBar] overflow chevrons and [LiquidGlassShell]
 * landscape rail dividers, plus explicit merged-header height budgeting in [computeFitRailMetrics].
 */
class FrostedNavOverflowAndLiquidGlassRailBudgetTest {

    @Test
    fun frostedDockOverflowChevronsMeetWcagNonTextContrastAcrossAll64Palettes() {
        val layout = LayoutPacks.LIQUID_GLASS
        assertEquals(64, CanonicalPalettes.ALL.size)

        for (palette in CanonicalPalettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
            )

            val overlaidDockBase = applyLiquidGlassOverlayTint(
                tint = cs.surfaceContainerHigh,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
            val resolvedDockTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = overlaidDockBase,
                alpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
            )
            val dockEnvelope = listOf(cs.surfaceContainerHigh.copy(alpha = 1f)) +
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = resolvedDockTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                )

            val frostedChevron = resolveAdaptiveNavOverflowChevronTint(
                colorScheme = cs,
                look = look,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                fadeColor = cs.surfaceContainerHigh,
                glassEnabled = true,
            )
            assertEquals(
                "[${palette.key}] Frosted default chevron must resolve to look.liquidGlassForeground",
                look.liquidGlassForeground,
                frostedChevron,
            )
            val worstFrostedContrast = dockEnvelope.minOf { ColorContrast.contrastRatio(frostedChevron, it) }
            assertTrue(
                "[${palette.key}] Frosted dock chevron contrast ${"%.2f".format(worstFrostedContrast)}:1 must be >= 3.0:1",
                worstFrostedContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )

            val glassDisabledChevron = resolveAdaptiveNavOverflowChevronTint(
                colorScheme = cs,
                look = look,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                fadeColor = cs.surfaceContainerHigh,
                glassEnabled = false,
            )
            val opaqueFallbackContrast = ColorContrast.contrastRatio(
                glassDisabledChevron,
                cs.surfaceContainerHigh.copy(alpha = 1f),
            )
            assertTrue(
                "[${palette.key}] Glass-disabled dock chevron contrast ${"%.2f".format(opaqueFallbackContrast)}:1 must be >= 3.0:1",
                opaqueFallbackContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )
        }
    }

    @Test
    fun opaqueNavBarOverflowChevronsMeetWcagNonTextContrastAcrossAll64Palettes() {
        val layout = LayoutPacks.M3_EXPRESSIVE
        for (palette in CanonicalPalettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
            )

            for (bg in listOf(cs.surface, cs.surfaceContainer, cs.surfaceContainerHigh)) {
                val chevron = resolveAdaptiveNavOverflowChevronTint(
                    colorScheme = cs,
                    look = look,
                    surfaceTreatment = SurfaceTreatment.STANDARD,
                    fadeColor = bg,
                    glassEnabled = false,
                )
                val ratio = ColorContrast.contrastRatio(chevron, bg.copy(alpha = 1f))
                assertTrue(
                    "[${palette.key}] Opaque nav chevron contrast ${"%.2f".format(ratio)}:1 must be >= 3.0:1",
                    ratio >= ColorContrast.WCAG_AA_CHROME - 0.01,
                )
            }
        }
    }

    @Test
    fun liquidGlassRailDividerMeetsWcagNonTextContrastAcrossAll64Palettes() {
        val layout = LayoutPacks.LIQUID_GLASS
        assertEquals(64, CanonicalPalettes.ALL.size)

        for (palette in CanonicalPalettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
            )

            val overlaidRailBase = applyLiquidGlassOverlayTint(
                tint = cs.surfaceContainerHigh,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
            val resolvedRailTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = overlaidRailBase,
                alpha = ColorContrast.LIQUID_GLASS_RAIL_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_RAIL_REFRACTION,
            )
            val railEnvelope = listOf(cs.surfaceContainerHigh.copy(alpha = 1f)) +
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = resolvedRailTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_RAIL_REFRACTION,
                )

            val frostedDivider = resolveLiquidGlassRailDividerColor(
                colorScheme = cs,
                look = look,
                glassEnabled = true,
            )
            assertEquals(
                "[${palette.key}] Active frosted rail divider must use look.liquidGlassRimBorder",
                look.liquidGlassRimBorder,
                frostedDivider,
            )
            val worstFrostedContrast = railEnvelope.minOf { ColorContrast.contrastRatio(frostedDivider, it) }
            assertTrue(
                "[${palette.key}] Frosted rail divider contrast ${"%.2f".format(worstFrostedContrast)}:1 must be >= 3.0:1",
                worstFrostedContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )

            val opaqueDivider = resolveLiquidGlassRailDividerColor(
                colorScheme = cs,
                look = look,
                glassEnabled = false,
            )
            val opaqueContrast = ColorContrast.contrastRatio(
                opaqueDivider,
                cs.surfaceContainerHigh.copy(alpha = 1f),
            )
            assertTrue(
                "[${palette.key}] Glass-disabled rail divider contrast ${"%.2f".format(opaqueContrast)}:1 must be >= 3.0:1",
                opaqueContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )
        }
    }

    @Test
    fun polishedAndLiquidGlassRailDividerMeetsHighContrastAndSurfaceContainerFloorsAcrossAll64Palettes() {
        val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
        val layouts = listOf(polishedPack, LayoutPacks.LIQUID_GLASS)
        assertEquals(64, CanonicalPalettes.ALL.size)

        for (layout in layouts) {
            for (palette in CanonicalPalettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, layout, highContrast = false)
                val hcCs = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, highContrast = true)
                val standardLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    highContrast = false,
                )
                val highContrastLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcCs,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    highContrast = true,
                )

                val opaqueStandardDivider = resolveLiquidGlassRailDividerColor(
                    colorScheme = cs,
                    look = standardLook,
                    glassEnabled = false,
                    surfaceColor = cs.surfaceContainer,
                )
                val standardContrast = ColorContrast.contrastRatio(
                    opaqueStandardDivider,
                    cs.surfaceContainer.copy(alpha = 1f),
                )
                assertTrue(
                    "[${layout.key}/${palette.key}] Glass-disabled rail divider contrast over surfaceContainer " +
                        "${"%.2f".format(standardContrast)}:1 must be >= 3.0:1",
                    standardContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
                )

                for (glassFlag in listOf(true, false)) {
                    val highContrastDivider = resolveLiquidGlassRailDividerColor(
                        colorScheme = hcCs,
                        look = highContrastLook,
                        glassEnabled = glassFlag,
                        surfaceColor = hcCs.surfaceContainer,
                    )
                    val highContrastRatio = ColorContrast.contrastRatio(
                        highContrastDivider,
                        hcCs.surfaceContainer.copy(alpha = 1f),
                    )
                    assertTrue(
                        "[${layout.key}/${palette.key}] High Contrast rail divider (glass=$glassFlag) contrast over " +
                            "surfaceContainer ${"%.2f".format(highContrastRatio)}:1 must be >= 4.5:1",
                        highContrastRatio >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME - 0.01,
                    )
                }
            }
        }
    }

    @Test
    fun polishedTopBarRuleColorMeetsContrastFloorsAcrossAll64Palettes() {
        val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
        assertEquals(64, CanonicalPalettes.ALL.size)

        for (palette in CanonicalPalettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, polishedPack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, polishedPack, highContrast = false)
            val hcCs = buildLinkpointColorScheme(palette, polishedPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, polishedPack, highContrast = true)
            val standardLook = LookResolver.resolve(
                layout = polishedPack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                highContrast = false,
            )
            val highContrastLook = LookResolver.resolve(
                layout = polishedPack,
                colorScheme = hcCs,
                extra = hcExtra,
                paletteEffects = palette.effects,
                highContrast = true,
            )

            val polarity = resolveLiquidGlassPolarity(
                resolvedBaseColor = cs.surfaceContainerHigh,
                isLightOverride = null,
                themeIsLight = extra.isLight,
                themeSpecularHighlight = extra.specularHighlight,
                onSurface = cs.onSurface,
            )
            val overlaidBase = if (standardLook.paletteOverlayEnabled) {
                ColorContrast.applyLiquidGlassOverlayTint(
                    tint = cs.surfaceContainerHigh.copy(alpha = 1f),
                    overlayColor = standardLook.paletteOverlayColor,
                    overlayOpacity = standardLook.paletteOverlayOpacity,
                    overlayBlendMode = standardLook.paletteOverlayBlendMode,
                )
            } else {
                cs.surfaceContainerHigh.copy(alpha = 1f)
            }
            val calibratedTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = overlaidBase,
                alpha = POLISHED_TOP_BAR_GLASS_ALPHA,
                highlight = polarity.highlight,
                isLight = polarity.isLight,
                refractionStrength = POLISHED_TOP_BAR_GLASS_REFRACTION,
                minTextContrast = standardLook.textFloor,
            )
            val frostedTargets = listOf(cs.surfaceContainer, cs.background) +
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = calibratedTint,
                    highlight = polarity.highlight,
                    isLight = polarity.isLight,
                    refractionStrength = POLISHED_TOP_BAR_GLASS_REFRACTION,
                )

            val frostedRuleColor = resolvePolishedTopBarRuleColor(
                colorScheme = cs,
                look = standardLook,
                isFrosted = true,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val worstFrostedContrast = frostedTargets.minOf { ColorContrast.contrastRatio(frostedRuleColor, it) }
            assertTrue(
                "[${palette.key}] Frosted top bar divider contrast ${"%.2f".format(worstFrostedContrast)}:1 must be >= 3.0:1",
                worstFrostedContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )

            val glassOffRuleColor = resolvePolishedTopBarRuleColor(
                colorScheme = cs,
                look = standardLook,
                isFrosted = false,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val worstGlassOffContrast = listOf(cs.surfaceContainer, cs.background)
                .minOf { ColorContrast.contrastRatio(glassOffRuleColor, it) }
            assertTrue(
                "[${palette.key}] Glass-off top bar divider contrast ${"%.2f".format(worstGlassOffContrast)}:1 must be >= 3.0:1",
                worstGlassOffContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )

            for (frostedFlag in listOf(false, true)) {
                val hcRuleColor = resolvePolishedTopBarRuleColor(
                    colorScheme = hcCs,
                    look = highContrastLook,
                    isFrosted = frostedFlag,
                    highlight = hcExtra.specularHighlight,
                    isLight = hcExtra.isLight,
                )
                val hcTargets = if (frostedFlag) {
                    val hcPolarity = resolveLiquidGlassPolarity(
                        resolvedBaseColor = hcCs.surfaceContainerHigh,
                        isLightOverride = null,
                        themeIsLight = hcExtra.isLight,
                        themeSpecularHighlight = hcExtra.specularHighlight,
                        onSurface = hcCs.onSurface,
                    )
                    val hcOverlaidBase = if (highContrastLook.paletteOverlayEnabled) {
                        ColorContrast.applyLiquidGlassOverlayTint(
                            tint = hcCs.surfaceContainerHigh.copy(alpha = 1f),
                            overlayColor = highContrastLook.paletteOverlayColor,
                            overlayOpacity = highContrastLook.paletteOverlayOpacity,
                            overlayBlendMode = highContrastLook.paletteOverlayBlendMode,
                        )
                    } else {
                        hcCs.surfaceContainerHigh.copy(alpha = 1f)
                    }
                    val hcTint = ColorContrast.resolveLiquidGlassTint(
                        baseTint = hcOverlaidBase,
                        alpha = POLISHED_TOP_BAR_GLASS_ALPHA,
                        highlight = hcPolarity.highlight,
                        isLight = hcPolarity.isLight,
                        refractionStrength = POLISHED_TOP_BAR_GLASS_REFRACTION,
                        minTextContrast = highContrastLook.textFloor,
                    )
                    listOf(hcCs.surfaceContainer, hcCs.background) +
                        ColorContrast.liquidGlassCompositeEnvelope(
                            tint = hcTint,
                            highlight = hcPolarity.highlight,
                            isLight = hcPolarity.isLight,
                            refractionStrength = POLISHED_TOP_BAR_GLASS_REFRACTION,
                        )
                } else {
                    listOf(hcCs.surfaceContainer, hcCs.background)
                }
                val worstHcContrast = hcTargets.minOf { ColorContrast.contrastRatio(hcRuleColor, it) }
                assertTrue(
                    "[${palette.key}] High Contrast top bar divider (frosted=$frostedFlag) contrast " +
                        "${"%.2f".format(worstHcContrast)}:1 must be >= 4.5:1",
                    worstHcContrast >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME - 0.01,
                )
            }
        }
    }

    @Test
    fun polishedDockActiveTabRuleMeetsContrastAcrossAll64Palettes() {
        val polishedPack = LayoutPacks.POLISHED
        assertEquals(64, CanonicalPalettes.ALL.size)

        var unchangedPassingCount = 0
        var calibratedFailingCount = 0

        for (palette in CanonicalPalettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, polishedPack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, polishedPack, highContrast = false)
            val standardLook = LookResolver.resolve(
                layout = polishedPack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                highContrast = false,
            )
            val container = cs.opaqueContainerColors(ContainerTone.PRIMARY).container
            val ruleColor = resolvePolishedDockActiveTabRuleColor(cs, standardLook)
            val standardContrast = ColorContrast.contrastRatio(ruleColor, container)
            assertTrue(
                "[${palette.key}] Polished dock active tab rule contrast " +
                    "${"%.2f".format(standardContrast)}:1 must be >= 3.0:1",
                standardContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )

            val rawContrast = ColorContrast.contrastRatio(cs.primary.copy(alpha = 1f), container)
            if (rawContrast >= standardLook.chromeFloor) {
                assertEquals(
                    "[${palette.key}] Passing palette must keep cs.primary unchanged",
                    cs.primary.copy(alpha = 1f),
                    ruleColor,
                )
                unchangedPassingCount++
            } else {
                calibratedFailingCount++
            }

            val hcCs = buildLinkpointColorScheme(palette, polishedPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, polishedPack, highContrast = true)
            val highContrastLook = LookResolver.resolve(
                layout = polishedPack,
                colorScheme = hcCs,
                extra = hcExtra,
                paletteEffects = palette.effects,
                highContrast = true,
            )
            val hcContainer = hcCs.opaqueContainerColors(ContainerTone.PRIMARY).container
            val hcRuleColor = resolvePolishedDockActiveTabRuleColor(hcCs, highContrastLook)
            val hcContrast = ColorContrast.contrastRatio(hcRuleColor, hcContainer)
            assertTrue(
                "[${palette.key}] High Contrast Polished dock active tab rule contrast " +
                    "${"%.2f".format(hcContrast)}:1 must be >= 4.5:1",
                hcContrast >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME - 0.01,
            )
        }

        assertTrue("Expected at least one already-passing palette to remain unchanged", unchangedPassingCount > 0)
        assertTrue("Expected at least one low-contrast palette to be calibrated", calibratedFailingCount > 0)
    }

    @Test
    fun explicitChevronTintOverrideIsPreserved() {
        val layout = LayoutPacks.LIQUID_GLASS
        val palette = CanonicalPalettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        val look = LookResolver.resolve(layout, cs, extra, palette.effects)

        val custom = Color(0xFF00E5FF)
        assertEquals(
            custom,
            resolveAdaptiveNavOverflowChevronTint(
                colorScheme = cs,
                look = look,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                fadeColor = cs.surfaceContainerHigh,
                glassEnabled = true,
                explicitTint = custom,
            ),
        )
    }

    @Test
    fun liquidGlassRailChromeBudgetReservesMergedHeaderAndDividerHeight() {
        val gap = 4.8.dp
        val divider = 1.dp

        val unmerged = resolveLiquidGlassRailChromeBudget(
            baseGap = gap,
            mergeHeaderIntoRail = false,
            dividerThickness = divider,
        )
        assertEquals(0.dp, unmerged.baseHeaderHeight)
        assertEquals(0.dp, unmerged.extraFixedHeight)

        val merged = resolveLiquidGlassRailChromeBudget(
            baseGap = gap,
            mergeHeaderIntoRail = true,
            dividerThickness = divider,
        )
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, merged.baseHeaderHeight)
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, merged.minHeaderHeight)
        assertEquals(divider + gap, merged.extraFixedHeight)

        val availableHeight = 350.dp
        val unmergedMetrics = computeFitRailMetrics(
            availableHeight = availableHeight,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 64.dp,
            baseGap = gap,
            baseHeaderHeight = unmerged.baseHeaderHeight,
            minHeaderHeight = unmerged.minHeaderHeight,
            extraFixedHeight = unmerged.extraFixedHeight,
        )
        val mergedMetrics = computeFitRailMetrics(
            availableHeight = availableHeight,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 64.dp,
            baseGap = gap,
            baseHeaderHeight = merged.baseHeaderHeight,
            minHeaderHeight = merged.minHeaderHeight,
            extraFixedHeight = merged.extraFixedHeight,
        )
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, mergedMetrics.headerHeight)
        assertTrue(
            "Merged rail total height (${mergedMetrics.totalHeight}) must account for header and divider beyond unmerged (${unmergedMetrics.totalHeight})",
            mergedMetrics.totalHeight > unmergedMetrics.totalHeight,
        )
    }
}
