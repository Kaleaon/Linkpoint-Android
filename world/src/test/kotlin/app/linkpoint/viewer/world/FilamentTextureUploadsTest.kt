package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

class FilamentTextureUploadsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun compressedPixelBufferDescriptorPreservesFormatSizeAndCallback() {
        val payload = ByteBuffer.allocateDirect(256).order(ByteOrder.nativeOrder())
        val callbackCount = AtomicInteger(0)
        val executorCount = AtomicInteger(0)
        val executor = Executor { runnable ->
            val _ = executorCount.incrementAndGet()
            runnable.run()
        }
        val callback = Runnable {
            val _ = callbackCount.incrementAndGet()
        }

        val astcDescriptor = compressedPixelBufferDescriptor(
            buffer = payload,
            compressedType = Texture.CompressedType.RGBA_ASTC_4x4,
            compressedSizeInBytes = 256,
            callbackExecutor = executor,
            callback = callback,
        )
        assertSame(payload, astcDescriptor.storage)
        assertEquals(Texture.CompressedType.RGBA_ASTC_4x4, astcDescriptor.compressedFormat)
        assertEquals(256, astcDescriptor.compressedSizeInBytes)
        assertSame(executor, astcDescriptor.handler)
        assertSame(callback, astcDescriptor.callback)
        (astcDescriptor.handler as Executor).execute(astcDescriptor.callback!!)
        assertEquals(1, executorCount.get())
        assertEquals(1, callbackCount.get())

        val etc2Descriptor = compressedPixelBufferDescriptor(
            buffer = payload,
            compressedType = Texture.CompressedType.ETC2_EAC_RGBA8,
            compressedSizeInBytes = 128,
        )
        assertSame(payload, etc2Descriptor.storage)
        assertEquals(Texture.CompressedType.ETC2_EAC_RGBA8, etc2Descriptor.compressedFormat)
        assertEquals(128, etc2Descriptor.compressedSizeInBytes)
        assertNull(etc2Descriptor.handler)
        assertNull(etc2Descriptor.callback)
    }

    @Test
    fun computeMipLevelsAndStudioMipPlanHandleCompressedAndUncompressedFormats() {
        assertEquals(10, computeMipLevels(512, 512))
        assertEquals(1, computeMipLevels(1, 1))

        val astcPlan = resolveStudioMipPlan(
            width = 512,
            height = 512,
            internalFormat = Texture.InternalFormat.RGBA_ASTC_4x4,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(1, astcPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, astcPlan.usage)
        assertTrue(!astcPlan.generateMipmaps)
    }
}
