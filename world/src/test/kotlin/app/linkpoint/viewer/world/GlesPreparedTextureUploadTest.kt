package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesTextureCompressionPolicy
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.FilamentPreparationConfig
import app.linkpoint.viewer.world.shared.PreparedFilamentPixelFormat
import app.linkpoint.viewer.world.shared.PreparedFilamentTexture
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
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
        isPreviewMip: Boolean = false,
        targetMaxDimension: Int = maxOf(width, height),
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
            isPreviewMip = isPreviewMip,
            targetMaxDimension = targetMaxDimension,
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
                // This test isolates prepared upload metadata, not wall-clock budgeting.
                clockNs = { 0L },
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
            // 1. Direct upload without prepared buffers (raw bottom-up levels present) builds CPU sRGB mips for RGB565.
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val raw1 = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.SRGB_COLOR)
            val directId = UUID.randomUUID()
            val _ = pool.putTexture(directId, raw1, filamentPrepared = null)
            val directTex = cache.get(directId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(directTex)
            assertFalse("Fallback bottom-up upload must keep isTopDown = false", directTex!!.isTopDown)
            assertFalse(directTex.isSrgb)
            val expectedDirectMips = TextureOps.buildSrgbMipChain(
                rgba = raw1.levels[0],
                w = 8,
                h = 8,
                flipSourceVertically = false,
                packRgb565 = true,
            )
            assertEquals(expectedDirectMips.size, glOps.texImage2DCalls.size)
            for (level in expectedDirectMips.indices) {
                assertEquals(level, glOps.texImage2DCalls[level].level)
                assertEquals(GLES20.GL_UNSIGNED_SHORT_5_6_5, glOps.texImage2DCalls[level].type)
                assertArrayEquals(expectedDirectMips[level], glOps.texImage2DCalls[level].payload)
            }
            assertEquals(0, glOps.generateMipmapCalls)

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
        var frameClockNs = 0L
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                clockNs = { frameClockNs },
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
            val compactBudget = compactBudgetSnapshot(preferRgb565 = true)
            cache.beginFrame(compactBudget)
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

            // The byte/count budget still permits another upload. Advancing only the
            // injected clock proves that expiration, not preparation, can defer it.
            assertTrue(cache.canAcceptForegroundUpload())
            frameClockNs += compactBudget.uploadTimeBudgetNs
            assertFalse(cache.canAcceptForegroundUpload())
            cache.beginFrame(compactBudget)
            assertTrue(cache.canAcceptForegroundUpload())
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

    private data class RecordedTexStorage2D(
        val levels: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
    )

    private data class RecordedSubImage2D(
        val level: Int,
        val xoffset: Int,
        val yoffset: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
        val payload: ByteArray,
        val viaPbo: Boolean,
        val boundPboAtCall: Int,
    )

    private data class RecordedCompressedSubImage2D(
        val level: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val imageSize: Int,
        val payload: ByteArray,
        val viaPbo: Boolean,
        val boundPboAtCall: Int,
    )

    private data class RecordedBufferData(
        val bufferId: Int,
        val size: Int,
        val usage: Int,
        val dataWasNull: Boolean,
    )

    private data class RecordedMapRange(
        val bufferId: Int,
        val offset: Int,
        val length: Int,
        val access: Int,
    )

    private class Es3RecordingGlesTextureGlOps(
        private var nextTexHandle: Int = 500,
        private var nextBufHandle: Int = 900,
    ) : GlesTextureGlOps {
        override val supportsEs3StorageAndPbo: Boolean = true

        val texStorage2DCalls = ArrayList<RecordedTexStorage2D>()
        val texImage2DCalls = ArrayList<RecordedTexImage2D>()
        val texSubImage2DCalls = ArrayList<RecordedSubImage2D>()
        val compressedTexImage2DCallCount: Int get() = compressedTexImage2DCalls
        private var compressedTexImage2DCalls: Int = 0
        val compressedTexSubImage2DCalls = ArrayList<RecordedCompressedSubImage2D>()
        val generatedBuffers = ArrayList<Int>()
        val deletedBuffers = ArrayList<Int>()
        val deletedTextures = ArrayList<Int>()
        val bufferDataCalls = ArrayList<RecordedBufferData>()
        val mapRangeCalls = ArrayList<RecordedMapRange>()
        var unmapBufferCalls: Int = 0
        var generateMipmapCalls: Int = 0
        var currentBoundPbo: Int = 0
        var glGetErrorCalls: Int = 0
        var genBufferReturnsZero: Boolean = false
        var genBufferError: Int = GLES20.GL_OUT_OF_MEMORY
        var bufferDataError: Int = GLES20.GL_NO_ERROR
        var mapBufferReturnsNull: Boolean = false
        var mapBufferError: Int = GLES20.GL_OUT_OF_MEMORY
        var unmapBufferReturnsFalse: Boolean = false
        var unmapBufferError: Int = GLES20.GL_INVALID_OPERATION
        var nextDirectCpuUploadError: Int = GLES20.GL_NO_ERROR
        var nextUploadError: Int = GLES20.GL_NO_ERROR
        val nextUploadExtraErrors = ArrayDeque<Int>()
        val queuedErrors = ArrayDeque<Int>()
        private val pboStagingBytes = HashMap<Int, ByteBuffer>()

        override fun glGenTexture(): Int = nextTexHandle++

        override fun glDeleteTexture(glId: Int) {
            val _ = deletedTextures.add(glId)
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) = Unit

        override fun glTexParameteri(target: Int, pname: Int, param: Int) = Unit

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
            val bytes = ByteArray(dup.remaining())
            val _ = dup.get(bytes)
            val _ = texImage2DCalls.add(
                RecordedTexImage2D(level, internalFormat, width, height, format, type, bytes),
            )
        }

        override fun glTexStorage2D(
            target: Int,
            levels: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
        ) {
            val _ = texStorage2DCalls.add(RecordedTexStorage2D(levels, internalFormat, width, height))
            if (nextUploadError != GLES20.GL_NO_ERROR) {
                queuedErrors.addLast(nextUploadError)
                nextUploadError = GLES20.GL_NO_ERROR
            }
            while (nextUploadExtraErrors.isNotEmpty()) {
                queuedErrors.addLast(nextUploadExtraErrors.removeFirst())
            }
        }

        override fun glTexSubImage2D(
            target: Int,
            level: Int,
            xoffset: Int,
            yoffset: Int,
            width: Int,
            height: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer,
        ) {
            val dup = pixels.duplicate()
            val bytes = ByteArray(dup.remaining())
            val _ = dup.get(bytes)
            val _ = texSubImage2DCalls.add(
                RecordedSubImage2D(
                    level = level,
                    xoffset = xoffset,
                    yoffset = yoffset,
                    width = width,
                    height = height,
                    format = format,
                    type = type,
                    payload = bytes,
                    viaPbo = false,
                    boundPboAtCall = currentBoundPbo,
                ),
            )
            if (nextDirectCpuUploadError != GLES20.GL_NO_ERROR) {
                queuedErrors.addLast(nextDirectCpuUploadError)
                nextDirectCpuUploadError = GLES20.GL_NO_ERROR
            }
        }

        override fun glTexSubImage2DOffset(
            target: Int,
            level: Int,
            xoffset: Int,
            yoffset: Int,
            width: Int,
            height: Int,
            format: Int,
            type: Int,
            offset: Int,
        ) {
            val buf = pboStagingBytes[currentBoundPbo]?.duplicate()
            val bytes = if (buf != null) {
                val _ = buf.position(offset)
                ByteArray(buf.remaining()).also { val _ = buf.get(it) }
            } else {
                ByteArray(0)
            }
            val _ = texSubImage2DCalls.add(
                RecordedSubImage2D(
                    level = level,
                    xoffset = xoffset,
                    yoffset = yoffset,
                    width = width,
                    height = height,
                    format = format,
                    type = type,
                    payload = bytes,
                    viaPbo = true,
                    boundPboAtCall = currentBoundPbo,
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
        ) {
            compressedTexImage2DCalls++
        }

        override fun glCompressedTexSubImage2D(
            target: Int,
            level: Int,
            xoffset: Int,
            yoffset: Int,
            width: Int,
            height: Int,
            format: Int,
            imageSize: Int,
            data: ByteBuffer,
        ) {
            val dup = data.duplicate()
            val bytes = ByteArray(dup.remaining())
            val _ = dup.get(bytes)
            val _ = compressedTexSubImage2DCalls.add(
                RecordedCompressedSubImage2D(
                    level = level,
                    width = width,
                    height = height,
                    format = format,
                    imageSize = imageSize,
                    payload = bytes,
                    viaPbo = false,
                    boundPboAtCall = currentBoundPbo,
                ),
            )
            if (nextDirectCpuUploadError != GLES20.GL_NO_ERROR) {
                queuedErrors.addLast(nextDirectCpuUploadError)
                nextDirectCpuUploadError = GLES20.GL_NO_ERROR
            }
        }

        override fun glCompressedTexSubImage2DOffset(
            target: Int,
            level: Int,
            xoffset: Int,
            yoffset: Int,
            width: Int,
            height: Int,
            format: Int,
            imageSize: Int,
            offset: Int,
        ) {
            val buf = pboStagingBytes[currentBoundPbo]?.duplicate()
            val bytes = if (buf != null) {
                val _ = buf.position(offset)
                ByteArray(buf.remaining()).also { val _ = buf.get(it) }
            } else {
                ByteArray(0)
            }
            val _ = compressedTexSubImage2DCalls.add(
                RecordedCompressedSubImage2D(
                    level = level,
                    width = width,
                    height = height,
                    format = format,
                    imageSize = imageSize,
                    payload = bytes,
                    viaPbo = true,
                    boundPboAtCall = currentBoundPbo,
                ),
            )
        }

        override fun glGenBuffer(): Int {
            if (genBufferReturnsZero) {
                if (genBufferError != GLES20.GL_NO_ERROR) {
                    queuedErrors.addLast(genBufferError)
                }
                return 0
            }
            val id = nextBufHandle++
            val _ = generatedBuffers.add(id)
            return id
        }

        override fun glDeleteBuffer(bufferId: Int) {
            val _ = deletedBuffers.add(bufferId)
            val _ = pboStagingBytes.remove(bufferId)
        }

        override fun glBindBuffer(target: Int, buffer: Int) {
            if (target == GLES30.GL_PIXEL_UNPACK_BUFFER) {
                currentBoundPbo = buffer
            }
        }

        override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) {
            if (target == GLES30.GL_PIXEL_UNPACK_BUFFER) {
                val _ = bufferDataCalls.add(RecordedBufferData(currentBoundPbo, size, usage, data == null))
                if (bufferDataError != GLES20.GL_NO_ERROR) {
                    queuedErrors.addLast(bufferDataError)
                    val _ = pboStagingBytes.remove(currentBoundPbo)
                    return
                }
                pboStagingBytes[currentBoundPbo] = ByteBuffer.allocate(size)
            }
        }

        override fun glMapBufferRange(target: Int, offset: Int, length: Int, access: Int): ByteBuffer? {
            if (target != GLES30.GL_PIXEL_UNPACK_BUFFER) return null
            val _ = mapRangeCalls.add(RecordedMapRange(currentBoundPbo, offset, length, access))
            if (mapBufferReturnsNull) {
                if (mapBufferError != GLES20.GL_NO_ERROR) {
                    queuedErrors.addLast(mapBufferError)
                }
                return null
            }
            val backing = pboStagingBytes[currentBoundPbo]
            if (backing == null) {
                if (mapBufferError != GLES20.GL_NO_ERROR) {
                    queuedErrors.addLast(mapBufferError)
                }
                return null
            }
            val _ = backing.clear()
            return backing
        }

        override fun glUnmapBuffer(target: Int): Boolean {
            unmapBufferCalls++
            if (target != GLES30.GL_PIXEL_UNPACK_BUFFER) return false
            if (unmapBufferReturnsFalse) {
                if (unmapBufferError != GLES20.GL_NO_ERROR) {
                    queuedErrors.addLast(unmapBufferError)
                }
                return false
            }
            return true
        }

        override fun glGenerateMipmap(target: Int) {
            generateMipmapCalls++
        }

        override fun glGetError(): Int {
            glGetErrorCalls++
            return if (queuedErrors.isNotEmpty()) queuedErrors.removeFirst() else GLES20.GL_NO_ERROR
        }

        fun resetCalls() {
            texStorage2DCalls.clear()
            texImage2DCalls.clear()
            texSubImage2DCalls.clear()
            compressedTexImage2DCalls = 0
            compressedTexSubImage2DCalls.clear()
            bufferDataCalls.clear()
            mapRangeCalls.clear()
            unmapBufferCalls = 0
            generateMipmapCalls = 0
            glGetErrorCalls = 0
        }
    }

    @Test
    fun es3ImmutableStorageAndPboUploadCoversAllFormatsAndDestroysPbos() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                compressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ASTC_4X4,
                    alphaFormat = TexturePixelFormat.ASTC_4X4,
                ),
                blockCompressor = null,
                glOps = glOps,
            )

            // 1. Raw linear RGBA8 -> GL_RGBA8 with full mip count + PBO staging.
            cache.beginFrame()
            val rawLin = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.LINEAR_DATA)
            val linId = UUID.randomUUID()
            val _ = pool.putTexture(linId, rawLin, filamentPrepared = null)
            val linTex = cache.get(linId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull(linTex)
            assertEquals(listOf(RecordedTexStorage2D(5, GLES30.GL_RGBA8, 16, 16)), glOps.texStorage2DCalls)
            assertTrue(glOps.texImage2DCalls.isEmpty())
            assertEquals(1, glOps.texSubImage2DCalls.size)
            assertTrue(glOps.texSubImage2DCalls[0].viaPbo)
            assertArrayEquals(rawLin.levels[0], glOps.texSubImage2DCalls[0].payload)
            assertEquals(1, glOps.generateMipmapCalls)
            assertEquals("PBO must be unbound after upload", 0, glOps.currentBoundPbo)
            assertEquals(1, glOps.bufferDataCalls.size)
            assertTrue(glOps.bufferDataCalls[0].dataWasNull)
            assertEquals(GLES20.GL_STREAM_DRAW, glOps.bufferDataCalls[0].usage)
            assertEquals(
                GLES30.GL_MAP_WRITE_BIT or GLES30.GL_MAP_INVALIDATE_BUFFER_BIT,
                glOps.mapRangeCalls[0].access,
            )

            // 2. Raw sRGB -> GL_SRGB8_ALPHA8.
            glOps.resetCalls()
            cache.beginFrame()
            val rawSrgb = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.SRGB_COLOR)
            val srgbId = UUID.randomUUID()
            val _ = pool.putTexture(srgbId, rawSrgb, filamentPrepared = null)
            val srgbTex = cache.get(srgbId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            assertNotNull(srgbTex)
            assertEquals(listOf(RecordedTexStorage2D(4, GLES30.GL_SRGB8_ALPHA8, 8, 8)), glOps.texStorage2DCalls)
            assertEquals(0, glOps.currentBoundPbo)

            // 3. Prepared multi-level RGB565 -> GL_RGB565 with 5 levels and no glGenerateMipmap.
            glOps.resetCalls()
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val rawRgb565 = makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val preparedRgb565 = SharedTextureStreamer.prepareFilamentTexture(
                decoded = rawRgb565,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            val rgb565Id = UUID.randomUUID()
            val _ = pool.putTexture(rgb565Id, SharedTextureStreamer.stripRawLevels(rawRgb565), preparedRgb565)
            assertNotNull(cache.get(rgb565Id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertEquals(listOf(RecordedTexStorage2D(5, GLES20.GL_RGB565, 16, 16)), glOps.texStorage2DCalls)
            assertEquals(5, glOps.texSubImage2DCalls.size)
            assertTrue(glOps.texSubImage2DCalls.all { it.viaPbo })
            assertEquals(0, glOps.generateMipmapCalls)
            assertEquals(0, glOps.currentBoundPbo)

            // 4. Normal mip chain RG8 -> GL_RG8 with 4 levels.
            glOps.resetCalls()
            cache.beginFrame()
            val rg8Levels = listOf(
                ByteArray(8 * 8 * 2) { 0x40 },
                ByteArray(4 * 4 * 2) { 0x41 },
                ByteArray(2 * 2 * 2) { 0x42 },
                ByteArray(1 * 1 * 2) { 0x43 },
            )
            val normalData = TextureData(
                width = 8,
                height = 8,
                hasAlpha = false,
                levels = rg8Levels,
                pixelFormat = TexturePixelFormat.RG8,
                usage = TextureUsage.TANGENT_NORMAL,
                isTopDown = true,
            )
            val normalId = UUID.randomUUID()
            val _ = pool.putTexture(normalId, normalData, filamentPrepared = null)
            assertNotNull(
                cache.get(
                    normalId,
                    colorSpace = TextureColorSpace.LINEAR,
                    allowCompactRgb565 = false,
                    usage = TextureUsage.TANGENT_NORMAL,
                ),
            )
            assertEquals(listOf(RecordedTexStorage2D(4, GLES30.GL_RG8, 8, 8)), glOps.texStorage2DCalls)
            assertEquals(4, glOps.texSubImage2DCalls.size)
            assertTrue(glOps.texSubImage2DCalls.all { it.viaPbo && it.format == GLES30.GL_RG })
            assertEquals(0, glOps.currentBoundPbo)

            // 5. Compressed ASTC 4x4 sRGB -> glTexStorage2D + PBO glCompressedTexSubImage2D.
            glOps.resetCalls()
            cache.beginFrame()
            val astcLevels = listOf(
                ByteArray(16 * 4) { 0x11 },
                ByteArray(16) { 0x22 },
                ByteArray(16) { 0x33 },
            )
            val astcData = TextureData(
                width = 8,
                height = 8,
                hasAlpha = true,
                levels = astcLevels,
                pixelFormat = TexturePixelFormat.ASTC_4X4,
                usage = TextureUsage.SRGB_COLOR,
                isTopDown = true,
            )
            val astcId = UUID.randomUUID()
            val _ = pool.putTexture(astcId, astcData, filamentPrepared = null)
            assertNotNull(cache.get(astcId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false))
            val expectedAstcFormat = GlesTextureCompressionPolicy.glCompressedInternalFormat(
                format = TexturePixelFormat.ASTC_4X4,
                colorSpace = TextureColorSpace.SRGB,
                isEs3 = true,
            )!!
            assertEquals(listOf(RecordedTexStorage2D(3, expectedAstcFormat, 8, 8)), glOps.texStorage2DCalls)
            assertEquals(0, glOps.compressedTexImage2DCallCount)
            assertEquals(3, glOps.compressedTexSubImage2DCalls.size)
            assertTrue(glOps.compressedTexSubImage2DCalls.all { it.viaPbo && it.format == expectedAstcFormat })
            assertArrayEquals(astcLevels[0], glOps.compressedTexSubImage2DCalls[0].payload)
            assertEquals(0, glOps.currentBoundPbo)

            // PBO ring stayed bounded at PBO_RING_SIZE and destroy() deletes every allocated PBO.
            assertEquals(GlesTextureCache.PBO_RING_SIZE, glOps.generatedBuffers.size)
            cache.destroy()
            assertEquals(glOps.generatedBuffers.toSet(), glOps.deletedBuffers.toSet())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun es3PboNullMapFallsBackToDirectCpuSubImageAndUnbindsPbo() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps().apply { mapBufferReturnsNull = true }
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                compressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ASTC_4X4,
                    alphaFormat = TexturePixelFormat.ASTC_4X4,
                ),
                blockCompressor = null,
                glOps = glOps,
            )

            cache.beginFrame()
            val raw = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA)
            val id = UUID.randomUUID()
            val _ = pool.putTexture(id, raw, filamentPrepared = null)
            assertNotNull(cache.get(id, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            assertEquals(1, glOps.texStorage2DCalls.size)
            assertEquals(1, glOps.texSubImage2DCalls.size)
            assertFalse("Null map must fall back to direct CPU glTexSubImage2D", glOps.texSubImage2DCalls[0].viaPbo)
            assertEquals(
                "PBO must be unbound before direct CPU glTexSubImage2D fallback",
                0,
                glOps.texSubImage2DCalls[0].boundPboAtCall,
            )
            assertArrayEquals(raw.levels[0], glOps.texSubImage2DCalls[0].payload)
            assertEquals(0, glOps.currentBoundPbo)

            cache.beginFrame()
            val astcData = TextureData(
                width = 4,
                height = 4,
                hasAlpha = true,
                levels = listOf(ByteArray(16) { 0x5A }),
                pixelFormat = TexturePixelFormat.ASTC_4X4,
                usage = TextureUsage.LINEAR_DATA,
                isTopDown = true,
            )
            val astcId = UUID.randomUUID()
            val _ = pool.putTexture(astcId, astcData, filamentPrepared = null)
            assertNotNull(cache.get(astcId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            assertEquals(1, glOps.compressedTexSubImage2DCalls.size)
            assertFalse(glOps.compressedTexSubImage2DCalls[0].viaPbo)
            assertEquals(0, glOps.compressedTexSubImage2DCalls[0].boundPboAtCall)
            assertArrayEquals(astcData.levels[0], glOps.compressedTexSubImage2DCalls[0].payload)
            assertEquals(0, glOps.currentBoundPbo)
            assertTrue("Queued PBO fallback errors must be drained", glOps.queuedErrors.isEmpty())

            cache.destroy()
            assertEquals(glOps.generatedBuffers.toSet(), glOps.deletedBuffers.toSet())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun es3PboFallbackDrainsQueuedPboErrorsWhilePreservingDirectCpuUploadErrors() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                compressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ASTC_4X4,
                    alphaFormat = TexturePixelFormat.ASTC_4X4,
                ),
                blockCompressor = null,
                glOps = glOps,
            )

            // 1. glGenBuffer returning 0 with GL_OUT_OF_MEMORY queued falls back cleanly for uncompressed and compressed uploads.
            glOps.genBufferReturnsZero = true
            cache.beginFrame()
            val genZeroRaw = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA)
            val genZeroRawId = UUID.randomUUID()
            val _ = pool.putTexture(genZeroRawId, genZeroRaw, filamentPrepared = null)
            val genZeroRawTex = cache.get(genZeroRawId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull("Uncompressed upload must survive glGenBuffer() == 0 with queued GL_OUT_OF_MEMORY", genZeroRawTex)
            assertTrue(glOps.deletedTextures.isEmpty())
            assertTrue(glOps.queuedErrors.isEmpty())
            assertFalse(glOps.texSubImage2DCalls.last().viaPbo)

            cache.beginFrame()
            val genZeroAstc = TextureData(
                width = 4,
                height = 4,
                hasAlpha = true,
                levels = listOf(ByteArray(16) { 0x3C }),
                pixelFormat = TexturePixelFormat.ASTC_4X4,
                usage = TextureUsage.LINEAR_DATA,
                isTopDown = true,
            )
            val genZeroAstcId = UUID.randomUUID()
            val _ = pool.putTexture(genZeroAstcId, genZeroAstc, filamentPrepared = null)
            val genZeroAstcTex = cache.get(genZeroAstcId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull("Compressed upload must survive glGenBuffer() == 0 with queued GL_OUT_OF_MEMORY", genZeroAstcTex)
            assertTrue(glOps.deletedTextures.isEmpty())
            assertTrue(glOps.queuedErrors.isEmpty())
            assertFalse(glOps.compressedTexSubImage2DCalls.last().viaPbo)

            // 2. glBufferData OOM (leaving no backing store so glMapBufferRange returns null + queues error) falls back cleanly.
            glOps.genBufferReturnsZero = false
            glOps.bufferDataError = GLES20.GL_OUT_OF_MEMORY
            cache.beginFrame()
            val oomBufRawId = UUID.randomUUID()
            val _ = pool.putTexture(oomBufRawId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(
                "Upload must survive glBufferData GL_OUT_OF_MEMORY + null map fallback",
                cache.get(oomBufRawId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false),
            )
            assertTrue(glOps.deletedTextures.isEmpty())
            assertTrue(glOps.queuedErrors.isEmpty())
            assertEquals(0, glOps.currentBoundPbo)

            // 3. glUnmapBuffer returning false with GL_INVALID_OPERATION queued falls back cleanly for uncompressed and compressed uploads.
            glOps.bufferDataError = GLES20.GL_NO_ERROR
            glOps.unmapBufferReturnsFalse = true
            cache.beginFrame()
            val unmapRawId = UUID.randomUUID()
            val _ = pool.putTexture(unmapRawId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(
                "Uncompressed upload must survive glUnmapBuffer() == false with queued GL_INVALID_OPERATION",
                cache.get(unmapRawId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false),
            )
            assertTrue(glOps.deletedTextures.isEmpty())
            assertTrue(glOps.queuedErrors.isEmpty())
            assertFalse(glOps.texSubImage2DCalls.last().viaPbo)
            assertEquals(0, glOps.currentBoundPbo)

            cache.beginFrame()
            val unmapAstcId = UUID.randomUUID()
            val _ = pool.putTexture(unmapAstcId, genZeroAstc, filamentPrepared = null)
            assertNotNull(
                "Compressed upload must survive glUnmapBuffer() == false with queued GL_INVALID_OPERATION",
                cache.get(unmapAstcId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false),
            )
            assertTrue(glOps.deletedTextures.isEmpty())
            assertTrue(glOps.queuedErrors.isEmpty())
            assertFalse(glOps.compressedTexSubImage2DCalls.last().viaPbo)
            assertEquals(0, glOps.currentBoundPbo)

            // 4. A real GL error raised by uploadDirectCpu() after PBO fallback is still caught and deletes the texture.
            glOps.unmapBufferReturnsFalse = false
            glOps.mapBufferReturnsNull = true
            glOps.nextDirectCpuUploadError = GLES20.GL_OUT_OF_MEMORY
            cache.beginFrame()
            val cpuFailRawId = UUID.randomUUID()
            val _ = pool.putTexture(cpuFailRawId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            val cpuFailRaw = cache.get(cpuFailRawId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNull("Direct CPU fallback GL error must still reject uncompressed texture", cpuFailRaw)
            assertEquals("Failed fallback uncompressed texture handle must be deleted", 1, glOps.deletedTextures.size)
            assertTrue("Post-failure errors must be drained", glOps.queuedErrors.isEmpty())

            glOps.nextDirectCpuUploadError = GLES20.GL_INVALID_OPERATION
            cache.beginFrame()
            val cpuFailAstcId = UUID.randomUUID()
            val _ = pool.putTexture(cpuFailAstcId, genZeroAstc, filamentPrepared = null)
            val cpuFailAstc = cache.get(cpuFailAstcId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNull("Direct CPU fallback GL error must still reject compressed texture", cpuFailAstc)
            assertEquals("Failed fallback compressed texture handle must be deleted", 2, glOps.deletedTextures.size)
            assertTrue("Post-failure errors must be drained", glOps.queuedErrors.isEmpty())

            cache.destroy()
            assertEquals(glOps.generatedBuffers.toSet(), glOps.deletedBuffers.toSet())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun es2ContextUsesMutableTexImage2DWithoutPboEvenWhenGlOpsSupportsEs3() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            val raw = makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA)
            val id = UUID.randomUUID()
            val _ = pool.putTexture(id, raw, filamentPrepared = null)
            assertNotNull(cache.get(id, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            assertTrue("ES 2.0 must not call glTexStorage2D", glOps.texStorage2DCalls.isEmpty())
            assertTrue("ES 2.0 must not allocate PBOs", glOps.generatedBuffers.isEmpty())
            assertEquals(1, glOps.texImage2DCalls.size)
            assertEquals(GLES20.GL_RGBA, glOps.texImage2DCalls[0].internalFormat)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun perTextureGlGetErrorRejectsFailedDrainUploadsAndSkipsChecksWhenIdle() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                // This test isolates GL error handling, not wall-clock upload budgeting.
                clockNs = { 0L },
                glOps = glOps,
            )

            // Idle drain issues zero glGetError calls.
            cache.beginFrame()
            assertTrue(cache.drainPriorityQueueAndCollectUploaded(maxItems = 6).isEmpty())
            assertEquals("Empty drain must not call glGetError", 0, glOps.glGetErrorCalls)

            // Failed upload in drainPriorityQueueAndCollectUploaded deletes handle, publishes nothing, and retains CPU pool data.
            val failId = UUID.randomUUID()
            val _ = pool.putTexture(failId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            cache.enqueuePriority(failId, PriorityTextureLoadQueue.TIER_WORLD_NEAR, distanceSq = 1f)
            glOps.nextUploadError = GLES20.GL_OUT_OF_MEMORY

            val uploaded = cache.drainPriorityQueueAndCollectUploaded(maxItems = 6)
            assertTrue("Failed drain upload must not be reported as uploaded", uploaded.isEmpty())
            assertNull("Failed drain upload must not be published", cache.peekResident(failId, colorSpace = TextureColorSpace.LINEAR))
            assertEquals("Failed texture handle must be deleted", 1, glOps.deletedTextures.size)
            assertNotNull("CPU payload must remain in SharedRenderResourcePool for retry", pool.peekTexture(failId))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun perTextureGlGetErrorRejectsFailedWarmReadyPrefetchesAndRetainsPoolData() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                // This test isolates GL error handling, not wall-clock upload budgeting.
                clockNs = { 0L },
                glOps = glOps,
            )

            cache.beginFrame()
            val prefetchId = UUID.randomUUID()
            val previewData = makeBottomUpRgbaData(
                width = 8,
                height = 8,
                usage = TextureUsage.LINEAR_DATA,
                isPreviewMip = true,
                targetMaxDimension = 8,
            )
            val _ = pool.putTexture(prefetchId, previewData)
            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = prefetchId,
                    priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                    distanceSq = 1f,
                    highPriority = false,
                    usageHint = PredictiveTextureUsageHint.LINEAR_DATA,
                ),
            )
            glOps.nextUploadError = GLES20.GL_OUT_OF_MEMORY

            val drained = cache.warmReadyPrefetches(maxItems = 4, defaultColorSpace = TextureColorSpace.LINEAR)
            assertEquals("Streamer queue should drain the attempted prefetch item", 1, drained)
            assertNull("Failed prefetch upload must not be published", cache.peekResident(prefetchId, colorSpace = TextureColorSpace.LINEAR))
            assertEquals("Failed prefetch texture handle must be deleted", 1, glOps.deletedTextures.size)
            assertNotNull("CPU payload must remain in SharedRenderResourcePool", pool.peekTexture(prefetchId))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun perTextureGlGetErrorRejectsFailedGetAndRetainsPoolData() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            cache.beginFrame()
            val id = UUID.randomUUID()
            val _ = pool.putTexture(id, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            glOps.nextUploadError = GLES20.GL_OUT_OF_MEMORY

            val rejected = cache.get(id, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNull("Failed get() upload must not publish a broken handle", rejected)
            assertNull("Failed get() upload must not be resident", cache.peekResident(id, colorSpace = TextureColorSpace.LINEAR))
            assertEquals("Failed texture handle must be deleted", 1, glOps.deletedTextures.size)
            assertNotNull("CPU payload must stay in pool for retry", pool.peekTexture(id))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun perTextureGlGetErrorPreservesPreviewMipOnFailedFullResolutionPromotion() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            cache.beginFrame()
            val id = UUID.randomUUID()
            val previewData = makeBottomUpRgbaData(
                width = 8,
                height = 8,
                usage = TextureUsage.LINEAR_DATA,
                isPreviewMip = true,
                targetMaxDimension = 8,
            )
            val _ = pool.putTexture(id, previewData)
            val previewTex = cache.get(id, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull("Initial preview mip upload should succeed", previewTex)
            assertTrue("Initial resident texture must be a preview mip", previewTex!!.isPreviewMip)
            assertFalse(cache.isResidentFull(id))

            // Upgrade to full-res fails in GL: broken handle must be deleted, working preview mip preserved, CPU data retained.
            cache.beginFrame()
            val fullData = makeBottomUpRgbaData(
                width = 16,
                height = 16,
                usage = TextureUsage.LINEAR_DATA,
                isPreviewMip = false,
                targetMaxDimension = 16,
            )
            val _ = pool.putTexture(id, fullData)
            glOps.nextUploadError = GLES20.GL_OUT_OF_MEMORY

            val afterFailedPromotion = cache.get(id, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull("Working preview mip must remain returned on failed promotion", afterFailedPromotion)
            assertEquals("Existing preview mip handle must be preserved", previewTex.glId, afterFailedPromotion!!.glId)
            assertTrue("Preserved texture must still be marked as preview mip", afterFailedPromotion.isPreviewMip)
            assertFalse("Failed promotion must not mark texture residentFull", cache.isResidentFull(id))
            assertEquals("Only the failed full-res handle should be deleted", 1, glOps.deletedTextures.size)
            assertFalse("Working preview mip handle must not be deleted", glOps.deletedTextures.contains(previewTex.glId))
            assertNotNull("Full-res CPU payload must remain in pool for retry", pool.peekTexture(id))

            // Retrying after GL error clears promotes cleanly and destroys the old preview mip.
            cache.beginFrame()
            val promoted = cache.get(id, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull("Retry promotion should succeed", promoted)
            assertFalse("Promoted texture must be full resolution", promoted!!.isPreviewMip)
            assertTrue("Promoted texture must be marked residentFull", cache.isResidentFull(id))
            assertTrue("Old preview mip should be deleted after successful promotion", glOps.deletedTextures.contains(previewTex.glId))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun perTextureGlGetErrorRejectsFailedMediaTextureCreation() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            cache.beginFrame()
            val mediaId = UUID.randomUUID()
            val frame = MediaFrame(
                textureWidth = 8,
                textureHeight = 8,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = 8,
                dirtyHeight = 8,
                rgba = ByteArray(8 * 8 * 4) { 0x40 },
            )
            glOps.nextUploadError = GLES20.GL_OUT_OF_MEMORY

            val updated = cache.updateMediaFrame(mediaId, frame, backgroundColorArgb = 0xFF112233.toInt(), clearFirst = false)
            assertFalse("Failed createGlMediaTexture must return false from updateMediaFrame", updated)
            assertNull("Failed media texture must not be published", cache.getResidentMedia(mediaId, TextureColorSpace.LINEAR))
            assertEquals("Failed media texture handle must be deleted", 1, glOps.deletedTextures.size)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun perTextureGlGetErrorDrainsStalePreUploadErrorsAndPostFailureQueue() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            // 1. Stale errors queued before upload are drained before block() so a valid upload succeeds.
            cache.beginFrame()
            glOps.queuedErrors.addLast(GLES20.GL_INVALID_OPERATION)
            glOps.queuedErrors.addLast(GLES20.GL_INVALID_VALUE)
            val validId = UUID.randomUUID()
            val _ = pool.putTexture(validId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))

            val uploaded = cache.get(validId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull("Stale pre-upload GL errors must be drained and not fail a valid upload", uploaded)
            assertTrue("Valid upload must not delete any handle", glOps.deletedTextures.isEmpty())
            assertTrue("All stale errors must be drained", glOps.queuedErrors.isEmpty())

            // 2. On upload failure, all queued errors from the failing upload are drained so they cannot leak to later passes.
            cache.beginFrame()
            val failId = UUID.randomUUID()
            val _ = pool.putTexture(failId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            glOps.nextUploadError = GLES20.GL_OUT_OF_MEMORY
            glOps.nextUploadExtraErrors.addLast(GLES20.GL_INVALID_OPERATION)
            glOps.nextUploadExtraErrors.addLast(GLES20.GL_INVALID_VALUE)

            assertNull(cache.get(failId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertTrue("All post-failure queued GL errors must be drained", glOps.queuedErrors.isEmpty())
            assertEquals("Failed upload handle must be deleted", 1, glOps.deletedTextures.size)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun aggressiveTrimDestroysAllPbosAndZeroesPboRingBytes() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            // Slot 0: 512x256 RGBA8 = 524,288 bytes (> PBO_RETAIN_THRESHOLD_BYTES).
            cache.beginFrame()
            val largeId = UUID.randomUUID()
            val _ = pool.putTexture(largeId, makeBottomUpRgbaData(width = 512, height = 256, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(largeId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            // Slot 1: 8x8 RGBA8 = 256 bytes (<= PBO_RETAIN_THRESHOLD_BYTES).
            cache.beginFrame()
            val smallId = UUID.randomUUID()
            val _ = pool.putTexture(smallId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(smallId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            assertEquals(2, glOps.generatedBuffers.size)
            val largePbo = glOps.generatedBuffers[0]
            val smallPbo = glOps.generatedBuffers[1]
            assertEquals(512L * 256L * 4L + 8L * 8L * 4L, cache.pboRingBytes)

            cache.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(
                "Aggressive trim must delete all PBO ring slots including small retained buffers",
                listOf(largePbo, smallPbo),
                glOps.deletedBuffers,
            )
            assertEquals(0L, cache.pboRingBytes)

            // Subsequent destroy() must be a no-op for already-deleted PBO slots.
            cache.destroy()
            assertEquals(listOf(largePbo, smallPbo), glOps.deletedBuffers)
            assertEquals(0L, cache.pboRingBytes)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun stoppedTrimDestroysAllPbosAtModerateAndNormalTiersAndReallocatesOnNextUpload() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            val smallBytes = 8L * 8L * 4L
            val largeBytes = 512L * 256L * 4L

            // 1. Stopped MODERATE trim (protectActiveFrame = false) deletes both oversized and small PBO slots.
            cache.beginFrame()
            val largeId1 = UUID.randomUUID()
            val _ = pool.putTexture(largeId1, makeBottomUpRgbaData(width = 512, height = 256, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(largeId1, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            cache.beginFrame()
            val smallId1 = UUID.randomUUID()
            val _ = pool.putTexture(smallId1, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(smallId1, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            assertEquals(2, glOps.generatedBuffers.size)
            val moderateLargePbo = glOps.generatedBuffers[0]
            val moderateSmallPbo = glOps.generatedBuffers[1]
            assertEquals(largeBytes + smallBytes, cache.pboRingBytes)

            cache.trimMemory(MemoryTrimTier.MODERATE, protectActiveFrame = false)
            assertEquals(
                "Stopped MODERATE trim must delete all PBO ring slots",
                listOf(moderateLargePbo, moderateSmallPbo),
                glOps.deletedBuffers,
            )
            assertEquals(0L, cache.pboRingBytes)

            // 2. Subsequent upload lazily reallocates a fresh PBO slot cleanly.
            cache.beginFrame()
            val reallocId1 = UUID.randomUUID()
            val _ = pool.putTexture(reallocId1, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(reallocId1, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(3, glOps.generatedBuffers.size)
            val normalSmallPbo = glOps.generatedBuffers[2]
            assertEquals(smallBytes, cache.pboRingBytes)

            // 3. Stopped NORMAL trim (protectActiveFrame = false) also deletes all PBO slots.
            cache.trimMemory(MemoryTrimTier.NORMAL, protectActiveFrame = false)
            assertEquals(
                "Stopped NORMAL trim must delete all PBO ring slots",
                listOf(moderateLargePbo, moderateSmallPbo, normalSmallPbo),
                glOps.deletedBuffers,
            )
            assertEquals(0L, cache.pboRingBytes)

            // 4. Subsequent upload after stopped NORMAL trim lazily reallocates another fresh PBO slot cleanly.
            cache.beginFrame()
            val reallocId2 = UUID.randomUUID()
            val _ = pool.putTexture(reallocId2, makeBottomUpRgbaData(width = 16, height = 16, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(reallocId2, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(4, glOps.generatedBuffers.size)
            val postNormalPbo = glOps.generatedBuffers[3]
            assertEquals(16L * 16L * 4L, cache.pboRingBytes)

            cache.destroy()
            assertEquals(
                listOf(moderateLargePbo, moderateSmallPbo, normalSmallPbo, postNormalPbo),
                glOps.deletedBuffers,
            )
            assertEquals(0L, cache.pboRingBytes)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun pboRingBytesTracksSlotsAndResetsOnDestroyAndContextLoss() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            assertEquals(0L, cache.pboRingBytes)

            // Slot 0: 512x256 RGBA8 = 524,288 bytes.
            cache.beginFrame()
            val largeId = UUID.randomUUID()
            val _ = pool.putTexture(largeId, makeBottomUpRgbaData(width = 512, height = 256, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(largeId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(512L * 256L * 4L, cache.pboRingBytes)

            // Slot 1: 8x8 RGBA8 = 256 bytes.
            cache.beginFrame()
            val smallId = UUID.randomUUID()
            val _ = pool.putTexture(smallId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(smallId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(512L * 256L * 4L + 8L * 8L * 4L, cache.pboRingBytes)

            // destroy() deletes all PBO buffers and zeroes pboRingBytes.
            cache.destroy()
            assertEquals(0L, cache.pboRingBytes)
            assertEquals(2, glOps.deletedBuffers.size)

            // Re-populate one slot, then verify resetAfterContextLoss() zeroes pboRingBytes without GL calls.
            val cache2 = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )
            cache2.beginFrame()
            val id3 = UUID.randomUUID()
            val _ = pool.putTexture(id3, makeBottomUpRgbaData(width = 64, height = 64, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache2.get(id3, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(64L * 64L * 4L, cache2.pboRingBytes)

            val deletedBeforeContextLoss = glOps.deletedBuffers.size
            cache2.resetAfterContextLoss()
            assertEquals(0L, cache2.pboRingBytes)
            assertEquals(
                "resetAfterContextLoss must not issue glDeleteBuffer calls on a lost context",
                deletedBeforeContextLoss,
                glOps.deletedBuffers.size,
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun nonAggressiveTrimsAndRegionChangeReleaseOversizedPbosWhilePreservingSmallSlotsAndUploadPool() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            val smallBytes = 8 * 8 * 4
            val largeBytes = 512 * 256 * 4

            // 1. MODERATE trim releases oversized slot (> 256 KiB) while keeping small slot.
            cache.beginFrame()
            val largeId1 = UUID.randomUUID()
            val _ = pool.putTexture(largeId1, makeBottomUpRgbaData(width = 512, height = 256, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(largeId1, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            cache.beginFrame()
            val smallId = UUID.randomUUID()
            val _ = pool.putTexture(smallId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(smallId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))

            val largePbo1 = glOps.generatedBuffers[0]
            val smallPbo = glOps.generatedBuffers[1]
            assertEquals((largeBytes + smallBytes).toLong(), cache.pboRingBytes)

            cache.trimMemory(MemoryTrimTier.MODERATE)
            assertEquals(listOf(largePbo1), glOps.deletedBuffers)
            assertEquals(smallBytes.toLong(), cache.pboRingBytes)

            // 2. NORMAL trim releases oversized slot while keeping small slot.
            cache.beginFrame()
            val largeId2 = UUID.randomUUID()
            val _ = pool.putTexture(largeId2, makeBottomUpRgbaData(width = 512, height = 256, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(largeId2, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            val largePbo2 = glOps.generatedBuffers.last()
            assertEquals((largeBytes + smallBytes).toLong(), cache.pboRingBytes)

            cache.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(listOf(largePbo1, largePbo2), glOps.deletedBuffers)
            assertEquals(smallBytes.toLong(), cache.pboRingBytes)

            // 3. evictInactiveOnRegionChange() releases oversized slot while preserving steady-state small slot.
            cache.beginFrame()
            val largeId3 = UUID.randomUUID()
            val _ = pool.putTexture(largeId3, makeBottomUpRgbaData(width = 512, height = 256, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(cache.get(largeId3, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            val largePbo3 = glOps.generatedBuffers.last()
            assertEquals((largeBytes + smallBytes).toLong(), cache.pboRingBytes)

            cache.evictInactiveOnRegionChange()
            assertEquals(listOf(largePbo1, largePbo2, largePbo3), glOps.deletedBuffers)
            assertEquals(smallBytes.toLong(), cache.pboRingBytes)
            assertFalse("Small PBO must remain resident after region change", smallPbo in glOps.deletedBuffers)

            // 4. Local uploadPool is preserved on MODERATE/NORMAL trims and cleared only on AGGRESSIVE trim.
            val localPoolCache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = null,
                blockCompressor = null,
                glOps = Es3RecordingGlesTextureGlOps(),
            )
            localPoolCache.uploadPool.withScratch(1024) { _ -> }
            assertTrue("Expected local uploadPool to retain scratch bytes", localPoolCache.localUploadPoolPooledBytes > 0L)
            localPoolCache.trimMemory(MemoryTrimTier.MODERATE)
            assertTrue("MODERATE trim must not clear local CPU uploadPool", localPoolCache.localUploadPoolPooledBytes > 0L)
            localPoolCache.trimMemory(MemoryTrimTier.NORMAL)
            assertTrue("NORMAL trim must not clear local CPU uploadPool", localPoolCache.localUploadPoolPooledBytes > 0L)
            localPoolCache.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0L, localPoolCache.localUploadPoolPooledBytes)

            cache.destroy()
            localPoolCache.destroy()
            assertEquals(0L, cache.pboRingBytes)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun pboUploadAndCpuFallbackCountersTrackEs3SuccessFailureAndExcludeEs2DirectUploads() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glOps = Es3RecordingGlesTextureGlOps()
            val es3Cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            assertEquals(0L, es3Cache.pboUploadCount)
            assertEquals(0L, es3Cache.pboCpuFallbackCount)

            // 1. Successful ES 3.0 PBO upload increments pboUploadCount only.
            es3Cache.beginFrame()
            val okId = UUID.randomUUID()
            val _ = pool.putTexture(okId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(es3Cache.get(okId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(1L, es3Cache.pboUploadCount)
            assertEquals(0L, es3Cache.pboCpuFallbackCount)

            // 2. glGenBuffer() == 0 fallback increments pboCpuFallbackCount.
            glOps.genBufferReturnsZero = true
            es3Cache.beginFrame()
            val genFailId = UUID.randomUUID()
            val _ = pool.putTexture(genFailId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(es3Cache.get(genFailId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(1L, es3Cache.pboUploadCount)
            assertEquals(1L, es3Cache.pboCpuFallbackCount)
            glOps.genBufferReturnsZero = false

            // 3. glMapBufferRange() == null fallback increments pboCpuFallbackCount.
            glOps.mapBufferReturnsNull = true
            es3Cache.beginFrame()
            val mapFailId = UUID.randomUUID()
            val _ = pool.putTexture(mapFailId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(es3Cache.get(mapFailId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(1L, es3Cache.pboUploadCount)
            assertEquals(2L, es3Cache.pboCpuFallbackCount)
            glOps.mapBufferReturnsNull = false

            // 4. glUnmapBuffer() == false fallback increments pboCpuFallbackCount.
            glOps.unmapBufferReturnsFalse = true
            es3Cache.beginFrame()
            val unmapFailId = UUID.randomUUID()
            val _ = pool.putTexture(unmapFailId, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(es3Cache.get(unmapFailId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(1L, es3Cache.pboUploadCount)
            assertEquals(3L, es3Cache.pboCpuFallbackCount)
            glOps.unmapBufferReturnsFalse = false

            // 5. ES 2.0 direct CPU upload must not increment pboUploadCount or pboCpuFallbackCount.
            val es2GlOps = Es3RecordingGlesTextureGlOps()
            val es2Cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                sharedPool = pool,
                blockCompressor = null,
                glOps = es2GlOps,
            )
            es2Cache.beginFrame()
            val es2Id = UUID.randomUUID()
            val _ = pool.putTexture(es2Id, makeBottomUpRgbaData(width = 8, height = 8, usage = TextureUsage.LINEAR_DATA))
            assertNotNull(es2Cache.get(es2Id, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertEquals(0L, es2Cache.pboUploadCount)
            assertEquals(0L, es2Cache.pboCpuFallbackCount)
            assertEquals(0L, es2Cache.pboRingBytes)

            es3Cache.destroy()
            es2Cache.destroy()
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}
