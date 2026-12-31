package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.benchmark.CanonicalLoopbackCodec
import app.linkpoint.core.fastTestViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ObjectBackupExportDialogLegacyMaterialCacheRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RenderMaterialsSpyHttp(
        private val delegate: Http,
        private val renderMaterialsCapUrl: String,
        private val materialMaps: Map<UUID, Map<String, Any>>,
    ) : Http {
        val renderMaterialsPosts = AtomicInteger(0)

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = delegate.get(url, headers, timeoutMs, maxResponseBytes)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            if (url == renderMaterialsCapUrl) {
                val _ = renderMaterialsPosts.incrementAndGet()
                val xml = CanonicalLoopbackCodec.buildRenderMaterialsResponse(body, materialMaps)
                return HttpResponse(200, xml)
            }
            val resp = delegate.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
            if (url.endsWith("/seed") && resp.ok) {
                @Suppress("UNCHECKED_CAST")
                val caps = (Llsd.parseXml(resp.body) as? Map<String, Any?>).orEmpty().toMutableMap()
                caps["RenderMaterials"] = renderMaterialsCapUrl
                return HttpResponse(resp.status, Llsd.toXml(caps).toByteArray(Charsets.UTF_8), resp.headers)
            }
            return resp
        }
    }

    @Test
    fun togglingIncludeContentsReusesSharedLegacyMaterialCacheWithZeroRepeatPosts() {
        val renderMatCapUrl = "http://127.0.0.1:19999/cap/RenderMaterials"
        val legacyMatId = UUID.fromString("5a000000-0000-4000-8000-000000000001")
        val rootLocalId = 77_001L
        val rootFullId = UUID.fromString("5a000000-0000-4000-8000-000000000099")
        val materialMaps = mapOf(
            legacyMatId to mapOf("DiffuseAlphaMode" to 2, "AlphaMaskCutoff" to 96),
        )

        MockGrid().start().use { grid ->
            val realHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val spyHttp = RenderMaterialsSpyHttp(realHttp, renderMatCapUrl, materialMaps)
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val session = fastTestViewerSession(spyHttp, scope)
            try {
                runBlocking {
                    val login = LoginClient.login(
                        realHttp,
                        LoginRequest(
                            Grid("mock", "Mock", grid.loginUrl),
                            "Test Resident",
                            "pw",
                            deviceId = "oxp-legacy-cache-toggle-test",
                        ),
                    )
                    session.connect(login)
                }

                session.scene.process(
                    Received(
                        Msg.ObjectUpdate,
                        ObjectPackets.full(
                            ObjectSpec(
                                localId = rootLocalId,
                                fullId = rootFullId,
                                position = Vec3(128f, 128f, 30f),
                                scale = Vec3(1f, 1f, 1f),
                            ),
                        ),
                    ),
                )
                session.scene.updateObjectLocal(rootLocalId) {
                    it.copy(
                        textures = TextureEntry(
                            default = FaceAppearance(
                                textureId = FaceAppearance.BLANK_ID,
                                color = floatArrayOf(1f, 1f, 1f, 1f),
                                repeatU = 1f,
                                repeatV = 1f,
                                rotation = 0f,
                                glow = 0f,
                                materialId = legacyMatId,
                            ),
                            faces = emptyMap(),
                        ),
                    )
                }

                val sharedFetcher = LegacyMaterialFetcher(
                    http = spyHttp,
                    scope = scope,
                    capability = { session.capabilities.value["RenderMaterials"] },
                )

                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ObjectBackupExportDialog(
                            session = session,
                            targetLocalId = rootLocalId,
                            fallbackName = "Legacy Material Build",
                            onDismiss = {},
                            legacyMaterialFetcher = sharedFetcher,
                        )
                    }
                }

                composeRule.waitUntil(timeoutMillis = 10_000L) {
                    sharedFetcher.peek(legacyMatId) != null &&
                        runCatching {
                            val _ = composeRule.onNodeWithTag("oxp_backup_include_contents_toggle").assertIsDisplayed()
                            true
                        }.getOrDefault(false)
                }

                assertEquals(1, spyHttp.renderMaterialsPosts.get())
                assertNotNull(sharedFetcher.peek(legacyMatId))

                // Toggling includeContents re-runs auditLinkset and must reuse the shared cache.
                val _ = composeRule.onNodeWithTag("oxp_backup_include_contents_toggle").performClick()
                composeRule.waitForIdle()
                composeRule.waitUntil(timeoutMillis = 10_000L) {
                    runCatching {
                        val _ = composeRule.onNodeWithTag("oxp_backup_summary_card").assertIsDisplayed()
                        true
                    }.getOrDefault(false)
                }

                assertEquals(
                    "Toggling includeContents must not issue repeat RenderMaterials POSTs",
                    1,
                    spyHttp.renderMaterialsPosts.get(),
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun preCachedLegacyMaterialsInSharedFetcherIssueZeroRenderMaterialsPosts() {
        val renderMatCapUrl = "http://127.0.0.1:19999/cap/RenderMaterials"
        val legacyMatId = UUID.fromString("5b000000-0000-4000-8000-000000000002")
        val rootLocalId = 77_002L
        val rootFullId = UUID.fromString("5b000000-0000-4000-8000-000000000099")
        val materialMaps = mapOf(
            legacyMatId to mapOf("DiffuseAlphaMode" to 2, "AlphaMaskCutoff" to 96),
        )

        MockGrid().start().use { grid ->
            val realHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val spyHttp = RenderMaterialsSpyHttp(realHttp, renderMatCapUrl, materialMaps)
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val session = fastTestViewerSession(spyHttp, scope)
            try {
                runBlocking {
                    val login = LoginClient.login(
                        realHttp,
                        LoginRequest(
                            Grid("mock", "Mock", grid.loginUrl),
                            "Test Resident",
                            "pw",
                            deviceId = "oxp-legacy-cache-hit-test",
                        ),
                    )
                    session.connect(login)
                }

                session.scene.process(
                    Received(
                        Msg.ObjectUpdate,
                        ObjectPackets.full(
                            ObjectSpec(
                                localId = rootLocalId,
                                fullId = rootFullId,
                                position = Vec3(128f, 128f, 30f),
                                scale = Vec3(1f, 1f, 1f),
                            ),
                        ),
                    ),
                )
                session.scene.updateObjectLocal(rootLocalId) {
                    it.copy(
                        textures = TextureEntry(
                            default = FaceAppearance(
                                textureId = FaceAppearance.BLANK_ID,
                                color = floatArrayOf(1f, 1f, 1f, 1f),
                                repeatU = 1f,
                                repeatV = 1f,
                                rotation = 0f,
                                glow = 0f,
                                materialId = legacyMatId,
                            ),
                            faces = emptyMap(),
                        ),
                    )
                }

                val sharedFetcher = LegacyMaterialFetcher(
                    http = spyHttp,
                    scope = scope,
                    capability = { session.capabilities.value["RenderMaterials"] },
                )
                sharedFetcher.put(legacyMatId, LegacyMaterial(LegacyAlphaMode.MASK, 96))

                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ObjectBackupExportDialog(
                            session = session,
                            targetLocalId = rootLocalId,
                            fallbackName = "Pre-Cached Legacy Build",
                            onDismiss = {},
                            legacyMaterialFetcher = sharedFetcher,
                        )
                    }
                }

                composeRule.waitUntil(timeoutMillis = 10_000L) {
                    runCatching {
                        val _ = composeRule.onNodeWithTag("oxp_backup_summary_card").assertIsDisplayed()
                        true
                    }.getOrDefault(false)
                }

                assertEquals(
                    "Auditing a linkset with pre-cached legacy materials must issue zero RenderMaterials POSTs",
                    0,
                    spyHttp.renderMaterialsPosts.get(),
                )
            } finally {
                scope.cancel()
            }
        }
    }
}
