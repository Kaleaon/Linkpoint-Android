package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.data.inventoryLayoutModeOverride
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.TimeZone
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InventoryCompactViewportComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var previousTimeZone: TimeZone

    @Before
    fun pinUtcTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(previousTimeZone)
    }

    private fun advanceFrames(count: Int = 6) {
        repeat(count) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    private fun visibleHeightDp(node: SemanticsNode): Float {
        val density = composeRule.density.density
        val bounds = node.boundsInWindow
        return ((bounds.bottom - bounds.top).coerceAtLeast(0f)) / density
    }

    private fun flipPhoneShellConfig() = FormFactorMatrixConfig(
        name = "flip_phone_sc3218_320dp_shell_chrome_keypad",
        viewportWidthDp = 320f,
        viewportHeightDp = 533f,
        postureKind = DevicePostureKind.FLAT,
        fontScale = 1.0f,
        useSplitHost = false,
        useShellChrome = true,
        keypadActive = true,
    )

    private fun seedRichFlipPhoneInventory(app: TestLinkpointApp) {
        CatalogScreenRegistry.seedConnectedSessionBaseline(app)
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        val rootId = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val currentOutfitId = UUID.fromString("10000000-0000-0000-0000-000000000002")
        val clothingId = UUID.fromString("10000000-0000-0000-0000-000000000003")
        val landmarksId = UUID.fromString("10000000-0000-0000-0000-000000000004")
        val objectsId = UUID.fromString("10000000-0000-0000-0000-000000000005")
        val recentNotecard = InventoryItem(
            id = UUID.fromString("20000000-0000-0000-0000-000000000001"),
            parentId = rootId,
            name = "Welcome Note",
            description = "Recent item for quick recents strip",
            assetId = UUID.fromString("30000000-0000-0000-0000-000000000001"),
            assetType = 7,
            invType = 7,
            creationDate = nowSec - 60,
            baseMask = 0x7FFFFFFF,
            ownerMask = 0x7FFFFFFF,
            nextOwnerMask = 0x7FFFFFFF,
        )
        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1, 5),
            currentOutfitId to InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1, 0),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1, 0),
            landmarksId to InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1, 0),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1, 0),
        )
        val items = linkedMapOf(
            rootId to listOf(recentNotecard),
            currentOutfitId to emptyList(),
            clothingId to emptyList(),
            landmarksId to emptyList(),
            objectsId to emptyList(),
        )
        setSessionInventory(
            app.host.session,
            InventoryState(
                rootId = rootId,
                folders = folders,
                items = items,
                loaded = folders.keys.toSet(),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        app.host.inventoryClipboard.value = listOf(
            InventoryClipboardItem.from(
                recentNotecard,
                gridCacheKey = app.host.activeGridCacheKey.value,
                agentId = app.host.session.selfId,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpShellChromeKeypadListKeepsUsableViewportWithRecentsAndClipboard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        seedRichFlipPhoneInventory(app)
        app.host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        val entry = CatalogScreenRegistry.BY_ID.getValue("inventory")
        val config = flipPhoneShellConfig()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = entry,
                config = config,
            )
        }
        advanceFrames()

        val listNode = composeRule.onNodeWithTag("inventory_content_list", useUnmergedTree = true).fetchSemanticsNode()
        val listVisibleHeight = visibleHeightDp(listNode)
        assertTrue(
            "Expected inventory_content_list visible height >= 120dp with recents and clipboard active, got ${listVisibleHeight}dp",
            listVisibleHeight >= 120f,
        )

        // Header controls, quick recents, and clipboard banner scroll inside inventory_content_list.
        composeRule.onNode(
            hasTestTag("inventory_search_input") and hasAnyAncestor(hasTestTag("inventory_content_list")),
            useUnmergedTree = true,
        ).assertExists()
        composeRule.onNode(
            hasTestTag("inventory_utility_row") and hasAnyAncestor(hasTestTag("inventory_content_list")),
            useUnmergedTree = true,
        ).assertExists()
        composeRule.onNode(
            hasTestTag("inventory_breadcrumb_row") and hasAnyAncestor(hasTestTag("inventory_content_list")),
            useUnmergedTree = true,
        ).assertExists()
        composeRule.onNode(
            hasTestTag("inventory_quick_recents_strip") and hasAnyAncestor(hasTestTag("inventory_content_list")),
            useUnmergedTree = true,
        ).assertExists()
        composeRule.onNode(
            hasTestTag("inventory_clipboard_bar") and hasAnyAncestor(hasTestTag("inventory_content_list")),
            useUnmergedTree = true,
        ).assertExists()

        val violations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = config,
        )
        assertTrue(
            "Expected zero layout invariant violations on flip phone inventory with recents & clipboard, got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpShellChromeKeypadGridKeepsUsableViewportWithRecentsAndClipboard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        seedRichFlipPhoneInventory(app)
        app.host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        val entry = CatalogScreenRegistry.BY_ID.getValue("inventory")
        val config = flipPhoneShellConfig()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = entry,
                config = config,
            )
        }
        advanceFrames()

        val gridNode = composeRule.onNodeWithTag("inventory_content_grid", useUnmergedTree = true).fetchSemanticsNode()
        val gridVisibleHeight = visibleHeightDp(gridNode)
        assertTrue(
            "Expected inventory_content_grid visible height >= 120dp with recents and clipboard active, got ${gridVisibleHeight}dp",
            gridVisibleHeight >= 120f,
        )

        composeRule.onNode(
            hasTestTag("inventory_search_input") and hasAnyAncestor(hasTestTag("inventory_content_grid")),
            useUnmergedTree = true,
        ).assertExists()
        composeRule.onNode(
            hasTestTag("inventory_quick_recents_strip") and hasAnyAncestor(hasTestTag("inventory_content_grid")),
            useUnmergedTree = true,
        ).assertExists()
        composeRule.onNode(
            hasTestTag("inventory_clipboard_bar") and hasAnyAncestor(hasTestTag("inventory_content_grid")),
            useUnmergedTree = true,
        ).assertExists()

        val violations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = config,
        )
        assertTrue(
            "Expected zero layout invariant violations on flip phone inventory grid, got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.isEmpty(),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpScrollAndDpadRevealFoldersClearly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        CatalogScreenRegistry.seedConnectedSessionBaseline(app)
        CatalogScreenRegistry.seedInventoryAndOutfitsFixture(app)
        app.host.reduceMotionEnabled.value = true
        app.host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snack,
                    LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
                ) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 354.dp)) {
                        InventoryScreen(host = app.host)
                    }
                    SnackbarHost(hostState = snack)
                }
            }
        }
        composeRule.waitForIdle()

        // Move focus via D-pad down from the search field and scroll folders into full view.
        composeRule.onNodeWithTag("inventory_search_input").requestFocus()
        composeRule.onNodeWithTag("inventory_search_input").performKeyInput {
            repeat(6) { pressKey(Key.DirectionDown) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_content_list")
            .performScrollToNode(hasText("Landmarks"))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Current Outfit").assertIsDisplayed()
        composeRule.onNodeWithText("Landmarks").assertIsDisplayed()

        val currentOutfitBounds = composeRule.onNodeWithText("Current Outfit").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Current Outfit row height >= 14dp when scrolled into view, got ${currentOutfitBounds.height}",
            currentOutfitBounds.height >= 14.dp,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpEmptyFolderKeepsHeaderScrollableAndReachable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        CatalogScreenRegistry.seedConnectedSessionBaseline(app)
        val rootId = UUID.fromString("10000000-0000-0000-0000-000000000010")
        val rootFolder = InventoryFolder(rootId, null, "My Inventory", 8, 1, 0)
        setSessionInventory(
            app.host.session,
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(rootId to rootFolder),
                items = linkedMapOf(rootId to emptyList()),
                loaded = setOf(rootId),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        val entry = CatalogScreenRegistry.BY_ID.getValue("inventory")
        val config = flipPhoneShellConfig()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = entry,
                config = config,
            )
        }
        advanceFrames()

        composeRule.onNodeWithTag("inventory_search_input").assertExists()
        composeRule.onNodeWithTag("inventory_breadcrumb_row").assertExists()

        // Verify the header is inside a vertically scrollable container in the empty state.
        val searchNode = composeRule.onNodeWithTag("inventory_search_input", useUnmergedTree = true).fetchSemanticsNode()
        var ancestor = searchNode.parent
        var hasVerticalScrollAncestor = false
        while (ancestor != null) {
            if (ancestor.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null) {
                hasVerticalScrollAncestor = true
                break
            }
            ancestor = ancestor.parent
        }
        assertTrue(
            "Expected empty folder state on compact viewport to wrap header and empty state in a vertically scrollable container",
            hasVerticalScrollAncestor,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpFindOriginalScrollsToTargetWithHeaderOffsetInListMode() {
        verifyFindOriginalScrollsWithHeaderOffset(InventoryLayoutMode.LIST)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpFindOriginalScrollsToTargetWithHeaderOffsetInGridMode() {
        verifyFindOriginalScrollsWithHeaderOffset(InventoryLayoutMode.GRID)
    }

    private fun verifyFindOriginalScrollsWithHeaderOffset(layoutMode: InventoryLayoutMode) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        host.prefs.inventoryLayoutMode = layoutMode.prefValue
        assertEquals(layoutMode.prefValue, host.prefs.inventoryLayoutModeOverride)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val rootId = UUID.fromString("40000000-0000-0000-0000-000000000001")
        val targetFolderId = UUID.fromString("40000000-0000-0000-0000-000000000002")
        val targetItems = (1..15).map { idx ->
            InventoryItem(
                id = UUID.fromString("41000000-0000-0000-0000-%012d".format(idx)),
                parentId = targetFolderId,
                name = "Target Item %02d".format(idx),
                description = "",
                assetId = UUID.fromString("42000000-0000-0000-0000-%012d".format(idx)),
                assetType = 7,
                invType = 7,
                creationDate = 1_700_000_000 + idx,
            )
        }
        val targetItem = targetItems[13] // Target Item 14 (far down the list)
        val linkItem = InventoryItem(
            id = UUID.fromString("43000000-0000-0000-0000-000000000001"),
            parentId = rootId,
            name = "Shortcut To Item 14",
            description = "",
            assetId = targetItem.id,
            assetType = 24,
            invType = 7,
            creationDate = 1_700_000_100,
        )
        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1, 2),
            targetFolderId to InventoryFolder(targetFolderId, rootId, "Archive", 7, 1, targetItems.size),
        )
        val items = linkedMapOf(
            rootId to listOf(linkItem),
            targetFolderId to targetItems,
        )
        setSessionInventory(
            host.session,
            InventoryState(
                rootId = rootId,
                folders = folders,
                items = items,
                loaded = folders.keys.toSet(),
            ),
        )

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snack,
                    LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
                ) {
                    InventoryScreen(host = host)
                    SnackbarHost(hostState = snack)
                }
            }
        }
        composeRule.waitForIdle()

        val listOrGridTag = if (layoutMode == InventoryLayoutMode.GRID) {
            "inventory_content_grid"
        } else {
            "inventory_content_list"
        }
        val actionsCd = AccessibleControlsDefaults.formatEntityActionLabel("Item actions", "Shortcut To Item 14")
        composeRule.onNodeWithTag(listOrGridTag)
            .performScrollToNode(hasText("Shortcut To Item 14"))
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(actionsCd).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_sheet_accordion_share_and_links")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_sheet_find_original")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Target Item 14").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_highlighted_row", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun tallPhone360dpPreservesPinnedHeaderOutsideList() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        CatalogScreenRegistry.seedConnectedSessionBaseline(app)
        CatalogScreenRegistry.seedInventoryAndOutfitsFixture(app)
        app.host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        val entry = CatalogScreenRegistry.BY_ID.getValue("inventory")
        val config = FormFactorMatrixConfig(
            name = "compact_phone_360dp_shell_chrome",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            postureKind = DevicePostureKind.FLAT,
            fontScale = 1.0f,
            useSplitHost = false,
            useShellChrome = true,
            keypadActive = false,
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = entry,
                config = config,
            )
        }
        advanceFrames()

        val listNode = composeRule.onNodeWithTag("inventory_content_list", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(
            "Expected inventory_content_list visible height >= 120dp on 360x800dp tall phone",
            visibleHeightDp(listNode) >= 120f,
        )

        val searchInsideList = composeRule
            .onAllNodes(
                hasTestTag("inventory_search_input") and hasAnyAncestor(hasTestTag("inventory_content_list")),
                useUnmergedTree = true,
            )
            .fetchSemanticsNodes()
        assertFalse(
            "Expected pinned header on 360x800dp tall phone (inventory_search_input should not be inside inventory_content_list)",
            searchInsideList.isNotEmpty(),
        )
    }
}
