package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AttachmentOccupancyAndConflictUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private companion object {
        const val RIGHT_HAND_ID = 6
    }

    private fun buildSnapshot(
        entriesByPoint: Map<Int, List<OccupiedAttachmentEntry>>,
        totalWornOverride: Int? = null,
        unknownPointItems: List<OccupiedAttachmentEntry> = emptyList(),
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
        val total = totalWornOverride ?: (entriesByPoint.values.sumOf { it.size } + unknownPointItems.size)
        return AttachmentOccupancySnapshot(
            totalWorn = total,
            maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            slots = slots,
            unknownPointItems = unknownPointItems,
        )
    }

    private data class RenderedBorder(
        val width: Dp,
        val color: Color?,
    )

    private fun extractNodeBorders(layoutInfo: LayoutInfo): List<RenderedBorder> {
        val borders = mutableListOf<RenderedBorder>()
        for (info in layoutInfo.getModifierInfo()) {
            val modifier = info.modifier
            if (!modifier.javaClass.name.contains("BorderModifier")) continue
            val widthField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                .firstOrNull()
            val widthDp = widthField?.let { field ->
                field.isAccessible = true
                when (val value = field.get(modifier)) {
                    is Dp -> value
                    is Float -> value.dp
                    else -> null
                }
            } ?: continue
            val brushField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
                .firstOrNull()
            val color = brushField?.let { field ->
                field.isAccessible = true
                ((field.get(modifier) as? Brush) as? SolidColor)?.value
            }
            borders += RenderedBorder(width = widthDp, color = color)
        }
        return borders
    }

    private fun extractSubtreeBorders(rootLayoutInfo: LayoutInfo): List<RenderedBorder> {
        val borders = mutableListOf<RenderedBorder>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.addLast(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            borders += extractNodeBorders(current)
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.addLast(child)
                }
            }
        }
        return borders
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

    @Test
    fun terminalStandardSlotsAndBudgetMeterUsePrimaryBordersAndTwoLayerHudFraming() {
        assertTerminalOccupancyBordersAndFraming(highContrast = false)
    }

    @Test
    fun terminalHighContrastSlotsAndBudgetMeterUseTwoDpPrimaryBordersAndTwoLayerHudFraming() {
        assertTerminalOccupancyBordersAndFraming(highContrast = true)
    }

    private fun assertTerminalOccupancyBordersAndFraming(highContrast: Boolean) {
        val terminalPack = LayoutPacks.TERMINAL
        assertEquals(NavChrome.BOTTOM_TERMINAL, terminalPack.navChrome)
        val palette = Palettes.ALL.first { !it.light }

        val hudOccupiedId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val hudStackedAId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val hudStackedBId = UUID.fromString("20000000-0000-4000-8000-000000000003")
        val handId = UUID.fromString("20000000-0000-4000-8000-000000000004")
        val unknownId = UUID.fromString("20000000-0000-4000-8000-000000000005")

        val snapshot = buildSnapshot(
            entriesByPoint = mapOf(
                AttachmentPoint.HUD_TOP_RIGHT to listOf(
                    OccupiedAttachmentEntry(itemId = hudOccupiedId, name = "Radar HUD"),
                ),
                AttachmentPoint.HUD_BOTTOM_LEFT to listOf(
                    OccupiedAttachmentEntry(itemId = hudStackedAId, name = "AO HUD"),
                    OccupiedAttachmentEntry(itemId = hudStackedBId, name = "Dance HUD"),
                ),
                RIGHT_HAND_ID to listOf(
                    OccupiedAttachmentEntry(itemId = handId, name = "Cyber Watch"),
                ),
            ),
            unknownPointItems = listOf(
                OccupiedAttachmentEntry(itemId = unknownId, name = "Legacy Attachment"),
            ),
        )

        var wornCount by mutableStateOf(12)
        var capturedCs: ColorScheme? = null
        var capturedLook: ResolvedLook? = null
        var capturedOccupiedBg: Color? = null
        var capturedStackedBg: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = terminalPack,
                highContrastOverride = highContrast,
            ) {
                val csNow = MaterialTheme.colorScheme
                capturedCs = csNow
                capturedLook = LocalLinkpointLook.current
                capturedOccupiedBg = csNow.themedSubtleContainerTint(ContainerTone.PRIMARY).compositeOver(csNow.surface)
                capturedStackedBg = csNow.themedSubtleContainerTint(ContainerTone.TERTIARY).compositeOver(csNow.surface)
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AttachmentBudgetMeter(wornCount = wornCount)
                    WornGroupPanel(
                        title = "Attachments & HUDs",
                        count = snapshot.totalWorn,
                        testTag = "worn_group_attachments_huds",
                    ) {
                        AttachmentSlotsOccupancySection(
                            snapshot = snapshot,
                            canMutate = true,
                            onMoveItemToFreeSlot = {},
                            onDetachItem = { _, _ -> },
                        )
                    }
                }
            }
        }

        val cs = requireNotNull(capturedCs)
        val look = requireNotNull(capturedLook)
        val expectedWidth = if (highContrast) 2.dp else 1.dp
        val expectedPanelBorder = requireNotNull(look.panelBorder)
        val expectedCardBorder = requireNotNull(look.cardBorder)
        val expectedPanelColor = (expectedPanelBorder.brush as SolidColor).value
        val expectedCardColor = (expectedCardBorder.brush as SolidColor).value
        assertEquals(expectedWidth, expectedPanelBorder.width)
        assertEquals(expectedWidth, expectedCardBorder.width)

        // 1. WornGroupPanel draws the outer PANEL wireframe border (layer 1).
        val panelBorders = extractNodeBorders(
            composeRule.onNodeWithTag("worn_group_attachments_huds").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, panelBorders.size)
        assertEquals(expectedWidth, panelBorders.single().width)
        assertEquals(expectedPanelColor, panelBorders.single().color)

        // 2. HudAnchorsGridCard outer container and center placeholder cell draw NO borders,
        //    leaving exactly the 8 interactive HUD anchor cells as layer 2 inside WornGroupPanel.
        val hudGridNode = composeRule.onNodeWithTag("hud_anchor_grid").fetchSemanticsNode()
        assertTrue(
            "HudAnchorsGridCard outer surface must not draw a border inside WornGroupPanel",
            extractNodeBorders(hudGridNode.layoutInfo).isEmpty(),
        )
        val hudGridSubtreeBorders = extractSubtreeBorders(hudGridNode.layoutInfo)
        assertEquals(
            "Only the 8 interactive HUD anchor cells should draw borders (not outer card or center placeholder)",
            8,
            hudGridSubtreeBorders.size,
        )

        // 3. Unoccupied HUD anchor cell inherits Terminal primary cardBorder (not muted outlineVariant).
        val unoccupiedCellBorders = extractNodeBorders(
            composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_TOP_LEFT}").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, unoccupiedCellBorders.size)
        assertEquals(expectedWidth, unoccupiedCellBorders.single().width)
        assertEquals(expectedCardColor, unoccupiedCellBorders.single().color)
        assertNotEquals(cs.outlineVariant, unoccupiedCellBorders.single().color)

        // 4. Occupied HUD anchor cell retains semantic primary border; stacked cell retains semantic tertiary border.
        val occupiedBg = requireNotNull(capturedOccupiedBg)
        val expectedOccupiedColor = (
            look.borderStroke(
                color = cs.primary,
                containerColor = occupiedBg,
                clampOpaque = true,
            ).brush as SolidColor
            ).value
        val occupiedCellBorders = extractNodeBorders(
            composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_TOP_RIGHT}").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, occupiedCellBorders.size)
        assertEquals(expectedWidth, occupiedCellBorders.single().width)
        assertEquals(expectedOccupiedColor, occupiedCellBorders.single().color)

        val stackedBg = requireNotNull(capturedStackedBg)
        val expectedStackedColor = (
            look.borderStroke(
                color = cs.tertiary,
                containerColor = stackedBg,
                clampOpaque = true,
            ).brush as SolidColor
            ).value
        val stackedCellBorders = extractNodeBorders(
            composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_BOTTOM_LEFT}").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, stackedCellBorders.size)
        assertEquals(expectedWidth, stackedCellBorders.single().width)
        assertEquals(expectedStackedColor, stackedCellBorders.single().color)

        // Selecting a stacked HUD cell switches its border to semantic primary.
        composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_BOTTOM_LEFT}").performClick()
        val expectedSelectedStackedColor = (
            look.borderStroke(
                color = cs.primary,
                containerColor = stackedBg,
                clampOpaque = true,
            ).brush as SolidColor
            ).value
        val selectedStackedBorders = extractNodeBorders(
            composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_BOTTOM_LEFT}").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, selectedStackedBorders.size)
        assertEquals(expectedWidth, selectedStackedBorders.single().width)
        assertEquals(expectedSelectedStackedColor, selectedStackedBorders.single().color)

        // 5. BodyRegionOccupancyCard and UnknownPointOccupancyCard inherit Terminal primary cardBorder.
        val bodyRegionBorders = extractNodeBorders(
            composeRule.onNodeWithTag("slot_region_card_head").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, bodyRegionBorders.size)
        assertEquals(expectedWidth, bodyRegionBorders.single().width)
        assertEquals(expectedCardColor, bodyRegionBorders.single().color)

        val unknownCardBorders = extractNodeBorders(
            composeRule.onNodeWithTag("slot_region_card_other").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, unknownCardBorders.size)
        assertEquals(expectedWidth, unknownCardBorders.single().width)
        assertEquals(expectedCardColor, unknownCardBorders.single().color)

        // 6. AttachmentBudgetMeter inherits Terminal primary cardBorder in normal state,
        //    and retains semantic tertiary (warning) and error (full) borders.
        val normalBudgetBorders = extractNodeBorders(
            composeRule.onNodeWithTag("outfits_attachment_budget_meter").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, normalBudgetBorders.size)
        assertEquals(expectedWidth, normalBudgetBorders.single().width)
        assertEquals(expectedCardColor, normalBudgetBorders.single().color)

        composeRule.runOnIdle { wornCount = 36 }
        val expectedWarningColor = (
            look.borderStroke(
                color = cs.tertiary,
                containerColor = cs.surfaceContainerLow,
                clampOpaque = true,
            ).brush as SolidColor
            ).value
        val warningBudgetBorders = extractNodeBorders(
            composeRule.onNodeWithTag("outfits_attachment_budget_meter").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, warningBudgetBorders.size)
        assertEquals(expectedWidth, warningBudgetBorders.single().width)
        assertEquals(expectedWarningColor, warningBudgetBorders.single().color)

        composeRule.runOnIdle { wornCount = 38 }
        val expectedFullColor = (
            look.borderStroke(
                color = cs.error,
                containerColor = cs.surfaceContainerLow,
                clampOpaque = true,
            ).brush as SolidColor
            ).value
        val fullBudgetBorders = extractNodeBorders(
            composeRule.onNodeWithTag("outfits_attachment_budget_meter").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, fullBudgetBorders.size)
        assertEquals(expectedWidth, fullBudgetBorders.single().width)
        assertEquals(expectedFullColor, fullBudgetBorders.single().color)

        if (highContrast) {
            val cardBorderColor = requireNotNull(normalBudgetBorders.single().color)
            val ratio = ColorContrast.compositedContrastRatio(cardBorderColor, cs.surfaceContainerLow)
            assertTrue(
                "High Contrast Terminal default border ratio ($ratio) must meet 4.5:1 floor",
                ratio >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
        }
    }

    @Test
    fun metroHudGridTogglesSelectionSemanticsAndAccentIndicatorForOccupiedAndStackedCells() {
        val singleHudId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val stackedHudAId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val stackedHudBId = UUID.fromString("30000000-0000-4000-8000-000000000003")

        val snapshot = buildSnapshot(
            entriesByPoint = mapOf(
                AttachmentPoint.HUD_TOP_RIGHT to listOf(
                    OccupiedAttachmentEntry(itemId = singleHudId, name = "Metro Radar HUD"),
                ),
                AttachmentPoint.HUD_BOTTOM_LEFT to listOf(
                    OccupiedAttachmentEntry(itemId = stackedHudAId, name = "Metro AO HUD"),
                    OccupiedAttachmentEntry(itemId = stackedHudBId, name = "Metro Dance HUD"),
                ),
            ),
        )

        var capturedCs: ColorScheme? = null
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                capturedCs = MaterialTheme.colorScheme
                capturedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AttachmentSlotsOccupancySection(
                        snapshot = snapshot,
                        canMutate = true,
                        onMoveItemToFreeSlot = {},
                        onDetachItem = { _, _ -> },
                    )
                }
            }
        }

        val cs = requireNotNull(capturedCs)
        val look = requireNotNull(capturedLook)
        assertEquals(CardStyle.FLAT, look.look.card)

        // Verify pure cell style resolution for Metro: distinct fills, WCAG text/chrome contrast,
        // tertiary preservation for stacked cells, and empty cells never selected.
        val occupiedUnselected = resolveHudAnchorCellStyle(
            look = look,
            colorScheme = cs,
            isOccupied = true,
            isStacked = false,
            isSelected = false,
        )
        val occupiedSelected = resolveHudAnchorCellStyle(
            look = look,
            colorScheme = cs,
            isOccupied = true,
            isStacked = false,
            isSelected = true,
        )
        assertNotEquals(occupiedUnselected.containerColor, occupiedSelected.containerColor)
        assertEquals(cs.primaryContainer, occupiedSelected.containerColor)
        assertNull(occupiedUnselected.accentBarColor)
        val occupiedAccent = requireNotNull(occupiedSelected.accentBarColor)
        assertTrue(
            "Metro selected accent bar must meet WCAG AA chrome contrast against background",
            ColorContrast.contrastRatio(occupiedAccent, cs.background) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Metro selected accent bar must meet WCAG AA chrome contrast against selected container",
            ColorContrast.contrastRatio(occupiedAccent, occupiedSelected.containerColor) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Metro selected title text must meet text contrast floor",
            ColorContrast.contrastRatio(occupiedSelected.titleColor, occupiedSelected.containerColor) >= look.textFloor,
        )

        val stackedSelected = resolveHudAnchorCellStyle(
            look = look,
            colorScheme = cs,
            isOccupied = true,
            isStacked = true,
            isSelected = true,
        )
        assertEquals(cs.tertiaryContainer, stackedSelected.containerColor)
        assertNotNull(stackedSelected.accentBarColor)

        val emptyIfSelectedPassed = resolveHudAnchorCellStyle(
            look = look,
            colorScheme = cs,
            isOccupied = false,
            isStacked = false,
            isSelected = true,
        )
        assertEquals(cs.surfaceContainerLow, emptyIfSelectedPassed.containerColor)
        assertNull(emptyIfSelectedPassed.accentBarColor)

        // Empty cell is disabled, unselected, and has no indicator.
        val emptyTag = "hud_anchor_cell_${AttachmentPoint.HUD_TOP_LEFT}"
        composeRule.onNodeWithTag(emptyTag)
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag(
            "hud_anchor_selected_indicator_${AttachmentPoint.HUD_TOP_LEFT}",
            useUnmergedTree = true,
        ).assertDoesNotExist()

        // Single-item occupied cell: initially unselected, no indicator, no expanded details.
        val singleTag = "hud_anchor_cell_${AttachmentPoint.HUD_TOP_RIGHT}"
        val singleIndicatorTag = "hud_anchor_selected_indicator_${AttachmentPoint.HUD_TOP_RIGHT}"
        val singleExpandedTag = "hud_anchor_expanded_${AttachmentPoint.HUD_TOP_RIGHT}"
        composeRule.onNodeWithTag(singleTag)
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag(singleIndicatorTag, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag(singleExpandedTag).assertDoesNotExist()

        // Tap once -> selected semantics, Metro accent bar indicator visible, expanded item shown.
        composeRule.onNodeWithTag(singleTag).performClick()
        composeRule.onNodeWithTag(singleTag).assertIsSelected()
        composeRule.onNodeWithTag(singleIndicatorTag, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag(singleExpandedTag).assertIsDisplayed()
        composeRule.onNodeWithText("Metro Radar HUD").assertIsDisplayed()

        // Tap again -> toggles off cleanly.
        composeRule.onNodeWithTag(singleTag).performClick()
        composeRule.onNodeWithTag(singleTag).assertIsNotSelected()
        composeRule.onNodeWithTag(singleIndicatorTag, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag(singleExpandedTag).assertDoesNotExist()

        // Tap stacked HUD cell -> selects stacked cell with indicator and shows both stacked items.
        val stackedTag = "hud_anchor_cell_${AttachmentPoint.HUD_BOTTOM_LEFT}"
        val stackedIndicatorTag = "hud_anchor_selected_indicator_${AttachmentPoint.HUD_BOTTOM_LEFT}"
        composeRule.onNodeWithTag(stackedTag).performClick()
        composeRule.onNodeWithTag(stackedTag).assertIsSelected()
        composeRule.onNodeWithTag(stackedIndicatorTag, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("hud_anchor_expanded_${AttachmentPoint.HUD_BOTTOM_LEFT}").assertIsDisplayed()
        composeRule.onNodeWithText("Metro AO HUD").assertIsDisplayed()
        composeRule.onNodeWithText("Metro Dance HUD").assertIsDisplayed()
    }

    @Test
    fun metroHudGridKeepsTouchTargetsAndReadableLabelsAtHighFontScale() {
        val hudId = UUID.fromString("30000000-0000-4000-8000-000000000010")
        val snapshot = buildSnapshot(
            entriesByPoint = mapOf(
                AttachmentPoint.HUD_BOTTOM_LEFT to listOf(
                    OccupiedAttachmentEntry(itemId = hudId, name = "Compact HUD"),
                ),
            ),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.METRO,
                ) {
                    Column(
                        modifier = Modifier
                            .width(360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        AttachmentSlotsOccupancySection(
                            snapshot = snapshot,
                            canMutate = true,
                            onMoveItemToFreeSlot = {},
                            onDetachItem = { _, _ -> },
                        )
                    }
                }
            }
        }

        val bottomLeftTag = "hud_anchor_cell_${AttachmentPoint.HUD_BOTTOM_LEFT}"
        val bottomRightTag = "hud_anchor_cell_${AttachmentPoint.HUD_BOTTOM_RIGHT}"

        composeRule.onNodeWithTag(bottomLeftTag)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Bottom Left", substring = true)
            .performClick()
        composeRule.onNodeWithTag(bottomLeftTag).assertIsSelected()
        composeRule.onNodeWithTag(
            "hud_anchor_selected_indicator_${AttachmentPoint.HUD_BOTTOM_LEFT}",
            useUnmergedTree = true,
        ).assertIsDisplayed()

        composeRule.onNodeWithTag(bottomRightTag)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Bottom Right", substring = true)
    }
}
