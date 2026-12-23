package app.linkpoint.core

import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.land.LandHoldingsController
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.LandRequestError
import app.linkpoint.core.model.resolveLandTypeFromProductSku
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LandHoldingsTest {
    private val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val sessionId = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
    private val groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    @Test
    fun placesQueryAgentOwnedAndProductSkuDecodeRoundTrip() {
        assertEquals(0x08L, Messages.DFQ_AGENT_OWNED)
        val txId = UUID.randomUUID()
        val outgoing = Messages.placesQuery(
            agentId = agentId,
            sessionId = sessionId,
            queryId = Messages.NULL_UUID,
            transactionId = txId,
            queryFlags = Messages.DFQ_AGENT_OWNED,
        )
        assertEquals(Msg.PlacesQuery, outgoing.id)
        assertTrue(outgoing.reliable)
        assertTrue(outgoing.zeroCoded)

        val r = WireReader(outgoing.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(Messages.NULL_UUID, r.uuid())
        assertEquals(txId, r.uuid())
        assertEquals("", r.str1())
        assertEquals(0x08L, r.u32())
        assertEquals(0xFF, r.u8())
        assertEquals("", r.str1())

        val snapshotId = UUID.randomUUID()
        val replyBody = WireWriter()
            .uuid(agentId)
            .uuid(Messages.NULL_UUID)
            .uuid(txId)
            .u8(2)
            .uuid(agentId)
            .str1("Coral Cove Beach")
            .str1("Waterfront mainland parcel")
            .s32(1024)
            .s32(1024)
            .u8(1)
            .f32(256_128f)
            .f32(256_064f)
            .f32(22f)
            .str1("Blake Sea")
            .uuid(snapshotId)
            .f32(12f)
            .s32(0)
            .str1("056")
            .uuid(agentId)
            .str1("Skyline Workshop")
            .str1("Private estate parcel")
            .s32(512)
            .s32(0)
            .u8(0)
            .f32(256_210f)
            .f32(256_044f)
            .f32(300f)
            .str1("Caledon Oxbridge")
            .uuid(Messages.NULL_UUID)
            .f32(0f)
            .s32(0)
            .str1("023")
            .toByteArray()

        val parsed = Messages.parse(Msg.PlacesReply, replyBody) as Incoming.PlacesReply
        assertEquals(Messages.NULL_UUID, parsed.queryId)
        assertEquals(txId, parsed.transactionId)
        assertFalse(parsed.hasMore)
        assertEquals(2, parsed.parcels.size)

        val mainland = parsed.parcels[0]
        assertEquals("Coral Cove Beach", mainland.name)
        assertEquals("056", mainland.productSku)
        assertEquals("Mainland", mainland.landTypeLabel)
        assertEquals(1024, mainland.actualArea)
        assertEquals(1024, mainland.billableArea)

        val estate = parsed.parcels[1]
        assertEquals("Skyline Workshop", estate.name)
        assertEquals("023", estate.productSku)
        assertEquals("Estate", estate.landTypeLabel)
        assertEquals(512, estate.actualArea)
        assertEquals(0, estate.billableArea)
    }

    @Test
    fun resolveLandTypeFromProductSkuMapsKnownAndUnknownValues() {
        assertEquals("Mainland", resolveLandTypeFromProductSku("056"))
        assertEquals("Mainland", resolveLandTypeFromProductSku("066"))
        assertEquals("Estate", resolveLandTypeFromProductSku("023"))
        assertEquals("Homestead", resolveLandTypeFromProductSku("127"))
        assertEquals("OpenSpace", resolveLandTypeFromProductSku("129"))
        assertEquals("CustomGridType", resolveLandTypeFromProductSku("CustomGridType"))
        assertEquals("—", resolveLandTypeFromProductSku(""))
        assertEquals("—", resolveLandTypeFromProductSku("   "))
    }

    @Test
    fun moneyBalanceReplyPreservesSquareMetersCreditAndCommitted() {
        val txId = UUID.randomUUID()
        val shortBody = WireWriter()
            .uuid(agentId)
            .uuid(txId)
            .bool(true)
            .s32(12_500)
            .s32(4096)
            .s32(2560)
            .str1("")
            .toByteArray()

        val shortParsed = Messages.parse(Msg.MoneyBalanceReply, shortBody) as Incoming.MoneyBalance
        assertTrue(shortParsed.success)
        assertEquals(12_500, shortParsed.balance)
        assertEquals(4096, shortParsed.squareMetersCredit)
        assertEquals(2560, shortParsed.squareMetersCommitted)

        val sourceId = UUID.randomUUID()
        val destId = UUID.randomUUID()
        val extendedBody = WireWriter()
            .uuid(agentId)
            .uuid(txId)
            .bool(true)
            .s32(12_000)
            .s32(8192)
            .s32(3072)
            .str1("Paid L$500")
            .s32(5001)
            .uuid(sourceId)
            .bool(false)
            .uuid(destId)
            .bool(false)
            .s32(500)
            .str1("Land purchase")
            .toByteArray()

        val extendedParsed = Messages.parse(Msg.MoneyBalanceReply, extendedBody) as Incoming.MoneyBalance
        assertTrue(extendedParsed.success)
        assertEquals(12_000, extendedParsed.balance)
        assertEquals(8192, extendedParsed.squareMetersCredit)
        assertEquals(3072, extendedParsed.squareMetersCommitted)
        assertEquals(500, extendedParsed.amount)
        assertEquals("Land purchase", extendedParsed.itemDescription)
    }

    @Test
    fun controllerAssemblesMultiPacketPersonalParcelsTierAndGroupContributions() {
        val sentPackets = mutableListOf<Outgoing>()
        var moneyBalanceRequests = 0
        val controller = LandHoldingsController(
            requireConnected = {},
            agentId = { agentId },
            sessionId = { sessionId },
            sendPacket = { sentPackets += it },
            requestMoneyBalance = { moneyBalanceRequests++ },
        )

        val txId = controller.requestMyLand()
        assertEquals(1, sentPackets.size)
        assertEquals(Msg.PlacesQuery, sentPackets.single().id)
        assertEquals(1, moneyBalanceRequests)
        assertTrue(controller.state.value.loading)

        val page1Consumed = controller.onPlacesReply(
            Incoming.PlacesReply(
                queryId = Messages.NULL_UUID,
                transactionId = txId,
                parcels = listOf(
                    GroupParcelInfo(
                        ownerId = agentId,
                        name = "Coral Cove Beach",
                        actualArea = 1024,
                        billableArea = 1024,
                        simName = "Blake Sea",
                        productSku = "056",
                    ),
                ),
                hasMore = true,
            ),
        )
        assertTrue(page1Consumed)
        assertTrue(controller.state.value.loading)
        assertFalse(controller.state.value.complete)
        assertEquals(1, controller.state.value.parcels.size)

        val page2Consumed = controller.onPlacesReply(
            Incoming.PlacesReply(
                queryId = Messages.NULL_UUID,
                transactionId = txId,
                parcels = listOf(
                    GroupParcelInfo(
                        ownerId = agentId,
                        name = "Skyline Workshop",
                        actualArea = 512,
                        billableArea = 0,
                        simName = "Caledon Oxbridge",
                        productSku = "023",
                    ),
                ),
                hasMore = false,
            ),
        )
        assertTrue(page2Consumed)
        assertFalse(controller.state.value.loading)
        assertTrue(controller.state.value.complete)
        assertTrue(controller.state.value.hasReceivedReply)
        assertEquals(2, controller.state.value.parcels.size)
        assertEquals(1536, controller.state.value.totalParcelArea)
        assertEquals(1024, controller.state.value.totalBillableArea)

        controller.onMoneyBalanceTier(squareMetersCredit = 4096, squareMetersCommitted = 2560)
        assertTrue(controller.tier.value.hasReceivedTier)
        assertEquals(4096, controller.tier.value.allowedSqm)
        assertEquals(2560, controller.tier.value.committedSqm)
        assertEquals(1536, controller.tier.value.availableSqm)
        assertEquals(0.625f, controller.tier.value.usageFraction, 0.001f)

        val guildId = UUID.randomUUID()
        val clubId = UUID.randomUUID()
        val zeroId = UUID.randomUUID()
        controller.onGroupsUpdated(
            listOf(
                GroupInfo(id = zeroId, name = "Zero Tier Group", acceptNotices = true, contribution = 0),
                GroupInfo(id = clubId, name = "Bay City Yacht Club", acceptNotices = true, contribution = 512),
                GroupInfo(id = guildId, name = "Builders Guild", acceptNotices = true, contribution = 1024),
            ),
        )
        val contribs = controller.state.value.groupContributions
        assertEquals(2, contribs.size)
        assertEquals(guildId, contribs[0].id)
        assertEquals(clubId, contribs[1].id)
        assertEquals(1536, controller.state.value.totalGroupContribution)
    }

    @Test
    fun placesReplyRoutingKeepsGroupLandAccountingControllerIsolated() {
        val groupSent = mutableListOf<Outgoing>()
        val groupController = GroupLandAccountingController(
            requireConnected = {},
            agentId = { agentId },
            sessionId = { sessionId },
            hasGroupPower = { _, _ -> true },
            sendPacket = { groupSent += it },
            requestAgentDataUpdate = {},
            requestGroupProfile = {},
            onSystemMessage = {},
            maxCachedGroups = 1,
        )
        val personalController = LandHoldingsController(
            requireConnected = {},
            agentId = { agentId },
            sessionId = { sessionId },
            sendPacket = {},
            requestMoneyBalance = {},
        )

        val groupTx = groupController.requestGroupParcels(groupId)
        val personalTx = personalController.requestMyLand()

        fun dispatchPlacesReply(reply: Incoming.PlacesReply) {
            if (!personalController.onPlacesReply(reply)) {
                groupController.onPlacesReply(reply)
            }
        }

        // Group reply must NOT be consumed by personalController and must reach groupController
        dispatchPlacesReply(
            Incoming.PlacesReply(
                queryId = groupId,
                transactionId = groupTx,
                parcels = listOf(
                    GroupParcelInfo(
                        ownerId = groupId,
                        name = "Guild Hall",
                        actualArea = 2048,
                        simName = "Caledon",
                    ),
                ),
                hasMore = false,
            ),
        )

        // Personal reply must be consumed by personalController and must NOT evict groupController's cache (cap = 1)
        dispatchPlacesReply(
            Incoming.PlacesReply(
                queryId = Messages.NULL_UUID,
                transactionId = personalTx,
                parcels = listOf(
                    GroupParcelInfo(
                        ownerId = agentId,
                        name = "Personal Retreat",
                        actualArea = 1024,
                        simName = "Blake Sea",
                        productSku = "056",
                    ),
                ),
                hasMore = false,
            ),
        )

        val groupState = groupController.groupParcels.value[groupId]
        assertNotNull(groupState)
        assertEquals(1, groupState!!.parcels.size)
        assertEquals("Guild Hall", groupState.parcels.single().name)

        val personalState = personalController.state.value
        assertEquals(1, personalState.parcels.size)
        assertEquals("Personal Retreat", personalState.parcels.single().name)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun timeoutSetsErrorAndClearsLoadingWhenNoReplyArrives() = runTest {
        val controller = LandHoldingsController(
            requireConnected = {},
            agentId = { agentId },
            sessionId = { sessionId },
            sendPacket = {},
            requestMoneyBalance = {},
            scope = this,
            requestTimeoutMs = 50L,
        )

        val _ = controller.requestMyLand()
        assertTrue(controller.state.value.loading)
        assertNull(controller.state.value.error)

        advanceTimeBy(100L)
        runCurrent()
        assertFalse(controller.state.value.loading)
        assertEquals(LandRequestError.TimedOut, controller.state.value.error)

        controller.recordError("Not connected")
        assertEquals(LandRequestError.Custom("Not connected"), controller.state.value.error)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun timedOutRefreshAfterPriorLoadPreservesSavedParcelsAndSetsTimedOutError() = runTest {
        val controller = LandHoldingsController(
            requireConnected = {},
            agentId = { agentId },
            sessionId = { sessionId },
            sendPacket = {},
            requestMoneyBalance = {},
            scope = this,
            requestTimeoutMs = 50L,
        )

        // Initial load succeeds with 2 parcels
        val tx1 = controller.requestMyLand()
        assertTrue(
            controller.onPlacesReply(
                Incoming.PlacesReply(
                    queryId = Messages.NULL_UUID,
                    transactionId = tx1,
                    parcels = listOf(
                        GroupParcelInfo(
                            ownerId = agentId,
                            name = "Coral Cove Beach",
                            actualArea = 1024,
                            billableArea = 1024,
                            simName = "Blake Sea",
                            productSku = "056",
                        ),
                        GroupParcelInfo(
                            ownerId = agentId,
                            name = "Skyline Workshop",
                            actualArea = 512,
                            billableArea = 0,
                            simName = "Caledon Oxbridge",
                            productSku = "023",
                        ),
                    ),
                    hasMore = false,
                ),
            ),
        )
        assertTrue(controller.state.value.hasReceivedReply)
        assertTrue(controller.state.value.complete)
        assertEquals(2, controller.state.value.parcels.size)
        assertEquals(1536, controller.state.value.totalParcelArea)
        assertEquals(1024, controller.state.value.totalBillableArea)

        // Refresh times out without receiving any reply for tx2 -> must preserve prior parcels and set TimedOut
        val _ = controller.requestMyLand()
        assertTrue(controller.state.value.loading)
        advanceTimeBy(100L)
        runCurrent()

        val timedOutState = controller.state.value
        assertFalse(timedOutState.loading)
        assertFalse(timedOutState.complete)
        assertEquals(LandRequestError.TimedOut, timedOutState.error)
        assertEquals(2, timedOutState.parcels.size)
        assertEquals(listOf("Coral Cove Beach", "Skyline Workshop"), timedOutState.parcels.map { it.name })
        assertEquals(1536, timedOutState.totalParcelArea)
        assertEquals(1024, timedOutState.totalBillableArea)

        // Partial multi-packet refresh that receives page 1 then times out commits page 1 cleanly
        val tx3 = controller.requestMyLand()
        assertTrue(
            controller.onPlacesReply(
                Incoming.PlacesReply(
                    queryId = Messages.NULL_UUID,
                    transactionId = tx3,
                    parcels = listOf(
                        GroupParcelInfo(
                            ownerId = agentId,
                            name = "Updated Parcel",
                            actualArea = 2048,
                            billableArea = 2048,
                            simName = "Harbor",
                            productSku = "056",
                        ),
                    ),
                    hasMore = true,
                ),
            ),
        )
        advanceTimeBy(100L)
        runCurrent()

        val partialState = controller.state.value
        assertFalse(partialState.loading)
        assertTrue(partialState.complete)
        assertNull(partialState.error)
        assertEquals(listOf("Updated Parcel"), partialState.parcels.map { it.name })
        assertEquals(2048, partialState.totalParcelArea)
        assertEquals(2048, partialState.totalBillableArea)

        // Legitimate empty PlacesReply for an active transaction completes without error and clears parcels
        val tx4 = controller.requestMyLand()
        assertTrue(
            controller.onPlacesReply(
                Incoming.PlacesReply(
                    queryId = Messages.NULL_UUID,
                    transactionId = tx4,
                    parcels = emptyList(),
                    hasMore = true,
                ),
            ),
        )
        advanceTimeBy(100L)
        runCurrent()

        val emptyState = controller.state.value
        assertFalse(emptyState.loading)
        assertTrue(emptyState.complete)
        assertNull(emptyState.error)
        assertTrue(emptyState.parcels.isEmpty())
        assertEquals(0, emptyState.totalParcelArea)
        assertEquals(0, emptyState.totalBillableArea)
    }
}
