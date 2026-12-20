package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.viewer.TestLinkpointApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral tests for [LocalTextureBitmapHelper.cropSquareAndScalePot] covering non-square
 * center cropping, 0/90/180/270-degree rotations, and 1024 px power-of-two capping.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalTextureBitmapHelperTest {

    @Test
    fun cropSquareAndScalePotCenterCropsLandscapeInput() {
        val source = Bitmap.createBitmap(256, 128, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        val paint = Paint()
        paint.color = Color.RED
        canvas.drawRect(0f, 0f, 64f, 128f, paint)
        paint.color = Color.GREEN
        canvas.drawRect(64f, 0f, 192f, 128f, paint)
        paint.color = Color.BLUE
        canvas.drawRect(192f, 0f, 256f, 128f, paint)

        val result = LocalTextureBitmapHelper.cropSquareAndScalePot(source, rotationDegrees = 0)
        try {
            assertEquals(128, result.width)
            assertEquals(128, result.height)
            assertEquals(Bitmap.Config.ARGB_8888, result.config)
            assertFalse("Caller owns source bitmap and it must not be recycled", source.isRecycled)
            assertEquals(Color.GREEN, result.getPixel(4, 64))
            assertEquals(Color.GREEN, result.getPixel(64, 64))
            assertEquals(Color.GREEN, result.getPixel(123, 64))
        } finally {
            if (!result.isRecycled) result.recycle()
            if (!source.isRecycled) source.recycle()
        }
    }

    @Test
    fun cropSquareAndScalePotCenterCropsPortraitInput() {
        val source = Bitmap.createBitmap(128, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        val paint = Paint()
        paint.color = Color.RED
        canvas.drawRect(0f, 0f, 128f, 64f, paint)
        paint.color = Color.GREEN
        canvas.drawRect(0f, 64f, 128f, 192f, paint)
        paint.color = Color.BLUE
        canvas.drawRect(0f, 192f, 128f, 256f, paint)

        val result = LocalTextureBitmapHelper.cropSquareAndScalePot(source, rotationDegrees = 0)
        try {
            assertEquals(128, result.width)
            assertEquals(128, result.height)
            assertEquals(Bitmap.Config.ARGB_8888, result.config)
            assertEquals(Color.GREEN, result.getPixel(64, 4))
            assertEquals(Color.GREEN, result.getPixel(64, 64))
            assertEquals(Color.GREEN, result.getPixel(64, 123))
        } finally {
            if (!result.isRecycled) result.recycle()
            if (!source.isRecycled) source.recycle()
        }
    }

    @Test
    fun cropSquareAndScalePotRotatesAllCardinalAngles() {
        // 128x64 landscape bitmap with a 64x64 color-coded center square surrounded by black bars.
        val source = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        canvas.drawColor(Color.BLACK)
        val paint = Paint()
        // Center square spans x in [32, 96), y in [0, 64)
        paint.color = Color.RED
        canvas.drawRect(32f, 0f, 64f, 32f, paint) // TL
        paint.color = Color.GREEN
        canvas.drawRect(64f, 0f, 96f, 32f, paint) // TR
        paint.color = Color.BLUE
        canvas.drawRect(32f, 32f, 64f, 64f, paint) // BL
        paint.color = Color.YELLOW
        canvas.drawRect(64f, 32f, 96f, 64f, paint) // BR

        data class Case(
            val degrees: Int,
            val expectedTl: Int,
            val expectedTr: Int,
            val expectedBl: Int,
            val expectedBr: Int,
        )

        val cases = listOf(
            Case(0, Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW),
            Case(90, Color.BLUE, Color.RED, Color.YELLOW, Color.GREEN),
            Case(180, Color.YELLOW, Color.BLUE, Color.GREEN, Color.RED),
            Case(270, Color.GREEN, Color.YELLOW, Color.RED, Color.BLUE),
        )

        try {
            for (case in cases) {
                val result = LocalTextureBitmapHelper.cropSquareAndScalePot(source, rotationDegrees = case.degrees)
                try {
                    assertEquals("width for ${case.degrees}deg", 64, result.width)
                    assertEquals("height for ${case.degrees}deg", 64, result.height)
                    assertEquals("TL for ${case.degrees}deg", case.expectedTl, result.getPixel(16, 16))
                    assertEquals("TR for ${case.degrees}deg", case.expectedTr, result.getPixel(48, 16))
                    assertEquals("BL for ${case.degrees}deg", case.expectedBl, result.getPixel(16, 48))
                    assertEquals("BR for ${case.degrees}deg", case.expectedBr, result.getPixel(48, 48))
                } finally {
                    if (!result.isRecycled) result.recycle()
                }
            }
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    @Test
    fun cropSquareAndScalePotCapsOversizedInputAt1024PowerOfTwo() {
        val source = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        val resultDefault = LocalTextureBitmapHelper.cropSquareAndScalePot(source, rotationDegrees = 90)
        val resultOverCap = LocalTextureBitmapHelper.cropSquareAndScalePot(
            source = source,
            rotationDegrees = 0,
            maxDimension = 4096,
        )
        val resultCustomCap = LocalTextureBitmapHelper.cropSquareAndScalePot(
            source = source,
            rotationDegrees = 180,
            maxDimension = 256,
        )
        try {
            assertEquals(LocalTextureRegistry.MAX_DIMENSION, resultDefault.width)
            assertEquals(LocalTextureRegistry.MAX_DIMENSION, resultDefault.height)
            assertEquals(Bitmap.Config.ARGB_8888, resultDefault.config)
            assertTrue(resultDefault.width and (resultDefault.width - 1) == 0)

            assertEquals(LocalTextureRegistry.MAX_DIMENSION, resultOverCap.width)
            assertEquals(LocalTextureRegistry.MAX_DIMENSION, resultOverCap.height)

            assertEquals(256, resultCustomCap.width)
            assertEquals(256, resultCustomCap.height)
            assertFalse(source.isRecycled)
        } finally {
            if (!resultDefault.isRecycled) resultDefault.recycle()
            if (!resultOverCap.isRecycled) resultOverCap.recycle()
            if (!resultCustomCap.isRecycled) resultCustomCap.recycle()
            if (!source.isRecycled) source.recycle()
        }
    }
}
