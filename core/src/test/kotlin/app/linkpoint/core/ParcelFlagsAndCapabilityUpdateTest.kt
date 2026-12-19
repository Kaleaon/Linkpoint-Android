package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelUpdateFlags
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.voice.VoiceModeration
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ParcelFlagsAndCapabilityUpdateTest {
    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")

    @Test
    fun parcelFlagsMatchCanonicalLlParcelFlagsBitPositions() {
        assertEquals(0x00000001L, ParcelFlags.ALLOW_FLY)
        assertEquals(0x00000002L, ParcelFlags.ALLOW_OTHER_SCRIPTS)
        assertEquals(0x00000008L, ParcelFlags.FOR_SALE)
        assertEquals(0x00000010L, ParcelFlags.ALLOW_LANDMARK)
        assertEquals(0x00000020L, ParcelFlags.ALLOW_TERRAFORM)
        assertEquals(0x00000040L, ParcelFlags.ALLOW_DAMAGE)
        assertEquals(0x00000080L, ParcelFlags.CREATE_OBJECTS)
        assertEquals(0x00000100L, ParcelFlags.USE_ACCESS_GROUP)
        assertEquals(0x00000200L, ParcelFlags.USE_ACCESS_LIST)
        assertEquals(0x00000400L, ParcelFlags.USE_BAN_LIST)
        assertEquals(0x00000800L, ParcelFlags.USE_PASS_LIST)
        assertEquals(0x00001000L, ParcelFlags.SHOW_DIRECTORY)
        assertEquals(0x00002000L, ParcelFlags.ALLOW_DEED_TO_GROUP)
        assertEquals(0x00008000L, ParcelFlags.SOUND_LOCAL)
        assertEquals(0x00200000L, ParcelFlags.RESTRICT_PUSHOBJECT)
        assertEquals(0x00400000L, ParcelFlags.DENY_ANONYMOUS)
        assertEquals(0x02000000L, ParcelFlags.ALLOW_GROUP_SCRIPTS)
        assertEquals(0x04000000L, ParcelFlags.CREATE_GROUP_OBJECTS)
        assertEquals(0x08000000L, ParcelFlags.ALLOW_ALL_OBJECT_ENTRY)
        assertEquals(0x10000000L, ParcelFlags.ALLOW_GROUP_OBJECT_ENTRY)
        assertEquals(0x20000000L, ParcelFlags.ALLOW_VOICE_CHAT)
        assertEquals(0x40000000L, ParcelFlags.USE_ESTATE_VOICE_CHAN)
        assertEquals(0x80000000L, ParcelFlags.DENY_AGEUNVERIFIED)
        assertTrue("Bit 31 must remain unsigned positive Long", ParcelFlags.DENY_AGEUNVERIFIED > 0L)
    }

    @Test
    fun voiceModerationDecodesCanonicalVoiceFlagsIdenticallyToModels() {
        assertEquals(ParcelFlags.ALLOW_VOICE_CHAT, VoiceModeration.PARCEL_FLAG_ALLOW_VOICE_CHAT.toLong() and 0xFFFFFFFFL)
        assertEquals(
            ParcelFlags.USE_ESTATE_VOICE_CHAN,
            VoiceModeration.PARCEL_FLAG_USE_ESTATE_VOICE_CHAN.toLong() and 0xFFFFFFFFL,
        )

        val restrictedWithAgeGate = (
            ParcelFlags.ALLOW_VOICE_CHAT or
                ParcelFlags.DENY_AGEUNVERIFIED
            ).toInt()
        val restrictedView = VoiceModeration.ParcelView.fromFlags(
            localId = 7,
            parcelFlags = restrictedWithAgeGate,
            ownerId = selfId,
            groupId = null,
            isGroupOwned = false,
        )
        assertNotNull(restrictedView)
        assertTrue(restrictedView!!.allowsVoice)
        assertTrue(restrictedView.voiceRestricted)

        val estateVoiceWithAgeGate = (
            ParcelFlags.ALLOW_VOICE_CHAT or
                ParcelFlags.USE_ESTATE_VOICE_CHAN or
                ParcelFlags.DENY_AGEUNVERIFIED
            ).toInt()
        val estateView = VoiceModeration.ParcelView.fromFlags(
            localId = 8,
            parcelFlags = estateVoiceWithAgeGate,
            ownerId = selfId,
            groupId = null,
            isGroupOwned = false,
        )
        assertNotNull(estateView)
        assertTrue(estateView!!.allowsVoice)
        assertFalse(estateView.voiceRestricted)
    }

    @Test
    fun capsWantedRequestsParcelPropertiesUpdate() {
        assertTrue(Caps.WANTED.contains("ParcelPropertiesUpdate"))
    }

    @Test
    fun updateParcelPropertiesPostsToCapabilityWhenGrantedAndParsesObscureMediaData() = runBlocking {
        FakeSim().use { sim ->
            val eqQueue = ScriptedEventQueue()
            val initialFlags = ParcelFlags.ALLOW_FLY or ParcelFlags.ALLOW_VOICE_CHAT or ParcelFlags.DENY_AGEUNVERIFIED
            eqQueue.enqueue(
                mapOf(
                    "message" to "ParcelProperties",
                    "body" to mapOf(
                        "ParcelData" to listOf(
                            mapOf(
                                "LocalID" to 42,
                                "Name" to "Sunset Jazz Club",
                                "Desc" to "Live music venue",
                                "Area" to 4096,
                                "OwnerID" to sim.agent,
                                "OwnerIsGroup" to false,
                                "ParcelFlags" to initialFlags.toInt(),
                                "SalePrice" to 0,
                                "MusicURL" to "https://stream.sunsetjazz.example/live",
                                "MediaURL" to "https://sunsetjazz.example/stage",
                            ),
                        ),
                        "MediaData" to listOf(
                            mapOf(
                                "ObscureMusic" to 1,
                                "ObscureMedia" to 0,
                            ),
                        ),
                    ),
                ),
            )
            val postedCapBody = CompletableDeferred<ByteArray>()
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "http://cap.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "EventQueueGet" to "http://cap.test/eq",
                                "ParcelPropertiesUpdate" to "http://cap.test/parcel-update",
                            ),
                        ).toByteArray(),
                    )

                    "http://cap.test/eq" -> eqQueue.pollResponse()

                    "http://cap.test/parcel-update" -> {
                        val _ = postedCapBody.complete(body)
                        HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = createTestViewerSession(http = http, scope = scope)
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 102,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = "http://cap.test/seed",
                        firstName = "Club",
                        lastName = "Host",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    ),
                )

                val loaded = session.parcel.awaitStateValue(what = "parcel 42") { it?.takeIf { p -> p.localId == 42 } }
                assertEquals(initialFlags, loaded.parcelFlags)
                assertTrue(loaded.obscureMusic)
                assertFalse(loaded.obscureMedia)

                val updatedFlags =
                    ParcelFlags.ALLOW_FLY or
                        ParcelFlags.ALLOW_VOICE_CHAT or
                        ParcelFlags.SOUND_LOCAL or
                        ParcelFlags.DENY_ANONYMOUS or
                        ParcelFlags.DENY_AGEUNVERIFIED
                val updateFlags =
                    ParcelUpdateFlags.MUSIC_URL or ParcelUpdateFlags.MEDIA_URL or ParcelUpdateFlags.PARCEL_FLAGS

                assertTrue(
                    session.updateParcelProperties(
                        name = loaded.name,
                        description = loaded.description,
                        musicUrl = "https://stream.sunsetjazz.example/vip",
                        mediaUrl = "https://sunsetjazz.example/vip-stage",
                        parcelFlags = updatedFlags,
                        updateFlags = updateFlags,
                        obscureMusic = true,
                        obscureMedia = true,
                    ),
                )

                val body = withTimeout(5_000L) { postedCapBody.await() }
                val map = Llsd.parseXml(body).asLlsdMap()
                assertNotNull(map)
                assertEquals(42, map!!["local_id"])
                assertEquals(true, map["obscure_music"])
                assertEquals(true, map["obscure_media"])
                assertEquals("https://stream.sunsetjazz.example/vip", map["music_url"])
                assertEquals("https://sunsetjazz.example/vip-stage", map["media_url"])
                assertEquals(updatedFlags, decodeBigEndianU32(map["parcel_flags"] as ByteArray))
                assertEquals(updateFlags, decodeBigEndianU32(map["flags"] as ByteArray))

                delay(80)
                assertFalse("UDP fallback must not fire when HTTP cap succeeds", sim.received.contains(Msg.ParcelPropertiesUpdate))
            } finally {
                session.logout()
                eqQueue.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun updateParcelPropertiesFallsBackToUdpWhenCapabilityIsAbsent() = runBlocking {
        FakeSim().use { sim ->
            val eqQueue = ScriptedEventQueue()
            eqQueue.enqueue(
                mapOf(
                    "message" to "ParcelProperties",
                    "body" to mapOf(
                        "ParcelData" to listOf(
                            mapOf(
                                "LocalID" to 55,
                                "Name" to "Legacy OpenSim Lot",
                                "Desc" to "No HTTP parcel update cap",
                                "Area" to 512,
                                "OwnerID" to sim.agent,
                                "OwnerIsGroup" to false,
                                "ParcelFlags" to ParcelFlags.ALLOW_FLY.toInt(),
                                "SalePrice" to 0,
                                "MusicURL" to "https://stream.example/old",
                                "MediaURL" to "https://media.example/old",
                            ),
                        ),
                    ),
                ),
            )
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "http://cap.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("EventQueueGet" to "http://cap.test/eq")).toByteArray(),
                    )

                    "http://cap.test/eq" -> eqQueue.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = createTestViewerSession(http = http, scope = scope)
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 103,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = "http://cap.test/seed",
                        firstName = "Open",
                        lastName = "Sim",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    ),
                )

                val loaded = session.parcel.awaitStateValue(what = "parcel 55") { it?.takeIf { p -> p.localId == 55 } }
                val updatedFlags = ParcelFlags.ALLOW_FLY or ParcelFlags.SOUND_LOCAL or ParcelFlags.DENY_AGEUNVERIFIED
                assertTrue(
                    session.updateParcelProperties(
                        name = loaded.name,
                        description = loaded.description,
                        musicUrl = "https://stream.example/new",
                        mediaUrl = "https://media.example/new",
                        parcelFlags = updatedFlags,
                        updateFlags = ParcelUpdateFlags.MUSIC_URL or ParcelUpdateFlags.MEDIA_URL or ParcelUpdateFlags.PARCEL_FLAGS,
                        obscureMusic = true,
                        obscureMedia = true,
                    ),
                )

                val udpBody = sim.awaitPacket(Msg.ParcelPropertiesUpdate)
                val r = WireReader(udpBody)
                assertEquals(sim.agent, r.uuid())
                r.uuid() // sessionId
                assertEquals(55, r.s32())
                assertEquals(
                    ParcelUpdateFlags.MUSIC_URL or ParcelUpdateFlags.MEDIA_URL or ParcelUpdateFlags.PARCEL_FLAGS,
                    r.u32(),
                )
                assertEquals(updatedFlags, r.u32())
                assertEquals(0, r.s32()) // salePrice
                assertEquals("Legacy OpenSim Lot", r.str1())
                assertEquals("No HTTP parcel update cap", r.str1())
                assertEquals("https://stream.example/new", r.str1())
                assertEquals("https://media.example/new", r.str1())
            } finally {
                session.logout()
                eqQueue.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun parcelPropertiesParsesPerCategoryPrimCountsAndPreservesNullWhenOmitted() = runBlocking {
        FakeSim().use { sim ->
            val eqQueue = ScriptedEventQueue()
            eqQueue.enqueue(
                mapOf(
                    "message" to "ParcelProperties",
                    "body" to mapOf(
                        "ParcelData" to listOf(
                            mapOf(
                                "LocalID" to 77,
                                "Name" to "Gallery Loft",
                                "Desc" to "Sculpture exhibition",
                                "Area" to 2048,
                                "OwnerID" to sim.agent,
                                "MaxPrims" to 703,
                                "TotalPrims" to 215,
                                "OwnerPrims" to 120,
                                "GroupPrims" to 64,
                                "OtherPrims" to 23,
                                "TempPrims" to 8,
                            ),
                        ),
                    ),
                ),
            )
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "http://cap.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("EventQueueGet" to "http://cap.test/eq")).toByteArray(),
                    )

                    "http://cap.test/eq" -> eqQueue.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = createTestViewerSession(http = http, scope = scope)
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 104,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = "http://cap.test/seed",
                        firstName = "Prim",
                        lastName = "Tester",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    ),
                )

                val first = session.parcel.awaitStateValue(what = "parcel 77") { it?.takeIf { p -> p.localId == 77 } }
                assertEquals(703, first.maxPrims)
                assertEquals(215, first.totalPrims)
                assertEquals(120, first.ownerPrims)
                assertEquals(64, first.groupPrims)
                assertEquals(23, first.otherPrims)
                assertEquals(8, first.tempPrims)

                eqQueue.enqueue(
                    mapOf(
                        "message" to "ParcelProperties",
                        "body" to mapOf(
                            "ParcelData" to listOf(
                                mapOf(
                                    "LocalID" to 78,
                                    "Name" to "Classic Sim Parcel",
                                    "Desc" to "Simulator omits TempPrims",
                                    "Area" to 1024,
                                    "OwnerID" to sim.agent,
                                    "MaxPrims" to 351,
                                    "TotalPrims" to 85,
                                    "OwnerPrims" to 50,
                                    "GroupPrims" to 20,
                                    "OtherPrims" to 15,
                                ),
                            ),
                        ),
                    ),
                )

                val second = session.parcel.awaitStateValue(what = "parcel 78") { it?.takeIf { p -> p.localId == 78 } }
                assertEquals(351, second.maxPrims)
                assertEquals(85, second.totalPrims)
                assertEquals(50, second.ownerPrims)
                assertEquals(20, second.groupPrims)
                assertEquals(15, second.otherPrims)
                assertNull(second.tempPrims)
            } finally {
                session.logout()
                eqQueue.close()
                scope.cancel()
            }
        }
    }

    private fun decodeBigEndianU32(bytes: ByteArray): Long {
        assertEquals(4, bytes.size)
        return ((bytes[0].toLong() and 0xFFL) shl 24) or
            ((bytes[1].toLong() and 0xFFL) shl 16) or
            ((bytes[2].toLong() and 0xFFL) shl 8) or
            (bytes[3].toLong() and 0xFFL)
    }
}
