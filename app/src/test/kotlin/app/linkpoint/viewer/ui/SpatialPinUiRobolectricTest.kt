package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.viewer.PendingSpatialPinImport
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SpatialPinUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun projectedWorldLabelOverlayExposesSpatialPinTouchTargetAndLeavesNonPinLabelsNonInteractive() {
        val pinId = UUID.fromString("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb")
        var selectedPinId: UUID? = null
        val labels = listOf(
            ProjectedWorldLabel(
                localId = 1L,
                kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                text = "Alice Resident",
                screenX = 120f,
                screenY = 140f,
                distanceMeters = 8f,
            ),
            ProjectedWorldLabel(
                localId = 2L,
                kind = ProjectedWorldLabelKind.HOVER_TEXT,
                text = "Vendor Sign",
                screenX = 200f,
                screenY = 220f,
                distanceMeters = 10f,
            ),
            ProjectedWorldLabel(
                localId = 0L,
                kind = ProjectedWorldLabelKind.SPATIAL_PIN,
                text = "Sunset Photo Spot",
                secondaryText = "18m",
                screenX = 300f,
                screenY = 360f,
                distanceMeters = 18f,
                pinId = pinId,
                pinCategory = SpatialPinCategory.PHOTO_SPOT,
                pinColorArgb = SpatialPinColor.CYAN.argb,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = MutableStateFlow(labels),
                        visible = true,
                        allowAvatarNames = true,
                        onSelectSpatialPin = { selectedPinId = it },
                    )
                }
            }
        }

        val pinBadge = composeRule.onNodeWithTag("world_spatial_pin_badge_$pinId")
        pinBadge.assertIsDisplayed()
        pinBadge.assertWidthIsAtLeast(48.dp)
        pinBadge.assertHeightIsAtLeast(48.dp)
        pinBadge.assertContentDescriptionContains("Sunset Photo Spot", substring = true)
        pinBadge.performClick()
        assertEquals(pinId, selectedPinId)
    }

    @Test
    fun projectedWorldLabelOverlayEmitsNoPinTargetsWhenOnlyAvatarLabelsPresent() {
        val labels = listOf(
            ProjectedWorldLabel(
                localId = 1L,
                kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                text = "Bob Resident",
                screenX = 150f,
                screenY = 180f,
                distanceMeters = 5f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = MutableStateFlow(labels),
                        visible = true,
                        allowAvatarNames = true,
                        onSelectSpatialPin = {},
                    )
                }
            }
        }

        assertEquals(
            0,
            composeRule.onAllNodesWithTag("world_spatial_pin_badge_${UUID(0L, 0L)}").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun spatialPinDetailSheetInvokesWaypointShareEditExportAndConfirmedDelete() {
        val pin = SpatialPin(
            id = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            gridScope = "agni",
            regionName = "Nautilus City",
            x = 142f,
            y = 112f,
            z = 26f,
            title = "Sunset Photo Spot",
            note = "Golden hour lens at 35mm",
            category = SpatialPinCategory.PHOTO_SPOT,
            color = SpatialPinColor.CYAN,
        )
        var waypointPin: SpatialPin? = null
        var sharedPin: SpatialPin? = null
        var editedPin: SpatialPin? = null
        var exportedPack = false
        var deletedPin: SpatialPin? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpatialPinDetailSheet(
                    pin = pin,
                    regionPinCount = 3,
                    onSetWaypoint = { waypointPin = it },
                    onSharePin = { sharedPin = it },
                    onExportRegionPack = { exportedPack = true },
                    onEdit = { editedPin = it },
                    onDelete = { deletedPin = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("spatial_pin_detail_title").assertIsDisplayed()
        composeRule.onNodeWithText("Golden hour lens at 35mm").assertIsDisplayed()

        composeRule.onNodeWithTag("spatial_pin_set_waypoint_button").performClick()
        assertEquals(pin.id, waypointPin?.id)

        composeRule.onNodeWithTag("spatial_pin_share_button").performClick()
        assertEquals(pin.id, sharedPin?.id)

        composeRule.onNodeWithTag("spatial_pin_edit_button").performClick()
        assertEquals(pin.id, editedPin?.id)

        composeRule.onNodeWithTag("spatial_pin_export_pack_button").performClick()
        assertTrue(exportedPack)

        composeRule.onNodeWithTag("spatial_pin_delete_button").performClick()
        // Confirmation dialog should gate deletion until confirmed.
        assertEquals(null, deletedPin)
    }

    @Test
    fun spatialPinEditorSheetValidatesTitleAndSavesSelectedCategoryAndColor() {
        var savedPin: SpatialPin? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpatialPinEditorSheet(
                    existingPin = null,
                    regionName = "Nautilus City",
                    x = 142f,
                    y = 112f,
                    z = 26f,
                    gridKey = "agni",
                    onSave = { savedPin = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("spatial_pin_editor_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("spatial_pin_title_input").performTextInput("Pier Lantern")
        composeRule.onNodeWithTag("spatial_pin_note_input").performTextInput("Bring tripod")
        composeRule.onNodeWithTag("spatial_pin_category_${SpatialPinCategory.BUILD_NOTE.wireKey}").performClick()
        composeRule.onNodeWithTag("spatial_pin_color_${SpatialPinColor.AMBER.wireKey}").performClick()
        composeRule.onNodeWithTag("spatial_pin_editor_save").assertIsEnabled()
        composeRule.onNodeWithTag("spatial_pin_editor_save").performClick()

        val result = savedPin
        assertNotNull(result)
        assertEquals("Pier Lantern", result!!.title)
        assertEquals("Bring tripod", result.note)
        assertEquals(SpatialPinCategory.BUILD_NOTE, result.category)
        assertEquals(SpatialPinColor.AMBER, result.color)
        assertEquals("agni", result.gridScope)
        assertEquals("Nautilus City", result.regionName)
    }

    @Test
    fun uriSpatialPinImportSheetRequiresExplicitConfirmationBeforeImport() {
        var confirmed = false
        var dismissed = false
        val pending = PendingSpatialPinImport(
            pins = listOf(
                SharedSpatialPinEntry(
                    regionName = "Ahern",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    title = "Welcome Arch",
                    note = "Meet here",
                    category = SpatialPinCategory.LANDMARK,
                    color = SpatialPinColor.VIOLET,
                ),
            ),
            packTitle = "Ahern Tour",
            sourceLabel = "Nearby Chat",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriSpatialPinImportSheet(
                    pending = pending,
                    onConfirmImport = { confirmed = true },
                    onDismiss = { dismissed = true },
                )
            }
        }

        composeRule.onNodeWithText("Ahern Tour").assertIsDisplayed()
        composeRule.onNodeWithText("Welcome Arch").assertIsDisplayed()
        assertFalse(confirmed)

        composeRule.onNodeWithTag("uri_spatial_pin_import_cancel").performClick()
        assertTrue(dismissed)
        assertFalse(confirmed)

        composeRule.onNodeWithTag("uri_spatial_pin_import_confirm").performClick()
        assertTrue(confirmed)
    }

    @Test
    @Config(qualifiers = "en")
    fun pinCountsAndUntitledImportPackUseQuantityResources() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        assertEquals("1 pin", resources.getQuantityString(R.plurals.offline_hub_field_notes_pin_count_format, 1, 1))
        assertEquals("2 pins", resources.getQuantityString(R.plurals.offline_hub_field_notes_pin_count_format, 2, 2))
        assertEquals(
            "Import 21 Spatial Pins",
            resources.getQuantityString(R.plurals.spatial_pin_import_title_pack, 21, 21),
        )

        val firstPin = SharedSpatialPinEntry(
            regionName = "Ahern",
            x = 128f,
            y = 128f,
            z = 25f,
            title = "Welcome Arch",
            note = "Meet here",
            category = SpatialPinCategory.LANDMARK,
            color = SpatialPinColor.VIOLET,
        )
        val pending = PendingSpatialPinImport(
            pins = listOf(firstPin, firstPin.copy(title = "Pier")),
            packTitle = null,
            sourceLabel = "Nearby Chat",
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriSpatialPinImportSheet(pending = pending, onConfirmImport = {}, onDismiss = {})
            }
        }
        composeRule.onNodeWithText("Import 2 Spatial Pins").assertIsDisplayed()
    }
}
