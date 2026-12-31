package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationContactSetMatch
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun FriendOrContactSetEditor(
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    availableContactSets: List<ContactSet>,
    tagPrefix: String,
    editorKey: Any = Unit,
) {
    val cs = MaterialTheme.colorScheme
    val selectedSetId = AutomationContactSetMatch.extractContactSetId(matchValue)
    var mode by remember(editorKey) {
        mutableIntStateOf(
            when {
                selectedSetId != null -> 1
                matchValue.isNotBlank() -> 2
                else -> 0
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            ThemedChip(
                selected = mode == 0,
                onClick = {
                    mode = 0
                    onMatchValueChange("")
                },
                label = { Text(stringResource(UiComponentsR.string.automation_friend_scope_any)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_friend_scope_any"),
            )
            ThemedChip(
                selected = mode == 1,
                onClick = {
                    mode = 1
                    val firstId = availableContactSets.firstOrNull()?.id
                    if (firstId != null) {
                        onMatchValueChange(AutomationContactSetMatch.forContactSet(firstId))
                    }
                },
                label = { Text(stringResource(UiComponentsR.string.automation_friend_scope_contact_set)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_friend_scope_contact_set"),
            )
            ThemedChip(
                selected = mode == 2,
                onClick = {
                    mode = 2
                    if (selectedSetId != null) {
                        onMatchValueChange("")
                    }
                },
                label = { Text(stringResource(UiComponentsR.string.automation_friend_scope_specific)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_friend_scope_specific"),
            )
        }

        if (mode == 1) {
            if (availableContactSets.isEmpty()) {
                Text(
                    text = stringResource(UiComponentsR.string.automation_contact_set_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                    for (set in availableContactSets) {
                        ThemedChip(
                            selected = selectedSetId.equals(set.id, ignoreCase = true),
                            onClick = {
                                onMatchValueChange(AutomationContactSetMatch.forContactSet(set.id))
                            },
                            label = { Text(set.name) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("${tagPrefix}_contact_set_pick_${set.id}"),
                        )
                    }
                }
            }
        } else if (mode == 2) {
            ThemedTextField(
                value = if (selectedSetId != null) "" else matchValue,
                onValueChange = { onMatchValueChange(it.take(96)) },
                label = { Text(stringResource(UiComponentsR.string.automation_friend_name_or_id_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${tagPrefix}_friend_target_input"),
            )
        }
    }
}
