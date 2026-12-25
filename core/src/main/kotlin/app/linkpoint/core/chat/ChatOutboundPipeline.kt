package app.linkpoint.core.chat

/** Delimiter style used when explicitly wrapping outgoing channel-0 chat in OOC mode. */
enum class OocBracketStyle(
    val open: String,
    val close: String,
    val displayLabel: String,
) {
    DOUBLE_PAREN(open = "((", close = "))", displayLabel = "(( ))"),
    DOUBLE_BRACKET(open = "[[", close = "]]", displayLabel = "[[ ]]"),
}

/**
 * Configuration flags controlling [ChatOutboundPipeline] transforms and packet chunking.
 *
 * Defaults match Firestorm daily chat ergonomics (`AllowMUpose = true`, `AutoCloseOOC = true`,
 * and Second Life's 1,023-byte UTF-8 message buffer limit).
 */
data class ChatOutboundOptions(
    val allowMuPose: Boolean = true,
    val autoCloseOoc: Boolean = true,
    val autoSplitLongMessages: Boolean = true,
    val maxUtf8Bytes: Int = ChatOutboundPipeline.MAX_CHAT_UTF8_BYTES,
    val wrapOutgoingOoc: Boolean = false,
    val oocBracketStyle: OocBracketStyle = OocBracketStyle.DOUBLE_PAREN,
) {
    init {
        require(maxUtf8Bytes >= ChatOutboundPipeline.MIN_UTF8_CHUNK_BYTES) {
            "maxUtf8Bytes must be at least ${ChatOutboundPipeline.MIN_UTF8_CHUNK_BYTES}, was $maxUtf8Bytes"
        }
    }

    companion object {
        val DEFAULT = ChatOutboundOptions()
    }
}

/**
 * Shared outbound chat transform and chunking pipeline modeled on Firestorm's
 * `FSCommon::applyAutoCloseOoc`, `FSCommon::applyMuPose`, and `FSNearbyChat::sendChat` /
 * `send_chat_from_viewer` 1,023-byte UTF-8 boundary splitter.
 *
 * Pipeline order on channel `0` (local chat, 1-to-1 IM, group chat, conference chat):
 * 1. [applyAutoCloseOoc] when [ChatOutboundOptions.autoCloseOoc] is enabled.
 * 2. [applyMuPose] when [ChatOutboundOptions.allowMuPose] is enabled.
 * 3. [splitAtUtf8Limit] when [ChatOutboundOptions.autoSplitLongMessages] is enabled.
 *
 * Non-zero channels (`/1`, `/-42`) bypass OOC and MU* pose transforms so scripted HUDs receive
 * exact payloads while still honoring UTF-8 chunking when enabled.
 */
object ChatOutboundPipeline {
    /** Second Life `MAX_MSG_BUF_SIZE - 1` (1024-byte simulator buffer minus NUL terminator). */
    const val MAX_CHAT_UTF8_BYTES: Int = 1023

    /** Minimum chunk byte limit that can always hold any single UTF-8 codepoint (up to 4 bytes). */
    const val MIN_UTF8_CHUNK_BYTES: Int = 4

    /**
     * Closes unbalanced `((` and `[[` out-of-character delimiters in LIFO order while leaving
     * balanced delimiters and stray closing delimiters unchanged.
     */
    fun applyAutoCloseOoc(message: String): String {
        if (message.length < 2) return message

        val openStack = ArrayList<Char>(2)
        var i = 0
        while (i < message.length) {
            if (i + 1 < message.length) {
                val c0 = message[i]
                val c1 = message[i + 1]
                when {
                    c0 == '(' && c1 == '(' -> {
                        val _ = openStack.add('(')
                        i += 2
                        continue
                    }

                    c0 == '[' && c1 == '[' -> {
                        val _ = openStack.add('[')
                        i += 2
                        continue
                    }

                    c0 == ')' && c1 == ')' -> {
                        val idx = openStack.lastIndexOf('(')
                        if (idx >= 0) {
                            val _ = openStack.removeAt(idx)
                        }
                        i += 2
                        continue
                    }

                    c0 == ']' && c1 == ']' -> {
                        val idx = openStack.lastIndexOf('[')
                        if (idx >= 0) {
                            val _ = openStack.removeAt(idx)
                        }
                        i += 2
                        continue
                    }
                }
            }
            i++
        }

        if (openStack.isEmpty()) return message

        val sb = StringBuilder(message.length + openStack.size * 2)
        val _ = sb.append(message)
        for (idx in openStack.lastIndex downTo 0) {
            val open = openStack[idx]
            val isFirstClosing = idx == openStack.lastIndex
            if (open == '(') {
                if (isFirstClosing && message.endsWith(")") && !message.endsWith("))")) {
                    val _ = sb.append(')')
                } else {
                    val _ = sb.append("))")
                }
            } else {
                if (isFirstClosing && message.endsWith("]") && !message.endsWith("]]")) {
                    val _ = sb.append(']')
                } else {
                    val _ = sb.append("]]")
                }
            }
        }
        return sb.toString()
    }

