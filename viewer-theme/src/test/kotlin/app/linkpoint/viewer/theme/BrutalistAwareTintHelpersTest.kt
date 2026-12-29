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
}
