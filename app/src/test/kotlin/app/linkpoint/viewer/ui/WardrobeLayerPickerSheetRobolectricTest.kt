package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [WardrobeLayerPickerSheet] batches all
 * unloaded standard wardrobe folders into a single folder-fetch call and surfaces status/error
 * feedback cleanly.
 */
@RunWith(RobolectricTestRunner::class)
class WardrobeLayerPickerSheetRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val flow = runCatching {
            ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }.get(host.session)
        }.getOrElse {
            val invState = ViewerSession::class.java.getDeclaredField("inventoryState").apply { isAccessible = true }.get(host.session)
            invState.javaClass.getDeclaredField("_inventory").apply { isAccessible = true }.get(invState)
        } as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun buildUnloadedWardrobeInventory(): Pair<InventoryState, List<UUID>> {
        val rootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val currentOutfitId = UUID.randomUUID()
        val outfitsExtraId = UUID.randomUUID()
        val receivedItemsId = UUID.randomUUID()
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                bodyPartsId to InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                currentOutfitId to InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
                outfitsExtraId to InventoryFolder(outfitsExtraId, rootId, "Marketplace Listings", 50, 1),
                receivedItemsId to InventoryFolder(receivedItemsId, rootId, "Received Items", -1, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        return inv to BomLayerManagerLogic.unloadedWardrobeFolderIds(inv)
    }

    @Test
    fun fetchButtonBatchesAllUnloadedWardrobeFoldersIntoSingleCall() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("wardrobe_batch_fetch_success_test")
        val (inv, expectedFolders) = buildUnloadedWardrobeInventory()
        assertEquals(7, expectedFolders.size)
        setInventory(host, inv)

        val fetchedBatches = mutableListOf<List<UUID>>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                WardrobeLayerPickerSheet(
                    host = host,
                    initialSlot = null,
                    initialCategory = LayerManagerCategory.ALL,
                    wornWearableIds = emptySet(),
                    attachedIds = emptySet(),
                    onWearItem = { _, _ -> },
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = { folderIds ->
                        fetchedBatches += folderIds
                    },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("bom_fetch_wardrobe_folders", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("bom_fetch_wardrobe_folders").performClick()

        val syncedLabel = app.getString(R.string.bom_wardrobe_status_synced_folders)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fetchedBatches.isNotEmpty() &&
                composeRule.onAllNodesWithText(syncedLabel).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals("Expected one batched call instead of 7 serial calls", 1, fetchedBatches.size)
        assertEquals(expectedFolders, fetchedBatches.single())
        val _ = composeRule.onNodeWithText(syncedLabel).assertIsDisplayed()
    }

    @Test
    fun fetchButtonSurfacesErrorMessageWhenBatchedFetchFails() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("wardrobe_batch_fetch_error_test")
        val (inv, expectedFolders) = buildUnloadedWardrobeInventory()
        setInventory(host, inv)

        val fetchedBatches = mutableListOf<List<UUID>>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                WardrobeLayerPickerSheet(
                    host = host,
                    initialSlot = null,
                    initialCategory = LayerManagerCategory.ALL,
                    wornWearableIds = emptySet(),
                    attachedIds = emptySet(),
                    onWearItem = { _, _ -> },
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = { folderIds ->
                        fetchedBatches += folderIds
                        throw IOException("Simulated wardrobe batch failure")
                    },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("bom_fetch_wardrobe_folders", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("bom_fetch_wardrobe_folders").performClick()

        val expectedError = app.getString(R.string.bom_wardrobe_error_load_folder)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fetchedBatches.isNotEmpty() &&
                composeRule.onAllNodesWithText(expectedError).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals(1, fetchedBatches.size)
        assertEquals(expectedFolders, fetchedBatches.single())
        val _ = composeRule.onNodeWithText(expectedError).assertIsDisplayed()
    }
}
