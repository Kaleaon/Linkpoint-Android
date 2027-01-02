package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun WorldActionObjectBuildInventorySection(
    host: ViewerHost,
    hit: PickHit,
    props: ObjectInspectInfo?,
    worldActionRootProps: ObjectInspectInfo?,
    ownerId: UUID?,
    attachRoot: SimObject?,
    worldActionRoot: SimObject,
    displayName: String,
    activeGroupId: UUID?,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    rlvaAllowsEdit: Boolean,
    rlvaAllowsRez: Boolean,
    showWorldInventoryActions: Boolean,
    unpackRunning: Boolean,
    disconnectedMsg: String,
    uiState: WorldActionSheetUiState,
    onOpenBuildStudio: (PickHit, BuildStudioTab) -> Unit,
    onUnpackRezzedObject: (SimObject, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val session = host.session
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val obj = hit.obj
    val selfAvatarLocalId = session.selfId?.let { session.scene.findByFullId(it)?.localId }
    val isWornAttachment = isLocalWornAttachment(attachRoot, selfAvatarLocalId)
    val isTempAttachment = attachRoot?.isTemporaryOnRez == true || obj.isTemporaryOnRez
    val isHudAttachment = attachRoot != null && app.linkpoint.core.scene.BeaconClassifier.isHudAttachment(session.scene, attachRoot)
    val canShowDrop = isWornAttachment && !isTempAttachment
    val canAttach = !isWornAttachment && canAttachWorldObject(obj, attachRoot, ownerId, session.selfId)
    val unpackTargetProps = if (worldActionRoot.localId != obj.localId) {
        worldActionRootProps
            ?: session.objectPropertiesFor(worldActionRoot.localId, worldActionRoot.fullId)
            ?: props
    } else {
        props
    }
    val unpackTargetOwnerId = unpackTargetProps?.ownerId ?: worldActionRoot.ownerId ?: ownerId
    val canUnpack = canUnpackWorldObject(
        obj = obj,
        attachRoot = attachRoot,
        objectProperties = unpackTargetProps,
        ownerId = unpackTargetOwnerId,
        selfId = session.selfId,
        activeGroupId = activeGroupId,
    )
    val gridCapabilityProfile by session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val gridPlatform = gridCapabilityProfile.platform
    val canShowBackupObject =
        unpackTargetOwnerId == null ||
            unpackTargetOwnerId == session.selfId ||
            gridPlatform == app.linkpoint.core.net.GridPlatform.OPENSIM ||
            gridPlatform == app.linkpoint.core.net.GridPlatform.LOCAL
    val buildInventoryCount =
        3 +
            (if (canShowBackupObject) 1 else 0) +
            (if (isWornAttachment || canAttach) 1 else 0) +
            (if (canShowDrop) 1 else 0) +
            (if (canUnpack) 1 else 0) +
            (if (showWorldInventoryActions) 2 else 0)

    if (!rlvaAllowsEdit) {
        BuildStudioRlvaEditBlockedBanner()
    }
    WorldActionAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_action_section_build_inventory),
        icon = LinkpointIcons.World.BuildTools,
        count = buildInventoryCount,
        expanded = uiState.showBuildInventory,
        onToggle = { uiState.showBuildInventory = !uiState.showBuildInventory },
        modifier = Modifier.testTag("world_action_accordion_build_inventory"),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_places_action_edit),
                icon = LinkpointIcons.Action.Edit,
                checked = uiState.showEdit,
                enabled = rlvaAllowsEdit,
                onClick = {
                    uiState.showEdit = !uiState.showEdit
                    uiState.showDetails = false
                    uiState.showBuyConfirm = false
                    uiState.showDeleteConfirm = false
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_edit"),
            )
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_action_build_chip),
                icon = LinkpointIcons.World.BuildTools,
                enabled = rlvaAllowsEdit,
                onClick = { onOpenBuildStudio(hit, BuildStudioTab.OBJECT) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_build"),
            )
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_build_studio_tab_contents),
                icon = LinkpointIcons.Action.CodeScript,
                enabled = rlvaAllowsEdit,
                onClick = { onOpenBuildStudio(hit, BuildStudioTab.CONTENTS) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_contents"),
            )
            if (canShowBackupObject) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_action_backup_object_chip),
                    icon = LinkpointIcons.Inventory.Archive,
                    enabled = isConnected,
                    onClick = { uiState.showBackupObjectDialog = true },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_backup_object"),
                    playInteractionSound = false,
                )
            }
            if (isWornAttachment) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_hud_action_detach),
                    icon = LinkpointIcons.Action.RemoveCircle,
                    accent = cs.secondary,
                    enabled = isConnected && !isOutfitMutationBusy,
                    onClick = {
                        var result: OutfitActionResult? = null
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                result = session.detachWornObjectResult(attachRoot!!.localId)
                            }
                        ) {
                            val detachResult = result ?: return@ThemedChip
                            if (detachResult.isSuccess) {
                                onDismiss()
                            } else {
                                uiState.statusMsg = InventoryActionLogic.formatOutfitActionResult(context, detachResult) { "" }
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_detach"),
                )
                if (canShowDrop) {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.world_hud_action_drop),
                        icon = LinkpointIcons.Nav.ArrowDownward,
                        enabled = isConnected && !isOutfitMutationBusy && rlvaAllowsRez,
                        onClick = {
                            if (isHudAttachment) {
                                uiState.showDropHudConfirm = true
                            } else {
                                val result = session.dropWornObjectResult(attachRoot!!.localId)
                                uiState.statusMsg = InventoryActionLogic.formatOutfitActionResult(context, result) {
                                    context.getString(FeatureWorldToolsR.string.world_hud_status_drop_requested, displayName)
                                }
                            }
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_drop"),
                    )
                }
            } else if (canAttach) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.notecard_attach_picker_attach),
                    icon = LinkpointIcons.Avatar.Outfit,
                    enabled = isConnected && !isOutfitMutationBusy,
                    onClick = {
                        var result: OutfitActionResult? = null
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                result = session.attachWorldObjectResult(worldActionRoot.localId, attachmentPt = 0, add = true)
                            }
                        ) {
                            val attachResult = result ?: return@ThemedChip
                            uiState.statusMsg = InventoryActionLogic.formatOutfitActionResult(context, attachResult) {
                                context.getString(FeatureWorldToolsR.string.world_action_attached_object, displayName)
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_attach"),
                )
            }
            if (canUnpack) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_action_unpack_chip),
                    icon = LinkpointIcons.Inventory.Unarchive,
                    enabled = !unpackRunning,
                    onClick = {
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                uiState.trackingUnpack = true
                                val unpackDisplayName = if (worldActionRoot.localId != obj.localId) {
                                    val rootProps = worldActionRootProps
                                        ?: session.objectPropertiesFor(worldActionRoot.localId, worldActionRoot.fullId)
                                    rootProps?.name?.takeIf { it.isNotBlank() } ?: displayName
                                } else {
                                    displayName
                                }
                                onUnpackRezzedObject(worldActionRoot, unpackDisplayName)
                            }
                        ) {
                            worldActionUnpackStatusMessage(host.unpackProgress.value)?.let { message ->
                                uiState.statusMsg = message.asString(context)
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_unpack"),
                )
            }
            if (showWorldInventoryActions) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_action_take_chip),
                    icon = LinkpointIcons.Inventory.Object,
                    enabled = rlvaAllowsEdit,
                    onClick = {
                        var ok = false
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                ok = session.takeObject(worldActionRoot.localId)
                            }
                        ) {
                            uiState.statusMsg = if (ok) {
                                context.getString(FeatureWorldToolsR.string.world_action_status_take_sent)
                            } else {
                                context.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted)
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_take"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_action_take_copy_chip),
                    icon = LinkpointIcons.Action.Copy,
                    enabled = rlvaAllowsEdit,
                    onClick = {
                        var ok = false
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                ok = session.takeCopyObject(worldActionRoot.localId)
                            }
                        ) {
                            uiState.statusMsg = if (ok) {
                                context.getString(FeatureWorldToolsR.string.world_action_status_take_copy_sent)
                            } else {
                                context.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted)
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_take_copy"),
                )
            }
        }
    }
}
