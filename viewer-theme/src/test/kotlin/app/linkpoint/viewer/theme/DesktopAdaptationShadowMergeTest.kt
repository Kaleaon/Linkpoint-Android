package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies [LookResolver.resolve] shadow merging for elevated layout packs that inherit
 * [DesktopAdaptation.DEFAULT] shadow slots (such as [LayoutPacks.M3_EXPRESSIVE]) while keeping
 * pack-owned geometry, headers, borders, taskbar, and sweep fields invariant across all 64 palettes.
 */
class DesktopAdaptationShadowMergeTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val expectedDaylightWindowShadow = DesktopShadowSpec(
        enabled = true,
        offsetX = 0.dp,
        offsetY = 10.dp,
        blurRadius = 26.dp,
        color = Color(0x33000000),
    )

    private val expectedDaylightDropdownShadow = DesktopShadowSpec(
        enabled = true,
        offsetX = 0.dp,
        offsetY = 8.dp,
        blurRadius = 20.dp,
        color = Color(0x2E000000),
    )

    @Test
    fun m3ExpressiveWithMaterialDesignLightAdoptsDaylightShadowsAndPreservesBorderlessGeometry() {
        val pack = LayoutPacks.M3_EXPRESSIVE
        val palette = Palettes.byKey("material_design")
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, scheme)
        val look = LookResolver.resolve(
            layout = pack,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
        )

        assertPackGeometryInvariant("m3_expressive x material_design", pack.desktopAdaptation, look.desktopAdaptation)
        assertEquals(24.dp, look.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(12.dp, look.desktopAdaptation.windowChrome.controlRadius)
        assertEquals(0.dp, look.desktopAdaptation.windowChrome.borderWidth)
        assertEquals(DesktopTextTransform.NONE, look.desktopAdaptation.menuBar.textTransform)
        assertEquals(16.dp, look.desktopAdaptation.menuBar.dropdownRadius)
        assertEquals(16.dp, look.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(16.dp, look.desktopAdaptation.taskbar.quickChatBorderRadius)
        assertEquals(20.dp, look.desktopAdaptation.cameraHud.panelRadius)

        assertEquals(expectedDaylightWindowShadow, look.desktopAdaptation.windowChrome.shadow)
        assertEquals(expectedDaylightDropdownShadow, look.desktopAdaptation.menuBar.dropdownShadow)

        val activeChrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
        val inactiveChrome = look.resolveFloaterChrome(isActive = false, isShaded = false)
        assertEquals(0.dp, activeChrome.borderWidth)
        assertNull("Standard M3_EXPRESSIVE floater must remain borderless", activeChrome.border)
        assertEquals(expectedDaylightWindowShadow, activeChrome.shadow)
        assertEquals(expectedDaylightWindowShadow.blurRadius * 0.5f, inactiveChrome.shadow.blurRadius)
        assertEquals(
            expectedDaylightWindowShadow.color.alpha * 0.65f,
            inactiveChrome.shadow.color.alpha,
            0.005f,
        )

        val highContrastLook = LookResolver.resolve(
            layout = pack,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = true,
        )
        val hcChrome = highContrastLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals(2.dp, hcChrome.borderWidth)
        assertNotNull("High-contrast M3_EXPRESSIVE floater must restore 2dp border", hcChrome.border)
        assertEquals(expectedDaylightWindowShadow, hcChrome.shadow)
    }

    @Test
    fun m3ExpressiveWithMaterialDesignDarkKeepsDarkShadows() {
        val pack = LayoutPacks.M3_EXPRESSIVE
        val palette = Palettes.byKey("material_design_dark")
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, scheme)
        val look = LookResolver.resolve(
            layout = pack,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
        )

        assertPackGeometryInvariant("m3_expressive x material_design_dark", pack.desktopAdaptation, look.desktopAdaptation)
        assertEquals(DesktopAdaptation.DEFAULT.windowChrome.shadow, look.desktopAdaptation.windowChrome.shadow)
        assertEquals(DesktopAdaptation.DEFAULT.menuBar.dropdownShadow, look.desktopAdaptation.menuBar.dropdownShadow)
        assertEquals(DesktopAdaptation.DEFAULT.cameraHud.shadow, look.desktopAdaptation.cameraHud.shadow)
    }

    @Test
    fun m3ExpressiveLightFallbacksProtectAgainstDisabledHardOrNullPaletteShadows() {
        val pack = LayoutPacks.M3_EXPRESSIVE

        // Hard 0dp-blur light palettes (win95_classic, retro_os) must not harden M3_EXPRESSIVE shadows
        for (key in listOf("win95_classic", "retro_os")) {
            val palette = Palettes.byKey(key)
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = scheme,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            assertPackGeometryInvariant("m3_expressive x $key", pack.desktopAdaptation, look.desktopAdaptation)
            assertEquals("$key window shadow must fall back to daylight", expectedDaylightWindowShadow, look.desktopAdaptation.windowChrome.shadow)
            assertEquals("$key dropdown shadow must fall back to daylight", expectedDaylightDropdownShadow, look.desktopAdaptation.menuBar.dropdownShadow)
        }

        // Light palette with disabled window shadow (bauhaus) falls back to daylight window shadow while adopting blurred dropdown shadow
        val bauhaus = Palettes.byKey("bauhaus")
        val bauhausScheme = buildLinkpointColorScheme(bauhaus, pack)
        val bauhausExtra = buildLinkpointExtraColors(bauhaus, pack, bauhausScheme)
        val bauhausLook = LookResolver.resolve(
            layout = pack,
            colorScheme = bauhausScheme,
            extra = bauhausExtra,
            paletteEffects = bauhaus.effects,
            paletteDesktopAdaptation = bauhaus.desktopAdaptation,
        )
        assertPackGeometryInvariant("m3_expressive x bauhaus", pack.desktopAdaptation, bauhausLook.desktopAdaptation)
        assertEquals(expectedDaylightWindowShadow, bauhausLook.desktopAdaptation.windowChrome.shadow)
        assertEquals(requireNotNull(bauhaus.desktopAdaptation).menuBar.dropdownShadow, bauhausLook.desktopAdaptation.menuBar.dropdownShadow)

        // Dynamic light palette with null paletteDesktopAdaptation falls back to daylight shadows
        val lightPalette = Palettes.byKey("material_design")
        val lightScheme = buildLinkpointColorScheme(lightPalette, pack)
        val lightExtra = buildLinkpointExtraColors(lightPalette, pack, lightScheme)
        val nullDaLightLook = LookResolver.resolve(
            layout = pack,
            colorScheme = lightScheme,
            extra = lightExtra,
            paletteEffects = null,
            paletteDesktopAdaptation = null,
        )
        assertEquals(expectedDaylightWindowShadow, nullDaLightLook.desktopAdaptation.windowChrome.shadow)
        assertEquals(expectedDaylightDropdownShadow, nullDaLightLook.desktopAdaptation.menuBar.dropdownShadow)
    }

    @Test
    fun m3ExpressiveDarkForeignPalettesNeverDisableOrHardenShadows() {
        val pack = LayoutPacks.M3_EXPRESSIVE

        // Dark palette with disabled shadows (lcars) must retain dark DEFAULT shadows
        val lcars = Palettes.byKey("lcars")
        val lcarsScheme = buildLinkpointColorScheme(lcars, pack)
        val lcarsExtra = buildLinkpointExtraColors(lcars, pack, lcarsScheme)
        val lcarsLook = LookResolver.resolve(
            layout = pack,
            colorScheme = lcarsScheme,
            extra = lcarsExtra,
            paletteEffects = lcars.effects,
            paletteDesktopAdaptation = lcars.desktopAdaptation,
        )
        assertPackGeometryInvariant("m3_expressive x lcars", pack.desktopAdaptation, lcarsLook.desktopAdaptation)
        assertEquals(DesktopAdaptation.DEFAULT.windowChrome.shadow, lcarsLook.desktopAdaptation.windowChrome.shadow)
        assertEquals(DesktopAdaptation.DEFAULT.menuBar.dropdownShadow, lcarsLook.desktopAdaptation.menuBar.dropdownShadow)
        assertEquals(DesktopAdaptation.DEFAULT.cameraHud.shadow, lcarsLook.desktopAdaptation.cameraHud.shadow)
        assertFalse("lcars must not enable sweep elbow bar on M3_EXPRESSIVE", lcarsLook.desktopAdaptation.sweep.showElbowBar)

        // pipboy_green must not hijack geometry or disable shadows
        val pipboy = Palettes.byKey("pipboy_green")
        val pipboyScheme = buildLinkpointColorScheme(pipboy, pack)
        val pipboyExtra = buildLinkpointExtraColors(pipboy, pack, pipboyScheme)
        val pipboyLook = LookResolver.resolve(
            layout = pack,
            colorScheme = pipboyScheme,
            extra = pipboyExtra,
            paletteEffects = pipboy.effects,
            paletteDesktopAdaptation = pipboy.desktopAdaptation,
        )
        assertPackGeometryInvariant("m3_expressive x pipboy_green", pack.desktopAdaptation, pipboyLook.desktopAdaptation)
        assertTrue(pipboyLook.desktopAdaptation.windowChrome.shadow.enabled)
        assertTrue(pipboyLook.desktopAdaptation.windowChrome.shadow.blurRadius > 0.dp)
    }

    @Test
    fun explicitShadowPacksAndCyberpunkRetainExactPackDesktopAdaptationAcrossAll64Palettes() {
        val exactPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.WIN95,
            LayoutPacks.PIP_BOY,
            LayoutPacks.TERMINAL,
            LayoutPacks.BRUTALIST,
            LayoutPacks.SWISS,
            LayoutPacks.LCARS,
            LayoutPacks.METRO,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.PRESS,
            LayoutPacks.WINAMP,
            LayoutPacks.CYBERPUNK,
        )
        for (pack in exactPacks) {
            for (palette in Palettes.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val look = LookResolver.resolve(
                    layout = pack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                assertEquals(
                    "${pack.key} x ${palette.key} must preserve exact pack-owned DesktopAdaptation",
                    pack.desktopAdaptation,
                    look.desktopAdaptation,
                )
            }
        }
    }

    @Test
    fun elevatedDefaultShadowPacksPreserveGeometryAndSoftShadowsAcrossAll64Palettes() {
        val mergedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.COMPACT,
            LayoutPacks.STARGATE,
            LayoutPacks.PSP_XMB,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.SKEUOMORPH,
        )
        for (pack in mergedPacks) {
            for (palette in Palettes.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val look = LookResolver.resolve(
                    layout = pack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                val tag = "${pack.key} x ${palette.key}"
                assertPackGeometryInvariant(tag, pack.desktopAdaptation, look.desktopAdaptation)
                assertTrue("$tag window shadow must remain enabled", look.desktopAdaptation.windowChrome.shadow.enabled)
                assertTrue("$tag window shadow must remain blurred", look.desktopAdaptation.windowChrome.shadow.blurRadius > 0.dp)
                assertTrue("$tag dropdown shadow must remain enabled", look.desktopAdaptation.menuBar.dropdownShadow.enabled)
                assertTrue("$tag dropdown shadow must remain blurred", look.desktopAdaptation.menuBar.dropdownShadow.blurRadius > 0.dp)
                assertTrue("$tag cameraHud shadow must remain enabled", look.desktopAdaptation.cameraHud.shadow.enabled)
                assertTrue("$tag cameraHud shadow must remain blurred", look.desktopAdaptation.cameraHud.shadow.blurRadius > 0.dp)
            }
        }
    }

    private fun assertPackGeometryInvariant(
        tag: String,
        expected: DesktopAdaptation,
        actual: DesktopAdaptation,
    ) {
        assertEquals(
            "$tag windowChrome geometry/header/border",
            expected.windowChrome.copy(shadow = actual.windowChrome.shadow),
            actual.windowChrome,
        )
        assertEquals(
            "$tag menuBar geometry/typography",
            expected.menuBar.copy(dropdownShadow = actual.menuBar.dropdownShadow),
            actual.menuBar,
        )
        assertEquals("$tag taskbar", expected.taskbar, actual.taskbar)
        assertEquals(
            "$tag cameraHud radii",
            expected.cameraHud.copy(shadow = actual.cameraHud.shadow),
            actual.cameraHud,
        )
        assertEquals("$tag sweep", expected.sweep, actual.sweep)
    }
}
