package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.StarterAvatarCategory
import app.linkpoint.core.model.StarterOutfitEntry
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class StarterAvatarsPickerRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun withInventory(session: ViewerSession, state: InventoryState, block: () -> Unit) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        val previous = flow.value
        try {
            flow.value = state
            block()
        } finally {
            flow.value = previous
        }
    }

    private fun sampleEntries(): List<StarterOutfitEntry> = listOf(
        StarterOutfitEntry(
            folder = InventoryFolder(UUID.fromString("00000000-0000-4000-8000-000000005001"), UUID(0, 1), "Aiden", -1, 1),
            category = StarterAvatarCategory.MESH,
            categoryLabel = "Mesh",
        ),
        StarterOutfitEntry(
            folder = InventoryFolder(UUID.fromString("00000000-0000-4000-8000-000000005002"), UUID(0, 2), "Kira", -1, 1),
            category = StarterAvatarCategory.CLASSIC,
            categoryLabel = "Classic",
        ),
        StarterOutfitEntry(
            folder = InventoryFolder(UUID.fromString("00000000-0000-4000-8000-000000005003"), UUID(0, 3), "Orion", -1, 1),
            category = StarterAvatarCategory.FANTASY,
            categoryLabel = "Fantasy",
        ),
        StarterOutfitEntry(
            folder = InventoryFolder(UUID.fromString("00000000-0000-4000-8000-000000005004"), UUID(0, 4), "Sam", -1, 1),
            category = StarterAvatarCategory.OTHER,
            categoryLabel = "People",
        ),
    )

    @Test
    fun prefetchDrainsAllBatchesWithoutRequiringFolderIdChanges() = runBlocking {
        val ids = (1L..28L).map { UUID(0, it) }
        val loaded = mutableSetOf(ids.first())
        val requests = mutableListOf<List<UUID>>()
        val error = prefetchStarterFolderBatches(ids, { loaded }) { batch ->
            requests += batch
            loaded += batch
            null
        }
        assertEquals(null, error)
        assertEquals(ids.drop(1), requests.flatten())
        assertTrue(requests.all { it.size <= 12 })
        assertEquals(ids.toSet(), loaded)
    }

    @Test
    fun prefetchStopsAfterVisibleFailureInsteadOfSpinning() = runBlocking {
        val ids = (1L..28L).map { UUID(0, it) }
        var calls = 0
        val error = prefetchStarterFolderBatches(ids, { emptySet() }) {
            calls++
            "Unavailable"
        }
        assertEquals("Unavailable", error)
        assertEquals(1, calls)
    }

    @Test
    fun filterStarterOutfitsFiltersByCategoryAndSearchQuery() {
        val entries = sampleEntries()
        assertEquals(4, filterStarterOutfits(entries, query = "", selectedCategory = null).size)
        assertEquals(listOf("Aiden"), filterStarterOutfits(entries, query = "", selectedCategory = StarterAvatarCategory.MESH).map { it.folder.name })
        assertEquals(listOf("Orion"), filterStarterOutfits(entries, query = "ori", selectedCategory = null).map { it.folder.name })
        assertEquals(listOf("Sam"), filterStarterOutfits(entries, query = "people", selectedCategory = null).map { it.folder.name })
        assertTrue(filterStarterOutfits(entries, query = "Aiden", selectedCategory = StarterAvatarCategory.FANTASY).isEmpty())
    }

    @Test
    fun startersSubViewFiltersTogglesLayoutEnforcesReadOnlyAndLocksDuringEquip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val entries = sampleEntries()
        val aidenId = entries[0].folder.id
        val kiraId = entries[1].folder.id
        val snapshot = OutfitsInventorySnapshot(
            starterOutfitsRootId = UUID.fromString("00000000-0000-4000-8000-000000005000"),
            starterOutfitFolders = entries,
            starterOutfitFolderItems = mapOf(
                aidenId to listOf(
                    InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = aidenId,
                        name = "Jacket",
                        description = "",
                        assetType = 6,
                        invType = 6,
                        assetId = UUID.randomUUID(),
                    ),
                ),
            ),
            loadedStarterFolderIds = setOf(aidenId, kiraId),
        )
        var wornFolderId: UUID? = null
        var busyId by mutableStateOf<UUID?>(null)
        var statusMsg by mutableStateOf<OutfitStatusMessage?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OutfitsStartersSubView(
                    host = app.host,
                    outfitsSnapshot = snapshot,
                    isConnected = true,
                    isOutfitMutationBusy = busyId != null,
                    busyOutfitId = busyId,
                    status = statusMsg,
                    onStatus = { statusMsg = it },
                    onWearStarter = { folder ->
                        wornFolderId = folder.id
                        busyId = folder.id
                    },
                )
            }
        }

        // All cards render with accessible Wear buttons and no destructive/edit controls (read-only guard).
        val _ = composeRule.onNodeWithTag("starter_card_$aidenId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("starter_wear_$aidenId").assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        assertTrue(composeRule.onAllNodesWithTag("outfit_more_$aidenId").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("outfit_pin_$aidenId").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("outfit_remove_$aidenId").fetchSemanticsNodes().isEmpty())

        // Category chip filtering hides non-matching cards.
        val _ = composeRule.onNodeWithTag("starters_category_chip_classic").assertHeightIsAtLeast(48.dp).performClick()
        val _ = composeRule.onNodeWithTag("starter_card_$kiraId").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("starter_card_$aidenId").fetchSemanticsNodes().isEmpty())

        // Reset to All and search by name.
        val _ = composeRule.onNodeWithTag("starters_category_chip_all").performClick()
        composeRule.onNodeWithTag("starters_search_field").performTextInput("Aiden")
        val _ = composeRule.onNodeWithTag("starter_card_$aidenId").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("starter_card_$kiraId").fetchSemanticsNodes().isEmpty())

        // Clear search and toggle Grid -> List view.
        val _ = composeRule.onNodeWithTag("starters_search_clear").performClick()
        val _ = composeRule.onNodeWithTag("starters_view_mode_toggle").assertHeightIsAtLeast(48.dp).performClick()
        val _ = composeRule.onNodeWithTag("starter_card_$aidenId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("starter_card_$kiraId").assertIsDisplayed()

        // Tapping Wear invokes callback, displays inline equipping progress, and locks other cards.
        composeRule.mainClock.autoAdvance = false
        val _ = composeRule.onNodeWithTag("starter_wear_$aidenId").performClick()
        composeRule.mainClock.advanceTimeBy(100L)
        assertEquals(aidenId, wornFolderId)
        val _ = composeRule.onNodeWithTag("starter_equipping_$aidenId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("starter_wear_$aidenId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("starter_wear_$kiraId").assertIsNotEnabled()

        // Error status displays actionable banner.
        busyId = null
        statusMsg = OutfitStatusMessage("Copy failed: disconnected", isError = true)
        composeRule.mainClock.autoAdvance = true
        val _ = composeRule.onNodeWithTag("starters_status_banner").assertIsDisplayed()
    }

    @Test
    fun emptySavedSubViewAndOnboardingBannerNavigateToStartersAndDismissCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000006001")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000006002")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000006003")
        val libClothingId = UUID.fromString("00000000-0000-4000-8000-000000006004")
        val initialOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000006005")
        val starterFolderId = UUID.fromString("00000000-0000-4000-8000-000000006006")
        withInventory(
            app.host.session,
            InventoryState(
                rootId = rootId,
                libraryRootId = libRootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                    libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
                    initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1),
                    starterFolderId to InventoryFolder(starterFolderId, initialOutfitsId, "Starter Classic", -1, 1),
                ),
                loaded = setOf(myOutfitsId, initialOutfitsId),
            ),
        ) {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsAppearanceScreen(host = app.host)
                }
            }

            // First-session onboarding banner appears when savedOutfitFolders is empty and can be dismissed.
            val _ = composeRule.onNodeWithTag("outfits_starter_onboarding_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("outfits_starter_banner_dismiss").assertHeightIsAtLeast(48.dp).performClick()
            assertTrue(composeRule.onAllNodesWithTag("outfits_starter_onboarding_banner").fetchSemanticsNodes().isEmpty())

            // Empty Saved tab still exposes the direct Choose a Starter Avatar CTA which navigates to starters.
            val _ = composeRule.onNodeWithTag("outfits_saved_choose_starter_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
            assertEquals("starters", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        }
    }

    @Test
    fun emptyOutfitLookbookSheetChooseStarterButtonNavigatesToStartersAndCloses() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000007001")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000007002")
        withInventory(
            app.host.session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                ),
                loaded = setOf(myOutfitsId),
            ),
        ) {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
            var closed = false

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookSheet(
                        host = app.host,
                        onClose = { closed = true },
                        embeddedInSheet = true,
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("lookbook_choose_starter_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
            assertTrue(closed)
            assertEquals("starters", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        }
    }
}
