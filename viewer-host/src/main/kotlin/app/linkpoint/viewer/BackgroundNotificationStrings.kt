package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.host.R as ViewerHostR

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
                fallbackResident = localized.getString(ViewerHostR.string.notif_fallback_resident),
                fallbackScriptedObject = localized.getString(ViewerHostR.string.notif_fallback_scripted_object),
                fallbackNearby = localized.getString(ViewerHostR.string.notif_fallback_nearby),
                localChatTitle = localized.getString(ViewerHostR.string.notif_channel_local_chat_name),
                fallbackGroup = localized.getString(ViewerHostR.string.notif_fallback_group),
                fallbackMember = localized.getString(ViewerHostR.string.notif_fallback_member),
                fallbackConference = localized.getString(ViewerHostR.string.notif_fallback_conference),
                inventoryOffersTitle = localized.getString(ViewerHostR.string.notif_channel_inventory_offers_name),
                lindenSalesTitle = localized.getString(ViewerHostR.string.notif_channel_linden_sales_name),
                worldAlertsTitle = localized.getString(ViewerHostR.string.notif_channel_world_alerts_name),
                radarAlertsTitle = localized.getString(ViewerHostR.string.notif_channel_radar_alerts_name),
                groupNoticeSubject = { subject ->
                    localized.getString(ViewerHostR.string.notif_group_notice_subject, LocaleFormatters.isolateBidi(subject))
                },
                groupNoticeEmpty = localized.getString(ViewerHostR.string.notif_group_notice_empty),
                offerLureFallback = localized.getString(ViewerHostR.string.notif_offer_lure_fallback),
                offerLure = { from, text ->
                    localized.getString(
                        ViewerHostR.string.notif_offer_lure,
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerTeleportRequestFallback = localized.getString(ViewerHostR.string.notif_offer_teleport_request_fallback),
                offerTeleportRequest = { from, text ->
                    localized.getString(
                        ViewerHostR.string.notif_offer_teleport_request,
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerFriend = { from ->
                    localized.getString(ViewerHostR.string.notif_offer_friend, LocaleFormatters.isolateBidi(from))
                },
                offerInventoryItemFallback = localized.getString(ViewerHostR.string.notif_offer_inventory_item_fallback),
                offerInventoryAssetType = { assetType ->
                    ViewerHostBridge.notecardAssetTypeLabel(localized, assetType)
                },
                offerInventory = { type, from, text ->
                    localized.getString(
                        ViewerHostR.string.notif_offer_inventory,
                        type,
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerGroupInvite = { group, from ->
                    localized.getString(
                        ViewerHostR.string.notif_offer_group_invite,
                        LocaleFormatters.isolateBidi(group),
                        LocaleFormatters.isolateBidi(from),
                    )
                },
                offerConferenceInvite = { session, from ->
                    localized.getString(
                        ViewerHostR.string.notif_offer_conference_invite,
                        LocaleFormatters.isolateBidi(session),
                        LocaleFormatters.isolateBidi(from),
                    )
                },
                paymentReceived = { amount, counterparty ->
                    localized.getString(
                        ViewerHostR.string.notif_payment_received,
                        amount,
                        LocaleFormatters.isolateBidi(counterparty),
                    )
                },
                paymentReceivedWithDetail = { amount, counterparty, detail ->
                    localized.getString(
                        ViewerHostR.string.notif_payment_received_detail,
                        amount,
                        LocaleFormatters.isolateBidi(counterparty),
                        LocaleFormatters.isolateBidi(detail),
                    )
                },
                paymentPaid = { amount, counterparty ->
                    localized.getString(
                        ViewerHostR.string.notif_payment_paid,
                        amount,
                        LocaleFormatters.isolateBidi(counterparty),
                    )
                },
                paymentPaidWithDetail = { amount, counterparty, detail ->
                    localized.getString(
                        ViewerHostR.string.notif_payment_paid_detail,
                        amount,
                        LocaleFormatters.isolateBidi(counterparty),
                        LocaleFormatters.isolateBidi(detail),
                    )
                },
                paymentSystem = { amount ->
                    localized.getString(
                        ViewerHostR.string.notif_payment_system,
                        amount,
                    )
                },
                paymentSystemWithDetail = { amount, detail ->
                    localized.getString(
                        ViewerHostR.string.notif_payment_system_detail,
                        amount,
                        LocaleFormatters.isolateBidi(detail),
                    )
                },
                paymentSystemFallback = localized.getString(ViewerHostR.string.notif_payment_system_fallback),
                dialogMessageFallback = localized.getString(ViewerHostR.string.notif_dialog_message_fallback),
                permissionFallback = localized.getString(ViewerHostR.string.notif_permission_fallback),
                permissionDebit = { obj, perms ->
                    localized.getString(ViewerHostR.string.notif_permission_debit, LocaleFormatters.isolateBidi(obj), perms)
                },
                permissionRequest = { obj, perms ->
                    localized.getString(ViewerHostR.string.notif_permission_request, LocaleFormatters.isolateBidi(obj), perms)
                },
                worldAlertFallback = localized.getString(ViewerHostR.string.notif_world_alert_fallback),
                companionReconnectExhausted = localized.getString(ViewerHostR.string.notif_companion_reconnect_exhausted),
                companionReconnectMfaRequired = localized.getString(ViewerHostR.string.notif_companion_reconnect_mfa_required),
                companionReconnectAuthRefused = localized.getString(ViewerHostR.string.notif_companion_reconnect_auth_refused),
                companionDisconnectedKicked = localized.getString(ViewerHostR.string.notif_companion_disconnected_kicked),
                redactedNotificationTitle = localized.getString(ViewerHostR.string.privacy_shield_redacted_notification_title),
                redactedNotificationBody = localized.getString(ViewerHostR.string.privacy_shield_redacted_notification_body),
                redactedChatSender = localized.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender),
                redactedChatBody = localized.getString(ViewerHostR.string.privacy_shield_redacted_chat_body),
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
