package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.Color
import android.view.PixelCopy
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PixelCopyCapturePolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun tierAwareViewportCapsConstrainedBatterySaverAndThermalWhileKeepingStandardAndHighEndNative() {
        val constrained = PixelCopyCapturePolicy.TierAwareViewport(deviceTier = DeviceTier.CONSTRAINED)
        val batterySaver = PixelCopyCapturePolicy.TierAwareViewport(
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
        )
        val thermal = PixelCopyCapturePolicy.TierAwareViewport(
            deviceTier = DeviceTier.HIGH_END,
            thermalProtectionActive = true,
        )
        val standardNormal = PixelCopyCapturePolicy.TierAwareViewport(deviceTier = DeviceTier.STANDARD)
        val highEndNormal = PixelCopyCapturePolicy.TierAwareViewport(deviceTier = DeviceTier.HIGH_END)

        assertEquals(
            SnapshotCapture.MAX_CUSTOM_DIMENSION_CONSTRAINED_PX,
            constrained.resolveMaxLongEdgePx(1440, 3120),
        )
        assertEquals(
            SnapshotCapture.MAX_CUSTOM_DIMENSION_CONSTRAINED_PX,
            batterySaver.resolveMaxLongEdgePx(1440, 3120),
        )
        assertEquals(
            SnapshotCapture.MAX_CUSTOM_DIMENSION_CONSTRAINED_PX,
            thermal.resolveMaxLongEdgePx(1440, 3120),
        )
        assertEquals(0, standardNormal.resolveMaxLongEdgePx(1440, 3120))
        assertEquals(0, highEndNormal.resolveMaxLongEdgePx(1440, 3120))

        // Additional ceiling (e.g. passthrough) tightens the cap via minOf.
        val combined = PixelCopyCapturePolicy.TierAwareViewport(
            deviceTier = DeviceTier.CONSTRAINED,
            additionalMaxLongEdgePx = 1280,
        )
        assertEquals(1280, combined.resolveMaxLongEdgePx(1440, 3120))
        val standardWithAdditional = PixelCopyCapturePolicy.TierAwareViewport(
            deviceTier = DeviceTier.STANDARD,
            additionalMaxLongEdgePx = 1920,
        )
        assertEquals(1920, standardWithAdditional.resolveMaxLongEdgePx(1440, 3120))
    }

    @Test
    fun panoramaCubemapFaceBoundsAllocationWithoutUpscalingAcrossAspectRatios() {
        val surfaces = listOf(
            1080 to 2400,
            2400 to 1080,
            1440 to 3120,
            1080 to 1080,
            10_000 to 513,
        )
        val faceSizes = listOf(
            DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED).panoramaFaceSizePx,
            DeviceTierDefaults.forTier(DeviceTier.STANDARD).panoramaFaceSizePx,
            DeviceTierDefaults.forTier(DeviceTier.HIGH_END).panoramaFaceSizePx,
        ).distinct()

        for ((srcW, srcH) in surfaces) {
            for (faceSize in faceSizes) {
                val policy = PixelCopyCapturePolicy.PanoramaCubemapFace(faceSizePx = faceSize)
                val (copyW, copyH) = SnapshotCapture.computeBoundedCaptureDimensions(srcW, srcH, policy)
                val shortEdge = minOf(copyW, copyH)
                val longEdge = maxOf(copyW, copyH)
                assertTrue(
                    "Short edge ($shortEdge) must stay >= faceSize ($faceSize) for ${srcW}x$srcH",
                    shortEdge >= faceSize,
                )
                assertTrue(
                    "Scaled long edge ($longEdge) must not exceed native (${maxOf(srcW, srcH)})",
                    longEdge <= maxOf(srcW, srcH),
                )
                if (minOf(srcW, srcH) > faceSize) {
                    assertTrue(
                        "Scaled long edge ($longEdge) should shrink below native (${maxOf(srcW, srcH)}) for ${srcW}x$srcH face=$faceSize",
                        longEdge < maxOf(srcW, srcH),
                    )
                }
            }
        }
    }

    @Test
    fun panoramaCubemapFaceKeepsNativeDimensionsWhenSurfaceAlreadySmallerThanFaceSize() {
        val policy = PixelCopyCapturePolicy.PanoramaCubemapFace(faceSizePx = 512)
        assertEquals(0, policy.resolveMaxLongEdgePx(400, 800))
        assertEquals(400 to 800, SnapshotCapture.computeBoundedCaptureDimensions(400, 800, policy))
    }

    @Test
    fun captureSurfaceBitmapWithPanoramaPolicyPreScalesAndCenterCropsToExactFaceSize() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var allocatedW = 0
        var allocatedH = 0
        val faceSize = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED).panoramaFaceSizePx

        val face = SnapshotCapture.captureSurfaceBitmapInternal(
            srcW = 1080,
            srcH = 2400,
            capturePolicy = PixelCopyCapturePolicy.PanoramaCubemapFace(faceSizePx = faceSize),
            targetWidth = faceSize,
            targetHeight = faceSize,
            framingMode = SnapshotFramingMode.CROP,
            framingDispatcher = dispatcher,
        ) { bmp, onFinished ->
            allocatedW = bmp.width
            allocatedH = bmp.height
            bmp.eraseColor(Color.rgb(40, 80, 120))
            onFinished(PixelCopy.SUCCESS)
        }
        testScheduler.advanceUntilIdle()

        assertNotNull(face)
        val result = face!!
        try {
            assertEquals(faceSize, minOf(allocatedW, allocatedH))
            assertTrue("Allocated bitmap (${allocatedW}x$allocatedH) must be much smaller than 1080x2400", maxOf(allocatedW, allocatedH) < 700)
            assertEquals(faceSize, result.width)
            assertEquals(faceSize, result.height)
        } finally {
            if (!result.isRecycled) result.recycle()
        }
    }

    @Test
    fun captureBugReportSnapshotInternalBoundsPixelCopyToMaxEdgePx() = runTest {
        var observedPolicy: PixelCopyCapturePolicy? = null
        var allocatedW = 0
        var allocatedH = 0

        val snapshot = SnapshotCapture.captureBugReportSnapshotInternal(
            maxEdgePx = 1280,
            captureBitmap = { policy ->
                observedPolicy = policy
                SnapshotCapture.captureSurfaceBitmapInternal(
                    srcW = 1440,
                    srcH = 3120,
                    capturePolicy = policy,
                    framingDispatcher = StandardTestDispatcher(testScheduler),
                ) { bmp, onFinished ->
                    allocatedW = bmp.width
                    allocatedH = bmp.height
                    bmp.eraseColor(Color.rgb(20, 60, 100))
                    onFinished(PixelCopy.SUCCESS)
                }
            },
        )

        assertNotNull(snapshot)
        assertEquals(PixelCopyCapturePolicy.FixedMaxLongEdge(1280), observedPolicy)
        assertEquals(1280, maxOf(allocatedW, allocatedH))
        assertEquals(591, minOf(allocatedW, allocatedH))
        assertTrue(maxOf(snapshot!!.width, snapshot.height) <= 1280)
    }

    @Test
    fun captureWindowBitmapInternalAppliesTierAwareViewportCapForConstrainedAndPreservesHighEndNative() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var constrainedAlloc: Pair<Int, Int>? = null
        val constrainedBmp = SnapshotCapture.captureWindowBitmapInternal(
            hasWindow = true,
            srcW = 1440,
            srcH = 3120,
            capturePolicy = PixelCopyCapturePolicy.TierAwareViewport(deviceTier = DeviceTier.CONSTRAINED),
            framingDispatcher = dispatcher,
            requestWindowPixelCopy = { bmp, onFinished ->
                constrainedAlloc = bmp.width to bmp.height
                onFinished(PixelCopy.SUCCESS)
            },
            fallbackSurfaceCapture = { null },
        )
        assertNotNull(constrainedBmp)
        try {
            assertEquals(886 to 1920, constrainedAlloc)
            assertEquals(886, constrainedBmp!!.width)
            assertEquals(1920, constrainedBmp.height)
        } finally {
            constrainedBmp?.recycle()
        }

        var highEndAlloc: Pair<Int, Int>? = null
        val highEndBmp = SnapshotCapture.captureWindowBitmapInternal(
            hasWindow = true,
            srcW = 1440,
            srcH = 3120,
            capturePolicy = PixelCopyCapturePolicy.TierAwareViewport(deviceTier = DeviceTier.HIGH_END),
            framingDispatcher = dispatcher,
            requestWindowPixelCopy = { bmp, onFinished ->
                highEndAlloc = bmp.width to bmp.height
                onFinished(PixelCopy.SUCCESS)
            },
            fallbackSurfaceCapture = { null },
        )
        assertNotNull(highEndBmp)
        try {
            assertEquals(1440 to 3120, highEndAlloc)
            assertEquals(1440, highEndBmp!!.width)
            assertEquals(3120, highEndBmp.height)
        } finally {
            highEndBmp?.recycle()
        }
    }

    @Test
    fun dressingRoomBoundedTextureCaptureCapsPortraitToLookbookThumbnailBoundAndRecyclesOversizedIntermediate() {
        val thumbMaxEdge = 320
        val policy = PixelCopyCapturePolicy.FixedMaxLongEdge(thumbMaxEdge)
        var requestedDimensions: Pair<Int, Int>? = null
        var returnedBitmap: Bitmap? = null
        var deliveredBitmap: Bitmap? = null

        executeBoundedDressingRoomTextureCapture(
            srcWidth = 1080,
            srcHeight = 2400,
            capturePolicy = policy,
            captureBitmap = { targetW, targetH ->
                requestedDimensions = targetW to targetH
                Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).also { returnedBitmap = it }
            },
            onResult = { deliveredBitmap = it },
        )

        assertEquals(144 to 320, requestedDimensions)
        assertNotNull(deliveredBitmap)
        assertSame(returnedBitmap, deliveredBitmap)
        assertEquals(144, deliveredBitmap!!.width)
        assertEquals(320, deliveredBitmap!!.height)
        assertFalse(deliveredBitmap!!.isRecycled)
        deliveredBitmap!!.recycle()

        // Oversized intermediate bitmap is downscaled to the policy bound and recycled.
        val oversized = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        var scaledDelivered: Bitmap? = null
        executeBoundedDressingRoomTextureCapture(
            srcWidth = 1080,
            srcHeight = 2400,
            capturePolicy = policy,
            captureBitmap = { _, _ -> oversized },
            onResult = { scaledDelivered = it },
        )

        assertNotNull(scaledDelivered)
        assertEquals(144, scaledDelivered!!.width)
        assertEquals(320, scaledDelivered!!.height)
        assertFalse(scaledDelivered!!.isRecycled)
        assertTrue("Oversized intermediate TextureView bitmap must be recycled", oversized.isRecycled)
        scaledDelivered!!.recycle()

        // Null or throwing TextureView.getBitmap delivers null cleanly.
        var nullDelivered: Bitmap? = oversized
        executeBoundedDressingRoomTextureCapture(
            srcWidth = 1080,
            srcHeight = 2400,
            capturePolicy = policy,
            captureBitmap = { _, _ -> null },
            onResult = { nullDelivered = it },
        )
        assertNull(nullDelivered)

        var errorDelivered: Bitmap? = oversized
        executeBoundedDressingRoomTextureCapture(
            srcWidth = 1080,
            srcHeight = 2400,
            capturePolicy = policy,
            captureBitmap = { _, _ -> error("TextureView unavailable") },
            onResult = { errorDelivered = it },
        )
        assertNull(errorDelivered)
    }

    @Test
    fun fromMaxLongEdgePxMapsPositiveToFixedAndNonPositiveToNativeUnbounded() {
        assertEquals(PixelCopyCapturePolicy.FixedMaxLongEdge(640), PixelCopyCapturePolicy.fromMaxLongEdgePx(640))
        assertEquals(PixelCopyCapturePolicy.NativeUnbounded, PixelCopyCapturePolicy.fromMaxLongEdgePx(0))
        assertEquals(PixelCopyCapturePolicy.NativeUnbounded, PixelCopyCapturePolicy.fromMaxLongEdgePx(-1))
    }
}
