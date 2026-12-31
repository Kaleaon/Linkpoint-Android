package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveSkeuomorphRadioRingBorderColor
import app.linkpoint.viewer.ui.components.resolveSkeuomorphSwitchThumbBorderColor
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerColors
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.resolveBuildStudioStatusBannerColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 128-mode (64 canonical palettes from `canonical-tokens.json` × standard & OLED void)
 * WCAG 2.1 SC 1.4.11 (`>= 3.0:1`) border contrast guardrail for:
 * - `ResolvedLook.resolveInteractiveBorderColor` / `borderStroke` with `extraBackgrounds` & `clampOpaque`
 * - `resolveThemedSurfaceStyle` (default, subtle-tinted, and semantic container fills)
 * - `resolveThemedBorderSpec` (`Modifier.themedBorder` with `containerColor`)
 * - `ThemedInlineStatusBanner` (all 5 tones)
 * - `BuildStudioStatusBanner` (error & success)
 * - `AltMonitorSheet` (`InstantMessageInboxCard` states)
 * - `SkinNativeControls` (`SKEUOMORPH_PILL` switch thumb & `SKEUOMORPH_WELL` radio ring)
 */
class ContainerAwareBorderClampingContrastTest {

    private val auditedModes = listOf(
        "standard" to LayoutPacks.DEFAULT,
        "void" to LayoutPacks.LCARS,
    )

    @Test
    fun resolveThemedSurfaceStyleClampsTranslucentAndOpaqueBordersAcrossAll128Modes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in auditedModes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val tag = "${palette.key}+$modeName"

                val containerCases = listOf(
                    "default" to null,
                    "subtlePrimary" to cs.subtleContainerTint(ContainerTone.PRIMARY),
                    "subtleError" to cs.subtleContainerTint(ContainerTone.ERROR),
                    "primaryContainer" to cs.primaryContainer,
                    "errorContainer" to cs.errorContainer,
                    "secondaryContainer" to cs.secondaryContainer,
                    "tertiaryContainer" to cs.tertiaryContainer,
                )

                val borderCandidates = listOf(
                    "opaquePrimary" to cs.primary,
                    "lowAlphaPrimary" to cs.primary.copy(alpha = 0.25f),
                    "opaqueError" to cs.error,
                    "lowAlphaError" to cs.error.copy(alpha = 0.25f),
                    "opaqueSecondary" to cs.secondary,
                    "lowAlphaWarn" to lp.warn.copy(alpha = 0.5f),
                    "lowAlphaOk" to lp.ok.copy(alpha = 0.5f),
                )

