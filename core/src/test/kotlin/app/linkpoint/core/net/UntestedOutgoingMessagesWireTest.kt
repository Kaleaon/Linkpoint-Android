package app.linkpoint.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Wire-layout coverage for outgoing Second Life UDP messages whose builders in
 * [Messages] had no test reference at all (audit 2026-12-25: 16 `Msg.*` ids used
 * in main were never named in tests; the incoming Transfer/Image family is
 * exercised indirectly through its server-side builders, leaving these 11
 * client builders uncovered).
 *
 * Field order and types follow the official `message_template.msg` (the same
 * source [Msg] numbers are taken from): every message below starts with
 * `AgentData { AgentID LLUUID, SessionID LLUUID }`, then the blocks noted per
 * test. All are Low-frequency, reliable, and not zero-coded in this client.
 */
class UntestedOutgoingMessagesWireTest {

    private val agentId: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val sessionId: UUID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val targetId: UUID = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef")

    private fun reader(packet: Outgoing, expectedMsg: Int, expectedLow: Int): WireReader {
        assertEquals(expectedMsg, packet.id)
        // Low frequency: 0xFFFF0000 | number (message_template.msg).
        assertEquals(expectedLow, packet.id and 0xFFFF)
        assertTrue(packet.reliable)
        val r = WireReader(packet.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        return r
    }

    @Test
    fun objectDeselectEncodesVariableLocalIdBlock() {
        // ObjectDeselect (Low 111): ObjectData[Variable] { ObjectLocalID U32 }
        val r = reader(Messages.objectDeselect(agentId, sessionId, listOf(7L, 0xFFFF_FFFFL)), Msg.ObjectDeselect, 111)
        assertEquals(2, r.u8())
        assertEquals(7L, r.u32())
        assertEquals(0xFFFF_FFFFL, r.u32())
        assertEquals(0, r.remaining)
    }

    @Test
    fun objectDeselectRejectsEmptyAndOversizedBlocks() {
        assertThrows(IllegalArgumentException::class.java) {
            Messages.objectDeselect(agentId, sessionId, emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            Messages.objectDeselect(agentId, sessionId, List(256) { it.toLong() })
        }
    }

    @Test
    fun objectDelinkEncodesVariableLocalIdBlock() {
        // ObjectDelink (Low 116): ObjectData[Variable] { ObjectLocalID U32 }
        val r = reader(Messages.objectDelink(agentId, sessionId, listOf(42L)), Msg.ObjectDelink, 116)
        assertEquals(1, r.u8())
        assertEquals(42L, r.u32())
        assertEquals(0, r.remaining)
        assertThrows(IllegalArgumentException::class.java) {
            Messages.objectDelink(agentId, sessionId, emptyList())
        }
    }

    @Test
    fun objectDescriptionTruncatesTo127Chars() {
        // ObjectDescription (Low 108): ObjectData[1] { ObjectLocalID U32, Description Variable 1 }
        val r = reader(
            Messages.objectDescription(agentId, sessionId, 99L, "d".repeat(200)),
            Msg.ObjectDescription,
            108,
        )
        assertEquals(1, r.u8())
        assertEquals(99L, r.u32())
        assertEquals("d".repeat(127), r.str1())
        assertEquals(0, r.remaining)
    }

    @Test
    fun objectSaleInfoEncodesSaleTypeAndPrice() {
        // ObjectSaleInfo (Low 106): ObjectData[1] { ObjectLocalID U32, SaleType U8, SalePrice S32 }
        val r = reader(Messages.objectSaleInfo(agentId, sessionId, 5L, saleType = 1, salePrice = 250), Msg.ObjectSaleInfo, 106)
        assertEquals(1, r.u8())
        assertEquals(5L, r.u32())
        assertEquals(1, r.u8())
        assertEquals(250, r.s32())
        assertEquals(0, r.remaining)
    }

    @Test
    fun declineFriendshipEncodesTransactionId() {
        // DeclineFriendship (Low 298): TransactionBlock { TransactionID LLUUID }
        val r = reader(Messages.declineFriendship(agentId, sessionId, targetId), Msg.DeclineFriendship, 298)
        assertEquals(targetId, r.uuid())
        assertEquals(0, r.remaining)
    }

    @Test
    fun parcelAccessListRequestEncodesSequenceFlagsLocalId() {
        // ParcelAccessListRequest (Low 215): Data { SequenceID S32, Flags U32, LocalID S32 }
        // Flags: AL_ACCESS = 1 (allowed), AL_BAN = 2 (banned) in message_template.msg.
        val r = reader(
            Messages.parcelAccessListRequest(agentId, sessionId, localId = 1234, flags = 2L, sequenceId = 9),
            Msg.ParcelAccessListRequest,
            215,
        )
        assertEquals(9, r.s32())
        assertEquals(2L, r.u32())
        assertEquals(1234, r.s32())
        assertEquals(0, r.remaining)
    }

    @Test
    fun parcelReclaimEncodesLocalId() {
        // ParcelReclaim (Low 208): Data { LocalID S32 }
        val r = reader(Messages.parcelReclaim(agentId, sessionId, localId = -3), Msg.ParcelReclaim, 208)
        assertEquals(-3, r.s32())
        assertEquals(0, r.remaining)
    }

    @Test
    fun avatarNotesUpdateEncodesTargetAndNotes() {
        // AvatarNotesUpdate (Low 177): Data { TargetID LLUUID, Notes Variable 2 }
        val r = reader(
            Messages.avatarNotesUpdate(agentId, sessionId, targetId, "met at the sandbox"),
            Msg.AvatarNotesUpdate,
            177,
        )
        assertEquals(targetId, r.uuid())
        assertEquals("met at the sandbox", r.str2())
        assertEquals(0, r.remaining)
    }

    @Test
    fun pickDeleteEncodesPickId() {
        // PickDelete (Low 186): Data { PickID LLUUID }
        val r = reader(Messages.pickDelete(agentId, sessionId, targetId), Msg.PickDelete, 186)
        assertEquals(targetId, r.uuid())
        assertEquals(0, r.remaining)
    }

    @Test
    fun groupProfileRequestEncodesGroupId() {
        // GroupProfileRequest (Low 351): GroupData { GroupID LLUUID }
        val r = reader(Messages.groupProfileRequest(agentId, sessionId, targetId), Msg.GroupProfileRequest, 351)
        assertEquals(targetId, r.uuid())
        assertEquals(0, r.remaining)
    }

    @Test
    fun groupNoticeRequestEncodesNoticeId() {
        // GroupNoticeRequest (Low 60): Data { GroupNoticeID LLUUID }
        val r = reader(Messages.groupNoticeRequest(agentId, sessionId, targetId), Msg.GroupNoticeRequest, 60)
        assertEquals(targetId, r.uuid())
        assertEquals(0, r.remaining)
    }
}
