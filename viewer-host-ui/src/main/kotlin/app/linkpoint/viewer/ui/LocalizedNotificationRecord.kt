package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.model.NotificationPayload
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationResolutionReason
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.host.ViewerResourceBridge

/**
 * Shared UI localization resolver for [NotificationRecord] typed [NotificationPayload] and
 * [NotificationResolutionReason] values.
 *
 * Uses exhaustive `when` expressions so future payload or resolution variants fail compilation
 * until localized, while falling back to the legacy English [NotificationRecord.title],
 * [NotificationRecord.subtitle], [NotificationRecord.body], and
 * [NotificationRecord.resolutionSummary] fields when typed metadata is absent.
 */
object LocalizedNotificationRecord {
    fun resolveTitle(
        context: Context,
        record: NotificationRecord,
        hideNames: Boolean = false,
        anonymousResidentLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
    ): String {
        val payload = record.payload ?: return record.title
        return when (payload) {
            is NotificationPayload.SimulatorAlert -> if (payload.senderIsObject) {
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_object_alert", "Object Alert")
            } else {
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_simulator_alert", "Simulator Alert")
            }

            is NotificationPayload.RegionRestart ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_simulator_alert", "Simulator Alert")

            is NotificationPayload.WebLink ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_web_link", "Web Link Request")

            is NotificationPayload.ScriptPermission -> when {
                payload.isDebitRequest ->
                    ViewerResourceBridge.getStringByName(context, "notif_payload_title_script_perm_debit", "L\$ Debit Permission Warning")

                payload.requiresCaution ->
                    ViewerResourceBridge.getStringByName(context, "notif_payload_title_script_perm_elevated", "Elevated Script Permission Warning")

                else ->
                    ViewerResourceBridge.getStringByName(context, "notif_payload_title_script_perm_standard", "Script Permission Request")
            }

            is NotificationPayload.ExperiencePermission ->
                payload.title.ifBlank { record.title }

            is NotificationPayload.ScriptDialog ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_script_dialog", "Script Dialog")

            is NotificationPayload.LureOffer ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_offer_lure", "Teleport Offer")

            is NotificationPayload.TeleportRequestOffer ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_offer_teleport_request", "Teleport Request")

            is NotificationPayload.FriendOffer ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_offer_friend", "Friendship Offer")

            is NotificationPayload.CallingCardOffer ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_offer_calling_card", "Calling Card Offer")

            is NotificationPayload.InventoryOffer -> if (payload.isTaskOffer) {
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_offer_object_inventory", "Object Inventory Offer")
            } else {
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_offer_inventory", "Inventory Offer")
            }

            is NotificationPayload.GroupInvitationOffer ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_offer_group_invitation", "Group Invitation")

            is NotificationPayload.ConferenceInvitationOffer ->
                ViewerResourceBridge.getStringByName(context, "notif_payload_title_offer_conference_invitation", "Conference Invitation")

            is NotificationPayload.MissedVoiceCall -> when {
                payload.isGroupCall && !payload.sessionName.isNullOrBlank() -> payload.sessionName!!

                !payload.callerName.isNullOrBlank() && payload.callerName != "—" -> {
                    if (hideNames) anonymousResidentLabel else payload.callerName!!
                }

                !payload.sessionName.isNullOrBlank() -> payload.sessionName!!

                else -> ViewerResourceBridge.getStringByName(context, "notif_payload_title_voice_call", "Voice Call")
            }

            is NotificationPayload.GroupNotice ->
                payload.subject?.takeIf { it.isNotBlank() }
                    ?: ViewerResourceBridge.getStringByName(context, "notif_payload_title_group_notice", "Group Notice")
        }
    }

