package app.linkpoint.macrobenchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the actual viewer login, named-region lookup, UDP circuit handoff and fresh
 * seed capabilities against the loopback workload. Unlike the rendering benchmark, this
 * intentionally fetches one destination texture and mesh directly after arrival; it
 * establishes transport readiness, not visibility, render performance or cache residency.
 */
@RunWith(AndroidJUnit4::class)
class BenchmarkNamedTeleportCircuitTest {
    @Test
    fun namedTeleportsRepeatAcrossRealViewerCircuitsAndSeedCapabilities() = runBlocking {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.TELEPORT_CHURN, textureDimension = 128).start().use { server ->
            val grid = Grid(key = "benchmark_teleport-churn", label = "Benchmark", loginUrl = server.loginUrl)
            val policy = EndpointPolicy.forGrid(
                allowsLocal = grid.isCustom && EndpointPolicy.isExplicitLocalUrl(grid.loginUrl),
                allowCleartextCaps = grid.allowCleartextCaps,
            )
            val http = UrlConnectionHttp(policy)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(http, scope, endpointPolicy = policy)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(grid, "Benchmark Resident", "fixture-only", deviceId = "benchmark-fixture", tosAccepted = true),
                    endpointPolicy = policy,
                )
                session.connect(login, grid)
                val _ = withTimeout(15_000) { session.region.first { it?.name == server.regions[0].name } }
                withTimeout(15_000) {
                    while (server.seedRequestCount < 1) delay(20)
                }

                // Cross all three distinct regions, return to the first, and revisit a
                // previously entered destination to exercise handoff deduplication too.
                for (index in listOf(1, 2, 0, 1)) {
                    val destination = server.regions[index]
                    val seedBefore = server.seedRequestCount
                    val teleportsBefore = server.completedTeleportCount
                    try {
                        session.teleport(destination.name, 128f, 128f, 25f)
                        val _ = withTimeout(15_000) {
                            session.region.first { it?.name == destination.name && it.handle == destination.regionHandle }
                        }
                        withTimeout(15_000) {
                            while (server.seedRequestCount <= seedBefore) delay(20)
                        }
                        assertEquals(200, http.get("${server.baseUrl}/tex?texture_id=${destination.primTextureIds.first()}").status)
                        assertEquals(200, http.get("${server.baseUrl}/mesh?mesh_id=${destination.staticMeshAssetIds.first()}").status)
                        assertTrue(
                            "Expected target region $index, fresh seed, movement and both regional assets",
                            server.waitForRegionTransition(index, seedBefore + 1, teleportsBefore + 1, timeoutMs = 2_000),
                        )
                    } catch (e: Throwable) {
                        throw AssertionError(
                            "Named handoff region $index failed: state=${session.state.value}, " +
                                "active=${server.activeRegion.index}, seed=${server.seedRequestCount}/${seedBefore + 1}, " +
                                "movement=${server.completedTeleportCount}/${teleportsBefore + 1}, " +
                                "texture=${server.textureFetchCountForRegion(index)}, mesh=${server.meshFetchCountForRegion(index)}",
                            e,
                        )
                    }
                }
                assertEquals(3, server.distinctTextureRegionsCount)
                assertEquals(3, server.distinctMeshRegionsCount)
                assertTrue(server.completedTeleportCount >= 4)
                val routes = server.teleportRouteDiagnostics()
                assertTrue(routes.getValue("mapNameExact") >= 4)
                assertTrue(routes.getValue("locationKnown") >= 4)
                assertEquals(0, routes.getValue("mapNameMiss"))
                assertEquals(0, routes.getValue("locationUnknownFallback"))
            } finally {
                try {
                    val _ = withTimeoutOrNull(3_000) { session.logout() }
                } finally {
                    scope.cancel()
                }
            }
        }
    }
}
