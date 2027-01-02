package app.linkpoint.core.chat

import java.util.Locale
import java.util.UUID

/**
 * Pure-Kotlin representation of a chat turn used for on-device summarization and smart replies.
 * Never mutates or replaces persisted transcript entries in `ChatLogStore`.
 */
data class ChatDigestMessage(
    val id: Long,
    val senderName: String,
    val text: String,
    val timestampMs: Long,
    val isOutgoing: Boolean = false,
    val isSystem: Boolean = false,
    val senderId: UUID? = null,
)

/**
 * Runtime tier that produced a [ChatDigestResult].
 */
enum class ChatDigestTier {
    /** Tier 1: On-device ML Kit GenAI Summarization via AICore / Gemini Nano. */
    AICORE_GENAI,

    /** Tier 2: Deterministic extractive summarizer available on all minSdk = 29 devices. */
    EXTRACTIVE_FALLBACK,
}

/**
 * Capability status of the Tier 1 on-device AICore / ML Kit GenAI Summarizer.
 */
enum class ChatAiCapabilityStatus {
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
}

/**
 * Input request for generating an on-device catch-up digest.
 */
data class ChatDigestRequest(
    val threadKey: String,
    val threadTitle: String,
    val messages: List<ChatDigestMessage>,
    val selfDisplayName: String? = null,
    val maxBullets: Int = DEFAULT_MAX_BULLETS,
) {
    companion object {
        const val DEFAULT_MAX_BULLETS: Int = 3
    }
}

/**
 * Locale-neutral semantic representation of a single catch-up digest bullet.
 * Rendered to localized user-facing text in `:app` using Android string resources.
 */
sealed class ChatDigestBullet {
    /** Direct mention of the resident. [senderName] is null when the sender name was blank. */
    data class Mention(
        val senderName: String?,
        val snippet: String,
    ) : ChatDigestBullet()

    /** Teleport invite or SLURL shared with an extracted region hint. */
    data class TeleportWithRegion(
        val senderName: String?,
        val regionHint: String,
        val snippet: String,
    ) : ChatDigestBullet()

    /** Teleport invite or SLURL shared without an extracted region hint. */
    data class Teleport(
        val senderName: String?,
        val snippet: String,
    ) : ChatDigestBullet()

    /** Open question from a speaker. */
    data class Question(
        val senderName: String?,
        val snippet: String,
    ) : ChatDigestBullet()

    /** Substantive speaker turn. */
    data class SpeakerTurn(
        val senderName: String?,
        val snippet: String,
    ) : ChatDigestBullet()

    /** Raw bullet text produced by Tier 1 on-device GenAI summarization. */
    data class RawText(
        val text: String,
    ) : ChatDigestBullet()
}

/**
 * Locale-neutral representation of a direct mention snippet in a catch-up digest.
 */
data class ChatDigestMention(
    val senderName: String?,
    val snippet: String,
)

/**
 * Locale-neutral semantic summary of a high-volume unread chat burst for Android notifications.
 * Rendered to a localized single-line string in `:app` using Android string and plural resources.
 */
data class NotificationCatchUpSummary(
    val unreadCount: Int,
    val singleSpeakerName: String?,
    val speakerCount: Int,
    val mentionCount: Int,
    val slurlCount: Int,
    val questionCount: Int,
    val highlightSnippet: String,
)

/**
 * Result of generating a catch-up digest for an unread burst or retained post-disconnect thread.
 */
data class ChatDigestResult(
    val threadKey: String,
    val bullets: List<ChatDigestBullet>,
    val mentions: List<ChatDigestMention>,
    val slurls: List<String>,
    val speakerCount: Int,
    val messageCount: Int,
    val tier: ChatDigestTier,
    val catchUpSummary: NotificationCatchUpSummary? = null,
)

/**
 * Typed key for Second Life contextual smart-reply suggestions, resolved via Android string
 * resources in `:app`.
 */
