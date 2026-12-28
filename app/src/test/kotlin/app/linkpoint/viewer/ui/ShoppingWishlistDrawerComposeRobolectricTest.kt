package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ShoppingWishlistBudgetCalculator
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.openShoppingWishlist
import app.linkpoint.viewer.shoppingWishlistController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class ShoppingWishlistDrawerComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingWorkerDispatcher(
        threadName: String,
    ) : CoroutineDispatcher() {
        private val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, threadName)
        }
        private val delegate = executor.asCoroutineDispatcher()
        val dispatchedThreadNames = ConcurrentLinkedQueue<String>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            delegate.dispatch(context) {
                val _ = dispatchedThreadNames.add(Thread.currentThread().name)
                block.run()
            }
        }

        fun shutdown() {
            val _ = executor.shutdownNow()
        }
    }

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        host.shoppingWishlistController.bindAccount("secondlife_agni_${"b".repeat(64)}")
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> unwrapMutableStateFlow(flow: StateFlow<T>): MutableStateFlow<T> {
        if (flow is MutableStateFlow<*>) {
            return flow as MutableStateFlow<T>
        }
        var cls: Class<*>? = flow.javaClass
        while (cls != null) {
            for (field in cls.declaredFields) {
                field.isAccessible = true
                val candidate = field.get(flow)
                if (candidate is MutableStateFlow<*>) {
                    return candidate as MutableStateFlow<T>
                }
            }
            cls = cls.superclass
        }
        error("Unable to unwrap MutableStateFlow from ${flow.javaClass.name}")
    }

    private fun inventoryFlow(host: ViewerHost): MutableStateFlow<InventoryState> = unwrapMutableStateFlow(host.session.inventory)

    private fun setInventory(host: ViewerHost, state: InventoryState) {
        inventoryFlow(host).value = state
    }

    private fun setWornWearables(host: ViewerHost, value: Map<WearableType, List<WornWearable>>) {
        unwrapMutableStateFlow(host.session.wornWearables).value = value
    }

    private fun setWornAttachmentIds(host: ViewerHost, value: Set<UUID>) {
        unwrapMutableStateFlow(host.session.wornAttachmentIds).value = value
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun sampleItems(): List<ShoppingWishlistItem> = listOf(
        ShoppingWishlistItem(
            id = "dress-1",
            title = "Midnight Silk Dress",
            creatorName = "Velvet Atelier",
            priceLinden = 299,
            storeSlurl = "secondlife://Velvet%20Sim/128/64/25",
            category = "Dresses",
            decision = WishlistDecision.BUY,
            linkedDemoId = "00000000-0000-0000-0000-0000000000aa",
            linkedDemoName = "Midnight Silk DEMO",
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
        ),
        ShoppingWishlistItem(
            id = "dress-2",
            title = "Starlight Gown",
            creatorName = "Luna Couture",
            priceLinden = 450,
            storeSlurl = "secondlife://Luna%20Bay/40/210/28",
            category = "Dresses",
            decision = WishlistDecision.SKIPPED,
            linkedDemoId = null,
            linkedDemoName = null,
            createdAtMs = 2_000L,
            updatedAtMs = 2_000L,
        ),
        ShoppingWishlistItem(
            id = "hair-1",
            title = "Waves Hair Pack",
            creatorName = "Breeze Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Breeze/90/90/22",
            category = "Hair",
            decision = WishlistDecision.CONSIDERING,
            createdAtMs = 3_000L,
            updatedAtMs = 3_000L,
        ),
    )

    @Test
    fun rendersBudgetRollupComparisonCardsAndHandlesActions() {
        val nowMs = System.currentTimeMillis()
        val items = sampleItems()
        val budgetRollup = ShoppingWishlistBudgetCalculator.calculate(
            items = items,
            ledger = listOf(
                PaymentNotice(
                    id = 1L,
                    amount = 800,
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = null,
                    targetName = "Earlier vendor",
                    isResident = false,
                    timestampMs = nowMs,
                ),
            ),
            config = LindenSpendGuardrailConfig(dailyCapLinden = 1_000),
            nowMs = nowMs,
        )
        var toggledDecision: Pair<String, WishlistDecision>? = null
        var teleportedItemId: String? = null
        var wornDemoItemId: String? = null
        var demoPickerItemId: String? = null
        var buyTourLaunched = false
        var trashSkippedRequested = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ShoppingWishlistDrawerContent(
                    items = items,
                    budgetRollup = budgetRollup,
                    statusMessage = null,
                    onWearDemo = { wornDemoItemId = it.id },
                    onOpenDemoPicker = { demoPickerItemId = it.id },
                    onTeleport = { teleportedItemId = it.id },
                    onToggleDecision = { item, next -> toggledDecision = item.id to next },
                    onRemoveItem = {},
                    onLaunchBuyTour = { buyTourLaunched = true },
                    onRequestTrashSkipped = { trashSkippedRequested = true },
                )
            }
        }

        // Budget card and cap status (800 spent + 299 buy = 1099 > 1000 cap).
        composeRule.onNodeWithTag("shopping_wishlist_budget_card").assertIsDisplayed()
        composeRule.onNodeWithTag("shopping_wishlist_planned_total").assertIsDisplayed()
        composeRule.onNodeWithTag("shopping_wishlist_cap_status").assertIsDisplayed()

        // Comparison cards and touch targets >= 48.dp.
        composeRule.onNodeWithTag("shopping_wishlist_card_dress-1").assertIsDisplayed()
        composeRule.onNodeWithTag("shopping_wishlist_card_dress-2").assertIsDisplayed()
        composeRule.onNodeWithTag("shopping_wishlist_category_all")
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("shopping_wishlist_demo_dress-1")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("dress-1", wornDemoItemId)

        composeRule.onNodeWithTag("shopping_wishlist_demo_dress-2")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("dress-2", demoPickerItemId)

        composeRule.onNodeWithTag("shopping_wishlist_teleport_dress-1")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("dress-1", teleportedItemId)

        composeRule.onNodeWithTag("shopping_wishlist_decision_dress-1")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("dress-1" to WishlistDecision.SKIPPED, toggledDecision)

        // Bottom bar actions & >= 48.dp touch targets.
        composeRule.onNodeWithTag("shopping_wishlist_launch_tour")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(buyTourLaunched)

        composeRule.onNodeWithTag("shopping_wishlist_trash_skipped")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(trashSkippedRequested)
    }

    @Test
    fun rendersEmptyStateWithDisabledFooterActions() {
        val budgetRollup = ShoppingWishlistBudgetCalculator.calculate(
            items = emptyList(),
            ledger = emptyList(),
            config = LindenSpendGuardrailConfig(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ShoppingWishlistDrawerContent(
                    items = emptyList(),
                    budgetRollup = budgetRollup,
                    statusMessage = null,
                    onWearDemo = {},
                    onOpenDemoPicker = {},
                    onTeleport = {},
                    onToggleDecision = { _, _ -> },
                    onRemoveItem = {},
                    onLaunchBuyTour = {},
                    onRequestTrashSkipped = {},
                )
            }
        }

        composeRule.onNodeWithTag("shopping_wishlist_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("shopping_wishlist_launch_tour").assertIsNotEnabled()
        composeRule.onNodeWithTag("shopping_wishlist_trash_skipped").assertIsNotEnabled()
    }

    @Test
    fun switchesActiveCategoryViaFilterChip() {
        val items = sampleItems()
        val budgetRollup = ShoppingWishlistBudgetCalculator.calculate(
            items = items,
            ledger = emptyList(),
            config = LindenSpendGuardrailConfig(dailyCapLinden = 2_000),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ShoppingWishlistDrawerContent(
                    items = items,
                    budgetRollup = budgetRollup,
                    statusMessage = null,
                    onWearDemo = {},
                    onOpenDemoPicker = {},
                    onTeleport = {},
                    onToggleDecision = { _, _ -> },
                    onRemoveItem = {},
                    onLaunchBuyTour = {},
                    onRequestTrashSkipped = {},
                )
            }
        }

        composeRule.onNodeWithTag("shopping_wishlist_category_Hair")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("Waves Hair Pack").assertIsDisplayed()
    }

    @Test
    fun closedDrawerIgnoresInventoryAndWornChurnAndStillRendersPurchaseConfirmation() {
        val host = createHost("wishlist_closed_gating_test")
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val hostComposeCount = AtomicInteger(0)
        // Let ViewerHost's own init coroutines finish attaching before measuring baseline.
        Thread.sleep(100L)
        composeRule.waitForIdle()
        val baselineInventorySubscribers = inventoryFlow(host).subscriptionCount.value

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ShoppingWishlistDrawerHost(
                    host = host,
                    onHostComposed = { val _ = hostComposeCount.incrementAndGet() },
                )
            }
        }
        composeRule.waitForIdle()
        val initialCompositions = hostComposeCount.get()
        assertTrue(initialCompositions >= 1)
        assertEquals(
            "Closed wishlist host must not add a session.inventory subscription",
            baselineInventorySubscribers,
            inventoryFlow(host).subscriptionCount.value,
        )

        // Emit repeated inventory and worn-state updates while the drawer is closed.
        for (i in 0 until 5) {
            val itemId = UUID.randomUUID()
            setInventory(
                host,
                InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                        folderId to InventoryFolder(folderId, rootId, "Objects", -1, 1),
                    ),
                    items = mapOf(
                        folderId to listOf(
                            InventoryItem(itemId, folderId, "Item_$i", 6, 6, "", UUID.randomUUID()),
                        ),
                    ),
                    loaded = setOf(rootId, folderId),
                ),
            )
            setWornWearables(
                host,
                mapOf(WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, itemId))),
            )
            setWornAttachmentIds(host, setOf(itemId))
        }
        composeRule.waitForIdle()

        assertEquals(
            "Closed-drawer inventory and worn emissions must cause zero ShoppingWishlistDrawerHost recompositions",
            initialCompositions,
            hostComposeCount.get(),
        )

        // Pending purchase confirmation dialog must still render while drawerOpen is false.
        val pinned = host.shoppingWishlistController.pinVendor(
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
            vendorObjectId = "vendor-closed-confirm-1",
        )
        val matched = host.shoppingWishlistController.onVendorPurchased(
            vendorObjectId = "vendor-closed-confirm-1",
            objectName = "Velvet Wave Hair",
            salePrice = 350,
        )
        assertEquals(pinned.id, matched?.id)

        awaitNodeWithTag("shopping_wishlist_mark_purchased_confirm")
        val _ = composeRule.onNodeWithTag("shopping_wishlist_mark_purchased_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shopping_wishlist_mark_purchased_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(
            WishlistDecision.PURCHASED,
            host.shoppingWishlistController.state.value.items.first { it.id == pinned.id }.decision,
        )
    }

    @Test
    fun demoPickerAndTrashSkippedScansRunOffMainThreadOnWorkerDispatcher() {
        val host = createHost("wishlist_off_main_scans_test")
        val rootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val matchingDemoFolderId = UUID.randomUUID()
        val skippedDemoFolderId = UUID.randomUUID()
        val initialInv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                matchingDemoFolderId to InventoryFolder(matchingDemoFolderId, rootId, "Aurelia Velvet Wave Hair DEMO", -1, 1),
                skippedDemoFolderId to InventoryFolder(skippedDemoFolderId, rootId, "Solstice Bob [DEMO]", -1, 1),
            ),
            loaded = setOf(rootId, trashId, matchingDemoFolderId, skippedDemoFolderId),
        )
        setInventory(host, initialInv)

        val unlinkedItem = host.shoppingWishlistController.pinVendor(
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
            category = "Hair",
        )
        val skippedItem = host.shoppingWishlistController.pinVendor(
            title = "Solstice Bob",
            creatorName = "Nyx Studio",
            priceLinden = 420,
            storeSlurl = "secondlife://Uber/84/210/25",
            regionName = "Uber",
            category = "Hair",
        )
        host.shoppingWishlistController.setDecision(skippedItem.id, WishlistDecision.SKIPPED)
        host.shoppingWishlistController.linkDemo(
            itemId = skippedItem.id,
            demoId = skippedDemoFolderId.toString(),
            isFolder = true,
            demoName = "Solstice Bob [DEMO]",
        )
        host.openShoppingWishlist()

        val mainThreadName = Looper.getMainLooper().thread.name
        val worker = RecordingWorkerDispatcher("wishlist-scan-worker")
        val baselineInventorySubscribers = inventoryFlow(host).subscriptionCount.value
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    ShoppingWishlistDrawerHost(
                        host = host,
                        scanDispatcher = worker,
                    )
                }
            }
            awaitNodeWithTag("shopping_wishlist_drawer")
            // Even with drawer open, session.inventory is NOT subscribed until demo picker opens.
            assertEquals(baselineInventorySubscribers, inventoryFlow(host).subscriptionCount.value)

            // 1. Open demo picker -> runs suggestDemoCandidates & listAllDemoFolders off main thread.
            val _ = composeRule.onNodeWithTag("shopping_wishlist_demo_${unlinkedItem.id}").performClick()
            awaitNodeWithTag("shopping_wishlist_demo_candidate_$matchingDemoFolderId")
            assertEquals(baselineInventorySubscribers + 1, inventoryFlow(host).subscriptionCount.value)
            assertTrue(worker.dispatchedThreadNames.isNotEmpty())
            assertTrue(worker.dispatchedThreadNames.all { it == "wishlist-scan-worker" && it != mainThreadName })

            // Select candidate to close picker, which cancels inventory collection.
            val _ = composeRule.onNodeWithTag("shopping_wishlist_demo_candidate_$matchingDemoFolderId").performClick()
            composeRule.waitForIdle()
            assertEquals(baselineInventorySubscribers, inventoryFlow(host).subscriptionCount.value)

            // 2. Click Trash Skipped -> runs planSkippedDemoTrash off main thread and shows confirmation dialog.
            val dispatchesBeforeTrash = worker.dispatchedThreadNames.size
            val _ = composeRule.onNodeWithTag("shopping_wishlist_trash_skipped").performClick()
            awaitNodeWithTag("shopping_wishlist_trash_confirm")
            assertTrue(worker.dispatchedThreadNames.size > dispatchesBeforeTrash)
            assertTrue(worker.dispatchedThreadNames.all { it == "wishlist-scan-worker" && it != mainThreadName })
        } finally {
            worker.shutdown()
        }
    }
}
