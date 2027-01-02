package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun AutomationRuleCard(
    rule: AutomationRule,
    routine: QuickRoutine?,
    availableContactSets: List<ContactSet>,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSimulate: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val triggerText = formatTriggerDescription(rule, availableContactSets)
    val stepsSummary = routine?.let { LocalizedQuickRoutines.localizedStepsSummary(context, it) }
        ?: stringResource(UiComponentsR.string.automation_rule_missing_routine)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("automation_rule_card_${rule.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                    text = rule.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ThemedSwitch(
                    checked = rule.enabled,
                    onCheckedChange = onToggle,
                    enabled = enabled,
                    modifier = Modifier
                        .testTag("automation_rule_toggle_${rule.id}")
                        .semantics { contentDescription = rule.name },
                )
            }
            Text(
                text = triggerText,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stepsSummary,
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (rule.mirrorToOutboundBridge) {
                ThemedStatusBadge(
                    label = stringResource(UiComponentsR.string.automation_rule_mirror_outbound_badge),
                    tone = StatusBadgeTone.PRIMARY,
                    modifier = Modifier.testTag("automation_rule_mirror_badge_${rule.id}"),
                )
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (onSimulate != null) {
                    ThemedButton(
                        onClick = onSimulate,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_rule_simulate_${rule.id}"),
                    ) {
                        Icon(LinkpointIcons.Action.Checklist, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource(UiComponentsR.string.automation_rule_simulate_button))
                    }
                }
                ThemedButton(
                    onClick = onEdit,
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.listSpacing,
                        vertical = LocalLinkpointDensity.current.microSpacing,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("automation_rule_edit_${rule.id}"),
                ) {
                    Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(UiComponentsR.string.automation_edit_button))
                }
                ThemedButton(
                    onClick = onDelete,
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.listSpacing,
                        vertical = LocalLinkpointDensity.current.microSpacing,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("automation_rule_delete_${rule.id}"),
                ) {
                    Icon(LinkpointIcons.Action.Trash, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(UiComponentsR.string.automation_delete_button))
                }
            }
        }
    }
}