    fun resolveSubtitle(
        context: Context,
        record: NotificationRecord,
        hideNames: Boolean = false,
        anonymousResidentLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
    ): String {
        val payload = record.payload ?: return record.subtitle
        val cleanAnon = anonymousResidentLabel.trim().ifEmpty { PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME }
        return when (payload) {
            is NotificationPayload.SimulatorAlert ->
                payload.senderName.orEmpty()

            is NotificationPayload.RegionRestart ->
                payload.senderName.orEmpty()

            is NotificationPayload.WebLink ->
                payload.objectName?.takeIf { it.isNotBlank() }
                    ?: ViewerResourceBridge.getStringByName(context, "notif_payload_fallback_scripted_object", "Scripted Object")

            is NotificationPayload.ScriptPermission -> {
                val objectLabel = payload.objectName?.takeIf { it.isNotBlank() }
                    ?: ViewerResourceBridge.getStringByName(context, "notif_payload_fallback_scripted_object", "Scripted Object")
                val ownerLabel = if (hideNames && !payload.ownerName.isNullOrBlank()) {
                    cleanAnon
                } else {
                    payload.ownerName?.takeIf { it.isNotBlank() }
                        ?: ViewerResourceBridge.getStringByName(context, "notif_payload_fallback_unknown", "Unknown")
                }
                ViewerResourceBridge.getStringByName(context, "notif_payload_subtitle_object_owner", "%1\$s · Owner: %2\$s", objectLabel, ownerLabel)
            }

            is NotificationPayload.ExperiencePermission -> {
                val ownerLabel = if (hideNames && !payload.ownerName.isNullOrBlank()) {
                    cleanAnon
                } else {
                    payload.ownerName?.takeIf { it.isNotBlank() } ?: "—"
                }
                val objName = payload.objectName?.takeIf { it.isNotBlank() && it != payload.title }
                if (objName != null) {
                    ViewerResourceBridge.getStringByName(context, "notif_payload_subtitle_owner_object", "Owner: %1\$s · %2\$s", ownerLabel, objName)
                } else {
                    ViewerResourceBridge.getStringByName(context, "notif_payload_subtitle_owner", "Owner: %1\$s", ownerLabel)
                }
            }

            is NotificationPayload.ScriptDialog -> {
                val objectLabel = payload.objectName?.takeIf { it.isNotBlank() }
                    ?: ViewerResourceBridge.getStringByName(context, "notif_payload_fallback_scripted_object", "Scripted Object")
                val owner = payload.ownerName?.takeIf { it.isNotBlank() }
                if (owner != null) {
                    val ownerLabel = if (hideNames) cleanAnon else owner
                    ViewerResourceBridge.getStringByName(context, "notif_payload_subtitle_object_by_owner", "%1\$s · by %2\$s", objectLabel, ownerLabel)
                } else {
                    objectLabel
                }
            }

            is NotificationPayload.LureOffer ->
                if (hideNames) cleanAnon else payload.fromName?.takeIf { it.isNotBlank() } ?: "—"

            is NotificationPayload.TeleportRequestOffer ->
                if (hideNames) cleanAnon else payload.fromName?.takeIf { it.isNotBlank() } ?: "—"

            is NotificationPayload.FriendOffer ->
                if (hideNames) cleanAnon else payload.fromName?.takeIf { it.isNotBlank() } ?: "—"

            is NotificationPayload.CallingCardOffer ->
                if (hideNames) cleanAnon else payload.fromName?.takeIf { it.isNotBlank() } ?: "—"

            is NotificationPayload.InventoryOffer ->
                if (hideNames && !payload.isTaskOffer) {
                    cleanAnon
                } else {
                    payload.fromName?.takeIf { it.isNotBlank() } ?: "—"
                }

            is NotificationPayload.GroupInvitationOffer ->
                payload.groupName?.takeIf { it.isNotBlank() } ?: "—"

            is NotificationPayload.ConferenceInvitationOffer ->
                payload.sessionName?.takeIf { it.isNotBlank() }
                    ?: ViewerResourceBridge.getStringByName(context, "notif_payload_fallback_conference", "Conference")

            is NotificationPayload.MissedVoiceCall -> if (payload.isGroupCall) {
                val caller = payload.callerName?.takeIf { it.isNotBlank() && it != "—" }
                if (caller != null) {
                    val callerLabel = if (hideNames) cleanAnon else caller
                    ViewerResourceBridge.getStringByName(
                        context,
                        "notif_payload_subtitle_missed_group_voice_call_caller",
                        "Missed group voice call · %1\$s",
                        callerLabel,
                    )
                } else {
                    ViewerResourceBridge.getStringByName(context, "notif_payload_subtitle_missed_group_voice_call", "Missed group voice call")
                }
            } else {
                ViewerResourceBridge.getStringByName(context, "notif_payload_subtitle_missed_voice_call", "Missed voice call")
            }

            is NotificationPayload.GroupNotice -> {
                val cleanGroup = payload.groupName?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
                val rawSender = payload.senderName?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
                val cleanSender = rawSender?.let { if (hideNames) cleanAnon else it }
                when {
                    cleanGroup != null && cleanSender != null ->
                        ViewerResourceBridge.getStringByName(
                            context,
                            "notif_payload_subtitle_group_notice_group_from",
                            "%1\$s · From %2\$s",
                            cleanGroup,
                            cleanSender,
                        )

                    cleanGroup != null -> cleanGroup

                    cleanSender != null ->
                        ViewerResourceBridge.getStringByName(context, "notif_payload_subtitle_group_notice_from", "From %1\$s", cleanSender)

                    else -> ""
                }
            }
        }
    }

