package app.linkpoint.viewer.ui.poser

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Rect
import android.media.Image
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.core.impl.TagBundle
import androidx.camera.core.impl.utils.ExifData
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceHeadEulerDeg
import app.linkpoint.viewer.TestLinkpointApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FaceCaptureBridgeTest {

    private class FakeFacePhotoProvider : ContentProvider() {
        var openFileBehavior: (Uri, Int) -> ParcelFileDescriptor? = { _, _ -> null }
        var openCalls: Int = 0
            private set

        override fun onCreate(): Boolean = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            openCalls += 1
            return openFileBehavior(uri, openCalls)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = "image/jpeg"

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private class FakeImageProxy(
        private val widthPx: Int,
        private val heightPx: Int,
        private val rotationDeg: Int,
    ) : ImageProxy {
        var closed: Boolean = false
            private set

        private val info = object : ImageInfo {
            override fun getTagBundle(): TagBundle = TagBundle.emptyBundle()

            override fun getTimestamp(): Long = 0L

            override fun getRotationDegrees(): Int = rotationDeg

            override fun populateExifData(exifBuilder: ExifData.Builder) = Unit
        }

        override fun close() {
            closed = true
        }

        override fun getCropRect(): Rect = Rect(0, 0, widthPx, heightPx)

        override fun setCropRect(rect: Rect?) = Unit

        override fun getFormat(): Int = ImageFormat.YUV_420_888

        override fun getHeight(): Int = heightPx

        override fun getWidth(): Int = widthPx

        override fun getPlanes(): Array<ImageProxy.PlaneProxy> = emptyArray()

        override fun getImageInfo(): ImageInfo = info

        @androidx.camera.core.ExperimentalGetImage
        override fun getImage(): Image? = null
    }

    @Before
    fun setUp() {
        FaceCaptureBridge.resetVideoTimestampForTest()
    }

    private fun setupFakeProvider(authority: String): Triple<TestLinkpointApp, FakeFacePhotoProvider, Uri> {
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeFacePhotoProvider::class.java)
            .create(info)
            .get()
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val uri = "content://$authority/photo/1".toUri()
        return Triple(app, provider, uri)
    }

    private fun writeJpeg(width: Int, height: Int): File {
        val file = File.createTempFile("linkpoint_face_photo_", ".jpg")
        val bmp = createBitmap(width, height)
        try {
            bmp.eraseColor(Color.rgb(180, 120, 95))
            file.outputStream().use { out ->
                assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 85, out))
            }
        } finally {
            bmp.recycle()
        }
        return file
    }

    @Test
    fun detectFaceFromUriBoundsLargePhotoAndRecyclesBitmapOnSuccess() = runBlocking {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.face.bounded")
        val largePhoto = writeJpeg(width = 2048, height = 1536)
        try {
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(largePhoto, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            var capturedBitmap: Bitmap? = null
            var wasRecycledDuringDetect = true
            val expectedFrame = FaceCaptureFrame(
                blendshapes = mapOf("jawOpen" to 0.42f),
                headEulerDeg = FaceHeadEulerDeg.ZERO,
            )

            val result = FaceCaptureBridge.detectFaceFromUriInternal(
                context = app,
                uri = uri,
                detectBitmap = { bitmap ->
                    capturedBitmap = bitmap
                    wasRecycledDuringDetect = bitmap.isRecycled
                    expectedFrame
                },
            )

            assertTrue(result.isSuccess)
            assertEquals(expectedFrame, result.getOrNull())
            val bitmap = assertNotNullAndReturn(capturedBitmap)
            assertTrue(
                "Decoded photo width (${bitmap.width}) must be <= ${FaceCaptureBridge.MAX_PHOTO_FACE_EDGE_PX}",
                bitmap.width <= FaceCaptureBridge.MAX_PHOTO_FACE_EDGE_PX,
            )
            assertTrue(
                "Decoded photo height (${bitmap.height}) must be <= ${FaceCaptureBridge.MAX_PHOTO_FACE_EDGE_PX}",
                bitmap.height <= FaceCaptureBridge.MAX_PHOTO_FACE_EDGE_PX,
            )
            assertEquals(Bitmap.Config.ARGB_8888, bitmap.config)
            assertFalse("Bitmap must stay alive during detection", wasRecycledDuringDetect)
            assertTrue("Bitmap must be recycled after detection succeeds", bitmap.isRecycled)
        } finally {
            val _ = largePhoto.delete()
        }
    }

    @Test
    fun detectFaceFromUriRecyclesBitmapOnDetectionFailure() = runBlocking {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.face.failure")
        val photo = writeJpeg(width = 512, height = 512)
        try {
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(photo, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            var capturedBitmap: Bitmap? = null

            val result = FaceCaptureBridge.detectFaceFromUriInternal(
                context = app,
                uri = uri,
                detectBitmap = { bitmap ->
                    capturedBitmap = bitmap
                    throw IllegalStateException("MediaPipe failure")
                },
            )

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalStateException)
            val bitmap = assertNotNullAndReturn(capturedBitmap)
            assertTrue("Bitmap must be recycled after detection fails", bitmap.isRecycled)
        } finally {
            val _ = photo.delete()
        }
    }

    @Test
    fun detectFaceFromUriRecyclesDistinctDecodedAndCopiedBitmapsAndHandlesNullCopy() = runBlocking {
        val (app, _, uri) = setupFakeProvider("app.linkpoint.test.face.copy")

        // Distinct RGB_565 decoded bitmap + ARGB_8888 copy are both recycled after detection
        val rgb565Decoded = createBitmap(256, 256, Bitmap.Config.RGB_565)
        var copiedArgb: Bitmap? = null
        val successResult = FaceCaptureBridge.detectFaceFromUriInternal(
            context = app,
            uri = uri,
            decodeBitmap = { rgb565Decoded },
            detectBitmap = { bitmap ->
                copiedArgb = bitmap
                null
            },
        )
        assertTrue(successResult.isSuccess)
        assertNull(successResult.getOrNull())
        val argbBitmap = assertNotNullAndReturn(copiedArgb)
        assertEquals(Bitmap.Config.ARGB_8888, argbBitmap.config)
        assertTrue("Copied ARGB_8888 bitmap must be recycled", argbBitmap.isRecycled)
        assertTrue("Original RGB_565 bitmap must be recycled", rgb565Decoded.isRecycled)

        // Null copy result still recycles decoded bitmap and returns failure
        val nullCopyDecoded = createBitmap(128, 128, Bitmap.Config.RGB_565)
        val nullCopyResult = FaceCaptureBridge.detectFaceFromUriInternal(
            context = app,
            uri = uri,
            decodeBitmap = { nullCopyDecoded },
            copyToArgb8888 = { null },
            detectBitmap = { error("detectBitmap should not run when ARGB copy fails") },
        )
        assertTrue(nullCopyResult.isFailure)
        assertTrue("Decoded bitmap must be recycled when copy returns null", nullCopyDecoded.isRecycled)
    }

    @Test
    fun detectFaceFromUriReturnsFailureCleanlyWhenDecodeFails() = runBlocking {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.face.decodefail")
        val corruptFile = File.createTempFile("linkpoint_face_corrupt_", ".jpg")
        try {
            corruptFile.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(corruptFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val corruptResult = FaceCaptureBridge.detectFaceFromUri(app, uri)
            assertTrue(corruptResult.isFailure)
            assertTrue(corruptResult.exceptionOrNull() is IllegalArgumentException)

            provider.openFileBehavior = { _, _ -> throw FileNotFoundException("Missing") }
            val missingResult = FaceCaptureBridge.detectFaceFromUri(app, uri)
            assertTrue(missingResult.isFailure)
            assertTrue(missingResult.exceptionOrNull() is IllegalArgumentException)
        } finally {
            val _ = corruptFile.delete()
        }
    }

    @Test
    fun processImageProxyPassesRotationDirectlyRecyclesBitmapAndClosesProxy() {
        val frameBitmap = createBitmap(640, 480)
        val proxy = FakeImageProxy(widthPx = 640, heightPx = 480, rotationDeg = 90)
        val expectedFrame = FaceCaptureFrame(
            blendshapes = mapOf("mouthSmileLeft" to 0.75f),
            headEulerDeg = FaceHeadEulerDeg.ZERO,
        )
        var receivedBitmap: Bitmap? = null
        var receivedRotation = -1
        var receivedTimestamp = -1L
        var emittedFrame: FaceCaptureFrame? = null
        var emittedError: Throwable? = null

        FaceCaptureBridge.processImageProxyInternal(
            imageProxy = proxy,
            onFrame = { emittedFrame = it },
            onError = { emittedError = it },
            timestampProvider = { 1234L },
            bitmapProvider = { frameBitmap },
            detectForVideo = { bitmap, rotationDegrees, timestampMs ->
                receivedBitmap = bitmap
                receivedRotation = rotationDegrees
                receivedTimestamp = timestampMs
                assertFalse("Bitmap must not be recycled before detectForVideo finishes", bitmap.isRecycled)
                expectedFrame
            },
        )

        assertNull(emittedError)
        assertEquals(expectedFrame, emittedFrame)
        assertSame("No duplicate rotated bitmap should be allocated", frameBitmap, receivedBitmap)
        assertEquals(90, receivedRotation)
        assertEquals(1234L, receivedTimestamp)
        assertTrue("Frame bitmap must be recycled after detectForVideo", frameBitmap.isRecycled)
        assertTrue("ImageProxy must be closed after processing", proxy.closed)
    }

    @Test
    fun processImageProxyRecyclesBitmapAndClosesProxyOnDetectionError() {
        val frameBitmap = createBitmap(640, 480)
        val proxy = FakeImageProxy(widthPx = 640, heightPx = 480, rotationDeg = 270)
        var emittedFrame: FaceCaptureFrame? = null
        var emittedError: Throwable? = null

        FaceCaptureBridge.processImageProxyInternal(
            imageProxy = proxy,
            onFrame = { emittedFrame = it },
            onError = { emittedError = it },
            timestampProvider = { 2000L },
            bitmapProvider = { frameBitmap },
            detectForVideo = { _, _, _ ->
                throw RuntimeException("Video frame failed")
            },
        )

        assertNull(emittedFrame)
        assertTrue(emittedError is RuntimeException)
        assertTrue("Frame bitmap must be recycled on error", frameBitmap.isRecycled)
        assertTrue("ImageProxy must be closed on error", proxy.closed)
    }

    @Test
    fun nextVideoTimestampMsIsStrictlyMonotonicForDuplicateAndRegressingClocks() {
        val t1 = FaceCaptureBridge.nextVideoTimestampMs(nowMs = 100L)
        val t2 = FaceCaptureBridge.nextVideoTimestampMs(nowMs = 100L)
        val t3 = FaceCaptureBridge.nextVideoTimestampMs(nowMs = 50L)
        val t4 = FaceCaptureBridge.nextVideoTimestampMs(nowMs = 250L)
        val t5 = FaceCaptureBridge.nextVideoTimestampMs(nowMs = -10L)

        assertEquals(100L, t1)
        assertEquals(101L, t2)
        assertEquals(102L, t3)
        assertEquals(250L, t4)
        assertEquals(251L, t5)
    }

    @Test
    fun createLiveCaptureImageAnalysisCapsResolutionTo640x480AndKeepsYuv420() {
        val analysis = createLiveCaptureImageAnalysis()
        val selector = analysis.resolutionSelector
        assertNotNull("ImageAnalysis must configure a ResolutionSelector", selector)
        val strategy = selector?.resolutionStrategy
        assertNotNull("ResolutionSelector must configure a ResolutionStrategy", strategy)
        assertEquals(Size(640, 480), strategy?.boundSize)
        assertEquals(
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
            strategy?.fallbackRule,
        )
        assertEquals(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST, analysis.backpressureStrategy)
        assertEquals(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888, analysis.outputImageFormat)
    }

    private fun <T : Any> assertNotNullAndReturn(value: T?): T {
        assertNotNull(value)
        return requireNotNull(value)
    }
}
