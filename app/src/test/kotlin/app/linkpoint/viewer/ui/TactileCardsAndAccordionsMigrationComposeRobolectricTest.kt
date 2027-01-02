package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.viewer.data.CategorySpendTotal
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Compose Robolectric tests verifying Skeuomorph tactile bevel press
 * depression (`bevelRaised = false` during press) and active/expanded bevel inversion
 * (`bevelRaised = false` while expanded or selected) on app-level migrated components:
 * - [ImMerchantContextBar] (`ThemedAccordionSection`)
 * - [SpendByCategoryCard] (clickable `ThemedSurface(selected = ...)`)
 */
@RunWith(RobolectricTestRunner::class)
class TactileCardsAndAccordionsMigrationComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeModifiers(rootLayoutInfo: LayoutInfo): List<Modifier> {
        val modifiers = mutableListOf<Modifier>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                modifiers.add(info.modifier)
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return modifiers
    }

    private fun firstBevelForTag(tag: String): RoundedTactileBevelElement {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        return collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<RoundedTactileBevelElement>()
            .first()
    }

    @Test
    fun merchantContextBarAccordionInvertsBevelWhenExpandedAndDepressesOnPress() {
        val peerId = UUID.randomUUID()
        val notices = listOf(
            PaymentNotice(
                id = 1L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = peerId,
                targetName = "Aria Resident",
                isResident = true,
                amount = 250,
                description = "Holo Jacket",
                timestampMs = System.currentTimeMillis() - 60_000L,
            ),
        )
        val purchases = MerchantImContextLogic.matchBuyerPurchases(
            ledgerEntries = notices,
            peerId = peerId,
            peerName = "Aria Resident",
            listingRows = emptyList(),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    ImMerchantContextBar(
                        peerId = peerId,
                        purchases = purchases,
                        isConnected = true,
                        onRedeliver = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag("im_merchant_context_toggle")
        assertFalse("Expanded merchant context accordion must start sunken", firstBevelForTag("im_merchant_context_bar").raised)

        val _ = toggle.performTouchInput { down(center) }
        composeRule.waitForIdle()
        val _ = toggle.performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue("Collapsed merchant context accordion must restore raised bevel", firstBevelForTag("im_merchant_context_bar").raised)

        val _ = toggle.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse("Collapsed merchant context accordion must depress bevel while pressed", firstBevelForTag("im_merchant_context_bar").raised)

        val _ = toggle.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertTrue("Canceled press must restore raised bevel", firstBevelForTag("im_merchant_context_bar").raised)
    }

    @Test
    fun spendByCategoryRowsInvertBevelWhenSelectedAndDepressOnPress() {
        var selectedCategory by mutableStateOf<SpendCategory?>(SpendCategory.RENT_AND_LAND)
        val breakdown = listOf(
            CategorySpendTotal(
                category = SpendCategory.RENT_AND_LAND,
                totalOutflowLinden = 12_000,
                transactionCount = 2,
                shareFraction = 0.60f,
                sharePercent = 60,
            ),
            CategorySpendTotal(
                category = SpendCategory.SHOPPING_AND_FASHION,
                totalOutflowLinden = 8_000,
                transactionCount = 4,
                shareFraction = 0.40f,
                sharePercent = 40,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    SpendByCategoryCard(
                        breakdown = breakdown,
                        selectedCategory = selectedCategory,
                        onSelectCategory = { selectedCategory = it },
                        compactCardPadding = PaddingValues(12.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rentTag = "transactions_category_row_${SpendCategory.RENT_AND_LAND.name}"
        val shoppingTag = "transactions_category_row_${SpendCategory.SHOPPING_AND_FASHION.name}"

        assertFalse("Selected category row must start sunken", firstBevelForTag(rentTag).raised)
        assertTrue("Unselected category row must start raised", firstBevelForTag(shoppingTag).raised)

        val shoppingNode = composeRule.onNodeWithTag(shoppingTag)
        val _ = shoppingNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse("Unselected category row must depress bevel while pressed", firstBevelForTag(shoppingTag).raised)

        val _ = shoppingNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(SpendCategory.SHOPPING_AND_FASHION, selectedCategory)
        assertFalse("Newly selected category row must stay sunken", firstBevelForTag(shoppingTag).raised)
        assertTrue("Previously selected category row must restore raised bevel", firstBevelForTag(rentTag).raised)
    }
}
