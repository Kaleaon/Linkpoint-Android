package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.GroupPosePreset
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus

@Composable
internal fun PoserGroupPresetsSection(
    host: ViewerHost,
    customGroupPresets: List<GroupPosePreset>,
    groupSaveName: String,
    onGroupSaveNameChange: (String) -> Unit,
    canSaveGroupPreset: Boolean,
    onApplyGroupPreset: (GroupPosePreset) -> Unit,
    onSaveGroupPreset: () -> Unit,
    onRequestDeleteGroupPreset: (GroupPosePreset) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val inlineSpacing = LocalLinkpointDensity.current.compactSpacing
    Column(
        modifier = Modifier.fillMaxWidth().testTag("poser_group_presets_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = stringResource(R.string.world_poser_group_preset_apply_summary),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            for (preset in AvatarPoser.BUILT_IN_GROUP_PRESETS) {
                ThemedChip(
                    label = preset.name,
                    icon = LinkpointIcons.Avatar.NearbyGroup,
                    onClick = { onApplyGroupPreset(preset) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_group_preset_${preset.id}"),
                )
            }
            for (preset in customGroupPresets) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ThemedChip(
                        label = preset.name,
                        icon = LinkpointIcons.Avatar.NearbyGroup,
                        onClick = { onApplyGroupPreset(preset) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_group_preset_${preset.id}"),
                    )
                    ThemedIconButton(
                        onClick = { onRequestDeleteGroupPreset(preset) },
                        modifier = Modifier.size(48.dp).testTag("poser_delete_group_preset_${preset.id}"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Trash,
                            contentDescription = stringResource(R.string.world_poser_delete_group_preset_cd, preset.name),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = groupSaveName,
                onValueChange = onGroupSaveNameChange,
                label = { Text(stringResource(R.string.world_poser_save_group_preset_name)) },
                singleLine = true,
                modifier =
                Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("poser_save_group_name_input"),
            )
            ThemedButton(
                onClick = onSaveGroupPreset,
                enabled = canSaveGroupPreset,
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_save_group_preset_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(inlineSpacing))
                Text(stringResource(R.string.world_poser_save))
            }
        }
    }
}
