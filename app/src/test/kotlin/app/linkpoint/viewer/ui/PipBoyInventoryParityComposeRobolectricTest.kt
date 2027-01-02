package app.linkpoint.viewer.ui

import android.content.Context
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoyInventoryParityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingHapticView(context: Context) : FrameLayout(context) {
        val performedConstants = mutableListOf<Int>()

        override fun performHapticFeedback(feedbackConstant: Int): Boolean {
            performedConstants += feedbackConstant
            return true
        }
    }

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000501")
    private val gearFolderId = UUID.fromString("00000000-0000-4000-8000-000000000510")

    private val materialItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000001"),
        parentId = gearFolderId,
        name = "Brushed Brass PBR",
        assetType = InventoryActionLogic.ASSET_MATERIAL,
        invType = InventoryActionLogic.ASSET_MATERIAL,
        description = "Metallic PBR surface",
        assetId = UUID.fromString("51000000-0000-4000-8000-000000000001"),
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
    )
    private val gestureItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000002"),
        parentId = gearFolderId,
        name = "Vault Salute",
        assetType = InventoryActionLogic.ASSET_GESTURE,
        invType = InventoryActionLogic.ASSET_GESTURE,
        description = "Formal salute gesture",
        assetId = UUID.fromString("51000000-0000-4000-8000-000000000002"),
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
    )
    private val settingsItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000003"),
        parentId = gearFolderId,
        name = "Mojave Dusk Sky",
        assetType = InventoryActionLogic.ASSET_SETTINGS,
        invType = InventoryActionLogic.ASSET_SETTINGS,
        description = "Warm sunset EEP preset",
        assetId = UUID.fromString("51000000-0000-4000-8000-000000000003"),
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
    )

    private fun sampleState(recentTimestampSec: Int = 0): InventoryState {
        val recentMaterial = materialItem.copy(creationDate = recentTimestampSec)
        val recentGesture = gestureItem.copy(creationDate = recentTimestampSec)
        val recentSettings = settingsItem.copy(creationDate = recentTimestampSec)
        return InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                gearFolderId to InventoryFolder(gearFolderId, rootId, "Long Pip-Boy Equipment Locker Folder Name", -1, 1),
            ),
            items = linkedMapOf(
                gearFolderId to listOf(recentMaterial, recentGesture, recentSettings),
            ),
            loaded = setOf(rootId, gearFolderId),
        )
    }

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

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictions(host: ViewerHost) {
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply { isAccessible = true }
        (field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>).value =
            host.session.rlva.activeRestrictions()
    }

    @Test
    fun pipBoyInventoryLeadingHeaderItemCountTracksQuickRecentsPresence() {
        assertEquals(0, pipBoyInventoryLeadingHeaderItemCount(hasQuickRecents = false))
        assertEquals(1, pipBoyInventoryLeadingHeaderItemCount(hasQuickRecents = true))
        assertEquals(
            2,
            pipBoyInventoryLeadingHeaderItemCount(
                hasQuickRecents = false,
                hasTopThumbTabs = true,
                hasFoldedCommandBar = true,
            ),
        )
        assertEquals(
            5,
            pipBoyInventoryLeadingHeaderItemCount(
                hasQuickRecents = true,
                hasTopThumbTabs = true,
                hasFoldedCommandBar = true,
                hasSmartCollections = true,
                hasStatusBanners = true,
            ),
        )
    }

    @Test
    fun shouldShowPipBoyCompactInspectorDockHidesOnImeOrUnexpandableCompactHeader() {
        assertTrue(
            shouldShowPipBoyCompactInspectorDock(
                isSplitHostActive = false,
                imeOpen = false,
                compactHeaderFolded = false,
                canExpand = true,
            ),
        )
        assertTrue(
            shouldShowPipBoyCompactInspectorDock(
                isSplitHostActive = false,
                imeOpen = false,
                compactHeaderFolded = false,
                canExpand = false,
            ),
        )
        assertTrue(
            shouldShowPipBoyCompactInspectorDock(
                isSplitHostActive = false,
                imeOpen = false,
                compactHeaderFolded = true,
                canExpand = true,
            ),
        )
        assertFalse(
            shouldShowPipBoyCompactInspectorDock(
                isSplitHostActive = false,
                imeOpen = false,
                compactHeaderFolded = true,
                canExpand = false,
            ),
        )
        assertFalse(
            shouldShowPipBoyCompactInspectorDock(
                isSplitHostActive = false,
                imeOpen = true,
                compactHeaderFolded = false,
                canExpand = true,
            ),
        )
        assertFalse(
            shouldShowPipBoyCompactInspectorDock(
                isSplitHostActive = true,
                imeOpen = false,
                compactHeaderFolded = false,
                canExpand = true,
            ),
        )
    }

    @Test
    fun pipBoyAllTabShowsQuickRecentsStripAndHidesDuringSearch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        setSessionInventory(host.session, sampleState(recentTimestampSec = nowSec - 60))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("inventory_quick_recents_strip")).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("inventory_quick_recents_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_quick_recent_tile_${materialItem.id}").assertIsDisplayed()

        // Collapsing quick recents toggles visibility of the horizontal row.
        val _ = composeRule.onNodeWithTag("inventory_quick_recents_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(hasTestTag("inventory_quick_recents_row")).assertCountEquals(0)

        // Switching to Worn tab hides the quick recents strip.
        val _ = composeRule.onNodeWithTag("inventory_tab_worn").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(hasTestTag("inventory_quick_recents_strip")).assertCountEquals(0)
    }

    @Test
    fun pipBoyInspectorExposesPrimaryActionsForMaterialGestureAndSettingsRespectingRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        setSessionConnected(host.session, true)
        var target by mutableStateOf<InventoryTarget?>(InventoryTarget.Item(materialItem))
        var openedItem: InventoryItem? = null
        var editedGesture: InventoryItem? = null
        var appliedSettings: InventoryItem? = null

        try {
            host.setRlvaEnabled(false)
            host.session.rlva.clearAll()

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
                        onOpenItem = { openedItem = it },
                        onTeleportLandmark = {},
                        onAttachPicker = {},
                        onWearFolderOutfit = { _, _ -> },
                        onRemoveFolderOutfit = {},
                        onOpenMoreSheet = {},
                        onOutfitNotice = {},
                        onOutfitError = {},
                        onEditGesture = { editedGesture = it },
                        onApplySettingsLocally = { appliedSettings = it },
                    )
                }
            }
            composeRule.waitForIdle()

            // ASSET_MATERIAL shows primary OPEN button and invokes onOpenItem.
            val openBtn = composeRule.onNodeWithTag("inventory_pipboy_action_open")
                .assertIsDisplayed()
                .assertIsEnabled()
            assertTrue(
                "inventory_pipboy_action_open touch height must be >= 48.dp",
                with(composeRule.density) { openBtn.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
            val _ = openBtn.performClick()
            composeRule.waitForIdle()
            assertEquals(materialItem.id, openedItem?.id)

            // ASSET_GESTURE shows Edit Gesture and Play Gesture buttons.
            composeRule.runOnIdle { target = InventoryTarget.Item(gestureItem) }
            composeRule.waitForIdle()
            val editGestureBtn = composeRule.onNodeWithTag("inventory_pipboy_action_edit_gesture")
                .assertIsDisplayed()
                .assertIsEnabled()
            assertTrue(
                "inventory_pipboy_action_edit_gesture touch height must be >= 48.dp",
                with(composeRule.density) { editGestureBtn.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
            val _ = editGestureBtn.performClick()
            val playGestureBtn = composeRule.onNodeWithTag("inventory_pipboy_action_play_gesture")
                .assertIsDisplayed()
                .assertIsEnabled()
            assertTrue(
                "inventory_pipboy_action_play_gesture touch height must be >= 48.dp",
                with(composeRule.density) { playGestureBtn.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
            composeRule.waitForIdle()
            assertEquals(gestureItem.id, editedGesture?.id)

            // ASSET_SETTINGS shows Apply Only to Myself enabled when RLVa does not lock environment.
            composeRule.runOnIdle { target = InventoryTarget.Item(settingsItem) }
            composeRule.waitForIdle()
            val applySettingsBtn = composeRule.onNodeWithTag("inventory_pipboy_action_apply_settings")
                .assertIsDisplayed()
                .assertIsEnabled()
            assertTrue(
                "inventory_pipboy_action_apply_settings touch height must be >= 48.dp",
                with(composeRule.density) { applySettingsBtn.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
            val _ = applySettingsBtn.performClick()
            composeRule.waitForIdle()
            assertEquals(settingsItem.id, appliedSettings?.id)

            // Locking environment via RLVa (@setenv=n) disables the apply button and sets state description.
            val lockSource = UUID.fromString("90000000-0000-4000-8000-000000000099")
            composeRule.runOnIdle {
                host.setRlvaEnabled(true)
                val _ = host.session.rlva.processCommand(lockSource, "Collar", "@setenv=n")
                syncRlvaRestrictions(host)
            }
            composeRule.waitForIdle()
            val expectedLockedDesc = app.getString(UiComponentsR.string.world_phototools_sky_env_locked_rlva)
            val _ = composeRule.onNodeWithTag("inventory_pipboy_action_apply_settings")
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedLockedDesc))
        } finally {
            host.session.rlva.clearAll()
            syncRlvaRestrictions(host)
            host.setRlvaEnabled(false)
        }
    }

    @Test
    fun pipBoyThumbTabsAutoScrollProgrammaticallySelectedOffScreenTabIntoView() {
        val entries = listOf(
            SubViewEntry("all", "All"),
            SubViewEntry("recent", "Recent"),
            SubViewEntry("worn", "Worn"),
            SubViewEntry("inbox", "Inbox"),
            SubViewEntry("marketplace", "Marketplace"),
            SubViewEntry("library", "Library"),
        )
        var activeSubId by mutableStateOf("all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                Box(modifier = Modifier.width(220.dp)) {
                    PipBoyInventoryThumbTabs(
                        entries = entries,
                        activeSubId = activeSubId,
                        inboxCount = 2,
                        onSelect = { activeSubId = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialLibraryBounds = composeRule.onNodeWithTag("inventory_tab_library").getBoundsInRoot()
        assertTrue(
            "Expected library tab to start off-screen to the right of 220dp viewport",
            initialLibraryBounds.right > 220.dp,
        )

        // Programmatically select the off-screen library tab.
        composeRule.runOnIdle { activeSubId = "library" }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_tab_library")
            .assertIsSelected()
            .assertIsDisplayed()
        val scrolledLibraryBounds = composeRule.onNodeWithTag("inventory_tab_library").getBoundsInRoot()
        assertTrue(
            "Expected library tab to scroll into 220dp viewport (bounds=$scrolledLibraryBounds)",
            scrolledLibraryBounds.left < 220.dp && scrolledLibraryBounds.right <= 224.dp,
        )
    }

    @Test
    fun gridMultiSelectTilesEmitPipBoyToggleHapticsAndStaySilentInClassic() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        val folder = inv.folders.getValue(gearFolderId)
        val recordingView = RecordingHapticView(app)
        var folderSelected by mutableStateOf(false)
        var itemSelected by mutableStateOf(false)
        var usePipBoy by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalView provides recordingView,
                LocalHapticsEnabled provides true,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = if (usePipBoy) LayoutPacks.PIP_BOY else LayoutPacks.DEFAULT,
                ) {
                    Column(modifier = Modifier.width(200.dp)) {
                        FolderGridCard(
                            host = host,
                            folder = folder,
                            inv = inv,
                            showLocation = false,
                            isMultiSelectMode = true,
                            isSelected = folderSelected,
                            onOpen = {},
                            onOpenActions = {},
                            onToggleSelect = { folderSelected = !folderSelected },
                        )
                        ItemGridCard(
                            host = host,
                            item = materialItem,
                            inv = inv,
                            showLocation = false,
                            isMultiSelectMode = true,
                            isSelected = itemSelected,
                            onPrimaryTap = {},
                            onOpenActions = {},
                            onToggleSelect = { itemSelected = !itemSelected },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val toggleOn = LinkpointHaptics.resolveConstant(HapticEffect.TOGGLE_ON)
        val toggleOff = LinkpointHaptics.resolveConstant(HapticEffect.TOGGLE_OFF)

        val _ = composeRule.onNodeWithTag("inventory_grid_folder_${folder.id}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_grid_folder_${folder.id}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_grid_item_${materialItem.id}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_grid_item_${materialItem.id}").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(toggleOn, toggleOff, toggleOn, toggleOff), recordingView.performedConstants)

        // Switching to Classic layout must keep grid toggle silent.
        recordingView.performedConstants.clear()
        composeRule.runOnIdle { usePipBoy = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_grid_folder_${folder.id}").performClick()
        val _ = composeRule.onNodeWithTag("inventory_grid_item_${materialItem.id}").performClick()
        composeRule.waitForIdle()
        assertTrue("Classic grid multi-select should not emit Pip-Boy haptics", recordingView.performedConstants.isEmpty())
    }

    @Test
    fun pipBoyRowsWideInspectorHeaderAndStackedRailLinkGaugeStayReadableAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        val longFolder = inv.folders.getValue(gearFolderId)
        val longItem = materialItem.copy(name = "Experimental Enclave Power Armor Mk II Helmet")
        val longSubtitle = "Material · Gear Locker · Received 2 minutes ago in Sandbox Region"

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Column(modifier = Modifier.width(320.dp)) {
                        PipBoyFolderRow(
                            folder = longFolder,
                            parentPath = null,
                            showSuitcaseBadge = false,
                            isUserProtected = false,
                            isMultiSelectMode = false,
                            isSelected = false,
                            isPipBoyInverted = false,
                            busy = false,
                            onOpenActions = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PipBoyItemRow(
                            item = longItem,
                            subtitle = longSubtitle,
                            leadingIcon = null,
                            isWorn = false,
                            isAttached = false,
                            hasWornWearable = false,
                            isMultiSelectMode = false,
                            isSelected = false,
                            isPipBoyInverted = false,
                            busy = false,
                            onOpenActions = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PipBoyInventoryInspectorPane(
                            target = InventoryTarget.Item(longItem),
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
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Verify folder row, item row title, and item subtitle wrap across 2 lines instead of capping at 1.
        fun lineCountOf(text: String): Int {
            val node = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            val _ = action?.invoke(results)
            return results.firstOrNull()?.lineCount ?: 0
        }

        assertTrue("Folder title should wrap to 2 lines at 1.5x font scale", lineCountOf(longFolder.name) >= 2)
        assertTrue("Item title should wrap to 2 lines at 1.5x font scale", lineCountOf(longItem.name) >= 2)
        assertTrue("Item subtitle should wrap to 2 lines at 1.5x font scale", lineCountOf(longSubtitle) >= 2)

        // Wide inspector header heading and target name both have non-zero width via Modifier.weight.
        val headingText = app.getString(FeatureInventoryR.string.inventory_pipboy_inspector_heading)
        val headingBounds = composeRule.onNodeWithText(headingText).getBoundsInRoot()
        val targetBounds = composeRule.onNodeWithText(longItem.name.uppercase(Locale.getDefault())).getBoundsInRoot()
        assertTrue("Inspector heading must keep positive width", headingBounds.width > 40.dp)
        assertTrue("Inspector target name must keep positive width", targetBounds.width > 40.dp)
    }

    @Test
    fun pipBoyStartRailStacksLinkLabelAboveStatusAtTwoXFontScaleWhileWideBarRemainsHorizontal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPresenceStatus(PresenceStatus.ONLINE)

        // Compact-height landscape triggers the narrow start rail (PipBoyRailTelemetryBlock) with stacked = true.
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Inventory",
                    subtitle = "Connected",
                    balance = "L$ 1,250",
                    isWide = true,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.INVENTORY,
                    onSelectDestination = {},
                )
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                    Box(modifier = Modifier.requiredSize(width = 720.dp, height = 420.dp)) {
                        PipBoyConsoleShell(state) { Text("Rail body") }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val linkLabel = app.getString(R.string.shell_design_pack_link)
        val onlineLabel = app.getString(FeatureSocialR.string.presence_status_online).uppercase(Locale.getDefault())
        val inStartRail = hasAnyAncestor(hasTestTag("shell_pipboy_start_rail"))
        val linkBounds = composeRule.onNode(inStartRail and hasText(linkLabel), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val statusBounds = composeRule.onNode(inStartRail and hasText(onlineLabel), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected LINK label ($linkBounds) to stack above ONLINE status ($statusBounds) in start rail",
            statusBounds.top >= linkBounds.bottom - 1.dp,
        )
        assertFalse(
            "Status label in stacked rail cell must not collapse to zero height",
            statusBounds.height <= 0.dp,
        )
    }

    private fun testInventoryUiState(): InventoryUiState = InventoryUiState(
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

    @Test
    fun pipBoyMultiWindowShowsCrossPaneBulkActionsAndTargetBannerAndClearsOnClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.inventoryNavigation.reset()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)

        val stashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000520")
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                gearFolderId to InventoryFolder(gearFolderId, rootId, "Gear Locker", -1, 1),
                stashFolderId to InventoryFolder(stashFolderId, rootId, "Vault Stash", -1, 1),
            ),
            items = linkedMapOf(
                gearFolderId to listOf(materialItem, gestureItem),
                stashFolderId to emptyList(),
            ),
            loaded = setOf(rootId, gearFolderId, stashFolderId),
        )
        setSessionInventory(host.session, inv)
        setSessionConnected(host.session, true)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.inventoryNavigation.navigateToAllPath(listOf(gearFolderId), recordHistory = false)
        val _ = host.inventoryPaneCoordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(path = listOf(stashFolderId), currentFolderId = stashFolderId)
        }

        var showSecondary by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                Column(modifier = Modifier.requiredSize(width = 400.dp, height = 860.dp)) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("pipboy_primary_pane"),
                    ) {
                        InventoryScreen(
                            host = host,
                            instanceId = InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID,
                        )
                    }
                    if (showSecondary) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("pipboy_secondary_pane"),
                        ) {
                            InventoryScreen(
                                host = host,
                                instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val inPrimary = hasAnyAncestor(hasTestTag("pipboy_primary_pane"))
        val inSecondary = hasAnyAncestor(hasTestTag("pipboy_secondary_pane"))
        val expectedSecondaryBannerText = app.getString(FeatureInventoryR.string.inventory_target_folder_banner, "Vault Stash")

        // Both mounted Pip-Boy panes initially display target folder banners.
        composeRule.onAllNodesWithTag("inventory_target_folder_banner").assertCountEquals(2)
        val _ = composeRule.onNode(inSecondary and hasText(expectedSecondaryBannerText), useUnmergedTree = true)
            .assertIsDisplayed()

        // Long-press an item in pane 1 to enter multi-select mode.
        val _ = composeRule.onNode(inPrimary and hasText(materialItem.name), useUnmergedTree = true)
            .performTouchInput { longClick() }
        composeRule.waitForIdle()

        // Pane 1 shows cross-pane Move, Copy, and Link buttons with >= 48dp touch targets.
        val _ = composeRule.onNode(inPrimary and hasTestTag("inventory_bulk_move_to_other_pane"))
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNode(inPrimary and hasTestTag("inventory_bulk_copy_to_other_pane"))
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNode(inPrimary and hasTestTag("inventory_bulk_link_to_other_pane"))
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)

        // Pane 2 retains its target folder banner naming its active folder.
        val _ = composeRule.onNode(inSecondary and hasTestTag("inventory_target_folder_banner"))
            .assertIsDisplayed()
        val _ = composeRule.onNode(inSecondary and hasText(expectedSecondaryBannerText), useUnmergedTree = true)
            .assertIsDisplayed()

        // Clearing selection removes the cross-pane bulk buttons from pane 1.
        val _ = composeRule.onNode(inPrimary and hasTestTag("inventory_multi_select_close"))
            .performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("inventory_bulk_move_to_other_pane").assertCountEquals(0)
        composeRule.onAllNodesWithTag("inventory_bulk_copy_to_other_pane").assertCountEquals(0)
        composeRule.onAllNodesWithTag("inventory_bulk_link_to_other_pane").assertCountEquals(0)
        composeRule.onAllNodesWithTag("inventory_target_folder_banner").assertCountEquals(2)

        // Closing the second Pip-Boy window removes the target banner from pane 1.
        composeRule.runOnIdle { showSecondary = false }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("inventory_target_folder_banner").assertCountEquals(0)
    }

    @Test
    fun pipBoyCrossPaneBulkButtonsInvokeMoveCopyAndLinkCallbacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val stashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000521")
        val stashFolder = InventoryFolder(stashFolderId, rootId, "Vault Stash", -1, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                gearFolderId to InventoryFolder(gearFolderId, rootId, "Gear Locker", -1, 1),
                stashFolderId to stashFolder,
            ),
            items = linkedMapOf(
                gearFolderId to listOf(materialItem),
                stashFolderId to emptyList(),
            ),
            loaded = setOf(rootId, gearFolderId, stashFolderId),
        )
        val targetPane = InventoryOtherPaneTarget(
            instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
            displayLabel = "Vault Stash",
            folder = stashFolder,
        )
        val uiState = testInventoryUiState().apply {
            selectionState = InventorySelectionState(
                isMultiSelectMode = true,
                selectedIds = setOf(materialItem.id),
            )
        }
        val selectedTargets = listOf(InventoryTarget.Item(materialItem))
        val filterState = InventoryFilterState(tab = InventoryTab.ALL)
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = emptyList(),
            items = listOf(materialItem),
            isRecentView = false,
            unloadedFolderCount = 0,
        )
        val movedTargets = mutableListOf<InventoryOtherPaneTarget>()
        val copiedTargets = mutableListOf<InventoryOtherPaneTarget>()
        val linkedTargets = mutableListOf<InventoryOtherPaneTarget>()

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
                    path = listOf(rootId, gearFolderId),
                    libraryPath = emptyList(),
                    onPathChange = {},
                    onLibraryPathChange = {},
                    filterQuery = "",
                    onFilterQueryChange = {},
                    nowEpochSec = 0L,
                    isLibraryTab = false,
                    filterState = filterState,
                    hasActiveSearch = false,
                    libraryRoot = null,
                    activePath = listOf(rootId, gearFolderId),
                    libraryMissing = false,
                    current = gearFolderId,
                    currentFolder = inv.folders[gearFolderId],
                    visible = visible,
                    tabContext = InventoryActionLogic.resolveTabFolderContext(
                        state = inv,
                        tab = InventoryTab.ALL,
                        allTabFolderId = gearFolderId,
                        visible = visible,
                    ),
                    folders = emptyList(),
                    items = listOf(materialItem),
                    totalCount = 1,
                    indexedCount = 1,
                    isLoaded = true,
                    inventoryClipboard = emptyList(),
                    selectedTargets = selectedTargets,
                    bulkCaps = InventoryBulkCapabilities(canMove = true),
                    activeSubView = "all",
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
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
                    otherPaneTarget = targetPane,
                    isTargetForOtherPane = false,
                    currentFolderDisplayName = "Gear Locker",
                    onMoveSelectionToOtherPane = { movedTargets += it },
                    onCopySelectionToOtherPane = { copiedTargets += it },
                    onLinkSelectionToOtherPane = { linkedTargets += it },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_bulk_move_to_other_pane")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("inventory_bulk_copy_to_other_pane")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("inventory_bulk_link_to_other_pane")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(targetPane), movedTargets)
        assertEquals(listOf(targetPane), copiedTargets)
        assertEquals(listOf(targetPane), linkedTargets)
    }

    @Test
    fun pipBoyCompactViewportReportsTargetBannerHeightAndResetsWhenHidden() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        val uiState = testInventoryUiState()
        val filterState = InventoryFilterState(tab = InventoryTab.ALL)
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = emptyList(),
            items = listOf(materialItem),
            isRecentView = false,
            unloadedFolderCount = 0,
        )
        var isTargetForOtherPane by mutableStateOf(true)
        var reportedHeight by mutableStateOf((-1).dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                Column(modifier = Modifier.requiredSize(width = 360.dp, height = 340.dp)) {
                    InventoryContentListSection(
                        host = host,
                        uiState = uiState,
                        enableCrossPaneDrag = false,
                        inv = inv,
                        wornWearables = emptyMap(),
                        wornAttachmentIds = emptySet(),
                        isOutfitMutationBusy = false,
                        listState = rememberLazyListState(),
                        gridState = rememberLazyGridState(),
                        path = listOf(rootId, gearFolderId),
                        libraryPath = emptyList(),
                        onPathChange = {},
                        onLibraryPathChange = {},
                        filterQuery = "",
                        onFilterQueryChange = {},
                        nowEpochSec = 0L,
                        isLibraryTab = false,
                        filterState = filterState,
                        libraryRoot = null,
                        clearActiveSelection = {},
                        clearSearchAndFilters = {},
                        onRetryInventoryLoad = {},
                        selectedTargets = emptyList(),
                        bulkCaps = InventoryBulkCapabilities(),
                        runBulkOperation = { _, _, _ -> },
                        visible = visible,
                        folders = emptyList(),
                        items = listOf(materialItem),
                        handlePrimaryItemTap = {},
                        isTargetForOtherPane = isTargetForOtherPane,
                        currentFolderName = "Vault Stash",
                        onBulkActionBarHeightChanged = { reportedHeight = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val bannerBounds = composeRule.onNodeWithTag("inventory_target_folder_banner")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected target banner height ($reportedHeight) to be reported > 0.dp",
            reportedHeight > 0.dp,
        )
        assertTrue(
            "Expected reported height ($reportedHeight) to match measured banner height (${bannerBounds.height})",
            kotlin.math.abs((reportedHeight - bannerBounds.height).value) <= 1f,
        )

        // Verify compact inspector budget reserves the reported banner height without clipping.
        val budgetWithBanner = computePipBoyCompactInspectorBudget(
            availableHeight = 340.dp,
            reservedSiblingHeight = reportedHeight,
        )
        assertTrue(
            "Reserved target banner height must leave >= 120.dp for list",
            340.dp - reportedHeight - budgetWithBanner.maxDockHeight >= DEFAULT_MIN_PANE_SIZE_DP.dp,
        )

        // Hiding the target banner resets the reported bottom height back to 0.dp.
        composeRule.runOnIdle { isTargetForOtherPane = false }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("inventory_target_folder_banner").assertCountEquals(0)
        assertEquals(0.dp, reportedHeight)
    }
}
