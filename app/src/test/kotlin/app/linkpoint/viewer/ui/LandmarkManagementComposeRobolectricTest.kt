package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class LandmarkManagementComposeRobolectricTest {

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
}
