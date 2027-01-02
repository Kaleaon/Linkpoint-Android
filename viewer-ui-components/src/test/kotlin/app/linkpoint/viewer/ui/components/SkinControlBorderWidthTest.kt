package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SkinControlBorderWidthTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveSkinControlBorderWidthHonorsBaseFloorHighContrastAndCustomBorderWidth() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.POLISHED
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)

        val normalLook = LookResolver.resolve(
            layout = pack,
            colorScheme = cs,
            extra = extra,
            highContrast = false,
        )
        assertEquals(1.dp, resolveSkinControlBorderWidth(normalLook))
        assertEquals(1.dp, resolveSkinControlBorderWidth(normalLook, 0.75.dp))
        assertEquals(1.25.dp, resolveSkinControlBorderWidth(normalLook, 1.25.dp))
        assertEquals(1.5.dp, resolveSkinControlBorderWidth(normalLook, 1.5.dp))
        assertEquals(2.dp, resolveSkinControlBorderWidth(normalLook, 2.dp))

        val highContrastLook = LookResolver.resolve(
            layout = pack,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook))
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook, 0.75.dp))
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook, 1.25.dp))
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook, 1.5.dp))
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook, 2.dp))

        val customPack = pack.copy(borderWidth = 3.dp)
        val customWideLook = LookResolver.resolve(
            layout = customPack,
            colorScheme = buildLinkpointColorScheme(palette, customPack),
            extra = buildLinkpointExtraColors(palette, customPack),
            highContrast = false,
        )
        assertEquals(3.dp, resolveSkinControlBorderWidth(customWideLook))
        assertEquals(3.dp, resolveSkinControlBorderWidth(customWideLook, 1.5.dp))
        assertEquals(3.dp, resolveSkinControlBorderWidth(customWideLook, 2.dp))
    }

    @Test
    fun sharpAndChamferedSliderTrackStrokeWidthHonorsHighContrastAndCustomBorderWidth() {
        val palette = Palettes.ALL.first()
        val cases = listOf(
            LayoutPacks.BRUTALIST to SliderTrackStyle.SHARP,
            LayoutPacks.METRO to SliderTrackStyle.SHARP,
            LayoutPacks.CYBERPUNK to SliderTrackStyle.CHAMFERED,
            LayoutPacks.STARGATE to SliderTrackStyle.CHAMFERED,
        )

        for ((pack, expectedTrackStyle) in cases) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val normalLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                highContrast = false,
            )
            assertEquals(
                "Unexpected track style for ${pack.key}",
                expectedTrackStyle,
                normalLook.sliderTrackStyle,
            )
            assertEquals(
                "Normal track stroke for ${pack.key}",
                normalLook.controlBorderWidth,
                resolveSkinSliderTrackStrokeWidth(normalLook, expectedTrackStyle),
            )

            val highContrastLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                highContrast = true,
            )
            val highContrastWidth = resolveSkinSliderTrackStrokeWidth(highContrastLook, expectedTrackStyle)
            assertTrue(
                "High Contrast track stroke for ${pack.key} must be >= 2.dp, was $highContrastWidth",
                highContrastWidth >= 2.dp,
            )

            val customPack = pack.copy(borderWidth = 3.dp)
            val customWideLook = LookResolver.resolve(
                layout = customPack,
                colorScheme = buildLinkpointColorScheme(palette, customPack),
                extra = buildLinkpointExtraColors(palette, customPack),
                highContrast = false,
            )
            assertEquals(
                "Custom 3.dp track stroke for ${pack.key}",
                3.dp,
                resolveSkinSliderTrackStrokeWidth(customWideLook, expectedTrackStyle),
            )
        }
    }

    @Test
    fun winampAndWin95InsetSliderGroovesAndRetroCircularWellsBoostStrokeInHighContrast() {
        val cases = listOf(
            Palettes.byKey("winamp_classic") to LayoutPacks.WINAMP,
            Palettes.byKey("retro_os") to LayoutPacks.WIN95,
        )

        for ((palette, pack) in cases) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val normalLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                highContrast = false,
            )
            assertEquals(
                "Standard inset sharp groove stroke for ${pack.key}",
                1.dp,
                resolveInsetSharpSliderBevelStrokeWidth(normalLook, highContrast = false),
            )
            assertEquals(
                "Standard retro circular bevel stroke for ${pack.key}",
                normalLook.retroControlBevel.thickness.coerceAtMost(1.5.dp),
                resolveCircularSunkenBevelStrokeWidth(normalLook.retroControlBevel.thickness, highContrast = false),
            )

            val highContrastLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                highContrast = true,
            )
            val hcSliderStroke = resolveInsetSharpSliderBevelStrokeWidth(highContrastLook, highContrast = true)
            assertTrue(
                "High-contrast inset sharp groove stroke for ${pack.key} must be >= 2.dp, was $hcSliderStroke",
                hcSliderStroke >= 2.dp,
            )
            val hcCircularStroke = resolveCircularSunkenBevelStrokeWidth(
                highContrastLook.retroControlBevel.thickness,
                highContrast = true,
            )
            assertTrue(
                "High-contrast retro circular bevel stroke for ${pack.key} must be >= 2.dp, was $hcCircularStroke",
                hcCircularStroke >= 2.dp,
            )

            val customPack = pack.copy(borderWidth = 3.dp)
            val customWideHcLook = LookResolver.resolve(
                layout = customPack,
                colorScheme = buildLinkpointColorScheme(palette, customPack, highContrast = true),
                extra = buildLinkpointExtraColors(palette, customPack, highContrast = true),
                highContrast = true,
            )
            assertEquals(
                "Custom 3.dp high-contrast inset sharp groove stroke for ${pack.key}",
                3.dp,
                resolveInsetSharpSliderBevelStrokeWidth(customWideHcLook, highContrast = true),
            )
        }
    }

    @Test
    fun cyberpunkChromeSurfaceFrameStrokeWidthPreservesCallerHairlineAndClampsInHighContrast() {
        assertEquals(
            1.25.dp,
            resolveCyberpunkChromeSurfaceFrameStrokeWidth(highContrast = false, strokeWidth = 1.25.dp),
        )
        assertEquals(
            1.5.dp,
            resolveCyberpunkChromeSurfaceFrameStrokeWidth(highContrast = false, strokeWidth = 1.5.dp),
        )
        assertEquals(
            3.dp,
            resolveCyberpunkChromeSurfaceFrameStrokeWidth(highContrast = false, strokeWidth = 3.dp),
        )

        assertEquals(
            2.dp,
            resolveCyberpunkChromeSurfaceFrameStrokeWidth(highContrast = true, strokeWidth = 1.25.dp),
        )
        assertEquals(
            2.dp,
            resolveCyberpunkChromeSurfaceFrameStrokeWidth(highContrast = true, strokeWidth = 1.5.dp),
        )
        assertEquals(
            3.dp,
            resolveCyberpunkChromeSurfaceFrameStrokeWidth(highContrast = true, strokeWidth = 3.dp),
        )
    }

    @Test
    fun retroTextFieldAndLinearProgressBevelInsetsExpandInHighContrast() {
        val winampBevel = LookResolver.retroControlBevelFor(LayoutPacks.WINAMP)
        assertEquals(1.25.dp, resolveRetroTextFieldBevelInset(winampBevel, highContrast = false))
        assertEquals(2.dp, resolveRetroTextFieldBevelInset(winampBevel, highContrast = true))
        assertEquals(3.25.dp, resolveRetroLinearProgressInset(winampBevel, highContrast = false))
        assertEquals(4.dp, resolveRetroLinearProgressInset(winampBevel, highContrast = true))

        val win95Bevel = LookResolver.retroControlBevelFor(LayoutPacks.WIN95)
        assertEquals(3.dp, resolveRetroTextFieldBevelInset(win95Bevel, highContrast = false))
        assertEquals(4.dp, resolveRetroTextFieldBevelInset(win95Bevel, highContrast = true))
        assertEquals(5.dp, resolveRetroLinearProgressInset(win95Bevel, highContrast = false))
        assertEquals(6.dp, resolveRetroLinearProgressInset(win95Bevel, highContrast = true))

        val nonRetroBevel = LookResolver.retroControlBevelFor(LayoutPacks.POLISHED)
        assertEquals(0.dp, resolveRetroTextFieldBevelInset(nonRetroBevel, highContrast = false))
        assertEquals(0.dp, resolveRetroTextFieldBevelInset(nonRetroBevel, highContrast = true))
        assertEquals(2.dp, resolveRetroLinearProgressInset(nonRetroBevel, highContrast = false))
        assertEquals(2.dp, resolveRetroLinearProgressInset(nonRetroBevel, highContrast = true))
    }
}
