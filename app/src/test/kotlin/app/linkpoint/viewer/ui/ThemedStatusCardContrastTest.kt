package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.StatusCardColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM palette contrast verification for [AccessibleControlsDefaults.resolveStatusCardColors]
 * and every migrated status card / pill configuration across all 128 canonical palette modes
 * (64 palettes × standard and void modes).
 */
class ThemedStatusCardContrastTest {

    private data class CardScenario(
        val name: String,
        val tone: StatusBadgeTone,
        val blendFraction: Float?,
        val titleAccentSelector: (primary: Color, secondary: Color) -> Color? = { _, _ -> null },
    )

    private val migratedScenarios = listOf(
        CardScenario(
            name = "preflight_healthy_banner",
            tone = StatusBadgeTone.POSITIVE,
            blendFraction = 0.14f,
        ),
        CardScenario(
            name = "preflight_error_banner",
            tone = StatusBadgeTone.ERROR,
            blendFraction = 0.14f,
        ),
        CardScenario(
            name = "pipeline_step_pill_done",
            tone = StatusBadgeTone.POSITIVE,
            blendFraction = 0.14f,
        ),
        CardScenario(
            name = "pipeline_step_pill_active",
            tone = StatusBadgeTone.PRIMARY,
            blendFraction = 0.14f,
        ),
        CardScenario(
            name = "upload_receipts_card_primary_header",
            tone = StatusBadgeTone.POSITIVE,
            blendFraction = 0.12f,
            titleAccentSelector = { primary, _ -> primary },
        ),
        CardScenario(
            name = "upload_receipts_card_lcars_header",
            tone = StatusBadgeTone.POSITIVE,
            blendFraction = 0.12f,
            titleAccentSelector = { _, secondary -> secondary },
        ),
        CardScenario(
            name = "inline_warning_and_reconnecting_banner",
            tone = StatusBadgeTone.WARNING,
            blendFraction = 0.14f,
        ),
        CardScenario(
            name = "theme_studio_contrast_warning",
            tone = StatusBadgeTone.WARNING,
            blendFraction = 0.12f,
        ),
        CardScenario(
            name = "upload_grid_capability_pill_ready",
            tone = StatusBadgeTone.POSITIVE,
            blendFraction = 0.14f,
        ),
        CardScenario(
            name = "upload_grid_capability_pill_offline",
            tone = StatusBadgeTone.NEUTRAL,
            blendFraction = null,
        ),
    )

    private fun collectContrastFailures(
        tag: String,
        parentSurface: Color,
        colors: StatusCardColors,
        failures: MutableList<String>,
    ) {
        val primaryTextRatio = ColorContrast.contrastRatio(colors.primaryTextColor, colors.effectiveBackground)
        val titleAccentRatio = ColorContrast.contrastRatio(colors.titleAccentColor, colors.effectiveBackground)
        val secondaryTextRatio = ColorContrast.contrastRatio(colors.secondaryTextColor, colors.effectiveBackground)
        val iconRatio = ColorContrast.contrastRatio(colors.iconTint, colors.effectiveBackground)
        val borderParentRatio = ColorContrast.contrastRatio(colors.borderColor, parentSurface)
        val borderInnerRatio = ColorContrast.contrastRatio(colors.borderColor, colors.effectiveBackground)

        if (primaryTextRatio < ColorContrast.WCAG_AA_TEXT) {
            failures += "$tag primaryText=${"%.2f".format(primaryTextRatio)}:1 (< 4.50:1)"
        }
        if (titleAccentRatio < ColorContrast.WCAG_AA_TEXT) {
            failures += "$tag titleAccent=${"%.2f".format(titleAccentRatio)}:1 (< 4.50:1)"
        }
        if (secondaryTextRatio < ColorContrast.WCAG_AA_TEXT) {
            failures += "$tag secondaryText=${"%.2f".format(secondaryTextRatio)}:1 (< 4.50:1)"
        }
        if (iconRatio < ColorContrast.WCAG_AA_CHROME) {
            failures += "$tag icon=${"%.2f".format(iconRatio)}:1 (< 3.00:1)"
        }
        if (borderParentRatio < ColorContrast.WCAG_AA_CHROME) {
            failures += "$tag borderVsParent=${"%.2f".format(borderParentRatio)}:1 (< 3.00:1)"
        }
        if (borderInnerRatio < ColorContrast.WCAG_AA_CHROME) {
            failures += "$tag borderVsInner=${"%.2f".format(borderInnerRatio)}:1 (< 3.00:1)"
        }
    }

