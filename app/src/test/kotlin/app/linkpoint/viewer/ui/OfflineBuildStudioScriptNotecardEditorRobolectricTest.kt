package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@RunWith(RobolectricTestRunner::class)
class OfflineBuildStudioScriptNotecardEditorRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun offlineStarterSourceMatchesLslScriptEditorLogicDefault() {
        assertEquals(
            LslScriptEditorLogic.DEFAULT_LSL_SOURCE,
            OfflineSceneBuildBackend.DEFAULT_OFFLINE_LSL_SOURCE,
        )
    }

    @Test
    fun offlineContentsTabEnablesScriptEditAndNotecardReadAndSupportsEditSaveUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        assertTrue(backend.createTaskNotecard(prim.localId, "Build Plan"))

        var editingScript by mutableStateOf<OfflineTaskContentTarget?>(null)
        var viewingNotecard by mutableStateOf<OfflineTaskContentTarget?>(null)
        var editingNotecard by mutableStateOf<OfflineTaskContentTarget?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(app.host.palette.value)) {
                val items = state.taskInventoryFor(prim.localId)
                Column {
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = prim,
                        inspectInfo = state.inspectInfoFor(prim.localId),
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        onEditScript = { item ->
                            editingScript = OfflineTaskContentTarget(prim.localId, item.itemId)
                        },
                        onViewNotecard = { item ->
                            viewingNotecard = OfflineTaskContentTarget(prim.localId, item.itemId)
                        },
                    )
                }
                OfflineBuildStudioContentEditorsHost(
                    state = state,
                    backend = backend,
                    editingScriptTarget = editingScript,
                    viewingNotecardTarget = viewingNotecard,
                    editingNotecardTarget = editingNotecard,
                    onDismissScriptEditor = { editingScript = null },
                    onDismissNotecardReader = { viewingNotecard = null },
                    onOpenNotecardEditor = { editingNotecard = it },
                    onDismissNotecardEditor = { editingNotecard = null },
                    onStatus = { _, _ -> },
                )
            }
        }

        // Tap New Script -> Edit button is enabled, while Run/Stop/Reset stay disabled offline.
        composeRule.onNodeWithTag("contents_new_script").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("contents_script_toggle_running").assertIsNotEnabled()
        composeRule.onNodeWithTag("contents_script_reset").assertIsNotEnabled()
        composeRule.onNodeWithTag("contents_edit_script")
            .assertIsEnabled()
            .assertTextContains(app.getString(BuildStudioR.string.world_build_studio_edit))
            .performClick()
        composeRule.waitForIdle()

        // Offline script editor opens with starter LSL text.
        composeRule.onNodeWithTag("offline_script_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_script_editor_input")
            .assertTextContains("Hello, Avatar!", substring = true)

        // Edit text -> dismiss prompts discard confirmation -> keep editing -> save.
        val updatedScript = "default { state_entry() { llSay(0, \"Offline Saved\"); } }"
        composeRule.onNodeWithTag("offline_script_editor_input").performTextReplacement(updatedScript)
        composeRule.onNodeWithTag("offline_script_editor_cancel").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_script_editor_discard_confirm").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_script_editor_discard_keep").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_script_editor_save").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val scriptItem = state.taskInventoryFor(prim.localId).single { it.isScript }
        assertEquals(updatedScript, backend.taskScriptSourceFor(scriptItem))

        // Undo & Redo in OfflineBuildStudioState restore previous/updated script text.
        assertNotNull(state.undo())
        assertEquals(OfflineSceneBuildBackend.DEFAULT_OFFLINE_LSL_SOURCE, backend.taskScriptSourceFor(scriptItem))
        assertNotNull(state.redo())
        assertEquals(updatedScript, backend.taskScriptSourceFor(scriptItem))

        // Tap Read on staged notecard -> opens NotecardReaderBottomSheet -> tap Edit -> save.
        composeRule.onNodeWithTag("contents_read_notecard").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_notecard_reader_modal").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_notecard_edit_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_notecard_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_notecard_editor_input").performTextInput("Offline build note")
        composeRule.onNodeWithTag("offline_notecard_editor_save").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val noteItem = state.taskInventoryFor(prim.localId).single { it.isNotecard }
        assertEquals("Offline build note", backend.taskNotecardBodyFor(noteItem))
    }

    @Test
    fun lockedOfflinePrimOpensScriptAndNotecardInReadOnlyMode() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        assertTrue(backend.createTaskScript(prim.localId, "LockedScript"))
        assertTrue(backend.createTaskNotecard(prim.localId, "LockedNote"))
        val noteItem = state.taskInventoryFor(prim.localId).single { it.isNotecard }
        assertTrue(backend.updateTaskNotecardBody(prim.localId, noteItem.itemId, "Read-only build notes"))

        // Lock the prim.
        val info = state.inspectInfoFor(prim.localId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = prim.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = info.ownerMask and InventoryPermissions.PERM_MOVE.inv(),
                previousMask = info.ownerMask,
            ),
        )

        var editingScript by mutableStateOf<OfflineTaskContentTarget?>(null)
        var viewingNotecard by mutableStateOf<OfflineTaskContentTarget?>(null)
        var editingNotecard by mutableStateOf<OfflineTaskContentTarget?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(app.host.palette.value)) {
                val items = state.taskInventoryFor(prim.localId)
                Column {
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = prim,
                        inspectInfo = state.inspectInfoFor(prim.localId),
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        onEditScript = { item ->
                            editingScript = OfflineTaskContentTarget(prim.localId, item.itemId)
                        },
                        onViewNotecard = { item ->
                            viewingNotecard = OfflineTaskContentTarget(prim.localId, item.itemId)
                        },
                    )
                }
                OfflineBuildStudioContentEditorsHost(
                    state = state,
                    backend = backend,
                    editingScriptTarget = editingScript,
                    viewingNotecardTarget = viewingNotecard,
                    editingNotecardTarget = editingNotecard,
                    onDismissScriptEditor = { editingScript = null },
                    onDismissNotecardReader = { viewingNotecard = null },
                    onOpenNotecardEditor = { editingNotecard = it },
                    onDismissNotecardEditor = { editingNotecard = null },
                    onStatus = { _, _ -> },
                )
            }
        }

        // Locked prim switches script button label to "Inspect" and opens read-only modal.
        composeRule.onNodeWithTag("contents_edit_script")
            .assertIsEnabled()
            .assertTextContains(app.getString(BuildStudioR.string.world_build_studio_inspect))
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_script_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_script_editor_read_only_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_script_editor_locked_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_script_editor_save").assertDoesNotExist()
        composeRule.onNodeWithTag("offline_script_editor_cancel").performClick()
        composeRule.waitForIdle()

        // Locked prim opens NotecardReaderBottomSheet with body text and no Edit button.
        composeRule.onNodeWithTag("contents_read_notecard").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_notecard_reader_modal").assertIsDisplayed()
        composeRule.onNodeWithTag("notecard_reader_body_text")
            .assertTextContains("Read-only build notes", substring = true)
        composeRule.onNodeWithTag("inventory_notecard_edit_button").assertDoesNotExist()
    }

    @Test
    fun offlineNotecardEditorEnforcesUtf8ByteLimitAndDiscardPrompt() {
        var dismissed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(app.host.palette.value)) {
                OfflineNotecardEditorModal(
                    notecardName = "Notes",
                    initialBody = "Initial",
                    readOnly = false,
                    onDismiss = { dismissed = true },
                    onSave = { _, _ -> true },
                )
            }
        }

        val overLimitText = "x".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES + 10)
        composeRule.onNodeWithTag("offline_notecard_editor_input").performTextClearance()
        composeRule.onNodeWithTag("offline_notecard_editor_input").performTextReplacement(overLimitText)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_notecard_editor_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("offline_notecard_editor_error").assertIsDisplayed()

        // Dismissing with unsaved changes shows discard dialog.
        composeRule.onNodeWithTag("offline_notecard_editor_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("offline_notecard_editor_discard_confirm").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_notecard_editor_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }
}
