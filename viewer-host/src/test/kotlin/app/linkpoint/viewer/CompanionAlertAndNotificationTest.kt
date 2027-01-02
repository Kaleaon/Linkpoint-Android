package app.linkpoint.viewer

import android.media.AudioManager
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SpokenReadoutChannel
import app.linkpoint.viewer.audio.SpokenReadoutCoordinator
import app.linkpoint.viewer.audio.SpokenReadoutEngineStatus
import app.linkpoint.viewer.audio.SpokenReadoutItem
import app.linkpoint.viewer.audio.SpokenReadoutTtsEngine
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundPolicy
import app.linkpoint.viewer.data.PersistedGroupSilence
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
            scope = backgroundScope,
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
            scope = backgroundScope,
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
            scope = backgroundScope,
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
            scope = backgroundScope,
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
            scope = backgroundScope,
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
            scope = backgroundScope,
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
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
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
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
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
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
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
        assertEquals(scopeAlt to UiSoundEffect.VIP_FRIEND_IM, playedCompanionEffects[2])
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

    @Test
    fun companionPaymentNoticeRoutesToInventoryOffersAndRespectsToggleStatusAndDnd() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val notifyInventoryOffers = MutableStateFlow(true)
        val notifyWorldAlerts = MutableStateFlow(false)
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val scopeAria = "secondlife|aria.trader"
        val nowMs = 1_700_000_000_000L
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAria) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { null },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            clock = { nowMs },
        )
        val notifyLindenSales = MutableStateFlow(true)
        val manager = BackgroundNotificationManager(
            session = primarySession,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = notifyInventoryOffers,
            notifyWorldAlerts = notifyWorldAlerts,
            notifyLindenSales = notifyLindenSales,
            poster = poster,
            clock = { nowMs },
            companionFilterPolicy = policy,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        // Incoming RECEIVED payment routes to LINDEN_SALES even when notifyWorldAlerts is false.
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 701L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Marcus.Vane",
                isResident = true,
                amount = 1500,
                description = "Wing Pack",
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        val receivedSnapshot = poster.postEvents[0].first
        assertEquals(BackgroundNotificationChannel.LINDEN_SALES, receivedSnapshot.baseChannel)
        assertEquals(BackgroundNotificationChannel.LINDEN_SALES, receivedSnapshot.deliveryChannel)
        assertEquals("[Aria.Trader] L\$ Sales & Tips", receivedSnapshot.title)
        assertEquals("L\$1500 received from Marcus.Vane — Wing Pack", receivedSnapshot.latestLine)

        // SENT and FAILED statuses return early without posting or burning deduplication keys.
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 702L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.SENT,
                targetId = UUID.randomUUID(),
                targetName = "Vendor.Bot",
                isResident = true,
                amount = 250,
                description = "Pending",
                timestampMs = nowMs + 1_000L,
            ),
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 703L,
                direction = PaymentDirection.SYSTEM,
                status = PaymentStatus.FAILED,
                targetId = null,
                targetName = "—",
                isResident = true,
                amount = 250,
                simulatorMessage = "Insufficient funds",
                timestampMs = nowMs + 2_000L,
            ),
        )
        assertEquals(1, poster.postEvents.size)

        // CONFIRMED outgoing payment posts to INVENTORY_OFFERS even when companion DND is enabled
        // because AlertEventClassifier marks CONFIRMED as respectDoNotDisturb = false.
        companionSession.setDoNotDisturb(true)
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 702L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = UUID.randomUUID(),
                targetName = "Vendor.Bot",
                isResident = true,
                amount = 250,
                description = "Confirmed order",
                timestampMs = nowMs + 3_000L,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        val confirmedSnapshot = poster.postEvents[1].first
        assertEquals(BackgroundNotificationChannel.INVENTORY_OFFERS, confirmedSnapshot.baseChannel)
        assertEquals("L\$250 paid to Vendor.Bot — Confirmed order", confirmedSnapshot.latestLine)

        // Disabling notifyLindenSales suppresses companion RECEIVED payments even when notifyWorldAlerts is true.
        companionSession.setDoNotDisturb(false)
        notifyLindenSales.value = false
        notifyWorldAlerts.value = true
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 704L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Buyer.One",
                isResident = true,
                amount = 900,
                description = "Gated out",
                timestampMs = nowMs + 4_000L,
            ),
        )
        assertEquals(2, poster.postEvents.size)
    }

    @Test
    fun companionBackgroundHandlersEnforcePerAccountMutedIdsAcrossOffersPaymentsAndGroupNotices() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val primaryMutedId = UUID.randomUUID()
        val companionMutedSenderId = UUID.randomUUID()
        val companionMutedGroupId = UUID.randomUUID()
        val scopeAria = "secondlife|aria.trader"
        val nowMs = 1_700_000_000_000L

        (primarySession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(primaryMutedId)
        (companionSession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(
            companionMutedSenderId,
            companionMutedGroupId,
        )

        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAria) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { null },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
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
            mutedIdsProvider = { primarySession.mutedIds.value },
            companionFilterPolicy = policy,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val mutedOffer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Blocked.Vendor",
            text = "Spam Box",
            fromId = companionMutedSenderId,
            assetType = 6,
        )
        val mutedPayment = PaymentNotice(
            id = 801L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = companionMutedSenderId,
            targetName = "Blocked.Sender",
            isResident = true,
            amount = 1,
            description = "Spam tip",
            timestampMs = nowMs,
        )
        val mutedGroupNotice = GroupNotice(
            id = UUID.randomUUID(),
            groupId = companionMutedGroupId,
            groupName = "Blocked Group",
            senderName = "Bot",
            subject = "Spam",
            body = "Ignored",
            timestampMs = nowMs,
        )

        // All three companion handlers must suppress IDs in the companion's mutedIds list.
        manager.onCompanionInventoryOffer(scopeAria, "Aria.Trader", mutedOffer, timestampMs = nowMs)
        manager.onCompanionPaymentNotice(scopeAria, "Aria.Trader", mutedPayment)
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", mutedGroupNotice)
        assertTrue(poster.postEvents.isEmpty())

        // Unmuting and replaying the exact same suppressed offer/payment must stay deduplicated.
        (companionSession.mutedIds as MutableStateFlow<Set<UUID>>).value = emptySet()
        manager.onCompanionInventoryOffer(scopeAria, "Aria.Trader", mutedOffer, timestampMs = nowMs + 1_000L)
        manager.onCompanionPaymentNotice(scopeAria, "Aria.Trader", mutedPayment)
        assertTrue(poster.postEvents.isEmpty())

        // IDs muted only on the primary account must NOT suppress companion alerts.
        manager.onCompanionInventoryOffer(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            offer = PendingOffer.InventoryOffer(
                id = UUID.randomUUID(),
                fromName = "Primary.Muted",
                text = "Allowed Box",
                fromId = primaryMutedId,
                assetType = 6,
            ),
            timestampMs = nowMs + 2_000L,
        )
        manager.onCompanionPaymentNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 802L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = primaryMutedId,
                targetName = "Primary.Muted",
                isResident = true,
                amount = 500,
                description = "Allowed sale",
                timestampMs = nowMs + 3_000L,
            ),
        )
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = primaryMutedId,
                groupName = "Primary Muted Group",
                senderName = "Host",
                subject = "Allowed notice",
                body = "Body",
                timestampMs = nowMs + 4_000L,
            ),
        )
        assertEquals(3, poster.postEvents.size)
    }

    @Test
    fun companionPaymentNoticeAppliesRlvaNameRedactionAndLocalizedFormatting() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val esStrings = BackgroundNotificationStrings(
            fallbackResident = "Residente",
            inventoryOffersTitle = "Ofertas de inventario",
            lindenSalesTitle = "Ventas y propinas de L\$",
            paymentReceived = { amount, counterparty -> "$amount recibidos de $counterparty" },
            paymentReceivedWithDetail = { amount, counterparty, detail -> "$amount recibidos de $counterparty — $detail" },
            paymentPaid = { amount, counterparty -> "$amount pagados a $counterparty" },
            paymentPaidWithDetail = { amount, counterparty, detail -> "$amount pagados a $counterparty — $detail" },
            paymentSystem = { amount -> "Actualización de pago ($amount)" },
            paymentSystemWithDetail = { amount, detail -> "Actualización de pago ($amount) — $detail" },
            paymentSystemFallback = "Actualización de pago",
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
            canShowNames = { false },
            stringsProvider = { esStrings },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        manager.onCompanionPaymentNotice(
            accountScope = "secondlife|aria.trader",
            companionResidentName = "Aria.Trader",
            notice = PaymentNotice(
                id = 901L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Secret.Buyer",
                isResident = true,
                amount = 1200,
                description = "VIP Pack",
                timestampMs = 1_700_000_000_000L,
            ),
        )

        assertEquals(1, poster.postEvents.size)
        val snapshot = poster.postEvents[0].first
        assertEquals("[Aria.Trader] Ventas y propinas de L\$", snapshot.title)
        assertEquals("L\$1200 recibidos de Residente — VIP Pack", snapshot.latestLine)
        assertFalse("Secret.Buyer" in snapshot.latestLine)

        // Direct helper coverage for OUTGOING, blank/"—" targetName, and SYSTEM variants.
        val outgoingNoDetail = PaymentNotice(
            id = 902L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = null,
            targetName = "—",
            isResident = true,
            amount = 300,
            timestampMs = 1_700_000_000_000L,
        )
        assertEquals(
            "L\$300 pagados a Residente",
            BackgroundNotificationManager.formatPaymentNoticeLine(outgoingNoDetail, strings = esStrings, canShowNames = true),
        )

        val systemWithAmountAndDetail = PaymentNotice(
            id = 903L,
            direction = PaymentDirection.SYSTEM,
            status = PaymentStatus.RECEIVED,
            targetId = null,
            targetName = "",
            isResident = false,
            amount = 500,
            simulatorMessage = "Weekly stipend",
            timestampMs = 1_700_000_000_000L,
        )
        assertEquals(
            "Actualización de pago (L\$500) — Weekly stipend",
            BackgroundNotificationManager.formatPaymentNoticeLine(systemWithAmountAndDetail, strings = esStrings),
        )

        val systemZeroNoDetail = PaymentNotice(
            id = 904L,
            direction = PaymentDirection.SYSTEM,
            status = PaymentStatus.RECEIVED,
            targetId = null,
            targetName = "",
            isResident = false,
            amount = 0,
            timestampMs = 1_700_000_000_000L,
        )
        assertEquals(
            "Actualización de pago",
            BackgroundNotificationManager.formatPaymentNoticeLine(systemZeroNoDetail, strings = esStrings),
        )
    }

    @Test
    fun companionDisconnectAlertPostsAccountScopedNotificationAndRespectsForegroundAndPrivacyShield() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val appInForeground = MutableStateFlow(false)
        var privacyShield = false
        var nowMs = 1_700_000_100_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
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
            clock = { nowMs },
            isPrivacyShieldActive = { privacyShield },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val scopeAria = "secondlife|aria.trader"
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.RETRY_EXHAUSTED,
        )
        assertEquals(1, poster.postedConversations.size)
        val exhaustedSnapshot = poster.postedConversations.values.single()
        assertEquals(NotificationDestination.ALT_MONITOR, exhaustedSnapshot.deepLink.destination)
        assertEquals("Aria.Trader", exhaustedSnapshot.deepLink.displayName)
        assertTrue(exhaustedSnapshot.title.startsWith("[Aria.Trader] "))
        assertTrue(exhaustedSnapshot.latestLine.contains("reconnect"))

        nowMs += 1_000L
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.MFA_REQUIRED,
        )
        val mfaSnapshot = poster.postedConversations.values.single()
        assertTrue(mfaSnapshot.latestLine.contains("multi-factor"))

        // Privacy Shield redacts title and body.
        privacyShield = true
        nowMs += 1_000L
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.KICKED,
        )
        val redactedSnapshot = poster.postedConversations.values.single()
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_NOTIFICATION_TITLE, redactedSnapshot.title)
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_NOTIFICATION_BODY, redactedSnapshot.latestLine)

        // Foreground suppresses disconnect alerts.
        appInForeground.value = true
        val eventsBeforeForeground = poster.postEvents.size
        nowMs += 1_000L
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.AUTH_REFUSED,
            detail = "Bad credentials",
        )
        assertEquals(eventsBeforeForeground, poster.postEvents.size)

        // Clearing companion notifications cancels the account-scoped status notification.
        manager.clearCompanionNotifications(scopeAria)
        assertTrue(poster.postedConversations.isEmpty())
    }

    @Test
    fun companionDisconnectAlertRespectsWorldAlertsToggleAndPrimaryAndCompanionDnd() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val appInForeground = MutableStateFlow(false)
        val notifyWorldAlerts = MutableStateFlow(false)
        var nowMs = 1_700_000_150_000L
        val scopeAria = "secondlife|aria.trader"
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        var companionAttached = true
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAria && companionAttached) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { "secondlife" },
            primaryGridScopeProvider = { "secondlife" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            clock = { nowMs },
        )
        val manager = BackgroundNotificationManager(
            session = primarySession,
            scope = backgroundScope,
            appInForeground = appInForeground,
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = notifyWorldAlerts,
            poster = poster,
            clock = { nowMs },
            companionFilterPolicy = policy,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        // 1. World Alerts disabled suppresses companion disconnect notifications.
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.RETRY_EXHAUSTED,
        )
        assertTrue(poster.postEvents.isEmpty())

        // 2. Primary DND ON suppresses companion disconnect notifications even when companion session is detached.
        notifyWorldAlerts.value = true
        primarySession.setDoNotDisturb(true)
        companionAttached = false
        assertFalse(policy.isDoNotDisturb(scopeAria))
        nowMs += 1_000L
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.KICKED,
        )
        assertTrue(poster.postEvents.isEmpty())

        // 3. Companion DND ON suppresses companion disconnect notifications when primary DND is OFF.
        primarySession.setDoNotDisturb(false)
        companionAttached = true
        companionSession.setDoNotDisturb(true)
        nowMs += 1_000L
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.MFA_REQUIRED,
        )
        assertTrue(poster.postEvents.isEmpty())

        // 4. With World Alerts ON and both primary and companion DND OFF, rapid consecutive disconnects post with bypassCooldown = true.
        companionSession.setDoNotDisturb(false)
        nowMs += 1_000L
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.RETRY_EXHAUSTED,
        )
        nowMs += 500L
        manager.onCompanionDisconnectAlert(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            reason = CompanionDisconnectReason.AUTH_REFUSED,
            detail = "Invalid password",
        )
        assertEquals(2, poster.postEvents.size)
        assertFalse(poster.postEvents[0].second)
        assertFalse(poster.postEvents[1].second)
        assertEquals(BackgroundNotificationChannel.WORLD_ALERTS, poster.postEvents[1].first.baseChannel)
        assertEquals(NotificationDestination.ALT_MONITOR, poster.postEvents[1].first.deepLink.destination)
    }

    @Test
    fun foregroundAlertRouterRoutesCompanionDisconnectThroughWorldAlertsAndEnforcesDndAndPrivacyShield() = runTest(UnconfinedTestDispatcher()) {
        data class CompanionSoundCall(
            val accountScope: String,
            val effect: UiSoundEffect,
            val senderId: UUID?,
            val respectDoNotDisturb: Boolean,
            val bypassSystemDnd: Boolean,
            val channel: AlertBackgroundChannel?,
            val cooldownBucket: UiSoundCooldownBucket,
        )

        val scopeAria = "secondlife|aria.trader"
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        var companionAttached = true
        var appInForeground = true
        var privacyShieldActive = false
        val openBubbles = mutableSetOf<String>()
        val bubbleKeysChecked = mutableListOf<String>()
        val soundCalls = mutableListOf<CompanionSoundCall>()

        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAria && companionAttached) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { "secondlife" },
            primaryGridScopeProvider = { "secondlife" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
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
            playSound = { _, _, _, _, _, _ -> },
            isPrivacyShieldActive = { privacyShieldActive },
            isAppInForeground = { appInForeground },
            isConversationOpenInBubble = { key ->
                val _ = bubbleKeysChecked.add(key)
                key in openBubbles
            },
            playCompanionSound = { accountScope, effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket ->
                val _ = soundCalls.add(
                    CompanionSoundCall(
                        accountScope = accountScope,
                        effect = effect,
                        senderId = senderId,
                        respectDoNotDisturb = respectDoNotDisturb,
                        bypassSystemDnd = bypassSystemDnd,
                        channel = channel,
                        cooldownBucket = cooldownBucket,
                    ),
                )
            },
            companionFilterPolicy = policy,
            isPrimaryDoNotDisturb = { primarySession.doNotDisturb.value },
        )

        // 1. Foregrounded with DND and Privacy Shield off plays ALERT on WORLD_ALERTS via playCompanionSound.
        val classification = AlertEventClassifier.classifyCompanionDisconnect()
        assertEquals(UiSoundEffect.ALERT, classification.soundEffect)
        assertEquals(AlertBackgroundChannel.WORLD_ALERTS, classification.backgroundChannel)
        assertEquals(null, classification.senderId)
        assertTrue(classification.respectDoNotDisturb)
        assertFalse(classification.bypassSystemDnd)
        assertEquals(AlertPriority.HIGH, classification.priority)
        assertEquals(UiSoundCooldownBucket.ALERT, classification.cooldownBucket)

        router.onCompanionDisconnectAlert(scopeAria)
        assertEquals(1, soundCalls.size)
        assertEquals(
            CompanionSoundCall(
                accountScope = scopeAria,
                effect = UiSoundEffect.ALERT,
                senderId = null,
                respectDoNotDisturb = true,
                bypassSystemDnd = false,
                channel = AlertBackgroundChannel.WORLD_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.ALERT,
            ),
            soundCalls.single(),
        )

        // 2. Primary DND ON suppresses chime even when companion session is detached.
        primarySession.setDoNotDisturb(true)
        companionAttached = false
        router.onCompanionDisconnectAlert(scopeAria)
        assertEquals(1, soundCalls.size)

        // 3. Companion DND ON suppresses chime when primary DND is OFF.
        primarySession.setDoNotDisturb(false)
        companionAttached = true
        companionSession.setDoNotDisturb(true)
        router.onCompanionDisconnectAlert(scopeAria)
        assertEquals(1, soundCalls.size)

        // 4. Privacy Shield active suppresses chime.
        companionSession.setDoNotDisturb(false)
        privacyShieldActive = true
        router.onCompanionDisconnectAlert(scopeAria)
        assertEquals(1, soundCalls.size)

        // 5. Backgrounded checks companionStatusKey bubble state before playing.
        privacyShieldActive = false
        appInForeground = false
        router.onCompanionDisconnectAlert(scopeAria)
        assertEquals(1, soundCalls.size)
        assertEquals(listOf(BackgroundNotificationManager.companionStatusKey(scopeAria)), bubbleKeysChecked)

        val _ = openBubbles.add(BackgroundNotificationManager.companionStatusKey(scopeAria))
        router.onCompanionDisconnectAlert(scopeAria)
        assertEquals(2, soundCalls.size)
    }

    @Test
    fun primaryIncomingGroupNoticeSuppressesServerMutedAndLocallyMutedGroups() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val serverMutedGroupId = UUID.randomUUID()
        val locallyMutedGroupId = UUID.randomUUID()
        val unmutedGroupId = UUID.randomUUID()
        var nowMs = 1_700_000_200_000L
        var mutedIds = setOf(serverMutedGroupId)
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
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
            mutedIdsProvider = { mutedIds },
            isGroupMuted = { it == locallyMutedGroupId },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        // Server-muted group notice must be suppressed.
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = serverMutedGroupId,
                groupName = "Server Muted Guild",
                senderName = "Officer.A",
                subject = "Ignored notice",
                body = "Should not alert",
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postedConversations.isEmpty())
        assertTrue(poster.postEvents.isEmpty())

        // Locally muted group notice must remain suppressed.
        nowMs += 1_000L
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = locallyMutedGroupId,
                groupName = "Locally Muted Guild",
                senderName = "Officer.B",
                subject = "Locally silenced",
                body = "Should not alert",
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postedConversations.isEmpty())
        assertTrue(poster.postEvents.isEmpty())

        // Unmuted group notice must be posted.
        nowMs += 1_000L
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = unmutedGroupId,
                groupName = "Active Guild",
                senderName = "Officer.C",
                subject = "Event starting",
                body = "Join now",
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postedConversations.size)
        assertEquals(1, poster.postEvents.size)
        val posted = poster.postedConversations.values.single()
        assertEquals("Active Guild", posted.title)
        assertEquals(NotificationDestination.GROUP_CHAT, posted.deepLink.destination)
        assertEquals(unmutedGroupId, posted.deepLink.targetId)

        // Runtime updates to mutedIdsProvider take effect immediately without restarting.
        mutedIds = setOf(serverMutedGroupId, unmutedGroupId)
        nowMs += 1_000L
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = unmutedGroupId,
                groupName = "Active Guild",
                senderName = "Officer.C",
                subject = "Muted at runtime",
                body = "Should now be suppressed",
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)

        // Unmuting the previously server-muted group allows subsequent notices through.
        mutedIds = emptySet()
        nowMs += 1_000L
        manager.onIncomingGroupNotice(
            GroupNotice(
                id = UUID.randomUUID(),
                groupId = serverMutedGroupId,
                groupName = "Server Muted Guild",
                senderName = "Officer.A",
                subject = "Unmuted notice",
                body = "Should now alert",
                timestampMs = nowMs,
            ),
        )
        assertEquals(2, poster.postedConversations.size)
        assertEquals(2, poster.postEvents.size)
        assertTrue(poster.postedConversations.values.any { it.deepLink.targetId == serverMutedGroupId })
    }

    @Test
    fun observeNotificationsFiltersMutedAlertSendersPreservesLindenExemptionAndSystemAlerts() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        var nowMs = 1_700_000_300_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
            clock = { nowMs },
        )

        val mutedSenderId = UUID.randomUUID()
        val rootPrimId = UUID.randomUUID()
        val childPrimId = UUID.randomUUID()
        val lindenResidentId = UUID.randomUUID()
        val lindenNamedObjectId = UUID.randomUUID()

        session.scene.putForTest(
            SimObject(localId = 300L, fullId = rootPrimId, parentId = 0L, pcode = PCode.PRIM),
        )
        session.scene.putForTest(
            SimObject(localId = 301L, fullId = childPrimId, parentId = 300L, pcode = PCode.PRIM),
        )

        @Suppress("UNCHECKED_CAST")
        (session.muteList as MutableStateFlow<List<MuteEntry>>).value = listOf(
            MuteEntry(type = MuteType.AGENT, id = mutedSenderId, name = "Muted Griefer"),
            MuteEntry(type = MuteType.BY_NAME, id = MuteListCodec.NULL_UUID, name = "Spammy Alert Object"),
            MuteEntry(type = MuteType.OBJECT, id = rootPrimId, name = "Muted Linkset Root"),
            MuteEntry(type = MuteType.OBJECT, id = lindenNamedObjectId, name = "Governor Linden Cannon"),
        )
        @Suppress("UNCHECKED_CAST")
        (session.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(
            mutedSenderId,
            rootPrimId,
            lindenNamedObjectId,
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
            mutedIdsProvider = { session.mutedIds.value + lindenResidentId },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        manager.start()
        assertTrue(poster.postedConversations.isEmpty())

        // Emit unread SIMULATOR_ALERT records from muted senders (UUID, BY_NAME, child prim, Linden-named object, malformed UUID + muted name).
        session.restoreClearedNotifications(
            listOf(
                NotificationRecord(
                    id = "alert:muted-uuid",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Simulator Alert",
                    subtitle = "Muted Griefer",
                    body = "Muted UUID body",
                    timestampMs = nowMs + 1L,
                    status = NotificationStatus.UNREAD,
                    senderId = mutedSenderId.toString(),
                    senderName = "Muted Griefer",
                    senderIsObject = false,
                ),
                NotificationRecord(
                    id = "alert:muted-name",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Object Alert",
                    subtitle = "Spammy Alert Object",
                    body = "Muted BY_NAME body",
                    timestampMs = nowMs + 2L,
                    status = NotificationStatus.UNREAD,
                    senderId = null,
                    senderName = "Spammy Alert Object",
                    senderIsObject = true,
                ),
                NotificationRecord(
                    id = "alert:muted-child-prim",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Object Alert",
                    subtitle = "Child Prim",
                    body = "Muted child prim body",
                    timestampMs = nowMs + 3L,
                    status = NotificationStatus.UNREAD,
                    senderId = childPrimId.toString(),
                    senderName = "Child Prim",
                    senderIsObject = true,
                ),
                NotificationRecord(
                    id = "alert:muted-linden-object",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Object Alert",
                    subtitle = "Governor Linden Cannon",
                    body = "Muted Linden object body",
                    timestampMs = nowMs + 4L,
                    status = NotificationStatus.UNREAD,
                    senderId = lindenNamedObjectId.toString(),
                    senderName = "Governor Linden Cannon",
                    senderIsObject = true,
                ),
                NotificationRecord(
                    id = "alert:malformed-id-muted-name",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Object Alert",
                    subtitle = "Spammy Alert Object",
                    body = "Malformed ID muted name body",
                    timestampMs = nowMs + 5L,
                    status = NotificationStatus.UNREAD,
                    senderId = "not-a-valid-uuid",
                    senderName = "Spammy Alert Object",
                    senderIsObject = true,
                ),
            ),
        )
        assertTrue("Muted alert records must not post to WORLD_ALERTS", poster.postedConversations.isEmpty())

        // Emit allowed records: non-object Linden resident (exempted), malformed senderId with unmuted name, and system alert without sender identity.
        nowMs += 10_000L
        session.restoreClearedNotifications(
            listOf(
                NotificationRecord(
                    id = "alert:linden-resident",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Simulator Alert",
                    subtitle = "Governor Linden",
                    body = "Official Linden notice",
                    timestampMs = nowMs + 1L,
                    status = NotificationStatus.UNREAD,
                    senderId = lindenResidentId.toString(),
                    senderName = "Governor Linden",
                    senderIsObject = false,
                ),
                NotificationRecord(
                    id = "alert:malformed-id-unmuted",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Simulator Alert",
                    subtitle = "Friendly Resident",
                    body = "Safe malformed ID alert",
                    timestampMs = nowMs + 2L,
                    status = NotificationStatus.UNREAD,
                    senderId = "not-a-uuid",
                    senderName = "Friendly Resident",
                    senderIsObject = false,
                ),
                NotificationRecord(
                    id = "alert:system",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Simulator Alert",
                    subtitle = "",
                    body = "Region restart in 5 minutes.",
                    timestampMs = nowMs + 3L,
                    status = NotificationStatus.UNREAD,
                    senderId = null,
                    senderName = null,
                    senderIsObject = false,
                ),
            ),
        )

        val worldAlertSnapshot = poster.postedConversations[NotificationIdAllocator.WORLD_ALERTS_NOTIFICATION_ID]
        assertTrue("Expected WORLD_ALERTS notification to be posted", worldAlertSnapshot != null)
        val combinedText = worldAlertSnapshot!!.inboxLines.joinToString("\n")
        assertTrue("Expected Linden notice in WORLD_ALERTS", combinedText.contains("Official Linden notice"))
        assertTrue("Expected safe malformed-ID alert in WORLD_ALERTS", combinedText.contains("Safe malformed ID alert"))
        assertTrue("Expected system alert in WORLD_ALERTS", combinedText.contains("Region restart in 5 minutes."))
        assertFalse("Muted UUID alert must not appear", combinedText.contains("Muted UUID body"))
        assertFalse("Muted BY_NAME alert must not appear", combinedText.contains("Muted BY_NAME body"))
        assertFalse("Muted child prim alert must not appear", combinedText.contains("Muted child prim body"))
        assertFalse("Muted Linden object alert must not appear", combinedText.contains("Muted Linden object body"))
    }

    @Test
    fun foregroundAlertRouterEscalatesCompanionGroupNoticeKeywordsAndRespectsNegativeMuteAndDnd() = runTest(UnconfinedTestDispatcher()) {
        val playedEffects = mutableListOf<UiSoundEffect>()
        val mutedGroupId = UUID.randomUUID()
        val activeGroupId = UUID.randomUUID()
        val scopeAria = "secondlife|aria.trader"
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val keywordConfig = KeywordAlertConfig(
            enabled = true,
            rawKeywords = "restart, sale",
            rawNegativeKeywords = "spam",
            watchGroupChat = true,
        )
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAria) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { "agni" },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { groupId, _ -> groupId == mutedGroupId },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            keywordConfigLoader = { scope -> if (scope == scopeAria) keywordConfig else null },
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
            isAppInForeground = { true },
        )

        // Matching keyword escalates to KEYWORD_ALERT.
        router.onCompanionGroupNotice(
            accountScope = scopeAria,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Region restart soon",
                body = "Save your builds.",
                timestampMs = 1_700_000_010_000L,
            ),
        )
        assertEquals(listOf(UiSoundEffect.KEYWORD_ALERT), playedEffects)

        // Non-matching routine notice plays standard GROUP_NOTICE.
        router.onCompanionGroupNotice(
            accountScope = scopeAria,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Weekly meetup",
                body = "Join us at the plaza.",
                timestampMs = 1_700_000_020_000L,
            ),
        )
        assertEquals(listOf(UiSoundEffect.KEYWORD_ALERT, UiSoundEffect.GROUP_NOTICE), playedEffects)

        // Negative keyword suppresses notice even when positive keyword is also present.
        router.onCompanionGroupNotice(
            accountScope = scopeAria,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Bot",
                subject = "Huge sale spam",
                body = "Buy now.",
                timestampMs = 1_700_000_030_000L,
            ),
        )
        assertEquals(2, playedEffects.size)

        // Muted group suppresses notice even when matching a keyword.
        router.onCompanionGroupNotice(
            accountScope = scopeAria,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = mutedGroupId,
                groupName = "Muted Guild",
                senderName = "Mod.Elena",
                subject = "Urgent restart",
                body = "Region going down.",
                timestampMs = 1_700_000_040_000L,
            ),
        )
        assertEquals(2, playedEffects.size)

        // Companion Do Not Disturb suppresses matching keyword notices.
        companionSession.setDoNotDisturb(true)
        router.onCompanionGroupNotice(
            accountScope = scopeAria,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Flash sale",
                body = "Starts now.",
                timestampMs = 1_700_000_050_000L,
            ),
        )
        assertEquals(2, playedEffects.size)
    }

    @Test
    fun companionGroupNoticeEscalatesKeywordsWithGroupToggleOffAndBypassesCooldown() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val notifyGroupChat = MutableStateFlow(false)
        val mutedGroupId = UUID.randomUUID()
        val activeGroupId = UUID.randomUUID()
        var nowMs = 1_700_000_000_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val matcher = KeywordAlertMatcher.compile(
            KeywordAlertConfig(
                enabled = true,
                rawKeywords = "restart, sale",
                rawNegativeKeywords = "spam",
                watchGroupChat = true,
            ),
        )
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = notifyGroupChat,
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            alertCooldownMs = 30_000L,
            keywordMatcherProvider = { matcher },
            isGroupMuted = { it == mutedGroupId },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val scopeAria = "secondlife|aria.trader"

        // Muted group is dropped even when matching a keyword.
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = mutedGroupId,
                groupName = "Muted Guild",
                senderName = "Mod.Elena",
                subject = "Urgent restart",
                body = "Save work.",
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postEvents.isEmpty())

        // Negative keyword is suppressed even when a positive keyword also matches.
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Ad.Bot",
                subject = "Big sale spam",
                body = "Click here.",
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postEvents.isEmpty())

        // Routine non-matching notice drops when notifyGroupChat is false.
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Weekly check-in",
                body = "All good.",
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postEvents.isEmpty())

        // Keyword-matched notice delivers on KEYWORD_ALERTS while preserving baseChannel GROUP_CHAT and bypassing cooldown.
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Region restart soon",
                body = "Save your work.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        val (firstSnapshot, firstOnlyAlertOnce) = poster.postEvents[0]
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, firstSnapshot.baseChannel)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, firstSnapshot.deliveryChannel)
        assertEquals(NotificationDestination.ALT_MONITOR, firstSnapshot.deepLink.destination)
        assertEquals("[Aria.Trader] Builders Guild", firstSnapshot.title)
        assertFalse(firstSnapshot.allowReply)
        assertFalse(firstOnlyAlertOnce)

        // Second keyword-matched notice within the cooldown window still bypasses cooldown.
        nowMs += 5_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Weekend sale live",
                body = "Half off all builds.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, poster.postEvents[1].first.baseChannel)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, poster.postEvents[1].first.deliveryChannel)
        assertFalse(poster.postEvents[1].second)

        // Enabling notifyGroupChat allows routine notices on GROUP_CHAT and respects cooldown.
        notifyGroupChat.value = true
        nowMs += 5_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod.Elena",
                subject = "Regular update",
                body = "New textures uploaded.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(3, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, poster.postEvents[2].first.baseChannel)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, poster.postEvents[2].first.deliveryChannel)
        assertTrue(poster.postEvents[2].second)
    }

    @Test
    fun companionAlertFilterPolicyCachesInvalidatesEvictsAndRecompilesKeywordMatcher() = runTest(UnconfinedTestDispatcher()) {
        val scopeA = "secondlife|aria.trader"
        val scopeB = "osgrid|nova.builder"
        val scopeMissing = "secondlife|missing.alt"
        val configStore = mutableMapOf(
            scopeA to KeywordAlertConfig(
                enabled = true,
                rawKeywords = "auction",
                includeAvatarName = true,
            ),
            scopeB to KeywordAlertConfig(
                enabled = true,
                rawKeywords = "buildfest",
                includeAvatarName = false,
            ),
        )
        val avatarNames = mutableMapOf(
            scopeA to "Aria Resident",
            scopeB to "Nova.Builder",
        )
        val loadCounts = mutableMapOf<String, Int>()

        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { null },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            keywordConfigLoader = { scope ->
                loadCounts[scope] = (loadCounts[scope] ?: 0) + 1
                configStore[scope]
            },
            avatarNameFallbackProvider = { scope -> avatarNames[scope] },
        )

        // Missing profile fails safely to null without falling back to primary settings.
        assertNull(policy.keywordMatcher(scopeMissing))

        // First lookup loads and compiles; repeated lookups reuse the exact cached instance.
        val firstA = policy.keywordMatcher(scopeA)
        val secondA = policy.keywordMatcher(scopeA)
        assertNotNull(firstA)
        assertSame(firstA, secondA)
        assertEquals(1, loadCounts[scopeA])
        assertTrue(firstA!!.matches("Live auction starting now", KeywordAlertScope.PRIVATE_IM))
        assertTrue(firstA.matches("Hey Aria, check this out", KeywordAlertScope.PRIVATE_IM))

        // Changing resolved avatar name recompiles the matcher without re-reading prefs.
        avatarNames[scopeA] = "Lyra Resident"
        val recompiledA = policy.keywordMatcher(scopeA)
        assertNotNull(recompiledA)
        assertNotSame(firstA, recompiledA)
        assertEquals(1, loadCounts[scopeA])
        assertTrue(recompiledA!!.matches("Hey Lyra, check this out", KeywordAlertScope.PRIVATE_IM))
        assertFalse(recompiledA.matches("Hey Aria, check this out", KeywordAlertScope.PRIVATE_IM))

        // Account-targeted invalidation reloads only the invalidated account.
        val firstB = policy.keywordMatcher(scopeB)
        assertNotNull(firstB)
        assertEquals(1, loadCounts[scopeB])

        configStore[scopeA] = KeywordAlertConfig(enabled = true, rawKeywords = "raffle", includeAvatarName = false)
        policy.invalidateKeywordMatcher(scopeA)
        val reloadedA = policy.keywordMatcher(scopeA)
        assertNotNull(reloadedA)
        assertEquals(2, loadCounts[scopeA])
        assertTrue(reloadedA!!.matches("Join the raffle", KeywordAlertScope.PRIVATE_IM))
        assertFalse(reloadedA.matches("Live auction starting now", KeywordAlertScope.PRIVATE_IM))
        assertSame(firstB, policy.keywordMatcher(scopeB))
        assertEquals(1, loadCounts[scopeB])

        // Global invalidation clears all cached matchers.
        configStore[scopeB] = KeywordAlertConfig(enabled = true, rawKeywords = "expo", includeAvatarName = false)
        policy.invalidateKeywordMatcher()
        val reloadedB = policy.keywordMatcher(scopeB)
        assertNotNull(reloadedB)
        assertEquals(2, loadCounts[scopeB])
        assertTrue(reloadedB!!.matches("Welcome to the expo", KeywordAlertScope.PRIVATE_IM))

        // Eviction removes the account's cached matcher so detach/removal fails safely when config is gone.
        val _ = configStore.remove(scopeA)
        policy.evictAccount(scopeA)
        assertNull(policy.keywordMatcher(scopeA))
        assertEquals(3, loadCounts[scopeA])
    }

    @Test
    fun backgroundNotificationsIsolateCompanionKeywordMatchersFromPrimaryAccount() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val notifyPrivateIm = MutableStateFlow(false)
        val notifyGroupChat = MutableStateFlow(true)
        var nowMs = 1_700_000_000_000L
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val scopeAlt = "osgrid|aria.trader"
        val primaryMatcher = KeywordAlertMatcher.compile(
            config = KeywordAlertConfig(
                enabled = true,
                rawKeywords = "primaryboss",
                rawNegativeKeywords = "newsletter",
                includeAvatarName = true,
            ),
            avatarName = "Primary.Main",
        )
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAlt) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { scope -> if (scope == scopeAlt) "osgrid" else null },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            keywordConfigLoader = { scope ->
                if (scope == scopeAlt) {
                    KeywordAlertConfig(
                        enabled = true,
                        rawKeywords = "auction",
                        rawNegativeKeywords = "gacha",
                        includeAvatarName = true,
                    )
                } else {
                    null
                }
            },
            avatarNameFallbackProvider = { scope -> if (scope == scopeAlt) "Aria Resident" else null },
        )

        val manager = BackgroundNotificationManager(
            session = primarySession,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = notifyPrivateIm,
            notifyGroupChat = notifyGroupChat,
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            alertCooldownMs = 30_000L,
            keywordMatcherProvider = { primaryMatcher },
            companionFilterPolicy = policy,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val senderId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        // Primary positive keyword must NOT escalate a companion IM when notifyPrivateIm is false.
        manager.onCompanionIncomingIm(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 701L,
                fromId = senderId,
                fromName = "Luna.Sterling",
                text = "primaryboss needs help",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postEvents.isEmpty())

        // Companion positive keyword escalates to KEYWORD_ALERTS and bypasses cooldown.
        manager.onCompanionIncomingIm(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 702L,
                fromId = senderId,
                fromName = "Luna.Sterling",
                text = "Rare auction starting now",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, poster.postEvents[0].first.deliveryChannel)
        assertFalse(poster.postEvents[0].second)

        // Companion avatar name also escalates and bypasses cooldown within the cooldown window.
        nowMs += 2_000L
        manager.onCompanionIncomingIm(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            entry = ChatEntry(
                id = 703L,
                fromId = senderId,
                fromName = "Luna.Sterling",
                text = "Hey Aria, are you there?",
                kind = ChatKind.IM,
                timestampMs = nowMs,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, poster.postEvents[1].first.deliveryChannel)
        assertFalse(poster.postEvents[1].second)

        // Primary negative keyword must NOT suppress a companion group notice.
        nowMs += 2_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Traders Guild",
                senderName = "Mod.Elena",
                subject = "Weekly newsletter",
                body = "Market highlights.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(3, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, poster.postEvents[2].first.deliveryChannel)

        // Companion's own negative keyword DOES suppress the companion group notice.
        nowMs += 2_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Traders Guild",
                senderName = "Ad.Bot",
                subject = "gacha auction",
                body = "Spin to win.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(3, poster.postEvents.size)

        // With notifyGroupChat disabled, primary positive keyword does NOT escalate, while companion keyword does.
        notifyGroupChat.value = false
        nowMs += 2_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Traders Guild",
                senderName = "Mod.Elena",
                subject = "primaryboss announcement",
                body = "Not for companion.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(3, poster.postEvents.size)

        nowMs += 2_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAlt,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Traders Guild",
                senderName = "Mod.Elena",
                subject = "Special auction tonight",
                body = "Doors open at 6 SLT.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(4, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, poster.postEvents[3].first.deliveryChannel)
        assertFalse(poster.postEvents[3].second)
    }

    @Test
    fun foregroundAlertRouterIsolatesCompanionKeywordMatchersFromPrimaryAccount() = runTest(UnconfinedTestDispatcher()) {
        val scopeAlt = "osgrid|aria.trader"
        val primaryMatcher = KeywordAlertMatcher.compile(
            config = KeywordAlertConfig(
                enabled = true,
                rawKeywords = "primaryboss",
                rawNegativeKeywords = "newsletter",
                includeAvatarName = true,
            ),
            avatarName = "Primary.Main",
        )
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { scope -> if (scope == scopeAlt) "osgrid" else null },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { _, _ -> emptyMap() },
            keywordConfigLoader = { scope ->
                if (scope == scopeAlt) {
                    KeywordAlertConfig(
                        enabled = true,
                        rawKeywords = "auction",
                        rawNegativeKeywords = "gacha",
                        includeAvatarName = true,
                    )
                } else {
                    null
                }
            },
            avatarNameFallbackProvider = { scope -> if (scope == scopeAlt) "Aria Resident" else null },
        )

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
            keywordMatcherProvider = { primaryMatcher },
            isAppInForeground = { true },
            playCompanionSound = { accountScope, effect, _, _, _, _, _ ->
                val _ = playedCompanionEffects.add(accountScope to effect)
            },
            companionFilterPolicy = policy,
        )

        val senderId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        // Primary positive keyword plays regular INCOMING_IM (not KEYWORD_ALERT).
        router.onCompanionIncomingIm(
            accountScope = scopeAlt,
            entry = ChatEntry(
                id = 801L,
                fromId = senderId,
                fromName = "Luna.Sterling",
                text = "primaryboss ping",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_000_000L,
            ),
        )
        // Companion positive keyword plays KEYWORD_ALERT.
        router.onCompanionIncomingIm(
            accountScope = scopeAlt,
            entry = ChatEntry(
                id = 802L,
                fromId = senderId,
                fromName = "Luna.Sterling",
                text = "auction live",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_001_000L,
            ),
        )
        // Companion avatar name plays KEYWORD_ALERT.
        router.onCompanionIncomingIm(
            accountScope = scopeAlt,
            entry = ChatEntry(
                id = 803L,
                fromId = senderId,
                fromName = "Luna.Sterling",
                text = "Hey Aria!",
                kind = ChatKind.IM,
                timestampMs = 1_700_000_002_000L,
            ),
        )

        // Primary negative keyword must NOT suppress companion group notice.
        router.onCompanionGroupNotice(
            accountScope = scopeAlt,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Traders Guild",
                senderName = "Mod.Elena",
                subject = "Weekly newsletter",
                body = "Updates.",
                timestampMs = 1_700_000_003_000L,
            ),
        )
        // Companion negative keyword suppresses companion group notice.
        router.onCompanionGroupNotice(
            accountScope = scopeAlt,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Traders Guild",
                senderName = "Ad.Bot",
                subject = "gacha drop",
                body = "Spam.",
                timestampMs = 1_700_000_004_000L,
            ),
        )
        // Primary positive keyword does NOT escalate companion group notice.
        router.onCompanionGroupNotice(
            accountScope = scopeAlt,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Traders Guild",
                senderName = "Mod.Elena",
                subject = "primaryboss event",
                body = "Details.",
                timestampMs = 1_700_000_005_000L,
            ),
        )
        // Companion positive keyword escalates companion group notice to KEYWORD_ALERT.
        router.onCompanionGroupNotice(
            accountScope = scopeAlt,
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Traders Guild",
                senderName = "Mod.Elena",
                subject = "Evening auction",
                body = "Starts soon.",
                timestampMs = 1_700_000_006_000L,
            ),
        )

        assertEquals(
            listOf(
                scopeAlt to UiSoundEffect.IM_RECEIVED,
                scopeAlt to UiSoundEffect.KEYWORD_ALERT,
                scopeAlt to UiSoundEffect.KEYWORD_ALERT,
                scopeAlt to UiSoundEffect.GROUP_NOTICE,
                scopeAlt to UiSoundEffect.GROUP_NOTICE,
                scopeAlt to UiSoundEffect.KEYWORD_ALERT,
            ),
            playedCompanionEffects,
        )
    }

    @Test
    fun invalidateGridEvictsGridRulesAndTargetedAccountCachesWhilePreservingOthers() {
        val oldGridKey = "custom_old_grid"
        val otherGridKey = "custom_other_grid"
        val migratedIdentity = "my-custom|alice.resident"
        val unmappedIdentity = "my-custom|bob.resident"
        val otherIdentity = "other-custom|carol.resident"
        val vipSender = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        var vipLoadsOld = 0
        var vipLoadsUnmapped = 0
        var vipLoadsOther = 0
        var keywordLoadsOld = 0
        var keywordLoadsOther = 0
        var groupRuleLoadsOld = 0
        var groupRuleLoadsOther = 0
        var gridScopeLoadsOld = 0

        var activeGridForMigrated = oldGridKey
        var oldGridMuted = true
        var oldVipSet = setOf(vipSender)
        var oldKeywordWord = "auction"

        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { null },
            vipFriendIdsLoader = { scope ->
                when (scope) {
                    migratedIdentity -> {
                        vipLoadsOld++
                        oldVipSet
                    }

                    unmappedIdentity -> {
                        vipLoadsUnmapped++
                        oldVipSet
                    }

                    otherIdentity -> {
                        vipLoadsOther++
                        setOf(vipSender)
                    }

                    else -> emptySet()
                }
            },
            gridScopeForAccount = { scope ->
                when (scope) {
                    migratedIdentity -> {
                        gridScopeLoadsOld++
                        activeGridForMigrated
                    }

                    otherIdentity -> otherGridKey

                    else -> null
                }
            },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { gridScope, _ ->
                when (gridScope) {
                    oldGridKey -> {
                        groupRuleLoadsOld++
                        if (oldGridMuted) mapOf(groupId to PersistedGroupSilence.Indefinite) else emptyMap()
                    }

                    otherGridKey -> {
                        groupRuleLoadsOther++
                        mapOf(groupId to PersistedGroupSilence.Indefinite)
                    }

                    else -> emptyMap()
                }
            },
            keywordConfigLoader = { scope ->
                when (scope) {
                    migratedIdentity -> {
                        keywordLoadsOld++
                        KeywordAlertConfig(enabled = true, rawKeywords = oldKeywordWord)
                    }

                    otherIdentity -> {
                        keywordLoadsOther++
                        KeywordAlertConfig(enabled = true, rawKeywords = "other")
                    }

                    else -> null
                }
            },
        )

        // Warm all caches: VIP, keyword, accountGridScope, and direct grid-level mute lookup.
        assertTrue(policy.isVipFriend(migratedIdentity, vipSender))
        assertTrue(policy.isVipFriend(unmappedIdentity, vipSender))
        assertTrue(policy.isVipFriend(otherIdentity, vipSender))
        assertNotNull(policy.keywordMatcher(migratedIdentity))
        assertNotNull(policy.keywordMatcher(otherIdentity))
        assertTrue(policy.isGroupMuted(migratedIdentity, groupId, nowMs = 1_000L))
        assertTrue(policy.isGroupMutedForGrid(oldGridKey, groupId, nowMs = 1_000L))
        assertTrue(policy.isGroupMuted(otherIdentity, groupId, nowMs = 1_000L))
        assertEquals(1, vipLoadsOld)
        assertEquals(1, vipLoadsUnmapped)
        assertEquals(1, vipLoadsOther)
        assertEquals(1, keywordLoadsOld)
        assertEquals(1, keywordLoadsOther)
        assertEquals(1, groupRuleLoadsOld)
        assertEquals(1, groupRuleLoadsOther)

        // Mutate backing state and invalidate oldGridKey + unmappedIdentity.
        oldGridMuted = false
        oldVipSet = emptySet()
        oldKeywordWord = "raffle"
        activeGridForMigrated = "custom_new_grid"
        policy.invalidateGrid(
            gridScope = oldGridKey,
            accountIdentities = listOf(migratedIdentity, unmappedIdentity),
        )

        // Old grid group rules and targeted accounts must reload fresh values.
        assertFalse(policy.isGroupMutedForGrid(oldGridKey, groupId, nowMs = 1_000L))
        assertFalse(policy.isVipFriend(migratedIdentity, vipSender))
        assertFalse(policy.isVipFriend(unmappedIdentity, vipSender))
        val refreshedMatcher = policy.keywordMatcher(migratedIdentity)
        assertNotNull(refreshedMatcher)
        assertEquals(2, groupRuleLoadsOld)
        assertEquals(2, vipLoadsOld)
        assertEquals(2, vipLoadsUnmapped)
        assertEquals(2, keywordLoadsOld)

        // Unrelated grid and account caches must remain warm without reloading.
        assertTrue(policy.isVipFriend(otherIdentity, vipSender))
        assertNotNull(policy.keywordMatcher(otherIdentity))
        assertTrue(policy.isGroupMutedForGrid(otherGridKey, groupId, nowMs = 1_000L))
        assertEquals(1, vipLoadsOther)
        assertEquals(1, keywordLoadsOther)
        assertEquals(1, groupRuleLoadsOther)

        // Alias-safe invalidation (gridScope = null) evicts only the specified identity and keeps grid rules.
        policy.invalidateGrid(
            gridScope = null,
            accountIdentities = listOf(otherIdentity),
        )
        assertTrue(policy.isVipFriend(otherIdentity, vipSender))
        assertNotNull(policy.keywordMatcher(otherIdentity))
        assertTrue(policy.isGroupMutedForGrid(otherGridKey, groupId, nowMs = 1_000L))
        assertEquals(2, vipLoadsOther)
        assertEquals(2, keywordLoadsOther)
        assertEquals(1, groupRuleLoadsOther)
    }
}
