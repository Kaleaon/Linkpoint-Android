package app.linkpoint.viewer

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source-contract and wiring tests for the session-scoped [app.linkpoint.core.OutboundChatQueue]
 * across [ViewerHost], [app.linkpoint.viewer.ui.ChatScreen], and
 * [app.linkpoint.viewer.notifications.ChatDirectReplyReceiver].
 */
class OutboundChatQueueIntegrationTest {

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
            File("../app/src/main/kotlin/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun viewerHostOwnsQueueFlushesOnConnectedAndClearsOnLogoutOrTeardown() {
        val hostSrc = readAppSource("app/linkpoint/viewer/ViewerHost.kt")

        assertTrue(
            "ViewerHost must expose session-scoped outboundChatQueue",
            hostSrc.contains("val outboundChatQueue = OutboundChatQueue()"),
        )
        assertTrue(
            "ViewerHost must flush outboundChatQueue when ConnectionState.CONNECTED returns",
            hostSrc.contains("flushOutboundChatQueueOnConnect()"),
        )
        assertTrue(
            "ViewerHost must clear outboundChatQueue on logout / transient state reset",
            hostSrc.contains("quickRoutineRunner.stop(\"Session ended\")\n        outboundChatQueue.clear()"),
        )
        assertTrue(
            "ViewerHost must clear outboundChatQueue on non-reconnecting disconnect",
            hostSrc.contains("if (!willAutoReconnect) {\n                        outboundChatQueue.clear()"),
        )
        assertTrue(
            "ViewerHost must clear outboundChatQueue when AutoReconnectState.Exhausted settles disconnected",
            hostSrc.contains("is AutoReconnectState.Exhausted -> {\n                        if (session.state.value == ConnectionState.DISCONNECTED) {\n                            outboundChatQueue.clear()"),
        )
    }

    @Test
    fun chatScreenRendersQueuedBubblesWithTapToCancelAndQueuesWhileReconnecting() {
        val chatSrc = readAppSource("app/linkpoint/viewer/ui/ChatScreen.kt")

        assertTrue(
            "ChatScreen must collect host.outboundChatQueue.pendingMessages",
            chatSrc.contains("host.outboundChatQueue.pendingMessages.collectAsState()"),
        )
        assertTrue(
            "ChatScreen must enqueue local chat, 1:1 IM, and group chat when canQueueOutboundChat() is true",
            chatSrc.contains("host.enqueueLocalChat(") &&
                chatSrc.contains("host.enqueuePrivateIm(") &&
                chatSrc.contains("host.enqueueGroupChat("),
        )
        assertTrue(
            "ChatScreen must render QueuedChatBubble with localized status strings and cancel button",
            chatSrc.contains("private fun QueuedChatBubble(") &&
                chatSrc.contains("R.string.chat_queued_will_send_on_reconnect") &&
                chatSrc.contains("R.string.chat_queued_cancel") &&
                chatSrc.contains("chat_queued_cancel_\${queued.clientId}") &&
                chatSrc.contains("host.cancelQueuedChatMessage("),
        )
    }

    @Test
    fun directReplyReceiverWiresQueueAndQueuedNotificationConfirmation() {
        val receiverSrc = readAppSource("app/linkpoint/viewer/notifications/ChatDirectReplyReceiver.kt")

        assertTrue(
            "ChatDirectReplyReceiver must check host.canQueueOutboundChat()",
            receiverSrc.contains("canQueueWhileReconnecting = { host?.canQueueOutboundChat() == true }"),
        )
        assertTrue(
            "ChatDirectReplyReceiver must enqueue private IM and group replies",
            receiverSrc.contains("host?.enqueuePrivateIm(") && receiverSrc.contains("host?.enqueueGroupChat("),
        )
        assertTrue(
            "ChatDirectReplyReceiver must post queued notification confirmation",
            receiverSrc.contains("onDirectReplyQueued(") && receiverSrc.contains("postDirectReplyQueued("),
        )
    }
}
