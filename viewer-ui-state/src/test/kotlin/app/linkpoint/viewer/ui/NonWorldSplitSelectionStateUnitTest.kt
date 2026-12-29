package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class NonWorldSplitSelectionStateUnitTest {

    @Test
    fun chatDetailSelectionListStates_haveDistinctDraftKeysAndReturnEmptyMessages() {
        val localKey = ChatDetailSelection.Local.draftStorageKey()
        val imListKey = ChatDetailSelection.ImList.draftStorageKey()
        val groupListKey = ChatDetailSelection.GroupList.draftStorageKey()

        assertNotEquals(localKey, imListKey)
        assertNotEquals(localKey, groupListKey)
        assertNotEquals(imListKey, groupListKey)

        val chat = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Speaker",
                text = "Hello local",
                timestampMs = 1_000L,
            ),
        )
        assertTrue(
            selectChatDetailMessages(
                selection = ChatDetailSelection.ImList,
                chat = chat,
                conferenceChat = emptyMap(),
                groupChat = emptyMap(),
                selfId = null,
            ).isEmpty(),
        )
        assertTrue(
            selectChatDetailMessages(
                selection = ChatDetailSelection.GroupList,
                chat = chat,
                conferenceChat = emptyMap(),
                groupChat = emptyMap(),
                selfId = null,
            ).isEmpty(),
        )
    }

    @Test
    fun selectedParcelKey_tracksBothTabKeyAndObjectOwnerId() {
        val state = NonWorldSplitSelectionState()
        val ownerA = UUID.randomUUID()
        val ownerB = UUID.randomUUID()

        assertEquals(ParcelDetailSelectionKey("general", null), state.selectedParcelKey)

        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerA)
        val first = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("objects", ownerA), first)

        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerB)
        val second = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("objects", ownerB), second)
        assertNotEquals(first, second)

        state.selectParcelContext(tabKey = "media", objectOwnerId = ownerB)
        val third = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("media", ownerB), third)
        assertNotEquals(second, third)

        state.selectRadarAvatar(ownerA)
        assertEquals(ownerA, state.selectedRadarAvatarId)

        state.clearAll()
        assertEquals(ParcelDetailSelectionKey("general", null), state.selectedParcelKey)
        assertNull(state.selectedRadarAvatarId)
    }
}