    fun resolveBody(
        context: Context,
        record: NotificationRecord,
        hideNames: Boolean = false,
        anonymousResidentLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
    ): String {
        val payload = record.payload ?: return record.body
        val cleanAnon = anonymousResidentLabel.trim().ifEmpty { PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME }
        return when (payload) {
            is NotificationPayload.SimulatorAlert -> payload.message

            is NotificationPayload.RegionRestart -> {
                val serverMessage = payload.serverMessage?.takeIf { it.isNotBlank() }
                if (serverMessage != null) {
                    serverMessage
                } else {
                    val regionName = payload.regionName?.takeIf { it.isNotBlank() }
                    val countdown = payload.countdownText?.takeIf { it.isNotBlank() }
                    when {
                        regionName != null && countdown != null ->
                            ViewerResourceBridge.getStringByName(
                                context,
                                "notif_payload_body_region_restart_named_countdown",
                                "%1\$s will restart in %2\$s.",
                                regionName,
                                countdown,
                            )

                        regionName != null ->
                            ViewerResourceBridge.getStringByName(context, "notif_payload_body_region_restart_named", "%1\$s is restarting.", regionName)

                        countdown != null ->
                            ViewerResourceBridge.getStringByName(
                                context,
                                "notif_payload_body_region_restart_countdown",
                                "This region will restart in %1\$s.",
                                countdown,
                            )

                        else ->
                            ViewerResourceBridge.getStringByName(context, "notif_payload_body_region_restart_generic", "This region is restarting.")
                    }
                }
            }

            is NotificationPayload.WebLink -> payload.message

            is NotificationPayload.ScriptPermission -> {
                val permsLabel = payload.permissionLabels.joinToString(", ")
                when {
                    payload.isDebitRequest ->
                        ViewerResourceBridge.getStringByName(
                            context,
                            "notif_payload_body_script_perm_debit",
                            "Granting Debit L\$ lets this script take L\$ from your account. Deny unless you trust the owner.",
                        )

                    payload.requiresCaution ->
                        ViewerResourceBridge.getStringByName(
                            context,
                            "notif_payload_body_script_perm_elevated",
                            "This script requests elevated permissions (%1\$s). Deny unless you trust the owner.",
                            permsLabel,
                        )

                    else ->
                        ViewerResourceBridge.getStringByName(context, "notif_payload_body_script_perm_requests", "Requests: %1\$s", permsLabel)
                }
            }

            is NotificationPayload.ExperiencePermission ->
                payload.description?.takeIf { it.isNotBlank() }
                    ?: ViewerResourceBridge.getStringByName(
                        context,
                        "notif_payload_body_experience_perm_default",
                        "This Experience is requesting permission to animate, attach temporary objects, control your camera, and teleport you.",
                    )

            is NotificationPayload.ScriptDialog ->
                payload.message?.takeIf { it.isNotBlank() }
                    ?: ViewerResourceBridge.getStringByName(context, "notif_payload_body_script_dialog_default", "Script menu awaiting response")

            is NotificationPayload.LureOffer ->
                payload.message?.takeIf { it.isNotBlank() } ?: run {
                    val sender = if (hideNames) cleanAnon else payload.fromName.orEmpty()
                    ViewerResourceBridge.getStringByName(context, "notif_payload_body_offer_lure_default", "%1\$s offered you a teleport.", sender)
                }

            is NotificationPayload.TeleportRequestOffer ->
                payload.message?.takeIf { it.isNotBlank() } ?: run {
                    val sender = if (hideNames) cleanAnon else payload.fromName.orEmpty()
                    ViewerResourceBridge.getStringByName(
                        context,
                        "notif_payload_body_offer_teleport_request_default",
                        "%1\$s requested a teleport.",
                        sender,
                    )
                }

            is NotificationPayload.FriendOffer ->
                payload.message?.takeIf { it.isNotBlank() } ?: run {
                    val sender = if (hideNames) cleanAnon else payload.fromName.orEmpty()
                    ViewerResourceBridge.getStringByName(context, "notif_payload_body_offer_friend_default", "%1\$s wants to be friends.", sender)
                }

            is NotificationPayload.CallingCardOffer ->
                payload.message?.takeIf { it.isNotBlank() } ?: run {
                    val sender = if (hideNames) cleanAnon else payload.fromName.orEmpty()
                    ViewerResourceBridge.getStringByName(
                        context,
                        "notif_payload_body_offer_calling_card_default",
                        "%1\$s is offering you their calling card.",
                        sender,
                    )
                }

            is NotificationPayload.InventoryOffer -> {
                val assetTypeLabel = resolveAssetTypeLabel(context, payload.assetType)
                val itemLabel = payload.itemName?.takeIf { it.isNotBlank() }
                    ?: ViewerResourceBridge.getStringByName(context, "notecard_asset_type_item", "Item")
                "$assetTypeLabel: $itemLabel"
            }

            is NotificationPayload.GroupInvitationOffer -> {
                val inviter = if (hideNames) {
                    cleanAnon
                } else {
                    payload.inviterName?.takeIf { it.isNotBlank() } ?: "—"
                }
                if (payload.membershipFee > 0) {
                    ViewerResourceBridge.getStringByName(
                        context,
                        "notif_payload_body_offer_invited_by_fee",
                        "Invited by %1\$s · Fee: L\$%2\$d",
                        inviter,
                        payload.membershipFee,
                    )
                } else {
                    ViewerResourceBridge.getStringByName(context, "notif_payload_body_offer_invited_by", "Invited by %1\$s", inviter)
                }
            }

            is NotificationPayload.ConferenceInvitationOffer -> {
                val inviter = if (hideNames) {
                    cleanAnon
                } else {
                    payload.inviterName?.takeIf { it.isNotBlank() } ?: "—"
                }
                val message = payload.message?.takeIf { it.isNotBlank() }
                if (message != null) {
                    ViewerResourceBridge.getStringByName(
                        context,
                        "notif_payload_body_offer_invited_by_message",
                        "Invited by %1\$s: %2\$s",
                        inviter,
                        message,
                    )
                } else {
                    ViewerResourceBridge.getStringByName(context, "notif_payload_body_offer_invited_by", "Invited by %1\$s", inviter)
                }
            }

            is NotificationPayload.MissedVoiceCall -> if (payload.isGroupCall) {
                ViewerResourceBridge.getStringByName(context, "notif_payload_body_missed_group_voice_call", "Group voice call was not answered.")
            } else {
                val callerLabel = resolveTitle(
                    context = context,
                    record = record,
                    hideNames = hideNames,
                    anonymousResidentLabel = cleanAnon,
                )
                ViewerResourceBridge.getStringByName(
                    context,
                    "notif_payload_body_missed_voice_call_from",
                    "Voice call from %1\$s was not answered.",
                    callerLabel,
                )
            }

            is NotificationPayload.GroupNotice -> payload.body
        }
    }

