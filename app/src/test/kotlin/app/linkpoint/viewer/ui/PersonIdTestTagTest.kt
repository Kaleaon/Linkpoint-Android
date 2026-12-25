package app.linkpoint.viewer.ui

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
