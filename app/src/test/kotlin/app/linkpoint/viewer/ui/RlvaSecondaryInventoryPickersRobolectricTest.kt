package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Robolectric Compose tests verifying that RLVa `@showinv=n` gates all six secondary
 * inventory pickers and studio sheets (`WorldAoDrawer`, `UiSoundInventoryPickerDialog`,
 * `MyEnvironmentsPickerSheet`, `RoutinesAndRulesDialog`, `PersonaStudioSheet`, and
 * `InventoryLinkManagerSheet`), suppresses folder fetches, reacts immediately to mid-session
 * `@showinv=n` locks, preserves non-inventory controls, and keeps emergency RLVa release controls
 * reachable.
 */
@RunWith(RobolectricTestRunner::class)
class RlvaSecondaryInventoryPickersRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun configureViewport() {
        RuntimeEnvironment.setQualifiers("w480dp-h1400dp")
    }

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setLandmarks(
        host: ViewerHost,
        landmarks: List<InventoryItem>,
        resolved: Map<UUID, ResolvedLandmark>,
    ) {
        val allField = ViewerSession::class.java.getDeclaredField("_allLandmarks").apply {
            isAccessible = true
        }
        val allFlow = allField.get(host.session) as MutableStateFlow<List<InventoryItem>>
        allFlow.value = landmarks

        val resolvedField = ViewerSession::class.java.getDeclaredField("_resolvedLandmarks").apply {
            isAccessible = true
        }
        val resolvedFlow = resolvedField.get(host.session) as MutableStateFlow<Map<UUID, ResolvedLandmark>>
        resolvedFlow.value = resolved
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("cccc0000-0000-4000-8000-000000000002")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitNodeWithText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun worldAoDrawerLocksAnimAndNotecardPickersUnderShowInvWhileKeepingNonInventoryControls() {
        val host = createHost("rlva_world_ao_drawer_test")
        val rootId = UUID.randomUUID()
        val animFolderId = UUID.randomUUID()
        val notecardFolderId = UUID.randomUUID()
        val animItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = animFolderId,
            name = "Secret Stand Anim",
            assetType = InventoryActionLogic.ASSET_ANIMATION,
            invType = 19,
            description = "Personal anim",
            assetId = UUID.randomUUID(),
        )
        val notecardItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = notecardFolderId,
            name = "Secret ZHAO Card",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "AO card",
            assetId = UUID.randomUUID(),
        )
        setInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    animFolderId to InventoryFolder(animFolderId, rootId, "Animations", InventoryActionLogic.ASSET_ANIMATION, 1),
                    notecardFolderId to InventoryFolder(notecardFolderId, rootId, "Notecards", InventoryActionLogic.ASSET_NOTECARD, 1),
                ),
                items = mapOf(
                    animFolderId to listOf(animItem),
                    notecardFolderId to listOf(notecardItem),
                ),
                loaded = setOf(rootId),
            ),
        )
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                WorldAoDrawer(host = host, onClose = {})
            }
        }

        // Non-inventory controls stay usable under @showinv=n.
        val _ = composeRule.onNodeWithTag("ao_master_toggle").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("ao_set_management_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ao_new_set_button").performScrollTo().assertIsDisplayed().assertIsEnabled()

        // Opening the animation picker shows the locked modal and exposes no animations.
        val _ = composeRule.onNodeWithTag("ao_slot_details_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ao_add_animation_button").performScrollTo().performClick()
        awaitNodeWithTag("ao_anim_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("ao_anim_picker_dialog").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret Stand Anim").fetchSemanticsNodes().isEmpty())

        // Emergency clear unlocks reactively.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed().performClick()
        awaitNodeWithTag("ao_anim_picker_dialog")
        awaitNodeWithText("Secret Stand Anim")

        // Mid-session @showinv=n immediately switches back to the locked modal.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("ao_anim_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("ao_anim_picker_dialog").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret Stand Anim").fetchSemanticsNodes().isEmpty())

        // Close animation picker and verify notecard picker is also locked.
        val _ = composeRule.onNodeWithText(
            ApplicationProvider.getApplicationContext<Application>().getString(UiComponentsR.string.social_info_close),
        ).performClick()
        val _ = composeRule.onNodeWithTag("ao_import_notecard_button").performClick()
        awaitNodeWithTag("ao_notecard_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("ao_notecard_picker_dialog").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret ZHAO Card").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun uiSoundInventoryPickerBlocksFetchAndItemsUnderShowInvAndReactsMidSession() {
        val host = createHost("rlva_ui_sound_picker_test")
        val rootId = UUID.randomUUID()
        val soundsFolderId = UUID.randomUUID()
        val soundAssetId = UUID.randomUUID()
        val soundItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = soundsFolderId,
            name = "Secret Chime",
            assetType = InventoryActionLogic.ASSET_SOUND,
            invType = 1,
            description = "Chime",
            assetId = soundAssetId,
        )
        setInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    soundsFolderId to InventoryFolder(soundsFolderId, rootId, "Sounds", InventoryActionLogic.ASSET_SOUND, 1),
                ),
                items = mapOf(soundsFolderId to listOf(soundItem)),
                loaded = setOf(rootId),
            ),
        )
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        var fetchCalls = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                UiSoundInventoryPickerDialog(
                    host = host,
                    effect = UiSoundEffect.IM_RECEIVED,
                    onSelectSound = {},
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = { fetchCalls += 1 },
                )
            }
        }

        awaitNodeWithTag("sound_ui_picker_rlva_locked")
        assertEquals("Folder fetch must not run while @showinv=n is active", 0, fetchCalls)
        assertTrue(composeRule.onAllNodesWithTag("sound_ui_picker_search").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("sound_ui_picker_item_$soundAssetId").fetchSemanticsNodes().isEmpty())

        // Emergency clear unlocks and triggers folder fetch + sound list.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed().performClick()
        awaitNodeWithTag("sound_ui_picker_item_$soundAssetId")
        assertTrue(fetchCalls >= 1)

        // Mid-session @showinv=n immediately hides sound list and shows locked placeholder.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("sound_ui_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("sound_ui_picker_item_$soundAssetId").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun myEnvironmentsPickerLocksInventoryItemsUnderShowInvWhileKeepingUseSharedAvailable() {
        val host = createHost("rlva_my_environments_picker_test")
        val rootId = UUID.randomUUID()
        val settingsFolderId = UUID.randomUUID()
        val skyItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = settingsFolderId,
            name = "Secret Sunset Sky",
            assetType = InventoryActionLogic.ASSET_SETTINGS,
            invType = 25,
            description = "Sky",
            assetId = UUID.randomUUID(),
        )
        setInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    settingsFolderId to InventoryFolder(settingsFolderId, rootId, "Settings", InventoryActionLogic.ASSET_SETTINGS, 1),
                ),
                items = mapOf(settingsFolderId to listOf(skyItem)),
                loaded = setOf(rootId, settingsFolderId),
            ),
        )
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                MyEnvironmentsPickerSheet(
                    host = host,
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                )
            }
        }

        // Inventory EEP settings hidden, but Use Shared Environment stays enabled without @setenv=n.
        awaitNodeWithTag("my_environments_inventory_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("my_environments_search").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("my_environments_item_${skyItem.id}").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("my_environments_use_shared").assertIsDisplayed().assertIsEnabled()

        // Adding @setenv=n disables Use Shared Environment too.
        applyRlvaCommand(host, "@setenv=n")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("my_environments_use_shared").assertIsNotEnabled()

        // Emergency clear restores inventory EEP Settings browsing.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        awaitNodeWithTag("my_environments_item_${skyItem.id}")

        // Mid-session @showinv=n immediately hides inventory EEP Settings items again.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("my_environments_inventory_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("my_environments_item_${skyItem.id}").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun routinesAndRulesDialogSuppressesInventoryOutfitsAndLandmarksUnderShowInv() {
        val host = createHost("rlva_routines_and_rules_test")
        val rootId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val landmarkId = UUID.randomUUID()
        val landmarkItem = InventoryItem(
            id = landmarkId,
            parentId = rootId,
            name = "Secret Hideout",
            assetType = 3,
            invType = 3,
            description = "Private landmark",
            assetId = UUID.randomUUID(),
        )
        setInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    outfitFolderId to InventoryFolder(outfitFolderId, myOutfitsId, "Secret Gala Gown", 47, 1),
                ),
                items = mapOf(
                    outfitFolderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = outfitFolderId,
                            name = "Gown Link",
                            assetType = 24,
                            invType = 0,
                            description = "",
                            assetId = UUID.randomUUID(),
                        ),
                    ),
                ),
                loaded = setOf(rootId, myOutfitsId, outfitFolderId),
            ),
        )
        setLandmarks(
            host,
            landmarks = listOf(landmarkItem),
            resolved = mapOf(
                landmarkId to ResolvedLandmark(
                    itemId = landmarkId,
                    assetId = landmarkItem.assetId ?: UUID.randomUUID(),
                    name = landmarkItem.name,
                    description = "",
                    isFavorite = false,
                    regionName = "SecretRegion",
                    localX = 128f,
                    localY = 128f,
                    localZ = 25f,
                    status = ResolvedLandmark.Status.RESOLVED,
                ),
            ),
        )
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                RoutinesAndRulesDialog(
                    host = host,
                    onDismiss = {},
                    initialTab = "routines",
                )
            }
        }

        // Open Routine Builder (+ New) — non-inventory studio controls remain usable.
        val _ = composeRule.onNodeWithTag("routines_rules_new_button").assertIsDisplayed().performClick()
        awaitNodeWithTag("routine_step_kind_outfit")

        // Outfit step shows locked indicator and hides inventory outfit chips.
        val _ = composeRule.onNodeWithTag("routine_step_kind_outfit").performClick()
        awaitNodeWithTag("routine_outfit_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithText("Secret Gala Gown").fetchSemanticsNodes().isEmpty())

        // Landmark step shows locked indicator and hides inventory landmark chips.
        val _ = composeRule.onNodeWithTag("routine_step_kind_landmark").performClick()
        awaitNodeWithTag("routine_landmark_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithText("Secret Hideout").fetchSemanticsNodes().isEmpty())

        // Unlocking restores outfit and landmark chips; re-locking hides them immediately.
        host.session.clearRlvaRestrictions()
        awaitNodeWithText("Secret Hideout")
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("routine_landmark_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithText("Secret Hideout").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun personaStudioSheetSuppressesOutfitFoldersUnderShowInvAndReactsMidSession() {
        val host = createHost("rlva_persona_studio_test")
        val rootId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        setInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    outfitFolderId to InventoryFolder(outfitFolderId, myOutfitsId, "Secret Armor", 47, 1),
                ),
                items = mapOf(
                    outfitFolderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = outfitFolderId,
                            name = "Armor Link",
                            assetType = 24,
                            invType = 0,
                            description = "",
                            assetId = UUID.randomUUID(),
                        ),
                    ),
                ),
                loaded = setOf(rootId, myOutfitsId, outfitFolderId),
            ),
        )
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                PersonaStudioSheet(
                    host = host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }

        // Open New Persona editor; non-inventory fields stay usable while outfit picker is locked.
        val _ = composeRule.onNodeWithTag("persona_studio_export_ic_log").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("persona_studio_new_button").assertIsDisplayed().performClick()
        awaitNodeWithTag("persona_editor_form")
        val _ = composeRule.onNodeWithTag("persona_editor_name").assertIsDisplayed().assertIsEnabled()
        awaitNodeWithTag("persona_editor_outfit_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("persona_editor_outfit_selector").fetchSemanticsNodes().isEmpty())

        // Unlocking exposes outfit selector and outfit picker dialog; mid-session @showinv=n locks it.
        host.session.clearRlvaRestrictions()
        awaitNodeWithTag("persona_editor_outfit_selector")
        val _ = composeRule.onNodeWithTag("persona_editor_outfit_selector").performClick()
        awaitNodeWithTag("persona_outfit_picker_dialog")
        awaitNodeWithText("Secret Armor")

        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("persona_outfit_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("persona_outfit_picker_dialog").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret Armor").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun inventoryLinkManagerSheetLocksUnderShowInvAndUnlocksViaEmergencyClear() {
        val host = createHost("rlva_link_manager_sheet_test")
        val rootId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val linkItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootId,
            name = "Secret Outfit Link",
            assetType = 24,
            invType = 0,
            description = "",
            assetId = itemId,
        )
        setInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                items = mapOf(rootId to listOf(linkItem)),
                loaded = setOf(rootId),
            ),
        )
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryLinkManagerSheet(
                    host = host,
                    request = LinkManagerLaunchRequest(initialTab = LinkManagerTab.FIND_LINKS),
                    onJumpToLink = {},
                    onDismiss = {},
                )
            }
        }

        // Initially locked: placeholder visible, link manager tabs/actions hidden.
        awaitNodeWithTag("inventory_link_manager_rlva_locked")
        assertTrue(composeRule.onAllNodesWithText("Secret Outfit Link").fetchSemanticsNodes().isEmpty())

        // Emergency clear restores Link Manager UI.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("inventory_link_manager_rlva_locked").fetchSemanticsNodes().isEmpty()
        }
        assertFalse(host.session.rlva.activeRestrictions().any { it.behaviour == "showinv" })

        // Mid-session @showinv=n immediately switches back to locked placeholder.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("inventory_link_manager_rlva_locked")
    }
}
