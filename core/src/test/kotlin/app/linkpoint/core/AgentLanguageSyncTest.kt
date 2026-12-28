package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class AgentLanguageSyncTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class RecordedPost(
        val url: String,
        val contentType: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private fun loginResultFor(
        sim: FakeSim,
        seedUrl: String = "https://sim.test/seed",
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Language",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        inventorySkeleton = emptyList(),
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun capsWantedRequestsUpdateAgentLanguageForSecondLifeAndOpenSim() {
        assertTrue("Caps.WANTED must request UpdateAgentLanguage", "UpdateAgentLanguage" in Caps.WANTED)
        assertTrue(
            "Second Life capability list must request UpdateAgentLanguage",
            "UpdateAgentLanguage" in Caps.wantedFor(GridPlatform.SECOND_LIFE),
        )
        assertTrue(
            "OpenSim capability list must request UpdateAgentLanguage",
            "UpdateAgentLanguage" in Caps.wantedFor(GridPlatform.OPENSIM),
        )
    }

    @Test
    fun updateAgentLanguagePostsLlsdXmlPayloadToVerbatimCapUrl() = runBlocking {
        val sim = FakeSim()
        val capUrl = "http://sim.test/update_agent_language"
        val posts = CopyOnWriteArrayList<RecordedPost>()
        val firstPostReceived = CompletableDeferred<Unit>()
        val secondPostReceived = CompletableDeferred<Unit>()
        val releaseFirstPost = CompletableDeferred<Unit>()
        val http = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.toString(Charsets.UTF_8)
                posts += RecordedPost(url, contentType, headers, text)
                if (url == capUrl) {
                    val count = posts.count { it.url == capUrl }
                    if (count == 1) {
                        firstPostReceived.complete(Unit)
                        releaseFirstPost.await()
                    }
                    if (count >= 2) secondPostReceived.complete(Unit)
                }
                return when (url) {
                    "https://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateAgentLanguage" to capUrl)).toByteArray(),
                    )

                    else -> HttpResponse(200, ByteArray(0))
                }
            }

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val session = createTestViewerSession(http, scope)
        try {
            // Calling while disconnected is a quiet no-op.
            session.updateAgentLanguage("en", isPublic = true)
            assertNull(session.agentLanguageJob)
            assertTrue(posts.none { it.url == capUrl })

            session.connect(loginResultFor(sim))
            val _ = session.capabilitiesSettled.awaitState(what = "UpdateAgentLanguage capabilities settled") { it }
            assertEquals(capUrl, session.capabilities.value["UpdateAgentLanguage"])

            // Post with public = true using verbatim http:// cap URL.
            session.updateAgentLanguage("ja", isPublic = true)
            withTimeout(5_000L) { firstPostReceived.await() }

            val firstCall = posts.first { it.url == capUrl }
            assertEquals("application/llsd+xml", firstCall.contentType)
            assertEquals("application/llsd+xml", firstCall.headers["Accept"])
            val firstMap = Llsd.parseXml(firstCall.body).asLlsdMap()
            assertEquals("ja", firstMap?.get("language"))
            assertEquals(true, firstMap?.get("language_is_public"))

            // Post with public = false while the first POST is still in flight.
            session.updateAgentLanguage("pt", isPublic = false)
            assertNull("Do not race an in-flight public update", withTimeoutOrNull(500L) { secondPostReceived.await() })
            releaseFirstPost.complete(Unit)
            withTimeout(5_000L) {
                secondPostReceived.await()
                session.agentLanguageJob?.join()
            }

            val secondCall = posts.last { it.url == capUrl }
            val secondMap = Llsd.parseXml(secondCall.body).asLlsdMap()
            assertEquals("pt", secondMap?.get("language"))
            assertEquals(false, secondMap?.get("language_is_public"))
        } finally {
            releaseFirstPost.complete(Unit)
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun updateAgentLanguageNoOpsGracefullyWhenCapAbsentBlankOrNetworkFails() = runBlocking {
        val sim = FakeSim()
        val capUrl = "https://sim.test/update_agent_language_fail"
        val failedPostAttempted = CompletableDeferred<Unit>()
        val posts = CopyOnWriteArrayList<RecordedPost>()
        val httpWithoutCap = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                posts += RecordedPost(url, contentType, headers, body.toString(Charsets.UTF_8))
                return when (url) {
                    "https://sim.test/seed_no_cap" -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

                    "https://sim.test/seed_fail" -> HttpResponse(200, Llsd.toXml(mapOf("UpdateAgentLanguage" to capUrl)).toByteArray())

                    capUrl -> {
                        failedPostAttempted.complete(Unit)
                        throw IOException("Simulated transient network error")
                    }

                    else -> HttpResponse(200, ByteArray(0))
                }
            }

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val session = createTestViewerSession(httpWithoutCap, scope)
        try {
            // Legacy/OpenSim region omitting UpdateAgentLanguage: quiet no-op.
            session.connect(loginResultFor(sim, seedUrl = "https://sim.test/seed_no_cap"))
            val _ = session.capabilitiesSettled.awaitState(what = "capabilities settled without UpdateAgentLanguage") { it }
            assertNull(session.capabilities.value["UpdateAgentLanguage"])
            session.updateAgentLanguage("de", isPublic = true)
            assertNull(session.agentLanguageJob)
            assertEquals(ConnectionState.CONNECTED, session.state.value)
            assertFalse(posts.any { it.url == capUrl })
            session.logout()

            // Connected region with failing UpdateAgentLanguage endpoint: best-effort, never crashes or disconnects.
            session.connect(loginResultFor(sim, seedUrl = "https://sim.test/seed_fail"))
            val _ = session.capabilitiesSettled.awaitState(what = "capabilities settled with failing UpdateAgentLanguage") { it }
            session.updateAgentLanguage("   ", isPublic = true)
            assertNull(session.agentLanguageJob)
            assertFalse("Blank language must not POST", posts.any { it.url == capUrl })

            session.updateAgentLanguage("zh", isPublic = false)
            withTimeout(5_000L) { failedPostAttempted.await() }
            session.agentLanguageJob?.join()
            assertEquals(ConnectionState.CONNECTED, session.state.value)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }
}
