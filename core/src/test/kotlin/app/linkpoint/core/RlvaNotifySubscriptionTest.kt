package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaAuditOutcome
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaNotifySubscriptionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun ownerSayPacket(
        fromName: String,
        sourceId: UUID,
        ownerId: UUID,
        message: String,
    ): ByteArray = WireWriter().apply {
        str1(fromName)
        uuid(sourceId)
        uuid(ownerId)
        u8(2) // sourceType = object
        u8(8) // chatType = owner say
        u8(1) // audible
        f32(128f)
        f32(128f)
        f32(24f)
        str2(message)
    }.toByteArray()

    private fun decodeChatFromViewerMessages(sim: FakeSim): List<Pair<Int, String>> = sim.packets
        .filter { (msgId, _) -> msgId == Msg.ChatFromViewer }
        .map { (_, body) ->
            val r = WireReader(body)
            val _ = r.uuid()
            val _ = r.uuid()
            val msg = r.str2()
            val _ = r.u8()
            val channel = r.s32()
            channel to msg
        }

    @Test
    fun unfilteredAndFilteredSubscriptionsEmitMatchingNotificationsAndAuditApplied() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val relayId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        val sub1Effects = rlva.processCommand(
            objectId = collarId,
            objectName = "Collar",
            rawMessage = "@notify:1234=add",
            ownerId = ownerId,
            timestampMs = 1_000L,
        )
        val sub2Effects = rlva.processCommand(
            objectId = relayId,
            objectName = "Relay",
            rawMessage = "@notify:5555;TPLM=add",
            ownerId = ownerId,
            timestampMs = 1_100L,
        )

        assertTrue("Adding @notify must not emit loop notifications", sub1Effects.isEmpty())
        assertTrue("Adding second @notify must not emit loop notifications to existing subscribers", sub2Effects.isEmpty())
        assertEquals(RlvaAuditOutcome.APPLIED, rlva.auditLog()[0].outcome)
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, rlva.auditLog()[0].category)
        assertEquals(RlvaAuditOutcome.APPLIED, rlva.auditLog()[1].outcome)

        val tplmAddEffects = rlva.processCommand(collarId, "Collar", "@tplm=n", ownerId = ownerId, timestampMs = 1_200L)
        assertEquals(
            setOf(
                RlvaEffect.ReplyOnChannel(1234, "/tplm=n"),
                RlvaEffect.ReplyOnChannel(5555, "/tplm=n"),
            ),
            tplmAddEffects.toSet(),
        )

        // Filtered subscription @notify:5555;TPLM=add must ignore unrelated @fly=n.
        val flyAddEffects = rlva.processCommand(collarId, "Collar", "@fly=n", ownerId = ownerId, timestampMs = 1_300L)
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(1234, "/fly=n")), flyAddEffects)

        // Case-insensitive match on @TPLM=Y.
        val tplmRemoveEffects = rlva.processCommand(collarId, "Collar", "@TPLM=Y", ownerId = ownerId, timestampMs = 1_400L)
        assertEquals(
            setOf(
                RlvaEffect.ReplyOnChannel(1234, "/tplm=y"),
                RlvaEffect.ReplyOnChannel(5555, "/tplm=y"),
            ),
            tplmRemoveEffects.toSet(),
        )

        // Exception changes also emit notifications.
        val friendId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val excAddEffects = rlva.processCommand(collarId, "Collar", "@tplure:$friendId=add", ownerId = ownerId, timestampMs = 1_500L)
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(1234, "/tplure:$friendId=add")), excAddEffects)
        val excRemEffects = rlva.processCommand(collarId, "Collar", "@tplure:$friendId=rem", ownerId = ownerId, timestampMs = 1_600L)
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(1234, "/tplure:$friendId=rem")), excRemEffects)
    }

    @Test
    fun invalidNotifyChannelsAndParamsRecordUnsupportedAndCreateNoSubscription() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        val invalidCommands = listOf(
            "@notify:0=add",
            "@notify:-5=add",
            "@notify:abc=add",
            "@notify=add",
            "@notify:1234=force",
            "@notify:0;tplm=add",
            "@notify:-1;tplm=rem",
        )
        for ((idx, cmd) in invalidCommands.withIndex()) {
            val effects = rlva.processCommand(objId, "BadScript", cmd, ownerId = ownerId, timestampMs = 1_000L + idx)
            assertTrue("Expected no effects for invalid command $cmd", effects.isEmpty())
            assertEquals("Expected UNSUPPORTED for $cmd", RlvaAuditOutcome.UNSUPPORTED, rlva.auditLog().first().outcome)
        }

        val restrictionEffects = rlva.processCommand(objId, "BadScript", "@tplm=n", ownerId = ownerId, timestampMs = 2_000L)
        assertTrue("Invalid @notify commands must not create any subscriptions", restrictionEffects.isEmpty())
    }

    @Test
    fun deduplicationAndPerObjectCapBoundNotifySubscriptions() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        // Repeated identical subscriptions are deduplicated.
        val _ = rlva.processCommand(objId, "Relay", "@notify:2001;tplm=add,notify:2001;TPLM=n", ownerId = ownerId)
        val dedupEffects = rlva.processCommand(objId, "Relay", "@tplm=n", ownerId = ownerId)
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(2001, "/tplm=n")), dedupEffects)

        // Flooding beyond MAX_NOTIFY_SUBSCRIPTIONS_PER_OBJECT is capped.
        val floodObj = UUID.randomUUID()
        for (ch in 1..(RlvaEngine.MAX_NOTIFY_SUBSCRIPTIONS_PER_OBJECT + 15)) {
            val _ = rlva.processCommand(floodObj, "Flooder", "@notify:$ch=add", ownerId = ownerId)
        }
        val floodEffects = rlva.processCommand(floodObj, "Flooder", "@fly=n", ownerId = ownerId)
        val floodChannels = floodEffects.filterIsInstance<RlvaEffect.ReplyOnChannel>().map { it.channel }
        assertEquals(RlvaEngine.MAX_NOTIFY_SUBSCRIPTIONS_PER_OBJECT, floodChannels.size)
        assertEquals(floodChannels.size, floodChannels.toSet().size)
    }

    @Test
    fun trustPolicyGatesNotifyAddWhileRemAndYRemainPolicyExempt() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val chairId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()

        // Non-owner under FURNITURE_SAFE cannot add @notify (WORLD_AND_ENVIRONMENT is not furniture-safe).
        rlva.trustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE)
        val nonOwnerEffects = rlva.processCommand(
            objectId = chairId,
            objectName = "Public Chair",
            rawMessage = "@notify:3001=add",
            ownerId = strangerId,
            timestampMs = 1_000L,
            ownerAuthorized = false,
        )
        assertTrue(nonOwnerEffects.isEmpty())
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, rlva.auditLog().first().outcome)

        // Owner with WORLD_AND_ENVIRONMENT allowed can subscribe.
        rlva.trustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.STRICT_OWNER_ONLY)
        val _ = rlva.processCommand(collarId, "Collar", "@notify:3002=add", ownerId = ownerId, timestampMs = 2_000L)
        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(3002, "/tplm=n")),
            rlva.processCommand(collarId, "Collar", "@tplm=n", ownerId = ownerId, timestampMs = 2_100L),
        )

        // Disabling WORLD_AND_ENVIRONMENT blocks new @notify=add, but @notify=rem / =y remain policy-exempt.
        rlva.trustPolicy = rlva.trustPolicy.withCategoryAllowed(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, false)
        val _ = rlva.processCommand(collarId, "Collar", "@notify:3003=add", ownerId = ownerId, timestampMs = 3_000L)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, rlva.auditLog().first().outcome)

        val remEffects = rlva.processCommand(collarId, "Collar", "@notify:3002=rem", ownerId = ownerId, timestampMs = 3_100L)
        assertTrue("Removing @notify must not emit loop notifications", remEffects.isEmpty())
        assertEquals(RlvaAuditOutcome.APPLIED, rlva.auditLog().first().outcome)
        assertTrue(
            "Unsubscribed channel must not receive further notifications",
            rlva.processCommand(collarId, "Collar", "@tplm=y", ownerId = ownerId, timestampMs = 3_200L).isEmpty(),
        )
    }

    @Test
    fun lifecycleCleanupStopsNotificationsAcrossRemClearReleaseRetainAndClearAll() {
        val rlva = RlvaEngine(enabled = true)
        val objA = UUID.randomUUID()
        val objB = UUID.randomUUID()
        val objC = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        // 1. @notify:<ch>;<filter>=rem removes only matching filter subscription.
        val _ = rlva.processCommand(objA, "ObjA", "@notify:4001;tplm=add,notify:4001;fly=add", ownerId = ownerId)
        assertTrue("Subscribing object must appear in trackedObjectIds", objA in rlva.trackedObjectIds())
        val remLoopCheck = rlva.processCommand(objA, "ObjA", "@notify:4001;tplm=rem", ownerId = ownerId)
        assertTrue(remLoopCheck.isEmpty())
        assertTrue(rlva.processCommand(objA, "ObjA", "@tplm=n", ownerId = ownerId).isEmpty())
        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(4001, "/fly=n")),
            rlva.processCommand(objA, "ObjA", "@fly=n", ownerId = ownerId),
        )

        // 2. @clear=fly notifies subscribers without removing @notify:4001;fly=add; @clear=notify removes it with no loop.
        val clearFlyEffects = rlva.processCommand(objA, "ObjA", "@clear=fly", ownerId = ownerId)
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(4001, "/clear=fly")), clearFlyEffects)
        val clearNotifyEffects = rlva.processCommand(objA, "ObjA", "@clear=notify:4001", ownerId = ownerId)
        assertTrue("@clear=notify must not emit loop notifications", clearNotifyEffects.isEmpty())
        assertTrue(rlva.processCommand(objA, "ObjA", "@fly=n", ownerId = ownerId).isEmpty())

        // 3. Unfiltered @clear removes owned subscriptions and notifies other remaining subscribers.
        val _ = rlva.processCommand(objA, "ObjA", "@notify:4002=add", ownerId = ownerId)
        val _ = rlva.processCommand(objB, "ObjB", "@notify:4003=add", ownerId = ownerId)
        val clearObjAEffects = rlva.processCommand(objA, "ObjA", "@clear", ownerId = ownerId)
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(4003, "/clear")), clearObjAEffects)
        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(4003, "/sit=n")),
            rlva.processCommand(objA, "ObjA", "@sit=n", ownerId = ownerId),
        )

        // 4. releaseObjectWithEffects notifies remaining subscribers iff released object held active locks.
        val idleObj = UUID.randomUUID()
        assertTrue(
            "Releasing an unrelated object with no locks must not emit /clear",
            rlva.releaseObjectWithEffects(idleObj).isEmpty(),
        )
        val releaseObjAEffects = rlva.releaseObjectWithEffects(objA)
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(4003, "/clear")), releaseObjAEffects)

        // 5. releaseObject, releaseObjects, retainObjects, and clearAll remove owned subscriptions cleanly.
        val _ = rlva.processCommand(objA, "ObjA", "@notify:4010=add", ownerId = ownerId)
        val _ = rlva.processCommand(objC, "ObjC", "@notify:4011=add", ownerId = ownerId)
        rlva.releaseObject(objA)
        assertFalse(objA in rlva.trackedObjectIds())
        assertTrue(rlva.releaseObjects(listOf(objC)))
        assertFalse(objC in rlva.trackedObjectIds())

        val _ = rlva.processCommand(objA, "ObjA", "@notify:4012=add", ownerId = ownerId)
        assertTrue(rlva.retainObjects(setOf(objB)))
        assertFalse(objA in rlva.trackedObjectIds())
        assertTrue(objB in rlva.trackedObjectIds())

        rlva.clearAll()
        assertTrue(rlva.trackedObjectIds().isEmpty())
        assertTrue(rlva.processCommand(objA, "ObjA", "@tplm=n", ownerId = ownerId).isEmpty())
    }

    @Test
    fun messageSyncHandlerDispatchesNotifyEffectsForCommandsAndKilledObjects() = runBlocking {
        FakeSim("NotifySim", 1000, 1001).use { sim ->
            val scope = liveIoTestScope()
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 77,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = sim.gridX * 256,
                    regionY = sim.gridY * 256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val _ = session.region.awaitState(what = "NotifySim region") { it?.name == "NotifySim" }
                session.setRlvaEnabled(true)
                session.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY)

                val collarId = UUID.randomUUID()
                val worldLockerId = UUID.randomUUID()
                val worldLockerLocalId = 9001L
                val unrelatedPrimId = UUID.randomUUID()
                val unrelatedPrimLocalId = 9002L

                session.scene.putForTest(
                    SimObject(
                        localId = worldLockerLocalId,
                        fullId = worldLockerId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        attachmentPoint = 0,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = unrelatedPrimLocalId,
                        fullId = unrelatedPrimId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        attachmentPoint = 0,
                    ),
                )

                // Collar subscribes to filtered channel 5555 (tp) and unfiltered channel 6666.
                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        ownerSayPacket("Collar", collarId, sim.agent, "@notify:5555;tp=add,notify:6666=add"),
                        reliable = true,
                    ),
                )
                val _ = session.rlvaAuditLog.awaitState(what = "2 @notify audit entries") { it.size >= 2 }

                // World object applies @tplm=n and @fly=n.
                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        ownerSayPacket("Trap Prim", worldLockerId, sim.agent, "@tplm=n,fly=n"),
                        reliable = true,
                    ),
                )
                val _ = sim.awaitState(what = "notify ChatFromViewer replies for @tplm=n and @fly=n") {
                    val msgs = decodeChatFromViewerMessages(sim)
                    msgs.takeIf {
                        (5555 to "/tplm=n") in it &&
                            (6666 to "/tplm=n") in it &&
                            (6666 to "/fly=n") in it
                    }
                }
                val afterApply = decodeChatFromViewerMessages(sim)
                assertFalse("Filtered channel 5555 must not receive /fly=n", (5555 to "/fly=n") in afterApply)

                // Killing an unrelated prim with no RLVa restrictions must not emit /clear.
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(unrelatedPrimLocalId).toByteArray(), true))
                // Killing the world locker releases its restrictions and dispatches /clear to unfiltered subscriber 6666.
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(worldLockerLocalId).toByteArray(), true))

                val _ = sim.awaitState(what = "notify /clear dispatched on KillObject") {
                    decodeChatFromViewerMessages(sim).firstOrNull { it == (6666 to "/clear") }
                }
                val finalMsgs = decodeChatFromViewerMessages(sim)
                assertEquals(
                    "Expected exactly one /clear notification (only for the killed locker, not the unrelated prim)",
                    1,
                    finalMsgs.count { it == (6666 to "/clear") },
                )
                assertTrue("World locker restrictions should be released after KillObject", session.rlva.canFly())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
