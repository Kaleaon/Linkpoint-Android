package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters

/**
 * Localized string templates for [BackgroundNotificationManager] so pure JVM formatters remain
 * deterministic while Android resolves all fallback names and templates via [LocalizedContextProvider].
 */
data class BackgroundNotificationStrings(
    val fallbackResident: String = "Resident",
    val fallbackScriptedObject: String = "Scripted Object",
    val fallbackNearby: String = "Nearby",
    val localChatTitle: String = "Local Chat",
    val fallbackGroup: String = "Group",
    val fallbackMember: String = "Member",
    val fallbackConference: String = "Conference",
    val inventoryOffersTitle: String = "Inventory Offers",
    val lindenSalesTitle: String = "L\$ Sales & Tips",
    val worldAlertsTitle: String = "World Alerts",
    val radarAlertsTitle: String = "Radar Presence",
    val groupNoticeSubject: (subject: String) -> String = { subject -> "[Notice] $subject" },
    val groupNoticeEmpty: String = "[Group Notice]",
    val offerLureFallback: String = "Offered a teleport",
    val offerLure: (fromName: String, text: String) -> String = { from, text -> "Teleport lure from $from: $text" },
    val offerTeleportRequestFallback: String = "Requested a teleport",
    val offerTeleportRequest: (fromName: String, text: String) -> String = { from, text -> "Teleport request from $from: $text" },
    val offerFriend: (fromName: String) -> String = { from -> "Friend request from $from" },
    val offerInventoryItemFallback: String = "Item",
    val offerInventoryAssetType: (assetType: Int) -> String = { assetType ->
        PendingOffer.assetTypeLabelFor(assetType)
    },
    val offerInventory: (assetType: String, fromName: String, text: String) -> String = { type, from, text -> "$type from $from: $text" },
    val offerGroupInvite: (groupName: String, fromName: String) -> String = { group, from -> "Group invite to $group from $from" },
    val offerConferenceInvite: (sessionName: String, fromName: String) -> String = { session, from -> "Conference invite to $session from $from" },
    val paymentReceived: (amount: String, counterparty: String) -> String = { amount, counterparty -> "$amount received from $counterparty" },
    val paymentReceivedWithDetail: (amount: String, counterparty: String, detail: String) -> String = { amount, counterparty, detail -> "$amount received from $counterparty — $detail" },
    val paymentPaid: (amount: String, counterparty: String) -> String = { amount, counterparty -> "$amount paid to $counterparty" },
    val paymentPaidWithDetail: (amount: String, counterparty: String, detail: String) -> String = { amount, counterparty, detail -> "$amount paid to $counterparty — $detail" },
    val paymentSystem: (amount: String) -> String = { amount -> "Payment update ($amount)" },
    val paymentSystemWithDetail: (amount: String, detail: String) -> String = { amount, detail -> "Payment update ($amount) — $detail" },
    val paymentSystemFallback: String = "Payment update",
    val dialogMessageFallback: String = "Script menu awaiting response",
    val permissionFallback: String = "Script permission",
    val permissionDebit: (objectName: String, perms: String) -> String = { obj, perms -> "L\$ Debit warning ($obj): $perms" },
    val permissionRequest: (objectName: String, perms: String) -> String = { obj, perms -> "Permission request ($obj): $perms" },
    val worldAlertFallback: String = "World alert",
    val companionReconnectExhausted: String = "Session disconnected after reconnect retries. Tap to reconnect.",
    val companionReconnectMfaRequired: String = "Sign-in paused: multi-factor authentication required.",
    val companionReconnectAuthRefused: String = "Sign-in paused: account credentials or grid terms need attention.",
    val companionDisconnectedKicked: String = "Session disconnected by simulator.",
    val redactedNotificationTitle: String = PrivacyShieldPolicy.DEFAULT_REDACTED_NOTIFICATION_TITLE,
    val redactedNotificationBody: String = PrivacyShieldPolicy.DEFAULT_REDACTED_NOTIFICATION_BODY,
    val redactedChatSender: String = PrivacyShieldPolicy.DEFAULT_REDACTED_CHAT_SENDER,
    val redactedChatBody: String = PrivacyShieldPolicy.DEFAULT_REDACTED_CHAT_BODY,
) {
    companion object {
        fun fromContext(context: Context): BackgroundNotificationStrings {
            val localized = LocalizedContextProvider.wrap(context)
            return BackgroundNotificationStrings(
                fallbackResident = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT)),
                fallbackScriptedObject = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_SCRIPTED_OBJECT)),
                fallbackNearby = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_NEARBY)),
                localChatTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_CHANNEL_LOCAL_CHAT_NAME)),
                fallbackGroup = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_GROUP)),
                fallbackMember = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_MEMBER)),
                fallbackConference = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE)),
                inventoryOffersTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_CHANNEL_INVENTORY_OFFERS_NAME)),
                lindenSalesTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_CHANNEL_LINDEN_SALES_NAME)),
                worldAlertsTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_CHANNEL_WORLD_ALERTS_NAME)),
                radarAlertsTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_CHANNEL_RADAR_ALERTS_NAME)),
                groupNoticeSubject = { subject ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_GROUP_NOTICE_SUBJECT), LocaleFormatters.isolateBidi(subject))
                },
                groupNoticeEmpty = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_GROUP_NOTICE_EMPTY)),
                offerLureFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_LURE_FALLBACK)),
                offerLure = { from, text ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_LURE),
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerTeleportRequestFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_TELEPORT_REQUEST_FALLBACK)),
                offerTeleportRequest = { from, text ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_TELEPORT_REQUEST),
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerFriend = { from ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_FRIEND), LocaleFormatters.isolateBidi(from))
                },
                offerInventoryItemFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_INVENTORY_ITEM_FALLBACK)),
                offerInventoryAssetType = { assetType ->
                    ViewerHostBridge.notecardAssetTypeLabel(localized, assetType)
                },
                offerInventory = { type, from, text ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_INVENTORY),
                        type,
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerGroupInvite = { group, from ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_GROUP_INVITE),
                        LocaleFormatters.isolateBidi(group),
                        LocaleFormatters.isolateBidi(from),
                    )
                },
                offerConferenceInvite = { session, from ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_CONFERENCE_INVITE),
                        LocaleFormatters.isolateBidi(session),
                        LocaleFormatters.isolateBidi(from),
                    )
                },
                paymentReceived = { amount, counterparty ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PAYMENT_RECEIVED),
                        amount,
                        LocaleFormatters.isolateBidi(counterparty),
                    )
                },
                paymentReceivedWithDetail = { amount, counterparty, detail ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PAYMENT_RECEIVED_DETAIL),
                        amount,
                        LocaleFormatters.isolateBidi(counterparty),
                        LocaleFormatters.isolateBidi(detail),
                    )
                },
                paymentPaid = { amount, counterparty ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PAYMENT_PAID),
                        amount,
                        LocaleFormatters.isolateBidi(counterparty),
                    )
                },
                paymentPaidWithDetail = { amount, counterparty, detail ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PAYMENT_PAID_DETAIL),
                        amount,
                        LocaleFormatters.isolateBidi(counterparty),
                        LocaleFormatters.isolateBidi(detail),
                    )
                },
                paymentSystem = { amount ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PAYMENT_SYSTEM),
                        amount,
                    )
                },
                paymentSystemWithDetail = { amount, detail ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PAYMENT_SYSTEM_DETAIL),
                        amount,
                        LocaleFormatters.isolateBidi(detail),
                    )
                },
                paymentSystemFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PAYMENT_SYSTEM_FALLBACK)),
                dialogMessageFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIALOG_MESSAGE_FALLBACK)),
                permissionFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PERMISSION_FALLBACK)),
                permissionDebit = { obj, perms ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PERMISSION_DEBIT), LocaleFormatters.isolateBidi(obj), perms)
                },
                permissionRequest = { obj, perms ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_PERMISSION_REQUEST), LocaleFormatters.isolateBidi(obj), perms)
                },
                worldAlertFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_WORLD_ALERT_FALLBACK)),
                companionReconnectExhausted = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_COMPANION_RECONNECT_EXHAUSTED)),
                companionReconnectMfaRequired = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_COMPANION_RECONNECT_MFA_REQUIRED)),
                companionReconnectAuthRefused = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_COMPANION_RECONNECT_AUTH_REFUSED)),
                companionDisconnectedKicked = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_COMPANION_DISCONNECTED_KICKED)),
                redactedNotificationTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_TITLE)),
                redactedNotificationBody = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_BODY)),
                redactedChatSender = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_CHAT_SENDER)),
                redactedChatBody = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_CHAT_BODY)),
            )
        }
    }
}

