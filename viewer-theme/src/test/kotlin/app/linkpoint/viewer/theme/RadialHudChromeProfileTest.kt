package app.linkpoint.viewer.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class RadialHudChromeProfileTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun all21NavChromePacksResolveExhaustiveRadialHudChromeProfiles() {
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(21, NavChrome.entries.size)

        val sharpFocusRingPacks = setOf(
            NavChrome.WIN95_CLASSIC,
            NavChrome.SWISS_GRID,
            NavChrome.TOP_PIVOT,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.PIP_BOY,
            NavChrome.CYBERPUNK,
            NavChrome.LEFT_RAIL,
            NavChrome.BRUTALIST,
        )

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val profile = resolveRadialHudChromeProfile(pack.navChrome)

            assertEquals(profile, LookResolver.radialHudChromeProfileFor(pack.navChrome))
            assertEquals(profile, look.radialHudChrome)

            if (pack.navChrome == NavChrome.CYBERPUNK) {
                assertTrue(profile.useOctagonGeometry)
                assertEquals(RadialHudPerimeterStyle.CYBERPUNK_OCTAGON, profile.perimeterStyle)
                assertEquals(RadialHudCenterReticleStyle.CYBERPUNK_OCTAGON, profile.centerReticleStyle)
            } else {
                assertFalse("Only CYBERPUNK may enable octagon geometry (${pack.key})", profile.useOctagonGeometry)
            }

            if (pack.navChrome == NavChrome.STARGATE_COMMAND) {
                assertTrue(profile.tightSliceLabelTracking)
                assertEquals(RadialHudPerimeterStyle.STARGATE_CHEVRONS, profile.perimeterStyle)
                assertEquals(RadialHudSliceFocusRingPolicy.CIRCLE, profile.sliceFocusRingPolicy)
                assertEquals(RadialHudCenterReticleStyle.STARGATE_TACTICAL, profile.centerReticleStyle)
            } else {
                assertFalse(profile.tightSliceLabelTracking)
            }

            if (pack.navChrome == NavChrome.LEFT_RAIL) {
                assertEquals(RadialHudPerimeterStyle.ART_DECO_STEPPED, profile.perimeterStyle)
                assertEquals(RadialHudSliceFocusRingPolicy.BUTTON_SHAPE, profile.sliceFocusRingPolicy)
                assertEquals(RadialHudCenterReticleStyle.ART_DECO_DIAMOND, profile.centerReticleStyle)
            }

            val expectedPolicy = if (pack.navChrome in sharpFocusRingPacks) {
                RadialHudSliceFocusRingPolicy.BUTTON_SHAPE
            } else {
                RadialHudSliceFocusRingPolicy.CIRCLE
            }
            assertEquals("Focus ring policy mismatch for ${pack.key}", expectedPolicy, profile.sliceFocusRingPolicy)

            val expectedReticle = when (pack.navChrome) {
                NavChrome.CYBERPUNK -> RadialHudCenterReticleStyle.CYBERPUNK_OCTAGON

                NavChrome.PIP_BOY -> RadialHudCenterReticleStyle.PIP_BOY_CROSSHAIR

                NavChrome.STARGATE_COMMAND -> RadialHudCenterReticleStyle.STARGATE_TACTICAL

                NavChrome.LEFT_RAIL -> RadialHudCenterReticleStyle.ART_DECO_DIAMOND

                NavChrome.BOTTOM_TERMINAL -> RadialHudCenterReticleStyle.TERMINAL_CROSSHAIR

                else -> if (pack.cornerProfile == CornerProfile.SHARP) {
                    RadialHudCenterReticleStyle.SHARP_BUTTON_BORDER
                } else {
                    RadialHudCenterReticleStyle.CIRCLE
                }
            }
            assertEquals("Reticle style mismatch for ${pack.key}", expectedReticle, profile.centerReticleStyle)
        }
    }
}
