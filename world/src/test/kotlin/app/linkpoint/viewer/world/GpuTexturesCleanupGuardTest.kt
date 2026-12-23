package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer

/**
 * Pure-Kotlin JVM unit tests verifying [GpuTextures]'s scoped exception cleanup guards across
 * media texture creation, single-level + GPU-mipmap uploads, multi-level compressed/normal mip
 * chains, and CPU-prepared sRGB mip chains without requiring native Filament JNI libraries.
 */
class GpuTexturesCleanupGuardTest {

    private class FakeTexture(val id: String) {
        var alive: Boolean = true
        var destroyCount: Int = 0
    }

    private class FakeDescriptor(val storage: ByteBuffer)

    @Test
    fun `destroyTextureOnFailure attaches secondary cleanup error via addSuppressed and preserves primary error`() {
        val primary = IllegalStateException("setImage failed")
        val secondary = RuntimeException("destroyTexture failed")

        GpuTextures.destroyTextureOnFailure(primary) {
            throw secondary
        }

        assertEquals(1, primary.suppressed.size)
        assertSame(secondary, primary.suppressed[0])
    }

    @Test
    fun `destroyTextureOnFailure with DeferredTextureDestroyQueue destroys never-bound texture immediately once`() {
        val tex = FakeTexture("never-bound")
        val queue = DeferredTextureDestroyQueue<FakeTexture>(
            isAlive = { it.alive },
            destroy = {
                it.destroyCount++
                it.alive = false
            },
        )
        val primary = IllegalStateException("upload error")

        GpuTextures.destroyTextureOnFailure(primary) {
            val _ = queue.destroyImmediately(tex)
        }
        GpuTextures.destroyTextureOnFailure(primary) {
            val _ = queue.destroyImmediately(tex)
        }

        assertEquals(1, tex.destroyCount)
        assertEquals(0, queue.pendingCount)
        assertEquals(0, primary.suppressed.size)
    }

