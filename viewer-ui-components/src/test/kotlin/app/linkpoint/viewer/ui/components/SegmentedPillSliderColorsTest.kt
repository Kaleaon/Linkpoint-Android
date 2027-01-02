package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveControlProfile
import app.linkpoint.viewer.theme.resolveSliderTrackStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SegmentedPillSliderColorsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun orbitalHudResolvesSegmentedPillsWithOrbitalBeaconThumb() {
        assertEquals(SliderTrackStyle.SEGMENTED_PILLS, resolveSliderTrackStyle(LayoutPacks.ORBITAL))
        val profile = resolveControlProfile(LayoutPacks.ORBITAL, highContrast = false)
        assertEquals(SliderTrackStyle.SEGMENTED_PILLS, profile.sliderTrackStyle)
        assertEquals(SliderThumbStyle.ORBITAL_BEACON, profile.sliderThumbStyle)
    }

    @Test
    fun orbitalHudSegmentedPillDimensionsAreNeutralWhileLcarsKeepsLcarsTokens() {
        val palette = Palettes.ALL.first()
        val orbitalScheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
        val orbitalExtra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL, scheme = orbitalScheme)
        val orbitalLook = LookResolver.resolve(LayoutPacks.ORBITAL, orbitalScheme, orbitalExtra)

        val orbitalDims = resolveSegmentedPillSliderDimensions(orbitalLook, useLcarsDimensions = false)
        assertEquals(SEGMENTED_PILL_SLIDER_NEUTRAL_GAP, orbitalDims.segmentGap)
        assertEquals(SEGMENTED_PILL_SLIDER_NEUTRAL_HEIGHT, orbitalDims.segmentHeight)

        val lcarsScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val lcarsExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, scheme = lcarsScheme)
        val lcarsLook = LookResolver.resolve(LayoutPacks.LCARS, lcarsScheme, lcarsExtra)

        val lcarsDims = resolveSegmentedPillSliderDimensions(lcarsLook, useLcarsDimensions = true)
        assertEquals(lcarsLook.lcars.sliderSegmentGap, lcarsDims.segmentGap)
        assertEquals(lcarsLook.lcars.sliderSegmentHeight, lcarsDims.segmentHeight)
    }

    @Test
    fun orbitalHudSegmentedPillColorsMeetChromeFloorAcrossAllPalettesAndModes() {
        for (highContrast in listOf(false, true)) {
            val minFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(
                    palette = palette,
                    layout = LayoutPacks.ORBITAL,
                    highContrast = highContrast,
                )
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = LayoutPacks.ORBITAL,
                    scheme = colorScheme,
                    highContrast = highContrast,
                )
                val look = LookResolver.resolve(
                    LayoutPacks.ORBITAL,
                    colorScheme,
                    extra,
                    highContrast = highContrast,
                )
                val expectedFloor = maxOf(look.chromeFloor, minFloor)
                val colors = resolveSegmentedPillSliderTrackColors(
                    look = look,
                    colorScheme = colorScheme,
                    trackFill = extra.trackFill,
                    trackOutline = extra.trackOutline,
                    highContrast = highContrast,
                )
                val ctx = "${palette.key} highContrast=$highContrast"

                assertEquals("filledSegmentFill must be opaque for $ctx", 1f, colors.filledSegmentFill.alpha, 0.0001f)
                assertEquals("unfilledSegmentFill must be opaque for $ctx", 1f, colors.unfilledSegmentFill.alpha, 0.0001f)
                assertEquals("unfilledSegmentOutline must be opaque for $ctx", 1f, colors.unfilledSegmentOutline.alpha, 0.0001f)

                val filledVsTrack = ColorContrast.contrastRatio(colors.filledSegmentFill, colors.unfilledSegmentFill)
                assertTrue(
                    "filledSegmentFill contrast ($filledVsTrack) vs unfilledSegmentFill must be >= $expectedFloor for $ctx",
                    filledVsTrack >= expectedFloor,
                )

                val outlineVsTrack = ColorContrast.contrastRatio(colors.unfilledSegmentOutline, colors.unfilledSegmentFill)
                assertTrue(
                    "unfilledSegmentOutline contrast ($outlineVsTrack) vs unfilledSegmentFill must be >= $expectedFloor for $ctx",
                    outlineVsTrack >= expectedFloor,
                )

                val surfaces = buildList {
                    addAll(look.frostedCardEnvelope.map { it.copy(alpha = 1f) })
                    add(look.cardContrastSurface.copy(alpha = 1f))
                    add(colorScheme.surface.copy(alpha = 1f))
                    add(colorScheme.background.copy(alpha = 1f))
                    add(colorScheme.surfaceContainer.copy(alpha = 1f))
                    add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
                    add(colorScheme.surfaceContainerHighest.copy(alpha = 1f))
                }.distinct()

                for (surface in surfaces) {
                    val filledVsSurface = ColorContrast.contrastRatio(colors.filledSegmentFill, surface)
                    assertTrue(
                        "filledSegmentFill contrast ($filledVsSurface) vs surface must be >= $expectedFloor for $ctx",
                        filledVsSurface >= expectedFloor,
                    )
                    val outlineVsSurface = ColorContrast.contrastRatio(colors.unfilledSegmentOutline, surface)
                    assertTrue(
                        "unfilledSegmentOutline contrast ($outlineVsSurface) vs surface must be >= $expectedFloor for $ctx",
                        outlineVsSurface >= expectedFloor,
                    )
                }
            }
        }
    }

    @Test
    fun orbitalHudSegmentedPillTrackUsesOrbitalControlTrackOnSeedRatherThanLcarsColors() {
        val palette = Palettes.ALL.first()
        val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL, scheme = colorScheme)
        val look = LookResolver.resolve(LayoutPacks.ORBITAL, colorScheme, extra)
        val customAccent = Color(0xFF00E5FF)
        val customLook = look.copy(controlTrackOn = customAccent)

        val orbitalColors = resolveSegmentedPillSliderTrackColors(
            look = customLook,
            colorScheme = colorScheme,
            trackFill = extra.trackFill,
            trackOutline = extra.trackOutline,
            highContrast = false,
        )
        val stateTokens = ThemedControlStateTokens.resolve(
            look = customLook,
            colorScheme = colorScheme,
            trackFill = extra.trackFill,
            highContrast = false,
        )
        val lcarsColors = resolveLcarsSliderColors(
            look = customLook,
            colorScheme = colorScheme,
            trackFill = extra.trackFill,
            trackOutline = extra.trackOutline,
            stateTokens = stateTokens,
            enabled = true,
            highContrast = false,
        )

        assertNotEquals(
            "Orbital segmented pill fill should derive from look.controlTrackOn rather than LCARS colorScheme.primary",
            lcarsColors.filledSegmentFill,
            orbitalColors.filledSegmentFill,
        )
    }
}
