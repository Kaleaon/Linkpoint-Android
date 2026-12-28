package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AttachmentOccupancyAndConflictUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private companion object {
        const val RIGHT_HAND_ID = 6
    }

    private fun buildSnapshot(
        entriesByPoint: Map<Int, List<OccupiedAttachmentEntry>>,
        totalWornOverride: Int? = null,
    ): AttachmentOccupancySnapshot {
        val slots = AttachmentPoint.ALL.map { pt ->
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = pt.name,
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = entriesByPoint[pt.id].orEmpty(),
            )
        }
        val total = totalWornOverride ?: entriesByPoint.values.sumOf { it.size }
        return AttachmentOccupancySnapshot(
            totalWorn = total,
            maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            slots = slots,
            unknownPointItems = emptyList(),
        )
    }

    private fun sampleItem(
        id: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111"),
        name: String = "Tactical Torch",
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = name,
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.fromString("22222222-2222-4222-8222-222222222222"),
    )

    @Test
    fun budgetMeterShowsNormalWarningAndFullCounts() {
        var wornCount by mutableStateOf(12)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentBudgetMeter(wornCount = wornCount)
            }
        }

        composeRule.onNodeWithTag("outfits_attachment_budget_meter").assertIsDisplayed()
        composeRule.onNodeWithTag("outfits_attachment_budget_count")
            .assertIsDisplayed()
            .assertTextContains("12 / 38", substring = true)

        composeRule.runOnIdle { wornCount = 36 }
        composeRule.onNodeWithTag("outfits_attachment_budget_count")
            .assertTextContains("36 / 38", substring = true)

        composeRule.runOnIdle { wornCount = 38 }
        composeRule.onNodeWithTag("outfits_attachment_budget_count")
            .assertTextContains("38 / 38", substring = true)
    }

    @Test
    fun slotsOccupancySectionDisplaysHudGridStackedBadgeAndInvokesMoveAndDetach() {
        val watchId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val ringId = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val hudId = UUID.fromString("10000000-0000-4000-8000-000000000003")

        val snapshot = buildSnapshot(
            mapOf(
                RIGHT_HAND_ID to listOf(
                    OccupiedAttachmentEntry(itemId = watchId, name = "Gold Watch"),
                    OccupiedAttachmentEntry(itemId = ringId, name = "Diamond Ring"),
                ),
                AttachmentPoint.HUD_TOP_RIGHT to listOf(
                    OccupiedAttachmentEntry(itemId = hudId, name = "AO Controller HUD"),
                ),
            ),
        )

        var movedItem: OccupiedAttachmentEntry? = null
        var detachedItem: Pair<OccupiedAttachmentEntry, String>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AttachmentSlotsOccupancySection(
                        snapshot = snapshot,
                        canMutate = true,
                        onMoveItemToFreeSlot = { movedItem = it },
                        onDetachItem = { entry, ptName -> detachedItem = entry to ptName },
                    )
                }
            }
        }

        // Verify 3x3 HUD grid and tap Top Right HUD cell (pointId = 32)
        composeRule.onNodeWithTag("hud_anchor_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_TOP_RIGHT}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithText("AO Controller HUD").assertIsDisplayed()

        // Verify Arms & Hands region auto-expanded with 2x Stacked badge on Right Hand (pointId = 6)
        composeRule.onNodeWithTag("slot_point_stack_badge_$RIGHT_HAND_ID").assertIsDisplayed()
        composeRule.onNodeWithText("2x Stacked").assertIsDisplayed()
        composeRule.onNodeWithText("Gold Watch").assertIsDisplayed()
        composeRule.onNodeWithText("Diamond Ring").assertIsDisplayed()

        // Verify Move to Free Slot and Detach buttons meet 48dp target and invoke callbacks
        composeRule.onNodeWithTag("slot_item_move_$watchId")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(watchId, movedItem?.itemId)

        composeRule.onNodeWithTag("slot_item_detach_$ringId")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(ringId, detachedItem?.first?.itemId)
        assertEquals("right hand", detachedItem?.second)
    }

    @Test
    fun attachmentPointPickerFiltersByOccupancyAndShowsReplaceDisplacementPreview() {
        val watchId = UUID.fromString("10000000-0000-4000-8000-000000000011")
        val ringId = UUID.fromString("10000000-0000-4000-8000-000000000012")
        val hudId = UUID.fromString("10000000-0000-4000-8000-000000000013")

        val snapshot = buildSnapshot(
            mapOf(
                RIGHT_HAND_ID to listOf(
                    OccupiedAttachmentEntry(itemId = watchId, name = "Gold Watch"),
                    OccupiedAttachmentEntry(itemId = ringId, name = "Diamond Ring"),
                ),
                AttachmentPoint.HUD_TOP_RIGHT to listOf(
                    OccupiedAttachmentEntry(itemId = hudId, name = "Radar HUD"),
                ),
            ),
        )

        var selectedResult: Triple<Int, String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentPointPickerDialog(
                    itemName = "Tactical Torch",
                    onDismiss = {},
                    occupancySnapshot = snapshot,
                    onSelect = { encodedPt, ptName, add ->
                        selectedResult = Triple(encodedPt, ptName, add)
                    },
                )
            }
        }

        // Filter to Occupied -> Right Hand should be visible with occupancy summary
        composeRule.onNodeWithTag("attach_picker_filter_occupied").performClick()
        composeRule.onNodeWithTag("attach_picker_point_$RIGHT_HAND_ID")
            .assertIsDisplayed()
            .assertTextContains("Gold Watch, Diamond Ring", substring = true)

        // Filter to Free Only -> Right Hand should disappear, Chest (1) should be visible
        composeRule.onNodeWithTag("attach_picker_filter_free").performClick()
        composeRule.onNodeWithTag("attach_picker_point_$RIGHT_HAND_ID").assertDoesNotExist()
        composeRule.onNodeWithTag("attach_picker_point_1").assertIsDisplayed()

        // Filter to HUD -> HUD Top Right (32) visible
        composeRule.onNodeWithTag("attach_picker_filter_hud").performClick()
        composeRule.onNodeWithTag("attach_picker_point_${AttachmentPoint.HUD_TOP_RIGHT}").assertIsDisplayed()

        // Switch back to Occupied + Replace mode -> tapping Right Hand shows displacement preview first
        composeRule.onNodeWithTag("attach_picker_filter_occupied").performClick()
        composeRule.onNodeWithTag("attach_picker_mode_replace").performClick()
        composeRule.onNodeWithTag("attach_picker_point_$RIGHT_HAND_ID").performClick()

        // Selection should NOT fire yet until confirmed
        assertEquals(null, selectedResult)
        composeRule.onNodeWithTag("attach_picker_displacement_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("attach_picker_confirm_replace")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(RIGHT_HAND_ID, selectedResult?.first)
        assertFalse(selectedResult?.third ?: true)
    }

    @Test
    fun conflictResolverSheetHandlesSlotConflictAndRlvaBlocks() {
        val watchId = UUID.fromString("10000000-0000-4000-8000-000000000021")
        val ringId = UUID.fromString("10000000-0000-4000-8000-000000000022")
        val displaced = listOf(
            OccupiedAttachmentEntry(itemId = watchId, name = "Gold Watch"),
            OccupiedAttachmentEntry(itemId = ringId, name = "Diamond Ring"),
        )
        val snapshot = buildSnapshot(
            mapOf(RIGHT_HAND_ID to displaced),
            totalWornOverride = 36,
        )
        val preview = AttachConflictPreview(
            item = sampleItem(),
            resolvedTargetId = sampleItem().id,
            targetPointId = RIGHT_HAND_ID,
            targetPointName = "Right Hand",
            add = false,
            currentWornCount = 36,
            projectedWornCount = 35,
            alreadyWorn = false,
            displacedItems = displaced,
            exceedsAttachmentCap = false,
        )

        var addStackClicked = false
        var pickFreeSlotClicked = false
        var replaceClicked = false
        var replaceBlockReason by mutableStateOf<String?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentConflictResolverSheet(
                    preview = preview,
                    currentSnapshot = snapshot,
                    canMutate = true,
                    replaceBlockReason = replaceBlockReason,
                    onDismiss = {},
                    onAddStack = { addStackClicked = true },
                    onPickFreeSlot = { pickFreeSlotClicked = true },
                    onConfirmReplace = { replaceClicked = true },
                    onDetachWornItem = { _, _ -> },
                    onRetryAttach = {},
                )
            }
        }

        composeRule.onNodeWithTag("conflict_displaced_items_box").assertIsDisplayed()
        composeRule.onNodeWithText("Gold Watch").assertIsDisplayed()
        composeRule.onNodeWithText("Diamond Ring").assertIsDisplayed()

        composeRule.onNodeWithTag("conflict_action_add_stack")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(addStackClicked)

        composeRule.onNodeWithTag("conflict_action_pick_free_slot")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(pickFreeSlotClicked)

        composeRule.onNodeWithTag("conflict_action_replace")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(replaceClicked)

        // When RLVa blocks replacement, Replace button must be disabled
        composeRule.runOnIdle { replaceBlockReason = "Blocked by RLVa (@detach)" }
        composeRule.onNodeWithTag("conflict_action_replace").assertIsNotEnabled()
    }

    @Test
    fun conflictResolverSheetHandles38ItemCapRecoveryFlow() {
        val wornId = UUID.fromString("10000000-0000-4000-8000-000000000031")
        val wornEntry = OccupiedAttachmentEntry(
            itemId = wornId,
            name = "Legacy HUD",
        )
        var currentSnapshot by mutableStateOf(
            buildSnapshot(
                mapOf(AttachmentPoint.HUD_TOP_RIGHT to listOf(wornEntry)),
                totalWornOverride = 38,
            ),
        )
        val preview = AttachConflictPreview(
            item = sampleItem(),
            resolvedTargetId = sampleItem().id,
            targetPointId = RIGHT_HAND_ID,
            targetPointName = "Right Hand",
            add = true,
            currentWornCount = 38,
            projectedWornCount = 39,
            alreadyWorn = false,
            displacedItems = emptyList(),
            exceedsAttachmentCap = true,
        )

        var detachedId: UUID? = null
        var retried = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentConflictResolverSheet(
                    preview = preview,
                    currentSnapshot = currentSnapshot,
                    canMutate = true,
                    onDismiss = {},
                    onAddStack = {},
                    onPickFreeSlot = {},
                    onConfirmReplace = {},
                    onDetachWornItem = { entry, _ ->
                        detachedId = entry.itemId
                        currentSnapshot = buildSnapshot(emptyMap(), totalWornOverride = 37)
                    },
                    onRetryAttach = { retried = true },
                )
            }
        }

        // At 38/38, Retry Attach is disabled
        composeRule.onNodeWithTag("conflict_action_retry_attach")
            .assertIsNotEnabled()
            .assertHeightIsAtLeast(48.dp)

        // Detaching an inline worn item drops count to 37/38 and enables Retry Attach
        composeRule.onNodeWithTag("conflict_cap_detach_$wornId")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(wornId, detachedId)

        composeRule.onNodeWithTag("conflict_action_retry_attach")
            .assertIsEnabled()
            .performClick()
        assertTrue(retried)
    }
}
