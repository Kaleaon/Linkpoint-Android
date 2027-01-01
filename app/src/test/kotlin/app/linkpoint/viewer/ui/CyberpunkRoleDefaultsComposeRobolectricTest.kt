package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.WishlistComparedItem
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.world.ContactSheetTile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class CyberpunkRoleDefaultsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private data class RenderedBorder(
        val width: Dp,
        val color: Color?,
        val shape: Shape?,
    )

    private fun extractNodeBorders(layoutInfo: LayoutInfo): List<RenderedBorder> {
        val borders = mutableListOf<RenderedBorder>()
        for (info in layoutInfo.getModifierInfo()) {
            val modifier = info.modifier
            if (!modifier.javaClass.name.contains("BorderModifier")) continue
            val widthDp = readField(modifier, "width")?.let { value ->
                when (value) {
                    is Dp -> value
                    is Float -> value.dp
                    else -> null
                }
            } ?: continue
            val color = ((readField(modifier, "brush") as? Brush) as? SolidColor)?.value
            val shape = readField(modifier, "shape") as? Shape
            borders += RenderedBorder(width = widthDp, color = color, shape = shape)
        }
        return borders
    }

    private fun extractNodeShapes(layoutInfo: LayoutInfo): List<Shape> {
        val shapes = mutableListOf<Shape>()
        for (info in layoutInfo.getModifierInfo()) {
            val modifier = info.modifier
            val directShape = readField(modifier, "shape") as? Shape
            if (directShape != null) {
                shapes += directShape
            }
        }
        return shapes
    }

    private fun extractSubtreeShapes(rootLayoutInfo: LayoutInfo): List<Shape> {
        val shapes = mutableListOf<Shape>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.addLast(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            shapes += extractNodeShapes(current)
            for (child in childLayoutInfos(current)) {
                queue.addLast(child)
            }
        }
        return shapes
    }

    private fun extractSubtreeBorders(rootLayoutInfo: LayoutInfo): List<RenderedBorder> {
        val borders = mutableListOf<RenderedBorder>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.addLast(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            borders += extractNodeBorders(current)
            for (child in childLayoutInfos(current)) {
                queue.addLast(child)
            }
        }
        return borders
    }

    private fun childLayoutInfos(layoutInfo: LayoutInfo): List<LayoutInfo> {
        val childrenMethod = runCatching { layoutInfo.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
            ?: runCatching { layoutInfo.javaClass.getMethod("getChildren") }.getOrNull()
        return childrenMethod
            ?.let { runCatching { it.invoke(layoutInfo) as? List<*> }.getOrNull() }
            .orEmpty()
            .filterIsInstance<LayoutInfo>()
    }

    private fun readField(target: Any, name: String): Any? = generateSequence<Class<*>>(target.javaClass) { it.superclass }
        .mapNotNull { cls -> runCatching { cls.getDeclaredField(name) }.getOrNull() }
        .firstOrNull()
        ?.let { field ->
            field.isAccessible = true
            runCatching { field.get(target) }.getOrNull()
        }

    @Test
    fun cyberpunkAttachmentOccupancyInheritsChamferedGeometryAndPrimaryWireframeBorders() {
        val watchId = UUID.fromString("10000000-0000-4000-8000-000000000101")
        val ringId = UUID.fromString("10000000-0000-4000-8000-000000000102")
        val unknownId = UUID.fromString("10000000-0000-4000-8000-000000000103")
        val slots = AttachmentPoint.ALL.map { pt ->
            val items = if (pt.id == 6) {
                listOf(
                    OccupiedAttachmentEntry(itemId = watchId, name = "Cyber Watch"),
                    OccupiedAttachmentEntry(itemId = ringId, name = "Cyber Ring"),
                )
            } else {
                emptyList()
            }
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = pt.name,
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = items,
            )
        }
        val snapshot = AttachmentOccupancySnapshot(
            totalWorn = 3,
            maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            slots = slots,
            unknownPointItems = listOf(OccupiedAttachmentEntry(itemId = unknownId, name = "Mystery HUD")),
        )

        var capturedCs: ColorScheme? = null
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                capturedCs = MaterialTheme.colorScheme
                capturedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AttachmentBudgetMeter(wornCount = 12)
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
        assertEquals(CardStyle.CHAMFER, look.look.card)
        val expectedCardColor = (requireNotNull(look.cardBorder).brush as SolidColor).value

        for (tag in listOf(
            "outfits_attachment_budget_meter",
            "slot_region_card_head",
            "slot_region_card_other",
        )) {
            val layoutInfo = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val borders = extractNodeBorders(layoutInfo)
            assertEquals("$tag should render 1 Cyberpunk border", 1, borders.size)
            assertEquals("$tag should inherit primary cardBorder", expectedCardColor, borders.single().color)
            assertNotEquals("$tag must not use muted outlineVariant", cs.outlineVariant, borders.single().color)
            assertTrue(
                "$tag should use CutCornerShape in Cyberpunk mode, got ${borders.single().shape}",
                borders.single().shape is CutCornerShape,
            )
        }

        val barShapes = extractSubtreeShapes(
            composeRule.onNodeWithTag("outfits_attachment_budget_bar").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "AttachmentBudgetMeter progress bar should clip with CutCornerShape in Cyberpunk mode, got $barShapes",
            barShapes.any { it is CutCornerShape },
        )

        val stackBadgeBorders = extractNodeBorders(
            composeRule.onNodeWithTag("slot_point_stack_badge_6").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "SlotPointHeaderRow stacked badge should use CutCornerShape in Cyberpunk mode, got $stackBadgeBorders",
            stackBadgeBorders.any { it.shape is CutCornerShape },
        )
    }

    @Test
    fun themedAccordionSectionUsesCyberpunkWireframeAndKeepsTonalBorderless() {
        var cyberpunkLook: ResolvedLook? = null
        var cyberpunkCs: ColorScheme? = null

        composeRule.setContent {
            Column {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    cyberpunkLook = LocalLinkpointLook.current
                    cyberpunkCs = MaterialTheme.colorScheme
                    ThemedAccordionSection(
                        title = "Cyberpunk Section",
                        expanded = false,
                        onToggle = {},
                        count = 3,
                        hasActiveOverride = true,
                        activeBadgeTestTag = "cyberpunk_accordion_active_badge",
                        countBadgeTestTag = "cyberpunk_accordion_count_badge",
                        containerModifier = Modifier.testTag("cyberpunk_accordion_container"),
                    ) {
                        Text("Body")
                    }
                }
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    ThemedAccordionSection(
                        title = "Tonal Section",
                        expanded = false,
                        onToggle = {},
                        containerModifier = Modifier.testTag("tonal_accordion_container"),
                    ) {
                        Text("Body")
                    }
                }
            }
        }

        val look = requireNotNull(cyberpunkLook)
        val cs = requireNotNull(cyberpunkCs)
        val expectedCardColor = (requireNotNull(look.cardBorder).brush as SolidColor).value

        val cyberpunkBorders = extractSubtreeBorders(
            composeRule.onNodeWithTag("cyberpunk_accordion_container").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Cyberpunk accordion header should inherit primary wireframe border, got $cyberpunkBorders",
            cyberpunkBorders.any { it.color == expectedCardColor && it.shape is CutCornerShape },
        )
        assertTrue(
            "Cyberpunk accordion header must not force muted outlineVariant border",
            cyberpunkBorders.none { it.color == cs.outlineVariant },
        )

        for (badgeTag in listOf("cyberpunk_accordion_active_badge", "cyberpunk_accordion_count_badge")) {
            val shapes = extractNodeShapes(
                composeRule.onNodeWithTag(badgeTag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
            )
            assertTrue(
                "$badgeTag should use CutCornerShape in Cyberpunk mode, got $shapes",
                shapes.any { it is CutCornerShape },
            )
        }

        val tonalBorders = extractSubtreeBorders(
            composeRule.onNodeWithTag("tonal_accordion_container").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "CardStyle.TONAL accordion header must remain borderless, got $tonalBorders",
            tonalBorders.isEmpty(),
        )
    }

    @Test
    fun cyberpunkContactSheetWishlistCountdownStatusDotAndPlacesInheritRoleDefaults() {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, CameraRig().captureRailAnchorPose())
        val tiles = plan.angles.map { angle ->
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bitmap)
        }
        val wishlistItem = ShoppingWishlistItem(
            id = "wish-1",
            title = "Neon Jacket",
            creatorName = "Creator",
            priceLinden = 250,
            category = "Apparel",
            regionName = "Sandbox",
            x = 128,
            y = 128,
            z = 25,
            decision = WishlistDecision.CONSIDERING,
        )
        val landmarkId = UUID.fromString("20000000-0000-4000-8000-000000000201")
        val landmarkItem = InventoryItem(
            id = landmarkId,
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            name = "Cyber Plaza",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000202"),
        )
        val historyEntry = TeleportHistoryEntry(
            regionName = "Neon City",
            regionHandle = 0L,
            x = 128f,
            y = 128f,
            z = 25f,
            timestampMs = 1234L,
        )

        var capturedLook: ResolvedLook? = null
        var capturedCs: ColorScheme? = null

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    capturedLook = LocalLinkpointLook.current
                    capturedCs = MaterialTheme.colorScheme
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ContactSheetGridPreview(
                            tiles = tiles,
                            preset = TurnaroundPreset.LOOKBOOK_4,
                            studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                            showAngleLabels = true,
                            selectedTileIndex = 0,
                            swapSourceIndex = null,
                            retakingTileIndex = null,
                            controlsEnabled = true,
                            onTileTap = {},
                            onRetakeTile = {},
                            onToggleSwapTile = {},
                        )
                        ContactSheetGridSelectorRow(
                            selectedPreset = TurnaroundPreset.LOOKBOOK_4,
                            enabled = true,
                            onSelectPreset = {},
                        )
                        ShoppingWishlistComparisonCard(
                            compared = WishlistComparedItem(
                                item = wishlistItem,
                                deltaFromLowestLinden = 0,
                                savingsFromHighestLinden = 0,
                            ),
                            groupItemCount = 1,
                            onWearDemo = {},
                            onOpenDemoPicker = {},
                            onTeleport = {},
                            onToggleDecision = { _, _ -> },
                            onRemove = {},
                        )
                        RegionRestartCountdownBadge(remainingSeconds = 120L)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                        ) {
                            BuildMarqueeOverlay(
                                marqueeRect = null,
                                boxSelectEnabled = true,
                                copySelectionEnabled = false,
                                selectedCount = 2,
                            )
                        }
                        PlacesLandmarkFolderRow(
                            name = "Favorites",
                            landmarkCount = 4,
                            expanded = false,
                            indentLevel = 0,
                            testTag = "places_folder_cyber",
                            onToggle = {},
                        )
                        PlacesLandmarkTileCard(
                            item = landmarkItem,
                            isPinned = false,
                            canTeleport = true,
                            canTogglePin = true,
                            canEdit = true,
                            canDelete = true,
                            onTeleport = {},
                            onTogglePin = {},
                            onCopySlurl = {},
                            onShareSlurl = {},
                            onPreviewOnMap = {},
                            onEdit = {},
                            onDelete = {},
                        )
                        PlacesHistoryRow(
                            entry = historyEntry,
                            canTeleport = true,
                            onTeleport = {},
                            onPreviewOnMap = {},
                            onShowQr = {},
                        )
                    }
                }
            }

            val look = requireNotNull(capturedLook)
            val cs = requireNotNull(capturedCs)
            val expectedCardColor = (requireNotNull(look.cardBorder).brush as SolidColor).value

            // Contact Sheet grid card and unselected grid selector tile inherit Cyberpunk wireframe border and CutCornerShape.
            val gridBorders = extractNodeBorders(
                composeRule.onNodeWithTag("contact_sheet_grid").fetchSemanticsNode().layoutInfo,
            )
            assertEquals(1, gridBorders.size)
            assertEquals(expectedCardColor, gridBorders.single().color)
            assertTrue(gridBorders.single().shape is CutCornerShape)

            val unselectedGridChipShapes = extractNodeShapes(
                composeRule.onNodeWithTag("contact_sheet_grid_vendor_6").fetchSemanticsNode().layoutInfo,
            )
            assertTrue(
                "Contact Sheet grid selector segment should use CutCornerShape in Cyberpunk mode, got $unselectedGridChipShapes",
                unselectedGridChipShapes.any { it is CutCornerShape },
            )
            val gridSelectorShapes = extractNodeShapes(
                composeRule.onNodeWithTag("contact_sheet_grid_selector").fetchSemanticsNode().layoutInfo,
            )
            assertTrue(
                "Contact Sheet grid selector container should use CutCornerShape tactical frame in Cyberpunk mode, got $gridSelectorShapes",
                gridSelectorShapes.any { it is CutCornerShape },
            )

            // Wishlist card inherits primary cardBorder and decision button uses CutCornerShape.
            val wishlistCardBorders = extractNodeBorders(
                composeRule.onNodeWithTag("shopping_wishlist_card_wish-1").fetchSemanticsNode().layoutInfo,
            )
            assertEquals(1, wishlistCardBorders.size)
            assertEquals(expectedCardColor, wishlistCardBorders.single().color)
            assertNotEquals(cs.outlineVariant, wishlistCardBorders.single().color)

            val decisionButtonShapes = extractSubtreeShapes(
                composeRule.onNodeWithTag("shopping_wishlist_decision_wish-1").fetchSemanticsNode().layoutInfo,
            )
            assertTrue(
                "Wishlist decision button should use CutCornerShape in Cyberpunk mode, got $decisionButtonShapes",
                decisionButtonShapes.any { it is CutCornerShape },
            )

            // RegionRestartCountdownBadge uses CutCornerShape.
            val countdownBorders = extractNodeBorders(
                composeRule.onNodeWithTag("region_restart_countdown").fetchSemanticsNode().layoutInfo,
            )
            assertTrue(
                "RegionRestartCountdownBadge should use CutCornerShape in Cyberpunk mode, got $countdownBorders",
                countdownBorders.any { it.shape is CutCornerShape },
            )

            // BuildMarqueeOverlay status dot uses look.hudStatusIndicatorShape (CutCornerShape).
            composeRule.onNodeWithTag("build_selection_mode_pill")
                .performScrollTo()
                .assertIsDisplayed()
            assertTrue(
                "Cyberpunk hudStatusIndicatorShape should be CutCornerShape",
                look.hudStatusIndicatorShape is CutCornerShape,
            )

            // Places Drawer folder row, landmark tile card, and history row inherit primary wireframe border.
            for (tag in listOf(
                "places_folder_cyber",
                "places_landmark_row_$landmarkId",
                "places_history_row_Neon City_1234",
            )) {
                val borders = extractNodeBorders(
                    composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo,
                )
                assertEquals("$tag should render 1 Cyberpunk border", 1, borders.size)
                assertEquals("$tag should inherit primary cardBorder", expectedCardColor, borders.single().color)
                assertNotEquals("$tag must not use muted outlineVariant", cs.outlineVariant, borders.single().color)
                assertTrue(
                    "$tag should use CutCornerShape in Cyberpunk mode, got ${borders.single().shape}",
                    borders.single().shape is CutCornerShape,
                )
            }
        } finally {
            bitmap.recycle()
        }
    }
}
