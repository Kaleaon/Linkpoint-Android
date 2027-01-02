package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.BuyObjectResult
import app.linkpoint.core.model.PaymentSubmissionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialPutEntry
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
import java.util.concurrent.CopyOnWriteArrayList

class RlvaMaterialAndCommerceGateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingMaterialHttp(
        private val delegate: Http,
    ) : Http {
        val materialPosts = CopyOnWriteArrayList<String>()
        val materialPuts = CopyOnWriteArrayList<String>()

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
            if (url.contains("ModifyMaterialParams")) {
                materialPosts += url
                val okXml = Llsd.toXml(mapOf("success" to true)).toByteArray()
                return HttpResponse(200, okXml)
            }
            return delegate.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
        }

        override suspend fun put(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            if (url.contains("RenderMaterials")) {
                materialPuts += url
                return HttpResponse(200, Llsd.toXml(emptyMap<String, Any?>()).toByteArray())
            }
            return delegate.put(url, body, contentType, headers, timeoutMs, maxResponseBytes)
        }
    }

    private fun injectMaterialCapabilities(session: ViewerSession) {
        session._capabilities.value = session._capabilities.value + mapOf(
            "ModifyMaterialParams" to "http://127.0.0.1:9999/cap/ModifyMaterialParams",
            "RenderMaterials" to "http://127.0.0.1:9999/cap/RenderMaterials",
        )
    }

    @Test
    fun `all six material methods return false, emit RlvaEditRestricted, and send zero HTTP requests when blocked`() = runBlocking {
        MockGrid().start().use { grid ->
            val realHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val spyHttp = RecordingMaterialHttp(realHttp)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(spyHttp, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    realHttp,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-mat-test"),
                )
                session.connect(login)
                injectMaterialCapabilities(session)

                val pillar = session.scene.awaitObject(2L)
                val pillarId = pillar.fullId!!
                val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001")
                val material = GltfMaterial()
                val legacyMat = LegacyMaterial()
                val assetId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")

                session.setRlvaEnabled(true)

                // Queue an update BEFORE locking, then lock via @editworld=n -> flush must reject and clear queue!
                assertTrue(session.queueFaceMaterialModify(pillarId, side = 0, material = material))
                val _ = session.rlva.processCommand(controllerId, "Collar", "@editworld=n")
                assertFalse("flushMaterialUpdates must fail when lock arrives after queueing", session.flushMaterialUpdates())
                assertTrue("No ModifyMaterialParams POST may be sent when blocked", spyHttp.materialPosts.isEmpty())

                // Lifting the lock and flushing again must NOT send the stale previously-queued entry.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                assertTrue(session.flushMaterialUpdates())
                assertTrue("Stale restricted entries must have been cleared on rejected flush", spyHttp.materialPosts.isEmpty())

                // Now lock via @edit=n and verify all 6 material methods return false, emit RlvaEditRestricted, and send 0 HTTP requests.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=n")
                yield()
                val noticesBefore = notices.value.size

                assertFalse(session.queueFaceMaterialModify(pillarId, side = 0, material = material))
                assertFalse(session.queueFaceMaterialApply(pillarId, side = 0, assetId = assetId))
                assertFalse(session.flushMaterialUpdates())
                assertFalse(session.commitFacesMaterialEdit(pillarId, listOf(0, 1), material))
                assertFalse(session.commitLegacyFaceMaterials(pillar.localId, listOf(0), legacyMat))
                assertFalse(
                    session.commitLegacyFaceMaterialsBatch(
                        listOf(LegacyMaterialPutEntry(localId = pillar.localId, face = 0, material = legacyMat)),
                    ),
                )

                assertTrue("Blocked PBR material RPCs must send zero HTTP POSTs", spyHttp.materialPosts.isEmpty())
                assertTrue("Blocked legacy material RPCs must send zero HTTP PUTs", spyHttp.materialPuts.isEmpty())

                yield()
                val newEditNotices = notices.value.drop(noticesBefore)
                    .filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason == SessionNoticeReason.RlvaEditRestricted }
                assertEquals("All 6 blocked material methods must emit RlvaEditRestricted", 6, newEditNotices.size)

                // @interact=n also blocks material commits.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                val _ = session.rlva.processCommand(controllerId, "Collar", "@interact=n")
                assertFalse(session.commitFacesMaterialEdit(pillarId, listOf(0), material))
                assertFalse(session.commitLegacyFaceMaterials(pillar.localId, listOf(0), legacyMat))
                assertTrue(spyHttp.materialPosts.isEmpty())
                assertTrue(spyHttp.materialPuts.isEmpty())

                // Once cleared, both PBR and legacy commits succeed and transmit HTTP requests.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                injectMaterialCapabilities(session)
                assertTrue(session.commitFacesMaterialEdit(pillarId, listOf(0), material))
                assertTrue(session.commitLegacyFaceMaterials(pillar.localId, listOf(0), legacyMat))
                assertEquals(1, spyHttp.materialPosts.size)
                assertEquals(1, spyHttp.materialPuts.size)

                // Batch PBR face commit also enforces RLVa @edit=n and succeeds once cleared.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=n")
                assertEquals(0, session.commitFacesMaterialEditBatch(listOf(pillarId to 0, pillarId to 1), material))
                assertEquals(1, spyHttp.materialPosts.size)
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                assertEquals(2, session.commitFacesMaterialEditBatch(listOf(pillarId to 0, pillarId to 1), material))
                assertEquals(2, spyHttp.materialPosts.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `submitConfirmedPayment, payObject, and buyObjectAsync block with typed notices and send zero UDP packets`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-commerce-test"),
                )
                session.connect(login)
                val _ = session.balance.awaitState(what = "initial balance") { it == 1234 }
                val pillar = session.scene.awaitObject(2L)
                val pillarId = pillar.fullId!!
                val controllerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002")

                session.setRlvaEnabled(true)

                // 1. @pay=n blocks submitConfirmedPayment and payObject with RlvaPayRestricted and sends zero MoneyTransferRequest packets.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@pay=n")
                val packetsBeforePay = grid.packetsReceived.size

                val payRes = session.submitConfirmedPayment(
                    targetId = pillarId,
                    targetName = "Vendor",
                    amount = 10,
                    isResident = false,
                )
                assertEquals(PaymentSubmissionResult.BlockedByRlva(SessionNoticeReason.RlvaPayRestricted), payRes)
                session.payObject(targetId = pillarId, amount = 10, isResident = false)

                yield()
                assertTrue(
                    "Blocked payment must send zero MoneyTransferRequest packets",
                    grid.packetsReceived.drop(packetsBeforePay).none { it == Msg.MoneyTransferRequest },
                )
                val payNotices = notices.value
                    .filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason == SessionNoticeReason.RlvaPayRestricted }
                assertEquals(2, payNotices.size)

                // 2. @buy=n blocks buyObjectAsync with RlvaBuyRestricted and sends zero ObjectBuy packets.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@pay=y,buy=n")
                val packetsBeforeBuy = grid.packetsReceived.size

                val buyRes = session.buyObjectAsync(
                    localId = pillar.localId,
                    saleType = 2,
                    salePrice = 10,
                    objectName = "Vendor",
                    objectId = pillarId,
                )
                assertEquals(BuyObjectResult.BlockedByRlva(SessionNoticeReason.RlvaBuyRestricted), buyRes)

                yield()
                assertTrue(
                    "Blocked buy must send zero ObjectBuy packets",
                    grid.packetsReceived.drop(packetsBeforeBuy).none { it == Msg.ObjectBuy },
                )
                assertTrue(
                    notices.value.filterIsInstance<ViewerNotice.Error>().any {
                        it.typedReason == SessionNoticeReason.RlvaBuyRestricted
                    },
                )

                // 3. @interact=n blocks both payments and purchases with RlvaInteractRestricted.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@buy=y,interact=n")
                val packetsBeforeInteract = grid.packetsReceived.size

                val payInteractRes = session.submitConfirmedPayment(
                    targetId = pillarId,
                    targetName = "Vendor",
                    amount = 10,
                    isResident = false,
                )
                assertEquals(PaymentSubmissionResult.BlockedByRlva(SessionNoticeReason.RlvaInteractRestricted), payInteractRes)

                val buyInteractRes = session.buyObjectAsync(
                    localId = pillar.localId,
                    saleType = 2,
                    salePrice = 10,
                    objectName = "Vendor",
                    objectId = pillarId,
                )
                assertEquals(BuyObjectResult.BlockedByRlva(SessionNoticeReason.RlvaInteractRestricted), buyInteractRes)

                yield()
                val commerceAfterInteract = grid.packetsReceived.drop(packetsBeforeInteract)
                    .filter { it == Msg.MoneyTransferRequest || it == Msg.ObjectBuy }
                assertTrue("Expected zero commerce packets under @interact=n, got $commerceAfterInteract", commerceAfterInteract.isEmpty())
                val interactNotices = notices.value
                    .filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason == SessionNoticeReason.RlvaInteractRestricted }
                assertEquals(2, interactNotices.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
