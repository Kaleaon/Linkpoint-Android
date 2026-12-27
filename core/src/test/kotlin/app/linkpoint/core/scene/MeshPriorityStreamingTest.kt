package app.linkpoint.core.scene

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater

class MeshPriorityStreamingTest {
    private class LlsdBinBuilder {
        private val out = ByteArrayOutputStream()
        fun raw(vararg b: Int) = apply { b.forEach { out.write(it) } }
        fun i32(v: Int) = apply { out.write(ByteBuffer.allocate(4).putInt(v).array()) }
        fun key(k: String) = apply {
            raw('k'.code).i32(k.length)
            out.write(k.toByteArray())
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
        fun bytes(): ByteArray = out.toByteArray()
    }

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

    private fun submeshBytes(tris: IntArray): ByteArray {
        val verts = intArrayOf(0, 0, 0, 65535, 0, 0, 0, 65535, 0, 65535, 65535, 0)
        return LlsdBinBuilder().arr(1).map(5)
            .key("Position").bin(u16s(*verts))
            .key("Normal").bin(u16s(32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535))
            .key("TexCoord0").bin(u16s(0, 0, 65535, 0, 0, 65535, 65535, 65535))
            .key("TriangleList").bin(u16s(*tris))
            .key("PositionDomain").map(2)
            .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
            .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
            .endMap().endMap().endArr().bytes()
    }

    private fun sampleMeshBytes(): ByteArray {
        val high = deflate(submeshBytes(intArrayOf(0, 1, 2, 1, 3, 2)))
        val low = deflate(submeshBytes(intArrayOf(0, 1, 2)))
        val header = LlsdBinBuilder().map(2)
            .key("high_lod").map(2).key("offset").int(0).key("size").int(high.size).endMap()
            .key("lowest_lod").map(2).key("offset").int(high.size).key("size").int(low.size).endMap()
            .endMap().bytes()
        return header + high + low
    }

    private class StubHttp(
        private val onGet: suspend (url: String) -> HttpResponse,
    ) : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = onGet(url)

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
    fun meshRequestPriorityRanksTiersScreenRadiusAndDistance() {
        val self = MeshRequestPriority(MeshRequestPriority.Tier.SELF_AVATAR, distanceMeters = 5f, meshRadiusMeters = 0.5f)
        val otherAvatar = MeshRequestPriority(MeshRequestPriority.Tier.OTHER_AVATAR_OR_HUD, distanceMeters = 3f, meshRadiusMeters = 1f)
        val largeNear = MeshRequestPriority(MeshRequestPriority.Tier.WORLD_FOREGROUND, distanceMeters = 10f, meshRadiusMeters = 4f)
        val smallNear = MeshRequestPriority(MeshRequestPriority.Tier.WORLD_FOREGROUND, distanceMeters = 10f, meshRadiusMeters = 1f)
        val distant = MeshRequestPriority(MeshRequestPriority.Tier.WORLD_DISTANT, distanceMeters = 90f, meshRadiusMeters = 2f)

        val sorted = listOf(distant, smallNear, otherAvatar, largeNear, self).sorted()
        assertEquals(listOf(self, otherAvatar, largeNear, smallNear, distant), sorted)
        assertEquals(0.4f, largeNear.screenRadiusScore, 1e-5f)
        assertEquals(0.1f, smallNear.screenRadiusScore, 1e-5f)
    }

