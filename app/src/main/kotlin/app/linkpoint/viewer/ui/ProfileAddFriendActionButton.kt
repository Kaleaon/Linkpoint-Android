package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import java.util.UUID

@Composable
internal fun ProfileAddFriendActionButton(
    host: ViewerHost,
    id: UUID,
    isConnected: Boolean,
    isFriendOfferSent: Boolean,
    resolvedTitle: String,
    setStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    ThemedButton(
        enabled = isConnected && !isFriendOfferSent,
        onClick = {
            val res = runCatching { host.session.sendFriendRequest(id) }
            if (res.isSuccess) {
                setStatus(context.getString(R.string.social_profile_status_sent_friend_request, resolvedTitle), false)
            } else {
                setStatus(
                    res.exceptionOrNull()?.message ?: context.getString(R.string.social_profile_error_send_friend_request),
                    true,
                )
            }
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_add_friend_btn"),
        variant = ThemedButtonVariant.OUTLINED,
    ) {
        Icon(
            if (isFriendOfferSent) Icons.Filled.Schedule else Icons.Filled.PersonAdd,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            stringResource(
                if (isFriendOfferSent) {
                    R.string.commerce_grid_search_badge_offered
                } else {
                    R.string.social_profile_extras_add_friend
                },
            ),
        )
    }
}
