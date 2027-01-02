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
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun WorldActionObjectDangerModerationSection(
    host: ViewerHost,
    hit: PickHit,
    targetId: UUID?,
    ownerId: UUID?,
    ownerName: String,
    particleOwnerId: UUID?,
    particleOwnerName: String,
    attachRoot: SimObject?,
    displayName: String,
    mutedIds: Set<UUID>,
    muteList: List<MuteEntry>,
    rlvaAllowsEdit: Boolean,
    showWorldInventoryActions: Boolean,
    disconnectedMsg: String,
    uiState: WorldActionSheetUiState,
    onDismiss: () -> Unit,
) {
    val session = host.session
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val obj = hit.obj
    val derenderRoot =
        attachRoot ?: session.scene.root(obj)?.takeUnless { it.isAvatar } ?: obj
    val derenderTargetId = derenderRoot.fullId ?: targetId
    val canDerenderObject = targetId != null && derenderTargetId != null && derenderTargetId != session.selfId
    val canBlockParticleOwner = particleOwnerId != null
    val dangerModerationCount =
        (if (showWorldInventoryActions) 2 else 0) +
            (if (targetId != null) 1 else 0) +
            (if (canBlockParticleOwner) 1 else 0) +
            (if (canDerenderObject) 2 else 0) +
            1

    WorldActionAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_action_section_danger_moderation),
        icon = LinkpointIcons.Status.Warning,
        count = dangerModerationCount,
        expanded = uiState.showDangerModeration,
        onToggle = { uiState.showDangerModeration = !uiState.showDangerModeration },
        isDanger = true,
        modifier = Modifier.testTag("world_action_accordion_danger_moderation"),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (showWorldInventoryActions) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_confirm_return_action),
                    icon = LinkpointIcons.Action.Undo,
                    accent = cs.error,
                    enabled = rlvaAllowsEdit,
                    onClick = {
                        uiState.showDetails = false
                        uiState.showBuyConfirm = false
                        uiState.showDeleteConfirm = false
                        uiState.showEdit = false
                        uiState.showReturnConfirmDialog = true
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_return"),
                    playInteractionSound = false,
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_places_action_delete),
                    icon = LinkpointIcons.Action.Trash,
                    checked = uiState.showDeleteConfirm,
                    accent = cs.error,
                    enabled = rlvaAllowsEdit,
                    onClick = {
                        uiState.showDeleteConfirm = !uiState.showDeleteConfirm
                        if (uiState.showDeleteConfirm) {
                            uiState.showDetails = false
                            uiState.showBuyConfirm = false
                            uiState.showEdit = false
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_delete"),
                )
            }
            if (targetId != null) {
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
                                    session.muteEntity(targetId, displayName, isObject = true)
                                }
                            }
                        ) {
                            uiState.statusMsg = context.getString(if (isMuted) FeatureWorldToolsR.string.world_action_object_unblocked else FeatureWorldToolsR.string.world_action_object_blocked)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_mute"),
                )
            }
            if (particleOwnerId != null) {
                val particleOwnerBlocked = isParticleOwnerMuted(muteList, particleOwnerId)
                ThemedChip(
                    label = stringResource(
                        if (particleOwnerBlocked) {
                            FeatureWorldToolsR.string.world_action_unblock_particle_owner
                        } else {
                            FeatureWorldToolsR.string.world_action_block_particle_owner
                        },
                    ),
                    icon = LinkpointIcons.Action.BlockBan,
                    selected = !particleOwnerBlocked,
                    accent = if (particleOwnerBlocked) cs.primary else cs.error,
                    onClick = {
                        var nowBlocked = false
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                nowBlocked = toggleParticleOwnerMute(
                                    session = session,
                                    ownerId = particleOwnerId,
                                    ownerName = particleOwnerName,
                                    muteList = muteList,
                                )
                            }
                        ) {
                            val ownerLabel =
                                particleOwnerName.ifBlank {
                                    context.getString(FeatureWorldToolsR.string.world_action_owner_fallback)
                                }
                            uiState.statusMsg = context.getString(
                                if (nowBlocked) {
                                    FeatureWorldToolsR.string.world_action_particle_owner_blocked
                                } else {
                                    FeatureWorldToolsR.string.world_action_particle_owner_unblocked
                                },
                                ownerLabel,
                            )
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_block_particle_owner"),
                )
            }
            if (canDerenderObject) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_action_derender_temp),
                    icon = LinkpointIcons.Action.VisibilityOff,
                    onClick = {
                        if (host.derenderTemporary(derenderTargetId, displayName, AssetBlacklistType.OBJECT)) {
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
                        uiState.pendingDerenderPermTarget = derenderTargetId to AssetBlacklistType.OBJECT
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_derender_perm"),
                )
            }
            ThemedChip(
                label = stringResource(UiComponentsR.string.report_abuse_title),
                icon = LinkpointIcons.Status.ReportAbuse,
                accent = cs.error,
                onClick = {
                    val resolvedOwnerId = ownerId?.takeUnless {
                        it.mostSignificantBits == 0L && it.leastSignificantBits == 0L
                    }
                    host.openAbuseReport(
                        ViewerHost.AbuseReportTarget(
                            abuserId = resolvedOwnerId,
                            abuserName = ownerName.takeUnless { it == "—" },
                            objectId = targetId,
                            objectName = displayName,
                            position = hit.worldPoint,
                        ),
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_report_abuse"),
            )
        }
    }
}
