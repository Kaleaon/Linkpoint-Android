package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedStatusCard
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus

/**
 * Compact, localized inline notice shown inside simulator-mutating panels while the viewer is
 * reconnecting and simulator actions are temporarily paused.
 */
@Composable
internal fun SimulatorReconnectingBanner(
    modifier: Modifier = Modifier,
    testTag: String = "simulator_reconnecting_banner",
) {
    ThemedStatusCard(
        tone = StatusBadgeTone.WARNING,
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.small,
        blendFraction = 0.14f,
        modifier = modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag(testTag),
    ) { colors ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = Icons.Filled.SyncProblem,
                contentDescription = null,
                tint = colors.iconTint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.shell_reconnecting_simulator_notice),
                style = MaterialTheme.typography.bodySmall,
                color = colors.primaryTextColor,
            )
        }
    }
}
