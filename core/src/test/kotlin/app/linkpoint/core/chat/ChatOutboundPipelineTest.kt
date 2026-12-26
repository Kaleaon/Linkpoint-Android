package app.linkpoint.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatOutboundPipelineTest {

    @Test
    fun applyMuPoseRewritesLeadingColonAndPossessivePoses() {
        assertEquals("/me waves", ChatOutboundPipeline.applyMuPose(":waves"))
        assertEquals("/me's eyes widen", ChatOutboundPipeline.applyMuPose(":'s eyes widen"))
        assertEquals("/me smiles warmly", ChatOutboundPipeline.applyMuPose(":smiles warmly"))
        assertEquals("/me lächelt freundlich", ChatOutboundPipeline.applyMuPose(":lächelt freundlich"))
        assertEquals("/me 微笑むよ", ChatOutboundPipeline.applyMuPose(":微笑むよ"))
    }

    @Test
    fun applyMuPosePreservesSmileysPunctuationDigitsAndShortTokens() {
        val unchanged = listOf(
            ":)",
            ":-D",
            ":P",
            ":/",
            ":3",
            ":o",
            ":D",
            ":-(",
            ":'(",
            ":)))",
            ":---D",
            "::test",
            ":1234",
            ": hello",
            ":hi",
            "hello :waves",
            "",
        )
        for (input in unchanged) {
            assertEquals("Expected '$input' to remain unchanged", input, ChatOutboundPipeline.applyMuPose(input))
        }
    }

    @Test
    fun applyAutoCloseOocClosesUnbalancedDelimitersAndLeavesBalancedUnchanged() {
        assertEquals("((brb))", ChatOutboundPipeline.applyAutoCloseOoc("((brb"))
        assertEquals("[[brb]]", ChatOutboundPipeline.applyAutoCloseOoc("[[brb"))
        assertEquals(
            ":smiles warmly ((brb getting tea))",
            ChatOutboundPipeline.applyAutoCloseOoc(":smiles warmly ((brb getting tea"),
        )
        assertEquals("((first)) ((second))", ChatOutboundPipeline.applyAutoCloseOoc("((first)) ((second"))
        assertEquals("((outer [[inner]]))", ChatOutboundPipeline.applyAutoCloseOoc("((outer [[inner"))
        assertEquals("((hello))", ChatOutboundPipeline.applyAutoCloseOoc("((hello)"))
        assertEquals("[[hello]]", ChatOutboundPipeline.applyAutoCloseOoc("[[hello]"))

        // Balanced and non-OOC inputs remain unchanged
        assertEquals("((already closed))", ChatOutboundPipeline.applyAutoCloseOoc("((already closed))"))
        assertEquals("[[already closed]]", ChatOutboundPipeline.applyAutoCloseOoc("[[already closed]]"))
        assertEquals("((a)) [[b]]", ChatOutboundPipeline.applyAutoCloseOoc("((a)) [[b]]"))
        assertEquals(")) stray close", ChatOutboundPipeline.applyAutoCloseOoc(")) stray close"))
        assertEquals("]] stray close", ChatOutboundPipeline.applyAutoCloseOoc("]] stray close"))
        assertEquals("(single paren", ChatOutboundPipeline.applyAutoCloseOoc("(single paren"))
        assertEquals("[single bracket", ChatOutboundPipeline.applyAutoCloseOoc("[single bracket"))
        assertEquals("plain text", ChatOutboundPipeline.applyAutoCloseOoc("plain text"))
    }

    @Test
    fun splitAtUtf8LimitHandlesBoundaryAsciiWordSplittingAndContinuousTokens() {
        val exactLimit = "a".repeat(ChatOutboundPipeline.MAX_CHAT_UTF8_BYTES)
        assertEquals(listOf(exactLimit), ChatOutboundPipeline.splitAtUtf8Limit(exactLimit))

        // Word-boundary split for long ASCII prose
        val words = (1..260).joinToString(" ") { idx -> "word$idx" }
        assertTrue(words.toByteArray(Charsets.UTF_8).size > ChatOutboundPipeline.MAX_CHAT_UTF8_BYTES)
        val asciiChunks = ChatOutboundPipeline.splitAtUtf8Limit(words)
        assertTrue("Expected multiple chunks for >1023-byte prose", asciiChunks.size >= 2)
        for (chunk in asciiChunks) {
            val bytes = chunk.toByteArray(Charsets.UTF_8).size
            assertTrue("Chunk must be non-empty", chunk.isNotEmpty())
            assertTrue("Chunk exceeded 1023 UTF-8 bytes: $bytes", bytes <= ChatOutboundPipeline.MAX_CHAT_UTF8_BYTES)
        }
        assertEquals(words, asciiChunks.joinToString(" "))

        // Continuous token without whitespace splits cleanly at byte limit
        val continuous = "x".repeat(2_500)
        val continuousChunks = ChatOutboundPipeline.splitAtUtf8Limit(continuous)
        assertEquals(listOf(1023, 1023, 454), continuousChunks.map { it.toByteArray(Charsets.UTF_8).size })
        assertEquals(continuous, continuousChunks.joinToString(""))
    }

    @Test
    fun splitAtUtf8LimitNeverSplitsMultiByteUtf8OrSurrogatePairs() {
        // 1021 ASCII bytes + 4-byte emoji (😀) = 1025 bytes; emoji must move intact to chunk 2
        val nearBoundaryEmoji = "a".repeat(1021) + "\uD83D\uDE00tail"
        val emojiChunks = ChatOutboundPipeline.splitAtUtf8Limit(nearBoundaryEmoji)
        assertEquals(2, emojiChunks.size)
        assertEquals("a".repeat(1021), emojiChunks[0])
        assertEquals("\uD83D\uDE00tail", emojiChunks[1])
        assertEquals(nearBoundaryEmoji, emojiChunks.joinToString(""))

        // Mixed 2-byte (é), 3-byte (漢), and 4-byte (🎉) Unicode text exceeding 1,600 bytes
        val mixedUnicode = buildString {
            repeat(120) { idx ->
                if (idx > 0) {
                    val _ = append(' ')
                }
                val _ = append("café漢字🎉$idx")
            }
        }
        assertTrue(mixedUnicode.toByteArray(Charsets.UTF_8).size > 1_600)
        val unicodeChunks = ChatOutboundPipeline.splitAtUtf8Limit(mixedUnicode)
        assertTrue(unicodeChunks.size >= 2)
        for (chunk in unicodeChunks) {
            val encoded = chunk.toByteArray(Charsets.UTF_8)
            assertTrue("Chunk exceeded 1023 UTF-8 bytes: ${encoded.size}", encoded.size <= ChatOutboundPipeline.MAX_CHAT_UTF8_BYTES)
            // Round-tripping UTF-8 must match verbatim (no broken surrogate pairs / replacement chars)
            assertEquals(chunk, String(encoded, Charsets.UTF_8))
        }
        assertEquals(mixedUnicode, unicodeChunks.joinToString(" "))
    }

    @Test
    fun prepareOutboundAppliesChannelZeroOrderBypassesNonZeroAndHonorsOptionFlags() {
        assertEquals(
            listOf("/me smiles warmly ((brb getting tea))"),
            ChatOutboundPipeline.prepareOutbound(":smiles warmly ((brb getting tea", channel = 0),
        )

        // Non-zero script channels bypass MU* pose and OOC auto-close
        assertEquals(
            listOf(":reset ((raw"),
            ChatOutboundPipeline.prepareOutbound(":reset ((raw", channel = 1),
        )
        assertEquals(
            listOf(":reset [[raw"),
            ChatOutboundPipeline.prepareOutbound(":reset [[raw", channel = -42),
        )

        // Individual option toggles disable each transform independently
        val muOff = ChatOutboundOptions(allowMuPose = false, autoCloseOoc = true, autoSplitLongMessages = true)
        assertEquals(
            listOf(":waves ((brb))"),
            ChatOutboundPipeline.prepareOutbound(":waves ((brb", channel = 0, options = muOff),
        )

        val oocOff = ChatOutboundOptions(allowMuPose = true, autoCloseOoc = false, autoSplitLongMessages = true)
        assertEquals(
            listOf("/me waves ((brb"),
            ChatOutboundPipeline.prepareOutbound(":waves ((brb", channel = 0, options = oocOff),
        )

        val splitOff = ChatOutboundOptions(allowMuPose = true, autoCloseOoc = true, autoSplitLongMessages = false)
        val longText = "a".repeat(1_500)
        assertEquals(
            listOf(longText),
            ChatOutboundPipeline.prepareOutbound(longText, channel = 0, options = splitOff),
        )
    }

    @Test
    fun transformTextAppliesExplicitOocWrapAndSkipsPosesAlreadyWrappedAndNonZeroChannels() {
        val parenOoc = ChatOutboundOptions(
            wrapOutgoingOoc = true,
            oocBracketStyle = OocBracketStyle.DOUBLE_PAREN,
        )
        val bracketOoc = ChatOutboundOptions(
            wrapOutgoingOoc = true,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )

        assertEquals(
            "(( Ready for the tavern scene? ))",
            ChatOutboundPipeline.transformText("Ready for the tavern scene?", channel = 0, options = parenOoc),
        )
        assertEquals(
            "[[ Ready for the tavern scene? ]]",
            ChatOutboundPipeline.transformText("Ready for the tavern scene?", channel = 0, options = bracketOoc),
        )

        // /me poses and MU* poses remain unwrapped
        assertEquals(
            "/me adjusts her silver cloak",
            ChatOutboundPipeline.transformText("/me adjusts her silver cloak", channel = 0, options = parenOoc),
        )
        assertEquals(
            "/me's eyes narrow",
            ChatOutboundPipeline.transformText("/me's eyes narrow", channel = 0, options = bracketOoc),
        )
        assertEquals(
            "/me waves warmly",
            ChatOutboundPipeline.transformText(":waves warmly", channel = 0, options = parenOoc),
        )

        // Already-wrapped OOC text is not double-wrapped
        assertEquals(
            "(( already wrapped ))",
            ChatOutboundPipeline.transformText("(( already wrapped ))", channel = 0, options = parenOoc),
        )
        assertEquals(
            "[[ already wrapped ]]",
            ChatOutboundPipeline.transformText("[[ already wrapped ]]", channel = 0, options = parenOoc),
        )
        assertEquals(
            "((brb))",
            ChatOutboundPipeline.transformText("((brb", channel = 0, options = parenOoc),
        )

        // Non-zero channels (HUDs, titlers) remain completely untouched
        assertEquals(
            "title Lyra Voss",
            ChatOutboundPipeline.transformText("title Lyra Voss", channel = 9, options = parenOoc),
        )
        assertEquals(
            "dance",
            ChatOutboundPipeline.transformText("dance", channel = 1, options = bracketOoc),
        )
    }

    @Test
    fun everyLongOocPacketRemainsIndependentlyBracketedForIcOnlyLogs() {
        val payload = List(24) { "café漢字🎉" }.joinToString(" ")
        for (style in OocBracketStyle.entries) {
            val options = ChatOutboundOptions(
                wrapOutgoingOoc = true,
                oocBracketStyle = style,
                maxUtf8Bytes = 48,
            )
            val packets = ChatOutboundPipeline.prepareOutbound(payload, options = options)
            assertTrue(packets.size > 1)
            assertTrue(packets.all { ChatOutboundPipeline.isWrappedInOocBrackets(it) })
            assertTrue(packets.all { it.startsWith(style.open) && it.endsWith(style.close) })
            assertTrue(packets.all { it.toByteArray(Charsets.UTF_8).size <= options.maxUtf8Bytes })
            assertEquals(payload, packets.joinToString(" ") { it.substring(2, it.length - 2).trim() })
            val wrapped = "${style.open} $payload ${style.close}"
            assertEquals(
                packets,
                ChatOutboundPipeline.prepareOutbound(wrapped, options = options.copy(wrapOutgoingOoc = false)),
            )
            assertEquals(
                ChatOutboundPipeline.splitAtUtf8Limit(wrapped, options.maxUtf8Bytes),
                ChatOutboundPipeline.prepareOutbound(wrapped, channel = 9, options = options),
            )
        }
    }

    @Test
    fun impossiblySmallOocPacketLimitFailsClosedWithoutChangingScriptSplitting() {
        for (limit in 4..7) {
            val options = ChatOutboundOptions(wrapOutgoingOoc = true, maxUtf8Bytes = limit)
            assertTrue(ChatOutboundPipeline.prepareOutbound("private OOC", options = options).isEmpty())
            assertTrue(ChatOutboundPipeline.prepareOutbound("(( manually wrapped ))", options = options.copy(wrapOutgoingOoc = false)).isEmpty())
            assertEquals(
                ChatOutboundPipeline.splitAtUtf8Limit("(( script payload ))", limit),
                ChatOutboundPipeline.prepareOutbound("(( script payload ))", channel = 9, options = options),
            )
        }
    }
}
