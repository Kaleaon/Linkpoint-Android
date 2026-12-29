package app.linkpoint.viewer.data

import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.KeywordTermMatcher
import java.time.Instant
import java.time.ZoneId

/** Routing outcome produced by [GroupNotificationPolicyEvaluator]. */
enum class GroupNotificationDecisionKind {
    /** Deliver immediately at normal group priority. */
    ALLOW_IMMEDIATE,

    /** Deliver immediately at elevated critical/keyword priority (breakthrough). */
    ALLOW_CRITICAL,

    /** Suppress immediate alerts and accumulate in the per-group batched digest queue. */
    BATCH_DIGEST,

    /** Suppress all immediate chimes, spoken readouts, and push notifications. */
    SUPPRESS,
}

/** Diagnostic reason explaining why a group notification was suppressed or batched. */
enum class GroupNotificationSuppressionReason {
    NONE,
    SNOOZED,
    MUTED,
    NEGATIVE_KEYWORD,
    QUIET_HOURS,
    MENTIONS_ONLY_NO_MATCH,
    BATCHED_DIGEST,
}

/** Deterministic evaluation result shared across background and foreground alert pipelines. */
data class GroupNotificationDecision(
    val kind: GroupNotificationDecisionKind,
    val reason: GroupNotificationSuppressionReason,
    val matchedPositiveKeyword: Boolean = false,
    val matchedAvatarMention: Boolean = false,
    val isQuietHoursActive: Boolean = false,
) {
    val shouldAlertImmediately: Boolean
        get() = kind == GroupNotificationDecisionKind.ALLOW_IMMEDIATE ||
            kind == GroupNotificationDecisionKind.ALLOW_CRITICAL

    val isCritical: Boolean
        get() = kind == GroupNotificationDecisionKind.ALLOW_CRITICAL

    val shouldQueueDigest: Boolean
        get() = kind == GroupNotificationDecisionKind.BATCH_DIGEST
}

/** Local device wall-clock minute-of-day (`0..1439`) and ISO day-of-week (`1` = Mon .. `7` = Sun). */
data class LocalWallClockTime(
    val minuteOfDay: Int,
    val dayOfWeek: Int,
) {
    companion object {
        fun fromEpochMs(
            nowMs: Long,
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): LocalWallClockTime {
            val zoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
            return LocalWallClockTime(
                minuteOfDay = zoned.hour * 60 + zoned.minute,
                dayOfWeek = zoned.dayOfWeek.value,
            )
        }
    }
}

/**
 * Bounded, thread-safe cache of compiled [KeywordTermMatcher] instances so per-group keyword
 * filters and avatar-mention matchers never recompile regexes on every incoming message.
 */
class GroupKeywordMatcherCache(private val maxEntries: Int = 64) {
    private data class CacheKey(
        val raw: String,
        val wholeWordsOnly: Boolean,
        val isAvatar: Boolean,
    )

    private val lock = Any()
    private val cache = object : LinkedHashMap<CacheKey, KeywordTermMatcher>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, KeywordTermMatcher>?): Boolean = size > maxEntries
    }

    fun getOrCompileTerms(
        rawKeywords: String,
        wholeWordsOnly: Boolean,
    ): KeywordTermMatcher {
        val trimmed = rawKeywords.trim()
        if (trimmed.isEmpty()) return KeywordTermMatcher.EMPTY
        val key = CacheKey(trimmed, wholeWordsOnly, isAvatar = false)
        return synchronized(lock) {
            cache.getOrPut(key) {
                KeywordAlertMatcher.compileTerms(trimmed, wholeWordsOnly = wholeWordsOnly)
            }
        }
    }

    fun getOrCompileAvatarMention(
        avatarName: String?,
        wholeWordsOnly: Boolean,
    ): KeywordTermMatcher {
        val trimmed = avatarName?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "—") return KeywordTermMatcher.EMPTY
        val key = CacheKey(trimmed, wholeWordsOnly, isAvatar = true)
        return synchronized(lock) {
            cache.getOrPut(key) {
                KeywordTermMatcher.compileList(
                    terms = KeywordAlertMatcher.extractAvatarMentionTerms(trimmed),
                    wholeWordsOnly = wholeWordsOnly,
                )
            }
        }
    }
}

