package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.ShoppingWishlistBudgetCalculator
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShoppingWishlistDrawerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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
}
