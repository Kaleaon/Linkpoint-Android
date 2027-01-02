package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.UserInfoError
import app.linkpoint.core.model.UserInfoState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class UserInfoSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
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

    private fun loginResultFor(sim: FakeSim): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Privacy",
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

    private fun buildUserInfoReply(
        agentId: UUID,
        imViaEmail: Boolean,
        directoryVisibility: String,
        email: String,
    ): Outgoing = Outgoing(
        Msg.UserInfoReply,
        WireWriter()
            .uuid(agentId)
            .bool(imViaEmail)
            .str1(directoryVisibility)
            .str2(email)
            .toByteArray(),
        reliable = true,
    )

    @Test
    fun connectSendsUserInfoRequestAndAppliesUserInfoReply() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val session = createTestViewerSession(stubHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val requestDeferred = async {
                withTimeout(5_000L) {
                    sim.inboundPackets.first { (id, _) -> id == Msg.UserInfoRequest }
                }
            }
            session.connect(loginResultFor(sim))

            val (msgId, body) = requestDeferred.await()
            assertEquals(Msg.UserInfoRequest, msgId)
            val reader = WireReader(body)
            assertEquals(sim.agent, reader.uuid())
            assertEquals(session.sessionId, reader.uuid())

            sim.inject(
                buildUserInfoReply(
                    agentId = sim.agent,
                    imViaEmail = true,
                    directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_HIDDEN,
                    email = "resident@example.com",
                ),
            )

            val loaded = session.userInfo.awaitState(what = "UserInfoReply applied") { it.loaded }
            assertTrue(loaded.imViaEmail)
            assertEquals(UserInfoState.DIRECTORY_VISIBILITY_HIDDEN, loaded.directoryVisibility)
            assertTrue(loaded.onlyFriendsOnline)
            assertEquals("resident@example.com", loaded.email)
            assertFalse(loaded.updating)
            assertNull(loaded.lastErrorReason)
            assertTrue(loaded.lastConfirmedAtMs > 0L)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun updateUserInfoPreservesUntouchedFieldAndConfirmsOnReply() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val session = createTestViewerSession(stubHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(loginResultFor(sim))
            sim.inject(
                buildUserInfoReply(
                    agentId = sim.agent,
                    imViaEmail = true,
                    directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_ALL,
                    email = "resident@example.com",
                ),
            )
            val _ = session.userInfo.awaitState(what = "initial UserInfoReply") { it.loaded }

            val updatePacketDeferred = async {
                withTimeout(5_000L) {
                    sim.inboundPackets.first { (id, _) -> id == Msg.UpdateUserInfo }
                }
            }
            val updateCall = async {
                session.updateUserInfo(onlyFriendsOnline = true, timeoutMs = 5_000L)
            }

            val (_, updateBody) = updatePacketDeferred.await()
            val reader = WireReader(updateBody)
            assertEquals(sim.agent, reader.uuid())
            assertEquals(session.sessionId, reader.uuid())
            assertTrue("Untouched IMViaEMail must be preserved", reader.bool())
            assertEquals(UserInfoState.DIRECTORY_VISIBILITY_HIDDEN, reader.str1())

            sim.inject(
                buildUserInfoReply(
                    agentId = sim.agent,
                    imViaEmail = true,
                    directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_HIDDEN,
                    email = "resident@example.com",
                ),
            )

            val result = updateCall.await()
            assertTrue("Expected updateUserInfo to succeed", result.isSuccess)
            val confirmed = result.getOrThrow()
            assertTrue(confirmed.imViaEmail)
            assertTrue(confirmed.onlyFriendsOnline)
            assertEquals("resident@example.com", confirmed.email)
            assertFalse(session.userInfo.value.updating)
            assertNull(session.userInfo.value.lastErrorReason)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun updateUserInfoRevertsStateOnTimeout() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val session = createTestViewerSession(stubHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(loginResultFor(sim))
            sim.inject(
                buildUserInfoReply(
                    agentId = sim.agent,
                    imViaEmail = false,
                    directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_ALL,
                    email = "resident@example.com",
                ),
            )
            val _ = session.userInfo.awaitState(what = "initial UserInfoReply") { it.loaded }

            val result = session.updateUserInfo(imViaEmail = true, timeoutMs = 150L)
            assertTrue("Expected timeout failure", result.isFailure)
            val state = session.userInfo.value
            assertFalse("IMViaEMail must revert on timeout", state.imViaEmail)
            assertFalse("DirectoryVisibility must remain unchanged", state.onlyFriendsOnline)
            assertEquals("resident@example.com", state.email)
            assertFalse(state.updating)
            assertEquals(UserInfoError.Timeout, state.lastErrorReason)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun updateUserInfoFailsWhenDisconnectedAndDisconnectResetsState() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val session = createTestViewerSession(stubHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val disconnectedResult = session.updateUserInfo(onlyFriendsOnline = true)
            assertTrue(disconnectedResult.isFailure)
            assertEquals(UserInfoError.Disconnected, session.userInfo.value.lastErrorReason)

            session.connect(loginResultFor(sim))
            sim.inject(
                buildUserInfoReply(
                    agentId = sim.agent,
                    imViaEmail = true,
                    directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_HIDDEN,
                    email = "resident@example.com",
                ),
            )
            val _ = session.userInfo.awaitState(what = "loaded before disconnect") { it.loaded }

            session.logout()
            assertEquals(UserInfoState(), session.userInfo.value)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }
}
