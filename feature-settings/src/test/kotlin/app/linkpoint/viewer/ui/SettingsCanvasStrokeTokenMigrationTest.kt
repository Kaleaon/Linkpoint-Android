package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.theme.resolveThemedDashedBorderSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsCanvasStrokeTokenMigrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun hudOverlayPreviewStrokeWidthsObeyTerminalAndHighContrastContracts() {
        val ink = Palettes.byKey("ink")
        val termStdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdLook = LookResolver.resolve(LayoutPacks.TERMINAL, termStdCs, termStdExtra, highContrast = false)
        val termStdPreview = resolveHudOverlayLayoutPreviewStyle(LayoutPacks.TERMINAL, termStdLook, termStdCs)
        assertEquals(1.dp, termStdPreview.safeAreaStrokeWidth)
        assertEquals(1.dp, termStdPreview.indicatorStrokeWidth)

        val termHcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcLook = LookResolver.resolve(LayoutPacks.TERMINAL, termHcCs, termHcExtra, highContrast = true)
        val termHcPreview = resolveHudOverlayLayoutPreviewStyle(LayoutPacks.TERMINAL, termHcLook, termHcCs)
        assertTrue(termHcPreview.safeAreaStrokeWidth >= 2.dp)
        assertTrue(termHcPreview.indicatorStrokeWidth >= 2.dp)
    }

    @Test
    fun controllerIdleRingAndBlockedAreaBadgeTokensObeyTerminalAndHighContrastContracts() {
        val ink = Palettes.byKey("ink")
        val termStdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdLook = LookResolver.resolve(LayoutPacks.TERMINAL, termStdCs, termStdExtra, highContrast = false)

        val idleTerminalColor = termStdLook.resolveInteractiveBorderColor(
            color = termStdLook.wireframeInactiveBorderColor(termStdCs),
            containerColor = termStdCs.surfaceContainerHighest,
            clampOpaque = true,
        )
        assertNotEquals(termStdCs.outline, idleTerminalColor)
        assertTrue(
            "Idle analog stick ring in Terminal must clear chromeFloor",
            ColorContrast.contrastRatio(idleTerminalColor, termStdCs.surfaceContainerHighest) >= termStdLook.chromeFloor - 0.05,
        )
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.5.dp))

        val hcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.TERMINAL, hcCs, hcExtra, highContrast = true)

        assertTrue(resolveThemedCanvasStrokeWidth(hcLook, 1.5.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(hcLook, 1.6.dp) >= 2.dp)

        val blockedBadgeSpec = resolveThemedDashedBorderSpec(
            look = hcLook,
            colorScheme = hcCs,
            color = hcCs.error,
            width = hcLook.emphasisBorderWidth(hcLook.controlBorderWidth.coerceAtLeast(1.5.dp)),
            dashLength = 6.dp,
            gapLength = 4.dp,
            preserveDashAsNonColorCue = true,
        )
        assertTrue("Blocked Area badge must preserve dashing in HC Terminal", blockedBadgeSpec.dashed)
        assertTrue("Blocked Area badge width must be >= 2dp in HC Terminal", blockedBadgeSpec.strokeWidth >= 2.dp)
    }

    @Test
    fun controllerSilhouetteBackdropTokensObeyTerminalAndHighContrastContracts() {
        val ink = Palettes.byKey("ink")
        val termStdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdLook = LookResolver.resolve(LayoutPacks.TERMINAL, termStdCs, termStdExtra, highContrast = false)

        assertEquals(termStdCs.primary, termStdLook.wireframeInactiveBorderColor(termStdCs))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 2.dp))

        val termHcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcLook = LookResolver.resolve(LayoutPacks.TERMINAL, termHcCs, termHcExtra, highContrast = true)

        assertEquals(termHcCs.primary, termHcLook.wireframeInactiveBorderColor(termHcCs))
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 2.dp) >= 2.dp)
    }
}
