package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.viewer.TestLinkpointApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class LocalTextureBitmapHelperTest {

    @Test
    fun `cropSquareAndScalePot combines rotation square crop and POT scaling within constrained cap`() {
        val source = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.rgb(40, 120, 200))
        try {
            val standard = LocalTextureBitmapHelper.cropSquareAndScalePot(
                source = source,
                rotationDegrees = 90,
                maxDimension = LocalTextureRegistry.MAX_DIMENSION,
            )
            try {
                assertEquals(standard.width, standard.height)
                assertTrue(LocalTextureRegistry.isPowerOfTwo(standard.width))
                assertTrue(standard.width <= LocalTextureRegistry.MAX_DIMENSION)
                assertEquals(Bitmap.Config.ARGB_8888, standard.config)
            } finally {
                if (!standard.isRecycled) standard.recycle()
            }

            val constrained = LocalTextureBitmapHelper.cropSquareAndScalePot(
                source = source,
                rotationDegrees = 270,
                maxDimension = LocalTextureRegistry.CONSTRAINED_MAX_DIMENSION,
            )
            try {
                assertEquals(256, constrained.width)
                assertEquals(256, constrained.height)
                assertEquals(Bitmap.Config.ARGB_8888, constrained.config)
            } finally {
                if (!constrained.isRecycled) constrained.recycle()
            }
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    @Test
    fun `computeInSampleSizeForSquareCrop bounds 12 MP and 48 MP camera sensors`() {
        // 12 MP (4000x3000)
        assertEquals(8, LocalTextureBitmapHelper.computeInSampleSizeForSquareCrop(4000, 3000, 256))
        assertEquals(2, LocalTextureBitmapHelper.computeInSampleSizeForSquareCrop(4000, 3000, 1024))
        // 48 MP (8000x6000)
        assertEquals(16, LocalTextureBitmapHelper.computeInSampleSizeForSquareCrop(8000, 6000, 256))
        assertEquals(4, LocalTextureBitmapHelper.computeInSampleSizeForSquareCrop(8000, 6000, 1024))
        // Small frame should not be subsampled below target
        assertEquals(1, LocalTextureBitmapHelper.computeInSampleSizeForSquareCrop(256, 256, 256))
    }

    @Test
    fun `decodeSubsampledByteArray subsamples large encoded JPEG buffers`() {
        val large = Bitmap.createBitmap(1024, 768, Bitmap.Config.ARGB_8888)
        large.eraseColor(Color.rgb(200, 80, 30))
        val jpegBytes = ByteArrayOutputStream().use { out ->
            val _ = large.compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.toByteArray()
        }
        large.recycle()

        val decodedConstrained = LocalTextureBitmapHelper.decodeSubsampledByteArray(
            bytes = jpegBytes,
            targetMaxDimension = LocalTextureRegistry.CONSTRAINED_MAX_DIMENSION,
        )
        assertNotNull(decodedConstrained)
        try {
            // 1024x768 with target 256 -> sampleSize=2 -> 512x384
            assertTrue(
                "Decoded width should be subsampled (got ${decodedConstrained!!.width})",
                decodedConstrained.width <= 512,
            )
            assertTrue(
                "Decoded height should be subsampled (got ${decodedConstrained.height})",
                decodedConstrained.height <= 384,
            )
        } finally {
            if (decodedConstrained != null && !decodedConstrained.isRecycled) decodedConstrained.recycle()
        }
    }

    @Test
    fun `buildCaptureResolutionSelector configures bounded ResolutionStrategy for constrained and standard caps`() {
        val constrainedSelector = buildCaptureResolutionSelector(LocalTextureRegistry.CONSTRAINED_MAX_DIMENSION)
        val constrainedStrategy = constrainedSelector.resolutionStrategy
        assertNotNull(constrainedStrategy)
        assertEquals(512, constrainedStrategy!!.boundSize!!.width)
        assertEquals(512, constrainedStrategy.boundSize!!.height)
        assertEquals(
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
            constrainedStrategy.fallbackRule,
        )

        val standardSelector = buildCaptureResolutionSelector(LocalTextureRegistry.MAX_DIMENSION)
        val standardStrategy = standardSelector.resolutionStrategy
        assertNotNull(standardStrategy)
        assertEquals(2048, standardStrategy!!.boundSize!!.width)
        assertEquals(2048, standardStrategy.boundSize!!.height)
    }

    @Test
    fun `registerBitmap and registerUri enforce CONSTRAINED 256 px cap`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val constrainedRegistry = LocalTextureRegistry.forMemoryTier(TextureMemoryTier.CONSTRAINED)
        val largeBitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        largeBitmap.eraseColor(Color.GREEN)
        try {
            val (fromBitmap, _) = LocalTextureBitmapHelper.registerBitmap(
                registry = constrainedRegistry,
                bitmap = largeBitmap,
                displayName = "Camera Constrained",
            )
            assertEquals(256, fromBitmap.width)
            assertEquals(256, fromBitmap.height)
            assertTrue(fromBitmap.totalBytes > fromBitmap.mipPixelBytes)

            val tempFile = File(app.cacheDir, "constrained_uri_test.png")
            try {
                tempFile.outputStream().use { out ->
                    val _ = largeBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                val uriResult = LocalTextureBitmapHelper.registerUri(
                    context = app,
                    registry = constrainedRegistry,
                    uri = Uri.fromFile(tempFile),
                    displayName = "Gallery Constrained",
                )
                assertNotNull(uriResult)
                val (fromUri, _) = uriResult!!
                assertEquals(256, fromUri.width)
                assertEquals(256, fromUri.height)
            } finally {
                val _ = tempFile.delete()
            }
        } finally {
            if (!largeBitmap.isRecycled) largeBitmap.recycle()
        }
    }
}
