package app.linkpoint.viewer

import android.media.AudioManager
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SpokenReadoutCoordinator
import app.linkpoint.viewer.audio.SpokenReadoutChannel
import app.linkpoint.viewer.audio.SpokenReadoutItem
import app.linkpoint.viewer.audio.SpokenReadoutEngineStatus
import app.linkpoint.viewer.audio.SpokenReadoutTtsEngine
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundPolicy
import app.linkpoint.viewer.data.PersistedGroupSilence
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

    @Test
    fun primarySessionTeardownPreservesCompanionCardsDeduplicationCooldownsAndSummary() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        var nowMs = 1_700_000_000_000L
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
            clock = { nowMs },
            alertCooldownMs = 30_000L,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val primaryPeerId = UUID.randomUUID()
        val primaryGroupId = UUID.randomUUID()
        val companionPeerId = UUID.randomUUID()
        val companionGroupId = UUID.randomUUID()
        val scopeAria = "secondlife|aria.trader"

        // Post primary notifications (IM, group notice, world alert)
        manager.onIncomingChatEntry(
            ChatEntry(
                id = 1L,
                kind = ChatKind.IM,
                fromId = primaryPeerId,
                fromName = "Primary.Peer",
                text = "Primary IM",
                sessionId = primaryPeerId,
                timestampMs = nowMs,
            ),
        )
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = primaryGroupId,
                groupName = "Primary Guild",
                senderName = "Officer",
                subject = "Meeting",
                body = "Starts now",
                timestampMs = nowMs + 1_000L,
            ),
        )
        manager.onNewWorldAlert("offer:primary-1", "Primary teleport lure", nowMs + 2_000L)

        // Post companion notifications (IM, group notice, inventory offer, payment notice)
        val companionOffer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Sora.K",
            text = "Mesh Jacket Demo",
            fromId = UUID.randomUUID(),
            assetType = 6,
        )
        val companionPayment = PaymentNotice(
            id = 501L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Marcus.Vane",
            isResident = true,
            amount = 1500,
            description = "Wing Pack",
            timestampMs = nowMs + 3_000L,
        )
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 2L,
                fromId = companionPeerId,
                fromName = "Luna.Sterling",
                text = "Companion IM",
                kind = ChatKind.IM,
                timestampMs = nowMs + 4_000L,
            ),
        )
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = companionGroupId,
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Restart soon",
                body = "Save work.",
                timestampMs = nowMs + 5_000L,
            ),
        )
        manager.onCompanionInventoryOffer(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            offer = companionOffer,
            timestampMs = nowMs + 6_000L,
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = companionPayment,
        )

        val companionIdsBefore = poster.postedConversations.values
            .filter { it.conversationKey.startsWith(BackgroundNotificationManager.COMPANION_KEY_PREFIX) }
            .map { it.notificationId }
            .toSet()
        val primaryIdsBefore = poster.postedConversations.values
            .filterNot { it.conversationKey.startsWith(BackgroundNotificationManager.COMPANION_KEY_PREFIX) }
            .map { it.notificationId }
            .toSet()
        assertEquals(4, companionIdsBefore.size)
        assertEquals(3, primaryIdsBefore.size)

        // Primary session teardown must clear only primary cards and preserve all companion state.
        manager.cancelPrimaryBackgroundNotifications()

        assertEquals(4, poster.postedConversations.size)
        assertEquals(companionIdsBefore, poster.postedConversations.keys)
        assertTrue(poster.cancelledIds.containsAll(primaryIdsBefore))
        assertTrue(companionIdsBefore.none { it in poster.cancelledIds })
        assertFalse(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID in poster.cancelledIds)
        assertFalse(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID in poster.cancelledIds)

        val summaryAfterPrimaryClear = poster.latestSummary
        assertEquals(4, summaryAfterPrimaryClear?.conversationCount)
        assertEquals(4, summaryAfterPrimaryClear?.totalUnreadCount)

        // Re-delivering already-seen companion offer and payment must remain deduplicated.
        val postCountAfterClear = poster.postEvents.size
        manager.onCompanionInventoryOffer(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            offer = companionOffer,
            timestampMs = nowMs + 7_000L,
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = companionPayment,
        )
        assertEquals(postCountAfterClear, poster.postEvents.size)

        // Re-delivering primary world alert must succeed because primary seenWorldAlertKeys were cleared.
        manager.onNewWorldAlert("offer:primary-1", "Primary teleport lure", nowMs + 8_000L)
        assertEquals(postCountAfterClear + 1, poster.postEvents.size)

        // Within the 30s cooldown window:
        // - Companion IM stays silenced (onlyAlertOnce == true) because companion cooldown survived.
        // - Primary IM re-alerts (onlyAlertOnce == false) because primary cooldown was cleared.
        nowMs += 10_000L
        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 3L,
                fromId = companionPeerId,
                fromName = "Luna.Sterling",
                text = "Second companion IM within cooldown",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postEvents.last().second)

        manager.onIncomingChatEntry(
            ChatEntry(
                id = 4L,
                kind = ChatKind.IM,
                fromId = primaryPeerId,
                fromName = "Primary.Peer",
                text = "Primary IM after teardown",
                sessionId = primaryPeerId,
                timestampMs = nowMs,
            ),
        )
        assertFalse(poster.postEvents.last().second)
    }

    @Test
    fun clearCompanionNotificationsResetsCooldownOnlyForClearedAccountAndCancelsEmptySummary() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        var nowMs = 1_700_000_000_000L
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
            clock = { nowMs },
            alertCooldownMs = 30_000L,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val scopeAria = "secondlife|aria.trader"
        val scopeKai = "secondlife|kai.builder"
        val peerId = UUID.randomUUID()

        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(1L, ChatKind.IM, peerId, "Luna", "First Aria IM", timestampMs = nowMs),
        )
        manager.onCompanionIncomingIm(
            accountScope = scopeKai,
            companionResidentName = "Kai.Builder",
            entry = ChatEntry(2L, ChatKind.IM, peerId, "Luna", "First Kai IM", timestampMs = nowMs),
        )
        assertEquals(2, poster.latestSummary?.conversationCount)

        // Clear Aria only; Kai's card and cooldown must survive while Aria's cooldown resets.
        manager.clearCompanionNotifications(scopeAria)
        assertEquals(1, poster.postedConversations.size)
        assertEquals(1, poster.latestSummary?.conversationCount)

        nowMs += 5_000L
        manager.onCompanionIncomingIm(
            accountScope = scopeKai,
            companionResidentName = "Kai.Builder",
            entry = ChatEntry(3L, ChatKind.IM, peerId, "Luna", "Second Kai IM within cooldown", timestampMs = nowMs),
        )
        assertTrue(poster.postEvents.last().second)

        manager.onCompanionIncomingIm(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(4L, ChatKind.IM, peerId, "Luna", "Aria IM after clear", timestampMs = nowMs),
        )
        assertFalse(poster.postEvents.last().second)

        // Clearing both companion scopes cancels the grouped summary when no unread items remain.
        manager.clearCompanionNotifications(scopeAria)
        manager.clearCompanionNotifications(scopeKai)
        assertTrue(poster.postedConversations.isEmpty())
        assertEquals(null, poster.latestSummary)
        assertTrue(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID in poster.cancelledIds)
    }

    @Test
    fun filterPolicyResolvesLiveCompanionStateCachesPrefsAndFailsSafelyOnDetach() = runTest(UnconfinedTestDispatcher()) {
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val primaryMutedId = UUID.randomUUID()
        val companionMutedId = UUID.randomUUID()
        val companionVipId = UUID.randomUUID()
        val primaryGridMutedGroupId = UUID.randomUUID()
        val otherGridIndefiniteGroupId = UUID.randomUUID()
        val otherGridSnoozedGroupId = UUID.randomUUID()

        primarySession.setDoNotDisturb(true)
        (primarySession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(primaryMutedId)
        companionSession.setDoNotDisturb(false)
        (companionSession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(companionMutedId)

        val scopeSameGrid = "agni|aria.trader"
        val scopeOtherGrid = "osgrid|kai.builder"
        val sessions = LinkedHashMap<String, ViewerSession>().apply {
            put(scopeSameGrid, companionSession)
            put(scopeOtherGrid, companionSession)
        }
        val accountGrids = mapOf(
            scopeSameGrid to "agni",
            scopeOtherGrid to "osgrid",
        )
        var vipLoadCount = 0
        var groupRuleLoadCount = 0
        var nowMs = 1_700_000_000_000L
        var vipStore = mutableMapOf(scopeSameGrid to setOf(companionVipId))
        val osgridRules = mutableMapOf<UUID, PersistedGroupSilence>(
            otherGridIndefiniteGroupId to PersistedGroupSilence.Indefinite,
            otherGridSnoozedGroupId to PersistedGroupSilence.SnoozedUntil(nowMs + 60_000L),
        )

        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { sessions[it] },
            vipFriendIdsLoader = { scopeKey ->
                vipLoadCount++
                vipStore[scopeKey].orEmpty()
            },
            gridScopeForAccount = { accountGrids[it] },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { groupId, _ -> groupId == primaryGridMutedGroupId },
            groupMuteRulesLoader = { gridScope, _ ->
                groupRuleLoadCount++
                if (gridScope == "osgrid") osgridRules.toMap() else emptyMap()
            },
            clock = { nowMs },
        )

        // Live companion DND & mute list are independent of primary session.
        assertFalse(policy.isDoNotDisturb(scopeSameGrid))
        assertEquals(setOf(companionMutedId), policy.mutedIds(scopeSameGrid))
        assertFalse(primaryMutedId in policy.mutedIds(scopeSameGrid))

        companionSession.setDoNotDisturb(true)
        assertTrue(policy.isDoNotDisturb(scopeSameGrid))

        // VIP friend lookup is cached in memory until invalidated.
        assertTrue(policy.isVipFriend(scopeSameGrid, companionVipId))
        assertTrue(policy.isVipFriend(scopeSameGrid, companionVipId))
        assertEquals(1, vipLoadCount)

        vipStore[scopeSameGrid] = emptySet()
        assertTrue(policy.isVipFriend(scopeSameGrid, companionVipId))
        policy.invalidateVipFriends(scopeSameGrid)
        assertFalse(policy.isVipFriend(scopeSameGrid, companionVipId))
        assertEquals(2, vipLoadCount)

        // Same-grid companion reuses live primary group silence state without loading prefs.
        assertTrue(policy.isGroupMuted(scopeSameGrid, primaryGridMutedGroupId, nowMs))
        assertFalse(policy.isGroupMuted(scopeSameGrid, otherGridIndefiniteGroupId, nowMs))
        assertEquals(0, groupRuleLoadCount)

        // Different-grid companion loads and caches its own grid rules and prunes expired snoozes.
        assertFalse(policy.isGroupMuted(scopeOtherGrid, primaryGridMutedGroupId, nowMs))
        assertTrue(policy.isGroupMuted(scopeOtherGrid, otherGridIndefiniteGroupId, nowMs))
        assertTrue(policy.isGroupMuted(scopeOtherGrid, otherGridSnoozedGroupId, nowMs))
        assertEquals(1, groupRuleLoadCount)

        // Timed snooze expires in memory without re-reading prefs.
        nowMs += 120_000L
        assertFalse(policy.isGroupMuted(scopeOtherGrid, otherGridSnoozedGroupId, nowMs))
        assertTrue(policy.isGroupMuted(scopeOtherGrid, otherGridIndefiniteGroupId, nowMs))
        assertEquals(1, groupRuleLoadCount)

        // Direct grid-scoped lookup for headless companion sessions uses the same cache/isolation.
        assertTrue(policy.isGroupMutedForGrid("osgrid", otherGridIndefiniteGroupId, nowMs))
        assertFalse(policy.isGroupMutedForGrid("osgrid", primaryGridMutedGroupId, nowMs))
        assertTrue(policy.isGroupMutedForGrid("agni", primaryGridMutedGroupId, nowMs))
        assertEquals(1, groupRuleLoadCount)

        // Detach evicts caches and fails safely (DND false, empty mutes) without reading primary.
        val _ = sessions.remove(scopeOtherGrid)
        policy.evictAccount(scopeOtherGrid)
        assertFalse(policy.isDoNotDisturb(scopeOtherGrid))
        assertTrue(policy.mutedIds(scopeOtherGrid).isEmpty())

        // After eviction, a subsequent lookup reloads fresh grid rules.
        assertTrue(policy.isGroupMuted(scopeOtherGrid, otherGridIndefiniteGroupId, nowMs))
        assertEquals(2, groupRuleLoadCount)
    }

    @Test
    fun backgroundNotificationsIsolateCompanionFiltersFromOpposingPrimarySession() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )

        val primaryMutedSenderId = UUID.randomUUID()
        val companionMutedSenderId = UUID.randomUUID()
        val primaryVipId = UUID.randomUUID()
        val companionVipId = UUID.randomUUID()
        val primaryMutedGroupId = UUID.randomUUID()
        val companionMutedGroupId = UUID.randomUUID()
        val scopeAlt = "osgrid|aria.trader"
        val nowMs = 1_700_000_000_000L

        // Scenario A: Primary DND ON, primary mutes sender & group, primary marks primaryVipId as VIP.
        // Companion DND OFF, companion mutes a different sender & group, companion marks companionVipId as VIP.
        primarySession.setDoNotDisturb(true)
        (primarySession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(primaryMutedSenderId)
        companionSession.setDoNotDisturb(false)
        (companionSession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(companionMutedSenderId)

        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAlt) companionSession else null },
            vipFriendIdsLoader = { scope -> if (scope == scopeAlt) setOf(companionVipId) else emptySet() },
            gridScopeForAccount = { scope -> if (scope == scopeAlt) "osgrid" else null },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { gid, _ -> gid == primaryMutedGroupId },
            groupMuteRulesLoader = { gridScope, _ ->
                if (gridScope == "osgrid") {
                    mapOf(companionMutedGroupId to PersistedGroupSilence.Indefinite)
                } else {
                    emptyMap()
                }
            },
            clock = { nowMs },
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
            keywordMatcherProvider = {
                KeywordAlertMatcher.compile(KeywordAlertConfig(enabled = true, rawKeywords = "urgent"))
            },
            mutedIdsProvider = { primarySession.mutedIds.value },
            isGroupMuted = { it == primaryMutedGroupId },
            notifyVipFriendIm = MutableStateFlow(true),
            isVipFriend = { it == primaryVipId },
            companionFilterPolicy = policy,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        // 1. Primary DND + primary mute must NOT suppress companion IM, group notice, offer, or payment.
        manager.onCompanionIncomingIm(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 1001L,
                fromId = primaryMutedSenderId,
                fromName = "Primary.Muted",
                text = "Hello store alt",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        manager.onCompanionGroupNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = primaryMutedGroupId,
                groupName = "Primary Muted Group",
                senderName = "Host",
                subject = "Open on osgrid",
                body = "Welcome",
                timestampMs = nowMs,
            ),
        )
        manager.onCompanionInventoryOffer(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            offer = PendingOffer.InventoryOffer(
                id = UUID.randomUUID(),
                fromName = "Vendor",
                text = "Box",
                fromId = UUID.randomUUID(),
                assetType = 6,
            ),
            timestampMs = nowMs,
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 2001L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Buyer",
                isResident = true,
                amount = 250,
                description = "Purchase",
                timestampMs = nowMs,
            ),
        )
        assertEquals(4, poster.postEvents.size)

        // 2. Companion's own muted sender and companion's own grid-muted group ARE suppressed.
        manager.onCompanionIncomingIm(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 1002L,
                fromId = companionMutedSenderId,
                fromName = "Alt.Muted",
                text = "urgent spam",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        manager.onCompanionGroupNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = companionMutedGroupId,
                groupName = "Alt Muted Group",
                senderName = "Bot",
                subject = "Spam",
                body = "Ignored",
                timestampMs = nowMs,
            ),
        )
        assertEquals(4, poster.postEvents.size)

        // The same per-account sender mute must cover non-chat background alerts.
        manager.onCompanionInventoryOffer(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            offer = PendingOffer.InventoryOffer(
                id = UUID.randomUUID(),
                fromName = "Muted Vendor",
                text = "Box",
                fromId = companionMutedSenderId,
                assetType = 6,
            ),
            timestampMs = nowMs,
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 2003L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = companionMutedSenderId,
                targetName = "Muted Buyer",
                isResident = true,
                amount = 250,
                description = "Purchase",
                timestampMs = nowMs,
            ),
        )
        assertEquals(4, poster.postEvents.size)

        // Scenario B: Primary DND OFF, companion DND ON.
        primarySession.setDoNotDisturb(false)
        companionSession.setDoNotDisturb(true)

        // Primary VIP friend must NOT break through companion DND.
        manager.onCompanionIncomingIm(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 1003L,
                fromId = primaryVipId,
                fromName = "Primary.Vip",
                text = "Not VIP on alt",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        // Companion group notice, offer, and payment are suppressed under companion DND.
        manager.onCompanionGroupNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = UUID.randomUUID(),
                groupName = "Quiet Group",
                senderName = "Host",
                subject = "Notice",
                body = "Suppressed",
                timestampMs = nowMs,
            ),
        )
        manager.onCompanionInventoryOffer(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            offer = PendingOffer.InventoryOffer(
                id = UUID.randomUUID(),
                fromName = "Vendor",
                text = "Suppressed Offer",
                fromId = UUID.randomUUID(),
                assetType = 6,
            ),
            timestampMs = nowMs,
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 2002L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Buyer",
                isResident = true,
                amount = 100,
                description = "Suppressed Payment",
                timestampMs = nowMs,
            ),
        )
        assertEquals(4, poster.postEvents.size)

        // Companion's own VIP friend DOES break through companion DND on VIP_FRIEND_IM.
        manager.onCompanionIncomingIm(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 1004L,
                fromId = companionVipId,
                fromName = "Alt.Vip",
                text = "VIP breakthrough for alt",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(5, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.VIP_FRIEND_IM, poster.postEvents[4].first.deliveryChannel)
    }

    @Test
    fun foregroundRouterAndSpokenReadoutIsolateCompanionAlertsFromPrimarySession() = runTest(UnconfinedTestDispatcher()) {
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = CoroutineScope(backgroundScope.coroutineContext),
        )
        val primaryMutedSenderId = UUID.randomUUID()
        val companionMutedSenderId = UUID.randomUUID()
        val primaryVipId = UUID.randomUUID()
        val companionVipId = UUID.randomUUID()
        val primaryMutedGroupId = UUID.randomUUID()
        val companionMutedGroupId = UUID.randomUUID()
        val scopeAlt = "osgrid|aria.trader"

        primarySession.setDoNotDisturb(true)
        (primarySession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(primaryMutedSenderId)
        companionSession.setDoNotDisturb(false)
        (companionSession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(companionMutedSenderId)

        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAlt) companionSession else null },
            vipFriendIdsLoader = { scope -> if (scope == scopeAlt) setOf(companionVipId) else emptySet() },
            gridScopeForAccount = { scope -> if (scope == scopeAlt) "osgrid" else null },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { gid, _ -> gid == primaryMutedGroupId },
            groupMuteRulesLoader = { gridScope, _ ->
                if (gridScope == "osgrid") {
                    mapOf(companionMutedGroupId to PersistedGroupSilence.Indefinite)
                } else {
                    emptyMap()
                }
            },
        )

        val spokenTexts = ArrayList<String>()
        val fakeTts = object : SpokenReadoutTtsEngine {
            override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
                onReady(SpokenReadoutEngineStatus.READY)
            }

            override fun isLanguageAvailable(localeTag: String): Boolean = true

            override fun speak(
                utteranceId: String,
                text: String,
                localeTag: String?,
                volume: Float,
                speechRate: Float,
                onDone: (String) -> Unit,
                onError: (String, Int) -> Unit,
            ): Boolean {
                val _ = spokenTexts.add(text)
                onDone(utteranceId)
                return true
            }

            override fun stop() = Unit

            override fun shutdown() = Unit
        }
        val fakeFocusBridge = object : AppAudioFocusCoordinator.FocusBridge {
            override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            override fun abandonVoiceFocus(token: Long) = Unit

            override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            override fun abandonSpokenReadoutFocus(token: Long) = Unit

            override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            override fun abandonMediaFocus(token: Long) = Unit
        }
        val spokenReadout = SpokenReadoutCoordinator(
            engine = fakeTts,
            audioFocusCoordinator = AppAudioFocusCoordinator(fakeFocusBridge),
            settingsProvider = {
                AudioSettings(
                    spokenReadoutEnabled = true,
                    spokenReadoutPrivateIm = true,
                    spokenReadoutHeadsetOnly = false,
                )
            },
            isDoNotDisturb = { primarySession.doNotDisturb.value },
            mutedIdsProvider = { primarySession.mutedIds.value },
            isDoNotDisturbForAccount = { policy.isDoNotDisturb(it) },
            mutedIdsForAccount = { policy.mutedIds(it) },
        )

        val uiSoundPolicy = UiSoundPolicy(cooldownsMs = emptyMap())
        val playedCompanionEffects = ArrayList<Pair<String, UiSoundEffect>>()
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
            playSound = { _, _, _, _, _, _ -> },
            isGroupMuted = { it == primaryMutedGroupId },
            onSpokenAlert = spokenReadout::onAlertEvent,
            isAppInForeground = { true },
            isVipFriend = { it == primaryVipId },
            playCompanionSound = { accountScope, effect, senderId, respectDoNotDisturb, _, _, cooldownBucket ->
                if (uiSoundPolicy.canPlay(
                        effect = effect,
                        settings = AudioSettings(uiSoundsOn = true),
                        doNotDisturb = policy.isDoNotDisturb(accountScope),
                        respectDoNotDisturb = respectDoNotDisturb,
                        senderId = senderId,
                        mutedIds = policy.mutedIds(accountScope),
                        cooldownBucket = cooldownBucket,
                    )
                ) {
                    val _ = playedCompanionEffects.add(accountScope to effect)
                }
            },
            companionFilterPolicy = policy,
        )

        // Primary DND ON + primary mute must NOT suppress companion IM chime, spoken alert, or group notice.
        router.onCompanionIncomingIm(
            accountScope = scopeAlt,
            entry = ChatEntry(
                id = 501L,
                fromId = primaryMutedSenderId,
                fromName = "Primary.Muted",
                text = "Hello companion",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_000_000L,
            ),
        )
        router.onCompanionGroupNotice(
            accountScope = scopeAlt,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = primaryMutedGroupId,
                groupName = "Primary Muted Group",
                senderName = "Host",
                subject = "Allowed on osgrid",
                body = "Body",
                timestampMs = 1_700_000_000_000L,
            ),
        )
        assertEquals(
            listOf(scopeAlt to UiSoundEffect.IM_RECEIVED, scopeAlt to UiSoundEffect.GROUP_NOTICE),
            playedCompanionEffects,
        )
        assertEquals(1, spokenTexts.size)
        assertTrue(spokenTexts[0].contains("Hello companion"))

        // Companion muted sender and companion grid-muted group ARE suppressed (chime & spoken).
        router.onCompanionIncomingIm(
            accountScope = scopeAlt,
            entry = ChatEntry(
                id = 502L,
                fromId = companionMutedSenderId,
                fromName = "Alt.Muted",
                text = "Blocked on alt",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_001_000L,
            ),
        )
        router.onCompanionGroupNotice(
            accountScope = scopeAlt,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = companionMutedGroupId,
                groupName = "Alt Muted Group",
                senderName = "Bot",
                subject = "Muted",
                body = "Ignored",
                timestampMs = 1_700_000_001_000L,
            ),
        )
        assertEquals(2, playedCompanionEffects.size)
        assertEquals(1, spokenTexts.size)

        // Flip DND: primary OFF, companion ON. Primary VIP is suppressed; companion VIP breaks through.
        primarySession.setDoNotDisturb(false)
        companionSession.setDoNotDisturb(true)

        router.onCompanionIncomingIm(
            accountScope = scopeAlt,
            entry = ChatEntry(
                id = 503L,
                fromId = primaryVipId,
                fromName = "Primary.Vip",
                text = "Suppressed on alt DND",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_002_000L,
            ),
        )
        router.onCompanionInventoryOffer(
            accountScope = scopeAlt,
            offer = PendingOffer.InventoryOffer(
                id = UUID.randomUUID(),
                fromName = "Vendor",
                text = "Suppressed Offer",
                fromId = UUID.randomUUID(),
                assetType = 6,
            ),
        )
        router.onCompanionPaymentNotice(
            accountScope = scopeAlt,
            notice = PaymentNotice(
                id = 601L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Buyer",
                isResident = true,
                amount = 100,
                description = "Suppressed Payment",
                timestampMs = 1_700_000_002_000L,
            ),
        )
        assertEquals(2, playedCompanionEffects.size)
        assertEquals(1, spokenTexts.size)

        router.onCompanionIncomingIm(
            accountScope = scopeAlt,
            entry = ChatEntry(
                id = 504L,
                fromId = companionVipId,
                fromName = "Alt.Vip",
                text = "VIP breakthrough spoken and chimed",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_003_000L,
            ),
        )
        assertEquals(3, playedCompanionEffects.size)
        assertEquals(scopeAlt to UiSoundEffect.IM_RECEIVED, playedCompanionEffects[2])
        assertEquals(2, spokenTexts.size)
        assertTrue(spokenTexts[1].contains("VIP breakthrough spoken and chimed"))
    }

    @Test
    fun queuedSpeechNeverCoalescesAcrossAccountsAndRechecksCompanionMute() {
        val peerId = UUID.randomUUID()
        val altMutedId = UUID.randomUUID()
        val altScope = "osgrid|aria.trader"
        var altDnd = false
        var altMutedIds = emptySet<UUID>()
        var ready: ((SpokenReadoutEngineStatus) -> Unit)? = null
        val spoken = ArrayList<Pair<String, String?>>()
        val tts = object : SpokenReadoutTtsEngine {
            override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
                ready = onReady
            }

            override fun isLanguageAvailable(localeTag: String): Boolean = true

            override fun speak(
                utteranceId: String,
                text: String,
                localeTag: String?,
                volume: Float,
                speechRate: Float,
                onDone: (String) -> Unit,
                onError: (String, Int) -> Unit,
            ): Boolean {
                val _ = spoken.add(text to localeTag)
                onDone(utteranceId)
                return true
            }

            override fun stop() = Unit

            override fun shutdown() = Unit
        }
        val focus = object : AppAudioFocusCoordinator.FocusBridge {
            override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            override fun abandonVoiceFocus(token: Long) = Unit

            override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            override fun abandonSpokenReadoutFocus(token: Long) = Unit

            override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

            override fun abandonMediaFocus(token: Long) = Unit
        }
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = AppAudioFocusCoordinator(focus),
            settingsProvider = {
                AudioSettings(
                    spokenReadoutEnabled = true,
                    spokenReadoutPrivateIm = true,
                    spokenReadoutHeadsetOnly = false,
                )
            },
            isDoNotDisturbForAccount = { it == altScope && altDnd },
            mutedIdsForAccount = { if (it == altScope) altMutedIds else emptySet() },
            detectedLanguagesProvider = { mapOf("shared-conversation" to "fr-FR") },
            coalesceWindowMs = 5_000L,
            clockMs = { 1_000L },
        )
        fun enqueue(text: String, sender: UUID, accountScope: String?, bypassDnd: Boolean = false) {
            coordinator.enqueue(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.PRIVATE_IM,
                    priority = AlertPriority.HIGH,
                    rawText = text,
                    senderId = sender,
                    senderName = "Shared sender",
                    conversationId = "shared-conversation",
                    accountScope = accountScope,
                    enqueuedAtMs = 1_000L,
                    respectDoNotDisturb = !bypassDnd,
                ),
            )
        }

        // Queue while TTS initialization is pending, then change the alt's policy.
        enqueue("primary message", peerId, null)
        enqueue("private alt message", peerId, altScope)
        enqueue("muted after enqueue", altMutedId, altScope, bypassDnd = true)
        enqueue("allowed alt VIP", UUID.randomUUID(), altScope, bypassDnd = true)
        enqueue("detached account speech", UUID.randomUUID(), "detached|resident")
        coordinator.stopCompanionUtterances("detached|resident")
        altDnd = true
        altMutedIds = setOf(altMutedId)
        checkNotNull(ready).invoke(SpokenReadoutEngineStatus.READY)

        assertEquals(2, spoken.size)
        assertTrue(spoken.any { (text, locale) -> text.contains("primary message") && locale == "fr-FR" })
        assertTrue(spoken.any { (text, locale) -> text.contains("allowed alt VIP") && locale == null })
        assertFalse(spoken.any { (text, _) -> text.contains("private alt message") || text.contains("muted after enqueue") || text.contains("detached account speech") })
    }
}