    /**
     * Converts leading MU* poses (`:waves`, `:'s eyes widen`) into `/me` emotes (`/me waves`,
     * `/me's eyes widen`) while preserving emoticons, digits, whitespace, and punctuation
     * (`:)`, `:-D`, `:P`, `:/`, `:3`, `:)))`, `: hello`), matching Firestorm `FSCommon::applyMuPose`.
     */
    fun applyMuPose(message: String): String {
        if (message.length <= 3 || message[0] != ':') return message
        if (message[1] == '\'') {
            return if (message[2].isLetter()) {
                "/me" + message.substring(1)
            } else {
                message
            }
        }
        return if (message[1].isLetter()) {
            "/me " + message.substring(1)
        } else {
            message
        }
    }

    /**
     * Splits [message] into ordered non-empty chunks each encoded at or below [maxUtf8Bytes]
     * UTF-8 bytes, preferring whitespace boundaries and never splitting multi-byte UTF-8
     * characters or UTF-16 surrogate pairs.
     */
    fun splitAtUtf8Limit(
        message: String,
        maxUtf8Bytes: Int = MAX_CHAT_UTF8_BYTES,
    ): List<String> {
        require(maxUtf8Bytes >= MIN_UTF8_CHUNK_BYTES) {
            "maxUtf8Bytes must be at least $MIN_UTF8_CHUNK_BYTES, was $maxUtf8Bytes"
        }
        if (message.isEmpty()) return emptyList()
        if (utf8Length(message) <= maxUtf8Bytes) return listOf(message)

        val chunks = ArrayList<String>()
        var startIdx = 0
        val len = message.length

        while (startIdx < len) {
            var i = startIdx
            var byteCount = 0
            var lastWhitespaceIdx = -1

            while (i < len) {
                val cp = Character.codePointAt(message, i)
                val cpChars = Character.charCount(cp)
                val cpBytes = utf8ByteLength(cp)
                if (byteCount + cpBytes > maxUtf8Bytes) {
                    break
                }
                if (Character.isWhitespace(cp) && i > startIdx) {
                    lastWhitespaceIdx = i
                }
                byteCount += cpBytes
                i += cpChars
            }

            if (i >= len) {
                val tail = message.substring(startIdx)
                if (tail.isNotEmpty()) {
                    val _ = chunks.add(tail)
                }
                break
            }

            var splitEnd = i
            var nextStart = i
            if (lastWhitespaceIdx > startIdx) {
                val trimmed = message.substring(startIdx, lastWhitespaceIdx).trimEnd()
                if (trimmed.isNotEmpty()) {
                    val _ = chunks.add(trimmed)
                    var ws = lastWhitespaceIdx
                    while (ws < len) {
                        val cp = Character.codePointAt(message, ws)
                        if (!Character.isWhitespace(cp)) break
                        ws += Character.charCount(cp)
                    }
                    startIdx = ws
                    continue
                }
            }

            if (splitEnd <= startIdx) {
                val cp = Character.codePointAt(message, startIdx)
                splitEnd = startIdx + Character.charCount(cp)
                nextStart = splitEnd
            }
            val _ = chunks.add(message.substring(startIdx, splitEnd))
            startIdx = nextStart
        }

        return chunks
    }

