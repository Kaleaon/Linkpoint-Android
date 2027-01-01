package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveEffectiveHostBackdropColor
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderColors
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderContainerColor
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerColors
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerForegroundColors
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contract and WCAG contrast tests for wireframe policy and fallback
 * contrast calibration in [app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner] and
 * [app.linkpoint.viewer.ui.components.ThemedAccordionSection].
 */
class ThemedInlineStatusBannerAndAccordionWireframeContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val wireframePacks = listOf(
        LayoutPacks.TERMINAL,
        LayoutPacks.BRUTALIST,
    )

    @Test
    fun terminalAndBrutalistErrorAndPrimaryBannersAndDangerAccordionsRenderOpaqueAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val epsilon = 0.01
        val contrastFailures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in wireframePacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"

                    assertTrue("$tag must enable usesWireframeChromePolicy", look.usesWireframeChromePolicy)

                    // Inline status banners: ERROR and PRIMARY must be opaque (alpha == 1.0f)
                    for (tone in listOf(StatusBadgeTone.ERROR, StatusBadgeTone.PRIMARY)) {
                        val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                            tone = tone,
                            look = look,
                            colorScheme = cs,
                            linkpointColors = extra,
                        )
                        val expectedContainer = cs.opaqueContainerColors(
                            if (tone == StatusBadgeTone.ERROR) ContainerTone.ERROR else ContainerTone.PRIMARY,
                        ).container
                        assertEquals(
                            "$tag/$tone inline banner must render opaque container fill",
                            1.0f,
                            surfaceStyle.containerColor.alpha,
                            0.0001f,
                        )
                        assertEquals(
                            "$tag/$tone inline banner container must match opaqueContainerColors",
                            expectedContainer,
                            surfaceStyle.containerColor,
                        )
                    }

                    // All five inline banner tones in Terminal and Brutalist must have opaque fills
                    for (tone in StatusBadgeTone.entries) {
                        val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                            tone = tone,
                            look = look,
                            colorScheme = cs,
                            linkpointColors = extra,
                        )
                        assertEquals(
                            "$tag/$tone inline banner must have alpha == 1.0f",
                            1.0f,
                            surfaceStyle.containerColor.alpha,
                            0.0001f,
                        )
                    }

                    // Danger accordion header must be opaque (alpha == 1.0f) and meet WCAG floors
                    val dangerHeaderBg = resolveThemedAccordionHeaderContainerColor(
                        look = look,
                        colorScheme = cs,
                        isDanger = true,
                        highContrast = highContrast,
                    )
                    assertEquals(
                        "$tag danger accordion header must render opaque error container",
                        1.0f,
                        dangerHeaderBg.alpha,
                        0.0001f,
                    )
                    assertEquals(
                        "$tag danger accordion header must match opaque ERROR container",
                        cs.opaqueContainerColors(ContainerTone.ERROR).container,
                        dangerHeaderBg,
                    )

                    val headerColors = resolveThemedAccordionHeaderColors(
                        look = look,
                        colorScheme = cs,
                        isDanger = true,
                        highContrast = highContrast,
                        specularHighlight = extra.specularHighlight,
                    )
                    val titleRatio = ColorContrast.contrastRatio(headerColors.titleColor, dangerHeaderBg)
                    val summaryRatio = ColorContrast.contrastRatio(headerColors.summaryColor, dangerHeaderBg)
                    val accentRatio = ColorContrast.contrastRatio(headerColors.accentTint, dangerHeaderBg)
                    val chevronRatio = ColorContrast.contrastRatio(headerColors.chevronTint, dangerHeaderBg)
                    if (titleRatio < look.textFloor - epsilon) {
                        contrastFailures += "$tag danger accordion title=${"%.2f".format(titleRatio)} < ${look.textFloor}"
                    }
                    if (summaryRatio < look.textFloor - epsilon) {
                        contrastFailures += "$tag danger accordion summary=${"%.2f".format(summaryRatio)} < ${look.textFloor}"
                    }
                    if (accentRatio < look.chromeFloor - epsilon) {
                        contrastFailures += "$tag danger accordion accent=${"%.2f".format(accentRatio)} < ${look.chromeFloor}"
                    }
                    if (chevronRatio < look.chromeFloor - epsilon) {
                        contrastFailures += "$tag danger accordion chevron=${"%.2f".format(chevronRatio)} < ${look.chromeFloor}"
                    }
                }
            }
        }

        assertTrue(
            "Wireframe danger accordion contrast failures (${contrastFailures.size}):\n${contrastFailures.take(20).joinToString("\n")}",
            contrastFailures.isEmpty(),
        )
    }

    @Test
    fun neutralInlineBannerBorderUsesPrimaryInTerminalAndOutlineVariantInBrutalistAndStandardPacks() {
        assertEquals(64, Palettes.ALL.size)
        val nonTonalStandardPacks = LayoutPacks.ALL.filter { pack ->
            pack != LayoutPacks.TERMINAL &&
                pack != LayoutPacks.BRUTALIST &&
                pack.look.card != CardStyle.TONAL
        }
        assertTrue("Expected non-tonal standard layout packs", nonTonalStandardPacks.isNotEmpty())

        for (palette in Palettes.ALL) {
            // Terminal: NEUTRAL border resolves to ColorScheme.primary
            val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
            val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, terminalCs)
            val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra, palette.effects)
            val terminalColors = resolveThemedInlineStatusBannerColors(
                tone = StatusBadgeTone.NEUTRAL,
                look = terminalLook,
                cs = terminalCs,
                lp = terminalExtra,
            )
            val terminalSurface = resolveThemedInlineStatusBannerSurfaceStyle(
                tone = StatusBadgeTone.NEUTRAL,
                look = terminalLook,
                colorScheme = terminalCs,
                linkpointColors = terminalExtra,
            )
            assertEquals(
                "${palette.key}/terminal NEUTRAL borderColor must resolve to primary",
                terminalCs.primary,
                terminalColors.borderColor,
            )
            assertEquals(
                "${palette.key}/terminal NEUTRAL surface borderColor must resolve to primary",
                terminalCs.primary,
                terminalSurface.borderColor,
            )

            // Brutalist: NEUTRAL border resolves to ColorScheme.outlineVariant
            val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistCs)
            val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra, palette.effects)
            val brutalistSurface = resolveThemedInlineStatusBannerSurfaceStyle(
                tone = StatusBadgeTone.NEUTRAL,
                look = brutalistLook,
                colorScheme = brutalistCs,
                linkpointColors = brutalistExtra,
            )
            assertEquals(
                "${palette.key}/brutalist NEUTRAL borderColor must resolve to outlineVariant",
                brutalistCs.outlineVariant,
                brutalistSurface.borderColor,
            )

            // Backward-compatible default-argument caller resolves to outlineVariant
            val defaultColors = resolveThemedInlineStatusBannerColors(
                tone = StatusBadgeTone.NEUTRAL,
                cs = terminalCs,
                lp = terminalExtra,
            )
            assertEquals(
                "${palette.key} default-arg NEUTRAL borderColor must remain outlineVariant",
                terminalCs.outlineVariant,
                defaultColors.borderColor,
            )
        }

        // Standard non-tonal packs resolve NEUTRAL border to outlineVariant (or primary only for TERMINAL_CRT)
        val samplePalette = Palettes.ALL.first()
        for (pack in nonTonalStandardPacks) {
            val cs = buildLinkpointColorScheme(samplePalette, pack)
            val extra = buildLinkpointExtraColors(samplePalette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra, samplePalette.effects)
            val surface = resolveThemedInlineStatusBannerSurfaceStyle(
                tone = StatusBadgeTone.NEUTRAL,
                look = look,
                colorScheme = cs,
                linkpointColors = extra,
            )
            assertEquals(
                "${pack.key} NEUTRAL borderColor must match wireframeInactiveBorderColor",
                look.wireframeInactiveBorderColor(cs),
                surface.borderColor,
            )
        }
    }

    @Test
    fun inlineStatusBannerForegroundWithoutHostBackdropMeetsWcagAndHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val epsilon = 0.01
        val auditedPacks = LayoutPacks.ALL.filter { pack ->
            LookResolver.surfaceTreatmentFor(pack) != SurfaceTreatment.FROSTED
        }
        assertTrue("Expected non-frosted layout packs", auditedPacks.isNotEmpty())
        assertTrue("Audited packs must include TERMINAL", LayoutPacks.TERMINAL in auditedPacks)
        assertTrue("Audited packs must include BRUTALIST", LayoutPacks.BRUTALIST in auditedPacks)
        assertTrue("Audited packs must include M3_EXPRESSIVE", LayoutPacks.M3_EXPRESSIVE in auditedPacks)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in auditedPacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val expectedTextFloor = if (highContrast) {
                        ColorContrast.WCAG_HIGH_CONTRAST_TEXT
                    } else {
                        ColorContrast.WCAG_AA_TEXT
                    }
                    val expectedChromeFloor = if (highContrast) {
                        ColorContrast.WCAG_HIGH_CONTRAST_CHROME
                    } else {
                        ColorContrast.WCAG_AA_CHROME
                    }

                    for (tone in StatusBadgeTone.entries) {
                        val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                            tone = tone,
                            look = look,
                            colorScheme = cs,
                            linkpointColors = extra,
                        )
                        val foreground = resolveThemedInlineStatusBannerForegroundColors(
                            tone = tone,
                            look = look,
                            colorScheme = cs,
                            linkpointColors = extra,
                            inFrostedHost = false,
                            containerColor = surfaceStyle.containerColor,
                            hostBackdropColor = null,
                        )
                        val isRuleOrQuiet = pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET
                        val normalizedContainer = resolveThemedSurfaceContainerColor(
                            look = look,
                            colorScheme = cs,
                            role = if (isRuleOrQuiet) ThemedSurfaceRole.CARD else ThemedSurfaceRole.TILE,
                            containerColor = surfaceStyle.containerColor,
                        )
                        val effectiveBg = resolveEffectiveHostBackdropColor(
                            containerColor = normalizedContainer,
                            parentBackdropColor = null,
                            fallbackSurface = cs.surface,
                        )

                        val textRatio = ColorContrast.contrastRatio(foreground.contentColor, effectiveBg)
                        val iconRatio = ColorContrast.contrastRatio(foreground.iconTint, effectiveBg)
                        if (textRatio < expectedTextFloor - epsilon) {
                            failures += "${palette.key}/${pack.key}/hc=$highContrast/$tone text=${"%.2f".format(textRatio)} < $expectedTextFloor"
                        }
                        if (iconRatio < expectedChromeFloor - epsilon) {
                            failures += "${palette.key}/${pack.key}/hc=$highContrast/$tone icon=${"%.2f".format(iconRatio)} < $expectedChromeFloor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Inline status banner null-backdrop contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