/**
 * Pure-Kotlin shared evaluator enforcing identical per-group notification rules across
 * `BackgroundNotificationEventHandlers`, `ForegroundAlertRouter`, and `AlertEventClassifier`.
 *
 * Deterministic precedence order:
 * 1. Temporary snooze (`untilRelog` or active `snoozedUntilMs`) or `MUTED` delivery mode.
 * 2. Negative spam keywords (global or per-group).
 * 3. Quiet-hour schedule window (`AutomationScheduleWindow`), with optional mention/keyword breakthrough.
 * 4. Delivery mode (`MENTIONS_AND_KEYWORDS`, `BATCHED_DIGEST`, `ALL`).
 */
object GroupNotificationPolicyEvaluator {
    private val defaultCache = GroupKeywordMatcherCache()

    fun evaluate(
        text: String,
        rule: GroupNotificationRule,
        isUntilRelogSnoozed: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        localTime: LocalWallClockTime = LocalWallClockTime.fromEpochMs(nowMs),
        globalKeywordMatcher: KeywordAlertMatcher? = null,
        avatarName: String? = null,
        groupPositiveMatcher: KeywordTermMatcher? = null,
        groupNegativeMatcher: KeywordTermMatcher? = null,
        wholeWordsOnly: Boolean = globalKeywordMatcher?.config?.wholeWordsOnly ?: true,
        matcherCache: GroupKeywordMatcherCache = defaultCache,
    ): GroupNotificationDecision {
        // 1. Temporary snooze or MUTED delivery mode always wins first.
        if (isUntilRelogSnoozed || rule.isSnoozedAt(nowMs)) {
            return GroupNotificationDecision(
                kind = GroupNotificationDecisionKind.SUPPRESS,
                reason = GroupNotificationSuppressionReason.SNOOZED,
            )
        }
        if (rule.deliveryMode == GroupNotificationDeliveryMode.MUTED) {
            return GroupNotificationDecision(
                kind = GroupNotificationDecisionKind.SUPPRESS,
                reason = GroupNotificationSuppressionReason.MUTED,
            )
        }

        // 2. Negative spam keywords (global or per-group) suppress even if positive keywords match.
        val resolvedGroupNegative = groupNegativeMatcher
            ?: matcherCache.getOrCompileTerms(rule.negativeKeywords, wholeWordsOnly)
        if (globalKeywordMatcher?.matchesNegative(text) == true || resolvedGroupNegative.matches(text)) {
            return GroupNotificationDecision(
                kind = GroupNotificationDecisionKind.SUPPRESS,
                reason = GroupNotificationSuppressionReason.NEGATIVE_KEYWORD,
            )
        }

        // Compute positive high-signal indicators (global keywords, per-group keywords, explicit avatar mention).
        val matchedGlobalPositive = globalKeywordMatcher?.matches(text, KeywordAlertScope.GROUP_CHAT) == true
        val resolvedGroupPositive = groupPositiveMatcher
            ?: matcherCache.getOrCompileTerms(rule.positiveKeywords, wholeWordsOnly)
        val matchedGroupPositive = resolvedGroupPositive.matches(text)
        val matchedAvatarMention = matcherCache
            .getOrCompileAvatarMention(avatarName, wholeWordsOnly)
            .matches(text)
        val matchedPositiveKeyword = matchedGlobalPositive || matchedGroupPositive
        val isHighSignal = matchedPositiveKeyword || matchedAvatarMention

        // 3. Quiet-hour window (reusing AutomationScheduleWindow with midnight wraparound & day-of-week filter).
        val isQuietHoursActive = rule.quietHours?.isActiveAt(
            minuteOfDay = localTime.minuteOfDay,
            dayOfWeek = localTime.dayOfWeek,
        ) == true
        if (isQuietHoursActive) {
            if (rule.allowMentionsDuringQuietHours && isHighSignal) {
                return GroupNotificationDecision(
                    kind = GroupNotificationDecisionKind.ALLOW_CRITICAL,
                    reason = GroupNotificationSuppressionReason.NONE,
                    matchedPositiveKeyword = matchedPositiveKeyword,
                    matchedAvatarMention = matchedAvatarMention,
                    isQuietHoursActive = true,
                )
            }
            return if (rule.deliveryMode == GroupNotificationDeliveryMode.BATCHED_DIGEST) {
                GroupNotificationDecision(
                    kind = GroupNotificationDecisionKind.BATCH_DIGEST,
                    reason = GroupNotificationSuppressionReason.QUIET_HOURS,
                    isQuietHoursActive = true,
                )
            } else {
                GroupNotificationDecision(
                    kind = GroupNotificationDecisionKind.SUPPRESS,
                    reason = GroupNotificationSuppressionReason.QUIET_HOURS,
                    isQuietHoursActive = true,
                )
            }
        }

        // 4. Delivery mode outside quiet hours.
        return when (rule.deliveryMode) {
            GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS -> {
                if (isHighSignal) {
                    GroupNotificationDecision(
                        kind = GroupNotificationDecisionKind.ALLOW_CRITICAL,
                        reason = GroupNotificationSuppressionReason.NONE,
                        matchedPositiveKeyword = matchedPositiveKeyword,
                        matchedAvatarMention = matchedAvatarMention,
                    )
                } else {
                    GroupNotificationDecision(
                        kind = GroupNotificationDecisionKind.SUPPRESS,
                        reason = GroupNotificationSuppressionReason.MENTIONS_ONLY_NO_MATCH,
                    )
                }
            }

            GroupNotificationDeliveryMode.BATCHED_DIGEST -> {
                if (isHighSignal) {
                    GroupNotificationDecision(
                        kind = GroupNotificationDecisionKind.ALLOW_CRITICAL,
                        reason = GroupNotificationSuppressionReason.NONE,
                        matchedPositiveKeyword = matchedPositiveKeyword,
                        matchedAvatarMention = matchedAvatarMention,
                    )
                } else {
                    GroupNotificationDecision(
                        kind = GroupNotificationDecisionKind.BATCH_DIGEST,
                        reason = GroupNotificationSuppressionReason.BATCHED_DIGEST,
                    )
                }
            }

            GroupNotificationDeliveryMode.ALL -> {
                if (matchedPositiveKeyword) {
                    GroupNotificationDecision(
                        kind = GroupNotificationDecisionKind.ALLOW_CRITICAL,
                        reason = GroupNotificationSuppressionReason.NONE,
                        matchedPositiveKeyword = true,
                        matchedAvatarMention = matchedAvatarMention,
                    )
                } else {
                    GroupNotificationDecision(
                        kind = GroupNotificationDecisionKind.ALLOW_IMMEDIATE,
                        reason = GroupNotificationSuppressionReason.NONE,
                        matchedAvatarMention = matchedAvatarMention,
                    )
                }
            }

            GroupNotificationDeliveryMode.MUTED -> GroupNotificationDecision(
                kind = GroupNotificationDecisionKind.SUPPRESS,
                reason = GroupNotificationSuppressionReason.MUTED,
            )
        }
    }

