package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider

@Composable
fun PreviousSessionDivider(
    onOpenFullLog: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = density.compactSpacing, bottom = density.microSpacing)
            .testTag("chat_previous_session_divider"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedHorizontalDivider(
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(ViewerResourceBridge.stringResByName("chat_previous_session_divider", "Previous session")),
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
                contentPadding = density.textButtonContentPadding,
                modifier = Modifier.testTag("chat_history_full_log_button"),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("chat_previous_session_full_log", "Full log")),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                )
            }
        }
    }
}