enum class SmartReplyKey {
    ON_MY_WAY_EXCL,
    SEND_TP_PLEASE,
    BE_THERE_IN_A_MIN,
    SENDING_TP_NOW,
    JUST_LANDED,
    HEY_HOWS_IT_GOING,
    HI_THERE,
    HEY_GOOD_TO_SEE_YOU,
    YOURE_WELCOME,
    ANYTIME,
    HAPPY_TO_HELP,
    NO_RUSH,
    SOUNDS_GOOD_SEE_YOU_SOON,
    OKAY_TAKE_YOUR_TIME,
    READY,
    SEE_YOU_SOON,
    SOUNDS_GOOD,
    YES_IM_HERE,
    ONE_SEC_CHECKING,
    SOUNDS_GOOD_EXCL,
    LET_ME_CHECK,
    NOT_RIGHT_NOW_SORRY,
    GOT_IT_THANKS,
    ON_MY_WAY,
}

/**
 * Locale-neutral smart-reply suggestion produced by `:core`.
 */
sealed class SmartReplySuggestion {
    /** Localized Second Life contextual reply identified by [key]. */
    data class Contextual(
        val key: SmartReplyKey,
    ) : SmartReplySuggestion()

    /** Free-text suggestion produced on-device by ML Kit Smart Reply. */
    data class FreeText(
        val text: String,
    ) : SmartReplySuggestion()
}

/**
 * Ranked contextual smart-reply candidate.
 */
data class SmartReplyCandidate(
    val suggestion: SmartReplySuggestion,
    val score: Int,
    val source: SmartReplySource,
)

enum class SmartReplySource {
    MLKIT_SMART_REPLY,
    SECONDLIFE_CONTEXT,
}

/**
 * Outcome of smart-reply generation for a thread.
 */
data class SmartReplyResult(
    val suggestions: List<SmartReplySuggestion>,
    val usedMlKit: Boolean,
    val timedOut: Boolean = false,
)

/**
 * Snapshot of an unread message burst captured right before the UI clears the unread counter.
 */
data class UnreadDigestSnapshot(
    val threadKey: String,
    val unreadCount: Int,
    val messages: List<ChatDigestMessage>,
)

/**
 * Pure-Kotlin contract for the two-tier on-device chat intelligence runtime.
 * Implemented in `:app` using ML Kit GenAI Summarization (Tier 1), deterministic extractive
 * fallback (Tier 2), and ML Kit Smart Reply + Second Life context ranking.
 */
interface ChatIntelligenceEngine {
    /** Probes whether Tier 1 AICore / GenAI summarization is available on this device. */
    suspend fun checkSummarizerCapability(): ChatAiCapabilityStatus

    /** Generates an on-device catch-up digest for [request], falling back cleanly to Tier 2. */
    suspend fun summarize(
        request: ChatDigestRequest,
        allowTier1Download: Boolean = false,
    ): ChatDigestResult

    /**
     * Generates up to [maxSuggestions] contextual smart-reply chips for [recentMessages]
     * strictly on-device within the engine's latency budget.
     */
    suspend fun suggestReplies(
        recentMessages: List<ChatDigestMessage>,
        selfDisplayName: String? = null,
        maxSuggestions: Int = DEFAULT_MAX_SUGGESTIONS,
    ): SmartReplyResult

    /** Clears any transient in-memory caches without touching persisted transcripts. */
    fun clearCache() {}

    /** Releases transient caches and idle clients under memory pressure. */
    fun trimMemory(aggressive: Boolean = false) {}

    /** Releases native / client resources. */
    fun close() {}

    companion object {
        const val DEFAULT_MAX_SUGGESTIONS: Int = 3
        const val SMART_REPLY_TIMEOUT_MS: Long = 250L
    }
}

/**
 * Pure-Kotlin Tier 2 engine that runs on pure JVM and on every Android `minSdk = 29` device
 * without requiring AICore or Google Play Services.
 */
class DeterministicChatIntelligenceEngine : ChatIntelligenceEngine {
    override suspend fun checkSummarizerCapability(): ChatAiCapabilityStatus = ChatAiCapabilityStatus.UNAVAILABLE

    override suspend fun summarize(
        request: ChatDigestRequest,
        allowTier1Download: Boolean,
    ): ChatDigestResult = ExtractiveChatDigestEngine.summarize(request)

    override suspend fun suggestReplies(
        recentMessages: List<ChatDigestMessage>,
        selfDisplayName: String?,
        maxSuggestions: Int,
    ): SmartReplyResult {
        val ranked = SecondLifeSmartReplyRanker.rank(
            recentMessages = recentMessages,
            mlKitSuggestions = emptyList(),
            selfDisplayName = selfDisplayName,
            maxSuggestions = maxSuggestions,
        )
        return SmartReplyResult(
            suggestions = ranked,
            usedMlKit = false,
            timedOut = false,
        )
    }
}