    @Test
    fun allMigratedStatusCardAndPillColorRolesPassWcagAaAcrossAll128CanonicalModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "std" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val ok = Color(palette.c.getValue("ok"))
            val warn = Color(palette.c.getValue("warn"))
            for ((modeName, layout) in modes) {
                val scheme = buildLinkpointColorScheme(palette, layout)
                val parentSurfaces = listOf(
                    "surface" to scheme.surface,
                    "surfaceContainerLow" to scheme.surfaceContainerLow,
                    "surfaceContainer" to scheme.surfaceContainer,
                    "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                )
                for ((surfaceName, parentSurface) in parentSurfaces) {
                    for (scenario in migratedScenarios) {
                        val colors = AccessibleControlsDefaults.resolveStatusCardColors(
                            tone = scenario.tone,
                            parentSurface = parentSurface,
                            surfaceVariant = scheme.surfaceVariant,
                            onSurface = scheme.onSurface,
                            onSurfaceVariant = scheme.onSurfaceVariant,
                            primary = scheme.primary,
                            error = scheme.error,
                            ok = ok,
                            warn = warn,
                            outlineVariant = scheme.outlineVariant,
                            blendFraction = scenario.blendFraction,
                            rawTitleAccent = scenario.titleAccentSelector(scheme.primary, scheme.secondary),
                        )
                        collectContrastFailures(
                            tag = "${palette.key}+$modeName/$surfaceName/${scenario.name}",
                            parentSurface = parentSurface,
                            colors = colors,
                            failures = failures,
                        )
                    }
                }
            }
        }

        assertTrue(
            "Expected 0 WCAG 2.1 AA contrast failures across 128 canonical modes × 4 parent surfaces, " +
                "got ${failures.size}:\n${failures.take(25).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun allStatusCardTonesPassWcagAaAcrossAll128CanonicalModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "std" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val blendFractions = listOf<Float?>(null, 0.12f, 0.14f, 0.16f)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val ok = Color(palette.c.getValue("ok"))
            val warn = Color(palette.c.getValue("warn"))
            for ((modeName, layout) in modes) {
                val scheme = buildLinkpointColorScheme(palette, layout)
                for (tone in StatusBadgeTone.entries) {
                    for (blend in blendFractions) {
                        val colors = AccessibleControlsDefaults.resolveStatusCardColors(
                            tone = tone,
                            parentSurface = scheme.surfaceContainerHigh,
                            surfaceVariant = scheme.surfaceVariant,
                            onSurface = scheme.onSurface,
                            onSurfaceVariant = scheme.onSurfaceVariant,
                            primary = scheme.primary,
                            error = scheme.error,
                            ok = ok,
                            warn = warn,
                            outlineVariant = scheme.outlineVariant,
                            blendFraction = blend,
                        )
                        collectContrastFailures(
                            tag = "${palette.key}+$modeName/tone=$tone/blend=$blend",
                            parentSurface = scheme.surfaceContainerHigh,
                            colors = colors,
                            failures = failures,
                        )
                    }
                }
            }
        }

        assertTrue(
            "Expected 0 WCAG 2.1 AA contrast failures across all tones and 128 modes, " +
                "got ${failures.size}:\n${failures.take(25).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
