package app.linkpoint.core

import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupRoleUpdateAction
import app.linkpoint.core.model.GroupRoleUpdateType
import app.linkpoint.core.model.ParcelGroupPowers
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.WireReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Verifies all 49 editable [GroupPowers] bit constants plus bit 47 (`GP_MEMBER_VISIBLE_IN_DIR`)
 * against Official Second Life Viewer `roles_constants.h` bit positions, and verifies full 64-bit
 * serialization through [Messages.groupRoleUpdate].
 */
class GroupPowersMatrixTest {

    @Test
    fun all49EditableBitsAndBit47MatchOfficialRolesConstants() {
        val editableBits: List<Pair<Int, Long>> = listOf(
            1 to GroupPowers.MEMBER_INVITE,
            2 to GroupPowers.MEMBER_EJECT,
            3 to GroupPowers.MEMBER_OPTIONS,
            4 to GroupPowers.ROLE_CREATE,
            5 to GroupPowers.ROLE_DELETE,
            6 to GroupPowers.ROLE_PROPERTIES,
            7 to GroupPowers.ROLE_ASSIGN_MEMBER_LIMITED,
            8 to GroupPowers.ROLE_ASSIGN_MEMBER,
            9 to GroupPowers.ROLE_REMOVE_MEMBER,
            10 to GroupPowers.ROLE_CHANGE_ACTIONS,
            11 to GroupPowers.GROUP_CHANGE_IDENTITY,
            12 to GroupPowers.GP_LAND_DEED,
            13 to GroupPowers.GP_LAND_RELEASE,
            14 to GroupPowers.GP_LAND_SET_SALE_INFO,
            15 to GroupPowers.GP_LAND_DIVIDE_JOIN,
            16 to GroupPowers.GP_SESSION_JOIN,
            17 to GroupPowers.GP_LAND_FIND_PLACES,
            18 to GroupPowers.GP_LAND_CHANGE_IDENTITY,
            19 to GroupPowers.GP_LAND_SET_LANDING_POINT,
            20 to GroupPowers.GP_LAND_CHANGE_MEDIA,
            21 to GroupPowers.GP_LAND_EDIT,
            22 to GroupPowers.GP_LAND_OPTIONS,
            23 to GroupPowers.GP_LAND_ALLOW_EDIT_LAND,
            24 to GroupPowers.GP_LAND_ALLOW_FLY,
            25 to GroupPowers.GP_LAND_ALLOW_CREATE,
            26 to GroupPowers.GP_LAND_ALLOW_LANDMARK,
            27 to GroupPowers.GP_SESSION_VOICE,
            28 to GroupPowers.GP_LAND_ALLOW_SET_HOME,
            29 to GroupPowers.GP_LAND_MANAGE_ALLOWED,
            30 to GroupPowers.GP_LAND_MANAGE_BANNED,
            31 to GroupPowers.GP_LAND_MANAGE_PASSES,
            32 to GroupPowers.GP_LAND_ADMIN,
            33 to GroupPowers.GP_LAND_RETURN_GROUP_SET,
            34 to GroupPowers.GP_LAND_RETURN_NON_GROUP,
            35 to GroupPowers.GP_LAND_GARDENING,
            36 to GroupPowers.GP_OBJECT_DEED,
            37 to GroupPowers.SESSION_MODERATE,
            38 to GroupPowers.GP_OBJECT_MANIPULATE,
            39 to GroupPowers.GP_OBJECT_SET_SALE,
            40 to GroupPowers.GP_ACCOUNTING_ACCOUNTABLE,
            41 to GroupPowers.GP_LAND_ALLOW_HOLD_EVENT,
            42 to GroupPowers.NOTICES_SEND,
            43 to GroupPowers.NOTICES_RECEIVE,
            46 to GroupPowers.GP_LAND_ALLOW_ENVIRONMENT,
            48 to GroupPowers.GP_LAND_RETURN_GROUP_OWNED,
            49 to GroupPowers.GP_EXPERIENCE_ADMIN,
            50 to GroupPowers.GP_EXPERIENCE_CREATOR,
            51 to GroupPowers.GROUP_BAN_ACCESS,
            52 to GroupPowers.GP_SESSION_POST_LINKS,
        )

        assertEquals(49, editableBits.size)
        var combined = 0L
        editableBits.forEach { (bitPosition, constant) ->
            assertEquals("Bit $bitPosition mismatch", 1L shl bitPosition, constant)
            assertEquals("Duplicate bit at position $bitPosition", 0L, combined and constant)
            combined = combined or constant
        }
        assertEquals(49, java.lang.Long.bitCount(combined))
        assertEquals(combined, GroupPowers.ALL_EDITABLE_POWERS_MASK)

        // Bit 47 (GP_MEMBER_VISIBLE_IN_DIR) is distinct from bit 51 (GROUP_BAN_ACCESS) and non-editable.
        assertEquals(1L shl 47, GroupPowers.GP_MEMBER_VISIBLE_IN_DIR)
        assertNotEquals(GroupPowers.GP_MEMBER_VISIBLE_IN_DIR, GroupPowers.GROUP_BAN_ACCESS)
        assertFalse(GroupPowers.hasPower(GroupPowers.ALL_EDITABLE_POWERS_MASK, GroupPowers.GP_MEMBER_VISIBLE_IN_DIR))
        assertFalse(GroupPowers.hasPower(GroupPowers.GP_MEMBER_VISIBLE_IN_DIR, GroupPowers.GROUP_BAN_ACCESS))
        assertFalse(GroupPowers.hasPower(GroupPowers.ALL_EDITABLE_POWERS_MASK, 1L shl 44))
        assertFalse(GroupPowers.hasPower(GroupPowers.ALL_EDITABLE_POWERS_MASK, 1L shl 45))

        // ParcelGroupPowers mirrors remain identical to GroupPowers.
        assertEquals(ParcelGroupPowers.LAND_CHANGE_IDENTITY, GroupPowers.GP_LAND_CHANGE_IDENTITY)
        assertEquals(ParcelGroupPowers.LAND_RETURN_GROUP_OWNED, GroupPowers.GP_LAND_RETURN_GROUP_OWNED)
        assertEquals(ParcelGroupPowers.SESSION_MODERATOR, GroupPowers.SESSION_MODERATE)
    }

