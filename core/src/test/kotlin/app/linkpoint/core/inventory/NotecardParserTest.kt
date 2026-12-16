package app.linkpoint.core.inventory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotecardParserTest {

    @Test
    fun extractsMultiByteUtf8BodyFromLindenTextVersion2WithoutTrailingBrace() {
        val expected = "Café naïve — 東京タワー — 🚀✨\nSecond line with } braces { inside body!"
        val encoded = NotecardParser.encodeLindenNotecard(expected)
        val actual = NotecardParser.extractBodyText(encoded)
        assertEquals(expected, actual)
    }

    @Test
    fun handlesEmbeddedItemsBlockWithNestedBracesBeforeOuterTextLength() {
        val body = "Rules of the region:\n1. Be kind.\n2. Have fun!"
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val expectedBlock = """
            LLEmbeddedItems version 1
            {
            count 1
            {
            ext char index 0
            inv_item	0
            	{
            	item_id	11111111-2222-3333-4444-555555555555
            	name	Embedded Landmark|
            	}
            }
            }
        """.trimIndent()
        val header = "Linden text version 2\n{\n$expectedBlock\nText length ${bodyBytes.size}\n"
        val wire = header.toByteArray(Charsets.UTF_8) + bodyBytes + "\n}\n".toByteArray(Charsets.UTF_8)

        assertEquals(body, NotecardParser.extractBodyText(wire))

        val parsed = NotecardParser.parse(wire)
        assertEquals(body, parsed.bodyText)
        assertEquals(1, parsed.embeddedItemCount)
        assertNotNull(parsed.embeddedItemsBlock)
        assertArrayEquals(expectedBlock.toByteArray(Charsets.UTF_8), parsed.embeddedItemsBlock)

        val editedBody = "Updated rules:\n1. Still be kind!\n🚀"
        val reencoded = NotecardParser.encodeLindenNotecard(editedBody, parsed.embeddedItemsBlock)
        val reparsed = NotecardParser.parse(reencoded)
        assertEquals(editedBody, reparsed.bodyText)
        assertEquals(1, reparsed.embeddedItemCount)
        assertArrayEquals(expectedBlock.toByteArray(Charsets.UTF_8), reparsed.embeddedItemsBlock)
    }

    @Test
    fun preservesMultipleEmbeddedItemsWithDeeplyNestedBracesAndInnerCountLines() {
        val embeddedBlock = """
            LLEmbeddedItems version 1
            {
            count 2
            {
            ext char index 0
            inv_item	0
            	{
            	item_id	11111111-2222-3333-4444-555555555555
            	permissions 0
            		{
            		base_mask	7fffffff
            		owner_mask	7fffffff
            		}
            	sale_info	0
            		{
            		sale_type	not
            		sale_price	0
            		}
            	name	Landmark Alpha|
            	desc	count 99 should not override outer count|
            	}
            }
            {
            ext char index 1
            inv_item	0
            	{
            	item_id	66666666-7777-8888-9999-aaaaaaaaaaaa
            	name	Texture Beta|
            	desc	Text length 999 inside description|
            	}
            }
            }
        """.trimIndent()
        val body = "Two attachments: \uDBC0\uDC00 and \uDBC0\uDC01"
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val wire = "Linden text version 2\n{\n$embeddedBlock\nText length ${bodyBytes.size}\n"
            .toByteArray(Charsets.UTF_8) + bodyBytes + "\n}\n".toByteArray(Charsets.UTF_8)

        val parsed = NotecardParser.parse(wire)
        assertEquals(body, parsed.bodyText)
        assertEquals(2, parsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), parsed.embeddedItemsBlock)

        val updatedBody = "Edited text keeping both attachments"
        val encoded = NotecardParser.encodeLindenNotecard(updatedBody, parsed.embeddedItemsBlock)
        val reparsed = NotecardParser.parse(encoded)
        assertEquals(updatedBody, reparsed.bodyText)
        assertEquals(2, reparsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), reparsed.embeddedItemsBlock)
    }

    @Test
    fun handlesCrlfLineEndingsAndEmptyNotecard() {
        val emptyWire = "Linden text version 1\r\n{\r\nText length 0\r\n}\r\n".toByteArray(Charsets.UTF_8)
        val parsedEmpty = NotecardParser.parse(emptyWire)
        assertEquals("", parsedEmpty.bodyText)
        assertNull(parsedEmpty.embeddedItemsBlock)
        assertEquals(0, parsedEmpty.embeddedItemCount)
        // Re-encoding a v1 notecard without embedded items falls back to count 0.
        val reencodedV1 = NotecardParser.encodeLindenNotecard("New v1 body", parsedEmpty.embeddedItemsBlock)
        assertTrue(reencodedV1.toString(Charsets.UTF_8).contains("count 0\n"))
        assertEquals("New v1 body", NotecardParser.extractBodyText(reencodedV1))

        val crlfBlock = "LLEmbeddedItems version 1\r\n{\r\ncount 1\r\n{\r\next char index 0\r\ninv_item\t0\r\n\t{\r\n\tname\tCRLF Landmark|\r\n\t}\r\n}\r\n}"
        val crlfBody = "Line A\r\nLine B"
        val crlfBytes = crlfBody.toByteArray(Charsets.UTF_8)
        val crlfWire = ("Linden text version 2\r\n{\r\n$crlfBlock\r\nText length ${crlfBytes.size}\r\n")
            .toByteArray(Charsets.UTF_8) + crlfBytes + "\r\n}\r\n".toByteArray(Charsets.UTF_8)
        val parsedCrlf = NotecardParser.parse(crlfWire)
        assertEquals("Line A\nLine B", parsedCrlf.bodyText)
        assertEquals(1, parsedCrlf.embeddedItemCount)
        assertArrayEquals(crlfBlock.toByteArray(Charsets.UTF_8), parsedCrlf.embeddedItemsBlock)

        val reencodedCrlf = NotecardParser.encodeLindenNotecard("Line C", parsedCrlf.embeddedItemsBlock)
        val reparsedCrlf = NotecardParser.parse(reencodedCrlf)
        assertEquals("Line C", reparsedCrlf.bodyText)
        assertEquals(1, reparsedCrlf.embeddedItemCount)
        assertArrayEquals(crlfBlock.toByteArray(Charsets.UTF_8), reparsedCrlf.embeddedItemsBlock)
    }

    @Test
    fun fallsBackToPlainUtf8WhenNoLindenHeaderPresent() {
        val plain = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "Plain OpenSim text asset — привет!".toByteArray(Charsets.UTF_8)
        val parsed = NotecardParser.parse(plain)
        assertEquals("Plain OpenSim text asset — привет!", parsed.bodyText)
        assertNull(parsed.embeddedItemsBlock)
        assertEquals(0, parsed.embeddedItemCount)
    }

    @Test
    fun preservesEmbeddedItemsWithBalancedBracesInNameAndDesc() {
        val embeddedBlock = """
            LLEmbeddedItems version 1
            {
            count 1
            {
            ext char index 0
            inv_item	0
            	{
            	item_id	11111111-2222-3333-4444-555555555555
            	name	{Gift} Box {VIP}|
            	desc	{Store} Landmark {2026}|
            	}
            }
            }
        """.trimIndent()
        val body = "Welcome to the {Gift} event!"
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val wire = "Linden text version 2\n{\n$embeddedBlock\nText length ${bodyBytes.size}\n"
            .toByteArray(Charsets.UTF_8) + bodyBytes + "\n}\n".toByteArray(Charsets.UTF_8)

        val parsed = NotecardParser.parse(wire)
        assertEquals(body, parsed.bodyText)
        assertEquals(1, parsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), parsed.embeddedItemsBlock)

        val updatedBody = "Updated {Gift} event notes"
        val reparsed = NotecardParser.parse(NotecardParser.encodeLindenNotecard(updatedBody, parsed.embeddedItemsBlock))
        assertEquals(updatedBody, reparsed.bodyText)
        assertEquals(1, reparsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), reparsed.embeddedItemsBlock)
    }

    @Test
    fun preservesEmbeddedItemsWithUnbalancedOpeningBracesInNameAndDesc() {
        val embeddedBlock = """
            LLEmbeddedItems version 1
            {
            count 2
            {
            ext char index 0
            inv_item	0
            	{
            	item_id	11111111-2222-3333-4444-555555555555
            	name	{{{ Opening Gift Box|
            	desc	Contains { extra opening braces {{|
            	}
            }
            {
            ext char index 1
            inv_item	0
            	{
            	item_id	22222222-3333-4444-5555-666666666666
            	name	Second Item {|
            	desc	Another { description|
            	}
            }
            }
        """.trimIndent()
        val body = "Body text must not leak raw headers."
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val wire = "Linden text version 2\n{\n$embeddedBlock\nText length ${bodyBytes.size}\n"
            .toByteArray(Charsets.UTF_8) + bodyBytes + "\n}\n".toByteArray(Charsets.UTF_8)

        val parsed = NotecardParser.parse(wire)
        assertEquals(body, parsed.bodyText)
        assertEquals(2, parsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), parsed.embeddedItemsBlock)

        val updatedBody = "Edited body preserving unbalanced { attachments"
        val reparsed = NotecardParser.parse(NotecardParser.encodeLindenNotecard(updatedBody, parsed.embeddedItemsBlock))
        assertEquals(updatedBody, reparsed.bodyText)
        assertEquals(2, reparsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), reparsed.embeddedItemsBlock)
    }

    @Test
    fun preservesEmbeddedItemsWithUnbalancedClosingBracesInNameAndDesc() {
        val embeddedBlock = """
            LLEmbeddedItems version 1
            {
            count 2
            {
            ext char index 0
            inv_item	0
            	{
            	item_id	11111111-2222-3333-4444-555555555555
            	name	Info }}}} Closing|
            	desc	Trailing closing braces }}}|
            	}
            }
            {
            ext char index 1
            inv_item	0
            	{
            	item_id	22222222-3333-4444-5555-666666666666
            	name	Preserved Second Landmark|
            	desc	Must not be truncated by first item's }|
            	}
            }
            }
        """.trimIndent()
        val body = "Both attachments remain intact."
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val wire = "Linden text version 2\n{\n$embeddedBlock\nText length ${bodyBytes.size}\n"
            .toByteArray(Charsets.UTF_8) + bodyBytes + "\n}\n".toByteArray(Charsets.UTF_8)

        val parsed = NotecardParser.parse(wire)
        assertEquals(body, parsed.bodyText)
        assertEquals(2, parsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), parsed.embeddedItemsBlock)

        val updatedBody = "Edited body preserving all items after }"
        val reparsed = NotecardParser.parse(NotecardParser.encodeLindenNotecard(updatedBody, parsed.embeddedItemsBlock))
        assertEquals(updatedBody, reparsed.bodyText)
        assertEquals(2, reparsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), reparsed.embeddedItemsBlock)
    }

    @Test
    fun ignoresTextLengthStringsAndBracesInsideEmbeddedNameAndDescWithUtf8Bom() {
        val embeddedBlock = """
            LLEmbeddedItems version 1
            {
            count 2
            {
            ext char index 0
            inv_item	0
            	{
            	item_id	11111111-2222-3333-4444-555555555555
            	name	Text length 0 }}}|
            	desc	Text length 0 and {{{ braces|
            	}
            }
            {
            ext char index 1
            inv_item	0
            	{
            	item_id	22222222-3333-4444-5555-666666666666
            	name	Text length 42 {Gift}|
            	desc	Text length 0|
            	}
            }
            }
        """.trimIndent()
        val body = "Real notecard body after BOM and tricky embedded metadata."
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val wire = bom +
            "Linden text version 2\n{\n$embeddedBlock\nText length ${bodyBytes.size}\n".toByteArray(Charsets.UTF_8) +
            bodyBytes +
            "\n}\n".toByteArray(Charsets.UTF_8)

        val parsed = NotecardParser.parse(wire)
        assertEquals(body, parsed.bodyText)
        assertEquals(2, parsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), parsed.embeddedItemsBlock)

        val updatedBody = "Saved after edit"
        val reparsed = NotecardParser.parse(NotecardParser.encodeLindenNotecard(updatedBody, parsed.embeddedItemsBlock))
        assertEquals(updatedBody, reparsed.bodyText)
        assertEquals(2, reparsed.embeddedItemCount)
        assertArrayEquals(embeddedBlock.toByteArray(Charsets.UTF_8), reparsed.embeddedItemsBlock)
    }
}
