package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PhototoolsTurnaroundComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectingTurnaroundModeShowsPresetsBackdropQuickPickAndCaptureSheetAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var captureMode by mutableStateOf(PhototoolsCaptureMode.PHOTO)
        var selectedPreset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
        var selectedBackdrop by mutableStateOf(StudioBackdropMode.WORLD)
        var captureClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxWidth().height(640.dp)) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = CameraRig(),
                        captureMode = captureMode,
                        onSelectCaptureMode = { captureMode = it },
                        selectedTurnaroundPreset = selectedPreset,
                        onSelectTurnaroundPreset = { selectedPreset = it },
                        onSelectStudioBackdrop = { selectedBackdrop = it },
                        onCaptureTurnaround = { captureClicks++ },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_mode_turnaround")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(PhototoolsCaptureMode.TURNAROUND, captureMode)

        val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_lookbook_4")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_vendor_6")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(TurnaroundPreset.VENDOR_6, selectedPreset)

        val _ = composeRule.onNodeWithTag("phototools_turnaround_backdrop_studio_white")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(StudioBackdropMode.STUDIO_WHITE, selectedBackdrop)

        val _ = composeRule.onNodeWithTag("phototools_capture_turnaround")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertEquals(1, captureClicks)
    }

    @Test
    fun rlvaCameraLockBlocksTurnaroundCaptureAndShowsInlineWarning() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockedRig = CameraRig().apply { cameraUnlockAllowed = false }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxWidth().height(640.dp)) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = lockedRig,
                        captureMode = PhototoolsCaptureMode.TURNAROUND,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_turnaround_rlva_blocked")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_capture_turnaround").assertIsNotEnabled()
    }

    @Test
    fun constrainedDeviceDisables6And8TileChipsAndDisplaysCapNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousTier = host._deviceTier.value
        host._deviceTier.value = DeviceTier.CONSTRAINED

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxWidth().height(640.dp)) {
                        PhototoolsDrawer(
                            host = host,
                            cameraRig = CameraRig(),
                            captureMode = PhototoolsCaptureMode.TURNAROUND,
                            selectedTurnaroundPreset = TurnaroundPreset.ORBIT_360_8,
                        )
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("phototools_turnaround_constrained_cap")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_lookbook_4")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertIsSelected()
            val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_vendor_6")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_orbit_360_8")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsNotEnabled()
        } finally {
            host._deviceTier.value = previousTier
        }
    }

    @Test
    fun contactSheetStudioSynchronizesCanDismissDuringRetakeAndUploadQuote() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        val tiles = plan.angles.map { angle ->
            val bmp = createBitmap(64, 80, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.DKGRAY)
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }

        var retakingIndex by mutableStateOf<Int?>(null)
        var latestCanDismiss = true
        val quoteGate = CompletableDeferred<AssetUploadQuote>()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactSheetStudioSheet(
                        host = host,
                        tiles = tiles,
                        preset = TurnaroundPreset.LOOKBOOK_4,
                        studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                        snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                        selectedFormat = SnapshotFormat.PNG,
                        retakingTileIndex = retakingIndex,
                        onDismiss = {},
                        onCanDismissChange = { latestCanDismiss = it },
                        quoteProviderOverride = { _, _ -> quoteGate.await() },
                    )
                }
            }
            composeRule.waitForIdle()
            assertTrue("Idle ContactSheetStudioSheet must allow dismissal", latestCanDismiss)

            retakingIndex = 1
            composeRule.waitForIdle()
            assertFalse("Active tile retake must set canDismiss to false", latestCanDismiss)
            val _ = composeRule.onNodeWithTag("contact_sheet_close").assertIsNotEnabled()

            retakingIndex = null
            composeRule.waitForIdle()
            assertTrue("Completing tile retake must restore canDismiss to true", latestCanDismiss)

            val _ = composeRule.onNodeWithTag("contact_sheet_upload_sl").performClick()
            composeRule.waitForIdle()
            assertFalse("Active upload encoding/quoting must set canDismiss to false", latestCanDismiss)
            val _ = composeRule.onNodeWithTag("contact_sheet_close").assertIsNotEnabled()

            val _ = quoteGate.complete(
                AssetUploadQuote(
                    uploaderUrl = "https://example.invalid/upload",
                    uploadPrice = 10,
                    folderId = UUID(0L, 1L),
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) { latestCanDismiss }
            assertTrue("Completing upload quote must restore canDismiss to true", latestCanDismiss)
        } finally {
            quoteGate.cancel()
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun contactSheetStudioSupportsTileSelectionRetakeSwapLayoutSwitchAndToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        val initialTiles = plan.angles.mapIndexed { idx, angle ->
            val bmp = createBitmap(160, 200, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(
                when (idx) {
                    0 -> Color.rgb(220, 224, 232)
                    1 -> Color.rgb(200, 210, 225)
                    2 -> Color.rgb(180, 195, 215)
                    else -> Color.rgb(210, 215, 220)
                },
            )
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }

        var tiles by mutableStateOf(initialTiles)
        var preset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
        var retakenIndex: Int? = null
        var dismissed = false

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactSheetStudioSheet(
                        host = host,
                        tiles = tiles,
                        preset = preset,
                        studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                        snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                        selectedFormat = SnapshotFormat.PNG,
                        retakingTileIndex = null,
                        onRetakeTile = { retakenIndex = it },
                        onSwapTiles = { a, b -> tiles = ContactSheetComposer.swapTiles(tiles, a, b) },
                        onSelectGridPreset = { preset = it },
                        onDismiss = { dismissed = true },
                    )
                }
            }

            // Default selected tile is Back (index 2) matching mockup; Retake Angle pill is visible
            val _ = composeRule.onNodeWithTag("contact_sheet_retake_tile_2")
                .assertIsDisplayed()
                .performClick()
            assertEquals(2, retakenIndex)

            // Tap tile 0, then swap with tile 1
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_tile_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_prompt").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_1").performClick()
            composeRule.waitForIdle()
            assertEquals("Left", tiles[0].label)
            assertEquals("Front", tiles[1].label)

            // Toggle Angle Labels off and back on
            val _ = composeRule.onNodeWithTag("contact_sheet_switch_angle_labels")
                .performScrollTo()
                .assertIsOn()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_switch_angle_labels").assertIsOff()
            composeRule.onNodeWithTag("contact_sheet_tile_label_0").assertDoesNotExist()

            // Switch grid layout to 3x2 Vendor
            val _ = composeRule.onNodeWithTag("contact_sheet_grid_vendor_6")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(TurnaroundPreset.VENDOR_6, preset)

            // Verify pinned export bar buttons meet 48dp touch targets
            val _ = composeRule.onNodeWithTag("contact_sheet_save_sheet")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("contact_sheet_save_all_frames")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("contact_sheet_upload_sl")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            // Close sheet
            val _ = composeRule.onNodeWithTag("contact_sheet_close").performClick()
            assertEquals(true, dismissed)
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }
}
