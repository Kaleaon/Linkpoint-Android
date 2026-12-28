package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.notifications.DirectReplyTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class PrimaryPaymentBackgroundNotificationTest {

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
    fun startObservesPaymentNoticesSeedsInitialEmissionAndPostsNewReceivedAndConfirmed() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val initialReceived = PaymentNotice(
            id = 10L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Existing.Payer",
            isResident = true,
            amount = 100,
            description = "Old payment",
            timestampMs = nowMs - 10_000L,
        )
        val initialConfirmed = PaymentNotice(
            id = 11L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Old.Vendor",
            isResident = false,
            amount = 50,
            description = "Old purchase",
            timestampMs = nowMs - 5_000L,
        )
        val paymentNotices = MutableStateFlow(listOf(initialReceived, initialConfirmed))
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(false),
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            paymentNoticesFlow = paymentNotices,
        )

        manager.start()
        assertEquals(0, poster.postEvents.size)

        val newReceived = PaymentNotice(
            id = 12L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Marcus.Vane",
            isResident = true,
            amount = 1500,
            description = "Wing Pack",
            timestampMs = nowMs,
        )
        paymentNotices.value = listOf(newReceived, initialReceived, initialConfirmed)

        assertEquals(1, poster.postEvents.size)
        val receivedSnapshot = poster.postEvents[0].first
        assertEquals(NotificationIdAllocator.KEY_LINDEN_SALES, receivedSnapshot.conversationKey)
        assertEquals(NotificationIdAllocator.LINDEN_SALES_NOTIFICATION_ID, receivedSnapshot.notificationId)
        assertEquals(BackgroundNotificationChannel.LINDEN_SALES, receivedSnapshot.baseChannel)
        assertEquals(BackgroundNotificationChannel.LINDEN_SALES, receivedSnapshot.deliveryChannel)
        assertEquals(NotificationDestination.TRANSACTIONS, receivedSnapshot.deepLink.destination)
        assertTrue(receivedSnapshot.allowReply)
        assertEquals(newReceived.targetId, receivedSnapshot.replyPeerId)
        assertEquals("L\$ Sales & Tips", receivedSnapshot.title)
        assertEquals("L\$1500 received from Marcus.Vane — Wing Pack", receivedSnapshot.latestLine)
        assertNotNull(poster.latestSummary)

        val pendingSent = PaymentNotice(
            id = 13L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.SENT,
            targetId = UUID.randomUUID(),
            targetName = "Vendor.Bot",
            isResident = true,
            amount = 250,
            description = "Jacket",
            timestampMs = nowMs + 1_000L,
        )
        val failedPayment = PaymentNotice(
            id = 14L,
            direction = PaymentDirection.SYSTEM,
            status = PaymentStatus.FAILED,
            targetId = null,
            targetName = "—",
            isResident = true,
            amount = 250,
            simulatorMessage = "Insufficient funds",
            timestampMs = nowMs + 2_000L,
        )
        paymentNotices.value = listOf(failedPayment, pendingSent, newReceived, initialReceived, initialConfirmed)
        assertEquals(1, poster.postEvents.size)

        val confirmedSameId = pendingSent.copy(
            status = PaymentStatus.CONFIRMED,
            timestampMs = nowMs + 3_000L,
        )
        paymentNotices.value = listOf(failedPayment, confirmedSameId, newReceived, initialReceived, initialConfirmed)
        assertEquals(2, poster.postEvents.size)
        val confirmedSnapshot = poster.postEvents[1].first
        assertEquals(NotificationIdAllocator.KEY_INVENTORY_OFFERS, confirmedSnapshot.conversationKey)
        assertEquals(BackgroundNotificationChannel.INVENTORY_OFFERS, confirmedSnapshot.baseChannel)
        assertEquals(NotificationDestination.WORLD_ALERTS, confirmedSnapshot.deepLink.destination)
        assertFalse(confirmedSnapshot.allowReply)
        assertEquals("L\$250 paid to Vendor.Bot — Jacket", confirmedSnapshot.latestLine)

        // Duplicate emission must not re-post.
        paymentNotices.value = listOf(confirmedSameId, newReceived, initialReceived, initialConfirmed)
        assertEquals(2, poster.postEvents.size)
    }

    @Test
    fun sentNoticePresentAtStartupPostsOnceWhenUpdatedInPlaceToConfirmed() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val pendingAtStartup = PaymentNotice(
            id = 20L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.SENT,
            targetId = UUID.randomUUID(),
            targetName = "Shop.Terminal",
            isResident = false,
            amount = 400,
            description = "Mesh Hair",
            timestampMs = nowMs,
        )
        val paymentNotices = MutableStateFlow(listOf(pendingAtStartup))
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(false),
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            paymentNoticesFlow = paymentNotices,
        )

        manager.start()
        assertEquals(0, poster.postEvents.size)

        paymentNotices.value = listOf(pendingAtStartup.copy(status = PaymentStatus.CONFIRMED))
        assertEquals(1, poster.postEvents.size)
        assertEquals("L\$400 paid to Shop.Terminal — Mesh Hair", poster.postEvents[0].first.latestLine)

        paymentNotices.value = listOf(pendingAtStartup.copy(status = PaymentStatus.CONFIRMED))
        assertEquals(1, poster.postEvents.size)
    }

    @Test
    fun emptyEmissionAndPrimaryCleanupResetPrimaryDeduplicationWithoutAffectingCompanion() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val paymentNotices = MutableStateFlow<List<PaymentNotice>>(emptyList())
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(false),
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            paymentNoticesFlow = paymentNotices,
        )

        manager.start()
        val primaryNotice = PaymentNotice(
            id = 30L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Buyer.Primary",
            isResident = true,
            amount = 300,
            description = "Tip",
            timestampMs = nowMs,
        )
        val companionNotice = PaymentNotice(
            id = 30L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Buyer.Companion",
            isResident = true,
            amount = 500,
            description = "Alt Sale",
            timestampMs = nowMs,
        )
        paymentNotices.value = listOf(primaryNotice)
        manager.onCompanionPaymentNotice(
            accountScope = "secondlife|aria.trader",
            companionResidentName = "Aria.Trader",
            notice = companionNotice,
        )
        assertEquals(2, poster.postEvents.size)
        assertFalse(BackgroundNotificationManager.paymentNoticeAlertKey(primaryNotice).startsWith(BackgroundNotificationManager.COMPANION_KEY_PREFIX))

        // Primary logout/cleanup clears primary keys and primary card, while preserving companion state.
        manager.cancelPrimaryBackgroundNotifications()
        paymentNotices.value = emptyList()

        assertTrue(NotificationIdAllocator.LINDEN_SALES_NOTIFICATION_ID in poster.cancelledIds)
        assertEquals(1, poster.postedConversations.size)
        assertEquals("[Aria.Trader] L\$ Sales & Tips", poster.postedConversations.values.single().title)

        // Companion notice with the same ID remains deduplicated.
        manager.onCompanionPaymentNotice(
            accountScope = "secondlife|aria.trader",
            companionResidentName = "Aria.Trader",
            notice = companionNotice,
        )
        assertEquals(2, poster.postEvents.size)

        // Primary notice with reused ID posts again after empty emission and primary cleanup.
        paymentNotices.value = listOf(primaryNotice)
        assertEquals(3, poster.postEvents.size)
        assertEquals("L\$300 received from Buyer.Primary — Tip", poster.postEvents[2].first.latestLine)
    }

    @Test
    fun respectsForegroundAndInventoryOffersToggle() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val appInForeground = MutableStateFlow(true)
        val notifyInventoryOffers = MutableStateFlow(true)
        val notifyLindenSales = MutableStateFlow(true)
        val notifyWorldAlerts = MutableStateFlow(true)
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = appInForeground,
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = notifyInventoryOffers,
            notifyWorldAlerts = notifyWorldAlerts,
            notifyLindenSales = notifyLindenSales,
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 40L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Alice.One",
                isResident = true,
                amount = 100,
                timestampMs = nowMs,
            ),
        )
        assertEquals(0, poster.postEvents.size)

        appInForeground.value = false
        notifyLindenSales.value = false
        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 41L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Bob.Two",
                isResident = true,
                amount = 200,
                timestampMs = nowMs + 1_000L,
            ),
        )
        assertEquals(0, poster.postEvents.size)

        // Enabling L$ sales while inventory offers are off still posts RECEIVED sales.
        notifyLindenSales.value = true
        notifyInventoryOffers.value = false
        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 42L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Cara.Three",
                isResident = true,
                amount = 300,
                timestampMs = nowMs + 2_000L,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        assertEquals("L\$300 received from Cara.Three", poster.postEvents[0].first.latestLine)

        // CONFIRMED outgoing payments remain gated by notifyInventoryOffers.
        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 43L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = UUID.randomUUID(),
                targetName = "Shop.Four",
                isResident = false,
                amount = 50,
                timestampMs = nowMs + 3_000L,
            ),
        )
        assertEquals(1, poster.postEvents.size)
    }

    @Test
    fun respectsDoNotDisturbForReceivedOnlyAndAllowsConfirmed() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
        val session = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        session.setDoNotDisturb(true)
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(false),
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 50L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "MutedByDnd.Resident",
                isResident = true,
                amount = 750,
                timestampMs = nowMs,
            ),
        )
        assertEquals(0, poster.postEvents.size)

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 51L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = UUID.randomUUID(),
                targetName = "Vendor.Confirmed",
                isResident = false,
                amount = 125,
                description = "Boots",
                timestampMs = nowMs + 1_000L,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        assertEquals("L\$125 paid to Vendor.Confirmed — Boots", poster.postEvents[0].first.latestLine)
    }

    @Test
    fun respectsMutedIdsForIncomingReceivedNotices() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
        val mutedSenderId = UUID.randomUUID()
        val allowedSenderId = UUID.randomUUID()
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
            notifyWorldAlerts = MutableStateFlow(false),
            poster = poster,
            clock = { nowMs },
            mutedIdsProvider = { setOf(mutedSenderId) },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 60L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = mutedSenderId,
                targetName = "Spam.Payer",
                isResident = true,
                amount = 100,
                description = "Spam",
                timestampMs = nowMs,
            ),
        )
        assertEquals(0, poster.postEvents.size)

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 62L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = mutedSenderId,
                targetName = "Spam.Payer",
                isResident = true,
                amount = 1,
                description = "Small spam",
                timestampMs = nowMs + 500L,
            ),
        )
        assertEquals(0, poster.postEvents.size)

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 61L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = allowedSenderId,
                targetName = "Friend.Payer",
                isResident = true,
                amount = 200,
                description = "Rent split",
                timestampMs = nowMs + 1_000L,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        assertEquals("L\$200 received from Friend.Payer — Rent split", poster.postEvents[0].first.latestLine)
    }

    @Test
    fun respectsRlvaCanShowNamesAndPrivacyShieldRedaction() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
        var canShowNames = false
        var privacyShieldActive = false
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
            notifyWorldAlerts = MutableStateFlow(false),
            poster = poster,
            clock = { nowMs },
            canShowNames = { canShowNames },
            isPrivacyShieldActive = { privacyShieldActive },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 70L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Secret.Resident",
                isResident = true,
                amount = 500,
                description = "Gift",
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        assertEquals("L\$ Sales & Tips", poster.postEvents[0].first.title)
        assertEquals("L\$500 received from Resident — Gift", poster.postEvents[0].first.latestLine)
        assertFalse(poster.postEvents[0].first.allowReply)
        assertNull(poster.postEvents[0].first.replyPeerId)

        canShowNames = true
        privacyShieldActive = true
        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 71L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Visible.Resident",
                isResident = true,
                amount = 900,
                description = "Private Transfer",
                timestampMs = nowMs + 1_000L,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        val strings = BackgroundNotificationStrings()
        assertEquals(strings.redactedNotificationTitle, poster.postEvents[1].first.title)
        assertEquals(strings.redactedNotificationBody, poster.postEvents[1].first.latestLine)
        assertFalse(poster.postEvents[1].first.allowReply)
        assertNull(poster.postEvents[1].first.replyPeerId)
    }

    @Test
    fun directOnIncomingPaymentNoticeDeduplicatesByStatusAndId() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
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
            notifyWorldAlerts = MutableStateFlow(false),
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val baseNotice = PaymentNotice(
            id = 99L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.SENT,
            targetId = UUID.randomUUID(),
            targetName = "Vendor.Terminal",
            isResident = false,
            amount = 75,
            timestampMs = nowMs,
        )
        manager.onIncomingPaymentNotice(baseNotice)
        assertEquals(0, poster.postEvents.size)

        val confirmed = baseNotice.copy(status = PaymentStatus.CONFIRMED)
        manager.onIncomingPaymentNotice(confirmed)
        assertEquals(1, poster.postEvents.size)

        manager.onIncomingPaymentNotice(confirmed)
        assertEquals(1, poster.postEvents.size)

        val receivedSameId = baseNotice.copy(
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
        )
        manager.onIncomingPaymentNotice(receivedSameId)
        assertEquals(2, poster.postEvents.size)
    }

    @Test
    fun postsSmallAmountReceivedAndConfirmedPaymentsBelowDefaultSoundThreshold() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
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
            notifyWorldAlerts = MutableStateFlow(false),
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 110L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Tip.Resident",
                isResident = true,
                amount = 1,
                description = "Tip jar",
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        assertEquals("L\$1 received from Tip.Resident — Tip jar", poster.postEvents[0].first.latestLine)

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 111L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = UUID.randomUUID(),
                targetName = "Demo.Vendor",
                isResident = false,
                amount = 1,
                description = "Demo pack",
                timestampMs = nowMs + 1_000L,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        assertEquals("L\$1 paid to Demo.Vendor — Demo pack", poster.postEvents[1].first.latestLine)

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 112L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Small.Buyer",
                isResident = true,
                amount = 9,
                description = "Sticker",
                timestampMs = nowMs + 2_000L,
            ),
        )
        assertEquals(3, poster.postEvents.size)
        assertEquals("L\$9 received from Small.Buyer — Sticker", poster.postEvents[2].first.latestLine)

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 113L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.SENT,
                targetId = UUID.randomUUID(),
                targetName = "Pending.Vendor",
                isResident = false,
                amount = 1,
                timestampMs = nowMs + 3_000L,
            ),
        )
        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 114L,
                direction = PaymentDirection.SYSTEM,
                status = PaymentStatus.FAILED,
                targetId = null,
                targetName = "—",
                isResident = true,
                amount = 1,
                simulatorMessage = "Insufficient funds",
                timestampMs = nowMs + 4_000L,
            ),
        )
        assertEquals(3, poster.postEvents.size)
    }

    @Test
    fun lindenSalesMinThresholdFiltersSmallReceivedSalesWithoutBlockingConfirmedPayments() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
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
            notifyWorldAlerts = MutableStateFlow(false),
            notifyLindenSales = MutableStateFlow(true),
            lindenSalesMinThresholdProvider = { 100 },
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 200L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Small.Tip",
                isResident = true,
                amount = 99,
                timestampMs = nowMs,
            ),
        )
        assertEquals(0, poster.postEvents.size)

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 201L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Big.Buyer",
                isResident = true,
                amount = 100,
                description = "Outfit",
                timestampMs = nowMs + 1_000L,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.LINDEN_SALES, poster.postEvents[0].first.baseChannel)

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 202L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = UUID.randomUUID(),
                targetName = "Small.Vendor",
                isResident = false,
                amount = 10,
                timestampMs = nowMs + 2_000L,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.INVENTORY_OFFERS, poster.postEvents[1].first.baseChannel)
    }

    @Test
    fun lindenSalesInlineReplyGatedByResidentImPolicyAndClearsStaleReplyPeer() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val nowMs = 1_700_000_000_000L
        var allowIm = true
        val residentId = UUID.randomUUID()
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
            notifyWorldAlerts = MutableStateFlow(false),
            notifyLindenSales = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            canSendIm = { allowIm },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 300L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = residentId,
                targetName = "Resident.Buyer",
                isResident = true,
                amount = 500,
                timestampMs = nowMs,
            ),
        )
        val firstSnapshot = poster.postEvents[0].first
        assertTrue(firstSnapshot.allowReply)
        assertEquals(residentId, firstSnapshot.replyPeerId)
        val firstTarget = AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(firstSnapshot)
        assertTrue(firstTarget is DirectReplyTarget.PrivateIm)
        assertEquals(residentId, (firstTarget as DirectReplyTarget.PrivateIm).peerId)

        // Subsequent non-resident payout must disable reply AND clear stale replyPeerId.
        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 301L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Vendor.Object",
                isResident = false,
                amount = 250,
                timestampMs = nowMs + 1_000L,
            ),
        )
        val secondSnapshot = poster.postEvents[1].first
        assertFalse(secondSnapshot.allowReply)
        assertNull(secondSnapshot.replyPeerId)
        assertNull(AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(secondSnapshot))

        // Resident payer when canSendIm is false must not allow reply.
        allowIm = false
        manager.onIncomingPaymentNotice(
            PaymentNotice(
                id = 302L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Restricted.Buyer",
                isResident = true,
                amount = 300,
                timestampMs = nowMs + 2_000L,
            ),
        )
        val thirdSnapshot = poster.postEvents[2].first
        assertFalse(thirdSnapshot.allowReply)
        assertNull(thirdSnapshot.replyPeerId)
    }

    @Test
    fun applyNotificationDeepLinkRoutesTransactionsDestination() {
        var openedTransactions = false
        applyNotificationDeepLink(
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.TRANSACTIONS,
                displayName = "L\$ Sales & Tips",
            ),
            knownName = { null },
            knownGroupName = { null },
            openPrivateIm = { _, _ -> },
            openGroupChat = { _, _, _ -> },
            openLocalChat = {},
            openChatTab = {},
            openWorldAlerts = {},
            openTransactions = { openedTransactions = true },
        )
        assertTrue(openedTransactions)
    }
}
