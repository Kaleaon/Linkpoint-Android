package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.FilamentPreparationConfig
import app.linkpoint.viewer.world.shared.PreparedFilamentPixelFormat
import app.linkpoint.viewer.world.shared.PreparedFilamentTexture
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureStreamer
import app.linkpoint.viewer.world.shared.TextureColorSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Pure-JVM unit tests verifying that [GlesTextureCache] enables off-thread [SharedTextureStreamer]
 * preparation and consumes pre-built top-down sRGB mip chains and RGB565 buffers across OpenGL ES
 * 2.0 and OpenGL ES 3.0 profiles without GL-thread RGB565 packing or gamma-space `glGenerateMipmap`.
 */
class GlesPreparedTextureUploadTest {
    private val dummyHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private data class RecordedTexImage2D(
        val level: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
        val payload: ByteArray,
    )

    private class RecordingGlesTextureGlOps(
        private var nextHandle: Int = 100,
    ) : GlesTextureGlOps {
        val texImage2DCalls = ArrayList<RecordedTexImage2D>()
        val texParameteriCalls = ArrayList<Pair<Int, Int>>()
        val pixelStoreiCalls = ArrayList<Pair<Int, Int>>()
        var generateMipmapCalls: Int = 0
        val deletedHandles = ArrayList<Int>()

        override fun glGenTexture(): Int = nextHandle++

        override fun glDeleteTexture(glId: Int) {
            val _ = deletedHandles.add(glId)
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) = Unit

        override fun glTexParameteri(target: Int, pname: Int, param: Int) {
            val _ = texParameteriCalls.add(pname to param)
        }

        override fun glPixelStorei(pname: Int, param: Int) {
            val _ = pixelStoreiCalls.add(pname to param)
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
            val dup = pixels.duplicate()
            val bytes = ByteArray(dup.remaining())
            val _ = dup.get(bytes)
            val _ = texImage2DCalls.add(
                RecordedTexImage2D(
                    level = level,
                    internalFormat = internalFormat,
                    width = width,
                    height = height,
                    format = format,
                    type = type,
                    payload = bytes,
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

        override fun glGenerateMipmap(target: Int) {
            generateMipmapCalls++
        }

        override fun glGetError(): Int = GLES20.GL_NO_ERROR

        fun reset() {
            texImage2DCalls.clear()
            texParameteriCalls.clear()
            pixelStoreiCalls.clear()
            generateMipmapCalls = 0
            deletedHandles.clear()
        }
    }

    private fun makeBottomUpRgbaData(
        width: Int,
        height: Int,
        usage: TextureUsage = TextureUsage.SRGB_COLOR,
        hasAlpha: Boolean = false,
    ): TextureData {
        val rgba = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = (y * width + x) * 4
                rgba[i] = ((x * 37 + y * 13) and 0xFF).toByte()
                rgba[i + 1] = ((x * 17 + y * 29) and 0xFF).toByte()
                rgba[i + 2] = ((x * 53 + y * 7) and 0xFF).toByte()
                rgba[i + 3] = if (hasAlpha) 180.toByte() else 255.toByte()
            }
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = hasAlpha,
            levels = listOf(rgba),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = usage,
            isTopDown = false,
        )
    }

    private fun compactBudgetSnapshot(preferRgb565: Boolean): AdaptiveFrameGovernor.BudgetSnapshot = AdaptiveFrameGovernor().currentSnapshot.copy(
        preferCompactOpaqueRgb565 = preferRgb565,
    )

    @Test
    fun initAndBeginFrameEnableOffThreadPreparationForEs2AndEs3() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val es3Pool = SharedRenderResourcePool()
        val es2Pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val es3Cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = es3Pool,
                blockCompressor = null,
                glOps = RecordingGlesTextureGlOps(),
            )
            val es3InitCfg = es3Pool.textureStreamer.currentFilamentPreparationConfig()
            assertTrue(es3InitCfg.enabled)
            assertTrue(es3InitCfg.supportsSrgb8A8)
            assertTrue(es3InitCfg.supportsRgb565)
            assertFalse(es3InitCfg.preferCompactOpaqueRgb565)