internal fun formatBackgroundOfferLine(
    offer: PendingOffer,
    strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
    canShowNames: Boolean = true,
    canShowLocation: Boolean = true,
): String {
    fun senderLabel(raw: String): String = if (canShowNames) {
        raw.ifBlank { strings.fallbackResident }
    } else {
        strings.fallbackResident
    }
    return when (offer) {
        is PendingOffer.Lure ->
            strings.offerLure(
                senderLabel(offer.fromName),
                PrivacyShieldPolicy.redactLureBody(
                    rawBody = offer.text,
                    hideLocation = !canShowLocation,
                    fallback = strings.offerLureFallback,
                ),
            )

        is PendingOffer.TeleportRequest ->
            strings.offerTeleportRequest(
                senderLabel(offer.fromName),
                PrivacyShieldPolicy.redactLureBody(
                    rawBody = offer.text,
                    hideLocation = !canShowLocation,
                    fallback = strings.offerTeleportRequestFallback,
                ),
            )

        is PendingOffer.Friend ->
            strings.offerFriend(senderLabel(offer.fromName))

        is PendingOffer.CallingCard ->
            strings.offerInventory(
                strings.offerInventoryAssetType(2),
                senderLabel(offer.fromName),
                strings.offerInventoryAssetType(2),
            )

        is PendingOffer.InventoryOffer ->
            strings.offerInventory(
                strings.offerInventoryAssetType(offer.assetType),
                if (offer.isTaskOffer) {
                    offer.fromName.ifBlank { strings.fallbackScriptedObject }
                } else {
                    senderLabel(offer.fromName)
                },
                offer.text.ifBlank { strings.offerInventoryItemFallback },
            )

        is PendingOffer.GroupInvitation ->
            strings.offerGroupInvite(
                offer.groupName.ifBlank { strings.fallbackGroup },
                senderLabel(offer.fromName),
            )

        is PendingOffer.ConferenceInvitation ->
            strings.offerConferenceInvite(
                PrivacyShieldPolicy.redactConferenceTitle(
                    rawTitle = offer.sessionName,
                    hideNames = !canShowNames,
                    fallback = strings.fallbackConference,
                ),
                senderLabel(offer.fromName),
            )
    }
}

