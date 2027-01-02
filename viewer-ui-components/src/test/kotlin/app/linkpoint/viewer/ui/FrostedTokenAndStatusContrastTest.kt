package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contrast sweep verifying frosted token calibration (`outline`,
 * `outlineVariant`, `LocalLinkpoint`) and composite-envelope status resolvers
 * (`resolveStatusBadgeColors`, `resolveStatusCardColors`, `resolveTeleportMilestoneColors`)
 * in both WCAG 2.2 AA and High-Contrast modes.
 */
class FrostedTokenAndStatusContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private companion object {
        const val CONTRAST_EPSILON = 0.01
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
    fun all64PalettesPassFrostedTokensOutlinesAndStatusResolversInAaAndHighContrast() {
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

                envelope.forEachIndexed { idx, bg ->
                    val tag = "${palette.key} (hc=$highContrast) env[$idx]"
                    assertMinContrast("$tag outline", spec.outline, bg, chromeFloor)
                    assertMinContrast("$tag outlineVariant", spec.outlineVariant, bg, chromeFloor)
                    assertMinContrast("$tag ok", calibratedLp.ok, bg, textFloor)
                    assertMinContrast("$tag warn", calibratedLp.warn, bg, textFloor)
                    assertMinContrast("$tag info", calibratedLp.info, bg, textFloor)
                    assertMinContrast("$tag mutedOnSurface", calibratedLp.mutedOnSurface, bg, textFloor)
                    assertMinContrast("$tag mutedTabOnBackground", calibratedLp.mutedTabOnBackground, bg, textFloor)
                }

                // Recalibrated accent / on* pairs and neutral-host preservation of nested semantic containers
                // across both card alpha (0.82) and topbar alpha (0.80).
                val alphas = listOf(
                    "card" to ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    "topbar" to ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                )
                for ((alphaLabel, alphaValue) in alphas) {
                    val neutralSpec = if (alphaValue == ColorContrast.LIQUID_GLASS_CARD_ALPHA) {
                        spec
                    } else {
                        resolveFrostedSurfaceTreatment(
                            resolvedContainer = look.cardSurface,
                            isLight = extra.isLight,
                            colorScheme = cs,
                            rawContentColor = cs.onSurface,
                            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                            overlayBlendMode = look.paletteOverlayBlendMode,
                            alpha = alphaValue,
                            linkpointColors = extra,
                            highContrast = highContrast,
                        )
                    }
                    val accentTag = "${palette.key} (hc=$highContrast, $alphaLabel/$alphaValue)"
                    assertMinContrast("$accentTag onPrimary/primary", neutralSpec.onPrimary, neutralSpec.primary, textFloor)
                    assertMinContrast("$accentTag onSecondary/secondary", neutralSpec.onSecondary, neutralSpec.secondary, textFloor)
                    assertMinContrast("$accentTag onTertiary/tertiary", neutralSpec.onTertiary, neutralSpec.tertiary, textFloor)
                    assertMinContrast("$accentTag onError/error", neutralSpec.onError, neutralSpec.error, textFloor)

                    val neutralOpaque = look.cardSurface.copy(alpha = 1f)
                    if (neutralOpaque != cs.primaryContainer.copy(alpha = 1f)) {
                        assertEquals("$accentTag neutral host preserves baseline onPrimaryContainer", cs.onPrimaryContainer, neutralSpec.onPrimaryContainer)
                    }
                    if (neutralOpaque != cs.secondaryContainer.copy(alpha = 1f)) {
                        assertEquals("$accentTag neutral host preserves baseline onSecondaryContainer", cs.onSecondaryContainer, neutralSpec.onSecondaryContainer)
                    }
                    if (neutralOpaque != cs.tertiaryContainer.copy(alpha = 1f)) {
                        assertEquals("$accentTag neutral host preserves baseline onTertiaryContainer", cs.onTertiaryContainer, neutralSpec.onTertiaryContainer)
                    }
                    if (neutralOpaque != cs.errorContainer.copy(alpha = 1f)) {
                        assertEquals("$accentTag neutral host preserves baseline onErrorContainer", cs.onErrorContainer, neutralSpec.onErrorContainer)
                    }
                    // Nested opaque semantic containers inside a neutral frosted host must preserve >= textFloor.
                    assertMinContrast("$accentTag nested primaryContainer", neutralSpec.onPrimaryContainer, cs.primaryContainer, textFloor)
                    assertMinContrast("$accentTag nested secondaryContainer", neutralSpec.onSecondaryContainer, cs.secondaryContainer, textFloor)
                    assertMinContrast("$accentTag nested tertiaryContainer", neutralSpec.onTertiaryContainer, cs.tertiaryContainer, textFloor)
                    assertMinContrast("$accentTag nested errorContainer", neutralSpec.onErrorContainer, cs.errorContainer, textFloor)

                    // Frosted semantic containers calibrate their role-matched on*Container against the full envelope
                    // while recalibrated accent pairs continue to satisfy textFloor.
                    val semanticContainers = listOf(
                        Triple("primaryContainer", cs.primaryContainer, cs.onPrimaryContainer),
                        Triple("secondaryContainer", cs.secondaryContainer, cs.onSecondaryContainer),
                        Triple("tertiaryContainer", cs.tertiaryContainer, cs.onTertiaryContainer),
                        Triple("errorContainer", cs.errorContainer, cs.onErrorContainer),
                    )
                    for ((roleName, containerColor, rawOnContainer) in semanticContainers) {
                        val semanticSpec = resolveFrostedSurfaceTreatment(
                            resolvedContainer = containerColor,
                            isLight = extra.isLight,
                            colorScheme = cs,
                            rawContentColor = rawOnContainer,
                            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                            overlayBlendMode = look.paletteOverlayBlendMode,
                            alpha = alphaValue,
                            linkpointColors = extra,
                            highContrast = highContrast,
                        )
                        val roleTag = "$accentTag $roleName"
                        assertMinContrast("$roleTag onPrimary/primary", semanticSpec.onPrimary, semanticSpec.primary, textFloor)
                        assertMinContrast("$roleTag onSecondary/secondary", semanticSpec.onSecondary, semanticSpec.secondary, textFloor)
                        assertMinContrast("$roleTag onTertiary/tertiary", semanticSpec.onTertiary, semanticSpec.tertiary, textFloor)
                        assertMinContrast("$roleTag onError/error", semanticSpec.onError, semanticSpec.error, textFloor)

                        val calibratedOnContainer = when (roleName) {
                            "primaryContainer" -> semanticSpec.onPrimaryContainer
                            "secondaryContainer" -> semanticSpec.onSecondaryContainer
                            "tertiaryContainer" -> semanticSpec.onTertiaryContainer
                            else -> semanticSpec.onErrorContainer
                        }
                        semanticSpec.compositeEnvelope.forEachIndexed { idx, bg ->
                            assertMinContrast("$roleTag onContainer env[$idx]", calibratedOnContainer, bg, textFloor)
                        }
                    }
                }

                for (tone in StatusBadgeTone.entries) {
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
                    val badgeStops = if (highContrast) {
                        listOf(badge.containerColor.copy(alpha = 1f))
                    } else {
                        envelope.map { ColorContrast.compositeOver(badge.containerColor, it) }
                    }
                    badgeStops.forEachIndexed { idx, bg ->
                        assertMinContrast("${palette.key} badge/$tone text[$idx]", badge.textTint, bg, textFloor)
                        assertMinContrast("${palette.key} badge/$tone icon[$idx]", badge.iconTint, bg, chromeFloor)
                        assertMinContrast("${palette.key} badge/$tone border[$idx]", badge.borderColor, bg, chromeFloor)
                    }
                    val cardStops = if (highContrast) {
                        listOf(card.containerColor.copy(alpha = 1f))
                    } else {
                        envelope.map { ColorContrast.compositeOver(card.containerColor, it) }
                    }
                    cardStops.forEachIndexed { idx, bg ->
                        assertMinContrast("${palette.key} card/$tone primary[$idx]", card.primaryTextColor, bg, textFloor)
                        assertMinContrast("${palette.key} card/$tone title[$idx]", card.titleAccentColor, bg, textFloor)
                        assertMinContrast("${palette.key} card/$tone secondary[$idx]", card.secondaryTextColor, bg, textFloor)
                        assertMinContrast("${palette.key} card/$tone icon[$idx]", card.iconTint, bg, chromeFloor)
                        assertMinContrast("${palette.key} card/$tone border[$idx]", card.borderColor, bg, chromeFloor)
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
                        val fillStops = when {
                            !reached -> envelope
                            highContrast -> listOf(milestone.itemBackground.copy(alpha = 1f))
                            else -> envelope.map { ColorContrast.compositeOver(milestone.itemBackground, it) }
                        }
                        fillStops.forEachIndexed { idx, bg ->
                            assertMinContrast("${palette.key} milestone text[$idx]", milestone.textTint, bg, textFloor)
                            assertMinContrast("${palette.key} milestone icon[$idx]", milestone.iconTint, bg, chromeFloor)
                            assertMinContrast("${palette.key} milestone border[$idx]", milestone.borderColor, bg, chromeFloor)
                        }
                    }
                }
            }
        }
    }
}