            es3Cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val es3CompactCfg = es3Pool.textureStreamer.currentFilamentPreparationConfig()
            assertTrue(es3CompactCfg.enabled)
            assertTrue(es3CompactCfg.supportsSrgb8A8)
            assertTrue(es3CompactCfg.supportsRgb565)
            assertTrue(es3CompactCfg.preferCompactOpaqueRgb565)

            val es2Cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                sharedPool = es2Pool,
                blockCompressor = null,
                glOps = RecordingGlesTextureGlOps(),
            )
            val es2InitCfg = es2Pool.textureStreamer.currentFilamentPreparationConfig()
            assertTrue(es2InitCfg.enabled)
            assertFalse(es2InitCfg.supportsSrgb8A8)
            assertTrue(es2InitCfg.supportsRgb565)
            assertFalse(es2InitCfg.preferCompactOpaqueRgb565)

            es2Cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val es2CompactCfg = es2Pool.textureStreamer.currentFilamentPreparationConfig()
            assertTrue(es2CompactCfg.enabled)
            assertFalse(es2CompactCfg.supportsSrgb8A8)
            assertTrue(es2CompactCfg.supportsRgb565)
            assertTrue(es2CompactCfg.preferCompactOpaqueRgb565)
        } finally {
            es3Pool.shutdown()
            es2Pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun pooledSrgbRgb565UploadConsumesPrebuiltMipChainWithStrippedRawLevels() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))

            val raw = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val prepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertTrue(prepared.isCompactedRgb565)
            assertTrue(prepared.hasFullMipChain)
            assertEquals(5, prepared.levels.size)

            val stripped = SharedTextureStreamer.stripRawLevels(raw)
            assertTrue(stripped.levels.isEmpty())
            val id = UUID.randomUUID()
            val _ = pool.putTexture(id, stripped, prepared)

            val uploaded = cache.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(uploaded)
            assertTrue(uploaded!!.glId > 0)
            assertTrue(uploaded.isTopDown)
            assertTrue(cache.isTopDownGlId(uploaded.glId))
            assertFalse("RGB565 must keep isSrgb = false for manual shader decode", uploaded.isSrgb)
            assertFalse(cache.isSrgbGlId(uploaded.glId))
            assertEquals(16, uploaded.width)
            assertEquals(16, uploaded.height)

            assertEquals("Pre-built sRGB mip chain must not call glGenerateMipmap", 0, glOps.generateMipmapCalls)
            assertEquals(5, glOps.texImage2DCalls.size)
            for (level in 0 until 5) {
                val call = glOps.texImage2DCalls[level]
                assertEquals(level, call.level)
                assertEquals(GLES20.GL_RGB, call.internalFormat)
                assertEquals(GLES20.GL_RGB, call.format)
                assertEquals(GLES20.GL_UNSIGNED_SHORT_5_6_5, call.type)
                assertArrayEquals(prepared.levels[level], call.payload)
            }
            assertEquals(
                listOf(
                    GLES20.GL_UNPACK_ALIGNMENT to 2,
                    GLES20.GL_UNPACK_ALIGNMENT to 1,
                ),
                glOps.pixelStoreiCalls,
            )
            assertTrue(
                glOps.texParameteriCalls.contains(
                    GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR_MIPMAP_LINEAR,
                ),
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun pooledEs2SrgbRgba8UploadConsumesPrebuiltMipChainWithoutGenerateMipmap() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = false))

            val raw = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.SRGB_COLOR)
            val prepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = false,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertFalse(prepared.isCompactedRgb565)
            assertTrue(prepared.hasFullMipChain)
            assertEquals(4, prepared.levels.size)

            val id = UUID.randomUUID()
            val _ = pool.putTexture(id, SharedTextureStreamer.stripRawLevels(raw), prepared)

            val uploaded = cache.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(uploaded)
            assertTrue(uploaded!!.isTopDown)
            assertFalse(uploaded.isSrgb)
            assertEquals(0, glOps.generateMipmapCalls)
            assertEquals(4, glOps.texImage2DCalls.size)
            for (level in 0 until 4) {
                val call = glOps.texImage2DCalls[level]
                assertEquals(level, call.level)
                assertEquals(GLES20.GL_RGBA, call.internalFormat)
                assertEquals(GLES20.GL_RGBA, call.format)
                assertEquals(GLES20.GL_UNSIGNED_BYTE, call.type)
                assertArrayEquals(prepared.levels[level], call.payload)
            }
            assertEquals(listOf(GLES20.GL_UNPACK_ALIGNMENT to 1), glOps.pixelStoreiCalls)
            assertFalse(
                "ES 2.0 must never set GL_TEXTURE_MAX_LEVEL",
                glOps.texParameteriCalls.any { it.first == GLES30.GL_TEXTURE_MAX_LEVEL },
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun pooledEs3Srgb8Alpha8AndLinearSingleLevelPreparedUploadsSetTopDownAndSrgb() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = false))

            val srgbRaw = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val srgbPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbRaw,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertEquals(1, srgbPrepared.levels.size)
            assertFalse(srgbPrepared.hasFullMipChain)

            val srgbId = UUID.randomUUID()
            val _ = pool.putTexture(srgbId, SharedTextureStreamer.stripRawLevels(srgbRaw), srgbPrepared)
            val srgbTex = cache.get(srgbId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(srgbTex)
            assertTrue(srgbTex!!.isTopDown)
            assertTrue(srgbTex.isSrgb)
            assertEquals(1, glOps.texImage2DCalls.size)
            assertEquals(GLES30.GL_SRGB8_ALPHA8, glOps.texImage2DCalls[0].internalFormat)
            assertArrayEquals(srgbPrepared.levels[0], glOps.texImage2DCalls[0].payload)
            assertEquals(1, glOps.generateMipmapCalls)

            glOps.reset()
            val linRaw = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.LINEAR_DATA)
            val linPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = linRaw,
                allowCompactRgb565 = false,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertEquals(1, linPrepared.levels.size)

            val linId = UUID.randomUUID()
            val _ = pool.putTexture(linId, SharedTextureStreamer.stripRawLevels(linRaw), linPrepared)
            val linTex = cache.get(linId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull(linTex)
            assertTrue(linTex!!.isTopDown)
            assertFalse(linTex.isSrgb)
            assertEquals(1, glOps.texImage2DCalls.size)
            assertEquals(GLES20.GL_RGBA, glOps.texImage2DCalls[0].internalFormat)
            assertArrayEquals(linPrepared.levels[0], glOps.texImage2DCalls[0].payload)
            assertEquals(1, glOps.generateMipmapCalls)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun planPreparedUncompressedUploadHandlesOversizedEs2NpotAndPartialChains() {
        val raw64 = makeBottomUpRgbaData(width = 64, height = 64, usage = TextureUsage.SRGB_COLOR)
        val fullRgb565 = SharedTextureStreamer.prepareFilamentTexture(
            decoded = raw64,
            allowCompactRgb565 = true,
            config = FilamentPreparationConfig(
                preferCompactOpaqueRgb565 = true,
                supportsSrgb8A8 = true,
                supportsRgb565 = true,
                enabled = true,
            ),
        )!!
        // Oversized 64x64 texture with maxTextureSize=32 selects mip level 1 (32x32, 6 remaining levels).
        val oversizedPlan = GlesTextureCache.planPreparedUncompressedUpload(
            data = SharedTextureStreamer.stripRawLevels(raw64),
            prepared = fullRgb565,
            useRgb565 = true,
            maxTextureSize = 32,
            isEs3 = true,
        )
        assertNotNull(oversizedPlan)
        assertEquals(1, oversizedPlan!!.startLevel)
        assertEquals(32, oversizedPlan.uploadWidth)
        assertEquals(32, oversizedPlan.uploadHeight)
        assertEquals(6, oversizedPlan.levelsToUpload)
        assertTrue(oversizedPlan.usePrebuiltMipChain)
        assertFalse(oversizedPlan.generateGpuMipmaps)
        assertTrue(oversizedPlan.useMipmapFilter)
        assertNull(oversizedPlan.maxLevelToSet)

        // ES 2.0 NPOT texture falls back to level 0 with GL_CLAMP_TO_EDGE and GL_LINEAR.
        val rawNpot = makeBottomUpRgbaData(width = 48, height = 32, usage = TextureUsage.SRGB_COLOR)
        val npotPrepared = SharedTextureStreamer.prepareFilamentTexture(
            decoded = rawNpot,
            allowCompactRgb565 = true,
            config = FilamentPreparationConfig(
                preferCompactOpaqueRgb565 = false,
                supportsSrgb8A8 = false,
                supportsRgb565 = true,
                enabled = true,
            ),
        )!!
        val es2NpotPlan = GlesTextureCache.planPreparedUncompressedUpload(
            data = SharedTextureStreamer.stripRawLevels(rawNpot),
            prepared = npotPrepared,
            useRgb565 = false,
            maxTextureSize = 2048,
            isEs3 = false,
        )
        assertNotNull(es2NpotPlan)
        assertEquals(1, es2NpotPlan!!.levelsToUpload)
        assertEquals(GlesTextureCache.GL_CLAMP_TO_EDGE_ENUM, es2NpotPlan.wrapMode)
        assertFalse(es2NpotPlan.useMipmapFilter)
        assertFalse(es2NpotPlan.generateGpuMipmaps)
        assertNull(es2NpotPlan.maxLevelToSet)

        // Partial mip chain: ES 3.0 sets GL_TEXTURE_MAX_LEVEL = levels - 1; ES 2.0 clamps to level 0.
        val partialPrepared = PreparedFilamentTexture(
            format = PreparedFilamentPixelFormat.RGB565,
            levels = fullRgb565.levels.take(3),
            isCompactedRgb565 = true,
            hasFullMipChain = true,
            isSrgbMipped = true,
        )
        val es3Partial = GlesTextureCache.planPreparedUncompressedUpload(
            data = SharedTextureStreamer.stripRawLevels(raw64),
            prepared = partialPrepared,
            useRgb565 = true,
            maxTextureSize = 2048,
            isEs3 = true,
        )
        assertNotNull(es3Partial)
        assertEquals(3, es3Partial!!.levelsToUpload)
        assertTrue(es3Partial.useMipmapFilter)
        assertEquals(2, es3Partial.maxLevelToSet)

        val es2Partial = GlesTextureCache.planPreparedUncompressedUpload(
            data = SharedTextureStreamer.stripRawLevels(raw64),
            prepared = partialPrepared,
            useRgb565 = true,
            maxTextureSize = 2048,
            isEs3 = false,
        )
        assertNotNull(es2Partial)
        assertEquals(1, es2Partial!!.levelsToUpload)
        assertFalse(es2Partial.useMipmapFilter)
        assertNull(es2Partial.maxLevelToSet)
    }

    @Test
    fun directUploadAndMismatchedPreparedCompactionFallBackCleanly() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )
            // 1. Direct upload without prepared buffers (raw bottom-up levels present) falls back cleanly.
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val raw1 = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.SRGB_COLOR)
            val directId = UUID.randomUUID()
            val _ = pool.putTexture(directId, raw1, filamentPrepared = null)
            val directTex = cache.get(directId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(directTex)
            assertFalse("Fallback bottom-up upload must keep isTopDown = false", directTex!!.isTopDown)
            assertFalse(directTex.isSrgb)
            assertEquals(1, glOps.texImage2DCalls.size)
            assertEquals(GLES20.GL_UNSIGNED_SHORT_5_6_5, glOps.texImage2DCalls[0].type)
            assertArrayEquals(TextureOps.packRgb565(raw1.levels[0], 64), glOps.texImage2DCalls[0].payload)
            assertEquals(1, glOps.generateMipmapCalls)

            // 2. Mismatched prepared compaction (prepared RGB565, now requesting RGBA8) with raw levels falls back cleanly.
            glOps.reset()
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = false))
            val raw2 = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.SRGB_COLOR)
            val mismatchedPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw2,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            val mismatchId = UUID.randomUUID()
            val _ = pool.putTexture(mismatchId, raw2, mismatchedPrepared)
            val fallbackTex = cache.get(mismatchId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(fallbackTex)
            assertFalse(fallbackTex!!.isTopDown)
            assertTrue(fallbackTex.isSrgb)
            assertEquals(1, glOps.texImage2DCalls.size)
            assertEquals(GLES30.GL_SRGB8_ALPHA8, glOps.texImage2DCalls[0].internalFormat)
            assertArrayEquals(raw2.levels[0], glOps.texImage2DCalls[0].payload)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun linearSlotRejectsSrgbMippedPreparedChainInPlannerAndCompatibility() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = RecordingGlesTextureGlOps(),
            )
            val raw = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val stripped = SharedTextureStreamer.stripRawLevels(raw)

            // 1. CPU-built sRGB-mipped RGBA8 chain must be rejected for a LINEAR slot.
            val srgbMippedRgba = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw,
                allowCompactRgb565 = false,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = false,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertTrue(srgbMippedRgba.hasFullMipChain)
            assertTrue(srgbMippedRgba.isSrgbMipped)
            assertFalse(srgbMippedRgba.isCompactedRgb565)

            assertNull(
                "planPreparedUncompressedUpload must reject sRGB-mipped RGBA8 chain for LINEAR slot",
                GlesTextureCache.planPreparedUncompressedUpload(
                    data = stripped,
                    prepared = srgbMippedRgba,
                    useRgb565 = false,
                    maxTextureSize = 2048,
                    isEs3 = true,
                    colorSpace = TextureColorSpace.LINEAR,
                ),
            )
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = false))
            val rgbaEntry = pool.putTexture(UUID.randomUUID(), stripped, srgbMippedRgba)
            assertFalse(
                "isUploadCompatible must reject sRGB-mipped RGBA8 chain for LINEAR slot",
                cache.isUploadCompatible(stripped, rgbaEntry, TextureColorSpace.LINEAR, allowCompactRgb565 = false),
            )

            // 2. CPU-built sRGB-mipped RGB565 chain must also be rejected for a LINEAR slot.
            val srgbMippedRgb565 = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertTrue(srgbMippedRgb565.hasFullMipChain)
            assertTrue(srgbMippedRgb565.isSrgbMipped)
            assertTrue(srgbMippedRgb565.isCompactedRgb565)

            assertNull(
                "planPreparedUncompressedUpload must reject sRGB-mipped RGB565 chain for LINEAR slot",
                GlesTextureCache.planPreparedUncompressedUpload(
                    data = stripped,
                    prepared = srgbMippedRgb565,
                    useRgb565 = true,
                    maxTextureSize = 2048,
                    isEs3 = true,
                    colorSpace = TextureColorSpace.LINEAR,
                ),
            )
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val rgb565Entry = pool.putTexture(UUID.randomUUID(), stripped, srgbMippedRgb565)
            assertFalse(
                "isUploadCompatible must reject sRGB-mipped RGB565 chain for LINEAR slot",
                cache.isUploadCompatible(stripped, rgb565Entry, TextureColorSpace.LINEAR, allowCompactRgb565 = true),
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun srgbSlotOnEs2OrRgb565RequiresFullSrgbMipChainForDirectPreparedUpload() {
        val raw = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
        val stripped = SharedTextureStreamer.stripRawLevels(raw)
        val level0Rgba = TextureOps.flipRgbaVertical(raw.levels[0], 16, 16)
        val level0Rgb565 = TextureOps.flipAndPackRgb565NativeOrder(raw.levels[0], 16, 16)

        // Single-level RGBA8 (hasFullMipChain = false) rejected for ES 2.0 SRGB POT slot.
        val singleLevelRgba = PreparedFilamentTexture(
            format = PreparedFilamentPixelFormat.RGBA8,
            levels = listOf(level0Rgba),
            isCompactedRgb565 = false,
            hasFullMipChain = false,
            isSrgbMipped = false,
        )
        assertNull(
            "ES 2.0 SRGB slot must reject single-level prepared RGBA8 instead of calling glGenerateMipmap",
            GlesTextureCache.planPreparedUncompressedUpload(
                data = stripped,
                prepared = singleLevelRgba,
                useRgb565 = false,
                maxTextureSize = 2048,
                isEs3 = false,
                colorSpace = TextureColorSpace.SRGB,
            ),
        )

        // Multi-level RGBA8 with isSrgbMipped = false rejected for ES 2.0 SRGB POT slot.
        val fullRgbaChain = TextureOps.buildSrgbMipChain(raw.levels[0], 16, 16, flipSourceVertically = true, packRgb565 = false)
        val linearMippedRgba = PreparedFilamentTexture(
            format = PreparedFilamentPixelFormat.RGBA8,
            levels = fullRgbaChain,
            isCompactedRgb565 = false,
            hasFullMipChain = true,
            isSrgbMipped = false,
        )
        assertNull(
            "ES 2.0 SRGB slot must reject non-sRGB-mipped prepared RGBA8 chain",
            GlesTextureCache.planPreparedUncompressedUpload(
                data = stripped,
                prepared = linearMippedRgba,
                useRgb565 = false,
                maxTextureSize = 2048,
                isEs3 = false,
                colorSpace = TextureColorSpace.SRGB,
            ),
        )

        // Full sRGB-mipped RGBA8 chain accepted for ES 2.0 SRGB POT slot.
        val validEs2Srgb = PreparedFilamentTexture(
            format = PreparedFilamentPixelFormat.RGBA8,
            levels = fullRgbaChain,
            isCompactedRgb565 = false,
            hasFullMipChain = true,
            isSrgbMipped = true,
        )
        assertNotNull(
            GlesTextureCache.planPreparedUncompressedUpload(
                data = stripped,
                prepared = validEs2Srgb,
                useRgb565 = false,
                maxTextureSize = 2048,
                isEs3 = false,
                colorSpace = TextureColorSpace.SRGB,
            ),
        )

        // Single-level RGB565 and non-sRGB-mipped RGB565 rejected for ES 3.0 SRGB RGB565 slot.
        val singleLevelRgb565 = PreparedFilamentTexture(
            format = PreparedFilamentPixelFormat.RGB565,
            levels = listOf(level0Rgb565),
            isCompactedRgb565 = true,
            hasFullMipChain = false,
            isSrgbMipped = false,
        )
        assertNull(
            "RGB565 SRGB slot must reject single-level prepared RGB565",
            GlesTextureCache.planPreparedUncompressedUpload(
                data = stripped,
                prepared = singleLevelRgb565,
                useRgb565 = true,
                maxTextureSize = 2048,
                isEs3 = true,
                colorSpace = TextureColorSpace.SRGB,
            ),
        )
        val fullRgb565Chain = TextureOps.buildSrgbMipChain(raw.levels[0], 16, 16, flipSourceVertically = true, packRgb565 = true)
        val linearMippedRgb565 = PreparedFilamentTexture(
            format = PreparedFilamentPixelFormat.RGB565,
            levels = fullRgb565Chain,
            isCompactedRgb565 = true,
            hasFullMipChain = true,
            isSrgbMipped = false,
        )
        assertNull(
            "RGB565 SRGB slot must reject non-sRGB-mipped prepared RGB565 chain",
            GlesTextureCache.planPreparedUncompressedUpload(
                data = stripped,
                prepared = linearMippedRgb565,
                useRgb565 = true,
                maxTextureSize = 2048,
                isEs3 = true,
                colorSpace = TextureColorSpace.SRGB,
            ),
        )

        // Full sRGB-mipped RGB565 chain accepted for ES 3.0 SRGB RGB565 slot.
        val validRgb565Srgb = PreparedFilamentTexture(
            format = PreparedFilamentPixelFormat.RGB565,
            levels = fullRgb565Chain,
            isCompactedRgb565 = true,
            hasFullMipChain = true,
            isSrgbMipped = true,
        )
        assertNotNull(
            GlesTextureCache.planPreparedUncompressedUpload(
                data = stripped,
                prepared = validRgb565Srgb,
                useRgb565 = true,
                maxTextureSize = 2048,
                isEs3 = true,
                colorSpace = TextureColorSpace.SRGB,
            ),
        )
    }

    @Test
    fun togglingPreferCompactRgb565FalseToTrueReusesStrippedLosslessRgba8WithoutReDecode() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            // Prepare stripped lossless top-down RGBA8 while preferCompactOpaqueRgb565 = false.
            val srgbRaw = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val srgbPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbRaw,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertFalse(srgbPrepared.isCompactedRgb565)
            val srgbStripped = SharedTextureStreamer.stripRawLevels(srgbRaw)
            assertTrue(srgbStripped.levels.isEmpty())
            val srgbId = UUID.randomUUID()
            val srgbEntry = pool.putTexture(srgbId, srgbStripped, srgbPrepared)

            // Toggle preferCompactOpaqueRgb565 -> true.
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            assertTrue(
                "Stripped lossless RGBA8 entry must remain compatible when RGB565 compaction turns on",
                cache.isUploadCompatible(srgbStripped, srgbEntry, TextureColorSpace.SRGB, allowCompactRgb565 = true),
            )

            val uploadedSrgb = cache.get(srgbId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull("Expected lossless RGBA8 level-0 fallback upload to succeed without re-decode", uploadedSrgb)
            assertTrue(uploadedSrgb!!.glId > 0)
            assertTrue(uploadedSrgb.isTopDown)
            assertFalse(uploadedSrgb.isSrgb)
            assertEquals("SRGB RGB565 fallback must build CPU sRGB mips instead of calling glGenerateMipmap", 0, glOps.generateMipmapCalls)
            val expectedSrgbMips = TextureOps.buildSrgbMipChain(
                rgba = srgbPrepared.levels[0],
                w = 16,
                h = 16,
                flipSourceVertically = false,
                packRgb565 = true,
            )
            assertEquals(expectedSrgbMips.size, glOps.texImage2DCalls.size)
            for (level in expectedSrgbMips.indices) {
                val call = glOps.texImage2DCalls[level]
                assertEquals(level, call.level)
                assertEquals(GLES20.GL_RGB, call.internalFormat)
                assertEquals(GLES20.GL_UNSIGNED_SHORT_5_6_5, call.type)
                assertArrayEquals(expectedSrgbMips[level], call.payload)
            }
            assertNull("Fallback must not trigger a re-decode request on TextureFetcher", fetcher.requestedTargetDimension(srgbId))

            // Also verify LINEAR slot toggles false -> true cleanly via level-0 RGB565 packing + GPU mipmaps.
            glOps.reset()
            val linRaw = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA)
            val linPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = linRaw,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            val linStripped = SharedTextureStreamer.stripRawLevels(linRaw)
            val linId = UUID.randomUUID()
            val _ = pool.putTexture(linId, linStripped, linPrepared)
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val uploadedLin = cache.get(linId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = true)
            assertNotNull(uploadedLin)
            assertTrue(uploadedLin!!.isTopDown)
            assertFalse(uploadedLin.isSrgb)
            assertEquals(1, glOps.texImage2DCalls.size)
            assertEquals(GLES20.GL_UNSIGNED_SHORT_5_6_5, glOps.texImage2DCalls[0].type)
            assertArrayEquals(TextureOps.packRgb565NativeOrder(linPrepared.levels[0], 64), glOps.texImage2DCalls[0].payload)
            assertEquals(1, glOps.generateMipmapCalls)
            assertNull("Linear fallback must not trigger a re-decode request on TextureFetcher", fetcher.requestedTargetDimension(linId))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun togglingPreferCompactRgb565TrueToFalseOnStrippedRgb565RejectsAndTriggersReDecode() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val suspendingHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = awaitCancellation()

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = awaitCancellation()
            }
            val fetcher = TextureFetcher(suspendingHttp, scope, { "http://127.0.0.1:9999/asset" })
            val glOps = RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            // Prepare stripped lossy RGB565 while preferCompactOpaqueRgb565 = true.
            val raw = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val preparedRgb565 = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertTrue(preparedRgb565.isCompactedRgb565)
            val stripped = SharedTextureStreamer.stripRawLevels(raw)
            val id = UUID.randomUUID()
            val entry = pool.putTexture(id, stripped, preparedRgb565)

            // Toggle preferCompactOpaqueRgb565 -> false: lossy RGB565 must be rejected and purged for re-decode.
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = false))
            assertFalse(
                "Stripped lossy RGB565 entry must be rejected when full RGBA8 precision is required",
                cache.isUploadCompatible(stripped, entry, TextureColorSpace.SRGB, allowCompactRgb565 = true),
            )

            val result = cache.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNull("Incompatible stripped RGB565 entry must not upload when RGBA8 is required", result)
            assertNull("Incompatible stripped RGB565 entry must be purged from the shared pool", pool.peekTexture(id))
            assertTrue("Incompatible stripped RGB565 entry must not invoke glTexImage2D", glOps.texImage2DCalls.isEmpty())
            assertNotNull(
                "Purged incompatible entry must trigger a clean re-decode request",
                fetcher.requestedTargetDimension(id, TextureUsage.SRGB_COLOR),
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}
