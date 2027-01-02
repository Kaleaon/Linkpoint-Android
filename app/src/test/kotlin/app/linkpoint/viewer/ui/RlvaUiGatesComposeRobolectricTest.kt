package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Live Robolectric Compose tests verifying RLVa UI gates against real [ViewerHost] and
 * [ViewerSession.rlva] state across MapScreen, minimap/HUD overlays, offer redaction,
 * teleport lure locks, inventory share locks, and SettingsScreen RLVa controls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class RlvaUiGatesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000001")
        val _ = host.session.rlva.processCommand(controllerId, "RLVa Collar", command)
        setSessionFlow<List<RlvaRestriction>>(
            host.session,
            "_rlvaRestrictions",
            host.session.rlva.activeRestrictions(),
        )
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun mapScreenShowWorldMapLockRendersPlaceholderAndSupportsEmergencyClearAndDisable() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_map_worldmap_lock_prefs")
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showworldmap=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MapScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val lockedTitle = app.getString(FeatureWorldToolsR.string.world_rlva_world_map_locked_title)
        val _ = composeRule.onNodeWithText(lockedTitle).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()

        // Emergency clear releases restrictions while keeping RLVa enabled.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        composeRule.waitForIdle()

        assertTrue(host.rlvaEnabled.value)
        assertTrue(host.session.rlva.canOpenWorldMap())
        assertTrue(host.session.rlvaRestrictions.value.isEmpty())
        composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertDoesNotExist()

        // Re-lock and verify Disable RLVa unlocks the screen and turns off RLVa.
        applyRlvaCommand(host, "@showworldmap=n")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse(host.rlvaEnabled.value)
        composeRule.onNodeWithTag("rlva_locked_disable").assertDoesNotExist()
    }

    @Test
    fun mapScreenShowLocLockRendersPlaceholderAndSupportsEmergencyClearAndDisable() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_map_showloc_lock_prefs")
        setSessionFlow<RegionInfo?>(
            host.session,
            "_region",
            RegionInfo(name = "Sandbox Region", access = 13, handle = 1099511628032000L),
        )
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showloc=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MapScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val lockedTitle = app.getString(FeatureWorldToolsR.string.world_rlva_location_locked_title)
        val _ = composeRule.onNodeWithText(lockedTitle).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()

        // Emergency clear restores location visibility while keeping RLVa enabled.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        composeRule.waitForIdle()

        assertTrue(host.rlvaEnabled.value)
        assertTrue(host.session.rlva.canShowLocation())
        composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertDoesNotExist()

        // Re-lock and verify Disable RLVa disables RLVa and removes the placeholder.
        applyRlvaCommand(host, "@showloc=n")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse(host.rlvaEnabled.value)
        composeRule.onNodeWithTag("rlva_locked_disable").assertDoesNotExist()
    }

    @Test
    fun mapScreenShowMinimapLockBlocksMiniSubViewWhileKeepingWorldMapUsable() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_map_showminimap_lock_prefs")
        setSessionFlow<RegionInfo?>(
            host.session,
            "_region",
            RegionInfo(name = "Sandbox Region", access = 13, handle = 1099511628032000L),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showminimap=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MapScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // World Map sub-view remains accessible under @showminimap=n.
        val _ = composeRule.onNodeWithTag("map_world_view").assertIsDisplayed()
        composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertDoesNotExist()
        composeRule.onNodeWithTag("map_mini_view").assertDoesNotExist()

        // Selecting the Mini-Map sub-view hides MiniMapView and shows the RLVa locked placeholder.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "mini")
        composeRule.waitForIdle()

        val lockedTitle = app.getString(FeatureWorldToolsR.string.world_rlva_minimap_locked_title)
        val lockedMessage = app.getString(FeatureWorldToolsR.string.world_rlva_minimap_locked_message)
        composeRule.onNodeWithTag("map_mini_view").assertDoesNotExist()
        val _ = composeRule.onNodeWithText(lockedTitle).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(lockedMessage).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()

        // Switching back to the World Map sub-view keeps it usable while @showminimap=n is active.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_world_view").assertIsDisplayed()
        composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertDoesNotExist()

        // Emergency clear on the Mini-Map sub-view restores MiniMapView while keeping RLVa enabled.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "mini")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(host.rlvaEnabled.value)
        assertTrue(host.session.rlva.canShowMinimap())
        composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("map_mini_view").assertIsDisplayed()

        // Live re-lock hides MiniMapView again, and Disable RLVa unlocks it and turns off RLVa.
        applyRlvaCommand(host, "@showminimap=n")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("map_mini_view").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse(host.rlvaEnabled.value)
        composeRule.onNodeWithTag("rlva_locked_disable").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("map_mini_view").assertIsDisplayed()
    }

    @Test
    fun worldMinimapHudHidesUnderLiveShowMinimapRestrictionAndRestoresOnClear() {
        val host = createHost("rlva_minimap_lock_prefs")
        host.setRlvaEnabled(true)
        val cameraYawFlow = MutableStateFlow(0f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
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

        val _ = composeRule.onNodeWithTag("minimap_close_button").assertIsDisplayed()

        // Live @showminimap=n hides the minimap HUD.
        applyRlvaCommand(host, "@showminimap=n")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("minimap_close_button").assertDoesNotExist()

        // Clearing RLVa restrictions restores the minimap HUD.
        host.session.clearRlvaRestrictions()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_close_button").assertIsDisplayed()
    }

    @Test
    fun worldWornHudSheetEnforcesLiveShowHudAndTouchHudRestrictions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_hud_sheet_lock_prefs")
        val renderer = FakeWorldRenderEngine()
        host.setRlvaEnabled(true)

        val hudAlpha = HudOption(
            localId = 101L,
            pointId = 31,
            pointName = "HUD Center",
            label = "Alpha HUD",
            fullId = UUID.fromString("aaaa0000-0000-4000-8000-000000000101"),
        )
        val hudBeta = HudOption(
            localId = 102L,
            pointId = 32,
            pointName = "HUD Top",
            label = "Beta HUD",
            fullId = UUID.fromString("aaaa0000-0000-4000-8000-000000000102"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldWornHudSheet(
                    host = host,
                    renderer = renderer,
                    ctx = app,
                    connectionState = ConnectionState.CONNECTED,
                    surfaceViewHeightPx = 1000,
                    wornHuds = listOf(hudAlpha, hudBeta),
                    visibleHudIds = listOf(101L, 102L),
                    detachedSessionHuds = emptyList(),
                    hudScalePercent = 100,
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
        awaitNodeWithTag("world_worn_hud_sheet")
        composeRule.waitForIdle()

        // Unrestricted: no RLVa notice and Front control is rendered for covered Alpha HUD.
        composeRule.onNodeWithTag("world_hud_rlva_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_hud_front_101").assertExists()

        // Live @showhud=n hides HUD front controls and surfaces the RLVa hidden notice.
        applyRlvaCommand(host, "@showhud=n")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_rlva_notice")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_hud_rlva_hidden_notice))
        composeRule.onNodeWithTag("world_hud_front_101").assertDoesNotExist()

        // Switching to live @touchhud=n surfaces the HUD touch-locked notice while HUDs remain visible.
        host.session.clearRlvaRestrictions()
        applyRlvaCommand(host, "@touchhud=n")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_rlva_notice")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_hud_rlva_touch_locked_notice))

        // Clearing restrictions removes the notice and restores HUD controls.
        host.session.clearRlvaRestrictions()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_rlva_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_hud_front_101").assertExists()
    }

    @Test
    fun systemDialogOfferSheetRedactsSenderAndBlocksTeleportLureUnderLiveRlva() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_offer_lure_lock_prefs")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)

        val senderId = UUID.fromString("eeee0000-0000-4000-8000-000000000010")
        val lureOffer = PendingOffer.Lure(
            id = UUID.fromString("eeee0000-0000-4000-8000-000000000011"),
            fromName = "Alice Resident",
            text = "Join me at the plaza",
            fromAgentId = senderId,
        )
        setSessionFlow<List<PendingOffer>>(host.session, "_offers", listOf(lureOffer))
        applyRlvaCommand(host, "@tplure=n,shownames=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    SystemDialogSheetHost(
                        host = host,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val anonymousLabel = app.getString(UiComponentsR.string.system_dialog_anonymous_resident)
        val lureBlockedLabel = app.getString(R.string.system_dialog_lure_rlva_blocked)

        val _ = composeRule.onNodeWithTag("pending_offers_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Alice Resident", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithText(anonymousLabel, substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(lureBlockedLabel).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offer_accept_button").assertIsDisplayed().assertIsNotEnabled()

        // Clearing RLVa restrictions restores the sender name and re-enables accepting the lure.
        host.session.clearRlvaRestrictions()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Alice Resident", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(lureBlockedLabel).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offer_accept_button").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun inventoryActionBottomSheetDisablesShareUnderLiveShareRestriction() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_share_lock_prefs")
        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val root = InventoryFolder(rootId, null, "My Inventory", 8, 1)
        val libRoot = InventoryFolder(libRootId, null, "Library", 8, 1)
        val giftItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootId,
            name = "Gift Box",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Transferable gift",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(rootId to root, libRootId to libRoot),
            items = mapOf(rootId to listOf(giftItem)),
            loaded = setOf(rootId, libRootId),
        )

        setSessionFlow(host.session, "_inventory", inv)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@share=n")

        var shareClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(giftItem),
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = { shareClicks++ },
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        awaitNodeWithTag("inventory_sheet_accordion_share_and_links")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_share_and_links")
            .performScrollTo()
            .performClick()
        awaitNodeWithTag("inventory_sheet_share")
        composeRule.waitForIdle()

        val shareRestrictedMsg = app.getString(FeatureInventoryR.string.core_notice_rlva_share_restricted)
        val _ = composeRule.onNodeWithTag("inventory_sheet_share")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(shareRestrictedMsg).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_sheet_share").performClick()
        assertEquals(0, shareClicks)

        // Clearing @share=n re-enables the Share action row.
        host.session.clearRlvaRestrictions()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_share")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, shareClicks)
    }

    @Test
    fun settingsScreenRlvaToggleOwnerVerificationChipsTrustedOwnersAndLockRelease() {
        val host = createHost("rlva_settings_controls_prefs")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        host.openSettingsTargetKey.value = SETTINGS_ADVANCED_PANEL_KEY
        host.setRlvaEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                SettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Filter to RLVa panel via search so the LazyColumn brings the advanced RLVa panel into view.
        composeRule.onNodeWithTag("settings_search_input").performTextInput("RLVa")
        composeRule.waitForIdle()

        // Enable RLVa via master toggle.
        val _ = composeRule.onNodeWithTag("settings_rlva_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Master toggle must enable RLVa", host.rlvaEnabled.value)

        // Verify all three owner verification mode chips render and update host state.
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_owner_only").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_trusted_owners").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_allow_all").assertIsDisplayed()

        // Switch to TRUSTED_OWNERS and add a trusted owner UUID.
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_trusted_owners").performClick()
        composeRule.waitForIdle()
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, host.rlvaOwnerVerificationMode.value)

        val trustedOwnerUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input")
            .assertIsDisplayed()
            .performTextInput(trustedOwnerUuid.toString())
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_add").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Added trusted owner UUID must be persisted on host",
            trustedOwnerUuid in host.rlvaTrustedOwners.value,
        )

        // Switch to ALLOW_ALL and back to OWNER_ONLY.
        val _ = composeRule.onNodeWithTag("settings_rlva_mode_allow_all").performClick()
        composeRule.waitForIdle()
        assertEquals(RlvaOwnerVerificationMode.ALLOW_ALL, host.rlvaOwnerVerificationMode.value)

        val _ = composeRule.onNodeWithTag("settings_rlva_mode_owner_only").performClick()
        composeRule.waitForIdle()
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, host.rlvaOwnerVerificationMode.value)

        // Apply active locks while RLVa is enabled, then disable RLVa and verify locks are released.
        applyRlvaCommand(host, "@showworldmap=n,unsit=n")
        assertFalse(host.session.rlva.canOpenWorldMap())
        assertFalse(host.session.rlva.canUnsit())

        val _ = composeRule.onNodeWithTag("settings_rlva_toggle").performClick()
        composeRule.waitForIdle()

        assertFalse("Master toggle must disable RLVa", host.rlvaEnabled.value)
        assertTrue(
            "Disabling RLVa must release all active restrictions",
            host.session.rlvaRestrictions.value.isEmpty(),
        )
        assertTrue(host.session.rlva.canOpenWorldMap())
        assertTrue(host.session.rlva.canUnsit())
    }
}
