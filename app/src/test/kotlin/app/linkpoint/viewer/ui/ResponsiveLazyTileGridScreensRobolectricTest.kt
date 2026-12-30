package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that Inventory, Outfits Saved, Outfits Starters,
 * and Offline Companion Hub grids collapse to 1 column at large font scales on phones and cap at
 * 4 columns on 1280dp tablets while preserving WIDE_GRID container widths.
 */
@RunWith(RobolectricTestRunner::class)
class ResponsiveLazyTileGridScreensRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    private data class SampleCatalog(
        val state: InventoryState,
        val rootItemIds: List<UUID>,
        val savedOutfitIds: List<UUID>,
        val starterOutfitIds: List<UUID>,
    )

    private fun buildSampleCatalog(): SampleCatalog {
        val rootId = UUID.fromString("00000000-0000-4000-9100-000000000001")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-9100-000000000002")
        val cofId = UUID.fromString("00000000-0000-4000-9100-000000000003")
        val libraryRootId = UUID.fromString("00000000-0000-4000-9100-000000000004")
        val libraryClothingId = UUID.fromString("00000000-0000-4000-9100-000000000005")
        val initialOutfitsId = UUID.fromString("00000000-0000-4000-9100-000000000006")

        val savedOutfits = (1..8).map { idx ->
            InventoryFolder(
                id = UUID.fromString("00000000-0000-4000-9200-%012d".format(idx)),
                parentId = myOutfitsId,
                name = "Saved Outfit %02d".format(idx),
                typeDefault = 47,
                version = 1,
            )
        }
        val starterOutfits = (1..8).map { idx ->
            InventoryFolder(
                id = UUID.fromString("00000000-0000-4000-9300-%012d".format(idx)),
                parentId = initialOutfitsId,
                name = "Starter Avatar %02d".format(idx),
                typeDefault = -1,
                version = 1,
            )
        }
        val rootItems = (1..10).map { idx ->
            val id = UUID.fromString("00000000-0000-4000-9400-%012d".format(idx))
            InventoryItem(
                id = id,
                parentId = rootId,
                name = "Inventory Item %02d".format(idx),
                assetType = 6,
                invType = 6,
                description = "",
                assetId = id,
            )
        }
        val folders = buildMap {
            put(rootId, InventoryFolder(rootId, null, "My Inventory", 8, 1))
            put(myOutfitsId, InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1))
            put(cofId, InventoryFolder(cofId, rootId, "Current Outfit", 46, 1))
            put(libraryRootId, InventoryFolder(libraryRootId, null, "Library", 8, 1))
            put(libraryClothingId, InventoryFolder(libraryClothingId, libraryRootId, "Clothing", 5, 1))
            put(initialOutfitsId, InventoryFolder(initialOutfitsId, libraryClothingId, "Initial Outfits", -1, 1))
            savedOutfits.forEach { put(it.id, it) }
            starterOutfits.forEach { put(it.id, it) }
        }
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(rootId to rootItems),
            loaded = setOf(rootId, myOutfitsId, cofId, libraryRootId, libraryClothingId, initialOutfitsId) +
                savedOutfits.map { it.id } +
                starterOutfits.map { it.id },
        )
        return SampleCatalog(
            state = state,
            rootItemIds = rootItems.map { it.id },
            savedOutfitIds = savedOutfits.map { it.id },
            starterOutfitIds = starterOutfits.map { it.id },
        )
    }

    private fun countSameRow(cardBounds: List<DpRect>): Int {
        val firstTop = cardBounds.first().top.value
        return cardBounds.count { kotlin.math.abs(it.top.value - firstTop) <= 2f }
    }

    @Test
    fun inventoryGridCollapsesToOneColumnAtLargeFontOn360dpPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        val catalog = buildSampleCatalog()
        setSessionInventory(host.session, catalog.state)
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("inventory_content_grid")
            .performScrollToKey("item_${catalog.rootItemIds[0]}")
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("inventory_content_grid").getBoundsInRoot()
        val first = composeRule.onNodeWithTag("inventory_grid_item_${catalog.rootItemIds[0]}").getUnclippedBoundsInRoot()
        val second = composeRule.onNodeWithTag("inventory_grid_item_${catalog.rootItemIds[1]}").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Inventory card to span single column (> 80% of ${gridBounds.width}), got ${first.width}",
            first.width > gridBounds.width * 0.8f,
        )
        assertTrue(
            "Expected Inventory grid to collapse to 1 column at 360dp and 1.5x font scale (item1=$first, item2=$second)",
            second.top >= first.bottom,
        )
    }

    @Test
    fun inventoryGridCapsAtFourColumnsOn1280dpTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val catalog = buildSampleCatalog()
        setSessionInventory(host.session, catalog.state)
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("inventory_content_grid").assertIsDisplayed().getBoundsInRoot()
        assertTrue("Expected WIDE_GRID width > 960dp on 1280dp tablet, got ${gridBounds.width}", gridBounds.width > 960.dp)

        // Root has 2 folders before rootItems, so rootItems[2..5] form a complete 4-column row
        // and rootItems[6] wraps to the next row.
        val _ = composeRule
            .onNodeWithTag("inventory_content_grid")
            .performScrollToKey("item_${catalog.rootItemIds[2]}")
        composeRule.waitForIdle()

        val bounds = catalog.rootItemIds.subList(2, 7).map { id ->
            composeRule.onNodeWithTag("inventory_grid_item_$id").getUnclippedBoundsInRoot()
        }
        assertEquals("Expected Inventory grid to cap at 4 columns on 1280dp tablet", 4, countSameRow(bounds))
    }

    @Test
    fun outfitsSavedGridCollapsesToOneColumnAtLargeFontOn360dpPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        val catalog = buildSampleCatalog()
        setSessionInventory(host.session, catalog.state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    OutfitsAppearanceScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("outfits_content_grid")
            .performScrollToKey("outfit_${catalog.savedOutfitIds[0]}")
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("outfits_content_grid").getBoundsInRoot()
        val first = composeRule.onNodeWithTag("outfit_card_${catalog.savedOutfitIds[0]}").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Outfits Saved card to span single column (> 80% of ${gridBounds.width}) at 360dp and 2.0x font scale, got ${first.width}",
            first.width > gridBounds.width * 0.8f,
        )
    }

    @Test
    fun outfitsSavedGridCapsAtFourColumnsOn1280dpTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val catalog = buildSampleCatalog()
        setSessionInventory(host.session, catalog.state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OutfitsAppearanceScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("outfits_content_grid").assertIsDisplayed().getBoundsInRoot()
        assertTrue("Expected WIDE_GRID width > 960dp on 1280dp tablet, got ${gridBounds.width}", gridBounds.width > 960.dp)

        val _ = composeRule
            .onNodeWithTag("outfits_content_grid")
            .performScrollToKey("outfit_${catalog.savedOutfitIds[0]}")
        composeRule.waitForIdle()

        val firstRowBounds = catalog.savedOutfitIds.take(4).map { id ->
            composeRule.onNodeWithTag("outfit_card_$id").getUnclippedBoundsInRoot()
        }
        assertEquals("Expected first 4 Saved Outfit cards on row 1", 4, countSameRow(firstRowBounds))
        assertTrue(
            "Expected 4-column Saved Outfit cards to be wide (> 240dp on 1280dp tablet), got ${firstRowBounds[0].width}",
            firstRowBounds[0].width > 240.dp,
        )

        val _ = composeRule
            .onNodeWithTag("outfits_content_grid")
            .performScrollToKey("outfit_${catalog.savedOutfitIds[4]}")
        composeRule.waitForIdle()
        val fifthCard = composeRule.onNodeWithTag("outfit_card_${catalog.savedOutfitIds[4]}").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 5th Saved Outfit card to align in column 1 on row 2",
            kotlin.math.abs(fifthCard.left.value - firstRowBounds[0].left.value) <= 2f,
        )
    }

    @Test
    fun outfitsStartersGridCollapsesToOneColumnAtLargeFontOn412dpPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w412dp-h915dp-port")
        val catalog = buildSampleCatalog()
        setSessionInventory(host.session, catalog.state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    OutfitsAppearanceScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("starters_content_grid")
            .performScrollToNode(hasTestTag("starter_card_${catalog.starterOutfitIds[0]}"))
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("starters_content_grid").getBoundsInRoot()
        val first = composeRule.onNodeWithTag("starter_card_${catalog.starterOutfitIds[0]}").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Outfits Starters card to span single column (> 80% of ${gridBounds.width}) at 412dp and 1.5x font scale, got ${first.width}",
            first.width > gridBounds.width * 0.8f,
        )
    }

    @Test
    fun outfitsStartersGridCapsAtFourColumnsOn1280dpTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val catalog = buildSampleCatalog()
        setSessionInventory(host.session, catalog.state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OutfitsAppearanceScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("starters_content_grid").assertIsDisplayed().getBoundsInRoot()
        assertTrue("Expected WIDE_GRID width > 960dp on 1280dp tablet, got ${gridBounds.width}", gridBounds.width > 960.dp)

        val _ = composeRule
            .onNodeWithTag("starters_content_grid")
            .performScrollToNode(hasTestTag("starter_card_${catalog.starterOutfitIds[0]}"))
        composeRule.waitForIdle()

        val firstRowBounds = catalog.starterOutfitIds.take(4).map { id ->
            composeRule.onNodeWithTag("starter_card_$id").getUnclippedBoundsInRoot()
        }
        assertEquals("Expected first 4 Starter Avatar cards on row 1", 4, countSameRow(firstRowBounds))
        assertTrue(
            "Expected 4-column Starter Avatar cards to be wide (> 240dp on 1280dp tablet), got ${firstRowBounds[0].width}",
            firstRowBounds[0].width > 240.dp,
        )

        val _ = composeRule
            .onNodeWithTag("starters_content_grid")
            .performScrollToNode(hasTestTag("starter_card_${catalog.starterOutfitIds[4]}"))
        composeRule.waitForIdle()
        val fifthCard = composeRule.onNodeWithTag("starter_card_${catalog.starterOutfitIds[4]}").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 5th Starter Avatar card to align in column 1 on row 2",
            kotlin.math.abs(fifthCard.left.value - firstRowBounds[0].left.value) <= 2f,
        )
    }

    @Test
    fun offlineCompanionHubOutfitsGridCollapsesToOneColumnAtLargeFontOn360dpPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        val account = SavedAccountProfile("agni", "Second Life", "Large Font Resident", lastLoginMs = 100L)
        val _ = host.prefs.upsertSavedAccount(account)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        val scope = host.prefs.canonicalAccountScope("agni", "Large Font Resident", host.customGrids.value)
        val outfitIds = (1..6).map { idx -> UUID.fromString("00000000-0000-4000-9500-%012d".format(idx)) }
        host.outfitLookbookStore.saveOutfitMetadata(
            scope,
            outfitIds.mapIndexed { idx, id -> CachedOutfitMetadata(id, "Offline Outfit ${idx + 1}", 3) },
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    OfflineCompanionHubScreen(
                        host = host,
                        currentGridKey = "agni",
                        currentResidentName = "Large Font Resident",
                        onConnectAndTeleport = { _, _ -> },
                        initialTab = OfflineHubTab.OUTFITS,
                    )
                }
            }
        }

        val mainLooper = shadowOf(app.mainLooper)
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            mainLooper.idle()
            composeRule.waitForIdle()
            val found = composeRule.onAllNodesWithTag("offline_hub_outfits_grid").fetchSemanticsNodes().isNotEmpty()
            if (!found) Thread.yield()
            found
        }

        val _ = composeRule
            .onNodeWithTag("offline_hub_outfits_grid")
            .performScrollToKey(outfitIds[0])
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("offline_hub_outfits_grid").getBoundsInRoot()
        val first = composeRule.onNodeWithTag("offline_hub_outfit_card_${outfitIds[0]}", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Offline Companion Hub outfit card to span single column (> 80% of ${gridBounds.width}) at 360dp and 1.5x font scale, got ${first.width}",
            first.width > gridBounds.width * 0.8f,
        )
    }

    @Test
    fun offlineCompanionHubOutfitsGridCapsAtFourColumnsOn1280dpTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val account = SavedAccountProfile("agni", "Second Life", "Tablet Resident", lastLoginMs = 100L)
        val _ = host.prefs.upsertSavedAccount(account)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        val scope = host.prefs.canonicalAccountScope("agni", "Tablet Resident", host.customGrids.value)
        val outfitIds = (1..6).map { idx -> UUID.fromString("00000000-0000-4000-9600-%012d".format(idx)) }
        host.outfitLookbookStore.saveOutfitMetadata(
            scope,
            outfitIds.mapIndexed { idx, id -> CachedOutfitMetadata(id, "Offline Outfit ${idx + 1}", 3) },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = "agni",
                    currentResidentName = "Tablet Resident",
                    onConnectAndTeleport = { _, _ -> },
                    initialTab = OfflineHubTab.OUTFITS,
                )
            }
        }

        val mainLooper = shadowOf(app.mainLooper)
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            mainLooper.idle()
            composeRule.waitForIdle()
            val found = composeRule.onAllNodesWithTag("offline_hub_outfits_grid").fetchSemanticsNodes().isNotEmpty()
            if (!found) Thread.yield()
            found
        }

        val gridBounds = composeRule.onNodeWithTag("offline_hub_outfits_grid").assertIsDisplayed().getBoundsInRoot()
        assertTrue("Expected WIDE_GRID width > 960dp on 1280dp tablet, got ${gridBounds.width}", gridBounds.width > 960.dp)

        val firstRowBounds = outfitIds.take(4).map { id ->
            composeRule.onNodeWithTag("offline_hub_outfit_card_$id", useUnmergedTree = true).getUnclippedBoundsInRoot()
        }
        assertEquals(
            "Expected first 4 Offline Companion Hub outfit cards on row 1",
            4,
            countSameRow(firstRowBounds),
        )
        assertTrue(
            "Expected 4-column Offline Companion Hub cards to be wide (> 240dp on 1280dp tablet), got ${firstRowBounds[0].width}",
            firstRowBounds[0].width > 240.dp,
        )

        val _ = composeRule
            .onNodeWithTag("offline_hub_outfits_grid")
            .performScrollToKey(outfitIds[4])
        composeRule.waitForIdle()
        val fifthCard = composeRule.onNodeWithTag("offline_hub_outfit_card_${outfitIds[4]}", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 5th Offline Companion Hub card to align in column 1 on row 2",
            kotlin.math.abs(fifthCard.left.value - firstRowBounds[0].left.value) <= 2f,
        )
    }
}
