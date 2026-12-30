package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.TextureColorSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class GlesTextureCacheLifecycleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class RecordedTexStorage2D(
        val levels: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
    )

    private data class RecordedTexSubImage2D(
        val level: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
    )

    private data class RecordedTexImage2D(
        val level: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
        val payload: ByteArray,
    )

    private data class RecordedTexParameteri(
        val pname: Int,
        val param: Int,
    )

    private class RecordingGlOps(
        override val supportsEs3StorageAndPbo: Boolean = true,
    ) : GlesTextureGlOps {
        private val nextTexId = AtomicInteger(100)
        private val nextBufId = AtomicInteger(500)
        val deletedTextures = mutableListOf<Int>()
        val deletedBuffers = mutableListOf<Int>()
        val generatedBuffers = mutableListOf<Int>()
        val texStorage2DCalls = mutableListOf<RecordedTexStorage2D>()
        val texSubImage2DCalls = mutableListOf<RecordedTexSubImage2D>()
        val texImage2DCalls = mutableListOf<RecordedTexImage2D>()
        val texParameteriCalls = mutableListOf<RecordedTexParameteri>()
        var generateMipmapCalls: Int = 0

        fun resetUploadLog() {
            texStorage2DCalls.clear()
            texSubImage2DCalls.clear()
            texImage2DCalls.clear()
            texParameteriCalls.clear()
            generateMipmapCalls = 0
        }

        override fun glGenTexture(): Int = nextTexId.getAndIncrement()

        override fun glDeleteTexture(glId: Int) {
            deletedTextures += glId
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) = Unit

        override fun glTexParameteri(target: Int, pname: Int, param: Int) {
            texParameteriCalls += RecordedTexParameteri(pname = pname, param = param)
        }

        override fun glPixelStorei(pname: Int, param: Int) = Unit

        override fun glTexStorage2D(
            target: Int,
            levels: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
        ) {
            texStorage2DCalls += RecordedTexStorage2D(
                levels = levels,
                internalFormat = internalFormat,
                width = width,
                height = height,
            )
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
            texSubImage2DCalls += RecordedTexSubImage2D(
                level = level,
                width = width,
                height = height,
                format = format,
                type = type,
            )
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
            texSubImage2DCalls += RecordedTexSubImage2D(
                level = level,
                width = width,
                height = height,
                format = format,
                type = type,
            )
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
            texImage2DCalls += RecordedTexImage2D(
                level = level,
                internalFormat = internalFormat,
                width = width,
                height = height,
                format = format,
                type = type,
                payload = bytes,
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

        override fun glGenBuffer(): Int = nextBufId.getAndIncrement().also { generatedBuffers += it }

        override fun glDeleteBuffer(bufferId: Int) {
            deletedBuffers += bufferId
        }

        override fun glMapBufferRange(
            target: Int,
            offset: Int,
            length: Int,
            access: Int,
        ): ByteBuffer = ByteBuffer.allocateDirect(length)

        override fun glUnmapBuffer(target: Int): Boolean = true

        override fun glGenerateMipmap(target: Int) {
            generateMipmapCalls++
        }

        override fun glGetError(): Int = 0
    }

    private fun stubHttp(
        j2kBytes: ByteArray = J2kEncoder.encodeCodestream(ByteArray(16 * 16 * 3) { 0x60 }, 16, 16, components = 3, levels = 1),
        failId: UUID? = null,
    ): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = if (failId != null && url.contains(failId.toString())) {
            HttpResponse(404, ByteArray(0))
        } else {
            HttpResponse(200, j2kBytes)
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun `resetAfterContextLoss detaches fetcher listener and clears state without GL calls`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val failId = UUID.randomUUID()
            val fetcher = TextureFetcher(
                http = stubHttp(failId = failId),
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
            )
            val glOps = RecordingGlOps(supportsEs3StorageAndPbo = true)
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = null,
                glOps = glOps,
            )

            var beforeDestroyCalls = 0
            cache.collectActiveTextureIds = { emptySet() }
            cache.onBeforeDestroyTexture = { _, _, _ -> beforeDestroyCalls++ }
            cache.onAssetTextureUploaded = { _ -> }

            // Upload an asset texture (allocating a GL texture and ES3 PBO) and a media texture.
            val assetId = UUID.randomUUID()
            assertTrue(fetcher.request(assetId, usage = TextureUsage.LINEAR_DATA))
            scope.awaitIdle(timeoutMs = 10_000L, what = "asset texture decode")
            cache.beginFrame()
            val uploaded = cache.get(assetId)
            assertNotNull("Expected uploaded GLES texture", uploaded)
            assertTrue("Expected PBO allocation during ES3 upload", glOps.generatedBuffers.isNotEmpty())

            val mediaId = UUID.randomUUID()
            val mediaFrame = MediaFrame(
                textureWidth = 16,
                textureHeight = 16,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = 16,
                dirtyHeight = 16,
                rgba = ByteArray(16 * 16 * 4) { 0x7F },
            )
            assertTrue(cache.updateMediaFrame(mediaId, mediaFrame, backgroundColorArgb = 0xFF000000.toInt(), clearFirst = true))
            assertTrue(cache.textureBytesUsed > 0L)
            assertTrue(cache.mediaTextureBytesUsed > 0L)
            assertNotNull(cache.peekResident(assetId))

            // Queue another decode so readyEventQueue is populated before context loss.
            val queuedId = UUID.randomUUID()
            assertTrue(fetcher.request(queuedId, usage = TextureUsage.SRGB_COLOR))
            scope.awaitIdle(timeoutMs = 10_000L, what = "queued ready event decode")
            assertTrue(cache.readyEventQueueSizeForTest >= 1)

            // Context loss reset must issue zero GL deletes and clear callbacks/tracking/queues/pool.
            cache.resetAfterContextLoss()
            assertTrue("resetAfterContextLoss must not call glDeleteTexture", glOps.deletedTextures.isEmpty())
            assertTrue("resetAfterContextLoss must not call glDeleteBuffer", glOps.deletedBuffers.isEmpty())
            assertEquals("resetAfterContextLoss must not invoke onBeforeDestroyTexture", 0, beforeDestroyCalls)
            assertNull(cache.collectActiveTextureIds)
            assertNull(cache.onBeforeDestroyTexture)
            assertNull(cache.onAssetTextureUploaded)
            assertEquals(0, cache.whiteTextureId)
            assertEquals(0, cache.transparentTextureId)
            assertEquals(0L, cache.textureBytesUsed)
            assertEquals(0L, cache.mediaTextureBytesUsed)
            assertEquals(0L, cache.localUploadPoolPooledBytes)
            assertNull(cache.peekResident(assetId))
            assertEquals(0, cache.readyEventQueueSizeForTest)
            assertEquals(0, cache.failedEventQueueSizeForTest)

            // Subsequent fetcher completions and failures must not enqueue into the reset cache.
            val postResetOkId = UUID.randomUUID()
            assertTrue(fetcher.request(postResetOkId, usage = TextureUsage.SRGB_COLOR))
            assertTrue(fetcher.request(failId, usage = TextureUsage.LINEAR_DATA))
            scope.awaitIdle(timeoutMs = 10_000L, what = "post-reset fetcher events")
            assertEquals(0, cache.readyEventQueueSizeForTest)
            assertEquals(0, cache.failedEventQueueSizeForTest)

            // Repeated resetAfterContextLoss and a later destroy remain idempotent with zero GL calls.
            cache.resetAfterContextLoss()
            cache.destroy()
            assertTrue("destroy after resetAfterContextLoss must not call glDeleteTexture", glOps.deletedTextures.isEmpty())
            assertTrue("destroy after resetAfterContextLoss must not call glDeleteBuffer", glOps.deletedBuffers.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `GlesSceneDiagnostics handles null textures cleanly without throwing or leaking listeners`() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val http = stubHttp()
            val session = ViewerSession(http = http, scope = scope)
            val textureFetcher = TextureFetcher(http = http, scope = scope, capability = { null })
            val meshes = MeshFetcher(http = http, scope = scope, capability = { null })
            val sculpts = SculptFetcher(http = http, scope = scope, capability = { null })
            val avatarTracker = SharedAvatarPoseCoordinator()
            val pose = CameraPose(
                eye = Vec3(128f, 120f, 25f),
                center = Vec3(128f, 140f, 25f),
                fovYDegrees = 60f,
            )

            val rayTargets = GlesSceneDiagnostics.buildDiagnosticRayTargets(
                session = session,
                drawn = emptyMap(),
                pose = pose,
                fov = 60f,
                culler = null,
                selfLocalId = null,
                lodFactor = 1.0f,
                textures = null,
                textureFetcher = textureFetcher,
                waterHiddenLocalIds = emptySet(),
                meshes = meshes,
                sculpts = sculpts,
            )
            assertTrue(rayTargets.isEmpty())

            val snapshot = GlesSceneDiagnostics.captureSnapshot(
                session = session,
                drawn = emptyMap(),
                avatarTracker = avatarTracker,
                pose = pose,
                cameraModeLabel = "Orbit",
                fov = 60f,
                drawDist = 128f,
                filter = RenderDebugFilter(),
                culler = null,
                selfLocalId = null,
                lodFactor = 1.0f,
                textures = null,
                textureFetcher = textureFetcher,
                waterHiddenLocalIds = emptySet(),
                meshes = meshes,
                sculpts = sculpts,
                particlesCount = 0,
                lightsCount = 0,
                skyEnabled = true,
                cloudsActive = false,
                starsActive = false,
                terrainActive = false,
                waterActive = false,
                materialStatuses = emptyList(),
                includeMeshIntegrityCheck = false,
                includeAllRegionObjects = false,
            )
            assertEquals(0L, snapshot.gpuTextureEvictions)
            assertEquals(0L, snapshot.gpuTextureEvictedBytes)
        } finally {
            scope.cancel()
        }
    }

    private fun compactBudgetSnapshot(preferRgb565: Boolean): AdaptiveFrameGovernor.BudgetSnapshot = AdaptiveFrameGovernor().currentSnapshot.copy(
        preferCompactOpaqueRgb565 = preferRgb565,
    )

    private fun makeRawBottomUpRgba(
        width: Int,
        height: Int,
        usage: TextureUsage,
        hasAlpha: Boolean = false,
    ): TextureData {
        val rgba = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = (y * width + x) * 4
                rgba[i] = ((x * 19 + y * 7) and 0xFF).toByte()
                rgba[i + 1] = ((x * 11 + y * 23) and 0xFF).toByte()
                rgba[i + 2] = ((x * 5 + y * 29) and 0xFF).toByte()
                rgba[i + 3] = if (hasAlpha) 0x80.toByte() else 0xFF.toByte()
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

    @Test
    fun `planRawUncompressedUpload enforces CPU sRGB mip chain for ES2 POT and ES3 RGB565`() {
        // Invalid dimensions return null.
        assertNull(GlesTextureCache.planRawUncompressedUpload(0, 16, useRgb565 = false, isEs3 = true))
        assertNull(GlesTextureCache.planRawUncompressedUpload(16, 0, useRgb565 = false, isEs3 = false))

        // ES 2.0 SRGB POT (RGBA8 and RGB565) require CPU sRGB mip chain and skip glGenerateMipmap.
        val es2RgbaSrgb = GlesTextureCache.planRawUncompressedUpload(
            uploadWidth = 16,
            uploadHeight = 16,
            useRgb565 = false,
            isEs3 = false,
            colorSpace = TextureColorSpace.SRGB,
        )
        assertNotNull(es2RgbaSrgb)
        assertTrue(es2RgbaSrgb!!.needsCpuSrgbMipChain)
        assertFalse(es2RgbaSrgb.useHardwareSrgb)
        assertFalse(es2RgbaSrgb.generateGpuMipmaps)
        assertTrue(es2RgbaSrgb.useMipmapFilter)
        assertEquals(GlesTextureCache.GL_REPEAT_ENUM, es2RgbaSrgb.wrapMode)

        val es2Rgb565Srgb = GlesTextureCache.planRawUncompressedUpload(
            uploadWidth = 16,
            uploadHeight = 16,
            useRgb565 = true,
            isEs3 = false,
            colorSpace = TextureColorSpace.SRGB,
        )
        assertNotNull(es2Rgb565Srgb)
        assertTrue(es2Rgb565Srgb!!.needsCpuSrgbMipChain)
        assertFalse(es2Rgb565Srgb.useHardwareSrgb)
        assertFalse(es2Rgb565Srgb.generateGpuMipmaps)
        assertTrue(es2Rgb565Srgb.useMipmapFilter)

        // ES 2.0 NPOT preserves CLAMP_TO_EDGE, level 0 only, GL_LINEAR, no CPU or GPU mipmaps.
        val es2NpotSrgb = GlesTextureCache.planRawUncompressedUpload(
            uploadWidth = 48,
            uploadHeight = 32,
            useRgb565 = false,
            isEs3 = false,
            colorSpace = TextureColorSpace.SRGB,
        )
        assertNotNull(es2NpotSrgb)
        assertFalse(es2NpotSrgb!!.needsCpuSrgbMipChain)
        assertFalse(es2NpotSrgb.generateGpuMipmaps)
        assertFalse(es2NpotSrgb.useMipmapFilter)
        assertEquals(GlesTextureCache.GL_CLAMP_TO_EDGE_ENUM, es2NpotSrgb.wrapMode)

        // ES 3.0 SRGB RGB565 (POT and NPOT) require CPU sRGB mip chain and skip glGenerateMipmap.
        val es3Rgb565Srgb = GlesTextureCache.planRawUncompressedUpload(
            uploadWidth = 16,
            uploadHeight = 16,
            useRgb565 = true,
            isEs3 = true,
            colorSpace = TextureColorSpace.SRGB,
        )
        assertNotNull(es3Rgb565Srgb)
        assertTrue(es3Rgb565Srgb!!.needsCpuSrgbMipChain)
        assertFalse(es3Rgb565Srgb.useHardwareSrgb)
        assertFalse(es3Rgb565Srgb.generateGpuMipmaps)
        assertTrue(es3Rgb565Srgb.useMipmapFilter)
        assertEquals(GlesTextureCache.GL_REPEAT_ENUM, es3Rgb565Srgb.wrapMode)

        // ES 3.0 SRGB RGBA8 uses hardware GL_SRGB8_ALPHA8 and GPU mipmaps.
        val es3RgbaSrgb = GlesTextureCache.planRawUncompressedUpload(
            uploadWidth = 16,
            uploadHeight = 16,
            useRgb565 = false,
            isEs3 = true,
            colorSpace = TextureColorSpace.SRGB,
        )
        assertNotNull(es3RgbaSrgb)
        assertTrue(es3RgbaSrgb!!.useHardwareSrgb)
        assertFalse(es3RgbaSrgb.needsCpuSrgbMipChain)
        assertTrue(es3RgbaSrgb.generateGpuMipmaps)
        assertTrue(es3RgbaSrgb.useMipmapFilter)

        // LINEAR uploads (ES 2.0 and ES 3.0) keep linear GPU mipmaps and never build CPU sRGB mips.
        val es3Linear = GlesTextureCache.planRawUncompressedUpload(
            uploadWidth = 16,
            uploadHeight = 16,
            useRgb565 = false,
            isEs3 = true,
            colorSpace = TextureColorSpace.LINEAR,
        )
        assertNotNull(es3Linear)
        assertFalse(es3Linear!!.useHardwareSrgb)
        assertFalse(es3Linear.needsCpuSrgbMipChain)
        assertTrue(es3Linear.generateGpuMipmaps)
        assertTrue(es3Linear.useMipmapFilter)

        val es2Linear = GlesTextureCache.planRawUncompressedUpload(
            uploadWidth = 16,
            uploadHeight = 16,
            useRgb565 = false,
            isEs3 = false,
            colorSpace = TextureColorSpace.LINEAR,
        )
        assertNotNull(es2Linear)
        assertFalse(es2Linear!!.useHardwareSrgb)
        assertFalse(es2Linear.needsCpuSrgbMipChain)
        assertTrue(es2Linear.generateGpuMipmaps)
        assertTrue(es2Linear.useMipmapFilter)
    }

    @Test
    fun `raw sRGB uploads on ES2 upload full CPU sRGB mip chain for RGBA8 and RGB565 without glGenerateMipmap`() {
        val scope = CoroutineScope(SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(http = stubHttp(), scope = scope, capability = { null })
            val glOps = RecordingGlOps(supportsEs3StorageAndPbo = false)
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            // 1. ES 2.0 raw RGBA8 SRGB_COLOR POT texture -> 5 CPU sRGB mip levels, zero glGenerateMipmap.
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = false))
            val rawRgba = makeRawBottomUpRgba(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val rgbaId = UUID.randomUUID()
            val _ = pool.putTexture(rgbaId, rawRgba, filamentPrepared = null)
            val rgbaTex = cache.get(rgbaId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            assertNotNull(rgbaTex)
            assertFalse("Raw bottom-up upload must keep isTopDown = false", rgbaTex!!.isTopDown)
            assertFalse(rgbaTex.isSrgb)
            val expectedRgbaMips = TextureOps.buildSrgbMipChain(
                rgba = rawRgba.levels[0],
                w = 16,
                h = 16,
                flipSourceVertically = false,
                packRgb565 = false,
            )
            assertEquals(5, expectedRgbaMips.size)
            assertEquals(expectedRgbaMips.size, glOps.texImage2DCalls.size)
            for (level in expectedRgbaMips.indices) {
                assertEquals(level, glOps.texImage2DCalls[level].level)
                assertEquals(GLES20.GL_RGBA, glOps.texImage2DCalls[level].internalFormat)
                assertEquals(GLES20.GL_UNSIGNED_BYTE, glOps.texImage2DCalls[level].type)
                assertArrayEquals(expectedRgbaMips[level], glOps.texImage2DCalls[level].payload)
            }
            assertEquals("ES 2.0 raw sRGB RGBA8 must not call glGenerateMipmap", 0, glOps.generateMipmapCalls)
            assertTrue(
                glOps.texParameteriCalls.any {
                    it.pname == GLES20.GL_TEXTURE_MIN_FILTER && it.param == GLES20.GL_LINEAR_MIPMAP_LINEAR
                },
            )

            // 2. ES 2.0 raw RGB565 SRGB_COLOR POT texture -> 5 CPU sRGB RGB565 mip levels, zero glGenerateMipmap.
            glOps.resetUploadLog()
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val rawRgb565 = makeRawBottomUpRgba(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val rgb565Id = UUID.randomUUID()
            val _ = pool.putTexture(rgb565Id, rawRgb565, filamentPrepared = null)
            val rgb565Tex = cache.get(rgb565Id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(rgb565Tex)
            assertFalse(rgb565Tex!!.isTopDown)
            assertFalse(rgb565Tex.isSrgb)
            val expectedRgb565Mips = TextureOps.buildSrgbMipChain(
                rgba = rawRgb565.levels[0],
                w = 16,
                h = 16,
                flipSourceVertically = false,
                packRgb565 = true,
            )
            assertEquals(5, expectedRgb565Mips.size)
            assertEquals(expectedRgb565Mips.size, glOps.texImage2DCalls.size)
            for (level in expectedRgb565Mips.indices) {
                assertEquals(level, glOps.texImage2DCalls[level].level)
                assertEquals(GLES20.GL_RGB, glOps.texImage2DCalls[level].internalFormat)
                assertEquals(GLES20.GL_UNSIGNED_SHORT_5_6_5, glOps.texImage2DCalls[level].type)
                assertArrayEquals(expectedRgb565Mips[level], glOps.texImage2DCalls[level].payload)
            }
            assertEquals("ES 2.0 raw sRGB RGB565 must not call glGenerateMipmap", 0, glOps.generateMipmapCalls)
            assertTrue(
                glOps.texParameteriCalls.any {
                    it.pname == GLES20.GL_TEXTURE_MIN_FILTER && it.param == GLES20.GL_LINEAR_MIPMAP_LINEAR
                },
            )

            // 3. ES 2.0 raw NPOT SRGB_COLOR texture -> level 0 only, GL_CLAMP_TO_EDGE, GL_LINEAR, zero glGenerateMipmap.
            glOps.resetUploadLog()
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = false))
            val rawNpot = makeRawBottomUpRgba(width = 12, height = 8, usage = TextureUsage.SRGB_COLOR)
            val npotId = UUID.randomUUID()
            val _ = pool.putTexture(npotId, rawNpot, filamentPrepared = null)
            val npotTex = cache.get(npotId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            assertNotNull(npotTex)
            assertEquals(1, glOps.texImage2DCalls.size)
            assertEquals(0, glOps.generateMipmapCalls)
            assertTrue(
                glOps.texParameteriCalls.any {
                    it.pname == GLES20.GL_TEXTURE_WRAP_S && it.param == GLES20.GL_CLAMP_TO_EDGE
                },
            )
            assertTrue(
                glOps.texParameteriCalls.any {
                    it.pname == GLES20.GL_TEXTURE_MIN_FILTER && it.param == GLES20.GL_LINEAR
                },
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `raw ES3 uploads use CPU sRGB mips for RGB565 and preserve hardware sRGB and linear GPU mipmaps`() {
        val scope = CoroutineScope(SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(http = stubHttp(), scope = scope, capability = { null })
            val glOps = RecordingGlOps(supportsEs3StorageAndPbo = true)
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                blockCompressor = null,
                glOps = glOps,
            )

            // 1. ES 3.0 raw sRGB RGB565 -> immutable storage for all 5 levels, 5 sub-image uploads, zero glGenerateMipmap.
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = true))
            val rawRgb565 = makeRawBottomUpRgba(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val rgb565Id = UUID.randomUUID()
            val _ = pool.putTexture(rgb565Id, rawRgb565, filamentPrepared = null)
            val rgb565Tex = cache.get(rgb565Id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(rgb565Tex)
            assertFalse(rgb565Tex!!.isTopDown)
            assertFalse(rgb565Tex.isSrgb)
            assertEquals(1, glOps.texStorage2DCalls.size)
            assertEquals(5, glOps.texStorage2DCalls[0].levels)
            assertEquals(GLES20.GL_RGB565, glOps.texStorage2DCalls[0].internalFormat)
            assertEquals(5, glOps.texSubImage2DCalls.size)
            assertEquals(listOf(0, 1, 2, 3, 4), glOps.texSubImage2DCalls.map { it.level })
            assertTrue(glOps.texSubImage2DCalls.all { it.type == GLES20.GL_UNSIGNED_SHORT_5_6_5 })
            assertEquals("ES 3.0 raw sRGB RGB565 must not call glGenerateMipmap", 0, glOps.generateMipmapCalls)
            assertTrue(
                glOps.texParameteriCalls.any {
                    it.pname == GLES20.GL_TEXTURE_MIN_FILTER && it.param == GLES20.GL_LINEAR_MIPMAP_LINEAR
                },
            )

            // 2. ES 3.0 raw sRGB RGBA8 -> GL_SRGB8_ALPHA8 + level 0 upload + glGenerateMipmap.
            glOps.resetUploadLog()
            cache.beginFrame(compactBudgetSnapshot(preferRgb565 = false))
            val rawRgbaSrgb = makeRawBottomUpRgba(width = 16, height = 16, usage = TextureUsage.SRGB_COLOR)
            val rgbaSrgbId = UUID.randomUUID()
            val _ = pool.putTexture(rgbaSrgbId, rawRgbaSrgb, filamentPrepared = null)
            val rgbaSrgbTex = cache.get(rgbaSrgbId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            assertNotNull(rgbaSrgbTex)
            assertFalse(rgbaSrgbTex!!.isTopDown)
            assertTrue(rgbaSrgbTex.isSrgb)
            assertEquals(1, glOps.texStorage2DCalls.size)
            assertEquals(5, glOps.texStorage2DCalls[0].levels)
            assertEquals(GLES30.GL_SRGB8_ALPHA8, glOps.texStorage2DCalls[0].internalFormat)
            assertEquals(1, glOps.texSubImage2DCalls.size)
            assertEquals(1, glOps.generateMipmapCalls)

            // 3. ES 3.0 raw LINEAR RGBA8 -> GL_RGBA8 + level 0 upload + glGenerateMipmap.
            glOps.resetUploadLog()
            val rawLinear = makeRawBottomUpRgba(width = 16, height = 16, usage = TextureUsage.LINEAR_DATA)
            val linearId = UUID.randomUUID()
            val _ = pool.putTexture(linearId, rawLinear, filamentPrepared = null)
            val linearTex = cache.get(linearId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull(linearTex)
            assertFalse(linearTex!!.isTopDown)
            assertFalse(linearTex.isSrgb)
            assertEquals(1, glOps.texStorage2DCalls.size)
            assertEquals(5, glOps.texStorage2DCalls[0].levels)
            assertEquals(GLES30.GL_RGBA8, glOps.texStorage2DCalls[0].internalFormat)
            assertEquals(1, glOps.texSubImage2DCalls.size)
            assertEquals(1, glOps.generateMipmapCalls)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}