    @Test
    fun `uploadLevel0Texture destroys texture when createDescriptor throws without releasing uncreated descriptor`() {
        val tex = FakeTexture("media-clear-desc-fail")
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        var setImageCalled = false
        var releaseCalls = 0
        var destroyedTex: FakeTexture? = null
        var destroyCount = 0

        try {
            val _ = GpuTextures.uploadLevel0Texture<FakeTexture, FakeDescriptor>(
                texture = tex,
                generateGpuMipmaps = false,
                createDescriptor = { throw IllegalStateException("descriptor alloc failed") },
                setImage = { _, _ -> setImageCalled = true },
                releaseDescriptorStorage = { releaseCalls++ },
                generateMipmaps = {},
                destroyTexture = { failed, err ->
                    destroyedTex = failed
                    destroyCount++
                    GpuTextures.destroyTextureOnFailure(err) {
                        failed.destroyCount++
                        failed.alive = false
                    }
                },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("descriptor alloc failed", expected.message)
        }

        assertEquals(false, setImageCalled)
        assertEquals(0, releaseCalls)
        assertEquals(0, pool.pooledCount)
        assertSame(tex, destroyedTex)
        assertEquals(1, destroyCount)
        assertEquals(1, tex.destroyCount)
    }

    @Test
    fun `uploadLevel0Texture destroys texture and releases staging slab once when setImage throws`() {
        val tex = FakeTexture("media-clear-setimage-fail")
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        var generateMipmapsCalled = false
        var destroyCount = 0

        try {
            val _ = GpuTextures.uploadLevel0Texture(
                texture = tex,
                generateGpuMipmaps = true,
                createDescriptor = { FakeDescriptor(pool.acquire(128)) },
                setImage = { _, _ -> throw IllegalStateException("setImage failed") },
                releaseDescriptorStorage = { desc -> pool.release(desc.storage) },
                generateMipmaps = { generateMipmapsCalled = true },
                destroyTexture = { failed, err ->
                    destroyCount++
                    GpuTextures.destroyTextureOnFailure(err) {
                        failed.destroyCount++
                        failed.alive = false
                    }
                },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("setImage failed", expected.message)
        }

        assertEquals(false, generateMipmapsCalled)
        assertEquals(1, destroyCount)
        assertEquals(1, tex.destroyCount)
        assertEquals(1, pool.pooledCount)
        assertEquals(128L, pool.pooledBytes)
    }

    @Test
    fun `uploadLevel0Texture destroys texture when generateMipmaps throws without double-releasing accepted slab`() {
        val tex = FakeTexture("gpu-mipmap-fail")
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        var acceptedSlab: ByteBuffer? = null
        var releaseCalls = 0
        var destroyCount = 0

        try {
            val _ = GpuTextures.uploadLevel0Texture(
                texture = tex,
                generateGpuMipmaps = true,
                createDescriptor = { FakeDescriptor(pool.acquire(256)) },
                setImage = { _, desc -> acceptedSlab = desc.storage },
                releaseDescriptorStorage = { desc ->
                    releaseCalls++
                    pool.release(desc.storage)
                },
                generateMipmaps = { throw IllegalStateException("generateMipmaps failed") },
                destroyTexture = { failed, err ->
                    destroyCount++
                    GpuTextures.destroyTextureOnFailure(err) {
                        failed.destroyCount++
                        failed.alive = false
                    }
                },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("generateMipmaps failed", expected.message)
        }

        assertTrue(acceptedSlab != null)
        assertEquals(1, destroyCount)
        assertEquals(1, tex.destroyCount)
        assertEquals(0, releaseCalls)
        assertEquals(0, pool.pooledCount)
    }

    @Test
    fun `uploadMipLevelsTexture failing at level k releases only level k slab and destroys texture once`() {
        val tex = FakeTexture("compressed-mip-fail")
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val acceptedLevels = mutableListOf<Int>()
        val releasedSlabs = mutableListOf<ByteBuffer>()
        val createdSlabs = mutableListOf<ByteBuffer>()
        var destroyCount = 0

        try {
            val _ = GpuTextures.uploadMipLevelsTexture(
                texture = tex,
                levelCount = 4,
                createDescriptor = { level ->
                    val slab = pool.acquire(64 shl level)
                    createdSlabs.add(slab)
                    FakeDescriptor(slab)
                },
                setImage = { _, level, _ ->
                    if (level == 2) {
                        throw IllegalStateException("mip 2 setImage failed")
                    }
                    acceptedLevels.add(level)
                },
                releaseDescriptorStorage = { desc ->
                    releasedSlabs.add(desc.storage)
                    pool.release(desc.storage)
                },
                destroyTexture = { failed, err ->
                    destroyCount++
                    GpuTextures.destroyTextureOnFailure(err) {
                        failed.destroyCount++
                        failed.alive = false
                    }
                },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("mip 2 setImage failed", expected.message)
        }

        assertEquals(listOf(0, 1), acceptedLevels)
        assertEquals(3, createdSlabs.size)
        assertEquals(1, releasedSlabs.size)
        assertSame(createdSlabs[2], releasedSlabs[0])
        assertEquals(1, pool.pooledCount)
        assertEquals(256L, pool.pooledBytes)
        assertEquals(1, destroyCount)
        assertEquals(1, tex.destroyCount)
    }

    @Test
    fun `uploadMipLevelsTexture failing in createDescriptor at level k does not release previously accepted levels`() {
        val tex = FakeTexture("normal-mip-desc-fail")
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val acceptedLevels = mutableListOf<Int>()
        var releaseCalls = 0
        var destroyCount = 0

        try {
            val _ = GpuTextures.uploadMipLevelsTexture(
                texture = tex,
                levelCount = 3,
                createDescriptor = { level ->
                    if (level == 1) {
                        throw IllegalStateException("mip 1 descriptor failed")
                    }
                    FakeDescriptor(pool.acquire(128))
                },
                setImage = { _, level, _ -> acceptedLevels.add(level) },
                releaseDescriptorStorage = { desc ->
                    releaseCalls++
                    pool.release(desc.storage)
                },
                destroyTexture = { failed, err ->
                    destroyCount++
                    GpuTextures.destroyTextureOnFailure(err) {
                        failed.destroyCount++
                        failed.alive = false
                    }
                },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("mip 1 descriptor failed", expected.message)
        }

        assertEquals(listOf(0), acceptedLevels)
        assertEquals(0, releaseCalls)
        assertEquals(0, pool.pooledCount)
        assertEquals(1, destroyCount)
        assertEquals(1, tex.destroyCount)
    }

    @Test
    fun `uploadPreparedMipLevelsTexture destroys texture when buildSrgbMipChain throws`() {
        val tex = FakeTexture("cpu-srgb-prep-fail")
        var destroyCount = 0
        var setImageCalled = false

        try {
            val _ = GpuTextures.uploadPreparedMipLevelsTexture<FakeTexture, List<ByteArray>, FakeDescriptor>(
                texture = tex,
                prepareLevels = { throw IllegalArgumentException("bad sRGB source") },
                levelCountOf = { it.size },
                createDescriptor = { _, _ -> throw AssertionError("must not be called") },
                setImage = { _, _, _ -> setImageCalled = true },
                releaseDescriptorStorage = { throw AssertionError("must not be called") },
                destroyTexture = { failed, err ->
                    destroyCount++
                    GpuTextures.destroyTextureOnFailure(err) {
                        failed.destroyCount++
                        failed.alive = false
                    }
                },
            )
            fail("Expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertEquals("bad sRGB source", expected.message)
        }

        assertEquals(false, setImageCalled)
        assertEquals(1, destroyCount)
        assertEquals(1, tex.destroyCount)
    }

    @Test
    fun `uploadPreparedMipLevelsTexture releases only failing mip slab and preserves suppressed destroy error`() {
        val tex = FakeTexture("cpu-srgb-mip-fail")
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val destroyErr = RuntimeException("engine.destroyTexture failed")
        val createdSlabs = mutableListOf<ByteBuffer>()
        val releasedSlabs = mutableListOf<ByteBuffer>()

        try {
            val _ = GpuTextures.uploadPreparedMipLevelsTexture(
                texture = tex,
                prepareLevels = { listOf(ByteArray(128), ByteArray(64)) },
                levelCountOf = { it.size },
                createDescriptor = { levels, level ->
                    val slab = pool.acquire(levels[level].size)
                    createdSlabs.add(slab)
                    FakeDescriptor(slab)
                },
                setImage = { _, level, _ ->
                    if (level == 1) {
                        throw IllegalStateException("cpu mip 1 setImage failed")
                    }
                },
                releaseDescriptorStorage = { desc ->
                    releasedSlabs.add(desc.storage)
                    pool.release(desc.storage)
                },
                destroyTexture = { _, err ->
                    GpuTextures.destroyTextureOnFailure(err) {
                        throw destroyErr
                    }
                },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("cpu mip 1 setImage failed", expected.message)
            assertEquals(1, expected.suppressed.size)
            assertSame(destroyErr, expected.suppressed[0])
        }

        assertEquals(2, createdSlabs.size)
        assertEquals(1, releasedSlabs.size)
        assertSame(createdSlabs[1], releasedSlabs[0])
        assertEquals(1, pool.pooledCount)
        assertEquals(64L, pool.pooledBytes)
    }

    @Test
    fun `uploadLevel0Texture and uploadMipLevelsTexture do not destroy texture on success`() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val tex0 = FakeTexture("ok-level0")
        var generated = false

        val result0 = GpuTextures.uploadLevel0Texture(
            texture = tex0,
            generateGpuMipmaps = true,
            createDescriptor = { FakeDescriptor(pool.acquire(128)) },
            setImage = { _, _ -> },
            releaseDescriptorStorage = { desc -> pool.release(desc.storage) },
            generateMipmaps = { generated = true },
            destroyTexture = { _, _ -> fail("must not destroy on success") },
        )

        assertSame(tex0, result0)
        assertTrue(generated)
        assertEquals(0, tex0.destroyCount)
        assertEquals(0, pool.pooledCount)

        val texMips = FakeTexture("ok-mips")
        var uploadedLevels = 0
        val resultMips = GpuTextures.uploadMipLevelsTexture(
            texture = texMips,
            levelCount = 3,
            createDescriptor = { FakeDescriptor(pool.acquire(64)) },
            setImage = { _, _, _ -> uploadedLevels++ },
            releaseDescriptorStorage = { desc -> pool.release(desc.storage) },
            destroyTexture = { _, _ -> fail("must not destroy on success") },
        )

        assertSame(texMips, resultMips)
        assertEquals(3, uploadedLevels)
        assertEquals(0, texMips.destroyCount)
        assertEquals(0, pool.pooledCount)
    }
}