    fun resolveResolutionSummary(
        context: Context,
        record: NotificationRecord,
    ): String? {
        val reason = record.resolutionReason ?: return record.resolutionSummary
        return when (reason) {
            NotificationResolutionReason.Dismissed ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_dismissed", "Dismissed")

            NotificationResolutionReason.Opened ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_opened", "Opened")

            NotificationResolutionReason.RestartCancelled ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_restart_cancelled", "Restart canceled")

            NotificationResolutionReason.RestartSuperseded ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_restart_superseded", "Superseded by new region restart")

            NotificationResolutionReason.LeftRestartingRegion ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_left_restarting_region", "Left restarting region")

            NotificationResolutionReason.SessionDisconnected ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_session_disconnected", "Session disconnected")

            NotificationResolutionReason.ExpiredPreviousSession ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_expired_previous_session", "Expired (previous session)")

            NotificationResolutionReason.ExpiredLoggedOut ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_expired_logged_out", "Expired (logged out)")

            NotificationResolutionReason.ExpiredLeftRegion ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_expired_left_region", "Expired (left region)")

            NotificationResolutionReason.ExpiredSupersededDialog ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_expired_superseded_dialog", "Expired (replaced by newer dialog)")

            is NotificationResolutionReason.DialogSelected ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_dialog_selected", "Selected: %1\$s", reason.label)

            NotificationResolutionReason.DialogReplied ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_dialog_replied", "Replied")

            NotificationResolutionReason.Granted ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_granted", "Granted")

            NotificationResolutionReason.Denied ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_denied", "Denied")

            NotificationResolutionReason.Ignored ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_ignored", "Ignored")

            NotificationResolutionReason.Allowed ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_allowed", "Allowed")

            NotificationResolutionReason.Blocked ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_blocked", "Blocked")

            NotificationResolutionReason.Forgot ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_forgot", "Forgot")

            NotificationResolutionReason.Accepted ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_accepted", "Accepted")

            NotificationResolutionReason.Declined ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_declined", "Declined")

            NotificationResolutionReason.Joined ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_joined", "Joined")

            NotificationResolutionReason.SavedToInventory ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_saved_to_inventory", "Saved to Inventory")

            NotificationResolutionReason.Closed ->
                ViewerResourceBridge.getStringByName(context, "notif_resolution_closed", "Closed")
        }
    }

