package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.crystal.TeleportModalSheet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TeleportScreenComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun moreHubAndMcpNavigationOpenPlacesDrawerHistoryAndFavorites() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closePlacesDrawer()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                    val drawerOpen by host.placesDrawerOpen.collectAsStateWithLifecycle()
                    if (drawerOpen) {
                        PlacesDrawer(
                            host = host,
                            onDismiss = host::closePlacesDrawer,
                        )
                    }
                }
            }
        }

        // Teleport/Destinations are folded into the single Places tile (Favorites).
        composeRule.onNodeWithTag("more_item_teleport").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_places"))
        val _ = composeRule.onNodeWithTag("more_item_places").performClick()
        composeRule.waitForIdle()

        assertTrue(host.placesDrawerOpen.value)
        assertEquals(PlacesTab.FAVORITES, host.placesDrawerTab.value)
        val _ = composeRule.onNodeWithTag("places_drawer").assertIsDisplayed()

        // MCP pendingMoreNavigation TELEPORT routes to PlacesDrawer History.
        composeRule.runOnUiThread {
            host.pendingMoreNavigation.value = 501L to "TELEPORT"
        }
        composeRule.waitForIdle()

        assertTrue(host.placesDrawerOpen.value)
        assertEquals(PlacesTab.HISTORY, host.placesDrawerTab.value)
        val _ = composeRule.onNodeWithTag("places_drawer").assertIsDisplayed()
    }

    @Test
    fun keypadCoordsValidatesBoundsAppliesPresetAndUpdatesSlurlInput() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TeleportScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("teleport_keypad_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_dialog").assertIsDisplayed()

        // Enter out-of-bounds value 600 -> error shown and confirm disabled
        val _ = composeRule.onNodeWithTag("block_keypad_digit_6").performClick()
        val _ = composeRule.onNodeWithTag("block_keypad_digit_0").performClick()
        val _ = composeRule.onNodeWithTag("block_keypad_digit_0").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("block_keypad_bounds_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_keypad_confirm").assertIsNotEnabled()

        // Apply quick preset 128 -> valid, confirm enabled
        val _ = composeRule.onNodeWithTag("block_keypad_preset_128").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_keypad_bounds_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_keypad_confirm").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("block_keypad_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("teleport_slurl_input").assertTextContains("128", substring = true)

        // Re-open and cancel cleanly
        val _ = composeRule.onNodeWithTag("teleport_keypad_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_keypad_dialog").assertDoesNotExist()
    }

    @Test
    fun landmarkCardShowsFreshMetadataBadgesAndOmitsStaleOrMissingMetadata() {
        val now = 2_000_000L
        val freshBlock = MapBlockInfo(
            x = 1000,
            y = 1000,
            name = "Ahern",
            access = 21,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 24,
            mapImageId = UUID.randomUUID(),
        )
        val freshItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Ahern Welcome Area",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val staleItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Stale Sandbox",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val freshMetadata = resolveTeleportLandmarkMetadata(freshBlock, now - 10_000L, now)
        val staleMetadata = resolveTeleportLandmarkMetadata(
            freshBlock,
            now - MapTiles.REGION_HEALTH_FRESHNESS_MS - 5_000L,
            now,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    TeleportLandmarkCard(
                        item = freshItem,
                        resolvedDestination = ResolvedLandmarkDestination(
                            destination = SlurlDestination("Ahern", 128, 128, 28),
                            slurl = "secondlife://Ahern/128/128/28",
                        ),
                        metadata = freshMetadata,
                        isPinned = true,
                        canTogglePin = true,
                        canTeleport = true,
                        hideLocation = false,
                        onTogglePin = {},
                        onTeleport = {},
                        onShowOnMap = {},
                        onCopySlurl = {},
                    )
                    TeleportLandmarkCard(
                        item = staleItem,
                        resolvedDestination = ResolvedLandmarkDestination(
                            destination = SlurlDestination("Ahern", 64, 64, 25),
                            slurl = "secondlife://Ahern/64/64/25",
                        ),
                        metadata = staleMetadata,
                        isPinned = false,
                        canTogglePin = true,
                        canTeleport = true,
                        hideLocation = false,
                        onTogglePin = {},
                        onTeleport = {},
                        onShowOnMap = {},
                        onCopySlurl = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("teleport_landmark_maturity_${freshItem.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_landmark_agents_${freshItem.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_landmark_health_${freshItem.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_landmark_pin_${freshItem.id}").assertIsOn().assertIsEnabled()
        val _ = composeRule.onNodeWithText("Moderate").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("24 in region").assertIsDisplayed()

        composeRule.onNodeWithTag("teleport_landmark_maturity_${staleItem.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("teleport_landmark_agents_${staleItem.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("teleport_landmark_health_${staleItem.id}").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("teleport_landmark_pin_${staleItem.id}").assertIsOff().assertIsEnabled()
    }

    @Test
    fun landmarkCardPinButtonExposesToggleSemanticsAndDisabledState() {
        val pinnedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Pinned Landmark",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val unpinnedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Unpinned Landmark",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val offlinePinnedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Offline Pinned Landmark",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.randomUUID(),
        )

        val emptyMetadata = resolveTeleportLandmarkMetadata(null, 0L, 0L)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    TeleportLandmarkCard(
                        item = pinnedItem,
                        resolvedDestination = null,
                        metadata = emptyMetadata,
                        isPinned = true,
                        canTogglePin = true,
                        canTeleport = true,
                        hideLocation = false,
                        onTogglePin = {},
                        onTeleport = {},
                        onShowOnMap = {},
                        onCopySlurl = {},
                    )
                    TeleportLandmarkCard(
                        item = unpinnedItem,
                        resolvedDestination = null,
                        metadata = emptyMetadata,
                        isPinned = false,
                        canTogglePin = true,
                        canTeleport = true,
                        hideLocation = false,
                        onTogglePin = {},
                        onTeleport = {},
                        onShowOnMap = {},
                        onCopySlurl = {},
                    )
                    TeleportLandmarkCard(
                        item = offlinePinnedItem,
                        resolvedDestination = null,
                        metadata = emptyMetadata,
                        isPinned = true,
                        canTogglePin = false,
                        canTeleport = false,
                        hideLocation = false,
                        onTogglePin = {},
                        onTeleport = {},
                        onShowOnMap = {},
                        onCopySlurl = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("teleport_landmark_pin_${pinnedItem.id}").assertIsOn().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("teleport_landmark_pin_${unpinnedItem.id}").assertIsOff().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("teleport_landmark_pin_${offlinePinnedItem.id}")
            .assertIsOn()
            .assertIsNotEnabled()
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun failedTeleportMountsInlineRecoverySheetAndSuppressesDuplicateFloatingBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.session.cancelTeleportSession()
        val stateField = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    TeleportScreen(host = host)
                    TeleportModalSheet(
                        session = host.session,
                        modifier = Modifier.align(Alignment.TopCenter),
                        suppressErrorBanner = true,
                    )
                }
            }
        }

        runBlocking {
            handleMapTeleportRequest(
                session = host.session,
                dest = SlurlDestination(region = "Bay City", x = 128, y = 128, z = 26),
                disconnectedMessage = "Disconnected",
                fallbackErrorMessage = "Timed out",
                onDisconnected = {},
                performTeleport = { throw IOException(TeleportMessages.CODE_NO_RESPONSE) },
            )
        }
        composeRule.waitForIdle()

        assertEquals(TeleportPhase.FAILED, host.session.teleportSession.value?.phase)
        val _ = composeRule.onNodeWithTag("teleport_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_resolver_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_target").assertTextContains("Bay City", substring = true)
        val _ = composeRule.onNodeWithTag("teleport_recovery_retry").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_home").assertIsDisplayed()
        // Duplicate floating TeleportModalSheet banner is suppressed while TeleportScreen is active
        composeRule.onNodeWithTag("teleport_status_banner").assertDoesNotExist()

        // Dismiss clears inline recovery sheet cleanly
        val _ = composeRule.onNodeWithTag("teleport_recovery_dismiss").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("teleport_recovery_sheet").assertDoesNotExist()
    }

    @Test
    fun historySubViewShowsRecentLocationsAndClearsWithUndo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val entry = TeleportHistoryEntry(
            regionName = "Sansara Ridge",
            regionHandle = MapTiles.regionHandle(1002, 1003),
            x = 64f,
            y = 180f,
            z = 42f,
            timestampMs = System.currentTimeMillis(),
        )
        host.prefs.saveRecentTeleportLocations(Grid.AGNI.key, listOf(entry))
        host.selectActiveGrid(Grid.AGNI.key)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_TELEPORT, "history")

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Box(Modifier.fillMaxSize()) {
                        TeleportScreen(host = host)
                        LinkpointSnackbarHost(
                            hostState = snack,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithText("Sansara Ridge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_clear_history_button").performClick()
        composeRule.waitForIdle()

        assertTrue(host.recentTeleportLocations.value.isEmpty())
        val _ = composeRule.onNodeWithTag("teleport_history_empty_state").assertIsDisplayed()
    }
}