/**
 * Captures the unread tail of an IM or group transcript before `markImSessionRead` /
 * `markGroupChatRead` clears the unread count.
 */
object UnreadSliceCapture {
    const val DEFAULT_UNREAD_THRESHOLD: Int = 5
    const val MIN_UNREAD_THRESHOLD: Int = 2
    const val MAX_UNREAD_THRESHOLD: Int = 50
    const val MAX_CAPTURED_MESSAGES: Int = 80

    fun captureUnreadSlice(
        threadKey: String,
        messages: List<ChatDigestMessage>,
        unreadCount: Int,
        threshold: Int = DEFAULT_UNREAD_THRESHOLD,
        isOptedOut: Boolean = false,
    ): UnreadDigestSnapshot? {
        if (isOptedOut) return null
        val effectiveThreshold = threshold.coerceIn(MIN_UNREAD_THRESHOLD, MAX_UNREAD_THRESHOLD)
        if (unreadCount < effectiveThreshold) return null
        val incoming = messages.filter { !it.isSystem && !it.isOutgoing && it.text.isNotBlank() }
        if (incoming.isEmpty()) return null
        val sliceSize = unreadCount.coerceAtMost(MAX_CAPTURED_MESSAGES)
        val captured = incoming.takeLast(sliceSize)
        if (captured.size < effectiveThreshold && unreadCount < effectiveThreshold) return null
        return UnreadDigestSnapshot(
            threadKey = threadKey,
            unreadCount = unreadCount,
            messages = captured,
        )
    }
}

/**
 * Tier 2 deterministic extractive summarizer that groups direct mentions, teleport invites /
 * SLURLs, questions, and recent speaker turns without external network calls or AICore hardware.
 */
object ExtractiveChatDigestEngine {
    private const val MAX_SNIPPET_CHARS = 96

    private val slurlRegex = Regex(
        """(?i)\b(?:secondlife|sl|hop)://[^\s<>"]+|https?://maps\.secondlife\.com/secondlife/[^\s<>"]+""",
    )
    private val atMentionRegex = Regex("""@([A-Za-z0-9_.-]{2,32})""")
    private val teleportKeywords = listOf(
        "teleport",
        "tp me",
        "tp to",
        "send tp",
        "sending tp",
        "lure",
        "landmark",
        "join us at",
        "come to",
    )
    private val questionOpeners = listOf(
        "who ",
        "what ",
        "where ",
        "when ",
        "why ",
        "how ",
        "can ",
        "could ",
        "would ",
        "will ",
        "are ",
        "is ",
        "do ",
        "does ",
        "did ",
        "anyone ",
        "anybody ",
    )

    fun extractSlurls(messages: List<ChatDigestMessage>): List<String> {
        val found = LinkedHashSet<String>()
        for (msg in messages) {
            if (msg.isSystem) continue
            for (match in slurlRegex.findAll(msg.text)) {
                val cleaned = match.value.trimEnd('.', ',', ';', ')', ']', '!', '?')
                if (cleaned.isNotEmpty()) {
                    val _ = found.add(cleaned)
                }
            }
        }
        return found.toList()
    }

