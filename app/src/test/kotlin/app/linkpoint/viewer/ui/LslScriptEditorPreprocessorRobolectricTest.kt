package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LslScriptEditorPreprocessorRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleScript(): InventoryItem = InventoryItem(
        id = UUID.fromString("33333333-4444-4555-8666-777777777777"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "DoorController.lsl",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
    )

    @Test
    fun sourceAndPreprocessedTabsToggleAndRenderExpandedOutput() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(
                enabled = true,
                optimizerEnabled = true,
                switchStatementEnabled = true,
                lazyListsEnabled = true,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Tabs and Preprocessor toolbar control are visible for LSL scripts.
        val _ = composeRule.onNodeWithTag("lsl_editor_tab_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_tab_source").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_tab_preprocessed").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_preprocessor_options_button").assertIsDisplayed()

        // Enter source with a #define macro and switch to Preprocessed tab.
        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        sourceInput.performTextClearance()
        sourceInput.performTextInput(
            "#define DOOR_CHANNEL 42\n" +
                "default { state_entry() { llSay(DOOR_CHANNEL, \"open\"); } }\n",
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_tab_preprocessed").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                val _ = composeRule.onNodeWithTag("lsl_preprocessed_code_text").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Summary strip with Optimizer/switch()/Lazy lists chips is visible on Preprocessed tab.
        val _ = composeRule.onNodeWithTag("lsl_preprocessor_summary_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_preproc_chip_optimizer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_preproc_chip_switch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_preproc_chip_lazy_lists").assertIsDisplayed()

        // Expanded code replaces DOOR_CHANNEL with 42 and shows read-only status bar.
        val _ = composeRule.onNodeWithTag("lsl_preprocessed_code_text").assertTextContains("42", substring = true)
        val _ = composeRule.onNodeWithTag("lsl_preprocessed_status_bar").assertIsDisplayed()

        // Toggle options popover and verify menu renders.
        val _ = composeRule.onNodeWithTag("lsl_preprocessor_options_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_preproc_menu_enable").assertIsDisplayed()
    }

    @Test
    fun settingsPanelTogglesUpdateHostPreprocessorConfig() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.updateLslPreprocessorConfig { LslPreprocessorConfig() }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslPreprocessorSettingsPanel(
                    host = app.host,
                    accentColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                    collapsible = false,
                    expanded = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_lsl_preproc_enabled_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(app.host.lslPreprocessorConfig.value.enabled)

        val _ = composeRule.onNodeWithTag("settings_lsl_preproc_optimizer_toggle").performClick()
        val _ = composeRule.onNodeWithTag("settings_lsl_preproc_switch_toggle").performClick()
        val _ = composeRule.onNodeWithTag("settings_lsl_preproc_lazy_lists_toggle").performClick()
        composeRule.waitForIdle()

        val cfg = app.host.lslPreprocessorConfig.value
        assertTrue(cfg.optimizerEnabled)
        assertTrue(cfg.switchStatementEnabled)
        assertTrue(cfg.lazyListsEnabled)
    }
}
