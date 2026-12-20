package app.linkpoint.viewer.ui.poser

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.media.Image
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import com.google.mediapipe.framework.image.BitmapExtractor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.lang.reflect.Proxy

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
        private val bitmapProvider: () -> Bitmap,
        private val rotationDegrees: Int,
        private val widthPx: Int = 128,
        private val heightPx: Int = 96,
    ) : ImageProxy {
        var closed: Boolean = false
            private set

        private val info: ImageInfo = Proxy.newProxyInstance(
            ImageInfo::class.java.classLoader,
            arrayOf(ImageInfo::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getRotationDegrees" -> this@FakeImageProxy.rotationDegrees
                "getTimestamp" -> 0L
                "getSensorToBufferTransformMatrix" -> Matrix()
                else -> null
            }
        } as ImageInfo

        override fun toBitmap(): Bitmap = bitmapProvider()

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

        @ExperimentalGetImage
        override fun getImage(): Image? = null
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

    private fun writeJpegWithExifOrientation(
        orientation: Int,
        width: Int = 128,
        height: Int = 96,
    ): File {
        val file = File.createTempFile("linkpoint_face_exif_", ".jpg")
        val bmp = createBitmap(width, height)
        try {
            bmp.eraseColor(Color.rgb(90, 140, 210))
            file.outputStream().use { out ->
                assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 90, out))
            }
        } finally {
            bmp.recycle()
        }
        val exif = ExifInterface(file.absolutePath)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        exif.saveAttributes()
        return file
    }

    @Test
    fun rotateIfNeededReturnsSameInstanceWithoutRecyclingWhenRotationIsZero() {
        val source = createBitmap(120, 80)
        try {
            val zeroResult = FaceCaptureBridge.rotateIfNeeded(source, 0)
            assertSame(source, zeroResult)
            assertFalse(source.isRecycled)

            val fullTurnResult = FaceCaptureBridge.rotateIfNeeded(source, 360)
            assertSame(source, fullTurnResult)
            assertFalse(source.isRecycled)
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    @Test
    fun rotateIfNeededRotatesDimensionsPixelsAndRecyclesSourceBitmap() {
        // 90 degrees clockwise: landscape 4x2 -> portrait 2x4, (0, 0) moves to (1, 0)
        val src90 = createBitmap(4, 2)
        src90.eraseColor(Color.BLACK)
        src90.setPixel(0, 0, Color.RED)
        val rot90 = FaceCaptureBridge.rotateIfNeeded(src90, 90)
        try {
            assertNotSame(src90, rot90)
            assertTrue("Source bitmap must be recycled after rotation", src90.isRecycled)
            assertFalse("Rotated bitmap must remain live", rot90.isRecycled)
            assertEquals(2, rot90.width)
            assertEquals(4, rot90.height)
            assertEquals(Color.RED, rot90.getPixel(1, 0))
        } finally {
            if (!rot90.isRecycled) rot90.recycle()
        }

        // 180 degrees: 4x2 -> 4x2, (0, 0) moves to (3, 1)
        val src180 = createBitmap(4, 2)
        src180.eraseColor(Color.BLACK)
        src180.setPixel(0, 0, Color.GREEN)
        val rot180 = FaceCaptureBridge.rotateIfNeeded(src180, 180)
        try {
            assertNotSame(src180, rot180)
            assertTrue(src180.isRecycled)
            assertFalse(rot180.isRecycled)
            assertEquals(4, rot180.width)
            assertEquals(2, rot180.height)
            assertEquals(Color.GREEN, rot180.getPixel(3, 1))
        } finally {
            if (!rot180.isRecycled) rot180.recycle()
        }

        // 270 degrees clockwise: 4x2 -> 2x4, (0, 0) moves to (0, 3)
        val src270 = createBitmap(4, 2)
        src270.eraseColor(Color.BLACK)
        src270.setPixel(0, 0, Color.BLUE)
        val rot270 = FaceCaptureBridge.rotateIfNeeded(src270, 270)
        try {
            assertNotSame(src270, rot270)
            assertTrue(src270.isRecycled)
            assertFalse(rot270.isRecycled)
            assertEquals(2, rot270.width)
            assertEquals(4, rot270.height)
            assertEquals(Color.BLUE, rot270.getPixel(0, 3))
        } finally {
            if (!rot270.isRecycled) rot270.recycle()
        }
    }

    @Test
    fun decodePhotoBitmapDownsamplesHighResPhotoAndAppliesExifRotation() {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.face.exif")
        val cases = listOf(
            Triple(ExifInterface.ORIENTATION_NORMAL, true, 1024),
            Triple(ExifInterface.ORIENTATION_ROTATE_90, false, 1024),
            Triple(ExifInterface.ORIENTATION_ROTATE_180, true, 1024),
            Triple(ExifInterface.ORIENTATION_ROTATE_270, false, 1024),
        )
        for ((orientation, expectLandscape, maxEdge) in cases) {
            val file = writeJpegWithExifOrientation(
                orientation = orientation,
                width = 2400,
                height = 1600,
            )
            try {
                provider.openFileBehavior = { _, _ ->
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                }
                val bitmap = FaceCaptureBridge.decodePhotoBitmap(app.contentResolver, uri)
                assertNotNull("Expected decoded bitmap for orientation $orientation", bitmap)
                val decoded = bitmap!!
                try {
                    assertFalse(decoded.isRecycled)
                    assertEquals(Bitmap.Config.ARGB_8888, decoded.config)
                    assertTrue(
                        "Width ${decoded.width} must be <= $maxEdge",
                        decoded.width <= maxEdge,
                    )
                    assertTrue(
                        "Height ${decoded.height} must be <= $maxEdge",
                        decoded.height <= maxEdge,
                    )
                    if (expectLandscape) {
                        assertTrue(
                            "Expected landscape for orientation $orientation, got ${decoded.width}x${decoded.height}",
                            decoded.width > decoded.height,
                        )
                    } else {
                        assertTrue(
                            "Expected portrait for orientation $orientation, got ${decoded.width}x${decoded.height}",
                            decoded.height > decoded.width,
                        )
                    }
                } finally {
                    if (!decoded.isRecycled) decoded.recycle()
                }
            } finally {
                val _ = file.delete()
            }
        }
    }

    @Test
    fun processImageProxyRecyclesRawBitmapOnRotationAndPreservesActiveAsyncBitmap() {
        val rawBitmap = createBitmap(128, 96)
        val proxy = FakeImageProxy(bitmapProvider = { rawBitmap }, rotationDegrees = 90)
        var capturedBitmap: Bitmap? = null
        var capturedError: Throwable? = null

        FaceCaptureBridge.processImageProxy(
            imageProxy = proxy,
            onError = { capturedError = it },
            detectAsync = { mpImage, _ ->
                capturedBitmap = BitmapExtractor.extract(mpImage)
            },
        )

        assertNull(capturedError)
        assertTrue("ImageProxy must always be closed", proxy.closed)
        assertTrue("rawBitmap must be recycled after rotation", rawBitmap.isRecycled)
        val rotated = capturedBitmap
        assertNotNull(rotated)
        assertNotSame(rawBitmap, rotated)
        assertEquals(96, rotated!!.width)
        assertEquals(128, rotated.height)
        assertFalse(
            "Rotated bitmap handed to detectAsync must not be recycled immediately",
            rotated.isRecycled,
        )
        rotated.recycle()
    }

    @Test
    fun processImageProxyKeepsUnrotatedBitmapAliveWhenDetectAsyncSucceeds() {
        val rawBitmap = createBitmap(128, 96)
        val proxy = FakeImageProxy(bitmapProvider = { rawBitmap }, rotationDegrees = 0)
        var capturedBitmap: Bitmap? = null
        var capturedError: Throwable? = null

        FaceCaptureBridge.processImageProxy(
            imageProxy = proxy,
            onError = { capturedError = it },
            detectAsync = { mpImage, _ ->
                capturedBitmap = BitmapExtractor.extract(mpImage)
            },
        )

        assertNull(capturedError)
        assertTrue(proxy.closed)
        assertSame(rawBitmap, capturedBitmap)
        assertFalse(
            "Unrotated bitmap handed to detectAsync must not be recycled immediately",
            rawBitmap.isRecycled,
        )
        rawBitmap.recycle()
    }

    @Test
    fun processImageProxyRecyclesRotatedBitmapWhenDetectAsyncThrows() {
        val rawBitmap = createBitmap(128, 96)
        val proxy = FakeImageProxy(bitmapProvider = { rawBitmap }, rotationDegrees = 90)
        var capturedBitmap: Bitmap? = null
        var capturedError: Throwable? = null
        val failure = IllegalStateException("MediaPipe detectAsync failed")

        FaceCaptureBridge.processImageProxy(
            imageProxy = proxy,
            onError = { capturedError = it },
            detectAsync = { mpImage, _ ->
                capturedBitmap = BitmapExtractor.extract(mpImage)
                throw failure
            },
        )

        assertSame(failure, capturedError)
        assertTrue(proxy.closed)
        assertTrue("rawBitmap must be recycled", rawBitmap.isRecycled)
        assertNotNull(capturedBitmap)
        assertTrue(
            "Rotated bitmap must be recycled when detectAsync throws",
            capturedBitmap!!.isRecycled,
        )
    }

    @Test
    fun processImageProxyRecyclesUnrotatedBitmapWhenDetectAsyncThrows() {
        val rawBitmap = createBitmap(128, 96)
        val proxy = FakeImageProxy(bitmapProvider = { rawBitmap }, rotationDegrees = 0)
        var capturedError: Throwable? = null
        val failure = IllegalStateException("MediaPipe detectAsync failed")

        FaceCaptureBridge.processImageProxy(
            imageProxy = proxy,
            onError = { capturedError = it },
            detectAsync = { _, _ -> throw failure },
        )

        assertSame(failure, capturedError)
        assertTrue(proxy.closed)
        assertTrue(
            "Unrotated bitmap must be recycled when detectAsync throws",
            rawBitmap.isRecycled,
        )
    }

    @Test
    fun processImageProxyClosesImageProxyWhenToBitmapThrows() {
        val failure = IllegalStateException("toBitmap failed")
        val proxy = FakeImageProxy(bitmapProvider = { throw failure }, rotationDegrees = 90)
        var capturedError: Throwable? = null

        FaceCaptureBridge.processImageProxy(
            imageProxy = proxy,
            onError = { capturedError = it },
            detectAsync = { _, _ -> },
        )

        assertSame(failure, capturedError)
        assertTrue(proxy.closed)
    }

    @Test
    fun detectFaceFromUriReturnsFailureCleanlyWhenBoundedDecodeFails() = runBlocking {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.face.failure")
        val corruptFile = File.createTempFile("linkpoint_face_corrupt_", ".jpg")
        val validFile = writeJpegWithExifOrientation(ExifInterface.ORIENTATION_ROTATE_90)
        try {
            corruptFile.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))

            // Corrupt stream -> zero-dimension bounds -> Result.failure(IOException)
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(corruptFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val corruptResult = FaceCaptureBridge.detectFaceFromUri(app, uri)
            assertTrue("Corrupt image URI must return Result.failure", corruptResult.isFailure)
            assertTrue(corruptResult.exceptionOrNull() is IOException)
            assertNull(corruptResult.exceptionOrNull()?.message)

            // SecurityException -> Result.failure(IOException)
            provider.openFileBehavior = { _, _ ->
                throw SecurityException("Permission revoked")
            }
            val deniedResult = FaceCaptureBridge.detectFaceFromUri(app, uri)
            assertTrue("SecurityException URI must return Result.failure", deniedResult.isFailure)
            assertTrue(deniedResult.exceptionOrNull() is IOException)

            // Second open rejected -> Result.failure(IOException)
            val firstCall = provider.openCalls + 1
            provider.openFileBehavior = { _, callCount ->
                if (callCount == firstCall) {
                    ParcelFileDescriptor.open(validFile, ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    throw FileNotFoundException("Provider rejected second open")
                }
            }
            val secondOpenResult = FaceCaptureBridge.detectFaceFromUri(app, uri)
            assertTrue("Second-open failure must return Result.failure", secondOpenResult.isFailure)
            assertTrue(secondOpenResult.exceptionOrNull() is IOException)
        } finally {
            val _ = corruptFile.delete()
            val _ = validFile.delete()
        }
    }
}
