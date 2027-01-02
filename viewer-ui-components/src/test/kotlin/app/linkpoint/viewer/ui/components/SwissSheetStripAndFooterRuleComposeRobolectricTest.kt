package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwissSheetStripAndFooterRuleComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun standaloneSwissToolPanelKeeps4dpTopStripAndRenders1dpAnd2dpFooterDivider() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                ThemedToolPanel(
                    title = "Region Telemetry",
                    embeddedInSheet = false,
                    modifier = Modifier.fillMaxWidth(),
                    footer = {
                        Text("Footer action")
                    },
                ) {
                    Text("Panel body")
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_top_strip")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(4.dp)
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(1.dp)

        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_top_strip")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(4.dp)
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(2.dp)
    }

    @Test
    fun embeddedSwissToolPanelSuppressesTopStripAndKeepsSingleFooterDivider() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                ThemedToolPanel(
                    title = "Region Telemetry",
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                    footer = {
                        Text("Sheet footer action")
                    },
                ) {
                    Text("Sheet body")
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_top_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(1.dp)

        highContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_top_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(2.dp)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun titledSwissBottomSheetSuppressesTopStripAndUses1dpFooterRule() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SWISS,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(modifier = Modifier.fillMaxSize()) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Region Telemetry",
                        subtitle = "Ahern",
                        sheetState = sheetState,
                        playTransitionSound = false,
                        footer = {
                            Text("Apply")
                        },
                    ) {
                        Text("Body content")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_top_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(1.dp)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun untitledSwissBottomSheetFooterDividerUses1dpStandardAnd2dpHighContrast() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(modifier = Modifier.fillMaxSize()) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Untitled Sheet",
                        sheetState = sheetState,
                        playTransitionSound = false,
                        footer = {
                            Text("Close")
                        },
                    ) {
                        Text("Untitled sheet body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(1.dp)

        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(2.dp)
    }

    @Test
    fun nonSwissToolPanelKeepsSubtleFooterDivider() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                ThemedToolPanel(
                    title = "Polished Panel",
                    embeddedInSheet = false,
                    modifier = Modifier.fillMaxWidth(),
                    footer = {
                        Text("Footer action")
                    },
                ) {
                    Text("Body")
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(0.5.dp)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun m3ExpressiveToolPanelAndUntitledSheetOmitFooterDividerWhileTerminalPreservesIt() {
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var highContrast by mutableStateOf(false)
        var showUntitledSheet by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                if (showUntitledSheet) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    Surface(modifier = Modifier.fillMaxSize()) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            paneTitleText = "Untitled Footer Policy Sheet",
                            sheetState = sheetState,
                            playTransitionSound = false,
                            footer = {
                                Text("Close")
                            },
                        ) {
                            Text("Untitled body")
                        }
                    }
                } else {
                    ThemedToolPanel(
                        title = "Footer Policy Panel",
                        embeddedInSheet = false,
                        modifier = Modifier.fillMaxWidth(),
                        footer = {
                            Text("Footer action")
                        },
                    ) {
                        Text("Panel body")
                    }
                }
            }
        }

        // M3 Expressive tool panel omits footer divider in both standard and high-contrast modes.
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_footer_divider").assertDoesNotExist()

        highContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_footer_divider").assertDoesNotExist()

        // Terminal CRT tool panel preserves its subtle footer divider.
        activePack = LayoutPacks.TERMINAL
        highContrast = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()

        // M3 Expressive untitled bottom sheet omits footer divider in both standard and high-contrast modes.
        showUntitledSheet = true
        activePack = LayoutPacks.M3_EXPRESSIVE
        highContrast = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_sheet_footer_divider").assertDoesNotExist()

        highContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_sheet_footer_divider").assertDoesNotExist()

        // Terminal CRT untitled bottom sheet preserves its subtle footer divider.
        activePack = LayoutPacks.TERMINAL
        highContrast = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
    }

    @Test
    fun swissToolPanelTopStripIsInsetInwardByActiveBorderThickness() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                ThemedToolPanel(
                    title = "Swiss Inset Panel",
                    embeddedInSheet = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("swiss_inset_panel"),
                ) {
                    Text("Panel body")
                }
            }
        }

        composeRule.waitForIdle()
        val standardPanelBounds = composeRule.onNodeWithTag("swiss_inset_panel").getUnclippedBoundsInRoot()
        val standardStripBounds = composeRule.onNodeWithTag("tool_panel_top_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Standard Swiss panel top strip must be 4.dp tall",
            4f,
            (standardStripBounds.bottom - standardStripBounds.top).value,
            0.5f,
        )
        assertEquals(
            "Standard Swiss panel top strip must be inset 1.dp below top border",
            1f,
            (standardStripBounds.top - standardPanelBounds.top).value,
            0.5f,
        )

        highContrast = true
        composeRule.waitForIdle()
        val hcPanelBounds = composeRule.onNodeWithTag("swiss_inset_panel").getUnclippedBoundsInRoot()
        val hcStripBounds = composeRule.onNodeWithTag("tool_panel_top_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "High Contrast Swiss panel top strip must be full 4.dp tall",
            4f,
            (hcStripBounds.bottom - hcStripBounds.top).value,
            0.5f,
        )
        assertEquals(
            "High Contrast Swiss panel top strip must be inset 2.dp below 2.dp top border",
            2f,
            (hcStripBounds.top - hcPanelBounds.top).value,
            0.5f,
        )
        assertEquals(
            "High Contrast Swiss panel top strip must be inset 2.dp from start border",
            2f,
            (hcStripBounds.left - hcPanelBounds.left).value,
            0.5f,
        )
        assertEquals(
            "High Contrast Swiss panel top strip must be inset 2.dp from end border",
            2f,
            (hcPanelBounds.right - hcStripBounds.right).value,
            0.5f,
        )
    }

    @Test
    fun swissHighContrastDialogAndAlertDialogInset4dpTopStripBelow2dpBorder() {
        var showAlertDialog by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
                highContrastOverride = true,
            ) {
                if (!showAlertDialog) {
                    ThemedDialog(
                        title = "Swiss HC Dialog",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        topAccentBarTestTag = "swiss_hc_dialog_top_strip",
                        modifier = Modifier.testTag("swiss_hc_dialog_surface"),
                    ) {
                        Text("Dialog body")
                    }
                } else {
                    ThemedAlertDialog(
                        onDismissRequest = {},
                        title = { Text("Swiss HC Alert") },
                        text = { Text("Alert body") },
                        confirmButton = { Text("OK") },
                        playTransitionSound = false,
                        modifier = Modifier.testTag("swiss_hc_alert_surface"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val dialogBounds = composeRule.onNodeWithTag("swiss_hc_dialog_surface").getUnclippedBoundsInRoot()
        val dialogStripBounds = composeRule.onNodeWithTag("swiss_hc_dialog_top_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "High Contrast Swiss ThemedDialog top strip must be 4.dp tall",
            4f,
            (dialogStripBounds.bottom - dialogStripBounds.top).value,
            0.5f,
        )
        assertEquals(
            "High Contrast Swiss ThemedDialog top strip must be inset 2.dp below top border",
            2f,
            (dialogStripBounds.top - dialogBounds.top).value,
            0.5f,
        )

        showAlertDialog = true
        composeRule.waitForIdle()
        val alertBounds = composeRule.onNodeWithTag("swiss_hc_alert_surface").getUnclippedBoundsInRoot()
        val alertStripBounds = composeRule.onNodeWithTag("alert_dialog_top_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "High Contrast Swiss ThemedAlertDialog top strip must be 4.dp tall",
            4f,
            (alertStripBounds.bottom - alertStripBounds.top).value,
            0.5f,
        )
        assertEquals(
            "High Contrast Swiss ThemedAlertDialog top strip must be inset 2.dp below top border",
            2f,
            (alertStripBounds.top - alertBounds.top).value,
            0.5f,
        )
    }

    @Test
    fun stargateToolPanelRenders8dpTacticalFooterRuleInStandardAndHighContrastModes() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.STARGATE,
                highContrastOverride = highContrast,
            ) {
                ThemedToolPanel(
                    title = "Gate Telemetry",
                    embeddedInSheet = false,
                    modifier = Modifier.fillMaxWidth(),
                    footer = {
                        Text("Engage")
                    },
                ) {
                    Text("Chevron status")
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(8.dp)

        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(8.dp)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun stargateTitledAndUntitledBottomSheetsRender8dpTacticalFooterRule() {
        var showUntitledSheet by mutableStateOf(false)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.STARGATE,
                highContrastOverride = highContrast,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (showUntitledSheet) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            paneTitleText = "Untitled Stargate Sheet",
                            sheetState = sheetState,
                            playTransitionSound = false,
                            footer = {
                                Text("Close")
                            },
                        ) {
                            Text("Untitled sheet body")
                        }
                    } else {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            title = "Gate Diagnostics",
                            subtitle = "P3X-888",
                            sheetState = sheetState,
                            playTransitionSound = false,
                            footer = {
                                Text("Apply")
                            },
                        ) {
                            Text("Titled sheet body")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(8.dp)

        showUntitledSheet = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(8.dp)

        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(8.dp)
    }
}
