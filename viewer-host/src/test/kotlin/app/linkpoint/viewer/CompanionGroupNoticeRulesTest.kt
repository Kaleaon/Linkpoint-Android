package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.LocalWallClockTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionGroupNoticeRulesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingPoster : BackgroundNotificationPoster {
        val postedConversations = LinkedHashMap<Int, UnreadConversationSnapshot>()
        val postEvents = ArrayList<Pair<UnreadConversationSnapshot, Boolean>>()
        val cancelledIds = ArrayList<Int>()
        var latestSummary: UnreadSummarySnapshot? = null

        override fun ensureChannelsRegistered() = Unit

        override fun postConversation(
            snapshot: UnreadConversationSnapshot,
            onlyAlertOnce: Boolean,
            silent: Boolean,
        ) {
            postedConversations[snapshot.notificationId] = snapshot
            val _ = postEvents.add(snapshot to onlyAlertOnce)
        }

        override fun postSummary(snapshot: UnreadSummarySnapshot) {
            latestSummary = snapshot
        }

        override fun cancel(notificationId: Int) {
            val _ = cancelledIds.add(notificationId)
            if (notificationId == NotificationIdAllocator.SUMMARY_NOTIFICATION_ID) {
                latestSummary = null
            } else {
                val _ = postedConversations.remove(notificationId)
            }
        }
    }

    private fun notice(
        groupId: UUID,
        subject: String,
        body: String,
        timestampMs: Long = 1_700_000_000_000L,
        groupName: String = "Builders Guild",
        senderName: String = "Mod.Elena",
    ): GroupNotice = GroupNotice(
        id = UUID.randomUUID(),
        groupId = groupId,
        groupName = groupName,
        senderName = senderName,
        subject = subject,
        body = body,
        timestampMs = timestampMs,
    )

    @Test
    fun companionFilterPolicyLoadsCachesPrunesInvalidatesAndEvictsV2RulesWithIsolation() = runTest(UnconfinedTestDispatcher()) {
        val primaryGridGroupId = UUID.randomUUID()
        val osGridGroupId = UUID.randomUUID()
        val scopePrimaryGrid = "secondlife|aria.trader"
        val scopeOsGridA = "osgrid|kai.builder"
        val scopeOsGridB = "osgrid|mira.merchant"
        val detachedScope = "secondlife|detached.alt"

        var nowMs = 1_700_000_000_000L
        var osGridLoadCount = 0
        var primaryRule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS,
            positiveKeywords = "deploy",
        )
        var primaryUntilRelog = true
        var osGridRules: Map<UUID, GroupNotificationRule> = mapOf(
            osGridGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                snoozedUntilMs = nowMs + 60_000L,
                digestIntervalMinutes = 15,
            ),
        )

        val kaiSession = ViewerSession(http = UrlConnectionHttp(), scope = backgroundScope)
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeOsGridA) kaiSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { scope ->
                when (scope) {
                    scopePrimaryGrid -> "agni"
                    scopeOsGridA, scopeOsGridB -> "osgrid"
                    else -> null
                }
            },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            clock = { nowMs },
            avatarNameFallbackProvider = { scope ->
                when (scope) {
                    scopePrimaryGrid -> "Aria.Trader"
                    scopeOsGridA -> "Kai.Builder"
                    else -> null
                }
            },
            primaryGroupNotificationRule = { groupId, _ ->
                if (groupId == primaryGridGroupId) primaryRule else GroupNotificationRule()
            },
            primaryIsGroupUntilRelogSnoozed = { groupId ->
                groupId == primaryGridGroupId && primaryUntilRelog
            },
            groupNotificationRulesLoader = { gridScope, _ ->
                if (gridScope == "osgrid") {
                    osGridLoadCount++
                    osGridRules
                } else {
                    emptyMap()
                }
            },
        )

        // Primary grid companion reuses live primary V2 rule and untilRelog snooze without hitting non-primary loader.
        assertEquals(primaryRule, policy.groupNotificationRule(scopePrimaryGrid, primaryGridGroupId, nowMs))
        assertTrue(policy.isGroupUntilRelogSnoozed(scopePrimaryGrid, primaryGridGroupId))
        assertEquals(0, osGridLoadCount)

        // Live updates on primary grid take effect immediately.
        primaryRule = GroupNotificationRule(deliveryMode = GroupNotificationDeliveryMode.ALL)
        primaryUntilRelog = false
        assertEquals(primaryRule, policy.groupNotificationRule(scopePrimaryGrid, primaryGridGroupId, nowMs))
        assertFalse(policy.isGroupUntilRelogSnoozed(scopePrimaryGrid, primaryGridGroupId))

        // Non-primary grid companion loads and caches V2 rules, and never inherits primary untilRelog.
        val firstOsRule = policy.groupNotificationRule(scopeOsGridA, osGridGroupId, nowMs)
        assertEquals(GroupNotificationDeliveryMode.BATCHED_DIGEST, firstOsRule.deliveryMode)
        assertEquals(nowMs + 60_000L, firstOsRule.snoozedUntilMs)
        assertTrue(policy.isGroupMuted(scopeOsGridA, osGridGroupId, nowMs))
        assertFalse(policy.isGroupUntilRelogSnoozed(scopeOsGridA, osGridGroupId))
        assertEquals(1, osGridLoadCount)

        // Second companion on the same grid hits the cache.
        val secondOsRule = policy.groupNotificationRule(scopeOsGridB, osGridGroupId, nowMs)
        assertEquals(firstOsRule, secondOsRule)
        assertEquals(1, osGridLoadCount)

        // Advancing past snoozedUntilMs prunes the expired snooze while retaining BATCHED_DIGEST.
        nowMs += 61_000L
        val prunedRule = policy.groupNotificationRule(scopeOsGridA, osGridGroupId, nowMs)
        assertEquals(GroupNotificationDeliveryMode.BATCHED_DIGEST, prunedRule.deliveryMode)
        assertNull(prunedRule.snoozedUntilMs)
        assertFalse(policy.isGroupMuted(scopeOsGridA, osGridGroupId, nowMs))
        assertEquals(1, osGridLoadCount)

        // invalidateGroupMuteRules clears the cached V2 rules so edits reload immediately.
        osGridRules = mapOf(
            osGridGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS,
                negativeKeywords = "spam",
            ),
        )
        policy.invalidateGroupMuteRules("osgrid")
        val reloadedRule = policy.groupNotificationRule(scopeOsGridA, osGridGroupId, nowMs)
        assertEquals(GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS, reloadedRule.deliveryMode)
        assertEquals("spam", reloadedRule.negativeKeywords)
        assertEquals(2, osGridLoadCount)

        // Evicting one of two accounts sharing osgrid preserves the shared grid cache; evicting the last clears it.
        policy.evictAccount(scopeOsGridA)
        assertEquals(GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS, policy.groupNotificationRule(scopeOsGridB, osGridGroupId, nowMs).deliveryMode)
        assertEquals(2, osGridLoadCount)

        policy.evictAccount(scopeOsGridB)
        assertEquals(GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS, policy.groupNotificationRule(scopeOsGridA, osGridGroupId, nowMs).deliveryMode)
        assertEquals(3, osGridLoadCount)

        // Detached companion session fails safely without falling back to primary state.
        assertFalse(policy.isDoNotDisturb(detachedScope))
        assertTrue(policy.mutedIds(detachedScope).isEmpty())
        assertNull(policy.avatarName(detachedScope))
        assertEquals(GroupNotificationRule(), policy.groupNotificationRule(detachedScope, osGridGroupId, nowMs))
        assertFalse(policy.isGroupUntilRelogSnoozed(detachedScope, primaryGridGroupId))
    }

    @Test
    fun foregroundCompanionGroupNoticeEnforcesMutedGroupIdQuietHoursMentionsOnlyNegativeKeywordsAndDigest() = runTest(UnconfinedTestDispatcher()) {
        val playedEffects = mutableListOf<UiSoundEffect>()
        val scopeAria = "secondlife|aria.trader"
        val quietGroupId = UUID.randomUUID()
        val mentionsOnlyGroupId = UUID.randomUUID()
        val digestGroupId = UUID.randomUUID()
        val mutedByIdGroupId = UUID.randomUUID()
        val untilRelogGroupId = UUID.randomUUID()

        val nowMs = 1_700_000_000_000L
        var wallClock = LocalWallClockTime(minuteOfDay = 23 * 60, dayOfWeek = 1) // Mon 23:00 (inside quiet hours)

        val companionSession = ViewerSession(http = UrlConnectionHttp(), scope = backgroundScope)
        (companionSession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(mutedByIdGroupId)

        val rulesByGroup = mapOf(
            quietGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.ALL,
                quietHours = AutomationScheduleWindow(
                    startMinuteOfDay = 22 * 60,
                    endMinuteOfDay = 7 * 60,
                    daysOfWeek = setOf(1, 2, 3, 4, 5),
                ),
                allowMentionsDuringQuietHours = true,
                positiveKeywords = "urgent",
                negativeKeywords = "raffle",
            ),
            mentionsOnlyGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS,
                positiveKeywords = "event",
                negativeKeywords = "ads",
            ),
            digestGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
            ),
            mutedByIdGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.ALL,
                positiveKeywords = "urgent",
            ),
        )
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAria) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { "agni" },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            clock = { nowMs },
            avatarNameFallbackProvider = { scope -> if (scope == scopeAria) "Aria.Trader" else null },
            primaryGroupNotificationRule = { groupId, _ -> rulesByGroup[groupId] ?: GroupNotificationRule() },
            primaryIsGroupUntilRelogSnoozed = { groupId -> groupId == untilRelogGroupId },
        )
        val router = ForegroundAlertRouter(
            scope = backgroundScope,
            chat = MutableStateFlow(emptyList()),
            groupChat = MutableStateFlow(emptyMap()),
            conferenceChat = MutableStateFlow(emptyMap()),
            offers = MutableStateFlow(emptyList()),
            dialogs = MutableStateFlow(emptyList()),
            scriptPermissions = MutableStateFlow(emptyList()),
            paymentNotices = MutableStateFlow(emptyList()),
            groupNotices = MutableStateFlow(emptyList()),
            playSound = { effect, _, _, _, _, _ ->
                val _ = playedEffects.add(effect)
            },
            companionFilterPolicy = policy,
            clock = { nowMs },
            localTimeProvider = { wallClock },
            selfNameProvider = { "Primary.Resident" },
        )

        // 1. Muted group ID blocks before policy/keyword evaluation even when positive keyword + avatar mention match.
        router.onCompanionGroupNotice(scopeAria, notice(mutedByIdGroupId, "Urgent for Aria.Trader", "Please check immediately"))
        assertTrue(playedEffects.isEmpty())

        // 2. Primary until-relog snooze on shared primary grid suppresses companion foreground notice.
        router.onCompanionGroupNotice(scopeAria, notice(untilRelogGroupId, "Routine update", "Body"))
        assertTrue(playedEffects.isEmpty())

        // 3. Quiet hours suppresses routine notice and primary-avatar mention (must not leak primary avatar name).
        router.onCompanionGroupNotice(scopeAria, notice(quietGroupId, "Late announcement", "General chatter"))
        router.onCompanionGroupNotice(scopeAria, notice(quietGroupId, "Hey Primary.Resident", "Mentioning primary only"))
        assertTrue(playedEffects.isEmpty())

        // 4. Negative keyword suppresses even when positive keyword and companion avatar mention match.
        router.onCompanionGroupNotice(scopeAria, notice(quietGroupId, "Urgent raffle for Aria.Trader", "Win prizes"))
        assertTrue(playedEffects.isEmpty())

        // 5. Quiet hours allows critical breakthrough for companion avatar mention and positive keyword.
        router.onCompanionGroupNotice(scopeAria, notice(quietGroupId, "Attention Aria.Trader", "Your vendor needs restock"))
        router.onCompanionGroupNotice(scopeAria, notice(quietGroupId, "Urgent restart", "Sim going down"))
        assertEquals(listOf(UiSoundEffect.KEYWORD_ALERT, UiSoundEffect.KEYWORD_ALERT), playedEffects)

        // 6. Mentions-only suppresses non-matches and negative keywords, plays critical chime on match.
        wallClock = LocalWallClockTime(minuteOfDay = 14 * 60, dayOfWeek = 1)
        router.onCompanionGroupNotice(scopeAria, notice(mentionsOnlyGroupId, "Weekly notes", "Nothing urgent"))
        router.onCompanionGroupNotice(scopeAria, notice(mentionsOnlyGroupId, "Event ads", "Promo spam"))
        assertEquals(2, playedEffects.size)

        router.onCompanionGroupNotice(scopeAria, notice(mentionsOnlyGroupId, "Live event", "Starts in 10 minutes"))
        assertEquals(UiSoundEffect.KEYWORD_ALERT, playedEffects.last())
        assertEquals(3, playedEffects.size)

        // 7. BATCH_DIGEST suppresses routine foreground chimes, while routine ALL notice outside quiet hours plays GROUP_NOTICE.
        router.onCompanionGroupNotice(scopeAria, notice(digestGroupId, "Digest item", "Batched for later"))
        assertEquals(3, playedEffects.size)

        router.onCompanionGroupNotice(scopeAria, notice(quietGroupId, "Afternoon update", "Normal announcement"))
        assertEquals(UiSoundEffect.GROUP_NOTICE, playedEffects.last())
        assertEquals(4, playedEffects.size)
    }

    @Test
    fun backgroundCompanionGroupNoticeEnforcesV2RulesAndIsolatedCompanionDigests() = runTest {
        val poster = RecordingPoster()
        val primarySession = ViewerSession(http = UrlConnectionHttp(), scope = backgroundScope)
        val companionSession = ViewerSession(http = UrlConnectionHttp(), scope = backgroundScope)
        val scopeAria = "osgrid|aria.trader"
        val sharedGroupId = UUID.randomUUID()
        val quietGroupId = UUID.randomUUID()
        val mentionsOnlyGroupId = UUID.randomUUID()

        var nowMs = 1_700_000_000_000L
        var wallClock = LocalWallClockTime(minuteOfDay = 23 * 60, dayOfWeek = 1) // Mon 23:00 (inside quiet hours)

        // Primary DND is enabled and must NOT block companion notices or companion digests.
        primarySession.setDoNotDisturb(true)

        val osGridRules = mapOf(
            sharedGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
                digestIntervalMinutes = 15,
                quietHours = AutomationScheduleWindow(
                    startMinuteOfDay = 22 * 60,
                    endMinuteOfDay = 7 * 60,
                    daysOfWeek = setOf(1, 2, 3, 4, 5),
                ),
                allowMentionsDuringQuietHours = true,
                positiveKeywords = "emergency",
            ),
            quietGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.ALL,
                quietHours = AutomationScheduleWindow(
                    startMinuteOfDay = 22 * 60,
                    endMinuteOfDay = 7 * 60,
                    daysOfWeek = setOf(1, 2, 3, 4, 5),
                ),
                allowMentionsDuringQuietHours = true,
                negativeKeywords = "spam",
            ),
            mentionsOnlyGroupId to GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS,
                positiveKeywords = "auction",
            ),
        )
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAria) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { "osgrid" },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            clock = { nowMs },
            avatarNameFallbackProvider = { scope -> if (scope == scopeAria) "Aria.Trader" else null },
            groupNotificationRulesLoader = { gridScope, _ ->
                if (gridScope == "osgrid") osGridRules else emptyMap()
            },
        )
        val manager = BackgroundNotificationManager(
            session = primarySession,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            localTimeProvider = { wallClock },
            companionFilterPolicy = policy,
            groupNotificationRuleProvider = { GroupNotificationRule(deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST, digestIntervalMinutes = 15) },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        // Quiet-hours non-match, negative keyword, and mentions-only non-match are suppressed.
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(quietGroupId, "Late ping", "No mention here", nowMs))
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(quietGroupId, "Aria.Trader spam", "Blocked negative keyword", nowMs))
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(mentionsOnlyGroupId, "Routine news", "No keyword", nowMs))
        assertTrue(poster.postEvents.isEmpty())

        // Mention breakthrough during quiet hours posts immediately on KEYWORD_ALERTS with ALT_MONITOR deep link and allowReply = false.
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(quietGroupId, "Aria.Trader needed", "Come to sandbox", nowMs))
        assertEquals(1, poster.postEvents.size)
        val (breakthroughSnapshot, breakthroughOnlyAlertOnce) = poster.postEvents[0]
        assertEquals(BackgroundNotificationManager.companionGroupNoticeKey(scopeAria, quietGroupId), breakthroughSnapshot.conversationKey)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, breakthroughSnapshot.deliveryChannel)
        assertEquals(NotificationDestination.ALT_MONITOR, breakthroughSnapshot.deepLink.destination)
        assertFalse(breakthroughSnapshot.allowReply)
        assertFalse(breakthroughOnlyAlertOnce)

        // BATCHED_DIGEST notice during quiet hours queues under companion key (not primary groupChatKey) and does not post immediately.
        val companionDigestKey = BackgroundNotificationManager.PendingGroupDigestKey.companion(scopeAria, sharedGroupId)
        val primaryDigestKey = BackgroundNotificationManager.PendingGroupDigestKey.primary(sharedGroupId)
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(sharedGroupId, "Overnight 1", "First item", nowMs + 1_000L))
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(sharedGroupId, "Overnight 2", "Second item", nowMs + 2_000L))
        assertEquals(1, poster.postEvents.size)
        assertTrue(manager.pendingGroupDigests.containsKey(companionDigestKey))
        assertFalse(manager.pendingGroupDigests.containsKey(primaryDigestKey))

        // Critical positive keyword in BATCHED_DIGEST group breaks through immediately.
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(sharedGroupId, "Emergency", "Server maintenance now", nowMs + 3_000L))
        assertEquals(2, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, poster.postEvents[1].first.deliveryChannel)

        // Primary teardown must preserve companion pending digest buckets.
        manager.cancelPrimaryBackgroundNotifications()
        assertTrue(manager.pendingGroupDigests.containsKey(companionDigestKey))

        // Still inside quiet hours: flush does not drain companion digest yet.
        nowMs += 20L * 60_000L
        manager.flushPendingGroupDigests(nowMs)
        assertEquals(2, poster.postEvents.size)
        assertTrue(manager.pendingGroupDigests.containsKey(companionDigestKey))

        // After quiet hours end (Tue 07:05), companion digest flushes under companionGroupNoticeKey with ALT_MONITOR and allowReply = false.
        wallClock = LocalWallClockTime(minuteOfDay = 7 * 60 + 5, dayOfWeek = 2)
        nowMs += 8L * 60L * 60_000L
        manager.flushPendingGroupDigests(nowMs)
        assertEquals(3, poster.postEvents.size)
        val digestSnapshot = poster.postEvents[2].first
        assertEquals(BackgroundNotificationManager.companionGroupNoticeKey(scopeAria, sharedGroupId), digestSnapshot.conversationKey)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, digestSnapshot.deliveryChannel)
        assertEquals(NotificationDestination.ALT_MONITOR, digestSnapshot.deepLink.destination)
        assertEquals("[Aria.Trader] Builders Guild", digestSnapshot.title)
        assertFalse(digestSnapshot.allowReply)
        assertTrue(digestSnapshot.inboxLines.any { "Overnight 1" in it })
        assertTrue(digestSnapshot.inboxLines.any { "Overnight 2" in it })
        assertFalse(manager.pendingGroupDigests.containsKey(companionDigestKey))

        // Enqueue another digest outside quiet hours, then verify clearCompanionNotifications cancels it cleanly.
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(sharedGroupId, "Morning digest", "Cleared on detach", nowMs + 1_000L))
        val scheduledJob = requireNotNull(manager.pendingGroupDigestFlushJobs[companionDigestKey])
        assertTrue(scheduledJob.isActive)
        manager.clearCompanionNotifications(scopeAria)
        assertTrue(scheduledJob.isCancelled)
        assertFalse(manager.pendingGroupDigests.containsKey(companionDigestKey))

        nowMs += 20L * 60_000L
        advanceTimeBy(20L * 60_000L)
        runCurrent()
        manager.flushPendingGroupDigests(nowMs)
        assertEquals(3, poster.postEvents.size)

        // Enqueue another digest, then enable companion DND: flush drops bucket without posting.
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", notice(sharedGroupId, "Suppressed by DND", "Dropped on flush", nowMs + 1_000L))
        assertTrue(manager.pendingGroupDigests.containsKey(companionDigestKey))
        companionSession.setDoNotDisturb(true)
        nowMs += 20L * 60_000L
        manager.flushPendingGroupDigests(nowMs)
        assertEquals(3, poster.postEvents.size)
        assertFalse(manager.pendingGroupDigests.containsKey(companionDigestKey))
    }
}
