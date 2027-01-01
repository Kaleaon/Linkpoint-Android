package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.PrivacyShieldPolicy

fun shouldAnonymizeOfferSender(
    offer: PendingOffer,
    hideNames: Boolean,
): Boolean = hideNames && !(offer is PendingOffer.InventoryOffer && offer.isTaskOffer)

fun resolveOfferDisplaySender(
    offer: PendingOffer,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): String = if (shouldAnonymizeOfferSender(offer, hideNames)) {
    anonymousResidentLabel
} else {
    offer.fromName.ifBlank { "—" }
}

fun resolveGroupNoticeDisplaySender(
    rawSender: String?,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): String = if (hideNames) {
    anonymousResidentLabel
} else {
    rawSender?.trim()?.takeIf { it.isNotEmpty() } ?: "—"
}

fun resolveNotificationCardSubtitle(
    item: NotificationRecord,
    hideNames: Boolean,
    anonymousResidentLabel: String,
    context: Context? = null,
): String {
    val localizedItem = if (context != null && item.payload != null) {
        item.copy(
            subtitle = LocalizedNotificationRecord.resolveSubtitle(
                context = context,
                record = item,
                hideNames = hideNames,
                anonymousResidentLabel = anonymousResidentLabel,
            ),
        )
    } else {
        item
    }
    return PrivacyShieldPolicy.redactNotificationSubtitle(
        item = localizedItem,
        hideNames = hideNames,
        anonymousResidentLabel = anonymousResidentLabel,
    )
}

fun resolveNotificationCardBody(
    item: NotificationRecord,
    hideNames: Boolean,
    hideLocation: Boolean,
    anonymousResidentLabel: String,
    lureFallback: String = PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY,
    teleportRequestFallback: String = PrivacyShieldPolicy.DEFAULT_REDACTED_TELEPORT_REQUEST_BODY,
    hiddenLocationLabel: String = PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION,
    context: Context? = null,
): String {
    val localizedItem = if (context != null && item.payload != null) {
        item.copy(
            body = LocalizedNotificationRecord.resolveBody(
                context = context,
                record = item,
                hideNames = hideNames,
                anonymousResidentLabel = anonymousResidentLabel,
            ),
        )
    } else {
        item
    }
    return PrivacyShieldPolicy.redactNotificationBody(
        item = localizedItem,
        hideNames = hideNames,
        hideLocation = hideLocation,
        anonymousResidentLabel = anonymousResidentLabel,
        lureFallback = lureFallback,
        teleportRequestFallback = teleportRequestFallback,
        hiddenLocationLabel = hiddenLocationLabel,
    )
}
