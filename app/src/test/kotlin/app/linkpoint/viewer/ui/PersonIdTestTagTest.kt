package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class PersonIdTestTagTest {
    @Test
    fun nilUuidPersonGetsNoIdDerivedTag() {
        assertNull(personIdTestTag("group_roster_row", UUID(0L, 0L)))
        assertNull(personIdTestTag("group_roster_eject", UUID(0L, 0L)))
        assertNull(personIdTestTag("voice_moderate_speaker", UUID(0L, 0L)))
    }

    @Test
    fun realPersonIdKeepsExactPreviousTag() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        assertEquals(
            "group_roster_row_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("group_roster_row", id),
        )
        assertEquals(
            "voice_moderate_speaker_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("voice_moderate_speaker", id),
        )
    }

    @Test
    fun compositeTagOmitsWholeTagForNilUuid() {
        assertNull(personIdTestTag("friend_set_badge", UUID(0L, 0L), "set-1"))
        assertNull(personIdTestTag("radar_set_badge", UUID(0L, 0L), "set-1"))
    }

    @Test
    fun compositeTagKeepsExactPreviousTagForRealId() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        assertEquals(
            "friend_set_badge_123e4567-e89b-12d3-a456-426614174000_set-1",
            personIdTestTag("friend_set_badge", id, "set-1"),
        )
        assertEquals(
            "friend_row_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("friend_row", id),
        )
        assertEquals(
            "radar_row_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("radar_row", id),
        )
    }

    @Test
    fun recentAndGridSearchTagsOmitNilUuid() {
        assertNull(personIdTestTag("recent_person_row", UUID(0L, 0L)))
        assertNull(personIdTestTag("recent_detail_block", UUID(0L, 0L)))
        assertNull(personIdTestTag("grid_search_people_row", UUID(0L, 0L)))
    }

    @Test
    fun recentAndGridSearchTagsKeepExactPreviousTagForRealId() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        assertEquals(
            "recent_person_row_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("recent_person_row", id),
        )
        assertEquals(
            "recent_detail_report_abuse_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("recent_detail_report_abuse", id),
        )
        assertEquals(
            "grid_search_people_im_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("grid_search_people_im", id),
        )
    }

    @Test
    fun chatComposeAndConferenceTagsOmitNilUuid() {
        assertNull(personIdTestTag("im_compose_resident_row", UUID(0L, 0L)))
        assertNull(personIdTestTag("im_compose_online_dot", UUID(0L, 0L)))
        assertNull(personIdTestTag("conference_picker_row", UUID(0L, 0L)))
        assertNull(personIdTestTag("conference_picker_selected_chip", UUID(0L, 0L)))
    }

    @Test
    fun chatComposeAndConferenceTagsKeepExactPreviousTagForRealId() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        assertEquals(
            "im_compose_resident_row_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("im_compose_resident_row", id),
        )
        assertEquals(
            "conference_picker_row_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("conference_picker_row", id),
        )
        assertEquals(
            "conference_picker_selected_chip_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("conference_picker_selected_chip", id),
        )
    }

    @Test
    fun friendDetailAndContactTagsOmitNilUuid() {
        assertNull(personIdTestTag("friend_im", UUID(0L, 0L)))
        assertNull(personIdTestTag("friend_remove", UUID(0L, 0L)))
        assertNull(personIdTestTag("add_contact_candidate", UUID(0L, 0L)))
        assertNull(personIdTestTag("contact_set_member_toggle", UUID(0L, 0L)))
        assertNull(personIdTestTag("teleport_rally_member", UUID(0L, 0L)))
    }

    @Test
    fun friendDetailAndContactTagsKeepExactPreviousTagForRealId() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        assertEquals(
            "friend_im_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("friend_im", id),
        )
        assertEquals(
            "add_contact_candidate_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("add_contact_candidate", id),
        )
        assertEquals(
            "teleport_rally_member_123e4567-e89b-12d3-a456-426614174000",
            personIdTestTag("teleport_rally_member", id),
        )
    }

    @Test
    fun groupSurfaceTagsOmitNilUuid() {
        assertNull(groupIdTestTag("group_thread_chip", UUID(0L, 0L)))
        assertNull(groupIdTestTag("group_thread_chip_unread", UUID(0L, 0L)))
        assertNull(groupIdTestTag("group_thread_overflow", UUID(0L, 0L)))
        assertNull(groupIdTestTag("roles_group_chip", UUID(0L, 0L)))
        assertNull(groupIdTestTag("build_group_option", UUID(0L, 0L)))
        assertNull(groupIdTestTag("profile_group_invite_group", UUID(0L, 0L)))
    }

    @Test
    fun groupSurfaceTagsKeepExactPreviousTagForRealId() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        assertEquals(
            "group_thread_chip_123e4567-e89b-12d3-a456-426614174000",
            groupIdTestTag("group_thread_chip", id),
        )
        assertEquals(
            "group_thread_overflow_123e4567-e89b-12d3-a456-426614174000",
            groupIdTestTag("group_thread_overflow", id),
        )
        assertEquals(
            "profile_group_invite_group_123e4567-e89b-12d3-a456-426614174000",
            groupIdTestTag("profile_group_invite_group", id),
        )
    }

    @Test
    fun roleTagsKeepNilUuidForEveryoneRole() {
        val nil = UUID(0L, 0L)
        assertEquals(
            "group_assign_role_switch_00000000-0000-0000-0000-000000000000",
            roleIdTestTag("group_assign_role_switch", nil),
        )
        assertEquals(
            "group_role_row_00000000-0000-0000-0000-000000000000",
            roleIdTestTag("group_role_row", nil),
        )
        assertEquals(
            "profile_group_invite_role_00000000-0000-0000-0000-000000000000",
            roleIdTestTag("profile_group_invite_role", nil),
        )
    }

    @Test
    fun roleTagsKeepExactPreviousTagForRealId() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        assertEquals(
            "group_role_card_123e4567-e89b-12d3-a456-426614174000",
            roleIdTestTag("group_role_card", id),
        )
        assertEquals(
            "group_roles_title_123e4567-e89b-12d3-a456-426614174000",
            roleIdTestTag("group_roles_title", id),
        )
    }

    @Test
    fun nilStringContactIdGetsNoTag() {
        assertNull(contactIdTestTag("contact_im", "00000000-0000-0000-0000-000000000000"))
        assertNull(contactIdTestTag("contact_edit", "00000000-0000-0000-0000-000000000000"))
        assertNull(contactIdTestTag("contact_delete", ""))
        assertNull(contactIdTestTag("contact_open_profile", "  "))
    }

    @Test
    fun nilStringContactCompositeTagOmitsWholeTag() {
        assertNull(contactIdTestTag("contact_set_badge", "00000000-0000-0000-0000-000000000000", "set-1"))
    }

    @Test
    fun realContactIdStringKeepsExactPreviousTag() {
        assertEquals(
            "contact_im_123e4567-e89b-12d3-a456-426614174000",
            contactIdTestTag("contact_im", "123e4567-e89b-12d3-a456-426614174000"),
        )
        assertEquals(
            "contact_set_badge_123e4567-e89b-12d3-a456-426614174000_set-1",
            contactIdTestTag("contact_set_badge", "123e4567-e89b-12d3-a456-426614174000", "set-1"),
        )
        // A legacy non-UUID key is still the contact's unique local identity.
        assertEquals("contact_edit_legacy-key", contactIdTestTag("contact_edit", "legacy-key"))
    }

    @Test
    fun nilStringContactHasNoAgentIdentity() {
        assertNull(contactIdentityUuid("00000000-0000-0000-0000-000000000000"))
        assertNull(contactIdentityUuid(""))
        assertNull(contactIdentityUuid("  "))
        // A legacy non-UUID key is a local identity only, never an agent.
        assertNull(contactIdentityUuid("legacy-key"))
    }

    @Test
    fun realContactIdStringKeepsAgentIdentity() {
        assertEquals(
            UUID.fromString("123e4567-e89b-12d3-a456-426614174000"),
            contactIdentityUuid("123e4567-e89b-12d3-a456-426614174000"),
        )
        assertEquals(UUID(0L, 1L), contactIdentityUuid("00000000-0000-0000-0000-000000000001"))
    }

    @Test
    fun partiallyZeroUuidIsNotNil() {
        assertEquals(
            "group_roster_block_00000000-0000-0000-0000-000000000001",
            personIdTestTag("group_roster_block", UUID(0L, 1L)),
        )
        assertEquals(
            "group_roster_block_00000000-0000-0001-0000-000000000000",
            personIdTestTag("group_roster_block", UUID(1L, 0L)),
        )
    }
}
