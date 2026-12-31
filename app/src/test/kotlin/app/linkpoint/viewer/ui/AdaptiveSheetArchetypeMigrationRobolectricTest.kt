package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AdaptiveSheetArchetypeMigrationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleTextureItem(): InventoryItem = InventoryItem(
        id = UUID.fromString("aaaaaaaa-1111-4222-8333-444444444444"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "Test Snapshot Texture",
        assetType = 0,
        invType = 0,
        description = "Snapshot",
        assetId = UUID.fromString("bbbbbbbb-1111-4222-8333-444444444444"),
    )

    private fun sampleScriptItem(): InventoryItem = InventoryItem(
        id = UUID.fromString("cccccccc-1111-4222-8333-444444444444"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "Studio Test Script",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
    )

    @Test
    fun inventoryTexturePreviewRendersInContentReaderSheetOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = sampleTextureItem(),
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_texture_preview_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun inventoryTexturePreviewRendersInContentReaderSheetOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = sampleTextureItem(),
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_texture_preview_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun inventoryTexturePreviewRendersInContentReaderSheetOnDesktop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = sampleTextureItem(),
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_texture_preview_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-land")
    fun lslScriptEditorRendersInCreativeStudioSheetAndGuardsDirtyClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dismissed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleScriptItem(),
                    onDismiss = { dismissed = true },
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_close_button").assertIsDisplayed()
        composeRule.onNodeWithTag("lsl_source_input").performTextInput("// unsaved edit\n")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_close_button").performClick()
        composeRule.waitForIdle()
        assertFalse("Dirty LSL script editor must block immediate dismissal on close", dismissed)
    }

    @Test
    fun eepEditorSwitchesToTwoColumnLayoutWhenCreativeStudioSpecEnablesTwoColumn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wideSpec = resolveAdaptiveSheetSpec(
            windowWidthDp = 960.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            windowHeightDp = 720.dp,
        )
        assertTrue("Expected CREATIVE_STUDIO at 960dp to enable twoColumn", wideSpec.twoColumn)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalAdaptiveSheetSpec provides wideSpec) {
                    Box(modifier = Modifier.size(900.dp, 680.dp)) {
                        EepEditorDialog(
                            host = app.host,
                            onDismiss = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_editor_two_column").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_close_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-land")
    fun bomLayerManagerUsesTwoColumnCreativeStudioLayoutInWideContainer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(900.dp, 700.dp)) {
                    BomLayerManagerTab(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bom_layer_manager_two_column").assertIsDisplayed()
    }
}
