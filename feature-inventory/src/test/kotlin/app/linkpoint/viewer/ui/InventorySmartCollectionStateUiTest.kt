package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.feature.inventory.TestFeatureInventoryApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class InventorySmartCollectionStateUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val folderId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000020")

    private val demoItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = folderId,
        name = "Cyber Jacket [DEMO]",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
    )
    private val regularItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = folderId,
        name = "Mesh Boots",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )
    private val libraryItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = libraryRootId,
        name = "Starter Avatar",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )

    @Before
    fun setUpQualifiers() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
    }

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        libraryRootId = libraryRootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderId to InventoryFolder(folderId, rootId, "Outfits", -1, 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
        ),
        items = linkedMapOf(
            folderId to listOf(demoItem, regularItem),
            libraryRootId to listOf(libraryItem),
        ),
        loaded = setOf(rootId, folderId, libraryRootId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    fun shellHeaderTabSwitchAfterUnpackedRecentlyDeactivatesChipAndResetsLibrarySortToNameAsc() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val unpackedTag = "inventory_smart_collection_chip_${InventorySmartCollectionStore.STARTER_ID_UNPACKED_RECENTLY}"
        composeRule.onNodeWithTag(unpackedTag).performClick()
        composeRule.waitForIdle()

        // Unpacked Recently applies NEWEST_FIRST and highlights its chip
        composeRule.onNodeWithTag(unpackedTag).assertIsSelected()
        composeRule.onNodeWithTag("inventory_sort_toggle").assertIsSelected()

        // Simulate shell header tapping LIBRARY directly via host.inventoryNavigation.selectTab
        composeRule.runOnIdle {
            host.inventoryNavigation.selectTab("library")
        }
        composeRule.waitForIdle()

        // LIBRARY resets sort order to NAME_ASC (sort toggle not selected)
        composeRule.onNodeWithTag("inventory_sort_toggle").assertIsNotSelected()

        // Open filter sheet on LIBRARY and confirm Unpacked Recently chip is deactivated
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(unpackedTag).assertIsNotSelected()
    }

    @Test
    fun switchingFromDemosToRecentDeactivatesChipAndResetsSortToNewestFirst() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val demosTag = "inventory_smart_collection_chip_${InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN}"
        composeRule.onNodeWithTag(demosTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(demosTag).assertIsSelected()
        composeRule.onNodeWithTag("inventory_sort_toggle").assertIsNotSelected()

        composeRule.runOnIdle {
            host.inventoryNavigation.selectTab("recent")
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(demosTag).assertIsNotSelected()
        composeRule.onNodeWithTag("inventory_sort_toggle").assertIsSelected()
    }

    @Test
    fun manualSearchSortOrDemosEditDeactivatesChipAndNextTapReappliesPreset() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val demosTag = "inventory_smart_collection_chip_${InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN}"
        composeRule.onNodeWithTag(demosTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(demosTag).assertIsSelected()
        composeRule.onNodeWithTag("inventory_demo_filter_chip").assertIsSelected()

        // Typing a search query immediately deactivates the chip
        composeRule.onNodeWithTag("inventory_search_input").performTextReplacement("cyber")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(demosTag).assertIsNotSelected()

        // Tapping the deactivated chip reapplies the preset instead of clearing all filters
        composeRule.onNodeWithTag(demosTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(demosTag).assertIsSelected()
        composeRule.onNodeWithTag("inventory_demo_filter_chip").assertIsSelected()

        // Toggling sort order deactivates the chip
        composeRule.onNodeWithTag("inventory_sort_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(demosTag).assertIsNotSelected()
        composeRule.onNodeWithTag("inventory_sort_toggle").assertIsSelected()

        // Tapping the chip again reapplies NAME_ASC and highlights the chip
        composeRule.onNodeWithTag(demosTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(demosTag).assertIsSelected()
        composeRule.onNodeWithTag("inventory_sort_toggle").assertIsNotSelected()

        // Tapping the unmodified active chip still toggles it off (clears filters)
        composeRule.onNodeWithTag(demosTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(demosTag).assertIsNotSelected()
        composeRule.onNodeWithTag("inventory_demo_filter_chip").assertIsNotSelected()
    }

    @Test
    fun activatingUnpackedRecentlyFromLibrarySwitchesToAllAndPreservesNewestFirst() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "library")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Open filter sheet on LIBRARY and activate Unpacked Recently
        composeRule.onNodeWithTag("inventory_filters_button").performClick()
        composeRule.waitForIdle()

        val unpackedTag = "inventory_smart_collection_chip_${InventorySmartCollectionStore.STARTER_ID_UNPACKED_RECENTLY}"
        composeRule.onNodeWithTag(unpackedTag).performClick()
        composeRule.waitForIdle()

        // Dismiss filter sheet
        composeRule.onNodeWithTag("inventory_filter_sheet_done").performClick()
        composeRule.waitForIdle()

        // Switched to ALL, preserved NEWEST_FIRST, and highlighted Unpacked Recently
        composeRule.onNodeWithTag(unpackedTag).assertIsSelected()
        composeRule.onNodeWithTag("inventory_sort_toggle").assertIsSelected()
    }
}
