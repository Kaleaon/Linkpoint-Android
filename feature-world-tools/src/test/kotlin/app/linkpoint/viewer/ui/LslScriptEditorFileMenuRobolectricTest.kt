package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LslScriptEditorFileMenuRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleInventoryScript(ownerMask: Long = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY): InventoryItem = InventoryItem(
        id = UUID.fromString("11111111-2222-4333-8444-555555555555"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "door_controller.lsl",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
        ownerMask = ownerMask,
    )

    private fun sampleTaskScript(ownerMask: Long): TaskInventoryItem = TaskInventoryItem(
        itemId = UUID.fromString("22222222-3333-4444-8555-666666666666"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000002"),
        assetId = UUID.fromString("33333333-4444-4555-8666-777777777777"),
        name = "prim_script.lsl",
        description = "",
        assetType = 10,
        invType = 10,
        ownerMask = ownerMask,
    )

    @Test
    fun fileMenuButtonHas48dpTouchTargetAndEnablesLoadAndSaveOffline() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val menuBtn = composeRule.onNodeWithTag("lsl_file_menu_button")
        val _ = menuBtn.assertIsDisplayed()
        val bounds = menuBtn.getUnclippedBoundsInRoot()
        assertTrue("Expected >= 48dp width, got ${bounds.width}", bounds.width >= 48.dp)
        assertTrue("Expected >= 48dp height, got ${bounds.height}", bounds.height >= 48.dp)

        val _ = menuBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_file_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_file_load_item").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_file_save_item").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun readOnlyScriptDisablesLoadAndSaveFileActions() {
        val perms = ScriptFileTransferLogic.resolvePermissions(
            canShowEditorTools = true,
            readOnly = true,
            canCopy = true,
            activeTab = LslEditorTab.SOURCE,
            isLslTarget = true,
            preprocessorEnabled = true,
            hasPreprocessedOutput = true,
            preprocessorRunning = false,
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptEditorToolbar(
                    activeLanguageLabel = "LSL · Mono",
                    canShowEditorTools = true,
                    readOnly = true,
                    canUndo = false,
                    canRedo = false,
                    availableSnippets = emptyList(),
                    showSearchToolbar = false,
                    lintErrorCount = 0,
                    lintWarningCount = 0,
                    lintBannerExpanded = false,
                    showDictateButton = false,
                    isDictating = false,
                    onToggleLintBanner = {},
                    onToggleDictation = {},
                    onUndo = {},
                    onRedo = {},
                    onInsertSnippet = {},
                    onToggleSearch = {},
                    canLoadFromFile = perms.canLoadFromFile,
                    canSaveToFile = perms.canSaveToFile,
                    showSavePreprocessed = perms.showSavePreprocessed,
                    canSavePreprocessed = perms.canSavePreprocessed,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_file_menu_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_file_load_item").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lsl_file_save_item").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lsl_file_save_preprocessed_item").assertIsNotEnabled()
    }

    @Test
    fun noCopyScriptDisablesSaveWhileAllowingLoad() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = UUID.fromString("44444444-5555-4666-8777-888888888888"),
                    scriptItem = sampleTaskScript(ownerMask = InventoryPermissions.PERM_MODIFY),
                    onDismiss = {},
                    canModify = true,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_file_menu_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_file_load_item").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_file_save_item").assertIsNotEnabled()
    }

    @Test
    fun taskRestrictedReadOnlyHidesFileMenuButton() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = UUID.fromString("44444444-5555-4666-8777-888888888888"),
                    scriptItem = sampleTaskScript(ownerMask = 0L),
                    onDismiss = {},
                    canModify = false,
                    isNewScript = false,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lsl_file_menu_button").assertDoesNotExist()
    }

    @Test
    fun dirtyBufferShowsConfirmDestructiveDialogBeforeLoadFromFile() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Make editor dirty
        composeRule.onNodeWithTag("lsl_source_input").performTextInput("// edit\n")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_file_menu_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_file_load_item").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_file_overwrite_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_file_overwrite_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lsl_file_overwrite_confirm").assertDoesNotExist()
    }
}
