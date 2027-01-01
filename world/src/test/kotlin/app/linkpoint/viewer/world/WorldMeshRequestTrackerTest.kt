package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshRequestPriority
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater

class WorldMeshRequestTrackerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun computesContinuousPriorityForSelfAvatarOtherAvatarForegroundAndDistantMeshes() {
        val self = WorldMeshRequestTracker.priorityForAvatarOrAnimesh(
            isSelfAvatar = true,
            isAvatarAttachment = true,
            progressiveAvatarStreaming = true,
            distanceMeters = 2f,
            meshRadiusMeters = 1f,
        )
        val other = WorldMeshRequestTracker.priorityForAvatarOrAnimesh(
            isSelfAvatar = false,
            isAvatarAttachment = true,
            progressiveAvatarStreaming = true,
            distanceMeters = 12f,
            meshRadiusMeters = 1.5f,
        )
        val fgLarge = WorldMeshRequestTracker.priorityForWorldMesh(distanceMeters = 10f, meshRadiusMeters = 6f)
        val fgSmall = WorldMeshRequestTracker.priorityForWorldMesh(distanceMeters = 10f, meshRadiusMeters = 1f)
        val distant = WorldMeshRequestTracker.priorityForWorldMesh(distanceMeters = 96f, meshRadiusMeters = 4f)

