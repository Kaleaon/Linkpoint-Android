package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ExperienceProtocol
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class GroupExperiencesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun testScope(): CoroutineScope = liveIoTestScope()

    private fun testLogin(port: Int, agentId: UUID, seedCap: String): LoginResult = LoginResult(
        agentId = agentId.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 123456,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seedCap,
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun capsIncludesGroupExperiencesOnSlAndExcludesOnOpenSimAndLocal() {
        val slWanted = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        val unknownWanted = Caps.wantedFor(GridPlatform.UNKNOWN)
        val openSimWanted = Caps.wantedFor(GridPlatform.OPENSIM)
        val localWanted = Caps.wantedFor(GridPlatform.LOCAL)

        assertTrue("Caps.WANTED must include GroupExperiences", "GroupExperiences" in Caps.WANTED)
        assertTrue("Second Life must request GroupExperiences", "GroupExperiences" in slWanted)
        assertTrue("Unknown grid default must request GroupExperiences", "GroupExperiences" in unknownWanted)
        assertFalse("OpenSim must exclude GroupExperiences", "GroupExperiences" in openSimWanted)
        assertFalse("Local grid must exclude GroupExperiences", "GroupExperiences" in localWanted)
    }

    @Test
    fun buildGroupExperiencesUrlPreservesSchemeHostAndExistingQueryVerbatim() {
        val groupId = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")

        assertEquals(
            "http://sim1.example.local:12046/cap/abc?$groupId",
            ExperienceProtocol.buildGroupExperiencesUrl("http://sim1.example.local:12046/cap/abc", groupId),
        )
        assertEquals(
            "https://sim1.agni.lindenlab.com:12043/cap/abc?$groupId",
            ExperienceProtocol.buildGroupExperiencesUrl("https://sim1.agni.lindenlab.com:12043/cap/abc", groupId),
        )
        assertEquals(
            "https://sim1.agni.lindenlab.com/cap/abc?token=1&$groupId",
            ExperienceProtocol.buildGroupExperiencesUrl("https://sim1.agni.lindenlab.com/cap/abc?token=1", groupId),
        )
        assertEquals(
            "https://sim1.agni.lindenlab.com/cap/abc?$groupId",
            ExperienceProtocol.buildGroupExperiencesUrl("https://sim1.agni.lindenlab.com/cap/abc?", groupId),
        )
    }

    @Test
    fun parseGroupExperiencesDeduplicatesFiltersNilAndRejectsInvalidRoot() {
        val expA = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val expB = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val nilUuid = UUID(0L, 0L)

        val parsed = ExperienceProtocol.parseGroupExperiences(
            mapOf(
                "experience_ids" to listOf(expA, expA.toString(), nilUuid, "not-a-uuid", expB.toString()),
            ),
        )
        assertNotNull(parsed)
        assertEquals(listOf(expA, expB), parsed)

        val parsedAlias = ExperienceProtocol.parseGroupExperiences(
            mapOf(
                "experiences" to listOf(expB, nilUuid, expA),
            ),
        )
        assertEquals(listOf(expB, expA), parsedAlias)

        assertEquals(emptyList<UUID>(), ExperienceProtocol.parseGroupExperiences(emptyMap<String, Any?>()))
        assertNull(ExperienceProtocol.parseGroupExperiences("not-a-map"))
        assertNull(ExperienceProtocol.parseGroupExperiences(null))
    }

    @Test
    fun refreshGroupExperiencesCachesLazyLoadsForceRefreshesAndResetsOnTeardown() = runBlocking {
        val groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val exp1 = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val exp2 = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val groupCapCalls = AtomicInteger(0)
        val infoCapCalls = AtomicInteger(0)
        val requestedUrls = CopyOnWriteArrayList<String>()

        FakeSim().use { sim ->
            val sc = testScope()
            val http = FakeHttp { url, body ->
                when {
                    url == "https://caps.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "GroupExperiences" to "http://caps.test/group-exps",
                                "GetExperienceInfo" to "http://caps.test/exp-info",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.startsWith("http://caps.test/group-exps") && body.isEmpty() -> {
                        requestedUrls += url
                        val call = groupCapCalls.incrementAndGet()
                        val ids = if (call == 1) listOf(exp1) else listOf(exp1, exp2)
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("experience_ids" to ids)).toByteArray(Charsets.UTF_8),
                        )
                    }

                    url.startsWith("http://caps.test/exp-info") && body.isEmpty() -> {
                        requestedUrls += url
                        infoCapCalls.incrementAndGet()
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "experience_keys" to listOf(
                                        mapOf(
                                            "public_id" to exp1,
                                            "name" to "Arcadia HUD & Combat System",
                                            "owner_name" to "Lira Vance",
                                            "description" to "Shared HUD telemetry across Arcadia sims.",
                                            "maturity" to 21,
                                        ),
                                        mapOf(
                                            "public_id" to exp2,
                                            "name" to "Arcadia Portal Network",
                                            "owner_name" to "Toren Hale",
                                            "description" to "Fast-travel portal pads.",
                                            "maturity" to 13,
                                        ),
                                    ),
                                ),
                            ).toByteArray(Charsets.UTF_8),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val s = createTestViewerSession(
                scope = sc,
                http = http,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                s.connect(testLogin(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                s.state.awaitStateValue(what = "connected") { if (it == ConnectionState.CONNECTED) it else null }
                s.capabilities.awaitStateValue(what = "group exp cap") { it.takeIf { caps -> caps.containsKey("GroupExperiences") } }

                assertTrue(s.refreshGroupExperiences(groupId, force = false).isSuccess)
                val first = s.groupExperiences.value[groupId]
                assertNotNull(first)
                assertTrue(first!!.loaded)
                assertTrue(first.capabilitiesAvailable)
                assertEquals(listOf(exp1), first.experienceIds)
                assertEquals("Arcadia HUD & Combat System", first.summaries[exp1]?.name)
                assertEquals("Lira Vance", first.summaries[exp1]?.ownerName)
                assertEquals(1, groupCapCalls.get())
                assertEquals(1, infoCapCalls.get())
                assertTrue(requestedUrls.any { it == "http://caps.test/group-exps?$groupId" })

                // Second lazy load reuses cached IDs and summaries with zero extra HTTP calls.
                assertTrue(s.refreshGroupExperiences(groupId, force = false).isSuccess)
                assertEquals(1, groupCapCalls.get())
                assertEquals(1, infoCapCalls.get())

                // Force refresh re-fetches GroupExperiences and enriches only uncached exp2.
                assertTrue(s.refreshGroupExperiences(groupId, force = true).isSuccess)
                val refreshed = s.groupExperiences.value[groupId]
                assertNotNull(refreshed)
                assertEquals(listOf(exp1, exp2), refreshed!!.experienceIds)
                assertEquals("Arcadia Portal Network", refreshed.summaries[exp2]?.name)
                assertEquals(2, groupCapCalls.get())
                assertEquals(2, infoCapCalls.get())
                val secondInfoUrl = requestedUrls.last { it.startsWith("http://caps.test/exp-info") }
                assertTrue("Second GetExperienceInfo should request uncached exp2", exp2.toString() in secondInfoUrl)
                assertFalse("Second GetExperienceInfo should skip cached exp1", exp1.toString() in secondInfoUrl)

                // Teardown resets cached group experiences state.
                s.logout()
                assertTrue(s.groupExperiences.value.isEmpty())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun refreshGroupExperiencesHandlesAbsentCapabilityWithoutHttpCalls() = runBlocking {
        val groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val getCount = AtomicInteger(0)

        FakeSim().use { sim ->
            val sc = testScope()
            val http = FakeHttp { url, body ->
                when {
                    url == "https://caps.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8),
                    )

                    body.isEmpty() -> {
                        getCount.incrementAndGet()
                        HttpResponse(500, ByteArray(0))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val s = createTestViewerSession(
                scope = sc,
                http = http,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                s.connect(testLogin(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                s.state.awaitStateValue(what = "connected") { if (it == ConnectionState.CONNECTED) it else null }

                val res = s.refreshGroupExperiences(groupId, force = false)
                assertTrue(res.isSuccess)
                val state = s.groupExperiences.value[groupId]
                assertNotNull(state)
                assertFalse(state!!.capabilitiesAvailable)
                assertFalse(state.loading)
                assertNull(state.error)
                assertEquals(0, getCount.get())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }
}
