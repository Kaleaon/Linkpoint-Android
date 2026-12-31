package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlaybackState
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesHudDrawPlanner
import app.linkpoint.viewer.world.gles.GlesHudFaceCandidate
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.drainAndUploadGlesMediaFrames
import app.linkpoint.viewer.world.gles.fillMediaClearBuffer
import app.linkpoint.viewer.world.gles.fillRgbaClearBuffer
import app.linkpoint.viewer.world.gles.mediaSubRectFitsTexture
import app.linkpoint.viewer.world.gles.resolveGlesFaceBaseTexture
import app.linkpoint.viewer.world.gles.resolveGlesFaceSlotTexture
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.TextureColorSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-JVM behavioral unit tests for the OpenGL ES Media-on-a-Prim frame draining, upload,
 * top-down orientation tracking, dirty-rect bounds validation, cache invalidation, and
 * synthetic media UUID fetch-skipping pipeline.
 */
class GlesMediaFramePipelineTest {
    private val identityMatrix = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun recordingHttp(requestedUrls: MutableList<String>): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val _ = requestedUrls.add(url)
            return HttpResponse(404, ByteArray(0))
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

    private fun mediaImpl(
        objectId: UUID,
        faceIndex: Int,
        mediaTextureId: UUID,
        needsNewTexture: Boolean = true,
        width: Int = 64,
        height: Int = 64,
    ): MediaImplState = MediaImplState(
        objectId = objectId,
        faceIndex = faceIndex,
        mediaTextureId = mediaTextureId,
        homeUrl = "https://example.invalid/moap",
        currentUrl = "https://example.invalid/moap",
        state = MediaPlaybackState.PLAYING,
        autoLoop = false,
        widthPx = width,
        heightPx = height,
        textureWidth = width,
        textureHeight = height,
        needsNewTexture = needsNewTexture,
    )

    private fun mediaFrame(
        textureWidth: Int,
        textureHeight: Int,
        dirtyX: Int = 0,
        dirtyY: Int = 0,
        dirtyWidth: Int = textureWidth,
        dirtyHeight: Int = textureHeight,
    ): MediaFrame = MediaFrame(
        textureWidth = textureWidth,
        textureHeight = textureHeight,
        dirtyX = dirtyX,
        dirtyY = dirtyY,
        dirtyWidth = dirtyWidth,
        dirtyHeight = dirtyHeight,
        rgba = ByteArray(dirtyWidth * dirtyHeight * 4) { 0x7F },
    )

    private fun warmDrawCache(cache: RetainedGlesDrawCache<String>, glId: Int) {
        val _ = cache.getOrRebuild(
            sceneVersion = 1L,
            glowOn = true,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) {
            listOf(
                GlesDrawItem(
                    localId = 1L,
                    mesh = "media-prim",
                    modelMatrix = identityMatrix,
                    textureGlId = glId,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                ),
            )
        }
        assertFalse("Cache should be clean immediately after build", cache.isDirty)
    }

