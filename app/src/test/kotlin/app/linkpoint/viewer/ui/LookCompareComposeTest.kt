package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.LiveSplitWipeAvailability
import app.linkpoint.core.scene.LiveSplitWipeFallbackReason
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.ReplayMicroVideoClip
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.gles.resolveEffectiveGlesCinematicGrade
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.math.abs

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
        host.auroraWeather.updateCinematicLook(initialLook)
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
            host.auroraWeather.updateCinematicLook(prevLook)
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

    @Test
    fun glesCinematicGradeHonorsBypassWithNeutralAndPinnedReference() {
        val activeLook = CinematicLookSettings(
            lookFilter = PhotoLookFilter.GOLDEN_FILM,
            exposureEv = 0.7f,
            contrast = 1.3f,
            isolateSelfOnly = true,
            studioBackdrop = StudioBackdropMode.STUDIO_BLACK,
        )
        val pinnedRef = CinematicLookSettings(
            lookFilter = PhotoLookFilter.NOIR,
            exposureEv = -0.25f,
            contrast = 1.15f,
        )

        val activeGrade = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState.DEFAULT,
        )
        assertEquals(CinematicLook.resolve(activeLook), activeGrade.activeGrade)
        assertNull(activeGrade.referenceGrade)
        assertFalse(activeGrade.splitWipeEnabled)

        val splitGrade = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(
                splitWipeEnabled = true,
                splitRatio = 0.35f,
                referenceLook = pinnedRef,
            ),
        )
        assertEquals(CinematicLook.resolve(activeLook), splitGrade.activeGrade)
        assertEquals(CinematicLook.resolve(pinnedRef), splitGrade.referenceGrade)
        assertTrue(splitGrade.splitWipeEnabled)
        assertEquals(0.35f, splitGrade.splitRatio, 1e-6f)

        val neutralBypassGrade = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(bypassActive = true, splitWipeEnabled = true),
        )
        assertEquals(CinematicLook.resolve(CinematicLookSettings.DEFAULT), neutralBypassGrade.activeGrade)
        assertNull(neutralBypassGrade.referenceGrade)
        assertFalse(neutralBypassGrade.splitWipeEnabled)

        val refBypassGrade = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(
                bypassActive = true,
                splitWipeEnabled = true,
                referenceLook = pinnedRef,
            ),
        )
        assertEquals(CinematicLook.resolve(pinnedRef), refBypassGrade.activeGrade)
        assertNull(refBypassGrade.referenceGrade)
        assertFalse(refBypassGrade.splitWipeEnabled)
    }

    @Test
    fun phototoolsEnablesLiveSplitOnGles3AndFallsBackOnGles2() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevComp = host.cinematicLookComparison.value
        val prevBattery = host.batterySaverEnabled.value
        val prevStereo = host.stereoPreviewEnabled.value
        val prevBackend = host.renderBackendStatus.value
        val prevTier = host.deviceTierState.value
        val prevStats = host.latestWorldStats.value

        host.cinematicLookComparison.value = CinematicLookComparisonState.DEFAULT
        host.batterySaverEnabled.value = false
        host.stereoPreviewEnabled.value = false
        // Pin every other live-split gate (device tier, GPU budget, thermal)
        // so shared host state cannot disable Split on the GLES3 leg.
        host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
        host.latestWorldStats.value = WorldStats(budgetTier = "FULL", gpuOverloaded = false)
        host.displayPowerMonitor.setThermalOverrideForTesting(null)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 0,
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

            // OpenGL ES 3.0 enables live split-wipe without fallback note.
            val _ = composeRule.onNodeWithTag("phototools_split_compare")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsEnabled()
            composeRule.onNodeWithTag("phototools_split_fallback_note").assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("phototools_split_compare").performClick()
            composeRule.waitForIdle()
            assertTrue(host.cinematicLookComparison.value.splitWipeEnabled)

            // Switching to OpenGL ES 2.0 direct mode disables live split-wipe and shows fallback notice.
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 2,
                detectedGlesMinor = 0,
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_split_compare").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note")
                .performScrollTo()
                .assertIsDisplayed()
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.cinematicLookComparison.value = prevComp
            host.batterySaverEnabled.value = prevBattery
            host.stereoPreviewEnabled.value = prevStereo
            host.renderBackendStatus.value = prevBackend
            host.applyRuntimeDeviceTierReclassification(prevTier)
            host.latestWorldStats.value = prevStats
        }
    }

    @Test
    fun splitWipeOverlayUsesPhysicalLeftToRightCoordinatesInRtlLocale() {
        var ratio by mutableFloatStateOf(0.25f)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 180.dp)) {
                        ViewportLookCompareOverlay(
                            visible = true,
                            splitRatio = ratio,
                            beforeLabel = "Before",
                            onSplitRatioChange = { ratio = it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val overlayBounds = composeRule.onNodeWithTag("viewport_look_compare_overlay").getUnclippedBoundsInRoot()
        val beforeBounds = composeRule.onNodeWithTag("viewport_look_compare_before_badge").getUnclippedBoundsInRoot()
        val afterBounds = composeRule.onNodeWithTag("viewport_look_compare_after_badge").getUnclippedBoundsInRoot()
        val handleBounds = composeRule.onNodeWithTag("viewport_look_compare_handle").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Before badge on physical left of After badge in RTL (before=$beforeBounds, after=$afterBounds)",
            beforeBounds.left < afterBounds.left,
        )
        val overlayCenterX = (overlayBounds.left + overlayBounds.right) / 2f
        val handleCenterX = (handleBounds.left + handleBounds.right) / 2f
        assertTrue(
            "Expected handle at splitRatio=0.25 to be left of overlay center in RTL (handle=$handleCenterX, center=$overlayCenterX)",
            handleCenterX < overlayCenterX,
        )

        val _ = composeRule.onNodeWithTag("viewport_look_compare_handle").performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 80f)
        }
        composeRule.waitForIdle()
        assertTrue("Expected dragging right in RTL to increase splitRatio (got $ratio)", ratio > 0.25f)
    }

    private fun dispatchWindowInsets(
        view: View,
        statusTop: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun assertViewportLookCompareBadgesClearSafeDrawingInsets(layoutDirection: LayoutDirection) {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 180.dp)) {
                        ViewportLookCompareOverlay(
                            visible = true,
                            splitRatio = 0.25f,
                            beforeLabel = "Before",
                            onSplitRatioChange = {},
                        )
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 32f
        val cutoutTopDp = 40f
        val cutoutLeftDp = 28f
        val cutoutRightDp = 16f

        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutTop = (cutoutTopDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val overlayBounds = composeRule.onNodeWithTag("viewport_look_compare_overlay").getUnclippedBoundsInRoot()
        val beforeBounds = composeRule.onNodeWithTag("viewport_look_compare_before_badge").getUnclippedBoundsInRoot()
        val afterBounds = composeRule.onNodeWithTag("viewport_look_compare_after_badge").getUnclippedBoundsInRoot()
        val handleBounds = composeRule.onNodeWithTag("viewport_look_compare_handle").getUnclippedBoundsInRoot()

        assertTrue(
            "[$layoutDirection] Expected Before badge on physical left of After badge (before=$beforeBounds, after=$afterBounds)",
            beforeBounds.left < afterBounds.left,
        )
        assertTrue(
            "[$layoutDirection] Expected Before badge top (${beforeBounds.top}) to clear cutout+8dp (${cutoutTopDp + 8f}.dp)",
            beforeBounds.top >= (overlayBounds.top + (cutoutTopDp + 7f).dp),
        )
        assertTrue(
            "[$layoutDirection] Expected After badge top (${afterBounds.top}) to clear cutout+8dp (${cutoutTopDp + 8f}.dp)",
            afterBounds.top >= (overlayBounds.top + (cutoutTopDp + 7f).dp),
        )
        assertTrue(
            "[$layoutDirection] Expected Before badge left (${beforeBounds.left}) to clear left cutout+8dp (${cutoutLeftDp + 8f}.dp)",
            beforeBounds.left >= (overlayBounds.left + (cutoutLeftDp + 7f).dp),
        )
        assertTrue(
            "[$layoutDirection] Expected After badge right (${afterBounds.right}) to clear right cutout+8dp (${cutoutRightDp + 8f}.dp)",
            afterBounds.right <= (overlayBounds.right - (cutoutRightDp + 7f).dp),
        )

        // Divider handle remains full-bleed in height and aligned to the raw unpadded viewport width.
        assertEquals(
            "[$layoutDirection] Expected divider handle top to stay full-bleed",
            overlayBounds.top.value,
            handleBounds.top.value,
            1f,
        )
        assertEquals(
            "[$layoutDirection] Expected divider handle bottom to stay full-bleed",
            overlayBounds.bottom.value,
            handleBounds.bottom.value,
            1f,
        )
        val expectedHandleCenterX = overlayBounds.left.value + (overlayBounds.right.value - overlayBounds.left.value) * 0.25f
        val actualHandleCenterX = (handleBounds.left.value + handleBounds.right.value) / 2f
        assertEquals(
            "[$layoutDirection] Expected divider handle center to align with raw viewport width",
            expectedHandleCenterX,
            actualHandleCenterX,
            1.5f,
        )
    }

    @Test
    fun viewportLookCompareBadgesClearSafeDrawingInsetsWhileDividerStaysFullBleedInLtr() {
        assertViewportLookCompareBadgesClearSafeDrawingInsets(LayoutDirection.Ltr)
    }

    @Test
    fun viewportLookCompareBadgesClearSafeDrawingInsetsWhileDividerStaysFullBleedInRtl() {
        assertViewportLookCompareBadgesClearSafeDrawingInsets(LayoutDirection.Rtl)
    }

    @Test
    fun viewportLookCompareBadgesUseShellOverlayInsetsWithoutDoubleCountingTopSafeArea() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalShellOverlayInsets provides PaddingValues(top = 64.dp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 180.dp)) {
                        ViewportLookCompareOverlay(
                            visible = true,
                            splitRatio = 0.25f,
                            beforeLabel = "Before",
                            onSplitRatioChange = {},
                        )
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 12f

        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val overlayBounds = composeRule.onNodeWithTag("viewport_look_compare_overlay").getUnclippedBoundsInRoot()
        val beforeBounds = composeRule.onNodeWithTag("viewport_look_compare_before_badge").getUnclippedBoundsInRoot()
        val afterBounds = composeRule.onNodeWithTag("viewport_look_compare_after_badge").getUnclippedBoundsInRoot()
        val handleBounds = composeRule.onNodeWithTag("viewport_look_compare_handle").getUnclippedBoundsInRoot()

        // Top inset uses LocalShellOverlayInsets (64.dp) + 8.dp = 72.dp without adding statusTop (28.dp).
        assertEquals(overlayBounds.top.value + 72f, beforeBounds.top.value, 1.5f)
        assertEquals(overlayBounds.top.value + 72f, afterBounds.top.value, 1.5f)

        // Horizontal sides still respect display cutouts because shell overlay horizontal insets are 0.dp.
        assertTrue(
            "Expected Before badge left (${beforeBounds.left}) to clear left cutout+8dp",
            beforeBounds.left >= (overlayBounds.left + (cutoutLeftDp + 7f).dp),
        )
        assertTrue(
            "Expected After badge right (${afterBounds.right}) to clear right cutout+8dp",
            afterBounds.right <= (overlayBounds.right - (cutoutRightDp + 7f).dp),
        )

        // Divider handle remains full-bleed.
        assertEquals(overlayBounds.top.value, handleBounds.top.value, 1f)
        assertEquals(overlayBounds.bottom.value, handleBounds.bottom.value, 1f)
        val expectedHandleCenterX = overlayBounds.left.value + (overlayBounds.right.value - overlayBounds.left.value) * 0.25f
        val actualHandleCenterX = (handleBounds.left.value + handleBounds.right.value) / 2f
        assertEquals(expectedHandleCenterX, actualHandleCenterX, 1.5f)
    }

    @Test
    fun snapshotPreviewOffsetsMotionBadgeBelowBeforeBadgeAndPreservesSplitStateAcrossFraming() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevBattery = host.batterySaverEnabled.value
        host.batterySaverEnabled.value = false
        val afterBmp = createBitmap(128, 72, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(210, 140, 80))
        }
        val beforeBmp = createBitmap(128, 72, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 120, 120))
        }
        val motionClip = ReplayMicroVideoClip(
            mp4Bytes = byteArrayOf(0x00, 0x00, 0x00, 0x18),
            durationMs = 1500L,
            presentationTimestampUs = 0L,
            width = 128,
            height = 72,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SnapshotPreviewSheet(
                        host = host,
                        rawBitmap = afterBmp,
                        beforeBitmap = beforeBmp,
                        motionReplayClip = motionClip,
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

            val beforeBadgeBounds = composeRule.onNodeWithTag("snapshot_preview_before_badge").getUnclippedBoundsInRoot()
            val motionBadgeBounds = composeRule.onNodeWithTag("snapshot_preview_motion_badge").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected motion badge below Before badge when split curtain active (motion=$motionBadgeBounds, before=$beforeBadgeBounds)",
                motionBadgeBounds.top >= beforeBadgeBounds.bottom,
            )

            // Disable the split curtain, then switch framing mode; async framing update must not re-enable split curtain.
            val _ = composeRule.onNodeWithTag("snapshot_preview_split_compare_toggle").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("snapshot_preview_split_overlay").assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("snapshot_preview_frame_fit").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("snapshot_preview_split_overlay").assertDoesNotExist()
        } finally {
            host.batterySaverEnabled.value = prevBattery
            if (!afterBmp.isRecycled) afterBmp.recycle()
            if (!beforeBmp.isRecycled) beforeBmp.recycle()
        }
    }

    @Test
    fun phototoolsDisablesLiveSplitForConstrainedTierGpuOverloadConserveAndPreThrottle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevComp = host.cinematicLookComparison.value
        val prevBattery = host.batterySaverEnabled.value
        val prevStereo = host.stereoPreviewEnabled.value
        val prevBackend = host.renderBackendStatus.value
        val prevTier = host.deviceTierState.value
        val prevStats = host.latestWorldStats.value

        host.cinematicLookComparison.value = CinematicLookComparisonState(
            splitWipeEnabled = true,
            splitRatio = 0.37f,
            referenceLook = CinematicLookSettings(lookFilter = PhotoLookFilter.NOIR),
            referenceLabel = "Noir B&W",
        )
        host.batterySaverEnabled.value = false
        host.stereoPreviewEnabled.value = false
        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
        host.latestWorldStats.value = WorldStats()
        host.renderBackendStatus.value = RenderBackendStatus(
            activeBackend = RenderEngineBackend.FILAMENT,
            activeFilamentApi = FilamentBackendApi.VULKAN,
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

            // Constrained hardware tier disables Split and displays localized constrained-device note while Compare stays available.
            val _ = composeRule.onNodeWithTag("phototools_split_compare")
                .performScrollTo()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextEquals(app.getString(R.string.phototools_split_fallback_constrained_device))
            val _ = composeRule.onNodeWithTag("phototools_compare_hold")
                .performScrollTo()
                .assertIsDisplayed()

            // Standard tier with CONSERVE budget tier disables Split with GPU overload note.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            host.latestWorldStats.value = WorldStats(budgetTier = "CONSERVE")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_split_compare").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note")
                .assertIsDisplayed()
                .assertTextEquals(app.getString(R.string.phototools_split_fallback_gpu_overload))

            // GPU overload flag alone also disables Split with GPU overload note.
            host.latestWorldStats.value = WorldStats(budgetTier = "BALANCED", gpuOverloaded = true)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_split_compare").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note")
                .assertIsDisplayed()
                .assertTextEquals(app.getString(R.string.phototools_split_fallback_gpu_overload))

            // Thermal PRE_THROTTLE (headroom 0.80 in [0.75, 0.90)) disables Split with thermal note.
            host.latestWorldStats.value = WorldStats(budgetTier = "FULL", gpuOverloaded = false)
            host.displayPowerMonitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(
                    thermalThrottling = false,
                    thermalHeadroom = 0.80f,
                ),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_split_compare").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note")
                .assertIsDisplayed()
                .assertTextEquals(app.getString(R.string.phototools_split_fallback_thermal))

            // Split ratio and pinned reference look remain preserved across live split-wipe fallbacks.
            assertEquals(0.37f, host.cinematicLookComparison.value.splitRatio, 1e-6f)
            assertEquals("Noir B&W", host.cinematicLookComparison.value.referenceLabel)
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.cinematicLookComparison.value = prevComp
            host.batterySaverEnabled.value = prevBattery
            host.stereoPreviewEnabled.value = prevStereo
            host.renderBackendStatus.value = prevBackend
            host.applyRuntimeDeviceTierReclassification(prevTier)
            host.latestWorldStats.value = prevStats
        }
    }

    @Test
    fun phototoolsLookCompareBarShowsFallbackNotesForGameModeBatteryAndPostProcessingUnsupported() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevTier = host.deviceTierState.value
        val prevStats = host.latestWorldStats.value
        val prevStereo = host.stereoPreviewEnabled.value

        host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
        host.latestWorldStats.value = WorldStats(budgetTier = "FULL", gpuOverloaded = false)
        host.stereoPreviewEnabled.value = false

        var telemetry by mutableStateOf(
            DisplayPowerTelemetry(
                powerState = DevicePowerState(gameMode = AndroidGameMode.BATTERY),
            ),
        )
        var overrideAvailability by mutableStateOf<LiveSplitWipeAvailability?>(null)
        val comparison = CinematicLookComparisonState(
            splitWipeEnabled = true,
            splitRatio = 0.62f,
            referenceLook = CinematicLookSettings(lookFilter = PhotoLookFilter.GOLDEN_FILM),
            referenceLabel = "Golden Film",
        )
        val backendStatus = RenderBackendStatus(
            activeBackend = RenderEngineBackend.FILAMENT,
            activeFilamentApi = FilamentBackendApi.VULKAN,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val resolved = rememberPhototoolsLiveSplitAvailability(
                        host = host,
                        batterySaverEnabled = false,
                        displayTelemetry = telemetry,
                        renderBackendStatus = backendStatus,
                    )
                    val activeAvailability = overrideAvailability ?: resolved
                    Box {
                        PhototoolsLookCompareBar(
                            comparison = comparison,
                            compareEnabled = true,
                            liveSplitAvailability = activeAvailability,
                            onBypassChange = {},
                            onSplitWipeToggle = {},
                            onTogglePinReference = {},
                            onResetLook = {},
                        )
                        ViewportLookCompareOverlay(
                            visible = activeAvailability.available && comparison.splitWipeEnabled,
                            splitRatio = comparison.splitRatio,
                            beforeLabel = comparison.referenceLabel,
                            onSplitRatioChange = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Android Game Mode Battery disables Split with Battery Saver note and hides viewport curtain.
            val _ = composeRule.onNodeWithTag("phototools_split_compare").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note")
                .assertIsDisplayed()
                .assertTextEquals(app.getString(R.string.phototools_split_fallback_battery))
            composeRule.onNodeWithTag("viewport_look_compare_overlay").assertDoesNotExist()

            // Returning to standard Game Mode re-enables Split and shows the viewport curtain.
            telemetry = DisplayPowerTelemetry(
                powerState = DevicePowerState(gameMode = AndroidGameMode.STANDARD),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_split_compare").assertIsEnabled()
            composeRule.onNodeWithTag("phototools_split_fallback_note").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("viewport_look_compare_overlay").assertIsDisplayed()

            // POST_PROCESSING_UNSUPPORTED disables Split with post-processing note and hides viewport curtain.
            overrideAvailability = LiveSplitWipeAvailability(
                available = false,
                fallbackReason = LiveSplitWipeFallbackReason.POST_PROCESSING_UNSUPPORTED,
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_split_compare").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_split_fallback_note")
                .assertIsDisplayed()
                .assertTextEquals(app.getString(R.string.phototools_split_fallback_post_processing))
            composeRule.onNodeWithTag("viewport_look_compare_overlay").assertDoesNotExist()
        } finally {
            host.applyRuntimeDeviceTierReclassification(prevTier)
            host.latestWorldStats.value = prevStats
            host.stereoPreviewEnabled.value = prevStereo
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun compareHoldChipSupportsDpadCenterAndNumPadEnterHoldAndBlocksWhenDisabled() {
        var bypassActive by mutableStateOf(false)
        var compareEnabled by mutableStateOf(true)
        val bypassEvents = mutableListOf<Boolean>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsLookCompareBar(
                    comparison = CinematicLookComparisonState(bypassActive = bypassActive),
                    compareEnabled = compareEnabled,
                    liveSplitAvailability = LiveSplitWipeAvailability(available = true),
                    onBypassChange = { active ->
                        bypassActive = active
                        bypassEvents += active
                    },
                    onSplitWipeToggle = {},
                    onTogglePinReference = {},
                    onResetLook = {},
                )
            }
        }
        composeRule.waitForIdle()

        val holdChip = composeRule.onNodeWithTag("phototools_compare_hold")
        val _ = holdChip.requestFocus().assertIsFocused()

        val _ = holdChip.performKeyInput { keyDown(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue(bypassActive)

        val _ = holdChip.performKeyInput { keyUp(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertFalse(bypassActive)

        val _ = holdChip.performKeyInput { keyDown(Key.NumPadEnter) }
        composeRule.waitForIdle()
        assertTrue(bypassActive)

        val _ = holdChip.performKeyInput { keyUp(Key.NumPadEnter) }
        composeRule.waitForIdle()
        assertFalse(bypassActive)
        assertEquals(listOf(true, false, true, false), bypassEvents)

        // When disabled, the chip cannot be focused and ignores key activation.
        bypassEvents.clear()
        composeRule.runOnUiThread {
            compareEnabled = false
        }
        composeRule.waitForIdle()

        val _ = holdChip.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        val _ = holdChip.performKeyInput { keyDown(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertFalse(bypassActive)
        assertTrue(bypassEvents.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun compareHoldChipEmitsToggleAudioAcrossPointerKeyAndSemanticsAndStaysSilentWhenDisabled() {
        var bypassActive by mutableStateOf(false)
        var compareEnabled by mutableStateOf(true)
        val sounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsLookCompareBar(
                        comparison = CinematicLookComparisonState(bypassActive = bypassActive),
                        compareEnabled = compareEnabled,
                        liveSplitAvailability = LiveSplitWipeAvailability(available = true),
                        onBypassChange = { bypassActive = it },
                        onSplitWipeToggle = {},
                        onTogglePinReference = {},
                        onResetLook = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val holdChip = composeRule.onNodeWithTag("phototools_compare_hold")

        // Pointer press-and-release emits TOGGLE_ON then TOGGLE_OFF.
        val _ = holdChip.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue(bypassActive)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        val _ = holdChip.performTouchInput { up() }
        composeRule.waitForIdle()
        assertFalse(bypassActive)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON, UiInteractionSound.TOGGLE_OFF), sounds)

        // Keyboard hold suppresses repeat KeyDown TOGGLE_ON spam and stray KeyUp TOGGLE_OFF.
        sounds.clear()
        val _ = holdChip.requestFocus().assertIsFocused()
        val _ = holdChip.performKeyInput { keyDown(Key.Spacebar) }
        composeRule.waitForIdle()
        val _ = holdChip.performKeyInput { keyDown(Key.Enter) }
        composeRule.waitForIdle()
        assertTrue(bypassActive)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        val _ = holdChip.performKeyInput { keyUp(Key.Spacebar) }
        composeRule.waitForIdle()
        val _ = holdChip.performKeyInput { keyUp(Key.Enter) }
        composeRule.waitForIdle()
        assertFalse(bypassActive)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON, UiInteractionSound.TOGGLE_OFF), sounds)

        // Accessibility semantics click toggles active state with TOGGLE_ON / TOGGLE_OFF.
        sounds.clear()
        val _ = holdChip.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(bypassActive)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), sounds)

        val _ = holdChip.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(bypassActive)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON, UiInteractionSound.TOGGLE_OFF), sounds)

        // Disabled chip remains silent for pointer and key input.
        sounds.clear()
        composeRule.runOnUiThread { compareEnabled = false }
        composeRule.waitForIdle()
        val _ = holdChip.performTouchInput {
            down(center)
            up()
        }
        val _ = holdChip.performKeyInput { keyDown(Key.Spacebar) }
        composeRule.waitForIdle()
        assertFalse(bypassActive)
        assertTrue(sounds.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun splitWipeDividerEmitsSliderDetentOnDragArrowKeysAndSetProgress() {
        var ratio by mutableFloatStateOf(0.50f)
        val sounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 180.dp)) {
                        ViewportLookCompareOverlay(
                            visible = true,
                            splitRatio = ratio,
                            beforeLabel = "Before",
                            onSplitRatioChange = { ratio = it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val handle = composeRule.onNodeWithTag("viewport_look_compare_handle")

        // Dragging across detent buckets emits SLIDER_DETENT.
        val _ = handle.performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 120f)
        }
        composeRule.waitForIdle()
        assertTrue("Expected drag to advance ratio (got $ratio)", ratio > 0.50f)
        assertTrue("Expected SLIDER_DETENT on split drag (got $sounds)", UiInteractionSound.SLIDER_DETENT in sounds)

        // Arrow key step emits SLIDER_DETENT after entering D-pad capture and passing the rate-limit interval.
        ShadowSystemClock.advanceBy(Duration.ofMillis(60))
        val ratioBeforeKey = ratio
        val _ = handle.requestFocus().assertIsFocused()
        val _ = handle.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        sounds.clear()
        val _ = handle.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertTrue("Expected DirectionLeft to decrease ratio", ratio < ratioBeforeKey)
        assertEquals(listOf(UiInteractionSound.SLIDER_DETENT), sounds)

        // Semantics setProgress emits SLIDER_DETENT when crossing buckets.
        ShadowSystemClock.advanceBy(Duration.ofMillis(60))
        sounds.clear()
        val _ = handle.performSemanticsAction(SemanticsActions.SetProgress) { action ->
            val _ = action(0.20f)
        }
        composeRule.waitForIdle()
        assertEquals(0.20f, ratio, 0.001f)
        assertEquals(listOf(UiInteractionSound.SLIDER_DETENT), sounds)
    }

    @Test
    fun computeSplitWipeHandleExclusionRectCapsVerticalSpanAndClampsShortContainers() {
        val tallRect = computeSplitWipeHandleExclusionRect(
            stripSize = IntSize(width = 96, height = 800),
            maxVerticalHalfSpanPx = 96f,
        )
        assertEquals(Rect(left = 0f, top = 304f, right = 96f, bottom = 496f), tallRect)

        val shortRect = computeSplitWipeHandleExclusionRect(
            stripSize = IntSize(width = 96, height = 64),
            maxVerticalHalfSpanPx = 96f,
        )
        assertEquals(Rect(left = 0f, top = 0f, right = 96f, bottom = 64f), shortRect)

        assertEquals(
            Rect.Zero,
            computeSplitWipeHandleExclusionRect(
                stripSize = IntSize(width = 0, height = 200),
                maxVerticalHalfSpanPx = 96f,
            ),
        )
        assertEquals(
            Rect.Zero,
            computeSplitWipeHandleExclusionRect(
                stripSize = IntSize(width = 96, height = 200),
                maxVerticalHalfSpanPx = 0f,
            ),
        )
        assertEquals(
            Rect.Zero,
            computeSplitWipeHandleExclusionRect(
                stripSize = IntSize(width = 96, height = 200),
                maxVerticalHalfSpanPx = Float.NaN,
            ),
        )
    }

    @Test
    fun viewportLookCompareOverlayRegistersBoundedSystemGestureExclusionAtBothEdgesAndClearsWhenHidden() {
        var hostView: View? = null
        var visible by mutableStateOf(true)
        var splitRatio by mutableFloatStateOf(CinematicLook.MIN_SPLIT_WIPE_RATIO)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 600.dp)) {
                    ViewportLookCompareOverlay(
                        visible = visible,
                        splitRatio = splitRatio,
                        beforeLabel = "Before",
                        onSplitRatioChange = { splitRatio = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density

        for (targetRatio in listOf(CinematicLook.MIN_SPLIT_WIPE_RATIO, CinematicLook.MAX_SPLIT_WIPE_RATIO)) {
            composeRule.runOnUiThread { splitRatio = targetRatio }
            composeRule.waitForIdle()

            val handleBounds = composeRule.onNodeWithTag("viewport_look_compare_handle").getUnclippedBoundsInRoot()
            val rects = view.systemGestureExclusionRects
            assertEquals("Expected one exclusion rect at splitRatio=$targetRatio", 1, rects.size)
            val rect = rects.single()

            val expectedHeightPx = 96f * density
            val expectedCenterYPx = ((handleBounds.top.value + handleBounds.bottom.value) * 0.5f) * density
            val actualCenterYPx = (rect.top + rect.bottom) * 0.5f
            val expectedLeftPx = handleBounds.left.value * density
            val expectedRightPx = handleBounds.right.value * density

            assertTrue(
                "Exclusion height (${rect.height() / density}dp) must stay under Android's 200dp cap",
                rect.height() / density < 200f,
            )
            assertTrue(
                "Expected exclusion height ~96dp (actual=${rect.height() / density}dp) at splitRatio=$targetRatio",
                abs(rect.height() - expectedHeightPx) <= 2f,
            )
            assertTrue(
                "Expected exclusion rect vertically centered on handle (actual=$actualCenterYPx, expected=$expectedCenterYPx)",
                abs(actualCenterYPx - expectedCenterYPx) <= 2f,
            )
            assertTrue(
                "Expected exclusion rect horizontal bounds to match 48dp handle strip (rect=$rect, handle=$handleBounds)",
                abs(rect.left - expectedLeftPx) <= 2f && abs(rect.right - expectedRightPx) <= 2f,
            )
        }

        composeRule.runOnUiThread { visible = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("viewport_look_compare_overlay").assertDoesNotExist()
        assertTrue(
            "Hidden ViewportLookCompareOverlay must clear systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
            view.systemGestureExclusionRects.isEmpty(),
        )
    }

    @Test
    fun snapshotPreviewSplitCurtainRegistersBoundedExclusionClampsShortContainersAndClearsWhenHidden() {
        var hostView: View? = null
        var visible by mutableStateOf(true)
        var splitRatio by mutableFloatStateOf(CinematicLook.MIN_SPLIT_WIPE_RATIO)
        var containerHeight by mutableStateOf(320.dp)
        val afterBmp = createBitmap(128, 72, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(210, 140, 80))
        }
        val beforeBmp = createBitmap(128, 72, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 120, 120))
        }

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 360.dp, height = containerHeight)) {
                        if (visible) {
                            SnapshotPreviewSplitCurtain(
                                beforeBitmap = beforeBmp,
                                afterBitmap = afterBmp,
                                contentScale = ContentScale.Crop,
                                splitRatio = splitRatio,
                                beforeLabel = "Before",
                                onSplitRatioChange = { splitRatio = it },
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val view = requireNotNull(hostView)
            val density = composeRule.density.density

            for (targetRatio in listOf(CinematicLook.MIN_SPLIT_WIPE_RATIO, CinematicLook.MAX_SPLIT_WIPE_RATIO)) {
                composeRule.runOnUiThread { splitRatio = targetRatio }
                composeRule.waitForIdle()

                val handleBounds = composeRule.onNodeWithTag("snapshot_preview_split_handle").getUnclippedBoundsInRoot()
                val rects = view.systemGestureExclusionRects
                assertEquals("Expected one exclusion rect for snapshot curtain at splitRatio=$targetRatio", 1, rects.size)
                val rect = rects.single()

                val expectedHeightPx = 96f * density
                val expectedLeftPx = handleBounds.left.value * density
                val expectedRightPx = handleBounds.right.value * density

                assertTrue(
                    "Snapshot curtain exclusion height (${rect.height() / density}dp) must stay under 200dp cap",
                    rect.height() / density < 200f,
                )
                assertTrue(
                    "Expected snapshot curtain exclusion height ~96dp (actual=${rect.height() / density}dp)",
                    abs(rect.height() - expectedHeightPx) <= 2f,
                )
                assertTrue(
                    "Expected snapshot curtain exclusion rect to align with handle strip (rect=$rect, handle=$handleBounds)",
                    abs(rect.left - expectedLeftPx) <= 2f && abs(rect.right - expectedRightPx) <= 2f,
                )
            }

            // Short container under 96dp tall clamps the exclusion rect cleanly to container bounds.
            composeRule.runOnUiThread { containerHeight = 64.dp }
            composeRule.waitForIdle()

            val shortOverlayBounds = composeRule.onNodeWithTag("snapshot_preview_split_overlay").getUnclippedBoundsInRoot()
            val shortRects = view.systemGestureExclusionRects
            assertEquals("Expected one exclusion rect in short container", 1, shortRects.size)
            val shortRect = shortRects.single()
            val shortContainerHeightPx = (shortOverlayBounds.bottom.value - shortOverlayBounds.top.value) * density
            assertTrue(
                "Short container exclusion height (${shortRect.height()}) must clamp to container height ($shortContainerHeightPx)",
                abs(shortRect.height() - shortContainerHeightPx) <= 2f,
            )
            assertTrue(
                "Short container exclusion top (${shortRect.top}) and bottom (${shortRect.bottom}) must stay within overlay bounds",
                shortRect.top >= (shortOverlayBounds.top.value * density) - 2f &&
                    shortRect.bottom <= (shortOverlayBounds.bottom.value * density) + 2f,
            )

            // Removing the split curtain clears the exclusion rect.
            composeRule.runOnUiThread { visible = false }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("snapshot_preview_split_overlay").assertDoesNotExist()
            assertTrue(
                "Hidden SnapshotPreviewSplitCurtain must clear systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
                view.systemGestureExclusionRects.isEmpty(),
            )
        } finally {
            if (!afterBmp.isRecycled) afterBmp.recycle()
            if (!beforeBmp.isRecycled) beforeBmp.recycle()
        }
    }

    @Test
    fun resolveLocalHingeSpanPxConvertsWindowHingeBoundsAndExpandsZeroWidthCrease() {
        assertNull(
            resolveLocalHingeSpanPx(
                posture = WindowPostureState.FLAT,
                containerOriginXPx = 0f,
                containerOriginYPx = 0f,
                containerWidthPx = 1000f,
                containerHeightPx = 800f,
                density = 2f,
            ),
        )

        val occludingBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 490, top = 0, right = 510, bottom = 800),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        assertEquals(
            SplitWipeLocalHingeSpanPx(startPx = 490f, endPx = 510f),
            resolveLocalHingeSpanPx(
                posture = occludingBook,
                containerOriginXPx = 0f,
                containerOriginYPx = 0f,
                containerWidthPx = 1000f,
                containerHeightPx = 800f,
                density = 1f,
            ),
        )

        val flexibleCreaseBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 500, bottom = 800),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.NONE,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        // COMPACT_MIN_CREASE_GAP_DP = 8dp -> 16px at density 2f -> [492, 508].
        assertEquals(
            SplitWipeLocalHingeSpanPx(startPx = 492f, endPx = 508f),
            resolveLocalHingeSpanPx(
                posture = flexibleCreaseBook,
                containerOriginXPx = 0f,
                containerOriginYPx = 0f,
                containerWidthPx = 1000f,
                containerHeightPx = 800f,
                density = 2f,
            ),
        )

        // Overlay confined to the right half pane treats the hinge as outside.
        assertNull(
            resolveLocalHingeSpanPx(
                posture = flexibleCreaseBook,
                containerOriginXPx = 508f,
                containerOriginYPx = 0f,
                containerWidthPx = 492f,
                containerHeightPx = 800f,
                density = 2f,
            ),
        )

        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 392, right = 1000, bottom = 408),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        assertEquals(
            SplitWipeLocalHingeSpanPx(startPx = 292f, endPx = 308f),
            resolveLocalHingeSpanPx(
                posture = tabletop,
                containerOriginXPx = 0f,
                containerOriginYPx = 100f,
                containerWidthPx = 1000f,
                containerHeightPx = 600f,
                density = 1f,
            ),
        )
    }

    @Test
    fun resolveSplitWipeHandleCenterYPxCentersInUpperPaneAndFallsBackToLargerPane() {
        assertEquals(
            400f,
            resolveSplitWipeHandleCenterYPx(
                containerHeightPx = 800f,
                handleSizePx = 32f,
                posture = WindowPostureState.FLAT,
                density = 1f,
                verticalPaddingPx = 8f,
            ),
            1e-4f,
        )

        val centeredTabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 392, right = 1000, bottom = 408),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        // Upper pane is [0, 392] -> centered at 196f.
        assertEquals(
            196f,
            resolveSplitWipeHandleCenterYPx(
                containerHeightPx = 800f,
                handleSizePx = 32f,
                posture = centeredTabletop,
                density = 1f,
                verticalPaddingPx = 8f,
            ),
            1e-4f,
        )

        // Upper pane shorter than 32px orb + 2*8px padding = 48px -> relocates to larger lower pane [46, 800].
        val shortUpperTabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 30, right = 1000, bottom = 46),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        assertEquals(
            46f + (800f - 46f) * 0.5f,
            resolveSplitWipeHandleCenterYPx(
                containerHeightPx = 800f,
                handleSizePx = 32f,
                posture = shortUpperTabletop,
                density = 1f,
                verticalPaddingPx = 8f,
            ),
            1e-4f,
        )

        // Hinge outside container keeps default vertical center.
        assertEquals(
            196f,
            resolveSplitWipeHandleCenterYPx(
                containerHeightPx = 392f,
                handleSizePx = 32f,
                posture = centeredTabletop,
                containerOriginYPx = 408f,
                density = 1f,
                verticalPaddingPx = 8f,
            ),
            1e-4f,
        )
    }

    @Test
    fun resolveHingeSafeSplitRatioClearsBookHingeRespectsDirectionAndIgnoresOutsideHinge() {
        assertEquals(
            0.5f,
            resolveHingeSafeSplitRatio(
                splitRatio = 0.5f,
                containerWidthPx = 1000f,
                handleStripWidthPx = 48f,
                posture = WindowPostureState.FLAT,
            ),
            1e-4f,
        )

        val book = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 490, top = 0, right = 510, bottom = 800),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        // Strip half-width = 24px -> leftSafe = 466/1000 = 0.466, rightSafe = 534/1000 = 0.534.
        assertEquals(
            0.466f,
            resolveHingeSafeSplitRatio(
                splitRatio = 0.5f,
                containerWidthPx = 1000f,
                handleStripWidthPx = 48f,
                posture = book,
            ),
            1e-4f,
        )
        assertEquals(
            0.534f,
            resolveHingeSafeSplitRatio(
                splitRatio = 0.51f,
                containerWidthPx = 1000f,
                handleStripWidthPx = 48f,
                posture = book,
            ),
            1e-4f,
        )
        assertEquals(
            0.30f,
            resolveHingeSafeSplitRatio(
                splitRatio = 0.30f,
                containerWidthPx = 1000f,
                handleStripWidthPx = 48f,
                posture = book,
            ),
            1e-4f,
        )

        // Keyboard preferred directions skip across the hinge band.
        assertEquals(
            0.466f,
            resolveHingeSafeSplitRatio(
                splitRatio = 0.52f,
                containerWidthPx = 1000f,
                handleStripWidthPx = 48f,
                posture = book,
                preferredDirection = -1,
            ),
            1e-4f,
        )
        assertEquals(
            0.534f,
            resolveHingeSafeSplitRatio(
                splitRatio = 0.48f,
                containerWidthPx = 1000f,
                handleStripWidthPx = 48f,
                posture = book,
                preferredDirection = 1,
            ),
            1e-4f,
        )

        // Hinge near left edge where leftSafeRatio < MIN_SPLIT_WIPE_RATIO nudges to right safe side.
        val leftEdgeBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 20, top = 0, right = 40, bottom = 800),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        val nudgedFromLeftEdge = resolveHingeSafeSplitRatio(
            splitRatio = 0.05f,
            containerWidthPx = 1000f,
            handleStripWidthPx = 48f,
            posture = leftEdgeBook,
        )
        assertEquals(0.064f, nudgedFromLeftEdge, 1e-4f)
        assertTrue(nudgedFromLeftEdge in CinematicLook.MIN_SPLIT_WIPE_RATIO..CinematicLook.MAX_SPLIT_WIPE_RATIO)

        // Hinge outside container keeps splitRatio at 0.5f.
        assertEquals(
            0.5f,
            resolveHingeSafeSplitRatio(
                splitRatio = 0.5f,
                containerWidthPx = 490f,
                handleStripWidthPx = 48f,
                posture = book,
                containerOriginXPx = 510f,
            ),
            1e-4f,
        )
    }

    @Test
    fun computeSplitWipeHandleExclusionRectHonorsRelocatedCenterY() {
        val relocated = computeSplitWipeHandleExclusionRect(
            stripSize = IntSize(width = 96, height = 800),
            maxVerticalHalfSpanPx = 96f,
            centerYPx = 180f,
        )
        assertEquals(Rect(left = 0f, top = 84f, right = 96f, bottom = 276f), relocated)

        val nearTop = computeSplitWipeHandleExclusionRect(
            stripSize = IntSize(width = 96, height = 800),
            maxVerticalHalfSpanPx = 96f,
            centerYPx = 30f,
        )
        assertEquals(Rect(left = 0f, top = 0f, right = 96f, bottom = 126f), nearTop)

        val nonFiniteFallback = computeSplitWipeHandleExclusionRect(
            stripSize = IntSize(width = 96, height = 800),
            maxVerticalHalfSpanPx = 96f,
            centerYPx = Float.NaN,
        )
        assertEquals(Rect(left = 0f, top = 304f, right = 96f, bottom = 496f), nonFiniteFallback)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun viewportLookCompareOverlayClearsBookHingeOnOpenDragEndAndKeyboardSteps() {
        val density = composeRule.density.density
        val overlayWidthDp = 360f
        val overlayHeightDp = 240f
        val hingeLeftPx = (174f * density).toInt()
        val hingeRightPx = (186f * density).toInt()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(
                left = hingeLeftPx,
                top = 0,
                right = hingeRightPx,
                bottom = (overlayHeightDp * density).toInt(),
            ),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        var posture by mutableStateOf(bookPosture)
        var splitRatio by mutableFloatStateOf(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = overlayWidthDp.dp, height = overlayHeightDp.dp)) {
                        ViewportLookCompareOverlay(
                            visible = true,
                            splitRatio = splitRatio,
                            beforeLabel = "Before",
                            onSplitRatioChange = { splitRatio = it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hingeLeftDp = hingeLeftPx / density
        val hingeRightDp = hingeRightPx / density
        val handle = composeRule.onNodeWithTag("viewport_look_compare_handle")
        val initialHandleBounds = handle.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected BOOK open nudge to move 48dp handle strip clear of vertical hinge [$hingeLeftDp, $hingeRightDp] (handle=$initialHandleBounds, ratio=$splitRatio)",
            initialHandleBounds.right.value <= hingeLeftDp + 1.5f ||
                initialHandleBounds.left.value >= hingeRightDp - 1.5f,
        )
        assertTrue("Expected default 0.5f splitRatio to be nudged off hinge (got $splitRatio)", abs(splitRatio - 0.5f) > 0.01f)

        // Pressing DirectionRight skips across the vertical hinge to the right safe side.
        val _ = handle.requestFocus().assertIsFocused()
        val _ = handle.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = handle.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()

        val rightHandleBounds = handle.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected DirectionRight to skip handle strip past right hinge edge $hingeRightDp (handle=$rightHandleBounds, ratio=$splitRatio)",
            rightHandleBounds.left.value >= hingeRightDp - 1.5f,
        )

        // Pressing DirectionLeft skips back across the vertical hinge to the left safe side.
        val _ = handle.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        val leftHandleBounds = handle.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected DirectionLeft to skip handle strip past left hinge edge $hingeLeftDp (handle=$leftHandleBounds, ratio=$splitRatio)",
            leftHandleBounds.right.value <= hingeLeftDp + 1.5f,
        )

        // Dragging into the hinge center and releasing snaps clear of the hinge band.
        val dragToCenterPx = (overlayWidthDp * 0.5f - (leftHandleBounds.left.value + leftHandleBounds.right.value) * 0.5f) * density
        val _ = handle.performTouchInput {
            swipeRight(startX = centerX, endX = centerX + dragToCenterPx)
        }
        composeRule.waitForIdle()
        val postDragHandleBounds = handle.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected drag end to snap 48dp handle strip clear of vertical hinge [$hingeLeftDp, $hingeRightDp] (handle=$postDragHandleBounds, ratio=$splitRatio)",
            postDragHandleBounds.right.value <= hingeLeftDp + 1.5f ||
                postDragHandleBounds.left.value >= hingeRightDp - 1.5f,
        )

        // Switching to FLAT posture keeps user-selected 0.5f untouched.
        composeRule.runOnUiThread {
            posture = WindowPostureState.FLAT
            splitRatio = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO
        }
        composeRule.waitForIdle()
        assertEquals(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO, splitRatio, 1e-4f)
    }

    @Test
    fun viewportLookCompareOverlayKeepsDefaultRatioWhenBookHingeFallsOutsideContainer() {
        val density = composeRule.density.density
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(
                left = (150f * density).toInt(),
                top = 0,
                right = (166f * density).toInt(),
                bottom = (240f * density).toInt(),
            ),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        var splitRatio by mutableFloatStateOf(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 400.dp, height = 240.dp)) {
                        Box(
                            modifier = Modifier
                                .absoluteOffset(x = 180.dp, y = 0.dp)
                                .size(width = 200.dp, height = 240.dp),
                        ) {
                            ViewportLookCompareOverlay(
                                visible = true,
                                splitRatio = splitRatio,
                                beforeLabel = "Before",
                                onSplitRatioChange = { splitRatio = it },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "Expected splitRatio to remain 0.5f when BOOK hinge lies outside the overlay container",
            CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
            splitRatio,
            1e-4f,
        )
    }

    @Test
    fun viewportLookCompareOverlayRelocatesOrbAndExclusionAboveTabletopHingeAndStaysCenteredInFlat() {
        var hostView: View? = null
        val density = composeRule.density.density
        val overlayWidthDp = 360f
        val overlayHeightDp = 400f
        val centeredHingeTopPx = (192f * density).toInt()
        val centeredHingeBottomPx = (208f * density).toInt()
        val centeredTabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(
                left = 0,
                top = centeredHingeTopPx,
                right = (overlayWidthDp * density).toInt(),
                bottom = centeredHingeBottomPx,
            ),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        val shortUpperTabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(
                left = 0,
                top = (20f * density).toInt(),
                right = (overlayWidthDp * density).toInt(),
                bottom = (36f * density).toInt(),
            ),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        var posture by mutableStateOf(centeredTabletop)
        var splitRatio by mutableFloatStateOf(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO)

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = overlayWidthDp.dp, height = overlayHeightDp.dp)) {
                        ViewportLookCompareOverlay(
                            visible = true,
                            splitRatio = splitRatio,
                            beforeLabel = "Before",
                            onSplitRatioChange = { splitRatio = it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val overlayBounds = composeRule.onNodeWithTag("viewport_look_compare_overlay").getUnclippedBoundsInRoot()
        val orbNode = composeRule.onNodeWithTag("viewport_look_compare_handle_orb")

        // Centered TABLETOP hinge: 32dp grab orb and systemGestureExclusion center in upper pane above hinge.
        val upperOrbBounds = orbNode.getUnclippedBoundsInRoot()
        val hingeTopDp = overlayBounds.top.value + centeredHingeTopPx / density
        assertTrue(
            "Expected TABLETOP grab orb bottom (${upperOrbBounds.bottom.value}dp) to stay above hinge top (${hingeTopDp}dp)",
            upperOrbBounds.bottom.value <= hingeTopDp + 1.5f,
        )
        val expectedUpperCenterDp = overlayBounds.top.value + (centeredHingeTopPx / density) * 0.5f
        val actualUpperCenterDp = (upperOrbBounds.top.value + upperOrbBounds.bottom.value) * 0.5f
        assertEquals(expectedUpperCenterDp, actualUpperCenterDp, 2f)

        val upperExclusionRects = view.systemGestureExclusionRects
        assertEquals(1, upperExclusionRects.size)
        val upperExclusionCenterDp = (upperExclusionRects.single().top + upperExclusionRects.single().bottom) * 0.5f / density
        assertEquals(expectedUpperCenterDp, upperExclusionCenterDp, 2f)

        // Short upper pane in TABLETOP: orb relocates to the larger lower pane below the hinge instead of clipping.
        composeRule.runOnUiThread { posture = shortUpperTabletop }
        composeRule.waitForIdle()
        val lowerOrbBounds = orbNode.getUnclippedBoundsInRoot()
        val shortHingeBottomDp = overlayBounds.top.value + 36f
        assertTrue(
            "Expected grab orb top (${lowerOrbBounds.top.value}dp) to move below short upper hinge (${shortHingeBottomDp}dp)",
            lowerOrbBounds.top.value >= shortHingeBottomDp - 1.5f,
        )

        // FLAT posture: orb returns to vertical center of the overlay and splitRatio stays 0.5f.
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val flatOrbBounds = orbNode.getUnclippedBoundsInRoot()
        val expectedFlatCenterDp = (overlayBounds.top.value + overlayBounds.bottom.value) * 0.5f
        val actualFlatCenterDp = (flatOrbBounds.top.value + flatOrbBounds.bottom.value) * 0.5f
        assertEquals(expectedFlatCenterDp, actualFlatCenterDp, 2f)
        assertEquals(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO, splitRatio, 1e-4f)
    }
}
