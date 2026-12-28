package app.linkpoint.viewer.data

import app.linkpoint.core.chat.OocBracketStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RoleplayPersonaCodecTest {

    @Test
    fun encodeAndDecodeRoundTripPreservesAllFieldsAndActiveId() {
        val outfitId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val lyra = RoleplayPersona(
            id = "persona-lyra",
            displayName = "Lyra Voss — Rogue",
            outfitFolderId = outfitId,
            outfitFolderName = "Midnight Cloak",
            aoSetId = "ao-stealth",
            aoSetName = "Stealth Female",
            titlerChannel = 9,
            titlerCommand = "title Lyra Voss",
            defaultChatRange = PersonaChatRange.WHISPER,
            oocBracketStyle = OocBracketStyle.DOUBLE_PAREN,
        )
        val vance = RoleplayPersona(
            id = "persona-vance",
            displayName = "Captain Vance — Guard",
            titlerChannel = -42,
            titlerCommand = "guard on",
            defaultChatRange = PersonaChatRange.SAY,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )
        val input = RoleplayPersonaStoreState(
            activePersonaId = lyra.id,
            personas = listOf(lyra, vance),
        )

        val encoded = RoleplayPersonaCodec.encode(input)
        val decoded = RoleplayPersonaCodec.decode(encoded)

        assertEquals(input, decoded)
    }

    @Test
    fun codecSanitizesZeroTitlerChannelDropsBlankEntriesAndCapsCount() {
        val zeroChannel = RoleplayPersona(
            id = "zero-chan",
            displayName = "Zero Channel",
            titlerChannel = 0,
            titlerCommand = "should not send on channel 0",
        )
        val blankName = RoleplayPersona(
            id = "blank-name",
            displayName = "   ",
        )
        val many = (1..(RoleplayPersonaCodec.MAX_PERSONAS + 10)).map { idx ->
            RoleplayPersona(id = "p-$idx", displayName = "Persona $idx")
        }

        val sanitized = RoleplayPersonaCodec.decode(
            RoleplayPersonaCodec.encode(
                RoleplayPersonaStoreState(
                    activePersonaId = "missing-id",
                    personas = listOf(zeroChannel, blankName),
                ),
            ),
        )
        assertNull(sanitized.activePersonaId)
        assertEquals(1, sanitized.personas.size)
        assertNull(sanitized.personas.single().titlerChannel)
        assertNull(sanitized.personas.single().titlerCommand)

        val capped = RoleplayPersonaCodec.decode(
            RoleplayPersonaCodec.encode(RoleplayPersonaStoreState(personas = many)),
        )
        assertEquals(RoleplayPersonaCodec.MAX_PERSONAS, capped.personas.size)
    }

    @Test
    fun decodeFailsOpenOnCorruptOrUnsupportedPayloads() {
        assertTrue(RoleplayPersonaCodec.decode(null).personas.isEmpty())
        assertTrue(RoleplayPersonaCodec.decode("").personas.isEmpty())
        assertTrue(RoleplayPersonaCodec.decode("not-valid-json").personas.isEmpty())
        assertTrue(RoleplayPersonaCodec.decode("""{"v":999,"personas":[]}""").personas.isEmpty())
    }
}
