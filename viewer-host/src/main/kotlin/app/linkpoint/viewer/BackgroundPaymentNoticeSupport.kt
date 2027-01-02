package app.linkpoint.viewer

import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

internal fun primaryPaymentNoticeAlertKey(notice: PaymentNotice): String = "payment:${notice.status.name.lowercase(Locale.ROOT)}:${notice.id}"

internal fun launchPaymentNoticeObserver(
    scope: CoroutineScope,
    paymentNoticesFlow: StateFlow<List<PaymentNotice>>,
    onIncomingPaymentNotice: (PaymentNotice) -> Unit,
) {
    val _ = scope.launch {
        val seenReceivedIds = HashSet<Long>()
        val seenConfirmedIds = HashSet<Long>()
        var firstEmission = true
        paymentNoticesFlow.collect { notices ->
            if (firstEmission) {
                firstEmission = false
                for (notice in notices) {
                    when (notice.status) {
                        PaymentStatus.RECEIVED -> {
                            val _ = seenReceivedIds.add(notice.id)
                        }

                        PaymentStatus.CONFIRMED -> {
                            val _ = seenConfirmedIds.add(notice.id)
                        }

                        PaymentStatus.SENT,
                        PaymentStatus.FAILED,
                        -> Unit
                    }
                }
                return@collect
            }
            if (notices.isEmpty()) {
                seenReceivedIds.clear()
                seenConfirmedIds.clear()
                return@collect
            }
            for (notice in notices) {
                val isNew = when (notice.status) {
                    PaymentStatus.RECEIVED -> seenReceivedIds.add(notice.id)

                    PaymentStatus.CONFIRMED -> seenConfirmedIds.add(notice.id)

                    PaymentStatus.SENT,
                    PaymentStatus.FAILED,
                    -> false
                }
                if (isNew) {
                    onIncomingPaymentNotice(notice)
                }
            }
        }
    }
}

internal fun BackgroundNotificationManager.appendPrimaryPaymentNotice(
    notice: PaymentNotice,
): UnreadConversationSnapshot? {
    val threshold = if (notice.status == PaymentStatus.RECEIVED) {
        lindenSalesMinThresholdProvider().coerceAtLeast(0)
    } else {
        0
    }
    val classification = AlertEventClassifier.classifyPaymentNotice(
        notice = notice,
        moneyChangeThreshold = threshold,
    ) ?: return null
    val isLindenSale = classification.backgroundChannel == AlertBackgroundChannel.LINDEN_SALES
    val alertKey = primaryPaymentNoticeAlertKey(notice)
    val newlySeen = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.add(alertKey) }
    if (!newlySeen) return null
    val channelEnabled = if (isLindenSale) notifyLindenSales.value else notifyInventoryOffers.value
    if (appInForeground.value || !channelEnabled) return null
    if (classification.respectDoNotDisturb && session.doNotDisturb.value) return null
    val senderId = classification.senderId
    if (senderId != null && senderId in mutedIdsProvider()) return null
    val strings = stringsProvider()
    val privacyShieldActive = isPrivacyShieldActive()
    val showNames = canShowNames()
    val title = when {
        privacyShieldActive -> strings.redactedNotificationTitle
        isLindenSale -> strings.lindenSalesTitle
        else -> strings.inventoryOffersTitle
    }
    val summaryLine = if (privacyShieldActive) {
        strings.redactedNotificationBody
    } else {
        BackgroundNotificationManager.formatPaymentNoticeLine(
            notice = notice,
            strings = strings,
            canShowNames = showNames,
        )
    }
    val replyPeerId = if (
        isLindenSale &&
        notice.isResident &&
        notice.targetId != null &&
        !privacyShieldActive &&
        showNames &&
        canSendIm(notice.targetId)
    ) {
        notice.targetId
    } else {
        null
    }
    val payerDisplayName = if (isLindenSale && !privacyShieldActive && showNames) {
        notice.targetName.trim().takeIf { it.isNotEmpty() && it != "—" }
    } else {
        null
    }
    val snapshot = store.appendMessage(
        conversationKey = if (isLindenSale) {
            NotificationIdAllocator.KEY_LINDEN_SALES
        } else {
            NotificationIdAllocator.KEY_INVENTORY_OFFERS
        },
        baseChannel = classification.backgroundChannel.toNotificationChannel(),
        title = title,
        lineText = summaryLine,
        timestampMs = notice.timestampMs.takeIf { it > 0L } ?: clock(),
        deepLink = NotificationDeepLink(
            destination = if (isLindenSale) {
                NotificationDestination.TRANSACTIONS
            } else {
                NotificationDestination.WORLD_ALERTS
            },
            displayName = if (isLindenSale) {
                payerDisplayName
            } else if (privacyShieldActive) {
                null
            } else {
                title
            },
        ),
        entryKey = alertKey,
        replyPeerId = replyPeerId,
        overwriteReplyTarget = isLindenSale,
        accountScope = activeAccountScopeProvider(),
    ) ?: return null
    return snapshot.copy(allowReply = replyPeerId != null)
}
