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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class SettingsCanvasStrokeTokenMigrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun readFeatureSettingsSource(fileName: String): String {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/$fileName"),
            File("feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/$fileName"),
        )
        return candidates.first { it.isFile }.readText()
    }

    @Test
    fun blockedAreaBadgeAndControllerRingAndHudPreviewUseSharedStrokeResolvers() {
        val privacySource = readFeatureSettingsSource("SettingsChatAndPrivacySections.kt")
        assertTrue(
            "SettingsChatAndPrivacySections.kt must use themedDashedBorder for Blocked Area badge",
            privacySource.contains(".themedDashedBorder("),
        )
        assertTrue(
            "SettingsChatAndPrivacySections.kt must preserve non-color dashing on Blocked Area badge",
            privacySource.contains("preserveDashAsNonColorCue = true"),
        )
        assertTrue(
            "SettingsChatAndPrivacySections.kt must resolve 10dp circle stroke via resolveThemedCanvasStrokeWidth",
            privacySource.contains("resolveThemedCanvasStrokeWidth("),
        )
        assertFalse(
            "SettingsChatAndPrivacySections.kt must not hardcode 1.5.dp.toPx() or 1.6.dp.toPx() strokes",
            privacySource.contains("1.5.dp.toPx()") || privacySource.contains("1.6.dp.toPx()"),
        )

        val controllerSource = readFeatureSettingsSource("ControllerMappingDiagram.kt")
        assertTrue(
            "ControllerMappingDiagram.kt must resolve idle ring color via wireframeInactiveBorderColor",
            controllerSource.contains("look.wireframeInactiveBorderColor(contentCs)"),
        )
        assertTrue(
            "ControllerMappingDiagram.kt must resolve stick ring stroke via resolveThemedCanvasStrokeWidth",
            controllerSource.contains("resolveThemedCanvasStrokeWidth("),
        )
        assertFalse(
            "ControllerMappingDiagram.kt must not hardcode Stroke(1.5.dp.toPx())",
            controllerSource.contains("Stroke(1.5.dp.toPx())"),
        )

        val hudControlsSource = readFeatureSettingsSource("HudOverlayLayoutControls.kt")
        assertTrue(
            "HudOverlayLayoutControls.kt must use previewStyle.safeAreaStrokeWidth",
            hudControlsSource.contains("previewStyle.safeAreaStrokeWidth"),
        )
        assertTrue(
            "HudOverlayLayoutControls.kt must use previewStyle.indicatorStrokeWidth",
            hudControlsSource.contains("previewStyle.indicatorStrokeWidth"),
        )
        assertFalse(
            "HudOverlayLayoutControls.kt must not hardcode 1.25.dp.toPx() safeArea stroke",
            hudControlsSource.contains("width = 1.25.dp.toPx()"),
        )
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
}
