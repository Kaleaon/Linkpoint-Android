package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import app.linkpoint.viewer.ui.components.buildChatLinkAnnotatedString
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit and source-contract tests for inline clickable SLURL/web links in chat transcripts
 * and session `chatUnreadState` badge wiring across ChatScreen, WorldChatBar, and Root.
 */
class ChatLinkRenderingTest {

    private fun viewerDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer"),
            File("app/src/main/kotlin/app/linkpoint/viewer"),
        )
        return candidates.first { it.isDirectory }
    }

    @Test
    fun buildChatLinkAnnotatedStringCreatesClickableAnnotationsForSlurlAndWeb() {
        val slurls = mutableListOf<String>()
        val webUrls = mutableListOf<String>()
        val text = "Meet at secondlife://Ahern/128/128/30! Guide: https://community.secondlife.com."

        val annotated = buildChatLinkAnnotatedString(
            text = text,
            linkColor = Color.Cyan,
            onSlurlClick = { slurls.add(it) },
            onWebLinkClick = { webUrls.add(it) },
        )

        assertEquals(text, annotated.text)
        val links = annotated.getLinkAnnotations(0, text.length)
        assertEquals(2, links.size)

        val slurlRange = links[0]
        assertEquals("secondlife://Ahern/128/128/30", text.substring(slurlRange.start, slurlRange.end))
        val slurlLink = slurlRange.item as LinkAnnotation.Clickable
        assertEquals("slurl", slurlLink.tag)
        slurlLink.linkInteractionListener?.onClick(slurlLink)
        assertEquals(listOf("secondlife://Ahern/128/128/30"), slurls)

        val webRange = links[1]
        assertEquals("https://community.secondlife.com", text.substring(webRange.start, webRange.end))
        val webLink = webRange.item as LinkAnnotation.Clickable
        assertEquals("web", webLink.tag)
        webLink.linkInteractionListener?.onClick(webLink)
        assertEquals(listOf("https://community.secondlife.com"), webUrls)
    }

    @Test
    fun buildChatLinkAnnotatedStringLeavesPlainTextWithoutAnnotations() {
        val annotated = buildChatLinkAnnotatedString(
            text = "On my way now.",
            linkColor = Color.Cyan,
            onSlurlClick = {},
            onWebLinkClick = {},
        )
        assertEquals("On my way now.", annotated.text)
        assertTrue(annotated.getLinkAnnotations(0, annotated.length).isEmpty())
    }

    @Test
    fun chatScreenWorldChatBarAndRootWireClickableLinksAndChatUnreadState() {
        val chatSrc = File(viewerDir(), "ui/ChatScreen.kt").readText()
        val worldChatSrc = File(viewerDir(), "ui/WorldChatBar.kt").readText()
        val rootSrc = File(viewerDir(), "ui/Root.kt").readText()
        val hostSrc = File(viewerDir(), "ViewerHost.kt").readText()

        assertTrue(chatSrc.contains("ChatLinkText("))
        assertTrue(chatSrc.contains("host.handleExternalSlurl"))
        assertTrue(chatSrc.contains("host.openWebLinkCaution"))
        assertTrue(chatSrc.contains("host.session.chatUnreadState.collectAsState()"))
        assertTrue(chatSrc.contains("semantics(mergeDescendants = true)"))

        assertTrue(worldChatSrc.contains("ChatLinkText("))
        assertTrue(worldChatSrc.contains("host.handleExternalSlurl"))
        assertTrue(worldChatSrc.contains("host.openWebLinkCaution"))

        assertTrue(rootSrc.contains("session.chatUnreadState.collectAsState()"))
        assertTrue(rootSrc.contains("Tab.CHAT to chatUnread.totalCount"))

        assertTrue(hostSrc.contains("fun openWebLinkCaution(url: String"))
    }
}
