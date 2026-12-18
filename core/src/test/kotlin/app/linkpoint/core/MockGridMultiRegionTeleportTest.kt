package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.mock.MockMultiRegionCatalog
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies deterministic multi-region teleports against [MockGrid] and [MockMultiRegionCatalog],
 * ensuring every region serves distinct texture and mesh asset IDs while preserving region 0
 * backwards compatibility.
 */
class MockGridMultiRegionTeleportTest {

    @Test
    fun catalogAssignsDistinctTextureAndMeshAssetIdsPerRegionAndPreservesLegacyRegionZero() {
        val catalog = MockMultiRegionCatalog(regionCount = 12)
        assertEquals(12, catalog.regions.size)
        val region0 = catalog.regionAt(0)
        assertEquals("Mock Isle", region0.name)
        assertEquals(MockGrid.TEX_CHECKER, region0.checkerTextureId)
        assertEquals(MockGrid.TEX_PLASMA, region0.plasmaTextureId)
        assertEquals(MockGrid.TEX_SCULPT, region0.sculptTextureId)
        assertEquals(MockGrid.MESH_PYRAMID, region0.meshAssetId)

        val seenHandles = HashSet<Long>()
        val seenMeshes = HashSet<java.util.UUID>()
        val seenTextures = HashSet<java.util.UUID>()
        for (region in catalog.regions) {
            assertTrue("Duplicate handle for ${region.name}", seenHandles.add(region.regionHandle))
            assertTrue("Duplicate mesh asset ID for ${region.name}", seenMeshes.add(region.meshAssetId))
            assertTrue("Mesh asset must be recognized by catalog", catalog.isMeshAsset(region.meshAssetId))
            for (texId in region.allTextureIds) {
                assertTrue("Duplicate texture asset ID $texId for ${region.name}", seenTextures.add(texId))
                assertNotNull("Missing fixture mapping for $texId", catalog.textureFixtureFor(texId))
            }
        }
    }

    @Test
    fun viewerSessionTeleportsAcrossMultipleMockRegionsAndReceivesDistinctAssets() = runBlocking<Unit> {
        MockGrid(regionCount = 6).start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "multi-tp-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val initialRegion = session.region.awaitStateValue(what = "initial Mock Isle region") { region ->
                    region?.takeIf { it.name == "Mock Isle" }
                }
                assertEquals(grid.regionCatalog.regionAt(0).regionHandle, initialRegion.handle)

                val observedHandles = mutableListOf(initialRegion.handle)
                val observedMeshIds = mutableSetOf<java.util.UUID>()
                val observedTextureIds = mutableSetOf<java.util.UUID>()

                val targets = (1..3).map { grid.regionCatalog.regionAt(it) }
                for (target in targets) {
                    session.teleport(target.name)
                    val arrived = session.region.awaitStateValue(
                        what = "arrived at ${target.name}",
                        timeoutMs = 15_000L,
                    ) { region ->
                        region?.takeIf { it.name == target.name && it.handle == target.regionHandle }
                    }
                    assertNotEquals(observedHandles.last(), arrived.handle)
                    observedHandles += arrived.handle

                    val arrivedMeshObj = session.scene.awaitSceneValue(
                        what = "region mesh object for ${target.name}",
                        timeoutMs = 10_000L,
                    ) { scene ->
                        scene.snapshot().firstOrNull { obj -> obj.sculpt?.assetId == target.meshAssetId }
                    }
                    assertEquals(target.meshAssetId, arrivedMeshObj.sculpt?.assetId)
                    observedMeshIds += target.meshAssetId

                    val arrivedTexObj = session.scene.awaitSceneValue(
                        what = "region textured prim for ${target.name}",
                        timeoutMs = 10_000L,
                    ) { scene ->
                        scene.snapshot().firstOrNull { obj -> obj.textures?.default?.textureId == target.checkerTextureId }
                    }
                    assertEquals(target.checkerTextureId, arrivedTexObj.textures?.default?.textureId)
                    observedTextureIds += target.checkerTextureId

                    // Verify HTTP /tex and /mesh endpoints serve the region-specific UUIDs.
                    val caps = session.capabilities.awaitStateValue(what = "caps for ${target.name}") { c ->
                        c.takeIf { it["GetTexture"] != null && it["GetMesh2"] != null }
                    }
                    val texResp = http.get("${caps["GetTexture"]}?texture_id=${target.checkerTextureId}")
                    assertEquals(200, texResp.status)
                    assertTrue("Expected non-empty J2K payload", texResp.body.isNotEmpty())

                    val meshResp = http.get("${caps["GetMesh2"]}?mesh_id=${target.meshAssetId}")
                    assertEquals(200, meshResp.status)
                    assertTrue("Expected non-empty LLMesh payload", meshResp.body.isNotEmpty())
                }

                assertEquals(targets.map { it.name }, grid.teleportHistory.toList())
                assertEquals(3, observedMeshIds.size)
                assertEquals(3, observedTextureIds.size)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}