    /**
     * Wraps [message] in the selected out-of-character delimiter pair (`(( ... ))` or `[[ ... ]]`)
     * when explicit OOC mode is active, leaving blank strings, `/me` emotes, and already-wrapped
     * OOC messages unchanged.
     */
    fun applyExplicitOocWrap(
        message: String,
        style: OocBracketStyle = OocBracketStyle.DOUBLE_PAREN,
    ): String {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return message
        if (isMePose(trimmed)) return message
        if (isWrappedInOocBrackets(trimmed)) return message
        return "${style.open} $trimmed ${style.close}"
    }

    /** Returns `true` when [trimmed] starts with a `/me` pose (`/me `, `/me'`, or exact `/me`). */
    private fun isMePose(trimmed: String): Boolean {
        if (trimmed.length < 3) return false
        if (!trimmed.startsWith("/me", ignoreCase = true)) return false
        if (trimmed.length == 3) return true
        val next = trimmed[3]
        return next.isWhitespace() || next == '\''
    }

    /** Returns `true` when [trimmed] is already enclosed in `(( ... ))` or `[[ ... ]]`. */
    fun isWrappedInOocBrackets(trimmed: String): Boolean {
        if (trimmed.length < 4) return false
        return (trimmed.startsWith("((") && trimmed.endsWith("))")) ||
            (trimmed.startsWith("[[") && trimmed.endsWith("]]"))
    }

    /**
     * Applies channel-0 OOC auto-closing, MU* pose expansion, and optional explicit OOC wrapping
     * according to [options]. Non-zero channels are returned unchanged.
     */
    fun transformText(
        text: String,
        channel: Int = 0,
        options: ChatOutboundOptions = ChatOutboundOptions.DEFAULT,
    ): String {
        if (channel != 0 || text.isEmpty()) return text
        var result = text
        if (options.autoCloseOoc) {
            result = applyAutoCloseOoc(result)
        }
        if (options.allowMuPose) {
            result = applyMuPose(result)
        }
        if (options.wrapOutgoingOoc) {
            result = applyExplicitOocWrap(result, options.oocBracketStyle)
        }
        return result
    }

    /**
     * Splits [text] into ordered packets when [ChatOutboundOptions.autoSplitLongMessages] is
     * enabled, or returns a single-element list when disabled.
     */
    fun splitForTransmission(
        text: String,
        options: ChatOutboundOptions = ChatOutboundOptions.DEFAULT,
        channel: Int = 0,
    ): List<String> {
        if (text.isEmpty()) return emptyList()
        if (!options.autoSplitLongMessages) return listOf(text)
        val trimmed = text.trim()
        if (channel == 0 && isWrappedInOocBrackets(trimmed) && utf8Length(text) > options.maxUtf8Bytes) {
            // Keep each simulator chat/log record independently marked OOC. Reserve the
            // four ASCII delimiter bytes before splitting the body, not after.
            val bodyLimit = options.maxUtf8Bytes - 4
            // A custom packet limit smaller than delimiters plus one arbitrary
            // codepoint cannot safely represent OOC text; fail closed, never emit bare fragments.
            if (bodyLimit < MIN_UTF8_CHUNK_BYTES) return emptyList()
            val open = trimmed.take(2)
            val close = trimmed.takeLast(2)
            return splitAtUtf8Limit(trimmed.substring(2, trimmed.length - 2), bodyLimit)
                .map { "$open$it$close" }
        }
        return splitAtUtf8Limit(text, options.maxUtf8Bytes)
    }

    /**
     * Runs the complete outbound chat pipeline ([transformText] followed by [splitForTransmission]).
     */
    fun prepareOutbound(
        text: String,
        channel: Int = 0,
        options: ChatOutboundOptions = ChatOutboundOptions.DEFAULT,
    ): List<String> = splitForTransmission(transformText(text, channel, options), options, channel)

    private fun utf8Length(text: String): Int {
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            bytes += utf8ByteLength(cp)
            i += Character.charCount(cp)
        }
        return bytes
    }

    private fun utf8ByteLength(codePoint: Int): Int = when {
        codePoint <= 0x7F -> 1
        codePoint <= 0x7FF -> 2
        codePoint <= 0xFFFF -> 3
        else -> 4
    }
}