    fun isDirectMention(text: String, selfDisplayName: String?): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        if (!selfDisplayName.isNullOrBlank()) {
            val normalizedSelf = selfDisplayName.trim().lowercase(Locale.ROOT)
            val firstToken = normalizedSelf.substringBefore(' ').substringBefore('.')
            if (normalizedSelf.length >= 2 && containsWord(lower, normalizedSelf)) {
                return true
            }
            if (firstToken.length >= 3 && containsWord(lower, firstToken)) {
                return true
            }
        }
        return atMentionRegex.containsMatchIn(trimmed)
    }

    fun isQuestion(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.endsWith('?') || trimmed.endsWith('？') || trimmed.endsWith('؟')) return true
        val lower = trimmed.lowercase(Locale.ROOT)
        return questionOpeners.any { lower.startsWith(it) }
    }

    fun isTeleportInvite(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        if (slurlRegex.containsMatchIn(text)) return true
        return teleportKeywords.any { lower.contains(it) }
    }

    fun summarize(request: ChatDigestRequest): ChatDigestResult {
        val cleanMessages = request.messages.filter { !it.isSystem && it.text.isNotBlank() }
        val maxBullets = request.maxBullets.coerceIn(1, 5)
        if (cleanMessages.isEmpty()) {
            return ChatDigestResult(
                threadKey = request.threadKey,
                bullets = emptyList(),
                mentions = emptyList(),
                slurls = emptyList(),
                speakerCount = 0,
                messageCount = 0,
                tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
                catchUpSummary = null,
            )
        }

        val speakers = cleanMessages
            .map { it.senderName.trim() }
            .distinct()
        val slurls = extractSlurls(cleanMessages)
        val mentionMsgs = cleanMessages.filter { !it.isOutgoing && isDirectMention(it.text, request.selfDisplayName) }
        val teleportMsgs = cleanMessages.filter { !it.isOutgoing && isTeleportInvite(it.text) }
        val questionMsgs = cleanMessages.filter { !it.isOutgoing && isQuestion(it.text) }

        val bullets = ArrayList<ChatDigestBullet>(maxBullets)
        val seenBulletKeys = HashSet<String>(maxBullets * 2)
        val usedMessageIds = HashSet<Long>()

        fun addBullet(messageId: Long?, bullet: ChatDigestBullet) {
            if (bullets.size >= maxBullets) return
            val dedupKey = bulletDedupKey(bullet)
            if (dedupKey.isEmpty() || !seenBulletKeys.add(dedupKey)) return
            val _ = bullets.add(bullet)
            if (messageId != null) {
                val _ = usedMessageIds.add(messageId)
            }
        }

        // Priority 1: Direct mention of the resident
        mentionMsgs.lastOrNull()?.let { msg ->
            addBullet(
                msg.id,
                ChatDigestBullet.Mention(
                    senderName = msg.senderName.trim().takeIf { it.isNotEmpty() },
                    snippet = abbreviate(msg.text),
                ),
            )
        }

        // Priority 2: Teleport invite or SLURL shared
        teleportMsgs.lastOrNull { it.id !in usedMessageIds }?.let { msg ->
            val sender = msg.senderName.trim().takeIf { it.isNotEmpty() }
            val regionHint = slurls.lastOrNull()?.let(::extractRegionHint)
            val snippet = abbreviate(msg.text)
            val bullet = if (regionHint != null) {
                ChatDigestBullet.TeleportWithRegion(
                    senderName = sender,
                    regionHint = regionHint,
                    snippet = snippet,
                )
            } else {
                ChatDigestBullet.Teleport(
                    senderName = sender,
                    snippet = snippet,
                )
            }
            addBullet(msg.id, bullet)
        }

        // Priority 3: Open question
        questionMsgs.lastOrNull { it.id !in usedMessageIds }?.let { msg ->
            addBullet(
                msg.id,
                ChatDigestBullet.Question(
                    senderName = msg.senderName.trim().takeIf { it.isNotEmpty() },
                    snippet = abbreviate(msg.text),
                ),
            )
        }

        // Fill remaining slots with distinct recent speaker turns (most recent first, preferring substantive lines)
        val remaining = cleanMessages
            .asReversed()
            .filter { it.id !in usedMessageIds }
            .sortedByDescending { scoreTurn(it) }

        val seenSpeakers = HashSet<String>()
        for (msg in remaining) {
            if (bullets.size >= maxBullets) break
            val senderKey = msg.senderName.trim().lowercase(Locale.ROOT)
            if (seenSpeakers.add(senderKey) || speakers.size == 1) {
                addBullet(
                    msg.id,
                    ChatDigestBullet.SpeakerTurn(
                        senderName = msg.senderName.trim().takeIf { it.isNotEmpty() },
                        snippet = abbreviate(msg.text),
                    ),
                )
            }
        }
        // If still under maxBullets, allow additional turns from same speaker
        if (bullets.size < maxBullets) {
            for (msg in cleanMessages.asReversed()) {
                if (bullets.size >= maxBullets) break
                if (msg.id in usedMessageIds) continue
                addBullet(
                    msg.id,
                    ChatDigestBullet.SpeakerTurn(
                        senderName = msg.senderName.trim().takeIf { it.isNotEmpty() },
                        snippet = abbreviate(msg.text),
                    ),
                )
            }
        }

        val mentionSnippets = mentionMsgs
            .takeLast(3)
            .map {
                ChatDigestMention(
                    senderName = it.senderName.trim().takeIf { name -> name.isNotEmpty() },
                    snippet = abbreviate(it.text, 64),
                )
            }

        val catchUpSummary = summarizeNotificationCatchUp(
            messages = cleanMessages,
            totalUnreadCount = cleanMessages.size,
            selfDisplayName = request.selfDisplayName,
        )

        return ChatDigestResult(
            threadKey = request.threadKey,
            bullets = bullets,
            mentions = mentionSnippets,
            slurls = slurls,
            speakerCount = speakers.size,
            messageCount = cleanMessages.size,
            tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
            catchUpSummary = catchUpSummary,
        )
    }

    /**
     * Produces a structured catch-up summary for notification bursts exceeding `MAX_INBOX_LINES`.
     */
    fun summarizeNotificationCatchUp(
        messages: List<ChatDigestMessage>,
        totalUnreadCount: Int,
        selfDisplayName: String? = null,
    ): NotificationCatchUpSummary? {
        val clean = messages.filter { !it.isSystem && it.text.isNotBlank() }
        if (clean.isEmpty()) return null
        val speakers = clean.map { it.senderName.trim() }.distinct()
        val slurlCount = extractSlurls(clean).size
        val mentionCount = clean.count { !it.isOutgoing && isDirectMention(it.text, selfDisplayName) }
        val questionCount = clean.count { !it.isOutgoing && isQuestion(it.text) }
        val count = totalUnreadCount.coerceAtLeast(clean.size)
        val singleSpeakerName = if (speakers.size == 1) {
            speakers.first().takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val highlight = clean.lastOrNull { !it.isOutgoing && isDirectMention(it.text, selfDisplayName) }
            ?: clean.lastOrNull { !it.isOutgoing && isTeleportInvite(it.text) }
            ?: clean.lastOrNull { !it.isOutgoing && isQuestion(it.text) }
            ?: clean.firstOrNull { !it.isOutgoing }
            ?: clean.last()
        return NotificationCatchUpSummary(
            unreadCount = count,
            singleSpeakerName = singleSpeakerName,
            speakerCount = speakers.size,
            mentionCount = mentionCount,
            slurlCount = slurlCount,
            questionCount = questionCount,
            highlightSnippet = abbreviate(highlight.text, 64),
        )
    }

    /**
     * Parses raw GenAI bullet output into up to [maxBullets] clean [ChatDigestBullet.RawText] items.
     */
    fun parseBullets(
        rawSummary: String,
        maxBullets: Int = ChatDigestRequest.DEFAULT_MAX_BULLETS,
    ): List<ChatDigestBullet.RawText> {
        val limit = maxBullets.coerceIn(1, 5)
        return rawSummary
            .lineSequence()
            .map { line ->
                line.trim()
                    .removePrefix("•")
                    .removePrefix("-")
                    .removePrefix("*")
                    .replace(Regex("""^\d+[.)]\s*"""), "")
                    .trim()
            }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(limit)
            .map { ChatDigestBullet.RawText(it) }
            .toList()
    }

    private fun bulletDedupKey(bullet: ChatDigestBullet): String = when (bullet) {
        is ChatDigestBullet.Mention -> "m|${bullet.senderName.orEmpty().lowercase(Locale.ROOT)}|${bullet.snippet.lowercase(Locale.ROOT)}"
        is ChatDigestBullet.TeleportWithRegion -> "tr|${bullet.senderName.orEmpty().lowercase(Locale.ROOT)}|${bullet.regionHint.lowercase(Locale.ROOT)}|${bullet.snippet.lowercase(Locale.ROOT)}"
        is ChatDigestBullet.Teleport -> "t|${bullet.senderName.orEmpty().lowercase(Locale.ROOT)}|${bullet.snippet.lowercase(Locale.ROOT)}"
        is ChatDigestBullet.Question -> "q|${bullet.senderName.orEmpty().lowercase(Locale.ROOT)}|${bullet.snippet.lowercase(Locale.ROOT)}"
        is ChatDigestBullet.SpeakerTurn -> "s|${bullet.senderName.orEmpty().lowercase(Locale.ROOT)}|${bullet.snippet.lowercase(Locale.ROOT)}"
        is ChatDigestBullet.RawText -> bullet.text.trim().lowercase(Locale.ROOT)
    }

    private fun scoreTurn(msg: ChatDigestMessage): Int {
        var score = 0
        val len = msg.text.trim().length
        if (len in 16..180) score += 2
        if (len > 40) score += 1
        if (isQuestion(msg.text)) score += 3
        if (isTeleportInvite(msg.text)) score += 4
        if (!msg.isOutgoing) score += 1
        return score
    }

    private fun extractRegionHint(slurl: String): String? {
        val afterSecondlife = slurl
            .substringAfter("secondlife://", missingDelimiterValue = "")
            .ifEmpty { slurl.substringAfter("sl://", missingDelimiterValue = "") }
            .ifEmpty { slurl.substringAfter("/secondlife/", missingDelimiterValue = "") }
        if (afterSecondlife.isEmpty()) return null
        val rawRegion = afterSecondlife.substringBefore('/').replace("%20", " ").trim()
        return rawRegion.takeIf { it.isNotEmpty() }?.take(32)
    }

    private fun containsWord(haystackLower: String, needleLower: String): Boolean {
        val idx = haystackLower.indexOf(needleLower)
        if (idx < 0) return false
        val beforeOk = idx == 0 || !haystackLower[idx - 1].isLetterOrDigit()
        val afterIdx = idx + needleLower.length
        val afterOk = afterIdx >= haystackLower.length || !haystackLower[afterIdx].isLetterOrDigit()
        return beforeOk && afterOk
    }

    private fun abbreviate(text: String, maxChars: Int = MAX_SNIPPET_CHARS): String {
        val collapsed = text.trim().replace(Regex("""\s+"""), " ")
        if (collapsed.length <= maxChars) return collapsed
        return collapsed.take(maxChars - 1).trimEnd() + "…"
    }
}

