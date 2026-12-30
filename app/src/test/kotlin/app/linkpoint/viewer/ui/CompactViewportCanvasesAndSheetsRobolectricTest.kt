package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundAnglePose
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.world.ContactSheetTile
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w640dp-h360dp-land")
class CompactViewportCanvasesAndSheetsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun inventoryHygieneSheet_compactLandscape_showsListAndReachesFooterTrashButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000001001")
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000001002")
        val clothingId = UUID.fromString("00000000-0000-4000-8000-000000001010")
        val receivedId = UUID.fromString("00000000-0000-4000-8000-000000001012")
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000001015")
        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = 8, version = 1),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", typeDefault = 5, version = 1),
            receivedId to InventoryFolder(receivedId, rootId, "Received Items", typeDefault = 52, version = 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
        )
        val sharedAsset = UUID.fromString("00000000-0000-4000-8000-000000002001")
        val keepItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000003001"),
            parentId = clothingId,
            name = "Landscape Jacket",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = sharedAsset,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val dupItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000003002"),
            parentId = receivedId,
            name = "Landscape Jacket",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = sharedAsset,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(keepItem),
                receivedId to listOf(dupItem),
            ),
            loaded = folders.keys.toSet(),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryHygieneSheet(
                        host = app.host,
                        inv = inv,
                        crawlProgress = InventoryCrawlProgress(isCrawling = false),
                        isConnected = true,
                        isMutationBusy = false,
                        onJumpToFolder = {},
                        onJumpToItem = {},
                        onTrashTargetsWithUndo = { _, _ -> },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("inventory_hygiene_list").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("inventory_hygiene_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected InventoryHygieneSheet list to have non-zero height on 640x360dp, got ${listBounds.height}",
            listBounds.height >= 48.dp,
        )
        val _ = composeRule.onNodeWithTag("inventory_hygiene_list")
            .performScrollToNode(hasTestTag("inventory_hygiene_trash_duplicates_btn"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_hygiene_trash_duplicates_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun contactSheetStudioSheet_compactLandscape_boundsGridAndReachesSaveButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val preset = TurnaroundPreset.LOOKBOOK_4
        val poses = List(4) { idx ->
            TurnaroundAnglePose(
                index = idx,
                label = "Angle $idx",
                yawOffsetRad = idx * 1.57f,
                yawRad = idx * 1.57f,
                pitchRad = 0f,
                distanceMeters = 3.5f,
                fovDegrees = 60f,
                rollDegrees = 0f,
            )
        }
        val bitmaps = poses.map {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
        }
        val tiles = poses.mapIndexed { idx, pose ->
            ContactSheetTile(
                index = idx,
                label = "Angle $idx",
                pose = pose,
                bitmap = bitmaps[idx],
            )
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ContactSheetStudioSheet(
                            host = app.host,
                            tiles = tiles,
                            preset = preset,
                            studioBackdrop = StudioBackdropMode.STUDIO_BLACK,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val gridBounds = composeRule.onNodeWithTag("contact_sheet_grid").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected ContactSheetGridPreview height to be bounded under 360dp on 640x360dp, got ${gridBounds.height}",
                gridBounds.height in 120.dp..260.dp,
            )
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_0").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_save_sheet")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    @Test
    fun viewportColorLoupeDialog_compactLandscape_boundsCanvasAndKeepsActionsVisible() {
        val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    setPixel(x, y, if (x < width / 2) Color.RED else Color.BLUE)
                }
            }
        }
        var selectedColor: SampledSrgbColor? = null

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ViewportColorLoupeDialog(
                            snapshotBitmap = bitmap,
                            onColorSelected = { selectedColor = it },
                            onDismiss = {},
                            recycleOnDispose = false,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val canvasBounds = composeRule.onNodeWithTag("viewport_loupe_canvas").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected ViewportColorLoupeDialog canvas height to fit compact 360dp viewport, got ${canvasBounds.height}",
                canvasBounds.height in 100.dp..220.dp,
            )
            val _ = composeRule.onNodeWithTag("viewport_loupe_readout_bar").assertIsDisplayed()

            // Tap on the right (blue) half of the resized canvas and verify touch coordinate mapping.
            composeRule.onNodeWithTag("viewport_loupe_canvas").performTouchInput {
                click(Offset(width * 0.8f, height * 0.5f))
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("viewport_loupe_apply_btn")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            val applied = selectedColor
            assertTrue(
                "Expected tapping right (blue) half of resized loupe canvas to sample blue, got $applied",
                applied != null && applied.blue8 > 200 && applied.red8 < 50,
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    @Test
    fun cameraTextureCaptureDialog_compactLandscape_boundsViewfinderAndShowsSnapButton() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CameraTextureCaptureDialog(
                        onCaptured = { _, _ -> },
                        onDismiss = {},
                        cameraSessionBinder = { _, _, _, _, _, _, _ -> {} },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val vfBounds = composeRule.onNodeWithTag("camera_capture_viewfinder").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected CameraTextureCaptureDialog viewfinder height to fit 360dp viewport, got ${vfBounds.height}",
            vfBounds.height in 120.dp..220.dp,
        )
        val _ = composeRule.onNodeWithTag("camera_capture_snap_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun localTextureSketchpadDialog_compactLandscape_boundsCanvasAndShowsActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = app.host.session.localTextures.clear()

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTextureSketchpadDialog(
                        host = app.host,
                        displayName = "Compact Sketch",
                        onBoundLocalTexture = {},
                        onPromoteToUpload = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val canvasBounds = composeRule.onNodeWithTag("sketchpad_canvas").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected LocalTextureSketchpadDialog canvas height to fit 360dp viewport, got ${canvasBounds.height}",
            canvasBounds.height in 120.dp..220.dp,
        )
        assertTrue(
            "Expected 1:1 sketchpad canvas aspect ratio to be preserved (${canvasBounds.width} vs ${canvasBounds.height})",
            kotlin.math.abs(canvasBounds.width.value - canvasBounds.height.value) <= 4f,
        )
        val _ = composeRule.onNodeWithTag("sketchpad_promote_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("sketchpad_close_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun eepCameraLightingCaptureDialog_compactLandscape_boundsViewfinderAndShowsActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val baseDraft = EepDraftState.fromEnvironment(app.host.session.environment.value)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    EepCameraLightingCaptureDialog(
                        baseDraft = baseDraft,
                        onMatched = {},
                        onDismiss = {},
                        cameraSessionBinder = { _, _, _, _, _, _, _ -> {} },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val vfBounds = composeRule.onNodeWithTag("eep_camera_match_viewfinder").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected EepCameraLightingCaptureDialog viewfinder height to fit 360dp viewport, got ${vfBounds.height}",
            vfBounds.height in 120.dp..220.dp,
        )
        val _ = composeRule.onNodeWithTag("eep_camera_match_capture_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_camera_match_flip_btn")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun alphaBodyMapSheet_compactLandscape_boundsSilhouetteAndShowsSaveButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AlphaBodyMapSheet(
                        host = app.host,
                        onDismiss = {},
                        previewDispatcher = Dispatchers.Unconfined,
                        onPushAlphaPreviewMasks = {},
                        onClearAlphaPreviewMasks = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val canvasBounds = composeRule.onNodeWithTag("alpha_body_map_canvas").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected AlphaBodyMapSheet silhouette height to fit compact 360dp viewport, got ${canvasBounds.height}",
            canvasBounds.height in 120.dp..220.dp,
        )
        val _ = composeRule.onNodeWithTag("alpha_body_map_save_wear")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("alpha_body_map_reset")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }
}
