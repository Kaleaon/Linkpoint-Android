package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Unit tests for offscreen high-resolution Filament snapshot capture policy, resolution clamping,
 * offscreen vs `PixelCopy` routing/fallback, bottom-up RGBA8 decoding, and GPU resource cleanup.
 */
@RunWith(RobolectricTestRunner::class)
class OffscreenHiResSnapshotCaptureTest {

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

    @Test
    fun `decodeRgba8ToBitmap from direct ByteBuffer matches ARGB_8888 output for bottom-up and top-down inputs`() {
        val width = 3
        val height = 2
        val rgba = byteArrayOf(
            // Row 0
            255.toByte(), 0, 0, 255.toByte(),
            0, 255.toByte(), 0, 255.toByte(),
            0, 0, 255.toByte(), 255.toByte(),
            // Row 1
            12, 34, 56, 255.toByte(),
            200.toByte(), 150.toByte(), 100.toByte(), 255.toByte(),
            255.toByte(), 255.toByte(), 255.toByte(), 128.toByte(),
        )
        // Allocate a direct ByteBuffer with a non-zero leading offset to verify slice/position safety.
        val direct = ByteBuffer.allocateDirect(rgba.size + 8).order(ByteOrder.nativeOrder())
        val _ = direct.position(8)
        val _ = direct.put(rgba)
        val _ = direct.position(8)

        for (bottomUp in listOf(true, false)) {
            val expected = OffscreenHiResSnapshotPolicy.decodeRgba8ToArgbPixels(
                rgbaBytes = rgba,
                width = width,
                height = height,
                isBottomUp = bottomUp,
            )
            val displayP3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
            val bitmap = OffscreenHiResSnapshotPolicy.decodeRgba8ToBitmap(
                rgbaBuffer = direct,
                width = width,
                height = height,
                preferredColorSpace = displayP3,
                isBottomUp = bottomUp,
            )
            try {
                assertEquals(Bitmap.Config.ARGB_8888, bitmap.config)
                assertEquals(displayP3, bitmap.colorSpace)
                assertEquals("Direct buffer position must remain unchanged", 8, direct.position())
                val actual = IntArray(width * height)
                bitmap.getPixels(actual, 0, width, 0, 0, width, height)
                for (i in expected.indices) {
                    assertEquals("Pixel mismatch at index $i (isBottomUp=$bottomUp)", expected[i], actual[i])
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun `readback callback releases direct buffer reference before delivering bitmap to finishRequest`() {
        val tracker = HdrCaptureResourceTracker<FakeOffscreenGpuResources>()
        val handle = FakeOffscreenGpuResources()
        tracker.track(handle)

        var directBuffer: ByteBuffer? = ByteBuffer.allocateDirect(16)
        var bufferWasNullDuringFinish = false

        finishOffscreenSnapshotReadbackCallback(
            cancelled = false,
            destroyed = false,
            teardownAbandoned = { false },
            hasBuffer = directBuffer != null,
            decodeBitmap = {
                assertNotNull("Buffer must be present during decode", directBuffer)
                "decoded-bitmap"
            },
            finishRequest = { bmp ->
                assertEquals("decoded-bitmap", bmp)
                bufferWasNullDuringFinish = directBuffer == null
            },
            clearBuffer = { directBuffer = null },
            tracker = tracker,
            handle = handle,
            scheduleNativeCleanup = { it() },
            releaseNative = { it.releaseNative() },
        )

        assertTrue("Direct readback buffer must be cleared before finishRequest runs", bufferWasNullDuringFinish)
        assertNull(directBuffer)
    }

    @Test
    fun `isRenderStateEligible gates offscreen capture on constrained tier, Battery Saver, and thermal throttling`() {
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
                deviceTier = DeviceTier.CONSTRAINED,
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
                batterySaverActive = true,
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
                thermalProtectionActive = true,
            ),
        )
    }

    @Test
    fun `resolve2dSnapshotSource falls back to PixelCopy on constrained tier, Battery Saver, and thermal throttling`() = runTest {
        val fallbackBmp = createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        try {
            val cases = listOf(
                Triple(DeviceTier.CONSTRAINED, false, false),
                Triple(DeviceTier.STANDARD, true, false),
                Triple(DeviceTier.STANDARD, false, true),
            )
            for ((tier, batterySaver, thermal) in cases) {
                var offscreenInvoked = false
                val resolved = SnapshotCapture.resolve2dSnapshotSource(
                    liveViewportWidth = 1080,
                    liveViewportHeight = 1920,
                    resolution = SnapshotResolution.CUSTOM,
                    framingMode = SnapshotFramingMode.CROP,
                    deviceTier = tier,
                    customSize = CustomSnapshotSize(width = 2048, height = 2048, lockAspectRatio = false),
                    showUiInSnapshot = false,
                    maxOffscreenDimensionPx = 4096,
                    offscreenCaptureProvider = { _, _ ->
                        offscreenInvoked = true
                        createBitmap(2048, 2048, Bitmap.Config.ARGB_8888)
                    },
                    fallbackPixelCopy = { fallbackBmp },
                    batterySaverEnabled = batterySaver,
                    thermalProtectionActive = thermal,
                )
                assertNotNull(resolved)
                assertFalse("Offscreen provider must not run for ($tier, battery=$batterySaver, thermal=$thermal)", offscreenInvoked)
                assertFalse(resolved!!.usedOffscreenCapture)
                assertSame(fallbackBmp, resolved.bitmap)
            }
        } finally {
            fallbackBmp.recycle()
        }
    }

    @Test
    fun `shouldStripHeavyPostProcessingForOffscreen strips on constrained RAM or high pixel counts`() {
        val eightGib = 8L * 1024L * 1024L * 1024L
        val fourGib = 4L * 1024L * 1024L * 1024L

        assertFalse(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreen(
                renderWidth = 1920,
                renderHeight = 1080,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreen(
                renderWidth = 2048,
                renderHeight = 2048,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreen(
                renderWidth = 1280,
                renderHeight = 720,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = fourGib,
                isLowRamDevice = false,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreen(
                renderWidth = 1280,
                renderHeight = 720,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = true,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreen(
                renderWidth = 1280,
                renderHeight = 720,
                deviceTier = DeviceTier.CONSTRAINED,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
    }

    @Test
    fun `aggressive memory trim teardown cancels queued PendingHiResSnapshotRequest and completes with null`() {
        val completed = AtomicReference<String>("pending")
        val request = PendingHiResSnapshotRequest(
            width = 2048,
            height = 2048,
            preferredColorSpace = null,
            onComplete = { bmp -> completed.set(if (bmp == null) "null" else "bitmap") },
        )
        val pendingSlot = AtomicReference<PendingHiResSnapshotRequest?>(request)

        runAggressiveOffscreenPassTeardown(
            unbindAndReleaseProjectorShadow = {},
            unbindAndReleaseRefraction = {},
            unbindPlanarMirror = {},
            releasePlanarMirrorTarget = {},
            hasActiveLocalProbe = false,
            restoreOutdoorReflections = {},
            hasAllocatedLocalProbeTargets = false,
            releaseLocalProbeTargets = {},
            cancelPendingOffscreenSnapshot = {
                val _ = cancelPendingHiResSnapshotRequest(pendingSlot)
            },
        )

        assertNull("Pending snapshot slot must be cleared on aggressive trim", pendingSlot.get())
        assertTrue("Queued snapshot request must be marked cancelled", request.cancelled.get())
        assertEquals("null", completed.get())
    }

    @Test
    fun `RenderBackendProbe persists and restores GL_MAX_TEXTURE_SIZE keyed by buildFingerprint`() {
        val prefs = object : RenderBackendPrefs {
            override var cachedGpuRenderer: String = ""
            override var cachedGpuRendererFingerprint: String = ""
            override var cachedGpuMaxTextureSize: Int = 0
            override var vulkanAutoFallbackFingerprint: String = ""
            override var vulkanAutoFallbackAppVersion: String = ""
            override var vulkanAutoFallbackReason: String = ""
            override var vulkanAutoFallbackDetail: String = ""

            override fun setVulkanAutoFallbackLatch(
                fingerprint: String,
                appVersion: String,
                reason: String,
                detail: String,
            ) = Unit

            override fun clearVulkanAutoFallbackLatch() = Unit
        }
        val fpV1 = "vendor/device/build-v1"
        val fpV2 = "vendor/device/build-v2"

        try {
            RenderBackendProbe.resetGpuRendererCacheForTests()

            // 1. Cold launch probes renderer and GL_MAX_TEXTURE_SIZE and persists both.
            val probeCalls = AtomicInteger(0)
            val renderer = RenderBackendProbe.resolveGpuRenderer(
                prefs = prefs,
                buildFingerprint = fpV1,
                allowEglProbe = true,
                eglProbe = {
                    probeCalls.incrementAndGet()
                    RenderBackendProbe.recordProbedGpuMaxTextureSize(2048)
                    "Adreno (TM) 610"
                },
            )
            assertEquals("Adreno (TM) 610", renderer)
            assertEquals(1, probeCalls.get())
            assertEquals(2048, prefs.cachedGpuMaxTextureSize)
            assertEquals(2048, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

            // 2. Repeat launch (in-memory cache cleared): allowEglProbe=false restores persisted limit.
            RenderBackendProbe.resetGpuRendererCacheForTests()
            val reloaded = RenderBackendProbe.resolveGpuRenderer(
                prefs = prefs,
                buildFingerprint = fpV1,
                allowEglProbe = false,
                eglProbe = { error("Must not probe EGL on repeat launch with persisted GL_MAX_TEXTURE_SIZE") },
            )
            assertEquals("Adreno (TM) 610", reloaded)
            assertEquals(2048, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

            // 3. Upgraded install (renderer persisted, GL_MAX_TEXTURE_SIZE missing == 0):
            //    cold start with allowEglProbe=false must not probe; subsequent allowEglProbe=true
            //    runs a one-shot probe and persists the limit.
            RenderBackendProbe.resetGpuRendererCacheForTests()
            prefs.cachedGpuMaxTextureSize = 0
            val coldUpgraded = RenderBackendProbe.resolveGpuRenderer(
                prefs = prefs,
                buildFingerprint = fpV1,
                allowEglProbe = false,
                eglProbe = { error("Must not probe EGL on main-thread cold start") },
            )
            assertEquals("Adreno (TM) 610", coldUpgraded)
            assertEquals(0, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

            val upgradedProbeCalls = AtomicInteger(0)
            val warmUpgraded = RenderBackendProbe.resolveGpuRenderer(
                prefs = prefs,
                buildFingerprint = fpV1,
                allowEglProbe = true,
                eglProbe = {
                    upgradedProbeCalls.incrementAndGet()
                    RenderBackendProbe.recordProbedGpuMaxTextureSize(3072)
                    "Adreno (TM) 610"
                },
            )
            assertEquals("Adreno (TM) 610", warmUpgraded)
            assertEquals(1, upgradedProbeCalls.get())
            assertEquals(3072, prefs.cachedGpuMaxTextureSize)
            assertEquals(3072, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

            // 4. Fingerprint change invalidates persisted GL_MAX_TEXTURE_SIZE and re-probes.
            RenderBackendProbe.resetGpuRendererCacheForTests()
            val updated = RenderBackendProbe.resolveGpuRenderer(
                prefs = prefs,
                buildFingerprint = fpV2,
                allowEglProbe = true,
                eglProbe = {
                    RenderBackendProbe.recordProbedGpuMaxTextureSize(8192)
                    "Adreno (TM) 740"
                },
            )
            assertEquals("Adreno (TM) 740", updated)
            assertEquals(8192, prefs.cachedGpuMaxTextureSize)
            assertEquals(8192, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))
        } finally {
            RenderBackendProbe.resetGpuRendererCacheForTests()
        }
    }
}