    private fun resolveAssetTypeLabel(context: Context, assetType: Int): String = when (assetType) {
        0 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_texture", "Texture")
        1 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_sound", "Sound")
        2 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_calling_card", "Calling Card")
        3 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_landmark", "Landmark")
        5 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_clothing", "Clothing")
        6 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_object", "Object")
        7 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_notecard", "Notecard")
        8 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_folder", "Folder")
        10, 11 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_script", "Script")
        13 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_body_part", "Body Part")
        20 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_animation", "Animation")
        21 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_gesture", "Gesture")
        49 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_mesh", "Mesh")
        56 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_settings", "Settings")
        57 -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_material", "Material")
        else -> ViewerResourceBridge.getStringByName(context, "notecard_asset_type_item", "Item")
    }
}

@Composable
fun localizedNotificationTitle(
    record: NotificationRecord,
    hideNames: Boolean = false,
    anonymousResidentLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
): String {
    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    return remember(context, activeLocaleTags, record, hideNames, anonymousResidentLabel) {
        LocalizedNotificationRecord.resolveTitle(
            context = context,
            record = record,
            hideNames = hideNames,
            anonymousResidentLabel = anonymousResidentLabel,
        )
    }
}

@Composable
fun localizedNotificationSubtitle(
    record: NotificationRecord,
    hideNames: Boolean = false,
    anonymousResidentLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
): String {
    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    return remember(context, activeLocaleTags, record, hideNames, anonymousResidentLabel) {
        LocalizedNotificationRecord.resolveSubtitle(
            context = context,
            record = record,
            hideNames = hideNames,
            anonymousResidentLabel = anonymousResidentLabel,
        )
    }
}

@Composable
fun localizedNotificationBody(
    record: NotificationRecord,
    hideNames: Boolean = false,
    anonymousResidentLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
): String {
    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    return remember(context, activeLocaleTags, record, hideNames, anonymousResidentLabel) {
        LocalizedNotificationRecord.resolveBody(
            context = context,
            record = record,
            hideNames = hideNames,
            anonymousResidentLabel = anonymousResidentLabel,
        )
    }
}

@Composable
fun localizedNotificationResolutionSummary(record: NotificationRecord): String? {
    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    return remember(context, activeLocaleTags, record.resolutionReason, record.resolutionSummary) {
        LocalizedNotificationRecord.resolveResolutionSummary(context = context, record = record)
    }
}
