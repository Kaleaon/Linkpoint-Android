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
        val cancelledIds = ArrayList<Int>()
        var latestSummary: UnreadSummarySnapshot? = null

        override fun ensureChannelsRegistered() = Unit

        override fun postConversation(
            snapshot: UnreadConversationSnapshot,
            onlyAlertOnce: Boolean,
            silent: Boolean,
        ) {
            postedConversations[snapshot.notificationId] = snapshot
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
