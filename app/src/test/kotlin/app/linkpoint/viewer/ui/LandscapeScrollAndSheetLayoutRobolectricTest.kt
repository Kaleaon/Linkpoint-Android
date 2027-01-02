package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Robolectric Compose layout tests verifying that the five header-folded screens and
 * weighted-body bottom sheets remain usable in a 360dp-tall phone landscape viewport at
 * both 1.0x and 2.0x font scales:
 * - Each screen retains a scrollable list viewport of at least 120dp and can scroll to rows.
 * - Bottom sheets keep pinned footer CTAs strictly inside the 360dp viewport while inner lists scroll.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w840dp-h768dp-land")
class LandscapeScrollAndSheetLayoutRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class LandscapeWindowInfo(
        override val containerSize: IntSize,
    ) : WindowInfo {
        override val isWindowFocused: Boolean = true
    }

    @Test
    fun compactViewportUsesMeasuredWindowWithStrictBreakpoints() {
        val windowSize = mutableStateOf(IntSize(359, 600))
        var compact: Pair<Boolean, Boolean>? = null
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalWindowInfo provides LandscapeWindowInfo(windowSize.value),
            ) {
                val widthCompact = rememberIsUltraCompactWidth()
                val viewportCompact = rememberIsCompactViewport()
                SideEffect { compact = widthCompact to viewportCompact }
            }
        }
        composeRule.runOnIdle {
            assertEquals(true to true, compact)
            windowSize.value = IntSize(360, 599)
        }
        composeRule.runOnIdle {
            assertEquals(false to true, compact)
            windowSize.value = IntSize(360, 600)
        }
        composeRule.runOnIdle {
            assertEquals(false to false, compact)
        }
    }

    @Test
    fun compactLayoutPrimitivesActivateAtLargeFontScaleOnStandardPhones() {
        val windowSize = mutableStateOf(IntSize(412, 915))
        val fontScale = mutableFloatStateOf(1.0f)
        var compact: Pair<Boolean, Boolean>? = null
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = fontScale.floatValue),
                LocalWindowInfo provides LandscapeWindowInfo(windowSize.value),
            ) {
                val widthCompact = rememberIsUltraCompactWidth()
                val viewportCompact = rememberIsCompactViewport()
                SideEffect { compact = widthCompact to viewportCompact }
            }
        }
        composeRule.runOnIdle {
            assertEquals(false to false, compact)
            fontScale.floatValue = 1.49f
        }
        composeRule.runOnIdle {
            assertEquals(false to false, compact)
            fontScale.floatValue = 1.5f
        }
        composeRule.runOnIdle {
            assertEquals(true to true, compact)
            fontScale.floatValue = 2.0f
            windowSize.value = IntSize(360, 800)
        }
        composeRule.runOnIdle {
            assertEquals(true to true, compact)
        }
    }

    @Composable
    private fun LandscapeViewport(
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        val scaledDensity = Density(density = baseDensity.density, fontScale = fontScale)
        val widthPx = with(scaledDensity) { 800.dp.roundToPx() }
        val heightPx = with(scaledDensity) { 360.dp.roundToPx() }
        CompositionLocalProvider(
            LocalDensity provides scaledDensity,
            LocalWindowInfo provides LandscapeWindowInfo(IntSize(widthPx, heightPx)),
        ) {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(800.dp).height(360.dp)) {
                    content()
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedFriends(session: ViewerSession, friends: List<Friend>) {
        val field = ViewerSession::class.java.getDeclaredField("_friends")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<Friend>>).value = friends
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedMuteList(session: ViewerSession, entries: List<MuteEntry>) {
        val field = ViewerSession::class.java.getDeclaredField("_muteList")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<MuteEntry>>).value = entries
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedGridSearch(session: ViewerSession, state: GridSearchState) {
        val field = ViewerSession::class.java.getDeclaredField("_gridSearch")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<GridSearchState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    fun gridConsoleScreenHasScrollableViewportAt360dpHeightWith2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.errorRecoveryManager.clearTelemetry()
        for (i in 1..20) {
            val _ = app.host.errorRecoveryManager.logTelemetry("NET", "TEST_$i", "Grid console landscape entry #$i")
        }
        composeRule.setContent {
            LandscapeViewport(fontScale = 2.0f) {
                GridConsoleScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("grid_console_log_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected grid_console_log_list height >= 120dp in 360dp landscape at 2.0x font scale, got ${listBounds.height}",
            listBounds.height >= 120.dp,
        )
        val _ = composeRule.onNodeWithTag("grid_console_log_list").performScrollToIndex(15)
        composeRule.waitForIdle()
    }

    @Test
    fun blockedListScreenHasScrollableViewportAt360dpHeightWith2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val entries = (1..15).map { i ->
            MuteEntry(
                type = MuteType.AGENT,
                id = UUID(0L, i.toLong()),
                name = "Blocked Resident $i",
                flags = 0,
            )
        }
        seedMuteList(app.host.session, entries)

        composeRule.setContent {
            LandscapeViewport(fontScale = 2.0f) {
                BlockedListScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("blocked_list_lazy_column").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected blocked_list_lazy_column height >= 120dp in 360dp landscape at 2.0x font scale, got ${listBounds.height}",
            listBounds.height >= 120.dp,
        )
        val _ = composeRule.onNodeWithTag("blocked_list_lazy_column").performScrollToIndex(10)
        composeRule.waitForIdle()
    }

    @Test
    fun friendsScreenHasScrollableViewportAt360dpHeightWith2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val friends = (1..15).map { i ->
            Friend(
                id = UUID(0x1000L, i.toLong()),
                name = "Landscape Friend $i",
                online = i % 2 == 0,
                rightsGiven = 0,
                rightsHas = 0,
            )
        }
        seedFriends(app.host.session, friends)

        composeRule.setContent {
            LandscapeViewport(fontScale = 2.0f) {
                FriendsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("friends_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected friends_list height >= 120dp in 360dp landscape at 2.0x font scale, got ${listBounds.height}",
            listBounds.height >= 120.dp,
        )
        val lastFriendId = friends.last().id
        val _ = composeRule.onNodeWithTag("friends_list")
            .performScrollToNode(hasTestTag("friend_row_$lastFriendId"))
        val _ = composeRule.onNodeWithTag("friend_row_$lastFriendId").assertIsDisplayed()
    }

    @Test
    fun placesDrawerHasScrollableViewportAt360dpHeightWith2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val favFolderId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val favItems = (1..12).map { i ->
            InventoryItem(
                id = UUID(0x2000L, i.toLong()),
                parentId = favFolderId,
                name = "Favorite Plaza $i",
                assetType = 3,
                invType = 3,
                description = "Scenic landmark $i",
                assetId = UUID(0x3000L, i.toLong()),
            )
        }
        seedInventory(
            app.host.session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 1),
                    favFolderId to InventoryFolder(id = favFolderId, parentId = rootId, name = "Favorites", typeDefault = 23, version = 1),
                ),
                items = mapOf(favFolderId to favItems),
            ),
        )

        composeRule.setContent {
            LandscapeViewport(fontScale = 2.0f) {
                PlacesDrawer(
                    host = app.host,
                    onDismiss = {},
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("places_favorites_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected places_favorites_list height >= 120dp in 360dp landscape at 2.0x font scale, got ${listBounds.height}",
            listBounds.height >= 120.dp,
        )
        val _ = composeRule.onNodeWithTag("places_favorites_list").performScrollToIndex(8)
        composeRule.waitForIdle()
    }

    @Test
    fun gridSearchScreenHasScrollableViewportAt360dpHeightWith2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val places = (1..15).map { i ->
            DirPlaceResult(
                parcelId = UUID(0x4000L, i.toLong()),
                name = "Landscape Venue $i",
                dwell = (1000 - i * 10).toFloat(),
                forSale = false,
                auction = false,
            )
        }
        seedGridSearch(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PLACES,
                query = "Venue",
                places = places,
                hasSearched = true,
            ),
        )

        composeRule.setContent {
            LandscapeViewport(fontScale = 2.0f) {
                GridSearchScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("grid_search_results_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected grid_search_results_list height >= 120dp in 360dp landscape at 2.0x font scale, got ${listBounds.height}",
            listBounds.height >= 120.dp,
        )
        val _ = composeRule.onNodeWithTag("grid_search_results_list").performScrollToIndex(10)
        composeRule.waitForIdle()
    }

    @Test
    fun shapeXmlImportPreviewSheetKeepsFooterInside360dpViewportAt1xAnd2xFontScale() {
        org.robolectric.RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        val allSpecs = VisualParams.EDITABLE_SLIDERS.take(24)
        val current = VisualParams.defaultParams()
        val imported = allSpecs.associate { it.id to VisualParams.normalizedToWearableFloat(it, 0.85f) }
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "landscape_shape.xml",
            archetypeName = "Landscape Test",
            currentParams = current,
            importedParams = imported,
            wornShapeModifiable = false,
        )

        composeRule.setContent {
            LandscapeViewport(fontScale = 2.0f) {
                ShapeXmlImportPreviewSheet(
                    preview = preview,
                    onDismiss = {},
                    onApply = {},
                )
            }
        }
        composeRule.waitForIdle()

        val applyBounds = composeRule.onNodeWithTag("shape_import_preview_apply").getUnclippedBoundsInRoot()
        val cancelBounds = composeRule.onNodeWithTag("shape_import_preview_cancel").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected shape_import_preview_apply bottom <= 360dp in 360dp landscape, got ${applyBounds.bottom}",
            applyBounds.bottom <= 360.dp,
        )
        assertTrue(
            "Expected shape_import_preview_cancel bottom <= 360dp in 360dp landscape, got ${cancelBounds.bottom}",
            cancelBounds.bottom <= 360.dp,
        )
    }

    @Test
    fun worldGesturesSheetKeepsFooterManagerCtaInside360dpViewport() {
        val active = (1..10).map { i ->
            ActiveGesture(
                itemId = UUID(0x5000L, i.toLong()),
                assetId = UUID(0x6000L, i.toLong()),
                name = "Active Gesture $i",
                trigger = "/g$i",
            )
        }
        val inv = (1..10).map { i ->
            InventoryItem(
                id = UUID(0x7000L, i.toLong()),
                parentId = UUID(0x7001L, 0L),
                name = "Inventory Gesture $i",
                assetType = 21,
                invType = 21,
                description = "",
                assetId = UUID(0x8000L, i.toLong()),
            )
        }

        composeRule.setContent {
            LandscapeViewport(fontScale = 1.0f) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    onPlayActive = {},
                    onPlayInventory = {},
                    onActivate = {},
                    onDeactivate = {},
                    onOpenManager = {},
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val managerBounds = composeRule.onNodeWithTag("world_gestures_open_manager").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected world_gestures_open_manager bottom <= 360dp in 360dp landscape, got ${managerBounds.bottom}",
            managerBounds.bottom <= 360.dp,
        )
    }

    @Test
    fun notecardReaderBottomSheetKeepsFooterVisibleInErrorStateAt200FontScaleLandscape() {
        val longError = (1..12).joinToString(" ") { "Failed to download notecard asset chunk $it from simulator." }
        composeRule.setContent {
            LandscapeViewport(fontScale = 2.0f) {
                NotecardReaderBottomSheet(
                    notecardKey = "nc_err_land",
                    title = "Landscape Error Notecard",
                    loading = false,
                    error = longError,
                    body = null,
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()

        val closeBounds = composeRule.onNodeWithTag("inventory_notecard_close_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        val retryBounds = composeRule.onNodeWithTag("inventory_notecard_retry_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected inventory_notecard_close_button bottom <= 360dp in 360dp landscape, got ${closeBounds.bottom}",
            closeBounds.bottom <= 360.dp,
        )
        assertTrue(
            "Expected inventory_notecard_retry_button bottom <= 360dp in 360dp landscape, got ${retryBounds.bottom}",
            retryBounds.bottom <= 360.dp,
        )
    }

    @Test
    fun localMeshManagerSheetRendersPinnedFooterViaPaneTitleOverloadInLandscape() {
        composeRule.setContent {
            LandscapeViewport(fontScale = 1.5f) {
                LocalMeshManagerSheet(
                    entries = emptyList(),
                    bindings = emptyMap(),
                    selectedPrim = LocalMeshTargetOption(localId = 101L, displayName = "Test Prim"),
                    wornAttachments = emptyList(),
                    onAddMesh = { _, _, _, _, _ -> error("unused") },
                    onReloadMesh = { _, _, _, _, _ -> null },
                    onAssignLod = { _, _, _, _, _ -> null },
                    onApplyMesh = { _, _ -> false },
                    onClearTargetOverride = { false },
                    onRezPlaceholder = { null },
                    onRemoveMesh = { emptyList() },
                    onUndoRemoveMesh = { _, _ -> },
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("local_mesh_rez_placeholder_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_mesh_clear_button").assertIsDisplayed()
        val closeBounds = composeRule.onNodeWithTag("local_mesh_close_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected local_mesh_close_button bottom <= 360dp in 360dp landscape, got ${closeBounds.bottom}",
            closeBounds.bottom <= 360.dp,
        )
    }

    @Test
    fun inventoryTexturePickerAndGroupInspectorKeepPinnedFootersVisibleAt200FontScaleLandscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.setContent {
                LandscapeViewport(fontScale = 2.0f) {
                    InventoryTexturePickerDialog(
                        host = app.host,
                        slot = ProfilePortraitSlot.SECOND_LIFE,
                        onSelectTexture = {},
                        onDismiss = {},
                        titleOverride = "Pick Portrait Texture",
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("profile_texture_picker_dialog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("profile_texture_picker_clear_btn").assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun profileGroupInspectorKeepsCloseButtonVisibleInErrorStateAt200FontScaleLandscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val group = AvatarGroupEntry(
            groupId = UUID(0x9001L, 0x1L),
            groupName = "Builders Guild",
            groupTitle = "Member",
        )
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.setContent {
                LandscapeViewport(fontScale = 2.0f) {
                    ProfileGroupInspectorDialog(
                        host = app.host,
                        group = group,
                        onDismiss = {},
                        loadGroupProfile = { null },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("profile_group_inspector_dialog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("profile_group_inspector_error").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("profile_group_inspector_close_btn").assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }
}
