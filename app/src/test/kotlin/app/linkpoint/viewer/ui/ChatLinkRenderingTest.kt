package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source-contract tests for inline clickable SLURL/web link wiring and session `chatUnreadState`
 * badge wiring across ChatScreen, WorldChatBar, Root, and ViewerHost.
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
    fun chatScreenWorldChatBarAndRootWireClickableLinksAndChatUnreadState() {
        val chatSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        val worldChatSrc = listOf("ui/WorldChatBar.kt", "ui/WorldChatMiniFeed.kt")
            .joinToString("\n") { File(viewerDir(), it).readText() }
        val rootSrc = listOf(
            "ui/Root.kt",
            "ui/RootNavigationEffects.kt",
            "ui/RootModalAndOverlayHosts.kt",
            "ui/RootDestinationRouting.kt",
            "ui/RootHeaderActions.kt",
        ).joinToString("\n") { File(viewerDir(), it).readText() }
        val hostSrc = listOf(
            File(viewerDir(), "ViewerHost.kt"),
            File("../viewer-host/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt"),
            File("viewer-host/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt"),
        ).first { it.isFile }.readText()

        assertTrue(chatSrc.contains("LinkifiedMessageText("))
        assertTrue(chatSrc.contains("host.handleViewerUri"))
        assertTrue(chatSrc.contains("host.session.chatUnreadState.collectAsStateWithLifecycle()"))
        assertTrue(chatSrc.contains("semantics(mergeDescendants = true)"))

        assertTrue(worldChatSrc.contains("LinkifiedMessageText("))
        assertTrue(worldChatSrc.contains("host.handleViewerUri"))

        assertTrue(rootSrc.contains("session.chatUnreadState.collectAsStateWithLifecycle()"))
        assertTrue(rootSrc.contains("rememberShellDestinationBadges(session = session)"))

        assertTrue(hostSrc.contains("fun openWebLinkCaution(url: String"))
    }
}
