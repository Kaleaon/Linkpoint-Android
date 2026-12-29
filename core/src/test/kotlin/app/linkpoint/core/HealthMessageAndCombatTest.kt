package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.CombatDeathAction
import app.linkpoint.core.model.CombatLogEventKind
import app.linkpoint.core.model.CombatRegionFlags
import app.linkpoint.core.model.CombatSettingsValidationError
import app.linkpoint.core.model.HealthDropEvent
import app.linkpoint.core.model.MeanCollisionEntry
import app.linkpoint.core.model.MeanCollisionType
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionCombatSettings
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class HealthMessageAndCombatTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun healthMessageWireIdMatchesLow138() {
        val expectedHeader = byteArrayOf(-1, -1, 0, 138.toByte())
        val packet = PacketCodec.encode(1, PacketFlags.RELIABLE, Msg.HealthMessage, WireWriter().f32(64.5f).toByteArray())
        assertArrayEquals("Low 138", expectedHeader, packet.copyOfRange(6, 10))
        assertEquals(Msg.HealthMessage, PacketCodec.decode(packet, packet.size).messageId)

        val body = WireWriter().f32(64.5f).toByteArray()
        val parsed = Messages.parse(Msg.HealthMessage, body)
        assertEquals(Incoming.HealthMessage(64.5f), parsed)
    }

    @Test
    fun healthMessageClampsAndHandlesTruncatedOrNonFinitePayloadsSafely() {
        val overMax = Messages.parse(Msg.HealthMessage, WireWriter().f32(150f).toByteArray())
        assertEquals(Incoming.HealthMessage(100f), overMax)

        val underMin = Messages.parse(Msg.HealthMessage, WireWriter().f32(-12f).toByteArray())
        assertEquals(Incoming.HealthMessage(0f), underMin)

        val truncated = Messages.parse(Msg.HealthMessage, byteArrayOf(0x01, 0x02))
        assertEquals(Incoming.Unhandled(Msg.HealthMessage), truncated)

        val nanPayload = Messages.parse(Msg.HealthMessage, WireWriter().f32(Float.NaN).toByteArray())
        assertEquals(Incoming.Unhandled(Msg.HealthMessage), nanPayload)

        val infPayload = Messages.parse(Msg.HealthMessage, WireWriter().f32(Float.POSITIVE_INFINITY).toByteArray())
        assertEquals(Incoming.Unhandled(Msg.HealthMessage), infPayload)
    }

    @Test
    fun capsRequestIncludesDispatchRegionInfoAndExcludesItOnOpenSim() {
        assertTrue(Caps.CAP_DISPATCH_REGION_INFO in Caps.WANTED)
        val slCaps = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        val openSimCaps = Caps.wantedFor(GridPlatform.OPENSIM)
        assertTrue(Caps.CAP_DISPATCH_REGION_INFO in slCaps)
        assertFalse(Caps.CAP_DISPATCH_REGION_INFO in openSimCaps)
    }

    @Test
    fun regionCombatSettingsLlsdRoundTripAndValidation() {
        val settings = RegionCombatSettings(
            allowDamage = true,
            restrictCombatLog = true,
            allowDamageAdjustments = true,
            restoreHealthOnDeath = false,
            onDeathAction = CombatDeathAction.TELEPORT_TELEHUB,
            dpsThrottle = 50f,
            damageLimit = 75f,
            hpsRegenRate = 2.5f,
            invulnerabilityTimeSeconds = 12f,
            supportsCombat2 = true,
            loaded = true,
        )
        val llsdMap = settings.toDispatchRegionInfoLlsd()
        assertEquals(true, llsdMap["allow_damage"])
        assertEquals(
            CombatRegionFlags.ALLOW_DAMAGE_ADJUSTMENTS or CombatRegionFlags.RESTRICT_COMBAT_LOG,
            llsdMap["combat_flags"],
        )
        assertEquals(CombatDeathAction.TELEPORT_TELEHUB.code, llsdMap["combat_on_death"])
        assertEquals(50.0, llsdMap["combat_dps_throttle"])
        assertEquals(75.0, llsdMap["combat_damage_limit"])
        assertEquals(2.5, llsdMap["combat_hps_rate"])
        assertEquals(12.0, llsdMap["combat_invuln_time"])

        val xml = Llsd.toXml(llsdMap)
        val decodedMap = Llsd.parseXml(xml).asLlsdMap()!!
        val roundTripped = RegionCombatSettings.fromLlsd(decodedMap)
        assertEquals(settings, roundTripped)

        assertTrue(
            RegionCombatSettings.validateNumericValues(50f, 100f, 2f, 10f).isEmpty(),
        )
        val errors = RegionCombatSettings.validateNumericValues(-1f, 20_000f, 150f, 500f)
        assertEquals(
            listOf(
                CombatSettingsValidationError.DPS_THROTTLE_OUT_OF_RANGE,
                CombatSettingsValidationError.DAMAGE_LIMIT_OUT_OF_RANGE,
                CombatSettingsValidationError.HPS_REGEN_OUT_OF_RANGE,
                CombatSettingsValidationError.INVULN_TIME_OUT_OF_RANGE,
            ),
            errors,
        )
    }

    @Test
    fun viewerSessionTracksHealthDamageFlagBoundedLogDropsAndReset() = runBlocking {
        var now = 1_000_000L
        val scope = liveIoTestScope()
        val noopHttp = object : Http {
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
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val session = createTestViewerSession(http = noopHttp, scope = scope, clock = { now })
        try {
            assertEquals(100f, session.avatarHealth.value, 0.001f)
            assertFalse(session.parcelAllowsDamage.value)

            // Parcel ALLOW_DAMAGE enables parcelAllowsDamage
            session._parcel.value = ParcelInfo(
                localId = 1,
                name = "Battle Arena",
                description = "",
                areaSqm = 512,
                ownerId = null,
                maxPrims = 117,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
                parcelFlags = ParcelFlags.ALLOW_DAMAGE,
            )
            session.recomputeParcelAllowsDamageInternal()
            assertTrue(session.parcelAllowsDamage.value)

            // Clearing parcel flag falls back to RegionInfo.allowDamage
            session._parcel.value = session._parcel.value!!.copy(parcelFlags = 0L)
            session.recomputeParcelAllowsDamageInternal()
            assertFalse(session.parcelAllowsDamage.value)

            session._region.value = RegionInfo(
                name = "Combat Sim",
                access = 13,
                handle = 1L,
                regionFlags = RegionFlags.ALLOW_DAMAGE,
            )
            session.recomputeParcelAllowsDamageInternal()
            assertTrue(session.parcelAllowsDamage.value)

            // Receiving HealthMessage updates avatarHealth, emits healthDrop, and appends combat log
            val dropDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.healthDrops.first() }
            now += 1_000L
            session.dispatchMessageForTest(Received(Msg.HealthMessage, WireWriter().f32(82f).toByteArray()))
            assertEquals(82f, session.avatarHealth.value, 0.001f)
            val drop: HealthDropEvent = dropDeferred.await()
            assertEquals(100f, drop.previousHealth, 0.001f)
            assertEquals(82f, drop.newHealth, 0.001f)
            assertEquals(18f, drop.dropAmount, 0.001f)
            assertEquals(1, session.combatLog.value.size)
            assertEquals(CombatLogEventKind.DAMAGE, session.combatLog.value.last().kind)
            assertEquals(-18f, session.combatLog.value.last().deltaHealth, 0.001f)
            assertEquals("", session.combatLog.value.last().detail)
            assertEquals(null, session.combatLog.value.last().collisionType)

            // MeanCollisionAlert appends collision entry with structured collisionType and empty detail
            now += 1_000L
            session.onMeanCollisionAlert(
                listOf(
                    MeanCollisionEntry(
                        perpetratorId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
                        timeSeconds = 100L,
                        magnitude = 4.5f,
                        type = MeanCollisionType.PHYSICAL_OBJECT,
                        rawType = MeanCollisionType.PHYSICAL_OBJECT.code,
                    ),
                ),
            )
            val collisionLog = session.combatLog.value.last()
            assertEquals(CombatLogEventKind.COLLISION, collisionLog.kind)
            assertEquals(MeanCollisionType.PHYSICAL_OBJECT, collisionLog.collisionType)
            assertEquals("", collisionLog.detail)

            // Healing and death populate structured kind with no hardcoded English detail
            now += 1_000L
            session.onHealthMessageInternal(95f)
            val healLog = session.combatLog.value.last()
            assertEquals(CombatLogEventKind.HEAL, healLog.kind)
            assertEquals("", healLog.detail)
            assertEquals(null, healLog.collisionType)

            now += 1_000L
            session.onHealthMessageInternal(0f)
            val deathLog = session.combatLog.value.last()
            assertEquals(CombatLogEventKind.DEATH, deathLog.kind)
            assertEquals("", deathLog.detail)
            assertEquals(null, deathLog.collisionType)

            // Ring buffer stays bounded at 100 entries
            for (i in 0 until 130) {
                now += 100L
                val nextHealth = if (i % 2 == 0) 70f else 80f
                session.onHealthMessageInternal(nextHealth)
            }
            assertEquals(100, session.combatLog.value.size)

            // Reset on teleport restores health to 100f and clears parcelAllowsDamage
            session.resetCombatStateInternal(clearLog = false)
            assertEquals(100f, session.avatarHealth.value, 0.001f)
            assertFalse(session.parcelAllowsDamage.value)
            assertEquals(100, session.combatLog.value.size)

            // Reset on disconnect also clears combat log
            session.resetCombatStateInternal(clearLog = true)
            assertTrue(session.combatLog.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun updateRegionCombatSettingsUsesDispatchRegionInfoVerbatimAndFallsBackToSetRegionInfo() = runBlocking {
        val scope = liveIoTestScope()
        val sim = FakeSim()
        val eqQueue = ScriptedEventQueue()
        val postedCapBodies = mutableListOf<Pair<String, String>>()
        val dispatchCapUrl = "http://sim.example.com:12046/cap/dispatch-region-info-token"
        try {
            val sessionId = UUID.randomUUID()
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
                    "https://cap.test/seed" -> {
                        val caps = linkedMapOf(
                            "EventQueueGet" to "https://cap.test/eq",
                            Caps.CAP_DISPATCH_REGION_INFO to dispatchCapUrl,
                        )
                        HttpResponse(200, Llsd.toXml(caps).toByteArray())
                    }

                    "https://cap.test/eq" -> eqQueue.pollResponse()

                    dispatchCapUrl -> {
                        postedCapBodies += url to body.toString(Charsets.UTF_8)
                        HttpResponse(200, body)
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(http = http, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 202,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://cap.test/seed",
                    firstName = "Combat",
                    lastName = "Admin",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            val _ = session.capabilities.awaitState(what = "DispatchRegionInfo cap") {
                Caps.CAP_DISPATCH_REGION_INFO in it
            }
            val _ = session.region.awaitState(what = "initial RegionHandshake") { it?.name == sim.regionName }

            // 1. Capability path posts all Combat 2.0 fields verbatim to original http:// URL
            val desired = RegionCombatSettings(
                allowDamage = true,
                restrictCombatLog = true,
                allowDamageAdjustments = false,
                restoreHealthOnDeath = true,
                onDeathAction = CombatDeathAction.STAY_IN_PLACE,
                dpsThrottle = 45f,
                damageLimit = 90f,
                hpsRegenRate = 3f,
                invulnerabilityTimeSeconds = 8f,
                supportsCombat2 = true,
                loaded = true,
            )
            assertTrue(session.updateRegionCombatSettings(desired))
            assertEquals(1, postedCapBodies.size)
            assertEquals(dispatchCapUrl, postedCapBodies.first().first)
            val parsedBody = Llsd.parseXml(postedCapBodies.first().second).asLlsdMap()!!
            assertEquals(true, parsedBody["allow_damage"])
            assertEquals(
                CombatRegionFlags.RESTRICT_COMBAT_LOG or CombatRegionFlags.RESTORE_HEALTH_ON_DEATH,
                parsedBody["combat_flags"],
            )
            assertEquals(CombatDeathAction.STAY_IN_PLACE.code, parsedBody["combat_on_death"])
            assertEquals(45.0, parsedBody["combat_dps_throttle"])
            assertEquals(90.0, parsedBody["combat_damage_limit"])
            assertEquals(3.0, parsedBody["combat_hps_rate"])
            assertEquals(8.0, parsedBody["combat_invuln_time"])
            assertEquals(desired, session.regionCombatSettings.value)
            assertTrue(session.parcelAllowsDamage.value)

            // 2. Fallback path when DispatchRegionInfo is absent sends legacy EstateOwnerMessage("setregioninfo")
            sim.packets.clear()
            session.setCapabilitiesForTest(emptyMap())
            val legacyDesired = desired.copy(allowDamage = false)
            assertTrue(session.updateRegionCombatSettings(legacyDesired))
            val (_, fallbackBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage setregioninfo") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "setregioninfo"
            }
            val fallbackMsg = Messages.parse(Msg.EstateOwnerMessage, fallbackBody) as Incoming.EstateOwnerMessage
            assertEquals("setregioninfo", fallbackMsg.method)
            assertEquals("N", fallbackMsg.params[2])
            assertFalse(session.regionCombatSettings.value.supportsCombat2)
            assertFalse(session.regionCombatSettings.value.allowDamage)
        } finally {
            eqQueue.close()
            sim.close()
            scope.cancel()
        }
    }
}
