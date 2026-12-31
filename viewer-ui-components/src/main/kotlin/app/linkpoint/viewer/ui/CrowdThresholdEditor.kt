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
import app.linkpoint.core.mcp.AutomationCrowdThreshold
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun CrowdThresholdEditor(
    label: String,
    value: Int,
    presets: List<Int>,
    onValueChange: (Int) -> Unit,
    tagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                ThemedIconButton(
                    onClick = {
                        onValueChange((value - 1).coerceAtLeast(AutomationCrowdThreshold.MIN_THRESHOLD))
                    },
                    enabled = value > AutomationCrowdThreshold.MIN_THRESHOLD,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("${tagPrefix}_minus"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Decrease,
                        contentDescription = stringResource(UiComponentsR.string.automation_crowd_decrease_cd),
                    )
                }
                Text(
                    text = value.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("${tagPrefix}_value"),
                )
                ThemedIconButton(
                    onClick = {
                        onValueChange((value + 1).coerceAtMost(AutomationCrowdThreshold.MAX_THRESHOLD))
                    },
                    enabled = value < AutomationCrowdThreshold.MAX_THRESHOLD,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("${tagPrefix}_plus"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = stringResource(UiComponentsR.string.automation_crowd_increase_cd),
                    )
                }
            }
        }
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (preset in presets) {
                ThemedChip(
                    selected = value == preset,
                    onClick = { onValueChange(preset) },
                    label = { Text(preset.toString()) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_preset_$preset"),
                )
            }
        }
    }
}
