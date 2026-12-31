package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.autoResponseEnabled
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Anchored quick status popover triggered by [PresenceStatusChip] for one-tap Online/Away/Busy
 * switching, live Standalone Auto-Response toggling, and navigating to [PresenceSettingsDialog].
 */
@Composable
fun PresenceQuickStatusMenu(
    host: ViewerHost,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    var menuExpanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        PresenceStatusChip(
            host = host,
            onClick = { menuExpanded = true },
        )
        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            modifier = Modifier.testTag("presence_quick_status_menu"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(modifier = Modifier.selectableGroup()) {
                PresenceStatus.entries.forEach { st ->
                    val isSelected = presence.status == st
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                text = st.localizedLabel(),
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = st.icon(),
                                contentDescription = null,
                                tint = if (isSelected) contentCs.primary else contentCs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            host.setPresenceStatus(st)
                            menuExpanded = false
                        },
                        modifier = Modifier
                            .semantics {
                                role = Role.RadioButton
                                selected = isSelected
                            }
                            .testTag("presence_popover_status_${st.name.lowercase()}"),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("social_presence_standalone_auto_response_title", "Standalone Auto-Response"))) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Comms.Reply,
                        contentDescription = null,
                        tint = if (presence.autoResponseEnabled) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    ThemedSwitch(
                        checked = presence.autoResponseEnabled,
                        onCheckedChange = null,
                    )
                },
                onClick = {
                    host.setAutoResponseEnabled(!presence.autoResponseEnabled)
                },
                modifier = Modifier
                    .semantics {
                        role = Role.Switch
                        toggleableState = ToggleableState(presence.autoResponseEnabled)
                    }
                    .testTag("presence_popover_auto_response_toggle"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.social_presence_auto_response_settings)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Settings,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    menuExpanded = false
                    onOpenSettings()
                },
                modifier = Modifier
                    .semantics { role = Role.Button }
                    .testTag("presence_popover_open_settings"),
            )
        }
    }
}
