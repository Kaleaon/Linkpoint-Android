package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AttachmentSlotsOccupancyRlvaLockComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installTestResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { android.R.string.ok },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun resetTestResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun attachmentSlotsOccupancySectionDisablesLockedDetachAndReenablesWhenCleared() {
        val tempItemId = UUID.randomUUID()
        val entry = OccupiedAttachmentEntry(
            itemId = tempItemId,
            name = "Temp Restraint",
            localId = 42L,
            isTemporary = true,
        )
        val chestSlot = AttachmentSlotOccupancy(
            pointId = 1, // Chest
            pointName = "Chest",
            isHud = false,
            region = AttachmentBodyRegion.TORSO,
            items = listOf(entry),
        )
        val snapshot = AttachmentOccupancySnapshot(
            totalWorn = 1,
            slots = listOf(chestSlot),
            unknownPointItems = emptyList(),
        )

        val lockReasonText = "Detaching from chest is restricted by RLVa"
        var activeLockReason by mutableStateOf<String?>(lockReasonText)
        var detachClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(360.dp)) {
                    AttachmentSlotsOccupancySection(
                        snapshot = snapshot,
                        canMutate = true,
                        detachBlockReasonForItem = { item, _ ->
                            if (item.itemId == tempItemId) activeLockReason else null
                        },
                        onMoveItemToFreeSlot = {},
                        onDetachItem = { _, _ -> detachClicks += 1 },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("slot_item_detach_$tempItemId").assertIsNotEnabled()
        composeRule.onNodeWithTag("slot_item_detach_lock_$tempItemId").assertIsDisplayed()
        composeRule.onNodeWithText(lockReasonText).assertIsDisplayed()

        // Clearing the RLVa lock re-enables Detach without reopening the view.
        composeRule.runOnIdle { activeLockReason = null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("slot_item_detach_$tempItemId").assertIsEnabled()
        composeRule.onNodeWithTag("slot_item_detach_lock_$tempItemId").assertDoesNotExist()
        composeRule.onNodeWithTag("slot_item_detach_$tempItemId").performClick()
        assertEquals(1, detachClicks)
    }
}
