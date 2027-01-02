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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PoseStandStance
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
private fun PoseStandStance.labelRes(): Int = when (this) {
    PoseStandStance.T_POSE -> UiComponentsR.string.world_pose_stand_stance_t_pose
    PoseStandStance.ARMS_DOWNWARD -> UiComponentsR.string.world_pose_stand_stance_arms_downward
    PoseStandStance.ARMS_FORWARD -> UiComponentsR.string.world_pose_stand_stance_arms_forward
    PoseStandStance.ARMS_STRAIGHT -> UiComponentsR.string.world_pose_stand_stance_arms_straight
    PoseStandStance.ARMS_UPWARD -> UiComponentsR.string.world_pose_stand_stance_arms_upward
    PoseStandStance.NEUTRAL_STAND -> UiComponentsR.string.world_pose_stand_stance_neutral_stand
    PoseStandStance.NEUTRAL_SIT -> UiComponentsR.string.world_pose_stand_stance_neutral_sit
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
    embeddedInAccordion: Boolean = false,
) {
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val poseStand by host.poseStandState.collectAsStateWithLifecycle()
    val aoRuntime by host.aoRuntime.collectAsStateWithLifecycle()
    val cardModifier = modifier
        .fillMaxWidth()
        .testTag("${tagPrefix}_pose_stand_card")
    val cardContent: @Composable (PaddingValues) -> Unit = { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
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
                    val performUiAudio = rememberUiAudioPerformer()
                    val statusDot: (@Composable () -> Unit)? = if (poseStand.active) {
                        {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                    .background(contentCs.primary)
                                    .testTag("${tagPrefix}_pose_stand_status_dot"),
                            )
                        }
                    } else {
                        null
                    }
                    val toggleModifier = if (look.chipsEnabled) {
                        Modifier
                            .semantics {
                                toggleableState = ToggleableState(poseStand.active)
                            }
                            .testTag("${tagPrefix}_pose_stand_toggle")
                    } else {
                        Modifier.testTag("${tagPrefix}_pose_stand_toggle")
                    }
                    ThemedChip(
                        onClick = {
                            if (look.chipsEnabled) {
                                LinkpointUiAudio.performToggle(performUiAudio, !poseStand.active)
                            }
                            host.togglePoseStand()
                        },
                        checked = if (look.chipsEnabled) null else poseStand.active,
                        active = poseStand.active,
                        role = Role.Switch,
                        playInteractionSound = !look.chipsEnabled,
                        leadingIcon = statusDot,
                        label = {
                            Text(
                                text = stringResource(
                                    if (poseStand.active) {
                                        UiComponentsR.string.world_pose_stand_on
                                    } else {
                                        UiComponentsR.string.world_pose_stand_off
                                    },
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                        modifier = toggleModifier,
                    )

                    if (poseStand.aoPausedByStand) {
                        Text(
                            text = stringResource(UiComponentsR.string.world_pose_stand_ao_paused),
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
                    ThemedChip(
                        onClick = { host.selectPoseStandStance(stance) },
                        selected = isSelected,
                        role = Role.RadioButton,
                        label = {
                            Text(
                                text = stringResource(stance.labelRes()),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        },
                        modifier = Modifier.testTag("${tagPrefix}_pose_stand_stance_${stance.id}"),
                    )
                }
            }

            poseStand.localPreviewStance?.let { previewStance ->
                Text(
                    text = stringResource(
                        UiComponentsR.string.world_pose_stand_local_preview,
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
                        stringResource(UiComponentsR.string.world_pose_stand_hud_ao_default_name)
                }
                Text(
                    text = stringResource(
                        UiComponentsR.string.world_pose_stand_hud_ao_hint,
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
    if (embeddedInAccordion) {
        ThemedAccordionBodyContainer(
            containerColor = look.cardSurface,
            modifier = cardModifier,
            content = cardContent,
        )
    } else {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = cardModifier,
        ) {
            cardContent(
                PaddingValues(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                    ),
                    vertical = LocalLinkpointDensity.current.cardPadding,
                ),
            )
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
