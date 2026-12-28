package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.EquirectangularStitcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class SnapshotCaptureTierAndPanoramaTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun constrainedTierExcludesAndClampsHiRes2kWhileStandardAndHighEndKeepIt() {
        val constrainedAllowed = SnapshotCapture.allowedResolutions(DeviceTier.CONSTRAINED)
        assertFalse(constrainedAllowed.contains(SnapshotResolution.HI_RES_2K))
        assertTrue(constrainedAllowed.contains(SnapshotResolution.NATIVE))
        assertTrue(constrainedAllowed.contains(SnapshotResolution.HD_1080P))
        assertTrue(constrainedAllowed.contains(SnapshotResolution.SQUARE_1080))

        assertEquals(
            SnapshotResolution.HD_1080P,
            SnapshotCapture.clampResolutionForTier(SnapshotResolution.HI_RES_2K, DeviceTier.CONSTRAINED),
        )
        assertEquals(
            1920 to 1080,
            SnapshotCapture.computeTargetDimensions(1280, 720, SnapshotResolution.HI_RES_2K, DeviceTier.CONSTRAINED),
        )

        val src = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val framed = SnapshotCapture.frameBitmap(
            source = src,
            resolution = SnapshotResolution.HI_RES_2K,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        try {
            assertEquals(1920, framed.width)
            assertEquals(1080, framed.height)
        } finally {
            if (framed !== src && !framed.isRecycled) framed.recycle()
            if (!src.isRecycled) src.recycle()
        }

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(SnapshotCapture.allowedResolutions(tier).contains(SnapshotResolution.HI_RES_2K))
            assertEquals(
                SnapshotResolution.HI_RES_2K,
                SnapshotCapture.clampResolutionForTier(SnapshotResolution.HI_RES_2K, tier),
            )
            assertEquals(
                2048 to 2048,
                SnapshotCapture.computeTargetDimensions(1280, 720, SnapshotResolution.HI_RES_2K, tier),
            )
        }
    }

    @Test
    fun stitch360PanoramaBitmapMatchesReferenceProjectionRecyclesFacesAndPreserves1024x512GpanoXmp() = runBlocking {
        val faceSize = 32
        val outWidth = DeviceTierDefaults.CONSTRAINED.panoramaOutputWidth
        val outHeight = DeviceTierDefaults.CONSTRAINED.panoramaOutputHeight
        assertEquals(1024, outWidth)
        assertEquals(512, outHeight)

        val faceColors = intArrayOf(
            Color.rgb(220, 40, 40),
            Color.rgb(40, 220, 40),
            Color.rgb(40, 40, 220),
            Color.rgb(220, 220, 40),
            Color.rgb(220, 40, 220),
            Color.rgb(40, 220, 220),
        )
        val faceBitmaps = Array(6) { idx ->
            createBitmap(faceSize, faceSize, Bitmap.Config.ARGB_8888).apply {
                eraseColor(faceColors[idx])
            }
        }
        val expectedRgbaFaces = List(6) { idx ->
            val c = faceColors[idx]
            val r = Color.red(c).toByte()
            val g = Color.green(c).toByte()
            val b = Color.blue(c).toByte()
            val a = Color.alpha(c).toByte()
            ByteArray(faceSize * faceSize * 4).apply {
                var dst = 0
                while (dst < size) {
                    this[dst++] = r
                    this[dst++] = g
                    this[dst++] = b
                    this[dst++] = a
                }
            }
        }

        val stitched = SnapshotCapture.stitch360PanoramaBitmap(
            faces = faceBitmaps,
            outWidth = outWidth,
            outHeight = outHeight,
        )
        assertNotNull(stitched)
        val bmp = stitched!!
        try {
            // Every input face bitmap must have been recycled.
            for (idx in faceBitmaps.indices) {
                assertTrue("Face bitmap $idx must be recycled during stitching", faceBitmaps[idx].isRecycled)
            }
            assertEquals(outWidth, bmp.width)
            assertEquals(outHeight, bmp.height)

            // Verify streamed output matches reference EquirectangularStitcher.stitch.
            val refRgba = EquirectangularStitcher.stitch(expectedRgbaFaces, faceSize, outWidth, outHeight)
            val expectedPixels = IntArray(outWidth * outHeight)
            var p = 0
            for (i in expectedPixels.indices) {
                val r = refRgba[p++].toInt() and 0xFF
                val g = refRgba[p++].toInt() and 0xFF
                val b = refRgba[p++].toInt() and 0xFF
                val a = refRgba[p++].toInt() and 0xFF
                expectedPixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            val actualPixels = IntArray(outWidth * outHeight)
            bmp.getPixels(actualPixels, 0, outWidth, 0, 0, outWidth, outHeight)
            assertArrayEquals(expectedPixels, actualPixels)

            // Verify GPano XMP carries exact 1024x512 dimensions on export.
            val jpegBytes = SnapshotCapture.renderSnapshotBytes(
                bitmap = bmp,
                format = SnapshotFormat.JPEG,
                resolution = SnapshotResolution.NATIVE,
                is360Panorama = true,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertNotNull(jpegBytes)
            val ascii = String(jpegBytes!!, Charsets.ISO_8859_1)
            assertTrue(ascii.contains("<GPano:FullPanoWidthPixels>1024</GPano:FullPanoWidthPixels>"))
            assertTrue(ascii.contains("<GPano:FullPanoHeightPixels>512</GPano:FullPanoHeightPixels>"))
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    @Test
    fun portraitPresetsAndCustomResolutionRespectDeviceTierBounds() {
        assertEquals(
            1080 to 1350,
            SnapshotCapture.computeTargetDimensions(1920, 1080, SnapshotResolution.PORTRAIT_4_5, DeviceTier.CONSTRAINED),
        )
        assertEquals(
            1080 to 1920,
            SnapshotCapture.computeTargetDimensions(1920, 1080, SnapshotResolution.VERTICAL_9_16, DeviceTier.CONSTRAINED),
        )
        assertTrue(SnapshotCapture.allowedResolutions(DeviceTier.CONSTRAINED).contains(SnapshotResolution.PORTRAIT_4_5))
        assertTrue(SnapshotCapture.allowedResolutions(DeviceTier.CONSTRAINED).contains(SnapshotResolution.VERTICAL_9_16))
        assertTrue(SnapshotCapture.allowedResolutions(DeviceTier.CONSTRAINED).contains(SnapshotResolution.CUSTOM))

        // Constrained tier clamps custom dimensions to [64, 1920]
        assertEquals(
            1920 to 1920,
            SnapshotCapture.computeTargetDimensions(
                srcWidth = 1280,
                srcHeight = 720,
                resolution = SnapshotResolution.CUSTOM,
                deviceTier = DeviceTier.CONSTRAINED,
                customSize = CustomSnapshotSize(width = 3840, height = 2400, lockAspectRatio = false),
            ),
        )
        assertEquals(
            64 to 64,
            SnapshotCapture.computeTargetDimensions(
                srcWidth = 1280,
                srcHeight = 720,
                resolution = SnapshotResolution.CUSTOM,
                deviceTier = DeviceTier.CONSTRAINED,
                customSize = CustomSnapshotSize(width = 0, height = -50, lockAspectRatio = false),
            ),
        )

        // Standard and High-End tiers allow up to 4096 px per axis
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertEquals(
                4096 to 2304,
                SnapshotCapture.computeTargetDimensions(
                    srcWidth = 1280,
                    srcHeight = 720,
                    resolution = SnapshotResolution.CUSTOM,
                    deviceTier = tier,
                    customSize = CustomSnapshotSize(width = 6000, height = 2304, lockAspectRatio = false),
                ),
            )
        }
    }

    @Test
    fun constrainCustomDimensionLocksAspectRatioSwapsOrientationAndScalesJ2k() {
        val initial = CustomSnapshotSize(width = 1440, height = 1800, lockAspectRatio = true)

        // Width edit with aspect lock keeps 4:5 ratio
        val resizedW = SnapshotCapture.constrainCustomDimension(
            current = initial,
            editedWidth = 800,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(800, resizedW.width)
        assertEquals(1000, resizedW.height)
        assertTrue(resizedW.lockAspectRatio)

        // Height edit with aspect lock keeps 4:5 ratio
        val resizedH = SnapshotCapture.constrainCustomDimension(
            current = initial,
            editedHeight = 2000,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1600, resizedH.width)
        assertEquals(2000, resizedH.height)

        // Constrained tier clamps locked edits to 1920 max
        val clampedConstrained = SnapshotCapture.constrainCustomDimension(
            current = initial,
            editedWidth = 2400,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(1920, clampedConstrained.width)
        assertEquals(1920, clampedConstrained.height)

        // Unlocked edit changes only the edited axis
        val unlocked = SnapshotCapture.constrainCustomDimension(
            current = initial.copy(lockAspectRatio = false),
            editedWidth = 1200,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1200, unlocked.width)
        assertEquals(1800, unlocked.height)
        assertFalse(unlocked.lockAspectRatio)

        // Swap orientation transposes width and height
        val swapped = SnapshotCapture.swapCustomOrientation(initial, DeviceTier.STANDARD)
        assertEquals(1800, swapped.width)
        assertEquals(1440, swapped.height)

        // Power-of-two J2K upload dimensions preserve orientation within 1024
        assertEquals(
            1024 to 1024,
            SnapshotCapture.computeJ2kUploadDimensions(
                srcWidth = 1920,
                srcHeight = 1080,
                resolution = SnapshotResolution.CUSTOM,
                deviceTier = DeviceTier.STANDARD,
                customSize = initial,
            ),
        )
        assertEquals(
            512 to 1024,
            SnapshotCapture.computeJ2kUploadDimensions(
                srcWidth = 1920,
                srcHeight = 1080,
                resolution = SnapshotResolution.VERTICAL_9_16,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compositePassthroughBitmapsCompositesInPlaceOnMutableOverlayAndFallsBackWhenImmutable() = runBlocking {
        val bg = createBitmap(80, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(20, 140, 220))
        }
        val mutableFg = createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
            for (y in 15..25) {
                for (x in 15..25) {
                    setPixel(x, y, Color.argb(255, 220, 30, 40))
                }
            }
            setPixel(10, 10, Color.argb(128, 0, 255, 0))
        }

        val inPlace = SnapshotCapture.capturePassthroughCompositeBitmapInternal(
            cameraBackgroundProvider = { bg },
            overlayProvider = { mutableFg },
        )
        assertNotNull(inPlace)
        val result = inPlace!!
        try {
            assertSame("Mutable ARGB_8888 overlay must be composited in place", mutableFg, result)
            assertTrue("Camera background must be recycled immediately", bg.isRecycled)
            assertFalse("Returned in-place overlay must remain unrecycled", result.isRecycled)

            val corner = result.getPixel(2, 2)
            assertEquals(255, Color.alpha(corner))
            assertEquals(20, Color.red(corner))
            assertEquals(140, Color.green(corner))
            assertEquals(220, Color.blue(corner))

            val center = result.getPixel(20, 20)
            assertEquals(255, Color.alpha(center))
            assertEquals(220, Color.red(center))
            assertEquals(30, Color.green(center))
            assertEquals(40, Color.blue(center))

            val edge = result.getPixel(10, 10)
            assertEquals(255, Color.alpha(edge))
            assertTrue("Expected green channel boost from translucent overlay", Color.green(edge) > 180)
            assertTrue("Expected blue channel retained from camera background", Color.blue(edge) > 80)
        } finally {
            if (!result.isRecycled) result.recycle()
        }

        // Immutable overlay must fall back to allocating a new output bitmap and recycle both inputs.
        val bg2 = createBitmap(80, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(15, 95, 185))
        }
        val tempMutable = createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
            setPixel(20, 20, Color.argb(255, 200, 40, 50))
        }
        val immutableFg = tempMutable.copy(Bitmap.Config.ARGB_8888, false)
        tempMutable.recycle()
        assertFalse(immutableFg.isMutable)

        val fallback = SnapshotCapture.capturePassthroughCompositeBitmapInternal(
            cameraBackgroundProvider = { bg2 },
            overlayProvider = { immutableFg },
        )
        assertNotNull(fallback)
        val fallbackBmp = fallback!!
        try {
            assertNotSame("Immutable overlay must allocate an output bitmap", immutableFg, fallbackBmp)
            assertTrue("Camera background must be recycled", bg2.isRecycled)
            assertTrue("Immutable overlay must be recycled after fallback copy", immutableFg.isRecycled)
            assertFalse(fallbackBmp.isRecycled)
            assertEquals(Color.rgb(15, 95, 185), fallbackBmp.getPixel(2, 2))
            assertEquals(Color.rgb(200, 40, 50), fallbackBmp.getPixel(20, 20))
        } finally {
            if (!fallbackBmp.isRecycled) fallbackBmp.recycle()
        }
    }

    @Test
    fun applyChromaKeyCutoutStripProcessingMatchesKeyChromaGreenPixelsPixelForPixel() {
        val config = ChromaKeyConfig(
            tolerance = 0.30f,
            softness = 0.14f,
            despillStrength = 0.85f,
        )
        // Test both multi-strip with partial tail (150 rows = 64 + 64 + 22) and single short strip (17 rows).
        for ((w, h) in listOf(23 to 150, 19 to 17)) {
            val srcPixels = IntArray(w * h) { idx ->
                val x = idx % w
                val y = idx / w
                when ((x + y * 3) % 7) {
                    0 -> Color.argb(255, 0, 220, 0)
                    1 -> Color.argb(255, 40, 195, 45)
                    2 -> Color.argb(255, 110, 165, 105)
                    3 -> Color.argb(255, 220, 180, 150)
                    4 -> Color.argb(255, 128, 128, 128)
                    5 -> Color.argb(0, 0, 255, 0)
                    else -> Color.argb(200, (x * 11) and 0xFF, (y * 7) and 0xFF, ((x + y) * 5) and 0xFF)
                }
            }
            val srcBmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
            srcBmp.setPixels(srcPixels, 0, w, 0, 0, w, h)
            val expected = SnapshotCapture.keyChromaGreenPixels(srcPixels, config)
            val cutout = SnapshotCapture.applyChromaKeyCutout(srcBmp, config)
            try {
                assertEquals(w, cutout.width)
                assertEquals(h, cutout.height)
                assertTrue(cutout.hasAlpha())
                val actual = IntArray(w * h)
                cutout.getPixels(actual, 0, w, 0, 0, w, h)
                assertArrayEquals("Strip cutout (${w}x$h) must match keyChromaGreenPixels pixel-for-pixel", expected, actual)
            } finally {
                if (cutout !== srcBmp && !cutout.isRecycled) cutout.recycle()
                if (!srcBmp.isRecycled) srcBmp.recycle()
            }
        }
    }

    @Test
    fun scaleBitmapToMaxLongEdgeDownscalesOversizedAndPreservesInBoundsBitmaps() {
        val small = createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val unchanged = SnapshotCapture.scaleBitmapToMaxLongEdge(small, maxLongEdgePx = 1280)
        try {
            assertSame(small, unchanged)
            assertFalse(small.isRecycled)
        } finally {
            if (!small.isRecycled) small.recycle()
        }

        val large = createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
        val scaled = SnapshotCapture.scaleBitmapToMaxLongEdge(large, maxLongEdgePx = 1280)
        try {
            assertNotSame(large, scaled)
            assertTrue("Oversized source bitmap must be recycled", large.isRecycled)
            assertEquals(1280, scaled.width)
            assertEquals(640, scaled.height)
        } finally {
            if (!scaled.isRecycled) scaled.recycle()
        }
    }

    @Test
    fun computeBoundedCaptureDimensionsRespectsConstrainedCapAndLeavesUncappedNative() {
        assertEquals(
            864 to 1920,
            SnapshotCapture.computeBoundedCaptureDimensions(
                srcW = 1080,
                srcH = 2400,
                maxLongEdgePx = SnapshotCapture.MAX_CUSTOM_DIMENSION_CONSTRAINED_PX,
            ),
        )
        assertEquals(
            886 to 1920,
            SnapshotCapture.computeBoundedCaptureDimensions(
                srcW = 1440,
                srcH = 3120,
                maxLongEdgePx = SnapshotCapture.MAX_CUSTOM_DIMENSION_CONSTRAINED_PX,
            ),
        )
        assertEquals(
            1440 to 3120,
            SnapshotCapture.computeBoundedCaptureDimensions(
                srcW = 1440,
                srcH = 3120,
                maxLongEdgePx = 0,
            ),
        )
    }
}
