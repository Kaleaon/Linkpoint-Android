package app.linkpoint.viewer.world.shared

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.drainAndUploadGlesMediaFrames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ParcelVideoTextureBridgeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class FakeHandle(
        val handleId: Int,
        val isPreview: Boolean,
        val width: Int,
        val height: Int,
        val targetMaxDimension: Int = maxOf(width, height),
    )

    private class FakeBackend : TextureCacheBackend<FakeHandle> {
        private val nextId = AtomicInteger(1)
        val destroyedPrunedMedia = mutableListOf<Pair<UUID, FakeHandle>>()
        val mediaSubRectUploads = mutableListOf<Pair<FakeHandle, ObjectMediaPlayback.MediaFrame>>()

        override fun isPreviewMip(texture: FakeHandle): Boolean = texture.isPreview

        override fun targetMaxDimension(texture: FakeHandle): Int = texture.targetMaxDimension

        override fun hasAlpha(texture: FakeHandle): Boolean? = null

        override fun supportsFormat(format: TexturePixelFormat): Boolean = format == TexturePixelFormat.RGBA8

        override fun isValid(texture: FakeHandle): Boolean = texture.handleId != 0

        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

        override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): FakeHandle = FakeHandle(nextId.getAndIncrement(), data.isPreviewMip, data.width, data.height, data.targetMaxDimension)

        override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): FakeHandle = FakeHandle(nextId.getAndIncrement(), isPreview = false, width = width, height = height)

        override fun uploadMediaSubRect(texture: FakeHandle, frame: ObjectMediaPlayback.MediaFrame) {
            mediaSubRectUploads += texture to frame
        }

        override fun destroyPromotedPreview(id: UUID, oldTexture: FakeHandle, replacement: FakeHandle) = Unit

        override fun destroyReplacedMedia(id: UUID, oldTexture: FakeHandle, replacement: FakeHandle) = Unit

        override fun destroyPrunedMedia(id: UUID, oldTexture: FakeHandle) {
            destroyedPrunedMedia += id to oldTexture
        }

        override fun destroyEvictedTexture(id: UUID, oldTexture: FakeHandle) = Unit

        override fun destroyOnTeardown(texture: FakeHandle) = Unit
    }

    private fun dummyHttp(): Http = object : Http {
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

    @Test
    fun `updateMediaFrame overrides static texture and evictMedia restores static fallback`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val mediaId = UUID.fromString("cccccccc-1111-2222-3333-444444444444")
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val pool = SharedRenderResourcePool()
            val backend = FakeBackend()
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
            )

            // Upload a static asset texture at mediaId first
            val staticData = TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(ByteArray(4 * 4 * 4) { 0x10 }),
                isFullyTransparent = false,
                isPreviewMip = false,
                targetMaxDimension = 4,
                pixelFormat = TexturePixelFormat.RGBA8,
            )
            pool.putTexture(mediaId, staticData)
            pool.enqueueReadyForGpuIfPooled(mediaId, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 1f, highPriority = true)
            coordinator.beginFrameBudget()
            val uploaded = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(mediaId), uploaded)
            val staticHandle = coordinator.get(mediaId)
            assertNotNull(staticHandle)
            assertFalse(coordinator.hasResidentMedia(mediaId))

            // Upload a parcel video frame keyed by mediaId -> overrides static texture
            val frame = ObjectMediaPlayback.MediaFrame(
                textureWidth = 8,
                textureHeight = 8,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = 8,
                dirtyHeight = 8,
                rgba = ByteArray(8 * 8 * 4) { 0x7F },
            )
            assertTrue(
                coordinator.updateMediaFrame(
                    id = mediaId,
                    frameData = frame,
                    backgroundColorArgb = 0xFF000000.toInt(),
                    clearFirst = true,
                ),
            )
            assertTrue(coordinator.hasResidentMedia(mediaId))

            val videoHandle = coordinator.get(mediaId)
            assertNotNull(videoHandle)
            assertNotSame(staticHandle, videoHandle)
            assertEquals(8, videoHandle!!.width)
            assertEquals(1, backend.mediaSubRectUploads.size)

            // Evict dynamic parcel video texture -> falls back cleanly to static asset texture
            assertTrue(coordinator.evictMedia(mediaId))
            assertFalse(coordinator.hasResidentMedia(mediaId))
            assertEquals(1, backend.destroyedPrunedMedia.size)
            assertEquals(mediaId, backend.destroyedPrunedMedia[0].first)
            assertSame(staticHandle, coordinator.get(mediaId))

            // Second eviction is a no-op
            assertFalse(coordinator.evictMedia(mediaId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `drainAndUploadGlesMediaFrames always releases parcel video frames on upload and failure`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val nextGlId = AtomicInteger(900)
            var shouldThrow = false
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                deleteOverride = {},
                createMediaTextureIdOverride = { _, _, _ -> nextGlId.getAndIncrement() },
                uploadMediaSubRectOverride = { _, _ ->
                    if (shouldThrow) throw IllegalStateException("simulated upload failure")
                },
            )
            val drawCache = RetainedGlesDrawCache<String>()
            val mediaId = UUID.fromString("dddddddd-1111-2222-3333-444444444444")

            val releasedNormal = AtomicInteger(0)
            val normalFrame = ObjectMediaPlayback.MediaFrame(
                textureWidth = 8,
                textureHeight = 8,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = 8,
                dirtyHeight = 8,
                rgba = ByteArray(8 * 8 * 4) { 0x33 },
                onRelease = { releasedNormal.incrementAndGet() },
            )
            val uploaded = drainAndUploadGlesMediaFrames(
                drainFrames = { emptyList() },
                mediaImplFor = { _, _ -> null },
                markMediaTextureCreated = { _, _ -> },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = 1_000L,
                drainParcelVideoFrames = {
                    listOf(
                        ObjectMediaPlayback.ParcelVideoFrameEvent(
                            mediaId = mediaId,
                            frame = normalFrame,
                            clearFirst = true,
                        ),
                    )
                },
            )
            assertTrue(uploaded)
            assertEquals("Uploaded parcel video frame must be released once", 1, releasedNormal.get())

            // Even if uploadMediaSubRect throws, finally must release the pooled frame.
            shouldThrow = true
            val releasedOnFailure = AtomicInteger(0)
            val failingFrame = ObjectMediaPlayback.MediaFrame(
                textureWidth = 8,
                textureHeight = 8,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = 8,
                dirtyHeight = 8,
                rgba = ByteArray(8 * 8 * 4) { 0x44 },
                onRelease = { releasedOnFailure.incrementAndGet() },
            )
            val result = runCatching {
                drainAndUploadGlesMediaFrames(
                    drainFrames = { emptyList() },
                    mediaImplFor = { _, _ -> null },
                    markMediaTextureCreated = { _, _ -> },
                    textures = textures,
                    retainedDrawCache = drawCache,
                    nowMs = 2_000L,
                    drainParcelVideoFrames = {
                        listOf(
                            ObjectMediaPlayback.ParcelVideoFrameEvent(
                                mediaId = mediaId,
                                frame = failingFrame,
                                clearFirst = false,
                            ),
                        )
                    },
                )
            }
            assertTrue(result.isFailure)
            assertEquals("Failed parcel video upload must still release frame", 1, releasedOnFailure.get())
        } finally {
            scope.cancel()
        }
    }
}
