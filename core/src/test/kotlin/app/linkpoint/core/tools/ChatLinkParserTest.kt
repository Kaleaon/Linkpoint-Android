package app.linkpoint.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [ChatLinkParser] verifying inline SLURL detection, web URL detection,
 * trailing punctuation trimming, and plain-text passthrough.
 */
class ChatLinkParserTest {

    @Test
    fun detectsSecondlifeSlAndHopSlurls() {
        val text = "Meet at secondlife://Ahern/128/128/30 or sl://Sandbox%20Cordova/64/64/25 or hop://hg.osgrid.org:80/Wright%20Plaza/128/128/23"
        val spans = ChatLinkParser.parse(text)

        assertEquals(3, spans.size)

        assertEquals(ChatLinkKind.SLURL, spans[0].kind)
        assertEquals("secondlife://Ahern/128/128/30", spans[0].rawText)
        assertEquals("Ahern", spans[0].slurl?.region)
        assertEquals(128, spans[0].slurl?.x)
        assertEquals(128, spans[0].slurl?.y)
        assertEquals(30, spans[0].slurl?.z)
        assertEquals(spans[0].rawText, text.substring(spans[0].start, spans[0].endExclusive))

        assertEquals(ChatLinkKind.SLURL, spans[1].kind)
        assertEquals("sl://Sandbox%20Cordova/64/64/25", spans[1].rawText)
        assertEquals("Sandbox Cordova", spans[1].slurl?.region)
        assertEquals(64, spans[1].slurl?.x)
        assertEquals(25, spans[1].slurl?.z)

        assertEquals(ChatLinkKind.SLURL, spans[2].kind)
        assertEquals("hop://hg.osgrid.org:80/Wright%20Plaza/128/128/23", spans[2].rawText)
        assertEquals("Wright Plaza", spans[2].slurl?.region)
        assertEquals("hg.osgrid.org:80", spans[2].slurl?.gridHost)
    }

    @Test
    fun detectsWebMapSlurlsWithAndWithoutScheme() {
        val text = "Links: https://maps.secondlife.com/secondlife/Ahern/10/20/30, http://slurl.com/secondlife/Morris/40/50/60, and maps.secondlife.com/secondlife/Dore/12/34/56."
        val spans = ChatLinkParser.parse(text)

        assertEquals(3, spans.size)
        assertTrue(spans.all { it.kind == ChatLinkKind.SLURL })
        assertEquals("Ahern", spans[0].slurl?.region)
        assertEquals("Morris", spans[1].slurl?.region)
        assertEquals("Dore", spans[2].slurl?.region)
        assertEquals("https://maps.secondlife.com/secondlife/Dore/12/34/56", spans[2].url)
        assertEquals("maps.secondlife.com/secondlife/Dore/12/34/56", spans[2].rawText)
    }

    @Test
    fun detectsHttpAndHttpsWebUrlsSeparateFromSlurls() {
        val text = "Docs at https://community.secondlife.com/forums/ and http://example.org/guide?page=2#top!"
        val spans = ChatLinkParser.parse(text)

        assertEquals(2, spans.size)
        assertEquals(ChatLinkKind.WEB, spans[0].kind)
        assertEquals("https://community.secondlife.com/forums/", spans[0].url)
        assertNull(spans[0].slurl)

        assertEquals(ChatLinkKind.WEB, spans[1].kind)
        assertEquals("http://example.org/guide?page=2#top", spans[1].url)
        assertNull(spans[1].slurl)
    }

    @Test
    fun stripsTrailingSentencePunctuationWithoutBreakingBalancedParens() {
        val text = "See (secondlife://Ahern/128/128/30), [https://example.com/path], https://en.wikipedia.org/wiki/Second_Life_(game)!, and https://example.org/faq?a=1?"
        val spans = ChatLinkParser.parse(text)

        assertEquals(4, spans.size)
        assertEquals("secondlife://Ahern/128/128/30", spans[0].rawText)
        assertNotNull(spans[0].slurl)
        assertEquals(30, spans[0].slurl?.z)

        assertEquals("https://example.com/path", spans[1].rawText)
        assertEquals("https://en.wikipedia.org/wiki/Second_Life_(game)", spans[2].rawText)
        assertEquals("https://example.org/faq?a=1", spans[3].rawText)

        for (span in spans) {
            assertEquals(span.rawText, text.substring(span.start, span.endExclusive))
        }
    }

    @Test
    fun ignoresPlainTextAndMalformedSchemes() {
        assertTrue(ChatLinkParser.parse("").isEmpty())
        assertTrue(ChatLinkParser.parse("Just normal chat with Ahern/128/128/30.").isEmpty())
        assertTrue(ChatLinkParser.parse("Broken secondlife:// and https:// alone").isEmpty())
        assertTrue(ChatLinkParser.parse("javascript:alert(1) mailto:test@example.com").isEmpty())
    }
}
