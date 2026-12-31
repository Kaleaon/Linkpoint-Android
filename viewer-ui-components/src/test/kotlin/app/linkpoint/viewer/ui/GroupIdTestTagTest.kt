package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class GroupIdTestTagTest {
    @Test
    fun nilUuidGroupGetsNoIdDerivedTag() {
        assertNull(groupIdTestTag("group_name", UUID(0L, 0L)))
        assertNull(groupIdTestTag("group_chat_item", UUID(0L, 0L)))
    }

    @Test
    fun realGroupIdKeepsExactPreviousTag() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        assertEquals("group_name_123e4567-e89b-12d3-a456-426614174000", groupIdTestTag("group_name", id))
        assertEquals(
            "group_chat_item_123e4567-e89b-12d3-a456-426614174000",
            groupIdTestTag("group_chat_item", id),
        )
    }

    @Test
    fun partiallyZeroUuidIsNotNil() {
        assertEquals(
            "group_row_00000000-0000-0000-0000-000000000001",
            groupIdTestTag("group_row", UUID(0L, 1L)),
        )
        assertEquals(
            "group_row_00000000-0000-0001-0000-000000000000",
            groupIdTestTag("group_row", UUID(1L, 0L)),
        )
    }
}
