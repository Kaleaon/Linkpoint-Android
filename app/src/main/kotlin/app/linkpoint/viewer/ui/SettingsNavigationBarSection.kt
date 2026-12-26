package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSwitchRow

/**
 * Opt-in compact bottom-bar slot customization allowing residents to pin [NavDestination.GROUPS]
 * by swapping a swappable compact slot while keeping default compact bars at 6 items.
 */
@Composable
internal fun SettingsCompactGroupsPinSection(
    host: ViewerHost,
) {
    val compactGroupsSlotKey by host.compactGroupsSlot.collectAsStateWithLifecycle()
    val replacedSlot = NavDestination.fromRouteName(compactGroupsSlotKey)
        ?.takeIf { it in NavDestination.COMPACT_SWAPPABLE_SLOTS }
    val pinned = replacedSlot != null
    val cs = MaterialTheme.colorScheme

    ThemedSwitchRow(
        title = stringResource(R.string.settings_compact_groups_pin_title),
        summary = if (replacedSlot != null) {
            stringResource(
                R.string.settings_compact_groups_pin_summary_on,
                stringResource(replacedSlot.labelRes),
            )
        } else {
            stringResource(R.string.settings_compact_groups_pin_summary_off)
        },
        checked = pinned,
        onCheckedChange = { enabled ->
            host.setCompactGroupsSlot(
                if (enabled) NavDestination.DEFAULT_GROUPS_SWAP_SLOT.name else "",
            )
        },
        modifier = Modifier.testTag("settings_compact_groups_pin_toggle"),
    )
    if (pinned) {
        Text(
            text = stringResource(R.string.settings_compact_groups_slot_label),
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurface,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            for (slot in NavDestination.COMPACT_SWAPPABLE_SLOTS) {
                ThemedChip(
                    selected = replacedSlot == slot,
                    onClick = { host.setCompactGroupsSlot(slot.name) },
                    label = {
                        Text(
                            stringResource(
                                R.string.settings_compact_groups_slot_replace,
                                stringResource(slot.labelRes),
                            ),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_compact_groups_slot_${slot.testTagKey}"),
                )
            }
        }
    }
}
