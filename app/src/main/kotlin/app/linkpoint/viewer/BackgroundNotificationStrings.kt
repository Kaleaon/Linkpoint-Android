package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.ui.NotecardReaderLogic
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
                fallbackResident = localized.getString(R.string.notif_fallback_resident),
                fallbackScriptedObject = localized.getString(R.string.notif_fallback_scripted_object),
                fallbackNearby = localized.getString(R.string.notif_fallback_nearby),
                localChatTitle = localized.getString(R.string.notif_channel_local_chat_name),
                fallbackGroup = localized.getString(R.string.notif_fallback_group),
                fallbackMember = localized.getString(R.string.notif_fallback_member),
                fallbackConference = localized.getString(R.string.notif_fallback_conference),
                inventoryOffersTitle = localized.getString(R.string.notif_channel_inventory_offers_name),
                worldAlertsTitle = localized.getString(R.string.notif_channel_world_alerts_name),
                radarAlertsTitle = localized.getString(R.string.notif_channel_radar_alerts_name),
                groupNoticeSubject = { subject ->
                    localized.getString(R.string.notif_group_notice_subject, LocaleFormatters.isolateBidi(subject))
                },
                groupNoticeEmpty = localized.getString(R.string.notif_group_notice_empty),
                offerLureFallback = localized.getString(R.string.notif_offer_lure_fallback),
                offerLure = { from, text ->
                    localized.getString(
                        R.string.notif_offer_lure,
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerTeleportRequestFallback = localized.getString(R.string.notif_offer_teleport_request_fallback),
                offerTeleportRequest = { from, text ->
                    localized.getString(
                        R.string.notif_offer_teleport_request,
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerFriend = { from ->
                    localized.getString(R.string.notif_offer_friend, LocaleFormatters.isolateBidi(from))
                },
                offerInventoryItemFallback = localized.getString(R.string.notif_offer_inventory_item_fallback),
                offerInventoryAssetType = { assetType ->
                    localized.getString(NotecardReaderLogic.typeLabelResForAssetType(assetType))
                },
                offerInventory = { type, from, text ->
                    localized.getString(
                        R.string.notif_offer_inventory,
                        type,
                        LocaleFormatters.isolateBidi(from),
                        LocaleFormatters.isolateBidi(text),
                    )
                },
                offerGroupInvite = { group, from ->
                    localized.getString(
                        R.string.notif_offer_group_invite,
                        LocaleFormatters.isolateBidi(group),
                        LocaleFormatters.isolateBidi(from),
                    )
                },
                offerConferenceInvite = { session, from ->
                    localized.getString(
                        R.string.notif_offer_conference_invite,
                        LocaleFormatters.isolateBidi(session),
                        LocaleFormatters.isolateBidi(from),
                    )
                },
                dialogMessageFallback = localized.getString(R.string.notif_dialog_message_fallback),
                permissionFallback = localized.getString(R.string.notif_permission_fallback),
                permissionDebit = { obj, perms ->
                    localized.getString(R.string.notif_permission_debit, LocaleFormatters.isolateBidi(obj), perms)
                },
                permissionRequest = { obj, perms ->
                    localized.getString(R.string.notif_permission_request, LocaleFormatters.isolateBidi(obj), perms)
                },
                worldAlertFallback = localized.getString(R.string.notif_world_alert_fallback),
                companionReconnectExhausted = localized.getString(R.string.notif_companion_reconnect_exhausted),
                companionReconnectMfaRequired = localized.getString(R.string.notif_companion_reconnect_mfa_required),
                companionReconnectAuthRefused = localized.getString(R.string.notif_companion_reconnect_auth_refused),
                companionDisconnectedKicked = localized.getString(R.string.notif_companion_disconnected_kicked),
                redactedNotificationTitle = localized.getString(R.string.privacy_shield_redacted_notification_title),
                redactedNotificationBody = localized.getString(R.string.privacy_shield_redacted_notification_body),
                redactedChatSender = localized.getString(R.string.privacy_shield_redacted_chat_sender),
                redactedChatBody = localized.getString(R.string.privacy_shield_redacted_chat_body),
            )
        }
    }
}
