package app.linkpoint.core.model

import app.linkpoint.core.net.ChatType
import java.util.UUID

/**
 * Single recent local chat utterance buffered for in-world overhead chat bubbles.
 *
 * Mirrors Firestorm's bounded per-avatar bubble queue (`LLVOAvatar::addChat`), supporting both
 * speaking avatars (`isObject = false`) and optional scripted in-world objects (`isObject = true`).
 */
data class OverheadChatUtterance(
    val id: Long,
    val speakerId: UUID,
    val speakerName: String,
    val ownerId: UUID?,
    val isObject: Boolean,
    val text: String,
    val chatType: Int,
    val timestampMs: Long,
)

/**
 * Thread-safe bounded ring buffer of recent local chat utterances keyed by speaking entity UUID.
 *
 * - Caps buffered utterances per speaker to [maxUtterancesPerSpeaker] (default 2 recent lines).
 * - Caps tracked speakers to [maxSpeakers] (default 64) using LRU eviction.
 * - Sanitizes and caps each line to [MAX_LINE_CHARS] (128 characters).
 * - Filters out expired utterances on read and supports mute-list purging and session resets.
 */
class OverheadChatBuffer(
    private val maxSpeakers: Int = DEFAULT_MAX_SPEAKERS,
    private val maxUtterancesPerSpeaker: Int = MAX_UTTERANCES_PER_SPEAKER,
) {
    init {
        require(maxSpeakers > 0) { "maxSpeakers must be positive, got $maxSpeakers" }
        require(maxUtterancesPerSpeaker > 0) {
            "maxUtterancesPerSpeaker must be positive, got $maxUtterancesPerSpeaker"
        }
    }

    private val lock = Any()
    private val speakers = object : LinkedHashMap<UUID, ArrayDeque<OverheadChatUtterance>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<UUID, ArrayDeque<OverheadChatUtterance>>?,
        ): Boolean = size > maxSpeakers
    }

    /** Record a new local chat utterance into the speaker's bounded ring buffer. */
    fun record(utterance: OverheadChatUtterance) {
        if (utterance.chatType == ChatType.START_TYPING ||
            utterance.chatType == ChatType.STOP_TYPING ||
            utterance.chatType == ChatType.DEBUG_MSG
        ) {
            return
        }
        val sanitized = sanitizeLine(utterance.text) ?: return
        val normalized = if (sanitized == utterance.text) utterance else utterance.copy(text = sanitized)
        synchronized(lock) {
            val deque = speakers.getOrPut(normalized.speakerId) { ArrayDeque(maxUtterancesPerSpeaker + 1) }
            while (deque.size >= maxUtterancesPerSpeaker) {
                val _ = deque.removeFirst()
            }
            deque.addLast(normalized)
        }
    }

    /**
     * Snapshot active (non-expired) utterances keyed by speaker UUID, opportunistically pruning
     * entries older than [maxAgeMs]. When [includeObjects] is `false`, object utterances are
     * omitted from the returned map without discarding them from the buffer.
     */
    fun snapshotActive(
        nowMs: Long,
        maxAgeMs: Long = DEFAULT_FADE_DURATION_MS,
        includeObjects: Boolean = false,
    ): Map<UUID, List<OverheadChatUtterance>> {
        if (maxAgeMs <= 0L) return emptyMap()
        synchronized(lock) {
            if (speakers.isEmpty()) return emptyMap()
            val result = HashMap<UUID, List<OverheadChatUtterance>>(speakers.size)
            val iterator = speakers.entries.iterator()
            while (iterator.hasNext()) {
                val (speakerId, deque) = iterator.next()
                while (deque.isNotEmpty() && isExpired(deque.first().timestampMs, nowMs, maxAgeMs)) {
                    val _ = deque.removeFirst()
                }
                if (deque.isEmpty()) {
                    iterator.remove()
                    continue
                }
                val visible = if (includeObjects) {
                    deque.toList()
                } else {
                    deque.filter { !it.isObject }
                }
                if (visible.isNotEmpty()) {
                    result[speakerId] = visible
                }
            }
            return result
        }
    }

    /** Purge buffered utterances whose speaker or object owner matches [isMuted]. */
    fun purgeMuted(isMuted: (speakerId: UUID, speakerName: String, ownerId: UUID?) -> Boolean) {
        synchronized(lock) {
            if (speakers.isEmpty()) return
            val iterator = speakers.entries.iterator()
            while (iterator.hasNext()) {
                val deque = iterator.next().value
                deque.removeAll { u -> isMuted(u.speakerId, u.speakerName, u.ownerId) }
                if (deque.isEmpty()) {
                    iterator.remove()
                }
            }
        }
    }

    /** Remove all buffered utterances (e.g. on disconnect, logout, or region change). */
    fun clear() {
        synchronized(lock) {
            speakers.clear()
        }
    }

    companion object {
        const val DEFAULT_MAX_SPEAKERS: Int = 64
        const val MAX_UTTERANCES_PER_SPEAKER: Int = 2
        const val MAX_LINE_CHARS: Int = 128
        const val DEFAULT_FADE_DURATION_MS: Long = 12_000L

        /** Returns true when an utterance recorded at [timestampMs] has expired at [nowMs]. */
        fun isExpired(
            timestampMs: Long,
            nowMs: Long,
            maxAgeMs: Long,
        ): Boolean = maxAgeMs <= 0L || (nowMs - timestampMs) >= maxAgeMs

        /** Collapse embedded newlines/whitespace and cap a single utterance line to [MAX_LINE_CHARS]. */
        fun sanitizeLine(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val collapsed = raw
                .replace("\r\n", " ")
                .replace('\r', ' ')
                .replace('\n', ' ')
                .trim()
            if (collapsed.isEmpty()) return null
            return if (collapsed.length > MAX_LINE_CHARS) {
                collapsed.take(MAX_LINE_CHARS - 1).trimEnd() + "…"
            } else {
                collapsed
            }
        }
    }
}
