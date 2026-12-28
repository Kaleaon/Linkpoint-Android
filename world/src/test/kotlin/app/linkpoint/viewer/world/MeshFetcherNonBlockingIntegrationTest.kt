@file:OptIn(ExperimentalCoroutinesApi::class)

package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneDiagnostics
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.Deflater

/**
 * Behavioral tests verifying that HUD rendering/picking, world picking, and scene diagnostics
 * use non-blocking or cache-only [MeshFetcher] probes with normalized LOD keys.
 */
class MeshFetcherNonBlockingIntegrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class LlsdWriter {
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
        fun bytes() = out.toByteArray()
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

    private fun submesh(tris: IntArray): ByteArray {
        val verts = intArrayOf(0, 0, 0, 65535, 0, 0, 0, 65535, 0, 65535, 65535, 0)
        return LlsdWriter().arr(1).map(5)
            .key("Position").bin(u16s(*verts))
            .key("Normal").bin(u16s(32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535))
            .key("TexCoord0").bin(u16s(0, 0, 65535, 0, 0, 65535, 65535, 65535))
            .key("TriangleList").bin(u16s(*tris))
            .key("PositionDomain").map(2)
            .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
            .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
            .endMap().endMap().endArr().bytes()
    }

    private fun twoLodAsset(): ByteArray {
        val high = deflate(submesh(intArrayOf(0, 1, 2, 1, 3, 2)))
        val low = deflate(submesh(intArrayOf(0, 1, 2)))
        val header = LlsdWriter().map(2)
            .key("high_lod").map(2).key("offset").int(0).key("size").int(high.size).endMap()
            .key("lowest_lod").map(2).key("offset").int(high.size).key("size").int(low.size).endMap()
            .endMap().bytes()
        return header + high + low
    }

    private fun fakeHttp(asset: ByteArray): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = if (url.contains("mesh_id=")) {
            HttpResponse(200, asset)
        } else {
            HttpResponse(404, ByteArray(0))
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
    fun `SharedHudPassCoordinator requests selected LOD and probes non-blocking without synchronous decode`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val http = fakeHttp(twoLodAsset())
        val session = ViewerSession(http = http, scope = scope)
        val meshes = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" })
        val sculpts = SculptFetcher(http, scope, { null })
        val meshId = UUID(0x10L, 1L)
        val hudObj = SimObject(
            localId = 100L,
            pcode = PCode.PRIM,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        try {
            // Seed raw bytes via lowest_lod so downloads.peek(meshId) is populated while high_lod is undecoded.
            val _ = meshes.request(meshId, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertNull(meshes.peekCached(meshId, "high_lod"))

            val coordinator = SharedHudPassCoordinator(
                session = session,
                meshes = meshes,
                sculpts = sculpts,
                lodFactorProvider = { 1.0f },
                geometrySignature = { 0 },
            )

            // First call must return null immediately (non-blocking) rather than decoding synchronously.
            val firstFaces = coordinator.cpuFacesFor(hudObj)
            assertNull("HUD cpuFacesFor must not synchronously decode missing high_lod on caller thread", firstFaces)

            // Once background decode finishes, cpuFacesFor returns the decoded high_lod faces.
            val _ = meshes.request(meshId, preferredLod = "high_lod")!!.await().getOrThrow()
            val readyFaces = checkNotNull(coordinator.cpuFacesFor(hudObj))
            assertEquals(2, readyFaces.single().indices.size / 3)
            assertNotNull(meshes.peekCached(meshId, "high_lod"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SharedWorldPickingSupport uses non-blocking cpuFacesForPick and cache-only isRiggedMeshObject`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val http = fakeHttp(twoLodAsset())
        val scene = SceneStore()
        val pool = SharedRenderResourcePool()
        val meshes = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" })
        val sculpts = SculptFetcher(http, scope, { null })
        val meshId = UUID(0x20L, 2L)
        val avatar = SimObject(localId = 1L, pcode = PCode.AVATAR)
        val attach = SimObject(
            localId = 2L,
            parentId = 1L,
            pcode = PCode.PRIM,
            scale = Vec3(1f, 1f, 1f),
            attachmentPoint = 1, // Chest (non-HUD body attachment)
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        scene.putForTest(avatar)
        scene.putForTest(attach)
        try {
            // Seed raw bytes via lowest_lod only.
            val _ = meshes.request(meshId, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertNull(meshes.peekCached(meshId, "high_lod"))

            val support = SharedWorldPickingSupport(
                scene = scene,
                meshes = meshes,
                sculpts = sculpts,
                sharedPool = pool,
                lodFactorProvider = { 1.0f },
            )

            // isRiggedMeshObject must be cache-only and must not schedule a high_lod decode.
            assertFalse(support.isRiggedMeshObject(attach))
            advanceUntilIdle()
            assertNull(
                "isRiggedMeshObject must not start a background high_lod decode",
                meshes.peekCached(meshId, "high_lod"),
            )

            // cpuFacesForPick at close distance (high_lod) must return null immediately on miss,
            // then return faces once background decode completes.
            val firstFaces = support.cpuFacesForPick(attach, distance = 1f)
            assertNull("cpuFacesForPick must not synchronously decode on caller thread", firstFaces)
            val _ = meshes.request(meshId, preferredLod = "high_lod")!!.await().getOrThrow()
            val readyFaces = checkNotNull(support.cpuFacesForPick(attach, distance = 1f))
            assertEquals(2, readyFaces.single().indices.size / 3)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `SharedSceneDiagnostics reports MESH_PENDING without triggering decode work`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val http = fakeHttp(twoLodAsset())
        val session = ViewerSession(http = http, scope = scope)
        val meshes = MeshFetcher(http, scope, { "https://sim.test/GetMesh2" })
        val sculpts = SculptFetcher(http, scope, { null })
        val textures = TextureFetcher(http, scope, { null })
        val meshId = UUID(0x30L, 3L)
        val meshObj = SimObject(
            localId = 300L,
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(2f, 2f, 2f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        session.scene.putForTest(meshObj)
        try {
            // Seed raw bytes via lowest_lod so downloads has the bytes while high_lod is not decoded.
            val _ = meshes.request(meshId, preferredLod = "lowest_lod")!!.await().getOrThrow()
            assertNull(meshes.peekCached(meshId, "high_lod"))

            val snapshot = SharedSceneDiagnostics.buildSnapshot(
                session = session,
                drawn = emptyMap(),
                pose = CameraPose(
                    eye = Vec3(126f, 128f, 25f),
                    center = Vec3(128f, 128f, 25f),
                    up = Vec3(0f, 0f, 1f),
                ),
                fov = 60f,
                cameraModeLabel = "ThirdPerson",
                drawDist = 64f,
                culler = null,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                lodFactor = 1.0f,
                particlesCount = 0,
                lightsCount = 0,
                skyEnabled = false,
                cloudsActive = false,
                starsActive = false,
                terrainActive = false,
                waterActive = false,
                materialStatuses = emptyList(),
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                peekResidentTexture = { null },
                textureFetcher = textures,
                meshes = meshes,
                sculpts = sculpts,
                includeMeshIntegrityCheck = true,
                includeAllRegionObjects = true,
            )

            val diag = snapshot.objects.single { it.localId == 300L }
            assertEquals("MESH_PENDING", diag.renderState)
            advanceUntilIdle()
            assertNull(
                "SharedSceneDiagnostics must not start or run high_lod decodes",
                meshes.peekCached(meshId, "high_lod"),
            )
            assertTrue(meshes.peekCached(meshId, "lowest_lod") != null)
        } finally {
            scope.cancel()
        }
    }
}
