package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM 64-palette contrast contract tests for [resolveTintedSurfaceText] and all seven
 * migrated badge, chip, feedback-icon, and opaque-label configurations across AA (`4.5:1` text /
 * `3.0:1` chrome) and High-Contrast (`7.0:1` text / `4.5:1` chrome) modes.
 */
class TintedSurfaceTextContrastTest {

    private fun assertMinContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.compositedContrastRatio(fg, bg)
        assertTrue(
            "$label: contrast %.2f:1 < required %.1f:1 (fg=%s, bg=%s)".format(ratio, minRatio, fg, bg),
            ratio >= minRatio - 0.01,
        )
    }

    @Test
    fun resolveTintedSurfaceTextMeetsAaAndHighContrastFloorsAcrossAll64PalettesForMaterialOkAndExtremeSwatches() {
        val extremeSwatches = listOf(
            "swatch_black" to Color(0xFF000000),
            "swatch_white" to Color(0xFFFFFFFF),
            "swatch_mid_gray" to Color(0xFF808080),
        )
        val alphas = listOf(0.14f, 0.15f, 0.16f, 0.24f)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, cs)
                val backdrops = listOf(cs.surface, cs.surfaceContainerLow, cs.surfaceContainerHigh)

                val semanticTints = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "error" to cs.error,
                    "onSurfaceVariant" to cs.onSurfaceVariant,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                )

                for ((toneName, tint) in semanticTints + extremeSwatches) {
                    val isUserSwatch = toneName.startsWith("swatch_")
                    val preferredFg = if (isUserSwatch) cs.onSurface else tint
                    val preferredSecondaryFg = if (isUserSwatch) cs.onSurfaceVariant else tint

                    for (alpha in alphas) {
                        val resolved = cs.resolveTintedSurfaceText(
                            tintColor = tint,
                            tintAlpha = alpha,
                            preferredContentColor = preferredFg,
                            preferredSecondaryContentColor = preferredSecondaryFg,
                            preferredBorderColor = tint,
                            highContrast = highContrast,
                        )
                        val tag = "${palette.key}[hc=$highContrast]/$toneName@${"%.2f".format(alpha)}"
                        assertEquals("$tag: contentColor must be opaque", 1.0f, resolved.contentColor.alpha, 0.0001f)
                        assertEquals("$tag: secondaryContentColor must be opaque", 1.0f, resolved.secondaryContentColor.alpha, 0.0001f)
                        val borderColor = assertNotNull("$tag: borderColor must be non-null", resolved.borderColor)
                            .let { resolved.borderColor!! }
                        assertEquals("$tag: borderColor must be opaque", 1.0f, borderColor.alpha, 0.0001f)

                        for (bg in backdrops) {
                            val composited = ColorContrast.compositeOver(resolved.containerColor, bg)
                            assertMinContrast("$tag contentColor", resolved.contentColor, composited, textFloor)
                            assertMinContrast("$tag secondaryContentColor", resolved.secondaryContentColor, composited, textFloor)
                            assertMinContrast("$tag borderColor", borderColor, composited, chromeFloor)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun migratedBadgeAndChipSitesMeetContrastFloorsAcrossAll64Palettes() {
        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, cs)
                val backdrops = listOf(cs.surface, cs.surfaceContainerLow, cs.surfaceContainerHigh)

                // 1. BomLayerCards (0.16f over surfaceContainerLow / surfaceContainerHigh)
                for (accent in listOf(cs.primary, cs.secondary, cs.tertiary)) {
                    val bom = cs.resolveTintedSurfaceText(
                        tintColor = accent,
                        tintAlpha = 0.16f,
                        highContrast = highContrast,
                    )
                    for (bg in backdrops) {
                        assertMinContrast(
                            "${palette.key}[hc=$highContrast]/BomLayerCards",
                            bom.contentColor,
                            ColorContrast.compositeOver(bom.containerColor, bg),
                            textFloor,
                        )
                    }
                }

                // 2. AssetUploadPreviewCards (0.14f + border across neutral, primary, ok, error)
                for (tint in listOf(cs.onSurfaceVariant, cs.primary, extra.ok, cs.error)) {
                    val upload = cs.resolveTintedSurfaceText(
                        tintColor = tint,
                        tintAlpha = 0.14f,
                        preferredBorderColor = tint,
                        highContrast = highContrast,
                    )
                    val border = upload.borderColor!!
                    for (bg in backdrops) {
                        val composited = ColorContrast.compositeOver(upload.containerColor, bg)
                        assertMinContrast("${palette.key}[hc=$highContrast]/AssetUploadPreviewCards", upload.contentColor, composited, textFloor)
                        assertMinContrast("${palette.key}[hc=$highContrast]/AssetUploadPreviewCards border", border, composited, chromeFloor)
                    }
                }

                // 3. InventoryHygieneSheet (0.15f secondary lock badges)
                val hygiene = cs.resolveTintedSurfaceText(
                    tintColor = cs.secondary,
                    tintAlpha = 0.15f,
                    highContrast = highContrast,
                )
                for (bg in backdrops) {
                    assertMinContrast(
                        "${palette.key}[hc=$highContrast]/InventoryHygieneSheet",
                        hygiene.contentColor,
                        ColorContrast.compositeOver(hygiene.containerColor, bg),
                        textFloor,
                    )
                }

                // 4. ContactSetBadge (0.16f) & ContactSetFilterBar (0.24f + secondary muted icon + border)
                for (swatch in listOf(Color(0xFF000000), Color(0xFFFFFFFF), Color(0xFF808080), Color(0xFF00FF00), Color(0xFFFF00FF))) {
                    val badge = cs.resolveTintedSurfaceText(
                        tintColor = swatch,
                        tintAlpha = 0.16f,
                        preferredContentColor = cs.onSurface,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                    val filter = cs.resolveTintedSurfaceText(
                        tintColor = swatch,
                        tintAlpha = 0.24f,
                        preferredContentColor = cs.onSurface,
                        preferredSecondaryContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                    for (bg in backdrops) {
                        val badgeComp = ColorContrast.compositeOver(badge.containerColor, bg)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetBadge", badge.contentColor, badgeComp, textFloor)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetBadge border", badge.borderColor!!, badgeComp, chromeFloor)

                        val filterComp = ColorContrast.compositeOver(filter.containerColor, bg)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetFilterBar label", filter.contentColor, filterComp, textFloor)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetFilterBar icon", filter.secondaryContentColor, filterComp, textFloor)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetFilterBar border", filter.borderColor!!, filterComp, chromeFloor)
                    }
                }

                // 5. WorldGesturesSoundboardUi opaque tile pairs
                for ((container, content) in listOf(
                    cs.surfaceContainerHigh to cs.onSurface,
                    cs.primaryContainer to cs.onPrimaryContainer,
                    cs.secondaryContainer to cs.onSecondaryContainer,
                    cs.tertiaryContainer to cs.onTertiaryContainer,
                    cs.errorContainer to cs.onErrorContainer,
                )) {
                    assertMinContrast(
                        "${palette.key}[hc=$highContrast]/WorldGesturesSoundboardUi",
                        content,
                        container,
                        textFloor,
                    )
                }
            }
        }
    }
}
