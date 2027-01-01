package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Contract tests verifying that high-contrast Skeuomorph mode suppresses overlay drop shadows
 * and desktop shadows from [LookResolver] while preserving standard Skeuomorph shadows,
 * sharp retro bevel packs (`WIN95`, `WINAMP`), rounded corners, and `SurfaceTreatment.BEVEL`.
 */
class SkeuomorphHighContrastOverlayShadowTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun lightPalette() = Palettes.ALL.first { it.light }

    private fun darkPalette() = Palettes.ALL.first { !it.light }

    @Test
    fun isFlatOverlayChromeAndOverlayShadowPolicySuppressHighContrastSkeuomorphOnly() {
        assertTrue(
            "High-contrast Skeuomorph must enable flat overlay chrome",
            LookResolver.isFlatOverlayChrome(LayoutPacks.SKEUOMORPH, highContrast = true),
        )
        assertFalse(
            "Standard Skeuomorph must keep elevated overlay chrome",
            LookResolver.isFlatOverlayChrome(LayoutPacks.SKEUOMORPH, highContrast = false),
        )
        assertFalse(
            "Default highContrast=false must keep Skeuomorph non-flat",
            LookResolver.isFlatOverlayChrome(LayoutPacks.SKEUOMORPH),
        )
        assertEquals(
            "High-contrast Skeuomorph overlayShadowPolicyFor must resolve to ShadowPolicy.NONE",
            ShadowPolicy.NONE,
            LookResolver.overlayShadowPolicyFor(LayoutPacks.SKEUOMORPH, highContrast = true),
        )
        assertEquals(
            "Standard Skeuomorph overlayShadowPolicyFor must remain ShadowPolicy.ELEVATED",
            ShadowPolicy.ELEVATED,
            LookResolver.overlayShadowPolicyFor(LayoutPacks.SKEUOMORPH, highContrast = false),
        )

        // Sharp bevel retro packs (Win95, Winamp) must stay excluded in both standard and high contrast.
        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            for (hc in listOf(false, true)) {
                assertFalse(
                    "${retroPack.key} (highContrast=$hc) must keep isFlatOverlayChrome=false",
                    LookResolver.isFlatOverlayChrome(retroPack, highContrast = hc),
                )
                assertEquals(
                    "${retroPack.key} (highContrast=$hc) must keep ShadowPolicy.BEVEL",
                    ShadowPolicy.BEVEL,
                    LookResolver.overlayShadowPolicyFor(retroPack, highContrast = hc),
                )
            }
        }

        // All other layout packs must be unaffected by highContrast on isFlatOverlayChrome / overlayShadowPolicyFor.
        for (pack in LayoutPacks.ALL.filterNot { it.key == LayoutPacks.SKEUOMORPH.key }) {
            assertEquals(
                "${pack.key} isFlatOverlayChrome must not change with highContrast",
                LookResolver.isFlatOverlayChrome(pack, highContrast = false),
                LookResolver.isFlatOverlayChrome(pack, highContrast = true),
            )
            assertEquals(
                "${pack.key} overlayShadowPolicyFor must not change with highContrast",
                LookResolver.overlayShadowPolicyFor(pack, highContrast = false),
                LookResolver.overlayShadowPolicyFor(pack, highContrast = true),
            )
        }
    }

    @Test
    fun resolvedLookSuppressesOverlayShadowsAndDragElevationInHighContrastSkeuomorph() {
        for (palette in listOf(lightPalette(), darkPalette())) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH, scheme)

            val standardLook = LookResolver.resolve(
                layout = LayoutPacks.SKEUOMORPH,
                colorScheme = scheme,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = false,
            )
            val hcLook = LookResolver.resolve(
                layout = LayoutPacks.SKEUOMORPH,
                colorScheme = scheme,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )

            // Standard Skeuomorph preserves elevated overlay tokens.
            assertFalse(standardLook.flatOverlayChrome)
            assertEquals(ShadowPolicy.ELEVATED, standardLook.overlayShadowPolicy)
            assertEquals(2.dp, standardLook.cardShadowElevation)
            assertEquals(2.dp, standardLook.overlayShadowElevation)
            assertEquals(2.dp, standardLook.chromeShadowElevation)
            assertTrue(
                "Standard Skeuomorph dragElevationDelta must be positive",
                ThemedControlStateTokens.resolve(standardLook, scheme, highContrast = false).dragElevationDelta > 0.dp,
            )

            // High-contrast Skeuomorph collapses overlay shadows to zero while preserving BEVEL + ROUNDED.
            assertTrue(hcLook.flatOverlayChrome)
            assertEquals(ShadowPolicy.NONE, hcLook.overlayShadowPolicy)
            assertEquals(0.dp, hcLook.cardShadowElevation)
            assertEquals(0.dp, hcLook.cardTonalElevation)
            assertEquals(0.dp, hcLook.overlayShadowElevation)
            assertEquals(0.dp, hcLook.chromeShadowElevation)
            assertEquals(SurfaceTreatment.BEVEL, hcLook.surfaceTreatment)
            assertEquals(CornerProfile.ROUNDED, hcLook.cornerProfile)
            assertEquals(
                "High-contrast Skeuomorph dragElevationDelta must collapse to 0.dp",
                0.dp,
                ThemedControlStateTokens.resolve(hcLook, scheme, highContrast = true).dragElevationDelta,
            )
        }
    }

    @Test
    fun mergePaletteDesktopShadowsDoesNotReapplyPaletteShadowsInHighContrastSkeuomorph() {
        val palette = lightPalette()
        val customBase = DesktopAdaptation.DEFAULT.copy(
            menuBar = DesktopAdaptation.DEFAULT.menuBar.copy(height = 30.dp),
        )
        val customSkeuomorph = LayoutPacks.SKEUOMORPH.copy(desktopAdaptation = customBase)
        val paletteShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 12.dp,
            blurRadius = 28.dp,
            color = Color(0x44000000),
        )
        val paletteAdaptation = DesktopAdaptation.DEFAULT.copy(
            windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(shadow = paletteShadow),
            menuBar = DesktopAdaptation.DEFAULT.menuBar.copy(dropdownShadow = paletteShadow),
            cameraHud = DesktopAdaptation.DEFAULT.cameraHud.copy(shadow = paletteShadow),
        )
        val scheme = buildLinkpointColorScheme(palette, customSkeuomorph)
        val extra = buildLinkpointExtraColors(palette, customSkeuomorph, scheme)

        val standardLook = LookResolver.resolve(
            layout = customSkeuomorph,
            colorScheme = scheme,
            extra = extra,
            paletteDesktopAdaptation = paletteAdaptation,
            highContrast = false,
        )
        val hcLook = LookResolver.resolve(
            layout = customSkeuomorph,
            colorScheme = scheme,
            extra = extra,
            paletteDesktopAdaptation = paletteAdaptation,
            highContrast = true,
        )

        assertEquals(paletteShadow, standardLook.desktopAdaptation.windowChrome.shadow)
        assertEquals(paletteShadow, standardLook.desktopAdaptation.menuBar.dropdownShadow)
        assertEquals(paletteShadow, standardLook.desktopAdaptation.cameraHud.shadow)

        assertNotEquals(paletteShadow, hcLook.desktopAdaptation.windowChrome.shadow)
        assertEquals(customBase.windowChrome.shadow, hcLook.desktopAdaptation.windowChrome.shadow)
        assertEquals(customBase.menuBar.dropdownShadow, hcLook.desktopAdaptation.menuBar.dropdownShadow)
        assertEquals(customBase.cameraHud.shadow, hcLook.desktopAdaptation.cameraHud.shadow)
    }

    @Test
    fun resolveFloaterChromeInternalSuppressesShadowAndElevationInHighContrastSkeuomorph() {
        val palette = lightPalette()
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)

        val standardActive = resolveFloaterChromeInternal(
            layout = LayoutPacks.SKEUOMORPH,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            highContrast = false,
        )
        val standardInactive = resolveFloaterChromeInternal(
            layout = LayoutPacks.SKEUOMORPH,
            colorScheme = scheme,
            isActive = false,
            isShaded = false,
            highContrast = false,
        )
        val hcActive = resolveFloaterChromeInternal(
            layout = LayoutPacks.SKEUOMORPH,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            highContrast = true,
        )
        val hcInactive = resolveFloaterChromeInternal(
            layout = LayoutPacks.SKEUOMORPH,
            colorScheme = scheme,
            isActive = false,
            isShaded = false,
            highContrast = true,
        )

        assertTrue("Standard active Skeuomorph floater must retain shadow", standardActive.shadow.enabled)
        assertTrue("Standard active Skeuomorph floater must retain positive elevation", standardActive.elevation > 0.dp)
        assertTrue("Standard inactive Skeuomorph floater must retain shadow", standardInactive.shadow.enabled)
        assertTrue("Standard inactive Skeuomorph floater must retain positive elevation", standardInactive.elevation > 0.dp)

        assertEquals(DesktopShadowSpec.NONE, hcActive.shadow)
        assertEquals(0.dp, hcActive.elevation)
        assertEquals(DesktopShadowSpec.NONE, hcInactive.shadow)
        assertEquals(0.dp, hcInactive.elevation)
        assertEquals(
            "High-contrast Skeuomorph floater must preserve rounded corner style",
            standardActive.cornerStyle,
            hcActive.cornerStyle,
        )
        assertEquals(
            "High-contrast Skeuomorph floater must preserve rounded panel radius",
            standardActive.panelRadius,
            hcActive.panelRadius,
        )

        // Sharp bevel packs keep their bevel frame policy unchanged.
        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            val retroScheme = buildLinkpointColorScheme(palette, retroPack)
            val retroStandard = resolveFloaterChromeInternal(
                layout = retroPack,
                colorScheme = retroScheme,
                isActive = true,
                isShaded = false,
                highContrast = false,
            )
            val retroHc = resolveFloaterChromeInternal(
                layout = retroPack,
                colorScheme = retroScheme,
                isActive = true,
                isShaded = false,
                highContrast = true,
            )
            assertEquals(retroStandard.shadow, retroHc.shadow)
            assertEquals(0.dp, retroHc.elevation)
            assertEquals(retroStandard.cornerStyle, retroHc.cornerStyle)
            assertEquals(retroStandard.panelRadius, retroHc.panelRadius)
        }
    }
}
