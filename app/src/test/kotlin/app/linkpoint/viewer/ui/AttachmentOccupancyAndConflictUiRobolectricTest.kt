package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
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
import app.linkpoint.viewer.ui.components.resolveThemedClickableSurfaceColors
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
        var wornCount by mutableIntStateOf(12)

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
        composeRule.onNodeWithText("Gold Watch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Diamond Ring").performScrollTo().assertIsDisplayed()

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
    fun attachmentPointPickerConfirmsOccupiedDefaultSlotInReplaceMode() {
        val watchId = UUID.fromString("10000000-0000-4000-8000-000000000111")
        val ringId = UUID.fromString("10000000-0000-4000-8000-000000000112")
        val displaced = listOf(
            OccupiedAttachmentEntry(itemId = watchId, name = "Gold Watch"),
            OccupiedAttachmentEntry(itemId = ringId, name = "Diamond Ring"),
        )
        val snapshot = buildSnapshot(mapOf(RIGHT_HAND_ID to displaced))
        val item = sampleItem()
        val defaultPreview = AttachConflictPreview(
            item = item,
            resolvedTargetId = item.id,
            targetPointId = RIGHT_HAND_ID,
            targetPointName = "Right Hand",
            add = false,
            currentWornCount = 2,
            projectedWornCount = 1,
            alreadyWorn = false,
            displacedItems = displaced,
            exceedsAttachmentCap = false,
        )

        var selectedResult: Triple<Int, String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentPointPickerDialog(
                    itemName = item.name,
                    onDismiss = {},
                    occupancySnapshot = snapshot,
                    defaultReplacePreview = defaultPreview,
                    onSelect = { encodedPt, ptName, add ->
                        selectedResult = Triple(encodedPt, ptName, add)
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("attach_picker_point_0")
            .assertIsDisplayed()
            .assertTextContains("Gold Watch, Diamond Ring", substring = true)
        val _ = composeRule.onNodeWithTag("attach_picker_badge_0", useUnmergedTree = true).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("attach_picker_mode_replace").performClick()
        val _ = composeRule.onNodeWithTag("attach_picker_point_0").performClick()

        assertNull(selectedResult)
        val _ = composeRule.onNodeWithTag("attach_picker_displacement_preview").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Replacing on Right Hand will detach: Gold Watch, Diamond Ring")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("attach_picker_confirm_replace")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(Triple(0, "Default", false), selectedResult)
    }

    @Test
    fun attachmentPointPickerPassesThroughDefaultSlotWhenFreeSelfOccupiedOrAddMode() {
        val item = sampleItem()
        val selfEntry = OccupiedAttachmentEntry(itemId = item.id, name = item.name)
        val watchEntry = OccupiedAttachmentEntry(
            itemId = UUID.fromString("10000000-0000-4000-8000-000000000121"),
            name = "Gold Watch",
        )
        var snapshot by mutableStateOf(buildSnapshot(emptyMap()))
        var defaultPreview by mutableStateOf(
            AttachConflictPreview(
                item = item,
                resolvedTargetId = item.id,
                targetPointId = RIGHT_HAND_ID,
                targetPointName = "Right Hand",
                add = false,
                currentWornCount = 0,
                projectedWornCount = 1,
                alreadyWorn = false,
                displacedItems = emptyList(),
                exceedsAttachmentCap = false,
            ),
        )
        var selectedResult: Triple<Int, String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentPointPickerDialog(
                    itemName = item.name,
                    onDismiss = {},
                    occupancySnapshot = snapshot,
                    defaultReplacePreview = defaultPreview,
                    initialAddMode = false,
                    onSelect = { encodedPt, ptName, add ->
                        selectedResult = Triple(encodedPt, ptName, add)
                    },
                )
            }
        }

        // Free default slot passes through immediately without displacement preview.
        val _ = composeRule.onNodeWithTag("attach_picker_point_0").performClick()
        composeRule.onNodeWithTag("attach_picker_displacement_preview").assertDoesNotExist()
        assertEquals(Triple(0, "Default", false), selectedResult)

        // Self-occupied default slot (displacedItems empty) passes through without false warning.
        selectedResult = null
        composeRule.runOnIdle {
            snapshot = buildSnapshot(mapOf(RIGHT_HAND_ID to listOf(selfEntry)))
            defaultPreview = defaultPreview.copy(
                currentWornCount = 1,
                projectedWornCount = 1,
                alreadyWorn = true,
                displacedItems = emptyList(),
            )
        }
        val _ = composeRule.onNodeWithTag("attach_picker_point_0").performClick()
        composeRule.onNodeWithTag("attach_picker_displacement_preview").assertDoesNotExist()
        assertEquals(Triple(0, "Default", false), selectedResult)

        // Unknown default slot (targetPointId == 0) passes through without false warning.
        selectedResult = null
        composeRule.runOnIdle {
            snapshot = buildSnapshot(emptyMap())
            defaultPreview = defaultPreview.copy(
                targetPointId = 0,
                targetPointName = null,
                alreadyWorn = false,
                displacedItems = emptyList(),
            )
        }
        val _ = composeRule.onNodeWithTag("attach_picker_point_0").performClick()
        composeRule.onNodeWithTag("attach_picker_displacement_preview").assertDoesNotExist()
        assertEquals(Triple(0, "Default", false), selectedResult)

        // Occupied default slot in Add mode passes through immediately with add flag (0x80).
        selectedResult = null
        composeRule.runOnIdle {
            snapshot = buildSnapshot(mapOf(RIGHT_HAND_ID to listOf(watchEntry)))
            defaultPreview = defaultPreview.copy(
                targetPointId = RIGHT_HAND_ID,
                targetPointName = "Right Hand",
                currentWornCount = 1,
                projectedWornCount = 1,
                displacedItems = listOf(watchEntry),
            )
        }
        val _ = composeRule.onNodeWithTag("attach_picker_mode_add").performClick()
        val _ = composeRule.onNodeWithTag("attach_picker_point_0").performClick()
        composeRule.onNodeWithTag("attach_picker_displacement_preview").assertDoesNotExist()
        assertEquals(Triple(0x80, "Default", true), selectedResult)
    }

    @Test
    fun pickerConflictSheetGuardCoversFallbackAndAvoidsDoublePrompting() {
        val item = sampleItem()
        val displaced = listOf(
            OccupiedAttachmentEntry(
                itemId = UUID.fromString("10000000-0000-4000-8000-000000000131"),
                name = "Gold Watch",
            ),
        )
        val noConflictPreview = AttachConflictPreview(
            item = item,
            resolvedTargetId = item.id,
            targetPointId = RIGHT_HAND_ID,
            targetPointName = "Right Hand",
            add = false,
            currentWornCount = 1,
            projectedWornCount = 1,
            alreadyWorn = true,
            displacedItems = emptyList(),
            exceedsAttachmentCap = false,
        )
        val conflictPreview = noConflictPreview.copy(
            alreadyWorn = false,
            displacedItems = displaced,
        )
        val capExceededPreview = noConflictPreview.copy(
            add = true,
            currentWornCount = 38,
            projectedWornCount = 39,
            alreadyWorn = false,
            exceedsAttachmentCap = true,
        )

        // Newly appeared point-0 replacement conflict opens fallback sheet.
        assertTrue(shouldOpenPickerAttachConflictSheet(0, conflictPreview, noConflictPreview))
        assertTrue(shouldOpenPickerAttachConflictSheet(0, conflictPreview, null))

        // Already-confirmed point-0 replacement conflict does not double-prompt.
        assertFalse(shouldOpenPickerAttachConflictSheet(0, conflictPreview, conflictPreview))

        // Explicit non-zero point does not double-prompt on replacement conflict.
        assertFalse(shouldOpenPickerAttachConflictSheet(RIGHT_HAND_ID, conflictPreview, noConflictPreview))

        // 38-item cap always opens conflict sheet.
        assertTrue(shouldOpenPickerAttachConflictSheet(0, capExceededPreview, conflictPreview))
        assertTrue(shouldOpenPickerAttachConflictSheet(RIGHT_HAND_ID, capExceededPreview, noConflictPreview))
    }

    @Test
    fun outfitsHostFallbackOpensConflictSheetWhenDefaultSlotBecomesOccupied() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val selfAvatarLocalId = 7001L
        val rootId = UUID.fromString("30000000-0000-4000-8000-000000000010")
        val objectsId = UUID.fromString("30000000-0000-4000-8000-000000000011")
        val torchItem = sampleItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000021"),
            name = "Tactical Torch",
        )
        val watchItem = sampleItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000022"),
            name = "Gold Watch",
        )

        val previousSelfId = session.selfId
        val previousInventory = session.inventory.value
        session.scene.clear()
        try {
            setSessionSelfId(session, selfId)
            session.scene.putForTest(
                SimObject(
                    localId = selfAvatarLocalId,
                    fullId = selfId,
                    pcode = PCode.AVATAR,
                ),
            )
            // Torch is initially worn alone on Right Hand, so defaultReplacePreview has no conflict.
            session.scene.putForTest(
                SimObject(
                    localId = 7002L,
                    fullId = UUID.fromString("30000000-0000-4000-8000-000000000102"),
                    parentId = selfAvatarLocalId,
                    attachmentPoint = RIGHT_HAND_ID,
                    attachItemId = torchItem.id,
                ),
            )
            setSessionInventory(
                session = session,
                inventory = InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                        objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                    ),
                    items = mapOf(objectsId to listOf(torchItem, watchItem)),
                    loaded = setOf(rootId, objectsId),
                ),
            )

            var attachPickerItem by mutableStateOf<InventoryItem?>(torchItem)
            var pendingAttachConflict by mutableStateOf<AttachConflictPreview?>(null)
            val initialSnapshot = buildSnapshot(
                mapOf(
                    RIGHT_HAND_ID to listOf(
                        OccupiedAttachmentEntry(itemId = torchItem.id, name = torchItem.name, localId = 7002L),
                    ),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsWornAttachPickerAndConflictHost(
                        host = host,
                        ctx = app,
                        isConnected = true,
                        isOutfitMutationBusy = false,
                        rlvaEnabled = false,
                        rlvaRestrictions = null,
                        wornAttachmentIds = setOf(torchItem.id),
                        selfAttachmentRevision = 1L,
                        activeLocaleTags = "en-US",
                        occupancySnapshot = initialSnapshot,
                        attachPickerItem = attachPickerItem,
                        attachPickerInitialFilter = AttachmentPointFilter.ALL,
                        pendingAttachConflict = pendingAttachConflict,
                        onDismissAttachPicker = { attachPickerItem = null },
                        onShowAttachPickerForFreeSlot = {},
                        onSetPendingAttachConflict = { pendingAttachConflict = it },
                        onStatus = {},
                    )
                }
            }

            // Simulate another item attaching to Right Hand while the dialog is open before recomposition.
            session.scene.putForTest(
                SimObject(
                    localId = 7003L,
                    fullId = UUID.fromString("30000000-0000-4000-8000-000000000103"),
                    parentId = selfAvatarLocalId,
                    attachmentPoint = RIGHT_HAND_ID,
                    attachItemId = watchItem.id,
                ),
            )

            val _ = composeRule.onNodeWithTag("attach_picker_mode_replace").performClick()
            val _ = composeRule.onNodeWithTag("attach_picker_point_0").performClick()

            assertNull(attachPickerItem)
            assertNotNull(pendingAttachConflict)
            assertEquals(listOf(watchItem.id), pendingAttachConflict?.displacedItems?.map { it.itemId })
            val _ = composeRule.onNodeWithTag("conflict_displaced_items_box").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Gold Watch").assertIsDisplayed()
        } finally {
            session.scene.clear()
            setSessionSelfId(session, previousSelfId)
            setSessionInventory(session, previousInventory)
        }
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, inventory: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = inventory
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
    fun conflictResolverCapModeReplaceRetryUsesReplaceBlockReasonAndAssertiveBanner() {
        val wornId = UUID.fromString("10000000-0000-4000-8000-000000000032")
        val wornEntry = OccupiedAttachmentEntry(
            itemId = wornId,
            name = "Locked Collar",
        )
        var currentSnapshot by mutableStateOf(
            buildSnapshot(
                mapOf(AttachmentPoint.HUD_TOP_RIGHT to listOf(wornEntry)),
                totalWornOverride = 38,
            ),
        )
        var replaceBlockReason by mutableStateOf<String?>("Blocked by RLVa (@detach)")
        val preview = AttachConflictPreview(
            item = sampleItem(),
            resolvedTargetId = sampleItem().id,
            targetPointId = RIGHT_HAND_ID,
            targetPointName = "Right Hand",
            add = false,
            currentWornCount = 38,
            projectedWornCount = 39,
            alreadyWorn = false,
            displacedItems = emptyList(),
            exceedsAttachmentCap = true,
        )

        var retried = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentConflictResolverSheet(
                    preview = preview,
                    currentSnapshot = currentSnapshot,
                    canMutate = true,
                    addStackBlockReason = null,
                    replaceBlockReason = replaceBlockReason,
                    onDismiss = {},
                    onAddStack = {},
                    onPickFreeSlot = {},
                    onConfirmReplace = {},
                    onDetachWornItem = { _, _ ->
                        currentSnapshot = buildSnapshot(emptyMap(), totalWornOverride = 37)
                    },
                    onRetryAttach = { retried = true },
                )
            }
        }

        // At 38/38 with replaceBlockReason active, banner is shown immediately with Assertive live region
        composeRule.onNodeWithTag("conflict_action_retry_attach").assertIsNotEnabled()
        val retryBanner = composeRule.onNodeWithTag("conflict_action_retry_attach_block_reason")
            .assertIsDisplayed()
            .assertTextContains("Blocked by RLVa (@detach)", substring = true)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Assertive,
            retryBanner.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        // Detaching drops count to 37/38, but Retry Attach remains disabled while replaceBlockReason is non-null
        composeRule.onNodeWithTag("conflict_cap_detach_$wornId").performClick()
        composeRule.onNodeWithTag("conflict_action_retry_attach").assertIsNotEnabled()
        composeRule.onNodeWithTag("conflict_action_retry_attach_block_reason").assertIsDisplayed()

        // Once replaceBlockReason clears, banner disappears and Retry Attach becomes enabled
        composeRule.runOnIdle { replaceBlockReason = null }
        composeRule.onNodeWithTag("conflict_action_retry_attach_block_reason").assertDoesNotExist()
        composeRule.onNodeWithTag("conflict_action_retry_attach")
            .assertIsEnabled()
            .performClick()
        assertTrue(retried)
    }

    @Test
    fun conflictResolverCapModeAddRetryUsesAddStackBlockReasonAndIgnoresReplaceBlockReason() {
        val currentSnapshot = buildSnapshot(emptyMap(), totalWornOverride = 37)
        var addStackBlockReason by mutableStateOf<String?>("Blocked by RLVa (@addattach)")
        val replaceBlockReason = "Blocked by RLVa (@detach)"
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

        var retried = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentConflictResolverSheet(
                    preview = preview,
                    currentSnapshot = currentSnapshot,
                    canMutate = true,
                    addStackBlockReason = addStackBlockReason,
                    replaceBlockReason = replaceBlockReason,
                    onDismiss = {},
                    onAddStack = {},
                    onPickFreeSlot = {},
                    onConfirmReplace = {},
                    onDetachWornItem = { _, _ -> },
                    onRetryAttach = { retried = true },
                )
            }
        }

        // With preview.add = true and addStackBlockReason active, Retry Attach is disabled and banner shows addStackBlockReason
        composeRule.onNodeWithTag("conflict_action_retry_attach").assertIsNotEnabled()
        val addBanner = composeRule.onNodeWithTag("conflict_action_retry_attach_block_reason")
            .assertIsDisplayed()
            .assertTextContains("Blocked by RLVa (@addattach)", substring = true)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Assertive,
            addBanner.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        // Clearing addStackBlockReason ignores replaceBlockReason, hides banner, and enables Retry Attach
        composeRule.runOnIdle { addStackBlockReason = null }
        composeRule.onNodeWithTag("conflict_action_retry_attach_block_reason").assertDoesNotExist()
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

        var wornCount by mutableIntStateOf(12)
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

        // 3. Empty anchors are disabled tiles. Their base stroke is the Terminal card border.
        val disabledTile = resolveThemedClickableSurfaceColors(
            enabled = false,
            color = cs.surfaceContainerLow,
            contentColor = cs.onSurface,
            border = expectedCardBorder,
            highContrast = highContrast,
            surfaceColor = cs.surface,
        )
        val unoccupiedCellBorders = extractNodeBorders(
            composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_TOP_LEFT}").fetchSemanticsNode().layoutInfo,
        )
        assertEquals(1, unoccupiedCellBorders.size)
        assertEquals(expectedWidth, unoccupiedCellBorders.single().width)
        assertEquals((requireNotNull(disabledTile.border).brush as SolidColor).value, unoccupiedCellBorders.single().color)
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

    @Test
    fun budgetMeterExposesDeterminateProgressPoliteWarningAndNoClipAt200PercentFontScale() {
        var wornCount by mutableIntStateOf(12)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.width(320.dp)) {
                        AttachmentBudgetMeter(wornCount = wornCount)
                    }
                }
            }
        }

        // Normal state (12/38): determinate ProgressBarRangeInfo, no liveRegion announcement yet.
        val normalBarConfig = composeRule.onNodeWithTag("outfits_attachment_budget_bar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config
        val normalRange = requireNotNull(normalBarConfig.getOrNull(SemanticsProperties.ProgressBarRangeInfo))
        assertEquals(ProgressBarRangeInfo(current = 12f / 38f, range = 0f..1f), normalRange)
        val normalStatusConfig = composeRule.onNodeWithTag("outfits_attachment_budget_status")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config
        assertNull(normalStatusConfig.getOrNull(SemanticsProperties.LiveRegion))

        // Warning state (36/38): polite liveRegion activates and neither label visually overflows at 2.0x font scale.
        composeRule.runOnIdle { wornCount = 36 }
        val warningRange = requireNotNull(
            composeRule.onNodeWithTag("outfits_attachment_budget_bar")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(ProgressBarRangeInfo(current = 36f / 38f, range = 0f..1f), warningRange)
        val warningStatusNode = composeRule.onNodeWithTag("outfits_attachment_budget_status")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            warningStatusNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        // Full state (38/38): polite liveRegion stays active and full labels do not clip at 2.0x font scale.
        composeRule.runOnIdle { wornCount = 38 }
        val fullRange = requireNotNull(
            composeRule.onNodeWithTag("outfits_attachment_budget_bar")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(ProgressBarRangeInfo(current = 1f, range = 0f..1f), fullRange)

        val meterNode = composeRule.onNodeWithTag("outfits_attachment_budget_meter").fetchSemanticsNode()
        val countNode = composeRule.onNodeWithTag("outfits_attachment_budget_count")
            .assertIsDisplayed()
            .assertTextContains("38 / 38 Attachments", substring = false)
            .fetchSemanticsNode()
        val fullStatusNode = composeRule.onNodeWithTag("outfits_attachment_budget_status")
            .assertIsDisplayed()
            .assertTextContains("Limit Reached", substring = false)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            fullStatusNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        val countLayouts = mutableListOf<TextLayoutResult>()
        val countLayoutAction = requireNotNull(countNode.config.getOrNull(SemanticsActions.GetTextLayoutResult))
        assertTrue(countLayoutAction.action?.invoke(countLayouts) == true)
        assertTrue(countLayouts.isNotEmpty())
        val countLayout = countLayouts.first()
        assertFalse(
            "Budget count label must not ellipsize at 200% font scale",
            countLayout.isLineEllipsized(countLayout.lineCount - 1),
        )
        assertFalse(
            "Budget count label must not overflow vertically at 200% font scale",
            countLayout.didOverflowHeight,
        )

        val statusLayouts = mutableListOf<TextLayoutResult>()
        val statusLayoutAction = requireNotNull(fullStatusNode.config.getOrNull(SemanticsActions.GetTextLayoutResult))
        assertTrue(statusLayoutAction.action?.invoke(statusLayouts) == true)
        assertTrue(statusLayouts.isNotEmpty())
        val statusLayout = statusLayouts.first()
        assertFalse(
            "Budget status label must not ellipsize at 200% font scale",
            statusLayout.isLineEllipsized(statusLayout.lineCount - 1),
        )
        assertFalse(
            "Budget status label must not overflow vertically at 200% font scale",
            statusLayout.didOverflowHeight,
        )

        val barNode = composeRule.onNodeWithTag("outfits_attachment_budget_bar").fetchSemanticsNode()
        assertTrue(
            "Budget count label right edge must stay within meter bounds",
            countNode.boundsInRoot.right <= meterNode.boundsInRoot.right + 1f,
        )
        assertTrue(
            "Budget status label right edge must stay within meter bounds",
            fullStatusNode.boundsInRoot.right <= meterNode.boundsInRoot.right + 1f,
        )
        assertTrue(
            "Budget header labels must be placed above ThemedLinearTrack",
            barNode.boundsInRoot.top >= countNode.boundsInRoot.bottom - 1f &&
                barNode.boundsInRoot.top >= fullStatusNode.boundsInRoot.bottom - 1f,
        )
    }

    @Test
    fun occupancyCardsExposeHeadingsHudExpandableStateAndPoliteExpandedPanel() {
        val hudId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val handId = UUID.fromString("40000000-0000-4000-8000-000000000002")
        val unknownId = UUID.fromString("40000000-0000-4000-8000-000000000003")

        val snapshot = buildSnapshot(
            entriesByPoint = mapOf(
                AttachmentPoint.HUD_TOP_RIGHT to listOf(
                    OccupiedAttachmentEntry(itemId = hudId, name = "A11y Radar HUD"),
                ),
                RIGHT_HAND_ID to listOf(
                    OccupiedAttachmentEntry(itemId = handId, name = "A11y Watch"),
                ),
            ),
            unknownPointItems = listOf(
                OccupiedAttachmentEntry(itemId = unknownId, name = "Legacy Unknown Item"),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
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

        // Card titles expose SemanticsProperties.Heading.
        val title = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(R.string.outfits_hud_anchors_title, 1, 8)
        val hudTitleNode = composeRule.onNodeWithText(title, useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(hudTitleNode.config.getOrNull(SemanticsProperties.Heading))

        val regionTitleNode = composeRule.onNodeWithText("Arms & Hands", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(regionTitleNode.config.getOrNull(SemanticsProperties.Heading))

        val otherTitleNode = composeRule.onNodeWithText("Unassigned", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(otherTitleNode.config.getOrNull(SemanticsProperties.Heading))

        // Unoccupied HUD cell does NOT expose expandable stateDescription.
        val unoccupiedCellNode = composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_TOP_LEFT}")
            .performScrollTo()
            .assertIsNotEnabled()
            .fetchSemanticsNode()
        assertNull(unoccupiedCellNode.config.getOrNull(SemanticsProperties.StateDescription))

        // Occupied HUD cell exposes Collapsed -> Expanded -> Collapsed stateDescription, and expanded panel is polite liveRegion.
        val occupiedCellTag = "hud_anchor_cell_${AttachmentPoint.HUD_TOP_RIGHT}"
        val expandedPanelTag = "hud_anchor_expanded_${AttachmentPoint.HUD_TOP_RIGHT}"
        assertEquals(
            "Collapsed",
            composeRule.onNodeWithTag(occupiedCellTag)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )

        composeRule.onNodeWithTag(occupiedCellTag).performClick()
        assertEquals(
            "Expanded",
            composeRule.onNodeWithTag(occupiedCellTag)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            LiveRegionMode.Polite,
            composeRule.onNodeWithTag(expandedPanelTag)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.LiveRegion),
        )

        composeRule.onNodeWithTag(occupiedCellTag).performClick()
        assertEquals(
            "Collapsed",
            composeRule.onNodeWithTag(occupiedCellTag)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun conflictResolverRlvaBlockBannersExposeAssertiveLiveRegion() {
        val watchId = UUID.fromString("40000000-0000-4000-8000-000000000011")
        val displaced = listOf(OccupiedAttachmentEntry(itemId = watchId, name = "Gold Watch"))
        val snapshot = buildSnapshot(mapOf(RIGHT_HAND_ID to displaced))
        val preview = AttachConflictPreview(
            item = sampleItem(),
            resolvedTargetId = sampleItem().id,
            targetPointId = RIGHT_HAND_ID,
            targetPointName = "Right Hand",
            add = false,
            currentWornCount = 1,
            projectedWornCount = 1,
            alreadyWorn = false,
            displacedItems = displaced,
            exceedsAttachmentCap = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentConflictResolverSheet(
                    preview = preview,
                    currentSnapshot = snapshot,
                    canMutate = true,
                    addStackBlockReason = "Blocked by RLVa (@addattach)",
                    replaceBlockReason = "Blocked by RLVa (@detach)",
                    onDismiss = {},
                    onAddStack = {},
                    onPickFreeSlot = {},
                    onConfirmReplace = {},
                    onDetachWornItem = { _, _ -> },
                    onRetryAttach = {},
                )
            }
        }

        val addStackBanner = composeRule.onNodeWithTag("conflict_action_add_stack_block_reason")
            .assertIsDisplayed()
            .assertTextContains("Blocked by RLVa (@addattach)", substring = true)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Assertive,
            addStackBanner.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        val replaceBanner = composeRule.onNodeWithTag("conflict_action_replace_block_reason")
            .assertIsDisplayed()
            .assertTextContains("Blocked by RLVa (@detach)", substring = true)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Assertive,
            replaceBanner.config.getOrNull(SemanticsProperties.LiveRegion),
        )
    }

    @Test
    fun attachmentPointPickerExposesSelectableGroupAndPoliteLiveRegions() {
        val watchId = UUID.fromString("40000000-0000-4000-8000-000000000021")
        var snapshot by mutableStateOf(
            buildSnapshot(
                mapOf(
                    RIGHT_HAND_ID to listOf(
                        OccupiedAttachmentEntry(itemId = watchId, name = "Gold Watch"),
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentPointPickerDialog(
                    itemName = "Tactical Torch",
                    onDismiss = {},
                    occupancySnapshot = snapshot,
                    onSelect = { _, _, _ -> },
                )
            }
        }

        // Filter row exposes SelectableGroup semantics.
        val filtersNode = composeRule.onNodeWithTag("attach_picker_filters")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(filtersNode.config.getOrNull(SemanticsProperties.SelectableGroup))

        // Tapping an occupied slot in Replace mode displays a polite liveRegion displacement preview.
        composeRule.onNodeWithTag("attach_picker_filter_occupied").performClick()
        composeRule.onNodeWithTag("attach_picker_mode_replace").performClick()
        composeRule.onNodeWithTag("attach_picker_point_$RIGHT_HAND_ID").performClick()
        val previewNode = composeRule.onNodeWithTag("attach_picker_displacement_preview")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            previewNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        // Filtering Occupied with no occupied slots displays a polite liveRegion empty notice.
        composeRule.runOnIdle { snapshot = buildSnapshot(emptyMap()) }
        val emptyNode = composeRule.onNodeWithTag("attach_picker_empty_filter")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            emptyNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )
    }

    @Test
    fun conflictResolverSheetDisplaysTemporaryBadgeAndPermanentDestructionWarning() {
        val tempId = UUID.fromString("40000000-0000-4000-8000-000000000091")
        val permanentId = UUID.fromString("40000000-0000-4000-8000-000000000092")
        val displaced = listOf(
            OccupiedAttachmentEntry(itemId = tempId, name = "Cafe Coffee Cup", localId = 701L, isTemporary = true),
            OccupiedAttachmentEntry(itemId = permanentId, name = "Gold Watch", localId = 702L, isTemporary = false),
        )
        val snapshot = buildSnapshot(mapOf(RIGHT_HAND_ID to displaced))
        val preview = AttachConflictPreview(
            item = sampleItem(),
            resolvedTargetId = sampleItem().id,
            targetPointId = RIGHT_HAND_ID,
            targetPointName = "Right Hand",
            add = false,
            currentWornCount = 2,
            projectedWornCount = 1,
            alreadyWorn = false,
            displacedItems = displaced,
            exceedsAttachmentCap = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentConflictResolverSheet(
                    preview = preview,
                    currentSnapshot = snapshot,
                    canMutate = true,
                    onDismiss = {},
                    onAddStack = {},
                    onPickFreeSlot = {},
                    onConfirmReplace = {},
                    onDetachWornItem = { _, _ -> },
                    onRetryAttach = {},
                )
            }
        }

        composeRule.onNodeWithTag("conflict_displaced_items_box").assertIsDisplayed()
        composeRule.onNodeWithText("Cafe Coffee Cup").assertIsDisplayed()
        composeRule.onNodeWithTag("conflict_displaced_temp_badge_$tempId").assertIsDisplayed()
        composeRule.onNodeWithTag("conflict_displaced_temp_badge_$permanentId").assertDoesNotExist()
        composeRule.onNodeWithTag("conflict_temp_destroy_warning")
            .assertIsDisplayed()
            .assertTextContains("permanently destroys", substring = true, ignoreCase = true)
    }

    @Test
    fun slotItemActionRowShowsTemporaryBadgeDisablesMoveAndEnablesDetach() {
        val tempId = UUID.fromString("40000000-0000-4000-8000-000000000093")
        val permanentId = UUID.fromString("40000000-0000-4000-8000-000000000094")
        val tempEntry = OccupiedAttachmentEntry(
            itemId = tempId,
            name = "Temp Prop",
            localId = 801L,
            isTemporary = true,
        )
        val permanentEntry = OccupiedAttachmentEntry(
            itemId = permanentId,
            name = "Gold Watch",
            localId = 802L,
            isTemporary = false,
        )
        val snapshot = buildSnapshot(mapOf(RIGHT_HAND_ID to listOf(tempEntry, permanentEntry)))

        var detachedEntry: OccupiedAttachmentEntry? = null
        var movedEntry: OccupiedAttachmentEntry? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AttachmentSlotsOccupancySection(
                        snapshot = snapshot,
                        canMutate = true,
                        onMoveItemToFreeSlot = { movedEntry = it },
                        onDetachItem = { entry, _ -> detachedEntry = entry },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("slot_item_temp_badge_$tempId").assertIsDisplayed()
        composeRule.onNodeWithTag("slot_item_temp_badge_$permanentId").assertDoesNotExist()

        composeRule.onNodeWithTag("slot_item_move_$tempId").assertIsNotEnabled()
        composeRule.onNodeWithTag("slot_item_move_$permanentId")
            .assertIsEnabled()
            .performClick()
        assertEquals(permanentEntry, movedEntry)

        composeRule.onNodeWithTag("slot_item_detach_$tempId")
            .assertIsEnabled()
            .performClick()
        assertEquals(tempEntry, detachedEntry)
    }
}
