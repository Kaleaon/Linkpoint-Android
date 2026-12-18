package app.linkpoint.viewer

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.SnapshotCapture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BoundedBitmapDecoderTest {

    private fun createJpegBytes(
        width: Int,
        height: Int,
        color: Int = Color.rgb(48, 128, 200),
    ): ByteArray {
        val bmp = createBitmap(width, height)
        try {
            bmp.eraseColor(color)
            val out = ByteArrayOutputStream()
            assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 90, out))
            return out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun computeInSampleSizeReturnsPowerOfTwoForStrictBoundsAndPreservedMinResolution() {
        // Non-positive inputs fall back to 1
        assertEquals(1, BoundedBitmapDecoder.computeInSampleSize(0, 100, 180))
        assertEquals(1, BoundedBitmapDecoder.computeInSampleSize(100, -1, 180))
        assertEquals(1, BoundedBitmapDecoder.computeInSampleSize(100, 100, 0))

        // Already within bounds -> 1
        assertEquals(1, BoundedBitmapDecoder.computeInSampleSize(180, 120, 180))
        assertEquals(1, BoundedBitmapDecoder.computeInSampleSize(100, 100, 200))

        // Strict bound mode (default): both decoded edges <= maxWidthPx / maxHeightPx
        // 1280x720 -> /2=640x360, /4=320x180, /8=160x90 <= 180
        assertEquals(8, BoundedBitmapDecoder.computeInSampleSize(1280, 720, 180))
        // 1280x720 -> /4=320x180 <= 540 (180dp @ 3x)
        assertEquals(4, BoundedBitmapDecoder.computeInSampleSize(1280, 720, 540))
        // 1024x512 -> /8=128x64 <= 200
        assertEquals(8, BoundedBitmapDecoder.computeInSampleSize(1024, 512, 200))

        // Preserve-minimum-resolution mode (for downstream resizers like OutfitLookbookStore & J2C)
        // 1280x720 targeting 512 -> 1280/2=640 >= 512, 1280/4=320 < 512 => sampleSize = 2
        assertEquals(
            2,
            BoundedBitmapDecoder.computeInSampleSize(
                srcWidth = 1280,
                srcHeight = 720,
                maxWidthPx = 512,
                maxHeightPx = 512,
                preserveMinimumResolution = true,
            ),
        )
        // 2048x2048 targeting 512 -> 2048/4=512 >= 512 => sampleSize = 4
        assertEquals(
            4,
            BoundedBitmapDecoder.computeInSampleSize(
                srcWidth = 2048,
                srcHeight = 2048,
                maxWidthPx = 512,
                maxHeightPx = 512,
                preserveMinimumResolution = true,
            ),
        )
        // 1024x512 targeting 256x320 -> 1024/4=256 >= 256 => sampleSize = 4
        assertEquals(
            4,
            BoundedBitmapDecoder.computeInSampleSize(
                srcWidth = 1024,
                srcHeight = 512,
                maxWidthPx = OutfitLookbookStore.MAX_THUMB_WIDTH,
                maxHeightPx = OutfitLookbookStore.MAX_THUMB_HEIGHT,
                preserveMinimumResolution = true,
            ),
        )
    }

    @Test
    fun decodeByteArraySubsamplesLargeJpegWithinTargetBoundsAndHandlesInvalidInputs() {
        val jpegBytes = createJpegBytes(width = 1024, height = 512)

        val preview = BoundedBitmapDecoder.decodeByteArray(bytes = jpegBytes, maxEdgePx = 180)
        assertNotNull(preview)
        try {
            assertTrue("Decoded width ${preview!!.width} must be <= 180", preview.width <= 180)
            assertTrue("Decoded height ${preview.height} must be <= 180", preview.height <= 180)
            assertEquals(128, preview.width)
            assertEquals(64, preview.height)
        } finally {
            preview?.recycle()
        }

        val outfitCandidate = BoundedBitmapDecoder.decodeByteArray(
            bytes = jpegBytes,
            maxWidthPx = OutfitLookbookStore.MAX_THUMB_WIDTH,
            maxHeightPx = OutfitLookbookStore.MAX_THUMB_HEIGHT,
            preserveMinimumResolution = true,
        )
        assertNotNull(outfitCandidate)
        try {
            assertEquals(256, outfitCandidate!!.width)
            assertEquals(128, outfitCandidate.height)
        } finally {
            outfitCandidate?.recycle()
        }

        assertNull(BoundedBitmapDecoder.decodeByteArray(ByteArray(0), maxEdgePx = 180))
        assertNull(BoundedBitmapDecoder.decodeByteArray(byteArrayOf(1, 2, 3, 4), maxEdgePx = 180))
        assertNull(BoundedBitmapDecoder.decodeByteArray(jpegBytes, maxEdgePx = 0))
    }

    @Test
    fun decodeFileSubsamplesLargeJpegDirectlyFromDiskAndHandlesMissingOrCorruptFiles() {
        val jpegBytes = createJpegBytes(width = 1024, height = 512)
        val tempFile = File.createTempFile("linkpoint_bounded_decode_", ".jpg")
        val corruptFile = File.createTempFile("linkpoint_bounded_corrupt_", ".jpg")
        val missingFile = File(tempFile.parentFile, "does_not_exist_${System.nanoTime()}.jpg")
        try {
            tempFile.writeBytes(jpegBytes)
            corruptFile.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))

            val decoded = BoundedBitmapDecoder.decodeFile(file = tempFile, maxEdgePx = 200)
            assertNotNull(decoded)
            try {
                assertTrue("Decoded width ${decoded!!.width} must be <= 200", decoded.width <= 200)
                assertTrue("Decoded height ${decoded.height} must be <= 200", decoded.height <= 200)
                assertEquals(128, decoded.width)
                assertEquals(64, decoded.height)
            } finally {
                decoded?.recycle()
            }

            assertNull(BoundedBitmapDecoder.decodeFile(missingFile, maxEdgePx = 200))
            assertNull(BoundedBitmapDecoder.decodeFile(corruptFile, maxEdgePx = 200))
        } finally {
            val _ = tempFile.delete()
            val _ = corruptFile.delete()
        }
    }

    @Test
    fun encodeJpegBytesToJ2cAndCaptureOutfitCandidateBitmapUseBoundedDecoding() = runBlocking {
        val jpegBytes = createJpegBytes(width = 1024, height = 512)

        val j2kPayload = SnapshotCapture.encodeJpegBytesToJ2c(jpegBytes, maxDimension = 256)
        assertNotNull("encodeJpegBytesToJ2c should encode subsampled JPEG to J2C", j2kPayload)
        assertTrue(j2kPayload!!.bytes.isNotEmpty())
        assertTrue("J2C width ${j2kPayload.width} must be <= 256", j2kPayload.width <= 256)
        assertTrue("J2C height ${j2kPayload.height} must be <= 256", j2kPayload.height <= 256)

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.lastCapturedSnapshot.value = CapturedSnapshot(
            jpegBytes = jpegBytes,
            thumbnailDataUri = "",
            width = 1024,
            height = 512,
            sourceLabel = "Test Snapshot",
        )
        try {
            val thumb = host.captureOutfitCandidateBitmap()
            assertNotNull("captureOutfitCandidateBitmap should produce a bounded outfit thumbnail", thumb)
            try {
                assertTrue(thumb!!.width <= OutfitLookbookStore.MAX_THUMB_WIDTH)
                assertTrue(thumb.height <= OutfitLookbookStore.MAX_THUMB_HEIGHT)
                assertEquals(256, thumb.width)
                assertEquals(128, thumb.height)
            } finally {
                thumb?.recycle()
            }
        } finally {
            host.lastCapturedSnapshot.value = null
        }
    }
}
