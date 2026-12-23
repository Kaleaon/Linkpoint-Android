package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PipBoyInventoryTerminalUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val outfitsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000110")
    private val inboxFolderId = UUID.fromString("00000000-0000-4000-8000-000000000111")

    private val jacketItem = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000001"),
        parentId = outfitsFolderId,
        name = "Vault Jumpsuit",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "Standard issue Vault 101 jumpsuit",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
    )
    private val rifleObject = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000002"),
        parentId = outfitsFolderId,
        name = "Laser Pistol",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Sidearm attachment",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
    )
    private val landmarkItem = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000003"),
        parentId = outfitsFolderId,
        name = "Megaton Plaza",
        assetType = InventoryActionLogic.ASSET_LANDMARK,
        invType = 3,
        description = "Town square landing point",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )
    private val inboxGift = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000004"),
        parentId = inboxFolderId,
        name = "Nuka Cola Bottle",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            outfitsFolderId to InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1),
            inboxFolderId to InventoryFolder(inboxFolderId, rootId, "Received Items", 50, 1),
        ),
        items = linkedMapOf(
            outfitsFolderId to listOf(jacketItem, rifleObject, landmarkItem),
            inboxFolderId to listOf(inboxGift),
        ),
        loaded = setOf(rootId, outfitsFolderId, inboxFolderId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnected(session: ViewerSession, connected: Boolean) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
    }

    @Test
    fun shouldSuppressTopSubViewBarOnlyForPipBoyInventory() {
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_INVENTORY))
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_CHAT))
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, null))
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.BOTTOM_DOCK, ScreenSubViewRegistry.SCREEN_INVENTORY))
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.LCARS_SPLIT_FRAME, ScreenSubViewRegistry.SCREEN_INVENTORY))
    }

    @Test
    fun compactPipBoyTerminalRendersCommandBarThumbTabsInvertedFocusAndCollapsibleInspector() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Single-row terminal command header is visible; search and filters are collapsed initially.
        composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_utility_row").assertDoesNotExist()

        // Thumb-zone sub-tabs render with live inbox badge and >= 48dp targets.
        composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tab_all").assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_tab_recent").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_tab_worn").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_tab_inbox").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_tab_inbox_badge", useUnmergedTree = true).assertIsDisplayed()

        // Toggling [FIND] and [FILTER] cleanly reveals search input and filter chips.
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()

        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_utility_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_utility_row").assertDoesNotExist()

        // Navigate into folder and tap clothing item -> inverted focus + bottom telemetry dock, no modal sheet.
        composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Vault Jumpsuit").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_action_bottom_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inverted_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_cursor", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_type").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_state").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_perms").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_path").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_desc").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_action_wear")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_pipboy_action_more")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Tapping object exposes ATTACH; tapping landmark exposes TELEPORT.
        composeRule.onNodeWithText("Laser Pistol").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_attach").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        composeRule.onNodeWithText("Megaton Plaza").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_teleport").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Collapsing bottom dock hides telemetry fields, re-expanding restores them.
        composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_fields").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_fields").assertIsDisplayed()

        // Tapping MORE opens InventoryActionBottomSheet.
        composeRule.onNodeWithTag("inventory_pipboy_action_more").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_action_bottom_sheet").assertIsDisplayed()
    }

    @Test
    fun widePipBoyTerminalRendersSideBySideInspectorPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                Box(Modifier.requiredSize(800.dp, 600.dp)) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()

        val listBounds = composeRule.onNodeWithTag("inventory_content_list").getBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").getBoundsInRoot()
        assertTrue(
            "Expected wide inspector pane (${inspectorBounds.left}) to be placed to the right of list (${listBounds.right})",
            inspectorBounds.left >= listBounds.right - 2.dp,
        )
    }

    @Test
    fun nonPipBoyLayoutPreservesOriginalInventoryScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_utility_row").assertIsDisplayed()
    }

    @Test
    fun wornTabHidesTrashDemosChipWhileShowingWornDemoItemsInExpandedLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-00000000010e")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val wornDemoShirt = jacketItem.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000091"),
            name = "Vault Jumpsuit [DEMO]",
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000092"),
            parentId = cofId,
            name = "Vault Jumpsuit [DEMO]",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "",
            assetId = wornDemoShirt.id,
        )
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = base.items + mapOf(
                outfitsFolderId to listOf(wornDemoShirt),
                cofId to listOf(cofLink),
            ),
            loaded = base.loaded + setOf(trashId, cofId),
        )
        setSessionInventory(host.session, state)
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "worn")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_demo_filter_chip").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Vault Jumpsuit [DEMO]").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_demo_trash_action").assertDoesNotExist()
    }

    @Test
    fun wornTabHidesTrashDemosChipInCompactPipBoyLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-00000000010e")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val wornDemoShirt = jacketItem.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000093"),
            name = "PipBoy Worn [DEMO]",
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000094"),
            parentId = cofId,
            name = "PipBoy Worn [DEMO]",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "",
            assetId = wornDemoShirt.id,
        )
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = base.items + mapOf(
                outfitsFolderId to listOf(wornDemoShirt),
                cofId to listOf(cofLink),
            ),
            loaded = base.loaded + setOf(trashId, cofId),
        )
        setSessionInventory(host.session, state)
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "worn")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_demo_filter_chip").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("PipBoy Worn [DEMO]").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_demo_trash_action").assertDoesNotExist()
    }

    @Test
    fun myInventoryDemoTrashDialogShowsSkippedWornCount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-00000000010e")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val wornDemoShirt = jacketItem.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000095"),
            name = "Worn Shirt [DEMO]",
        )
        val unwornDemoBoots = rifleObject.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000096"),
            name = "Unworn Boots [DEMO]",
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000097"),
            parentId = cofId,
            name = "Worn Shirt [DEMO]",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "",
            assetId = wornDemoShirt.id,
        )
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = base.items + mapOf(
                outfitsFolderId to listOf(wornDemoShirt, unwornDemoBoots),
                cofId to listOf(cofLink),
            ),
            loaded = base.loaded + setOf(trashId, cofId),
        )
        setSessionInventory(host.session, state)
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_demo_filter_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_demo_trash_action").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_demo_trash_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_demo_trash_skipped_worn").assertIsDisplayed()
    }

    @Test
    fun pipBoyInventoryShowsTrashBannerWithLiveCountAndGuardsEmptyState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000114")
        val trashedItem = jacketItem.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000099"),
            parentId = trashId,
            name = "Discarded Vault Suit",
        )
        val base = sampleState()
        val withTrash = base.copy(
            folders = base.folders + (trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1)),
            items = base.items + (trashId to listOf(trashedItem)),
            loaded = base.loaded + trashId,
        )
        setSessionInventory(host.session, withTrash)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Open Trash folder in Pip-Boy view.
        composeRule.onNodeWithText("Trash").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_trash_status_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_trash_count_label")
            .assertIsDisplayed()
            .assertTextEquals("1 item in Trash")
        composeRule.onNodeWithTag("inventory_empty_trash")
            .assertIsDisplayed()
            .assertIsEnabled()

        // Emptying Trash disables the danger button and switches label to "Trash is empty".
        setSessionInventory(host.session, withTrash.copy(items = withTrash.items - trashId))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_trash_count_label")
            .assertIsDisplayed()
            .assertTextEquals("Trash is empty")
        composeRule.onNodeWithTag("inventory_empty_trash")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }
}
