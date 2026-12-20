package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp", application = TestLinkpointApp::class)
class OutfitsLookbookElevationRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000902")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000903")
    private val outfitAId = UUID.fromString("00000000-0000-4000-8000-000000000904")
    private val outfitBId = UUID.fromString("00000000-0000-4000-8000-000000000905")
    private val jacketTargetId = UUID.fromString("00000000-0000-4000-8000-000000000906")
    private val jacketLinkId = UUID.fromString("00000000-0000-4000-8000-000000000907")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000908")

    private fun sampleInventory(): InventoryState {
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
        val clothing = InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1)
        val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Cyber Streetwear", 47, 1)
        val outfitB = InventoryFolder(outfitBId, myOutfitsId, "Evening Formal", 47, 1)
        val jacketTarget = InventoryItem(
            id = jacketTargetId,
            parentId = clothingFolderId,
            name = "Neon Bomber Jacket",
            description = "",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            flags = WearableType.JACKET.code,
            assetId = UUID.fromString("00000000-0000-4000-8000-000000000909"),
        )
        val jacketLink = InventoryItem(
            id = jacketLinkId,
            parentId = outfitAId,
            name = "Neon Bomber Jacket",
            description = "",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            flags = 0,
            assetId = jacketTargetId,
        )
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                cofId to cof,
                myOutfitsId to myOutfits,
                clothingFolderId to clothing,
                outfitAId to outfitA,
                outfitBId to outfitB,
            ),
            items = mapOf(
                clothingFolderId to listOf(jacketTarget),
                outfitAId to listOf(jacketLink),
                outfitBId to emptyList(),
            ),
            loaded = setOf(rootId, cofId, myOutfitsId, clothingFolderId, outfitAId, outfitBId),
        )
    }

    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun setAppearanceSyncState(session: ViewerSession, state: AppearanceSyncState) {
        val field = ViewerSession::class.java.getDeclaredField("_appearanceSyncState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<AppearanceSyncState>
        flow.value = state
    }

    private fun setWornWearables(session: ViewerSession, wearables: Map<WearableType, List<WornWearable>>) {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
        storeField.isAccessible = true
        val store = storeField.get(session)
        val field = store.javaClass.getDeclaredField("_wornWearables")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>
        flow.value = wearables
    }

    @Test
    fun portraitOutfitsTabShowsSavedOutfitsAboveTheFoldAndCollapsesDiagnosticsByDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleInventory())
        setAppearanceSyncState(host.session, AppearanceSyncState.Idle)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 360.dp, height = 800.dp)) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Saved Outfits header and first row of outfit cards are immediately visible without scrolling.
        val _ = composeRule.onNodeWithText("Saved Outfits (2)").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("outfit_card_$outfitAId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("outfit_card_$outfitBId").assertIsDisplayed()

        // Saved outfit accordion row exposes localized stateDescription across toggle transitions.
        val expandedState = app.getString(R.string.a11y_state_expanded)
        val collapsedState = app.getString(R.string.a11y_state_collapsed)
        val outfitExpandNode = composeRule.onNodeWithTag("outfit_expand_$outfitAId")
        assertEquals(
            collapsedState,
            outfitExpandNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = outfitExpandNode.performClick()
        composeRule.waitForIdle()
        assertEquals(
            expandedState,
            outfitExpandNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = outfitExpandNode.performClick()
        composeRule.waitForIdle()
        assertEquals(
            collapsedState,
            outfitExpandNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Secondary diagnostics (BoM rebake and Avatar Health) are collapsed by default.
        composeRule.onNodeWithTag("outfits_rebake_button").assertDoesNotExist()
        composeRule.onNodeWithTag("outfits_open_avatar_health_button").assertDoesNotExist()

        // Scroll to the diagnostics toggle below Currently Worn and expand it.
        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("outfits_diagnostics_toggle"))
        composeRule.waitForIdle()
        val diagnosticsToggle = composeRule.onNodeWithTag("outfits_diagnostics_toggle")
        assertEquals(
            collapsedState,
            diagnosticsToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = diagnosticsToggle
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(
            expandedState,
            diagnosticsToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("outfits_rebake_button"))
        val _ = composeRule.onNodeWithTag("outfits_rebake_button").assertIsDisplayed()
        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("outfits_open_avatar_health_button"))
        val _ = composeRule.onNodeWithTag("outfits_open_avatar_health_button").assertIsDisplayed()
    }

    @Test
    fun activeAppearanceSyncBannersRemainVisibleInHeaderWhenDiagnosticsCollapsed() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleInventory())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

        try {
            setAppearanceSyncState(host.session, AppearanceSyncState.Baking("Requesting grid bake…"))
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.size(width = 360.dp, height = 800.dp)) {
                            OutfitsAppearanceScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("bom_rebake_progress_banner").assertIsDisplayed()
            composeRule.onNodeWithTag("outfits_rebake_button").assertDoesNotExist()

            composeRule.runOnUiThread {
                setAppearanceSyncState(host.session, AppearanceSyncState.Failed("Bake timed out"))
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("bom_rebake_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("outfits_rebake_retry_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        } finally {
            setAppearanceSyncState(host.session, AppearanceSyncState.Idle)
        }
    }

    @Test
    fun slimBomWearablesStatusCardOmitsPerWearableChipsAndDuplicateLayerManagerButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventory()
        setSessionInventory(host.session, inv)
        setWornWearables(
            host.session,
            mapOf(
                WearableType.JACKET to listOf(
                    WornWearable(
                        wearableType = WearableType.JACKET,
                        itemId = jacketTargetId,
                        assetId = UUID.randomUUID(),
                        name = "Neon Bomber Jacket",
                    ),
                ),
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BomWearablesStatusCard(
                        host = host,
                        wornItems = inv.items[clothingFolderId].orEmpty(),
                        onRebake = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("outfits_rebake_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("bom_wearable_chip_jacket").assertDoesNotExist()
            composeRule.onNodeWithTag("outfits_open_layer_manager").assertDoesNotExist()
        } finally {
            setWornWearables(host.session, emptyMap())
        }
    }

    @Test
    fun compactGridCardRendersSingleRowActionBarAndAllOverflowActionsWork() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val inv = sampleInventory()
        val folder = inv.folders.getValue(outfitAId)
        val invoked = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                // Half-width portrait phone column (~163dp).
                Box(modifier = Modifier.width(163.dp)) {
                    SavedOutfitLookbookCard(
                        host = app.host,
                        inv = inv,
                        folder = folder,
                        isActiveOutfit = false,
                        isPinned = false,
                        isExpanded = false,
                        isLoadingContents = false,
                        thumbnailRevision = 0L,
                        onToggleExpand = {},
                        onTogglePin = {},
                        onRefreshThumbnail = { invoked += "refresh" },
                        onWear = { invoked += "wear" },
                        onAdd = { invoked += "add" },
                        onRemove = { invoked += "remove" },
                        onRename = { invoked += "rename" },
                        onDelete = { invoked += "delete" },
                        compactMode = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val wearNode = composeRule.onNodeWithTag("outfit_wear_$outfitAId")
        val moreNode = composeRule.onNodeWithTag("outfit_more_$outfitAId")
        val _ = wearNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = moreNode.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        // Single non-wrapping row: Wear and More share the same vertical band.
        val wearBounds = wearNode.getUnclippedBoundsInRoot()
        val moreBounds = moreNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Wear and More must sit on one horizontal row (wear=$wearBounds, more=$moreBounds)",
            moreBounds.left >= wearBounds.right &&
                kotlin.math.abs((wearBounds.top - moreBounds.top).value) < 8f,
        )

        val _ = wearNode.performClick()
        for ((tag, expected) in listOf(
            "outfit_add_$outfitAId" to "add",
            "outfit_remove_$outfitAId" to "remove",
            "outfit_refresh_thumb_$outfitAId" to "refresh",
            "outfit_rename_$outfitAId" to "rename",
            "outfit_delete_$outfitAId" to "delete",
        )) {
            val _ = moreNode.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(expected, invoked.last())
        }
        assertEquals(listOf("wear", "add", "remove", "refresh", "rename", "delete"), invoked)
    }

    @Test
    fun listModeCardRendersInlineWearAddRemoveAndSecondaryOverflowActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val inv = sampleInventory()
        val folder = inv.folders.getValue(outfitAId)
        val invoked = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(336.dp)) {
                    SavedOutfitLookbookCard(
                        host = app.host,
                        inv = inv,
                        folder = folder,
                        isActiveOutfit = false,
                        isPinned = false,
                        isExpanded = false,
                        isLoadingContents = false,
                        thumbnailRevision = 0L,
                        onToggleExpand = {},
                        onTogglePin = {},
                        onRefreshThumbnail = { invoked += "refresh" },
                        onWear = { invoked += "wear" },
                        onAdd = { invoked += "add" },
                        onRemove = { invoked += "remove" },
                        onRename = { invoked += "rename" },
                        onDelete = { invoked += "delete" },
                        compactMode = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("outfit_wear_$outfitAId").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        val _ = composeRule.onNodeWithTag("outfit_add_$outfitAId").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        val _ = composeRule.onNodeWithTag("outfit_remove_$outfitAId").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()

        val moreNode = composeRule.onNodeWithTag("outfit_more_$outfitAId")
        val _ = moreNode.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        for ((tag, expected) in listOf(
            "outfit_refresh_thumb_$outfitAId" to "refresh",
            "outfit_rename_$outfitAId" to "rename",
            "outfit_delete_$outfitAId" to "delete",
        )) {
            val _ = moreNode.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(expected, invoked.last())
        }
        assertEquals(listOf("wear", "add", "remove", "refresh", "rename", "delete"), invoked)
    }

    @Test
    fun dockedLookbookSheetExposesWearAddRemoveAndFindOriginal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleInventory())
        host.pendingInventoryReveal.value?.let { host.consumeInventoryReveal(it.requestId) }
        host.pendingTabNavigation.value?.let { host.consumeTabNavigation(it.first) }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitLookbookSheet(
                            host = host,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("lookbook_outfit_wear_$outfitAId").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("lookbook_outfit_add_$outfitAId").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("lookbook_outfit_remove_$outfitAId").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

            // Expand outfit A and invoke Find Original from the item overflow menu.
            val _ = composeRule.onNodeWithTag("lookbook_outfit_expand_$outfitAId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lookbook_outfit_item_overflow_$jacketLinkId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lookbook_outfit_item_find_original_$jacketLinkId").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val reveal = host.pendingInventoryReveal.value
            assertNotNull("Find Original must queue a pending inventory reveal", reveal)
            assertEquals(jacketLinkId, reveal?.itemId)
            assertEquals("INVENTORY", host.pendingTabNavigation.value?.second)
        } finally {
            host.pendingInventoryReveal.value?.let { host.consumeInventoryReveal(it.requestId) }
            host.pendingTabNavigation.value?.let { host.consumeTabNavigation(it.first) }
        }
    }

    @Test
    fun inventoryFolderActionBarUsesWearAddRemoveLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.pendingInventoryReveal.value?.let { host.consumeInventoryReveal(it.requestId) }
        host.pendingTabNavigation.value?.let { host.consumeTabNavigation(it.first) }
        setSessionInventory(host.session, sampleInventory())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("My Outfits").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Cyber Streetwear").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_wear_current_folder")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Wear (1), Cyber Streetwear")
        val _ = composeRule.onNodeWithTag("inventory_add_current_folder")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Add (1), Cyber Streetwear")
        val _ = composeRule.onNodeWithTag("inventory_remove_current_folder")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Remove from Current Outfit, Cyber Streetwear")
        composeRule.onNodeWithText("Replace (1)", useUnmergedTree = true).assertDoesNotExist()
    }
}
