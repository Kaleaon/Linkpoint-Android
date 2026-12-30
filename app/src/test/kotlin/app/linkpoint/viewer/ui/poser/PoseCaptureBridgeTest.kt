package app.linkpoint.viewer.ui.poser

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Rect
import android.media.ExifInterface
import android.media.Image
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.core.impl.TagBundle
import androidx.camera.core.impl.utils.ExifData
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.PoseLandmarkRetargeter
import app.linkpoint.viewer.TestLinkpointApp
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.components.containers.Landmark
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Optional

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PoseCaptureBridgeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakePosePhotoProvider : ContentProvider() {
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
        private val widthPx: Int = 640,
        private val heightPx: Int = 480,
        private val rotationDeg: Int = 0,
        private val bitmapProvider: () -> Bitmap = { createBitmap(widthPx, heightPx) },
    ) : ImageProxy {
        var closed: Boolean = false
            private set

        private val info = object : ImageInfo {
            override fun getTagBundle(): TagBundle = TagBundle.emptyBundle()

            override fun getTimestamp(): Long = 0L

            override fun getRotationDegrees(): Int = rotationDeg

            override fun populateExifData(exifBuilder: ExifData.Builder) = Unit
        }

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

    private class FakeYuv420ImageProxy(
        private val widthPx: Int,
        private val heightPx: Int,
        private val rotationDeg: Int = 0,
        yValue: Int = 128,
        uValue: Int = 128,
        vValue: Int = 128,
    ) : ImageProxy {
        var closed: Boolean = false
            private set
        var toBitmapCalls: Int = 0
            private set

        private val yBytes = ByteBuffer.wrap(ByteArray(widthPx * heightPx) { yValue.toByte() })
        private val uvWidth = (widthPx + 1) / 2
        private val uvHeight = (heightPx + 1) / 2
        private val uBytes = ByteBuffer.wrap(ByteArray(uvWidth * uvHeight) { uValue.toByte() })
        private val vBytes = ByteBuffer.wrap(ByteArray(uvWidth * uvHeight) { vValue.toByte() })

        private val planeProxies: Array<ImageProxy.PlaneProxy> = arrayOf(
            plane(yBytes, rowStride = widthPx, pixelStride = 1),
            plane(uBytes, rowStride = uvWidth, pixelStride = 1),
            plane(vBytes, rowStride = uvWidth, pixelStride = 1),
        )

        private val info = object : ImageInfo {
            override fun getTagBundle(): TagBundle = TagBundle.emptyBundle()

            override fun getTimestamp(): Long = 0L

            override fun getRotationDegrees(): Int = rotationDeg

            override fun populateExifData(exifBuilder: ExifData.Builder) = Unit
        }

        private fun plane(buffer: ByteBuffer, rowStride: Int, pixelStride: Int): ImageProxy.PlaneProxy = object : ImageProxy.PlaneProxy {
            override fun getRowStride(): Int = rowStride

            override fun getPixelStride(): Int = pixelStride

            override fun getBuffer(): ByteBuffer = buffer
        }

        override fun toBitmap(): Bitmap {
            toBitmapCalls += 1
            error("YUV_420_888 reusable buffer path should not call toBitmap()")
        }

        override fun close() {
            closed = true
        }

        override fun getCropRect(): Rect = Rect(0, 0, widthPx, heightPx)

        override fun setCropRect(rect: Rect?) = Unit

        override fun getFormat(): Int = ImageFormat.YUV_420_888

        override fun getHeight(): Int = heightPx

        override fun getWidth(): Int = widthPx

        override fun getPlanes(): Array<ImageProxy.PlaneProxy> = planeProxies

        override fun getImageInfo(): ImageInfo = info

        @ExperimentalGetImage
        override fun getImage(): Image? = null
    }

    private fun fakePoseResult(
        worldLandmarks: List<List<Landmark>> = emptyList(),
        normalizedLandmarks: List<List<NormalizedLandmark>> = emptyList(),
        timestampMs: Long = 0L,
    ): PoseLandmarkerResult = object : PoseLandmarkerResult() {
        override fun timestampMs(): Long = timestampMs

        override fun landmarks(): List<List<NormalizedLandmark>> = normalizedLandmarks

        override fun worldLandmarks(): List<List<Landmark>> = worldLandmarks

        override fun segmentationMasks(): Optional<List<MPImage>> = Optional.empty()
    }

    @Before
    fun setUp() {
        PoseCaptureBridge.resetVideoTimestampForTest()
    }

    private fun setupFakeProvider(authority: String): Triple<TestLinkpointApp, FakePosePhotoProvider, Uri> {
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakePosePhotoProvider::class.java)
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
        val file = File.createTempFile("linkpoint_pose_exif_", ".jpg")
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
    fun mapPoseLandmarkerResultMapsAll27BodyLandmarksFromWorldCoordinatesWithVisibility() {
        val world33 = (0 until 33).map { idx ->
            Landmark.create(
                idx * 0.01f,
                -idx * 0.02f,
                idx * 0.03f,
                Optional.of(0.5f + idx * 0.01f),
                Optional.of(0.9f),
            )
        }
        val result = fakePoseResult(worldLandmarks = listOf(world33))
        val mapped = PoseCaptureBridge.mapPoseLandmarkerResult(result)

        assertEquals(BodyLandmarkType.entries.size, mapped.size)
        assertEquals(27, mapped.size)

        val expectedIndices = mapOf(
            BodyLandmarkType.NOSE to 0,
            BodyLandmarkType.LEFT_EYE to 2,
            BodyLandmarkType.RIGHT_EYE to 5,
            BodyLandmarkType.LEFT_EAR to 7,
            BodyLandmarkType.RIGHT_EAR to 8,
            BodyLandmarkType.LEFT_SHOULDER to 11,
            BodyLandmarkType.RIGHT_SHOULDER to 12,
            BodyLandmarkType.LEFT_ELBOW to 13,
            BodyLandmarkType.RIGHT_ELBOW to 14,
            BodyLandmarkType.LEFT_WRIST to 15,
            BodyLandmarkType.RIGHT_WRIST to 16,
            BodyLandmarkType.LEFT_PINKY to 17,
            BodyLandmarkType.RIGHT_PINKY to 18,
            BodyLandmarkType.LEFT_INDEX to 19,
            BodyLandmarkType.RIGHT_INDEX to 20,
            BodyLandmarkType.LEFT_THUMB to 21,
            BodyLandmarkType.RIGHT_THUMB to 22,
            BodyLandmarkType.LEFT_HIP to 23,
            BodyLandmarkType.RIGHT_HIP to 24,
            BodyLandmarkType.LEFT_KNEE to 25,
            BodyLandmarkType.RIGHT_KNEE to 26,
            BodyLandmarkType.LEFT_ANKLE to 27,
            BodyLandmarkType.RIGHT_ANKLE to 28,
            BodyLandmarkType.LEFT_HEEL to 29,
            BodyLandmarkType.RIGHT_HEEL to 30,
            BodyLandmarkType.LEFT_FOOT_INDEX to 31,
            BodyLandmarkType.RIGHT_FOOT_INDEX to 32,
        )
        for ((bodyType, idx) in expectedIndices) {
            val lm = requireNotNull(mapped[bodyType]) { "Missing mapped landmark $bodyType" }
            assertEquals(idx * 0.01f, lm.x, 1e-6f)
            assertEquals(-idx * 0.02f, lm.y, 1e-6f)
            assertEquals(idx * 0.03f, lm.z, 1e-6f)
            assertEquals(0.5f + idx * 0.01f, lm.visibility, 1e-6f)
        }
    }

    @Test
    fun mapPoseLandmarkerResultFallsBackToNormalizedLandmarksAndHandlesEmptyAndPartialLists() {
        assertTrue(PoseCaptureBridge.mapPoseLandmarkerResult(fakePoseResult()).isEmpty())

        val normalized33 = (0 until 33).map { idx ->
            NormalizedLandmark.create(
                0.1f + idx * 0.01f,
                0.2f + idx * 0.01f,
                -0.05f * idx,
                if (idx == 0) Optional.empty() else Optional.of(0.85f),
                Optional.empty(),
            )
        }
        val mapped = PoseCaptureBridge.mapPoseLandmarkerResult(
            fakePoseResult(normalizedLandmarks = listOf(normalized33)),
        )
        assertEquals(27, mapped.size)
        val nose = requireNotNull(mapped[BodyLandmarkType.NOSE])
        assertEquals(0.1f, nose.x, 1e-6f)
        assertEquals(0.2f, nose.y, 1e-6f)
        assertEquals(0.0f, nose.z, 1e-6f)
        assertEquals(1.0f, nose.visibility, 1e-6f)
        val rightFoot = requireNotNull(mapped[BodyLandmarkType.RIGHT_FOOT_INDEX])
        assertEquals(0.85f, rightFoot.visibility, 1e-6f)

        // Partial list containing only head landmarks maps what is available without throwing
        val partial = normalized33.take(9)
        val partialMapped = PoseCaptureBridge.mapPoseLandmarkerResult(
            fakePoseResult(normalizedLandmarks = listOf(partial)),
        )
        assertEquals(
            setOf(
                BodyLandmarkType.NOSE,
                BodyLandmarkType.LEFT_EYE,
                BodyLandmarkType.RIGHT_EYE,
                BodyLandmarkType.LEFT_EAR,
                BodyLandmarkType.RIGHT_EAR,
            ),
            partialMapped.keys,
        )
    }

    @Test
    fun mapPoseLandmarkerResultPreservesRetargetingParityWithPoseLandmarkRetargeter() {
        val world = MutableList(33) { Landmark.create(0f, 0f, 0f, Optional.of(0.95f), Optional.empty()) }
        fun setLm(index: Int, x: Float, y: Float, z: Float) {
            world[index] = Landmark.create(x, y, z, Optional.of(0.95f), Optional.empty())
        }
        setLm(0, 0.0f, -0.68f, -0.10f) // NOSE
        setLm(11, 0.18f, -0.50f, 0.0f) // LEFT_SHOULDER
        setLm(12, -0.18f, -0.50f, 0.0f) // RIGHT_SHOULDER
        setLm(13, 0.45f, -0.50f, 0.0f) // LEFT_ELBOW
        setLm(14, -0.45f, -0.50f, 0.0f) // RIGHT_ELBOW
        setLm(15, 0.70f, -0.50f, 0.0f) // LEFT_WRIST
        setLm(16, -0.70f, -0.50f, 0.0f) // RIGHT_WRIST
        setLm(23, 0.12f, 0.0f, 0.0f) // LEFT_HIP
        setLm(24, -0.12f, 0.0f, 0.0f) // RIGHT_HIP
        setLm(25, 0.12f, 0.45f, 0.0f) // LEFT_KNEE
        setLm(26, -0.12f, 0.45f, 0.0f) // RIGHT_KNEE
        setLm(27, 0.12f, 0.90f, 0.0f) // LEFT_ANKLE
        setLm(28, -0.12f, 0.90f, 0.0f) // RIGHT_ANKLE

        val mapped = PoseCaptureBridge.mapPoseLandmarkerResult(
            fakePoseResult(worldLandmarks = listOf(world)),
        )
        val retargeted = PoseLandmarkRetargeter.retarget(mapped)
        assertTrue("Mapped MediaPipe world landmarks must drive avatar bones", retargeted.updatedBones.isNotEmpty())
        assertTrue(retargeted.averageConfidence >= 0.9f)
    }

    @Test
    fun exifOrientationToRotationDegreesMapsAllStandardOrientations() {
        assertEquals(0, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_UNDEFINED))
        assertEquals(0, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_NORMAL))
        assertEquals(0, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(0, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_FLIP_VERTICAL))
        assertEquals(90, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(90, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_TRANSPOSE))
        assertEquals(180, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(270, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_ROTATE_270))
        assertEquals(270, PoseCaptureBridge.exifOrientationToRotationDegrees(ExifInterface.ORIENTATION_TRANSVERSE))
    }

    @Test
    fun readExifRotationDegreesReadsExifFromUriAndFallsBackToZeroOnErrors() {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.pose.exif")
        val cases = listOf(
            ExifInterface.ORIENTATION_NORMAL to 0,
            ExifInterface.ORIENTATION_ROTATE_90 to 90,
            ExifInterface.ORIENTATION_ROTATE_180 to 180,
            ExifInterface.ORIENTATION_ROTATE_270 to 270,
        )
        for ((orientation, expectedDegrees) in cases) {
            val file = writeJpegWithExifOrientation(orientation)
            try {
                provider.openFileBehavior = { _, _ ->
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                }
                assertEquals(
                    expectedDegrees,
                    PoseCaptureBridge.readExifRotationDegrees(app.contentResolver, uri),
                )
            } finally {
                val _ = file.delete()
            }
        }

        provider.openFileBehavior = { _, _ -> throw SecurityException("Denied") }
        assertEquals(0, PoseCaptureBridge.readExifRotationDegrees(app.contentResolver, uri))

        provider.openFileBehavior = { _, _ -> throw FileNotFoundException("Missing") }
        assertEquals(0, PoseCaptureBridge.readExifRotationDegrees(app.contentResolver, uri))
    }

    @Test
    fun detectPoseFromUriAppliesExifRotationAndRecyclesBitmap() = runBlocking {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.pose.exifrot")
        val file = writeJpegWithExifOrientation(ExifInterface.ORIENTATION_ROTATE_90, width = 160, height = 80)
        try {
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            var seenWidth = -1
            var seenHeight = -1
            var seenConfig: Bitmap.Config? = null
            var seenBitmap: Bitmap? = null
            val result = PoseCaptureBridge.detectPoseFromUriInternal(
                context = app,
                uri = uri,
                detectBitmap = { bmp ->
                    seenWidth = bmp.width
                    seenHeight = bmp.height
                    seenConfig = bmp.config
                    seenBitmap = bmp
                    emptyMap()
                },
            )
            assertTrue(result.isSuccess)
            assertEquals("90-degree EXIF rotation must swap landscape width to portrait height", 80, seenWidth)
            assertEquals(160, seenHeight)
            assertEquals(Bitmap.Config.ARGB_8888, seenConfig)
            assertTrue("Decoded photo bitmap must be recycled", requireNotNull(seenBitmap).isRecycled)
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun detectPoseFromUriReturnsFailureCleanlyWhenBoundedDecodeFails() = runBlocking {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.pose.failure")
        val corruptFile = File.createTempFile("linkpoint_pose_corrupt_", ".jpg")
        val validFile = writeJpegWithExifOrientation(ExifInterface.ORIENTATION_ROTATE_90)
        try {
            corruptFile.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))

            // Corrupt stream -> zero-dimension bounds -> Result.failure(IOException)
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(corruptFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val corruptResult = PoseCaptureBridge.detectPoseFromUri(app, uri)
            assertTrue("Corrupt image URI must return Result.failure", corruptResult.isFailure)
            assertTrue(corruptResult.exceptionOrNull() is IOException)
            assertNull(corruptResult.exceptionOrNull()?.message)

            // SecurityException -> Result.failure(IOException)
            provider.openFileBehavior = { _, _ ->
                throw SecurityException("Permission revoked")
            }
            val deniedResult = PoseCaptureBridge.detectPoseFromUri(app, uri)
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
            val secondOpenResult = PoseCaptureBridge.detectPoseFromUri(app, uri)
            assertTrue("Second-open failure must return Result.failure", secondOpenResult.isFailure)
            assertTrue(secondOpenResult.exceptionOrNull() is IOException)
        } finally {
            val _ = corruptFile.delete()
            val _ = validFile.delete()
        }
    }

    @Test
    fun detectPoseFromUriBoundsPhotoTo512OnConstrainedAnd1024Otherwise() = runBlocking {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.pose.tierbounds")
        val largePhoto = File.createTempFile("linkpoint_pose_large_", ".jpg")
        val sourceBmp = createBitmap(2400, 1600)
        try {
            sourceBmp.eraseColor(Color.rgb(120, 150, 180))
            largePhoto.outputStream().use { out ->
                assertTrue(sourceBmp.compress(Bitmap.CompressFormat.JPEG, 85, out))
            }
        } finally {
            sourceBmp.recycle()
        }

        try {
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(largePhoto, ParcelFileDescriptor.MODE_READ_ONLY)
            }

            var constrainedDims: Pair<Int, Int>? = null
            var constrainedBitmapRef: Bitmap? = null
            val constrainedResult = PoseCaptureBridge.detectPoseFromUriInternal(
                context = app,
                uri = uri,
                maxEdgePx = LiveCaptureBudget.forTier(DeviceTier.CONSTRAINED).maxPhotoEdgePx,
                detectBitmap = { bmp ->
                    constrainedDims = bmp.width to bmp.height
                    constrainedBitmapRef = bmp
                    emptyMap()
                },
            )
            assertTrue(constrainedResult.isSuccess)
            val (cw, ch) = requireNotNull(constrainedDims)
            assertTrue("Constrained pose photo width ($cw) must be <= 512", cw <= 512)
            assertTrue("Constrained pose photo height ($ch) must be <= 512", ch <= 512)
            assertTrue("Decoded pose photo bitmap must be recycled", requireNotNull(constrainedBitmapRef).isRecycled)

            for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
                var tierDims: Pair<Int, Int>? = null
                val result = PoseCaptureBridge.detectPoseFromUriInternal(
                    context = app,
                    uri = uri,
                    maxEdgePx = LiveCaptureBudget.forTier(tier).maxPhotoEdgePx,
                    detectBitmap = { bmp ->
                        tierDims = bmp.width to bmp.height
                        emptyMap()
                    },
                )
                assertTrue(result.isSuccess)
                val (tw, th) = requireNotNull(tierDims)
                val maxEdge = maxOf(tw, th)
                assertTrue("$tier pose photo max edge ($maxEdge) must be in 513..1024", maxEdge in 513..1024)
            }
        } finally {
            val _ = largePhoto.delete()
        }
    }

    @Test
    fun processImageProxyReusesScratchBitmapForSameSizeReallocatesOnResizeAndRecyclesOnClose() {
        val frameBuffer = FaceCaptureBridge.ReusableFrameBitmapBuffer()
        val seenBitmaps = ArrayList<Bitmap>()
        val expected = mapOf(BodyLandmarkType.NOSE to BodyLandmark3D(0f, -0.5f, -0.1f, 0.9f))
        var emittedLandmarks: Map<BodyLandmarkType, BodyLandmark3D>? = null

        val frame1 = FakeYuv420ImageProxy(widthPx = 320, heightPx = 240, rotationDeg = 90)
        PoseCaptureBridge.processImageProxyInternal(
            imageProxy = frame1,
            onLandmarks = { emittedLandmarks = it },
            onError = { err -> throw AssertionError("Unexpected error", err) },
            timestampProvider = { 100L },
            frameBuffer = frameBuffer,
            detectForVideo = { bitmap, rotation, timestampMs ->
                seenBitmaps += bitmap
                assertEquals(90, rotation)
                assertEquals(100L, timestampMs)
                assertFalse(bitmap.isRecycled)
                assertEquals(Bitmap.Config.ARGB_8888, bitmap.config)
                expected
            },
        )
        assertTrue(frame1.closed)
        assertEquals(0, frame1.toBitmapCalls)
        assertEquals(expected, emittedLandmarks)

        val frame2 = FakeYuv420ImageProxy(widthPx = 320, heightPx = 240, rotationDeg = 90)
        PoseCaptureBridge.processImageProxyInternal(
            imageProxy = frame2,
            onLandmarks = {},
            onError = { err -> throw AssertionError("Unexpected error", err) },
            timestampProvider = { 200L },
            frameBuffer = frameBuffer,
            detectForVideo = { bitmap, _, _ ->
                seenBitmaps += bitmap
                assertFalse(bitmap.isRecycled)
                emptyMap()
            },
        )
        assertTrue(frame2.closed)
        assertEquals(2, seenBitmaps.size)
        assertSame("Same-sized frames must reuse scratch bitmap", seenBitmaps[0], seenBitmaps[1])
        assertFalse(seenBitmaps[0].isRecycled)

        val frame3 = FakeYuv420ImageProxy(widthPx = 160, heightPx = 120, rotationDeg = 0)
        PoseCaptureBridge.processImageProxyInternal(
            imageProxy = frame3,
            onLandmarks = {},
            onError = { err -> throw AssertionError("Unexpected error", err) },
            timestampProvider = { 300L },
            frameBuffer = frameBuffer,
            detectForVideo = { bitmap, _, _ ->
                seenBitmaps += bitmap
                assertEquals(160, bitmap.width)
                assertEquals(120, bitmap.height)
                emptyMap()
            },
        )
        assertTrue(frame3.closed)
        assertNotSame(seenBitmaps[0], seenBitmaps[2])
        assertTrue("Previous scratch bitmap must be recycled on resize", seenBitmaps[0].isRecycled)
        assertFalse(seenBitmaps[2].isRecycled)

        frameBuffer.close()
        assertTrue("Active scratch bitmap must be recycled on buffer close", seenBitmaps[2].isRecycled)

        // Late frame arriving after close must still close ImageProxy without running detection
        val lateFrame = FakeYuv420ImageProxy(widthPx = 160, heightPx = 120)
        var lateDetectCalls = 0
        PoseCaptureBridge.processImageProxyInternal(
            imageProxy = lateFrame,
            onLandmarks = {},
            onError = { err -> throw AssertionError("Unexpected error", err) },
            frameBuffer = frameBuffer,
            detectForVideo = { _, _, _ ->
                lateDetectCalls += 1
                emptyMap()
            },
        )
        assertTrue(lateFrame.closed)
        assertEquals(0, lateDetectCalls)
    }

    @Test
    fun processImageProxyRecyclesOneShotBitmapAndClosesProxyOnDetectionError() {
        val frameBitmap = createBitmap(320, 240)
        val proxy = FakeImageProxy(widthPx = 320, heightPx = 240, rotationDeg = 270)
        var emittedError: Throwable? = null

        PoseCaptureBridge.processImageProxyInternal(
            imageProxy = proxy,
            onLandmarks = { error("onLandmarks must not run on error") },
            onError = { emittedError = it },
            timestampProvider = { 500L },
            bitmapProvider = { frameBitmap },
            detectForVideo = { _, _, _ -> throw RuntimeException("Pose video frame failed") },
        )

        assertTrue(emittedError is RuntimeException)
        assertTrue("One-shot bitmap must be recycled on error", frameBitmap.isRecycled)
        assertTrue("ImageProxy must be closed on error", proxy.closed)
    }

    @Test
    fun nextVideoTimestampMsIsStrictlyMonotonicForDuplicateAndRegressingClocks() {
        assertEquals(100L, PoseCaptureBridge.nextVideoTimestampMs(nowMs = 100L))
        assertEquals(101L, PoseCaptureBridge.nextVideoTimestampMs(nowMs = 100L))
        assertEquals(102L, PoseCaptureBridge.nextVideoTimestampMs(nowMs = 50L))
        assertEquals(250L, PoseCaptureBridge.nextVideoTimestampMs(nowMs = 250L))
        assertEquals(251L, PoseCaptureBridge.nextVideoTimestampMs(nowMs = -5L))
    }

    @Test
    fun missingPoseModelReturnsPoseModelUnavailableFailureCleanly() = runBlocking {
        val (app, provider, uri) = setupFakeProvider("app.linkpoint.test.pose.missingmodel")
        val validPhoto = writeJpegWithExifOrientation(ExifInterface.ORIENTATION_NORMAL)
        try {
            val streamResult = PoseCaptureBridge.createStreamLandmarker(app)
            assertTrue("Missing pose_landmarker.task must return Result.failure", streamResult.isFailure)
            assertTrue(
                "Expected PoseModelUnavailableException, got ${streamResult.exceptionOrNull()}",
                streamResult.exceptionOrNull() is PoseModelUnavailableException,
            )

            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(validPhoto, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val photoResult = PoseCaptureBridge.detectPoseFromUri(app, uri)
            assertTrue("Missing pose_landmarker.task on photo capture must return Result.failure", photoResult.isFailure)
            assertTrue(
                "Expected PoseModelUnavailableException, got ${photoResult.exceptionOrNull()}",
                photoResult.exceptionOrNull() is PoseModelUnavailableException,
            )
        } finally {
            val _ = validPhoto.delete()
        }
    }

    @Test
    fun buildModelBaseOptionsLoadsProvisionedLocalModelFileIntoDirectBuffer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tempModel = File.createTempFile("linkpoint_pose_model_", ".task")
        val appLocalModel = File(app.filesDir, "custom_pose_landmarker.task")
        try {
            tempModel.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
            val directOpts = PoseCaptureBridge.buildModelBaseOptions(app, tempModel.absolutePath)
            assertTrue(directOpts.modelAssetBuffer().isPresent)
            assertTrue(directOpts.modelAssetBuffer().get().isDirect)

            appLocalModel.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
            val relativeOpts = PoseCaptureBridge.buildModelBaseOptions(app, "custom_pose_landmarker.task")
            assertTrue(relativeOpts.modelAssetBuffer().isPresent)
            assertTrue(relativeOpts.modelAssetBuffer().get().isDirect)
        } finally {
            val _ = tempModel.delete()
            val _ = appLocalModel.delete()
        }
    }
}
