package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Unit tests for offscreen high-resolution Filament snapshot capture policy, resolution clamping,
 * offscreen vs `PixelCopy` routing/fallback, bottom-up RGBA8 decoding, and GPU resource cleanup.
 */
@RunWith(RobolectricTestRunner::class)
class OffscreenHiResSnapshotCaptureTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeOffscreenGpuResources : HdrCaptureResourceHandle {
        private val guard = HdrCaptureReleaseGuard()
        var nativeReleaseCalls: Int = 0
            private set

        override val isReleased: Boolean
            get() = guard.isReleased

        override fun markAbandoned() {
            guard.markAbandoned()
        }

        fun releaseNative() {
            val _ = guard.releaseOnce {
                nativeReleaseCalls++
            }
        }
    }

    // ---- Resolution ceiling & clamping ----------------------------------------------------------

    @Test
    fun `low RAM and constrained devices clamp offscreen ceiling to 2048px`() {
        val threeGib = 3L * 1024L * 1024L * 1024L
        val fourGib = 4L * 1024L * 1024L * 1024L
        val eightGib = 8L * 1024L * 1024L * 1024L

        assertEquals(
            2048,
            OffscreenHiResSnapshotPolicy.resolveMaxOffscreenDimensionPx(
                gpuMaxTextureSizePx = 8192,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = threeGib,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            2048,
            OffscreenHiResSnapshotPolicy.resolveMaxOffscreenDimensionPx(
                gpuMaxTextureSizePx = 16384,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = fourGib,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            2048,
            OffscreenHiResSnapshotPolicy.resolveMaxOffscreenDimensionPx(
                gpuMaxTextureSizePx = 8192,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = true,
            ),
        )
        assertEquals(
            2048,
            OffscreenHiResSnapshotPolicy.resolveMaxOffscreenDimensionPx(
                gpuMaxTextureSizePx = 8192,
                deviceTier = DeviceTier.CONSTRAINED,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
    }

    @Test
    fun `high RAM devices allow up to 4096px and respect smaller GPU max texture size`() {
        val eightGib = 8L * 1024L * 1024L * 1024L

        assertEquals(
            4096,
            OffscreenHiResSnapshotPolicy.resolveMaxOffscreenDimensionPx(
                gpuMaxTextureSizePx = 8192,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            4096,
            OffscreenHiResSnapshotPolicy.resolveMaxOffscreenDimensionPx(
                gpuMaxTextureSizePx = 0,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            2048,
            OffscreenHiResSnapshotPolicy.resolveMaxOffscreenDimensionPx(
                gpuMaxTextureSizePx = 2048,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
    }

    @Test
    fun `clamping preserves aspect ratio for non-square custom dimensions`() {
        val (w, h, clamped) = OffscreenHiResSnapshotPolicy.clampDimensionsPreservingAspect(
            requestedWidth = 3840,
            requestedHeight = 2160,
            maxDimensionPx = 2048,
        )
        assertTrue(clamped)
        assertEquals(2048, w)
        assertEquals(1152, h)

        val (sqW, sqH, sqClamped) = OffscreenHiResSnapshotPolicy.clampDimensionsPreservingAspect(
            requestedWidth = 2048,
            requestedHeight = 2048,
            maxDimensionPx = 2048,
        )
        assertFalse(sqClamped)
        assertEquals(2048, sqW)
        assertEquals(2048, sqH)
    }

    // ---- Routing vs PixelCopy fallback conditions -----------------------------------------------

    @Test
    fun `HI_RES_2K and CUSTOM exceeding live viewport route to offscreen pass`() {
        val hiResPlan = OffscreenHiResSnapshotPolicy.planCapture(
            liveViewportWidth = 1080,
            liveViewportHeight = 1920,
            resolution = SnapshotResolution.HI_RES_2K,
            showUiInSnapshot = false,
            offscreenCaptureSupported = true,
            maxOffscreenDimensionPx = 4096,
        )
        assertTrue(hiResPlan.useOffscreen)
        assertEquals(2048, hiResPlan.renderWidth)
        assertEquals(2048, hiResPlan.renderHeight)
        assertFalse(hiResPlan.clampedByDeviceLimit)
        assertNull(hiResPlan.fallbackReason)

        val custom4kPlan = OffscreenHiResSnapshotPolicy.planCapture(
            liveViewportWidth = 1080,
            liveViewportHeight = 2400,
            resolution = SnapshotResolution.CUSTOM,
            customSize = CustomSnapshotSize(width = 3840, height = 2160, lockAspectRatio = false),
            showUiInSnapshot = false,
            offscreenCaptureSupported = true,
            maxOffscreenDimensionPx = 4096,
        )
        assertTrue(custom4kPlan.useOffscreen)
        assertEquals(3840, custom4kPlan.renderWidth)
        assertEquals(2160, custom4kPlan.renderHeight)
        assertFalse(custom4kPlan.clampedByDeviceLimit)
    }

    @Test
    fun `UI overlay inclusion, GLES fallback, passthrough, and viewport-sized captures route to PixelCopy`() {
        val uiPlan = OffscreenHiResSnapshotPolicy.planCapture(
            liveViewportWidth = 1080,
            liveViewportHeight = 1920,
            resolution = SnapshotResolution.HI_RES_2K,
            showUiInSnapshot = true,
            offscreenCaptureSupported = true,
        )
        assertFalse(uiPlan.useOffscreen)
        assertEquals(OffscreenSnapshotFallbackReason.UI_OVERLAY_REQUESTED, uiPlan.fallbackReason)

        val glesPlan = OffscreenHiResSnapshotPolicy.planCapture(
            liveViewportWidth = 1080,
            liveViewportHeight = 1920,
            resolution = SnapshotResolution.HI_RES_2K,
            showUiInSnapshot = false,
            offscreenCaptureSupported = false,
        )
        assertFalse(glesPlan.useOffscreen)
        assertEquals(OffscreenSnapshotFallbackReason.RENDERER_UNSUPPORTED, glesPlan.fallbackReason)

        val passthroughPlan = OffscreenHiResSnapshotPolicy.planCapture(
            liveViewportWidth = 1080,
            liveViewportHeight = 1920,
            resolution = SnapshotResolution.HI_RES_2K,
            showUiInSnapshot = false,
            passthroughActive = true,
            offscreenCaptureSupported = true,
        )
        assertFalse(passthroughPlan.useOffscreen)
        assertEquals(OffscreenSnapshotFallbackReason.PASSTHROUGH_ACTIVE, passthroughPlan.fallbackReason)

        val nativePlan = OffscreenHiResSnapshotPolicy.planCapture(
            liveViewportWidth = 1080,
            liveViewportHeight = 1920,
            resolution = SnapshotResolution.NATIVE,
            showUiInSnapshot = false,
            offscreenCaptureSupported = true,
        )
        assertFalse(nativePlan.useOffscreen)
        assertEquals(OffscreenSnapshotFallbackReason.WITHIN_VIEWPORT_DIMENSIONS, nativePlan.fallbackReason)
    }

    @Test
    fun `FIT framing mode computes aspect-preserving fit render dimensions`() {
        val plan = OffscreenHiResSnapshotPolicy.planCapture(
            liveViewportWidth = 1920,
            liveViewportHeight = 1080,
            resolution = SnapshotResolution.CUSTOM,
            customSize = CustomSnapshotSize(width = 4096, height = 4096, lockAspectRatio = false),
            framingMode = SnapshotFramingMode.FIT,
            showUiInSnapshot = false,
            offscreenCaptureSupported = true,
            maxOffscreenDimensionPx = 4096,
        )
        assertTrue(plan.useOffscreen)
        assertEquals(4096, plan.renderWidth)
        assertEquals(2304, plan.renderHeight)
        assertEquals(4096, plan.clampedTargetWidth)
        assertEquals(4096, plan.clampedTargetHeight)
    }

    @Test
    fun `render state eligibility rejects stopped, destroyed, stereo, cubemap, and software GLES`() {
        assertTrue(
            OffscreenHiResSnapshotPolicy.isRenderStateEligible(
                started = true,
                destroyed = false,
                teardownAbandoned = false,
                viewportWidth = 1080,
                viewportHeight = 1920,
                stereoPreviewEnabled = false,
                cubemapCaptureActive = false,
                externalDisplayOnlyMode = false,
                isSoftwareGlRenderer = false,
            ),
        )
        assertFalse(
            OffscreenHiResSnapshotPolicy.isRenderStateEligible(
                started = false,
                destroyed = false,
                teardownAbandoned = false,
                viewportWidth = 1080,
                viewportHeight = 1920,
                stereoPreviewEnabled = false,
                cubemapCaptureActive = false,
                externalDisplayOnlyMode = false,
            ),
        )
        assertFalse(
            OffscreenHiResSnapshotPolicy.isRenderStateEligible(
                started = true,
                destroyed = false,
                teardownAbandoned = false,
                viewportWidth = 1080,
                viewportHeight = 1920,
                stereoPreviewEnabled = true,
                cubemapCaptureActive = false,
                externalDisplayOnlyMode = false,
            ),
        )
        assertFalse(
            OffscreenHiResSnapshotPolicy.isRenderStateEligible(
                started = true,
                destroyed = false,
                teardownAbandoned = false,
                viewportWidth = 1080,
                viewportHeight = 1920,
                stereoPreviewEnabled = false,
                cubemapCaptureActive = false,
                externalDisplayOnlyMode = false,
                isSoftwareGlRenderer = true,
            ),
        )
    }

    // ---- DoF focus distance transfer ------------------------------------------------------------

    @Test
    fun `resolveOffscreenFocusDistanceMeters returns positive finite distance when DoF is enabled`() {
        assertEquals(
            4.5f,
            OffscreenHiResSnapshotPolicy.resolveOffscreenFocusDistanceMeters(
                dofEnabled = true,
                appliedFocusDistanceMeters = 4.5f,
            ),
        )
        assertEquals(
            0.01f,
            OffscreenHiResSnapshotPolicy.resolveOffscreenFocusDistanceMeters(
                dofEnabled = true,
                appliedFocusDistanceMeters = 0.01f,
            ),
        )
    }

    @Test
    fun `resolveOffscreenFocusDistanceMeters returns null when DoF is disabled`() {
        assertNull(
            OffscreenHiResSnapshotPolicy.resolveOffscreenFocusDistanceMeters(
                dofEnabled = false,
                appliedFocusDistanceMeters = 4.5f,
            ),
        )
        assertNull(
            OffscreenHiResSnapshotPolicy.resolveOffscreenFocusDistanceMeters(
                dofEnabled = false,
                appliedFocusDistanceMeters = Float.NaN,
            ),
        )
    }

    @Test
    fun `resolveOffscreenFocusDistanceMeters returns null for NaN, infinity, zero, and negative distances`() {
        val invalidDistances = listOf(
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
            0f,
            -0f,
            -0.5f,
            -12.5f,
        )
        for (distance in invalidDistances) {
            assertNull(
                "Expected null for invalid focus distance $distance",
                OffscreenHiResSnapshotPolicy.resolveOffscreenFocusDistanceMeters(
                    dofEnabled = true,
                    appliedFocusDistanceMeters = distance,
                ),
            )
        }
    }

    // ---- SnapshotCapture.resolve2dSnapshotSource & error fallback -------------------------------

    @Test
    fun `resolve2dSnapshotSource uses offscreen bitmap and avoids upscaling when clamped`() = runTest {
        var requestedOffscreenSize: Pair<Int, Int>? = null
        var clampedNotification: List<Int>? = null
        var pixelCopyCalled = false
        val offscreenBmp = createBitmap(2048, 1152, Bitmap.Config.ARGB_8888)

        val resolved = SnapshotCapture.resolve2dSnapshotSource(
            liveViewportWidth = 1080,
            liveViewportHeight = 1920,
            resolution = SnapshotResolution.CUSTOM,
            framingMode = SnapshotFramingMode.CROP,
            deviceTier = DeviceTier.STANDARD,
            customSize = CustomSnapshotSize(width = 3840, height = 2160, lockAspectRatio = false),
            showUiInSnapshot = false,
            maxOffscreenDimensionPx = 2048,
            offscreenCaptureProvider = { w, h ->
                requestedOffscreenSize = w to h
                offscreenBmp
            },
            onResolutionClamped = { reqW, reqH, actW, actH ->
                clampedNotification = listOf(reqW, reqH, actW, actH)
            },
            fallbackPixelCopy = {
                pixelCopyCalled = true
                null
            },
        )

        assertNotNull(resolved)
        assertSame(offscreenBmp, resolved!!.bitmap)
        assertTrue(resolved.usedOffscreenCapture)
        assertTrue(resolved.clampedByDeviceLimit)
        assertEquals(2048 to 1152, requestedOffscreenSize)
        assertEquals(listOf(3840, 2160, 2048, 1152), clampedNotification)
        assertEquals(SnapshotResolution.NATIVE, resolved.renderResolution)
        assertNull(resolved.renderCustomSize)
        assertFalse("PixelCopy fallback must not run when offscreen succeeds", pixelCopyCalled)
        offscreenBmp.recycle()
    }

    @Test
    fun `resolve2dSnapshotSource falls back cleanly to PixelCopy when offscreen allocation fails`() = runTest {
        var offscreenAttempts = 0
        var clampedCalled = false
        val fallbackBmp = createBitmap(64, 48, Bitmap.Config.ARGB_8888)

        val resolvedFromNull = SnapshotCapture.resolve2dSnapshotSource(
            liveViewportWidth = 64,
            liveViewportHeight = 48,
            resolution = SnapshotResolution.HI_RES_2K,
            framingMode = SnapshotFramingMode.CROP,
            deviceTier = DeviceTier.STANDARD,
            customSize = null,
            showUiInSnapshot = false,
            maxOffscreenDimensionPx = 4096,
            offscreenCaptureProvider = { _, _ ->
                offscreenAttempts++
                null
            },
            onResolutionClamped = { _, _, _, _ -> clampedCalled = true },
            fallbackPixelCopy = { fallbackBmp },
        )

        assertNotNull(resolvedFromNull)
        assertEquals(1, offscreenAttempts)
        assertFalse(resolvedFromNull!!.usedOffscreenCapture)
        assertSame(fallbackBmp, resolvedFromNull.bitmap)
        assertEquals(SnapshotResolution.HI_RES_2K, resolvedFromNull.renderResolution)
        assertFalse(clampedCalled)

        // Throwing OutOfMemoryError / RuntimeException also falls back cleanly to PixelCopy.
        val resolvedFromOom = SnapshotCapture.resolve2dSnapshotSource(
            liveViewportWidth = 64,
            liveViewportHeight = 48,
            resolution = SnapshotResolution.HI_RES_2K,
            framingMode = SnapshotFramingMode.CROP,
            deviceTier = DeviceTier.STANDARD,
            customSize = null,
            showUiInSnapshot = false,
            maxOffscreenDimensionPx = 4096,
            offscreenCaptureProvider = { _, _ -> throw OutOfMemoryError("simulated GPU/buffer OOM") },
            fallbackPixelCopy = { fallbackBmp },
        )
        assertNotNull(resolvedFromOom)
        assertFalse(resolvedFromOom!!.usedOffscreenCapture)
        assertSame(fallbackBmp, resolvedFromOom.bitmap)
        fallbackBmp.recycle()
    }

    @Test
    fun `resolve2dSnapshotSource rethrows CancellationException from offscreen provider`() = runTest {
        var pixelCopyCalled = false
        try {
            val _ = SnapshotCapture.resolve2dSnapshotSource(
                liveViewportWidth = 64,
                liveViewportHeight = 48,
                resolution = SnapshotResolution.HI_RES_2K,
                framingMode = SnapshotFramingMode.CROP,
                deviceTier = DeviceTier.STANDARD,
                customSize = null,
                showUiInSnapshot = false,
                offscreenCaptureProvider = { _, _ -> throw CancellationException("cancelled") },
                fallbackPixelCopy = {
                    pixelCopyCalled = true
                    null
                },
            )
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // expected
        }
        assertFalse(pixelCopyCalled)
    }

    // ---- RGBA8 bottom-up pixel decode & GPU resource cleanup lifecycle --------------------------

    @Test
    fun `decodeRgba8ToArgbPixels flips bottom-up rows and preserves RGBA channels`() {
        // 2x2 image in OpenGL bottom-up order:
        // Row 0 (bottom): Red (255, 0, 0, 255), Green (0, 255, 0, 255)
        // Row 1 (top):    Blue (0, 0, 255, 255), White (255, 255, 255, 128)
        val rgba = byteArrayOf(
            255.toByte(), 0, 0, 255.toByte(),
            0, 255.toByte(), 0, 255.toByte(),
            0, 0, 255.toByte(), 255.toByte(),
            255.toByte(), 255.toByte(), 255.toByte(), 128.toByte(),
        )
        val pixels = OffscreenHiResSnapshotPolicy.decodeRgba8ToArgbPixels(rgba, 2, 2, isBottomUp = true)
        assertEquals(Color.argb(255, 0, 0, 255), pixels[0])
        assertEquals(Color.argb(128, 255, 255, 255), pixels[1])
        assertEquals(Color.argb(255, 255, 0, 0), pixels[2])
        assertEquals(Color.argb(255, 0, 255, 0), pixels[3])
    }

    @Test
    fun `readback callback clears buffer, schedules native release once, and skips native destroy when abandoned`() {
        val tracker = HdrCaptureResourceTracker<FakeOffscreenGpuResources>()
        val normalHandle = FakeOffscreenGpuResources()
        tracker.track(normalHandle)

        var directBuffer: ByteArray? = ByteArray(16)
        var delivered: String? = null
        var scheduledCleanups = 0

        finishOffscreenSnapshotReadbackCallback(
            cancelled = false,
            destroyed = false,
            teardownAbandoned = { false },
            hasBuffer = directBuffer != null,
            decodeBitmap = { "decoded-4k-bitmap" },
            finishRequest = { delivered = it },
            clearBuffer = { directBuffer = null },
            tracker = tracker,
            handle = normalHandle,
            scheduleNativeCleanup = { block ->
                scheduledCleanups++
                block()
            },
            releaseNative = { it.releaseNative() },
        )

        assertEquals("decoded-4k-bitmap", delivered)
        assertNull(directBuffer)
        assertEquals(1, scheduledCleanups)
        assertEquals(0, tracker.activeCount)
        assertTrue(normalHandle.isReleased)
        assertEquals(1, normalHandle.nativeReleaseCalls)

        // Abandoned engine path: skips native release and still clears buffer + completes with null.
        val abandonedHandle = FakeOffscreenGpuResources()
        tracker.track(abandonedHandle)
        var abandonedBuffer: ByteArray? = ByteArray(16)
        var abandonedResult: String? = "non-null"
        var abandonedScheduled = 0

        finishOffscreenSnapshotReadbackCallback(
            cancelled = false,
            destroyed = true,
            teardownAbandoned = { true },
            hasBuffer = abandonedBuffer != null,
            decodeBitmap = { error("decodeBitmap must not run after abandonment") },
            finishRequest = { abandonedResult = it },
            clearBuffer = { abandonedBuffer = null },
            tracker = tracker,
            handle = abandonedHandle,
            scheduleNativeCleanup = { abandonedScheduled++ },
            releaseNative = { it.releaseNative() },
        )

        assertNull(abandonedResult)
        assertNull(abandonedBuffer)
        assertEquals(0, abandonedScheduled)
        assertEquals(0, tracker.activeCount)
        assertTrue(abandonedHandle.isReleased)
        assertEquals(0, abandonedHandle.nativeReleaseCalls)
    }

    // ---- Snapshot-aspect mismatch policy & refresh/restore lifecycle ----------------------------

    @Test
    fun `requiresAspectOffscreenRefresh detects aspect mismatch and respects tolerance threshold`() {
        // 16:9 snapshot from 9:16 portrait viewport -> mismatch
        assertTrue(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1080,
                liveViewportHeight = 1920,
                snapshotWidth = 3840,
                snapshotHeight = 2160,
            ),
        )
        // 1:1 snapshot from 16:9 landscape viewport -> mismatch
        assertTrue(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1920,
                liveViewportHeight = 1080,
                snapshotWidth = 2048,
                snapshotHeight = 2048,
            ),
        )
        // 4:3 snapshot from 16:9 landscape viewport -> mismatch
        assertTrue(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1920,
                liveViewportHeight = 1080,
                snapshotWidth = 2400,
                snapshotHeight = 1800,
            ),
        )
        // Exact tolerance boundary: live aspect 1.000 vs snapshot aspect 1.005 -> diff == 0.005 -> false
        assertFalse(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1000,
                liveViewportHeight = 1000,
                snapshotWidth = 1005,
                snapshotHeight = 1000,
                tolerance = 0.005,
            ),
        )
        // Just beyond tolerance: live aspect 1.000 vs snapshot aspect 1.006 -> diff == 0.006 -> true
        assertTrue(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1000,
                liveViewportHeight = 1000,
                snapshotWidth = 1006,
                snapshotHeight = 1000,
                tolerance = 0.005,
            ),
        )
    }

    @Test
    fun `requiresAspectOffscreenRefresh bypasses same-aspect captures, ARCore custom projection, and invalid dimensions`() {
        // 2x / 4K snapshot matching live 16:9 aspect -> bypass
        assertFalse(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1920,
                liveViewportHeight = 1080,
                snapshotWidth = 3840,
                snapshotHeight = 2160,
            ),
        )
        // Minor rounding within 0.005 tolerance -> bypass
        assertFalse(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1080,
                liveViewportHeight = 2400,
                snapshotWidth = 2160,
                snapshotHeight = 4796,
            ),
        )
        // ARCore custom projection active -> bypass even when aspect differs
        assertFalse(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1080,
                liveViewportHeight = 1920,
                snapshotWidth = 3840,
                snapshotHeight = 2160,
                arCoreCustomProjectionActive = true,
            ),
        )
        // Invalid dimensions -> bypass
        assertFalse(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 0,
                liveViewportHeight = 1920,
                snapshotWidth = 3840,
                snapshotHeight = 2160,
            ),
        )
        assertFalse(
            OffscreenHiResSnapshotPolicy.requiresAspectOffscreenRefresh(
                liveViewportWidth = 1080,
                liveViewportHeight = 1920,
                snapshotWidth = 3840,
                snapshotHeight = 0,
            ),
        )
    }

    @Test
    fun `OffscreenSnapshotAspectRefreshScope bypasses refresh callbacks when aspect matches`() {
        val events = mutableListOf<String>()
        OffscreenSnapshotAspectRefreshScope.execute(
            refreshForSnapshotAspect = false,
            applySnapshotCameraProjection = { events += "applySnapshotProjection" },
            applySnapshotAuroraUniforms = { events += "applySnapshotAurora" },
            refreshSnapshotOffscreenPasses = { events += "refreshPasses" },
            renderSnapshotView = { events += "renderSnapshot" },
            endSnapshotFrame = { events += "endFrame" },
            restoreLiveCameraProjection = { events += "restoreProjection" },
            restoreLiveAuroraUniforms = { events += "restoreAurora" },
            restoreLiveOffscreenTargetsAndInvalidateCaches = { events += "restoreTargets" },
        )
        assertEquals(listOf("renderSnapshot"), events)
    }

    @Test
    fun `OffscreenSnapshotAspectRefreshScope orders refresh, endFrame, and live restoration even when render throws`() {
        val normalEvents = mutableListOf<String>()
        OffscreenSnapshotAspectRefreshScope.execute(
            refreshForSnapshotAspect = true,
            applySnapshotCameraProjection = { normalEvents += "applySnapshotProjection" },
            applySnapshotAuroraUniforms = { normalEvents += "applySnapshotAurora" },
            refreshSnapshotOffscreenPasses = { normalEvents += "refreshPasses" },
            renderSnapshotView = { normalEvents += "renderSnapshot" },
            endSnapshotFrame = { normalEvents += "endFrame" },
            restoreLiveCameraProjection = { normalEvents += "restoreProjection" },
            restoreLiveAuroraUniforms = { normalEvents += "restoreAurora" },
            restoreLiveOffscreenTargetsAndInvalidateCaches = { normalEvents += "restoreTargets" },
        )
        assertEquals(
            listOf(
                "applySnapshotProjection",
                "applySnapshotAurora",
                "refreshPasses",
                "renderSnapshot",
                "endFrame",
                "restoreProjection",
                "restoreAurora",
                "restoreTargets",
            ),
            normalEvents,
        )

        val failureEvents = mutableListOf<String>()
        try {
            OffscreenSnapshotAspectRefreshScope.execute(
                refreshForSnapshotAspect = true,
                applySnapshotCameraProjection = { failureEvents += "applySnapshotProjection" },
                applySnapshotAuroraUniforms = { failureEvents += "applySnapshotAurora" },
                refreshSnapshotOffscreenPasses = { failureEvents += "refreshPasses" },
                renderSnapshotView = {
                    failureEvents += "renderSnapshot"
                    throw IllegalStateException("simulated GPU render failure")
                },
                endSnapshotFrame = { failureEvents += "endFrame" },
                restoreLiveCameraProjection = { failureEvents += "restoreProjection" },
                restoreLiveAuroraUniforms = { failureEvents += "restoreAurora" },
                restoreLiveOffscreenTargetsAndInvalidateCaches = { failureEvents += "restoreTargets" },
            )
            fail("Expected simulated GPU render failure to propagate")
        } catch (_: IllegalStateException) {
            // expected
        }
        assertEquals(
            listOf(
                "applySnapshotProjection",
                "applySnapshotAurora",
                "refreshPasses",
                "renderSnapshot",
                "endFrame",
                "restoreProjection",
                "restoreAurora",
                "restoreTargets",
            ),
            failureEvents,
        )
    }

    @Test
    fun `MonoOffscreenTargetSizeCoordinator invalidate forces live target resize and cache reset`() {
        val coordinator = MonoOffscreenTargetSizeCoordinator()
        var resizeCalls = 0
        assertTrue(
            coordinator.syncIfNeeded(1080, 1920, targetsHaveViewportSize = true) { _, _ ->
                resizeCalls++
            },
        )
        assertEquals(1, resizeCalls)
        // Unchanged dimensions normally skip resize.
        assertFalse(
            coordinator.syncIfNeeded(1080, 1920, targetsHaveViewportSize = true) { _, _ ->
                resizeCalls++
            },
        )
        assertEquals(1, resizeCalls)
        // Invalidating after snapshot pass forces live resize + cache invalidation even for same live dimensions.
        coordinator.invalidate()
        assertTrue(
            coordinator.syncIfNeeded(1080, 1920, targetsHaveViewportSize = true) { _, _ ->
                resizeCalls++
            },
        )
        assertEquals(2, resizeCalls)
    }
}
