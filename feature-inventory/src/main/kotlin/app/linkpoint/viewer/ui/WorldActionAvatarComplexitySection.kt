package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun WorldActionAvatarComplexitySection(
    isSelf: Boolean,
    avatarComplexity: AvatarComplexityReport?,
    maxAvatarComplexity: Int,
    currentOverride: AvatarRenderOverride,
    showRenderOverride: Boolean,
    onToggleRenderOverride: () -> Unit,
    onSelectOverride: (AvatarRenderOverride) -> Unit,
    onDerenderTemporary: () -> Unit,
) {
    if (!isSelf && avatarComplexity != null) {
        AvatarComplexityTriageSection(
            report = avatarComplexity,
            maxAvatarComplexity = maxAvatarComplexity,
            currentOverride = currentOverride,
            onSelectOverride = onSelectOverride,
            onTempDerender = onDerenderTemporary,
        )
        return
    }
    val arcLabel =
        avatarComplexity?.let {
            pluralStringResource(
                if (it.isJellyDoll) {
                    UiComponentsR.plurals.world_action_arc_label_jellydoll
                } else {
                    UiComponentsR.plurals.world_action_arc_label
                },
                it.attachmentCount,
                it.score,
                it.attachmentCount,
            )
        } ?: stringResource(InventoryR.string.world_action_section_render_override)
    WorldActionAccordionSection(
        title = arcLabel,
        icon = LinkpointIcons.System.SlidersHorizontal,
        count = 3,
        expanded = showRenderOverride,
        onToggle = onToggleRenderOverride,
        modifier = Modifier.testTag("world_action_accordion_render_override"),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            for ((ov, lblRes) in listOf(
                AvatarRenderOverride.AUTO to UiComponentsR.string.world_action_render_override_auto,
                AvatarRenderOverride.ALWAYS_RENDER to UiComponentsR.string.world_action_render_override_always_render,
                AvatarRenderOverride.ALWAYS_JELLYDOLL to UiComponentsR.string.world_action_render_override_jellydoll,
            )) {
                ThemedChip(
                    selected = currentOverride == ov,
                    onClick = { onSelectOverride(ov) },
                    label = { Text(stringResource(lblRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("avatar_override_${ov.name.lowercase()}"),
                )
            }
        }
    }
}
