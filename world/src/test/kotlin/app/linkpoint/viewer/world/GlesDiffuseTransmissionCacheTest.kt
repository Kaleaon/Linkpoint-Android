package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesAnisotropyPolicy
import app.linkpoint.viewer.world.gles.GlesDiffuseTransmissionCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.PackedDiffuseTransmissionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID

class GlesDiffuseTransmissionCacheTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class RecordedUpload(
        val glId: Int,
        val level: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
    )

    private class FakeRgba8GlOps(
        private var nextHandle: Int = 700,
        private val errorQueue: ArrayDeque<Int> = ArrayDeque(),
    ) : GlesTextureGlOps {
        var boundTextureId: Int = 0
        val uploads = ArrayList<RecordedUpload>()
        val intParams = ArrayList<Triple<Int, Int, Int>>()
        val floatParams = ArrayList<Triple<Int, Int, Float>>()
        val deletedIds = ArrayList<Int>()
        val pixelStoreParams = ArrayList<Pair<Int, Int>>()

        override fun glGenTexture(): Int = nextHandle++

        override fun glDeleteTexture(glId: Int) {
            val _ = deletedIds.add(glId)
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) {
            boundTextureId = texture
        }

        override fun glTexParameteri(target: Int, pname: Int, param: Int) {
            val _ = intParams.add(Triple(boundTextureId, pname, param))
        }

        override fun glTexParameterf(target: Int, pname: Int, param: Float) {
            val _ = floatParams.add(Triple(boundTextureId, pname, param))
        }

        override fun glPixelStorei(pname: Int, param: Int) {
            val _ = pixelStoreParams.add(pname to param)
        }

        override fun glTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer,
        ) {
            val _ = uploads.add(
                RecordedUpload(
                    glId = boundTextureId,
                    level = level,
                    internalFormat = internalFormat,
                    width = width,
                    height = height,
                    format = format,
                    type = type,
                ),
            )
        }

        override fun glCompressedTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            imageSize: Int,
            data: ByteBuffer,
        ) = Unit

        override fun glGenerateMipmap(target: Int) = Unit

        override fun glGetError(): Int = errorQueue.removeFirstOrNull() ?: GLES20.GL_NO_ERROR
    }

    private fun packedRgba8WithMips(
        width: Int,
        height: Int,
        mipCount: Int,
        pixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    ): PackedDiffuseTransmissionResult {
        val bytesPerPixel = if (pixelFormat == TexturePixelFormat.RGBA8) 4 else 2
        val levels = ArrayList<ByteArray>(mipCount)
        var w = width
        var h = height
        for (i in 0 until mipCount) {
            val _ = levels.add(ByteArray(w * h * bytesPerPixel) { ((i + 1) * 23).toByte() })
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        return PackedDiffuseTransmissionResult(
            data = TextureData(
                width = width,
                height = height,
                hasAlpha = true,
                levels = levels,
                isFullyTransparent = false,
                isPreviewMip = false,
                targetMaxDimension = maxOf(width, height),
                pixelFormat = pixelFormat,
                usage = TextureUsage.SRGB_COLOR,
                isTopDown = false,
            ),
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = levels.sumOf { it.size.toLong() },
        )
    }

    private fun key(targetMaxDimension: Int = 16): DiffuseTransmissionPackKey = DiffuseTransmissionPackKey(
        diffuseTransmissionColorTextureId = UUID.randomUUID(),
        diffuseTransmissionColorTransform = TextureTransform(),
        diffuseTransmissionTextureId = UUID.randomUUID(),
        diffuseTransmissionTransform = TextureTransform(),
        targetMaxDimension = targetMaxDimension,
    )

    @Test
    fun `uploads GL_SRGB8_ALPHA8 when sRGB enabled on ES 3_0 and GL_RGBA when linear or ES 2_0`() {
        val glOps = FakeRgba8GlOps(nextHandle = 700)
        val cache = GlesDiffuseTransmissionCache(glOps = glOps)
        cache.configureContext(maxTextureSize = 2048, isEs3 = true, maxHardwareAnisotropy = 8.0f)
        assertTrue(cache.setAnisotropy(4.0f))

        // sRGB upload on ES 3.0 uses GL_SRGB8_ALPHA8 with partial mip chain and GL_TEXTURE_MAX_LEVEL.
        val srgbKey = key(targetMaxDimension = 16)
        val packed = packedRgba8WithMips(16, 16, mipCount = 3)
        val srgbEntry = checkNotNull(cache.getOrUpload(srgbKey, packed, useSrgbInternalFormat = true))
        assertEquals(700, srgbEntry.glId)
        assertTrue(srgbEntry.isSrgb)
        assertFalse(srgbEntry.isTopDown)
        assertEquals((16 * 16 + 8 * 8 + 4 * 4) * 4L, srgbEntry.gpuBytes)
        assertEquals(0, glOps.boundTextureId)

        val srgbUploads = glOps.uploads.filter { it.glId == srgbEntry.glId }
        assertEquals(listOf(16, 8, 4), srgbUploads.map { it.width })
        assertTrue(srgbUploads.all { it.internalFormat == GLES30.GL_SRGB8_ALPHA8 })
        assertTrue(srgbUploads.all { it.format == GLES20.GL_RGBA })
        assertTrue(srgbUploads.all { it.type == GLES20.GL_UNSIGNED_BYTE })

        val params = glOps.intParams.filter { it.first == srgbEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR_MIPMAP_LINEAR, params[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_LINEAR, params[GLES20.GL_TEXTURE_MAG_FILTER])
        assertEquals(GLES20.GL_REPEAT, params[GLES20.GL_TEXTURE_WRAP_S])
        assertEquals(GLES20.GL_REPEAT, params[GLES20.GL_TEXTURE_WRAP_T])
        assertEquals(2, params[GLES30.GL_TEXTURE_MAX_LEVEL])
        assertTrue(glOps.pixelStoreParams.contains(GLES20.GL_UNPACK_ALIGNMENT to 1))
        assertTrue(
            glOps.floatParams.any {
                it.first == srgbEntry.glId &&
                    it.second == GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT &&
                    it.third == 4.0f
            },
        )

        // Linear upload on ES 3.0 uses GL_RGBA and sets isSrgb = false.
        val linearKey = key(targetMaxDimension = 16)
        val linearEntry = checkNotNull(cache.getOrUpload(linearKey, packed, useSrgbInternalFormat = false))
        assertEquals(701, linearEntry.glId)
        assertFalse(linearEntry.isSrgb)
        val linearUploads = glOps.uploads.filter { it.glId == linearEntry.glId }
        assertTrue(linearUploads.all { it.internalFormat == GLES20.GL_RGBA })

        // ES 2.0 falls back to GL_RGBA even when useSrgbInternalFormat = true.
        val es2Ops = FakeRgba8GlOps(nextHandle = 750)
        val es2Cache = GlesDiffuseTransmissionCache(glOps = es2Ops)
        es2Cache.configureContext(maxTextureSize = 2048, isEs3 = false, maxHardwareAnisotropy = 1.0f)
        val es2Entry = checkNotNull(es2Cache.getOrUpload(key(8), packedRgba8WithMips(8, 8, mipCount = 1), useSrgbInternalFormat = true))
        assertFalse(es2Entry.isSrgb)
        assertEquals(GLES20.GL_RGBA, es2Ops.uploads.single { it.glId == es2Entry.glId }.internalFormat)

        // Non-RGBA8 pixel format is rejected without issuing GL uploads.
        val uploadsBefore = glOps.uploads.size
        assertNull(cache.getOrUpload(key(8), packedRgba8WithMips(8, 8, mipCount = 1, pixelFormat = TexturePixelFormat.RG8), useSrgbInternalFormat = true))
        assertEquals(uploadsBefore, glOps.uploads.size)
    }

    @Test
    fun `enforces LRU eviction byte budget onBeforeDestroyTexture and context loss reset`() {
        val glOps = FakeRgba8GlOps(nextHandle = 800)
        val destroyed = ArrayList<Int>()
        // Each 8x8 RGBA8 single-level texture is 256 bytes; maxBytes = 512 holds at most 2 entries.
        val cache = GlesDiffuseTransmissionCache(
            maxEntries = 4,
            maxBytes = 512L,
            glOps = glOps,
            isEs3 = true,
        ).apply {
            onBeforeDestroyTexture = { oldId ->
                val _ = destroyed.add(oldId)
            }
        }
        val packed = packedRgba8WithMips(8, 8, mipCount = 1)
        val k1 = key(8)
        val k2 = key(8)
        val k3 = key(8)

        val e1 = checkNotNull(cache.getOrUpload(k1, packed, useSrgbInternalFormat = true))
        val e2 = checkNotNull(cache.getOrUpload(k2, packed, useSrgbInternalFormat = true))
        assertEquals(2, cache.size)
        assertEquals(512L, cache.estimatedGpuBytes)

        // Touch k1 so k2 becomes least-recently-used.
        assertEquals(e1, cache.peek(k1))

        // Inserting k3 exceeds 512-byte budget and evicts k2, invoking onBeforeDestroyTexture and glDeleteTexture.
        val e3 = checkNotNull(cache.getOrUpload(k3, packed, useSrgbInternalFormat = true))
        assertEquals(802, e3.glId)
        assertEquals(2, cache.size)
        assertEquals(512L, cache.estimatedGpuBytes)
        assertNotNull(cache.peek(k1))
        assertNull(cache.peek(k2))
        assertEquals(listOf(e2.glId), destroyed)
        assertEquals(listOf(e2.glId), glOps.deletedIds)

        // trimMemory(aggressive = false) trims down to half; clear() destroys remaining entries.
        cache.trimMemory(aggressive = false)
        assertEquals(1, cache.size)
        assertEquals(2, destroyed.size)
        cache.clear()
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedGpuBytes)
        assertEquals(3, destroyed.size)
        assertEquals(3, glOps.deletedIds.size)

        // Context loss drops entries and resets anisotropy without calling glDeleteTexture or onBeforeDestroyTexture.
        cache.configureContext(maxTextureSize = 2048, isEs3 = true, maxHardwareAnisotropy = 8.0f)
        assertTrue(cache.setAnisotropy(4.0f))
        assertNotNull(cache.getOrUpload(key(8), packed, useSrgbInternalFormat = true))
        val deletedBeforeLoss = glOps.deletedIds.size
        val destroyedBeforeLoss = destroyed.size
        cache.resetAfterContextLoss()
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedGpuBytes)
        assertEquals(GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY, cache.currentAnisotropy, 1e-6f)
        assertEquals(deletedBeforeLoss, glOps.deletedIds.size)
        assertEquals(destroyedBeforeLoss, destroyed.size)
    }

    @Test
    fun `clamps oversized textures rejects disallowed keys and cleans up on GL error`() {
        val glOps = FakeRgba8GlOps(nextHandle = 900)
        val cache = GlesDiffuseTransmissionCache(glOps = glOps)
        cache.configureContext(maxTextureSize = 8, isEs3 = true, maxHardwareAnisotropy = 1.0f)

        // Disallowed zero UUID key is rejected immediately.
        val zeroUuid = UUID(0L, 0L)
        val disallowedKey = DiffuseTransmissionPackKey(
            diffuseTransmissionColorTextureId = zeroUuid,
            diffuseTransmissionColorTransform = TextureTransform(),
            diffuseTransmissionTextureId = UUID.randomUUID(),
            diffuseTransmissionTransform = TextureTransform(),
            targetMaxDimension = 8,
        )
        assertNull(cache.getOrUpload(disallowedKey, packedRgba8WithMips(8, 8, mipCount = 1), useSrgbInternalFormat = true))
        assertEquals(0, cache.size)

        // 16x8 single-level texture exceeding maxTextureSize=8 is clamped to 8x4.
        val entry = checkNotNull(cache.getOrUpload(key(16), packedRgba8WithMips(16, 8, mipCount = 1), useSrgbInternalFormat = true))
        val upload = glOps.uploads.single { it.glId == entry.glId }
        assertEquals(8, upload.width)
        assertEquals(4, upload.height)
        assertEquals(8 * 4 * 4L, entry.gpuBytes)

        // GL error during upload deletes texture and returns null.
        val oomOps = FakeRgba8GlOps(nextHandle = 950, errorQueue = ArrayDeque(listOf(GLES20.GL_NO_ERROR, GLES20.GL_OUT_OF_MEMORY)))
        val oomCache = GlesDiffuseTransmissionCache(glOps = oomOps, isEs3 = true)
        assertNull(oomCache.getOrUpload(key(8), packedRgba8WithMips(8, 8, mipCount = 1), useSrgbInternalFormat = true))
        assertEquals(listOf(950), oomOps.deletedIds)
        assertEquals(0, oomCache.size)
    }
}