internal fun formatBackgroundPaymentNoticeLine(
    notice: PaymentNotice,
    strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
    canShowNames: Boolean = true,
): String {
    val formattedAmount = "L$${notice.amount}"
    val counterparty = if (canShowNames) {
        notice.targetName.trim().takeIf { it.isNotEmpty() && it != "—" } ?: strings.fallbackResident
    } else {
        strings.fallbackResident
    }
    val detail = notice.description
        .trim()
        .ifBlank { notice.simulatorMessage.trim() }
        .replace('\n', ' ')
    return when (notice.direction) {
        PaymentDirection.INCOMING -> if (detail.isNotEmpty()) {
            strings.paymentReceivedWithDetail(formattedAmount, counterparty, detail)
        } else {
            strings.paymentReceived(formattedAmount, counterparty)
        }

        PaymentDirection.OUTGOING -> if (detail.isNotEmpty()) {
            strings.paymentPaidWithDetail(formattedAmount, counterparty, detail)
        } else {
            strings.paymentPaid(formattedAmount, counterparty)
        }

        PaymentDirection.SYSTEM -> if (notice.amount > 0) {
            if (detail.isNotEmpty()) {
                strings.paymentSystemWithDetail(formattedAmount, detail)
            } else {
                strings.paymentSystem(formattedAmount)
            }
        } else {
            detail.ifEmpty { strings.paymentSystemFallback }
        }
    }
}
