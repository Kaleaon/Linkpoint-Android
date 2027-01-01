package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesSplitClearcoatCache
import app.linkpoint.viewer.world.gles.GlesSplitTextureCacheBase
import app.linkpoint.viewer.world.gles.GlesSplitTransmissionThicknessCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID

class GlesSplitTextureCacheBaseTest {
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
        val bytes: ByteArray,
    )

    private class FakeGlOps(
        private var nextHandle: Int = 100,
    ) : GlesTextureGlOps {
        var boundTextureId: Int = 0
        val uploads = ArrayList<RecordedUpload>()
        val deletedIds = ArrayList<Int>()
        var genTextureCalls: Int = 0

        override fun glGenTexture(): Int {
            genTextureCalls++
            return nextHandle++
        }

        override fun glDeleteTexture(glId: Int) {
            val _ = deletedIds.add(glId)
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) {
            boundTextureId = texture
        }

        override fun glTexParameteri(target: Int, pname: Int, param: Int) = Unit

        override fun glTexParameterf(target: Int, pname: Int, param: Float) = Unit

        override fun glPixelStorei(pname: Int, param: Int) = Unit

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
            val dup = pixels.duplicate()
            val copy = ByteArray(dup.remaining())
            val _ = dup.get(copy)
            val _ = uploads.add(
                RecordedUpload(
                    glId = boundTextureId,
                    level = level,
                    internalFormat = internalFormat,
                    width = width,
                    height = height,
                    format = format,
                    type = type,
                    bytes = copy,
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

        override fun glGetError(): Int = GLES20.GL_NO_ERROR
    }

    private data class TestEntry(
        val glId: Int,
        val isTopDown: Boolean,
        val gpuBytes: Long,
    )

    private class TestSplitCache(
        glOps: GlesTextureGlOps,
        maxTextureSize: Int = 8,
        isEs3: Boolean = true,
    ) : GlesSplitTextureCacheBase<String, TestEntry>(
        maxEntries = 4,
        maxBytes = 64 * 1024L,
        entryGlId = TestEntry::glId,
        entryGpuBytes = TestEntry::gpuBytes,
        glOps = glOps,
        maxTextureSize = maxTextureSize,
        isEs3 = isEs3,
    )

    private fun rg8TextureData(width: Int, height: Int, mipCount: Int): TextureData {
        val levels = ArrayList<ByteArray>(mipCount)
        var w = width
        var h = height
        for (i in 0 until mipCount) {
            val _ = levels.add(ByteArray(w * h * 2) { ((i + 1) * 19).toByte() })
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = false,
            levels = levels,
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = maxOf(width, height),
            pixelFormat = TexturePixelFormat.RG8,
            usage = TextureUsage.LINEAR_DATA,
            isTopDown = false,
        )
    }

    @Test
    fun `shared uploadRg8Texture downsamples when clampOversizedRg8 is true and returns null when false`() {
        val glOps = FakeGlOps(nextHandle = 300)
        val cache = TestSplitCache(glOps = glOps, maxTextureSize = 8, isEs3 = true)
        val singleOversized = rg8TextureData(width = 16, height = 8, mipCount = 1)

        // clampOversizedRg8 = false: returns null without issuing GL calls when no lower mip fits.
        val rejected = cache.uploadRg8Texture(
            data = singleOversized,
            clampOversizedRg8 = false,
        ) { glId, isTopDown, gpuBytes ->
            TestEntry(glId, isTopDown, gpuBytes)
        }
        assertNull(rejected)
        assertEquals(0, glOps.genTextureCalls)
        assertTrue(glOps.uploads.isEmpty())

        // clampOversizedRg8 = true: software-downsamples 16x8 -> 8x4 via clampRg8ForUpload.
        val clamped = checkNotNull(
            cache.uploadRg8Texture(
                data = singleOversized,
                clampOversizedRg8 = true,
            ) { glId, isTopDown, gpuBytes ->
                TestEntry(glId, isTopDown, gpuBytes)
            },
        )
        assertEquals(300, clamped.glId)
        assertEquals(8 * 4 * 2L, clamped.gpuBytes)
        val clampedUpload = glOps.uploads.single { it.glId == clamped.glId }
        assertEquals(8, clampedUpload.width)
        assertEquals(4, clampedUpload.height)
        assertEquals(GLES30.GL_RG8, clampedUpload.internalFormat)
        assertEquals(GLES30.GL_RG, clampedUpload.format)

        // Both modes reuse a fitting lower mip when present in the mip chain.
        val mippedOversized = rg8TextureData(width = 16, height = 16, mipCount = 3)
        val reused = checkNotNull(
            cache.uploadRg8Texture(
                data = mippedOversized,
                clampOversizedRg8 = false,
            ) { glId, isTopDown, gpuBytes ->
                TestEntry(glId, isTopDown, gpuBytes)
            },
        )
        val reusedUploads = glOps.uploads.filter { it.glId == reused.glId }
        assertEquals(listOf(8, 4), reusedUploads.map { it.width })
        assertEquals((8 * 8 + 4 * 4) * 2L, reused.gpuBytes)
    }

    @Test
    fun `clearcoat rejects oversized single-level RG8 while transmission thickness clamps it`() {
        val oversizedData = rg8TextureData(width = 16, height = 8, mipCount = 1)

        val clearcoatOps = FakeGlOps(nextHandle = 400)
        val clearcoatCache = GlesSplitClearcoatCache(
            glOps = clearcoatOps,
            maxTextureSize = 8,
            isEs3 = true,
        )
        val clearcoatKey = SplitClearcoatKey(
            clearcoatTextureId = UUID.randomUUID(),
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = UUID.randomUUID(),
            clearcoatRoughnessTransform = TextureTransform(),
            targetMaxDimension = 16,
        )
        val clearcoatPacked = PackedClearcoatResult(
            data = oversizedData,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = oversizedData.levels[0].size.toLong(),
        )
        assertNull(clearcoatCache.getOrUpload(clearcoatKey, clearcoatPacked))
        assertEquals(0, clearcoatOps.genTextureCalls)
        assertEquals(0, clearcoatCache.size)

        val ttOps = FakeGlOps(nextHandle = 500)
        val ttCache = GlesSplitTransmissionThicknessCache(
            glOps = ttOps,
            maxTextureSize = 8,
            isEs3 = true,
        )
        val ttKey = SplitTransmissionThicknessKey(
            transmissionTextureId = UUID.randomUUID(),
            transmissionTransform = TextureTransform(),
            thicknessTextureId = UUID.randomUUID(),
            thicknessTransform = TextureTransform(),
            targetMaxDimension = 16,
        )
        val ttPacked = PackedTransmissionThicknessResult(
            data = oversizedData,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = oversizedData.levels[0].size.toLong(),
        )
        val ttEntry = checkNotNull(ttCache.getOrUpload(ttKey, ttPacked))
        assertEquals(500, ttEntry.glId)
        assertEquals(8 * 4 * 2L, ttEntry.gpuBytes)
        val ttUpload = ttOps.uploads.single { it.glId == ttEntry.glId }
        assertEquals(8, ttUpload.width)
        assertEquals(4, ttUpload.height)
    }
}
