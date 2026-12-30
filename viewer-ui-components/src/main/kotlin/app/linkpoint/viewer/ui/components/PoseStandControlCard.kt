package app.linkpoint.viewer.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PoseStandStance
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.themedSubtleContainerTint

@StringRes
private fun PoseStandStance.labelRes(): Int = when (this) {
    PoseStandStance.T_POSE -> ViewerResourceBridge.stringResByName("world_pose_stand_stance_t_pose", "T-Pose")
    PoseStandStance.ARMS_DOWNWARD -> ViewerResourceBridge.stringResByName("world_pose_stand_stance_arms_downward", "Arms Down")
    PoseStandStance.ARMS_FORWARD -> ViewerResourceBridge.stringResByName("world_pose_stand_stance_arms_forward", "Arms Forward")
    PoseStandStance.ARMS_STRAIGHT -> ViewerResourceBridge.stringResByName("world_pose_stand_stance_arms_straight", "Arms Straight")
    PoseStandStance.ARMS_UPWARD -> ViewerResourceBridge.stringResByName("world_pose_stand_stance_arms_upward", "Arms Up")
    PoseStandStance.NEUTRAL_STAND -> ViewerResourceBridge.stringResByName("world_pose_stand_stance_neutral_stand", "Stand")
    PoseStandStance.NEUTRAL_SIT -> ViewerResourceBridge.stringResByName("world_pose_stand_stance_neutral_sit", "Sit")
}

/**
 * Compact shared client-side Pose Stand control card used across Body Shape Studio,
 * Appearance, Phototools, and Quick Prefs.
 *
 * Matches the approved Body Shape Studio Pose Stand layout:
 * - Top row: Pose Stand On/Off pill button, `AO Paused` status badge when client AO is paused,
 *   and an optional `Auto-Stand` switch (enabled in Body Shape Studio).
 * - Second row: horizontally scrollable neutral stance chips (T-Pose, Arms Down, Arms Forward,
 *   Arms Straight, Arms Up, Stand, Sit).
 * - Local-preview row naming the previewed stance while an offline preview is showing
 *   (no packets sent), and an optional non-blocking hint if a worn scripted HUD AO is
 *   actively animating the avatar.
 */
