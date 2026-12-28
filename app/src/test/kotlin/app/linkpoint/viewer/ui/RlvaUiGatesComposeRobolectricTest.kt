package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Live Robolectric Compose tests verifying RLVa UI enforcement and emergency overrides driven by
 * real [ViewerHost] / `host.session.rlva` state across [MapScreen], [WorldWornHudSheet],
 * [WorldMinimapHud], [SystemDialogSheetHost] (`OfferSheetContent`), [InventorySharePickerSheet],
 * and [SettingsScreen].
 */
@RunWith(RobolectricTestRunner::class)
class RlvaUiGatesComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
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
    private fun setRegion(host: ViewerHost, region: RegionInfo?) {
        val field = ViewerSession::class.java.getDeclaredField("_region").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<RegionInfo?>
        flow.value = region
    }

    @Suppress("UNCHECKED_CAST")
    private fun setOffers(host: ViewerHost, offers: List<PendingOffer>) {
        val field = ViewerSession::class.java.getDeclaredField("_offers").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<PendingOffer>>
        flow.value = offers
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
    private fun applyRlvaCommand(
        host: ViewerHost,
        command: String,
        controllerId: UUID = UUID.fromString("cccc0000-0000-4000-8000-000000000001"),
        controllerName: String = "Collar",
    ) {
        val _ = host.session.rlva.processCommand(controllerId, controllerName, command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    @Test
    fun mapScreenShowWorldMapLockRendersPlaceholderAndEmergencyClearRestoresAccess() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_map_worldmap_lock_prefs")
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showworldmap=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MapScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(app.getString(R.string.world_rlva_world_map_locked_title))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.world_rlva_world_map_locked_message))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        composeRule.waitForIdle()

        assertTrue(host.rlvaEnabled.value)
        assertTrue(host.session.rlva.canOpenWorldMap())
        assertTrue(host.session.rlvaRestrictions.value.isEmpty())
        composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertDoesNotExist()
    }

    @Test
    fun mapScreenShowLocationLockRendersPlaceholderAndDisableRlvaRestoresAccess() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_map_showloc_lock_prefs")
        host.setRlvaEnabled(true)
        setConnectionState(host, ConnectionState.CONNECTED)
        setRegion(
            host,
            RegionInfo(
                name = "Restricted Sim",
                access = 13,
                handle = 1_099_511_628_032_000L,
            ),
        )
        applyRlvaCommand(host, "@showloc=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MapScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(app.getString(R.string.world_rlva_location_locked_title))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.world_rlva_location_locked_message))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("rlva_locked_disable").performClick()
        composeRule.waitForIdle()

        assertFalse(host.rlvaEnabled.value)
        assertTrue(host.session.rlva.canShowLocation())
        assertTrue(host.session.rlvaRestrictions.value.isEmpty())
        composeRule.onNodeWithTag("rlva_locked_disable").assertDoesNotExist()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun worldWornHudSheetRespondsToLiveShowHudAndTouchHudRestrictions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_worn_hud_sheet_prefs")
        host.setRlvaEnabled(true)
        setConnectionState(host, ConnectionState.CONNECTED)

        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val hudAId = UUID.fromString("44444444-4444-4444-8444-444444444401")
        val hudBId = UUID.fromString("44444444-4444-4444-8444-444444444402")
        val hudALocalId = 501L
        val hudBLocalId = 502L
        host.session.scene.clear()
        host.session.scene.putForTest(
            SimObject(
                localId = hudALocalId,
                fullId = hudAId,
                ownerId = selfId,
                position = Vec3.ZERO,
                mediaEntries = listOf(
                    MediaEntry(
                        homeUrl = "https://example.invalid/hud",
                        currentUrl = "https://example.invalid/hud",
                    ),
                ),
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = hudBLocalId,
                fullId = hudBId,
                ownerId = selfId,
                position = Vec3.ZERO,
            ),
        )

        val hudA = HudOption(
            localId = hudALocalId,
            fullId = hudAId,
            pointId = 31,
            pointName = "HUD Center 2",
            label = "Media HUD",
        )
        val hudB = HudOption(
            localId = hudBLocalId,
            fullId = hudBId,
            pointId = 35,
            pointName = "HUD Top",
            label = "Control HUD",
        )
        val renderer = FakeWorldRenderEngine()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldWornHudSheet(
                    host = host,
                    renderer = renderer,
                    ctx = app,
                    connectionState = ConnectionState.CONNECTED,
                    surfaceViewHeightPx = 1000,
                    wornHuds = listOf(hudA, hudB),
                    visibleHudIds = listOf(hudALocalId, hudBLocalId),
                    detachedSessionHuds = emptyList(),
                    hudGlobalScale = 1f,
                    performHaptic = {},
                    onDetachedSessionHudsChanged = {},
                    onSyncHudState = {},
                    onHideAllHuds = {},
                    onOpenScaleAndPadding = {},
                    onOpenHudMediaTarget = {},
                    onStartEditingHud = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Unrestricted: HUD visibility, Front promotion, and Shared Media touch action are enabled.
        composeRule.onNodeWithTag("world_hud_rlva_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_hud_show_all").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_hide_all").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_media_$hudALocalId").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_front_$hudBLocalId").performScrollTo().assertIsEnabled()

        // Apply live @touchhud=n via host.session.rlva: touch-gated media button disables & notice shows.
        composeRule.runOnUiThread {
            applyRlvaCommand(host, "@touchhud=n")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_hud_rlva_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_hud_rlva_touch_locked_notice), substring = false)
        val _ = composeRule.onNodeWithTag("world_hud_media_$hudALocalId").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_show_all").performScrollTo().assertIsEnabled()

        // Apply live @showhud=n via host.session.rlva: show/hide controls disable & Front button hides.
        composeRule.runOnUiThread {
            applyRlvaCommand(host, "@showhud=n")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_hud_rlva_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_hud_rlva_hidden_notice), substring = false)
        val _ = composeRule.onNodeWithTag("world_hud_show_all").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_hide_all").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("world_hud_front_$hudBLocalId").assertDoesNotExist()

        // Clearing RLVa restrictions restores all HUD controls immediately.
        composeRule.runOnUiThread {
            host.session.clearRlvaRestrictions()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_hud_rlva_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_hud_show_all").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_hide_all").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_media_$hudALocalId").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_front_$hudBLocalId").performScrollTo().assertIsEnabled()
    }

    @Test
    fun worldMinimapHudHidesAndRestoresUnderLiveShowMinimapRestriction() {
        val host = createHost("rlva_minimap_hud_prefs")
        host.setRlvaEnabled(true)
        val cameraYawFlow = MutableStateFlow(0f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldMinimapHud(
                        host = host,
                        miniMapState = MiniMapState(visible = true),
                        cameraYawFlow = cameraYawFlow,
                        rlvaEnabled = true,
                        showMinimap = true,
                        topClearance = 0.dp,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_minimap_overlay").assertIsDisplayed()

        composeRule.runOnUiThread {
            applyRlvaCommand(host, "@showminimap=n")
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_minimap_overlay").assertDoesNotExist()

        composeRule.runOnUiThread {
            host.session.clearRlvaRestrictions()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_minimap_overlay").assertIsDisplayed()
    }

    @Test
    fun offerSheetRedactsSenderAndBlocksTeleportLureUnderLiveRlvaRestrictions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_offer_lure_prefs")
        host.setRlvaEnabled(true)
        setConnectionState(host, ConnectionState.CONNECTED)

        val senderId = UUID.fromString("55555555-5555-4555-8555-555555555501")
        val offer = PendingOffer.Lure(
            id = UUID.fromString("55555555-5555-4555-8555-555555555502"),
            fromName = "Alice Resident",
            text = "Join me at the plaza",
            fromAgentId = senderId,
        )
        setOffers(host, listOf(offer))
        applyRlvaCommand(host, "@tplure=n,shownames=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SystemDialogSheetHost(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("pending_offers_banner").assertIsDisplayed()
        assertTrue(
            "Sender name must be redacted under @shownames=n",
            composeRule.onAllNodesWithText("Alice Resident", substring = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.system_dialog_anonymous_resident),
            substring = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.system_dialog_lure_rlva_blocked),
            substring = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offer_accept_button").assertIsDisplayed().assertIsNotEnabled()

        // Clearing RLVa restrictions restores real sender name and re-enables Teleport accept button.
        composeRule.runOnUiThread {
            host.session.clearRlvaRestrictions()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Alice Resident", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offer_accept_button").assertIsDisplayed().assertIsEnabled()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun inventorySharePickerBlocksSharingUnderLiveShareRestrictionAndRestoresOnClear() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_share_picker_prefs")
        host.setRlvaEnabled(true)
        setConnectionState(host, ConnectionState.CONNECTED)

        val rootId = UUID.fromString("66666666-6666-4666-8666-666666666601")
        val libRootId = UUID.fromString("66666666-6666-4666-8666-666666666602")
        val recipientId = UUID.fromString("66666666-6666-4666-8666-666666666603")
        val itemId = UUID.fromString("66666666-6666-4666-8666-666666666604")
        val shareableItem = InventoryItem(
            id = itemId,
            parentId = rootId,
            name = "Gift Box",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Transferable gift",
            assetId = UUID.fromString("66666666-6666-4666-8666-666666666605"),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        setInventory(
            host,
            InventoryState(
                rootId = rootId,
                libraryRootId = libRootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                ),
                items = mapOf(rootId to listOf(shareableItem)),
                loaded = setOf(rootId, libRootId),
            ),
        )
        applyRlvaCommand(host, "@share=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventorySharePickerSheet(
                    host = host,
                    target = ViewerHost.InventoryShareTarget(
                        recipientId = recipientId,
                        recipientName = "Bob Resident",
                    ),
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_share_picker_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Gift Box").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(
            app.getString(R.string.core_notice_rlva_share_restricted),
            substring = true,
        ).assertIsDisplayed()
        assertTrue(
            "Confirmation dialog must not open while @share=n is active",
            composeRule.onAllNodesWithTag("inventory_share_picker_item_confirm")
                .fetchSemanticsNodes()
                .isEmpty(),
        )

        // Clearing RLVa restrictions allows opening the share confirmation dialog.
        composeRule.runOnUiThread {
            host.session.clearRlvaRestrictions()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Gift Box").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_share_picker_item_confirm").assertIsDisplayed()
    }

    @Test
    fun settingsScreenConfiguresRlvaOwnerVerificationTrustedOwnersAndReleasesLocksOnDisable() {
        val host = createHost("rlva_settings_controls_prefs")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        host.openSettingsTargetKey.value = SETTINGS_ADVANCED_PANEL_KEY
        host.setRlvaEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Filter Settings to the Advanced / RLVa panel so controls are immediately reachable.
        composeRule.onNodeWithTag("settings_search_input").performTextInput("RLVa")
        composeRule.waitForIdle()

        if (composeRule.onAllNodesWithTag("settings_rlva_toggle").fetchSemanticsNodes().isEmpty()) {
            val _ = composeRule.onNodeWithTag("${SETTINGS_ADVANCED_PANEL_KEY}_header").performClick()
            composeRule.waitForIdle()
        }

        // Enable RLVa via master toggle.
        val _ = composeRule.onNodeWithTag("settings_rlva_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(host.rlvaEnabled.value)
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, host.rlvaOwnerVerificationMode.value)
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_owner_only").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_trusted_owners").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_allow_all").assertIsDisplayed()

        // Switch to TRUSTED_OWNERS and add a trusted owner UUID.
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_trusted_owners").performClick()
        composeRule.waitForIdle()
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, host.rlvaOwnerVerificationMode.value)

        val trustedOwnerId = UUID.fromString("77777777-7777-4777-8777-777777777701")
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input")
            .performTextInput(trustedOwnerId.toString())
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_add").performClick()
        composeRule.waitForIdle()
        assertTrue(trustedOwnerId in host.rlvaTrustedOwners.value)

        // Switch to ALLOW_ALL and back to OWNER_ONLY.
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_allow_all").performClick()
        composeRule.waitForIdle()
        assertEquals(RlvaOwnerVerificationMode.ALLOW_ALL, host.rlvaOwnerVerificationMode.value)

        val _ = composeRule.onNodeWithTag("settings_rlva_mode_owner_only").performClick()
        composeRule.waitForIdle()
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, host.rlvaOwnerVerificationMode.value)

        // Activate a live RLVa lock and verify disabling RLVa releases all active locks cleanly.
        composeRule.runOnUiThread {
            applyRlvaCommand(host, "@showworldmap=n,showhud=n")
        }
        composeRule.waitForIdle()
        assertFalse(host.session.rlva.canOpenWorldMap())
        assertFalse(host.session.rlva.canShowHud())
        assertTrue(host.session.rlvaRestrictions.value.isNotEmpty())

        val _ = composeRule.onNodeWithTag("settings_rlva_toggle").performClick()
        composeRule.waitForIdle()

        assertFalse(host.rlvaEnabled.value)
        assertTrue(host.session.rlvaRestrictions.value.isEmpty())
        assertTrue(host.session.rlva.canOpenWorldMap())
        assertTrue(host.session.rlva.canShowHud())
    }
}
