package app.linkpoint.viewer.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette JVM contract tests for the centralized Brutalist opaque-chrome policy
 * in `viewer-theme`.
 */
class BrutalistOpaqueChromePolicyTest {

    @Test
    fun requiresOpaqueChromeMatchesBrutalistOnly() {
        for (profile in ChromeProfile.entries) {
            assertEquals(
                "ChromeProfile.$profile requiresOpaqueChrome",
                profile == ChromeProfile.BRUTALIST,
                profile.requiresOpaqueChrome(),
            )
        }
        for (navChrome in NavChrome.entries) {
            assertEquals(
                "NavChrome.$navChrome requiresOpaqueChrome",
                navChrome == NavChrome.BRUTALIST,
                navChrome.requiresOpaqueChrome(),
            )
        }
        for (pack in LayoutPacks.ALL) {
            val expected = pack.navChrome == NavChrome.BRUTALIST
            assertEquals("${pack.key} LayoutPack.requiresOpaqueChrome", expected, pack.requiresOpaqueChrome())
            assertEquals("${pack.key} LookResolver.requiresOpaqueChrome", expected, LookResolver.requiresOpaqueChrome(pack))
        }
    }

    @Test
    fun brutalistPanelsOverlaysFloatersAndSubtleTintsAreOpaqueAndContrastSafeAcrossAll64Palettes() {
        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra, highContrast = highContrast)
                val tag = "${palette.key} hc=$highContrast"
                val textFloor = ColorContrast.textFloor(highContrast)

                assertTrue("$tag resolved.requiresOpaqueChrome", look.requiresOpaqueChrome())
                assertEquals("$tag panelSurface.alpha", 1.0f, look.panelSurface.alpha, 0.0001f)
                assertEquals("$tag viewportOverlaySurface.alpha", 1.0f, look.viewportOverlaySurface.alpha, 0.0001f)
                assertEquals("$tag hudOverlaySurfaceAlpha", 1.0f, look.hudOverlaySurfaceAlpha, 0.0001f)
                assertEquals("$tag hudBannerSurfaceAlpha", 1.0f, look.hudBannerSurfaceAlpha, 0.0001f)
                assertEquals("$tag hudMacroStripSurfaceAlpha", 1.0f, look.hudMacroStripSurfaceAlpha, 0.0001f)

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(false, true)) {
                        val floater = LookResolver.resolveFloaterChrome(
                            layout = LayoutPacks.BRUTALIST,
                            colorScheme = cs,
                            isActive = isActive,
                            isShaded = isShaded,
                            highContrast = highContrast,
                            isLight = extra.isLight,
                        )
                        assertEquals(
                            "$tag floater(active=$isActive, shaded=$isShaded) actionButtonAlpha",
                            1.0f,
                            floater.actionButtonAlpha,
                            0.0001f,
                        )
                    }
                }

                for (tone in ContainerTone.entries) {
                    val opaqueTint = cs.subtleContainerTint(
                        tone = tone,
                        highContrast = highContrast,
                        opaqueChrome = true,
                    )
                    assertEquals("$tag subtleContainerTint($tone, opaqueChrome=true) alpha", 1.0f, opaqueTint.alpha, 0.0001f)
                    val foregrounds = when (tone) {
                        ContainerTone.PRIMARY -> listOf(cs.onSurface, cs.onSurfaceVariant, cs.primary)
                        ContainerTone.SECONDARY -> listOf(cs.onSurface, cs.onSurfaceVariant, cs.primary, cs.secondary)
                        ContainerTone.TERTIARY -> listOf(cs.onSurface, cs.onSurfaceVariant, cs.primary, cs.tertiary)
                        ContainerTone.ERROR -> listOf(cs.onSurface, cs.onSurfaceVariant, cs.primary, cs.error)
                    }
                    for (fg in foregrounds) {
                        val ratio = ColorContrast.contrastRatio(fg, opaqueTint)
                        assertTrue(
                            "$tag subtleContainerTint($tone, opaqueChrome=true) contrast $ratio < $textFloor",
                            ratio >= textFloor,
                        )
                    }

                    val defaultTint = cs.subtleContainerTint(tone = tone, highContrast = highContrast)
                    assertTrue(
                        "$tag subtleContainerTint($tone, default) alpha must be <= MAX_SUBTLE_CONTAINER_TINT_ALPHA",
                        defaultTint.alpha <= MAX_SUBTLE_CONTAINER_TINT_ALPHA + 0.0001f,
                    )
                }

                val zeroAlphaOpaque = cs.subtleContainerTint(
                    tone = ContainerTone.PRIMARY,
                    alpha = 0f,
                    highContrast = highContrast,
                    opaqueChrome = true,
                )
                assertEquals("$tag subtleContainerTint(alpha=0, opaqueChrome=true) alpha", 1.0f, zeroAlphaOpaque.alpha, 0.0001f)
            }
        }
    }

    @Test
    fun nonBrutalistLayoutPacksPreserveTranslucentPanelsAndTints() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.FRUTIGER_AERO, LayoutPacks.TERMINAL, LayoutPacks.SWISS)) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            assertTrue(
                "${pack.key} panelSurface must remain translucent (got ${look.panelSurface.alpha})",
                look.panelSurface.alpha < 1.0f,
            )
            assertTrue(
                "${pack.key} viewportOverlaySurface must remain translucent (got ${look.viewportOverlaySurface.alpha})",
                look.viewportOverlaySurface.alpha < 1.0f,
            )
        }
    }
}
