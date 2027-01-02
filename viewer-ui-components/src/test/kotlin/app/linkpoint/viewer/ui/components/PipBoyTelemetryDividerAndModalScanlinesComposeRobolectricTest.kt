package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PipBoyTelemetryDividerAndModalScanlinesComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pipBoyToolPanelAndScreenHeaderRenderTelemetryDividerAndNonPipBoyOmitsIt() {
        var layoutKey by mutableStateOf("pipboy")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedScreenHeader(
                        title = "Inventory",
                        showDivider = true,
                    )
                    ThemedToolPanel(
                        title = "Nearby Radar",
                        subtitle = "Active scan",
                    ) {
                        Text("Panel content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("themed_screen_header_pipboy_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertIsDisplayed()

        layoutKey = LayoutPacks.POLISHED.key
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("themed_screen_header_pipboy_divider").assertDoesNotExist()
        composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertDoesNotExist()
    }

    @Test
    fun pipBoyAlertDialogRendersTelemetryDividerAndClippedScanlinesAndRemainsInteractive() {
        var layoutKey by mutableStateOf("pipboy")
        var crtEffectsEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var confirmClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.byKey(layoutKey),
                crtEffectsEnabled = crtEffectsEnabled,
                highContrastOverride = highContrast,
            ) {
                ThemedAlertDialog(
                    onDismissRequest = {},
                    title = { Text("Teleport Request") },
                    text = { Text("Teleport to Ahern Sandbox?") },
                    confirmButton = {
                        Button(
                            onClick = { confirmClicks += 1 },
                            modifier = Modifier.testTag("pipboy_dialog_confirm"),
                        ) {
                            Text("Confirm Teleport")
                        }
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()

        // Overlay must remain pointer-transparent so dialog actions stay clickable
        val _ = composeRule.onNodeWithTag("pipboy_dialog_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(1, confirmClicks)

        // Disabling CRT effects omits modal scanlines while retaining the telemetry divider
        crtEffectsEnabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertIsDisplayed()

        // High-contrast mode suppresses CRT scanlines even when crtEffectsEnabled is true
        crtEffectsEnabled = true
        highContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertIsDisplayed()

        // Switching to a non-Pip-Boy layout pack omits both Pip-Boy scanlines and telemetry divider
        highContrast = false
        layoutKey = LayoutPacks.POLISHED.key
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertDoesNotExist()
    }

    @Test
    fun pipBoyModalDialogWithDockedSheetSurfaceAndBottomSheetRespectCrtOverlayPolicy() {
        var layoutKey by mutableStateOf("pipboy")
        var crtEffectsEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var sheetActionClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.byKey(layoutKey),
                crtEffectsEnabled = crtEffectsEnabled,
                highContrastOverride = highContrast,
            ) {
                ThemedModalDialog(
                    onDismissRequest = {},
                    paneTitle = "Pip-Boy Sheet Host",
                ) {
                    ThemedDockedSheetSurface(
                        paneTitleText = "Nearby Avatars",
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Sheet body")
                            Button(
                                onClick = { sheetActionClicks += 1 },
                                modifier = Modifier.testTag("pipboy_sheet_action"),
                            ) {
                                Text("Inspect")
                            }
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()
        val _ = composeRule.onNodeWithText("Sheet body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pipboy_sheet_action").performClick()
        composeRule.waitForIdle()
        assertTrue("Sheet button must remain clickable under scanline overlay", sheetActionClicks == 1)

        crtEffectsEnabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()

        crtEffectsEnabled = true
        highContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()

        highContrast = false
        layoutKey = LayoutPacks.POLISHED.key
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun pipBoyThemedBottomSheetRendersClippedScanlinesAndOmitsWhenDisabled() {
        var crtEffectsEnabled by mutableStateOf(true)
        var layoutKey by mutableStateOf("pipboy")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.byKey(layoutKey),
                crtEffectsEnabled = crtEffectsEnabled,
            ) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Local Chat Tools",
                ) {
                    Text("Bottom sheet body")
                }
            }
        }

        val _ = composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()

        crtEffectsEnabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertIsDisplayed()

        crtEffectsEnabled = true
        layoutKey = LayoutPacks.POLISHED.key
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("panel_pipboy_telemetry_rule_divider").assertDoesNotExist()
    }
}
