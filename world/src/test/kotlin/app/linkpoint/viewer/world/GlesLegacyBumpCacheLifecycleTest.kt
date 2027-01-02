package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.viewer.world.gles.GlesAnisotropyPolicy
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesLegacyBumpCache
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.rebindOrClearDrawItemsTexture
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

/**
 * Pure-Kotlin JVM unit tests for [GlesLegacyBumpCache] pre-delete callback ordering and
 * draw-item scrubbing across procedural [GlesLegacyBumpCache.destroy] /
 * [GlesLegacyBumpCache.resetAfterContextLoss] and [GlesTextureCache]-owned async luminance
 * bump eviction/flushing.
 */
class GlesLegacyBumpCacheLifecycleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val identity = FloatArray(16)

    private fun rampJ2k(size: Int = 32, levels: Int = 1): ByteArray {
        val pixels = ByteArray(size * size * 3)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val lum = ((x * 255) / (size - 1)).coerceIn(0, 255).toByte()
                val o = (y * size + x) * 3
                pixels[o] = lum
                pixels[o + 1] = lum
                pixels[o + 2] = lum
            }
        }
        return J2kEncoder.encodeCodestream(pixels, size, size, components = 3, levels = levels)
    }

    private fun staticHttp(bytes: ByteArray): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, bytes)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun rg8Compressor(): TextureBlockCompressor = TextureBlockCompressor { rgbaTopDown, width, height, format, _ ->
        when (format) {
            TexturePixelFormat.RG8 -> {
                val rg8 = ByteArray(width * height * 2)
                for (i in 0 until width * height) {
                    rg8[i * 2] = rgbaTopDown[i * 4]
                    rg8[i * 2 + 1] = rgbaTopDown[i * 4 + 1]
                }
                listOf(rg8)
            }

            else -> null
        }
    }

    private fun drawItem(
        localId: Long,
        mesh: String,
        textureGlId: Int,
        normalTexGlId: Int,
        hasNormalMap: Boolean = normalTexGlId != 0,
        normalTexFlipY: Boolean = false,
        isTransparent: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = mesh,
        modelMatrix = identity,
        textureGlId = textureGlId,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = if (isTransparent) 0.5f else 1f,
        isTransparent = isTransparent,
        normalTexGlId = normalTexGlId,
        hasNormalMap = hasNormalMap,
        normalTexFlipY = normalTexFlipY,
    )

    @Test
    fun destroyNotifiesBeforeDeleteForAllProceduralPresets() {
        var nextGlId = 1000
        val events = ArrayList<String>()
        val deletedIds = HashSet<Int>()

        val cache = GlesLegacyBumpCache(
            uploadNormalTexture = { data ->
                GlesLegacyBumpCache.Entry(glId = nextGlId++, isTopDown = data.isTopDown)
            },
            deleteGlTextures = { ids ->
                for (id in ids) {
                    val _ = deletedIds.add(id)
                    events += "delete:$id"
                }
            },
        )
        cache.onBeforeDestroyTexture = { oldGlId ->
            assertFalse("Callback must fire before GL texture $oldGlId is deleted", oldGlId in deletedIds)
            events += "before:$oldGlId"
        }

        val wood = cache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null)!!
        val bark = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BARK, null)!!
        val bricks = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRICKS, null)!!
        assertTrue("No deletions should occur while populating procedural presets", events.isEmpty())

        cache.destroy()

        val expectedIds = listOf(wood.glId, bark.glId, bricks.glId)
        val beforeIndices = expectedIds.map { events.indexOf("before:$it") }
        val deleteIndices = expectedIds.map { events.indexOf("delete:$it") }
        assertTrue("All pre-delete callbacks must be recorded", beforeIndices.all { it >= 0 })
        assertTrue("All deletions must be recorded", deleteIndices.all { it >= 0 })
        assertTrue(
            "All pre-delete callbacks must execute before glDeleteTextures",
            beforeIndices.max() < deleteIndices.min(),
        )
    }

    @Test
    fun textureFlushNotifiesBeforeDeleteAndPreservesProceduralPresets() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val j2k = rampJ2k()
            val texIds = listOf(UUID(0L, 1L), UUID(0L, 2L))
            val compressor = rg8Compressor()
            val fetcher = TextureFetcher(
                http = staticHttp(j2k),
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                blockCompressor = compressor,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.RGBA8,
                    alphaFormat = TexturePixelFormat.RGBA8,
                ),
            )
            var nextGlId = 2000
            val events = ArrayList<String>()
            val deletedIds = HashSet<Int>()

            val glesCache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = SharedRenderResourcePool(),
                blockCompressor = compressor,
                clockNs = { 0L },
                uploadOverride = { _, data ->
                    GlesTexture(
                        glId = nextGlId++,
                        width = data.width,
                        height = data.height,
                        hasAlpha = data.hasAlpha,
                        isTopDown = data.isTopDown,
                    )
                },
                deleteOverride = { glId ->
                    val _ = deletedIds.add(glId)
                    events += "delete:$glId"
                },
            )
            glesCache.onBeforeDestroyTexture = { _, oldGlId, _ ->
                assertFalse("Callback must fire before GL texture $oldGlId is deleted", oldGlId in deletedIds)
                events += "before:$oldGlId"
            }

            val bumpCache = GlesLegacyBumpCache(
                uploadNormalTexture = { data ->
                    GlesLegacyBumpCache.Entry(glId = nextGlId++, isTopDown = data.isTopDown)
                },
                deleteGlTextures = { ids ->
                    for (id in ids) {
                        val _ = deletedIds.add(id)
                        events += "delete:$id"
                    }
                },
            )
            bumpCache.onBeforeDestroyTexture = { oldGlId ->
                assertFalse("Callback must fire before GL texture $oldGlId is deleted", oldGlId in deletedIds)
                events += "before:$oldGlId"
            }

            val proceduralEntry = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null)
            assertNotNull(proceduralEntry)

            // Enqueue async luminance bumps and wait for upload.
            glesCache.beginFrame()
            val _ = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texIds[0], glesCache)
            val _ = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_DARKNESS, texIds[1], glesCache)
            val _ = glesCache.drainPriorityQueueAndCollectUploaded()
            scope.awaitIdle(timeoutMs = 10_000L, what = "luminance bump decode")
            glesCache.beginFrame()
            val _ = glesCache.drainPriorityQueueAndCollectUploaded()

            val lum1 = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texIds[0], glesCache)!!
            val lum2 = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_DARKNESS, texIds[1], glesCache)!!

            // Flushing luminance bumps via GlesTextureCache notifies before delete
            // while keeping procedural presets warm.
            glesCache.flushCachedTextures()

            for (glId in listOf(lum1.glId, lum2.glId)) {
                val beforeIdx = events.indexOf("before:$glId")
                val deleteIdx = events.indexOf("delete:$glId")
                assertTrue("Luminance pre-delete callback must be recorded for $glId", beforeIdx >= 0)
                assertTrue("Luminance deletion must be recorded for $glId", deleteIdx >= 0)
                assertTrue(
                    "Pre-delete callback must execute before glDeleteTextures for $glId",
                    beforeIdx < deleteIdx,
                )
            }
            assertFalse("Procedural preset must survive flush", proceduralEntry!!.glId in deletedIds)
            assertEquals(proceduralEntry, bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun flushAndDestroyScrubScratchAndRetainedDrawItemsWithoutTouchingDiffuseOrExplicitNormals() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val j2k = rampJ2k()
            val texId0 = UUID(0L, 10L)
            val texId1 = UUID(0L, 11L)
            val compressor = rg8Compressor()
            val fetcher = TextureFetcher(
                http = staticHttp(j2k),
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                blockCompressor = compressor,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.RGBA8,
                    alphaFormat = TexturePixelFormat.RGBA8,
                ),
            )
            var nextGlId = 3000
            val deletedIds = HashSet<Int>()

            val glesCache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = SharedRenderResourcePool(),
                blockCompressor = compressor,
                clockNs = { 0L },
                uploadOverride = { _, data ->
                    GlesTexture(
                        glId = nextGlId++,
                        width = data.width,
                        height = data.height,
                        hasAlpha = data.hasAlpha,
                        isTopDown = data.isTopDown,
                    )
                },
                deleteOverride = { glId ->
                    val _ = deletedIds.add(glId)
                },
            )
            val bumpCache = GlesLegacyBumpCache(
                uploadNormalTexture = { data ->
                    GlesLegacyBumpCache.Entry(glId = nextGlId++, isTopDown = data.isTopDown)
                },
                deleteGlTextures = { ids ->
                    for (id in ids) {
                        val _ = deletedIds.add(id)
                    }
                },
            )
            val retainedCache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
            val scratchDrawItems = ArrayList<GlesDrawItem<String>>()
            var isBuildingDrawItems = false

            glesCache.onBeforeDestroyTexture = { _, oldGlId, replacementGlId ->
                retainedCache.onBeforeDestroyTexture(oldGlId, replacementGlId, WHITE_TEX)
                if (isBuildingDrawItems) {
                    val _ = rebindOrClearDrawItemsTexture(
                        items = scratchDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = replacementGlId,
                        whiteTextureId = WHITE_TEX,
                    )
                }
            }
            bumpCache.onBeforeDestroyTexture = { oldGlId ->
                if (isBuildingDrawItems) {
                    val _ = rebindOrClearDrawItemsTexture(
                        items = scratchDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = null,
                        whiteTextureId = WHITE_TEX,
                    )
                } else {
                    retainedCache.onBeforeDestroyTexture(
                        oldGlId = oldGlId,
                        replacementGlId = null,
                        whiteTextureId = WHITE_TEX,
                    )
                }
            }

            // Pre-decode luminance bump textures asynchronously.
            glesCache.beginFrame()
            val _ = bumpCache.getOrCreate(
                LegacySurfaceMaterial.BUMP_BRIGHTNESS,
                texId0,
                glesCache,
                PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                1f,
            )
            val _ = bumpCache.getOrCreate(
                LegacySurfaceMaterial.BUMP_DARKNESS,
                texId1,
                glesCache,
                PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                2f,
            )
            glesCache.beginFrame()
            val _ = glesCache.drainPriorityQueueAndCollectUploaded()
            scope.awaitIdle(timeoutMs = 10_000L, what = "luminance bump decode")
            glesCache.beginFrame()
            val _ = glesCache.drainPriorityQueueAndCollectUploaded()

            val explicitNormalGlId = 9001
            val buckets =
                retainedCache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                    isBuildingDrawItems = true
                    try {
                        scratchDrawItems.clear()
                        scratchDrawItems +=
                            drawItem(
                                localId = 1000L,
                                mesh = "explicit_normal",
                                textureGlId = 500,
                                normalTexGlId = explicitNormalGlId,
                                normalTexFlipY = true,
                            )
                        val lum0 = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texId0, glesCache)!!
                        val lum1 = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_DARKNESS, texId1, glesCache)!!
                        val proc = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null, glesCache)!!
                        scratchDrawItems +=
                            drawItem(
                                localId = 1L,
                                mesh = "face_lum_0",
                                textureGlId = 600,
                                normalTexGlId = lum0.glId,
                                normalTexFlipY = lum0.isTopDown,
                                isTransparent = true,
                            )
                        scratchDrawItems +=
                            drawItem(
                                localId = 2L,
                                mesh = "face_lum_1",
                                textureGlId = 601,
                                normalTexGlId = lum1.glId,
                                normalTexFlipY = lum1.isTopDown,
                            )
                        scratchDrawItems +=
                            drawItem(
                                localId = 3L,
                                mesh = "face_proc",
                                textureGlId = 602,
                                normalTexGlId = proc.glId,
                                normalTexFlipY = proc.isTopDown,
                            )
                        scratchDrawItems
                    } finally {
                        isBuildingDrawItems = false
                    }
                }

            // Flushing GlesTextureCache scrubs luminance bump handles and invalidates retainedCache,
            // while keeping procedural and explicit normal handles intact.
            glesCache.flushCachedTextures()
            assertTrue("Post-build luminance flush must invalidate retained draw cache", retainedCache.isDirty)

            val face0 = buckets.transparent.single()
            assertEquals(600, face0.textureGlId)
            assertEquals(0, face0.normalTexGlId)
            assertFalse(face0.hasNormalMap)
            assertFalse(face0.normalTexFlipY)

            val face1 = buckets.opaque.first { it.localId == 2L }
            assertEquals(601, face1.textureGlId)
            assertEquals(0, face1.normalTexGlId)
            assertFalse(face1.hasNormalMap)
            assertFalse(face1.normalTexFlipY)

            val faceProc = buckets.opaque.first { it.localId == 3L }
            assertTrue("Procedural face should still have its normal map after texture flush", faceProc.hasNormalMap)
            assertTrue(faceProc.normalTexGlId != 0)

            // Destroying GlesLegacyBumpCache scrubs the procedural normal handle too.
            bumpCache.destroy()
            val faceProcAfterDestroy = buckets.opaque.first { it.localId == 3L }
            assertEquals(0, faceProcAfterDestroy.normalTexGlId)
            assertFalse(faceProcAfterDestroy.hasNormalMap)
            assertEquals(602, faceProcAfterDestroy.textureGlId)

            // Explicit normal map not owned by either cache stays untouched.
            val explicitAfterFlush = buckets.opaque.first { it.localId == 1000L }
            assertEquals(explicitNormalGlId, explicitAfterFlush.normalTexGlId)
            assertTrue(explicitAfterFlush.hasNormalMap)
            for (deleted in deletedIds) {
                assertFalse("Deleted GL ID $deleted must not be tracked as referenced", retainedCache.isTextureReferenced(deleted))
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun clearingCallbackBeforeContextLossAndDestroySkipsStaleNotifications() {
        var nextGlId = 4000
        var callbackCount = 0
        val deletedIds = ArrayList<Int>()

        val cache = GlesLegacyBumpCache(
            uploadNormalTexture = { data ->
                GlesLegacyBumpCache.Entry(glId = nextGlId++, isTopDown = data.isTopDown)
            },
            deleteGlTextures = { ids ->
                for (id in ids) {
                    deletedIds += id
                }
            },
        )
        cache.onBeforeDestroyTexture = { callbackCount++ }

        val proc = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BARK, null)!!

        // Context loss: detach callback first, reset without GL delete calls.
        cache.onBeforeDestroyTexture = null
        cache.resetAfterContextLoss()
        assertEquals(0, callbackCount)
        assertTrue("resetAfterContextLoss must not call glDeleteTextures", deletedIds.isEmpty())

        // Re-populate and tear down via destroy() with callback detached.
        cache.onBeforeDestroyTexture = { callbackCount++ }
        val proc2 = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BARK, null)!!
        val proc3 = cache.getOrCreate(LegacySurfaceMaterial.BUMP_WEAVE, null)!!
        assertTrue(proc2.glId != proc.glId && proc3.glId != proc2.glId)

        cache.onBeforeDestroyTexture = null
        cache.destroy()
        assertEquals(0, callbackCount)
        assertEquals(setOf(proc2.glId, proc3.glId), deletedIds.toSet())
    }

    private data class RecordedTexImage2D(
        val glId: Int,
        val level: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
        val byteCount: Int,
        val bytes: ByteArray,
    )

    private class RecordingGlesTextureGlOps(
        private var nextHandle: Int = 500,
        preExistingErrors: List<Int> = emptyList(),
        private val errorOnTexImage2D: Int = GLES20.GL_NO_ERROR,
    ) : GlesTextureGlOps {
        private val pendingErrors = ArrayDeque(preExistingErrors)
        var boundTextureId: Int = 0
        var totalGlCalls: Int = 0
        var generateMipmapCalls: Int = 0
        val deletedIds = ArrayList<Int>()
        val intParams = ArrayList<Triple<Int, Int, Int>>()
        val floatParams = ArrayList<Triple<Int, Int, Float>>()
        val uploads = ArrayList<RecordedTexImage2D>()

        override fun glGenTexture(): Int {
            totalGlCalls++
            return nextHandle++
        }

        override fun glDeleteTexture(glId: Int) {
            totalGlCalls++
            deletedIds += glId
        }

        override fun glActiveTexture(texture: Int) {
            totalGlCalls++
        }

        override fun glBindTexture(target: Int, texture: Int) {
            totalGlCalls++
            if (target == GLES20.GL_TEXTURE_2D) {
                boundTextureId = texture
            }
        }

        override fun glTexParameteri(target: Int, pname: Int, param: Int) {
            totalGlCalls++
            if (target == GLES20.GL_TEXTURE_2D) {
                intParams += Triple(boundTextureId, pname, param)
            }
        }

        override fun glTexParameterf(target: Int, pname: Int, param: Float) {
            totalGlCalls++
            if (target == GLES20.GL_TEXTURE_2D) {
                floatParams += Triple(boundTextureId, pname, param)
            }
        }

        override fun glPixelStorei(pname: Int, param: Int) {
            totalGlCalls++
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
            totalGlCalls++
            val uploadedBytes = ByteArray(pixels.remaining())
            val dup = pixels.duplicate()
            val _ = dup.get(uploadedBytes)
            uploads += RecordedTexImage2D(
                glId = boundTextureId,
                level = level,
                internalFormat = internalFormat,
                width = width,
                height = height,
                format = format,
                type = type,
                byteCount = uploadedBytes.size,
                bytes = uploadedBytes,
            )
            if (errorOnTexImage2D != GLES20.GL_NO_ERROR) {
                pendingErrors.addLast(errorOnTexImage2D)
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
        ) {
            totalGlCalls++
        }

        override fun glGenerateMipmap(target: Int) {
            totalGlCalls++
            generateMipmapCalls++
        }

        override fun glGetError(): Int {
            totalGlCalls++
            return if (pendingErrors.isEmpty()) GLES20.GL_NO_ERROR else pendingErrors.removeFirst()
        }
    }

    @Test
    fun proceduralUploadUploadsAllMipLevelsWithTrilinearAndAnisotropyUpdatesInPlace() {
        val glOps = RecordingGlesTextureGlOps(nextHandle = 700)
        val cache = GlesLegacyBumpCache(glOps = glOps)
        cache.configureAnisotropy(maxHardwareAnisotropy = 8.0f)
        assertTrue(cache.supportsAnisotropy)
        assertTrue(cache.setAnisotropy(16.0f))
        assertEquals(8.0f, cache.currentAnisotropy, 1e-6f)

        val wood = cache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null)
        assertNotNull(wood)
        assertEquals(700, wood!!.glId)
        assertEquals(0, glOps.boundTextureId)
        assertEquals(0, glOps.generateMipmapCalls)

        val expectedDims = listOf(64, 32, 16, 8, 4, 2, 1)
        val woodUploads = glOps.uploads.filter { it.glId == wood.glId }
        assertEquals(expectedDims.size, woodUploads.size)
        for ((lvl, dim) in expectedDims.withIndex()) {
            val u = woodUploads[lvl]
            assertEquals(lvl, u.level)
            assertEquals(dim, u.width)
            assertEquals(dim, u.height)
            assertEquals(GLES20.GL_RGBA, u.internalFormat)
            assertEquals(GLES20.GL_RGBA, u.format)
            assertEquals(GLES20.GL_UNSIGNED_BYTE, u.type)
            assertEquals(dim * dim * 4, u.byteCount)
        }

        val woodIntParams = glOps.intParams.filter { it.first == wood.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR_MIPMAP_LINEAR, woodIntParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_LINEAR, woodIntParams[GLES20.GL_TEXTURE_MAG_FILTER])
        assertEquals(GLES20.GL_REPEAT, woodIntParams[GLES20.GL_TEXTURE_WRAP_S])
        assertEquals(GLES20.GL_REPEAT, woodIntParams[GLES20.GL_TEXTURE_WRAP_T])

        val initialAniso = glOps.floatParams.filter {
            it.first == wood.glId && it.second == GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT
        }
        assertEquals(1, initialAniso.size)
        assertEquals(8.0f, initialAniso[0].third, 1e-6f)

        // Populate a second preset and verify live setAnisotropy updates both handles in place.
        val bricks = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRICKS, null)!!
        assertEquals(701, bricks.glId)

        val floatCallsBefore = glOps.floatParams.size
        assertFalse(cache.setAnisotropy(16.0f))
        assertEquals(floatCallsBefore, glOps.floatParams.size)

        assertTrue(cache.setAnisotropy(4.0f))
        assertEquals(4.0f, cache.currentAnisotropy, 1e-6f)
        val updatedParams = glOps.floatParams.subList(floatCallsBefore, glOps.floatParams.size)
        assertEquals(2, updatedParams.size)
        assertEquals(setOf(wood.glId, bricks.glId), updatedParams.map { it.first }.toSet())
        assertTrue(updatedParams.all { it.second == GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT && it.third == 4.0f })
        assertEquals(0, glOps.boundTextureId)

        // Context loss resets cached handles and anisotropy state without issuing any GL calls.
        val glCallsBeforeReset = glOps.totalGlCalls
        cache.resetAfterContextLoss()
        assertEquals(glCallsBeforeReset, glOps.totalGlCalls)
        assertFalse(cache.supportsAnisotropy)
        assertEquals(GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY, cache.maxTextureAnisotropy, 1e-6f)
        assertEquals(GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY, cache.currentAnisotropy, 1e-6f)
    }

    @Test
    fun unsupportedOrNonFiniteAnisotropySkipsTexParameterf() {
        for (invalidMax in listOf(1.0f, 0.5f, 0.0f, -4.0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val glOps = RecordingGlesTextureGlOps(nextHandle = 800)
            val cache = GlesLegacyBumpCache(glOps = glOps, maxTextureAnisotropy = invalidMax)
            assertFalse(cache.supportsAnisotropy)
            assertEquals(GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY, cache.maxTextureAnisotropy, 1e-6f)
            assertFalse(cache.setAnisotropy(8.0f))

            val entry = cache.getOrCreate(LegacySurfaceMaterial.BUMP_WEAVE, null)
            assertNotNull(entry)
            assertTrue(
                "No GL_TEXTURE_MAX_ANISOTROPY_EXT calls expected for max=$invalidMax",
                glOps.floatParams.isEmpty(),
            )
        }
    }

    @Test
    fun singleLevelAndNpotTexturesFallBackToLinearWithoutAnisotropy() {
        val glOps = RecordingGlesTextureGlOps(nextHandle = 900)
        val cache = GlesLegacyBumpCache(glOps = glOps, maxTextureAnisotropy = 8.0f)
        val _ = cache.setAnisotropy(8.0f)

        val singleLevelPot = TextureData(
            width = 16,
            height = 16,
            levels = listOf(ByteArray(16 * 16 * 4)),
            hasAlpha = false,
            isFullyTransparent = false,
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )
        val singleEntry = cache.uploadRgba8NormalGl(singleLevelPot)
        assertNotNull(singleEntry)
        assertEquals(1, glOps.uploads.count { it.glId == singleEntry!!.glId })
        val singleIntParams = glOps.intParams.filter { it.first == singleEntry!!.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR, singleIntParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_REPEAT, singleIntParams[GLES20.GL_TEXTURE_WRAP_S])
        assertTrue(glOps.floatParams.none { it.first == singleEntry!!.glId })

        val npotData = TextureData(
            width = 12,
            height = 12,
            levels = listOf(
                ByteArray(12 * 12 * 4),
                ByteArray(6 * 6 * 4),
                ByteArray(3 * 3 * 4),
                ByteArray(1 * 1 * 4),
            ),
            hasAlpha = false,
            isFullyTransparent = false,
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )
        val npotEntry = cache.uploadRgba8NormalGl(npotData)
        assertNotNull(npotEntry)
        assertEquals(1, glOps.uploads.count { it.glId == npotEntry!!.glId })
        val npotIntParams = glOps.intParams.filter { it.first == npotEntry!!.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR, npotIntParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_CLAMP_TO_EDGE, npotIntParams[GLES20.GL_TEXTURE_WRAP_S])
        assertEquals(GLES20.GL_CLAMP_TO_EDGE, npotIntParams[GLES20.GL_TEXTURE_WRAP_T])
        assertTrue(glOps.floatParams.none { it.first == npotEntry!!.glId })

        // Live anisotropy changes must not touch non-mipmapped fallback handles.
        assertTrue(cache.setAnisotropy(2.0f))
        assertTrue(glOps.floatParams.isEmpty())
    }

    @Test
    fun luminanceBumpRefusesNullBomAndInvisibleDiffuseIds() {
        val nullId = UUID(0L, 0L)
        assertTrue(GlesLegacyBumpCache.isDisallowedLuminanceBumpDiffuseId(nullId))
        assertTrue(
            GlesLegacyBumpCache.isDisallowedLuminanceBumpDiffuseId(AvatarTextureSlots.BOM_HEAD),
        )
        assertTrue(
            GlesLegacyBumpCache.isDisallowedLuminanceBumpDiffuseId(AvatarTextureSlots.IMG_INVISIBLE),
        )
        assertTrue(
            GlesLegacyBumpCache.isDisallowedLuminanceBumpDiffuseId(AvatarTextureSlots.IMG_TRANSPARENT),
        )
        // Blank and default-avatar are real fetchable textures: their
        // luminance bump stays allowed, matching the Filament cache.
        assertFalse(GlesLegacyBumpCache.isDisallowedLuminanceBumpDiffuseId(FaceAppearance.BLANK_ID))
        assertFalse(
            GlesLegacyBumpCache.isDisallowedLuminanceBumpDiffuseId(AvatarTextureSlots.IMG_DEFAULT_AVATAR),
        )
        assertFalse(GlesLegacyBumpCache.isDisallowedLuminanceBumpDiffuseId(UUID(0L, 1L)))

        val cache = GlesLegacyBumpCache()
        assertNull(cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, nullId))
        assertNull(cache.getOrCreate(LegacySurfaceMaterial.BUMP_DARKNESS, AvatarTextureSlots.BOM_HEAD))
        assertNull(cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, AvatarTextureSlots.IMG_INVISIBLE))
    }

    @Test
    fun proceduralUploadRollsBackOnGlOutOfMemoryAndDrainsStaleErrors() {
        val oomOps = RecordingGlesTextureGlOps(
            nextHandle = 1100,
            errorOnTexImage2D = GLES20.GL_OUT_OF_MEMORY,
        )
        val oomCache = GlesLegacyBumpCache(glOps = oomOps, maxTextureAnisotropy = 8.0f)
        val _ = oomCache.setAnisotropy(8.0f)

        assertNull(oomCache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null))
        assertEquals(listOf(1100), oomOps.deletedIds)
        assertEquals(0, oomOps.boundTextureId)
        assertEquals(0L, oomCache.estimatedGpuBytes)

        // Failed handle must not be cached or tracked for anisotropy updates.
        val floatCountBefore = oomOps.floatParams.size
        assertTrue(oomCache.setAnisotropy(4.0f))
        assertEquals(floatCountBefore, oomOps.floatParams.size)

        // Stale pre-existing error is drained before upload and does not cause a false rollback.
        val staleOps = RecordingGlesTextureGlOps(
            nextHandle = 1200,
            preExistingErrors = listOf(GLES20.GL_INVALID_ENUM),
        )
        val staleCache = GlesLegacyBumpCache(glOps = staleOps)
        val entry = staleCache.getOrCreate(LegacySurfaceMaterial.BUMP_BARK, null)
        assertNotNull(entry)
        assertEquals(1200, entry!!.glId)
        assertTrue(staleOps.deletedIds.isEmpty())
        assertTrue(staleCache.estimatedGpuBytes > 0L)
    }

    @Test
    fun proceduralUploadReusesNativeBufferPoolScratchAcrossMipLevelsAndPresets() {
        val pool = NativeBufferPool(
            minSlabBytes = 16 * 1024,
            maxRetainedSlabBytes = 64 * 1024,
            maxTotalRetainedBytes = 256 * 1024,
        )
        val glOps = RecordingGlesTextureGlOps(nextHandle = 1300)
        val cache = GlesLegacyBumpCache(glOps = glOps, stagingPool = pool)

        val wood = checkNotNull(cache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null))
        val bricks = checkNotNull(cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRICKS, null))
        assertEquals(1300, wood.glId)
        assertEquals(1301, bricks.glId)

        // Two 64x64 procedural presets = 14 mip uploads total: 1 initial miss + 13 pooled hits.
        assertEquals(14, glOps.uploads.size)
        assertEquals(1L, pool.missCount)
        assertEquals(13L, pool.hitCount)
        assertEquals(1, pool.pooledCount)
    }

    @Test
    fun proceduralUploadPacksRg8OnEs3AndHalvesEstimatedGpuBytesComparedToEs2Rgba8() {
        val es3Ops = RecordingGlesTextureGlOps(nextHandle = 1400)
        val es3Cache = GlesLegacyBumpCache(glOps = es3Ops)
        es3Cache.configureContext(isEs3 = true, maxHardwareAnisotropy = 8.0f)
        assertTrue(es3Cache.isEs3)

        val es2Ops = RecordingGlesTextureGlOps(nextHandle = 1500)
        val es2Cache = GlesLegacyBumpCache(glOps = es2Ops)
        es2Cache.configureContext(isEs3 = false, maxHardwareAnisotropy = 8.0f)
        assertFalse(es2Cache.isEs3)

        val expectedDims = listOf(64, 32, 16, 8, 4, 2, 1)
        val expectedPixelsPerPreset = expectedDims.sumOf { it.toLong() * it.toLong() }

        val woodEs3 = checkNotNull(es3Cache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null))
        val woodEs2 = checkNotNull(es2Cache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null))
        assertEquals(expectedPixelsPerPreset * 2L, es3Cache.estimatedGpuBytes)
        assertEquals(expectedPixelsPerPreset * 4L, es2Cache.estimatedGpuBytes)
        assertEquals(es2Cache.estimatedGpuBytes / 2L, es3Cache.estimatedGpuBytes)

        val es3Uploads = es3Ops.uploads.filter { it.glId == woodEs3.glId }
        val es2Uploads = es2Ops.uploads.filter { it.glId == woodEs2.glId }
        assertEquals(expectedDims.size, es3Uploads.size)
        assertEquals(expectedDims.size, es2Uploads.size)
        for ((lvl, dim) in expectedDims.withIndex()) {
            val u3 = es3Uploads[lvl]
            val u2 = es2Uploads[lvl]
            assertEquals(lvl, u3.level)
            assertEquals(dim, u3.width)
            assertEquals(dim, u3.height)
            assertEquals(GLES30.GL_RG8, u3.internalFormat)
            assertEquals(GLES30.GL_RG, u3.format)
            assertEquals(GLES20.GL_UNSIGNED_BYTE, u3.type)
            assertEquals(dim * dim * 2, u3.byteCount)

            assertEquals(GLES20.GL_RGBA, u2.internalFormat)
            assertEquals(GLES20.GL_RGBA, u2.format)
            assertEquals(dim * dim * 4, u2.byteCount)

            val expectedPacked = ByteArray(dim * dim * 2)
            GlesLegacyBumpCache.packRgba8ToRg8(src = u2.bytes, dst = expectedPacked, pixelCount = dim * dim)
            assertArrayEquals("Level $lvl RG8 payload must match source R/G channels", expectedPacked, u3.bytes)
        }

        // Verify all procedural presets 3..17 upload as RG8 on ES 3.0.
        for (preset in 3..17) {
            assertNotNull(es3Cache.getOrCreate(preset, null))
        }
        assertEquals(expectedPixelsPerPreset * 2L * 15L, es3Cache.estimatedGpuBytes)
        assertTrue(es3Ops.uploads.all { it.internalFormat == GLES30.GL_RG8 && it.format == GLES30.GL_RG })

        // Context loss resets isEs3 back to false without GL calls; subsequent uploads stay on GL_RGBA until reconfigured.
        val glCallsBeforeReset = es3Ops.totalGlCalls
        es3Cache.resetAfterContextLoss()
        assertEquals(glCallsBeforeReset, es3Ops.totalGlCalls)
        assertFalse(es3Cache.isEs3)
        assertEquals(0L, es3Cache.estimatedGpuBytes)

        val afterReset = checkNotNull(es3Cache.getOrCreate(LegacySurfaceMaterial.BUMP_BARK, null))
        val afterResetUploads = es3Ops.uploads.filter { it.glId == afterReset.glId }
        assertEquals(expectedDims.size, afterResetUploads.size)
        assertTrue(afterResetUploads.all { it.internalFormat == GLES20.GL_RGBA && it.format == GLES20.GL_RGBA })
        assertEquals(expectedPixelsPerPreset * 4L, es3Cache.estimatedGpuBytes)
    }

    @Test
    fun alphaBearingNormalDataKeepsRgba8EvenOnEs3() {
        val glOps = RecordingGlesTextureGlOps(nextHandle = 1600)
        val cache = GlesLegacyBumpCache(glOps = glOps, isEs3 = true)
        val alphaNormal = TextureData(
            width = 4,
            height = 4,
            levels = listOf(
                ByteArray(4 * 4 * 4) { 128.toByte() },
                ByteArray(2 * 2 * 4) { 128.toByte() },
                ByteArray(1 * 1 * 4) { 128.toByte() },
            ),
            hasAlpha = true,
            isFullyTransparent = false,
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )
        val entry = checkNotNull(cache.uploadRgba8NormalGl(alphaNormal))
        val uploads = glOps.uploads.filter { it.glId == entry.glId }
        assertEquals(3, uploads.size)
        assertTrue(uploads.all { it.internalFormat == GLES20.GL_RGBA && it.format == GLES20.GL_RGBA })
    }

    companion object {
        private const val WHITE_TEX = 1
    }
}
