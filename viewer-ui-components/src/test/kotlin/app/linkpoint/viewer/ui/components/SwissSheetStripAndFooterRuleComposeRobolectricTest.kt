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
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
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
}
