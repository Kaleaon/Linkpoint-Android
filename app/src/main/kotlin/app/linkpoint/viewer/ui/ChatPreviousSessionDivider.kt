package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider

@Composable
internal fun PreviousSessionDivider(
    onOpenFullLog: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp)
            .testTag("chat_previous_session_divider"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedHorizontalDivider(
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.chat_previous_session_divider),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        ThemedHorizontalDivider(
            modifier = Modifier.weight(1f),
        )
        if (onOpenFullLog != null) {
            ThemedButton(
                onClick = onOpenFullLog,
                variant = ThemedButtonVariant.TEXT,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                modifier = Modifier.testTag("chat_history_full_log_button"),
            ) {
                Text(
                    text = stringResource(R.string.chat_previous_session_full_log),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                )
            }
        }
    }
}
