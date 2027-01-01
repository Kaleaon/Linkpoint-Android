package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.viewer.data.CategorySpendTotal
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose layout tests at `320dp` compact width and `2.0x` font scale
 * verifying that [GiftBundleItemsSection] and [SpendByCategoryCard] stack cleanly without
 * crushing headings or category labels.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w480dp-h1400dp")
class PhoneRowsAdaptive320dp2xComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    private fun assertReadableWithinWidth(name: String, bounds: DpRect, maxWidth: Dp) {
        assertTrue("Expected $name width > 0.dp, actual=${bounds.width}", bounds.width > 0.dp)
        assertTrue("Expected $name height > 0.dp, actual=${bounds.height}", bounds.height > 0.dp)
        assertTrue("Expected $name left >= 0.dp, actual=${bounds.left} ($bounds)", bounds.left >= -1.dp)
        assertTrue("Expected $name right <= $maxWidth, actual=${bounds.right} ($bounds)", bounds.right <= maxWidth + 1.dp)
    }

    @Test
    fun giftBundleItemsSection_stacksHeadingAboveExcludeBlockedAt320dpAnd2xFontScale() {
        val shareableItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Gift Box",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val blockedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "No-Transfer Hat",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val shareableEntry = GiftBundlePreflightEntry(
            target = InventoryTarget.Item(shareableItem),
            status = GiftBundlePreflightStatus.COPYABLE_TRANSFERABLE,
        )
        val blockedEntry = GiftBundlePreflightEntry(
            target = InventoryTarget.Item(blockedItem),
            status = GiftBundlePreflightStatus.BLOCKED,
            blockedReason = InventoryShareBlockedReason.FOLDER_CONTAINS_NON_TRANSFERABLE,
        )
        var excludeClicks = 0
        val containerWidth = 320.dp

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier
                            .width(containerWidth)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        GiftBundleItemsSection(
                            visibleEntries = listOf(shareableEntry, blockedEntry),
                            visibleBlockedEntries = listOf(blockedEntry),
                            includedIds = setOf(shareableItem.id),
                            isDelivering = false,
                            sectionShape = look.cardShape,
                            sectionContainerColor = cs.surfaceContainerLow,
                            sectionBorderColor = cs.outlineVariant,
                            onExcludeBlocked = { excludeClicks += 1 },
                            onToggleItem = { _, _ -> },
                        )
                    }
                }
            }
        }

        val headingNode = composeRule.onNodeWithText("Items & Permissions")
        val excludeBtn = composeRule.onNodeWithTag("gift_bundle_exclude_blocked")

        val _ = headingNode.assertIsDisplayed()
        val _ = excludeBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val headingBounds = headingNode.getUnclippedBoundsInRoot()
        val excludeBounds = excludeBtn.getUnclippedBoundsInRoot()
        assertReadableWithinWidth("gift_bundle_heading", headingBounds, containerWidth)
        assertReadableWithinWidth("gift_bundle_exclude_blocked", excludeBounds, containerWidth)

        assertTrue(
            "Expected Items & Permissions heading (${headingBounds.width}) to keep full readable width",
            headingBounds.width >= 160.dp,
        )
        assertTrue(
            "Expected Exclude blocked button (${excludeBounds.top}) to stack below heading (${headingBounds.bottom})",
            excludeBounds.top >= headingBounds.bottom - 1.dp,
        )
        assertFalse("Heading and Exclude blocked button must not overlap", rectsOverlap(headingBounds, excludeBounds))

        val _ = excludeBtn.performClick()
        assertEquals(1, excludeClicks)
    }

    @Test
    fun spendByCategoryCard_separatesSideBySideWhenWideAndStacksAtCompactOrHighFontScale() {
        var containerWidth by mutableStateOf(400.dp)
        var fontScale by mutableFloatStateOf(1.0f)
        var selectedCategory by mutableStateOf<SpendCategory?>(null)
        val breakdown = listOf(
            CategorySpendTotal(
                category = SpendCategory.SHOPPING_AND_FASHION,
                totalOutflowLinden = 12_450,
                transactionCount = 9,
                shareFraction = 0.62f,
                sharePercent = 62,
            ),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(containerWidth)) {
                        SpendByCategoryCard(
                            breakdown = breakdown,
                            selectedCategory = selectedCategory,
                            onSelectCategory = { selectedCategory = it },
                            compactCardPadding = PaddingValues(12.dp),
                        )
                    }
                }
            }
        }

        val labelNode = composeRule.onNodeWithText("Shopping & Fashion", useUnmergedTree = true)
        val amountNode = composeRule.onNodeWithText("62%", substring = true, useUnmergedTree = true)

        // Wide + 1.0x: side-by-side with explicit horizontal separation.
        val _ = labelNode.assertIsDisplayed()
        val _ = amountNode.assertIsDisplayed()
        val wideLabelBounds = labelNode.getUnclippedBoundsInRoot()
        val wideAmountBounds = amountNode.getUnclippedBoundsInRoot()
        assertReadableWithinWidth("wide_category_label", wideLabelBounds, 400.dp)
        assertReadableWithinWidth("wide_category_amount", wideAmountBounds, 400.dp)
        assertTrue(
            "Expected wide amount (${wideAmountBounds.left}) to sit to the right of label (${wideLabelBounds.right}) with separation",
            wideAmountBounds.left >= wideLabelBounds.right + 4.dp,
        )
        assertFalse("Wide label and amount must not overlap", rectsOverlap(wideLabelBounds, wideAmountBounds))

        // Compact 320.dp + 2.0x: stacked label above monospace amount.
        containerWidth = 320.dp
        fontScale = 2.0f
        composeRule.waitForIdle()

        val _ = labelNode.assertIsDisplayed()
        val _ = amountNode.assertIsDisplayed()
        val compactLabelBounds = labelNode.getUnclippedBoundsInRoot()
        val compactAmountBounds = amountNode.getUnclippedBoundsInRoot()
        assertReadableWithinWidth("compact_category_label", compactLabelBounds, 320.dp)
        assertReadableWithinWidth("compact_category_amount", compactAmountBounds, 320.dp)
        assertTrue(
            "Expected compact/2x amount (${compactAmountBounds.top}) to stack below label (${compactLabelBounds.bottom})",
            compactAmountBounds.top >= compactLabelBounds.bottom - 1.dp,
        )
        assertFalse("Compact label and amount must not overlap", rectsOverlap(compactLabelBounds, compactAmountBounds))

        // Verify row selection callback still works.
        val _ = composeRule.onNodeWithTag("transactions_category_row_SHOPPING_AND_FASHION").performClick()
        assertEquals(SpendCategory.SHOPPING_AND_FASHION, selectedCategory)
    }
}
