package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.data.PersistedGroupSilence
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionBackgroundNotificationRulesTest {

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

        manager.onCompanionInventoryOffer(scopeAria, "Aria.Trader", mutedOffer, timestampMs = nowMs)
        manager.onCompanionPaymentNotice(scopeAria, "Aria.Trader", mutedPayment)
        manager.onCompanionGroupNotice(scopeAria, "Aria.Trader", mutedGroupNotice)
        assertTrue(poster.postEvents.isEmpty())

        (companionSession.mutedIds as MutableStateFlow<Set<UUID>>).value = emptySet()
        manager.onCompanionInventoryOffer(scopeAria, "Aria.Trader", mutedOffer, timestampMs = nowMs + 1_000L)
        manager.onCompanionPaymentNotice(scopeAria, "Aria.Trader", mutedPayment)
        assertTrue(poster.postEvents.isEmpty())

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
    fun companionGroupNoticeKeywordAlertsRespectPerAccountDndAndMutePolicy() = runTest(UnconfinedTestDispatcher()) {
        val poster = RecordingPoster()
        val notifyGroupChat = MutableStateFlow(false)
        val primarySession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val companionSession = ViewerSession(
            http = UrlConnectionHttp(),
            scope = backgroundScope,
        )
        val scopeAria = "secondlife|aria.trader"
        val activeGroupId = UUID.randomUUID()
        val mutedByRuleGroupId = UUID.randomUUID()
        val mutedByIdGroupId = UUID.randomUUID()
        var nowMs = 1_700_000_000_000L

        // Primary DND must not block companion alerts; companion mutedIds must block mutedByIdGroupId.
        primarySession.setDoNotDisturb(true)
        (companionSession.mutedIds as MutableStateFlow<Set<UUID>>).value = setOf(mutedByIdGroupId)

        val matcher = KeywordAlertMatcher.compile(
            KeywordAlertConfig(
                enabled = true,
                rawKeywords = "restart",
                rawNegativeKeywords = "ignore",
                watchGroupChat = true,
            ),
        )
        val policy = CompanionAlertFilterPolicy(
            sessionProvider = { scope -> if (scope == scopeAria) companionSession else null },
            vipFriendIdsLoader = { emptySet() },
            gridScopeForAccount = { "osgrid" },
            primaryGridScopeProvider = { "agni" },
            primaryIsGroupMuted = { _, _ -> false },
            groupMuteRulesLoader = { gridScope, _ ->
                if (gridScope == "osgrid") {
                    mapOf(mutedByRuleGroupId to PersistedGroupSilence.Indefinite)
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
            notifyGroupChat = notifyGroupChat,
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            alertCooldownMs = 30_000L,
            keywordMatcherProvider = { matcher },
            companionFilterPolicy = policy,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        // Per-account group mute rule suppresses keyword-matching notice.
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = mutedByRuleGroupId,
                groupName = "Silenced Group",
                senderName = "Mod",
                subject = "Region restart",
                body = "Restarting in 5m.",
                timestampMs = nowMs,
            ),
        )
        // Per-account mutedIds suppresses keyword-matching notice.
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = mutedByIdGroupId,
                groupName = "Muted Id Group",
                senderName = "Mod",
                subject = "Region restart",
                body = "Restarting in 5m.",
                timestampMs = nowMs,
            ),
        )
        // Negative keyword suppresses notice.
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod",
                subject = "Region restart ignore",
                body = "Test drill.",
                timestampMs = nowMs,
            ),
        )
        // Companion DND suppresses keyword-matching notice.
        companionSession.setDoNotDisturb(true)
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod",
                subject = "Region restart",
                body = "Save work.",
                timestampMs = nowMs,
            ),
        )
        assertTrue(poster.postEvents.isEmpty())

        // Clearing companion DND allows keyword-matched notice even with notifyGroupChat off and primary DND on.
        companionSession.setDoNotDisturb(false)
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod",
                subject = "Region restart",
                body = "Save work now.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(1, poster.postEvents.size)
        val (snapshot, onlyAlertOnce) = poster.postEvents[0]
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, snapshot.baseChannel)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, snapshot.deliveryChannel)
        assertEquals(NotificationDestination.ALT_MONITOR, snapshot.deepLink.destination)
        assertFalse(snapshot.allowReply)
        assertFalse(onlyAlertOnce)

        // Second keyword notice within cooldown window still bypasses cooldown.
        nowMs += 5_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod",
                subject = "Second restart warning",
                body = "1 minute left.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(2, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, poster.postEvents[1].first.baseChannel)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, poster.postEvents[1].first.deliveryChannel)
        assertFalse(poster.postEvents[1].second)

        // Routine notice still drops when notifyGroupChat is false, then posts on GROUP_CHAT with cooldown when enabled.
        nowMs += 5_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod",
                subject = "General info",
                body = "Dropped while toggle off.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(2, poster.postEvents.size)

        notifyGroupChat.value = true
        nowMs += 5_000L
        manager.onCompanionGroupNotice(
            accountScope = scopeAria,
            companionResidentName = "Aria.Trader",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = activeGroupId,
                groupName = "Builders Guild",
                senderName = "Mod",
                subject = "General info",
                body = "Delivered while toggle on.",
                timestampMs = nowMs,
            ),
        )
        assertEquals(3, poster.postEvents.size)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, poster.postEvents[2].first.baseChannel)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, poster.postEvents[2].first.deliveryChannel)
        assertTrue(poster.postEvents[2].second)
    }
}
