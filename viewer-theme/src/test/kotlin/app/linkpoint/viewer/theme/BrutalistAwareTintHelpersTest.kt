package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrutalistAwareTintHelpersTest {

    private val defaultPalette = Palettes.ALL.first()
    private val brutalistLayout = LayoutPacks.ALL.first { layout ->
        val cs = buildLinkpointColorScheme(defaultPalette, layout, highContrast = false)
        val extra = buildLinkpointExtraColors(defaultPalette, layout, highContrast = false)
        LookResolver.resolve(layout, cs, extra).chromeProfile == ChromeProfile.BRUTALIST
    }
    private val standardLayout = LayoutPacks.ALL.first { layout ->
        val cs = buildLinkpointColorScheme(defaultPalette, layout, highContrast = false)
        val extra = buildLinkpointExtraColors(defaultPalette, layout, highContrast = false)
        LookResolver.resolve(layout, cs, extra).chromeProfile == ChromeProfile.STANDARD
    }

    @Test
    fun subtleContainerTintReturnsOpaqueContainerWhenBrutalistIsTrue() {
        val scheme = buildLinkpointColorScheme(defaultPalette, brutalistLayout, highContrast = false)
        for (tone in ContainerTone.entries) {
            val resolved = scheme.subtleContainerTint(tone = tone, alpha = 0.16f, highContrast = false, brutalist = true)
            assertEquals("Brutalist subtleContainerTint($tone) must be opaque", 1f, resolved.alpha, 0.0001f)
            assertEquals(scheme.opaqueContainerColors(tone).container, resolved)
        }
        val zeroAlpha = scheme.subtleContainerTint(tone = ContainerTone.PRIMARY, alpha = 0f, brutalist = true)
        assertEquals(0f, zeroAlpha.alpha, 0.0001f)
    }

    @Test
    fun subtleContainerTintPreservesTranslucentAlphaWhenNonBrutalist() {
        val scheme = buildLinkpointColorScheme(defaultPalette, standardLayout, highContrast = false)
        val resolved = scheme.subtleContainerTint(tone = ContainerTone.PRIMARY, alpha = 0.18f, highContrast = false, brutalist = false)
        assertTrue("Non-Brutalist subtleContainerTint must stay translucent", resolved.alpha <= MAX_SUBTLE_CONTAINER_TINT_ALPHA)
        assertTrue("Non-Brutalist subtleContainerTint must stay positive", resolved.alpha > 0f)
    }

    @Test
    fun brutalistAwareSurfaceTintReturnsOpaqueFillInBrutalistAndHighContrast() {
        val scheme = buildLinkpointColorScheme(defaultPalette, brutalistLayout, highContrast = false)
        val brutalistFill = scheme.brutalistAwareSurfaceTint(
            tint = scheme.primary,
            alpha = 0.14f,
            brutalist = true,
            highContrast = false,
        )
        assertEquals(1f, brutalistFill.alpha, 0.0001f)
        assertEquals(scheme.surfaceContainer.copy(alpha = 1f), brutalistFill)

        val customFallback = scheme.brutalistAwareSurfaceTint(
            tint = scheme.tertiary,
            alpha = 0.16f,
            brutalist = true,
            opaqueFallback = scheme.tertiaryContainer,
        )
        assertEquals(1f, customFallback.alpha, 0.0001f)
        assertEquals(scheme.tertiaryContainer.copy(alpha = 1f), customFallback)

        val highContrastFill = scheme.brutalistAwareSurfaceTint(
            tint = scheme.primary,
            alpha = 0.14f,
            brutalist = false,
            highContrast = true,
        )
        assertEquals(1f, highContrastFill.alpha, 0.0001f)
        assertEquals(scheme.surfaceContainer.copy(alpha = 1f), highContrastFill)
    }

    @Test
    fun brutalistAwareSurfaceTintPreservesTranslucencyInStandardLowContrast() {
        val scheme = buildLinkpointColorScheme(defaultPalette, standardLayout, highContrast = false)
        val standardFill = scheme.brutalistAwareSurfaceTint(
            tint = scheme.tertiary,
            alpha = 0.16f,
            brutalist = false,
            highContrast = false,
        )
        assertEquals(0.16f, standardFill.alpha, 0.005f)
        assertEquals(scheme.tertiary.copy(alpha = 0.16f), standardFill)
    }

    @Test
    fun brutalistAwareBorderColorReturnsSolidBorderInBrutalistAndHighContrast() {
        val scheme = buildLinkpointColorScheme(defaultPalette, brutalistLayout, highContrast = false)
        val brutalistBorder = scheme.brutalistAwareBorderColor(
            color = scheme.primary,
            alpha = 0.45f,
            brutalist = true,
            highContrast = false,
        )
        assertEquals(1f, brutalistBorder.alpha, 0.0001f)
        assertEquals(scheme.primary.copy(alpha = 1f), brutalistBorder)

        val fallbackBorder = scheme.brutalistAwareBorderColor(
            color = scheme.onSurface,
            alpha = 0.14f,
            brutalist = true,
            opaqueFallback = scheme.outlineVariant,
        )
        assertEquals(1f, fallbackBorder.alpha, 0.0001f)
        assertEquals(scheme.outlineVariant.copy(alpha = 1f), fallbackBorder)

        val transparentFallback = scheme.brutalistAwareBorderColor(
            color = scheme.primary,
            alpha = 0.45f,
            brutalist = true,
            opaqueFallback = Color.Transparent,
        )
        assertEquals(1f, transparentFallback.alpha, 0.0001f)
        assertEquals(scheme.outlineVariant.copy(alpha = 1f), transparentFallback)
    }

    @Test
    fun brutalistAwareBorderColorPreservesTranslucencyInStandardLowContrast() {
        val scheme = buildLinkpointColorScheme(defaultPalette, standardLayout, highContrast = false)
        val standardBorder = scheme.brutalistAwareBorderColor(
            color = scheme.primary,
            alpha = 0.45f,
            brutalist = false,
            highContrast = false,
        )
        assertEquals(0.45f, standardBorder.alpha, 0.005f)
        assertEquals(scheme.primary.copy(alpha = 0.45f), standardBorder)
    }

    @Test
    fun all64PalettesBrutalistAwareSurfaceTintMeetsContrastFloorsInStandardBrutalistAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            // 1. Standard mode (4.5:1 across surface, surfaceContainerHigh, surfaceContainerHighest)
            val stdScheme = buildLinkpointColorScheme(palette, standardLayout, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, standardLayout, highContrast = false)
            val stdBackdrops = listOf(
                "surface" to stdScheme.surface,
                "surfaceContainerHigh" to stdScheme.surfaceContainerHigh,
                "surfaceContainerHighest" to stdScheme.surfaceContainerHighest,
            )
            val stdAccents = listOf(
                "primary" to stdScheme.primary,
                "secondary" to stdScheme.secondary,
                "tertiary" to stdScheme.tertiary,
                "warn" to stdExtra.warn,
            )
            for ((tokenName, accent) in stdAccents) {
                val fill = stdScheme.brutalistAwareSurfaceTint(
                    tint = accent,
                    alpha = 0.16f,
                    brutalist = false,
                    highContrast = false,
                )
                for ((bgName, bg) in stdBackdrops) {
                    val composited = ColorContrast.compositeOver(fill, bg)
                    val fgRatio = ColorContrast.contrastRatio(accent, composited)
                    val onSurfaceRatio = ColorContrast.contrastRatio(stdScheme.onSurface, composited)
                    if (fgRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "${palette.key}/standard/$tokenName/$bgName fg=${"%.2f".format(fgRatio)} < 4.5 (alpha=${fill.alpha})"
                    }
                    if (onSurfaceRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "${palette.key}/standard/$tokenName/$bgName onSurface=${"%.2f".format(onSurfaceRatio)} < 4.5 (alpha=${fill.alpha})"
                    }
                }
            }

            // Standard mode inverted onPrimary over primary host backdrop
            val stdInvertedFill = stdScheme.brutalistAwareSurfaceTint(
                tint = stdScheme.onPrimary,
                alpha = 0.18f,
                brutalist = false,
                highContrast = false,
                opaqueFallback = stdScheme.primary,
                backdrops = listOf(stdScheme.primary),
            )
            val stdInvertedComposited = ColorContrast.compositeOver(stdInvertedFill, stdScheme.primary)
            val stdInvertedRatio = ColorContrast.contrastRatio(stdScheme.onPrimary, stdInvertedComposited)
            if (stdInvertedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                failures += "${palette.key}/standard/onPrimary/primary fg=${"%.2f".format(stdInvertedRatio)} < 4.5 (alpha=${stdInvertedFill.alpha})"
            }

            // 2. Brutalist mode (4.5:1 opaque fill)
            val brutalistScheme = buildLinkpointColorScheme(palette, brutalistLayout, highContrast = false)
            val brutalistExtra = buildLinkpointExtraColors(palette, brutalistLayout, highContrast = false)
            val brutalistCases = listOf(
                "primary" to brutalistScheme.primary,
                "secondary" to brutalistScheme.secondary,
                "tertiary" to brutalistScheme.tertiary,
                "warn" to brutalistExtra.warn,
                "onPrimary" to brutalistScheme.onPrimary,
            )
            for ((tokenName, accent) in brutalistCases) {
                val fill = brutalistScheme.brutalistAwareSurfaceTint(
                    tint = accent,
                    alpha = 0.18f,
                    brutalist = true,
                    highContrast = false,
                )
                if (fill.alpha != 1f) {
                    failures += "${palette.key}/brutalist/$tokenName alpha=${fill.alpha} != 1.0"
                }
                val ratio = ColorContrast.contrastRatio(accent, fill)
                if (ratio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "${palette.key}/brutalist/$tokenName fg=${"%.2f".format(ratio)} < 4.5"
                }
            }

            // 3. High Contrast mode (7.0:1 opaque fill)
            val hcScheme = buildLinkpointColorScheme(palette, standardLayout, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, standardLayout, highContrast = true)
            val hcCases = listOf(
                "primary" to hcScheme.primary,
                "secondary" to hcScheme.secondary,
                "tertiary" to hcScheme.tertiary,
                "warn" to hcExtra.warn,
                "onPrimary" to hcScheme.onPrimary,
            )
            for ((tokenName, accent) in hcCases) {
                val fill = hcScheme.brutalistAwareSurfaceTint(
                    tint = accent,
                    alpha = 0.18f,
                    brutalist = false,
                    highContrast = true,
                )
                if (fill.alpha != 1f) {
                    failures += "${palette.key}/highContrast/$tokenName alpha=${fill.alpha} != 1.0"
                }
                val ratio = ColorContrast.contrastRatio(accent, fill)
                if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - 0.01) {
                    failures += "${palette.key}/highContrast/$tokenName fg=${"%.2f".format(ratio)} < 7.0"
                }
            }
        }

        assertTrue(
            "Surface tint contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun brutalistAwareSurfaceTintPreservesNeutralSurfaceWashesAndHostBackdropFallback() {
        val scheme = buildLinkpointColorScheme(defaultPalette, standardLayout, highContrast = false)

        // Neutral surface tint (e.g. surfaceVariant) must remain translucent and keep onSurface legible
        val surfaceWash = scheme.brutalistAwareSurfaceTint(
            tint = scheme.surfaceVariant,
            alpha = 0.55f,
            brutalist = false,
            highContrast = false,
        )
        assertTrue("Neutral surfaceVariant wash should stay positive", surfaceWash.alpha > 0f)
        val composited = ColorContrast.compositeOver(surfaceWash, scheme.surface)
        assertTrue(
            "onSurface must stay >= 4.5:1 on surfaceVariant wash",
            ColorContrast.contrastRatio(scheme.onSurface, composited) >= ColorContrast.WCAG_AA_TEXT,
        )

        // Host backdrop takes priority when default surfaceContainer fails against onPrimary
        val hostFallback = scheme.brutalistAwareSurfaceTint(
            tint = scheme.onPrimary,
            alpha = 0.12f,
            brutalist = true,
            highContrast = false,
            backdrops = listOf(scheme.primary),
        )
        assertEquals(scheme.primary.copy(alpha = 1f), hostFallback)
    }

    @Test
    fun brutalistResolversEnforceOpaquePanelOverlayAndFloaterActionButtonAlphasAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            val brutalistScheme = buildLinkpointColorScheme(palette, brutalistLayout, highContrast = false)
            val brutalistExtra = buildLinkpointExtraColors(palette, brutalistLayout, highContrast = false)
            val brutalistLook = LookResolver.resolve(brutalistLayout, brutalistScheme, brutalistExtra, highContrast = false)
            assertEquals(
                "Brutalist panelSurface must be opaque for ${palette.key}",
                1f,
                brutalistLook.panelSurface.alpha,
                0.0001f,
            )
            assertEquals(
                "Brutalist viewportOverlaySurface must be opaque for ${palette.key}",
                1f,
                brutalistLook.viewportOverlaySurface.alpha,
                0.0001f,
            )
            for (isActive in listOf(true, false)) {
                val floaterChrome = LookResolver.resolveFloaterChrome(
                    layout = brutalistLayout,
                    colorScheme = brutalistScheme,
                    isActive = isActive,
                    isShaded = false,
                    highContrast = false,
                )
                assertEquals(
                    "Brutalist actionButtonAlpha must be 1.0f for ${palette.key} (active=$isActive)",
                    1f,
                    floaterChrome.actionButtonAlpha,
                    0.0001f,
                )
            }
        }

        // Non-Brutalist standard pack preserves its translucent surface alphas when highContrast is false
        val stdScheme = buildLinkpointColorScheme(defaultPalette, standardLayout, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(defaultPalette, standardLayout, highContrast = false)
        val stdLook = LookResolver.resolve(standardLayout, stdScheme, stdExtra, highContrast = false)
        assertTrue(
            "Non-Brutalist panelSurface must preserve translucent alpha (got ${stdLook.panelSurface.alpha})",
            stdLook.panelSurface.alpha < 1f,
        )
        assertTrue(
            "Non-Brutalist viewportOverlaySurface must preserve translucent alpha (got ${stdLook.viewportOverlaySurface.alpha})",
            stdLook.viewportOverlaySurface.alpha < 1f,
        )
    }
}
