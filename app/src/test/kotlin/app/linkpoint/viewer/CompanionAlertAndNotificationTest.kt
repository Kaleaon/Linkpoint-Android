package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.audio.UiSoundEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionAlertAndNotificationTest {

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
                postedConversations.remove(notificationId)
            }
        }
    }

    @Test
    fun companionNotificationIdsNeverCollideWithPrimaryOrServiceIds() {
        val allocator = NotificationIdAllocator()
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val scopeA = "secondlife|aria.trader"
        val scopeB = "secondlife|kai.builder"

        val primaryImId = allocator.idFor("im:$peerId")
        val primaryGroupId = allocator.idFor("group_notice:$groupId")
        val primaryOfferId = allocator.idFor("offer:inventory")

        val compAImId = allocator.idFor(BackgroundNotificationManager.companionImKey(scopeA, peerId))
        val compBImId = allocator.idFor(BackgroundNotificationManager.companionImKey(scopeB, peerId))
        val compAGroupId = allocator.idFor(BackgroundNotificationManager.companionGroupNoticeKey(scopeA, groupId))
        val compAOfferId = allocator.idFor(BackgroundNotificationManager.companionInventoryOfferKey(scopeA))
        val compAPaymentId = allocator.idFor(BackgroundNotificationManager.companionPaymentKey(scopeA))

        val allIds = listOf(
            primaryImId,
            primaryGroupId,
            primaryOfferId,
            compAImId,
            compBImId,
            compAGroupId,
            compAOfferId,
            compAPaymentId,
        )
        assertEquals(allIds.size, allIds.toSet().size)
        allIds.forEach { id ->
            assertNotEquals(ViewerService.NOTIFICATION_ID, id)
            assertNotEquals(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID, id)
        }
    }

    @Test
    fun backgroundNotificationManagerPrefixesCompanionTitlesAndClearsPerAccount() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { 1_700_000_000_000L },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val scopeAria = "secondlife|aria.trader"
        val scopeKai = "secondlife|kai.builder"
        val peerId = UUID.randomUUID()

        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 1L,
                fromId = peerId,
                fromName = "Luna.Sterling",
                text = "Are the new packs ready?",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_010_000L,
            ),
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 101L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Marcus.Vane",
                isResident = true,
                amount = 1500,
                description = "Wing Pack",
                timestampMs = 1_700_000_020_000L,
            ),
        )
        manager.onCompanionInventoryOffer(
            accountScope = scopeKai,
            companionResidentName = "Kai.Builder",
            offer = PendingOffer.InventoryOffer(
                id = UUID.randomUUID(),
                fromName = "Sora.K",
                text = "Mesh Jacket Demo",
                fromId = UUID.randomUUID(),
                assetType = 6,
            ),
            timestampMs = 1_700_000_030_000L,
        )
        manager.onCompanionGroupNotice(
            accountScope = scopeKai,
            companionResidentName = "Kai.Builder",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = UUID.randomUUID(),
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Restart soon",
                body = "Save work.",
                timestampMs = 1_700_000_040_000L,
            ),
        )

        assertEquals(4, poster.postedConversations.size)
        poster.postedConversations.values.forEach { snapshot ->
            assertEquals(NotificationDestination.ALT_MONITOR, snapshot.deepLink.destination)
            assertTrue(
                "Expected resident prefix in title '${snapshot.title}'",
                snapshot.title.startsWith("[Aria.Trader] ") || snapshot.title.startsWith("[Kai.Builder] "),
            )
        }

        manager.clearCompanionNotifications(scopeAria)
        assertEquals(2, poster.postedConversations.size)
        assertTrue(poster.postedConversations.values.all { it.title.startsWith("[Kai.Builder] ") })
        assertFalse(poster.postedConversations.values.any { it.title.startsWith("[Aria.Trader] ") })
    }

    @Test
    fun companionBackgroundHandlersSuppressNotificationsInForegroundAndDeduplicateWorldAlerts() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val appInForeground = MutableStateFlow(true)
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = appInForeground,
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { 1_700_000_000_000L },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val scopeAria = "secondlife|aria.trader"
        val offer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Sora.K",
            text = "Mesh Jacket Demo",
            fromId = UUID.randomUUID(),
            assetType = 6,
        )
        val payment = PaymentNotice(
            id = 303L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Marcus.Vane",
            isResident = true,
            amount = 750,
            description = "HUD Pack",
            timestampMs = 1_700_000_020_000L,
        )

        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 11L,
                fromId = UUID.randomUUID(),
                fromName = "Luna.Sterling",
                text = "Foreground ping",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_010_000L,
            ),
        )
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = UUID.randomUUID(),
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Restart soon",
                body = "Save work.",
                timestampMs = 1_700_000_015_000L,
            ),
        )
        manager.onCompanionInventoryOffer(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            offer = offer,
            timestampMs = 1_700_000_020_000L,
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = payment,
        )

        assertTrue(poster.postedConversations.isEmpty())
        assertTrue(poster.postEvents.isEmpty())

        // Transition to background and replay the exact same offer and payment alert keys:
        // seenWorldAlertKeys recorded while in foreground must prevent re-posting.
        appInForeground.value = false
        manager.onCompanionInventoryOffer(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            offer = offer,
            timestampMs = 1_700_000_025_000L,
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = payment,
        )

        assertTrue(poster.postedConversations.isEmpty())
        assertTrue(poster.postEvents.isEmpty())
    }

    @Test
    fun companionIncomingImRespectsMutedSendersPrivateToggleAndKeywordRouting() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val notifyPrivateIm = MutableStateFlow(false)
        val mutedSenderId = UUID.randomUUID()
        val regularSenderId = UUID.randomUUID()
        var nowMs = 1_700_000_000_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val matcher = KeywordAlertMatcher.compile(
            KeywordAlertConfig(enabled = true, rawKeywords = "urgent"),
        )
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = notifyPrivateIm,
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            alertCooldownMs = 30_000L,
            keywordMatcherProvider = { matcher },
            mutedIdsProvider = { setOf(mutedSenderId) },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val scopeAria = "secondlife|aria.trader"

        // Muted sender is always dropped, even when matching a keyword.
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 21L,
                fromId = mutedSenderId,
                fromName = "Blocked.User",
                text = "urgent ping from muted sender",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postedConversations.isEmpty())

        // Regular IM is suppressed when notifyPrivateIm is false.
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 22L,
                fromId = regularSenderId,
                fromName = "Luna.Sterling",
                text = "Just checking in",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postedConversations.isEmpty())

        // Keyword-matched IM still delivers on KEYWORD_ALERTS even when notifyPrivateIm is false.
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 23L,
                fromId = regularSenderId,
                fromName = "Luna.Sterling",
                text = "This is urgent please check",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        val (firstSnapshot, firstOnlyAlertOnce) = poster.postEvents[0]
        assertEquals(BackgroundNotificationChannel.PRIVATE_IM, firstSnapshot.baseChannel)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, firstSnapshot.deliveryChannel)
        assertFalse(firstOnlyAlertOnce)

        // A second keyword-matched IM within the cooldown window bypasses cooldown (onlyAlertOnce == false).
        nowMs += 5_000L
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 24L,
                fromId = regularSenderId,
                fromName = "Luna.Sterling",
                text = "Another urgent update",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, poster.postEvents[1].first.deliveryChannel)
        assertFalse(poster.postEvents[1].second)

        // Enabling notifyPrivateIm allows a regular IM, which respects cooldown on the same conversation.
        notifyPrivateIm.value = true
        nowMs += 5_000L
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 25L,
                fromId = regularSenderId,
                fromName = "Luna.Sterling",
                text = "Normal follow-up",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(3, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.PRIVATE_IM, poster.postEvents[2].first.deliveryChannel)
        assertTrue(poster.postEvents[2].second)
    }

    @Test
    fun companionIncomingImRoutesVipFriendsBypassingDndAndRespectingVipToggle() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val notifyVipFriendIm = MutableStateFlow(true)
        val vipId = UUID.randomUUID()
        val nonVipId = UUID.randomUUID()
        var nowMs = 1_700_000_000_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        session.setDoNotDisturb(true)
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(false),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            alertCooldownMs = 30_000L,
            notifyVipFriendIm = notifyVipFriendIm,
            isVipFriend = { it == vipId },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val scopeAria = "secondlife|aria.trader"

        // Non-VIP IM is suppressed under DND.
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 31L,
                fromId = nonVipId,
                fromName = "Other.Resident",
                text = "Hello during DND",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postEvents.isEmpty())

        // VIP IM bypasses DND and routes to VIP_FRIEND_IM even when notifyPrivateIm is false.
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 32L,
                fromId = vipId,
                fromName = "Vip.Friend",
                text = "Need you right now",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        val (vipSnapshot, vipOnlyAlertOnce) = poster.postEvents[0]
        assertEquals(BackgroundNotificationChannel.VIP_FRIEND_IM, vipSnapshot.baseChannel)
        assertEquals(BackgroundNotificationChannel.VIP_FRIEND_IM, vipSnapshot.deliveryChannel)
        assertEquals(NotificationDestination.ALT_MONITOR, vipSnapshot.deepLink.destination)
        assertFalse(vipOnlyAlertOnce)

        // Second VIP IM within cooldown window still bypasses cooldown.
        nowMs += 5_000L
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 33L,
                fromId = vipId,
                fromName = "Vip.Friend",
                text = "Second urgent VIP message",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        assertFalse(poster.postEvents[1].second)

        // Turning off notifyVipFriendIm suppresses regular VIP IMs.
        notifyVipFriendIm.value = false
        nowMs += 5_000L
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 34L,
                fromId = vipId,
                fromName = "Vip.Friend",
                text = "Should be suppressed when VIP toggle is off",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(2, poster.postEvents.size)
    }

    @Test
    fun foregroundAlertRouterDispatchesCompanionEventsWithAccountScopedKeys() = runTest(UnconfinedTestDispatcher()) {
        val playedEffects = mutableListOf<UiSoundEffect>()
        val bubbleKeysChecked = mutableListOf<String>()
        val mutedGroupId = UUID.randomUUID()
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
            isGroupMuted = { it == mutedGroupId },
            isAppInForeground = { false },
            isConversationOpenInBubble = { key ->
                val _ = bubbleKeysChecked.add(key)
                true
            },
        )

        val scopeAria = "secondlife|aria.trader"
        val peerId = UUID.randomUUID()
        router.onCompanionIncomingIm(
            accountScope = scopeAria,
            entry = ChatEntry(
                id = 5L,
                fromId = peerId,
                fromName = "Luna.Sterling",
                text = "Ping!",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_010_000L,
            ),
        )
        router.onCompanionInventoryOffer(
            accountScope = scopeAria,
            offer = PendingOffer.InventoryOffer(
                id = UUID.randomUUID(),
                fromName = "Sora.K",
                text = "Mesh Jacket Demo",
                fromId = UUID.randomUUID(),
                assetType = 6,
            ),
        )
        router.onCompanionPaymentNotice(
            accountScope = scopeAria,
            notice = PaymentNotice(
                id = 202L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Marcus.Vane",
                isResident = true,
                amount = 500,
                description = "Sale",
                timestampMs = 1_700_000_020_000L,
            ),
        )
        router.onCompanionGroupNotice(
            accountScope = scopeAria,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = mutedGroupId,
                groupName = "Muted Group",
                senderName = "Bot",
                subject = "Ignored",
                body = "Ignored",
                timestampMs = 1_700_000_030_000L,
            ),
        )

        assertEquals(3, playedEffects.size)
        assertEquals(3, bubbleKeysChecked.size)
        assertTrue(bubbleKeysChecked.all { it.startsWith("companion:$scopeAria:") })
    }

    @Test
    fun viewerServiceFormatsCompanionCountInOngoingStatus() {
        val withCompanions = ViewerService.formatNotificationContentText(
            statusText = "Region: Sandcastle",
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            companionStatusText = "2 companion alts online",
        )
        assertEquals("Region: Sandcastle • 2 companion alts online", withCompanions)

        val state = ViewerService.computeForegroundState(
            sdkInt = 34,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            voiceCallLabel = null,
            mediaActive = false,
            nowPlaying = null,
            statusText = "Region: Sandcastle",
            hasRecordAudioPermission = false,
            companionStatusText = "2 companion alts online",
        )
        assertEquals("Region: Sandcastle • 2 companion alts online", state.contentText)
    }

    @Test
    fun applyNotificationDeepLinkRoutesAltMonitorDestination() {
        var openedAltMonitor = false
        applyNotificationDeepLink(
            deepLink = NotificationDeepLink(destination = NotificationDestination.ALT_MONITOR),
            knownName = { null },
            knownGroupName = { null },
            openPrivateIm = { _, _ -> },
            openGroupChat = { _, _, _ -> },
            openLocalChat = {},
            openChatTab = {},
            openWorldAlerts = {},
            openAltMonitor = { openedAltMonitor = true },
        )
        assertTrue(openedAltMonitor)
    }
}
