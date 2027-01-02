package app.linkpoint.viewer.ui

import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PersonaStudioComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(host: ViewerHost, fieldName: String, value: T) {
        val field = host.session.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(host.session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun prepareConnectedHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        // Roleplay personas are account-scoped: save/activate/delete only
        // take effect inside a connected scope for the current avatar on
        // the active grid. Setting CONNECTED alone left these tests
        // depending on whatever scope a previous suite established on the
        // shared host. Establish a fresh scope the way production does
        // (selfId + CONNECTED, then explicit load); a new avatar id per
        // test also guarantees an empty persona list, which every test
        // here asserts exactly.
        val avatarId = UUID.randomUUID()
        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking")
        selfIdField.isAccessible = true
        selfIdField.set(host.session, avatarId)
        setSessionFlow(host, "_state", ConnectionState.CONNECTED)
        host.loadRoleplayPersonasForAvatar(avatarId)
        return host
    }

    private fun seedOutfitsAndAoSets(
        host: ViewerHost,
        outfitCount: Int = 18,
        aoSetCount: Int = 18,
    ): Pair<List<Pair<UUID, String>>, List<Pair<String, String>>> {
        val rootId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val myOutfitsId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val folders = linkedMapOf(
            rootId to InventoryFolder(id = rootId, parentId = UUID(0, 0), name = "My Inventory", typeDefault = 8, version = 1),
            myOutfitsId to InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
        )
        val outfitPairs = mutableListOf<Pair<UUID, String>>()
        for (i in 1..outfitCount) {
            val id = UUID(0L, 100L + i)
            val name = if (i == 15) "Outfit 15 Winter Cloak" else "Outfit %02d".format(i)
            folders[id] = InventoryFolder(id = id, parentId = myOutfitsId, name = name, typeDefault = 47, version = 1)
            outfitPairs += id to name
        }
        setSessionFlow(host, "_inventory", InventoryState(rootId = rootId, folders = folders))

        val aoPairs = mutableListOf<Pair<String, String>>()
        for (i in 1..aoSetCount) {
            val name = if (i == 16) "AO 16 Royal Guard" else "AO Set %02d".format(i)
            host.createAoSet(name)
        }
        for (set in host.aoProfile.value.sets) {
            aoPairs += set.id to set.name
        }
        return outfitPairs to aoPairs
    }

    @Test
    fun deleteButtonOpensConfirmationDialogAndDismissKeepsPersonaIntact() {
        val host = prepareConnectedHost()
        val persona = RoleplayPersona(id = "persona-1", displayName = "Captain Lyra")
        host.saveRoleplayPersona(persona)
        host.activateRoleplayPersona(persona)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PersonaStudioSheet(
                    host = host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_delete_persona-1").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_delete_confirm").assertIsDisplayed()
        composeRule.onNodeWithTag("persona_delete_dismiss").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Permanently delete active persona \"Captain Lyra\"?",
            substring = true,
        ).assertIsDisplayed()
        assertEquals(listOf(persona), host.roleplayPersonas.value)
        assertEquals("persona-1", host.activeRoleplayPersonaId.value)

        composeRule.onNodeWithTag("persona_delete_dismiss").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_delete_confirm").assertDoesNotExist()
        assertEquals(listOf(persona), host.roleplayPersonas.value)
        assertEquals("persona-1", host.activeRoleplayPersonaId.value)
    }

    @Test
    fun confirmingDeleteRemovesActivePersonaAndClearsActiveId() {
        val host = prepareConnectedHost()
        val persona = RoleplayPersona(id = "persona-active", displayName = "Archivist Vex")
        host.saveRoleplayPersona(persona)
        host.activateRoleplayPersona(persona)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PersonaStudioSheet(
                    host = host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_delete_persona-active").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("active persona", substring = true, ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithTag("persona_delete_confirm").performClick()
        composeRule.waitForIdle()

        assertEquals(emptyList<RoleplayPersona>(), host.roleplayPersonas.value)
        assertNull(host.activeRoleplayPersonaId.value)
    }

    @Test
    fun searchablePickerSelectsOutfitAndAoPastIndex12AndShowsEmptySearch() {
        val host = prepareConnectedHost()
        val (outfits, aoSets) = seedOutfitsAndAoSets(host, outfitCount = 18, aoSetCount = 18)
        val outfit15 = outfits[14]
        val ao16 = aoSets.first { it.second == "AO 16 Royal Guard" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PersonaStudioSheet(
                    host = host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_studio_new_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_editor_name").performTextInput("Winter Envoy")

        // Open outfit picker, test empty-search state, then filter case-insensitively to item #15
        composeRule.onNodeWithTag("persona_editor_outfit_selector").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_outfit_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("persona_outfit_picker_search").performTextInput("zzzz-no-match")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_outfit_picker_empty").assertIsDisplayed()

        composeRule.onNodeWithTag("persona_outfit_picker_search").performTextClearance()
        composeRule.onNodeWithTag("persona_outfit_picker_search").performTextInput("winter cloak")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_outfit_picker_option_${outfit15.first}").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_editor_outfit_selector")
            .assertTextContains(outfit15.second)

        // Open AO picker and select item past index 12
        composeRule.onNodeWithTag("persona_editor_ao_selector").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_ao_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("persona_ao_picker_search").performTextInput("royal guard")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_ao_picker_option_${ao16.first}").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_editor_ao_selector")
            .assertTextContains(ao16.second)

        composeRule.onNodeWithTag("persona_editor_save").performScrollTo().performClick()
        composeRule.waitForIdle()

        val saved = host.roleplayPersonas.value.single()
        assertEquals("Winter Envoy", saved.displayName)
        assertEquals(outfit15.first, saved.outfitFolderId)
        assertEquals(outfit15.second, saved.outfitFolderName)
        assertEquals(ao16.first, saved.aoSetId)
        assertEquals(ao16.second, saved.aoSetName)
    }

    @Test
    fun editingPersonaWithItemsPastIndex12DisplaysHighlightsPreservesAndClearsSelection() {
        val host = prepareConnectedHost()
        val (outfits, aoSets) = seedOutfitsAndAoSets(host, outfitCount = 18, aoSetCount = 18)
        val outfit15 = outfits[14]
        val ao16 = aoSets.first { it.second == "AO 16 Royal Guard" }
        val existing = RoleplayPersona(
            id = "persona-edit",
            displayName = "Lady Rowan",
            outfitFolderId = outfit15.first,
            outfitFolderName = outfit15.second,
            aoSetId = ao16.first,
            aoSetName = ao16.second,
        )
        host.saveRoleplayPersona(existing)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PersonaStudioSheet(
                    host = host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_edit_persona-edit").performClick()
        composeRule.waitForIdle()

        // Both linked names past index 12 are immediately displayed on the selector rows
        composeRule.onNodeWithTag("persona_editor_outfit_selector")
            .assertTextContains(outfit15.second)
        composeRule.onNodeWithTag("persona_editor_ao_selector")
            .assertTextContains(ao16.second)

        // Opening the outfit picker highlights the currently selected item when searched
        composeRule.onNodeWithTag("persona_editor_outfit_selector").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_outfit_picker_search").performTextInput("Winter Cloak")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_outfit_picker_option_${outfit15.first}")
            .assertIsSelected()
        composeRule.onNodeWithTag("persona_outfit_picker_option_${outfit15.first}_selected", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("persona_outfit_picker_option_${outfit15.first}").performClick()
        composeRule.waitForIdle()

        // Edit only titler channel/command and save -> outfit & AO past index 12 are preserved
        composeRule.onNodeWithTag("persona_editor_titler_channel").performScrollTo().performTextInput("7")
        composeRule.onNodeWithTag("persona_editor_titler_command").performScrollTo().performTextInput("title Rowan")
        composeRule.onNodeWithTag("persona_editor_save").performScrollTo().performClick()
        composeRule.waitForIdle()

        val updated = host.roleplayPersonas.value.single()
        assertEquals(outfit15.first, updated.outfitFolderId)
        assertEquals(outfit15.second, updated.outfitFolderName)
        assertEquals(ao16.first, updated.aoSetId)
        assertEquals(ao16.second, updated.aoSetName)
        assertEquals(7, updated.titlerChannel)
        assertEquals("title Rowan", updated.titlerCommand)

        // Re-open edit and clear outfit selection with one tap
        composeRule.onNodeWithTag("persona_edit_persona-edit").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_editor_outfit_clear").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_editor_outfit_selector").assertTextContains("None")
        composeRule.onNodeWithTag("persona_editor_save").performScrollTo().performClick()
        composeRule.waitForIdle()

        val cleared = host.roleplayPersonas.value.single()
        assertNull(cleared.outfitFolderId)
        assertNull(cleared.outfitFolderName)
        assertEquals(ao16.first, cleared.aoSetId)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun cleanEditorDismissesImmediatelyAndDirtyEditorPromptsOnScrimAndBack() {
        val host = prepareConnectedHost()
        var open by mutableStateOf(true)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (open) {
                    PersonaStudioSheet(
                        host = host,
                        onDismiss = {
                            dismissCount++
                            open = false
                        },
                        onOpenIcLogExport = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Open new persona editor without typing -> clean draft dismisses immediately on scrim tap.
        val _ = composeRule.onNodeWithTag("persona_studio_new_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("persona_editor_form").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertFalse(open)
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()

        // Re-open, enter persona name -> dirty draft blocks scrim tap and prompts before discarding.
        composeRule.runOnUiThread { open = true }
        composeRule.waitForIdle()
        val sheetDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        val _ = composeRule.onNodeWithTag("persona_studio_new_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persona_editor_name").performTextInput("Captain Solis")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertTrue(open)
        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()

        // Keep Editing keeps the sheet and draft intact.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()
        assertTrue(open)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("persona_editor_name").assertTextContains("Captain Solis")

        // Back press while dirty opens confirmation, and Confirm discards cleanly.
        composeRule.runOnUiThread {
            sheetDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(open)
        assertEquals(2, dismissCount)
    }
}
