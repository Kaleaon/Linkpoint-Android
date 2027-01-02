package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ThemedCanvasStrokeAndDashedBorderTokensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun canvasStrokeResolverLocksTerminalWireframeToOneDpAndStepsUpToTwoDpInHighContrast() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY, LayoutPacks.BRUTALIST)) {
            val stdCs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(ink, pack, highContrast = false)
            val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)

            if (pack == LayoutPacks.TERMINAL || pack == LayoutPacks.BRUTALIST) {
                assertEquals("${pack.key} std controlBorderWidth", 1.dp, stdLook.controlBorderWidth)
            }
            assertEquals("${pack.key} std 1dp", stdLook.controlBorderWidth, resolveThemedCanvasStrokeWidth(stdLook, 1.dp))
            assertEquals("${pack.key} std 1.25dp", stdLook.controlBorderWidth, resolveThemedCanvasStrokeWidth(stdLook, 1.25.dp))
            assertEquals("${pack.key} std 1.5dp", stdLook.controlBorderWidth, resolveThemedCanvasStrokeWidth(stdLook, 1.5.dp))
            assertEquals("${pack.key} std 1.6dp", stdLook.controlBorderWidth, resolveThemedCanvasStrokeWidth(stdLook, 1.6.dp))

            val hcCs = buildLinkpointColorScheme(ink, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(ink, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)

            assertTrue(
                "${pack.key} HC 1dp must be >= 2dp",
                resolveThemedCanvasStrokeWidth(hcLook, 1.dp) >= 2.dp,
            )
            assertTrue(
                "${pack.key} HC 1.25dp must be >= 2dp",
                resolveThemedCanvasStrokeWidth(hcLook, 1.25.dp) >= 2.dp,
            )
            assertTrue(
                "${pack.key} HC 1.5dp must be >= 2dp",
                resolveThemedCanvasStrokeWidth(hcLook, 1.5.dp) >= 2.dp,
            )
            assertTrue(
                "${pack.key} HC 1.6dp must be >= 2dp",
                resolveThemedCanvasStrokeWidth(hcLook, 1.6.dp) >= 2.dp,
            )
        }
    }

    @Test
    fun canvasStrokeResolverPreservesNonWireframeStandardWidthsAndStepsUpInHighContrast() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.CYBERPUNK)) {
            val stdCs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(ink, pack, highContrast = false)
            val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)

            assertEquals("${pack.key} std 1dp", 1.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.dp))
            assertEquals("${pack.key} std 1.25dp", 1.25.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.25.dp))
            assertEquals("${pack.key} std 1.5dp", 1.5.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.5.dp))
            assertEquals("${pack.key} std 1.6dp", 1.6.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.6.dp))

            val hcCs = buildLinkpointColorScheme(ink, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(ink, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)

            assertTrue(
                "${pack.key} HC 1dp must be >= 2dp",
                resolveThemedCanvasStrokeWidth(hcLook, 1.dp) >= 2.dp,
            )
            assertTrue(
                "${pack.key} HC 1.5dp must be >= 2dp",
                resolveThemedCanvasStrokeWidth(hcLook, 1.5.dp) >= 2.dp,
            )
            assertEquals(
                "${pack.key} HC 2.5dp should preserve wider base stroke",
                2.5.dp,
                resolveThemedCanvasStrokeWidth(hcLook, 2.5.dp),
            )
        }
    }

    @Test
    fun dashedBorderSpecUsesSolidPrimaryWireframeInTerminalAndTwoDpFloorInHighContrast() {
        val ink = Palettes.byKey("ink")
        val stdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.TERMINAL, stdCs, stdExtra, highContrast = false)

        val stdSpec = resolveThemedDashedBorderSpec(
            look = stdLook,
            colorScheme = stdCs,
            containerColor = stdCs.surfaceContainerLowest,
        )
        assertFalse("Terminal standard structural border must be solid", stdSpec.dashed)
        assertEquals(1.dp, stdSpec.strokeWidth)
        assertEquals(stdCs.primary, stdSpec.color)
        assertNotEquals(stdCs.outlineVariant, stdSpec.color)
        assertTrue(
            "Terminal standard border must meet chromeFloor",
            ColorContrast.contrastRatio(stdSpec.color, stdCs.surfaceContainerLowest) >= stdLook.chromeFloor - 0.05,
        )

        val hcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.TERMINAL, hcCs, hcExtra, highContrast = true)

        val hcSpec = resolveThemedDashedBorderSpec(
            look = hcLook,
            colorScheme = hcCs,
            containerColor = hcCs.surfaceContainerLowest,
        )
        assertFalse("Terminal HC structural border must be solid", hcSpec.dashed)
        assertTrue("Terminal HC border must be >= 2dp", hcSpec.strokeWidth >= 2.dp)
        assertTrue(
            "Terminal HC border must meet chromeFloor",
            ColorContrast.contrastRatio(hcSpec.color, hcCs.surfaceContainerLowest) >= hcLook.chromeFloor - 0.05,
        )
    }

    @Test
    fun dashedBorderSpecRemainsDashedInStandardNonTerminalAndHonorsNonColorCueOverride() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.LCARS)) {
            val stdCs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(ink, pack, highContrast = false)
            val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)

            val stdSpec = resolveThemedDashedBorderSpec(
                look = stdLook,
                colorScheme = stdCs,
                containerColor = stdCs.surfaceContainerLow,
            )
            assertTrue("${pack.key} standard border should stay dashed", stdSpec.dashed)
            assertEquals(stdLook.controlBorderWidth, stdSpec.strokeWidth)
            assertTrue(
                "${pack.key} standard border must meet chromeFloor",
                ColorContrast.contrastRatio(stdSpec.color, stdCs.surfaceContainerLow) >= stdLook.chromeFloor - 0.05,
            )

            val hcCs = buildLinkpointColorScheme(ink, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(ink, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)

            val hcStructuralSpec = resolveThemedDashedBorderSpec(
                look = hcLook,
                colorScheme = hcCs,
                containerColor = hcCs.surfaceContainerLow,
            )
            assertFalse("${pack.key} HC structural border must switch to solid", hcStructuralSpec.dashed)
            assertTrue("${pack.key} HC border must be >= 2dp", hcStructuralSpec.strokeWidth >= 2.dp)

            val hcNonColorCueSpec = resolveThemedDashedBorderSpec(
                look = hcLook,
                colorScheme = hcCs,
                color = hcCs.error,
                width = hcLook.emphasisBorderWidth(hcLook.controlBorderWidth.coerceAtLeast(1.5.dp)),
                preserveDashAsNonColorCue = true,
            )
            assertTrue("${pack.key} HC non-color cue border must remain dashed", hcNonColorCueSpec.dashed)
            assertTrue("${pack.key} HC non-color cue border must be >= 2dp", hcNonColorCueSpec.strokeWidth >= 2.dp)
        }

        // Terminal also preserves dashing when preserveDashAsNonColorCue = true (e.g., Blocked Area badge).
        val termCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termLook = LookResolver.resolve(LayoutPacks.TERMINAL, termCs, termExtra, highContrast = false)
        val termCueSpec = resolveThemedDashedBorderSpec(
            look = termLook,
            colorScheme = termCs,
            color = termCs.error,
            width = termLook.emphasisBorderWidth(termLook.controlBorderWidth.coerceAtLeast(1.5.dp)),
            preserveDashAsNonColorCue = true,
        )
        assertTrue("Terminal non-color cue badge must keep dashed outline", termCueSpec.dashed)
        assertEquals(1.dp, termCueSpec.strokeWidth)
    }

    @Test
    fun dashedBorderSpecClampsOpaqueAndForcesSolidForWireframePacksEvenWhenEnforceContrastIsFalse() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL)) {
            val stdCs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(ink, pack, highContrast = false)
            val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)

            val translucentSpec = resolveThemedDashedBorderSpec(
                look = stdLook,
                colorScheme = stdCs,
                color = stdCs.primary.copy(alpha = 0.72f),
                width = resolveThemedCanvasStrokeWidth(stdLook, 1.25.dp),
                enforceContrast = false,
                preserveDashAsNonColorCue = false,
            )
            assertEquals("${pack.key} wireframe border must clamp alpha to 1f", 1f, translucentSpec.color.alpha, 0.001f)
            assertFalse("${pack.key} wireframe structural border must be solid", translucentSpec.dashed)
            assertEquals("${pack.key} wireframe standard width must be 1.dp", 1.dp, translucentSpec.strokeWidth)

            val nonColorCueSpec = resolveThemedDashedBorderSpec(
                look = stdLook,
                colorScheme = stdCs,
                color = stdCs.error.copy(alpha = 0.72f),
                width = resolveThemedCanvasStrokeWidth(stdLook, 1.5.dp),
                enforceContrast = false,
                preserveDashAsNonColorCue = true,
            )
            assertEquals(
                "${pack.key} non-color cue border must still clamp alpha to 1f",
                1f,
                nonColorCueSpec.color.alpha,
                0.001f,
            )
            assertTrue("${pack.key} non-color cue border must keep dashing", nonColorCueSpec.dashed)
            assertEquals("${pack.key} non-color cue width must be 1.dp", 1.dp, nonColorCueSpec.strokeWidth)

            val hcCs = buildLinkpointColorScheme(ink, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(ink, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)

            val hcSpec = resolveThemedDashedBorderSpec(
                look = hcLook,
                colorScheme = hcCs,
                color = hcCs.primary.copy(alpha = 0.72f),
                width = resolveThemedCanvasStrokeWidth(hcLook, 1.25.dp),
                enforceContrast = false,
                preserveDashAsNonColorCue = false,
            )
            assertEquals("${pack.key} HC wireframe border must be opaque", 1f, hcSpec.color.alpha, 0.001f)
            assertFalse("${pack.key} HC wireframe border must be solid", hcSpec.dashed)
            assertTrue("${pack.key} HC wireframe border width must be >= 2.dp", hcSpec.strokeWidth >= 2.dp)
        }

        val defaultCs = buildLinkpointColorScheme(ink, LayoutPacks.DEFAULT, highContrast = false)
        val defaultExtra = buildLinkpointExtraColors(ink, LayoutPacks.DEFAULT, highContrast = false)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra, highContrast = false)
        val defaultSpec = resolveThemedDashedBorderSpec(
            look = defaultLook,
            colorScheme = defaultCs,
            color = defaultCs.primary.copy(alpha = 0.72f),
            width = resolveThemedCanvasStrokeWidth(defaultLook, 1.25.dp),
            enforceContrast = false,
        )
        assertEquals(
            "Default pack preserves translucent alpha when enforceContrast=false",
            defaultCs.primary.copy(alpha = 0.72f),
            defaultSpec.color,
        )
        assertTrue("Default pack preserves dashed outline", defaultSpec.dashed)
        assertEquals(1.25.dp, defaultSpec.strokeWidth)
    }
}
