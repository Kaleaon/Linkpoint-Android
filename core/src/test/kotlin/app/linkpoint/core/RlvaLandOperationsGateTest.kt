package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelPurchaseSubmissionResult
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaLandOperationsGateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `parcel buy and parcel pass purchase block under buy, pay, and interact locks with zero packets or payment notices, then succeed after clear`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-land-buy-test"),
                )
                session.connect(login)
                val _ = session.balance.awaitState(what = "initial balance") { it == 1234 }
                val _ = session.parcel.awaitState(what = "initial parcel") { it != null }

                val parcelOwnerId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
                session._parcel.value = ParcelInfo(
                    localId = 17,
                    name = "Emerald Cove",
                    description = "For sale parcel with passes",
                    areaSqm = 1024,
                    ownerId = parcelOwnerId,
                    maxPrims = 350,
                    totalPrims = 12,
                    musicUrl = "",
                    mediaUrl = "",
                    parcelFlags = ParcelFlags.FOR_SALE or ParcelFlags.USE_PASS_LIST,
                    salePrice = 500,
                    passPrice = 50,
                    passHours = 2f,
                )
                session._estateCovenant.value = EstateCovenantInfo(
                    covenantId = Messages.NULL_UUID,
                    timestamp = 0L,
                    estateName = "Mock Estate",
                    estateOwnerId = parcelOwnerId,
                )

                val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000010")
                session.setRlvaEnabled(true)

                val lockCases = listOf(
                    "@buy=n" to SessionNoticeReason.RlvaBuyRestricted,
                    "@pay=n" to SessionNoticeReason.RlvaPayRestricted,
                    "@interact=n" to SessionNoticeReason.RlvaInteractRestricted,
                )

                for ((command, expectedReason) in lockCases) {
                    val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                    val _ = session.rlva.processCommand(controllerId, "Collar", command)
                    assertEquals(expectedReason, session.rlvaLandPurchaseBlockReason())

                    val packetsBefore = grid.packetsReceived.size
                    val noticesBefore = notices.value.size
                    val paymentsBefore = session.paymentNotices.value.size

                    val buyRes = session.buyCurrentParcel(covenantLoaded = true, covenantAccepted = true)
                    assertEquals(ParcelPurchaseSubmissionResult.BlockedByRlva(expectedReason), buyRes)

                    val passRes = session.buyParcelPass()
                    assertEquals(ParcelPurchaseSubmissionResult.BlockedByRlva(expectedReason), passRes)

                    yield()
                    val forbiddenPackets = grid.packetsReceived.drop(packetsBefore).filter {
                        it == Msg.ParcelBuy || it == Msg.ParcelBuyPass || it == Msg.MoneyBalanceRequest
                    }
                    assertTrue("Expected zero land purchase packets for $command, got $forbiddenPackets", forbiddenPackets.isEmpty())
                    assertEquals("Expected zero PaymentNotice entries for $command", paymentsBefore, session.paymentNotices.value.size)

                    val emittedReasons = notices.value.drop(noticesBefore)
                        .filterIsInstance<ViewerNotice.Error>()
                        .mapNotNull { it.typedReason }
                    assertEquals(listOf(expectedReason, expectedReason), emittedReasons)
                }

                // Clearing RLVa unlocks both parcel buy and parcel pass purchase.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                assertEquals(null, session.rlvaLandPurchaseBlockReason())

                val packetsBeforeClear = grid.packetsReceived.size
                val buyAfterClear = session.buyCurrentParcel(covenantLoaded = true, covenantAccepted = true)
                assertTrue("Expected Sent after @clear, got $buyAfterClear", buyAfterClear is ParcelPurchaseSubmissionResult.Sent)
                val passAfterClear = session.buyParcelPass()
                assertTrue("Expected Sent after @clear, got $passAfterClear", passAfterClear is ParcelPurchaseSubmissionResult.Sent)

                grid.awaitCondition(what = "ParcelBuy and ParcelBuyPass packets after @clear") { g ->
                    val sent = g.packetsReceived.drop(packetsBeforeClear)
                    sent.any { it == Msg.ParcelBuy } && sent.any { it == Msg.ParcelBuyPass }
                }
                val sentAfterClear = grid.packetsReceived.drop(packetsBeforeClear)
                assertTrue("Expected ParcelBuy after @clear", sentAfterClear.any { it == Msg.ParcelBuy })
                assertTrue("Expected ParcelBuyPass after @clear", sentAfterClear.any { it == Msg.ParcelBuyPass })
                assertEquals(2, session.paymentNotices.value.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `terraform, undoTerraform, returnParcelObjects, and returnLandStatTask block under edit and interact locks with zero packets, then succeed after clear`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-land-edit-test"),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                val pillarId = pillar.fullId!!
                val _ = session.parcel.awaitState(what = "initial parcel") { it != null }
                val remoteTaskId = UUID.fromString("cccccccc-0000-4000-8000-000000000099")

                session._parcel.value = ParcelInfo(
                    localId = 21,
                    name = "Builder Sandbox",
                    description = "Owned parcel",
                    areaSqm = 2048,
                    ownerId = session.selfId,
                    maxPrims = 700,
                    totalPrims = 10,
                    musicUrl = "",
                    mediaUrl = "",
                    parcelFlags = ParcelFlags.ALLOW_TERRAFORM,
                )
                session._region.value = RegionInfo(
                    name = "Mock Region",
                    access = 21,
                    handle = 0L,
                )

                assertTrue(session.canManageParcel())
                assertTrue(session.canTerraformCurrentParcel())

                val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000011")
                session.setRlvaEnabled(true)

                val lockCases = listOf(
                    "@edit=n" to SessionNoticeReason.RlvaEditRestricted,
                    "@edit_sec=n" to SessionNoticeReason.RlvaEditRestricted,
                    "@editworld=n" to SessionNoticeReason.RlvaEditRestricted,
                    "@editworld_sec=n" to SessionNoticeReason.RlvaEditRestricted,
                    "@interact=n" to SessionNoticeReason.RlvaInteractRestricted,
                )

                for ((command, expectedReason) in lockCases) {
                    val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                    val _ = session.rlva.processCommand(controllerId, "Collar", command)

                    // canManageParcel stays focused on simulator ownership/group authority while canTerraformCurrentParcel blocks.
                    assertTrue("canManageParcel must remain true for read-only parcel inspection", session.canManageParcel())
                    assertFalse("canTerraformCurrentParcel must be false under $command", session.canTerraformCurrentParcel())

                    val packetsBefore = grid.packetsReceived.size
                    val noticesBefore = notices.value.size

                    assertFalse(session.terraformLand(TerraformAction.RAISE))
                    session.undoTerraform()
                    assertFalse(session.returnParcelObjects(returnType = 8L))
                    assertFalse(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                    assertFalse(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))

                    yield()
                    val forbiddenPackets = grid.packetsReceived.drop(packetsBefore).filter {
                        it == Msg.ModifyLand ||
                            it == Msg.UndoLand ||
                            it == Msg.ParcelReturnObjects ||
                            it == Msg.DeRezObject
                    }
                    assertTrue("Expected zero land edit/return packets for $command, got $forbiddenPackets", forbiddenPackets.isEmpty())

                    val emittedReasons = notices.value.drop(noticesBefore)
                        .filterIsInstance<ViewerNotice.Error>()
                        .mapNotNull { it.typedReason }
                    assertEquals("All 5 blocked land edit operations must emit $expectedReason", 5, emittedReasons.size)
                    assertTrue(emittedReasons.all { it == expectedReason })
                }

                // @editworld_sec=n rejects cross-controller @edit:<uuid>=add and permits same-controller @edit:<uuid>=add.
                val otherControllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000012")
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,editworld_sec=n")
                val _ = session.rlva.processCommand(otherControllerId, "RelayB", "@edit:$remoteTaskId=add,edit:$pillarId=add")
                val packetsBeforeSecExempt = grid.packetsReceived.size
                assertFalse(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                assertFalse(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))
                yield()
                assertTrue(
                    grid.packetsReceived.drop(packetsBeforeSecExempt).none {
                        it == Msg.ParcelReturnObjects || it == Msg.DeRezObject
                    },
                )
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit:$remoteTaskId=add,edit:$pillarId=add")
                val packetsBeforeSecAllow = grid.packetsReceived.size
                assertTrue(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                assertTrue(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))
                grid.awaitCondition(what = "land stat return packets after same-controller @edit:<uuid>=add under @editworld_sec=n") { g ->
                    val sent = g.packetsReceived.drop(packetsBeforeSecAllow)
                    sent.any { it == Msg.ParcelReturnObjects } && sent.any { it == Msg.DeRezObject }
                }

                // Per-object @editobj:<uuid>=n blocks only that estate task while leaving unrelated operations allowed.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                val _ = session.rlva.processCommand(otherControllerId, "RelayB", "@clear")
                val _ = session.rlva.processCommand(controllerId, "Collar", "@editobj:$remoteTaskId=n,editobj:$pillarId=n")
                val packetsBeforeObjLock = grid.packetsReceived.size
                assertFalse(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                assertFalse(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))
                yield()
                assertTrue(
                    grid.packetsReceived.drop(packetsBeforeObjLock).none {
                        it == Msg.ParcelReturnObjects || it == Msg.DeRezObject
                    },
                )

                // Clearing RLVa allows every land edit and object return operation to transmit its packet.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                assertTrue(session.canTerraformCurrentParcel())

                val packetsBeforeClear = grid.packetsReceived.size
                assertTrue(session.terraformLand(TerraformAction.RAISE))
                session.undoTerraform()
                assertTrue(session.returnParcelObjects(returnType = 8L))
                assertTrue(session.returnLandStatTask(taskId = remoteTaskId, parcelLocalId = 21))
                assertTrue(session.returnLandStatTask(taskId = Messages.NULL_UUID, taskLocalId = pillar.localId, parcelLocalId = 21))

                grid.awaitCondition(what = "land edit and return packets after @clear") { g ->
                    val sent = g.packetsReceived.drop(packetsBeforeClear)
                    sent.any { it == Msg.ModifyLand } &&
                        sent.any { it == Msg.UndoLand } &&
                        sent.count { it == Msg.ParcelReturnObjects } >= 2 &&
                        sent.any { it == Msg.DeRezObject }
                }
                val sentAfterClear = grid.packetsReceived.drop(packetsBeforeClear)
                assertTrue("Expected ModifyLand after @clear", sentAfterClear.any { it == Msg.ModifyLand })
                assertTrue("Expected UndoLand after @clear", sentAfterClear.any { it == Msg.UndoLand })
                assertTrue("Expected ParcelReturnObjects after @clear", sentAfterClear.count { it == Msg.ParcelReturnObjects } >= 2)
                assertTrue("Expected DeRezObject after @clear", sentAfterClear.any { it == Msg.DeRezObject })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