    @Test
    fun groupRoleUpdateSerializesFull64BitPowersMaskIncludingHighBits() {
        val agentId = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val sessionId = UUID.fromString("10000000-0000-0000-0000-000000000002")
        val groupId = UUID.fromString("10000000-0000-0000-0000-000000000003")
        val roleId = UUID.fromString("10000000-0000-0000-0000-000000000004")

        val mask = GroupPowers.GP_SESSION_JOIN or
            GroupPowers.GP_LAND_FIND_PLACES or
            GroupPowers.GP_SESSION_VOICE or
            GroupPowers.GP_LAND_GARDENING or
            GroupPowers.GP_OBJECT_MANIPULATE or
            GroupPowers.GP_OBJECT_SET_SALE or
            GroupPowers.GP_LAND_ALLOW_HOLD_EVENT or
            GroupPowers.GP_LAND_ALLOW_ENVIRONMENT or
            GroupPowers.GP_MEMBER_VISIBLE_IN_DIR or
            GroupPowers.GP_EXPERIENCE_ADMIN or
            GroupPowers.GP_EXPERIENCE_CREATOR or
            GroupPowers.GP_SESSION_POST_LINKS

        val outgoing = Messages.groupRoleUpdate(
            agentId = agentId,
            sessionId = sessionId,
            groupId = groupId,
            actions = listOf(
                GroupRoleUpdateAction(
                    roleId = roleId,
                    name = "Experience Ops",
                    description = "Full 64-bit role",
                    title = "Operator",
                    powers = mask,
                    updateType = GroupRoleUpdateType.UPDATE_ALL,
                ),
            ),
        )

        val reader = WireReader(outgoing.body)
        assertEquals(agentId, reader.uuid())
        assertEquals(sessionId, reader.uuid())
        assertEquals(groupId, reader.uuid())
        assertEquals(1, reader.u8())
        assertEquals(roleId, reader.uuid())
        assertEquals("Experience Ops", reader.str1())
        assertEquals("Full 64-bit role", reader.str1())
        assertEquals("Operator", reader.str1())
        val serializedPowers = reader.u64()
        assertEquals(mask, serializedPowers)
        assertTrue(GroupPowers.hasPower(serializedPowers, GroupPowers.GP_SESSION_POST_LINKS))
        assertTrue(GroupPowers.hasPower(serializedPowers, GroupPowers.GP_MEMBER_VISIBLE_IN_DIR))
        assertEquals(GroupRoleUpdateType.UPDATE_ALL.code, reader.u8())
    }
}
