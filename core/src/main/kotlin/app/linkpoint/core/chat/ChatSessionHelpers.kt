package app.linkpoint.core.chat

import java.util.UUID

/**
 * Expiry bookkeeping for inbound 1-to-1 IM typing indicators.
 *
 * A peer is shown as typing from `ImDialog.TYPING_START` until the
 * matching stop or a delivered message. Neither is guaranteed: a peer
 * that crashes, disconnects, or whose stop packet is lost would stay
 * "typing" for the rest of the session. Each start therefore carries
 * a deadline; a repeated start refreshes it, and [expireDue] drops
 * every peer whose deadline has passed. Thread-safe: packet handling
 * and the expiry timer touch it from different threads.
 */
internal class TypingPeerTracker(
    private val timeoutMs: Long = TYPING_PEER_TIMEOUT_MS,
) {
    private val deadlines = mutableMapOf<UUID, Long>()

    /** Records a typing start at [nowMs]; returns the peer's expiry deadline. */
    @Synchronized
    fun noteStart(peer: UUID, nowMs: Long): Long {
        val deadline = nowMs + timeoutMs
        deadlines[peer] = deadline
        return deadline
    }

    /** Forgets [peer] (typing stop or a delivered message). */
    @Synchronized
    fun noteStop(peer: UUID) {
        deadlines.remove(peer)
    }

    /** Removes and returns every peer whose deadline is at or before [nowMs]. */
    @Synchronized
    fun expireDue(nowMs: Long): Set<UUID> {
        val due = deadlines.filterValues { it <= nowMs }.keys.toSet()
        due.forEach { deadlines.remove(it) }
        return due
    }

    @Synchronized
    fun clear() {
        deadlines.clear()
    }

    companion object {
        /**
         * How long a typing start stays believed without a refresh.
         * Comfortably past the idle stop honest clients send, short
         * enough that a lost stop does not stick for the session.
         */
        const val TYPING_PEER_TIMEOUT_MS: Long = 20_000L
    }
}

/**
 * Simulator-ready local chat payload parsed from a typed chat line or gesture chat step.
 */
data class ParsedLocalChat(
    val message: String,
    val chatType: Int,
    val channel: Int,
)

/**
 * Shared Second Life local chat prefix parser for typed chat, gesture chat steps, and gesture
 * trigger replacements.
 *
 * Supported prefixes:
 * - `/<int> <text>` sends `<text>` on `<int>` (positive, negative, or zero channel) using [defaultChatType]
 * - `/shout <text>` sends `<text>` on channel `0` with [CHAT_TYPE_SHOUT] (`2`)
 * - `/whisper <text>` sends `<text>` on channel `0` with [CHAT_TYPE_WHISPER] (`0`)
 * - `/say <text>` sends `<text>` on channel `0` with [CHAT_TYPE_SAY] (`1`)
 *
 * Plain text, `/me` emotes, and unrecognized `/...` prefixes remain intact on channel `0`.
 * Blank inputs and bare prefixes with no message body (such as `/1` or `/shout`) return `null`.
 */
object LocalChatCommandParser {
    const val CHAT_TYPE_WHISPER = 0
    const val CHAT_TYPE_SAY = 1
    const val CHAT_TYPE_SHOUT = 2

    fun parse(
        raw: String,
        defaultChatType: Int = CHAT_TYPE_SAY,
    ): ParsedLocalChat? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("/")) {
            val spaceIdx = trimmed.indexOfFirst { it.isWhitespace() }
            val cmdToken = if (spaceIdx < 0) trimmed.substring(1) else trimmed.substring(1, spaceIdx)
            val body = if (spaceIdx < 0) "" else trimmed.substring(spaceIdx + 1).trim()

            if (cmdToken.isNotEmpty()) {
                val parsedChannel = cmdToken.toIntOrNull()
                if (parsedChannel != null) {
                    if (body.isEmpty()) return null
                    return ParsedLocalChat(
                        message = body,
                        chatType = defaultChatType,
                        channel = parsedChannel,
                    )
                }

                val overrideChatType = when (cmdToken.lowercase()) {
                    "shout" -> CHAT_TYPE_SHOUT
                    "whisper" -> CHAT_TYPE_WHISPER
                    "say" -> CHAT_TYPE_SAY
                    else -> null
                }
                if (overrideChatType != null) {
                    if (body.isEmpty()) return null
                    return ParsedLocalChat(
                        message = body,
                        chatType = overrideChatType,
                        channel = 0,
                    )
                }
            }
        }

        return ParsedLocalChat(
            message = trimmed,
            chatType = defaultChatType,
            channel = 0,
        )
    }
}
