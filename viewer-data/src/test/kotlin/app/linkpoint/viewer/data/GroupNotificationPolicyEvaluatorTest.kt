package app.linkpoint.viewer.data

import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class GroupNotificationPolicyEvaluatorTest {

    private val defaultClock = LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 3) // Wednesday 14:00

    @Test
    fun precedenceOrdersSnoozeOverMutedOverNegativeKeywordOverQuietHoursOverDeliveryMode() {
        val quietAllDay = AutomationScheduleWindow(
            startMinuteOfDay = 0,
            endMinuteOfDay = 23 * 60 + 59,
            daysOfWeek = setOf(1, 2, 3, 4, 5, 6, 7),
        )
        val nowMs = 1_700_000_000_000L

        // 1. Temporary snooze beats everything, even with a watched keyword mention.
        val snoozedRule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.ALL,
            snoozedUntilMs = nowMs + 60_000L,
            quietHours = quietAllDay,
            allowMentionsDuringQuietHours = true,
            positiveKeywords = "urgent",
            negativeKeywords = "giveaway",
        )
        val snoozedDecision = GroupNotificationPolicyEvaluator.evaluate(
            text = "urgent giveaway for Alice",
            rule = snoozedRule,
            nowMs = nowMs,
            localTime = defaultClock,
            avatarName = "Alice Resident",
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, snoozedDecision.kind)
        assertEquals(GroupNotificationSuppressionReason.SNOOZED, snoozedDecision.reason)

        // 1b. Session until-relog snooze also wins with SNOOZED.
        val untilRelogDecision = GroupNotificationPolicyEvaluator.evaluate(
            text = "urgent",
            rule = snoozedRule.copy(snoozedUntilMs = null),
            isUntilRelogSnoozed = true,
            nowMs = nowMs,
            localTime = defaultClock,
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, untilRelogDecision.kind)
        assertEquals(GroupNotificationSuppressionReason.SNOOZED, untilRelogDecision.reason)

        // 2. MUTED beats negative keywords, quiet hours, and positive keywords.
        val mutedDecision = GroupNotificationPolicyEvaluator.evaluate(
            text = "urgent giveaway",
            rule = snoozedRule.copy(
                deliveryMode = GroupNotificationDeliveryMode.MUTED,
                snoozedUntilMs = null,
            ),
            nowMs = nowMs,
            localTime = defaultClock,
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, mutedDecision.kind)
        assertEquals(GroupNotificationSuppressionReason.MUTED, mutedDecision.reason)

        // 3. Negative spam keyword beats quiet-hours breakthrough and positive keywords.
        val negativeDecision = GroupNotificationPolicyEvaluator.evaluate(
            text = "urgent giveaway for Alice",
            rule = snoozedRule.copy(snoozedUntilMs = null),
            nowMs = nowMs,
            localTime = defaultClock,
            avatarName = "Alice Resident",
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, negativeDecision.kind)
        assertEquals(GroupNotificationSuppressionReason.NEGATIVE_KEYWORD, negativeDecision.reason)

        // 3b. Global negative spam keyword also suppresses.
        val globalMatcher = KeywordAlertMatcher.compile(
            KeywordAlertConfig(
                enabled = true,
                rawKeywords = "urgent",
                rawNegativeKeywords = "raffle",
                watchGroupChat = true,
            ),
        )
        val globalNegativeDecision = GroupNotificationPolicyEvaluator.evaluate(
            text = "urgent raffle now!",
            rule = GroupNotificationRule(deliveryMode = GroupNotificationDeliveryMode.ALL),
            nowMs = nowMs,
            localTime = defaultClock,
            globalKeywordMatcher = globalMatcher,
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, globalNegativeDecision.kind)
        assertEquals(GroupNotificationSuppressionReason.NEGATIVE_KEYWORD, globalNegativeDecision.reason)
    }

    @Test
    fun quietHoursOvernightWraparoundAndMentionBreakthrough() {
        val overnightWeeknights = AutomationScheduleWindow(
            startMinuteOfDay = 22 * 60, // 22:00
            endMinuteOfDay = 7 * 60, // 07:00
            daysOfWeek = setOf(1, 2, 3, 4, 5), // Mon-Fri
        )
        val ruleWithBreakthrough = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.ALL,
            quietHours = overnightWeeknights,
            allowMentionsDuringQuietHours = true,
            positiveKeywords = "build-night",
        )
        val ruleStrictQuiet = ruleWithBreakthrough.copy(allowMentionsDuringQuietHours = false)
        val nowMs = 1_700_000_000_000L

        // Monday 22:00 -> inside quiet hours -> routine message suppressed.
        val mon2200 = LocalWallClockTime(minuteOfDay = 22 * 60, dayOfWeek = 1)
        val routineQuiet = GroupNotificationPolicyEvaluator.evaluate(
            text = "anyone around?",
            rule = ruleWithBreakthrough,
            nowMs = nowMs,
            localTime = mon2200,
            avatarName = "Maya Linden",
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, routineQuiet.kind)
        assertEquals(GroupNotificationSuppressionReason.QUIET_HOURS, routineQuiet.reason)
        assertFalse(routineQuiet.shouldAlertImmediately)

        // Tuesday 02:30 -> overnight wraparound -> still quiet.
        val tue0230 = LocalWallClockTime(minuteOfDay = 2 * 60 + 30, dayOfWeek = 2)
        val overnight = GroupNotificationPolicyEvaluator.evaluate(
            text = "late night chatter",
            rule = ruleWithBreakthrough.copy(deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST),
            nowMs = nowMs,
            localTime = tue0230,
        )
        assertEquals(GroupNotificationDecisionKind.BATCH_DIGEST, overnight.kind)
        assertEquals(GroupNotificationSuppressionReason.QUIET_HOURS, overnight.reason)

        // Saturday 23:00 -> Saturday is NOT in Mon-Fri -> alerts immediately.
        val sat2300 = LocalWallClockTime(minuteOfDay = 23 * 60, dayOfWeek = 6)
        val weekendActive = GroupNotificationPolicyEvaluator.evaluate(
            text = "weekend party!",
            rule = ruleWithBreakthrough,
            nowMs = nowMs,
            localTime = sat2300,
        )
        assertEquals(GroupNotificationDecisionKind.ALLOW_IMMEDIATE, weekendActive.kind)
        assertEquals(GroupNotificationSuppressionReason.NONE, weekendActive.reason)

        // Tuesday 07:00 -> end boundary is exclusive -> alerts immediately.
        val tue0700 = LocalWallClockTime(minuteOfDay = 7 * 60, dayOfWeek = 2)
        val afterQuiet = GroupNotificationPolicyEvaluator.evaluate(
            text = "good morning",
            rule = ruleWithBreakthrough,
            nowMs = nowMs,
            localTime = tue0700,
        )
        assertEquals(GroupNotificationDecisionKind.ALLOW_IMMEDIATE, afterQuiet.kind)

        // Avatar mention breaks through quiet hours when allowMentionsDuringQuietHours = true.
        val mentionBreakthrough = GroupNotificationPolicyEvaluator.evaluate(
            text = "Hey Maya, can you check region 4?",
            rule = ruleWithBreakthrough,
            nowMs = nowMs,
            localTime = mon2200,
            avatarName = "Maya Resident",
        )
        assertEquals(GroupNotificationDecisionKind.ALLOW_CRITICAL, mentionBreakthrough.kind)
        assertTrue(mentionBreakthrough.matchedAvatarMention)

        // Group watched keyword breaks through quiet hours when enabled.
        val keywordBreakthrough = GroupNotificationPolicyEvaluator.evaluate(
            text = "Starting build-night on sandbox",
            rule = ruleWithBreakthrough,
            nowMs = nowMs,
            localTime = mon2200,
            avatarName = "Maya Resident",
        )
        assertEquals(GroupNotificationDecisionKind.ALLOW_CRITICAL, keywordBreakthrough.kind)
        assertTrue(keywordBreakthrough.matchedPositiveKeyword)

        // Same mention is suppressed when allowMentionsDuringQuietHours = false.
        val blockedBreakthrough = GroupNotificationPolicyEvaluator.evaluate(
            text = "Hey Maya, can you check region 4?",
            rule = ruleStrictQuiet,
            nowMs = nowMs,
            localTime = mon2200,
            avatarName = "Maya Resident",
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, blockedBreakthrough.kind)
        assertEquals(GroupNotificationSuppressionReason.QUIET_HOURS, blockedBreakthrough.reason)
    }

    @Test
    fun mentionsOnlyAndBatchedDigestModesWorkAsExpected() {
        val nowMs = 1_700_000_000_000L
        val mentionsRule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS,
            positiveKeywords = "release",
        )

        val suppressed = GroupNotificationPolicyEvaluator.evaluate(
            text = "just chatting about coffee",
            rule = mentionsRule,
            nowMs = nowMs,
            localTime = defaultClock,
            avatarName = "Kalea Resident",
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, suppressed.kind)
        assertEquals(GroupNotificationSuppressionReason.MENTIONS_ONLY_NO_MATCH, suppressed.reason)

        val matched = GroupNotificationPolicyEvaluator.evaluate(
            text = "The release build is ready",
            rule = mentionsRule,
            nowMs = nowMs,
            localTime = defaultClock,
            avatarName = "Kalea Resident",
        )
        assertEquals(GroupNotificationDecisionKind.ALLOW_CRITICAL, matched.kind)
        assertTrue(matched.matchedPositiveKeyword)

        val digestRule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
            digestIntervalMinutes = 15,
        )
        val queued = GroupNotificationPolicyEvaluator.evaluate(
            text = "routine group message",
            rule = digestRule,
            nowMs = nowMs,
            localTime = defaultClock,
        )
        assertEquals(GroupNotificationDecisionKind.BATCH_DIGEST, queued.kind)
        assertEquals(GroupNotificationSuppressionReason.BATCHED_DIGEST, queued.reason)
    }

    @Test
    fun regexMetacharactersInPositiveAndNegativeKeywordsAreSafelyQuoted() {
        val rule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.ALL,
            negativeKeywords = "[free]+, (sale).*, \$100",
        )
        val nowMs = 1_700_000_000_000L

        // Literal "[free]+" suppresses, whereas "freeee" does NOT match as a regex quantifier.
        val literalMatch = GroupNotificationPolicyEvaluator.evaluate(
            text = "Grab [free]+ tokens here",
            rule = rule,
            nowMs = nowMs,
            localTime = defaultClock,
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, literalMatch.kind)
        assertEquals(GroupNotificationSuppressionReason.NEGATIVE_KEYWORD, literalMatch.reason)

        val regexInjectionAttempt = GroupNotificationPolicyEvaluator.evaluate(
            text = "Totally freeee coffee at the cafe",
            rule = rule,
            nowMs = nowMs,
            localTime = defaultClock,
        )
        assertEquals(GroupNotificationDecisionKind.ALLOW_IMMEDIATE, regexInjectionAttempt.kind)

        val dollarLiteral = GroupNotificationPolicyEvaluator.evaluate(
            text = "Win \$100 in the lobby",
            rule = rule,
            nowMs = nowMs,
            localTime = defaultClock,
        )
        assertEquals(GroupNotificationDecisionKind.SUPPRESS, dollarLiteral.kind)
        assertEquals(GroupNotificationSuppressionReason.NEGATIVE_KEYWORD, dollarLiteral.reason)
    }

    @Test
    fun codecRoundTripAndLegacySilenceMigrationAreLossless() {
        val groupA = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val groupB = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val nowMs = 1_700_000_000_000L

        val original = mapOf(
            groupA to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                snoozedUntilMs = nowMs + 900_000L,
                quietHours = AutomationScheduleWindow(
                    startMinuteOfDay = 22 * 60,
                    endMinuteOfDay = 8 * 60,
                    daysOfWeek = setOf(1, 2, 3, 4, 5),
                ),
                allowMentionsDuringQuietHours = false,
                digestIntervalMinutes = 60,
                positiveKeywords = "release, deploy",
                negativeKeywords = "giveaway, raffle",
            ),
            groupB to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.MUTED,
            ),
        )

        val encoded = GroupNotificationRulesCodec.encode(original, nowMs = nowMs)
        val decoded = GroupNotificationRulesCodec.decode(encoded, nowMs = nowMs)
        assertEquals(original, decoded)

        // Malformed JSON safely yields empty map without throwing.
        assertEquals(emptyMap<UUID, GroupNotificationRule>(), GroupNotificationRulesCodec.decode("{invalid", nowMs))

        // Lossless migration from PersistedGroupSilence.
        val legacy = mapOf(
            groupA to PersistedGroupSilence.Indefinite,
            groupB to PersistedGroupSilence.SnoozedUntil(nowMs + 3_600_000L),
            UUID.randomUUID() to PersistedGroupSilence.SnoozedUntil(nowMs - 1_000L), // expired
        )
        val migrated = GroupNotificationRulesCodec.migrateFromLegacySilence(legacy, nowMs = nowMs)
        assertEquals(2, migrated.size)
        assertEquals(GroupNotificationDeliveryMode.MUTED, migrated[groupA]?.deliveryMode)
        assertNull(migrated[groupA]?.snoozedUntilMs)
        assertEquals(GroupNotificationDeliveryMode.ALL, migrated[groupB]?.deliveryMode)
        assertEquals(nowMs + 3_600_000L, migrated[groupB]?.snoozedUntilMs)
    }

    @Test
    fun computeNextDigestFlushDelayHandlesDigestIntervalAndQuietHoursEnd() {
        val nowMs = 1_700_000_000_000L
        val digestRule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
            digestIntervalMinutes = 30,
        )
        val delayMs = GroupNotificationPolicyEvaluator.computeNextDigestFlushDelayMs(
            rule = digestRule,
            firstQueuedAtMs = nowMs,
            nowMs = nowMs,
            localTime = defaultClock,
        )
        assertEquals(30L * 60_000L, delayMs)

        // Once interval has elapsed, flush delay is 0ms.
        val readyMs = GroupNotificationPolicyEvaluator.computeNextDigestFlushDelayMs(
            rule = digestRule,
            firstQueuedAtMs = nowMs - 31L * 60_000L,
            nowMs = nowMs,
            localTime = defaultClock,
        )
        assertEquals(0L, readyMs)

        val quietRule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
            quietHours = AutomationScheduleWindow(
                startMinuteOfDay = 22 * 60,
                endMinuteOfDay = 7 * 60,
                daysOfWeek = setOf(1, 2, 3, 4, 5),
            ),
        )
        // Monday 23:00 -> 8 hours until Tuesday 07:00
        val mon2300 = LocalWallClockTime(minuteOfDay = 23 * 60, dayOfWeek = 1)
        val quietDelayMs = GroupNotificationPolicyEvaluator.computeNextDigestFlushDelayMs(
            rule = quietRule,
            firstQueuedAtMs = nowMs,
            nowMs = nowMs,
            localTime = mon2300,
        )
        assertEquals(8L * 60L * 60_000L, quietDelayMs)
    }
}
