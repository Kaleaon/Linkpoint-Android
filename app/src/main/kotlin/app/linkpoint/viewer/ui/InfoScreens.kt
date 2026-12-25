package app.linkpoint.viewer.ui

import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.PendingOffer

internal fun offerBlockMuteType(offer: PendingOffer): MuteType = when {
    offer is PendingOffer.InventoryOffer && offer.isTaskOffer ->
        if (offer.fromGroup) MuteType.GROUP else MuteType.AGENT

    offer is PendingOffer.GroupInvitation -> MuteType.GROUP

    else -> MuteType.AGENT
}
