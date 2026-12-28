package app.linkpoint.viewer.ui

import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PendingOffer
import java.util.UUID

internal fun isTeleportRequestBlockedByRlva(
    rlvaEnabled: Boolean,
    offer: PendingOffer,
    canAcceptTeleportRequest: (UUID) -> Boolean,
): Boolean = rlvaEnabled &&
    offer is PendingOffer.TeleportRequest &&
    !MuteListCodec.isLinden(offer.fromName) &&
    !canAcceptTeleportRequest(offer.fromId)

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

internal fun shouldAnonymizeNotificationOfferSubtitle(
    item: NotificationRecord,
    hideNames: Boolean,
): Boolean = hideNames &&
    item.kind == NotificationKind.OFFER &&
    !item.senderIsObject &&
    when (item.offerSubtype) {
        NotificationOfferSubtype.INVENTORY,
        NotificationOfferSubtype.LURE,
        NotificationOfferSubtype.TELEPORT_REQUEST,
        NotificationOfferSubtype.FRIEND,
        -> true

        NotificationOfferSubtype.GROUP_INVITATION,
        NotificationOfferSubtype.CONFERENCE_INVITATION,
        null,
        -> false
    }

internal fun resolveNotificationCardSubtitle(
    item: NotificationRecord,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): String {
    if (item.subtitle.isBlank()) return ""
    return if (shouldAnonymizeNotificationOfferSubtitle(item, hideNames)) {
        anonymousResidentLabel
    } else {
        item.subtitle
    }
}
