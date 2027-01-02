package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ExternalTextureDropConfirmationSheetRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleThumbnail(): Bitmap {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { color = Color.rgb(120, 128, 138) }
        canvas.drawRect(0f, 0f, 96f, 96f, paint)
        paint.color = Color.rgb(88, 94, 102)
        canvas.drawRect(6f, 6f, 44f, 44f, paint)
        canvas.drawRect(52f, 52f, 90f, 90f, paint)
        return bitmap
    }

    @Test
    fun primDropSheetDisplaysMetadataToggleAndRespondsToDestinationAndActions() {
        val thumb = sampleThumbnail()
        var destination by mutableStateOf(ExternalTextureDropDestination.PRIM_FACE)
        var cancelled = false
        var confirmed = false

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ExternalTextureDropConfirmationSheetContent(
                        displayName = "stone_brick.png",
                        sizeDisplay = "1.2 MB",
                        feeDisplay = "L$10 fee",
                        thumbnailBitmap = thumb,
                        primTarget = ExternalTexturePrimTarget(
                            localId = 42L,
                            objectId = UUID.fromString("33333333-4444-5555-6666-777777777777"),
                            targetName = "Courtyard Wall",
                            faceIndex = 2,
                        ),
                        destination = destination,
                        onDestinationChange = { destination = it },
                        uploading = false,
                        uploadEnabled = true,
                        errorMessage = null,
                        onCancel = { cancelled = true },
                        onConfirm = { confirmed = true },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("external_texture_drop_sheet_title")
                .assertIsDisplayed()
                .assertTextContains("Upload & Apply Texture")
            val _ = composeRule.onNodeWithTag("external_texture_drop_sheet_subtitle")
                .assertIsDisplayed()
                .assertTextContains("stone_brick.png · 1.2 MB · L$10 fee")
            val _ = composeRule.onNodeWithTag("external_texture_drop_thumbnail").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("external_texture_drop_destination_toggle").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Apply to Face 2").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Inventory Only").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("external_texture_drop_confirm")
                .assertIsDisplayed()
                .assertTextContains("Upload & Apply")

            // Switch to Inventory Only and verify title + CTA update.
            val _ = composeRule.onNodeWithTag("external_texture_drop_dest_inventory").performClick()
            composeRule.waitForIdle()
            assertEquals(ExternalTextureDropDestination.INVENTORY_ONLY, destination)
            val _ = composeRule.onNodeWithTag("external_texture_drop_sheet_title")
                .assertTextContains("Upload Texture")
            val _ = composeRule.onNodeWithTag("external_texture_drop_confirm")
                .assertTextContains("Upload")

            // Trigger confirm and cancel callbacks.
            val _ = composeRule.onNodeWithTag("external_texture_drop_confirm").performClick()
            composeRule.waitForIdle()
            assertTrue(confirmed)

            val _ = composeRule.onNodeWithTag("external_texture_drop_cancel").performClick()
            composeRule.waitForIdle()
            assertTrue(cancelled)
        } finally {
            thumb.recycle()
        }
    }

    @Test
    fun inventoryOnlyDropHidesDestinationToggleAndSurfacesErrors() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ExternalTextureDropConfirmationSheetContent(
                    displayName = "terrain_grass.png",
                    sizeDisplay = "512 KB",
                    feeDisplay = "L$10 fee",
                    thumbnailBitmap = null,
                    primTarget = null,
                    destination = ExternalTextureDropDestination.INVENTORY_ONLY,
                    onDestinationChange = {},
                    uploading = false,
                    uploadEnabled = false,
                    errorMessage = "Texture upload capability is not available on this region.",
                    onCancel = {},
                    onConfirm = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("external_texture_drop_sheet_title")
            .assertIsDisplayed()
            .assertTextContains("Upload Texture")
        composeRule.onNodeWithTag("external_texture_drop_destination_toggle").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("external_texture_drop_error")
            .assertIsDisplayed()
            .assertTextContains("Texture upload capability is not available on this region.")
    }
}
