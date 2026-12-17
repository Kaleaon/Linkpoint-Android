package app.linkpoint.core.chat

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import kotlin.math.abs

/**
 * Cross-source deduplication for one-to-one direct messages merged across local `ChatLogStore`
 * transcripts, `ReadOfflineMsgs` / live session IMs, and Second Life 26.5 server DM history.
 *
 * Matches entries by `serverMessageId` when both sides carry one, or by `(sessionId, outgoing,
 * normalizedText)` within a bounded [timestampWindowMs] using one-for-one consumption so genuine
 * repeated messages (e.g. sending "ok" twice) are preserved.
 */
object ChatHistoryDeduplicator {
    /** Default tolerance for server-vs-device clock skew and second-granularity offline IM timestamps. */
    const val DEFAULT_TIMESTAMP_WINDOW_MS: Long = 120_000L

    private val WHITESPACE_RUN = Regex("\\s+")

    fun normalizeText(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n').trim().replace(WHITESPACE_RUN, " ")

    /**
     * Returns true when [left] and [right] represent the same one-to-one direct message.
     */
    fun isDuplicateIm(
        left: ChatEntry,
        right: ChatEntry,
        timestampWindowMs: Long = DEFAULT_TIMESTAMP_WINDOW_MS,
    ): Boolean {
        if (left.kind != ChatKind.IM || right.kind != ChatKind.IM) return false
        val leftMsgId = left.serverMessageId?.takeIf { it.isNotBlank() }
        val rightMsgId = right.serverMessageId?.takeIf { it.isNotBlank() }
        if (leftMsgId != null && rightMsgId != null) {
            return leftMsgId == rightMsgId
        }
        if (left.sessionId == null || left.sessionId != right.sessionId) return false
        if (left.outgoing != right.outgoing) return false
        if (normalizeText(left.text) != normalizeText(right.text)) return false
        return abs(left.timestampMs - right.timestampMs) <= timestampWindowMs
    }

    /**
     * Merges [primary] and [secondary] IM entries into one chronologically sorted list, consuming
     * duplicates one-for-one so [primary] entries win on overlap (e.g., server history with
     * authoritative UTC timestamps and `serverMessageId`, or local records when no server match
     * exists). Non-IM entries in [primary] are passed through untouched.
     */
    fun mergeImSources(
        primary: List<ChatEntry>,
        secondary: List<ChatEntry>,
        timestampWindowMs: Long = DEFAULT_TIMESTAMP_WINDOW_MS,
    ): List<ChatEntry> {
        if (primary.isEmpty()) return secondary.sortedBy { it.timestampMs }
        if (secondary.isEmpty()) return primary.sortedBy { it.timestampMs }

        val merged = ArrayList<ChatEntry>(primary.size + secondary.size)
        val primaryIms = ArrayList<ChatEntry>()

        for (entry in primary) {
            merged.add(entry)
            if (entry.kind == ChatKind.IM) {
                primaryIms.add(entry)
            }
        }

        val consumedPrimaryIm = BooleanArray(primaryIms.size)
        // First pass: exact serverMessageId matches take precedence over heuristic matches.
        val secondaryMatched = BooleanArray(secondary.size)
        for (sIdx in secondary.indices) {
            val sec = secondary[sIdx]
            val secId = sec.serverMessageId?.takeIf { it.isNotBlank() } ?: continue
            if (sec.kind != ChatKind.IM) continue
            val matchIdx = primaryIms.indices.firstOrNull { pIdx ->
                !consumedPrimaryIm[pIdx] && primaryIms[pIdx].serverMessageId == secId
            }
            if (matchIdx != null) {
                consumedPrimaryIm[matchIdx] = true
                secondaryMatched[sIdx] = true
            }
        }

        // Second pass: composite (sessionId, outgoing, normalizedText, bounded timestamp window).
        for (sIdx in secondary.indices) {
            if (secondaryMatched[sIdx]) continue
            val sec = secondary[sIdx]
            if (sec.kind != ChatKind.IM) {
                merged.add(sec)
                continue
            }
            var bestIdx = -1
            var bestDelta = Long.MAX_VALUE
            for (pIdx in primaryIms.indices) {
                if (consumedPrimaryIm[pIdx]) continue
                val pri = primaryIms[pIdx]
                if (isDuplicateIm(pri, sec, timestampWindowMs)) {
                    val delta = abs(pri.timestampMs - sec.timestampMs)
                    if (delta < bestDelta) {
                        bestDelta = delta
                        bestIdx = pIdx
                    }
                }
            }
            if (bestIdx >= 0) {
                consumedPrimaryIm[bestIdx] = true
                secondaryMatched[sIdx] = true
            } else {
                merged.add(sec)
            }
        }

        merged.sortWith(compareBy<ChatEntry> { it.timestampMs }.thenBy { it.id })
        return merged
    }

    /**
     * Filters out historical IM entries from [historical] that already appear in [live] (such as
     * `ReadOfflineMsgs` entries delivered during connect or live messages sent/received in this
     * session), using one-for-one consumption.
     */
    fun filterHistoricalDuplicatesAgainstLive(
        historical: List<ChatEntry>,
        live: List<ChatEntry>,
        timestampWindowMs: Long = DEFAULT_TIMESTAMP_WINDOW_MS,
    ): List<ChatEntry> {
        if (historical.isEmpty() || live.isEmpty()) return historical
        val liveIms = live.filter { it.kind == ChatKind.IM }
        if (liveIms.isEmpty()) return historical

        val consumedLive = BooleanArray(liveIms.size)
        val filtered = ArrayList<ChatEntry>(historical.size)
        for (entry in historical) {
            if (entry.kind != ChatKind.IM) {
                filtered.add(entry)
                continue
            }
            var bestIdx = -1
            var bestDelta = Long.MAX_VALUE
            for (lIdx in liveIms.indices) {
                if (consumedLive[lIdx]) continue
                if (isDuplicateIm(entry, liveIms[lIdx], timestampWindowMs)) {
                    val delta = abs(entry.timestampMs - liveIms[lIdx].timestampMs)
                    if (delta < bestDelta) {
                        bestDelta = delta
                        bestIdx = lIdx
                    }
                }
            }
            if (bestIdx >= 0) {
                consumedLive[bestIdx] = true
            } else {
                filtered.add(entry)
            }
        }
        return filtered
    }
}