/**
 * Second Life context-aware smart-reply ranker that merges ML Kit Smart Reply candidates with
 * Second Life domain replies (teleport invites, greetings, questions, thanks, BRB/AFK).
 */
object SecondLifeSmartReplyRanker {
    const val MAX_SUGGESTIONS: Int = 3
    private const val MAX_CHIP_LENGTH: Int = 48

    private val greetingRegex = Regex(
        """(?i)^(?:hi|hey|hello|heya|hiya|howdy|yo|sup|good\s+(?:morning|afternoon|evening)|welcome|wb)\b""",
    )
    private val thanksRegex = Regex(
        """(?i)\b(?:thanks|thank\s+you|thx|ty|tyvm|appreciate\s+it)\b""",
    )
    private val afkRegex = Regex(
        """(?i)\b(?:brb|afk|be\s+right\s+back|one\s+sec|sec|back\s+in\s+a\s+min)\b""",
    )
    private val whereRegex = Regex(
        """(?i)\b(?:where\s+are\s+you|wya|what\s+sim|which\s+region|where\s+at)\b""",
    )
    private val readyRegex = Regex(
        """(?i)\b(?:ready|omw|on\s+my\s+way|coming|heading\s+over|see\s+you)\b""",
    )

    fun rank(
        recentMessages: List<ChatDigestMessage>,
        mlKitSuggestions: List<String>,
        selfDisplayName: String? = null,
        maxSuggestions: Int = MAX_SUGGESTIONS,
        isPeerMuted: Boolean = false,
        isOptedOut: Boolean = false,
    ): List<SmartReplySuggestion> {
        if (isPeerMuted || isOptedOut) return emptyList()
        val limit = maxSuggestions.coerceIn(1, MAX_SUGGESTIONS)
        val nonSystem = recentMessages.filter { !it.isSystem && it.text.isNotBlank() }
        val latest = nonSystem.lastOrNull() ?: return emptyList()
        // Suppress chips when the user was the last speaker
        if (latest.isOutgoing) return emptyList()

        val candidates = ArrayList<SmartReplyCandidate>(8)
        val contextReplies = contextualSuggestionsFor(latest.text, selfDisplayName)
        contextReplies.forEachIndexed { index, replyKey ->
            val _ = candidates.add(
                SmartReplyCandidate(
                    suggestion = SmartReplySuggestion.Contextual(replyKey),
                    score = 100 - (index * 10),
                    source = SmartReplySource.SECONDLIFE_CONTEXT,
                ),
            )
        }

        mlKitSuggestions
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= MAX_CHIP_LENGTH }
            .forEachIndexed { index, reply ->
                // When the message is an explicit SL teleport invite, keep SL TP replies ranked above generic ML Kit replies;
                // otherwise prefer ML Kit's natural conversational replies with SL context as complementary options.
                val baseScore = if (ExtractiveChatDigestEngine.isTeleportInvite(latest.text)) {
                    85 - (index * 5)
                } else {
                    110 - (index * 5)
                }
                val _ = candidates.add(
                    SmartReplyCandidate(
                        suggestion = SmartReplySuggestion.FreeText(reply),
                        score = baseScore,
                        source = SmartReplySource.MLKIT_SMART_REPLY,
                    ),
                )
            }

