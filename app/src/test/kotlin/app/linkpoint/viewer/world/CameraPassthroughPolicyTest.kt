package app.linkpoint.viewer.world

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.isSevereAdaptiveFrameBudget
import app.linkpoint.viewer.ui.labelRes
import app.linkpoint.viewer.ui.resolveCameraPassthroughNoticeRes
import app.linkpoint.viewer.ui.resolvePassthroughSnapshotMaxLongEdgePx
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import com.google.android.filament.SwapChainFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraPassthroughPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun swapChainFlagsRequireBothPassthroughAndHardwareTranslucentSupport() {
        assertEquals(
            SwapChainFlags.CONFIG_TRANSPARENT,
            CameraPassthroughPolicy.resolveSwapChainFlags(
                transparentPassthrough = true,
                translucentBlendSupported = true,
            ),
        )
        assertEquals(
            SwapChainFlags.CONFIG_DEFAULT,
            CameraPassthroughPolicy.resolveSwapChainFlags(
                transparentPassthrough = true,
                translucentBlendSupported = false,
            ),
        )
        assertEquals(
            SwapChainFlags.CONFIG_DEFAULT,
            CameraPassthroughPolicy.resolveSwapChainFlags(
                transparentPassthrough = false,
                translucentBlendSupported = true,
            ),
        )
        assertEquals(
            SwapChainFlags.CONFIG_DEFAULT,
            CameraPassthroughPolicy.resolveSwapChainFlags(
                transparentPassthrough = false,
                translucentBlendSupported = false,
            ),
        )
    }

    @Test
    fun selectingCameraPassthroughAutoIsolatesSelfOnlyWhenNoObjectIsolated() {
        val base = CinematicLookSettings.DEFAULT
        assertFalse(base.isolateSelfOnly)

        val autoIsolated = CameraPassthroughPolicy.resolveBackdropSelection(
            current = base,
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            hasExplicitObjectIsolation = false,
        )
        assertEquals(StudioBackdropMode.CAMERA_PASSTHROUGH, autoIsolated.studioBackdrop)
        assertTrue(autoIsolated.isolateSelfOnly)

        val objectIsolated = CameraPassthroughPolicy.resolveBackdropSelection(
            current = base,
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            hasExplicitObjectIsolation = true,
        )
        assertEquals(StudioBackdropMode.CAMERA_PASSTHROUGH, objectIsolated.studioBackdrop)
        assertFalse(objectIsolated.isolateSelfOnly)

        val restoredWorld = CameraPassthroughPolicy.resolveBackdropSelection(
            current = autoIsolated,
            backdrop = StudioBackdropMode.WORLD,
            hasExplicitObjectIsolation = false,
        )
        assertEquals(StudioBackdropMode.WORLD, restoredWorld.studioBackdrop)
    }

    @Test
    fun stateTransitionsCoverActivePauseThermalHardwareAndPermissionFallbacks() {
        val active = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
        )
        assertTrue(active.requested)
        assertTrue(active.active)
        assertEquals(CameraPassthroughUnavailableReason.NONE, active.unavailableReason)
        assertFalse(active.shouldRevertBackdrop)

        // ON_PAUSE immediately deactivates CameraX without reverting user's backdrop selection.
        val paused = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = false,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
        )
        assertFalse(paused.active)
        assertFalse(paused.shouldRevertBackdrop)

        // Severe thermal escalation unbinds CameraX and surfaces thermal notice.
        val thermal = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = true,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
        )
        assertFalse(thermal.active)
        assertEquals(CameraPassthroughUnavailableReason.THERMAL_THROTTLED, thermal.unavailableReason)

        // Software OpenGL ES / unsupported backend reverts backdrop cleanly.
        val unsupported = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = false,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
        )
        assertFalse(unsupported.active)
        assertTrue(unsupported.shouldRevertBackdrop)
        assertEquals(CameraPassthroughUnavailableReason.UNSUPPORTED_BACKEND, unsupported.unavailableReason)

        // Missing camera hardware reverts backdrop cleanly.
        val noCamera = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = false,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
        )
        assertFalse(noCamera.active)
        assertTrue(noCamera.shouldRevertBackdrop)
        assertEquals(CameraPassthroughUnavailableReason.NO_CAMERA_HARDWARE, noCamera.unavailableReason)

        // Denied permission reverts backdrop cleanly.
        val denied = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = false,
            permissionDenied = true,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
        )
        assertFalse(denied.active)
        assertTrue(denied.shouldRevertBackdrop)
        assertEquals(CameraPassthroughUnavailableReason.PERMISSION_DENIED, denied.unavailableReason)

        // Lens toggle round-trip.
        assertEquals(CameraPassthroughLens.FRONT, CameraPassthroughLens.REAR.toggled())
        assertEquals(CameraPassthroughLens.REAR, CameraPassthroughLens.FRONT.toggled())
    }

    @Test
    fun arCoreBackendSelectionFallbackReasonsAndSwapChainFlags() {
        // Rear camera + ARCore installed + healthy session selects ARCore 6DoF and opaque swapchain.
        val arActive = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreSessionFailed = false,
            arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
            liveLightMatchRequested = true,
        )
        assertTrue(arActive.isArCoreActive)
        assertFalse(arActive.isCameraXActive)
        assertTrue(arActive.isSurfaceAnchored)
        assertTrue(arActive.liveLightMatchEnabled)
        assertEquals(ArCoreFallbackReason.NONE, arActive.arCoreFallbackReason)
        assertEquals(
            SwapChainFlags.CONFIG_DEFAULT,
            CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
                backend = arActive.backend,
                translucentBlendSupported = true,
            ),
        )

        // Front camera falls back cleanly to 2D CameraX with translucent swapchain.
        val frontFallback = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.FRONT,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            liveLightMatchRequested = true,
        )
        assertTrue(frontFallback.isCameraXActive)
        assertFalse(frontFallback.isArCoreActive)
        assertFalse(frontFallback.liveLightMatchEnabled)
        assertEquals(ArCoreFallbackReason.FRONT_CAMERA, frontFallback.arCoreFallbackReason)
        assertEquals(
            SwapChainFlags.CONFIG_TRANSPARENT,
            CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
                backend = frontFallback.backend,
                translucentBlendSupported = true,
            ),
        )

        // Unsupported device falls back to 2D CameraX with ARCORE_UNSUPPORTED reason.
        val unsupported = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.UNSUPPORTED,
        )
        assertTrue(unsupported.isCameraXActive)
        assertEquals(ArCoreFallbackReason.ARCORE_UNSUPPORTED, unsupported.arCoreFallbackReason)

        // Missing Google Play Services for AR falls back to 2D CameraX with ARCORE_INSTALL_REQUIRED.
        val needsInstall = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_NEEDS_INSTALL,
        )
        assertTrue(needsInstall.isCameraXActive)
        assertEquals(ArCoreFallbackReason.ARCORE_INSTALL_REQUIRED, needsInstall.arCoreFallbackReason)

        // Runtime session error falls back cleanly to 2D CameraX with ARCORE_SESSION_FAILED.
        val sessionFailed = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreSessionFailed = true,
        )
        assertTrue(sessionFailed.isCameraXActive)
        assertEquals(ArCoreFallbackReason.ARCORE_SESSION_FAILED, sessionFailed.arCoreFallbackReason)

        // PiP or severe thermal immediately suspends ARCore.
        val pipSuspended = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = true,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
        )
        assertFalse(pipSuspended.active)
        assertFalse(pipSuspended.isArCoreActive)
        assertEquals(CameraPassthroughBackend.NONE, pipSuspended.backend)
    }

    @Test
    fun constrainedTierAndSevereAdaptiveBudgetRouteToCameraX2dWithoutLiveLightMatch() {
        val constrained = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            liveLightMatchRequested = true,
            deviceTier = DeviceTier.CONSTRAINED,
            isSevereAdaptiveBudget = false,
        )
        assertTrue(constrained.active)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, constrained.backend)
        assertFalse(constrained.isArCoreActive)
        assertTrue(constrained.isCameraXActive)
        assertFalse(constrained.liveLightMatchEnabled)
        assertEquals(ArCoreFallbackReason.CONSTRAINED_DEVICE_TIER, constrained.arCoreFallbackReason)

        val conserveStandard = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            liveLightMatchRequested = true,
            deviceTier = DeviceTier.STANDARD,
            isSevereAdaptiveBudget = true,
        )
        assertTrue(conserveStandard.active)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, conserveStandard.backend)
        assertFalse(conserveStandard.isArCoreActive)
        assertFalse(conserveStandard.liveLightMatchEnabled)
        assertEquals(ArCoreFallbackReason.ADAPTIVE_BUDGET_CONSERVE, conserveStandard.arCoreFallbackReason)

        val healthyHighEnd = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            liveLightMatchRequested = true,
            deviceTier = DeviceTier.HIGH_END,
            isSevereAdaptiveBudget = false,
        )
        assertTrue(healthyHighEnd.isArCoreActive)
        assertEquals(CameraPassthroughBackend.ARCORE_6DOF, healthyHighEnd.backend)
        assertTrue(healthyHighEnd.liveLightMatchEnabled)
        assertEquals(ArCoreFallbackReason.NONE, healthyHighEnd.arCoreFallbackReason)
    }

    @Test
    fun worldScreenStateHostSurfacesLocalizedNoticeForConstrainedTierAndBudgetFallback() {
        assertTrue(
            isSevereAdaptiveFrameBudget(
                WorldStats(budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE.name),
            ),
        )
        assertFalse(
            isSevereAdaptiveFrameBudget(
                WorldStats(budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED.name),
            ),
        )
        assertFalse(
            isSevereAdaptiveFrameBudget(
                WorldStats(budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL.name),
            ),
        )

        val constrainedRes = resolveCameraPassthroughNoticeRes(
            unavailableReason = CameraPassthroughUnavailableReason.NONE,
            arCoreFallbackReason = ArCoreFallbackReason.CONSTRAINED_DEVICE_TIER,
        )
        assertEquals(R.string.world_phototools_arcore_fallback_constrained_tier, constrainedRes)
        val constrainedNotice = context.getString(constrainedRes!!)
        assertTrue(constrainedNotice.isNotBlank())

        val budgetRes = resolveCameraPassthroughNoticeRes(
            unavailableReason = CameraPassthroughUnavailableReason.NONE,
            arCoreFallbackReason = ArCoreFallbackReason.ADAPTIVE_BUDGET_CONSERVE,
        )
        assertEquals(R.string.world_phototools_arcore_fallback_performance_budget, budgetRes)
        assertTrue(context.getString(budgetRes!!).isNotBlank())
    }

    @Test
    fun stereoPreviewAndVulkanRendererFallBackToCameraX2dWithTransparentSwapChain() {
        // Vulkan (or missing shared EGL context) reports rendererSupportsArCore = false -> CAMERAX_2D.
        val vulkanFallback = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            rendererSupportsArCore = false,
            stereoPreviewEnabled = false,
        )
        assertTrue(vulkanFallback.active)
        assertTrue(vulkanFallback.isCameraXActive)
        assertFalse(vulkanFallback.isArCoreActive)
        assertFalse(vulkanFallback.liveLightMatchEnabled)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, vulkanFallback.backend)
        assertEquals(ArCoreFallbackReason.ARCORE_UNSUPPORTED, vulkanFallback.arCoreFallbackReason)
        assertEquals(
            SwapChainFlags.CONFIG_TRANSPARENT,
            CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
                backend = vulkanFallback.backend,
                translucentBlendSupported = true,
            ),
        )

        // Stereo preview falls back to CAMERAX_2D with translucent swapchain even when ARCore is supported.
        val stereoFallback = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            rendererSupportsArCore = true,
            stereoPreviewEnabled = true,
        )
        assertTrue(stereoFallback.active)
        assertTrue(stereoFallback.isCameraXActive)
        assertFalse(stereoFallback.isArCoreActive)
        assertFalse(stereoFallback.liveLightMatchEnabled)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, stereoFallback.backend)
        assertEquals(ArCoreFallbackReason.ARCORE_UNSUPPORTED, stereoFallback.arCoreFallbackReason)
        assertEquals(
            SwapChainFlags.CONFIG_TRANSPARENT,
            CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
                backend = stereoFallback.backend,
                translucentBlendSupported = true,
            ),
        )
    }

    @Test
    fun runtimeArCoreFailureTransitionsActiveRearSessionToCameraX2d() {
        val initial = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreSessionFailed = false,
            rendererSupportsArCore = true,
            stereoPreviewEnabled = false,
        )
        assertTrue(initial.isArCoreActive)
        assertEquals(CameraPassthroughBackend.ARCORE_6DOF, initial.backend)
        assertEquals(
            SwapChainFlags.CONFIG_DEFAULT,
            CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
                backend = initial.backend,
                translucentBlendSupported = true,
            ),
        )

        val afterFatalError = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreSessionFailed = true,
            rendererSupportsArCore = true,
            stereoPreviewEnabled = false,
        )
        assertTrue(afterFatalError.isCameraXActive)
        assertFalse(afterFatalError.isArCoreActive)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, afterFatalError.backend)
        assertEquals(ArCoreFallbackReason.ARCORE_SESSION_FAILED, afterFatalError.arCoreFallbackReason)
        assertEquals(
            SwapChainFlags.CONFIG_TRANSPARENT,
            CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
                backend = afterFatalError.backend,
                translucentBlendSupported = true,
            ),
        )
    }

    @Test
    fun viewportTouchControllerDeliversTapCoordinatesForArCoreHitTest() {
        val rig = CameraRig()
        var tappedX = -1f
        var tappedY = -1f
        val controller = ViewportTouchController(
            cameraRig = rig,
            isCameraPassthroughActive = { true },
            onPassthroughTap = { x, y ->
                tappedX = x
                tappedY = y
            },
        )
        val view = View(context)
        controller.dispatchDown(view, 0, 320f, 480f, 100L, MotionEvent.TOOL_TYPE_FINGER, 0)
        val handled = controller.finishPointerUp(view, 0, 321f, 481f, 140L) {}
        assertTrue(handled)
        assertEquals(321f, tappedX, 1e-2f)
        assertEquals(481f, tappedY, 1e-2f)
    }

    @Test
    fun compositePassthroughBitmapsLayersTransparentOverlayOverCameraFrame() {
        val bg = createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        bg.eraseColor(Color.rgb(20, 140, 220))
        val fg = createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        fg.eraseColor(Color.TRANSPARENT)
        // Draw an opaque red subject patch in the center and a 50% translucent green edge pixel.
        for (y in 15..25) {
            for (x in 15..25) {
                fg.setPixel(x, y, Color.argb(255, 220, 30, 40))
            }
        }
        fg.setPixel(10, 10, Color.argb(128, 0, 255, 0))

        val composited = SnapshotCapture.compositePassthroughBitmaps(bg, fg)
        try {
            assertEquals(40, composited.width)
            assertEquals(40, composited.height)

            // Corner pixel (transparent foreground) must preserve the camera background without black cutout.
            val corner = composited.getPixel(2, 2)
            assertEquals(255, Color.alpha(corner))
            assertEquals(20, Color.red(corner))
            assertEquals(140, Color.green(corner))
            assertEquals(220, Color.blue(corner))

            // Center pixel (opaque foreground) must show the 3D subject cleanly.
            val center = composited.getPixel(20, 20)
            assertEquals(255, Color.alpha(center))
            assertEquals(220, Color.red(center))
            assertEquals(30, Color.green(center))
            assertEquals(40, Color.blue(center))

            // Semi-transparent edge pixel must blend foreground and background cleanly.
            val edge = composited.getPixel(10, 10)
            assertEquals(255, Color.alpha(edge))
            assertTrue("Expected green channel boost from translucent overlay", Color.green(edge) > 180)
            assertTrue("Expected blue channel retained from camera background", Color.blue(edge) > 80)
        } finally {
            bg.recycle()
            fg.recycle()
            composited.recycle()
        }
    }

    @Test
    fun viewportTouchControllerRoutesPassthroughDragPinchAndRecenterTap() {
        val rig = CameraRig()
        var dragCalls = 0
        var pinchCalls = 0
        var recenterTaps = 0
        var fallbackTaps = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            isCameraPassthroughActive = { true },
            onPassthroughDrag = { _, _, _ -> dragCalls++ },
            onPassthroughPinch = { _ -> pinchCalls++ },
            onPassthroughRecenterTap = { recenterTaps++ },
            onFallbackTap = { _, _, _ -> fallbackTaps++ },
        )
        val view = View(context)

        // Single-finger drag routes to passthrough drag (first move crosses slop, second emits delta).
        val _ = controller.handlePointerDown(0, 100f, 100f, 0L)
        val _ = controller.handlePointersMove(viewHeight = 1000) { id -> if (id == 0) 140f to 115f else null }
        val _ = controller.handlePointersMove(viewHeight = 1000) { id -> if (id == 0) 180f to 130f else null }
        assertTrue("Expected passthrough drag callback", dragCalls > 0)
        controller.handleCancel()

        // Two-finger pinch routes to passthrough pinch.
        val _ = controller.handlePointerDown(0, 100f, 200f, 10L)
        val _ = controller.handlePointerDown(1, 200f, 200f, 12L)
        val _ = controller.handlePointersMove(viewHeight = 1000) { id ->
            when (id) {
                0 -> 60f to 200f
                1 -> 240f to 200f
                else -> null
            }
        }
        assertTrue("Expected passthrough pinch callback", pinchCalls > 0)
        controller.handleCancel()

        // Short tap routes to passthrough recenter instead of world pick.
        controller.dispatchDown(view, 0, 150f, 150f, 100L, MotionEvent.TOOL_TYPE_FINGER, 0)
        val handled = controller.finishPointerUp(view, 0, 152f, 151f, 160L) {}
        assertTrue(handled)
        assertEquals(1, recenterTaps)
        assertEquals(0, fallbackTaps)
    }

    @Test
    fun cameraPassthroughBackdropAndStringsAreLocalizedAcrossLocales() {
        val labelResId = StudioBackdropMode.CAMERA_PASSTHROUGH.labelRes()
        assertEquals(R.string.enum_studio_backdrop_mode_camera_passthrough, labelResId)

        val requiredStringIds = listOf(
            R.string.enum_studio_backdrop_mode_camera_passthrough,
            R.string.world_phototools_passthrough_camera_error,
            FeatureWorldToolsR.string.world_phototools_passthrough_hint,
            R.string.world_phototools_passthrough_paused_battery_saver,
            R.string.world_phototools_passthrough_paused_memory,
            R.string.world_phototools_passthrough_paused_thermal,
            FeatureWorldToolsR.string.world_phototools_passthrough_recenter,
            FeatureWorldToolsR.string.world_phototools_passthrough_switch_camera_front,
            FeatureWorldToolsR.string.world_phototools_passthrough_switch_camera_rear,
            R.string.world_phototools_passthrough_unavailable_backend,
            R.string.world_phototools_passthrough_unavailable_no_camera,
            R.string.world_phototools_passthrough_unavailable_permission,
            R.string.world_phototools_arcore_exit_cd,
            R.string.world_phototools_arcore_status_anchored,
            R.string.world_phototools_arcore_status_ready,
            R.string.world_phototools_arcore_status_scanning,
            R.string.world_phototools_arcore_status_tracking_lost,
            R.string.world_phototools_arcore_status_fallback_2d,
            FeatureWorldToolsR.string.world_phototools_arcore_reset_anchor,
            FeatureWorldToolsR.string.world_phototools_arcore_live_light_match,
            FeatureWorldToolsR.string.world_phototools_arcore_live_light_match_summary,
            R.string.world_phototools_arcore_phototools,
            R.string.world_phototools_arcore_mode_photo,
            R.string.world_phototools_arcore_mode_video,
            R.string.world_phototools_arcore_shutter_photo_cd,
            R.string.world_phototools_arcore_shutter_video_start_cd,
            R.string.world_phototools_arcore_shutter_video_stop_cd,
            FeatureWorldToolsR.string.world_phototools_arcore_hint,
            R.string.world_phototools_arcore_fallback_constrained_tier,
            R.string.world_phototools_arcore_fallback_front_camera,
            R.string.world_phototools_arcore_fallback_performance_budget,
            R.string.world_phototools_arcore_fallback_unsupported,
            R.string.world_phototools_arcore_fallback_install_required,
            R.string.world_phototools_arcore_fallback_session_failed,
        )
        val locales = listOf(
            Locale.ENGLISH,
            Locale.GERMAN,
            Locale.FRENCH,
            Locale.JAPANESE,
            Locale.KOREAN,
            Locale.SIMPLIFIED_CHINESE,
            Locale.forLanguageTag("es"),
            Locale.forLanguageTag("it"),
            Locale.forLanguageTag("pt-BR"),
            Locale.forLanguageTag("ru"),
            Locale.forLanguageTag("ar"),
        )
        val defaultLabel = context.getString(labelResId)
        assertTrue(defaultLabel.isNotBlank())

        for (locale in locales) {
            val cfg = Configuration(context.resources.configuration).apply { setLocale(locale) }
            val localizedCtx = context.createConfigurationContext(cfg)
            for (resId in requiredStringIds) {
                val text = localizedCtx.getString(resId)
                assertTrue("Expected non-blank string for $locale resId=$resId", text.isNotBlank())
            }
            if (locale != Locale.ENGLISH) {
                assertNotEquals(
                    "Expected localized label for $locale",
                    defaultLabel,
                    localizedCtx.getString(labelResId),
                )
            }
        }
    }

    @Test
    fun constrainedDeviceTierFallsBackToCameraX2dAndDisablesLiveLightMatch() {
        val constrained = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            liveLightMatchRequested = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue(constrained.active)
        assertTrue(constrained.isCameraXActive)
        assertFalse(constrained.isArCoreActive)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, constrained.backend)
        assertEquals(ArCoreFallbackReason.CONSTRAINED_DEVICE_TIER, constrained.arCoreFallbackReason)
        assertFalse(constrained.liveLightMatchEnabled)
    }

    @Test
    fun batterySaverAndModerateThermalDisableLiveLightMatchWhileKeepingArCore6DofActive() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val normal = CameraPassthroughPolicy.resolveState(
                backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                rendererSupportsPassthrough = true,
                hasCameraHardware = true,
                hasCameraPermission = true,
                permissionDenied = false,
                isWorldResumed = true,
                isSevereThermal = false,
                isInPip = false,
                externalDisplayOnlyMode = false,
                lens = CameraPassthroughLens.REAR,
                arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                liveLightMatchRequested = true,
                deviceTier = tier,
                batterySaver = false,
                isThermalThrottling = false,
            )
            assertTrue("Expected ARCore 6DoF active on $tier", normal.isArCoreActive)
            assertTrue("Expected live light match enabled on $tier under normal conditions", normal.liveLightMatchEnabled)

            val batterySaverState = CameraPassthroughPolicy.resolveState(
                backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                rendererSupportsPassthrough = true,
                hasCameraHardware = true,
                hasCameraPermission = true,
                permissionDenied = false,
                isWorldResumed = true,
                isSevereThermal = false,
                isInPip = false,
                externalDisplayOnlyMode = false,
                lens = CameraPassthroughLens.REAR,
                arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                liveLightMatchRequested = true,
                deviceTier = tier,
                batterySaver = true,
                isThermalThrottling = false,
            )
            assertTrue("Expected ARCore 6DoF to remain active under battery saver on $tier", batterySaverState.isArCoreActive)
            assertEquals(CameraPassthroughBackend.ARCORE_6DOF, batterySaverState.backend)
            assertFalse("Expected live light match disabled under battery saver on $tier", batterySaverState.liveLightMatchEnabled)

            val moderateThermalState = CameraPassthroughPolicy.resolveState(
                backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                rendererSupportsPassthrough = true,
                hasCameraHardware = true,
                hasCameraPermission = true,
                permissionDenied = false,
                isWorldResumed = true,
                isSevereThermal = false,
                isInPip = false,
                externalDisplayOnlyMode = false,
                lens = CameraPassthroughLens.REAR,
                arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                liveLightMatchRequested = true,
                deviceTier = tier,
                batterySaver = false,
                isThermalThrottling = true,
            )
            assertTrue("Expected ARCore 6DoF to remain active under moderate thermal throttling on $tier", moderateThermalState.isArCoreActive)
            assertEquals(CameraPassthroughBackend.ARCORE_6DOF, moderateThermalState.backend)
            assertFalse("Expected live light match disabled under moderate thermal throttling on $tier", moderateThermalState.liveLightMatchEnabled)

            val severeThermalState = CameraPassthroughPolicy.resolveState(
                backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                rendererSupportsPassthrough = true,
                hasCameraHardware = true,
                hasCameraPermission = true,
                permissionDenied = false,
                isWorldResumed = true,
                isSevereThermal = true,
                isInPip = false,
                externalDisplayOnlyMode = false,
                lens = CameraPassthroughLens.REAR,
                arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                liveLightMatchRequested = true,
                deviceTier = tier,
                batterySaver = false,
                isThermalThrottling = true,
            )
            assertFalse("Expected severe thermal to pause passthrough on $tier", severeThermalState.active)
            assertEquals(CameraPassthroughBackend.NONE, severeThermalState.backend)
            assertEquals(CameraPassthroughUnavailableReason.THERMAL_THROTTLED, severeThermalState.unavailableReason)
            assertFalse(severeThermalState.liveLightMatchEnabled)
        }
    }

    @Test
    fun cameraX2dPausesOnBatterySaverModerateThermalAndMemoryTrimWithoutRevertingBackdrop() {
        val batteryPaused = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.UNSUPPORTED,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaver = true,
        )
        assertTrue(batteryPaused.requested)
        assertFalse(batteryPaused.active)
        assertFalse(batteryPaused.isCameraXActive)
        assertFalse(batteryPaused.shouldRevertBackdrop)
        assertEquals(CameraPassthroughBackend.NONE, batteryPaused.backend)
        assertEquals(CameraPassthroughUnavailableReason.BATTERY_SAVER, batteryPaused.unavailableReason)
        assertEquals(
            R.string.world_phototools_passthrough_paused_battery_saver,
            resolveCameraPassthroughNoticeRes(
                unavailableReason = batteryPaused.unavailableReason,
                arCoreFallbackReason = batteryPaused.arCoreFallbackReason,
            ),
        )

        val moderateThermalPaused = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.UNSUPPORTED,
            deviceTier = DeviceTier.CONSTRAINED,
            isThermalThrottling = true,
        )
        assertTrue(moderateThermalPaused.requested)
        assertFalse(moderateThermalPaused.active)
        assertFalse(moderateThermalPaused.shouldRevertBackdrop)
        assertEquals(CameraPassthroughBackend.NONE, moderateThermalPaused.backend)
        assertEquals(CameraPassthroughUnavailableReason.THERMAL_THROTTLED, moderateThermalPaused.unavailableReason)

        val memoryTrimPaused = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.UNSUPPORTED,
            deviceTier = DeviceTier.CONSTRAINED,
            memoryTrimPaused = true,
        )
        assertTrue(memoryTrimPaused.requested)
        assertFalse(memoryTrimPaused.active)
        assertFalse(memoryTrimPaused.shouldRevertBackdrop)
        assertEquals(CameraPassthroughBackend.NONE, memoryTrimPaused.backend)
        assertEquals(CameraPassthroughUnavailableReason.MEMORY_TRIMMED, memoryTrimPaused.unavailableReason)
        assertEquals(
            R.string.world_phototools_passthrough_paused_memory,
            resolveCameraPassthroughNoticeRes(
                unavailableReason = memoryTrimPaused.unavailableReason,
                arCoreFallbackReason = memoryTrimPaused.arCoreFallbackReason,
            ),
        )

        val resumedAfterTrimClear = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.UNSUPPORTED,
            deviceTier = DeviceTier.CONSTRAINED,
            memoryTrimPaused = false,
        )
        assertTrue(resumedAfterTrimClear.isCameraXActive)
        assertEquals(CameraPassthroughUnavailableReason.NONE, resumedAfterTrimClear.unavailableReason)

        assertEquals(1280, resolvePassthroughSnapshotMaxLongEdgePx(DeviceTier.CONSTRAINED))
        assertEquals(1920, resolvePassthroughSnapshotMaxLongEdgePx(DeviceTier.STANDARD))
        assertEquals(1920, resolvePassthroughSnapshotMaxLongEdgePx(DeviceTier.HIGH_END))
    }
}
