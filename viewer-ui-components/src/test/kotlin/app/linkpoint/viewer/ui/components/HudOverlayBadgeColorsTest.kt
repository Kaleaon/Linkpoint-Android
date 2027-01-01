package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contract test for [resolveHudOverlayBadgeColors] covering standard
 * Frutiger Aero wet-glass mode, glass-disabled opaque fallback, and High Contrast mode.
 */
class HudOverlayBadgeColorsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun all64PalettesMeetWcagAaUnderAeroGlossAndHighContrastFloors() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val look = LookResolver.resolve(aeroPack, cs, extra, highContrast = false)
            val highlight = ColorContrast.specularHighlightFor(cs, extra)

            val promptPill = resolveHudOverlayBadgeColors(
                look = look,
                colorScheme = cs,
                extra = extra,
                preferredContentColor = cs.onSurface,
                preferredBorderColor = cs.outlineVariant,
            )
            val standardCases = listOf(
                Triple(
                    "dofPointBBadge",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = cs.outlineVariant,
                    ),
                ),
                Triple(
                    "dofDistanceBadge",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = extra.warn,
                        preferredBorderColor = extra.warn,
                    ),
                ),
                Triple(
                    "dofTrackingChipActive",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = extra.warn,
                        preferredBorderColor = extra.warn,
                        containerTint = extra.warn,
                        containerTintAlpha = 0.22f,
                    ),
                ),
                Triple(
                    "dofTrackingChipInactive",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = cs.outlineVariant,
                    ),
                ),
                Triple("dofPromptPill", ThemedSurfaceRole.VIEWPORT_OVERLAY, promptPill),
                Triple(
                    "dofDoneButtonNested",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurface,
                        preferredBorderColor = cs.outlineVariant,
                        containerTint = cs.onSurface,
                        containerTintAlpha = 0.14f,
                        parentContainerColor = promptPill.containerColor,
                    ),
                ),
                Triple(
                    "loupeZoomBadge",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.primary,
                    ),
                ),
                Triple(
                    "loupeActionPill",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurface,
                    ),
                ),
                Triple(
                    "macroStripEmptyHint",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurfaceVariant,
                    ),
                ),
            )

            for ((name, role, colors) in standardCases) {
                val tag = "${palette.key}[std,$name]"
                if (colors.containerColor.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                    failures += "$tag container alpha ${colors.containerColor.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                }
                val (_, policy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = role,
                    shape = look.badgeShape,
                    containerColor = colors.containerColor,
                    contentColor = colors.contentColor,
                    borderColor = colors.borderColor,
                )
                if (!policy.useShaderBackdrop) {
                    failures += "$tag must preserve Aero wet-glass shader backdrop"
                }

                val overBlack = ColorContrast.compositeOver(colors.containerColor, Color.Black)
                val overWhite = ColorContrast.compositeOver(colors.containerColor, Color.White)
                val opaqueBase = colors.containerColor.copy(alpha = 1f)
                val backdrops = buildList {
                    add("overBlack" to overBlack)
                    add("overWhite" to overWhite)
                    add("opaqueBase" to opaqueBase)
                    add("glossedBlack" to ColorContrast.aeroGlossCompositedSurface(overBlack, highlight))
                    add("glossedWhite" to ColorContrast.aeroGlossCompositedSurface(overWhite, highlight))
                    add("glossedOpaque" to ColorContrast.aeroGlossCompositedSurface(opaqueBase, highlight))
                    if (name == "dofDoneButtonNested") {
                        val parentBlack = ColorContrast.compositeOver(promptPill.containerColor, Color.Black)
                        val parentWhite = ColorContrast.compositeOver(promptPill.containerColor, Color.White)
                        val nestedBlack = ColorContrast.compositeOver(colors.containerColor, parentBlack)
                        val nestedWhite = ColorContrast.compositeOver(colors.containerColor, parentWhite)
                        add("nestedBlack" to nestedBlack)
                        add("nestedWhite" to nestedWhite)
                        add("nestedGlossedBlack" to ColorContrast.aeroGlossCompositedSurface(nestedBlack, highlight))
                        add("nestedGlossedWhite" to ColorContrast.aeroGlossCompositedSurface(nestedWhite, highlight))
                    }
                }
                for ((bgLabel, bg) in backdrops) {
                    val textRatio = ColorContrast.contrastRatio(colors.contentColor, bg)
                    if (textRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                        failures += "$tag text vs $bgLabel ${"%.2f".format(textRatio)}:1 < 4.5:1"
                    }
                }
                for ((bgLabel, bg) in listOf("overBlack" to overBlack, "overWhite" to overWhite)) {
                    val borderRatio = ColorContrast.compositedContrastRatio(colors.borderColor, bg)
                    if (borderRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "$tag border vs $bgLabel ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                    }
                }
            }

            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            assertEquals(
                "${palette.key} high-contrast must downgrade GLOSS to STANDARD",
                SurfaceTreatment.STANDARD,
                hcLook.surfaceTreatment,
            )

            val hcPromptPill = resolveHudOverlayBadgeColors(
                look = hcLook,
                colorScheme = hcCs,
                extra = hcExtra,
                preferredContentColor = hcCs.onSurface,
                preferredBorderColor = hcCs.outlineVariant,
            )
            val hcCases = listOf(
                Triple(
                    "dofTrackingChipActive",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcExtra.warn,
                        preferredBorderColor = hcExtra.warn,
                        containerTint = hcExtra.warn,
                        containerTintAlpha = 0.22f,
                    ),
                ),
                Triple(
                    "dofDoneButtonNested",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.onSurface,
                        preferredBorderColor = hcCs.outlineVariant,
                        containerTint = hcCs.onSurface,
                        containerTintAlpha = 0.14f,
                        parentContainerColor = hcPromptPill.containerColor,
                    ),
                ),
                Triple(
                    "loupeZoomBadge",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.primary,
                    ),
                ),
                Triple(
                    "macroStripEmptyHint",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.onSurfaceVariant,
                    ),
                ),
            )
            for ((name, role, colors) in hcCases) {
                val tag = "${palette.key}[hc,$name]"
                if (colors.containerColor.alpha < 1f - 0.0001f) {
                    failures += "$tag high-contrast container must be opaque (got alpha=${colors.containerColor.alpha})"
                }
                if (colors.borderColor.alpha < 1f - 0.0001f) {
                    failures += "$tag high-contrast border must be opaque (got alpha=${colors.borderColor.alpha})"
                }
                val (_, hcPolicy) = resolveThemedSurfacePolicy(
                    look = hcLook,
                    colorScheme = hcCs,
                    glassEnabled = true,
                    role = role,
                    shape = hcLook.badgeShape,
                    containerColor = colors.containerColor,
                    contentColor = colors.contentColor,
                    borderColor = colors.borderColor,
                )
                if (hcPolicy.useShaderBackdrop) {
                    failures += "$tag high-contrast must disable shader backdrop gloss"
                }
                if ((hcPolicy.surfaceBorder?.width ?: 0.dp) < 2.dp) {
                    failures += "$tag high-contrast must keep solid >= 2.dp border"
                }
                val opaqueBg = colors.containerColor.copy(alpha = 1f)
                val textRatio = ColorContrast.contrastRatio(colors.contentColor, opaqueBg)
                if (textRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                    failures += "$tag high-contrast text ${"%.2f".format(textRatio)}:1 < 7.0:1"
                }
                val borderRatio = ColorContrast.contrastRatio(colors.borderColor, opaqueBg)
                if (borderRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - epsilon) {
                    failures += "$tag high-contrast border ${"%.2f".format(borderRatio)}:1 < 4.5:1"
                }
            }
        }

        assertTrue(
            "HudOverlayBadgeColors 64-palette contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun terminalBadgesUpgradeDefaultAndNeutralBordersToPrimaryWhilePreservingSemanticsAndContrast() {
        assertEquals(64, Palettes.ALL.size)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = highContrast)
                val floor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                val tag = "${palette.key}/hc=$highContrast"

                val primaryBadge = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                    preferredBorderColor = cs.primary,
                )
                val defaultBadge = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                )
                val outlineVariantBadge = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                    preferredBorderColor = cs.outlineVariant,
                )
                val outlineBadge = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                    preferredBorderColor = cs.outline,
                )

                if (defaultBadge.borderColor != primaryBadge.borderColor) {
                    failures += "$tag default badge border must resolve to primary"
                }
                if (outlineVariantBadge.borderColor != primaryBadge.borderColor) {
                    failures += "$tag explicit outlineVariant badge border must resolve to primary"
                }
                if (outlineBadge.borderColor != primaryBadge.borderColor) {
                    failures += "$tag explicit outline badge border must resolve to primary"
                }

                val overBlack = ColorContrast.compositeOver(defaultBadge.containerColor, Color.Black)
                val overWhite = ColorContrast.compositeOver(defaultBadge.containerColor, Color.White)
                val blackRatio = ColorContrast.compositedContrastRatio(defaultBadge.borderColor, overBlack)
                val whiteRatio = ColorContrast.compositedContrastRatio(defaultBadge.borderColor, overWhite)
                if (blackRatio < floor - epsilon) {
                    failures += "$tag Terminal badge border vs black ${"%.2f".format(blackRatio)}:1 < $floor"
                }
                if (whiteRatio < floor - epsilon) {
                    failures += "$tag Terminal badge border vs white ${"%.2f".format(whiteRatio)}:1 < $floor"
                }
            }
        }

        assertTrue(
            "Terminal HudOverlayBadgeColors failures (${failures.size}):\n${failures.take(40).joinToString("\n")}",
            failures.isEmpty(),
        )

        val ink = Palettes.byKey("ink")
        val termCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, termCs, highContrast = false)
        val termLook = LookResolver.resolve(LayoutPacks.TERMINAL, termCs, termExtra, highContrast = false)
        val primaryBadge = resolveHudOverlayBadgeColors(look = termLook, colorScheme = termCs, extra = termExtra)
        val warnBadge = resolveHudOverlayBadgeColors(
            look = termLook,
            colorScheme = termCs,
            extra = termExtra,
            preferredContentColor = termExtra.warn,
            preferredBorderColor = termExtra.warn,
        )
        assertNotEquals(
            "Terminal badge with explicit warn border must preserve semantic hue",
            primaryBadge.borderColor,
            warnBadge.borderColor,
        )

        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.BRUTALIST)) {
            val cs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(ink, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            val defaultBadge = resolveHudOverlayBadgeColors(look = look, colorScheme = cs, extra = extra)
            val primaryExplicit = resolveHudOverlayBadgeColors(
                look = look,
                colorScheme = cs,
                extra = extra,
                preferredBorderColor = cs.primary,
            )
            assertNotEquals(
                "${pack.key} default badge border must stay neutral instead of upgrading to primary",
                primaryExplicit.borderColor,
                defaultBadge.borderColor,
            )
        }
    }
}
