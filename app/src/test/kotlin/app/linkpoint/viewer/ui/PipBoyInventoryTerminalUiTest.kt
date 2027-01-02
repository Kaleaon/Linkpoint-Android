package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlin.math.abs
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoyInventoryTerminalUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val outfitsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000110")
    private val inboxFolderId = UUID.fromString("00000000-0000-4000-8000-000000000111")

    private val jacketItem = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000001"),
        parentId = outfitsFolderId,
        name = "Vault Jumpsuit",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "Standard issue Vault 101 jumpsuit",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
    )
    private val rifleObject = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000002"),
        parentId = outfitsFolderId,
        name = "Laser Pistol",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Sidearm attachment",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
    )
    private val landmarkItem = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000003"),
        parentId = outfitsFolderId,
        name = "Megaton Plaza",
        assetType = InventoryActionLogic.ASSET_LANDMARK,
        invType = 3,
        description = "Town square landing point",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )
    private val inboxGift = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000004"),
        parentId = inboxFolderId,
        name = "Nuka Cola Bottle",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            outfitsFolderId to InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1),
            inboxFolderId to InventoryFolder(inboxFolderId, rootId, "Received Items", 50, 1),
        ),
        items = linkedMapOf(
            outfitsFolderId to listOf(jacketItem, rifleObject, landmarkItem),
            inboxFolderId to listOf(inboxGift),
        ),
        loaded = setOf(rootId, outfitsFolderId, inboxFolderId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnected(session: ViewerSession, connected: Boolean) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        field.set(session, selfId)
    }

    @Test
    fun shouldSuppressTopAndDockBottomSubViewBarForPipBoy() {
        // Compact Pip-Boy suppresses top sub-view bar for all live shell screens and docks bottom bar for non-inventory.
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = false))
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = false))
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, null, useStartRail = false))
        assertTrue(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = false))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = false))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, null, useStartRail = false))
        assertTrue(shouldDockInventoryThumbTabsAtBottom(useStartRail = false, inSplitPane = false))

        // Start-rail and split-cockpit Pip-Boy keep pane-local top bars for non-inventory screens while suppressing Inventory.
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = true))
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = true))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = true))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = true, inSplitPane = false))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = false, inSplitPane = true))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = false, inSplitPane = false, showInlineTabs = true))

        // Non-Pip-Boy themes never suppress top bars or dock bottom bars.
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.BOTTOM_DOCK, ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = false))
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.LCARS_SPLIT_FRAME, ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = false))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.BOTTOM_DOCK, ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = false))
    }

    @Test
    fun compactPipBoyTerminalRendersCommandBarThumbTabsInvertedFocusAndCollapsibleInspector() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Single-row terminal command header is visible; search and filters are collapsed initially.
        composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_utility_row").assertDoesNotExist()

        // Thumb-zone sub-tabs render with live inbox badge and >= 48dp targets.
        composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tab_all").assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_tab_recent").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_tab_worn").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_tab_inbox").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_tab_inbox_badge", useUnmergedTree = true).assertIsDisplayed()

        // Toggling [FIND] and [FILTER] cleanly reveals search input and filter chips.
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_utility_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_utility_row").assertDoesNotExist()

        // Navigate into folder and tap clothing item -> inverted focus + bottom telemetry dock, no modal sheet.
        composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Vault Jumpsuit").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_action_bottom_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inverted_row").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_cursor", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_type").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_state").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_perms").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_path").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_desc").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_action_wear")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_pipboy_action_more")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Tapping object exposes ATTACH; tapping landmark exposes TELEPORT.
        composeRule.onNodeWithText("Laser Pistol").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_attach").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Megaton Plaza").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_teleport").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Collapsing bottom dock hides telemetry fields, re-expanding restores them.
        composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_fields").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_fields").assertIsDisplayed()

        // Tapping MORE opens InventoryActionBottomSheet.
        composeRule.onNodeWithTag("inventory_pipboy_action_more").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_action_bottom_sheet").assertIsDisplayed()
    }

    @Test
    fun widePipBoyTerminalRendersSideBySideInspectorPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                Box(Modifier.requiredSize(800.dp, 600.dp)) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()
        val listBounds = composeRule.onNodeWithTag("inventory_content_list").getBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").getBoundsInRoot()
        assertTrue(
            "Expected wide inspector pane (${inspectorBounds.left}) to be placed to the right of list (${listBounds.right})",
            inspectorBounds.left >= listBounds.right - 2.dp,
        )
    }

    @Test
    fun nonPipBoyLayoutPreservesOriginalInventoryScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_utility_row").assertIsDisplayed()
    }

    @Test
    fun wornTabHidesTrashDemosChipWhileShowingWornDemoItemsInExpandedLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-00000000010e")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val wornDemoShirt = jacketItem.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000091"),
            name = "Vault Jumpsuit [DEMO]",
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000092"),
            parentId = cofId,
            name = "Vault Jumpsuit [DEMO]",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "",
            assetId = wornDemoShirt.id,
        )
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = base.items + mapOf(
                outfitsFolderId to listOf(wornDemoShirt),
                cofId to listOf(cofLink),
            ),
            loaded = base.loaded + setOf(trashId, cofId),
        )
        setSessionInventory(host.session, state)
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "worn")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_demo_filter_chip").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Vault Jumpsuit [DEMO]").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_demo_trash_action").assertDoesNotExist()
    }

    @Test
    fun wornTabHidesTrashDemosChipInCompactPipBoyLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-00000000010e")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val wornDemoShirt = jacketItem.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000093"),
            name = "PipBoy Worn [DEMO]",
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000094"),
            parentId = cofId,
            name = "PipBoy Worn [DEMO]",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "",
            assetId = wornDemoShirt.id,
        )
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = base.items + mapOf(
                outfitsFolderId to listOf(wornDemoShirt),
                cofId to listOf(cofLink),
            ),
            loaded = base.loaded + setOf(trashId, cofId),
        )
        setSessionInventory(host.session, state)
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "worn")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_demo_filter_chip").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("PipBoy Worn [DEMO]").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_demo_trash_action").assertDoesNotExist()
    }

    @Test
    fun myInventoryDemoTrashDialogShowsSkippedWornCount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-00000000010e")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val wornDemoShirt = jacketItem.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000095"),
            name = "Worn Shirt [DEMO]",
        )
        val unwornDemoBoots = rifleObject.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000096"),
            name = "Unworn Boots [DEMO]",
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000097"),
            parentId = cofId,
            name = "Worn Shirt [DEMO]",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "",
            assetId = wornDemoShirt.id,
        )
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = base.items + mapOf(
                outfitsFolderId to listOf(wornDemoShirt, unwornDemoBoots),
                cofId to listOf(cofLink),
            ),
            loaded = base.loaded + setOf(trashId, cofId),
        )
        setSessionInventory(host.session, state)
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_demo_filter_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_demo_trash_action").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_demo_trash_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_demo_trash_skipped_worn").assertIsDisplayed()
    }

    @Test
    fun pipBoyInventoryShowsTrashBannerWithLiveCountAndGuardsEmptyState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000114")
        val trashedItem = jacketItem.copy(
            id = UUID.fromString("20000000-0000-4000-8000-000000000099"),
            parentId = trashId,
            name = "Discarded Vault Suit",
        )
        val base = sampleState()
        val withTrash = base.copy(
            folders = base.folders + (trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1)),
            items = base.items + (trashId to listOf(trashedItem)),
            loaded = base.loaded + trashId,
        )
        setSessionInventory(host.session, withTrash)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Open Trash folder in Pip-Boy view.
        composeRule.onNodeWithText("Trash").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_trash_status_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_trash_count_label")
            .assertIsDisplayed()
            .assertTextEquals("1 item in Trash")
        composeRule.onNodeWithTag("inventory_empty_trash")
            .assertIsDisplayed()
            .assertIsEnabled()

        // Emptying Trash disables the danger button and switches label to "Trash is empty".
        setSessionInventory(host.session, withTrash.copy(items = withTrash.items - trashId))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_trash_count_label")
            .assertIsDisplayed()
            .assertTextEquals("Trash is empty")
        composeRule.onNodeWithTag("inventory_empty_trash")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun shouldUseTwoRowPipBoyCommandBarHonorsWidthAndFontScaleThresholds() {
        assertTrue(shouldUseTwoRowPipBoyCommandBar(maxWidth = 360.dp, fontScale = 1.0f))
        assertTrue(shouldUseTwoRowPipBoyCommandBar(maxWidth = 480.dp, fontScale = 1.0f))
        assertTrue(shouldUseTwoRowPipBoyCommandBar(maxWidth = 540.dp, fontScale = 1.0f))
        assertTrue(shouldUseTwoRowPipBoyCommandBar(maxWidth = 600.dp, fontScale = 1.0f))
        assertTrue(shouldUseTwoRowPipBoyCommandBar(maxWidth = 679.dp, fontScale = 1.0f))
        assertFalse(shouldUseTwoRowPipBoyCommandBar(maxWidth = 680.dp, fontScale = 1.0f))
        assertFalse(shouldUseTwoRowPipBoyCommandBar(maxWidth = 680.dp, fontScale = 1.34f))
        assertTrue(shouldUseTwoRowPipBoyCommandBar(maxWidth = 680.dp, fontScale = 1.35f))
        assertFalse(shouldUseTwoRowPipBoyCommandBar(maxWidth = 800.dp, fontScale = 1.0f))
        assertTrue(shouldUseTwoRowPipBoyCommandBar(maxWidth = 800.dp, fontScale = 1.5f))
        assertTrue(shouldUseTwoRowPipBoyCommandBar(maxWidth = 800.dp, fontScale = 2.0f))
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun medium480dpSubfolderCommandBarUsesTwoRowsWithoutOverflow() {
        assertTwoRowSubfolderCommandBarAtWidth(paneWidthDp = 480)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun medium540dpSubfolderCommandBarUsesTwoRowsWithoutOverflow() {
        assertTwoRowSubfolderCommandBarAtWidth(paneWidthDp = 540)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun medium600dpSubfolderCommandBarUsesTwoRowsWithoutOverflow() {
        assertTwoRowSubfolderCommandBarAtWidth(paneWidthDp = 600)
    }

    @Test
    fun topDockedPipBoyThumbTabsRecordBackAndForwardHistory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryNavigation.reset()
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(LocalInSplitCockpitPane provides true) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(411.dp, 891.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate into Gear Locker subfolder, then switch tab via top-docked PipBoyInventoryThumbTabs.
        composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(outfitsFolderId), host.inventoryNavigation.allPath.value)

        composeRule.onNodeWithTag("inventory_tab_recent").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("recent", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
        assertTrue(
            "Expected top-docked tab switch to record Back history",
            host.inventoryNavigation.history.value.canGoBack,
        )

        // Back restores the nested Gear Locker folder on the All tab.
        composeRule.onNodeWithTag("inventory_nav_back").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
        assertEquals(listOf(outfitsFolderId), host.inventoryNavigation.allPath.value)
        assertTrue(
            "Expected Forward history to be available after Back",
            host.inventoryNavigation.history.value.canGoForward,
        )

        // Forward returns to the Recent tab.
        composeRule.onNodeWithTag("inventory_nav_forward").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("recent", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
    }

    @Test
    fun pipBoyThumbTabsHideAndRedirectMarketplaceOnOpenSimAndLocalWithoutHistoryPollution() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalProfile = host.session.gridCapabilityProfile.value
        val originalSelection = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY] ?: "all"
        try {
            host.inventoryNavigation.reset()
            setSessionInventory(host.session, sampleState())
            setSessionGridCapabilityProfile(
                host.session,
                GridCapabilityProfile(platform = GridPlatform.SECOND_LIFE),
            )
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "marketplace")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(411.dp, 891.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Second Life keeps Marketplace tab visible and selected.
            composeRule.onNodeWithTag("inventory_tab_marketplace")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsSelected()

            // Switching to OpenSim hides Marketplace and redirects to "all" without recording history.
            composeRule.runOnUiThread {
                setSessionGridCapabilityProfile(
                    host.session,
                    GridCapabilityProfile(platform = GridPlatform.OPENSIM),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_tab_marketplace").assertDoesNotExist()
            assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
            assertFalse(
                "Redirecting from hidden Marketplace on OpenSim must not pollute Back history",
                host.inventoryNavigation.history.value.canGoBack,
            )
            composeRule.onNodeWithTag("inventory_tab_all")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsSelected()

            // Local grid also hides Marketplace and redirects without polluting Back history.
            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "marketplace")
                setSessionGridCapabilityProfile(
                    host.session,
                    GridCapabilityProfile(platform = GridPlatform.LOCAL),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_tab_marketplace").assertDoesNotExist()
            assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
            assertFalse(
                "Redirecting from hidden Marketplace on Local grid must not pollute Back history",
                host.inventoryNavigation.history.value.canGoBack,
            )
            composeRule.onNodeWithTag("inventory_tab_all")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsSelected()
        } finally {
            setSessionGridCapabilityProfile(host.session, originalProfile)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, originalSelection)
            host.inventoryNavigation.reset()
        }
    }

    @Test
    fun narrow360dpSubfolderCommandBarAt1xFontScaleKeepsBreadcrumbReadableAndOverflowVisible() {
        assertNarrowSubfolderCommandBarAtFontScale(fontScale = 1.0f)
    }

    @Test
    fun narrow360dpSubfolderCommandBarAt1_5xFontScaleKeepsBreadcrumbReadableAndOverflowVisible() {
        assertNarrowSubfolderCommandBarAtFontScale(fontScale = 1.5f)
    }

    @Test
    fun narrow360dpSubfolderCommandBarAt2xFontScaleKeepsBreadcrumbReadableAndOverflowVisible() {
        assertNarrowSubfolderCommandBarAtFontScale(fontScale = 2.0f)
    }

    @Test
    @Config(qualifiers = "+fr")
    fun narrow360dpSubfolderCommandBarInFrenchKeepsBreadcrumbReadableAndOverflowVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(360.dp, 800.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()

        // Activate a filter so the French active filter label [FILTRE(1)] renders.
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_demo_filter_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("CHERCHER", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("FILTRE(1)", useUnmergedTree = true).performScrollTo().assertIsDisplayed()

        val breadcrumbBounds = composeRule.onNodeWithTag("inventory_pipboy_breadcrumb")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected readable breadcrumb width >= 200.dp in French 360dp subfolder, was ${breadcrumbBounds.width}",
            breadcrumbBounds.width >= 200.dp,
        )

        val overflowBounds = composeRule.onNodeWithTag("inventory_folder_actions_menu")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        assertTrue(
            "Expected overflow button right bound (${overflowBounds.right}) to stay within 360.dp",
            overflowBounds.right <= 361.dp,
        )
        assertTrue(
            "Expected overflow button (${overflowBounds.top}) to sit below breadcrumb (${breadcrumbBounds.bottom})",
            overflowBounds.top >= breadcrumbBounds.bottom - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun wide800dpCommandBarStaysSingleRowAndPreservesStateAcrossFontScaleSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(800.dp, 600.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()

        // Wide 800dp at 1.0x uses single-row layout without the Row 2 scroll container.
        composeRule.onNodeWithTag("inventory_pipboy_command_actions").assertDoesNotExist()
        val breadcrumbBounds = composeRule.onNodeWithTag("inventory_pipboy_breadcrumb")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val findBounds = composeRule.onNodeWithTag("inventory_pipboy_find_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        val overflowBounds = composeRule.onNodeWithTag("inventory_folder_actions_menu")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()

        val breadcrumbCenterY = (breadcrumbBounds.top.value + breadcrumbBounds.bottom.value) / 2f
        val overflowCenterY = (overflowBounds.top.value + overflowBounds.bottom.value) / 2f
        assertTrue(
            "Expected single-row wide header with breadcrumb ($breadcrumbCenterY) aligned to overflow ($overflowCenterY)",
            abs(breadcrumbCenterY - overflowCenterY) <= 12f,
        )
        assertTrue(
            "Expected [FIND] (${findBounds.left}) to sit to the right of breadcrumb (${breadcrumbBounds.right})",
            findBounds.left >= breadcrumbBounds.right - 2.dp,
        )

        // Expand search, then increase fontScale to 1.5x -> switches to two rows while keeping search open.
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()

        activeFontScale = 1.5f
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_command_actions").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
        val twoRowBreadcrumb = composeRule.onNodeWithTag("inventory_pipboy_breadcrumb").getBoundsInRoot()
        val twoRowOverflow = composeRule.onNodeWithTag("inventory_folder_actions_menu").getBoundsInRoot()
        assertTrue(
            "Expected two-row layout at 1.5x font scale with overflow (${twoRowOverflow.top}) below breadcrumb (${twoRowBreadcrumb.bottom})",
            twoRowOverflow.top >= twoRowBreadcrumb.bottom - 1.dp,
        )
    }

    private fun assertTwoRowSubfolderCommandBarAtWidth(paneWidthDp: Int) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryNavigation.reset()
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(paneWidthDp.dp, 800.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Enter subfolder so canNavigateBack = true and breadcrumb displays the full path.
        composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_command_actions").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_back")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val breadcrumbBounds = composeRule.onNodeWithTag("inventory_pipboy_breadcrumb")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected readable breadcrumb width >= 200.dp on ${paneWidthDp}dp pane, was ${breadcrumbBounds.width}",
            breadcrumbBounds.width >= 200.dp,
        )

        val overflowBounds = composeRule.onNodeWithTag("inventory_folder_actions_menu")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        assertTrue(
            "Expected overflow button right bound (${overflowBounds.right}) to stay within $paneWidthDp.dp",
            overflowBounds.right <= (paneWidthDp + 1).dp,
        )
        assertTrue(
            "Expected overflow button (${overflowBounds.top}) to sit below breadcrumb (${breadcrumbBounds.bottom}) on ${paneWidthDp}dp pane",
            overflowBounds.top >= breadcrumbBounds.bottom - 1.dp,
        )
    }

    private fun setSessionGridCapabilityProfile(
        session: ViewerSession,
        profile: GridCapabilityProfile,
    ) {
        val field = ViewerSession::class.java.getDeclaredField("_gridCapabilityProfile")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<GridCapabilityProfile>
        flow.value = profile
    }

    private fun assertNarrowSubfolderCommandBarAtFontScale(fontScale: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(360.dp, 800.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Enter subfolder so canNavigateBack = true and breadcrumb displays the full path.
        composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()

        // Activate a filter so the [FILTER(1)] active count label renders.
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_demo_filter_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_command_actions").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_back")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val breadcrumbBounds = composeRule.onNodeWithTag("inventory_pipboy_breadcrumb")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected readable breadcrumb width >= 200.dp at ${fontScale}x on 360dp phone, was ${breadcrumbBounds.width}",
            breadcrumbBounds.width >= 200.dp,
        )

        val findBounds = composeRule.onNodeWithTag("inventory_pipboy_find_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        composeRule.onNodeWithTag("inventory_sort_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val overflowBounds = composeRule.onNodeWithTag("inventory_folder_actions_menu")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()

        assertTrue(
            "Expected Row 2 [FIND] (${findBounds.top}) below Row 1 breadcrumb (${breadcrumbBounds.bottom}) at ${fontScale}x",
            findBounds.top >= breadcrumbBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected Row 2 overflow (${overflowBounds.top}) below Row 1 breadcrumb (${breadcrumbBounds.bottom}) at ${fontScale}x",
            overflowBounds.top >= breadcrumbBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected overflow button right bound (${overflowBounds.right}) within 360.dp at ${fontScale}x",
            overflowBounds.right <= 361.dp,
        )

        // Overflow menu opens cleanly from its fixed trailing anchor outside horizontalScroll.
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_layout_mode_toggle").assertIsDisplayed()
    }

    @Test
    fun computePipBoyCompactInspectorBudgetEnforcesMinListHeightAndScalesCap() {
        val tall = computePipBoyCompactInspectorBudget(780.dp)
        assertTrue("Tall phone should allow expanding inspector", tall.canExpand)
        assertTrue("Tall phone should preserve 180.dp fields cap", tall.maxFieldsHeight == 180.dp)

        val mediumShort = computePipBoyCompactInspectorBudget(340.dp)
        assertTrue("Medium-short viewport should allow expanding inspector with scaled cap", mediumShort.canExpand)
        assertTrue(
            "Medium-short viewport should reserve >= 120.dp for list (maxDockHeight=${mediumShort.maxDockHeight})",
            340.dp - mediumShort.maxDockHeight >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )
        assertTrue(
            "Medium-short fields cap (${mediumShort.maxFieldsHeight}) should scale below 180.dp",
            mediumShort.maxFieldsHeight < 180.dp && mediumShort.maxFieldsHeight >= PIPBOY_COMPACT_INSPECTOR_MIN_FIELDS_DP.dp,
        )

        val shortSplit = computePipBoyCompactInspectorBudget(248.dp)
        assertFalse("Short split-screen should auto-collapse inspector when fields cannot fit", shortSplit.canExpand)
        assertTrue(
            "Short split-screen maxDockHeight (${shortSplit.maxDockHeight}) must reserve >= 120.dp for list",
            248.dp - shortSplit.maxDockHeight >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )

        val withBulkBar = computePipBoyCompactInspectorBudget(
            availableHeight = 340.dp,
            reservedSiblingHeight = 96.dp,
        )
        assertFalse(
            "Bulk action bar height must force canExpand=false when fields cannot fit alongside 120.dp list",
            withBulkBar.canExpand,
        )
        assertEquals(124.dp, withBulkBar.maxDockHeight)
        assertTrue(
            "Reserved sibling height must still leave >= 120.dp for list",
            340.dp - 96.dp - withBulkBar.maxDockHeight >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )

        val tallWithBulkBar = computePipBoyCompactInspectorBudget(
            availableHeight = 420.dp,
            reservedSiblingHeight = 80.dp,
        )
        assertTrue("Tall-enough viewport with bulk bar should still allow bounded expansion", tallWithBulkBar.canExpand)
        assertEquals(220.dp, tallWithBulkBar.maxDockHeight)
        assertEquals(108.dp, tallWithBulkBar.maxFieldsHeight)

        val negativeSibling = computePipBoyCompactInspectorBudget(
            availableHeight = 340.dp,
            reservedSiblingHeight = (-24).dp,
        )
        assertEquals(mediumShort, negativeSibling)
    }

    @Test
    fun shortSplitScreenAutoCollapsesCompactInspectorAndPreservesListHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val landmarksFolderId = UUID.fromString("00000000-0000-4000-8000-000000000112")
        val localLandmark = landmarkItem.copy(parentId = landmarksFolderId)
        setSessionInventory(
            host.session,
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
                ),
                items = linkedMapOf(
                    landmarksFolderId to listOf(localLandmark),
                ),
                loaded = setOf(rootId, landmarksFolderId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 360f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(412.dp, 360.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate into folder and tap an item; folding the command bar into the list preserves
        // >= 120.dp list height even while the compact inspector is active on 412x360dp.
        composeRule.onNodeWithText("Landmarks").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Megaton Plaza").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        val listBounds = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp on 412x360dp split-screen, was ${listBounds.height}",
            listBounds.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )
    }

    @Test
    fun mediumShortCompactViewportScalesInspectorAndPreservesListHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val landmarksFolderId = UUID.fromString("00000000-0000-4000-8000-000000000112")
        val localLandmark = landmarkItem.copy(parentId = landmarksFolderId)
        setSessionInventory(
            host.session,
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
                ),
                items = linkedMapOf(
                    landmarksFolderId to listOf(localLandmark),
                ),
                loaded = setOf(rootId, landmarksFolderId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 480f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(412.dp, 480.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Landmarks").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Megaton Plaza").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_inspector_fields").assertIsDisplayed()
        val moreBtn = composeRule.onNodeWithTag("inventory_pipboy_action_more")
            .assertIsDisplayed()
        assertTrue(
            "inventory_pipboy_action_more touch height must be >= 48.dp",
            with(composeRule.density) { moreBtn.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
        )

        val listBounds = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp on 412x480dp viewport, was ${listBounds.height}",
            listBounds.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )
    }

    @Test
    fun compactMultiSelectAutoCollapsesInspectorAndPreservesListHeightOnShortViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val landmarksFolderId = UUID.fromString("00000000-0000-4000-8000-000000000112")
        val localLandmark = landmarkItem.copy(parentId = landmarksFolderId)
        setSessionInventory(
            host.session,
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
                ),
                items = linkedMapOf(
                    landmarksFolderId to listOf(localLandmark),
                ),
                loaded = setOf(rootId, landmarksFolderId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 480f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(412.dp, 480.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate into folder and focus an item so the compact inspector starts expanded.
        composeRule.onNodeWithText("Landmarks").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Megaton Plaza").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_fields").assertIsDisplayed()

        // Enter multi-select via long-click; bulk action bar appears and inspector auto-collapses.
        val _ = composeRule.onNodeWithText("Megaton Plaza").performTouchInput { longClick() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_bulk_action_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_fields").assertDoesNotExist()
        val listBoundsAfterMultiSelect = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp during 412x480dp multi-select, was ${listBoundsAfterMultiSelect.height}",
            listBoundsAfterMultiSelect.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )

        // Attempting to manually re-expand the inspector must still preserve >= 120.dp for the list.
        composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").performClick()
        composeRule.waitForIdle()
        val listBoundsAfterManualToggle = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp after manual inspector toggle in multi-select, was ${listBoundsAfterManualToggle.height}",
            listBoundsAfterManualToggle.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )
    }

    @Test
    fun landscapePhoneAndTallTabletKeepSideBySidePipBoyInspectorAndUsableListHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var widthDp by mutableStateOf(915.dp)
        var heightDp by mutableStateOf(412.dp)
        var layoutClass by mutableStateOf(classifyWindowLayout(915f, 412f, WindowPostureState.FLAT))

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides layoutClass,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(widthDp, heightDp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Compact-height landscape phone (915dp x 412dp) stays single-column while preserving usable list height.
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()
        val landscapeListBounds = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp on 915x412dp, was ${landscapeListBounds.height}",
            landscapeListBounds.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )

        // Tall tablet (915dp x 700dp)
        composeRule.runOnUiThread {
            widthDp = 915.dp
            heightDp = 700.dp
            layoutClass = classifyWindowLayout(915f, 700f, WindowPostureState.FLAT)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()
        val tabletListBounds = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp on 915x700dp, was ${tabletListBounds.height}",
            tabletListBounds.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )
    }

    @Test
    fun inspectorDisablesRemoveAndShowsNoticeForWornMandatoryBodyPart() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val shapeItem = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000010"),
            parentId = outfitsFolderId,
            name = "Vault Dweller Shape",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            description = "Default avatar shape",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000010"),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
            flags = 0,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1),
            ),
            items = linkedMapOf(outfitsFolderId to listOf(shapeItem)),
            loaded = setOf(rootId, outfitsFolderId),
        )
        val wornShape = WornWearable(
            wearableType = WearableType.SHAPE,
            itemId = shapeItem.id,
            assetId = shapeItem.assetId!!,
        )
        val expectedNotice = app.getString(FeatureInventoryR.string.social_info_required_body_part_cannot_be)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryInspectorPane(
                    target = InventoryTarget.Item(shapeItem),
                    inv = inv,
                    host = host,
                    wornWearables = mapOf(WearableType.SHAPE to listOf(wornShape)),
                    wornAttachmentIds = emptySet(),
                    isConnected = true,
                    isOutfitSwapBusy = false,
                    mutationBusy = false,
                    isWidePane = true,
                    expanded = true,
                    onToggleExpanded = {},
                    onOpenFolder = {},
                    onOpenItem = {},
                    onTeleportLandmark = {},
                    onAttachPicker = {},
                    onWearFolderOutfit = { _, _ -> },
                    onRemoveFolderOutfit = {},
                    onOpenMoreSheet = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_action_remove")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedNotice))
        composeRule.onNodeWithTag("inventory_pipboy_mandatory_body_part_notice")
            .assertIsDisplayed()
        composeRule.onNodeWithText(expectedNotice).assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_action_more")
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun inspectorEnablesRemoveWithoutMandatoryNoticeForWornNonMandatoryWearable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wornJacket = WornWearable(
            wearableType = WearableType.JACKET,
            itemId = jacketItem.id,
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000011"),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryInspectorPane(
                    target = InventoryTarget.Item(jacketItem),
                    inv = sampleState(),
                    host = host,
                    wornWearables = mapOf(WearableType.JACKET to listOf(wornJacket)),
                    wornAttachmentIds = emptySet(),
                    isConnected = true,
                    isOutfitSwapBusy = false,
                    mutationBusy = false,
                    isWidePane = true,
                    expanded = true,
                    onToggleExpanded = {},
                    onOpenFolder = {},
                    onOpenItem = {},
                    onTeleportLandmark = {},
                    onAttachPicker = {},
                    onWearFolderOutfit = { _, _ -> },
                    onRemoveFolderOutfit = {},
                    onOpenMoreSheet = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_action_remove")
            .assertIsDisplayed()
            .assertIsEnabled()
        composeRule.onNodeWithTag("inventory_pipboy_mandatory_body_part_notice")
            .assertDoesNotExist()
    }

    @Test
    fun inspectorHidesTeleportForTrashedLandmarkAndLinkToTrashedLandmarkWhileKeepingMore() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000199")
        val trashedLandmark = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000020"),
            parentId = trashFolderId,
            name = "Discarded Vault",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = 3,
            description = "Old landmark in trash",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000020"),
            ownerMask = InventoryItem.PERM_COPY,
        )
        val linkToTrashedLandmark = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000021"),
            parentId = outfitsFolderId,
            name = "Discarded Vault Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 3,
            description = "",
            assetId = trashedLandmark.id,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1),
                trashFolderId to InventoryFolder(
                    trashFolderId,
                    rootId,
                    "Trash",
                    InventoryActionLogic.FOLDER_TYPE_TRASH,
                    1,
                ),
            ),
            items = linkedMapOf(
                outfitsFolderId to listOf(landmarkItem, linkToTrashedLandmark),
                trashFolderId to listOf(trashedLandmark),
            ),
            loaded = setOf(rootId, outfitsFolderId, trashFolderId),
        )
        var targetItem: InventoryItem = trashedLandmark
        var teleportedItem: InventoryItem? = null
        var moreClicks = 0
        val currentTarget = androidx.compose.runtime.mutableStateOf<InventoryTarget>(InventoryTarget.Item(targetItem))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryInspectorPane(
                    target = currentTarget.value,
                    inv = inv,
                    host = host,
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    isConnected = true,
                    isOutfitSwapBusy = false,
                    mutationBusy = false,
                    isWidePane = true,
                    expanded = true,
                    onToggleExpanded = {},
                    onOpenFolder = {},
                    onOpenItem = {},
                    onTeleportLandmark = { teleportedItem = it },
                    onAttachPicker = {},
                    onWearFolderOutfit = { _, _ -> },
                    onRemoveFolderOutfit = {},
                    onOpenMoreSheet = { moreClicks++ },
                    onOutfitNotice = {},
                    onOutfitError = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Direct trashed landmark hides TELEPORT and preserves MORE.
        composeRule.onNodeWithTag("inventory_pipboy_action_teleport").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_action_more")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, moreClicks)

        // Link targeting a trashed landmark also hides TELEPORT and preserves MORE.
        composeRule.runOnIdle {
            targetItem = linkToTrashedLandmark
            currentTarget.value = InventoryTarget.Item(targetItem)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_teleport").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_action_more").assertIsDisplayed().assertIsEnabled()

        // Non-trashed landmark still exposes TELEPORT and invokes callback.
        composeRule.runOnIdle {
            targetItem = landmarkItem
            currentTarget.value = InventoryTarget.Item(targetItem)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_teleport")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(landmarkItem, teleportedItem)
    }

    @Test
    fun inspectorHidesOpenForTrashedDocumentsAndFolderLinksWhileKeepingMore() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000199")
        val trashedSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000198")
        val activeNotecard = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000030"),
            parentId = outfitsFolderId,
            name = "Field Manual",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "Active notecard",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000030"),
            ownerMask = InventoryItem.PERM_COPY,
        )
        val trashedNotecard = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000031"),
            parentId = trashFolderId,
            name = "Shredded Note",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "Trashed notecard",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000031"),
            ownerMask = InventoryItem.PERM_COPY,
        )
        val linkToTrashedNotecard = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000032"),
            parentId = outfitsFolderId,
            name = "Shredded Note Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 7,
            description = "",
            assetId = trashedNotecard.id,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val trashedFolderLink = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000033"),
            parentId = trashFolderId,
            name = "Trashed Folder Shortcut",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 25,
            description = "",
            assetId = trashedSubfolderId,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1),
                trashFolderId to InventoryFolder(
                    trashFolderId,
                    rootId,
                    "Trash",
                    InventoryActionLogic.FOLDER_TYPE_TRASH,
                    1,
                ),
                trashedSubfolderId to InventoryFolder(trashedSubfolderId, trashFolderId, "Old Outfit", -1, 1),
            ),
            items = linkedMapOf(
                outfitsFolderId to listOf(activeNotecard, linkToTrashedNotecard),
                trashFolderId to listOf(trashedNotecard, trashedFolderLink),
            ),
            loaded = setOf(rootId, outfitsFolderId, trashFolderId, trashedSubfolderId),
        )
        var openedItem: InventoryItem? = null
        val currentTarget = androidx.compose.runtime.mutableStateOf<InventoryTarget>(InventoryTarget.Item(trashedNotecard))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryInspectorPane(
                    target = currentTarget.value,
                    inv = inv,
                    host = host,
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    isConnected = true,
                    isOutfitSwapBusy = false,
                    mutationBusy = false,
                    isWidePane = true,
                    expanded = true,
                    onToggleExpanded = {},
                    onOpenFolder = {},
                    onOpenItem = { openedItem = it },
                    onTeleportLandmark = {},
                    onAttachPicker = {},
                    onWearFolderOutfit = { _, _ -> },
                    onRemoveFolderOutfit = {},
                    onOpenMoreSheet = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Trashed notecard hides OPEN and keeps MORE.
        composeRule.onNodeWithTag("inventory_pipboy_action_open").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_action_more").assertIsDisplayed().assertIsEnabled()

        // Link targeting a trashed notecard hides OPEN and keeps MORE.
        composeRule.runOnIdle {
            currentTarget.value = InventoryTarget.Item(linkToTrashedNotecard)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_open").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_action_more").assertIsDisplayed().assertIsEnabled()

        // Trashed folder link hides OPEN and keeps MORE.
        composeRule.runOnIdle {
            currentTarget.value = InventoryTarget.Item(trashedFolderLink)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_open").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_action_more").assertIsDisplayed().assertIsEnabled()

        // Non-trashed notecard still shows OPEN and invokes callback.
        composeRule.runOnIdle {
            currentTarget.value = InventoryTarget.Item(activeNotecard)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_action_open")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(activeNotecard, openedItem)
    }

    @Test
    fun openingInboxDemoFolderFromPipBoyInspectorClearsDemosOnlyFilterAndEntersBrowseMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val demoFolderId = UUID.fromString("00000000-0000-4000-8000-000000000199")
        val demoFolder = InventoryFolder(demoFolderId, inboxFolderId, "Demo Armor Pack", -1, 1)
        val nonDemoChildItem = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000199"),
            parentId = demoFolderId,
            name = "T-51b Helmet",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Power armor helmet",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1),
                inboxFolderId to InventoryFolder(inboxFolderId, rootId, "Received Items", 50, 1),
                demoFolderId to demoFolder,
            ),
            items = linkedMapOf(
                demoFolderId to listOf(nonDemoChildItem),
            ),
            loaded = setOf(rootId, outfitsFolderId, inboxFolderId, demoFolderId),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "inbox")

        val uiState = InventoryUiState(
            initialLayoutMode = InventoryLayoutMode.LIST,
            onPersistLayoutMode = {},
            initialRecentsStripCollapsed = false,
            onPersistRecentsStripCollapsed = {},
            getLastFailedRefreshFolderId = { null },
            setLastFailedRefreshFolderId = {},
            getNotecardEditorMode = { null },
            setNotecardEditorMode = {},
            getLinkManagerRequest = { null },
            setLinkManagerRequest = {},
        ).apply {
            focusedTarget = InventoryTarget.Folder(demoFolder)
        }
        val filterState = InventoryFilterState(tab = InventoryTab.INBOX, demosOnly = true)
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = listOf(demoFolder),
            items = emptyList(),
            isRecentView = false,
            unloadedFolderCount = 0,
        )
        var clearSearchAndFiltersCalls = 0
        val filterQueryChanges = mutableListOf<String>()
        var updatedPath: List<UUID>? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryTerminalBody(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    enableCrossPaneDrag = false,
                    inv = inv,
                    crawlProgress = InventoryCrawlProgress(),
                    activeOutfitOperationFolderId = null,
                    isOutfitSwapBusy = false,
                    isOutfitMutationBusy = false,
                    isConnected = true,
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    listState = rememberLazyListState(),
                    gridState = rememberLazyGridState(),
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    path = listOf(rootId),
                    libraryPath = emptyList(),
                    onPathChange = { updatedPath = it },
                    onLibraryPathChange = {},
                    filterQuery = "",
                    onFilterQueryChange = { filterQueryChanges.add(it) },
                    nowEpochSec = 0L,
                    isLibraryTab = false,
                    filterState = filterState,
                    hasActiveSearch = true,
                    libraryRoot = null,
                    activePath = listOf(rootId),
                    libraryMissing = false,
                    current = inboxFolderId,
                    currentFolder = inv.folders[inboxFolderId],
                    visible = visible,
                    tabContext = InventoryActionLogic.resolveTabFolderContext(
                        state = inv,
                        tab = InventoryTab.INBOX,
                        allTabFolderId = inboxFolderId,
                        visible = visible,
                    ),
                    folders = listOf(demoFolder),
                    items = emptyList(),
                    totalCount = 1,
                    indexedCount = 1,
                    isLoaded = true,
                    inventoryClipboard = emptyList(),
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    activeSubView = "inbox",
                    clearActiveSelection = {},
                    clearSearchAndFilters = { clearSearchAndFiltersCalls++ },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    onClearClipboard = {},
                    triggerManualRefresh = {},
                    onRetryInventoryLoad = {},
                    triggerUnloadedFoldersRefresh = {},
                    runBulkOperation = { _, _, _ -> },
                    handlePrimaryItemTap = {},
                    showOutfitNotice = {},
                    showOutfitError = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Open the focused demo folder via the Pip-Boy inspector OPEN action (openFolderFromTerminal).
        composeRule.onNodeWithTag("inventory_pipboy_action_open")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
        assertEquals(inv.navigationPathTo(demoFolderId), updatedPath)
        assertEquals(1, clearSearchAndFiltersCalls)
        assertTrue(
            "Expected clearSearchAndFilters() instead of partial onFilterQueryChange(\"\")",
            filterQueryChanges.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun widePipBoyCommandBarExposesProtectedFoldersAndMultiWindowControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var openNewWindowCalls = 0
        var closeAllWindowsCalls = 0
        val hostContext = InventoryHostContext(
            canOpenNewWindow = true,
            hasMultipleWindows = true,
            onOpenNewWindow = { openNewWindowCalls++ },
            onCloseAllWindows = { closeAllWindowsCalls++ },
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                CompositionLocalProvider(LocalInventoryHostContext provides hostContext) {
                    Box(Modifier.requiredSize(800.dp, 640.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Wide single-row command bar exposes the Protected Folders toolbar button with >= 48dp touch target.
        composeRule.onNodeWithTag("inventory_protected_folders_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("protected_folders_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("protected_folders_close").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("protected_folders_sheet").assertDoesNotExist()

        // Overflow menu exposes Protected Folders and multi-window actions and invokes their callbacks.
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_menu_protected_folders").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("inventory_menu_new_window")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, openNewWindowCalls)

        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_menu_close_all_windows")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, closeAllWindowsCalls)

        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_menu_protected_folders").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("protected_folders_sheet").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPipBoyCommandBarHidesProtectedToolbarButtonAndGatesMultiWindowMenuStates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val hostContext = InventoryHostContext(
            canOpenNewWindow = false,
            hasMultipleWindows = false,
            onOpenNewWindow = {},
            onCloseAllWindows = {},
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                CompositionLocalProvider(LocalInventoryHostContext provides hostContext) {
                    Box(Modifier.requiredSize(360.dp, 640.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Compact two-row command bar stays free of the extra toolbar button.
        composeRule.onNodeWithTag("inventory_protected_folders_button").assertDoesNotExist()

        // Overflow menu still exposes Protected Folders and reflects disabled multi-window states.
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_menu_new_window").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_menu_close_all_windows").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_menu_protected_folders")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("protected_folders_sheet").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun pipBoyFolderRowsAndInspectorSurfaceProtectedLockAndOpenSimSuitcaseStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalProfile = host.session.gridCapabilityProfile.value
        val suitcaseFolderId = UUID.fromString("00000000-0000-4000-8000-000000000198")
        val suitcaseFolder = InventoryFolder(suitcaseFolderId, rootId, "My Suitcase", 100, 1)
        val protectedFolder = InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to protectedFolder,
                suitcaseFolderId to suitcaseFolder,
                inboxFolderId to InventoryFolder(inboxFolderId, rootId, "Received Items", 50, 1),
            ),
            items = linkedMapOf(
                outfitsFolderId to listOf(jacketItem),
            ),
            loaded = setOf(rootId, outfitsFolderId, suitcaseFolderId, inboxFolderId),
            userProtectedFolderIds = setOf(outfitsFolderId),
        )
        try {
            setSessionGridCapabilityProfile(
                host.session,
                GridCapabilityProfile(platform = GridPlatform.OPENSIM),
            )
            setSessionConnected(host.session, true)
            setSessionInventory(host.session, inv)
            host.setFolderProtected(outfitsFolderId, true)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(800.dp, 640.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Browse mode displays both the protected lock icon and the OpenSim Suitcase badge.
            composeRule.onNodeWithTag("inventory_folder_protected_icon_$outfitsFolderId", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_suitcase_badge_$suitcaseFolderId", useUnmergedTree = true)
                .assertIsDisplayed()

            // Multi-select mode continues to display the protected lock icon on PipBoyFolderRow.
            composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_multi_select_toggle").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_folder_protected_icon_$outfitsFolderId", useUnmergedTree = true)
                .assertIsDisplayed()
        } finally {
            host.setFolderProtected(outfitsFolderId, false)
            setSessionGridCapabilityProfile(host.session, originalProfile)
        }
    }

    @Test
    fun pipBoyInspectorPaneSurfacesProtectedAndOpenSimSuitcaseMetadata() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val suitcaseFolderId = UUID.fromString("00000000-0000-4000-8000-000000000197")
        val suitcaseFolder = InventoryFolder(suitcaseFolderId, rootId, "My Suitcase", 100, 1)
        val protectedFolder = InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to protectedFolder,
                suitcaseFolderId to suitcaseFolder,
            ),
            items = linkedMapOf(outfitsFolderId to listOf(jacketItem)),
            loaded = setOf(rootId, outfitsFolderId, suitcaseFolderId),
            userProtectedFolderIds = setOf(outfitsFolderId),
        )
        var target by mutableStateOf<InventoryTarget>(InventoryTarget.Folder(protectedFolder))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryInspectorPane(
                    target = target,
                    inv = inv,
                    host = host,
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    isConnected = true,
                    isOutfitSwapBusy = false,
                    mutationBusy = false,
                    isWidePane = true,
                    expanded = true,
                    onToggleExpanded = {},
                    onOpenFolder = {},
                    onOpenItem = {},
                    onTeleportLandmark = {},
                    onAttachPicker = {},
                    onWearFolderOutfit = { _, _ -> },
                    onRemoveFolderOutfit = {},
                    onOpenMoreSheet = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    isOpenSimGrid = true,
                )
            }
        }
        composeRule.waitForIdle()

        val protectedLabel = app.getString(FeatureInventoryR.string.inventory_protected_folder_lock_cd).uppercase()
        composeRule.onNode(
            hasAnyAncestor(hasTestTag("inventory_pipboy_field_state")) and hasText(protectedLabel, substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNode(
            hasAnyAncestor(hasTestTag("inventory_pipboy_field_perms")) and hasText(protectedLabel, substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        target = InventoryTarget.Folder(suitcaseFolder)
        composeRule.waitForIdle()

        val suitcaseLabel = app.getString(FeatureInventoryR.string.inventory_suitcase_badge).uppercase()
        val suitcaseDesc = app.getString(FeatureInventoryR.string.inventory_suitcase_badge_cd)
        composeRule.onNode(
            hasAnyAncestor(hasTestTag("inventory_pipboy_field_type")) and hasText(suitcaseLabel, substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNode(
            hasAnyAncestor(hasTestTag("inventory_pipboy_field_state")) and hasText(suitcaseLabel, substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNode(
            hasAnyAncestor(hasTestTag("inventory_pipboy_field_desc")) and hasText(suitcaseDesc, substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun pipBoyGridModeAppliesCrtFocusFramingTransitionsAndSuitcaseBadge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalProfile = host.session.gridCapabilityProfile.value
        val suitcaseFolderId = UUID.fromString("00000000-0000-4000-8000-000000000196")
        val suitcaseFolder = InventoryFolder(suitcaseFolderId, rootId, "My Suitcase", 100, 1)
        val gearFolder = InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to gearFolder,
                suitcaseFolderId to suitcaseFolder,
            ),
            items = linkedMapOf(
                outfitsFolderId to listOf(jacketItem, rifleObject),
            ),
            loaded = setOf(rootId, outfitsFolderId, suitcaseFolderId),
        )
        try {
            setSessionGridCapabilityProfile(
                host.session,
                GridCapabilityProfile(platform = GridPlatform.OPENSIM),
            )
            setSessionInventory(host.session, inv)
            setSessionConnected(host.session, true)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(800.dp, 640.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Switch to Grid layout mode via overflow menu.
            composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_layout_mode_toggle").performClick()
            composeRule.waitForIdle()

            // OpenSim Suitcase folder displays Suitcase badge on FolderGridCard.
            composeRule.onNodeWithTag("inventory_content_grid").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_suitcase_badge_$suitcaseFolderId", useUnmergedTree = true)
                .assertIsDisplayed()

            // Open Gear Locker in grid mode and verify CRT focus transitions between ItemGridCards.
            composeRule.onNodeWithTag("inventory_grid_folder_$outfitsFolderId").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_grid_item_${jacketItem.id}").performClick()
            composeRule.waitForIdle()
            composeRule.onNode(
                hasTestTag("inventory_pipboy_focused_grid_card") and
                    hasAnyAncestor(hasTestTag("inventory_grid_item_${jacketItem.id}")),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            composeRule.onNode(
                hasTestTag("inventory_pipboy_focused_grid_card") and
                    hasAnyAncestor(hasTestTag("inventory_grid_item_${rifleObject.id}")),
                useUnmergedTree = true,
            ).assertDoesNotExist()

            // Tapping another item transfers focus framing and clears it from the previous card.
            composeRule.onNodeWithTag("inventory_grid_item_${rifleObject.id}").performClick()
            composeRule.waitForIdle()
            composeRule.onNode(
                hasTestTag("inventory_pipboy_focused_grid_card") and
                    hasAnyAncestor(hasTestTag("inventory_grid_item_${rifleObject.id}")),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            composeRule.onNode(
                hasTestTag("inventory_pipboy_focused_grid_card") and
                    hasAnyAncestor(hasTestTag("inventory_grid_item_${jacketItem.id}")),
                useUnmergedTree = true,
            ).assertDoesNotExist()
        } finally {
            setSessionGridCapabilityProfile(host.session, originalProfile)
        }
    }

    @Test
    fun pipBoyFocusedFolderGridCardRendersCrtFocusTagAndClearsWhenUnfocused() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val suitcaseFolderId = UUID.fromString("00000000-0000-4000-8000-000000000195")
        val suitcaseFolder = InventoryFolder(suitcaseFolderId, rootId, "My Suitcase", 100, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                suitcaseFolderId to suitcaseFolder,
            ),
            loaded = setOf(rootId, suitcaseFolderId),
        )
        var focused by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                FolderGridCard(
                    host = host,
                    folder = suitcaseFolder,
                    inv = inv,
                    showLocation = false,
                    isOpenSimGrid = true,
                    isFocused = focused,
                    onOpen = {},
                    onOpenActions = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_suitcase_badge_$suitcaseFolderId", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_focused_grid_card", useUnmergedTree = true)
            .assertIsDisplayed()

        focused = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_focused_grid_card", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun folderKeyboardFocusInspectsListAndGridWithoutOpeningUntilActivated() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalProfile = host.session.gridCapabilityProfile.value
        val suitcaseFolderId = UUID.fromString("00000000-0000-4000-8000-000000000194")
        val suitcaseFolder = InventoryFolder(suitcaseFolderId, rootId, "My Suitcase", 100, 1)
        val protectedFolder = InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to protectedFolder,
                suitcaseFolderId to suitcaseFolder,
            ),
            items = linkedMapOf(outfitsFolderId to listOf(jacketItem)),
            loaded = setOf(rootId, outfitsFolderId, suitcaseFolderId),
            userProtectedFolderIds = setOf(outfitsFolderId),
        )
        try {
            setSessionGridCapabilityProfile(host.session, GridCapabilityProfile(platform = GridPlatform.OPENSIM))
            setSessionInventory(host.session, inv)
            setSessionConnected(host.session, true)
            host.setFolderProtected(outfitsFolderId, true)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
            composeRule.setContent {
                val inputModeManager = androidx.compose.ui.platform.LocalInputModeManager.current
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    inputModeManager.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
                }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                    Box(Modifier.requiredSize(800.dp, 640.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Real keyboard/semantics focus inspects the protected folder, but does not enter it.
            val folderRow = composeRule.onNode(
                hasAnyDescendant(hasTestTag("inventory_folder_protected_icon_$outfitsFolderId")) and isFocusable(),
                useUnmergedTree = true,
            )
            val _ = folderRow.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = folderRow.assertIsFocused()
            composeRule.onNodeWithTag("inventory_suitcase_badge_$suitcaseFolderId", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithText(jacketItem.name).assertDoesNotExist()
            val protectedLabel = app.getString(FeatureInventoryR.string.inventory_protected_folder_lock_cd).uppercase()
            composeRule.onNode(
                hasAnyAncestor(hasTestTag("inventory_pipboy_field_perms")) and hasText(protectedLabel, substring = true),
                useUnmergedTree = true,
            ).assertIsDisplayed()

            composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_layout_mode_toggle").performClick()
            composeRule.waitForIdle()

            // Focus the actual grid card for the Suitcase, then move focus to the protected folder.
            val suitcaseCard = composeRule.onNodeWithTag("inventory_grid_folder_$suitcaseFolderId")
            val _ = suitcaseCard.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = suitcaseCard.assertIsFocused()
            val suitcaseLabel = app.getString(FeatureInventoryR.string.inventory_suitcase_badge).uppercase()
            composeRule.onNode(
                hasAnyAncestor(hasTestTag("inventory_pipboy_field_type")) and hasText(suitcaseLabel, substring = true),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            composeRule.onNode(
                hasTestTag("inventory_pipboy_focused_grid_card") and
                    hasAnyAncestor(hasTestTag("inventory_grid_folder_$suitcaseFolderId")),
                useUnmergedTree = true,
            ).assertIsDisplayed()

            val protectedCard = composeRule.onNodeWithTag("inventory_grid_folder_$outfitsFolderId")
            val _ = protectedCard.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = protectedCard.assertIsFocused()
            composeRule.onNode(
                hasAnyAncestor(hasTestTag("inventory_pipboy_field_perms")) and hasText(protectedLabel, substring = true),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            composeRule.onNode(
                hasTestTag("inventory_pipboy_focused_grid_card") and
                    hasAnyAncestor(hasTestTag("inventory_grid_folder_$suitcaseFolderId")),
                useUnmergedTree = true,
            ).assertDoesNotExist()
            suitcaseCard.assertIsDisplayed()

            // The original activation still opens the same folder; the user can see its contents.
            protectedCard.performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_grid_item_${jacketItem.id}").assertIsDisplayed()
            suitcaseCard.assertDoesNotExist()
        } finally {
            host.setFolderProtected(outfitsFolderId, false)
            setSessionGridCapabilityProfile(host.session, originalProfile)
        }
    }

    @Test
    fun pipBoyTerminalStaysSingleColumnInBookPostureCompactHeightAndHostSplit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 390, top = 0, right = 410, bottom = 600),
            isSeparating = true,
        )
        val bookLayout = classifyWindowLayout(widthDp = 800f, heightDp = 600f, posture = bookPosture)
        val compactHeightLayout = classifyWindowLayout(widthDp = 800f, heightDp = 384f)
        val flatWideLayout = classifyWindowLayout(widthDp = 800f, heightDp = 600f)
        val visibleHostSplit = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = true
        }
        val collapsedHostSplit = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = false
            isSplitDetailPaneActive = false
        }

        var layoutClass by mutableStateOf(bookLayout)
        var splitSelection by mutableStateOf<NonWorldSplitSelectionState?>(collapsedHostSplit)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides layoutClass,
                LocalNonWorldSplitSelection provides splitSelection,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(800.dp, 600.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // BOOK posture with collapsed host side pane stays single-column (no wide inspector pane).
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()

        // Compact-height landscape viewport stays single-column.
        composeRule.runOnIdle {
            layoutClass = compactHeightLayout
            splitSelection = null
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()

        // Wide flat viewport with active host split secondary pane stays single-column.
        composeRule.runOnIdle {
            layoutClass = flatWideLayout
            splitSelection = visibleHostSplit
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()

        // Wide flat viewport with collapsed host split restores side-by-side wide inspector pane.
        composeRule.runOnIdle {
            splitSelection = collapsedHostSplit
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()
    }

    @Test
    fun compactPipBoyBreadcrumbAndInspectorToggleExposeCleanTalkBackSemanticsWithoutGlyphLeaks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val breadcrumbNode = composeRule.onNodeWithTag("inventory_pipboy_breadcrumb").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, breadcrumbNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val breadcrumbCds = breadcrumbNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertEquals(1, breadcrumbCds.size)
        assertTrue(
            "Breadcrumb contentDescription must not leak square brackets: $breadcrumbCds",
            breadcrumbCds.none { it.contains("[") || it.contains("]") },
        )
        assertTrue(
            "Breadcrumb must clear descendant Text semantics so count badge brackets do not duplicate",
            breadcrumbNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
        )

        // Open Gear Locker and select Vault Jumpsuit to display the compact Inspector toggle.
        val _ = composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Vault Jumpsuit").performClick()
        composeRule.waitForIdle()

        val toggleNode = composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").fetchSemanticsNode()
        assertEquals(Role.Button, toggleNode.config.getOrNull(SemanticsProperties.Role))
        assertTrue(
            "Inspector toggle must preserve OnClick action before clearAndSetSemantics",
            toggleNode.config.getOrNull(SemanticsActions.OnClick) != null,
        )
        val toggleCds = toggleNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertEquals(1, toggleCds.size)
        assertTrue(
            "Inspector toggle contentDescription must include selected target name: $toggleCds",
            toggleCds.single().contains("VAULT JUMPSUIT"),
        )
        assertTrue(
            "Inspector toggle contentDescription must not leak '>' or bracket glyphs: $toggleCds",
            toggleCds.none { it.contains(">") || it.contains("[") || it.contains("]") },
        )
        assertTrue(
            "Inspector toggle must clear descendant Text semantics so '>' and '[-]'/'[+]' do not leak",
            toggleNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
        )
    }

    @Test
    fun pipBoyInlineWearOpensConflictResolverSheetOnReplacementConflict() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val selfLocalId = 100L
        val existingWeapon = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000051"),
            parentId = outfitsFolderId,
            name = "Plasma Rifle",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Occupied right-hand weapon",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val base = sampleState()
        val state = base.copy(
            items = base.items + mapOf(
                outfitsFolderId to listOf(jacketItem, rifleObject, existingWeapon, landmarkItem),
            ),
        )
        val originalSelfId = host.session.selfId
        val originalConnected = host.session.state.value == ConnectionState.CONNECTED
        try {
            setSessionSelfId(host.session, selfId)
            host.session.scene.clear()
            host.session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
            host.session.scene.putForTest(
                SimObject(
                    localId = 201L,
                    fullId = UUID.fromString("30000000-0000-4000-8000-000000000201"),
                    parentId = selfLocalId,
                    attachmentPoint = 6,
                    attachItemId = existingWeapon.id,
                ),
            )
            host.session.scene.putForTest(
                SimObject(
                    localId = 202L,
                    fullId = UUID.fromString("30000000-0000-4000-8000-000000000202"),
                    parentId = selfLocalId,
                    attachmentPoint = 6,
                    attachItemId = rifleObject.id,
                ),
            )
            setSessionInventory(host.session, state)
            setSessionConnected(host.session, true)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Gear Locker").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Laser Pistol").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_pipboy_action_wear").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("conflict_displaced_items_box").assertIsDisplayed()
            composeRule.onNode(
                hasAnyAncestor(hasTestTag("conflict_displaced_items_box")) and hasText("Plasma Rifle"),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            composeRule.onNodeWithTag("conflict_action_add_stack").assertIsDisplayed()
            composeRule.onNodeWithTag("conflict_action_pick_free_slot").assertIsDisplayed()
            composeRule.onNodeWithTag("conflict_action_replace").assertIsDisplayed()
        } finally {
            host.session.scene.clear()
            setSessionSelfId(host.session, originalSelfId)
            setSessionConnected(host.session, originalConnected)
        }
    }

    @Test
    fun pipBoyInlineAddOpensConflictResolverSheetOn38ItemCapConflict() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val selfLocalId = 101L
        val wornItems = (1..AttachmentOccupancySnapshot.MAX_ATTACHMENTS).map { idx ->
            InventoryItem(
                id = UUID.fromString("21000000-0000-4000-8000-%012d".format(idx)),
                parentId = outfitsFolderId,
                name = "Worn Gadget #$idx",
                assetType = InventoryActionLogic.ASSET_OBJECT,
                invType = 6,
                description = "",
                assetId = null,
                ownerMask = InventoryItem.PERM_COPY,
            )
        }
        val base = sampleState()
        val state = base.copy(
            items = base.items + mapOf(
                outfitsFolderId to (listOf(rifleObject) + wornItems),
            ),
        )
        val originalSelfId = host.session.selfId
        val originalConnected = host.session.state.value == ConnectionState.CONNECTED
        try {
            setSessionSelfId(host.session, selfId)
            host.session.scene.clear()
            host.session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
            wornItems.forEachIndexed { idx, wornItem ->
                host.session.scene.putForTest(
                    SimObject(
                        localId = 300L + idx,
                        fullId = UUID.fromString("31000000-0000-4000-8000-%012d".format(idx + 1)),
                        parentId = selfLocalId,
                        attachmentPoint = idx + 1,
                        attachItemId = wornItem.id,
                    ),
                )
            }
            setSessionInventory(host.session, state)
            setSessionConnected(host.session, true)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Gear Locker").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Laser Pistol").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_pipboy_action_add").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("conflict_action_retry_attach")
                .assertIsDisplayed()
                .assertIsNotEnabled()
        } finally {
            host.session.scene.clear()
            setSessionSelfId(host.session, originalSelfId)
            setSessionConnected(host.session, originalConnected)
        }
    }

    @Test
    fun pipBoyInlineWearAndAddAttachImmediatelyWhenNoConflictExists() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val state = sampleState()
        val originalSelfId = host.session.selfId
        val originalConnected = host.session.state.value == ConnectionState.CONNECTED
        val conflictPreviews = mutableListOf<AttachConflictPreview>()
        val notices = mutableListOf<String>()
        val errors = mutableListOf<String>()
        try {
            setSessionSelfId(host.session, UUID.fromString("30000000-0000-4000-8000-000000000003"))
            host.session.scene.clear()
            setSessionInventory(host.session, state)
            setSessionConnected(host.session, true)

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    PipBoyInventoryInspectorPane(
                        target = InventoryTarget.Item(rifleObject),
                        inv = state,
                        host = host,
                        wornWearables = emptyMap(),
                        wornAttachmentIds = emptySet(),
                        isConnected = true,
                        isOutfitSwapBusy = false,
                        mutationBusy = false,
                        isWidePane = true,
                        expanded = true,
                        onToggleExpanded = {},
                        onOpenFolder = {},
                        onOpenItem = {},
                        onTeleportLandmark = {},
                        onAttachPicker = {},
                        onWearFolderOutfit = { _, _ -> },
                        onRemoveFolderOutfit = {},
                        onOpenMoreSheet = {},
                        onOutfitNotice = { notices += it },
                        onOutfitError = { errors += it },
                        onAttachConflict = { conflictPreviews += it },
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_pipboy_action_wear").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_pipboy_action_add").performClick()
            composeRule.waitForIdle()

            assertTrue("Expected no conflict previews when no conflict exists, got $conflictPreviews", conflictPreviews.isEmpty())
            assertEquals("Expected both Wear and Add to invoke direct attach path", 2, notices.size + errors.size)
        } finally {
            host.session.scene.clear()
            setSessionSelfId(host.session, originalSelfId)
            setSessionConnected(host.session, originalConnected)
        }
    }

    @Test
    fun pipBoyAttachAfterPickFreeSlotResetsPickerFilterToAll() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("30000000-0000-4000-8000-000000000004")
        val selfLocalId = 102L
        val existingWeapon = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000052"),
            parentId = outfitsFolderId,
            name = "Plasma Rifle",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Occupied right-hand weapon",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val base = sampleState()
        val state = base.copy(
            items = base.items + mapOf(
                outfitsFolderId to listOf(jacketItem, rifleObject, existingWeapon, landmarkItem),
            ),
        )
        val originalSelfId = host.session.selfId
        val originalConnected = host.session.state.value == ConnectionState.CONNECTED
        try {
            setSessionSelfId(host.session, selfId)
            host.session.scene.clear()
            host.session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
            host.session.scene.putForTest(
                SimObject(
                    localId = 211L,
                    fullId = UUID.fromString("30000000-0000-4000-8000-000000000211"),
                    parentId = selfLocalId,
                    attachmentPoint = 1,
                    attachItemId = existingWeapon.id,
                ),
            )
            host.session.scene.putForTest(
                SimObject(
                    localId = 212L,
                    fullId = UUID.fromString("30000000-0000-4000-8000-000000000212"),
                    parentId = selfLocalId,
                    attachmentPoint = 1,
                    attachItemId = rifleObject.id,
                ),
            )
            setSessionInventory(host.session, state)
            setSessionConnected(host.session, true)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Gear Locker").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Laser Pistol").performClick()
            composeRule.waitForIdle()

            // Trigger replacement conflict via inline Wear -> Pick free slot opens picker in FREE_ONLY mode.
            composeRule.onNodeWithTag("inventory_pipboy_action_wear").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("conflict_action_pick_free_slot").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("attach_picker_filter_free").assertIsSelected()
            composeRule.onNodeWithTag("attach_picker_point_1").assertDoesNotExist()

            // Dismiss picker and tap inline Attach -> picker must reset back to ALL and show occupied Chest (1).
            composeRule.onNodeWithText(app.getString(FeatureWorldToolsR.string.settings_cache_settings_cancel)).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_pipboy_action_attach").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("attach_picker_filter_all").assertIsSelected()
            composeRule.onNodeWithTag("attach_picker_point_1").assertIsDisplayed()
        } finally {
            host.session.scene.clear()
            setSessionSelfId(host.session, originalSelfId)
            setSessionConnected(host.session, originalConnected)
        }
    }

    @Test
    fun pipBoyOverflowMenuOpensHygieneAndBrokenLinksSheetsWithMinTouchTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Creatable folder exposes all three maintenance items at >= 48.dp touch height.
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_menu_protected_folders")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(PIP_BOY_MIN_TOUCH_TARGET)
        composeRule.onNodeWithTag("inventory_menu_broken_links")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(PIP_BOY_MIN_TOUCH_TARGET)
        composeRule.onNodeWithTag("inventory_menu_hygiene")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(PIP_BOY_MIN_TOUCH_TARGET)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_hygiene_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_hygiene_sheet").assertDoesNotExist()

        // Tapping broken links opens Link Manager directly on the Broken Links tab.
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_menu_broken_links").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_link_manager_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("link_manager_tab_broken").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("link_manager_close").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_link_manager_sheet").assertDoesNotExist()
    }

    @Test
    fun pipBoyOverflowMenuShowsHygieneAndBrokenLinksOnNonCreatableTabsAndHidesOnLibrary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000199")
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-00000000019a")
        val base = sampleState()
        val state = base.copy(
            libraryRootId = libraryRootId,
            folders = base.folders + mapOf(
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            ),
            loaded = base.loaded + setOf(trashId, libraryRootId),
        )
        setSessionInventory(host.session, state)
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "recent")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        fun assertMaintenanceItemsVisibleWithoutCreateActions() {
            composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_new_folder").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_menu_protected_folders")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertHeightIsAtLeast(PIP_BOY_MIN_TOUCH_TARGET)
            composeRule.onNodeWithTag("inventory_menu_hygiene")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertHeightIsAtLeast(PIP_BOY_MIN_TOUCH_TARGET)
            composeRule.onNodeWithTag("inventory_menu_broken_links")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertHeightIsAtLeast(PIP_BOY_MIN_TOUCH_TARGET)
            // Dismiss menu by activating layout mode toggle so the menu closes cleanly.
            composeRule.onNodeWithTag("inventory_layout_mode_toggle").performClick()
            composeRule.waitForIdle()
        }

        // Recent tab (canCreateInFolder == false).
        assertMaintenanceItemsVisibleWithoutCreateActions()

        // Worn tab (canCreateInFolder == false).
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "worn")
        composeRule.waitForIdle()
        assertMaintenanceItemsVisibleWithoutCreateActions()

        // Trash folder view (canCreateInFolder == false).
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Trash").performClick()
        composeRule.waitForIdle()
        assertMaintenanceItemsVisibleWithoutCreateActions()

        // Global search view (canCreateInFolder == false).
        composeRule.onNodeWithTag("inventory_pipboy_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").performTextInput("Vault")
        composeRule.waitForIdle()
        assertMaintenanceItemsVisibleWithoutCreateActions()

        // Library tab (isLibraryTab == true) keeps maintenance items hidden.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "library")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_menu_protected_folders").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_menu_hygiene").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_menu_broken_links").assertDoesNotExist()
    }

    @Test
    fun pipBoySearchImeActionHidesKeyboardClearsFocusAndPreservesActiveQuery() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var hideCalls = 0
        val keyboardController = object : SoftwareKeyboardController {
            override fun show() = Unit
            override fun hide() {
                hideCalls += 1
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboardController) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()

        val searchInput = composeRule.onNodeWithTag("inventory_search_input")
        searchInput.performClick()
        searchInput.performTextReplacement("Vault")
        composeRule.waitForIdle()

        val _ = searchInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(0, hideCalls)
        composeRule.onNodeWithText("Vault Jumpsuit").assertIsDisplayed()
        composeRule.onNodeWithText("Laser Pistol").assertDoesNotExist()

        searchInput.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, hideCalls)
        val _ = searchInput.assertIsDisplayed()
        val _ = searchInput.assertIsNotFocused()
        assertFalse(host.worldInput.textInputFocused)
        val _ = searchInput.assertTextContains("Vault")
        composeRule.onNodeWithText("Vault Jumpsuit").assertIsDisplayed()
        composeRule.onNodeWithText("Laser Pistol").assertDoesNotExist()
    }

    @Test
    fun pipBoySearchImeActionWithEmptyQueryHidesKeyboardWithoutAlteringFolderNavigation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var hideCalls = 0
        val keyboardController = object : SoftwareKeyboardController {
            override fun show() = Unit
            override fun hide() {
                hideCalls += 1
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboardController) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate into a subfolder first to verify empty Search IME action preserves folder navigation.
        composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Vault Jumpsuit").assertIsDisplayed()
        composeRule.onNodeWithText("Laser Pistol").assertIsDisplayed()

        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()

        val searchInput = composeRule.onNodeWithTag("inventory_search_input")
        searchInput.performClick()
        composeRule.waitForIdle()

        val _ = searchInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(0, hideCalls)

        searchInput.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, hideCalls)
        val _ = searchInput.assertIsDisplayed()
        val _ = searchInput.assertIsNotFocused()
        assertFalse(host.worldInput.textInputFocused)
        composeRule.onNodeWithText("Vault Jumpsuit").assertIsDisplayed()
        composeRule.onNodeWithText("Laser Pistol").assertIsDisplayed()
    }

    @Test
    fun inventorySearchInputAndUtilityRowImeActionHidesKeyboardAndClearsFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val state = sampleState()
        val uiState = InventoryUiState(
            initialLayoutMode = InventoryLayoutMode.LIST,
            onPersistLayoutMode = {},
            initialRecentsStripCollapsed = false,
            onPersistRecentsStripCollapsed = {},
            getLastFailedRefreshFolderId = { null },
            setLastFailedRefreshFolderId = {},
            getNotecardEditorMode = { null },
            setNotecardEditorMode = {},
            getLinkManagerRequest = { null },
            setLinkManagerRequest = {},
        )
        val visible = InventoryVisibleEntries(
            isGlobalSearch = true,
            folders = emptyList(),
            items = listOf(jacketItem),
        )

        var hideCalls = 0
        val keyboardController = object : SoftwareKeyboardController {
            override fun show() = Unit
            override fun hide() {
                hideCalls += 1
            }
        }
        var query by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboardController) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Column {
                        // Mirror InventoryScreen where header controls precede the search row so
                        // Robolectric's AndroidComposeView does not immediately re-focus the first child on clearFocus().
                        Box(Modifier.size(1.dp).focusable())
                        InventorySearchInputAndUtilityRow(
                            host = host,
                            uiState = uiState,
                            inv = state,
                            isConnected = true,
                            crawlProgress = InventoryCrawlProgress(),
                            filterQuery = query,
                            onFilterQueryChange = { query = it },
                            filterState = InventoryFilterState(),
                            clearActiveSelection = {},
                            clearSearchAndFilters = { query = "" },
                            visible = visible,
                            wornWearables = emptyMap(),
                            wornAttachmentIds = emptySet(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val searchInput = composeRule.onNodeWithTag("inventory_search_input")
        searchInput.performClick()
        searchInput.performTextReplacement("Vault")
        composeRule.waitForIdle()

        val _ = searchInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)
        assertEquals("Vault", query)
        assertEquals(0, hideCalls)

        searchInput.performImeAction()
        composeRule.waitForIdle()

        assertEquals(1, hideCalls)
        val _ = searchInput.assertIsNotFocused()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals("Vault", query)
        val _ = searchInput.assertTextContains("Vault")
    }

    @Test
    fun pipBoySearchImeActionClearsFocusWhenSoftwareKeyboardControllerIsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides null) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()

        val searchInput = composeRule.onNodeWithTag("inventory_search_input")
        searchInput.performClick()
        searchInput.performTextReplacement("Vault")
        composeRule.waitForIdle()

        val _ = searchInput.assertIsFocused()
        assertTrue(host.worldInput.textInputFocused)

        searchInput.performImeAction()
        composeRule.waitForIdle()

        val _ = searchInput.assertIsNotFocused()
        assertFalse(host.worldInput.textInputFocused)
        val _ = searchInput.assertTextContains("Vault")
    }

    private fun compactItemsState(itemCount: Int = 8): InventoryState {
        val items = (1..itemCount).map { idx ->
            InventoryItem(
                id = UUID.fromString("10000000-0000-4000-8000-00000000010$idx"),
                parentId = rootId,
                name = "Compact Item $idx",
                assetType = 7,
                invType = 7,
                description = "Compact viewport test item $idx",
                assetId = UUID.fromString("20000000-0000-4000-8000-00000000010$idx"),
            )
        }
        return InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            ),
            items = linkedMapOf(
                rootId to items,
            ),
            loaded = setOf(rootId),
        )
    }

    @Test
    fun compactSplitScreen412x400WithSearchFiltersAndStatusBannerPreservesListHeightAndScrolls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val state = compactItemsState(itemCount = 6)
        setSessionInventory(host.session, state)
        val firstItem = state.items[rootId]!!.first()
        host.inventoryClipboard.value = listOf(
            InventoryClipboardItem(
                itemId = firstItem.id,
                assetType = firstItem.assetType,
                invType = firstItem.invType,
                name = firstItem.name,
                description = firstItem.description,
                canOwnerCopy = true,
                assetId = firstItem.assetId,
                gridCacheKey = host.activeGridCacheKey.value,
                agentId = host.session.selfId,
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalWindowLayoutClass provides classifyWindowLayout(412f, 400f, WindowPostureState.FLAT),
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.PIP_BOY,
                    ) {
                        Box(Modifier.requiredSize(412.dp, 400.dp)) {
                            InventoryScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Expand search and filters while a clipboard status banner is active.
            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performClick()
            composeRule.waitForIdle()

            // Command bar folds inside inventory_content_list so list keeps >= 120.dp height.
            composeRule.onNode(
                hasTestTag("inventory_pipboy_command_bar") and hasAnyAncestor(hasTestTag("inventory_content_list")),
            ).assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_search_scope_strip").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_utility_row").performScrollTo().assertIsDisplayed()

            val listBounds = composeRule.onNodeWithTag("inventory_content_list")
                .assertIsDisplayed()
                .getBoundsInRoot()
            assertTrue(
                "Expected inventory_content_list height >= 120.dp on 412x400dp split-screen with search+filters+banner, was ${listBounds.height}",
                listBounds.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
            )

            // Scrolling smoothly brings item rows into view past the folded header controls.
            composeRule.onNodeWithTag("inventory_content_list")
                .performScrollToNode(hasText("Compact Item 5", substring = true))
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Compact Item 5", substring = true).assertIsDisplayed()
        } finally {
            host.inventoryClipboard.value = emptyList()
        }
    }

    @Test
    fun landscape390dpAt135FontScaleWithSearchAndFiltersPreservesListHeightAndTwoRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, compactItemsState(itemCount = 6))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        val compactLandscapePolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
        )
        assertTrue("Landscape 800x390dp should use start rail so thumb tabs dock at top", compactLandscapePolicy.useStartRail)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.35f),
                LocalWindowLayoutClass provides classifyWindowLayout(800f, 390f, WindowPostureState.FLAT),
                LocalShellCompactHeightPolicy provides compactLandscapePolicy,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(800.dp, 390.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Top-docked thumb tabs and command bar both fold into inventory_content_list.
        composeRule.onNode(
            hasTestTag("inventory_pipboy_thumb_tabs") and hasAnyAncestor(hasTestTag("inventory_content_list")),
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag("inventory_pipboy_command_bar") and hasAnyAncestor(hasTestTag("inventory_content_list")),
        ).assertIsDisplayed()

        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_pipboy_filter_toggle").performClick()
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp on 800x390dp at 1.35x font scale, was ${listBounds.height}",
            listBounds.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )

        // Scroll past folded headers and verify at least two item rows are displayed simultaneously.
        composeRule.onNodeWithTag("inventory_content_list")
            .performScrollToNode(hasText("Compact Item 6", substring = true))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Compact Item 5", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Compact Item 6", substring = true).assertIsDisplayed()
    }

    @Test
    fun portrait320dpWithOpenImeHidesTabsAndInspectorKeepsSearchFocusAndRoutesItemTapToSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, compactItemsState(itemCount = 6))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        var containerHeight by mutableStateOf(640.dp)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, containerHeight.value, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(412.dp, containerHeight)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Open search and focus search input while unfolded (640dp).
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        val searchInput = composeRule.onNodeWithTag("inventory_search_input")
        searchInput.performClick()
        searchInput.performTextReplacement("Compact")
        composeRule.waitForIdle()
        val _ = searchInput.assertIsFocused()

        // Open soft keyboard and shrink available viewport above IME to 320dp.
        composeRule.runOnUiThread {
            containerHeight = 320.dp
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 320))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(requireNotNull(hostView), insets)
        }
        composeRule.waitForIdle()

        // Search input retains focus across compact folding and keeps accepting input.
        val _ = composeRule.onNodeWithTag("inventory_search_input").assertIsFocused()
        composeRule.onNodeWithTag("inventory_search_input").performTextInput(" Item")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_search_input").assertTextContains("Compact Item")

        // Thumb tabs and compact inspector dock hide while IME is open.
        composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()

        val listBounds = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp on 320dp portrait with IME open, was ${listBounds.height}",
            listBounds.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )

        // Tapping a matching item while the dock is hidden opens the item action sheet.
        composeRule.onNodeWithTag("inventory_content_list")
            .performScrollToNode(hasText("Compact Item 1", substring = true))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Compact Item 1", substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_sheet_read_notecard").assertIsDisplayed()
    }

    @Test
    fun compactViewportWithUnexpandableInspectorHidesDockAndRoutesItemTapToSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, compactItemsState(itemCount = 6))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 300f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(412.dp, 300.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // At 300dp height with 57.5dp bottom tabs, remaining 242.5dp < 276dp so inspector cannot expand
        // and the collapsed 49.5dp dock hides to preserve list height.
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").assertDoesNotExist()

        val listBounds = composeRule.onNodeWithTag("inventory_content_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_list height >= 120.dp on 412x300dp compact viewport, was ${listBounds.height}",
            listBounds.height >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )

        // Tapping an item still opens the item action sheet when the dock is hidden.
        composeRule.onNodeWithTag("inventory_content_list")
            .performScrollToNode(hasText("Compact Item 1", substring = true))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Compact Item 1", substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_sheet_read_notecard").assertIsDisplayed()
    }

    @Test
    fun persistedQueryFindToggleClearsSearchAndCollapsesInputInOneTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val instanceId = "pipboy_persisted_find_test"
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        val _ = host.inventoryPaneCoordinator.updatePane(instanceId) {
            it.copy(filterQuery = "Laser")
        }

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(
                        host = host,
                        instanceId = instanceId,
                    )
                }
            }
            composeRule.waitForIdle()

            // Persisted filterQuery keeps search input visible even though pipBoySearchExpanded starts false.
            val _ = composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Laser Pistol").assertIsDisplayed()

            // First tap on FIND clears the persisted query, collapses the search input, and restores folders.
            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
            assertEquals("", host.inventoryPaneCoordinator.paneState(instanceId).filterQuery)
            val _ = composeRule.onNodeWithText("Gear Locker").assertIsDisplayed()

            // Tapping FIND with a blank query still toggles the search input open and closed.
            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()

            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
        } finally {
            host.inventoryPaneCoordinator.disposePane(instanceId)
        }
    }

    @Test
    fun pipBoyShowInlineTabsWithoutSplitPaneDocksThumbTabsAtTop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(LocalInSplitCockpitPane provides false) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(480.dp, 640.dp)) {
                        InventoryScreen(
                            host = host,
                            showInlineTabs = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val thumbTabNodes = composeRule.onAllNodes(hasTestTag("inventory_pipboy_thumb_tabs"))
            .fetchSemanticsNodes()
        assertEquals(
            "Expected exactly one PipBoyInventoryThumbTabs strip when showInlineTabs = true",
            1,
            thumbTabNodes.size,
        )

        val tabsBounds = composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val commandBarBounds = composeRule.onNodeWithTag("inventory_pipboy_command_bar")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected top-docked thumb tabs (${tabsBounds.bottom}) to render above command bar (${commandBarBounds.top})",
            tabsBounds.bottom <= commandBarBounds.top + 1.dp,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionKnownNames(session: ViewerSession, names: Map<UUID, String>) {
        val field = ViewerSession::class.java.getDeclaredField("_knownNames").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<Map<UUID, String>>).value = names
    }

    @Test
    fun pipBoyFindToggleRevealsScopeChipStripMeetsTouchTargetFiltersAllFiveScopesAndResetsOnToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val starlightCreatorId = UUID.fromString("cccc1111-0000-4000-8000-000000000011")
        val otherCreatorId = UUID.fromString("dddd2222-0000-4000-8000-000000000012")
        val scopeItems = listOf(
            InventoryItem(
                id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
                parentId = outfitsFolderId,
                name = "Starlight Gown",
                assetType = InventoryActionLogic.ASSET_CLOTHING,
                invType = 5,
                description = "Evening mesh dress",
                assetId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
                creatorId = otherCreatorId,
                ownerMask = InventoryItem.PERM_COPY,
            ),
            InventoryItem(
                id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
                parentId = outfitsFolderId,
                name = "Gala Outfit Notes",
                assetType = InventoryActionLogic.ASSET_NOTECARD,
                invType = 7,
                description = "Dress code for starlight gala",
                assetId = UUID.fromString("40000000-0000-4000-8000-000000000002"),
                creatorId = otherCreatorId,
                ownerMask = InventoryItem.PERM_COPY,
            ),
            InventoryItem(
                id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
                parentId = outfitsFolderId,
                name = "Velvet Cloak",
                assetType = InventoryActionLogic.ASSET_CLOTHING,
                invType = 5,
                description = "Winter cape",
                assetId = UUID.fromString("40000000-0000-4000-8000-000000000003"),
                creatorId = starlightCreatorId,
                ownerMask = InventoryItem.PERM_COPY,
            ),
            InventoryItem(
                id = UUID.fromString("deadbeef-0000-4000-8000-000000000014"),
                parentId = outfitsFolderId,
                name = "Mystery Crate",
                assetType = InventoryActionLogic.ASSET_OBJECT,
                invType = 6,
                description = "Storage box",
                assetId = UUID.fromString("cafebabe-0000-4000-8000-000000000014"),
                creatorId = otherCreatorId,
                ownerMask = InventoryItem.PERM_COPY,
            ),
        )
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsFolderId to InventoryFolder(outfitsFolderId, rootId, "Gear Locker", -1, 1),
            ),
            items = linkedMapOf(outfitsFolderId to scopeItems),
            loaded = setOf(rootId, outfitsFolderId),
        )
        val instanceId = "pipboy_search_scope_all_five_test"
        setSessionConnected(host.session, true)
        setSessionInventory(host.session, state)
        setSessionKnownNames(
            host.session,
            mapOf(
                starlightCreatorId to "Starlight Atelier",
                otherCreatorId to "Plain Builder",
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(
                        host = host,
                        instanceId = instanceId,
                    )
                }
            }
            composeRule.waitForIdle()

            // Collapsed initially in Pip-Boy mode.
            composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_search_scope_strip").assertDoesNotExist()

            // Tapping FIND reveals both search input and all five >= 48dp scope chips.
            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_search_scope_strip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_search_scope_all").assertIsSelected()
            for (scope in InventorySearchScope.entries) {
                val _ = composeRule.onNodeWithTag("inventory_search_scope_${scope.name.lowercase()}")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
            }

            // ALL scope shows name, description, and creator matches.
            composeRule.onNodeWithTag("inventory_search_input").performTextReplacement("starlight")
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasText("Starlight Gown", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithText("Starlight Gown", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Gala Outfit Notes", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Velvet Cloak", substring = true).assertIsDisplayed()

            // NAME scope restricts to name matches.
            composeRule.onNodeWithTag("inventory_search_scope_name").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasText("Velvet Cloak", substring = true))
                    .fetchSemanticsNodes().isEmpty()
            }
            val _ = composeRule.onNodeWithText("Starlight Gown", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Gala Outfit Notes", substring = true).assertDoesNotExist()

            // DESCRIPTION scope restricts to description matches.
            composeRule.onNodeWithTag("inventory_search_scope_description").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasText("Gala Outfit Notes", substring = true))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodes(hasText("Starlight Gown", substring = true))
                        .fetchSemanticsNodes().isEmpty()
            }
            val _ = composeRule.onNodeWithText("Gala Outfit Notes", substring = true).assertIsDisplayed()

            // CREATOR scope restricts to creator matches.
            composeRule.onNodeWithTag("inventory_search_scope_creator").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasText("Velvet Cloak", substring = true))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodes(hasText("Gala Outfit Notes", substring = true))
                        .fetchSemanticsNodes().isEmpty()
            }
            val _ = composeRule.onNodeWithText("Velvet Cloak", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Creator: Starlight Atelier", substring = true).assertIsDisplayed()

            // UUID scope matches asset UUID.
            composeRule.onNodeWithTag("inventory_search_scope_uuid").performScrollTo().performClick()
            composeRule.onNodeWithTag("inventory_search_input").performTextReplacement("cafebabe")
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasText("Mystery Crate", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithText("UUID: cafebabe-0000-4000-8000-000000000014", substring = true)
                .assertIsDisplayed()

            // Tapping FIND clears query, resets scope to ALL, and hides search input & scope strip.
            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_search_scope_strip").assertDoesNotExist()
            assertEquals("", host.inventoryPaneCoordinator.paneState(instanceId).filterQuery)

            // Re-opening FIND confirms scope was reset to ALL.
            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_search_scope_all").assertIsSelected()
        } finally {
            host.inventoryPaneCoordinator.disposePane(instanceId)
            setSessionKnownNames(host.session, emptyMap())
            setSessionConnected(host.session, false)
        }
    }

    @Test
    fun pipBoyInheritedNonAllSearchScopeAutoRevealsSearchBarAndResetsOnFindToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val instanceId = "pipboy_inherited_scope_test"
        setSessionConnected(host.session, true)
        setSessionInventory(host.session, sampleState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        val standardLayout = LayoutPacks.ALL.first { it != LayoutPacks.PIP_BOY }
        var activeLayout by mutableStateOf(standardLayout)

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activeLayout,
                ) {
                    InventoryScreen(
                        host = host,
                        instanceId = instanceId,
                    )
                }
            }
            composeRule.waitForIdle()

            // Select a non-ALL scope in standard mode while keeping the query blank.
            composeRule.onNodeWithTag("inventory_search_input").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_search_scope_uuid").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_search_scope_uuid").assertIsSelected()

            // Switch to Pip-Boy mode with blank query and inherited UUID scope.
            composeRule.runOnUiThread {
                activeLayout = LayoutPacks.PIP_BOY
            }
            composeRule.waitForIdle()

            // Pip-Boy auto-reveals search input and scope strip with UUID selected.
            val _ = composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_search_scope_strip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_search_scope_uuid").performScrollTo().assertIsSelected()

            // Tapping FIND resets scope to ALL and collapses the search bar in one tap.
            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_search_scope_strip").assertDoesNotExist()

            // Re-opening FIND confirms scope was reset to ALL.
            composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_search_scope_all").assertIsSelected()
        } finally {
            host.inventoryPaneCoordinator.disposePane(instanceId)
            setSessionConnected(host.session, false)
        }
    }
}