    /**
     * Computes milliseconds remaining until a pending batched digest for [rule] may flush.
     *
     * Returns `0L` when the digest is eligible to flush immediately (outside quiet hours and
     * at least [GroupNotificationRule.digestIntervalMinutes] since [firstQueuedAtMs]).
     */
    fun computeNextDigestFlushDelayMs(
        rule: GroupNotificationRule,
        firstQueuedAtMs: Long,
        nowMs: Long,
        localTime: LocalWallClockTime = LocalWallClockTime.fromEpochMs(nowMs),
    ): Long {
        val quiet = rule.quietHours
        if (quiet != null && quiet.isActiveAt(localTime.minuteOfDay, localTime.dayOfWeek)) {
            val minutesUntilEnd = minutesUntilQuietWindowEnd(quiet, localTime.minuteOfDay)
            return (minutesUntilEnd.coerceAtLeast(1) * 60_000L)
        }
        val intervalMs = GroupNotificationRule.sanitizeDigestIntervalMinutes(rule.digestIntervalMinutes) * 60_000L
        val elapsedMs = (nowMs - firstQueuedAtMs).coerceAtLeast(0L)
        return (intervalMs - elapsedMs).coerceAtLeast(0L)
    }

    private fun minutesUntilQuietWindowEnd(
        window: AutomationScheduleWindow,
        minuteOfDay: Int,
    ): Int {
        if (window.startMinuteOfDay == window.endMinuteOfDay) {
            return AutomationScheduleWindow.MINUTES_PER_DAY - minuteOfDay
        }
        return if (minuteOfDay < window.endMinuteOfDay) {
            window.endMinuteOfDay - minuteOfDay
        } else {
            (AutomationScheduleWindow.MINUTES_PER_DAY - minuteOfDay) + window.endMinuteOfDay
        }
    }
}
