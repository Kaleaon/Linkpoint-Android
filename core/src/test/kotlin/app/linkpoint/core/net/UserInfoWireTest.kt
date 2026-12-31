package app.linkpoint.core.net

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class UserInfoWireTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val agentId: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val sessionId: UUID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    @Test
    fun messageIdsMatchSecondLifeMessageTemplate() {
        assertEquals(0xFFFF018F.toInt(), Msg.UserInfoRequest)
        assertEquals(399, Msg.UserInfoRequest and 0xFFFF)

        assertEquals(0xFFFF0190.toInt(), Msg.UserInfoReply)
        assertEquals(400, Msg.UserInfoReply and 0xFFFF)

        assertEquals(0xFFFF0191.toInt(), Msg.UpdateUserInfo)
        assertEquals(401, Msg.UpdateUserInfo and 0xFFFF)
    }

    @Test
    fun userInfoRequestEncodesAgentDataBlock() {
        val packet = Messages.userInfoRequest(agentId, sessionId)
        assertEquals(Msg.UserInfoRequest, packet.id)
        assertTrue(packet.reliable)

        val reader = WireReader(packet.body)
        assertEquals(agentId, reader.uuid())
        assertEquals(sessionId, reader.uuid())
        assertEquals(0, reader.remaining)
    }

    @Test
    fun updateUserInfoEncodesAgentDataAndUserDataBlocks() {
        val packet = Messages.updateUserInfo(
            agentId = agentId,
            sessionId = sessionId,
            imViaEmail = true,
            directoryVisibility = "hidden",
        )
        assertEquals(Msg.UpdateUserInfo, packet.id)
        assertTrue(packet.reliable)

        val reader = WireReader(packet.body)
        assertEquals(agentId, reader.uuid())
        assertEquals(sessionId, reader.uuid())
        assertTrue(reader.bool())
        assertEquals("hidden", reader.str1())
        assertEquals(0, reader.remaining)

        val packetPublic = Messages.updateUserInfo(
            agentId = agentId,
            sessionId = sessionId,
            imViaEmail = false,
            directoryVisibility = "all",
        )
        val publicReader = WireReader(packetPublic.body)
        assertEquals(agentId, publicReader.uuid())
        assertEquals(sessionId, publicReader.uuid())
        assertFalse(publicReader.bool())
        assertEquals("all", publicReader.str1())
        assertEquals(0, publicReader.remaining)
    }

    @Test
    fun userInfoReplyDecodesImViaEmailDirectoryVisibilityAndEmail() {
        val body = WireWriter()
            .uuid(agentId)
            .bool(true)
            .str1("hidden")
            .str2("resident@example.com")
            .toByteArray()

        val decoded = Messages.parse(Msg.UserInfoReply, body)
        assertTrue("Expected Incoming.UserInfoReply, got $decoded", decoded is Incoming.UserInfoReply)
        val reply = decoded as Incoming.UserInfoReply
        assertEquals(agentId, reply.agentId)
        assertTrue(reply.imViaEmail)
        assertEquals("hidden", reply.directoryVisibility)
        assertEquals("resident@example.com", reply.email)
    }

    @Test
    fun userInfoReplyDecodesDefaultAllVisibilityAndEmptyEmail() {
        val body = WireWriter()
            .uuid(agentId)
            .bool(false)
            .str1("all")
            .str2("")
            .toByteArray()

        val decoded = Messages.parse(Msg.UserInfoReply, body) as Incoming.UserInfoReply
        assertEquals(agentId, decoded.agentId)
        assertFalse(decoded.imViaEmail)
        assertEquals("all", decoded.directoryVisibility)
        assertEquals("", decoded.email)
    }
}
