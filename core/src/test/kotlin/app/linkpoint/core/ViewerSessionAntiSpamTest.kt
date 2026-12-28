package app.linkpoint.core

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardSpamChannel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ViewerSessionAntiSpamTest {

    private val noopHttp = object : Http {
        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0))

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0))
    }

    @Test
    fun imNewlineBombAndFloodAreDroppedBeforeChatAndNotifications() = runTest {
        var nowMs = 10_000L
        val session = createTestViewerSession(
            http = noopHttp,
            scope = backgroundScope,
            clock = { nowMs },
        )
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { session.selfId },
        )
        session.griefGuard = coordinator

        val spammerId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        // Send newline bomb IM (> 70 newlines) -> dropped before live chat.
        session.onInstantMessage(
            Incoming.InstantMessage(
                fromGroup = false,
                fromAgentId = spammerId,
                toAgentId = UUID.randomUUID(),
                regionId = Messages.NULL_UUID,
                position = FloatArray(3),
                offline = 0,
                dialog = ImDialog.MESSAGE_FROM_AGENT,
                sessionId = spammerId,
                timestamp = 0L,
                fromName = "Spammer Alt",
                message = "\n".repeat(85),
                binaryBucket = ByteArray(0),
            ),
        )
        assertTrue(session.chat.value.isEmpty())
        assertEquals(1, coordinator.state.value.incidents.size)
        assertEquals(GriefGuardAnomalyKind.NEWLINE_FLOOD, coordinator.state.value.incidents.single().reason)
        assertEquals(
            GriefGuardIncidentDetail.NewlineFlood(newlineCount = 85, channel = GriefGuardSpamChannel.IM),
            coordinator.state.value.incidents.single().detail,
        )

        // Subsequent normal IM from the same quarantined source is silently dropped with no duplicate incident.
        nowMs += 100L
        session.onInstantMessage(
            Incoming.InstantMessage(
                fromGroup = false,
                fromAgentId = spammerId,
                toAgentId = UUID.randomUUID(),
                regionId = Messages.NULL_UUID,
                position = FloatArray(3),
                offline = 0,
                dialog = ImDialog.MESSAGE_FROM_AGENT,
                sessionId = spammerId,
                timestamp = 0L,
                fromName = "Spammer Alt",
                message = "Still spamming",
                binaryBucket = ByteArray(0),
            ),
        )
        assertTrue(session.chat.value.isEmpty())
        assertEquals(1, coordinator.state.value.incidents.size)
    }

    @Test
    fun inventoryOfferFloodStopsOfferQueueAndSuppressesDuplicateNotifications() = runTest {
        var nowMs = 20_000L
        val session = createTestViewerSession(
            http = noopHttp,
            scope = backgroundScope,
            clock = { nowMs },
        )
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { session.selfId },
        )
        session.griefGuard = coordinator

        val giverId = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        repeat(12) { idx ->
            nowMs += 100L
            session.onInstantMessage(
                Incoming.InstantMessage(
                    fromGroup = false,
                    fromAgentId = giverId,
                    toAgentId = UUID.randomUUID(),
                    regionId = Messages.NULL_UUID,
                    position = FloatArray(3),
                    offline = 0,
                    dialog = ImDialog.TASK_INVENTORY_OFFERED,
                    sessionId = UUID.randomUUID(),
                    timestamp = 0L,
                    fromName = "Freebie Giver",
                    message = "Item #$idx",
                    binaryBucket = ByteArray(0),
                ),
            )
        }

        // First 9 offers pass; 10th triggers quarantine and 10th..12th are dropped.
        assertEquals(9, session.offers.value.size)
        assertEquals(9, session.notifications.value.size)
        assertEquals(1, coordinator.state.value.incidents.size)
        assertEquals(GriefGuardAnomalyKind.OFFER_FLOOD, coordinator.state.value.incidents.single().reason)
        assertTrue(coordinator.isQuarantined(giverId))

        // Unblock all clears temporary quarantine so legitimate offers resume.
        assertEquals(1, coordinator.unblockAllTemporary())
        assertFalse(coordinator.isQuarantined(giverId))
        nowMs += 3_000L
        session.onInstantMessage(
            Incoming.InstantMessage(
                fromGroup = false,
                fromAgentId = giverId,
                toAgentId = UUID.randomUUID(),
                regionId = Messages.NULL_UUID,
                position = FloatArray(3),
                offline = 0,
                dialog = ImDialog.TASK_INVENTORY_OFFERED,
                sessionId = UUID.randomUUID(),
                timestamp = 0L,
                fromName = "Freebie Giver",
                message = "Recovered Item",
                binaryBucket = ByteArray(0),
            ),
        )
        assertEquals(10, session.offers.value.size)
    }

    @Test
    fun teleportLureFloodQuarantinesOffenderAndBlocksSubsequentLures() = runTest {
        var nowMs = 30_000L
        val session = createTestViewerSession(
            http = noopHttp,
            scope = backgroundScope,
            clock = { nowMs },
        )
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { session.selfId },
        )
        session.griefGuard = coordinator

        val grieferId = UUID.fromString("cccccccc-3333-4333-8333-333333333333")
        repeat(11) { idx ->
            nowMs += 50L
            session.onInstantMessage(
                Incoming.InstantMessage(
                    fromGroup = false,
                    fromAgentId = grieferId,
                    toAgentId = UUID.randomUUID(),
                    regionId = Messages.NULL_UUID,
                    position = FloatArray(3),
                    offline = 0,
                    dialog = ImDialog.LURE_USER,
                    sessionId = UUID.randomUUID(),
                    timestamp = 0L,
                    fromName = "Lure Spammer",
                    message = "Come here #$idx",
                    binaryBucket = ByteArray(0),
                ),
            )
        }

        assertEquals(9, session.offers.value.size)
        assertEquals(1, coordinator.state.value.incidents.size)
        assertEquals(GriefGuardAnomalyKind.TELEPORT_LURE_FLOOD, coordinator.state.value.incidents.single().reason)
    }
}
