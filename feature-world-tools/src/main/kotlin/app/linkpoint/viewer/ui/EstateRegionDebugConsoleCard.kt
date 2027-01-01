package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun EstateRegionDebugConsoleCard(
    isConnected: Boolean,
    canManageEstate: Boolean,
    simConsoleCapability: app.linkpoint.core.model.RegionDebugConsoleCapability,
    onOpenConsole: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val unavailableReason: String? = when {
        !isConnected -> stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_disconnected)

        !canManageEstate -> stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_permissions)

        simConsoleCapability == app.linkpoint.core.model.RegionDebugConsoleCapability.NONE ->
            stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_capability)

        else -> null
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_debug_console_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
        ) {
            ThemedButton(
                onClick = onOpenConsole,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("estate_debug_open_console_btn"),
            ) {
                Icon(
                    imageVector = app.linkpoint.viewer.theme.LinkpointIcons.System.DebugConsole,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("region_debug_console_open_btn", "Region Debug Console")))
            }
            if (unavailableReason != null) {
                Text(
                    text = unavailableReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("estate_debug_console_unavailable_reason"),
                )
            }
        }
    }
}
