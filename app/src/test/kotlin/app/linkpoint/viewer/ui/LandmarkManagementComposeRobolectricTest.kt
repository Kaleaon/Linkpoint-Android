package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class LandmarkManagementComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldMapLandmarksPanelOverflowMenuDispatchesShareEditDeleteAndEnforces48DpTarget() {
        val writableId = UUID.randomUUID()
        val libraryId = UUID.randomUUID()
        val writableLm = ResolvedLandmark(
            itemId = writableId,
            assetId = UUID.randomUUID(),
            name = "Ahern Plaza",
            description = "Central hub",
            isFavorite = true,
            regionHandle = MapTiles.regionHandle(1000, 1000),
            regionName = "Ahern",
            gridX = 1000,
            gridY = 1000,
            localX = 128f,
            localY = 128f,
            localZ = 25f,
            status = ResolvedLandmark.Status.RESOLVED,
        )
        val libraryLm = ResolvedLandmark(
            itemId = libraryId,
            assetId = UUID.randomUUID(),
            name = "Library Hub",
            description = "Read-only",
            isFavorite = false,
            regionHandle = MapTiles.regionHandle(1001, 1000),
            regionName = "Welcome Island",
            gridX = 1001,
            gridY = 1000,
            status = ResolvedLandmark.Status.RESOLVED,
        )

        var shared: ResolvedLandmark? = null
        var edited: ResolvedLandmark? = null
        var deleted: ResolvedLandmark? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapLandmarksPanel(
                    landmarks = listOf(writableLm, libraryLm),
                    onLocateLandmark = {},
                    onTeleportLandmark = {},
                    onRefreshLandmarks = {},
                    onShareSlurl = { shared = it },
                    onEditLandmark = { edited = it },
                    onDeleteLandmark = { deleted = it },
                    canMutateLandmark = { it.itemId != libraryId },
                )
            }
        }

        val writableMore = composeRule.onNodeWithTag("world_map_landmark_more_$writableId")
        val _ = writableMore.assertIsDisplayed()
        val _ = writableMore.assertWidthIsAtLeast(48.dp)
        val _ = writableMore.assertHeightIsAtLeast(48.dp)

        // Share SLurl
        val _ = writableMore.performClick()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_share_$writableId").performClick()
        assertEquals(writableId, shared?.itemId)

        // Edit
        val _ = writableMore.performClick()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_edit_$writableId")
            .assertIsEnabled()
            .performClick()
        assertEquals(writableId, edited?.itemId)

        // Delete
        val _ = writableMore.performClick()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_delete_$writableId")
            .assertIsEnabled()
            .performClick()
        assertEquals(writableId, deleted?.itemId)

        // Read-only library landmark disables Edit and Delete while keeping Share SLurl enabled
        val libraryMore = composeRule.onNodeWithTag("world_map_landmark_more_$libraryId")
        val _ = libraryMore.performClick()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_share_$libraryId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_edit_$libraryId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_delete_$libraryId").assertIsNotEnabled()
    }

    @Test
    fun editLandmarkDialogSanitizesNameAndDescriptionAndDisablesBlankSave() {
        var savedName: String? = null
        var savedDesc: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EditLandmarkDialog(
                    initialName = "Old Name",
                    initialDescription = "Old Desc",
                    enabled = true,
                    onDismiss = {},
                    onSave = { n, d ->
                        savedName = n
                        savedDesc = d
                    },
                )
            }
        }

        val saveBtn = composeRule.onNodeWithTag("landmark_edit_save_button")
        val _ = saveBtn.assertHeightIsAtLeast(48.dp)
        val _ = saveBtn.assertIsEnabled()

        val nameField = composeRule.onNodeWithTag("landmark_edit_name_input")
        nameField.performTextClearance()
        val _ = saveBtn.assertIsNotEnabled()

        nameField.performTextInput("  New Haven  ")
        val descField = composeRule.onNodeWithTag("landmark_edit_description_input")
        descField.performTextClearance()
        descField.performTextInput("  Great sunset spot  ")

        val _ = saveBtn.assertIsEnabled().performClick()
        assertEquals("New Haven", savedName)
        assertEquals("Great sunset spot", savedDesc)
    }

    @Test
    fun confirmDestructiveDialogForLandmarkDeletionDispatchesConfirmWith48DpTargets() {
        var confirmed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ConfirmDestructiveDialog(
                    title = "Delete Landmark?",
                    message = "Move \"Ahern Plaza\" to Trash?",
                    confirmLabel = "Delete",
                    confirmTestTag = "places_delete_landmark_confirm",
                    dismissTestTag = "places_delete_landmark_dismiss",
                    onConfirm = { confirmed = true },
                    onDismiss = {},
                )
            }
        }

        val confirmBtn = composeRule.onNodeWithTag("places_delete_landmark_confirm")
        val dismissBtn = composeRule.onNodeWithTag("places_delete_landmark_dismiss")
        val _ = confirmBtn.assertHeightIsAtLeast(48.dp)
        val _ = dismissBtn.assertHeightIsAtLeast(48.dp)
        val _ = confirmBtn.performClick()
        assertTrue(confirmed)
    }

    @Test
    fun placesLandmarkRowOverflowMenuExposesAllFiveActionsAndEnforces48DpAndGuards() {
        val folderId = UUID.randomUUID()
        val writableItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Ahern Plaza",
            assetType = 3,
            invType = 3,
            description = "Ahern (128, 128, 30)",
            assetId = UUID.randomUUID(),
        )
        val libraryItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Library Hub",
            assetType = 3,
            invType = 3,
            description = "Welcome Island (128, 128, 25)",
            assetId = UUID.randomUUID(),
        )

        val writableResolved = ResolvedLandmarkDestination(
            destination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 30),
            slurl = "secondlife://Ahern/128/128/30",
        )

        var teleported = false
        var toggledPin = false
        var copiedSlurl = false
        var sharedQr = false
        var showedOnMap = false
        var renamed = false
        var deleted = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    PlacesLandmarkRow(
                        item = writableItem,
                        isPinned = true,
                        canTeleport = true,
                        canTogglePin = true,
                        canEdit = true,
                        canDelete = true,
                        onTeleport = { teleported = true },
                        onTogglePin = { toggledPin = true },
                        onCopySlurl = { copiedSlurl = true },
                        onShareSlurl = { sharedQr = true },
                        onPreviewOnMap = { showedOnMap = true },
                        onEdit = { renamed = true },
                        onDelete = { deleted = true },
                        resolvedDestination = writableResolved,
                    )
                    PlacesLandmarkRow(
                        item = libraryItem,
                        isPinned = false,
                        canTeleport = false,
                        canTogglePin = false,
                        canEdit = false,
                        canDelete = false,
                        onTeleport = {},
                        onTogglePin = {},
                        onCopySlurl = {},
                        onShareSlurl = {},
                        onPreviewOnMap = {},
                        onEdit = {},
                        onDelete = {},
                    )
                }
            }
        }

        // Card container is non-clickable and displays resolved region coordinates
        val rowNode = composeRule.onNodeWithTag("places_landmark_row_${writableItem.id}")
        val _ = rowNode.assertIsDisplayed().assertHasNoClickAction()
        val coordsNode = composeRule.onNodeWithTag("places_landmark_coords_${writableItem.id}", useUnmergedTree = true)
        val _ = coordsNode.assertIsDisplayed().assertTextEquals("Ahern (128, 128, 30)")
        val _ = coordsNode.performClick()
        assertFalse(teleported)

        // Explicit footer buttons: Teleport, Show on Map, Copy SLurl (>= 48.dp)
        val teleportBtn = composeRule.onNodeWithTag("places_landmark_action_teleport_${writableItem.id}")
        val _ = teleportBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsEnabled().performClick()
        assertTrue(teleported)

        val mapBtn = composeRule.onNodeWithTag("places_landmark_action_map_${writableItem.id}")
        val _ = mapBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsEnabled().performClick()
        assertTrue(showedOnMap)

        val copySlurlBtn = composeRule.onNodeWithTag("places_landmark_action_copy_slurl_${writableItem.id}")
        val _ = copySlurlBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsEnabled().performClick()
        assertTrue(copiedSlurl)

        // Header controls: Star pin toggle and MoreVert (>= 48.dp)
        val pinBtn = composeRule.onNodeWithTag("places_pin_toggle_${writableItem.id}")
        val _ = pinBtn.assertWidthIsAtLeast(48.dp)
        val _ = pinBtn.assertHeightIsAtLeast(48.dp)
        val _ = pinBtn.performClick()
        assertTrue(toggledPin)

        val moreBtn = composeRule.onNodeWithTag("places_landmark_more_${writableItem.id}")
        val _ = moreBtn.assertWidthIsAtLeast(48.dp)
        val _ = moreBtn.assertHeightIsAtLeast(48.dp)

        // Secondary actions in MoreVert: Share QR, Rename, Delete
        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_share_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(sharedQr)

        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_edit_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(renamed)

        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_delete_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(deleted)

        // Disconnected / read-only Library card disables Teleport, pin, Rename, and Delete
        // while keeping Show on Map, Copy SLurl, and Share QR enabled
        val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_${libraryItem.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_map_${libraryItem.id}").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_copy_slurl_${libraryItem.id}").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_pin_toggle_${libraryItem.id}").assertIsNotEnabled()
        val libraryMore = composeRule.onNodeWithTag("places_landmark_more_${libraryItem.id}")
        val _ = libraryMore.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_share_${libraryItem.id}").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_edit_${libraryItem.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_delete_${libraryItem.id}").assertIsNotEnabled()
    }

    @Test
    fun placesLandmarkRowHidesFooterActionsInReorderMode() {
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Favorite Plaza",
            assetType = 3,
            invType = 3,
            description = "Pinned spot",
            assetId = UUID.randomUUID(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PlacesLandmarkRow(
                    item = item,
                    isPinned = true,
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
                    reorderMode = true,
                    canMoveUp = false,
                    canMoveDown = true,
                    onMoveUp = {},
                    onMoveDown = {},
                )
            }
        }

        composeRule.onNodeWithTag("places_landmark_action_teleport_${item.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("places_landmark_action_map_${item.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("places_landmark_action_copy_slurl_${item.id}").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("places_favorite_move_up_${item.id}")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("places_favorite_move_down_${item.id}")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
    }

    @Test
    fun placesLandmarkTileCardEnforcesCompactHeightTouchTargetsAndOverflowActions() {
        val writableItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Ahern Central Plaza",
            assetType = 3,
            invType = 3,
            description = "Sandbox and welcome hub",
            assetId = UUID.randomUUID(),
        )
        val libraryItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Library Welcome",
            assetType = 3,
            invType = 3,
            description = "Read-only",
            assetId = UUID.randomUUID(),
        )
        val writableResolved = ResolvedLandmarkDestination(
            destination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 30),
            slurl = "secondlife://Ahern/128/128/30",
        )
        var teleported = false
        var toggledPin = false
        var showedOnMap = false
        var copiedSlurl = false
        var sharedQr = false
        var moved = false
        var renamed = false
        var deleted = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Column(modifier = Modifier.width(204.dp)) {
                    PlacesLandmarkTileCard(
                        item = writableItem,
                        isPinned = true,
                        canTeleport = true,
                        canTogglePin = true,
                        canEdit = true,
                        canDelete = true,
                        canMove = true,
                        folderPathLabel = "Landmarks / Hangouts",
                        resolvedDestination = writableResolved,
                        onTeleport = { teleported = true },
                        onTogglePin = { toggledPin = true },
                        onCopySlurl = { copiedSlurl = true },
                        onShareSlurl = { sharedQr = true },
                        onPreviewOnMap = { showedOnMap = true },
                        onEdit = { renamed = true },
                        onMove = { moved = true },
                        onDelete = { deleted = true },
                    )
                    PlacesLandmarkTileCard(
                        item = libraryItem,
                        isPinned = false,
                        canTeleport = false,
                        canTogglePin = false,
                        canEdit = false,
                        canDelete = false,
                        canMove = false,
                        onTeleport = {},
                        onTogglePin = {},
                        onCopySlurl = {},
                        onShareSlurl = {},
                        onPreviewOnMap = {},
                        onEdit = {},
                        onMove = {},
                        onDelete = {},
                    )
                }
            }
        }

        val tileNode = composeRule.onNodeWithTag("places_landmark_row_${writableItem.id}")
        val _ = tileNode.assertIsDisplayed().assertHasNoClickAction()
        val libraryTileHeight = composeRule.onNodeWithTag("places_landmark_row_${libraryItem.id}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .height
        assertTrue("Compact tile card must stay under 140dp tall (actual=$libraryTileHeight)", libraryTileHeight < 140.dp)

        val _ = composeRule.onNodeWithTag("places_landmark_title_${writableItem.id}", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_landmark_coords_${writableItem.id}", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("Ahern (128, 128, 30)")
        val _ = composeRule.onNodeWithTag("places_landmark_path_${writableItem.id}", useUnmergedTree = true)
            .assertIsDisplayed()

        // Show on Map and Copy SLurl live in the overflow menu, not inline.
        composeRule.onNodeWithTag("places_landmark_action_map_${writableItem.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("places_landmark_action_copy_slurl_${writableItem.id}").assertDoesNotExist()

        // Single bottom action row: Teleport, Pin toggle, More (>= 48.dp touch targets).
        val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_${writableItem.id}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertTrue(teleported)

        val _ = composeRule.onNodeWithTag("places_pin_toggle_${writableItem.id}")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertTrue(toggledPin)

        val moreBtn = composeRule.onNodeWithTag("places_landmark_more_${writableItem.id}")
        val _ = moreBtn.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_map_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(showedOnMap)

        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_copy_slurl_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(copiedSlurl)

        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_share_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(sharedQr)

        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_move_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(moved)

        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_edit_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(renamed)

        val _ = moreBtn.performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_delete_${writableItem.id}")
            .assertIsEnabled()
            .performClick()
        assertTrue(deleted)

        // Read-only / disconnected tile disables Teleport, Pin, Move, Rename, Delete while keeping Map, Copy SLurl, Share enabled.
        val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_${libraryItem.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("places_pin_toggle_${libraryItem.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_more_${libraryItem.id}").performClick()
        val _ = composeRule.onNodeWithTag("places_landmark_action_map_${libraryItem.id}").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_copy_slurl_${libraryItem.id}").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_share_${libraryItem.id}").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_move_${libraryItem.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_edit_${libraryItem.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("places_landmark_action_delete_${libraryItem.id}").assertIsNotEnabled()
    }

    @Test
    fun placesHomeActionsBarDisplaysCoordinatesAndEnforces48DpTargetsAndGating() {
        var teleportHomeClicked = false
        var setHomeClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    PlacesHomeActionsBar(
                        currentRegion = RegionInfo(name = "Ahern", access = 13, handle = 1L),
                        currentPosition = Vec3(128.7f, 64.2f, 30.9f),
                        canTeleportHome = true,
                        canSetHome = true,
                        onTeleportHome = { teleportHomeClicked = true },
                        onSetHome = { setHomeClicked = true },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("places_home_current_location", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_teleport_home_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertTrue(teleportHomeClicked)

        val _ = composeRule.onNodeWithTag("places_set_home_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertTrue(setHomeClicked)
    }

    @Test
    fun placesDrawerRendersHomeActionsAndResolvedLandmarkCardsInModalAndEmbeddedModes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.randomUUID()
        val favFolderId = UUID.randomUUID()
        val favItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = favFolderId,
            name = "Ahern Plaza",
            assetType = ViewerSession.FT_LANDMARK,
            invType = ViewerSession.FT_LANDMARK,
            description = "Central hub",
            assetId = UUID.randomUUID(),
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                favFolderId to InventoryFolder(favFolderId, rootId, "Favorites", ViewerSession.FT_FAVORITES, 1),
            ),
            items = mapOf(favFolderId to listOf(favItem)),
            loaded = setOf(favFolderId),
        )
        val resolved = ResolvedLandmark(
            itemId = favItem.id,
            assetId = favItem.assetId!!,
            name = favItem.name,
            description = favItem.description,
            isFavorite = true,
            regionHandle = MapTiles.regionHandle(1000, 1000),
            regionName = "Ahern",
            gridX = 1000,
            gridY = 1000,
            localX = 128f,
            localY = 128f,
            localZ = 25f,
            status = ResolvedLandmark.Status.RESOLVED,
        )

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Ahern", access = 13, handle = 1L))
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 64f, 30f))
        setSessionFlow(host.session, "_inventory", inv)
        setSessionFlow(host.session, "_favoriteLandmarks", listOf(favItem))
        setSessionFlow(host.session, "_allLandmarks", listOf(favItem))
        setSessionFlow(host.session, "_resolvedLandmarks", mapOf(favItem.id to resolved))
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        var embedded by androidx.compose.runtime.mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = host,
                        onDismiss = host::closePlacesDrawer,
                        modifier = Modifier.fillMaxSize(),
                        embeddedInSheet = embedded,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        try {
            // Embedded mode displays Home actions bar and resolved landmark card with explicit footer
            val _ = composeRule.onNodeWithTag("places_home_actions_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_teleport_home_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
            val _ = composeRule.onNodeWithTag("places_set_home_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
            val _ = composeRule.onNodeWithTag("places_landmark_coords_${favItem.id}", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertTextEquals("Ahern (128, 128, 25)")
            val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_${favItem.id}")
                .assertIsDisplayed()
                .assertIsEnabled()

            // Modal mode also inherits Home actions bar from shared placesPanelContent
            embedded = false
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_home_actions_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_teleport_home_button").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("places_set_home_button").assertIsDisplayed().assertIsEnabled()

            // RLVa @tplm=n disables Teleport Home and landmark Teleport while keeping Set Home, Map, and Copy SLurl enabled
            val lockSource = UUID(0L, 9999L)
            host.session.setRlvaEnabled(true)
            host.rlvaEnabled.value = true
            val _ = host.session.rlva.processCommand(lockSource, "Lock", "@tplm=n")
            setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("places_teleport_home_button").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("places_set_home_button").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_${favItem.id}").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("places_landmark_action_map_${favItem.id}").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("places_landmark_action_copy_slurl_${favItem.id}").assertIsEnabled()

            // RLVa @tploc=n also disables Teleport Home while keeping Set Home enabled
            host.session.rlva.clearAll()
            val _ = host.session.rlva.processCommand(lockSource, "Lock", "@tploc=n")
            setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("places_teleport_home_button").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("places_set_home_button").assertIsEnabled()

            // Reconnecting / disconnected state disables Teleport Home, Set Home, and card Teleport while keeping Map and Copy SLurl enabled
            host.session.rlva.clearAll()
            setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
            host.session.setRlvaEnabled(false)
            host.rlvaEnabled.value = false
            setSessionFlow(host.session, "_state", ConnectionState.RECONNECTING)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("places_teleport_home_button").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("places_set_home_button").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("places_landmark_row_${favItem.id}").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_${favItem.id}").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("places_landmark_action_map_${favItem.id}").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("places_landmark_action_copy_slurl_${favItem.id}").assertIsEnabled()
        } finally {
            host.session.rlva.clearAll()
            setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
            host.session.setRlvaEnabled(false)
            host.rlvaEnabled.value = false
        }
    }

    @Test
    fun worldMapLandmarksPanelLazyColumnComposesFewerThan25RowsFor200LandmarksAndPreservesLibraryGuard() {
        val rootId = UUID(0L, 1L)
        val landmarksFolderId = UUID(0L, 2L)
        val favoritesFolderId = UUID(0L, 3L)
        val libraryRootId = UUID(0L, 4L)
        val libraryLandmarksId = UUID(0L, 5L)
        val clutterFolderId = UUID(0L, 6L)

        val libraryItem = InventoryItem(
            id = UUID(1L, 0L),
            parentId = libraryLandmarksId,
            name = "000 Library Hub",
            assetType = 3,
            invType = 3,
            description = "Read-only library landmark",
            assetId = UUID(2L, 0L),
        )
        val danglingFavLink = InventoryItem(
            id = UUID(3L, 1L),
            parentId = favoritesFolderId,
            name = "0000 Dangling Favorite",
            assetType = 24,
            invType = 3,
            description = "Unloaded target",
            assetId = UUID(999L, 999L),
        )
        val personalLandmarks = (1..198).map { idx ->
            InventoryItem(
                id = UUID(1L, idx.toLong()),
                parentId = landmarksFolderId,
                name = "Landmark ${idx.toString().padStart(3, '0')}",
                assetType = 3,
                invType = 3,
                description = "Personal landmark $idx",
                assetId = UUID(2L, idx.toLong()),
            )
        }
        val nonLandmarks = (1..5_000).map { idx ->
            InventoryItem(
                id = UUID(10L, idx.toLong()),
                parentId = clutterFolderId,
                name = "Clutter $idx",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID(20L, idx.toLong()),
            )
        }
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
                favoritesFolderId to InventoryFolder(favoritesFolderId, rootId, "Favorites", 23, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
                libraryLandmarksId to InventoryFolder(libraryLandmarksId, libraryRootId, "Library Landmarks", 3, 1),
                clutterFolderId to InventoryFolder(clutterFolderId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(
                landmarksFolderId to personalLandmarks,
                favoritesFolderId to listOf(danglingFavLink),
                libraryLandmarksId to listOf(libraryItem),
                clutterFolderId to nonLandmarks,
            ),
            loaded = setOf(rootId, landmarksFolderId, favoritesFolderId, libraryRootId, libraryLandmarksId, clutterFolderId),
        )

        val displayLandmarks = WorldMapLandmarksLogic.buildDisplayList(
            resolved = mapOf(
                libraryItem.id to ResolvedLandmark(
                    itemId = libraryItem.id,
                    assetId = libraryItem.assetId,
                    name = libraryItem.name,
                    description = libraryItem.description,
                    isFavorite = false,
                    regionHandle = MapTiles.regionHandle(1001, 1000),
                    regionName = "Welcome Island",
                    gridX = 1001,
                    gridY = 1000,
                    status = ResolvedLandmark.Status.RESOLVED,
                ),
            ),
            favorites = listOf(danglingFavLink),
            allLandmarks = listOf(libraryItem) + personalLandmarks,
            inv = inv,
        )
        assertEquals(200, displayLandmarks.size)

        var canMutateChecks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapLandmarksPanel(
                    landmarks = displayLandmarks,
                    onLocateLandmark = {},
                    onTeleportLandmark = {},
                    onRefreshLandmarks = {},
                    onShareSlurl = {},
                    onEditLandmark = {},
                    onDeleteLandmark = {},
                    canMutateLandmark = { lm ->
                        canMutateChecks++
                        val item = inv.findLandmarkItem(lm.itemId)
                        item != null && PlacesUiLogic.canMutateLandmark(item, inv)
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val composedRowCount = composeRule.onAllNodes(
            SemanticsMatcher("world_map_landmark_row_prefix") { node ->
                node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }
                    ?.startsWith("world_map_landmark_row_") == true
            },
        ).fetchSemanticsNodes().size

        assertTrue("Expected at least 1 visible landmark row composed, got $composedRowCount", composedRowCount > 0)
        assertTrue(
            "LazyColumn must compose fewer than 25 row nodes initially for 200 landmarks, got $composedRowCount",
            composedRowCount < 25,
        )
        assertEquals(
            "Closed landmark rows must not evaluate canMutateLandmark during initial composition",
            0,
            canMutateChecks,
        )
        assertFalse(
            "Rendering 200 landmarks in WorldMapLandmarksPanel must leave itemById uninitialized",
            inv.isItemByIdInitialized(),
        )

        // Opening the Library landmark overflow menu must disable Edit & Delete and still leave itemById uninitialized
        val _ = composeRule.onNodeWithTag("world_map_landmark_more_${libraryItem.id}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_share_${libraryItem.id}").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_edit_${libraryItem.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_map_landmark_action_delete_${libraryItem.id}").assertIsNotEnabled()
        assertTrue("Opening overflow menu must evaluate canMutateLandmark", canMutateChecks > 0)
        assertFalse(
            "Checking Library landmark mutability must leave InventoryState.itemById uninitialized",
            inv.isItemByIdInitialized(),
        )
    }

    @Test
    fun landmarkDialogsHostDeleteShowsTrashOrPermanentPromptAndRespectsCallerTestTags() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Ahern Plaza",
            assetType = ViewerSession.FT_LANDMARK,
            invType = ViewerSession.FT_LANDMARK,
            description = "Central hub",
            assetId = UUID.randomUUID(),
        )
        val state = LandmarkDialogsState().apply {
            landmarkToDelete = item to item
        }
        var hasTrashFolder by mutableStateOf(false)
        var tags by mutableStateOf(LandmarkDialogTestTags.Map)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LandmarkDialogsHost(
                    host = host,
                    state = state,
                    isConnected = true,
                    hasTrashFolder = hasTrashFolder,
                    disconnectedMsg = "Disconnected",
                    testTags = tags,
                    onStatus = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val permanentMsg = app.getString(FeatureWorldToolsR.string.world_places_delete_landmark_permanent_message, item.name)
        val trashMsg = app.getString(FeatureWorldToolsR.string.world_places_delete_landmark_message, item.name)

        // Map caller without Trash folder shows permanent-deletion prompt and map_* tags.
        val _ = composeRule.onNodeWithText(permanentMsg).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_delete_landmark_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("map_delete_landmark_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Places caller with Trash folder shows move-to-Trash prompt and places_* tags.
        hasTrashFolder = true
        tags = LandmarkDialogTestTags.Places
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(trashMsg).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_delete_landmark_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("places_delete_landmark_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun landmarkDialogsHostCreateClampsInputsAndRespectsCallerTestTags() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val state = LandmarkDialogsState()
        val overLongName = "N".repeat(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH + 20)
        val overLongDesc = "D".repeat(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH + 20)
        state.openCreate(
            name = overLongName,
            description = overLongDesc,
            pinToFavorites = true,
        )
        assertEquals(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH, state.createNameInput.length)
        assertEquals(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH, state.createDescriptionInput.length)

        var tags by mutableStateOf(LandmarkDialogTestTags.Map)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LandmarkDialogsHost(
                    host = host,
                    state = state,
                    isConnected = true,
                    hasTrashFolder = true,
                    disconnectedMsg = "Disconnected",
                    testTags = tags,
                    onStatus = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        // Map caller renders map_bookmark_* tags and clamps live text entry.
        val _ = composeRule.onNodeWithTag("map_bookmark_dialog").assertIsDisplayed()
        val mapNameField = composeRule.onNodeWithTag("map_bookmark_name_input")
        val mapDescField = composeRule.onNodeWithTag("map_bookmark_description_input")
        val _ = composeRule.onNodeWithTag("map_bookmark_pin_switch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_bookmark_save_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        mapNameField.performTextClearance()
        mapNameField.performTextInput("A".repeat(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH + 15))
        mapDescField.performTextClearance()
        mapDescField.performTextInput("B".repeat(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH + 15))
        composeRule.waitForIdle()

        assertEquals(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH, state.createNameInput.length)
        assertEquals(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH, state.createDescriptionInput.length)

        // Places caller renders places_create_landmark_* tags.
        tags = LandmarkDialogTestTags.Places
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_create_landmark_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_create_landmark_name_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_create_landmark_description_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_create_landmark_pin_switch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_create_landmark_save_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun landmarkDialogsHostDeleteWithoutTrashFolderDoesNotThrowNoTrashError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.randomUUID()
        val landmarksFolderId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = landmarksFolderId,
            name = "Ahern Plaza",
            assetType = ViewerSession.FT_LANDMARK,
            invType = ViewerSession.FT_LANDMARK,
            description = "Central hub",
            assetId = UUID.randomUUID(),
        )
        val invWithoutTrash = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
            ),
            items = mapOf(landmarksFolderId to listOf(item)),
            loaded = setOf(rootId, landmarksFolderId),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", invWithoutTrash)
        assertEquals(null, host.session.trashFolderId())

        val state = LandmarkDialogsState().apply {
            landmarkToDelete = item to item
        }
        val statuses = mutableListOf<Pair<Boolean, String>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LandmarkDialogsHost(
                    host = host,
                    state = state,
                    isConnected = true,
                    hasTrashFolder = false,
                    disconnectedMsg = "Disconnected",
                    testTags = LandmarkDialogTestTags.Map,
                    onStatus = { isError, msg -> statuses += isError to msg },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("map_delete_landmark_confirm").performClick()
        composeRule.waitForIdle()

        assertEquals(null, state.landmarkToDelete)
        assertFalse(
            "Delete without a Trash folder must fall back to removeInventoryItemAsync instead of failing with no Trash folder: $statuses",
            statuses.any { (_, msg) -> msg.contains("no Trash folder", ignoreCase = true) },
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }
}
