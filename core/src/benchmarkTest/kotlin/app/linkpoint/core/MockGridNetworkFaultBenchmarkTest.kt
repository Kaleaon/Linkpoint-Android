package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.mock.MockNetworkFaultProfile
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM benchmark exercising [MockGrid] HTTP asset and capability streaming (`GetTexture`,
 * `GetMesh2`, `FetchInventoryDescendents2`, `ViewerAsset`) under seeded
 * [MockNetworkFaultProfile.wifi], [MockNetworkFaultProfile.lte], and
 * [MockNetworkFaultProfile.congested5G] mobile network profiles.
 */
class MockGridNetworkFaultBenchmarkTest {

    private suspend fun measureProfile(
        profile: MockNetworkFaultProfile,
        metric: String,
        warmup: Int = 1,
        samples: Int = 5,
    ) {
        val sampleNs = LongArray(samples)
        MockGrid(networkFaultProfile = profile).start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val baseUrl = grid.loginUrl.substringBefore("/login")
            val caps = Caps.fetchWithFeatures(
                http = http,
                seedUrl = "$baseUrl/seed",
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ).caps

            val texUrl = "${requireNotNull(caps["GetTexture"])}?texture_id=${MockGrid.TEX_CHECKER}"
            val meshUrl = "${requireNotNull(caps["GetMesh2"])}?mesh_id=${MockGrid.MESH_PYRAMID}"
            val invUrl = requireNotNull(caps["FetchInventoryDescendents2"])
            val assetUrl = "${requireNotNull(caps["ViewerAsset"])}?sound_id=${MockGrid.SOUND_TONE}"

            val invReqBytes = Llsd.toXml(
                mapOf(
                    "folders" to listOf(
                        mapOf(
                            "folder_id" to MockGrid.INV_TEXTURES,
                            "owner_id" to grid.agent,
                            "fetch_folders" to true,
                            "fetch_items" to true,
                            "sort_order" to 0,
                        ),
                    ),
                ),
            ).toByteArray(Charsets.UTF_8)

            suspend fun runAssetAndCapBundle(): Int {
                val texResp = http.get(texUrl)
                assertEquals(200, texResp.status)
                assertTrue(texResp.body.isNotEmpty())

                val meshResp = http.get(meshUrl)
                assertEquals(200, meshResp.status)
                assertTrue(meshResp.body.isNotEmpty())

                val invResp = http.post(invUrl, invReqBytes, "application/llsd+xml")
                assertEquals(200, invResp.status)
                assertTrue(invResp.body.isNotEmpty())

                val assetResp = http.get(assetUrl)
                assertEquals(200, assetResp.status)
                assertTrue(assetResp.body.isNotEmpty())

                return texResp.body.size + meshResp.body.size + invResp.body.size + assetResp.body.size
            }

            repeat(warmup) {
                val _ = runAssetAndCapBundle()
            }

            var totalBytes = 0
            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                totalBytes += runAssetAndCapBundle()
                sampleNs[s] = System.nanoTime() - t0
            }

            assertTrue("Expected positive downloaded bytes for ${profile.name}", totalBytes > 0)
            assertTrue(
                "Expected throttledHttpBytesTotal > 0 for ${profile.name}",
                grid.throttledHttpBytesTotal.get() > 0L,
            )
        }

        BenchmarkReporter.recordNanos(
            suite = "MockGridNetworkFaultBenchmarkTest",
            metric = metric,
            samplesNanos = sampleNs,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkMockGridMobileNetworkFaultProfiles() = runBlocking {
        measureProfile(
            profile = MockNetworkFaultProfile.wifi(seed = MockNetworkFaultProfile.DEFAULT_WIFI_SEED),
            metric = "mockgrid_wifi_asset_cap_bundle",
        )
        measureProfile(
            profile = MockNetworkFaultProfile.lte(seed = MockNetworkFaultProfile.DEFAULT_LTE_SEED),
            metric = "mockgrid_lte_asset_cap_bundle",
        )
        measureProfile(
            profile = MockNetworkFaultProfile.congested5G(seed = MockNetworkFaultProfile.DEFAULT_CONGESTED_5G_SEED),
            metric = "mockgrid_congested5g_asset_cap_bundle",
        )
    }
}
