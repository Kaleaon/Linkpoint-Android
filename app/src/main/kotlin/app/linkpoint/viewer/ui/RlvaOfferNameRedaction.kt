package app.linkpoint.viewer.ui

import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.PrivacyShieldPolicy

internal fun shouldAnonymizeOfferSender(
    offer: PendingOffer,
    hideNames: Boolean,
): Boolean = hideNames && !(offer is PendingOffer.InventoryOffer && offer.isTaskOffer)

internal fun resolveOfferDisplaySender(
    offer: PendingOffer,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): String = if (shouldAnonymizeOfferSender(offer, hideNames)) {
    anonymousResidentLabel
} else {
    offer.fromName.ifBlank { "—" }
}

internal fun resolveNotificationCardTitle(
    item: NotificationRecord,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): String = PrivacyShieldPolicy.redactNotificationTitle(
    item = item,
    hideNames = hideNames,
    anonymousResidentLabel = anonymousResidentLabel,
)

internal fun resolveNotificationCardSubtitle(
    item: NotificationRecord,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): String = PrivacyShieldPolicy.redactNotificationSubtitle(
    item = item,
    hideNames = hideNames,
    anonymousResidentLabel = anonymousResidentLabel,
)

internal fun resolveNotificationCardBody(
    item: NotificationRecord,
    hideNames: Boolean,
    hideLocation: Boolean,
    anonymousResidentLabel: String,
    lureFallback: String = PrivacyShieldPolicy.DEFAULT_REDACTED_LURE_BODY,
    teleportRequestFallback: String = PrivacyShieldPolicy.DEFAULT_REDACTED_TELEPORT_REQUEST_BODY,
): String = PrivacyShieldPolicy.redactNotificationBody(
    item = item,
    hideNames = hideNames,
    hideLocation = hideLocation,
    anonymousResidentLabel = anonymousResidentLabel,
    lureFallback = lureFallback,
    teleportRequestFallback = teleportRequestFallback,
)
