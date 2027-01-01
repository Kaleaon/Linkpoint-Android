package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationBatteryThreshold
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun BatteryThresholdEditor(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit,
    tagPrefix: String,
    presets: List<Int> = AutomationBatteryThreshold.PRESET_PERCENTS,
) {
    val cs = MaterialTheme.colorScheme
    val clamped = value.coerceIn(
        AutomationBatteryThreshold.MIN_PERCENT,
        AutomationBatteryThreshold.MAX_PERCENT,
    )
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        AdaptiveContentActionRow(
            content = {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
            },
            actions = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    ThemedIconButton(
                        onClick = {
                            onValueChange((clamped - 5).coerceAtLeast(AutomationBatteryThreshold.MIN_PERCENT))
                        },
                        enabled = clamped > AutomationBatteryThreshold.MIN_PERCENT,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${tagPrefix}_minus"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Decrease,
                            contentDescription = stringResource(UiComponentsR.string.automation_battery_decrease_cd),
                        )
                    }
                    Text(
                        text = stringResource(UiComponentsR.string.automation_battery_percent_value, clamped),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        modifier = Modifier.testTag("${tagPrefix}_value"),
                    )
                    ThemedIconButton(
                        onClick = {
                            onValueChange((clamped + 5).coerceAtMost(AutomationBatteryThreshold.MAX_PERCENT))
                        },
                        enabled = clamped < AutomationBatteryThreshold.MAX_PERCENT,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${tagPrefix}_plus"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Add,
                            contentDescription = stringResource(UiComponentsR.string.automation_battery_increase_cd),
                        )
                    }
                }
            },
        )
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (preset in presets) {
                ThemedChip(
                    selected = clamped == preset,
                    onClick = { onValueChange(preset) },
                    label = {
                        Text(stringResource(UiComponentsR.string.automation_battery_percent_value, preset))
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_preset_$preset"),
                )
            }
        }
    }
}
