package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LookCompareComposeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun phototoolsCompareSplitAndPinControlsWorkWithoutMutatingGradeSliders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevLook = host.cinematicLook.value
        val prevComp = host.cinematicLookComparison.value
        val prevBattery = host.batterySaverEnabled.value
        val prevStereo = host.stereoPreviewEnabled.value
        val prevBackend = host.renderBackendStatus.value

        val initialLook = CinematicLookSettings(
            lookFilter = PhotoLookFilter.GOLDEN_FILM,
            exposureEv = 0.65f,
            contrast = 1.25f,
        )
        host.updateCinematicLook(initialLook)
        host.cinematicLookComparison.value = CinematicLookComparisonState.DEFAULT
        host.batterySaverEnabled.value = false
        host.stereoPreviewEnabled.value = false
        host.renderBackendStatus.value = RenderBackendStatus(
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = CameraRig(),
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
            composeRule.waitForIdle()

            // Compare, Split, and Pin A controls are present with >= 48dp touch targets.
            val _ = composeRule.onNodeWithTag("phototools_compare_hold")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("phototools_split_compare")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("phototools_pin_reference_a")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("phototools_split_fallback_note").assertDoesNotExist()

            // Press-and-hold Compare chip enables bypass while held and restores grade on release without modifying sliders.
            val _ = composeRule.onNodeWithTag("phototools_compare_hold").performTouchInput {
                down(center)
            }
            composeRule.waitForIdle()
            assertTrue(host.cinematicLookComparison.value.bypassActive)
            assertEquals(initialLook, host.cinematicLook.value)

            val _ = composeRule.onNodeWithTag("phototools_compare_hold").performTouchInput {
                up()
            }
            composeRule.waitForIdle()
            assertFalse(host.cinematicLookComparison.value.bypassActive)
            assertEquals(initialLook, host.cinematicLook.value)

            // Toggle Split Compare on and off.
            val _ = composeRule.onNodeWithTag("phototools_split_compare").performClick()
            composeRule.waitForIdle()
            assertTrue(host.cinematicLookComparison.value.splitWipeEnabled)

            // Pin current look as reference A, then clear it.
            val _ = composeRule.onNodeWithTag("phototools_pin_reference_a").performClick()
            composeRule.waitForIdle()
            assertEquals(initialLook, host.cinematicLookComparison.value.referenceLook)
            assertNotNull(host.cinematicLookComparison.value.referenceLabel)

            // Active look slider values remain untouched.
            assertEquals(initialLook, host.cinematicLook.value)

            val _ = composeRule.onNodeWithTag("phototools_pin_reference_a").performClick()
            composeRule.waitForIdle()
            assertNull(host.cinematicLookComparison.value.referenceLook)
        } finally {
            host.updateCinematicLook(prevLook)
            host.cinematicLookComparison.value = prevComp
            host.batterySaverEnabled.value = prevBattery
            host.stereoPreviewEnabled.value = prevStereo
            host.renderBackendStatus.value = prevBackend
        }
    }

    @Test
    fun phototoolsDisablesLiveSplitWithFallbackNoteUnderBatterySaverAndStereoPreview() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevComp = host.cinematicLookComparison.value
        val prevBattery = host.batterySaverEnabled.value
        val prevStereo = host.stereoPreviewEnabled.value
        val prevBackend = host.renderBackendStatus.value

        host.cinematicLookComparison.value = CinematicLookComparisonState.DEFAULT
        host.batterySaverEnabled.value = true
        host.stereoPreviewEnabled.value = false
        host.renderBackendStatus.value = RenderBackendStatus(
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = CameraRig(),
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_split_compare")
                .performScrollTo()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_compare_hold")
                .performScrollTo()
                .assertIsDisplayed()

            // Switch from battery saver to stereo preview: split stays disabled with fallback note.
            host.batterySaverEnabled.value = false
            host.stereoPreviewEnabled.value = true
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_split_compare").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note").assertIsDisplayed()
        } finally {
            host.cinematicLookComparison.value = prevComp
            host.batterySaverEnabled.value = prevBattery
            host.stereoPreviewEnabled.value = prevStereo
            host.renderBackendStatus.value = prevBackend
        }
    }

    @Test
    fun snapshotPreviewShowsInteractiveSplitCurtainWhenBeforeBitmapProvided() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val afterBmp = createBitmap(128, 72, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(210, 140, 80))
        }
        val beforeBmp = createBitmap(128, 72, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 120, 120))
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SnapshotPreviewSheet(
                        host = host,
                        rawBitmap = afterBmp,
                        beforeBitmap = beforeBmp,
                        selectedFormat = SnapshotFormat.JPEG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_split_overlay").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_split_handle").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_before_badge").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_after_badge").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_split_compare_toggle").assertIsDisplayed()

            // Toggling the split button hides the split curtain while keeping the graded preview image.
            val _ = composeRule.onNodeWithTag("snapshot_preview_split_compare_toggle").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("snapshot_preview_split_overlay").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("snapshot_preview_image").assertIsDisplayed()
        } finally {
            if (!afterBmp.isRecycled) afterBmp.recycle()
            if (!beforeBmp.isRecycled) beforeBmp.recycle()
        }
    }

    @Test
    fun snapshotPreviewOmitsSplitCurtainWhenBeforeBitmapIsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val afterBmp = createBitmap(128, 72, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(180, 160, 140))
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SnapshotPreviewSheet(
                        host = host,
                        rawBitmap = afterBmp,
                        beforeBitmap = null,
                        selectedFormat = SnapshotFormat.JPEG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_image").assertIsDisplayed()
            composeRule.onNodeWithTag("snapshot_preview_split_overlay").assertDoesNotExist()
            composeRule.onNodeWithTag("snapshot_preview_split_compare_toggle").assertDoesNotExist()
            assertFalse(host.cinematicLookComparison.value.bypassActive)
        } finally {
            if (!afterBmp.isRecycled) afterBmp.recycle()
        }
    }
}