        val seenContextual = HashSet<SmartReplyKey>()
        val seenFreeText = HashSet<String>()
        val result = ArrayList<SmartReplySuggestion>(limit)
        for (candidate in candidates.sortedByDescending { it.score }) {
            val isNew = when (val suggestion = candidate.suggestion) {
                is SmartReplySuggestion.Contextual -> seenContextual.add(suggestion.key)
                is SmartReplySuggestion.FreeText -> seenFreeText.add(suggestion.text.lowercase(Locale.ROOT))
            }
            if (isNew) {
                val _ = result.add(candidate.suggestion)
                if (result.size >= limit) break
            }
        }
        return result
    }

    private fun contextualSuggestionsFor(text: String, selfDisplayName: String?): List<SmartReplyKey> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()

        return when {
            ExtractiveChatDigestEngine.isTeleportInvite(trimmed) -> listOf(
                SmartReplyKey.ON_MY_WAY_EXCL,
                SmartReplyKey.SEND_TP_PLEASE,
                SmartReplyKey.BE_THERE_IN_A_MIN,
            )

            whereRegex.containsMatchIn(trimmed) -> listOf(
                SmartReplyKey.SENDING_TP_NOW,
                SmartReplyKey.ON_MY_WAY_EXCL,
                SmartReplyKey.JUST_LANDED,
            )

            greetingRegex.containsMatchIn(trimmed) -> listOf(
                SmartReplyKey.HEY_HOWS_IT_GOING,
                SmartReplyKey.HI_THERE,
                SmartReplyKey.HEY_GOOD_TO_SEE_YOU,
            )

            thanksRegex.containsMatchIn(trimmed) -> listOf(
                SmartReplyKey.YOURE_WELCOME,
                SmartReplyKey.ANYTIME,
                SmartReplyKey.HAPPY_TO_HELP,
            )

            afkRegex.containsMatchIn(trimmed) -> listOf(
                SmartReplyKey.NO_RUSH,
                SmartReplyKey.SOUNDS_GOOD_SEE_YOU_SOON,
                SmartReplyKey.OKAY_TAKE_YOUR_TIME,
            )

            readyRegex.containsMatchIn(trimmed) -> listOf(
                SmartReplyKey.READY,
                SmartReplyKey.SEE_YOU_SOON,
                SmartReplyKey.SOUNDS_GOOD,
            )

            ExtractiveChatDigestEngine.isQuestion(trimmed) -> {
                if (ExtractiveChatDigestEngine.isDirectMention(trimmed, selfDisplayName)) {
                    listOf(
                        SmartReplyKey.YES_IM_HERE,
                        SmartReplyKey.ONE_SEC_CHECKING,
                        SmartReplyKey.SOUNDS_GOOD_EXCL,
                    )
                } else {
                    listOf(
                        SmartReplyKey.SOUNDS_GOOD_EXCL,
                        SmartReplyKey.LET_ME_CHECK,
                        SmartReplyKey.NOT_RIGHT_NOW_SORRY,
                    )
                }
            }

            else -> listOf(
                SmartReplyKey.SOUNDS_GOOD_EXCL,
                SmartReplyKey.GOT_IT_THANKS,
                SmartReplyKey.ON_MY_WAY,
            )
        }
    }
}
