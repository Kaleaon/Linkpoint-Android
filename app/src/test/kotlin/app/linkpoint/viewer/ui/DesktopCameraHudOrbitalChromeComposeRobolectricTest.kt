package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.ThemedLiquidGlassElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesktopCameraHudOrbitalChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudOrbitalHudRendersBeaconAndAccentBorderAcrossGlassAndHighContrastModes() {
        var currentPack by mutableStateOf(LayoutPacks.ORBITAL)
        var currentPaletteKey by mutableStateOf("orbital_dark")
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var capturedColorScheme by mutableStateOf<ColorScheme?>(null)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(currentPaletteKey),
                layout = currentPack,
                glassEffectsEnabled = glassEnabled,
                highContrastOverride = highContrast,
            ) {
                capturedColorScheme = MaterialTheme.colorScheme
                capturedLook = LocalLinkpointLook.current
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }

        val orbitalModes = listOf(
            Triple("frosted", true, false),
            Triple("glass-off", false, false),
            Triple("high-contrast", true, true),
        )
        for ((modeLabel, modeGlass, modeHighContrast) in orbitalModes) {
            composeRule.runOnIdle {
                currentPack = LayoutPacks.ORBITAL
                currentPaletteKey = "orbital_dark"
                glassEnabled = modeGlass
                highContrast = modeHighContrast
            }
            composeRule.waitForIdle()

            val cs = requireNotNull(capturedColorScheme)
            val look = requireNotNull(capturedLook)
            val expectedColor = resolveOrbitalCapsuleBorderColor(cs, highContrast = look.highContrast)
            val expectedStroke = look.borderStroke(
                color = expectedColor,
                width = resolveHighContrastShellRuleWidth(
                    layoutBorderWidth = LayoutPacks.ORBITAL.borderWidth,
                    controlBorderWidth = look.controlBorderWidth,
                ),
            )

            val beaconNode = composeRule.onNodeWithTag("desktop_camera_hud_orbital_beacon", useUnmergedTree = true)
                .assertIsDisplayed()
            val beaconBounds = beaconNode.getUnclippedBoundsInRoot()
            assertEquals("ORBITAL_HUD ($modeLabel) beacon width must be 8.dp", 8f, beaconBounds.width.value, 0.5f)
            assertEquals("ORBITAL_HUD ($modeLabel) beacon height must be 8.dp", 8f, beaconBounds.height.value, 0.5f)
            assertNull(
                "ORBITAL_HUD ($modeLabel) beacon must remain purely decorative with no TalkBack contentDescription",
                beaconNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
            )

            val hudNode = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed().fetchSemanticsNode()
            val observedBorders = hudNode.observedBorders()

            if (modeGlass && !modeHighContrast) {
                assertTrue(
                    "ORBITAL_HUD ($modeLabel) must avoid double border by suppressing Surface BorderModifierNodeElement under frosted glass",
                    observedBorders.isEmpty(),
                )
                val hudGlass = hudNode.layoutInfo.getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<ThemedLiquidGlassElement>()
                    .single()
                assertTrue("ORBITAL_HUD ($modeLabel) frosted rim must be enabled", hudGlass.drawRim)
                assertEquals("ORBITAL_HUD ($modeLabel) frosted rim border color", expectedColor, hudGlass.borderColor)
                assertEquals("ORBITAL_HUD ($modeLabel) frosted rim border width", expectedStroke.width, hudGlass.rimWidth)
            } else {
                val surfaceBorder = observedBorders.singleOrNull()
                assertNotNull("ORBITAL_HUD ($modeLabel) must render Surface BorderModifierNodeElement", surfaceBorder)
                assertEquals("ORBITAL_HUD ($modeLabel) Surface border color", expectedColor, surfaceBorder?.color)
                assertEquals("ORBITAL_HUD ($modeLabel) Surface border width", expectedStroke.width, surfaceBorder?.width)
            }
        }

        // LIQUID_GLASS must omit Orbital beacon and retain generic frosted glass rim without accent borderColor override
        composeRule.runOnIdle {
            currentPack = LayoutPacks.LIQUID_GLASS
            currentPaletteKey = "liquid_glass"
            glassEnabled = true
            highContrast = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_camera_hud_orbital_beacon", useUnmergedTree = true).assertDoesNotExist()
        val liquidHudNode = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed().fetchSemanticsNode()
        assertTrue(
            "LIQUID_GLASS camera HUD must not render Orbital Surface border under frosted glass",
            liquidHudNode.observedBorders().isEmpty(),
        )
        val liquidGlass = liquidHudNode.layoutInfo.getModifierInfo()
            .map { it.modifier }
            .filterIsInstance<ThemedLiquidGlassElement>()
            .single()
        assertTrue("LIQUID_GLASS camera HUD must retain generic frosted rim", liquidGlass.drawRim)
        assertNull("LIQUID_GLASS camera HUD must not override frosted rim with Orbital accent color", liquidGlass.borderColor)

        // Other non-Orbital packs must also omit the Orbital beacon
        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.LCARS, LayoutPacks.MAC_AQUA, LayoutPacks.WIN95, LayoutPacks.STARGATE)) {
            composeRule.runOnIdle {
                currentPack = pack
                currentPaletteKey = Palettes.ALL.first().key
                glassEnabled = true
                highContrast = false
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_camera_hud_orbital_beacon", useUnmergedTree = true).assertDoesNotExist()
        }
    }
}
