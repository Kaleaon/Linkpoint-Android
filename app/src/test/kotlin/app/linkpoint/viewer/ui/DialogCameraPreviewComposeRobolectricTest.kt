package app.linkpoint.viewer.ui

import androidx.camera.core.ImageCapture
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.poser.LiveCameraCapturePreview
import app.linkpoint.viewer.ui.poser.PoseCaptureCameraSessionBinder
import app.linkpoint.viewer.ui.poser.PoseCaptureMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger

/**
 * Robolectric Compose tests verifying that [DialogCameraPreview] configures
 * [PreviewView.ImplementationMode.COMPATIBLE] and [PreviewView.ScaleType.FILL_CENTER],
 * invokes release cleanup cleanly, and is wired into all four scrollable camera dialogs.
 */
@RunWith(RobolectricTestRunner::class)
class DialogCameraPreviewComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun dialogCameraPreviewDefaultsToCompatibleFillCenterAndReleasesOnDispose() {
        var visible by mutableStateOf(true)
        var recompositionTick by mutableIntStateOf(0)
        val createdViews = ArrayList<PreviewView>()
        val releasedEvents = ArrayList<Pair<Int, PreviewView>>()

        composeRule.setContent {
            val tick = recompositionTick
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(240.dp)) {
                    if (visible) {
                        DialogCameraPreview(
                            onPreviewViewCreated = { createdViews += it },
                            onPreviewViewReleased = { releasedEvents += tick to it },
                            modifier = Modifier
                                .size(240.dp)
                                .testTag("dialog_camera_preview_test"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("dialog_camera_preview_test").assertIsDisplayed()
        assertEquals(1, createdViews.size)
        val created = createdViews.single()
        assertEquals(PreviewView.ImplementationMode.COMPATIBLE, created.implementationMode)
        assertEquals(PreviewView.ScaleType.FILL_CENTER, created.scaleType)
        assertEquals(0, releasedEvents.size)

        // Recomposition updates callbacks via rememberUpdatedState without recreating the PreviewView.
        composeRule.runOnIdle { recompositionTick = 2 }
        composeRule.waitForIdle()
        assertEquals(1, createdViews.size)
        assertEquals(0, releasedEvents.size)

        // Removing the composable invokes onPreviewViewReleased with the latest callback and exact PreviewView.
        composeRule.runOnIdle { visible = false }
        composeRule.waitForIdle()

        assertEquals(1, releasedEvents.size)
        assertEquals(2, releasedEvents.single().first)
        assertSame(created, releasedEvents.single().second)
    }

    @Test
    fun cameraTextureCaptureDialogConfiguresCompatiblePreviewView() {
        val fakeLifecycle = FakeLifecycleOwner()
        var boundPreviewView: PreviewView? = null
        var showDialog by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycle) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showDialog) {
                        CameraTextureCaptureDialog(
                            onCaptured = { _, _ -> },
                            onDismiss = { showDialog = false },
                            cameraBinder = { previewView, _, _, onBound, _ ->
                                boundPreviewView = previewView
                                onBound(ImageCapture.Builder().build())
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_capture_viewfinder").assertIsDisplayed()
        val pv = boundPreviewView
        assertNotNull(pv)
        assertEquals(PreviewView.ImplementationMode.COMPATIBLE, pv?.implementationMode)
        assertEquals(PreviewView.ScaleType.FILL_CENTER, pv?.scaleType)

        composeRule.runOnIdle { showDialog = false }
        composeRule.waitForIdle()
    }

    @Test
    fun cameraColorEyedropperDialogConfiguresCompatiblePreviewViewAndUnbindsOnDismiss() {
        val fakeLifecycle = FakeLifecycleOwner()
        var boundPreviewView: PreviewView? = null
        val unbindCount = AtomicInteger(0)
        var showDialog by mutableStateOf(true)

        val fakeBinder: CameraColorSessionBinder = { previewView, _, _, _, _, _, _, onBound, _ ->
            boundPreviewView = previewView
            onBound(
                object : CameraColorSessionHandle {
                    override val hasTorch: Boolean = false
                    override fun setTorchEnabled(enabled: Boolean) = Unit
                },
            )
            val unbind: () -> Unit = {
                val _ = unbindCount.incrementAndGet()
            }
            unbind
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycle) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showDialog) {
                        CameraColorEyedropperDialog(
                            hasCameraHardware = true,
                            cameraPermissionGranted = true,
                            cameraPermissionDenied = false,
                            onRequestCameraPermission = {},
                            onColorSelected = { showDialog = false },
                            onDismiss = { showDialog = false },
                            cameraSessionBinder = fakeBinder,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_eyedropper_viewfinder").assertIsDisplayed()
        val pv = boundPreviewView
        assertNotNull(pv)
        assertEquals(PreviewView.ImplementationMode.COMPATIBLE, pv?.implementationMode)
        assertEquals(PreviewView.ScaleType.FILL_CENTER, pv?.scaleType)
        assertEquals(0, unbindCount.get())

        composeRule.runOnIdle { showDialog = false }
        composeRule.waitForIdle()
        assertEquals(1, unbindCount.get())
    }

    @Test
    fun eepCameraLightingCaptureDialogConfiguresCompatiblePreviewView() {
        val fakeLifecycle = FakeLifecycleOwner()
        val baseDraft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0)
        var boundPreviewView: PreviewView? = null
        val unbindCount = AtomicInteger(0)
        var showDialog by mutableStateOf(true)

        val fakeBinder: EepCameraSessionBinder = { previewView, _, _, _, _, onBound, _ ->
            boundPreviewView = previewView
            onBound(
                object : EepCameraCaptureHandle {
                    override fun captureLighting(
                        baseDraft: EepDraftState,
                        onSuccess: (EepDraftState) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) {
                        onSuccess(baseDraft)
                    }
                },
            )
            val unbind: () -> Unit = {
                val _ = unbindCount.incrementAndGet()
            }
            unbind
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycle) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showDialog) {
                        EepCameraLightingCaptureDialog(
                            baseDraft = baseDraft,
                            onMatched = { showDialog = false },
                            onDismiss = { showDialog = false },
                            cameraSessionBinder = fakeBinder,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_camera_match_viewfinder").assertIsDisplayed()
        val pv = boundPreviewView
        assertNotNull(pv)
        assertEquals(PreviewView.ImplementationMode.COMPATIBLE, pv?.implementationMode)
        assertEquals(PreviewView.ScaleType.FILL_CENTER, pv?.scaleType)
        assertEquals(0, unbindCount.get())

        composeRule.runOnIdle { showDialog = false }
        composeRule.waitForIdle()
        assertEquals(1, unbindCount.get())
    }

    @Test
    fun poseCaptureLiveCameraPreviewConfiguresCompatiblePreviewView() {
        val fakeLifecycle = FakeLifecycleOwner()
        var boundPreviewView: PreviewView? = null
        val unbindCount = AtomicInteger(0)
        var visible by mutableStateOf(true)

        val fakeBinder: PoseCaptureCameraSessionBinder = { previewView, _, _, _, _, _, _, _ ->
            boundPreviewView = previewView
            {
                val _ = unbindCount.incrementAndGet()
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycle) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (visible) {
                        LiveCameraCapturePreview(
                            captureMode = PoseCaptureMode.BODY,
                            useFrontCamera = false,
                            onLandmarksDetected = {},
                            onFaceDetected = {},
                            onDetectionError = {},
                            onCameraError = {},
                            cameraSessionBinder = fakeBinder,
                            modifier = Modifier.testTag("poser_capture_camera_preview"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_capture_camera_preview").assertIsDisplayed()
        val pv = boundPreviewView
        assertNotNull(pv)
        assertEquals(PreviewView.ImplementationMode.COMPATIBLE, pv?.implementationMode)
        assertEquals(PreviewView.ScaleType.FILL_CENTER, pv?.scaleType)
        assertEquals(0, unbindCount.get())

        composeRule.runOnIdle { visible = false }
        composeRule.waitForIdle()
        assertEquals(1, unbindCount.get())
    }
}