        assertEquals(MeshRequestPriority.Tier.SELF_AVATAR, self.tier)
        assertEquals(MeshRequestPriority.Tier.OTHER_AVATAR_OR_HUD, other.tier)
        assertEquals(MeshRequestPriority.Tier.WORLD_FOREGROUND, fgLarge.tier)
        assertEquals(MeshRequestPriority.Tier.WORLD_DISTANT, distant.tier)
        assertTrue(self < other)
        assertTrue(other < fgLarge)
        assertTrue(fgLarge < fgSmall)
        assertTrue(fgSmall < distant)
    }

    @Test
    fun telephotoFovBoostsMeshRequestPriorityAndPromotesForegroundTier() {
        val baseDistant = WorldMeshRequestTracker.priorityForWorldMesh(
            distanceMeters = 96f,
            meshRadiusMeters = 2f,
            fovDegrees = 60f,
        )
        val zoomedDistant = WorldMeshRequestTracker.priorityForWorldMesh(
            distanceMeters = 96f,
            meshRadiusMeters = 2f,
            fovDegrees = 18f,
        )
        assertEquals(MeshRequestPriority.Tier.WORLD_DISTANT, baseDistant.tier)
        assertEquals(MeshRequestPriority.Tier.WORLD_FOREGROUND, zoomedDistant.tier)
        assertTrue(zoomedDistant.screenRadiusScore > baseDistant.screenRadiusScore)
        assertTrue(zoomedDistant < baseDistant)
    }

    @Test
    fun respectsFovZoomPolicyCapAndDisablesForegroundBoostUnderHardLoadShedding() {
        val cappedWorld = WorldMeshRequestTracker.priorityForWorldMesh(
            distanceMeters = 96f,
            meshRadiusMeters = 2f,
            fovDegrees = 15f,
            maxFovZoomMultiplier = 1.0f,
            allowForegroundPriorityBoost = false,
        )
        assertEquals(MeshRequestPriority.Tier.WORLD_DISTANT, cappedWorld.tier)
        assertEquals(1.0f, cappedWorld.fovZoomMultiplier, 0f)

        val constrainedWorld = WorldMeshRequestTracker.priorityForWorldMesh(
            distanceMeters = 64f,
            meshRadiusMeters = 2f,
            foregroundDistanceMeters = 48f,
            fovDegrees = 15f,
            maxFovZoomMultiplier = 1.5f,
            allowForegroundPriorityBoost = true,
        )
        val constrainedBeyondCap = WorldMeshRequestTracker.priorityForWorldMesh(
            distanceMeters = 80f,
            meshRadiusMeters = 2f,
            foregroundDistanceMeters = 48f,
            fovDegrees = 15f,
            maxFovZoomMultiplier = 1.5f,
            allowForegroundPriorityBoost = true,
        )
        assertEquals(MeshRequestPriority.Tier.WORLD_FOREGROUND, constrainedWorld.tier)
        assertEquals(1.5f, constrainedWorld.fovZoomMultiplier, 0f)
        assertEquals(MeshRequestPriority.Tier.WORLD_DISTANT, constrainedBeyondCap.tier)

        val cappedAnimesh = WorldMeshRequestTracker.priorityForAvatarOrAnimesh(
            isSelfAvatar = false,
            isAvatarAttachment = false,
            progressiveAvatarStreaming = true,
            distanceMeters = 96f,
            meshRadiusMeters = 2f,
            fovDegrees = 15f,
            maxFovZoomMultiplier = 1.0f,
            allowForegroundPriorityBoost = false,
        )
        assertEquals(MeshRequestPriority.Tier.WORLD_DISTANT, cappedAnimesh.tier)
        assertEquals(1.0f, cappedAnimesh.fovZoomMultiplier, 0f)
    }

    @Test
    fun cancelsSupersededLodAndCulledObjectsWithoutCancellingSharedVisibleInstance() = runBlocking {
        val meshBytes = sampleMeshBytes()
        val blockerNormal = UUID.randomUUID()
        val blockerHigh = UUID.randomUUID()
        val lodSwitchAsset = UUID.randomUUID()
        val culledAsset = UUID.randomUUID()
        val sharedAsset = UUID.randomUUID()

        val blockersEntered = CountDownLatch(2)
        val releaseBlockers = CompletableDeferred<Unit>()
        val httpRequested = CopyOnWriteArrayList<UUID>()
        val idMap = mapOf(
            blockerNormal.toString() to blockerNormal,
            blockerHigh.toString() to blockerHigh,
            lodSwitchAsset.toString() to lodSwitchAsset,
            culledAsset.toString() to culledAsset,
            sharedAsset.toString() to sharedAsset,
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

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val meshes = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap" },
                maxConcurrent = 1,
                maxPriorityConcurrent = 1,
                maxDecodeConcurrent = 1,
                maxPriorityDecodeConcurrent = 1,
            )
            val tracker = WorldMeshRequestTracker()

            val b1 = meshes.request(blockerNormal, priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT)!!
            val b2 = meshes.request(blockerHigh, priority = MeshRequestPriority.SELF_AVATAR_DEFAULT)!!
            assertTrue(blockersEntered.await(5, TimeUnit.SECONDS))

            // Frame 1: object 1 requests lowest_lod, object 2 requests culledAsset, objects 3 & 4 share sharedAsset.
            tracker.beginSync()
            tracker.recordRequested(1L, lodSwitchAsset, "lowest_lod", meshes)
            val oldLodDeferred = meshes.request(
                lodSwitchAsset,
                preferredLod = "lowest_lod",
                priority = WorldMeshRequestTracker.priorityForWorldMesh(80f, 1f),
                ownerId = 1L,
            )!!
            tracker.recordRequested(2L, culledAsset, "high_lod", meshes)
            val culledDeferred = meshes.request(
                culledAsset,
                preferredLod = "high_lod",
                priority = WorldMeshRequestTracker.priorityForWorldMesh(90f, 1f),
                ownerId = 2L,
            )!!
            tracker.recordRequested(3L, sharedAsset, "high_lod", meshes)
            val sharedDeferred = meshes.request(
                sharedAsset,
                preferredLod = "high_lod",
                priority = WorldMeshRequestTracker.priorityForWorldMesh(30f, 2f),
                ownerId = 3L,
            )!!
            tracker.recordRequested(4L, sharedAsset, "high_lod", meshes)
            val _ = meshes.request(
                sharedAsset,
                preferredLod = "high_lod",
                priority = WorldMeshRequestTracker.priorityForWorldMesh(25f, 2f),
                ownerId = 4L,
            )!!
            tracker.cancelUnseen(meshes)

            // Frame 2: object 1 switches to high_lod, object 2 and object 3 are culled, object 4 stays visible.
            tracker.beginSync()
            tracker.markVisible(1L, lodSwitchAsset, "high_lod", meshes)
            tracker.recordRequested(1L, lodSwitchAsset, "high_lod", meshes)
            val newLodDeferred = meshes.request(
                lodSwitchAsset,
                preferredLod = "high_lod",
                priority = WorldMeshRequestTracker.priorityForWorldMesh(8f, 2f),
                ownerId = 1L,
            )!!
            tracker.markVisible(4L, sharedAsset, "high_lod", meshes)
            tracker.cancelUnseen(meshes)

            assertTrue("Superseded lowest_lod request must be cancelled", oldLodDeferred.isCancelled)
            assertTrue("Culled object request must be cancelled", culledDeferred.isCancelled)
            assertFalse("Shared mesh must remain active while object 4 is visible", sharedDeferred.isCancelled)

            releaseBlockers.complete(Unit)
            withTimeout(5_000) {
                assertTrue(b1.await().isSuccess)
                assertTrue(b2.await().isSuccess)
                assertTrue(newLodDeferred.await().isSuccess)
                assertTrue(sharedDeferred.await().isSuccess)
            }

            assertFalse("Culled mesh must never consume an HTTP request", culledAsset in httpRequested)
            assertTrue("Upgraded LOD mesh must complete", lodSwitchAsset in httpRequested)
            assertTrue("Shared mesh must complete for visible object 4", sharedAsset in httpRequested)
        } finally {
            scope.cancel()
        }
    }
}
