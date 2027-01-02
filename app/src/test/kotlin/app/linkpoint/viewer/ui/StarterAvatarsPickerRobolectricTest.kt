package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StarterAvatarsPickerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val _ = composeRule.onNodeWithTag("starters_category_chip_all").assertIsSelected()
        val classicChip = composeRule.onNodeWithTag("starters_category_chip_classic")
        val _ = classicChip.assertHeightIsAtLeast(48.dp).assertIsNotSelected().performClick()
        val _ = classicChip.assertIsSelected()
        val _ = composeRule.onNodeWithTag("starters_category_chip_all").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("starter_card_$kiraId").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("starter_card_$aidenId").fetchSemanticsNodes().isEmpty())

        // Reset to All and search by name.
        val _ = composeRule.onNodeWithTag("starters_category_chip_all").performClick()
        val _ = composeRule.onNodeWithTag("starters_category_chip_all").assertIsSelected()
        val _ = classicChip.assertIsNotSelected()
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

    private fun sampleCatalogEntries(count: Int = 20): List<StarterOutfitEntry> {
        val parentId = UUID.fromString("00000000-0000-4000-8000-000000009000")
        return (1..count).map { index ->
            val isFantasy = index > 16
            StarterOutfitEntry(
                folder = InventoryFolder(
                    id = UUID.fromString(String.format(Locale.US, "00000000-0000-4000-8000-%012d", 9000 + index)),
                    parentId = parentId,
                    name = if (isFantasy) "Zephyr %02d".format(Locale.US, index) else "Alpha %02d".format(Locale.US, index),
                    typeDefault = -1,
                    version = 1,
                ),
                category = if (isFantasy) StarterAvatarCategory.FANTASY else StarterAvatarCategory.MESH,
                categoryLabel = if (isFantasy) "Fantasy" else "Mesh",
            )
        }
    }

    private fun sampleItemFor(folderId: UUID): InventoryItem = InventoryItem(
        id = UUID.nameUUIDFromBytes("item-$folderId".toByteArray()),
        parentId = folderId,
        name = "Starter Outfit Item",
        description = "",
        assetType = 6,
        invType = 6,
        assetId = UUID.nameUUIDFromBytes("asset-$folderId".toByteArray()),
    )

    @Test
    fun selectStarterFoldersToPrefetchPrioritizesRootVisibleAndFilteredAcrossBatches() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000008000")
        val allIds = (1..20).map { index ->
            UUID.fromString(String.format(Locale.US, "00000000-0000-4000-8000-%012d", 8000 + index))
        }

        val firstBatch = selectStarterFoldersToPrefetch(
            starterOutfitsRootId = rootId,
            visibleStarterFolderIds = listOf(allIds[15], allIds[16]),
            filteredStarterFolderIds = allIds,
            loadedFolderIds = emptySet(),
        )
        assertEquals(STARTER_PREFETCH_BATCH_SIZE, firstBatch.size)
        assertEquals(rootId, firstBatch[0])
        assertEquals(allIds[15], firstBatch[1])
        assertEquals(allIds[16], firstBatch[2])
        assertEquals(allIds.subList(0, 9), firstBatch.subList(3, 12))

        val loadedAfterFirst = firstBatch.toSet()
        val secondBatch = selectStarterFoldersToPrefetch(
            starterOutfitsRootId = rootId,
            visibleStarterFolderIds = listOf(allIds[18], allIds[19]),
            filteredStarterFolderIds = allIds,
            loadedFolderIds = loadedAfterFirst,
        )
        assertEquals(9, secondBatch.size)
        assertEquals(listOf(allIds[18], allIds[19]), secondBatch.subList(0, 2))
        assertEquals(allIds.subList(9, 15) + allIds[17], secondBatch.subList(2, 9))
        assertTrue(secondBatch.none { it in loadedAfterFirst })
    }

    @Test
    fun selectStarterFoldersToPrefetchDeduplicatesAndSkipsFailedFolders() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000008100")
        val f1 = UUID.fromString("00000000-0000-4000-8000-000000008101")
        val f2 = UUID.fromString("00000000-0000-4000-8000-000000008102")
        val f3 = UUID.fromString("00000000-0000-4000-8000-000000008103")

        val selected = selectStarterFoldersToPrefetch(
            starterOutfitsRootId = rootId,
            visibleStarterFolderIds = listOf(rootId, f1, f2, f1),
            filteredStarterFolderIds = listOf(f1, f2, f3, f3),
            loadedFolderIds = emptySet(),
            failedFolderIds = setOf(f2),
        )
        assertEquals(listOf(rootId, f1, f3), selected)
        assertTrue(
            selectStarterFoldersToPrefetch(
                starterOutfitsRootId = rootId,
                visibleStarterFolderIds = listOf(f1),
                filteredStarterFolderIds = listOf(f1, f2),
                loadedFolderIds = emptySet(),
                batchSize = 0,
            ).isEmpty(),
        )
    }

    @Test
    fun startersSubViewPrefetchesBeyondTwelveEntriesAndPrioritizesVisibleScrolledCards() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000009000")
        val entries = sampleCatalogEntries(20)
        val targetEntry = entries[18]
        val fetchedBatches = mutableListOf<List<UUID>>()
        var isConnected by mutableStateOf(false)
        var snapshot by mutableStateOf(
            OutfitsInventorySnapshot(
                starterOutfitsRootId = rootId,
                starterOutfitFolders = entries,
            ),
        )

        withInventory(app.host.session, InventoryState(loaded = setOf(rootId))) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsStartersSubView(
                        host = app.host,
                        outfitsSnapshot = snapshot,
                        isConnected = isConnected,
                        isOutfitMutationBusy = false,
                        busyOutfitId = null,
                        status = null,
                        onStatus = {},
                        onWearStarter = {},
                        fetchInventoryFolders = { ids ->
                            val _ = fetchedBatches.add(ids)
                            val newItems = ids.associateWith { listOf(sampleItemFor(it)) }
                            snapshot = snapshot.copy(
                                starterOutfitFolderItems = snapshot.starterOutfitFolderItems + newItems,
                                loadedStarterFolderIds = snapshot.loadedStarterFolderIds + ids,
                            )
                        },
                    )
                }
            }

            // Scroll to card 19 (index 18, past STARTER_PREFETCH_BATCH_SIZE) before connecting.
            val _ = composeRule.onNodeWithTag("starters_content_grid")
                .performScrollToKey("starter_${targetEntry.folder.id}")
            composeRule.waitForIdle()
            assertTrue(fetchedBatches.isEmpty())

            // Connecting triggers multi-batch prefetch prioritizing the visible scrolled card.
            isConnected = true
            composeRule.waitForIdle()

            assertTrue(fetchedBatches.size >= 2)
            assertEquals(STARTER_PREFETCH_BATCH_SIZE, fetchedBatches.first().size)
            assertTrue(targetEntry.folder.id in fetchedBatches.first())
            assertEquals(entries.map { it.folder.id }.toSet(), fetchedBatches.flatten().toSet())
            val _ = composeRule.onNodeWithTag("starter_meta_${targetEntry.folder.id}")
                .assertIsDisplayed()
                .assertTextContains("1 item", substring = true)
        }
    }

    @Test
    fun startersSubViewPrefetchesFilteredEntriesPastTwelveOnCategoryAndSearchFilter() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000009000")
        val entries = sampleCatalogEntries(20)
        val fantasyIds = entries.subList(16, 20).map { it.folder.id }
        val alpha15 = entries[14]
        val fetchedBatches = mutableListOf<List<UUID>>()
        var isConnected by mutableStateOf(false)
        var snapshot by mutableStateOf(
            OutfitsInventorySnapshot(
                starterOutfitsRootId = rootId,
                starterOutfitFolders = entries,
            ),
        )

        withInventory(app.host.session, InventoryState(loaded = setOf(rootId))) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsStartersSubView(
                        host = app.host,
                        outfitsSnapshot = snapshot,
                        isConnected = isConnected,
                        isOutfitMutationBusy = false,
                        busyOutfitId = null,
                        status = null,
                        onStatus = {},
                        onWearStarter = {},
                        fetchInventoryFolders = { ids ->
                            val _ = fetchedBatches.add(ids)
                            val newItems = ids.associateWith { listOf(sampleItemFor(it)) }
                            snapshot = snapshot.copy(
                                starterOutfitFolderItems = snapshot.starterOutfitFolderItems + newItems,
                                loadedStarterFolderIds = snapshot.loadedStarterFolderIds + ids,
                            )
                        },
                    )
                }
            }

            // Filter to Fantasy (indices 16..19, all past index 12) then connect.
            val _ = composeRule.onNodeWithTag("starters_category_chip_fantasy").performClick()
            isConnected = true
            composeRule.waitForIdle()

            assertEquals(1, fetchedBatches.size)
            assertEquals(fantasyIds.toSet(), fetchedBatches.first().toSet())
            val _ = composeRule.onNodeWithTag("starters_content_grid")
                .performScrollToKey("starter_${fantasyIds.last()}")
            val _ = composeRule.onNodeWithTag("starter_meta_${fantasyIds.last()}")
                .assertIsDisplayed()
                .assertTextContains("1 item", substring = true)

            // Disconnect, scroll back to header, switch to All, search for "Alpha 15" (index 14 > 12), and reconnect.
            isConnected = false
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("starters_content_grid")
                .performScrollToKey("starters_category_chips")
            val _ = composeRule.onNodeWithTag("starters_category_chip_all").performClick()
            val _ = composeRule.onNodeWithTag("starters_content_grid")
                .performScrollToKey("starters_search_bar")
            composeRule.onNodeWithTag("starters_search_field").performTextInput("Alpha 15")
            isConnected = true
            composeRule.waitForIdle()

            assertEquals(2, fetchedBatches.size)
            assertEquals(listOf(alpha15.folder.id), fetchedBatches[1])
            val _ = composeRule.onNodeWithTag("starter_meta_${alpha15.folder.id}")
                .assertIsDisplayed()
                .assertTextContains("1 item", substring = true)
        }
    }

    @Test
    fun startersSubViewFailureGuardSuppressesRetryLoopsAndResetsOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000009000")
        val entries = sampleCatalogEntries(16)
        val fetchedBatches = mutableListOf<List<UUID>>()
        var shouldFail = true
        var isConnected by mutableStateOf(true)
        var statusMsg by mutableStateOf<OutfitStatusMessage?>(null)
        var snapshot by mutableStateOf(
            OutfitsInventorySnapshot(
                starterOutfitsRootId = rootId,
                starterOutfitFolders = entries,
            ),
        )

        withInventory(app.host.session, InventoryState(loaded = setOf(rootId))) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsStartersSubView(
                        host = app.host,
                        outfitsSnapshot = snapshot,
                        isConnected = isConnected,
                        isOutfitMutationBusy = false,
                        busyOutfitId = null,
                        status = statusMsg,
                        onStatus = { statusMsg = it },
                        onWearStarter = {},
                        fetchInventoryFolders = { ids ->
                            val _ = fetchedBatches.add(ids)
                            if (shouldFail) {
                                error("Simulated folder fetch failure")
                            }
                            val newItems = ids.associateWith { listOf(sampleItemFor(it)) }
                            snapshot = snapshot.copy(
                                starterOutfitFolderItems = snapshot.starterOutfitFolderItems + newItems,
                                loadedStarterFolderIds = snapshot.loadedStarterFolderIds + ids,
                            )
                        },
                    )
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("starters_status_banner").assertIsDisplayed()

            // Scrolling down and toggling view mode must never retry any previously failed folder ID.
            val _ = composeRule.onNodeWithTag("starters_content_grid")
                .performScrollToKey("starter_${entries.last().folder.id}")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("starters_content_grid")
                .performScrollToKey("starters_section_header")
            val _ = composeRule.onNodeWithTag("starters_view_mode_toggle").performClick()
            composeRule.waitForIdle()

            val attemptedIdsBeforeReconnect = fetchedBatches.flatten()
            assertEquals(entries.size, attemptedIdsBeforeReconnect.size)
            assertEquals(entries.map { it.folder.id }.toSet(), attemptedIdsBeforeReconnect.toSet())
            val batchCountBeforeReconnect = fetchedBatches.size

            // Another view toggle still triggers zero retries while disconnected has not occurred.
            val _ = composeRule.onNodeWithTag("starters_view_mode_toggle").performClick()
            composeRule.waitForIdle()
            assertEquals(batchCountBeforeReconnect, fetchedBatches.size)

            // Reconnecting clears failedStarterFolderIds and retries all unloaded folders.
            isConnected = false
            composeRule.waitForIdle()
            shouldFail = false
            isConnected = true
            composeRule.waitForIdle()

            assertEquals(entries.map { it.folder.id }.toSet(), snapshot.loadedStarterFolderIds)
        }
    }

    @Test
    fun startersSubViewSuppressesRetryWhenSimulatorOmitsFolderWithoutThrowing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000009000")
        val entries = sampleCatalogEntries(14)
        val omittedId = entries[0].folder.id
        val fetchCounts = mutableMapOf<UUID, Int>()
        var snapshot by mutableStateOf(
            OutfitsInventorySnapshot(
                starterOutfitsRootId = rootId,
                starterOutfitFolders = entries,
            ),
        )

        withInventory(app.host.session, InventoryState(loaded = setOf(rootId))) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsStartersSubView(
                        host = app.host,
                        outfitsSnapshot = snapshot,
                        isConnected = true,
                        isOutfitMutationBusy = false,
                        busyOutfitId = null,
                        status = null,
                        onStatus = {},
                        onWearStarter = {},
                        fetchInventoryFolders = { ids ->
                            for (id in ids) {
                                fetchCounts[id] = (fetchCounts[id] ?: 0) + 1
                            }
                            val returnedIds = ids.filterNot { it == omittedId }
                            val newItems = returnedIds.associateWith { listOf(sampleItemFor(it)) }
                            snapshot = snapshot.copy(
                                starterOutfitFolderItems = snapshot.starterOutfitFolderItems + newItems,
                                loadedStarterFolderIds = snapshot.loadedStarterFolderIds + returnedIds,
                            )
                        },
                    )
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("starters_view_mode_toggle").performClick()
            composeRule.waitForIdle()

            assertEquals(1, fetchCounts[omittedId])
            assertFalse(omittedId in snapshot.loadedStarterFolderIds)
            assertEquals(entries.size - 1, snapshot.loadedStarterFolderIds.size)
        }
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

    @Test
    fun startersSubViewStacksListModeWearButtonAt360dpLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000009100")
        val aidenId = UUID.fromString("00000000-0000-4000-8000-000000009101")
        val kiraId = UUID.fromString("00000000-0000-4000-8000-000000009102")
        val snapshot = OutfitsInventorySnapshot(
            starterOutfitsRootId = rootId,
            starterOutfitFolders = listOf(
                StarterOutfitEntry(
                    folder = InventoryFolder(aidenId, rootId, "Aiden - Mesh", 0, 1),
                    category = StarterAvatarCategory.MESH,
                    categoryLabel = "Mesh",
                ),
                StarterOutfitEntry(
                    folder = InventoryFolder(kiraId, rootId, "Kira - Classic", 0, 1),
                    category = StarterAvatarCategory.CLASSIC,
                    categoryLabel = "Classic",
                ),
            ),
            loadedStarterFolderIds = setOf(aidenId, kiraId),
        )
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(360, 800)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp)) {
                        OutfitsStartersSubView(
                            host = app.host,
                            outfitsSnapshot = snapshot,
                            isConnected = true,
                            isOutfitMutationBusy = false,
                            busyOutfitId = null,
                            status = null,
                            onStatus = {},
                            onWearStarter = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Toggle to List mode and verify Wear button stacks below title at 1.5x font scale
        val _ = composeRule.onNodeWithTag("starters_view_mode_toggle").performClick()
        composeRule.waitForIdle()

        val nameBounds = composeRule.onNodeWithTag("starter_name_$aidenId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val wearBounds = composeRule.onNodeWithTag("starter_wear_$aidenId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Wear button to stack below starter name in list mode at 360dp 1.5x font scale",
            wearBounds.top >= nameBounds.bottom - 1.dp,
        )
    }

    @Test
    fun starterAvatarCardCapsDimensionsOnConstrainedTierAndEvictsOnMemoryTrim() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previousTier = app.host._deviceTier.value
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000006001")
        val textureId = UUID.fromString("00000000-0000-4000-8000-000000006002")
        val entry = StarterOutfitEntry(
            folder = InventoryFolder(
                id = folderId,
                parentId = UUID(0, 1),
                name = "Constrained Starter",
                typeDefault = -1,
                version = 1,
                thumbnailId = textureId,
            ),
            category = StarterAvatarCategory.MESH,
            categoryLabel = "Mesh",
        )
        val requestedDims = mutableListOf<Int>()
        val allocatedBitmaps = mutableListOf<Bitmap>()
        val largeTexture = TextureData(
            width = 512,
            height = 512,
            hasAlpha = true,
            levels = listOf(ByteArray(512 * 512 * 4) { 0x7F.toByte() }),
            isTopDown = true,
        )
        try {
            app.host._deviceTier.value = DeviceTier.CONSTRAINED
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    StarterAvatarCard(
                        host = app.host,
                        entry = entry,
                        folderItems = emptyList(),
                        itemCount = 3,
                        isConnected = true,
                        isOutfitMutationBusy = false,
                        isThisStarterBusy = false,
                        gridMode = true,
                        onWear = {},
                        fetchRemoteTexture = { _, targetMaxDim ->
                            requestedDims.add(targetMaxDim)
                            largeTexture
                        },
                        decodeDispatcher = Dispatchers.Main.immediate,
                        onThumbnailBitmapAllocated = { allocatedBitmaps.add(it) },
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                allocatedBitmaps.isNotEmpty()
            }
            composeRule.waitForIdle()

            assertEquals(listOf(starterThumbnailMaxDimensionPx(DeviceTier.CONSTRAINED)), requestedDims)
            val bmp = allocatedBitmaps.single()
            assertTrue("Expected constrained width <= 128, got ${bmp.width}", bmp.width <= 128)
            assertTrue("Expected constrained height <= 128, got ${bmp.height}", bmp.height <= 128)
            assertFalse("Expected live bitmap before trim", bmp.isRecycled)
            val _ = composeRule.onNodeWithTag("starter_thumb_image_$folderId").assertIsDisplayed()

            app.host.trimMemory(MemoryTrimTier.NORMAL)
            composeRule.waitUntil(timeoutMillis = 5_000) {
                bmp.isRecycled
            }
            composeRule.waitForIdle()

            assertTrue("Expected starter thumbnail bitmap recycled on memory trim", bmp.isRecycled)
            val _ = composeRule.onNodeWithTag("starter_thumb_fallback_$folderId").assertIsDisplayed()
        } finally {
            app.host._deviceTier.value = previousTier
        }
    }

    @Test
    fun starterAvatarCardRecyclesThumbnailOnDisposal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000006003")
        val textureId = UUID.fromString("00000000-0000-4000-8000-000000006004")
        val entry = StarterOutfitEntry(
            folder = InventoryFolder(
                id = folderId,
                parentId = UUID(0, 1),
                name = "Disposable Starter",
                typeDefault = -1,
                version = 1,
                thumbnailId = textureId,
            ),
            category = StarterAvatarCategory.CLASSIC,
            categoryLabel = "Classic",
        )
        val allocatedBitmaps = mutableListOf<Bitmap>()
        val texture = TextureData(
            width = 256,
            height = 256,
            hasAlpha = true,
            levels = listOf(ByteArray(256 * 256 * 4) { 0x40.toByte() }),
            isTopDown = true,
        )
        var showCard by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showCard) {
                    StarterAvatarCard(
                        host = app.host,
                        entry = entry,
                        folderItems = emptyList(),
                        itemCount = 1,
                        isConnected = true,
                        isOutfitMutationBusy = false,
                        isThisStarterBusy = false,
                        gridMode = false,
                        onWear = {},
                        fetchRemoteTexture = { _, _ -> texture },
                        decodeDispatcher = Dispatchers.Main.immediate,
                        onThumbnailBitmapAllocated = { allocatedBitmaps.add(it) },
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            allocatedBitmaps.isNotEmpty()
        }
        val bmp = allocatedBitmaps.single()
        assertFalse(bmp.isRecycled)

        showCard = false
        composeRule.waitForIdle()
        assertTrue("Expected starter thumbnail bitmap recycled on disposal", bmp.isRecycled)
    }
}
