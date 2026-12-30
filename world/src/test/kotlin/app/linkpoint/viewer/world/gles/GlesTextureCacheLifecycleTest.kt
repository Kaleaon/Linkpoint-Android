package app.linkpoint.viewer.world.gles

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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

    private class RecordingGlOps(
        override val supportsEs3StorageAndPbo: Boolean = true,
    ) : GlesTextureGlOps {
        private val nextTexId = AtomicInteger(100)
        private val nextBufId = AtomicInteger(500)
        val deletedTextures = mutableListOf<Int>()
        val deletedBuffers = mutableListOf<Int>()
        val generatedBuffers = mutableListOf<Int>()

        override fun glGenTexture(): Int = nextTexId.getAndIncrement()

        override fun glDeleteTexture(glId: Int) {
            deletedTextures += glId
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
        ) = Unit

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

        override fun glGenerateMipmap(target: Int) = Unit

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
}