    @Test
    fun selfAvatarAndForegroundRequestsAcquireHttpAheadOfQueuedDistantMeshes() = runBlocking {
        val meshBytes = sampleMeshBytes()
        val blockerNormal = UUID.randomUUID()
        val blockerHigh = UUID.randomUUID()
        val distantId = UUID.randomUUID()
        val foregroundSmallId = UUID.randomUUID()
        val foregroundLargeId = UUID.randomUUID()
        val selfAvatarId = UUID.randomUUID()

        val blockersEntered = CountDownLatch(2)
        val releaseHighBlocker = CompletableDeferred<Unit>()
        val releaseNormalBlocker = CompletableDeferred<Unit>()
        val selfAvatarStarted = CountDownLatch(1)
        val httpStartOrder = CopyOnWriteArrayList<UUID>()

        val idMap = mapOf(
            blockerNormal.toString() to blockerNormal,
            blockerHigh.toString() to blockerHigh,
            distantId.toString() to distantId,
            foregroundSmallId.toString() to foregroundSmallId,
            foregroundLargeId.toString() to foregroundLargeId,
            selfAvatarId.toString() to selfAvatarId,
        )

        val http = StubHttp { url ->
            val id = idMap.entries.first { it.key in url }.value
            when (id) {
                blockerHigh -> {
                    blockersEntered.countDown()
                    releaseHighBlocker.await()
                }

                blockerNormal -> {
                    blockersEntered.countDown()
                    releaseNormalBlocker.await()
                }

                else -> {
                    httpStartOrder += id
                    if (id == selfAvatarId) selfAvatarStarted.countDown()
                }
            }
            HttpResponse(200, meshBytes)
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // 1 normal + 1 reserved high-priority HTTP permit = 2 total permits.
            val fetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap" },
                maxConcurrent = 1,
                maxPriorityConcurrent = 1,
                maxDecodeConcurrent = 1,
                maxPriorityDecodeConcurrent = 1,
            )

            // Occupy both HTTP permits.
            val b1 = fetcher.request(blockerNormal, priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT)!!
            val b2 = fetcher.request(blockerHigh, priority = MeshRequestPriority.SELF_AVATAR_DEFAULT)!!
            assertTrue("Both blocker downloads must enter http.get", blockersEntered.await(5, TimeUnit.SECONDS))

            // Queue distant first, then small foreground, then large foreground, then self avatar.
            val jDistant = fetcher.request(
                distantId,
                priority = MeshRequestPriority(MeshRequestPriority.Tier.WORLD_DISTANT, distanceMeters = 100f, meshRadiusMeters = 1f),
            )!!
            val jFgSmall = fetcher.request(
                foregroundSmallId,
                priority = MeshRequestPriority(MeshRequestPriority.Tier.WORLD_FOREGROUND, distanceMeters = 20f, meshRadiusMeters = 0.5f),
            )!!
            val jFgLarge = fetcher.request(
                foregroundLargeId,
                priority = MeshRequestPriority(MeshRequestPriority.Tier.WORLD_FOREGROUND, distanceMeters = 10f, meshRadiusMeters = 5f),
            )!!
            val jSelf = fetcher.request(
                selfAvatarId,
                priority = MeshRequestPriority(MeshRequestPriority.Tier.SELF_AVATAR, distanceMeters = 1f, meshRadiusMeters = 1f),
            )!!

            // Give coroutines time to enqueue into downloadGate.
            delay(100)
            // Release high-priority blocker first -> only selfAvatar can claim the reserved permit.
            releaseHighBlocker.complete(Unit)
            assertTrue("Self avatar must start first on freed permit", selfAvatarStarted.await(5, TimeUnit.SECONDS))
            releaseNormalBlocker.complete(Unit)

            withTimeout(5_000) {
                assertTrue(b1.await().isSuccess)
                assertTrue(b2.await().isSuccess)
                assertTrue(jSelf.await().isSuccess)
                assertTrue(jFgLarge.await().isSuccess)
                assertTrue(jFgSmall.await().isSuccess)
                assertTrue(jDistant.await().isSuccess)
            }

            assertEquals(
                "Self avatar must start before distant mesh (order=$httpStartOrder)",
                selfAvatarId,
                httpStartOrder.first(),
            )
            assertTrue(
                "Large foreground mesh must start ahead of distant mesh (order=$httpStartOrder)",
                httpStartOrder.indexOf(foregroundLargeId) < httpStartOrder.indexOf(distantId),
            )
            assertTrue(
                "Large foreground mesh must start ahead of small foreground mesh (order=$httpStartOrder)",
                httpStartOrder.indexOf(foregroundLargeId) < httpStartOrder.indexOf(foregroundSmallId),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun coalescedRequestPromotesQueuedHttpWaitToken() = runBlocking {
        val meshBytes = sampleMeshBytes()
        val blockerNormal = UUID.randomUUID()
        val blockerHigh = UUID.randomUUID()
        val promotedId = UUID.randomUUID()
        val unpromotedId = UUID.randomUUID()

        val blockersEntered = CountDownLatch(2)
        val releaseHighBlocker = CompletableDeferred<Unit>()
        val releaseNormalBlocker = CompletableDeferred<Unit>()
        val promotedStarted = CountDownLatch(1)
        val httpStartOrder = CopyOnWriteArrayList<UUID>()
        val idMap = mapOf(
            blockerNormal.toString() to blockerNormal,
            blockerHigh.toString() to blockerHigh,
            promotedId.toString() to promotedId,
            unpromotedId.toString() to unpromotedId,
        )

        val http = StubHttp { url ->
            val id = idMap.entries.first { it.key in url }.value
            when (id) {
                blockerHigh -> {
                    blockersEntered.countDown()
                    releaseHighBlocker.await()
                }

                blockerNormal -> {
                    blockersEntered.countDown()
                    releaseNormalBlocker.await()
                }

                else -> {
                    httpStartOrder += id
                    if (id == promotedId) promotedStarted.countDown()
                }
            }
            HttpResponse(200, meshBytes)
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap" },
                maxConcurrent = 1,
                maxPriorityConcurrent = 1,
                maxDecodeConcurrent = 1,
                maxPriorityDecodeConcurrent = 1,
            )

            val b1 = fetcher.request(blockerNormal, priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT)!!
            val b2 = fetcher.request(blockerHigh, priority = MeshRequestPriority.SELF_AVATAR_DEFAULT)!!
            assertTrue(blockersEntered.await(5, TimeUnit.SECONDS))

            // Enqueue unpromoted at foreground priority, then promoted at distant priority.
            val jUnpromoted = fetcher.request(
                unpromotedId,
                priority = MeshRequestPriority(MeshRequestPriority.Tier.WORLD_FOREGROUND, distanceMeters = 15f, meshRadiusMeters = 2f),
            )!!
            val jPromotedFirst = fetcher.request(
                promotedId,
                priority = MeshRequestPriority(MeshRequestPriority.Tier.WORLD_DISTANT, distanceMeters = 120f, meshRadiusMeters = 1f),
            )!!
            delay(100)

            // Coalesce onto promotedId with SELF_AVATAR priority -> must jump ahead of unpromotedId!
            val jPromotedSecond = fetcher.request(
                promotedId,
                priority = MeshRequestPriority.SELF_AVATAR_DEFAULT,
            )!!
            assertTrue("Coalesced request must return same Deferred", jPromotedFirst === jPromotedSecond)

            releaseHighBlocker.complete(Unit)
            assertTrue("Promoted mesh must wake first on freed permit", promotedStarted.await(5, TimeUnit.SECONDS))
            releaseNormalBlocker.complete(Unit)
            withTimeout(5_000) {
                assertTrue(b1.await().isSuccess)
                assertTrue(b2.await().isSuccess)
                assertTrue(jPromotedSecond.await().isSuccess)
                assertTrue(jUnpromoted.await().isSuccess)
            }

            assertEquals(listOf(promotedId, unpromotedId), httpStartOrder)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancelQueuedRemovesUnstartedWaiterWithoutFailingSharedLiveCaller() = runBlocking {
        val meshBytes = sampleMeshBytes()
        val blockerNormal = UUID.randomUUID()
        val blockerHigh = UUID.randomUUID()
        val soloCancelledId = UUID.randomUUID()
        val sharedId = UUID.randomUUID()

        val blockersEntered = CountDownLatch(2)
        val releaseBlockers = CompletableDeferred<Unit>()
        val httpRequested = CopyOnWriteArrayList<UUID>()
        val idMap = mapOf(
            blockerNormal.toString() to blockerNormal,
            blockerHigh.toString() to blockerHigh,
            soloCancelledId.toString() to soloCancelledId,
            sharedId.toString() to sharedId,
        )

        val http = StubHttp { url ->
            val id = idMap.entries.first { it.key in url }.value
            httpRequested += id
            if (id == blockerNormal || id == blockerHigh) {
                blockersEntered.countDown()
                releaseBlockers.await()
            }
            HttpResponse(200, meshBytes)
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap" },
                maxConcurrent = 1,
                maxPriorityConcurrent = 1,
                maxDecodeConcurrent = 1,
                maxPriorityDecodeConcurrent = 1,
            )

            val b1 = fetcher.request(blockerNormal, priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT)!!
            val b2 = fetcher.request(blockerHigh, priority = MeshRequestPriority.SELF_AVATAR_DEFAULT)!!
            assertTrue(blockersEntered.await(5, TimeUnit.SECONDS))

            // Solo queued request owned by localId=101 -> cancelling owner 101 must cancel before HTTP.
            val soloDeferred = fetcher.request(
                soloCancelledId,
                preferredLod = "high_lod",
                priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT,
                ownerId = 101L,
            )!!
            // Shared queued request owned by localId=201 and localId=202 -> cancelling 201 must NOT cancel 202!
            val sharedDeferred = fetcher.request(
                sharedId,
                preferredLod = "high_lod",
                priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT,
                ownerId = 201L,
            )!!
            val sharedSecond = fetcher.request(
                sharedId,
                preferredLod = "high_lod",
                priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT,
                ownerId = 202L,
            )!!
            assertTrue(sharedDeferred === sharedSecond)

            delay(100)

            assertTrue(
                "Solo queued request must cancel cleanly",
                fetcher.cancelQueued(soloCancelledId, preferredLod = "high_lod", ownerId = 101L),
            )
            assertTrue("Cancelled solo deferred must be cancelled", soloDeferred.isCancelled)

            assertFalse(
                "Cancelling one owner of a shared queued mesh must not cancel the job",
                fetcher.cancelQueued(sharedId, preferredLod = "high_lod", ownerId = 201L),
            )
            assertFalse("Shared deferred must remain active for owner 202", sharedDeferred.isCancelled)

            releaseBlockers.complete(Unit)
            withTimeout(5_000) {
                assertTrue(b1.await().isSuccess)
                assertTrue(b2.await().isSuccess)
                assertTrue(sharedDeferred.await().isSuccess)
            }

            assertFalse(
                "Cancelled solo queued mesh must never consume an HTTP request",
                soloCancelledId in httpRequested,
            )
            assertTrue("Shared mesh must complete HTTP fetch for remaining owner", sharedId in httpRequested)
        } finally {
            scope.cancel()
        }
    }
}
