package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MAX_TES
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.Deflater

/** Minimal binary-LLSD writer for building fixtures (same shape as MeshAndSceneTest's). */
private class MeshB {
    val out = ByteArrayOutputStream()
    fun raw(vararg b: Int) = apply { b.forEach { out.write(it) } }
    fun i32(v: Int) = apply { out.write(ByteBuffer.allocate(4).putInt(v).array()) }
    fun key(k: String) = apply {
        raw('k'.code).i32(k.length)
        out.write(k.toByteArray())
    }
    fun str(s: String) = apply {
        raw('s'.code).i32(s.length)
        out.write(s.toByteArray())
    }
    fun int(v: Int) = apply { raw('i'.code).i32(v) }
    fun real(v: Double) = apply {
        raw('r'.code)
        out.write(ByteBuffer.allocate(8).putDouble(v).array())
    }
    fun bin(b: ByteArray) = apply {
        raw('b'.code).i32(b.size)
        out.write(b)
    }
    fun map(n: Int) = raw('{'.code).i32(n)
    fun endMap() = raw('}'.code)
    fun arr(n: Int) = raw('['.code).i32(n)
    fun endArr() = raw(']'.code)
    fun bytes() = out.toByteArray()
}

/** Pins the MeshFetcher download-once / decode-per-LOD shape (design §6, session 235). */
class MeshFetcherTest {
    private val id = UUID(0L, 42L)

