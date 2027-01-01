package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AvatarSpatialOffset
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow

@Composable
internal fun PoserSpatialAlignmentSection(
    offset: AvatarSpatialOffset,
    hasReferenceAvatar: Boolean,
    hasAnyStagedState: Boolean,
    onNudge: (deltaX: Float, deltaY: Float, deltaZ: Float, deltaYawDeg: Float) -> Unit,
    onFaceTarget: () -> Unit,
    onMatchHeight: () -> Unit,
    onResetTarget: () -> Unit,
    onResetAllAvatars: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("poser_spatial_alignment_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        PoserSpatialStepperRow(
            label = stringResource(R.string.world_poser_spatial_offset_x),
            formattedValue = LocaleFormatters.formatSignedDecimal(offset.deltaX, decimals = 2, template = "%s m"),
            tagPrefix = "poser_offset_x",
            onDecrease = { onNudge(-POSER_SPATIAL_TRANSLATION_STEP_M, 0f, 0f, 0f) },
            onIncrease = { onNudge(POSER_SPATIAL_TRANSLATION_STEP_M, 0f, 0f, 0f) },
        )
        PoserSpatialStepperRow(
            label = stringResource(R.string.world_poser_spatial_offset_y),
            formattedValue = LocaleFormatters.formatSignedDecimal(offset.deltaY, decimals = 2, template = "%s m"),
            tagPrefix = "poser_offset_y",
            onDecrease = { onNudge(0f, -POSER_SPATIAL_TRANSLATION_STEP_M, 0f, 0f) },
            onIncrease = { onNudge(0f, POSER_SPATIAL_TRANSLATION_STEP_M, 0f, 0f) },
        )
        PoserSpatialStepperRow(
            label = stringResource(R.string.world_poser_spatial_offset_z),
            formattedValue = LocaleFormatters.formatSignedDecimal(offset.deltaZ, decimals = 2, template = "%s m"),
            tagPrefix = "poser_offset_z",
            onDecrease = { onNudge(0f, 0f, -POSER_SPATIAL_TRANSLATION_STEP_M, 0f) },
            onIncrease = { onNudge(0f, 0f, POSER_SPATIAL_TRANSLATION_STEP_M, 0f) },
        )
        PoserSpatialStepperRow(
            label = stringResource(R.string.world_poser_spatial_offset_yaw),
            formattedValue = stringResource(
                R.string.world_poser_spatial_degrees_value,
                LocaleFormatters.formatSignedDecimal(offset.yawDeg, decimals = 0),
            ),
            tagPrefix = "poser_offset_yaw",
            onDecrease = { onNudge(0f, 0f, 0f, -POSER_SPATIAL_YAW_STEP_DEG) },
            onIncrease = { onNudge(0f, 0f, 0f, POSER_SPATIAL_YAW_STEP_DEG) },
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            ThemedChip(
                label = stringResource(R.string.world_poser_align_face_target),
                icon = LinkpointIcons.Avatar.Profile,
                enabled = hasReferenceAvatar,
                onClick = onFaceTarget,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_align_face_target"),
            )
            ThemedChip(
                label = stringResource(R.string.world_poser_align_match_height),
                icon = LinkpointIcons.Action.MoveObject,
                enabled = hasReferenceAvatar,
                onClick = onMatchHeight,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_align_match_height"),
            )
            ThemedChip(
                label = stringResource(R.string.world_poser_reset_target),
                icon = LinkpointIcons.Action.ResetUndo,
                onClick = onResetTarget,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_reset_target_button"),
            )
            ThemedChip(
                label = stringResource(R.string.world_poser_reset_all_avatars),
                icon = LinkpointIcons.Action.ResetUndo,
                enabled = hasAnyStagedState,
                onClick = onResetAllAvatars,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_reset_all_avatars_button"),
            )
        }
    }
}