                for ((containerName, container) in containerCases) {
                    for ((borderName, requestedBorder) in borderCandidates) {
                        val viaBorderColor = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = container,
                            borderColor = requestedBorder,
                            allowRuleBorderRouting = false,
                        )
                        val resolvedColor = (viaBorderColor.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag/$containerName/$borderName borderColor should produce SolidColor", resolvedColor)
                        val contrastBg = when {
                            viaBorderColor.containerColor == Color.Transparent -> cs.surface
                            viaBorderColor.containerColor.alpha < 1f -> viaBorderColor.containerColor.compositeOver(cs.surface)
                            else -> viaBorderColor.containerColor
                        }
                        val ratio = ColorContrast.compositedContrastRatio(resolvedColor!!, contrastBg)
                        if (ratio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag/$containerName/$borderName (borderColor): ${"%.2f".format(ratio)}:1 < 3.0:1"
                        }

                        val viaBorderStroke = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = container,
                            border = BorderStroke(1.dp, requestedBorder),
                            allowRuleBorderRouting = false,
                        )
                        val strokeColor = (viaBorderStroke.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag/$containerName/$borderName border should produce SolidColor", strokeColor)
                        val strokeRatio = ColorContrast.compositedContrastRatio(strokeColor!!, contrastBg)
                        if (strokeRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag/$containerName/$borderName (border): ${"%.2f".format(strokeRatio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "resolveThemedSurfaceStyle failed 3.0:1 border contrast across 128 modes:\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun themedInlineStatusBannerAndBuildStudioBannerAndAltMonitorMeetContrastAcrossAll128Modes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in auditedModes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val tag = "${palette.key}+$modeName"

                // 1. ThemedInlineStatusBanner (all 5 tones)
                for (tone in StatusBadgeTone.entries) {
                    val bannerColors = resolveThemedInlineStatusBannerColors(tone = tone, cs = cs, lp = lp)
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = bannerColors.containerColor,
                        borderColor = bannerColors.borderColor,
                        allowRuleBorderRouting = false,
                    )
                    val resolvedBorder = (style.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag ThemedInlineStatusBanner($tone) should resolve a SolidColor border", resolvedBorder)
                    val bg = if (bannerColors.containerColor.alpha < 1f) {
                        bannerColors.containerColor.compositeOver(cs.surface)
                    } else {
                        bannerColors.containerColor
                    }
                    val ratio = ColorContrast.compositedContrastRatio(resolvedBorder!!, bg)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag ThemedInlineStatusBanner($tone): ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                // 2. BuildStudioStatusBanner (error & success)
                for (isError in listOf(true, false)) {
                    val bannerColors = resolveBuildStudioStatusBannerColors(isError = isError, cs = cs)
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = bannerColors.containerColor,
                        borderColor = bannerColors.borderColor,
                        allowRuleBorderRouting = false,
                    )
                    val resolvedBorder = (style.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag BuildStudioStatusBanner(isError=$isError) should resolve a SolidColor border", resolvedBorder)
                    val ratio = ColorContrast.compositedContrastRatio(resolvedBorder!!, bannerColors.containerColor)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag BuildStudioStatusBanner(isError=$isError): ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                // 3. AltMonitorSheet InstantMessageInboxCard (outgoing, selected, default)
                val altMonitorStates = listOf(
                    "outgoing" to (cs.subtleContainerTint(ContainerTone.PRIMARY) to cs.primary),
                    "selected" to (cs.surfaceContainerHigh to cs.primary),
                    "default" to (cs.surfaceContainer to cs.outlineVariant),
                )
                for ((stateName, pair) in altMonitorStates) {
                    val (containerColor, requestedBorder) = pair
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = containerColor,
                        border = look.borderStroke(color = requestedBorder, width = layout.borderWidth),
                        allowRuleBorderRouting = false,
                    )
                    val resolvedBorder = (style.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag AltMonitorSheet($stateName) should resolve a SolidColor border", resolvedBorder)
                    val bg = if (containerColor.alpha < 1f) {
                        containerColor.compositeOver(cs.surface)
                    } else {
                        containerColor
                    }
                    val ratio = ColorContrast.compositedContrastRatio(resolvedBorder!!, bg)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag AltMonitorSheet($stateName): ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }
            }
        }

        assertTrue(
            "Banner / AltMonitorSheet border contrast failed across 128 modes:\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun skinNativeControlsAndThemedBorderSpecMeetContrastAcrossAll128Modes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in auditedModes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val tag = "${palette.key}+$modeName"

                // 1. SkinNativeControls: SKEUOMORPH_PILL switch thumb border over surfaceContainerHigh
                val thumbBorder = resolveSkeuomorphSwitchThumbBorderColor(
                    look = look,
                    containerColor = cs.surfaceContainerHigh,
                )
                val thumbRatio = ColorContrast.compositedContrastRatio(thumbBorder, cs.surfaceContainerHigh)
                if (thumbRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "$tag SkinNativeControls switch thumb: ${"%.2f".format(thumbRatio)}:1 < 3.0:1"
                }

                // 2. SkinNativeControls: SKEUOMORPH_WELL radio ring border over surfaceContainerLowest
                for (selected in listOf(false, true)) {
                    val radioBorder = resolveSkeuomorphRadioRingBorderColor(
                        look = look,
                        selected = selected,
                        containerColor = cs.surfaceContainerLowest,
                    )
                    val radioRatio = ColorContrast.compositedContrastRatio(radioBorder, cs.surfaceContainerLowest)
                    if (radioRatio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag SkinNativeControls radio(selected=$selected): ${"%.2f".format(radioRatio)}:1 < 3.0:1"
                    }
                }

                // 3. Modifier.themedBorder / resolveThemedBorderSpec with tinted containerColor
                val spec = resolveThemedBorderSpec(
                    look = look,
                    color = cs.primary,
                    containerColor = cs.primaryContainer,
                )
                val specRatio = ColorContrast.compositedContrastRatio(spec.color, cs.primaryContainer)
                if (specRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "$tag resolveThemedBorderSpec(primary on primaryContainer): ${"%.2f".format(specRatio)}:1 < 3.0:1"
                }

                // 4. ResolvedLook.resolveInteractiveBorderColor with extraBackgrounds
                val multiBgResolved = look.resolveInteractiveBorderColor(
                    color = cs.error.copy(alpha = 0.4f),
                    extraBackgrounds = listOf(cs.errorContainer, cs.surfaceContainerHigh),
                    clampOpaque = true,
                )
                val errRatio = ColorContrast.compositedContrastRatio(multiBgResolved, cs.errorContainer)
                if (errRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "$tag resolveInteractiveBorderColor(extraBackgrounds errorContainer): ${"%.2f".format(errRatio)}:1 < 3.0:1"
                }
            }
        }

        assertTrue(
            "SkinNativeControls / themedBorder contrast failed across 128 modes:\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
