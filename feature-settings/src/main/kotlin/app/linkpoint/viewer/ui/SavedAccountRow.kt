package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerStringResource

@Composable
fun SavedAccountRow(
    profile: SavedAccountProfile,
    gridLabel: String,
    isActive: Boolean,
    isMonitored: Boolean,
    monitorDisabled: Boolean,
    hasSavedPassword: Boolean,
    cardShape: androidx.compose.ui.graphics.Shape,
    onMonitor: () -> Unit,
    onSwitch: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = cardShape,
        containerColor = when {
            isActive -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
            isMonitored -> cs.themedSubtleContainerTint(ContainerTone.SECONDARY)
            else -> null
        },
        border = LocalLinkpointLook.current.borderStroke(
            color = when {
                isActive -> cs.primary
                isMonitored -> cs.secondary
                else -> cs.outlineVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.listSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.residentName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = if (isActive) {
                                viewerStringResource("social_accounts_grid_active", "%1\$s · Active", gridLabel)
                            } else {
                                gridLabel
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isActive) cs.primary else cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (hasSavedPassword) {
                            Icon(
                                imageVector = LinkpointIcons.System.AuthKey,
                                contentDescription = viewerStringResource("social_accounts_saved_password_cd", "Saved password"),
                                tint = cs.primary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
                ThemedIconButton(
                    onClick = onRemove,
                    modifier =
                    Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("alt_remove_${profile.gridKey}_${profile.residentName}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Trash,
                        contentDescription = viewerStringResource("social_accounts_remove_resident_cd", "Remove %1\$s", profile.residentName),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }
            if (!isActive) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    ThemedEntityActionButton(
                        actionLabel = stringResource(
                            if (isMonitored) {
                                ViewerResourceBridge.stringResByName("social_presence_and_logs_monitoring", "Monitoring")
                            } else {
                                ViewerResourceBridge.stringResByName("social_presence_and_logs_monitor", "Monitor")
                            },
                        ),
                        entityName = profile.residentName,
                        style = if (isMonitored) EntityActionButtonStyle.TONAL else EntityActionButtonStyle.OUTLINED,
                        icon = LinkpointIcons.Action.VisibilityOn,
                        enabled = !monitorDisabled,
                        onClick = onMonitor,
                        modifier = Modifier.testTag("alt_monitor_${profile.gridKey}_${profile.residentName}"),
                    )
                    ThemedEntityActionButton(
                        actionLabel = viewerStringResource("social_presence_and_logs_switch", "Switch"),
                        entityName = profile.residentName,
                        style = EntityActionButtonStyle.TONAL,
                        icon = LinkpointIcons.Avatar.SwitchAccount,
                        onClick = onSwitch,
                        modifier = Modifier.testTag("alt_switch_${profile.gridKey}_${profile.residentName}"),
                    )
                }
            }
        }
    }
}
