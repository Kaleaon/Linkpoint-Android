package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

/** Full tabbed resident profile dialog (About, Picks, Classifieds, Notes, IM, Pay L$). */
@Composable
fun ProfileDialog(host: ViewerHost, id: UUID, name: String, onDismiss: () -> Unit) {
    val canContactOther = host.session.selfId != id
    ProfileExtrasDialog(
        host = host,
        id = id,
        name = name,
        loadingLabel = stringResource(R.string.loading_profile),
        onSendIm = if (canContactOther) {
            {
                onDismiss()
                host.imTarget.value = id to name.ifBlank { "—" }
            }
        } else {
            null
        },
        onPayResident = if (canContactOther) {
            {
                onDismiss()
                host.openPaymentModal(PaymentTarget.Resident(id, name.ifBlank { "—" }))
            }
        } else {
            null
        },
        onDismiss = onDismiss,
    )
}

internal fun offerBlockMuteType(offer: PendingOffer): MuteType = when {
    offer is PendingOffer.InventoryOffer && offer.isTaskOffer ->
        if (offer.fromGroup) MuteType.GROUP else MuteType.AGENT

    offer is PendingOffer.GroupInvitation -> MuteType.GROUP

    else -> MuteType.AGENT
}
