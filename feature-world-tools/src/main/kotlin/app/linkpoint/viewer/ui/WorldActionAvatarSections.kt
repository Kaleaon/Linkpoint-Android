package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun WorldActionAvatarSections(
    host: ViewerHost,
    hit: PickHit,
    targetId: UUID?,
    displayName: String,
    isConnected: Boolean,
    disconnectedMsg: String,
    canModerateParcelAvatars: Boolean,
    mutedIds: Set<UUID>,
    overrides: Map<UUID, AvatarRenderOverride>,
    avatarComplexity: AvatarComplexityReport?,
    maxAvatarComplexity: Int,
    commerceRlva: WorldCommerceRlvaUiState,
    uiState: WorldActionSheetUiState,
    onSelectPick: ((PickHit) -> Unit)?,
    onInspectAttachments: (UUID, Long, String) -> Unit,
    onFocusCamera: (CameraFocusTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val session = host.session
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val obj = hit.obj
    val pickedAttachmentHit = hit.sourceAttachmentHit
    if (pickedAttachmentHit != null && onSelectPick != null) {
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_action_inspect_picked_attachment),
            icon = LinkpointIcons.Avatar.Outfit,
            accent = cs.primary,
            onClick = { onSelectPick(pickedAttachmentHit) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_action_inspect_picked_attachment"),
        )
    }
    val avatarPrimaryActions = buildList<@Composable () -> Unit> {
        if (targetId != null) {
            add {
                ThemedChip(
                    label = stringResource(UiComponentsR.string.social_people_profile),
                    icon = LinkpointIcons.Avatar.Profile,
                    onClick = {
                        host.openProfile(targetId, displayName)
                        onDismiss()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_profile"),
                )
            }
            add {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_minimap_callout_im),
                    icon = LinkpointIcons.Comms.ChatThread,
                    onClick = {
                        host.imTarget.value = targetId to displayName
                        onDismiss()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_im"),
                )
            }
            add {
                ThemedChip(
                    label = stringResource(UiComponentsR.string.social_profile_extras_offer_tp),
                    icon = LinkpointIcons.World.TravelExplore,
                    onClick = {
                        uiState.pendingTeleportPrompt = PendingTeleportPrompt(targetId, displayName, TeleportMessageMode.OFFER, session.friends.value.any { it.id == targetId })
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_offer_tp"),
                )
            }
            add {
                ThemedChip(
                    label = stringResource(UiComponentsR.string.social_profile_extras_add_friend),
                    icon = LinkpointIcons.Avatar.AddFriend,
                    onClick = {
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                session.sendFriendRequest(targetId)
                            }
                        ) {
                            uiState.statusMsg = context.getString(FeatureWorldToolsR.string.world_action_status_friend_request_sent)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_add_friend"),
                )
            }
            if (targetId != session.selfId) {
                add {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.world_action_inspect_attachments),
                        icon = LinkpointIcons.Avatar.Outfit,
                        onClick = {
                            onInspectAttachments(targetId, obj.localId, displayName)
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_inspect_attachments"),
                    )
                }
            }
        }
        add {
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_shared_media_action_focus),
                icon = LinkpointIcons.World.FocusCamera,
                onClick = {
                    onFocusCamera(
                        CameraFocusTarget(
                            fallbackPosition = hit.worldPoint,
                            localId = obj.localId,
                            fullId = targetId,
                            displayName = displayName,
                        ),
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_focus"),
            )
        }
        if (targetId != null && targetId != session.selfId) {
            add {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_area_search_action_pay),
                    icon = LinkpointIcons.World.PayLinden,
                    enabled = commerceRlva.canPay,
                    stateDescription = commerceRlva.payBlockedMessage,
                    onClick = {
                        if (commerceRlva.canPay) {
                            host.openPaymentModal(PaymentTarget.Resident(targetId, displayName))
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_pay"),
                )
            }
        }
        add {
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_world_action_beacon),
                icon = LinkpointIcons.World.Compass,
                onClick = {
                    host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                    uiState.statusMsg = context.getString(FeatureWorldToolsR.string.world_action_status_beacon_set)
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_beacon"),
            )
        }
        add { WorldActionTextureRefreshChip(host, obj, isConnected, disconnectedMsg) { uiState.statusMsg = it } }
    }
    val topAvatarActions = avatarPrimaryActions.take(MAX_PRIMARY_ACTIONS)
    val overflowAvatarActions = avatarPrimaryActions.drop(MAX_PRIMARY_ACTIONS)

    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_action_section_interact))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        modifier = Modifier.testTag("world_action_primary_row"),
    ) {
        for (action in topAvatarActions) {
            action()
        }
    }

    if (overflowAvatarActions.isNotEmpty()) {
        WorldActionAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_action_section_more_actions),
            icon = LinkpointIcons.Nav.MoreOverflow,
            count = overflowAvatarActions.size,
            expanded = uiState.showMoreActions,
            onToggle = { uiState.showMoreActions = !uiState.showMoreActions },
            modifier = Modifier.testTag("world_action_accordion_more_actions"),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (action in overflowAvatarActions) {
                    action()
                }
            }
        }
    }

    if (targetId != null && targetId != session.selfId) {
        WorldActionAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_action_section_moderation),
            icon = LinkpointIcons.System.PermissionsShield,
            count = if (canModerateParcelAvatars) 6 else 4,
            expanded = uiState.showModeration,
            onToggle = { uiState.showModeration = !uiState.showModeration },
            isDanger = true,
            modifier = Modifier.testTag("world_action_accordion_moderation"),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val isMuted = targetId in mutedIds
                ThemedChip(
                    label = if (isMuted) {
                        stringResource(UiComponentsR.string.chat_action_unblock)
                    } else {
                        stringResource(UiComponentsR.string.shell_more_block)
                    },
                    icon = LinkpointIcons.Action.BlockBan,
                    accent = if (isMuted) cs.primary else cs.error,
                    onClick = {
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                if (isMuted) {
                                    session.unmuteEntity(targetId, displayName)
                                } else {
                                    session.muteEntity(targetId, displayName, isObject = false)
                                }
                            }
                        ) {
                            uiState.statusMsg = context.getString(if (isMuted) FeatureWorldToolsR.string.world_action_resident_unblocked else FeatureWorldToolsR.string.world_action_resident_blocked)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_mute"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_action_derender_temp),
                    icon = LinkpointIcons.Action.VisibilityOff,
                    onClick = {
                        if (host.derenderTemporary(targetId, displayName, AssetBlacklistType.AVATAR)) {
                            onDismiss()
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_derender_temp"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_action_derender_perm),
                    icon = LinkpointIcons.Action.VisibilityOff,
                    accent = cs.error,
                    onClick = {
                        uiState.pendingDerenderPermTarget = targetId to AssetBlacklistType.AVATAR
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_derender_perm"),
                )
                if (canModerateParcelAvatars) {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.radar_action_freeze),
                        icon = LinkpointIcons.Action.ScrollFreeze,
                        accent = cs.error,
                        enabled = isConnected,
                        onClick = {
                            uiState.pendingFreezeTarget = targetId to displayName
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_freeze"),
                    )
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.group_action_eject),
                        icon = LinkpointIcons.System.Logout,
                        accent = cs.error,
                        enabled = isConnected,
                        onClick = {
                            uiState.pendingEjectTarget = targetId to displayName
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_eject"),
                    )
                }
                ThemedChip(
                    label = stringResource(UiComponentsR.string.report_abuse_title),
                    icon = LinkpointIcons.Status.ReportAbuse,
                    accent = cs.error,
                    onClick = {
                        host.openAbuseReport(
                            ViewerHost.AbuseReportTarget(
                                abuserId = targetId,
                                abuserName = displayName,
                                position = hit.worldPoint,
                            ),
                        )
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_report_abuse"),
                )
            }
        }
    }

    if (targetId != null) {
        WorldActionAvatarComplexitySection(
            isSelf = targetId == session.selfId,
            avatarComplexity = avatarComplexity,
            maxAvatarComplexity = maxAvatarComplexity,
            currentOverride = overrides[targetId] ?: AvatarRenderOverride.AUTO,
            showRenderOverride = uiState.showRenderOverride,
            onToggleRenderOverride = { uiState.showRenderOverride = !uiState.showRenderOverride },
            onSelectOverride = { ov ->
                host.setAvatarOverride(
                    avatarId = targetId,
                    override = ov,
                    displayName = displayName,
                )
            },
            onDerenderTemporary = {
                if (host.derenderTemporary(targetId, displayName, AssetBlacklistType.AVATAR)) {
                    onDismiss()
                }
            },
        )
    }
}
