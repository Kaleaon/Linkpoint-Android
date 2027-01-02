package app.linkpoint.core.image

import app.linkpoint.core.BakedRgbaBuffer
import app.linkpoint.core.LegacyBakeCache
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class BakedTextureLocalPrepTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun countingErrorHttp(counter: AtomicInteger): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val _ = counter.incrementAndGet()
            error("Unexpected HTTP GET for local baked texture: $url")
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val _ = counter.incrementAndGet()
            error("Unexpected HTTP POST for local baked texture: $url")
        }
    }

    private fun makeTwoRowTopDownRgba(
        topRgba: IntArray,
        bottomRgba: IntArray,
    ): ByteArray = byteArrayOf(
        // Row 0 (top), x = 0, 1
        topRgba[0].toByte(),
        topRgba[1].toByte(),
        topRgba[2].toByte(),
        topRgba[3].toByte(),
        topRgba[0].toByte(),
        topRgba[1].toByte(),
        topRgba[2].toByte(),
        topRgba[3].toByte(),
        // Row 1 (bottom), x = 0, 1
        bottomRgba[0].toByte(),
        bottomRgba[1].toByte(),
        bottomRgba[2].toByte(),
        bottomRgba[3].toByte(),
        bottomRgba[0].toByte(),
        bottomRgba[1].toByte(),
        bottomRgba[2].toByte(),
        bottomRgba[3].toByte(),
    )

    private fun solidRgba(width: Int, height: Int, r: Int = 180, g: Int = 90, b: Int = 40, a: Int = 255): ByteArray {
        val out = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            val base = i * 4
            out[base] = r.toByte()
            out[base + 1] = g.toByte()
            out[base + 2] = b.toByte()
            out[base + 3] = a.toByte()
        }
        return out
    }

    private fun requestAndAwaitBakedPeek(
        fetcher: TextureFetcher,
        targetId: UUID,
    ): TextureData {
        fetcher.peek(targetId, TextureUsage.SRGB_COLOR)?.let { return it }
        val ready = CountDownLatch(1)
        val listener = object : TextureFetcher.CompletionListener {
            override fun onFullReady(id: UUID, usage: TextureUsage) {
                if (id == targetId) {
                    ready.countDown()
                }
            }

            override fun onFailed(id: UUID, usage: TextureUsage) {
                if (id == targetId) {
                    ready.countDown()
                }
            }
        }
        fetcher.addCompletionListener(listener)
        try {
            assertTrue(fetcher.request(targetId, highPriority = true, usage = TextureUsage.SRGB_COLOR))
            fetcher.peek(targetId, TextureUsage.SRGB_COLOR)?.let { return it }
            assertTrue("Timed out waiting for prepared baked texture $targetId", ready.await(5, TimeUnit.SECONDS))
            val prepared = fetcher.peek(targetId, TextureUsage.SRGB_COLOR)
            assertNotNull("Expected prepared baked texture $targetId after completion", prepared)
            return prepared!!
        } finally {
            fetcher.removeCompletionListener(listener)
        }
    }

    @Test
    fun `LegacyBakeCache stores top-down TextureData without row reversal and preserves alpha flags`() {
        val cache = LegacyBakeCache()
        val epoch = cache.captureBakeEpoch(1L)

        val opaqueId = UUID.randomUUID()
        val opaqueTopDown = makeTwoRowTopDownRgba(
            topRgba = intArrayOf(255, 0, 0, 255),
            bottomRgba = intArrayOf(0, 0, 255, 255),
        )
        val alphaId = UUID.randomUUID()
        val partialAlphaTopDown = makeTwoRowTopDownRgba(
            topRgba = intArrayOf(10, 20, 30, 128),
            bottomRgba = intArrayOf(40, 50, 60, 255),
        )
        val transparentId = UUID.randomUUID()
        val fullyTransparentTopDown = makeTwoRowTopDownRgba(
            topRgba = intArrayOf(10, 20, 30, 0),
            bottomRgba = intArrayOf(40, 50, 60, 0),
        )

        val _ = cache.commitBake(1L, epoch) { bakedTextures, _ ->
            bakedTextures[0] = opaqueId
            bakedTextures[1] = alphaId
            bakedTextures[2] = transparentId
            cache.putLocalBakedRgbaLocked(opaqueId, BakedRgbaBuffer(2, 2, opaqueTopDown))
            cache.putLocalBakedRgbaLocked(alphaId, BakedRgbaBuffer(2, 2, partialAlphaTopDown))
            cache.putLocalBakedRgbaLocked(transparentId, BakedRgbaBuffer(2, 2, fullyTransparentTopDown))
        }

        val opaque = cache.resolveLocalBakedTextureData(opaqueId)
        assertNotNull(opaque)
        assertTrue(opaque!!.isTopDown)
        assertEquals(TextureUsage.SRGB_COLOR, opaque.usage)
        assertEquals(TexturePixelFormat.RGBA8, opaque.pixelFormat)
        assertFalse(opaque.hasAlpha)
        assertFalse(opaque.isFullyTransparent)
        assertSame("LegacyBakeCache must retain top-down buffer without row-reversal copy", opaqueTopDown, opaque.levels[0])
        assertEquals(255, opaque.levels[0][0].toInt() and 0xFF)
        assertEquals(0, opaque.levels[0][2].toInt() and 0xFF)

        val partial = cache.resolveLocalBakedTextureData(alphaId)
        assertNotNull(partial)
        assertTrue(partial!!.isTopDown)
        assertTrue(partial.hasAlpha)
        assertFalse(partial.isFullyTransparent)

        val transparent = cache.resolveLocalBakedTextureData(transparentId)
        assertNotNull(transparent)
        assertTrue(transparent!!.isTopDown)
        assertTrue(transparent.hasAlpha)
        assertTrue(transparent.isFullyTransparent)
    }

    @Test
    fun `bakedTextureResolver hits compress off-thread with SRGB_COLOR and highPriority ASTC_4X4 and zero HTTP GETs`() = runBlocking {
        val cache = LegacyBakeCache()
        val epoch = cache.captureBakeEpoch(1L)
        val bakedId = UUID.randomUUID()
        val rgba = solidRgba(64, 64, r = 210, g = 140, b = 80, a = 255)
        val _ = cache.commitBake(1L, epoch) { bakedTextures, _ ->
            bakedTextures[BakedTextureLayer.HEAD.bakeIndex] = bakedId
            cache.putLocalBakedRgbaLocked(bakedId, BakedRgbaBuffer(64, 64, rgba))
        }

        val httpGets = AtomicInteger(0)
        val compressCalls = AtomicInteger(0)
        val capturedFormat = AtomicReference<TexturePixelFormat?>(null)
        val capturedUsage = AtomicReference<TextureUsage?>(null)
        val capturedThread = AtomicReference<Thread?>(null)
        val compressorEntered = CountDownLatch(1)
        val releaseCompressor = CountDownLatch(1)

        val fakeCompressor = TextureBlockCompressor { _, width, height, format, usage ->
            val _ = compressCalls.incrementAndGet()
            capturedFormat.set(format)
            capturedUsage.set(usage)
            capturedThread.set(Thread.currentThread())
            compressorEntered.countDown()
            val _ = releaseCompressor.await(5, TimeUnit.SECONDS)
            listOf(
                ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 16),
                ByteArray(16),
            )
        }

        val adaptiveProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
            worldDiffuseOpaqueFormat = TexturePixelFormat.ASTC_6X6,
            worldDiffuseAlphaFormat = TexturePixelFormat.ASTC_6X6,
            pressureDiffuseOpaqueFormat = TexturePixelFormat.ASTC_8X8,
            pressureDiffuseAlphaFormat = TexturePixelFormat.ASTC_8X8,
        )

        val callerThread = Thread.currentThread()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = countingErrorHttp(httpGets),
                scope = scope,
                capability = { "https://sim.example/gettexture" },
                maxDimension = 512,
                initialCompressionProfile = adaptiveProfile,
                blockCompressor = fakeCompressor,
                bakedTextureResolver = { cache.resolveLocalBakedTextureData(it) },
            )
            fetcher.compressionPressureElevated = true

            // peek must never run compression synchronously.
            assertNull(fetcher.peek(bakedId, TextureUsage.SRGB_COLOR))
            assertEquals(0, compressCalls.get())

            // Preload mip request must never trigger HTTP GET for a locally baked UUID.
            val mipResult = fetcher.requestMipDeferred(bakedId, usage = TextureUsage.SRGB_COLOR)
            assertNull(mipResult.deferred)
            assertEquals(0, httpGets.get())

            // requestForDistanceDeferred schedules off-thread high-priority compression.
            val deferred = fetcher.requestForDistanceDeferred(
                id = bakedId,
                targetMaxDimension = 512,
                highPriority = false,
                usage = TextureUsage.LINEAR_DATA,
                isDistant = true,
            )
            assertNotNull(deferred)
            assertTrue(compressorEntered.await(5, TimeUnit.SECONDS))
            assertNull(fetcher.peek(bakedId, TextureUsage.SRGB_COLOR))

            releaseCompressor.countDown()
            val prepared = deferred!!.await().getOrThrow()

            assertEquals(TexturePixelFormat.ASTC_4X4, capturedFormat.get())
            assertEquals(TextureUsage.SRGB_COLOR, capturedUsage.get())
            assertNotEquals("Compression must run off the caller thread", callerThread, capturedThread.get())
            assertEquals(TexturePixelFormat.ASTC_4X4, prepared.pixelFormat)
            assertEquals(TextureUsage.SRGB_COLOR, prepared.usage)
            assertTrue(prepared.isTopDown)
            assertEquals(2, prepared.levels.size)
            assertEquals(1, compressCalls.get())

            // Subsequent peeks hit localPreparedCache with zero re-compression.
            assertSame(prepared, fetcher.peek(bakedId, TextureUsage.SRGB_COLOR))
            assertSame(prepared, fetcher.peek(bakedId))
            assertEquals(1, compressCalls.get())

            // awaitTexture must still return uncompressed RGBA8 with zero HTTP GETs even when compressed.
            val awaited = fetcher.awaitTexture(bakedId)
            assertNotNull(awaited)
            assertEquals(TexturePixelFormat.RGBA8, awaited!!.pixelFormat)
            assertTrue(awaited.isTopDown)
            assertEquals(0, httpGets.get())
        } finally {
            releaseCompressor.countDown()
            scope.cancel()
        }
    }

    @Test
    fun `uncompressed or unavailable compressor builds top-down sRGB mip chain off-thread`() = runBlocking {
        val cache = LegacyBakeCache()
        val epoch = cache.captureBakeEpoch(1L)
        val bakedId = UUID.randomUUID()
        val rgba = solidRgba(16, 16, r = 128, g = 64, b = 32, a = 255)
        val _ = cache.commitBake(1L, epoch) { bakedTextures, _ ->
            bakedTextures[BakedTextureLayer.UPPER.bakeIndex] = bakedId
            cache.putLocalBakedRgbaLocked(bakedId, BakedRgbaBuffer(16, 16, rgba))
        }

        val httpGets = AtomicInteger(0)
        val nullReturningCompressor = TextureBlockCompressor { _, _, _, _, _ -> null }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = countingErrorHttp(httpGets),
                scope = scope,
                capability = { "https://sim.example/gettexture" },
                maxDimension = 512,
                generateCpuMipChain = false,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ASTC_4X4,
                    alphaFormat = TexturePixelFormat.ASTC_4X4,
                ),
                blockCompressor = nullReturningCompressor,
                bakedTextureResolver = { cache.resolveLocalBakedTextureData(it) },
            )

            assertNull(fetcher.peek(bakedId, TextureUsage.SRGB_COLOR))

            val prepared = requestAndAwaitBakedPeek(fetcher, bakedId)
            assertEquals(TexturePixelFormat.RGBA8, prepared.pixelFormat)
            assertEquals(TextureUsage.SRGB_COLOR, prepared.usage)
            assertTrue(prepared.isTopDown)
            assertEquals(5, prepared.levels.size) // 16, 8, 4, 2, 1
            assertArrayEquals(rgba, prepared.levels[0])
            assertEquals(0, httpGets.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `LegacyBakeCache replacement and invalidation evict matching localPreparedCache entries and enforce bounds`() = runBlocking {
        val cache = LegacyBakeCache()
        val epoch = cache.captureBakeEpoch(1L)
        val oldHeadId = UUID.randomUUID()
        val newHeadId = UUID.randomUUID()
        val upperId = UUID.randomUUID()

        val httpGets = AtomicInteger(0)
        val fakeCompressor = TextureBlockCompressor { _, width, height, _, _ ->
            listOf(ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 16))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = countingErrorHttp(httpGets),
                scope = scope,
                capability = { "https://sim.example/gettexture" },
                maxDimension = 512,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ASTC_4X4,
                    alphaFormat = TexturePixelFormat.ASTC_4X4,
                ),
                blockCompressor = fakeCompressor,
                bakedTextureResolver = { cache.resolveLocalBakedTextureData(it) },
                maxLocalPreparedEntries = 4,
            )
            cache.onLocalBakedEvicted = { evictedId ->
                fetcher.evictLocalPrepared(evictedId)
            }

            // Commit initial HEAD and UPPER bakes and prepare both.
            val _ = cache.commitBake(1L, epoch) { bakedTextures, _ ->
                bakedTextures[BakedTextureLayer.HEAD.bakeIndex] = oldHeadId
                bakedTextures[BakedTextureLayer.UPPER.bakeIndex] = upperId
                cache.putLocalBakedRgbaLocked(oldHeadId, BakedRgbaBuffer(16, 16, solidRgba(16, 16, r = 10)))
                cache.putLocalBakedRgbaLocked(upperId, BakedRgbaBuffer(16, 16, solidRgba(16, 16, r = 20)))
            }
            val _ = requestAndAwaitBakedPeek(fetcher, oldHeadId)
            val _ = requestAndAwaitBakedPeek(fetcher, upperId)
            assertEquals(2, fetcher.localPreparedEntryCount)

            // Rebake HEAD with a new asset ID: oldHeadId must be evicted from localPreparedCache.
            val _ = cache.commitBake(1L, epoch) { bakedTextures, _ ->
                bakedTextures[BakedTextureLayer.HEAD.bakeIndex] = newHeadId
                cache.putLocalBakedRgbaLocked(
                    assetId = newHeadId,
                    bakedRgba = BakedRgbaBuffer(16, 16, solidRgba(16, 16, r = 30)),
                    replacedAssetId = oldHeadId,
                )
            }
            assertEquals(1, fetcher.localPreparedEntryCount)
            assertNull(fetcher.peek(oldHeadId, TextureUsage.SRGB_COLOR))
            assertNotNull(fetcher.peek(upperId, TextureUsage.SRGB_COLOR))

            // Authoritative appearance mismatch for UPPER must also evict upperId.
            val differentServerUpper = UUID.randomUUID()
            val authoritativeTe = TextureEntry(
                default = FaceAppearance(
                    textureId = UUID.randomUUID(),
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = mapOf(
                    BakedTextureLayer.UPPER.textureEntrySlot to FaceAppearance(
                        textureId = differentServerUpper,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                ),
            )
            cache.reconcileAuthoritativeAppearance(
                currentRegionGeneration = 1L,
                isSsaEnabled = false,
                authoritativeTe = authoritativeTe,
            )
            assertEquals(0, fetcher.localPreparedEntryCount)

            // Prepare newHeadId, then invalidate the whole cache: localPreparedCache must become empty.
            val _ = requestAndAwaitBakedPeek(fetcher, newHeadId)
            assertEquals(1, fetcher.localPreparedEntryCount)
            cache.invalidate(2L)
            assertEquals(0, fetcher.localPreparedEntryCount)

            // Verify maxLocalPreparedEntries bound holds across 11 active bake slots.
            val epoch2 = cache.captureBakeEpoch(2L)
            val allLayerIds = BakedTextureLayer.entries.map { it.bakeIndex to UUID.randomUUID() }
            val _ = cache.commitBake(2L, epoch2) { bakedTextures, _ ->
                for ((idx, id) in allLayerIds) {
                    bakedTextures[idx] = id
                    cache.putLocalBakedRgbaLocked(id, BakedRgbaBuffer(16, 16, solidRgba(16, 16, r = idx * 10)))
                }
            }
            for ((_, id) in allLayerIds) {
                val _ = requestAndAwaitBakedPeek(fetcher, id)
            }
            assertTrue(
                "localPreparedCache must stay bounded by maxLocalPreparedEntries",
                fetcher.localPreparedEntryCount <= 4,
            )
            assertEquals(0, httpGets.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `LegacyBakeCache trimMemory evicts localPreparedCache and stops re-compression after fetcher trim`() = runBlocking {
        val cache = LegacyBakeCache()
        val epoch = cache.captureBakeEpoch(1L)
        val bakedId = UUID.randomUUID()
        val bakedHash = UUID.randomUUID()

        val httpGets = AtomicInteger(0)
        val compressCalls = AtomicInteger(0)
        val fakeCompressor = TextureBlockCompressor { _, width, height, _, _ ->
            val _ = compressCalls.incrementAndGet()
            listOf(ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 16))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = countingErrorHttp(httpGets),
                scope = scope,
                capability = { "https://sim.example/gettexture" },
                maxDimension = 512,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ASTC_4X4,
                    alphaFormat = TexturePixelFormat.ASTC_4X4,
                ),
                blockCompressor = fakeCompressor,
                bakedTextureResolver = { cache.resolveLocalBakedTextureData(it) },
            )
            cache.onLocalBakedEvicted = { evictedId ->
                fetcher.evictLocalPrepared(evictedId)
            }

            val _ = cache.commitBake(1L, epoch) { bakedTextures, bakeCacheHashes ->
                bakedTextures[BakedTextureLayer.HEAD.bakeIndex] = bakedId
                bakeCacheHashes[BakedTextureLayer.HEAD.bakeIndex] = bakedHash
                cache.putLocalBakedRgbaLocked(bakedId, BakedRgbaBuffer(16, 16, solidRgba(16, 16, r = 90)))
            }

            val _ = requestAndAwaitBakedPeek(fetcher, bakedId)
            assertEquals(1, fetcher.localPreparedEntryCount)
            assertEquals(1, compressCalls.get())

            // Trimming LegacyBakeCache alone drops the raw RGBA buffer and evicts the prepared entry.
            cache.trimMemory()
            assertEquals(0, cache.localBakedRgbaCount())
            assertNull(cache.resolveLocalBakedTextureData(bakedId))
            assertEquals(0, fetcher.localPreparedEntryCount)
            assertNull(fetcher.peek(bakedId, TextureUsage.SRGB_COLOR))
            assertEquals(bakedId, cache.bakedTextures[BakedTextureLayer.HEAD.bakeIndex])
            assertEquals(bakedHash, cache.bakeCacheHashes[BakedTextureLayer.HEAD.bakeIndex])

            // Re-seed and mirror ViewerHost.trimMemoryImpl order: fetcher.trimMemory() then cache.trimMemory().
            val _ = cache.commitBake(1L, epoch) { _, _ ->
                cache.putLocalBakedRgbaLocked(bakedId, BakedRgbaBuffer(16, 16, solidRgba(16, 16, r = 120)))
            }
            val _ = requestAndAwaitBakedPeek(fetcher, bakedId)
            assertEquals(2, compressCalls.get())

            fetcher.trimMemory()
            cache.trimMemory()
            assertEquals(0, cache.localBakedRgbaCount())
            assertEquals(0, fetcher.localPreparedEntryCount)
            assertNull(cache.resolveLocalBakedTextureData(bakedId))
            assertNull(fetcher.peek(bakedId, TextureUsage.SRGB_COLOR))
            assertEquals(2, compressCalls.get())
            assertEquals(0, httpGets.get())
        } finally {
            scope.cancel()
        }
    }
}
