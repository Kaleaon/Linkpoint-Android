package app.linkpoint.core

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.LlMesh
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MockGridMultiRegionTeleportTest {

    @Test
    fun multiRegionMockGridCompletesTenConsecutiveTeleportsWithDistinctAssets() = runBlocking {
        val regionCount = 12
        MockGrid(regionCount = regionCount).start().use { grid ->
            assertEquals(regionCount, grid.regions.size)

            // Every simulated region must advertise unique texture and mesh identifiers.
            val allTextureIds = grid.regions.flatMap { it.allTextureIds }
            val allMeshIds = grid.regions.flatMap { it.meshAssetIds }
            assertEquals("Expected unique texture IDs across all regions", allTextureIds.size, allTextureIds.toSet().size)
            assertEquals("Expected unique mesh IDs across all regions", allMeshIds.size, allMeshIds.toSet().size)

            val http = UrlConnectionHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
            val session = createTestViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                val loginResult = LoginClient.login(
                    http,
                    LoginRequest(
                        Grid("mock_multi", "Mock Multi", grid.loginUrl),
                        "Mock Resident",
                        "secret",
                        deviceId = "multi-region-tp-test",
                    ),
                )
                session.connect(loginResult)

                val initialRegion = session.region.awaitStateValue(
                    timeoutMs = 10_000L,
                    what = "initial Mock Isle region",
                ) { it?.takeIf { r -> r.name == "Mock Isle" } }
                assertEquals(grid.regions[0].regionHandle, initialRegion.handle)

                val visitedTextureIds = LinkedHashSet<String>()
                val visitedMeshIds = LinkedHashSet<String>()

                for (targetIndex in 1..10) {
                    val target = grid.regions[targetIndex]
                    session.teleport(target.name)

                    val arrived = session.region.awaitStateValue(
                        timeoutMs = 10_000L,
                        what = "arrival at ${target.name}",
                    ) { it?.takeIf { r -> r.name == target.name && r.handle == target.regionHandle } }
                    assertEquals(target.name, arrived.name)
                    assertEquals(target.regionHandle, arrived.handle)

                    // Wait for region objects to populate and confirm distinct texture/mesh endpoints serve valid payloads.
                    val _ = session.scene.awaitSceneValue(
                        timeoutMs = 10_000L,
                        what = "scene objects in ${target.name}",
                    ) { store -> if (store.get(100L) != null) true else null }

                    val texCap = session.capabilities.awaitStateValue(
                        timeoutMs = 5_000L,
                        what = "GetTexture capability in ${target.name}",
                    ) { it["GetTexture"] }
                    val meshCap = session.capabilities.awaitStateValue(
                        timeoutMs = 5_000L,
                        what = "GetMesh2 capability in ${target.name}",
                    ) { it["GetMesh2"] }

                    val texId = target.extraTextureIds.first()
                    val texResp = http.get("$texCap?texture_id=$texId")
                    assertEquals("Expected HTTP 200 for texture $texId in ${target.name}", 200, texResp.status)
                    val decodedTex = J2kDecoder.decode(texResp.body)
                    assertTrue("Expected positive decoded dimensions", decodedTex.width > 0 && decodedTex.height > 0)
                    assertTrue("Texture ID $texId must be unique across regions", visitedTextureIds.add(texId.toString()))

                    val meshId = target.meshAssetIds.first()
                    val meshResp = http.get("$meshCap?mesh_id=$meshId")
                    assertEquals("Expected HTTP 200 for mesh $meshId in ${target.name}", 200, meshResp.status)
                    val decodedMesh = LlMesh.decode(meshResp.body)
                    assertTrue("Expected non-empty decoded mesh faces", decodedMesh.faces.isNotEmpty())
                    assertTrue("Mesh ID $meshId must be unique across regions", visitedMeshIds.add(meshId.toString()))
                }

                assertEquals(10, grid.teleportsCompleted.get())
                assertEquals(10, visitedTextureIds.size)
                assertEquals(10, visitedMeshIds.size)
            } finally {
                val _ = runCatching { session.logout() }
                scope.cancel()
            }
        }
    }
}
