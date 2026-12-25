package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class ChatLogStoreIcExportTest {

    @Test
    fun isOocMessageDetectsDoubleParensAndDoubleBracketsOnly() {
        assertTrue(ChatLogStore.isOocMessage("(( Ready for the tavern scene? ))"))
        assertTrue(ChatLogStore.isOocMessage("  [[ brb grabbing tea ]]  "))
        assertFalse(ChatLogStore.isOocMessage("/me adjusts her silver cloak."))
        assertFalse(ChatLogStore.isOocMessage("Look down the alley."))
        assertFalse(ChatLogStore.isOocMessage("(single paren note)"))
        assertFalse(ChatLogStore.isOocMessage("She smiles ((ooc trailing note))"))
    }

    @Test
    fun loadWindowAndExportPlainTextFilterIcOnlyAndTimestampRangeWithoutMutatingStore() {
        val dir = Files.createTempDirectory("chat-log-ic-test").toFile()
        try {
            val store = ChatLogStore(File(dir, "chat_logs"))
            val accountKey = "secondlife_0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

            store.append(accountKey, ChatLogRecord(1_000L, ChatLogStore.CHANNEL_LOCAL, "Local", "Lyra Voss", "/me adjusts her silver cloak.", true))
            store.append(accountKey, ChatLogRecord(2_000L, ChatLogStore.CHANNEL_LOCAL, "Local", "Lyra Voss", "(( Ready for the tavern scene? ))", true))
            store.append(accountKey, ChatLogRecord(3_000L, ChatLogStore.CHANNEL_LOCAL, "Local", "Captain Vance", "[[ Yep, rolling initiative ]]", false))
            store.append(accountKey, ChatLogRecord(4_000L, ChatLogStore.CHANNEL_LOCAL, "Local", "Captain Vance", "Hold there, traveler.", false))
            store.append(accountKey, ChatLogRecord(5_000L, ChatLogStore.CHANNEL_LOCAL, "Local", "Lyra Voss", "I mean no harm.", true))

            // Full window still retains all 5 persisted lines untouched
            val fullWindow = store.loadWindow(accountKey = accountKey, channelKey = ChatLogStore.CHANNEL_LOCAL)
            assertEquals(5, fullWindow.totalStoredCount)
            assertEquals(5, fullWindow.totalMatchingCount)

            // IC-only window excludes (( )) and [[ ]] lines
            val icWindow = store.loadWindow(
                accountKey = accountKey,
                channelKey = ChatLogStore.CHANNEL_LOCAL,
                icOnly = true,
            )
            assertEquals(5, icWindow.totalStoredCount)
            assertEquals(3, icWindow.totalMatchingCount)
            assertEquals(3, icWindow.records.size)
            assertTrue(icWindow.records.none { ChatLogStore.isOocMessage(it.message) })

            // Export with IC-only + timestamp range [2_000L, 4_500L] returns only "Hold there, traveler."
            val out = ByteArrayOutputStream()
            val exportedCount = store.exportPlainText(
                accountKey = accountKey,
                output = out,
                accountLabel = "Lyra Voss",
                channelKey = ChatLogStore.CHANNEL_LOCAL,
                channelLabel = "Local",
                icOnly = true,
                startTimestampMs = 2_000L,
                endTimestampMs = 4_500L,
            )
            val text = out.toString(Charsets.UTF_8.name())
            assertEquals(1, exportedCount)
            assertTrue(text.contains("IC Only"))
            assertTrue(text.contains("Hold there, traveler."))
            assertFalse(text.contains("Ready for the tavern scene?"))
            assertFalse(text.contains("rolling initiative"))
            assertFalse(text.contains("I mean no harm."))
            assertFalse(text.contains("silver cloak"))
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun capturedExportRejectsDifferentAccountBeforeWritingAnyBytes() {
        val directory = Files.createTempDirectory("chat-export-account").toFile()
        try {
            val store = ChatLogStore(File(directory, "chat_logs"))
            val first = ChatLogAccountScope("account_a", "legacy_a", "First Resident")
            val second = ChatLogAccountScope("account_b", "legacy_b", "Second Resident")
            store.append(first.accountKey, ChatLogRecord(1000L, ChatLogStore.CHANNEL_LOCAL, "Local", "First", "First IC", false))
            store.append(first.accountKey, ChatLogRecord(2000L, ChatLogStore.CHANNEL_LOCAL, "Local", "First", "(( First private OOC ))", false))
            store.append(second.accountKey, ChatLogRecord(1000L, ChatLogStore.CHANNEL_LOCAL, "Local", "Second", "Second private transcript", false))
            val request = ChatLogExportRequest(first, "", ChatLogStore.CHANNEL_LOCAL, "Local", true, null)
            val rejected = ByteArrayOutputStream()
            assertTrue(runCatching { request.write(store, rejected, second) }.isFailure)
            assertEquals(0, rejected.size())
            val output = ByteArrayOutputStream()
            assertEquals(1, request.write(store, output, first))
            val text = output.toString(Charsets.UTF_8.name())
            assertTrue(text.contains("First IC"))
            assertFalse(text.contains("First private OOC"))
            assertFalse(text.contains("Second private transcript"))
        } finally {
            val _ = directory.deleteRecursively()
        }
    }
}