@Composable
fun PoseStandControlCard(
    host: ViewerHost,
    tagPrefix: String,
    modifier: Modifier = Modifier,
    showAutoStandToggle: Boolean = false,
) {
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val poseStand by host.poseStandState.collectAsStateWithLifecycle()
    val aoRuntime by host.aoRuntime.collectAsStateWithLifecycle()

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_pose_stand_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterVertically),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val toggleInteractionSource = remember { MutableInteractionSource() }
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        shape = look.chipShape,
                        containerColor = if (poseStand.active) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f) else contentCs.surfaceContainer,
                        contentColor = if (poseStand.active) contentCs.primary else contentCs.onSurface,
                        borderColor = if (poseStand.active) contentCs.primary else null,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .linkpointFocusRingIndicator(toggleInteractionSource, shape = look.chipShape)
                            .themedInteractiveState(
                                interactionSource = toggleInteractionSource,
                                shape = look.chipShape,
                            )
                            .audioToggleable(
                                value = poseStand.active,
                                interactionSource = toggleInteractionSource,
                                indication = LocalIndication.current,
                                role = Role.Switch,
                                onValueChange = { host.togglePoseStand() },
                            )
                            .testTag("${tagPrefix}_pose_stand_toggle"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.cardPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            if (poseStand.active) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                        .background(contentCs.primary)
                                        .testTag("${tagPrefix}_pose_stand_status_dot"),
                                )
                            }
                            Text(
                                text = stringResource(
                                    if (poseStand.active) ViewerResourceBridge.stringResByName("world_pose_stand_on", "Pose Stand: On") else ViewerResourceBridge.stringResByName("world_pose_stand_off", "Pose Stand: Off"),
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (poseStand.aoPausedByStand) {
                        Text(
                            text = viewerStringResource("world_pose_stand_ao_paused", "AO Paused"),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("${tagPrefix}_pose_stand_ao_paused"),
                        )
                    }
                }

                if (showAutoStandToggle) {
                    val autoStandInteractionSource = remember { MutableInteractionSource() }
                    val autoStandShape = look.tileShape
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .linkpointFocusRingIndicator(autoStandInteractionSource, shape = autoStandShape)
                            .clip(autoStandShape)
                            .themedInteractiveState(
                                interactionSource = autoStandInteractionSource,
                                shape = autoStandShape,
                            )
                            .audioToggleable(
                                value = poseStand.autoStandOnShapeStudio,
                                interactionSource = autoStandInteractionSource,
                                indication = LocalIndication.current,
                                role = Role.Switch,
                                onValueChange = { next ->
                                    LinkpointHaptics.performToggle(view, next, hapticsEnabled)
                                    host.setPoseStandAutoStand(next)
                                },
                            )
                            .testTag("${tagPrefix}_pose_stand_auto_stand"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = viewerStringResource("world_pose_stand_auto_stand", "Auto-Stand"),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        ThemedSwitch(
                            checked = poseStand.autoStandOnShapeStudio,
                            onCheckedChange = null,
                        )
                    }
                }
            }

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("${tagPrefix}_pose_stand_stances"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                items(PoseStandStance.entries, key = { it.id }) { stance ->
                    val isSelected = poseStand.selectedStance == stance
                    val chipInteractionSource = remember(stance.id) { MutableInteractionSource() }
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        shape = look.chipShape,
                        containerColor = if (isSelected) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f) else contentCs.surfaceContainer,
                        contentColor = if (isSelected) contentCs.onSurface else contentCs.onSurfaceVariant,
                        borderColor = if (isSelected) contentCs.primary else null,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .linkpointFocusRingIndicator(chipInteractionSource, shape = look.chipShape)
                            .themedInteractiveState(
                                interactionSource = chipInteractionSource,
                                shape = look.chipShape,
                            )
                            .audioSelectable(
                                selected = isSelected,
                                interactionSource = chipInteractionSource,
                                indication = LocalIndication.current,
                                role = Role.RadioButton,
                                onClick = { host.selectPoseStandStance(stance) },
                            )
                            .testTag("${tagPrefix}_pose_stand_stance_${stance.id}"),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        ) {
                            Text(
                                text = stringResource(stance.labelRes()),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            poseStand.localPreviewStance?.let { previewStance ->
                Text(
                    text = viewerStringResource(
                        "world_pose_stand_local_preview",
                        "Local preview · %1\$s",
                        stringResource(previewStance.labelRes()),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("${tagPrefix}_pose_stand_local_preview"),
                )
            }

            if (poseStand.active && aoRuntime.hudAoConflictDetected) {
                val fallbackExternalName = when (aoRuntime.externalAoConflictKind) {
                    app.linkpoint.core.tools.ExternalAoConflictKind.BODY_ATTACHMENT ->
                        viewerStringResource("world_ao_body_attachment_fallback", "Body Attachment AO")

                    app.linkpoint.core.tools.ExternalAoConflictKind.SERVER_OVERRIDE ->
                        viewerStringResource("world_ao_server_override_fallback", "Server-side AO")

                    app.linkpoint.core.tools.ExternalAoConflictKind.HUD, null ->
                        viewerStringResource("world_pose_stand_hud_ao_default_name", "HUD AO")
                }
                Text(
                    text = viewerStringResource(
                        "world_pose_stand_hud_ao_hint",
                        "Scripted HUD AO (%1\$s) may override Pose Stand until paused.",
                        aoRuntime.hudAoConflictSourceName?.takeIf { it.isNotBlank() } ?: fallbackExternalName,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.tertiary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("${tagPrefix}_pose_stand_hud_ao_hint"),
                )
            }
        }
    }
}

fun LazyListScope.poseStandControlItem(
    host: ViewerHost,
    tagPrefix: String,
    showAutoStandToggle: Boolean = false,
) {
    item(key = "${tagPrefix}_pose_stand") {
        PoseStandControlCard(
            host = host,
            tagPrefix = tagPrefix,
            showAutoStandToggle = showAutoStandToggle,
        )
    }
}
