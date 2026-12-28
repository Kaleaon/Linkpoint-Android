package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class OutfitLookbookScopingRegressionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000902")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000903")
    private val outfitAId = UUID.fromString("00000000-0000-4000-8000-000000000904")
    private val texturesFolderId = UUID.fromString("00000000-0000-4000-8000-000000000905")
    private val unrelatedRootId = UUID.fromString("00000000-0000-4000-8000-000000000906")

    private class LookbookCountingObserver : OutfitsRecompositionObserver {
        val lookbookSheetCount = AtomicInteger(0)
        val thumbnailBoxCount = AtomicInteger(0)
        val hygieneScanCount = AtomicInteger(0)
        val lastHygieneIssueCount = AtomicInteger(-1)
        val savedSubViewCount = AtomicInteger(0)

        override fun onOutfitLookbookSheetComposed() {
            val _ = lookbookSheetCount.incrementAndGet()
        }

        override fun onLookbookThumbnailBoxComposed() {
            val _ = thumbnailBoxCount.incrementAndGet()
        }

        override fun onWardrobeHygieneScanExecuted(totalIssueCount: Int) {
            lastHygieneIssueCount.set(totalIssueCount)
            val _ = hygieneScanCount.incrementAndGet()
        }

        override fun onSavedSubViewComposed() {
            val _ = savedSubViewCount.incrementAndGet()
        }
    }

    private fun setInventory(session: ViewerSession, state: InventoryState): InventoryState {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        val prev = flow.value
        flow.value = state
        return prev
    }

    private fun setCrawlProgress(session: ViewerSession, progress: InventoryCrawlProgress): InventoryCrawlProgress {
        val field = ViewerSession::class.java.getDeclaredField("_inventoryCrawlProgress")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryCrawlProgress>
        val prev = flow.value
        flow.value = progress
        return prev
    }

    private fun solidRgbaTexture(width: Int = 16, height: Int = 12): TextureData {
        val rgba = ByteArray(width * height * 4) { idx -> if (idx % 4 == 3) 0xFF.toByte() else 0x80.toByte() }
        return TextureData(width = width, height = height, hasAlpha = false, levels = listOf(rgba))
    }

    @Test
    fun unrelatedFolderUpdatesAndCrawlTicksCauseZeroLookbookRecompositionsAndHygieneScans() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session

        val missingTargetId = UUID.fromString("99999999-0000-4000-8000-000000000999")
        val brokenLink = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000920"),
            parentId = outfitAId,
            name = "Broken Hat Link",
            description = "",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            assetId = missingTargetId,
        )
        val unrelatedFolderIds = (1..12).map { i ->
            UUID.fromString("00000000-0000-4000-8000-0000000010%02d".format(i))
        }
        val initialFolders = linkedMapOf(
            rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            outfitAId to InventoryFolder(outfitAId, myOutfitsId, "Cyber Look", 47, 1),
            unrelatedRootId to InventoryFolder(unrelatedRootId, rootId, "Objects", 6, 1),
        ).apply {
            for ((index, fid) in unrelatedFolderIds.withIndex()) {
                put(fid, InventoryFolder(fid, unrelatedRootId, "Unrelated Folder ${index + 1}", -1, 1))
            }
        }
        val prevInv = setInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = initialFolders,
                items = mapOf(outfitAId to listOf(brokenLink)),
                loaded = setOf(rootId, cofId, myOutfitsId, outfitAId, unrelatedRootId),
            ),
        )
        val prevCrawl = setCrawlProgress(
            session,
            InventoryCrawlProgress(
                isCrawling = true,
                loadedFolders = 5,
                totalFolders = initialFolders.size,
                indexedItems = 1,
            ),
        )

        val observer = LookbookCountingObserver()
        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides true,
                    LocalOutfitsRecompositionObserver provides observer,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitLookbookSheet(
                            host = host,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
            // Wait for initial debounced hygiene scan to settle.
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitUntil(timeoutMillis = 5_000) {
                observer.hygieneScanCount.get() >= 1
            }
            composeRule.waitForIdle()

            val sheetBefore = observer.lookbookSheetCount.get()
            val thumbBefore = observer.thumbnailBoxCount.get()
            val hygieneBefore = observer.hygieneScanCount.get()
            val snapshotBefore = session.outfitsInventorySnapshot.value
            // While crawling, broken links are suppressed so only the unworn outfit counts (1).
            assertEquals(1, observer.lastHygieneIssueCount.get())

            // Emit 12 unrelated inventory folder updates + 12 crawl progress ticks (isCrawling stays true).
            for ((index, fid) in unrelatedFolderIds.withIndex()) {
                val cur = session.inventory.value
                val item = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = fid,
                    name = "Unrelated Object ${index + 1}",
                    description = "",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID.randomUUID(),
                )
                setInventory(
                    session,
                    cur.copy(
                        items = cur.items + (fid to listOf(item)),
                        loaded = cur.loaded + fid,
                    ),
                )
                setCrawlProgress(
                    session,
                    InventoryCrawlProgress(
                        isCrawling = true,
                        loadedFolders = 5 + index + 1,
                        totalFolders = initialFolders.size,
                        indexedItems = 1 + index + 1,
                    ),
                )
            }
            composeRule.mainClock.advanceTimeBy(500L)
            composeRule.waitForIdle()

            assertSame(
                "Unrelated folder loads must leave outfitsInventorySnapshot reference-equal",
                snapshotBefore,
                session.outfitsInventorySnapshot.value,
            )
            assertEquals(
                "Unrelated folder updates and crawl ticks must cause zero OutfitLookbookSheet recompositions",
                sheetBefore,
                observer.lookbookSheetCount.get(),
            )
            assertEquals(
                "Unrelated folder updates and crawl ticks must cause zero OutfitLookbookThumbnailBox recompositions",
                thumbBefore,
                observer.thumbnailBoxCount.get(),
            )
            assertEquals(
                "Unrelated folder updates and crawl ticks must cause zero WardrobeHygieneScanner.scan runs",
                hygieneBefore,
                observer.hygieneScanCount.get(),
            )

            // Transition isCrawling from true -> false with all folders loaded:
            // hygiene scan runs and updates header chip count (1 broken link + 1 unworn outfit = 2)
            // and WardrobeHygieneDrawer shows the broken link row.
            setCrawlProgress(
                session,
                InventoryCrawlProgress(
                    isCrawling = false,
                    loadedFolders = initialFolders.size,
                    totalFolders = initialFolders.size,
                    indexedItems = 13,
                ),
            )
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitUntil(timeoutMillis = 5_000) {
                observer.hygieneScanCount.get() > hygieneBefore
            }
            composeRule.waitForIdle()

            // Hygiene report reflects updated totalIssueCount (broken link + unworn outfit = 2)
            // on the header chip state and inside WardrobeHygieneDrawer.
            assertEquals(2, observer.lastHygieneIssueCount.get())

            // Open WardrobeHygieneDrawer and confirm crawl notice is gone and broken link is surfaced.
            val _ = composeRule.onNodeWithTag("outfit_lookbook_hygiene_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("wardrobe_hygiene_drawer").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("wardrobe_hygiene_issue_badge").assertIsDisplayed()
            assertTrue(
                "Crawl notice must disappear once full crawl completes",
                composeRule.onAllNodesWithTag("wardrobe_hygiene_crawl_notice").fetchSemanticsNodes().isEmpty(),
            )
            val _ = composeRule.onNodeWithTag("wardrobe_hygiene_row_broken").assertIsDisplayed()

            // Close WardrobeHygieneDrawer so the lookbook grid is visible again, then verify
            // outfit folder rename updates the card immediately.
            val _ = composeRule.onNodeWithTag("wardrobe_hygiene_close").performClick()
            composeRule.waitForIdle()
            val curInv = session.inventory.value
            val renamedOutfit = curInv.folders[outfitAId]!!.copy(name = "Cyber Look Mk II")
            setInventory(
                session,
                curInv.copy(folders = curInv.folders + (outfitAId to renamedOutfit)),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Cyber Look Mk II").assertIsDisplayed()
        } finally {
            val _ = setInventory(session, prevInv)
            val _ = setCrawlProgress(session, prevCrawl)
        }
    }

    @Test
    fun standaloneThumbnailBoxIgnoresUnrelatedFolderChurnAndUpdatesOnLinkTargetLoad() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session

        val legacyTextureAssetId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val targetTextureItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000931"),
            parentId = texturesFolderId,
            name = "Outfit Cover Texture",
            description = "",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            assetId = legacyTextureAssetId,
        )
        val linkInOutfit = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000932"),
            parentId = outfitAId,
            name = "Outfit Cover Link",
            description = "",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            assetId = targetTextureItem.id,
        )
        val outfitFolder = InventoryFolder(
            id = outfitAId,
            parentId = myOutfitsId,
            name = "Legacy Thumbnail Look",
            typeDefault = 47,
            version = 1,
            thumbnailId = null,
        )
        val prevInv = setInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    outfitAId to outfitFolder,
                    texturesFolderId to InventoryFolder(texturesFolderId, rootId, "Textures", 0, 1),
                    unrelatedRootId to InventoryFolder(unrelatedRootId, rootId, "Notecards", 7, 1),
                ),
                items = mapOf(outfitAId to listOf(linkInOutfit)),
                loaded = setOf(rootId, myOutfitsId, outfitAId),
            ),
        )

        val observer = LookbookCountingObserver()
        val fetchedIds = mutableListOf<UUID>()
        val textureData = solidRgbaTexture()

        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides true,
                    LocalOutfitsRecompositionObserver provides observer,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitLookbookThumbnailBox(
                            host = host,
                            folder = outfitFolder,
                            isActive = false,
                            isPinned = false,
                            thumbnailRevision = 0L,
                            itemCount = 1,
                            onTogglePin = {},
                            pinButtonTestTag = "pin_$outfitAId",
                            activeBadgeTestTag = "active_$outfitAId",
                            fetchRemoteTexture = { id ->
                                fetchedIds.add(id)
                                if (id == legacyTextureAssetId) textureData else null
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_thumb_fallback_$outfitAId").assertIsDisplayed()

            val thumbBefore = observer.thumbnailBoxCount.get()

            // Emit 10 unrelated folder loads -> zero thumbnail box recompositions.
            repeat(10) { i ->
                val cur = session.inventory.value
                val unrelatedItem = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = unrelatedRootId,
                    name = "Note $i",
                    description = "",
                    assetType = 7,
                    invType = 7,
                    assetId = UUID.randomUUID(),
                )
                setInventory(
                    session,
                    cur.copy(
                        items = cur.items + (unrelatedRootId to (cur.items[unrelatedRootId].orEmpty() + unrelatedItem)),
                        loaded = cur.loaded + unrelatedRootId,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertEquals(
                "Unrelated folder loads must cause zero OutfitLookbookThumbnailBox recompositions",
                thumbBefore,
                observer.thumbnailBoxCount.get(),
            )
            assertTrue(fetchedIds.isEmpty())

            // Now load the target texture folder -> linkTargetRevision advances and thumbnail loads immediately.
            val cur = session.inventory.value
            setInventory(
                session,
                cur.copy(
                    items = cur.items + (texturesFolderId to listOf(targetTextureItem)),
                    loaded = cur.loaded + texturesFolderId,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("outfit_thumb_image_$outfitAId")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(listOf(legacyTextureAssetId), fetchedIds)
            val _ = composeRule.onNodeWithTag("outfit_thumb_image_$outfitAId").assertIsDisplayed()
        } finally {
            val _ = host.deleteOutfitThumbnail(outfitAId)
            val _ = setInventory(session, prevInv)
        }
    }

    @Test
    fun savedOutfitLookbookCardInOutfitsScreenSkipsThumbnailRecompositionOnUnrelatedChurn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session

        val prevInv = setInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    outfitAId to InventoryFolder(outfitAId, myOutfitsId, "Saved Look", 47, 1),
                    unrelatedRootId to InventoryFolder(unrelatedRootId, rootId, "Textures", 0, 1),
                ),
                items = mapOf(outfitAId to emptyList()),
                loaded = setOf(rootId, cofId, myOutfitsId, outfitAId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

        val observer = LookbookCountingObserver()
        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides true,
                    LocalOutfitsRecompositionObserver provides observer,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val savedBefore = observer.savedSubViewCount.get()
            val thumbBefore = observer.thumbnailBoxCount.get()
            assertTrue("Expected at least one thumbnail box composition", thumbBefore >= 1)

            repeat(10) { i ->
                val cur = session.inventory.value
                val item = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = unrelatedRootId,
                    name = "Unrelated Texture $i",
                    description = "",
                    assetType = 0,
                    invType = 0,
                    assetId = UUID.randomUUID(),
                )
                setInventory(
                    session,
                    cur.copy(
                        items = cur.items + (unrelatedRootId to (cur.items[unrelatedRootId].orEmpty() + item)),
                        loaded = cur.loaded + unrelatedRootId,
                    ),
                )
            }
            composeRule.waitForIdle()

            assertEquals(savedBefore, observer.savedSubViewCount.get())
            assertEquals(
                "SavedOutfitLookbookCard thumbnail box must not recompose on unrelated inventory churn",
                thumbBefore,
                observer.thumbnailBoxCount.get(),
            )
        } finally {
            val _ = setInventory(session, prevInv)
        }
    }
}
