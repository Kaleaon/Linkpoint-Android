package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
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
import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference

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

    @Test
    fun `render state eligibility rejects constrained tier, battery saver, and thermal throttling and falls back to PixelCopy`() = runTest {
        val constrainedEligible = OffscreenHiResSnapshotPolicy.isRenderStateEligible(
            started = true,
            destroyed = false,
            teardownAbandoned = false,
            viewportWidth = 1080,
            viewportHeight = 1920,
            stereoPreviewEnabled = false,
            cubemapCaptureActive = false,
            externalDisplayOnlyMode = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertFalse(constrainedEligible)

        val batterySaverEligible = OffscreenHiResSnapshotPolicy.isRenderStateEligible(
            started = true,
            destroyed = false,
            teardownAbandoned = false,
            viewportWidth = 1080,
            viewportHeight = 1920,
            stereoPreviewEnabled = false,
            cubemapCaptureActive = false,
            externalDisplayOnlyMode = false,
            deviceTier = DeviceTier.STANDARD,
            batterySaverActive = true,
        )
        assertFalse(batterySaverEligible)

        val thermalEligible = OffscreenHiResSnapshotPolicy.isRenderStateEligible(
            started = true,
            destroyed = false,
            teardownAbandoned = false,
            viewportWidth = 1080,
            viewportHeight = 1920,
            stereoPreviewEnabled = false,
            cubemapCaptureActive = false,
            externalDisplayOnlyMode = false,
            deviceTier = DeviceTier.STANDARD,
            thermalProtectionActive = true,
        )
        assertFalse(thermalEligible)

        val fallbackBmp = createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        for (eligible in listOf(constrainedEligible, batterySaverEligible, thermalEligible)) {
            var pixelCopyCalled = false
            val resolved = SnapshotCapture.resolve2dSnapshotSource(
                liveViewportWidth = 64,
                liveViewportHeight = 48,
                resolution = SnapshotResolution.HI_RES_2K,
                framingMode = SnapshotFramingMode.CROP,
                deviceTier = DeviceTier.STANDARD,
                customSize = null,
                showUiInSnapshot = false,
                offscreenCaptureProvider = if (eligible) {
                    { _, _ -> error("Ineligible gate must not invoke offscreen capture") }
                } else {
                    null
                },
                fallbackPixelCopy = {
                    pixelCopyCalled = true
                    fallbackBmp
                },
            )
            assertNotNull(resolved)
            assertTrue(pixelCopyCalled)
            assertFalse(resolved!!.usedOffscreenCapture)
            assertSame(fallbackBmp, resolved.bitmap)
        }
        fallbackBmp.recycle()
    }

    @Test
    fun `shouldStripHeavyPostProcessingForOffscreenView strips on constrained devices or above 1080p`() {
        val threeGib = 3L * 1024L * 1024L * 1024L
        val eightGib = 8L * 1024L * 1024L * 1024L

        assertFalse(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreenView(
                width = 1920,
                height = 1080,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreenView(
                width = 2048,
                height = 2048,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreenView(
                width = 1280,
                height = 720,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = threeGib,
                isLowRamDevice = false,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreenView(
                width = 1280,
                height = 720,
                deviceTier = DeviceTier.STANDARD,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = true,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.shouldStripHeavyPostProcessingForOffscreenView(
                width = 1280,
                height = 720,
                deviceTier = DeviceTier.CONSTRAINED,
                totalPhysicalRamBytes = eightGib,
                isLowRamDevice = false,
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
    fun `decodeRgba8BufferRowsToArgb matches decodeRgba8ToArgbPixels for direct and heap buffers in bottom-up and top-down modes`() {
        val width = 5
        val height = 4
        val rgba = buildSampleRgbaBytes(width, height)

        for (isBottomUp in listOf(true, false)) {
            val expected = OffscreenHiResSnapshotPolicy.decodeRgba8ToArgbPixels(rgba, width, height, isBottomUp)

            val directBuf = ByteBuffer.allocateDirect(rgba.size).apply {
                put(rgba)
                flip()
            }
            val heapBuf = ByteBuffer.wrap(rgba)

            for (buffer in listOf(directBuf, heapBuf)) {
                val initialPos = buffer.position()
                val initialLimit = buffer.limit()
                val actual = IntArray(width * height)
                var seenRows = 0
                OffscreenHiResSnapshotPolicy.decodeRgba8BufferRowsToArgb(
                    rgbaBuffer = buffer,
                    width = width,
                    height = height,
                    isBottomUp = isBottomUp,
                ) { dstY, rowArgb ->
                    assertEquals(width, rowArgb.size)
                    System.arraycopy(rowArgb, 0, actual, dstY * width, width)
                    seenRows++
                }
                assertEquals(height, seenRows)
                assertArrayEquals(expected, actual)
                assertEquals("Caller buffer position must not be mutated", initialPos, buffer.position())
                assertEquals("Caller buffer limit must not be mutated", initialLimit, buffer.limit())
            }
        }
    }

    @Test
    fun `decodeRgba8BufferRowsToArgb honors non-zero buffer positions and trailing padding`() {
        val width = 4
        val height = 3
        val rgba = buildSampleRgbaBytes(width, height)
        val prefixPadding = 17
        val suffixPadding = 11

        val directWithOffset = ByteBuffer.allocateDirect(prefixPadding + rgba.size + suffixPadding).apply {
            repeat(prefixPadding) { put(0xAA.toByte()) }
            put(rgba)
            repeat(suffixPadding) { put(0x55.toByte()) }
            position(prefixPadding)
            limit(prefixPadding + rgba.size + suffixPadding)
        }
        val heapWithOffset = ByteBuffer.allocate(prefixPadding + rgba.size + suffixPadding).apply {
            repeat(prefixPadding) { put(0xAA.toByte()) }
            put(rgba)
            repeat(suffixPadding) { put(0x55.toByte()) }
            position(prefixPadding)
            limit(prefixPadding + rgba.size + suffixPadding)
        }

        for (isBottomUp in listOf(true, false)) {
            val expected = OffscreenHiResSnapshotPolicy.decodeRgba8ToArgbPixels(rgba, width, height, isBottomUp)
            for (buffer in listOf(directWithOffset, heapWithOffset)) {
                val actual = IntArray(width * height)
                OffscreenHiResSnapshotPolicy.decodeRgba8BufferRowsToArgb(
                    rgbaBuffer = buffer,
                    width = width,
                    height = height,
                    isBottomUp = isBottomUp,
                ) { dstY, rowArgb ->
                    System.arraycopy(rowArgb, 0, actual, dstY * width, width)
                }
                assertArrayEquals(expected, actual)
                assertEquals(prefixPadding, buffer.position())
                assertEquals(prefixPadding + rgba.size + suffixPadding, buffer.limit())
            }
        }
    }

    @Test
    fun `decodeRgba8BufferRowsToArgb and decodeRgba8BufferToBitmap reject invalid dimensions and undersized buffers`() {
        val tinyBuf = ByteBuffer.allocateDirect(12)
        val cases = listOf(
            Triple(0, 2, tinyBuf),
            Triple(2, 0, tinyBuf),
            Triple(-1, 2, tinyBuf),
            Triple(2, 2, tinyBuf), // needs 16 bytes, has 12
            Triple(65536, 65536, tinyBuf), // byteCount overflows Int
        )
        for ((w, h, buf) in cases) {
            try {
                OffscreenHiResSnapshotPolicy.decodeRgba8BufferRowsToArgb(buf, w, h) { _, _ ->
                    fail("Callback must not run for invalid input ${w}x$h")
                }
                fail("Expected IllegalArgumentException for decodeRgba8BufferRowsToArgb(${w}x$h)")
            } catch (_: IllegalArgumentException) {
                // expected
            }
            try {
                val bmp = OffscreenHiResSnapshotPolicy.decodeRgba8BufferToBitmap(buf, w, h)
                bmp.recycle()
                fail("Expected IllegalArgumentException for decodeRgba8BufferToBitmap(${w}x$h)")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }

        // Remaining bytes below required size due to non-zero position must also be rejected.
        val exactBuf = ByteBuffer.allocateDirect(16).apply { position(4) }
        try {
            OffscreenHiResSnapshotPolicy.decodeRgba8BufferRowsToArgb(exactBuf, 2, 2) { _, _ -> }
            fail("Expected IllegalArgumentException when remaining() < width * height * 4")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `decodeRgba8BufferToBitmap and decodeRgba8ToBitmap match decodeRgba8ToArgbPixels across opaque, translucent, and wide-gamut bitmaps`() {
        val width = 4
        val height = 3
        val rgba = buildSampleRgbaBytes(width, height)
        val directBuf = ByteBuffer.allocateDirect(rgba.size).apply {
            put(rgba)
            flip()
        }
        val colorSpaces = listOf<ColorSpace?>(
            null,
            ColorSpace.get(ColorSpace.Named.SRGB),
            ColorSpace.get(ColorSpace.Named.DISPLAY_P3),
        )

        for (colorSpace in colorSpaces) {
            for (isBottomUp in listOf(true, false)) {
                val expectedPixels = OffscreenHiResSnapshotPolicy.decodeRgba8ToArgbPixels(rgba, width, height, isBottomUp)

                val fromBuffer = OffscreenHiResSnapshotPolicy.decodeRgba8BufferToBitmap(
                    rgbaBuffer = directBuf,
                    width = width,
                    height = height,
                    preferredColorSpace = colorSpace,
                    isBottomUp = isBottomUp,
                )
                val fromByteArray = OffscreenHiResSnapshotPolicy.decodeRgba8ToBitmap(
                    rgbaBytes = rgba,
                    width = width,
                    height = height,
                    preferredColorSpace = colorSpace,
                    isBottomUp = isBottomUp,
                )
                try {
                    assertEquals(width, fromBuffer.width)
                    assertEquals(height, fromBuffer.height)
                    assertEquals(Bitmap.Config.ARGB_8888, fromBuffer.config)
                    if (colorSpace != null) {
                        assertEquals(colorSpace, fromBuffer.colorSpace)
                        assertEquals(colorSpace, fromByteArray.colorSpace)
                    }
                    val bufferPixels = IntArray(width * height)
                    val byteArrayPixels = IntArray(width * height)
                    fromBuffer.getPixels(bufferPixels, 0, width, 0, 0, width, height)
                    fromByteArray.getPixels(byteArrayPixels, 0, width, 0, 0, width, height)
                    assertArrayEquals(expectedPixels, bufferPixels)
                    assertArrayEquals(expectedPixels, byteArrayPixels)
                } finally {
                    fromBuffer.recycle()
                    fromByteArray.recycle()
                }
            }
        }
    }

    @Test
    fun `decodeRgba8BufferToBitmap recycles partially populated bitmap when decoding fails mid-loop`() {
        val width = 4
        val height = 4
        val rgba = buildSampleRgbaBytes(width, height)
        val directBuf = ByteBuffer.allocateDirect(rgba.size).apply {
            put(rgba)
            flip()
        }

        var allocatedBitmap: Bitmap? = null
        try {
            val _ = OffscreenHiResSnapshotPolicy.decodeRgba8BufferToBitmap(
                rgbaBuffer = directBuf,
                width = width,
                height = height,
                preferredColorSpace = null,
                isBottomUp = true,
                writeRow = { bitmap, dstY, rowArgb ->
                    allocatedBitmap = bitmap
                    if (dstY == 2) {
                        throw OutOfMemoryError("simulated mid-loop OOM")
                    }
                    bitmap.setPixels(rowArgb, 0, width, 0, dstY, width, 1)
                },
            )
            fail("Expected OutOfMemoryError to propagate after recycling partial bitmap")
        } catch (_: OutOfMemoryError) {
            // expected
        }
        assertNotNull("Expected bitmap to be allocated before mid-loop failure", allocatedBitmap)
        assertTrue("Partially populated bitmap must be recycled on failure", allocatedBitmap!!.isRecycled)
    }

    @Test
    fun `decodeRgba8BufferRowsToArgb streams 4096x4096 direct buffer with O(W) transient JVM heap allocation`() {
        val width = 4096
        val height = 4096
        val directBuf = ByteBuffer.allocateDirect(width * height * 4)
        // Stamp bottom-most and top-most rows with distinct marker pixels to verify bottom-up flip.
        directBuf.put(0, 0x11.toByte())
        directBuf.put(1, 0x22.toByte())
        directBuf.put(2, 0x33.toByte())
        directBuf.put(3, 0xFF.toByte())
        val lastRowOffset = (height - 1) * width * 4
        directBuf.put(lastRowOffset, 0xAA.toByte())
        directBuf.put(lastRowOffset + 1, 0xBB.toByte())
        directBuf.put(lastRowOffset + 2, 0xCC.toByte())
        directBuf.put(lastRowOffset + 3, 0x80.toByte())

        // Warm up JIT/classloading on a tiny decode before measuring allocation.
        val warmupBuf = ByteBuffer.allocateDirect(64 * 64 * 4)
        OffscreenHiResSnapshotPolicy.decodeRgba8BufferRowsToArgb(warmupBuf, 64, 64, isBottomUp = true) { _, _ -> }

        val threadMxBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val measurableBean = threadMxBean?.takeIf { it.isThreadAllocatedMemorySupported }
        if (measurableBean != null && !measurableBean.isThreadAllocatedMemoryEnabled) {
            measurableBean.isThreadAllocatedMemoryEnabled = true
        }
        val threadId = Thread.currentThread().threadId()

        var firstRowArray: IntArray? = null
        var rowCount = 0
        var topLeftPixel = 0
        var bottomLeftPixel = 0

        val allocBefore = measurableBean?.getThreadAllocatedBytes(threadId) ?: 0L
        OffscreenHiResSnapshotPolicy.decodeRgba8BufferRowsToArgb(
            rgbaBuffer = directBuf,
            width = width,
            height = height,
            isBottomUp = true,
        ) { dstY, rowArgb ->
            if (firstRowArray == null) {
                firstRowArray = rowArgb
            } else {
                assertSame("Row scratch IntArray must be reused across all scanlines", firstRowArray, rowArgb)
            }
            if (dstY == 0) {
                topLeftPixel = rowArgb[0]
            } else if (dstY == height - 1) {
                bottomLeftPixel = rowArgb[0]
            }
            rowCount++
        }
        val allocAfter = measurableBean?.getThreadAllocatedBytes(threadId) ?: 0L

        assertEquals(height, rowCount)
        assertEquals(width, firstRowArray?.size)
        assertEquals(Color.argb(0x80, 0xAA, 0xBB, 0xCC), topLeftPixel)
        assertEquals(Color.argb(0xFF, 0x11, 0x22, 0x33), bottomLeftPixel)
        if (measurableBean != null) {
            val allocatedBytes = allocAfter - allocBefore
            assertTrue(
                "Expected O(W) transient JVM heap allocation (<= 64 KiB) for 4096x4096 decode, but allocated $allocatedBytes bytes",
                allocatedBytes <= 64L * 1024L,
            )
        }
    }

    @Test
    fun `readback callback logs OutOfMemoryError distinctly before falling back to null and releasing resources`() {
        val tracker = HdrCaptureResourceTracker<FakeOffscreenGpuResources>()
        val oomHandle = FakeOffscreenGpuResources()
        tracker.track(oomHandle)

        var directBuffer: ByteBuffer? = ByteBuffer.allocateDirect(16)
        var delivered: String? = "unexpected"
        var loggedOom: OutOfMemoryError? = null
        var scheduledCleanups = 0

        finishOffscreenSnapshotReadbackCallback(
            cancelled = false,
            destroyed = false,
            teardownAbandoned = { false },
            hasBuffer = directBuffer != null,
            decodeBitmap = { throw OutOfMemoryError("simulated 4K bitmap OOM") },
            finishRequest = { delivered = it },
            clearBuffer = { directBuffer = null },
            tracker = tracker,
            handle = oomHandle,
            scheduleNativeCleanup = { block ->
                scheduledCleanups++
                block()
            },
            releaseNative = { it.releaseNative() },
            onOutOfMemory = { loggedOom = it },
        )

        assertNotNull("Expected OutOfMemoryError to be reported distinctly", loggedOom)
        assertNull(delivered)
        assertNull(directBuffer)
        assertEquals(1, scheduledCleanups)
        assertEquals(0, tracker.activeCount)
        assertTrue(oomHandle.isReleased)
        assertEquals(1, oomHandle.nativeReleaseCalls)

        // Non-OOM exceptions should still return null and release resources without invoking onOutOfMemory.
        val errHandle = FakeOffscreenGpuResources()
        tracker.track(errHandle)
        var nonOomLogged = false
        var errDelivered: String? = "unexpected"

        finishOffscreenSnapshotReadbackCallback(
            cancelled = false,
            destroyed = false,
            teardownAbandoned = { false },
            hasBuffer = true,
            decodeBitmap = { throw IllegalStateException("corrupt buffer") },
            finishRequest = { errDelivered = it },
            clearBuffer = {},
            tracker = tracker,
            handle = errHandle,
            scheduleNativeCleanup = { it() },
            releaseNative = { it.releaseNative() },
            onOutOfMemory = { nonOomLogged = true },
        )

        assertFalse("Non-OOM failure must not invoke onOutOfMemory", nonOomLogged)
        assertNull(errDelivered)
        assertEquals(0, tracker.activeCount)
        assertTrue(errHandle.isReleased)
        assertEquals(1, errHandle.nativeReleaseCalls)
    }

    private fun buildSampleRgbaBytes(width: Int, height: Int): ByteArray {
        val rgba = ByteArray(width * height * 4)
        var offset = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = (x * 53 + y * 29 + 17) and 0xFF
                val g = (x * 19 + y * 71 + 43) and 0xFF
                val b = (x * 83 + y * 13 + 97) and 0xFF
                val a = when ((x + y) % 3) {
                    0 -> 255
                    1 -> 128
                    else -> 64
                }
                rgba[offset] = r.toByte()
                rgba[offset + 1] = g.toByte()
                rgba[offset + 2] = b.toByte()
                rgba[offset + 3] = a.toByte()
                offset += 4
            }
        }
        return rgba
    }

    @Test
    fun `decodeRgba8ToBitmap from direct ByteBuffer matches ARGB_8888 output for bottom-up and top-down inputs`() {
        // 3x3 RGBA8 test pattern with distinct opaque & premultiplied pixels across odd height
        val width = 3
        val height = 3
        val rgbaBytes = byteArrayOf(
            // Row 0
            255.toByte(), 0, 0, 255.toByte(),
            0, 255.toByte(), 0, 255.toByte(),
            0, 0, 255.toByte(), 255.toByte(),
            // Row 1 (middle row — must stay untouched on vertical flip)
            128.toByte(), 64, 32, 255.toByte(),
            10, 20, 30, 255.toByte(),
            200.toByte(), 150.toByte(), 100.toByte(), 255.toByte(),
            // Row 2
            12, 34, 56, 255.toByte(),
            78, 90, 123, 255.toByte(),
            240.toByte(), 220.toByte(), 200.toByte(), 255.toByte(),
        )

        for (isBottomUp in listOf(true, false)) {
            val expectedBitmap = OffscreenHiResSnapshotPolicy.decodeRgba8ToBitmap(
                rgbaBytes = rgbaBytes,
                width = width,
                height = height,
                preferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB),
                isBottomUp = isBottomUp,
            )
            val directBuf = ByteBuffer.allocateDirect(rgbaBytes.size).order(ByteOrder.nativeOrder())
            directBuf.put(rgbaBytes)
            directBuf.rewind()

            val directBitmap = OffscreenHiResSnapshotPolicy.decodeRgba8ToBitmap(
                rgbaBuffer = directBuf,
                width = width,
                height = height,
                preferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB),
                isBottomUp = isBottomUp,
            )

            assertEquals(width, directBitmap.width)
            assertEquals(height, directBitmap.height)
            assertEquals(Bitmap.Config.ARGB_8888, directBitmap.config)
            assertEquals(ColorSpace.get(ColorSpace.Named.SRGB), directBitmap.colorSpace)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    assertEquals(
                        "Pixel mismatch at ($x, $y) for isBottomUp=$isBottomUp",
                        expectedBitmap.getPixel(x, y),
                        directBitmap.getPixel(x, y),
                    )
                }
            }
            expectedBitmap.recycle()
            directBitmap.recycle()
        }
    }

    @Test
    fun `decodeRgba8ToBitmap handles read-only ByteBuffer for bottom-up and top-down inputs`() {
        val rgbaBytes = byteArrayOf(
            255.toByte(), 0, 0, 255.toByte(),
            0, 255.toByte(), 0, 255.toByte(),
            0, 0, 255.toByte(), 255.toByte(),
            255.toByte(), 255.toByte(), 0, 255.toByte(),
        )
        val readOnlyBuf = ByteBuffer.wrap(rgbaBytes).asReadOnlyBuffer()
        val bmp = OffscreenHiResSnapshotPolicy.decodeRgba8ToBitmap(
            rgbaBuffer = readOnlyBuf,
            width = 2,
            height = 2,
            isBottomUp = true,
        )
        assertEquals(Color.argb(255, 0, 0, 255), bmp.getPixel(0, 0))
        assertEquals(Color.argb(255, 255, 255, 0), bmp.getPixel(1, 0))
        assertEquals(Color.argb(255, 255, 0, 0), bmp.getPixel(0, 1))
        assertEquals(Color.argb(255, 0, 255, 0), bmp.getPixel(1, 1))
        bmp.recycle()
    }

    @Test
    fun `aggressive trim teardown cancels queued PendingHiResSnapshotRequest and completes it with null`() {
        val pending = AtomicReference<PendingHiResSnapshotRequest?>(null)
        var completionCalls = 0
        var deliveredBitmap: Bitmap? = createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val request = PendingHiResSnapshotRequest(
            width = 2048,
            height = 2048,
            preferredColorSpace = null,
            onComplete = { bmp ->
                completionCalls++
                deliveredBitmap = bmp
            },
        )
        pending.set(request)

        runAggressiveOffscreenPassTeardown(
            unbindAndReleaseProjectorShadow = {},
            unbindAndReleaseRefraction = {},
            unbindPlanarMirror = {},
            releasePlanarMirrorTarget = {},
            hasActiveLocalProbe = false,
            restoreOutdoorReflections = {},
            hasAllocatedLocalProbeTargets = false,
            releaseLocalProbeTargets = {},
            cancelPendingHiResSnapshot = {
                val _ = cancelPendingHiResSnapshotRequest(pending)
            },
        )

        assertNull(pending.get())
        assertTrue(request.cancelled.get())
        assertEquals(1, completionCalls)
        assertNull(deliveredBitmap)

        // Calling cancel a second time is a safe no-op.
        assertFalse(cancelPendingHiResSnapshotRequest(pending))
        assertEquals(1, completionCalls)
    }

    @Test
    fun `readback callback clears buffer, schedules native release once, and skips native destroy when abandoned`() {
        val tracker = HdrCaptureResourceTracker<FakeOffscreenGpuResources>()
        val normalHandle = FakeOffscreenGpuResources()
        tracker.track(normalHandle)

        var directBuffer: ByteArray? = ByteArray(16)
        var delivered: String? = null
        var bufferClearedBeforeFinishRequest = false
        var scheduledCleanups = 0

        finishOffscreenSnapshotReadbackCallback(
            cancelled = false,
            destroyed = false,
            teardownAbandoned = { false },
            hasBuffer = directBuffer != null,
            decodeBitmap = { "decoded-4k-bitmap" },
            finishRequest = {
                bufferClearedBeforeFinishRequest = (directBuffer == null)
                delivered = it
            },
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
        assertTrue(
            "Direct readback buffer must be cleared before finishRequest delivers to downstream callbacks",
            bufferClearedBeforeFinishRequest,
        )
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