    @Test
    fun drainAndUploadDrainsFramesMarksCreatedMarksTopDownAndInvalidatesCacheOnCreationAndReplacement() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            val nextGlId = AtomicInteger(500)
            val uploadedRects = ArrayList<Pair<Int, MediaFrame>>()
            val deletedGlIds = ArrayList<Int>()
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                deleteOverride = { deletedGlIds += it },
                createMediaTextureIdOverride = { _, _, _ -> nextGlId.getAndIncrement() },
                uploadMediaSubRectOverride = { tex, frame -> uploadedRects += tex.glId to frame },
            )

            val objectId = UUID.randomUUID()
            val mediaTexId = UUID.randomUUID()
            var impl = mediaImpl(objectId, faceIndex = 0, mediaTextureId = mediaTexId, needsNewTexture = true)
            val markedCreated = ArrayList<Pair<UUID, Int>>()
            val queue = ArrayDeque<MediaFrameEvent>()

            val drawCache = RetainedGlesDrawCache<String>()
            warmDrawCache(drawCache, glId = 1)

            // Frame 1: first media frame creates a new GL texture -> marks created and invalidates draw cache.
            val firstFrame = mediaFrame(textureWidth = 64, textureHeight = 64)
            queue.addLast(MediaFrameEvent(objectId, 0, firstFrame))

            val createdFirst = drainAndUploadGlesMediaFrames(
                drainFrames = {
                    val drained = queue.toList()
                    queue.clear()
                    drained
                },
                mediaImplFor = { id, face -> if (id == objectId && face == 0) impl else null },
                markMediaTextureCreated = { id, face ->
                    markedCreated += id to face
                    impl = ObjectMediaPlayback.onTextureCreated(impl)
                },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = 1_000L,
            )

            assertTrue("First media frame must report texture creation", createdFirst)
            assertTrue("Pending media queue must be drained", queue.isEmpty())
            assertEquals(listOf(objectId to 0), markedCreated)
            assertTrue("Retained draw cache must be invalidated on new media texture creation", drawCache.isDirty)
            assertFalse("markMediaTextureCreated must clear needsNewTexture", impl.needsNewTexture)

            val createdSrgbTex = textures.peekResident(mediaTexId, TextureColorSpace.SRGB)
            assertNotNull("SRGB media texture must be resident after upload", createdSrgbTex)
            assertEquals(500, createdSrgbTex!!.glId)
            assertTrue("SRGB media texture must be flagged as top-down", createdSrgbTex.isTopDown)
            assertTrue("SRGB media texture must be flagged as sRGB on ES 3.0", createdSrgbTex.isSrgb)
            assertTrue("topDownGlIds must track newly created SRGB media texture", textures.isTopDownGlId(500))
            assertTrue("srgbGlIds must track newly created SRGB media texture", textures.isSrgbGlId(500))

            val createdLinearTex = textures.peekResident(mediaTexId)
            assertNotNull("LINEAR media texture must be resident after upload", createdLinearTex)
            assertEquals(501, createdLinearTex!!.glId)
            assertTrue("LINEAR media texture must be flagged as top-down", createdLinearTex.isTopDown)
            assertFalse("LINEAR media texture must not be flagged as sRGB", createdLinearTex.isSrgb)
            assertTrue("topDownGlIds must track newly created LINEAR media texture", textures.isTopDownGlId(501))
            assertFalse("srgbGlIds must not track LINEAR media texture", textures.isSrgbGlId(501))
            assertEquals(2, uploadedRects.size)
            assertEquals(listOf(500, 501), uploadedRects.map { it.first })

            // Frame 2: steady-state dirty-rect update reuses GL textures 500/501 -> does NOT invalidate draw cache.
            warmDrawCache(drawCache, glId = 500)
            val subRectFrame = mediaFrame(
                textureWidth = 64,
                textureHeight = 64,
                dirtyX = 8,
                dirtyY = 12,
                dirtyWidth = 16,
                dirtyHeight = 16,
            )
            queue.addLast(MediaFrameEvent(objectId, 0, subRectFrame))

            val createdSecond = drainAndUploadGlesMediaFrames(
                drainFrames = {
                    val drained = queue.toList()
                    queue.clear()
                    drained
                },
                mediaImplFor = { id, face -> if (id == objectId && face == 0) impl else null },
                markMediaTextureCreated = { id, face ->
                    markedCreated += id to face
                    impl = ObjectMediaPlayback.onTextureCreated(impl)
                },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = 2_000L,
            )

            assertFalse("Steady-state dirty-rect update must not report texture replacement", createdSecond)
            assertFalse("Steady-state update must not needlessly invalidate draw cache", drawCache.isDirty)
            assertEquals(2, markedCreated.size)
            assertEquals(4, uploadedRects.size)
            assertEquals(listOf(500, 501), uploadedRects.drop(2).map { it.first })
            assertTrue(deletedGlIds.isEmpty())

            // Frame 3: resized media frame replaces GL textures 500/501 -> 502/503, updates metadata sets, invalidates draw cache.
            val resizedFrame = mediaFrame(textureWidth = 128, textureHeight = 128)
            queue.addLast(MediaFrameEvent(objectId, 0, resizedFrame))

            val createdThird = drainAndUploadGlesMediaFrames(
                drainFrames = {
                    val drained = queue.toList()
                    queue.clear()
                    drained
                },
                mediaImplFor = { id, face -> if (id == objectId && face == 0) impl else null },
                markMediaTextureCreated = { id, face ->
                    markedCreated += id to face
                    impl = ObjectMediaPlayback.onTextureCreated(impl)
                },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = 3_000L,
            )

            assertTrue("Resized media frame must report texture replacement", createdThird)
            assertTrue("Retained draw cache must be invalidated on media texture replacement", drawCache.isDirty)
            assertEquals(listOf(500, 501), deletedGlIds)
            assertFalse("Replaced SRGB GL texture ID must be removed from topDownGlIds", textures.isTopDownGlId(500))
            assertFalse("Replaced LINEAR GL texture ID must be removed from topDownGlIds", textures.isTopDownGlId(501))
            assertFalse("Replaced SRGB GL texture ID must be removed from srgbGlIds", textures.isSrgbGlId(500))
            assertTrue("Replacement SRGB GL texture ID must be tracked in topDownGlIds", textures.isTopDownGlId(502))
            assertTrue("Replacement LINEAR GL texture ID must be tracked in topDownGlIds", textures.isTopDownGlId(503))
            assertTrue("Replacement SRGB GL texture ID must be tracked in srgbGlIds", textures.isSrgbGlId(502))
            assertFalse("Replacement LINEAR GL texture ID must not be tracked in srgbGlIds", textures.isSrgbGlId(503))
            assertEquals(502, textures.peekResident(mediaTexId, TextureColorSpace.SRGB)?.glId)
            assertEquals(503, textures.peekResident(mediaTexId)?.glId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun drainAndUploadPrunesStaleMediaTexturesAndHandlesMissingImplOrAllocationFailure() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            var nowNs = 1_000_000_000L // 1000 ms
            var allocateId = 700
            val deletedGlIds = ArrayList<Int>()
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                deleteOverride = { deletedGlIds += it },
                clockNs = { nowNs },
                createMediaTextureIdOverride = { _, _, _ -> allocateId },
                uploadMediaSubRectOverride = { _, _ -> },
            )
            val drawCache = RetainedGlesDrawCache<String>()
            warmDrawCache(drawCache, glId = 1)

            val objectId = UUID.randomUUID()
            val mediaTexId = UUID.randomUUID()
            val impl = mediaImpl(objectId, faceIndex = 0, mediaTextureId = mediaTexId, needsNewTexture = true)
            val markedCreated = ArrayList<Pair<UUID, Int>>()

            // Allocation failure (glId == 0): must not mark created or invalidate cache.
            allocateId = 0
            val failed = drainAndUploadGlesMediaFrames(
                drainFrames = { listOf(MediaFrameEvent(objectId, 0, mediaFrame(32, 32))) },
                mediaImplFor = { _, _ -> impl },
                markMediaTextureCreated = { id, face -> markedCreated += id to face },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = 1_000L,
            )
            assertFalse(failed)
            assertTrue(markedCreated.isEmpty())
            assertFalse(drawCache.isDirty)
            assertNull(textures.peekResident(mediaTexId))

            // Missing impl: skipped cleanly.
            allocateId = 700
            val skipped = drainAndUploadGlesMediaFrames(
                drainFrames = { listOf(MediaFrameEvent(objectId, 0, mediaFrame(32, 32))) },
                mediaImplFor = { _, _ -> null },
                markMediaTextureCreated = { id, face -> markedCreated += id to face },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = 1_000L,
            )
            assertFalse(skipped)
            assertTrue(markedCreated.isEmpty())
            assertFalse(drawCache.isDirty)

            // Valid upload at t = 1_000ms.
            val ok = drainAndUploadGlesMediaFrames(
                drainFrames = { listOf(MediaFrameEvent(objectId, 0, mediaFrame(32, 32))) },
                mediaImplFor = { _, _ -> impl },
                markMediaTextureCreated = { id, face -> markedCreated += id to face },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = 1_000L,
            )
            assertTrue(ok)
            assertTrue(textures.isTopDownGlId(700))

            // Advance past ObjectMediaPlayback.MAX_INACTIVE_MS with no frames -> pruned and removed from topDownGlIds.
            val staleNowMs = System.currentTimeMillis() + ObjectMediaPlayback.MAX_INACTIVE_MS + 60_000L
            nowNs = staleNowMs * 1_000_000L
            val afterPrune = drainAndUploadGlesMediaFrames(
                drainFrames = { emptyList() },
                mediaImplFor = { _, _ -> impl },
                markMediaTextureCreated = { _, _ -> },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = staleNowMs,
            )
            assertFalse(afterPrune)
            assertNull("Inactive media texture must be pruned", textures.peekResident(mediaTexId))
            assertEquals(listOf(700), deletedGlIds)
            assertFalse("Pruned GL texture ID must be removed from topDownGlIds", textures.isTopDownGlId(700))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun uploadMediaSubRectRejectsDirtyRectsExceedingClampedTextureDimensions() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            val uploadedRects = ArrayList<Pair<GlesTexture, MediaFrame>>()
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                maxTextureSize = 256,
                createMediaTextureIdOverride = { _, _, _ -> 901 },
                uploadMediaSubRectOverride = { tex, frame -> uploadedRects += tex to frame },
            )
            val mediaId = UUID.randomUUID()

            // Frame claims 512x512 with full dirty rect, but GL texture is clamped to maxTextureSize (256x256).
            val oversizedFrame = mediaFrame(
                textureWidth = 512,
                textureHeight = 512,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = 512,
                dirtyHeight = 512,
            )
            assertFalse(mediaSubRectFitsTexture(256, 256, oversizedFrame))

            val _ = textures.updateMediaFrame(mediaId, oversizedFrame, 0xFF000000.toInt(), clearFirst = true)
            val allocated = textures.peekResident(mediaId)
            assertNotNull(allocated)
            assertEquals(256, allocated!!.width)
            assertEquals(256, allocated.height)
            assertTrue(allocated.isTopDown)
            assertTrue(textures.isTopDownGlId(901))
            assertTrue("Oversized dirty rect exceeding clamped GL texture must be rejected before glTexSubImage2D", uploadedRects.isEmpty())

            // Dirty rect with offset pushing right edge past clamped width (200 + 64 = 264 > 256) is also rejected.
            val edgeOverflowFrame = mediaFrame(
                textureWidth = 512,
                textureHeight = 512,
                dirtyX = 200,
                dirtyY = 0,
                dirtyWidth = 64,
                dirtyHeight = 64,
            )
            assertFalse(mediaSubRectFitsTexture(256, 256, edgeOverflowFrame))
            val _ = textures.updateMediaFrame(mediaId, edgeOverflowFrame, 0xFF000000.toInt(), clearFirst = false)
            assertTrue("Offset dirty rect overflowing clamped width must be rejected", uploadedRects.isEmpty())

            // In-bounds dirty rect within 256x256 uploads cleanly.
            val validSubRectFrame = mediaFrame(
                textureWidth = 512,
                textureHeight = 512,
                dirtyX = 128,
                dirtyY = 64,
                dirtyWidth = 128,
                dirtyHeight = 128,
            )
            assertTrue(mediaSubRectFitsTexture(256, 256, validSubRectFrame))
            val _ = textures.updateMediaFrame(mediaId, validSubRectFrame, 0xFF000000.toInt(), clearFirst = false)
            assertEquals(1, uploadedRects.size)
            assertEquals(901, uploadedRects[0].first.glId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun syntheticMediaUuidsNeverEnqueuePriorityFetchesOnWorldPrimsOrHuds() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val requestedUrls = CopyOnWriteArrayList<String>()
            val fetcher = TextureFetcher(
                http = recordingHttp(requestedUrls),
                capability = { "https://caps.invalid/texture" },
                scope = scope,
            )
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                createMediaTextureIdOverride = { _, _, _ -> 808 },
                uploadMediaSubRectOverride = { _, _ -> },
            )
            val syntheticMediaId = UUID.randomUUID()
            val normalFaceTexId = UUID.randomUUID()
            var pendingCalls = 0

            // World prim face with synthetic media UUID before any frame arrives: must not enqueue or fetch.
            val missingMediaTex = resolveGlesFaceBaseTexture(
                textures = textures,
                effectiveTexId = syntheticMediaId,
                mediaId = syntheticMediaId,
                isJelly = false,
                isInvisibleTex = false,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                onPendingTexture = { pendingCalls++ },
            )
            assertNull(missingMediaTex)
            assertEquals("Synthetic media miss must not mark pending texture", 0, pendingCalls)
            assertTrue("Synthetic media UUID must never trigger HTTP texture fetch", requestedUrls.isEmpty())

            // HUD preload helper must skip enqueueing synthetic media UUIDs, while allowing regular face textures.
            val faceApp = FaceAppearance(
                textureId = normalFaceTexId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            )
            assertFalse(GlesHudDrawPlanner.shouldEnqueuePreload(syntheticMediaId, syntheticMediaId))
            assertTrue(GlesHudDrawPlanner.shouldEnqueuePreload(normalFaceTexId, null))
            assertTrue(GlesHudDrawPlanner.shouldEnqueuePreload(normalFaceTexId, FaceAppearance.NULL_ID))
            assertNull(textures.getResidentMedia(syntheticMediaId))
            assertTrue("getResidentMedia on missing media must not trigger HTTP fetch", requestedUrls.isEmpty())

            // Once a media frame is uploaded, both world prims and HUDs resolve the resident top-down media texture.
            assertTrue(textures.updateMediaFrame(syntheticMediaId, mediaFrame(64, 64), 0xFFFFFFFF.toInt(), clearFirst = true))
            val residentWorldTex = resolveGlesFaceBaseTexture(
                textures = textures,
                effectiveTexId = syntheticMediaId,
                mediaId = syntheticMediaId,
                isJelly = false,
                isInvisibleTex = false,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                onPendingTexture = { pendingCalls++ },
            )
            assertNotNull(residentWorldTex)
            assertEquals(808, residentWorldTex!!.glId)
            assertTrue(residentWorldTex.isTopDown)
            assertEquals(0, pendingCalls)

            val hudPlan = GlesHudDrawPlanner.plan(
                candidates = listOf(
                    GlesHudFaceCandidate(
                        orderIndex = 0,
                        viewZ = 0f,
                        modelMatrix = identityMatrix,
                        mesh = "web-hud",
                        appearance = faceApp,
                        mediaTextureId = syntheticMediaId,
                    ),
                ),
                whiteTextureId = 1,
                resolveTexture = { id -> textures.getResidentMedia(id) },
            )
            assertEquals(1, hudPlan.blended.size)
            assertEquals(808, hudPlan.blended[0].glTextureId)
            assertTrue("HUD media command must set textureFlipY from top-down media texture", hudPlan.blended[0].textureFlipY)
            assertTrue("No HTTP texture fetch should have been issued for synthetic media UUID", requestedUrls.isEmpty())

            // Ordinary non-media face texture still enqueues priority fetch on miss.
            val missingNormalTex = resolveGlesFaceBaseTexture(
                textures = textures,
                effectiveTexId = normalFaceTexId,
                mediaId = null,
                isJelly = false,
                isInvisibleTex = false,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                onPendingTexture = { pendingCalls++ },
            )
            assertNull(missingNormalTex)
            assertEquals("Ordinary face texture miss must still mark pending texture", 1, pendingCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun glesWorldPrimFallsBackToDiffuseAndPbrUntilMediaFrameIsResidentAndRevertsOnEviction() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val requestedUrls = ArrayList<String>()
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(requestedUrls),
                capability = { "https://caps.invalid/texture" },
                scope = scope,
            )
            val syntheticMediaId = UUID.randomUUID()
            val diffuseTexId = UUID.randomUUID()
            val pbrBaseTexId = UUID.randomUUID()
            val pbrEmissiveTexId = UUID.randomUUID()
            val pbr = ResolvedPbr.resolve(
                null,
                app.linkpoint.core.scene.MaterialOverride(
                    textures = listOf(pbrBaseTexId, null, null, pbrEmissiveTexId),
                ),
            )
            val sharedPool = app.linkpoint.viewer.world.shared.SharedRenderResourcePool()
            val sampleTex = app.linkpoint.core.image.TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(ByteArray(4 * 4 * 4) { 0xFF.toByte() }),
                targetMaxDimension = 512,
            )
            sharedPool.putTexture(diffuseTexId, sampleTex)
            sharedPool.putTexture(pbrBaseTexId, sampleTex)
            sharedPool.putTexture(pbrEmissiveTexId, sampleTex)
            val glIdByUuid = hashMapOf(
                diffuseTexId to 201,
                pbrBaseTexId to 202,
                pbrEmissiveTexId to 203,
            )
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = sharedPool,
                uploadOverride = { id, data ->
                    GlesTexture(
                        glId = glIdByUuid[id] ?: 299,
                        hasAlpha = data.hasAlpha,
                        width = data.width,
                        height = data.height,
                        targetMaxDimension = data.targetMaxDimension,
                    )
                },
                deleteOverride = { _ -> },
                createMediaTextureIdOverride = { _, _, _ -> 808 },
                uploadMediaSubRectOverride = { _, _ -> },
                clockNs = { 1_000_000L },
            )
            textures.beginFrame()
            var pendingCalls = 0

            fun resolveWorldFace(material: ResolvedPbr?): Pair<GlesTexture?, GlesTexture?> {
                val gatedMediaId = resolveResidentMediaTextureId(syntheticMediaId) {
                    textures.getResidentMedia(it, TextureColorSpace.SRGB)
                }
                val baseId = effectiveBaseColorTexture(material, diffuseTexId, gatedMediaId)
                val emissiveId = effectiveSlotTexture(material, TextureSlot.EMISSIVE, gatedMediaId)
                val baseTex = resolveGlesFaceBaseTexture(
                    textures = textures,
                    effectiveTexId = baseId,
                    mediaId = gatedMediaId,
                    isJelly = false,
                    isInvisibleTex = false,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 4f,
                    targetMaxDimension = 512,
                    highPriority = false,
                    colorSpace = TextureColorSpace.SRGB,
                    onPendingTexture = { pendingCalls++ },
                )
                val emissiveTex = resolveGlesFaceSlotTexture(
                    textures = textures,
                    slotTexId = emissiveId,
                    mediaId = gatedMediaId,
                    isJelly = false,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 4f,
                    targetMaxDimension = 512,
                    highPriority = false,
                    colorSpace = TextureColorSpace.SRGB,
                    onPendingTexture = { pendingCalls++ },
                )
                return baseTex to emissiveTex
            }

            // 1. Idle Shared Media face falls back to diffuse (no PBR) and PBR base-color/emissive.
            val (idleDiffuseTex, idleNoPbrEmissive) = resolveWorldFace(material = null)
            assertEquals(201, idleDiffuseTex?.glId)
            assertNull(idleNoPbrEmissive)

            val (idlePbrBaseTex, idlePbrEmissiveTex) = resolveWorldFace(material = pbr)
            assertEquals(202, idlePbrBaseTex?.glId)
            assertEquals(203, idlePbrEmissiveTex?.glId)
            assertEquals(0, pendingCalls)
            assertTrue("Idle media fallback must never fetch synthetic media UUID over HTTP", requestedUrls.isEmpty())

            // 2. First media frame upload switches both base-color and PBR emissive to the media texture.
            assertTrue(textures.updateMediaFrame(syntheticMediaId, mediaFrame(64, 64), 0xFFFFFFFF.toInt(), clearFirst = true))
            val (liveDiffuseBase, _) = resolveWorldFace(material = null)
            assertEquals(808, liveDiffuseBase?.glId)
            assertTrue(liveDiffuseBase?.isTopDown == true)

            val (livePbrBase, livePbrEmissive) = resolveWorldFace(material = pbr)
            assertEquals(808, livePbrBase?.glId)
            assertEquals(808, livePbrEmissive?.glId)
            assertTrue("Live media bind must never fetch synthetic media UUID over HTTP", requestedUrls.isEmpty())

            // 3. Eviction reverts both diffuse and PBR faces back to their fallback textures.
            textures.clearMediaTextures()
            val (revertedDiffuseTex, _) = resolveWorldFace(material = null)
            assertEquals(201, revertedDiffuseTex?.glId)

            val (revertedPbrBaseTex, revertedPbrEmissiveTex) = resolveWorldFace(material = pbr)
            assertEquals(202, revertedPbrBaseTex?.glId)
            assertEquals(203, revertedPbrEmissiveTex?.glId)
            assertEquals(0, pendingCalls)
            assertTrue("Evicted media fallback must never fetch synthetic media UUID over HTTP", requestedUrls.isEmpty())
            sharedPool.shutdown()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun constrainedTierCapsMediaTextureDimensionsEvenWhenHardwareMaxIsLargerAndPreservesHighEnd() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            val createdSizes = ArrayList<Pair<Int, Int>>()
            val uploadedRects = ArrayList<Pair<GlesTexture, MediaFrame>>()
            val constrainedCache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                maxTextureSize = 4096,
                deviceTier = DeviceTier.CONSTRAINED,
                createMediaTextureIdOverride = { w, h, _ ->
                    createdSizes += w to h
                    1001
                },
                uploadMediaSubRectOverride = { tex, frame -> uploadedRects += tex to frame },
            )
            assertEquals(DeviceTierDefaults.CONSTRAINED.maxTextureDimension, constrainedCache.effectiveMediaMaxDimension)

            val mediaId = UUID.randomUUID()
            val oversized = mediaFrame(textureWidth = 1024, textureHeight = 512)
            assertTrue(constrainedCache.updateMediaFrame(mediaId, oversized, 0xFF224466.toInt(), clearFirst = true))
            assertEquals(listOf(256 to 256, 256 to 256), createdSizes)
            val allocated = constrainedCache.peekResident(mediaId)
            assertNotNull(allocated)
            assertEquals(256, allocated!!.width)
            assertEquals(256, allocated.height)
            assertEquals(256L * 256L * 4L * 2L, constrainedCache.mediaTextureBytesUsed)
            assertTrue("Out-of-bounds dirty rect after CONSTRAINED clamping must be rejected", uploadedRects.isEmpty())

            // In-bounds dirty rect within the clamped 256x256 surface succeeds for both SRGB and LINEAR variants.
            val inBounds = mediaFrame(textureWidth = 256, textureHeight = 256, dirtyX = 0, dirtyY = 0, dirtyWidth = 128, dirtyHeight = 128)
            assertTrue(constrainedCache.updateMediaFrame(mediaId, inBounds, 0xFF224466.toInt(), clearFirst = false))
            assertEquals(2, uploadedRects.size)

            // HIGH_END tier preserves up to ObjectMediaPlayback.MAX_TEXTURE_SIZE (2048 px).
            val highEndCreatedSizes = ArrayList<Pair<Int, Int>>()
            val highEndCache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                maxTextureSize = 4096,
                deviceTier = DeviceTier.HIGH_END,
                createMediaTextureIdOverride = { w, h, _ ->
                    highEndCreatedSizes += w to h
                    1002
                },
                uploadMediaSubRectOverride = { _, _ -> },
            )
            assertEquals(ObjectMediaPlayback.MAX_TEXTURE_SIZE, highEndCache.effectiveMediaMaxDimension)
            val highEndMediaId = UUID.randomUUID()
            assertTrue(highEndCache.updateMediaFrame(highEndMediaId, mediaFrame(2048, 1024, dirtyX = 0, dirtyY = 0, dirtyWidth = 64, dirtyHeight = 64), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(listOf(2048 to 1024, 2048 to 1024), highEndCreatedSizes)

            // Dynamic tier downgrade to CONSTRAINED immediately tightens effectiveMediaMaxDimension
            // and evicts oversized resident media textures.
            highEndCache.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertEquals(256, highEndCache.effectiveMediaMaxDimension)
            assertNull(highEndCache.peekResident(highEndMediaId))
            assertEquals(0L, highEndCache.mediaTextureBytesUsed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun glesMediaTextureClampsToDeviceTierAndEvictsViaOnBeforeDestroyTexture() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            val nextGlId = AtomicInteger(100)
            val createdSizes = ArrayList<Pair<Int, Int>>()
            val deletedGlIds = ArrayList<Int>()
            val beforeDestroyEvents = ArrayList<Triple<UUID, Int, Int?>>()
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                maxTextureSize = 2048,
                deleteOverride = { deletedGlIds += it },
                createMediaTextureIdOverride = { w, h, _ ->
                    createdSizes += w to h
                    nextGlId.incrementAndGet()
                },
                uploadMediaSubRectOverride = { _, _ -> },
                deviceTier = DeviceTier.CONSTRAINED,
            )
            textures.onBeforeDestroyTexture = { id, oldGlId, replacementGlId ->
                beforeDestroyEvents += Triple(id, oldGlId, replacementGlId)
            }
            // Budget holds exactly 1 constrained 256x256 ES 3.0 media pair (SRGB + LINEAR = 524,288 bytes).
            val oneConstrainedMediaBytes = 256L * 256L * 4L * 2L
            textures.budgetBytes = oneConstrainedMediaBytes

            val media1 = UUID.randomUUID()
            val media2 = UUID.randomUUID()

            // Frame requests 1024x1024, but CONSTRAINED tier clamps allocation to 256x256.
            textures.beginFrame()
            assertTrue(textures.updateMediaFrame(media1, mediaFrame(1024, 1024), 0xFF112233.toInt(), clearFirst = true))
            assertEquals(listOf(256 to 256, 256 to 256), createdSizes)
            assertEquals(oneConstrainedMediaBytes, textures.mediaTextureBytesUsed)

            // Advance 2 frames so media1 is eligible for LRU eviction when media2 arrives.
            textures.beginFrame()
            textures.beginFrame()
            assertTrue(textures.updateMediaFrame(media2, mediaFrame(512, 512), 0xFF112233.toInt(), clearFirst = true))
            assertEquals(listOf(256 to 256, 256 to 256, 256 to 256, 256 to 256), createdSizes)
            assertEquals(oneConstrainedMediaBytes, textures.textureBytesUsed + textures.mediaTextureBytesUsed)
            assertNull("media1 must be evicted to stay within tier VRAM budget", textures.peekResident(media1))
            assertNotNull("media2 must remain resident", textures.peekResident(media2))
            assertEquals(
                listOf(
                    Triple(media1, 101, null),
                    Triple(media1, 102, null),
                ),
                beforeDestroyEvents,
            )
            assertEquals(listOf(101, 102), deletedGlIds)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fillMediaClearBufferPopulatesDirectByteBufferDirectlyWithRgbaBytes() {
        val direct = ByteBuffer.allocateDirect(4 * 2 * 4)
        val argb = 0x80112233.toInt() // A=0x80, R=0x11, G=0x22, B=0x33
        fillMediaClearBuffer(direct, width = 4, height = 2, backgroundColorArgb = argb)

        assertTrue("Buffer must remain direct", direct.isDirect)
        assertEquals(0, direct.position())
        assertEquals(4 * 2 * 4, direct.limit())
        for (pixel in 0 until 8) {
            assertEquals(0x11.toByte(), direct.get())
            assertEquals(0x22.toByte(), direct.get())
            assertEquals(0x33.toByte(), direct.get())
            assertEquals(0x80.toByte(), direct.get())
        }
        assertFalse(direct.hasRemaining())
    }

    @Test
    fun fillRgbaClearBufferWritesArgbPixelsDirectlyIntoDirectByteBuffer() {
        val buf = ByteBuffer.allocateDirect(2 * 2 * 4)
        fillRgbaClearBuffer(buf, width = 2, height = 2, backgroundColorArgb = 0xAA112233.toInt())
        assertEquals(0, buf.position())
        assertEquals(16, buf.limit())
        for (pixel in 0 until 4) {
            assertEquals(0x11.toByte(), buf.get())
            assertEquals(0x22.toByte(), buf.get())
            assertEquals(0x33.toByte(), buf.get())
            assertEquals(0xAA.toByte(), buf.get())
        }
    }

    @Test
    fun drainAndUploadPreservesActivePausedMediaPastMaxInactiveAndPrunesAfterDeactivation() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            val nextGlId = AtomicInteger(712)
            val deletedGlIds = ArrayList<Int>()
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                deleteOverride = { deletedGlIds += it },
                createMediaTextureIdOverride = { _, _, _ -> nextGlId.getAndIncrement() },
                uploadMediaSubRectOverride = { _, _ -> },
            )
            val drawCache = RetainedGlesDrawCache<String>()
            val objectId = UUID.randomUUID()
            val mediaTexId = UUID.randomUUID()
            val impl = mediaImpl(objectId, faceIndex = 0, mediaTextureId = mediaTexId, needsNewTexture = true)
            val activeIds = mutableSetOf(mediaTexId)
            textures.collectActiveTextureIds = { activeIds.toSet() }

            // Upload an initial media frame, then freeze the scene (retained draw cache stays clean).
            val uploaded = drainAndUploadGlesMediaFrames(
                drainFrames = { listOf(MediaFrameEvent(objectId, 0, mediaFrame(64, 64))) },
                mediaImplFor = { _, _ -> impl },
                markMediaTextureCreated = { _, _ -> },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = System.currentTimeMillis(),
            )
            assertTrue(uploaded)
            warmDrawCache(drawCache, glId = 712)

            // Advance past MAX_INACTIVE_MS with no new frames while mediaTexId remains active.
            val staleNowMs = System.currentTimeMillis() + ObjectMediaPlayback.MAX_INACTIVE_MS + 60_000L
            val afterStillScene = drainAndUploadGlesMediaFrames(
                drainFrames = { emptyList() },
                mediaImplFor = { _, _ -> impl },
                markMediaTextureCreated = { _, _ -> },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = staleNowMs,
            )
            assertFalse(afterStillScene)
            assertNotNull("Visible paused media texture must stay resident while active", textures.peekResident(mediaTexId))
            assertEquals(712, textures.peekResident(mediaTexId, TextureColorSpace.SRGB)?.glId)
            assertEquals(713, textures.peekResident(mediaTexId)?.glId)
            assertTrue("Active paused media GL textures must not be deleted", deletedGlIds.isEmpty())
            assertTrue("Active paused SRGB media GL texture must remain tracked as top-down", textures.isTopDownGlId(712))
            assertTrue("Active paused LINEAR media GL texture must remain tracked as top-down", textures.isTopDownGlId(713))
            assertTrue("Active paused SRGB media GL texture must remain tracked as sRGB", textures.isSrgbGlId(712))
            assertFalse("Retained draw cache must remain clean on still scene", drawCache.isDirty)

            // Remove mediaTexId from the active set and advance past MAX_INACTIVE_MS -> pruned cleanly.
            val _ = activeIds.remove(mediaTexId)
            val afterDeactivationMs = staleNowMs + ObjectMediaPlayback.MAX_INACTIVE_MS + 1L
            val afterDeactivation = drainAndUploadGlesMediaFrames(
                drainFrames = { emptyList() },
                mediaImplFor = { _, _ -> impl },
                markMediaTextureCreated = { _, _ -> },
                textures = textures,
                retainedDrawCache = drawCache,
                nowMs = afterDeactivationMs,
            )
            assertFalse(afterDeactivation)
            assertNull("Deactivated media texture must be pruned once idle", textures.peekResident(mediaTexId))
            assertEquals(listOf(712, 713), deletedGlIds)
            assertFalse("Pruned SRGB GL texture ID must be removed from topDownGlIds", textures.isTopDownGlId(712))
            assertFalse("Pruned LINEAR GL texture ID must be removed from topDownGlIds", textures.isTopDownGlId(713))
            assertFalse("Pruned SRGB GL texture ID must be removed from srgbGlIds", textures.isSrgbGlId(712))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pbrEmissiveSyntheticMediaUsesResidentLookupWithoutQueueingFetches() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val requestedUrls = CopyOnWriteArrayList<String>()
            val fetcher = TextureFetcher(
                http = recordingHttp(requestedUrls),
                capability = { "https://caps.invalid/texture" },
                scope = scope,
            )
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                createMediaTextureIdOverride = { _, _, _ -> 815 },
                uploadMediaSubRectOverride = { _, _ -> },
            )
            val syntheticMediaId = UUID.randomUUID()
            val ordinaryEmissiveId = UUID.randomUUID()
            val pbr = ResolvedPbr.resolve(
                GltfMaterial(textures = mapOf(TextureSlot.EMISSIVE to ordinaryEmissiveId)),
                override = null,
            )
            var pendingCalls = 0

            // PBR emissive slot overridden by synthetic media UUID before any frame arrives:
            // must use resident-only lookup without queueing priority fetches or HTTP requests.
            val mediaEmissiveId = effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, syntheticMediaId)
            assertEquals(syntheticMediaId, mediaEmissiveId)
            val missingEmissive = resolveGlesFaceSlotTexture(
                textures = textures,
                slotTexId = mediaEmissiveId,
                mediaId = syntheticMediaId,
                isJelly = false,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                onPendingTexture = { pendingCalls++ },
            )
            assertNull(missingEmissive)
            assertEquals("Synthetic media emissive miss must not mark pending texture", 0, pendingCalls)
            assertTrue("Synthetic media emissive UUID must never trigger HTTP texture fetch", requestedUrls.isEmpty())

            // Once a media frame is uploaded, PBR emissive resolves the resident top-down media texture.
            assertTrue(textures.updateMediaFrame(syntheticMediaId, mediaFrame(64, 64), 0xFFFFFFFF.toInt(), clearFirst = true))
            val residentEmissive = resolveGlesFaceSlotTexture(
                textures = textures,
                slotTexId = mediaEmissiveId,
                mediaId = syntheticMediaId,
                isJelly = false,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                onPendingTexture = { pendingCalls++ },
            )
            assertNotNull(residentEmissive)
            assertEquals(815, residentEmissive!!.glId)
            assertTrue(residentEmissive.isTopDown)
            assertEquals(0, pendingCalls)
            assertTrue("Resident synthetic media emissive lookup must never trigger HTTP fetch", requestedUrls.isEmpty())

            // FaceAppearance.NULL_ID must never be treated as a valid media UUID.
            val nullIdResult = resolveGlesFaceSlotTexture(
                textures = textures,
                slotTexId = FaceAppearance.NULL_ID,
                mediaId = FaceAppearance.NULL_ID,
                isJelly = false,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                onPendingTexture = { pendingCalls++ },
            )
            assertNull(nullIdResult)
            assertEquals("FaceAppearance.NULL_ID must not bypass standard slot lookup", 1, pendingCalls)

            // Ordinary non-media PBR emissive texture still enqueues priority fetch on miss.
            val resolvedOrdinaryEmissive = effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, null)
            assertEquals(ordinaryEmissiveId, resolvedOrdinaryEmissive)
            val missingOrdinaryEmissive = resolveGlesFaceSlotTexture(
                textures = textures,
                slotTexId = resolvedOrdinaryEmissive,
                mediaId = null,
                isJelly = false,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                onPendingTexture = { pendingCalls++ },
            )
            assertNull(missingOrdinaryEmissive)
            assertEquals("Ordinary PBR emissive miss must still mark pending texture", 2, pendingCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun updateDeviceTierDowngradeEvictsOversizedMediaAndRetainsCompliantMedia() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            val nextGlId = AtomicInteger(100)
            val deletedGlIds = ArrayList<Int>()
            val beforeDestroyEvents = ArrayList<Triple<UUID, Int, Int?>>()
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                maxTextureSize = 4096,
                deleteOverride = { deletedGlIds += it },
                createMediaTextureIdOverride = { _, _, _ -> nextGlId.incrementAndGet() },
                uploadMediaSubRectOverride = { _, _ -> },
                deviceTier = DeviceTier.HIGH_END,
            )
            cache.onBeforeDestroyTexture = { id, oldGlId, replacementGlId ->
                beforeDestroyEvents += Triple(id, oldGlId, replacementGlId)
            }

            val oversizedWideId = UUID.randomUUID()
            val oversizedTallId = UUID.randomUUID()
            val compliantId = UUID.randomUUID()
            val veryLargeId = UUID.randomUUID()
            cache.collectActiveTextureIds = { setOf(oversizedWideId, oversizedTallId, compliantId, veryLargeId) }

            assertTrue(cache.updateMediaFrame(oversizedWideId, mediaFrame(1024, 256), 0xFF000000.toInt(), clearFirst = true))
            assertTrue(cache.updateMediaFrame(oversizedTallId, mediaFrame(256, 512), 0xFF000000.toInt(), clearFirst = true))
            assertTrue(cache.updateMediaFrame(compliantId, mediaFrame(256, 256), 0xFF000000.toInt(), clearFirst = true))

            val wideSrgbGlId = cache.peekResident(oversizedWideId, TextureColorSpace.SRGB)!!.glId
            val wideLinearGlId = cache.peekResident(oversizedWideId)!!.glId
            val tallSrgbGlId = cache.peekResident(oversizedTallId, TextureColorSpace.SRGB)!!.glId
            val tallLinearGlId = cache.peekResident(oversizedTallId)!!.glId
            val compliantGlId = cache.peekResident(compliantId)!!.glId

            // Downgrade HIGH_END (2048) -> STANDARD (1024): all three are <= 1024, so none are evicted.
            cache.updateDeviceTier(DeviceTier.STANDARD)
            assertEquals(1024, cache.effectiveMediaMaxDimension)
            assertTrue(beforeDestroyEvents.isEmpty())
            assertTrue(deletedGlIds.isEmpty())
            assertNotNull(cache.peekResident(oversizedWideId))
            assertNotNull(cache.peekResident(oversizedTallId))
            assertNotNull(cache.peekResident(compliantId))

            // Add a 1024x1024 media texture at STANDARD tier.
            assertTrue(cache.updateMediaFrame(veryLargeId, mediaFrame(2048, 1024), 0xFF000000.toInt(), clearFirst = true))
            val veryLargeSrgbGlId = cache.peekResident(veryLargeId, TextureColorSpace.SRGB)!!.glId
            val veryLargeLinearGlId = cache.peekResident(veryLargeId)!!.glId

            // Downgrade STANDARD (1024) -> CONSTRAINED (256): oversized media textures are evicted immediately,
            // even while actively visible; compliant 256x256 media stays resident.
            cache.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertEquals(256, cache.effectiveMediaMaxDimension)
            assertNull(cache.peekResident(oversizedWideId))
            assertNull(cache.peekResident(oversizedTallId))
            assertNull(cache.peekResident(veryLargeId))
            assertEquals(compliantGlId, cache.peekResident(compliantId)?.glId)

            val expectedCompliantBytes = 256L * 256L * 4L * 2L
            assertEquals(expectedCompliantBytes, cache.mediaTextureBytesUsed)
            assertEquals(0L, cache.textureBytesUsed)
            assertEquals(
                setOf(
                    Triple(oversizedWideId, wideSrgbGlId, null),
                    Triple(oversizedWideId, wideLinearGlId, null),
                    Triple(oversizedTallId, tallSrgbGlId, null),
                    Triple(oversizedTallId, tallLinearGlId, null),
                    Triple(veryLargeId, veryLargeSrgbGlId, null),
                    Triple(veryLargeId, veryLargeLinearGlId, null),
                ),
                beforeDestroyEvents.toSet(),
            )
            assertEquals(
                setOf(
                    wideSrgbGlId,
                    wideLinearGlId,
                    tallSrgbGlId,
                    tallLinearGlId,
                    veryLargeSrgbGlId,
                    veryLargeLinearGlId,
                ),
                deletedGlIds.toSet(),
            )

            // Upgrade CONSTRAINED -> HIGH_END must not evict resident media textures.
            cache.updateDeviceTier(DeviceTier.HIGH_END)
            assertEquals(ObjectMediaPlayback.MAX_TEXTURE_SIZE, cache.effectiveMediaMaxDimension)
            assertEquals(compliantGlId, cache.peekResident(compliantId)?.glId)
            assertEquals(6, beforeDestroyEvents.size)
            assertEquals(6, deletedGlIds.size)
            assertEquals(expectedCompliantBytes, cache.mediaTextureBytesUsed)

            // Hardware-clamped cache where effectiveMediaMaxDimension does not decrease keeps media intact.
            val clampedDeletes = ArrayList<Int>()
            val clampedCache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                maxTextureSize = 256,
                deleteOverride = { clampedDeletes += it },
                createMediaTextureIdOverride = { _, _, _ -> nextGlId.incrementAndGet() },
                uploadMediaSubRectOverride = { _, _ -> },
                deviceTier = DeviceTier.HIGH_END,
            )
            val clampedMediaId = UUID.randomUUID()
            assertTrue(clampedCache.updateMediaFrame(clampedMediaId, mediaFrame(256, 256), 0xFF000000.toInt(), clearFirst = true))
            clampedCache.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertEquals(256, clampedCache.effectiveMediaMaxDimension)
            assertNotNull(clampedCache.peekResident(clampedMediaId))
            assertTrue(clampedDeletes.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unownedBomSentinelsResolveToNullAndNeverEnqueuePriorityOrInvokeOnPendingTexture() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val requestedUrls = CopyOnWriteArrayList<String>()
            val fetcher = TextureFetcher(
                http = recordingHttp(requestedUrls),
                capability = { "https://example.invalid/cap/texture" },
                scope = scope,
            )
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                deleteOverride = {},
            )
            var pendingCalls = 0

            for (channel in AvatarTextureSlots.BOM_CHANNELS) {
                val resolvedBase = AvatarAppearanceResolver.resolveFaceTexture(
                    id = channel.sentinelUuid,
                    hasOwnerAvatar = false,
                )
                assertNull(resolvedBase.textureId)
                assertFalse(resolvedBase.isBom)
                assertFalse(resolvedBase.isInvisible)

                val baseTex = resolveGlesFaceBaseTexture(
                    textures = textures,
                    effectiveTexId = resolvedBase.textureId,
                    mediaId = null,
                    isJelly = false,
                    isInvisibleTex = resolvedBase.isInvisible,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 4f,
                    targetMaxDimension = 512,
                    highPriority = false,
                    onPendingTexture = { pendingCalls++ },
                )
                assertNull(baseTex)

                val resolvedSlot = AvatarAppearanceResolver.resolveSecondaryTexture(
                    id = channel.sentinelUuid,
                    hasOwnerAvatar = false,
                )
                assertNull(resolvedSlot)

                val slotTex = resolveGlesFaceSlotTexture(
                    textures = textures,
                    slotTexId = resolvedSlot,
                    mediaId = null,
                    isJelly = false,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 4f,
                    targetMaxDimension = 512,
                    highPriority = false,
                    onPendingTexture = { pendingCalls++ },
                )
                assertNull(slotTex)
            }

            assertEquals("Filtered unowned BoM sentinels must never invoke onPendingTexture", 0, pendingCalls)
            assertEquals("Filtered unowned BoM sentinels must never enqueue priority loads", 0, textures.drainPriorityQueue())
            assertTrue("Filtered unowned BoM sentinels must never issue HTTP texture requests", requestedUrls.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun createGlMediaTextureFailureDeletesHandleSkipsTopDownAndAbortsReplacementCleanly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            var nextHandle = 401
            val deletedGlIds = ArrayList<Int>()
            val staleErrors = ArrayDeque<Int>()
            var boundTextureId = -1
            var texImageError = GLES20.GL_NO_ERROR
            var pendingError = GLES20.GL_NO_ERROR
            val glOps = object : GlesTextureGlOps {
                override fun glGenTexture(): Int = nextHandle++
                override fun glDeleteTexture(glId: Int) {
                    deletedGlIds += glId
                }

                override fun glActiveTexture(texture: Int) = Unit
                override fun glBindTexture(target: Int, texture: Int) {
                    if (target == GLES20.GL_TEXTURE_2D) boundTextureId = texture
                }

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
                    if (texImageError != GLES20.GL_NO_ERROR && pendingError == GLES20.GL_NO_ERROR) {
                        pendingError = texImageError
                    }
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
                override fun glGetError(): Int {
                    if (staleErrors.isNotEmpty()) return staleErrors.removeFirst()
                    val err = pendingError
                    pendingError = GLES20.GL_NO_ERROR
                    return err
                }
            }

            val uploadedRects = ArrayList<Pair<Int, MediaFrame>>()
            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                uploadMediaSubRectOverride = { tex, frame -> uploadedRects += tex.glId to frame },
                glOps = glOps,
            )
            val mediaId = UUID.randomUUID()

            // 1. Initial media texture glTexImage2D fails with GL_OUT_OF_MEMORY -> handle deleted, not resident.
            texImageError = GLES20.GL_OUT_OF_MEMORY
            assertFalse(textures.updateMediaFrame(mediaId, mediaFrame(64, 64), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(listOf(401), deletedGlIds)
            assertEquals(0, boundTextureId)
            assertFalse(textures.isTopDownGlId(401))
            assertNull(textures.peekResident(mediaId))
            assertEquals(0L, textures.mediaTextureBytesUsed)
            assertTrue(uploadedRects.isEmpty())

            // 2. Stale pre-existing errors are drained before glTexImage2D; retry succeeds cleanly for SRGB (402) and LINEAR (403).
            texImageError = GLES20.GL_NO_ERROR
            staleErrors.addLast(GLES20.GL_INVALID_OPERATION)
            staleErrors.addLast(GLES20.GL_INVALID_VALUE)
            assertTrue(textures.updateMediaFrame(mediaId, mediaFrame(64, 64), 0xFF000000.toInt(), clearFirst = true))
            assertTrue(staleErrors.isEmpty())
            assertEquals(0, boundTextureId)
            assertEquals(402, textures.peekResident(mediaId, TextureColorSpace.SRGB)?.glId)
            assertEquals(403, textures.peekResident(mediaId)?.glId)
            assertTrue(textures.isTopDownGlId(402))
            assertTrue(textures.isTopDownGlId(403))
            assertTrue(textures.isSrgbGlId(402))
            assertFalse(textures.isSrgbGlId(403))
            assertEquals(2, uploadedRects.size)
            assertEquals(listOf(402, 403), uploadedRects.map { it.first })

            // 3. Replacement allocation fails on resize -> failed handle deleted, prior resident textures preserved.
            texImageError = GLES20.GL_OUT_OF_MEMORY
            assertFalse(textures.updateMediaFrame(mediaId, mediaFrame(128, 128), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(listOf(401, 404), deletedGlIds)
            assertEquals(0, boundTextureId)
            assertFalse(textures.isTopDownGlId(404))
            assertFalse(textures.isSrgbGlId(404))
            assertEquals(402, textures.peekResident(mediaId, TextureColorSpace.SRGB)?.glId)
            assertEquals(403, textures.peekResident(mediaId)?.glId)
            assertTrue(textures.isTopDownGlId(402))
            assertTrue(textures.isTopDownGlId(403))
            assertTrue(textures.isSrgbGlId(402))
            assertEquals(2, uploadedRects.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun es3MediaTextureAllocatesHardwareSrgbAndLinearVariantsWithExpectedGlFormats() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            var nextHandle = 601
            val allocatedCalls = ArrayList<Triple<Int, Int, Int>>() // (boundTexId, internalFormat, format)
            var boundTexId = 0
            val glOps = object : GlesTextureGlOps {
                override fun glGenTexture(): Int = nextHandle++
                override fun glDeleteTexture(glId: Int) = Unit
                override fun glActiveTexture(texture: Int) = Unit
                override fun glBindTexture(target: Int, texture: Int) {
                    if (target == GLES20.GL_TEXTURE_2D) boundTexId = texture
                }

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
                    allocatedCalls += Triple(boundTexId, internalFormat, format)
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

            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                uploadMediaSubRectOverride = { _, _ -> },
                glOps = glOps,
            )
            val mediaId = UUID.randomUUID()
            assertTrue(textures.updateMediaFrame(mediaId, mediaFrame(64, 32), 0xFF000000.toInt(), clearFirst = true))

            assertEquals(
                listOf(
                    Triple(601, GLES30.GL_SRGB8_ALPHA8, GLES20.GL_RGBA),
                    Triple(602, GLES20.GL_RGBA, GLES20.GL_RGBA),
                ),
                allocatedCalls,
            )

            val srgbTex = textures.getResidentMedia(mediaId, TextureColorSpace.SRGB)
            assertNotNull(srgbTex)
            assertEquals(601, srgbTex!!.glId)
            assertTrue("ES 3.0 SRGB media texture must set isSrgb = true", srgbTex.isSrgb)
            assertTrue("ES 3.0 SRGB media texture must be tracked in srgbGlIds", textures.isSrgbGlId(601))
            assertTrue(srgbTex.isTopDown)

            val linearTex = textures.getResidentMedia(mediaId, TextureColorSpace.LINEAR)
            assertNotNull(linearTex)
            assertEquals(602, linearTex!!.glId)
            assertFalse("ES 3.0 LINEAR media texture must set isSrgb = false", linearTex.isSrgb)
            assertFalse("ES 3.0 LINEAR media texture must not be tracked in srgbGlIds", textures.isSrgbGlId(602))
            assertTrue(linearTex.isTopDown)

            // World prim faces request SRGB and get the hardware sRGB texture; HUD faces request default LINEAR.
            val worldTex = resolveGlesFaceBaseTexture(
                textures = textures,
                effectiveTexId = mediaId,
                mediaId = mediaId,
                isJelly = false,
                isInvisibleTex = false,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                colorSpace = TextureColorSpace.SRGB,
                onPendingTexture = {},
            )
            assertEquals(601, worldTex?.glId)
            assertTrue(worldTex!!.isSrgb)
            assertEquals(602, textures.getResidentMedia(mediaId)?.glId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun es2MediaTextureAllocatesSingleLinearRgbaTextureWithoutSrgb() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            var nextHandle = 701
            val allocatedCalls = ArrayList<Triple<Int, Int, Int>>() // (boundTexId, internalFormat, format)
            var boundTexId = 0
            val glOps = object : GlesTextureGlOps {
                override fun glGenTexture(): Int = nextHandle++
                override fun glDeleteTexture(glId: Int) = Unit
                override fun glActiveTexture(texture: Int) = Unit
                override fun glBindTexture(target: Int, texture: Int) {
                    if (target == GLES20.GL_TEXTURE_2D) boundTexId = texture
                }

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
                    allocatedCalls += Triple(boundTexId, internalFormat, format)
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

            val textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                uploadMediaSubRectOverride = { _, _ -> },
                glOps = glOps,
            )
            val mediaId = UUID.randomUUID()
            assertTrue(textures.updateMediaFrame(mediaId, mediaFrame(64, 32), 0xFF000000.toInt(), clearFirst = true))

            assertEquals(
                listOf(Triple(701, GLES20.GL_RGBA, GLES20.GL_RGBA)),
                allocatedCalls,
            )

            val srgbLookup = textures.getResidentMedia(mediaId, TextureColorSpace.SRGB)
            val linearLookup = textures.getResidentMedia(mediaId, TextureColorSpace.LINEAR)
            assertNotNull(srgbLookup)
            assertNotNull(linearLookup)
            assertEquals(701, srgbLookup!!.glId)
            assertEquals(701, linearLookup!!.glId)
            assertFalse("ES 2.0 media texture must set isSrgb = false", srgbLookup.isSrgb)
            assertFalse("ES 2.0 media texture must not be tracked in srgbGlIds", textures.isSrgbGlId(701))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun es3MediaTextureUsesImmutableStorageAndPboDirtyRectWithNullMapAndEs2Fallbacks() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = recordingHttp(CopyOnWriteArrayList()),
                capability = { null },
                scope = scope,
            )
            var nextTexHandle = 801
            var nextBufHandle = 901
            val storageCalls = ArrayList<Triple<Int, Int, Int>>() // (boundTex, levels, internalFormat)
            val texImageCalls = ArrayList<Pair<Int, Int>>() // (boundTex, internalFormat)
            val subImageCalls = ArrayList<Pair<Boolean, Int>>() // (viaPbo, boundPboAtCall)
            val subImageRects = ArrayList<List<Int>>() // [x, y, w, h]
            val generatedBuffers = ArrayList<Int>()
            val deletedBuffers = ArrayList<Int>()
            val pboBuffers = HashMap<Int, ByteBuffer>()
            var boundTexId = 0
            var boundPboId = 0
            var mapReturnsNull = false

            val glOps = object : GlesTextureGlOps {
                override val supportsEs3StorageAndPbo: Boolean = true
                override fun glGenTexture(): Int = nextTexHandle++
                override fun glDeleteTexture(glId: Int) = Unit
                override fun glActiveTexture(texture: Int) = Unit
                override fun glBindTexture(target: Int, texture: Int) {
                    if (target == GLES20.GL_TEXTURE_2D) boundTexId = texture
                }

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
                    val _ = texImageCalls.add(boundTexId to internalFormat)
                }

                override fun glTexStorage2D(
                    target: Int,
                    levels: Int,
                    internalFormat: Int,
                    width: Int,
                    height: Int,
                ) {
                    val _ = storageCalls.add(Triple(boundTexId, levels, internalFormat))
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
                    val _ = subImageCalls.add(false to boundPboId)
                    val _ = subImageRects.add(listOf(xoffset, yoffset, width, height))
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
                    val _ = subImageCalls.add(true to boundPboId)
                    val _ = subImageRects.add(listOf(xoffset, yoffset, width, height))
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

                override fun glGenBuffer(): Int {
                    val id = nextBufHandle++
                    val _ = generatedBuffers.add(id)
                    return id
                }

                override fun glDeleteBuffer(bufferId: Int) {
                    val _ = deletedBuffers.add(bufferId)
                    val _ = pboBuffers.remove(bufferId)
                }

                override fun glBindBuffer(target: Int, buffer: Int) {
                    if (target == GLES30.GL_PIXEL_UNPACK_BUFFER) boundPboId = buffer
                }

                override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) {
                    if (target == GLES30.GL_PIXEL_UNPACK_BUFFER) {
                        pboBuffers[boundPboId] = ByteBuffer.allocate(size)
                    }
                }

                private val queuedErrors = ArrayDeque<Int>()

                override fun glMapBufferRange(target: Int, offset: Int, length: Int, access: Int): ByteBuffer? {
                    if (mapReturnsNull) {
                        queuedErrors.addLast(GLES20.GL_OUT_OF_MEMORY)
                        return null
                    }
                    return pboBuffers[boundPboId]?.also { val _ = it.clear() }
                }

                override fun glUnmapBuffer(target: Int): Boolean = true
                override fun glGenerateMipmap(target: Int) = Unit
                override fun glGetError(): Int = if (queuedErrors.isNotEmpty()) queuedErrors.removeFirst() else GLES20.GL_NO_ERROR
            }

            // 1. ES 3.0 media creation uses glTexStorage2D (GL_SRGB8_ALPHA8 + GL_RGBA8) and PBO sub-image uploads.
            val es3Textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                glOps = glOps,
            )
            val mediaId = UUID.randomUUID()
            val fullFrame = mediaFrame(textureWidth = 64, textureHeight = 32)
            assertTrue(es3Textures.updateMediaFrame(mediaId, fullFrame, 0xFF000000.toInt(), clearFirst = true))
            assertEquals(
                listOf(
                    Triple(801, 1, GLES30.GL_SRGB8_ALPHA8),
                    Triple(802, 1, GLES30.GL_RGBA8),
                ),
                storageCalls,
            )
            assertTrue("ES 3.0 media allocation must not call mutable glTexImage2D", texImageCalls.isEmpty())
            assertEquals(4, subImageCalls.size) // 2 clear uploads + 2 dirty-rect uploads
            assertTrue(subImageCalls.all { it.first && it.second != 0 })
            assertEquals("PBO must be unbound after media upload", 0, boundPboId)

            // 2. Dirty-rect update with null glMapBufferRange falls back cleanly to direct CPU glTexSubImage2D without leaking GL errors.
            subImageCalls.clear()
            subImageRects.clear()
            mapReturnsNull = true
            val dirtyFrame = mediaFrame(
                textureWidth = 64,
                textureHeight = 32,
                dirtyX = 8,
                dirtyY = 4,
                dirtyWidth = 16,
                dirtyHeight = 12,
            )
            assertTrue(es3Textures.updateMediaFrame(mediaId, dirtyFrame, 0xFF000000.toInt(), clearFirst = false))
            assertEquals(2, subImageCalls.size)
            assertTrue(subImageCalls.all { !it.first && it.second == 0 })
            assertEquals(listOf(listOf(8, 4, 16, 12), listOf(8, 4, 16, 12)), subImageRects)
            assertEquals(0, boundPboId)
            assertEquals("Dirty-rect PBO fallback must not leak GL errors", GLES20.GL_NO_ERROR, glOps.glGetError())

            es3Textures.destroy()
            assertEquals(generatedBuffers.toSet(), deletedBuffers.toSet())

            // 3. ES 2.0 media creation and dirty-rect update stay on mutable glTexImage2D + direct CPU glTexSubImage2D.
            storageCalls.clear()
            texImageCalls.clear()
            subImageCalls.clear()
            generatedBuffers.clear()
            mapReturnsNull = false
            val es2Textures = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                glOps = glOps,
            )
            val es2MediaId = UUID.randomUUID()
            assertTrue(es2Textures.updateMediaFrame(es2MediaId, fullFrame, 0xFF000000.toInt(), clearFirst = true))
            assertTrue(storageCalls.isEmpty())
            assertTrue(generatedBuffers.isEmpty())
            assertEquals(listOf(803 to GLES20.GL_RGBA), texImageCalls)
            assertEquals(listOf(false to 0), subImageCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun glesHudDrawPlannerAppliesAutoScaleUvTransformWithTopDownFlipAndPreservesDisabledOrPot() {
        val mediaId = UUID.randomUUID()
        val nonPotTex = GlesTexture(glId = 901, hasAlpha = false, width = 1024, height = 512, isTopDown = true)
        val potTex = GlesTexture(glId = 902, hasAlpha = false, width = 512, height = 256, isTopDown = true)
        val faceApp = FaceAppearance(
            textureId = mediaId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

        val candidates = listOf(
            // 1. autoScale = true on non-PoT 1000x500 in 1024x512 top-down media texture.
            GlesHudFaceCandidate(
                orderIndex = 0,
                viewZ = 0f,
                modelMatrix = identityMatrix,
                mesh = "hud-auto-scale",
                appearance = faceApp,
                mediaTextureId = mediaId,
                mediaAutoScale = true,
                mediaWidthPx = 1000,
                mediaHeightPx = 500,
            ),
            // 2. autoScale = false on non-PoT 1000x500 -> leaves khrBase null.
            GlesHudFaceCandidate(
                orderIndex = 1,
                viewZ = 0f,
                modelMatrix = identityMatrix,
                mesh = "hud-no-auto-scale",
                appearance = faceApp,
                mediaTextureId = mediaId,
                mediaAutoScale = false,
                mediaWidthPx = 1000,
                mediaHeightPx = 500,
            ),
            // 3. autoScale = true on PoT 512x256 in 512x256 -> identity, khrBase stays null.
            GlesHudFaceCandidate(
                orderIndex = 2,
                viewZ = 0f,
                modelMatrix = identityMatrix,
                mesh = "hud-pot",
                appearance = faceApp,
                mediaTextureId = mediaId,
                mediaAutoScale = true,
                mediaWidthPx = 512,
                mediaHeightPx = 256,
            ),
        )

        val planned = GlesHudDrawPlanner.plan(
            candidates = candidates,
            whiteTextureId = 1,
            resolveTexture = { id -> if (id == mediaId) nonPotTex else null },
        )

        assertEquals(3, planned.opaque.size)
        val scaledKhr = planned.opaque[0].khrBase
        assertNotNull("autoScale=true non-PoT HUD media must produce khrBase", scaledKhr)
        val expectedScaleU = 1000f / 1024f
        val expectedScaleV = 500f / 512f
        val expectedOffsetV = 1f - expectedScaleV
        assertEquals(0f, scaledKhr!!.offsetU, 1e-6f)
        assertEquals(expectedOffsetV, scaledKhr.offsetV, 1e-6f)
        assertEquals(expectedScaleU, scaledKhr.scaleU, 1e-6f)
        assertEquals(expectedScaleV, scaledKhr.scaleV, 1e-6f)

        // Verify shader sampling math: baseUv.y = vUv.y * scaleV + offsetV, sampleUv.y = 1 - baseUv.y
        val topSampleY = 1f - (1f * scaledKhr.scaleV + scaledKhr.offsetV)
        val bottomSampleY = 1f - (0f * scaledKhr.scaleV + scaledKhr.offsetV)
        assertEquals("Top of HUD quad must sample top of WebView content (y=0)", 0f, topSampleY, 1e-6f)
        assertEquals("Bottom of HUD quad must sample bottom of WebView content (y=scaleV)", expectedScaleV, bottomSampleY, 1e-6f)

        assertNull("autoScale=false must not inject khrBase", planned.opaque[1].khrBase)

        // Verify PoT texture produces no UV transform when resident texture matches 512x256.
        val plannedPot = GlesHudDrawPlanner.plan(
            candidates = listOf(candidates[2]),
            whiteTextureId = 1,
            resolveTexture = { id -> if (id == mediaId) potTex else null },
        )
        assertNull("PoT media texture must not inject redundant khrBase", plannedPot.opaque.single().khrBase)
    }

    @Test
    fun resolveFaceMediaAutoScaleAndGlesFullbrightRoutingWorkForNonPbrAndPbrMedia() {
        val objectId = UUID.randomUUID()
        val mediaId = UUID.randomUUID()
        val mediaEntry = app.linkpoint.core.scene.MediaEntry(
            homeUrl = "https://example.invalid/moap",
            currentUrl = "https://example.invalid/moap",
            autoScale = true,
            widthPx = 1000,
            heightPx = 500,
        )
        val obj = app.linkpoint.core.scene.SimObject(
            localId = 42L,
            fullId = objectId,
            mediaEntries = listOf(mediaEntry),
            mediaTextureIds = listOf(mediaId),
        )
        val impl = ObjectMediaPlayback.newImpl(
            objectId = objectId,
            faceIndex = 0,
            mediaTextureId = mediaId,
            entry = mediaEntry,
        )

        // Filament (flipV = false) with no base PBR transform.
        val filamentUv = resolveFaceMediaAutoScaleTransform(
            obj = obj,
            faceIndex = 0,
            mediaImpl = impl,
            residentTextureWidth = 1024,
            residentTextureHeight = 512,
            flipV = false,
            baseTransform = null,
        )
        assertNotNull(filamentUv)
        assertEquals(0f, filamentUv!!.offsetV, 1e-6f)
        assertEquals(1000f / 1024f, filamentUv.scaleU, 1e-6f)
        assertEquals(500f / 512f, filamentUv.scaleV, 1e-6f)

        // GLES top-down (flipV = true) composing with existing PBR transform.
        val pbrBase = TextureTransform(offsetU = 0.05f, offsetV = 0.1f, scaleU = 0.5f, scaleV = 0.5f)
        val glesUv = resolveFaceMediaAutoScaleTransform(
            obj = obj,
            faceIndex = 0,
            mediaImpl = impl,
            residentTextureWidth = 1024,
            residentTextureHeight = 512,
            flipV = true,
            baseTransform = pbrBase,
        )
        assertNotNull(glesUv)
        assertEquals(0.05f * (1000f / 1024f), glesUv!!.offsetU, 1e-6f)
        assertEquals((1f - 500f / 512f) + 0.1f * (500f / 512f), glesUv.offsetV, 1e-6f)
        assertEquals(0.5f * (1000f / 1024f), glesUv.scaleU, 1e-6f)
        assertEquals(0.5f * (500f / 512f), glesUv.scaleV, 1e-6f)

        // Non-PBR fullbright media item with baseKhr != null must route through lit fullbright shader so baseKhr applies.
        val nonPbrFullbrightMedia = GlesDrawItem(
            localId = 42L,
            mesh = "moap-prim",
            modelMatrix = identityMatrix,
            textureGlId = 901,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            fullbright = true,
            isPbr = false,
            baseKhr = glesUv,
        )
        assertTrue(GlesDrawListPlanner.requiresLitFullbright(nonPbrFullbrightMedia))
    }
}