    private fun u16s(vararg v: Int): ByteArray {
        val o = ByteArrayOutputStream()
        for (x in v) {
            o.write(x and 0xFF)
            o.write(x ushr 8)
        }
        return o.toByteArray()
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater()
        d.setInput(b)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    /** One submesh of [tris] triangles over the unit-cube domain. */
    private fun submesh(tris: IntArray): ByteArray {
        val verts = intArrayOf(0, 0, 0, 65535, 0, 0, 0, 65535, 0, 65535, 65535, 0)
        return MeshB().arr(1).map(5)
            .key("Position").bin(u16s(*verts))
            .key("Normal").bin(u16s(32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535))
            .key("TexCoord0").bin(u16s(0, 0, 65535, 0, 0, 65535, 65535, 65535))
            .key("TriangleList").bin(u16s(*tris))
            .key("PositionDomain").map(2)
            .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
            .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
            .endMap().endMap().endArr().bytes()
    }

    /** Two LODs in one asset: high = 2 triangles, lowest = 1 triangle. */
    private fun twoLodAsset(): ByteArray {
        val high = deflate(submesh(intArrayOf(0, 1, 2, 1, 3, 2)))
        val low = deflate(submesh(intArrayOf(0, 1, 2)))
        val header = MeshB().map(2)
            .key("high_lod").map(2).key("offset").int(0).key("size").int(high.size).endMap()
            .key("lowest_lod").map(2).key("offset").int(high.size).key("size").int(low.size).endMap()
            .endMap().bytes()
        return header + high + low
    }

    private fun fetcher(asset: ByteArray = twoLodAsset(), gets: IntArray = intArrayOf(0)): Pair<MeshFetcher, CoroutineScope> {
        val http = FakeHttp { url, _ ->
            if (url.contains("mesh_id=")) {
                gets[0]++
                HttpResponse(200, asset)
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        return MeshFetcher(http, scope, { "https://sim.test/GetMesh2" }) to scope
    }

    @Test fun nullUuidMeshFailsClosedWithoutFetchOrCacheEntry() = runBlocking {
        val gets = intArrayOf(0)
        val (f, scope) = fetcher(gets = gets)
        try {
            val nullId = UUID(0L, 0L)
            assertNull(f.request(nullId))
            assertNull(f.request(nullId, forceRetry = true))
            assertNull(f.peek(nullId))
            assertNull(f.peekCached(nullId))
            assertNull(f.peekNonBlocking(nullId))
            assertNull(f.peekTriangleCount(nullId))
            assertNull(f.peekFaceCount(nullId))
            assertFalse(f.peekIsHeadRigged(nullId))
            assertNull(f.failure(nullId))
            assertEquals("no HTTP fetch for the null UUID", 0, gets[0])
        } finally {
            scope.cancel()
        }
    }

    @Test fun sentinelTextureIdsFailClosedWithoutFetchOrCacheEntry() = runBlocking {
        val gets = intArrayOf(0)
        val (f, scope) = fetcher(gets = gets)
        try {
            val sentinels = listOf(
                FaceAppearance.BLANK_ID,
                AvatarTextureSlots.IMG_INVISIBLE,
                AvatarTextureSlots.IMG_TRANSPARENT,
                AvatarTextureSlots.IMG_DEFAULT_AVATAR,
                AvatarTextureSlots.BOM_HEAD,
                AvatarTextureSlots.BOM_AUX3,
            )
            for (sentinel in sentinels) {
                assertNull("sentinel $sentinel must not start a download", f.request(sentinel))
                assertNull(f.request(sentinel, forceRetry = true))
                assertNull(f.peek(sentinel))
                assertNull(f.peekCached(sentinel))
                assertNull(f.peekNonBlocking(sentinel))
                assertNull(f.peekTriangleCount(sentinel))
                assertNull(f.peekFaceCount(sentinel))
                assertFalse(f.peekIsHeadRigged(sentinel))
                assertNull(f.failure(sentinel))
            }
            assertEquals("no HTTP fetch for a sentinel texture id", 0, gets[0])
            assertTrue("snapshot must not serve a sentinel mesh", f.loadedMeshes().isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test fun requestDecodesHighestByDefault() = runBlocking {
        val gets = intArrayOf(0)
        val (f, scope) = fetcher(gets = gets)
        try {
            val d = f.request(id)!!.await().getOrThrow()
            assertEquals("high_lod", d.lod)
            assertEquals(2, d.faces.single().indices.size / 3)
            assertSame(d, f.peek(id))
            assertEquals("one download for the whole asset", 1, gets[0])
        } finally {
            scope.cancel()
        }
    }

    @Test fun peekDecodesTheRequestedLodFromTheSameDownload() = runBlocking {
        val gets = intArrayOf(0)
        val (f, scope) = fetcher(gets = gets)
        try {
            val _ = f.request(id)!!.await().getOrThrow()
            val low = f.peek(id, "lowest_lod")!!
            assertEquals("lowest_lod", low.lod)
            assertEquals(1, low.faces.single().indices.size / 3)
            assertSame("the per-LOD decode is cached", low, f.peek(id, "lowest_lod"))
            assertEquals("no second download for another LOD", 1, gets[0])
            // A LOD the asset does not carry steps down to cheaper LODs first, then up.
            assertEquals("lowest_lod", f.peek(id, "medium_lod")!!.lod)
            assertEquals(1, gets[0])
        } finally {
            scope.cancel()
        }
    }

    @Test fun peekBeforeAnyRequestIsNull() = runBlocking {
        val (f, scope) = fetcher()
        try {
            assertNull(f.peek(id))
            assertNull(f.peek(id, "lowest_lod"))
        } finally {
            scope.cancel()
        }
    }

    @Test fun failedDownloadReportsFailure() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val f = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" })
            assertTrue(f.request(id)!!.await().isFailure)
            assertNull(f.peek(id))
            assertNotNull(f.failure(id))
        } finally {
            scope.cancel()
        }
    }

    @Test fun peekNonBlockingDoesNotBlockBeforeCompletionAndReturnsDecodedLodAfterward() = runBlocking {
        val (f, scope) = fetcher()
        try {
            assertNull(f.peekNonBlocking(id, "lowest_lod"))
            val _ = f.request(id, preferredLod = "lowest_lod", highPriority = true)!!.await().getOrThrow()
            val decoded = f.peekNonBlocking(id, "lowest_lod")
            assertNotNull(decoded)
            assertEquals("lowest_lod", decoded!!.lod)
        } finally {
            scope.cancel()
        }
    }

    @Test fun trimDetachesTrackedMeshBeforeDeferredCompletionWithoutCancellingCaller() = runBlocking {
        val (f, scope) = fetcher()
        val tracked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val observer = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            f.decodeCompletionRevision.first { it > 0L }
            tracked.countDown()
            check(release.await(10, TimeUnit.SECONDS))
        }
        try {
            val pending = requireNotNull(f.request(id, "high_lod", highPriority = true))
            assertTrue("Decode reached the metadata publication edge", tracked.await(10, TimeUnit.SECONDS))
            assertFalse("Decoded job has not returned to its caller", pending.isCompleted)
            assertEquals(1, f.decodedCacheEntryCount)

            f.trimMemory()
            assertEquals(0, f.decodedCacheEntryCount)
            assertEquals(0L, f.decodedCacheBytes)
            assertEquals("Trim must detach the tracked owner even before Deferred completion", 0, f.decodedMapEntryCount)

            release.countDown()
            assertTrue(withTimeout(10_000) { pending.await().isSuccess })
            assertNull(f.peekCached(id, "high_lod"))
            assertEquals(0, f.decodedMapEntryCount)
        } finally {
            release.countDown()
            observer.cancelAndJoin()
            scope.cancel()
        }
    }

    @Test fun trimPreservesTrueInFlightDecodeAndItsAccountingOnCompletion() = runBlocking {
        val (f, scope) = fetcher()
        val decoding = CountDownLatch(1)
        val release = CountDownLatch(1)
        f.meshDecoder = { bytes, lod, maxInflated ->
            decoding.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            app.linkpoint.core.scene.LlMesh.decode(bytes, lod, maxInflated)
        }
        try {
            val pending = requireNotNull(f.request(id, "high_lod", highPriority = true))
            assertTrue(decoding.await(10, TimeUnit.SECONDS))
            assertEquals(0, f.decodedCacheEntryCount)
            assertEquals(1, f.decodedMapEntryCount)

            f.trimMemory()
            assertSame("Trim must preserve coalescing for a genuinely in-flight decode", pending, f.request(id, "high_lod"))
            release.countDown()
            assertTrue(withTimeout(10_000) { pending.await().isSuccess })
            assertEquals(1, f.decodedCacheEntryCount)
            assertEquals(1, f.decodedMapEntryCount)
            assertTrue(f.decodedCacheBytes > 0L)
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test fun concurrentDecodeCapEvictsTrackedPendingOwnerButPreservesAwaiters() = runBlocking {
        val (f, scope) = fetcher()
        f.updateCacheLimits(maxRawCacheBytes = f.maxRawCacheBytes, maxDecodedEntries = 1)
        val tracked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val observer = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            f.decodeCompletionRevision.first { it > 0L }
            tracked.countDown()
            check(release.await(10, TimeUnit.SECONDS))
        }
        try {
            val first = requireNotNull(f.request(id, "high_lod", highPriority = true))
            assertTrue(tracked.await(10, TimeUnit.SECONDS))
            assertFalse(first.isCompleted)
            val secondId = UUID(0L, 43L)
            val second = requireNotNull(f.request(secondId, "high_lod"))
            assertTrue(withTimeout(10_000) { second.await().isSuccess })
            assertEquals(1, f.decodedCacheEntryCount)
            assertEquals("Eviction must not leave the earlier tracked job in the cache map", 1, f.decodedMapEntryCount)

            release.countDown()
            assertTrue(withTimeout(10_000) { first.await().isSuccess })
            assertNull(f.peekCached(id, "high_lod"))
            assertNotNull(f.peekCached(secondId, "high_lod"))
            assertEquals(1, f.decodedMapEntryCount)
        } finally {
            release.countDown()
            observer.cancelAndJoin()
            scope.cancel()
        }
    }

    @Test fun updateCacheLimitsEvictsExcessRawAndDecodedEntriesImmediately() = runBlocking {
        val asset = twoLodAsset()
        val (f, scope) = fetcher(asset = asset)
        try {
            val ids = List(4) { UUID(10L, it.toLong() + 1L) }
            for (meshId in ids) {
                assertNotNull(f.request(meshId)!!.await().getOrThrow())
            }
            assertEquals(4, f.loadedMeshes().size)

            // Touch ids[0] so ids[1] and ids[2] are oldest in decoded LRU.
            assertNotNull(f.peek(ids[0]))

            // Limit raw cache to 1 asset (keeps newest raw ids[3]) and decoded cache to 2 entries (keeps ids[3] and touched ids[0]).
            val targetRawBytes = asset.size.toLong()
            f.updateCacheLimits(maxRawCacheBytes = targetRawBytes, maxDecodedEntries = 2)

            assertEquals(targetRawBytes, f.maxRawCacheBytes)
            assertEquals(2, f.maxDecodedEntries)
            assertNull("oldest decoded mesh ids[1] must be evicted", f.peek(ids[1]))
            assertNull("second oldest decoded mesh ids[2] must be evicted from raw and decoded caches", f.peek(ids[2]))
            assertNotNull("recently touched ids[0] must stay decoded", f.peek(ids[0]))
            assertNotNull("newest ids[3] must stay decoded", f.peek(ids[3]))
        } finally {
            scope.cancel()
        }
    }

    @Test fun decodedMeshLruEvictsWhenEstimatedBytesExceedCapBelowEntryLimit() = runBlocking {
        val asset = twoLodAsset()
        val http = FakeHttp { url, _ ->
            if (url.contains("mesh_id=")) HttpResponse(200, asset) else HttpResponse(404, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val probeFetcher = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" })
            val sampleMesh = probeFetcher.request(id)!!.await().getOrThrow()
            val singleMeshBytes = MeshFetcher.estimateDecodedMeshBytes(sampleMesh)
            assertTrue("Estimated decoded mesh bytes must be positive", singleMeshBytes > 96L)

            // Configure byte cap to fit at most 2 decoded meshes while entry limit remains 192.
            val byteCap = singleMeshBytes * 2L + 32L
            val bounded = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.test/GetMesh2" },
                maxDecodedEntries = MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES,
                maxDecodedCacheBytes = byteCap,
            )

            val ids = (1L..5L).map { UUID(0L, 100L + it) }
            for (meshId in ids) {
                val _ = bounded.request(meshId)!!.await().getOrThrow()
            }

            assertTrue(
                "Decoded cache bytes (${bounded.decodedCacheBytes}) must stay <= cap ($byteCap)",
                bounded.decodedCacheBytes <= byteCap,
            )
            assertTrue(
                "Decoded cache entry count (${bounded.decodedCacheEntryCount}) must be evicted well below 192",
                bounded.decodedCacheEntryCount <= 2,
            )
            // Most recent mesh remains cached; oldest mesh was evicted by byte cap.
            assertNotNull(bounded.peek(ids.last()))
            assertEquals(2, bounded.decodedCacheEntryCount)
        } finally {
            scope.cancel()
        }
    }

    @Test fun peekTriangleCountCachesDecodedTotalsAndBumpsDecodeCompletionVersion() = runBlocking {
        val gets = intArrayOf(0)
        val (f, scope) = fetcher(gets = gets)
        try {
            assertEquals(0L, f.decodeCompletionVersion)
            assertNull("Before any decode, peekTriangleCount must return null without downloading", f.peekTriangleCount(id))
            assertEquals("peekTriangleCount must never trigger a download", 0, gets[0])

            val _ = f.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals(1, f.peekTriangleCount(id))
            val v1 = f.decodeCompletionVersion
            assertTrue("decodeCompletionVersion must advance after first decode", v1 > 0L)

            val _ = f.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            assertEquals(2, f.peekTriangleCount(id))
            val v2 = f.decodeCompletionVersion
            assertTrue("decodeCompletionVersion must advance when higher-detail LOD raises triangle count", v2 > v1)

            // Re-peeking lower LOD must not regress the cached count or spuriously bump version.
            assertNotNull(f.peek(id, "lowest_lod"))
            assertEquals(2, f.peekTriangleCount(id))
            assertEquals(v2, f.decodeCompletionVersion)

            f.clear()
            assertNull("clear() must drop cached triangle counts", f.peekTriangleCount(id))
            assertTrue("clear() must advance decodeCompletionVersion", f.decodeCompletionVersion > v2)
        } finally {
            scope.cancel()
        }
    }

    @Test fun peekFaceCountCachesDecodedFacesAndClearsOnReset() = runBlocking {
        val gets = intArrayOf(0)
        val (f, scope) = fetcher(gets = gets)
        try {
            assertEquals(0L, f.decodeCompletionRevision.value)
            assertNull("Before any decode, peekFaceCount must return null without downloading", f.peekFaceCount(id))
            assertEquals("peekFaceCount must never trigger a download", 0, gets[0])

            val _ = f.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            assertEquals(1, f.peekFaceCount(id))
            val rev1 = f.decodeCompletionRevision.value
            assertEquals(f.decodeCompletionVersion, rev1)
            assertTrue("decodeCompletionRevision must advance after decode", rev1 > 0L)

            f.clear()
            assertNull("clear() must drop cached face counts", f.peekFaceCount(id))
            assertTrue("clear() must advance decodeCompletionRevision", f.decodeCompletionRevision.value > rev1)
        } finally {
            scope.cancel()
        }
    }

    private fun riggedAsset(
        jointNames: List<String>,
        vertexJointWeights: List<List<Pair<Int, Int>>>,
    ): ByteArray {
        val verts = intArrayOf(0, 0, 0, 65535, 0, 0, 0, 65535, 0, 65535, 65535, 0)
        val weightsOut = ByteArrayOutputStream()
        for (v in 0 until 4) {
            val influences = vertexJointWeights[v]
            for ((jointIdx, w16) in influences) {
                weightsOut.write(jointIdx and 0xFF)
                weightsOut.write(w16 and 0xFF)
                weightsOut.write((w16 ushr 8) and 0xFF)
            }
            if (influences.size < 4) {
                weightsOut.write(0xFF)
            }
        }
        val submeshBytes = MeshB().arr(1).map(6)
            .key("Position").bin(u16s(*verts))
            .key("Normal").bin(u16s(32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535))
            .key("TexCoord0").bin(u16s(0, 0, 65535, 0, 0, 65535, 65535, 65535))
            .key("TriangleList").bin(u16s(0, 1, 2, 1, 3, 2))
            .key("PositionDomain").map(2)
            .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
            .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
            .endMap()
            .key("Weights").bin(weightsOut.toByteArray())
            .endMap().endArr().bytes()

        val skinBuilder = MeshB().map(2)
            .key("joint_names").arr(jointNames.size)
        for (name in jointNames) {
            skinBuilder.str(name)
        }
        skinBuilder.endArr().key("inverse_bind_matrix").arr(jointNames.size)
        val identity = doubleArrayOf(
            1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, 0.0, 1.0,
        )
        repeat(jointNames.size) {
            skinBuilder.arr(16)
            for (v in identity) skinBuilder.real(v)
            skinBuilder.endArr()
        }
        val skinBytes = skinBuilder.endArr().endMap().bytes()

        val high = deflate(submeshBytes)
        val skin = deflate(skinBytes)
        val header = MeshB().map(2)
            .key("high_lod").map(2).key("offset").int(0).key("size").int(high.size).endMap()
            .key("skin").map(2).key("offset").int(high.size).key("size").int(skin.size).endMap()
            .endMap().bytes()
        return header + high + skin
    }

    @Test fun peekIsHeadRiggedCachesRiggedHeadClassificationAndResetsOnClear() = runBlocking {
        val headId = UUID(0L, 101L)
        val bodyId = UUID(0L, 102L)
        val headAsset = riggedAsset(
            jointNames = listOf("mNeck", "mHead", "mFaceJaw"),
            vertexJointWeights = listOf(
                listOf(1 to 65535),
                listOf(2 to 65535),
                listOf(1 to 32768, 2 to 32767),
                listOf(1 to 65535),
            ),
        )
        val bodyAsset = riggedAsset(
            jointNames = listOf("mChest", "mNeck", "mHead"),
            vertexJointWeights = listOf(
                listOf(0 to 65535),
                listOf(0 to 65535),
                listOf(0 to 65535),
                listOf(1 to 55000, 2 to 10535),
            ),
        )
        val gets = intArrayOf(0)
        val http = FakeHttp { url, _ ->
            gets[0]++
            when {
                url.contains(headId.toString()) -> HttpResponse(200, headAsset)
                url.contains(bodyId.toString()) -> HttpResponse(200, bodyAsset)
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val f = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" })
        try {
            assertFalse("Before decode, peekIsHeadRigged must return false without downloading", f.peekIsHeadRigged(headId))
            assertFalse(f.peekIsHeadRigged(bodyId))
            assertEquals("peekIsHeadRigged must never trigger a download", 0, gets[0])

            val v0 = f.decodeCompletionVersion
            val decodedHead = f.request(headId)!!.await().getOrThrow()
            assertTrue(decodedHead.isRiggedHeadRegion)
            assertTrue("Decoded head-weighted mesh must report peekIsHeadRigged == true", f.peekIsHeadRigged(headId))
            val v1 = f.decodeCompletionVersion
            assertTrue("decodeCompletionVersion must advance after head mesh decode", v1 > v0)

            val decodedBody = f.request(bodyId)!!.await().getOrThrow()
            assertFalse(decodedBody.isRiggedHeadRegion)
            assertFalse("Mesh body with minor neck-seam mHead weight must report peekIsHeadRigged == false", f.peekIsHeadRigged(bodyId))
            val v2 = f.decodeCompletionVersion
            assertTrue(v2 > v1)

            f.clear()
            assertFalse("clear() must drop cached head-rigged flags", f.peekIsHeadRigged(headId))
            assertTrue("clear() must advance decodeCompletionVersion", f.decodeCompletionVersion > v2)
        } finally {
            scope.cancel()
        }
    }

    @Test fun updateCacheLimitsEnforcesMaxDecodedCacheBytesAndEvictsExcessImmediately() = runBlocking {
        val asset = twoLodAsset()
        val (f, scope) = fetcher(asset = asset)
        try {
            val ids = (1L..4L).map { UUID(20L, it) }
            var singleMeshBytes = 0L
            for (meshId in ids) {
                val decoded = f.request(meshId)!!.await().getOrThrow()
                if (singleMeshBytes == 0L) {
                    singleMeshBytes = MeshFetcher.estimateDecodedMeshBytes(decoded)
                }
            }
            assertEquals(4, f.decodedCacheEntryCount)
            assertTrue(f.decodedCacheBytes >= singleMeshBytes * 4L)

            val byteCap = singleMeshBytes * 2L + 32L
            f.updateCacheLimits(
                maxRawCacheBytes = MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES,
                maxDecodedEntries = MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES,
                maxDecodedCacheBytes = byteCap,
            )

            assertEquals(byteCap, f.maxDecodedCacheBytes)
            assertTrue(
                "decodedCacheBytes (${f.decodedCacheBytes}) must stay <= $byteCap",
                f.decodedCacheBytes <= byteCap,
            )
            assertTrue(
                "decodedCacheEntryCount (${f.decodedCacheEntryCount}) must shrink to <= 2",
                f.decodedCacheEntryCount <= 2,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test fun requestBeforeCapabilityArrivesWithDiskCacheEnabledDoesNotPoisonMesh() = runBlocking {
        val tempDir = Files.createTempDirectory("mesh-fetcher-cap-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val asset = twoLodAsset()
            val gets = intArrayOf(0)
            val capRef = AtomicReference<String?>(null)
            val http = FakeHttp { url, _ ->
                if (url.contains("mesh_id=")) {
                    gets[0]++
                    HttpResponse(200, asset)
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            }
            val diskCache = DiskByteCache(tempDir, initialMaxBytes = 4L * 1024 * 1024)
            val f = MeshFetcher(http, scope, { capRef.get() }, diskCache = diskCache)

            // Simulate teleporting into a new region: capabilities are temporarily cleared
            // while the renderer runs its first frame with an enabled disk cache.
            // CapabilityAssetCache probes disk off-thread without blocking the render thread,
            // misses, and fails transiently with NoCapabilityException — MeshFetcher must NOT
            // retain that failure in decoded[key].
            val initialAttempt = f.request(id, preferredLod = "high_lod")
            assertNotNull(initialAttempt)
            assertTrue("disk miss with null capability must fail transiently", initialAttempt!!.await().isFailure)
            assertNull(f.peekNonBlocking(id, "high_lod"))
            assertNull("missing capability must not record a permanent failure", f.failure(id))
            assertEquals(0, gets[0])

            // Once GetMesh2 arrives from /seed, the very next render-frame retry must download and decode.
            capRef.set("https://sim.test/GetMesh2")
            val decoded = f.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            assertEquals("high_lod", decoded.lod)
            assertSame(decoded, f.peekNonBlocking(id, "high_lod"))
            assertNull(f.failure(id))
            assertEquals(1, gets[0])

            // Subsequent region with already-disk-cached asset can still be served while capability is null.
            capRef.set(null)
            val f2 = MeshFetcher(http, scope, { capRef.get() }, diskCache = diskCache)
            val cached = f2.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            assertEquals("high_lod", cached.lod)
            assertEquals("disk cache hit must not issue a second HTTP GET", 1, gets[0])

            // Simulate 10 consecutive teleports where each region has a distinct mesh UUID
            // and the renderer attempts a fetch while capabilities are temporarily cleared.
            for (regionIndex in 1..10) {
                val regionMeshId = UUID(0xD0D0D0D0L, regionIndex.toLong())
                capRef.set(null)
                assertTrue(f.request(regionMeshId, preferredLod = "high_lod")!!.await().isFailure)
                assertNull("region $regionIndex must not be poisoned by null capability", f.failure(regionMeshId))

                capRef.set("https://sim.test/GetMesh2?region=$regionIndex")
                val regionDecoded = f.request(regionMeshId, preferredLod = "high_lod")!!.await().getOrThrow()
                assertEquals("high_lod", regionDecoded.lod)
                assertNull(f.failure(regionMeshId))
            }
            assertEquals("all 10 teleported regions must issue distinct /mesh requests", 11, gets[0])
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test fun telemetrySnapshotTracksRamHitsDiskHitsMissesHttpErrorsAndDecodeLatency() = runBlocking {
        val tempDir = Files.createTempDirectory("mesh-fetcher-telemetry-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val asset = twoLodAsset()
            val errorId = UUID(0xE0E0E0E0L, 99L)
            val gets = intArrayOf(0)
            val http = FakeHttp { url, _ ->
                gets[0]++
                if (url.contains(errorId.toString())) {
                    HttpResponse(500, ByteArray(0))
                } else {
                    HttpResponse(200, asset)
                }
            }
            val diskCache = DiskByteCache(tempDir, initialMaxBytes = 4L * 1024 * 1024)
            val f1 = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" }, diskCache = diskCache)

            val _ = f1.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            repeat(100) {
                assertNotNull(f1.peek(id, "high_lod"))
                assertNotNull(f1.peekNonBlocking(id, "high_lod"))
            }
            val snapAfterPeeks = f1.telemetrySnapshot()
            assertEquals("100 per-frame peek()/peekNonBlocking() calls must not increment RAM hits", 0L, snapAfterPeeks.ramHits)

            val _ = f1.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            val _ = f1.request(errorId, preferredLod = "high_lod")!!.await()

            val snap1 = f1.telemetrySnapshot()
            assertEquals("Expected exactly 1 RAM hit from cached request()", 1L, snap1.ramHits)
            assertTrue("Expected at least 2 cache misses, got ${snap1.misses}", snap1.misses >= 2L)
            assertTrue("Expected at least 1 HTTP error for 500 response, got ${snap1.httpErrors}", snap1.httpErrors >= 1L)
            assertEquals("Active HTTP requests must settle to 0", 0, snap1.activeHttpRequests)
            assertTrue("Expected at least 1 mesh decode, got ${snap1.decodeCount}", snap1.decodeCount >= 1L)
            assertTrue("Decode avg ms must be non-negative", snap1.decodeAvgMs >= 0f)
            assertTrue("Decode max ms must be >= avg ms", snap1.decodeMaxMs >= snap1.decodeAvgMs)

            // Second fetcher sharing the same disk cache must record a disk hit with no extra HTTP GET.
            val getsBeforeDiskHit = gets[0]
            val f2 = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" }, diskCache = diskCache)
            val _ = f2.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            assertEquals("Disk cache hit must not issue HTTP GET", getsBeforeDiskHit, gets[0])
            val snap2 = f2.telemetrySnapshot()
            assertTrue("Expected disk hit on second fetcher, got ${snap2.diskHits}", snap2.diskHits >= 1L)

            val pipeline = AssetPipelineTelemetry(meshes = snap1)
            assertTrue(pipeline.hasAnyActivity)
            assertNotNull(pipeline.ramHitRate)
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun loadedMeshesRecordsDecodeDurationTelemetry() = runBlocking {
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val asset = twoLodAsset()
        val http = FakeHttp { _, _ -> HttpResponse(200, asset) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // maxDecodedEntries = 1 evicts id1 from decoded when id2 is decoded, while downloads keeps raw bytes.
            val f = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "http://sim.test/GetMesh2" },
                maxDecodedEntries = 1,
            )
            val _ = f.request(id1)!!.await().getOrThrow()
            val _ = f.request(id2)!!.await().getOrThrow()
            val decodeCountBefore = f.telemetrySnapshot().decodeCount
            val loaded = f.loadedMeshes()
            assertTrue("Expected loadedMeshes() to include id1", loaded.containsKey(id1))
            assertTrue("Expected loadedMeshes() to include id2", loaded.containsKey(id2))
            val snap = f.telemetrySnapshot()
            assertTrue(
                "Expected loadedMeshes() fallback decode to increment decodeCount (before=$decodeCountBefore, after=${snap.decodeCount})",
                snap.decodeCount > decodeCountBefore,
            )
            assertTrue("Expected decodeMaxMs >= decodeAvgMs", snap.decodeMaxMs >= snap.decodeAvgMs)
        } finally {
            scope.cancel()
        }
    }

    @Test fun nullPreferredLodNormalizesToHighLodWithoutDuplicateLruEntries() = runBlocking {
        val decodeCount = intArrayOf(0)
        val (f, scope) = fetcher()
        f.meshDecoder = { bytes, lod, maxInflated ->
            decodeCount[0]++
            app.linkpoint.core.scene.LlMesh.decode(bytes, lod, maxInflated)
        }
        try {
            val fromNullRequest = f.request(id, preferredLod = null)!!.await().getOrThrow()
            assertEquals("high_lod", fromNullRequest.lod)
            assertEquals(1, decodeCount[0])
            assertEquals(1, f.decodedCacheEntryCount)
            assertEquals(1, f.decodedMapEntryCount)

            val fromNamedNonBlocking = f.peekNonBlocking(id, "high_lod")
            assertSame("request(id, null) and peekNonBlocking(id, high_lod) must share the same decoded entry", fromNullRequest, fromNamedNonBlocking)
            assertEquals("Normalized lookup must not trigger a second decode", 1, decodeCount[0])
            assertEquals("Normalized lookup must not duplicate decodedLru entries", 1, f.decodedCacheEntryCount)
            assertEquals(1, f.decodedMapEntryCount)

            assertSame(fromNullRequest, f.peekCached(id, "high_lod"))
            assertSame(fromNullRequest, f.peekCached(id, null))
            assertEquals(1, decodeCount[0])
            assertEquals(1, f.decodedCacheEntryCount)

            val id2 = UUID(0L, 43L)
            val fromNamedRequest = f.request(id2, preferredLod = "high_lod")!!.await().getOrThrow()
            assertSame(fromNamedRequest, f.peekNonBlocking(id2, null))
            assertSame(fromNamedRequest, f.peekCached(id2, null))
            assertEquals(2, decodeCount[0])
            assertEquals(2, f.decodedCacheEntryCount)
        } finally {
            scope.cancel()
        }
    }

    @Test fun peekCachedNeverTriggersDecodeOrMutatesDecodedLruAndRespectsClear() = runBlocking {
        val decodeCount = intArrayOf(0)
        val (f, scope) = fetcher()
        f.meshDecoder = { bytes, lod, maxInflated ->
            decodeCount[0]++
            app.linkpoint.core.scene.LlMesh.decode(bytes, lod, maxInflated)
        }
        try {
            val id1 = UUID(1L, 1L)
            val id2 = UUID(1L, 2L)
            val low1 = f.request(id1, preferredLod = "lowest_lod")!!.await().getOrThrow()
            val low2 = f.request(id2, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals(2, decodeCount[0])
            assertEquals(2, f.decodedCacheEntryCount)

            // Raw bytes for id1 are already downloaded, but high_lod is not decoded.
            // peekCached must return null without triggering a sync or async decode.
            assertNull(f.peekCached(id1, "high_lod"))
            assertNull(f.peekCached(id1, null))
            assertEquals("peekCached must never invoke meshDecoder on cache miss", 2, decodeCount[0])
            assertEquals(2, f.decodedCacheEntryCount)
            assertEquals(2, f.decodedMapEntryCount)

            // Touching id1 via peekCached must NOT refresh its position in decodedLru.
            assertSame(low1, f.peekCached(id1, "lowest_lod"))
            f.updateCacheLimits(
                maxRawCacheBytes = MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES,
                maxDecodedEntries = 1,
            )
            assertNull("id1 should remain eldest in decodedLru after peekCached and be evicted", f.peekCached(id1, "lowest_lod"))
            assertSame("id2 should remain cached", low2, f.peekCached(id2, "lowest_lod"))

            // Generation reset on clear() must make peekCached return null immediately.
            f.clear()
            assertNull(f.peekCached(id2, "lowest_lod"))
        } finally {
            scope.cancel()
        }
    }

    @Test fun concurrentPeekNonBlockingAndRequestRaceSharesSingleDecodeJob() = runBlocking {
        val (f, scope) = fetcher()
        val decodeStarted = CompletableDeferred<Unit>()
        val releaseDecode = CountDownLatch(1)
        val releaseRace = CountDownLatch(1)
        val lowestDecodeCount = AtomicInteger(0)
        try {
            // Populate raw bytes in downloads via high_lod so peekNonBlocking can trigger lowest_lod decode.
            val _ = f.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            val decodeCountBeforeLowest = f.telemetrySnapshot().decodeCount

            f.meshDecoder = { bytes, lod, maxInflated ->
                if (lod == "lowest_lod") {
                    val _ = lowestDecodeCount.incrementAndGet()
                    val _ = decodeStarted.complete(Unit)
                    assertTrue("releaseDecode timed out", releaseDecode.await(5, TimeUnit.SECONDS))
                }
                app.linkpoint.core.scene.LlMesh.decode(bytes, lod, maxInflated)
            }

            // Start async decode from peekNonBlocking, then race request() and another peekNonBlocking()
            // on the exact same (id, "lowest_lod") key while the decode is in flight.
            assertNull(f.peekNonBlocking(id, "lowest_lod"))
            withTimeout(5_000) { decodeStarted.await() }

            val joinedRequest = f.request(id, preferredLod = "lowest_lod")!!
            assertNull("In-flight peekNonBlocking must still return null", f.peekNonBlocking(id, "lowest_lod"))

            releaseDecode.countDown()
            val decoded = withTimeout(5_000) { joinedRequest.await().getOrThrow() }
            assertEquals("lowest_lod", decoded.lod)
            assertEquals("peekNonBlocking and request must share a single decode execution", 1, lowestDecodeCount.get())
            assertEquals(
                "Telemetry must record exactly one decode for lowest_lod",
                decodeCountBeforeLowest + 1L,
                f.telemetrySnapshot().decodeCount,
            )
            assertSame(decoded, f.peekNonBlocking(id, "lowest_lod"))
            assertSame(decoded, f.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow())

            // Simultaneous race on a second asset where peekNonBlocking and request enter concurrently.
            val id2 = UUID(2L, 99L)
            val _ = f.request(id2, preferredLod = "high_lod")!!.await().getOrThrow()
            val raceDecodeCount = AtomicInteger(0)
            val raceStarted = CompletableDeferred<Unit>()
            f.meshDecoder = { bytes, lod, maxInflated ->
                if (lod == "lowest_lod") {
                    val _ = raceDecodeCount.incrementAndGet()
                    val _ = raceStarted.complete(Unit)
                    assertTrue("releaseRace timed out", releaseRace.await(5, TimeUnit.SECONDS))
                }
                app.linkpoint.core.scene.LlMesh.decode(bytes, lod, maxInflated)
            }

            val startGate = CountDownLatch(1)
            val peekTask = scope.async {
                assertTrue("startGate timed out", startGate.await(5, TimeUnit.SECONDS))
                f.peekNonBlocking(id2, "lowest_lod")
            }
            val requestTask = scope.async {
                assertTrue("startGate timed out", startGate.await(5, TimeUnit.SECONDS))
                f.request(id2, preferredLod = "lowest_lod")!!
            }
            startGate.countDown()
            withTimeout(5_000) { raceStarted.await() }
            val peekResult = withTimeout(5_000) { peekTask.await() }
            val requestDeferred = withTimeout(5_000) { requestTask.await() }
            releaseRace.countDown()

            val raceDecoded = withTimeout(5_000) { requestDeferred.await().getOrThrow() }
            assertEquals("lowest_lod", raceDecoded.lod)
            if (peekResult != null) {
                assertSame("If peekNonBlocking observed completion it must return the winning instance", raceDecoded, peekResult)
            }
            assertEquals("Concurrent peekNonBlocking/request race must invoke meshDecoder once", 1, raceDecodeCount.get())
            assertSame(raceDecoded, f.peekNonBlocking(id2, "lowest_lod"))
        } finally {
            releaseDecode.countDown()
            releaseRace.countDown()
            scope.cancel()
        }
    }

    @Test
    fun requestRecordsCoalescedJoinsOnInFlightDecodeAndPutIfAbsentRaceWithoutDoubleCountingRamHits() = runBlocking {
        val asset = twoLodAsset()
        val decodeEntered = java.util.concurrent.CountDownLatch(1)
        val releaseDecode = java.util.concurrent.CountDownLatch(1)
        val decodeCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val (f, scope) = fetcher(asset = asset)
        f.meshDecoder = { bytes, lod, maxInflated ->
            val _ = decodeCalls.incrementAndGet()
            decodeEntered.countDown()
            assertTrue(releaseDecode.await(5, java.util.concurrent.TimeUnit.SECONDS))
            app.linkpoint.core.scene.LlMesh.decode(bytes, lod, maxInflated)
        }
        try {
            val meshId = UUID.randomUUID()
            // Start first decode for high_lod; wait until download completed and decode is in-flight.
            val d1 = f.request(meshId, preferredLod = "high_lod")!!
            assertTrue(decodeEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))

            // Join the in-flight decode job twice: must increment coalescedJoins, never ramHits.
            val d2 = f.request(meshId, preferredLod = "high_lod")!!
            val d3 = f.request(meshId, preferredLod = "high_lod")!!
            assertSame(d1, d2)
            assertSame(d1, d3)

            val inFlightSnap = f.telemetrySnapshot()
            assertEquals("Expected 2 coalesced joins for in-flight decode", 2L, inFlightSnap.coalescedJoins)
            assertEquals("In-flight decode join must not increment ramHits", 0L, inFlightSnap.ramHits)

            releaseDecode.countDown()
            assertEquals("high_lod", withTimeout(5_000L) { d1.await().getOrThrow() }.lod)
            assertEquals(1, decodeCalls.get())

            // Warm decoded RAM hit increments ramHits by exactly 1.
            val warm = f.request(meshId, preferredLod = "high_lod")!!
            assertSame(d1, warm)
            val warmSnap = f.telemetrySnapshot()
            assertEquals(1L, warmSnap.ramHits)
            assertEquals(2L, warmSnap.coalescedJoins)

            // Now race multiple threads requesting a NEW LOD (lowest_lod) while raw bytes are
            // already in download RAM cache. This exercises both decoded.putIfAbsent races and
            // ensures one request never increments both download and decode ramHits.
            val racers = 8
            val lodDecodeGate = java.util.concurrent.CountDownLatch(1)
            f.meshDecoder = { bytes, lod, maxInflated ->
                assertTrue(lodDecodeGate.await(5, java.util.concurrent.TimeUnit.SECONDS))
                app.linkpoint.core.scene.LlMesh.decode(bytes, lod, maxInflated)
            }
            val startLatch = java.util.concurrent.CountDownLatch(1)
            val readyLatch = java.util.concurrent.CountDownLatch(racers)
            val results = java.util.concurrent.CopyOnWriteArrayList<Deferred<Result<app.linkpoint.core.scene.LlMesh.Decoded>>>()
            val threads = List(racers) {
                Thread {
                    readyLatch.countDown()
                    assertTrue(startLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    results += f.request(meshId, preferredLod = "lowest_lod")!!
                }.apply { start() }
            }
            assertTrue(readyLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
            startLatch.countDown()
            threads.forEach { it.join(5_000L) }
            lodDecodeGate.countDown()

            val winningLod = results.first()
            assertTrue("All LOD racers must coalesce onto the same Deferred", results.all { it === winningLod })
            assertEquals("lowest_lod", withTimeout(5_000L) { winningLod.await().getOrThrow() }.lod)

            val afterRaceSnap = f.telemetrySnapshot()
            val addedCoalesced = afterRaceSnap.coalescedJoins - warmSnap.coalescedJoins
            val addedRamHits = afterRaceSnap.ramHits - warmSnap.ramHits
            assertEquals(
                "All losing LOD racers must be accounted for in coalescedJoins",
                (racers - 1).toLong(),
                addedCoalesced,
            )
            assertTrue(
                "ramHits added across $racers concurrent requests must never exceed $racers (no double-counting), got $addedRamHits",
                addedRamHits <= racers.toLong(),
            )
        } finally {
            releaseDecode.countDown()
            scope.cancel()
        }
    }

    @Test
    fun requestNeverDoubleCountsRamHitsWhenDownloadAndDecodeCompleteConcurrently() = runBlocking {
        val asset = twoLodAsset()
        val (f, scope) = fetcher(asset = asset)
        try {
            val meshId = UUID.randomUUID()
            // Warm both download cache and high_lod decode cache.
            val _ = withTimeout(5_000L) { f.request(meshId, preferredLod = "high_lod")!!.await().getOrThrow() }
            val baseline = f.telemetrySnapshot()

            // Repeatedly request the cached LOD from multiple threads; each request must add at most 1 ramHit.
            val requestsPerThread = 16
            val threadCount = 4
            val totalRequests = requestsPerThread * threadCount
            val startLatch = java.util.concurrent.CountDownLatch(1)
            val readyLatch = java.util.concurrent.CountDownLatch(threadCount)
            val threads = List(threadCount) {
                Thread {
                    readyLatch.countDown()
                    assertTrue(startLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    repeat(requestsPerThread) {
                        val d = f.request(meshId, preferredLod = "high_lod")!!
                        assertTrue(d.isCompleted)
                    }
                }.apply { start() }
            }
            assertTrue(readyLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
            startLatch.countDown()
            threads.forEach { it.join(5_000L) }

            val after = f.telemetrySnapshot()
            assertEquals(
                "Each warm request must increment ramHits exactly once",
                totalRequests.toLong(),
                after.ramHits - baseline.ramHits,
            )
            assertEquals(
                "Warm requests must not increment coalescedJoins",
                0L,
                after.coalescedJoins - baseline.coalescedJoins,
            )
        } finally {
            scope.cancel()
        }
    }

    /** Records every HTTP GET (url + headers) and serves byte ranges per RFC 9110. */
    private class RangeAwareMeshHttp(
        private val handler: suspend (url: String, headers: Map<String, String>, maxResponseBytes: Int) -> HttpResponse,
    ) : app.linkpoint.core.net.Http {
        data class RecordedGet(val url: String, val headers: Map<String, String>)
        val gets = java.util.concurrent.CopyOnWriteArrayList<RecordedGet>()

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            gets += RecordedGet(url, headers)
            return handler(url, headers, maxResponseBytes)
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

    private fun serveRange206(
        asset: ByteArray,
        headers: Map<String, String>,
        includeContentRange: Boolean = true,
    ): HttpResponse {
        val rangeHeader = headers.entries.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
            ?: return HttpResponse(200, asset)
        val spec = rangeHeader.removePrefix("bytes=")
        val parts = spec.split("-")
        val start = parts[0].toInt()
        val requestedEnd = parts[1].toInt()
        if (start >= asset.size) {
            return HttpResponse(416, ByteArray(0), mapOf("Content-Range" to "bytes */${asset.size}"))
        }
        val end = minOf(requestedEnd, asset.size - 1)
        val slice = asset.copyOfRange(start, end + 1)
        val respHeaders = if (includeContentRange) {
            mapOf("Content-Range" to "bytes $start-$end/${asset.size}")
        } else {
            emptyMap()
        }
        return HttpResponse(206, slice, respHeaders)
    }

    private data class MultiLodFixture(
        val asset: ByteArray,
        val headerEnd: Int,
        val highStart: Int,
        val highEnd: Int,
        val mediumStart: Int,
        val mediumEnd: Int,
        val lowestStart: Int,
        val lowestEnd: Int,
        val skinStart: Int?,
        val skinEnd: Int?,
        val physicsStart: Int,
        val physicsEnd: Int,
    )

    /**
     * Builds a multi-LOD mesh asset where `high_lod` is padded past 4096 bytes so `medium_lod`,
     * `lowest_lod`, optional `skin`, and unrendered `physics_convex`/`physics_mesh` all lie beyond
     * the initial `Range: bytes=0-4095` header probe.
     */
    private fun largeMultiLodFixture(
        includeSkin: Boolean = false,
        extraHeaderPaddingEntries: Int = 0,
    ): MultiLodFixture {
        // Create a large high_lod block (> 5 KiB compressed) using incompressible random-ish extra bytes in a dummy submesh key.
        val rnd = java.util.Random(12345L)
        val highPadding = ByteArray(6000).also { rnd.nextBytes(it) }
        val highSubmesh = MeshB().arr(1).map(6)
            .key("Position").bin(u16s(0, 0, 0, 65535, 0, 0, 0, 65535, 0, 65535, 65535, 0))
            .key("Normal").bin(u16s(32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535))
            .key("TexCoord0").bin(u16s(0, 0, 65535, 0, 0, 65535, 65535, 65535))
            .key("TriangleList").bin(u16s(0, 1, 2, 1, 3, 2))
            .key("PositionDomain").map(2)
            .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
            .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
            .endMap()
            .key("ExtraPad").bin(highPadding)
            .endMap().endArr().bytes()
        val high = deflate(highSubmesh)
        val medium = deflate(submesh(intArrayOf(0, 1, 2, 0, 2, 3)))
        val lowest = deflate(submesh(intArrayOf(0, 1, 2)))
        val skin = if (includeSkin) {
            val identity = doubleArrayOf(
                1.0, 0.0, 0.0, 0.0,
                0.0, 1.0, 0.0, 0.0,
                0.0, 0.0, 1.0, 0.0,
                0.0, 0.0, 0.0, 1.0,
            )
            val sb = MeshB().map(2)
                .key("joint_names").arr(1).str("mPelvis").endArr()
                .key("inverse_bind_matrix").arr(1).arr(16)
            for (v in identity) sb.real(v)
            deflate(sb.endArr().endArr().endMap().bytes())
        } else {
            null
        }
        val physicsConvex = ByteArray(1024) { 0x5A }
        val physicsMesh = ByteArray(1024) { 0x6B }

        val highOff = 0
        val mediumOff = highOff + high.size
        val lowestOff = mediumOff + medium.size
        val skinOff = lowestOff + lowest.size
        val physConvexOff = skinOff + (skin?.size ?: 0)
        val physMeshOff = physConvexOff + physicsConvex.size

        val mapEntries = 5 + (if (skin != null) 1 else 0) + extraHeaderPaddingEntries
        val hb = MeshB().map(mapEntries)
            .key("high_lod").map(2).key("offset").int(highOff).key("size").int(high.size).endMap()
            .key("medium_lod").map(2).key("offset").int(mediumOff).key("size").int(medium.size).endMap()
            .key("lowest_lod").map(2).key("offset").int(lowestOff).key("size").int(lowest.size).endMap()
            .key("physics_convex").map(2).key("offset").int(physConvexOff).key("size").int(physicsConvex.size).endMap()
            .key("physics_mesh").map(2).key("offset").int(physMeshOff).key("size").int(physicsMesh.size).endMap()
        if (skin != null) {
            hb.key("skin").map(2).key("offset").int(skinOff).key("size").int(skin.size).endMap()
        }
        for (i in 0 until extraHeaderPaddingEntries) {
            hb.key("pad_meta_$i").str("x".repeat(200))
        }
        val headerBytes = hb.endMap().bytes()
        val body = ByteArrayOutputStream().apply {
            write(headerBytes)
            write(high)
            write(medium)
            write(lowest)
            if (skin != null) write(skin)
            write(physicsConvex)
            write(physicsMesh)
        }.toByteArray()

        val hEnd = headerBytes.size
        return MultiLodFixture(
            asset = body,
            headerEnd = hEnd,
            highStart = hEnd + highOff,
            highEnd = hEnd + highOff + high.size - 1,
            mediumStart = hEnd + mediumOff,
            mediumEnd = hEnd + mediumOff + medium.size - 1,
            lowestStart = hEnd + lowestOff,
            lowestEnd = hEnd + lowestOff + lowest.size - 1,
            skinStart = skin?.let { hEnd + skinOff },
            skinEnd = skin?.let { hEnd + skinOff + it.size - 1 },
            physicsStart = hEnd + physConvexOff,
            physicsEnd = hEnd + physMeshOff + physicsMesh.size - 1,
        )
    }

    @Test
    fun rangeStreamingFetchesOnlyHeaderAndLowestLodNeverHighLodOrPhysicsAndReusesCachedHeaderForUpgrade() = runBlocking {
        val tempDir = Files.createTempDirectory("mesh-range-stream-test").toFile()
        val fixture = largeMultiLodFixture(includeSkin = false)
        assertTrue("Fixture lowest_lod must lie past initial 4096-byte probe", fixture.lowestStart > 4095)
        val http = RangeAwareMeshHttp { _, headers, _ -> serveRange206(fixture.asset, headers) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val diskCache = DiskByteCache(tempDir, initialMaxBytes = 4L * 1024 * 1024)
            val f1 = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" }, diskCache = diskCache)

            // 1. Request lowest_lod: must issue bytes=0-4095 header GET + targeted lowest_lod Range GET only.
            val low = f1.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", low.lod)
            assertEquals(1, low.faces.single().indices.size / 3)

            assertEquals("Expected exactly 2 HTTP GETs (header + lowest_lod slice)", 2, http.gets.size)
            assertEquals("application/vnd.ll.mesh", http.gets[0].headers["Accept"])
            assertEquals("bytes=0-4095", http.gets[0].headers["Range"])
            assertEquals("application/vnd.ll.mesh", http.gets[1].headers["Accept"])
            assertEquals("bytes=${fixture.lowestStart}-${fixture.lowestEnd}", http.gets[1].headers["Range"])

            // Verify high_lod and physics byte ranges were never requested.
            for (g in http.gets) {
                val range = g.headers["Range"] ?: continue
                assertNotEquals("high_lod must not be fetched", "bytes=${fixture.highStart}-${fixture.highEnd}", range)
                assertFalse("physics blocks must never be fetched", range.contains("${fixture.physicsStart}"))
            }

            // Verify per-slice DiskByteCache keys.
            assertTrue("mesh_hdr_<uuid> must be cached on disk", diskCache.contains("mesh_hdr_$id"))
            assertTrue("mesh_slice_<uuid>_lowest_lod must be cached on disk", diskCache.contains("mesh_slice_${id}_lowest_lod"))
            assertFalse("mesh_slice_<uuid>_high_lod must NOT be cached yet", diskCache.contains("mesh_slice_${id}_high_lod"))

            // 2. Request high_lod later on the same fetcher: reuses cached header and issues only 1 Range GET.
            val high = f1.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            assertEquals("high_lod", high.lod)
            assertEquals(2, high.faces.single().indices.size / 3)
            assertEquals("Upgrade to high_lod must issue exactly 1 additional Range GET", 3, http.gets.size)
            assertEquals("bytes=${fixture.highStart}-${fixture.highEnd}", http.gets[2].headers["Range"])
            assertTrue("mesh_slice_<uuid>_high_lod must now be cached on disk", diskCache.contains("mesh_slice_${id}_high_lod"))

            // 3. New session sharing the same DiskByteCache: requesting medium_lod reuses disk mesh_hdr_<uuid>.
            val f2 = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" }, diskCache = diskCache)
            val medium = f2.request(id, preferredLod = "medium_lod")!!.await().getOrThrow()
            assertEquals("medium_lod", medium.lod)
            assertEquals("Cross-session medium_lod must reuse disk header and issue only 1 Range GET", 4, http.gets.size)
            assertEquals("bytes=${fixture.mediumStart}-${fixture.mediumEnd}", http.gets[3].headers["Range"])

            // 4. Cross-session lowest_lod hit requires 0 HTTP GETs.
            val lowFromDisk = f2.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", lowFromDisk.lod)
            assertEquals("Disk slice hit must issue 0 extra HTTP GETs", 4, http.gets.size)
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun pocketPauseAfterHeaderStopsNewRangeRequestsAndResumesWithoutFailureTombstone(): Unit = runBlocking {
        val fixture = largeMultiLodFixture(includeSkin = false)
        assertTrue(fixture.lowestStart > 4095)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            lateinit var fetcher: MeshFetcher
            val http = RangeAwareMeshHttp { _, headers, _ ->
                if (headers["Range"] == "bytes=0-4095") {
                    fetcher.setSceneFetchPaused(true)
                }
                serveRange206(fixture.asset, headers)
            }
            fetcher = MeshFetcher(http, scope, { "http://sim.test/GetMesh2" })
            val request = fetcher.request(id, preferredLod = "lowest_lod")!!
            assertTrue(runCatching { request.await() }.exceptionOrNull() is CancellationException)
            assertEquals("Only the already-started header request may complete", 1, http.gets.size)
            assertNull("Intentional pause must not record a failure tombstone", fetcher.failure(id))
            assertNull(fetcher.request(id, preferredLod = "lowest_lod"))

            fetcher.setSceneFetchPaused(false)
            val mesh = fetcher.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", mesh.lod)
            assertEquals(2, http.gets.size)
            assertEquals("bytes=${fixture.lowestStart}-${fixture.lowestEnd}", http.gets.last().headers["Range"])
            assertEquals("http://sim.test/GetMesh2?mesh_id=$id", http.gets.last().url)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rangeStreamingCombinesContiguousLodAndSkinAndHandlesLargeHeader() = runBlocking {
        val tempDir = Files.createTempDirectory("mesh-range-skin-large-hdr-test").toFile()
        val fixture = largeMultiLodFixture(includeSkin = true, extraHeaderPaddingEntries = 24)
        assertTrue("Header must exceed 4096 bytes for continuation test", fixture.headerEnd > 4096)
        val http = RangeAwareMeshHttp { _, headers, _ -> serveRange206(fixture.asset, headers) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val diskCache = DiskByteCache(tempDir, initialMaxBytes = 4L * 1024 * 1024)
            val f = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" }, diskCache = diskCache)

            val decoded = f.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", decoded.lod)
            assertTrue(decoded.hasSkin)
            assertNotNull("Skin slice must be decoded", decoded.skin)
            assertEquals(listOf("mPelvis"), decoded.skin!!.jointNames)

            // Header exceeded 4096 bytes -> bytes=0-4095, then header continuation, then 1 combined lowest_lod+skin GET.
            assertEquals("bytes=0-4095", http.gets[0].headers["Range"])
            assertTrue("Expected header continuation GET", http.gets[1].headers["Range"]!!.startsWith("bytes=4096-"))
            val lastRange = http.gets.last().headers["Range"]
            assertEquals(
                "Contiguous lowest_lod + skin must be combined into one Range GET",
                "bytes=${fixture.lowestStart}-${fixture.skinEnd}",
                lastRange,
            )
            assertTrue(diskCache.contains("mesh_hdr_$id"))
            assertTrue(diskCache.contains("mesh_slice_${id}_lowest_lod"))
            assertTrue(diskCache.contains("mesh_slice_${id}_skin"))
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun rangeStreamingHandles200FullBodyMissingContentRangeAnd416Fallback() = runBlocking {
        val fixture = largeMultiLodFixture(includeSkin = false)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            // 1. HTTP 200 full-body response (server ignores Range).
            val http200 = RangeAwareMeshHttp { _, _, _ -> HttpResponse(200, fixture.asset) }
            val f200 = MeshFetcher(http200, scope, { "https://sim.test/GetMesh2" })
            val low200 = f200.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", low200.lod)
            assertEquals("HTTP 200 full-body response must complete in 1 GET", 1, http200.gets.size)
            val high200 = f200.request(id, preferredLod = "high_lod")!!.await().getOrThrow()
            assertEquals("high_lod", high200.lod)
            assertEquals("Piggybacked slices from 200 body must avoid a second GET", 1, http200.gets.size)

            // 2. HTTP 206 with missing Content-Range header.
            val httpNoCr = RangeAwareMeshHttp { _, headers, _ ->
                serveRange206(fixture.asset, headers, includeContentRange = false)
            }
            val fNoCr = MeshFetcher(httpNoCr, scope, { "https://sim.test/GetMesh2" })
            val lowNoCr = fNoCr.request(UUID(7L, 1L), preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", lowNoCr.lod)
            assertEquals(2, httpNoCr.gets.size)

            // 3. HTTP 416 on slice Range GET falls back to full GET without Range header.
            val http416 = RangeAwareMeshHttp { _, headers, _ ->
                val range = headers["Range"]
                when {
                    range == "bytes=0-4095" -> serveRange206(fixture.asset, headers)
                    range != null -> HttpResponse(416, ByteArray(0))
                    else -> HttpResponse(200, fixture.asset)
                }
            }
            val f416 = MeshFetcher(http416, scope, { "https://sim.test/GetMesh2" })
            val low416 = f416.request(UUID(7L, 2L), preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", low416.lod)
            assertEquals("Header GET + 416 slice GET + full GET fallback", 3, http416.gets.size)
            assertNull("416 fallback GET must omit Range header", http416.gets[2].headers["Range"])
            assertEquals("application/vnd.ll.mesh", http416.gets[2].headers["Accept"])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun http404CooldownAndHttp503RetryAfterRespectTemporaryTombstonesAndForceRetry() = runBlocking {
        val tempDir = Files.createTempDirectory("mesh-cooldown-test").toFile()
        val nowMs = java.util.concurrent.atomic.AtomicLong(1_000_000L)
        val asset = twoLodAsset()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val diskCache = DiskByteCache(tempDir, initialMaxBytes = 4L * 1024 * 1024)

            // 1. HTTP 404 cools down for 30s (never persisted to disk), doubles on repeat failure, forceRetry bypasses.
            val fail404 = java.util.concurrent.atomic.AtomicBoolean(true)
            val http404 = RangeAwareMeshHttp { _, _, _ ->
                if (fail404.get()) HttpResponse(404, ByteArray(0)) else HttpResponse(200, asset)
            }
            val f404 = MeshFetcher(
                http = http404,
                scope = scope,
                capability = { "https://sim.test/GetMesh2" },
                diskCache = diskCache,
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            )
            assertTrue(f404.request(id, "lowest_lod")!!.await().isFailure)
            assertEquals(1, http404.gets.size)
            assertFalse("HTTP 404 must never write a negative cache entry to disk", diskCache.contains("mesh_hdr_$id"))

            // Suppressed before 30s elapse.
            nowMs.addAndGet(29_999L)
            assertTrue(f404.request(id, "lowest_lod")!!.await().isFailure)
            assertEquals("Suppressed during 30s cooldown", 1, http404.gets.size)

            // Retries at 30s, fails again -> doubles cooldown to 60s.
            nowMs.addAndGet(1L)
            assertTrue(f404.request(id, "lowest_lod")!!.await().isFailure)
            assertEquals(2, http404.gets.size)

            // Suppressed at +59_999ms, but forceRetry bypasses immediately.
            fail404.set(false)
            nowMs.addAndGet(59_999L)
            assertTrue(f404.request(id, "lowest_lod")!!.await().isFailure)
            assertEquals(2, http404.gets.size)

            val recovered404 = f404.request(id, "lowest_lod", forceRetry = true)!!.await().getOrThrow()
            assertEquals("lowest_lod", recovered404.lod)
            assertEquals(3, http404.gets.size)

            // 2. HTTP 503 with Retry-After honors server delay and recovers when elapsed.
            val id503 = UUID(8L, 503L)
            val fail503 = java.util.concurrent.atomic.AtomicBoolean(true)
            val http503 = RangeAwareMeshHttp { _, _, _ ->
                if (fail503.get()) {
                    HttpResponse(503, ByteArray(0), mapOf("Retry-After" to "45"))
                } else {
                    HttpResponse(200, asset)
                }
            }
            val f503 = MeshFetcher(
                http = http503,
                scope = scope,
                capability = { "https://sim.test/GetMesh2" },
                diskCache = diskCache,
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            )
            assertTrue(f503.request(id503, "lowest_lod")!!.await().isFailure)
            assertEquals(1, http503.gets.size)

            fail503.set(false)
            nowMs.addAndGet(44_999L)
            assertTrue("Must remain suppressed until Retry-After 45s elapses", f503.request(id503, "lowest_lod")!!.await().isFailure)
            assertEquals(1, http503.gets.size)

            nowMs.addAndGet(1L)
            val recovered503 = f503.request(id503, "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", recovered503.lod)
            assertEquals(2, http503.gets.size)
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun corruptedDiskSliceIsEvictedOnDecodeFailureAndRecoveredBySingleNetworkRefetch() = runBlocking {
        val tempDir = Files.createTempDirectory("mesh-corrupt-disk-slice-test").toFile()
        val fixture = largeMultiLodFixture(includeSkin = false)
        val http = RangeAwareMeshHttp { _, headers, _ -> serveRange206(fixture.asset, headers) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val diskCache = DiskByteCache(tempDir, initialMaxBytes = 4L * 1024 * 1024)
            // Seed valid header on disk, but corrupt the lowest_lod disk slice.
            diskCache.putImmediate("mesh_hdr_$id", fixture.asset.copyOfRange(0, fixture.headerEnd))
            diskCache.putImmediate("mesh_slice_${id}_lowest_lod", byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x7F))

            val f = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" }, diskCache = diskCache)
            val recovered = f.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", recovered.lod)
            assertEquals(1, recovered.faces.single().indices.size / 3)
            assertTrue("Expected network refetch after evicting corrupted disk slice", http.gets.isNotEmpty())

            // Verify disk slice was replaced with valid bytes (a second fetcher succeeds with 0 network GETs).
            val getsAfterRecovery = http.gets.size
            val f2 = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" }, diskCache = diskCache)
            val fromRepairedDisk = f2.request(id, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertEquals("lowest_lod", fromRepairedDisk.lod)
            assertEquals("Repaired disk slice must serve next session with 0 GETs", getsAfterRecovery, http.gets.size)
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun cleartextOpenSimAndViewerAssetCapabilityUrlsPassThroughUnchanged() = runBlocking {
        val asset = twoLodAsset()
        val http = RangeAwareMeshHttp { _, headers, _ -> serveRange206(asset, headers) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val openSimCap = "http://opensim.example:9000/CAPS/GetMesh2/1234-5678"
            val viewerAssetCap = "http://asset-cdn.glb.agni.lindenlab.com"

            val openSimFetcher = MeshFetcher(http, scope, { openSimCap })
            val id1 = UUID(9L, 1L)
            assertEquals("lowest_lod", openSimFetcher.request(id1, "lowest_lod")!!.await().getOrThrow().lod)
            assertEquals("$openSimCap?mesh_id=$id1", http.gets[0].url)
            assertEquals("bytes=0-4095", http.gets[0].headers["Range"])
            assertEquals("application/vnd.ll.mesh", http.gets[0].headers["Accept"])

            val viewerAssetFetcher = MeshFetcher(http, scope, { viewerAssetCap })
            val id2 = UUID(9L, 2L)
            assertEquals("lowest_lod", viewerAssetFetcher.request(id2, "lowest_lod")!!.await().getOrThrow().lod)
            assertEquals("$viewerAssetCap?mesh_id=$id2", http.gets[1].url)
            assertEquals("bytes=0-4095", http.gets[1].headers["Range"])
            assertEquals("application/vnd.ll.mesh", http.gets[1].headers["Accept"])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun concurrentRequestsForDifferentLodsCoalesceSingleHeaderGet() = runBlocking {
        val fixture = largeMultiLodFixture(includeSkin = false)
        val headerStarted = CompletableDeferred<Unit>()
        val releaseHeader = CompletableDeferred<Unit>()
        val headerGets = AtomicInteger(0)
        val http = RangeAwareMeshHttp { _, headers, _ ->
            if (headers["Range"] == "bytes=0-4095") {
                val _ = headerGets.incrementAndGet()
                val _ = headerStarted.complete(Unit)
                releaseHeader.await()
            }
            serveRange206(fixture.asset, headers)
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val f = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" })
            val lowJob = f.request(id, preferredLod = "lowest_lod")!!
            withTimeout(5_000) { headerStarted.await() }
            val highJob = f.request(id, preferredLod = "high_lod")!!
            val _ = releaseHeader.complete(Unit)

            val low = withTimeout(5_000) { lowJob.await().getOrThrow() }
            val high = withTimeout(5_000) { highJob.await().getOrThrow() }
            assertEquals("lowest_lod", low.lod)
            assertEquals("high_lod", high.lod)
            assertEquals("Concurrent LOD requests for the same UUID must share 1 header Range GET", 1, headerGets.get())
            assertEquals("Expected 1 header GET + 1 lowest_lod GET + 1 high_lod GET", 3, http.gets.size)
        } finally {
            val _ = releaseHeader.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun faceSlotCountAndFaceSlotCountOfHandleEmptyDenseSparseNegativeAndMaxTesEdgeCases() {
        fun faceAt(index: Int) = MeshFace(
            faceIndex = index,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )

        // Empty lists
        assertEquals(0, LlMesh.faceSlotCount(emptyList()))
        assertEquals(0, LlMesh.faceSlotCountOf(emptyList<Int>()) { it })

        // Dense lists
        assertEquals(3, LlMesh.faceSlotCount(listOf(faceAt(0), faceAt(1), faceAt(2))))
        assertEquals(3, LlMesh.faceSlotCountOf(listOf(0, 1, 2)) { it })

        // Sparse lists (omitted NoGeometry slots)
        assertEquals(4, LlMesh.faceSlotCount(listOf(faceAt(0), faceAt(3))))
        assertEquals(5, LlMesh.faceSlotCount(listOf(faceAt(4))))
        assertEquals(6, LlMesh.faceSlotCountOf(listOf(2, 5)) { it })

        // Negative faceIndex falls back to faces.size (bounded by MAX_TES)
        assertEquals(1, LlMesh.faceSlotCount(listOf(faceAt(-1))))
        assertEquals(2, LlMesh.faceSlotCount(listOf(faceAt(-3), faceAt(-1))))
        assertEquals(5, LlMesh.faceSlotCount(listOf(faceAt(-1), faceAt(4))))
        assertEquals(MAX_TES, LlMesh.faceSlotCountOf(List(MAX_TES + 5) { -1 }) { it })

        // Boundary and above-MAX_TES indices clamp to MAX_TES without Int overflow
        assertEquals(MAX_TES, LlMesh.faceSlotCount(listOf(faceAt(MAX_TES - 1))))
        assertEquals(MAX_TES, LlMesh.faceSlotCount(listOf(faceAt(MAX_TES))))
        assertEquals(MAX_TES, LlMesh.faceSlotCount(listOf(faceAt(100))))
        assertEquals(MAX_TES, LlMesh.faceSlotCount(listOf(faceAt(Int.MAX_VALUE))))
        assertEquals(MAX_TES, LlMesh.faceSlotCountOf(listOf(0, Int.MAX_VALUE)) { it })
    }

    @Test
    fun peekFaceCountReturnsMaterialSlotSpanForSparseAndEdgeCaseMeshes() = runBlocking {
        // Build a real .llmesh asset with 4 submesh slots:
        // slot 0 = NoGeometry, slot 1 = triangle, slot 2 = NoGeometry, slot 3 = triangle.
        val verts = intArrayOf(0, 0, 0, 65535, 0, 0, 0, 65535, 0)
        val normals = intArrayOf(32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535)
        val uvs = intArrayOf(0, 0, 65535, 0, 0, 65535)
        val tris = intArrayOf(0, 1, 2)
        val sparseBlock = deflate(
            MeshB().arr(4)
                .map(1).key("NoGeometry").raw('1'.code).endMap()
                .map(5)
                .key("Position").bin(u16s(*verts))
                .key("Normal").bin(u16s(*normals))
                .key("TexCoord0").bin(u16s(*uvs))
                .key("TriangleList").bin(u16s(*tris))
                .key("PositionDomain").map(2)
                .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
                .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
                .endMap().endMap()
                .map(1).key("NoGeometry").raw('1'.code).endMap()
                .map(5)
                .key("Position").bin(u16s(*verts))
                .key("Normal").bin(u16s(*normals))
                .key("TexCoord0").bin(u16s(*uvs))
                .key("TriangleList").bin(u16s(*tris))
                .key("PositionDomain").map(2)
                .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
                .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
                .endMap().endMap()
                .endArr().bytes(),
        )
        val header = MeshB().map(1)
            .key("high_lod").map(2).key("offset").int(0).key("size").int(sparseBlock.size).endMap()
            .endMap().bytes()
        val sparseAsset = header + sparseBlock

        val (f, scope) = fetcher(asset = sparseAsset)
        try {
            val decoded = f.request(id)!!.await().getOrThrow()
            assertEquals("NoGeometry submeshes are skipped", 2, decoded.faces.size)
            assertEquals(listOf(1, 3), decoded.faces.map { it.faceIndex })
            assertEquals("peekFaceCount must return slot span (max faceIndex + 1)", 4, f.peekFaceCount(id))

            // Verify recordDecodedMesh handles empty, negative-index, and above-MAX_TES meshes.
            fun faceAt(index: Int) = MeshFace(
                faceIndex = index,
                positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
                normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                indices = intArrayOf(0, 1, 2),
            )
            val emptyId = UUID(0L, 100L)
            val negativeId = UUID(0L, 101L)
            val overflowId = UUID(0L, 102L)
            f.recordDecodedMeshForTest(emptyId, LlMesh.Decoded("high_lod", emptyList(), hasSkin = false))
            f.recordDecodedMeshForTest(negativeId, LlMesh.Decoded("high_lod", listOf(faceAt(-2), faceAt(-1)), hasSkin = false))
            f.recordDecodedMeshForTest(overflowId, LlMesh.Decoded("high_lod", listOf(faceAt(Int.MAX_VALUE)), hasSkin = false))

            assertEquals(0, f.peekFaceCount(emptyId))
            assertEquals(2, f.peekFaceCount(negativeId))
            assertEquals(MAX_TES, f.peekFaceCount(overflowId))
        } finally {
            scope.cancel()
        }
    }
}
