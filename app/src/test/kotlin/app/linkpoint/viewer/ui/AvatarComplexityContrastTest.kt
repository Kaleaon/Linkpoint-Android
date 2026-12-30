package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests verifying that [resolveAvatarComplexityColors] enforces WCAG 2.2 Level AA
 * contrast across all 64 canonical palettes for both primary (within-limit) and secondary
 * (above-limit) states on all host surfaces (`surfaceContainer`, `surfaceContainerLow`, and
 * `surface`).
 */
class AvatarComplexityContrastTest {

    @Test
    fun allCanonicalPalettesMeetWcagAaContrastAcrossHostSurfaces() {
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette)
            val hostSurfaces = listOf(
                "surfaceContainer" to scheme.surfaceContainer,
                "surfaceContainerLow" to scheme.surfaceContainerLow,
                "surface" to scheme.surface,
            )
            for ((surfaceName, hostSurface) in hostSurfaces) {
                for (isAboveLimit in listOf(false, true)) {
                    val stateLabel = if (isAboveLimit) "secondary/aboveLimit" else "primary/withinLimit"
                    val tag = "${palette.key} [$surfaceName, $stateLabel]"
                    val colors = resolveAvatarComplexityColors(
                        colorScheme = scheme,
                        isAboveLimit = isAboveLimit,
                        containerSurface = hostSurface,
                    )

                    val expectedBg = ColorContrast.blend(hostSurface, colors.badgeAccent, 0.15f)
                    assertEquals(
                        "$tag effectiveBadgeBackground should match blended container color",
                        expectedBg,
                        colors.effectiveBadgeBackground,
                    )

                    val textRatio = ColorContrast.contrastRatio(
                        colors.badgeTextColor,
                        colors.effectiveBadgeBackground,
                    )
                    assertTrue(
                        "$tag badge text contrast was $textRatio (< ${ColorContrast.WCAG_AA_TEXT})",
                        textRatio >= ColorContrast.WCAG_AA_TEXT,
                    )

                    val compositedBg = ColorContrast.compositeOver(colors.badgeContainerColor, hostSurface)
                    val compositedTextRatio = ColorContrast.contrastRatio(
                        colors.badgeTextColor,
                        compositedBg,
                    )
                    assertTrue(
                        "$tag badge text contrast vs composited bg was $compositedTextRatio (< ${ColorContrast.WCAG_AA_TEXT})",
                        compositedTextRatio >= ColorContrast.WCAG_AA_TEXT,
                    )

                    val borderSurfaceRatio = ColorContrast.contrastRatio(
                        colors.badgeBorderColor,
                        hostSurface,
                    )
                    assertTrue(
                        "$tag badge border vs $surfaceName contrast was $borderSurfaceRatio (< ${ColorContrast.WCAG_AA_CHROME})",
                        borderSurfaceRatio >= ColorContrast.WCAG_AA_CHROME,
                    )

                    val borderInnerRatio = ColorContrast.contrastRatio(
                        colors.badgeBorderColor,
                        colors.effectiveBadgeBackground,
                    )
                    assertTrue(
                        "$tag badge border vs badge background contrast was $borderInnerRatio (< ${ColorContrast.WCAG_AA_CHROME})",
                        borderInnerRatio >= ColorContrast.WCAG_AA_CHROME,
                    )

                    assertEquals(
                        "$tag ceiling marker must remain fully opaque",
                        1f,
                        colors.ceilingMarkerColor.alpha,
                        0f,
                    )

                    val markerRatio = ColorContrast.contrastRatio(
                        colors.ceilingMarkerColor,
                        colors.badgeAccent,
                    )
                    assertTrue(
                        "$tag ceiling marker contrast was $markerRatio (< ${ColorContrast.WCAG_AA_CHROME})",
                        markerRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun previouslyFailingPalettesMeetWcagAaThresholds() {
        val regressionPalettes = listOf("liquid_glass", "aero", "emerald")
        for (key in regressionPalettes) {
            val scheme = buildLinkpointColorScheme(Palettes.byKey(key))
            for (isAboveLimit in listOf(false, true)) {
                val colors = resolveAvatarComplexityColors(
                    colorScheme = scheme,
                    isAboveLimit = isAboveLimit,
                    containerSurface = scheme.surfaceContainer,
                )
                assertTrue(
                    "$key (isAboveLimit=$isAboveLimit) badge text must meet 4.5:1",
                    ColorContrast.contrastRatio(colors.badgeTextColor, colors.effectiveBadgeBackground) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$key (isAboveLimit=$isAboveLimit) ceiling marker must meet 3.0:1",
                    ColorContrast.contrastRatio(colors.ceilingMarkerColor, colors.badgeAccent) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun severityBadgeAndOverlayArcColorsMeetWcagAaAcrossAll64PalettesAndAllTiers() {
        assertEquals(64, Palettes.ALL.size)
        val darkBackdrop = Color(red = 0f, green = 0f, blue = 0f, alpha = 1f)
        val brightBackdrop = Color(red = 1f, green = 1f, blue = 1f, alpha = 1f)
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette)
            val lpColors = buildLinkpointExtraColors(palette)
            val hostSurfaces = listOf(
                "surfaceContainer" to scheme.surfaceContainer,
                "surfaceContainerLow" to scheme.surfaceContainerLow,
                "surface" to scheme.surface,
            )
            val pillFill = scheme.surfaceContainer.copy(alpha = NAMEPLATE_PILL_ALPHA)
            val pillOverBlack = ColorContrast.compositeOver(pillFill, darkBackdrop)
            val pillOverWhite = ColorContrast.compositeOver(pillFill, brightBackdrop)

            for (severity in AvatarComplexitySeverity.entries) {
                for ((surfaceName, hostSurface) in hostSurfaces) {
                    val tag = "${palette.key} [$surfaceName, $severity]"
                    val badgeColors = resolveAvatarComplexitySeverityColors(
                        colorScheme = scheme,
                        lpColors = lpColors,
                        severity = severity,
                        containerSurface = hostSurface,
                    )
                    val textRatio = ColorContrast.contrastRatio(badgeColors.badgeTextColor, badgeColors.effectiveBadgeBackground)
                    assertTrue(
                        "$tag severity badge text contrast was $textRatio (< ${ColorContrast.WCAG_AA_TEXT})",
                        textRatio >= ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderSurfaceRatio = ColorContrast.contrastRatio(badgeColors.badgeBorderColor, hostSurface)
                    assertTrue(
                        "$tag severity badge border vs $surfaceName was $borderSurfaceRatio (< ${ColorContrast.WCAG_AA_CHROME})",
                        borderSurfaceRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                    val borderInnerRatio = ColorContrast.contrastRatio(badgeColors.badgeBorderColor, badgeColors.effectiveBadgeBackground)
                    assertTrue(
                        "$tag severity badge border vs bg was $borderInnerRatio (< ${ColorContrast.WCAG_AA_CHROME})",
                        borderInnerRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }

                val overlayTag = "${palette.key} [overlay, $severity]"
                val overlayColors = resolveOverlayArcBadgeColors(
                    colorScheme = scheme,
                    lpColors = lpColors,
                    severity = severity,
                    pillFill = pillFill,
                )
                val bgOverBlack = ColorContrast.compositeOver(overlayColors.badgeContainerColor, pillOverBlack)
                val bgOverWhite = ColorContrast.compositeOver(overlayColors.badgeContainerColor, pillOverWhite)
                val overlayTextBlack = ColorContrast.contrastRatio(overlayColors.badgeTextColor, bgOverBlack)
                val overlayTextWhite = ColorContrast.contrastRatio(overlayColors.badgeTextColor, bgOverWhite)
                assertTrue(
                    "$overlayTag overlay ARC text vs dark backdrop was $overlayTextBlack (< ${ColorContrast.WCAG_AA_TEXT})",
                    overlayTextBlack >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$overlayTag overlay ARC text vs bright backdrop was $overlayTextWhite (< ${ColorContrast.WCAG_AA_TEXT})",
                    overlayTextWhite >= ColorContrast.WCAG_AA_TEXT,
                )
                val overlayBorderBlack = ColorContrast.contrastRatio(overlayColors.badgeBorderColor, pillOverBlack)
                val overlayBorderWhite = ColorContrast.contrastRatio(overlayColors.badgeBorderColor, pillOverWhite)
                assertTrue(
                    "$overlayTag overlay ARC border vs dark backdrop was $overlayBorderBlack (< ${ColorContrast.WCAG_AA_CHROME})",
                    overlayBorderBlack >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$overlayTag overlay ARC border vs bright backdrop was $overlayBorderWhite (< ${ColorContrast.WCAG_AA_CHROME})",
                    overlayBorderWhite >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun formatCompactArcScoreFormatsSubThousandAndThousandsDeterministically() {
        assertEquals("0", formatCompactArcScore(0, java.util.Locale.US))
        assertEquals("850", formatCompactArcScore(850, java.util.Locale.US))
        assertEquals("1K", formatCompactArcScore(1_000, java.util.Locale.US))
        assertEquals("4.2K", formatCompactArcScore(4_200, java.util.Locale.US))
        assertEquals("142K", formatCompactArcScore(142_400, java.util.Locale.US))
        assertEquals("1.2M", formatCompactArcScore(1_200_000, java.util.Locale.US))
    }

    @Test
    fun brutalistComplexityResolversEmitOpaqueFillsAndMeetWcagAaAcrossAll64Palettes() {
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette)
            val lpColors = buildLinkpointExtraColors(palette)
            for (isAboveLimit in listOf(false, true)) {
                val colors = resolveAvatarComplexityColors(
                    colorScheme = scheme,
                    isAboveLimit = isAboveLimit,
                    containerSurface = scheme.surfaceContainer,
                    brutalist = true,
                )
                assertEquals(
                    "${palette.key} (isAboveLimit=$isAboveLimit) Brutalist badgeContainerColor must be opaque",
                    1f,
                    colors.badgeContainerColor.alpha,
                    0.0001f,
                )
                assertEquals(
                    "${palette.key} (isAboveLimit=$isAboveLimit) Brutalist badgeBorderColor must be opaque",
                    1f,
                    colors.badgeBorderColor.alpha,
                    0.0001f,
                )
                assertTrue(
                    "${palette.key} (isAboveLimit=$isAboveLimit) Brutalist text contrast must meet 4.5:1",
                    ColorContrast.contrastRatio(colors.badgeTextColor, colors.badgeContainerColor) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "${palette.key} (isAboveLimit=$isAboveLimit) Brutalist border contrast must meet 3.0:1",
                    ColorContrast.contrastRatio(colors.badgeBorderColor, scheme.surfaceContainer) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
            for (severity in AvatarComplexitySeverity.entries) {
                val severityColors = resolveAvatarComplexitySeverityColors(
                    colorScheme = scheme,
                    lpColors = lpColors,
                    severity = severity,
                    containerSurface = scheme.surfaceContainerLow,
                    brutalist = true,
                )
                assertEquals(
                    "${palette.key} [$severity] Brutalist severity badgeContainerColor must be opaque",
                    1f,
                    severityColors.badgeContainerColor.alpha,
                    0.0001f,
                )
                assertEquals(
                    "${palette.key} [$severity] Brutalist severity badgeBorderColor must be opaque",
                    1f,
                    severityColors.badgeBorderColor.alpha,
                    0.0001f,
                )
                assertTrue(
                    "${palette.key} [$severity] Brutalist severity text contrast must meet 4.5:1",
                    ColorContrast.contrastRatio(severityColors.badgeTextColor, severityColors.badgeContainerColor) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "${palette.key} [$severity] Brutalist severity border contrast must meet 3.0:1",
                    ColorContrast.contrastRatio(severityColors.badgeBorderColor, scheme.surfaceContainerLow) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }
}
