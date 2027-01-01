package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RlvaPrivacyPolicy
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.util.UUID

@Composable
internal fun PoserTargetAvatarPickerSection(
    isSelfTarget: Boolean,
    activeTargetId: UUID?,
    nearbyAvatars: List<NearbyAvatar>,
    complexityByAvatar: Map<UUID, AvatarComplexityReport>,
    selectedTargetIsJellyDoll: Boolean,
    canShowNames: Boolean = true,
    onSelectTarget: (UUID?) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(R.string.world_poser_section_target_avatar))
    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup().testTag("poser_avatar_picker"),
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedChip(
            selected = isSelfTarget,
            onClick = { onSelectTarget(null) },
            label = { Text(stringResource(R.string.world_poser_target_self)) },
            modifier =
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_target_self"),
        )
        for (avatar in nearbyAvatars.take(POSER_NEARBY_PICKER_LIMIT)) {
            val isJellyDoll = complexityByAvatar[avatar.id]?.isJellyDoll == true
            val rawName = avatar.name?.takeIf { it.isNotBlank() } ?: avatar.id.toString().take(8)
            val baseName = RlvaPrivacyRedactor.redactResidentName(
                rawName = rawName,
                policy = RlvaPrivacyPolicy(canShowNames = canShowNames),
            )
            val label =
                if (isJellyDoll) {
                    stringResource(R.string.world_poser_target_jellydoll_badge, baseName)
                } else {
                    baseName
                }
            ThemedChip(
                selected = !isSelfTarget && activeTargetId == avatar.id,
                onClick = { onSelectTarget(avatar.id) },
                label = { Text(label) },
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_target_${avatar.id}"),
            )
        }
    }
    if (selectedTargetIsJellyDoll) {
        Text(
            text = stringResource(R.string.world_poser_target_jellydoll_notice),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("poser_target_jellydoll_notice"),
        )
    }
}
