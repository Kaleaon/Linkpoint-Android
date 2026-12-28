package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPickResolver
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.refreshEntityTextures
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Maximum number of top-level primary action chips rendered before progressive disclosure accordions (PR #225). */
internal const val MAX_PRIMARY_ACTIONS = 6

/**
 * Resolves the border for [WorldActionSharedMediaBanner] and [WorldActionAccordionSection]
 * clickable tiles from [look].
 * Omits the border under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`, where
 * [ResolvedLook.cardBorder] is `null`, relying on tonal container fills and error tints for
 * danger states) and preserves [ResolvedLook.borderStroke] with [borderColor] for non-tonal packs.
 */
internal fun resolveWorldActionTileBorder(
    look: ResolvedLook,
    borderColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && look.cardBorder == null) {
    null
} else {
    look.borderStroke(color = borderColor)
}

@Composable
internal fun WorldActionSharedMediaBanner(
    mediaFace: SharedMediaLogic.ResolvedMediaFace,
    mediaImpl: ObjectMediaPlayback.MediaImplState?,
    onOpen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val activeMediaUrl = SharedMediaLogic.activeUrlFor(mediaFace.entry, mediaImpl)
    val stateLabel = stringResource(SharedMediaLogic.playbackStateLabelRes(mediaImpl?.state))
    ThemedClickableSurface(
        onClick = onOpen,
        color = cs.surfaceContainerHigh,
        shape = MaterialTheme.shapes.small,
        border = resolveWorldActionTileBorder(
            look = LocalLinkpointLook.current,
            borderColor = cs.primary,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_action_media_url_badge"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.World.PublicGlobe,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = SharedMediaLogic.formatDisplayUrl(activeMediaUrl),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    R.string.world_shared_media_badge_status,
                    mediaFace.faceIndex,
                    stateLabel,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
            )
        }
    }
}

@Composable
internal fun WorldActionAccordionSection(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    isDanger: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val expandedStateDesc = stringResource(R.string.world_action_accordion_expanded)
    val collapsedStateDesc = stringResource(R.string.world_action_accordion_collapsed)
    val headerBg = if (isDanger) cs.themedSubtleContainerTint(ContainerTone.ERROR) else cs.surfaceContainerHigh
    val headerBorder = if (isDanger) cs.error else cs.outlineVariant
    val accentTint = if (isDanger) cs.error else cs.primary
    val titleColor = if (isDanger) cs.error else cs.onSurface

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedClickableSurface(
            onClick = onToggle,
            color = headerBg,
            shape = MaterialTheme.shapes.small,
            border = resolveWorldActionTileBorder(
                look = LocalLinkpointLook.current,
                borderColor = headerBorder,
            ),
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics {
                    stateDescription = if (expanded) expandedStateDesc else collapsedStateDesc
                },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentTint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (count != null && count > 0) {
                    ThemedSurface(
                        containerColor = if (isDanger) cs.errorContainer else cs.surfaceContainerHighest,
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(
                            text = count.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDanger) cs.onErrorContainer else cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = if (isDanger) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                content = content,
            )
        }
    }
}

internal fun worldActionUnpackStatusMessage(progress: UnpackProgressState): UiText? = when (progress) {
    is UnpackProgressState.Working -> progress.stepLabel
    is UnpackProgressState.Done -> progress.summary
    is UnpackProgressState.Unconfirmed -> progress.reason
    is UnpackProgressState.Error -> progress.reason
    UnpackProgressState.Idle -> null
}

/**
 * Resolve a display label for an in-world object using simulator ObjectProperties, known names,
 * hover text, or a plain localized fallback.
 */
internal fun resolveObjectDisplayName(
    obj: SimObject,
    props: ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
    fallbackLabel: String = "Unnamed object",
): String {
    val fullId = obj.fullId
    return props?.name?.takeIf { it.isNotBlank() }
        ?: fullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
        ?: obj.text
            ?.lineSequence()
            ?.firstOrNull()
            ?.take(42)
            ?.takeIf { it.isNotBlank() }
        ?: fallbackLabel
}

/**
 * Resolve an object's owner name strictly per FAKE_DATA_POLICY: unknown owners render as "—".
 */
internal fun resolveObjectOwnerName(
    obj: SimObject,
    props: ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
): String {
    val ownerId = props?.ownerId ?: obj.ownerId ?: return "—"
    if (ownerId.mostSignificantBits == 0L && ownerId.leastSignificantBits == 0L) return "—"
    return knownNames[ownerId]?.takeIf { it.isNotBlank() } ?: "—"
}

internal fun objectGeometryKindLabel(
    obj: SimObject,
    genericLabel: String = "Object",
    treeLabel: String = "Tree",
    grassLabel: String = "Grass",
    meshLabel: String = "Mesh",
    sculptLabel: String = "Sculpt",
    primLabel: String = "Prim",
): String = when {
    obj.isTree -> treeLabel
    obj.isGrass -> grassLabel
    obj.sculpt?.kind == SculptKind.MESH -> meshLabel
    obj.sculpt != null -> sculptLabel
    obj.pcode == PCode.PRIM -> primLabel
    else -> genericLabel
}

/** True when [obj] is a non-avatar world object that the local resident can attach directly. */
internal fun canAttachWorldObject(
    obj: SimObject,
    attachRoot: SimObject?,
    ownerId: UUID?,
    selfId: UUID?,
): Boolean {
    if (obj.isAvatar || attachRoot != null) return false
    if (selfId == null) return false
    val resolvedOwner = ownerId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
    return resolvedOwner == null || resolvedOwner == selfId
}

/** True when [attachRoot] is currently worn by the local avatar. */
internal fun isLocalWornAttachment(
    attachRoot: SimObject?,
    selfAvatarLocalId: Long?,
): Boolean = attachRoot != null && selfAvatarLocalId != null && attachRoot.parentId == selfAvatarLocalId

/** True when [obj] is a non-avatar, non-attachment world object eligible for world derez/delete/unpack actions. */
internal fun canPerformWorldObjectInventoryActions(
    obj: SimObject,
    attachRoot: SimObject?,
): Boolean = !obj.isAvatar && attachRoot == null

/**
 * True when [obj] is a non-avatar, non-attachment world object whose known ownership/group
 * permissions allow the local resident to bulk-unpack its contents.
 *
 * Remains `true` while [objectProperties] and [ownerId] are still null during initial property
 * fetch so owned objects are never blocked before metadata arrives.
 */
internal fun canUnpackWorldObject(
    obj: SimObject,
    attachRoot: SimObject?,
    objectProperties: ObjectPropertiesInfo?,
    ownerId: UUID?,
    selfId: UUID?,
    activeGroupId: UUID? = null,
): Boolean {
    if (!canPerformWorldObjectInventoryActions(obj, attachRoot)) return false
    return ObjectPermissionsLogic.canUnpackObject(
        objectProperties = objectProperties,
        objectOwnerId = ownerId,
        agentId = selfId,
        activeGroupId = activeGroupId,
    )
}

/**
 * Resolves a non-avatar [PickHit] to its linkset root in [scene], keeping [hit] unchanged when
 * it is an avatar, already the root, or missing its parent chain in [scene].
 */
internal fun resolveLinksetRootHit(
    scene: app.linkpoint.core.scene.SceneStore,
    hit: PickHit,
    liveObj: SimObject = hit.obj,
): PickHit {
    if (hit.isAvatar) return hit
    val resolvedObj = scene.linksetRoot(liveObj) ?: liveObj
    return if (resolvedObj.localId == hit.obj.localId) {
        hit
    } else {
        hit.copy(obj = resolvedObj, fullId = resolvedObj.fullId, faceIndex = -1)
    }
}

internal fun resolveEffectiveBuyProps(
    buyHit: PickHit,
    tappedLocalId: Long,
    tappedProps: ObjectPropertiesInfo?,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    session: ViewerSession,
): ObjectPropertiesInfo? {
    val buyTargetId = buyHit.fullId ?: buyHit.obj.fullId
    val rootProps =
        if (buyHit.obj.localId != tappedLocalId) {
            (buyTargetId?.let { propsMap[it] })
                ?: session.objectPropertiesFor(buyHit.obj.localId, buyTargetId)
        } else {
            tappedProps
        }
    return rootProps?.takeIf { it.isForSale } ?: tappedProps?.takeIf { it.isForSale }
}

@Composable
internal fun WorldActionTextureRefreshChip(
    host: ViewerHost,
    target: SimObject,
    isConnected: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
) {
    val context = LocalContext.current
    ThemedChip(
        label = stringResource(R.string.world_action_texture_refresh),
        icon = LinkpointIcons.Action.Refresh,
        onClick = {
            if (!isConnected) {
                onStatus(disconnectedMsg)
            } else {
                val count = host.refreshEntityTextures(target)
                onStatus(
                    if (count > 0) {
                        context.resources.getQuantityString(R.plurals.world_action_status_textures_refreshed, count, count)
                    } else {
                        context.getString(R.string.world_action_status_no_textures_to_refresh)
                    },
                )
            }
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_texture_refresh"),
    )
}

@Composable
internal fun WorldActionTeleportPromptHost(
    host: ViewerHost,
    prompt: PendingTeleportPrompt?,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    prompt?.let { active ->
        HostTeleportMessageDialog(
            host = host,
            prompt = active,
            onConfirm = { msg ->
                onDismiss()
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.offerTeleport(active.targetId, msg)
                    }
                ) {
                    onStatus(context.getString(R.string.world_action_status_tp_offer_sent))
                }
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun WorldActionDerenderConfirmDialog(
    pendingDerenderPermTarget: Pair<UUID, AssetBlacklistType>?,
    displayName: String,
    onConfirm: (UUID, AssetBlacklistType) -> Unit,
    onDismiss: () -> Unit,
) {
    pendingDerenderPermTarget?.let { (derenderId, blacklistType) ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_confirm_derender_perm_title),
            message = stringResource(R.string.world_confirm_derender_perm_message, displayName),
            confirmLabel = stringResource(R.string.world_confirm_derender_perm_action),
            onConfirm = { onConfirm(derenderId, blacklistType) },
            onDismiss = onDismiss,
            confirmTestTag = "world_action_derender_perm_confirm",
        )
    }
}

@Composable
internal fun WorldActionInlineDeleteConfirmDrawer(
    session: ViewerSession,
    worldActionRoot: SimObject,
    displayName: String,
    rlvaAllowsEdit: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    onCancel: () -> Unit,
    onRequestPermanentDelete: () -> Unit,
    onDismissSheet: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSurface(
        containerColor = cs.opaqueContainerColors(ContainerTone.ERROR).container,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().testTag("world_delete_confirm_drawer"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                stringResource(R.string.world_world_action_delete_title, displayName),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onErrorContainer,
            )
            Text(
                stringResource(R.string.world_world_action_delete_desc),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onErrorContainer,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    enabled = rlvaAllowsEdit,
                    onClick = {
                        onCancel()
                        var ok = false
                        if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                                ok = session.trashObject(worldActionRoot.localId)
                            }
                        ) {
                            if (ok) {
                                onStatus(context.getString(R.string.world_action_status_move_to_trash_sent))
                                onDismissSheet()
                            } else {
                                onStatus(context.getString(R.string.core_notice_rlva_edit_restricted))
                            }
                        }
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minHeight = 48.dp,
                        ).testTag("world_delete_move_to_trash"),
                ) { Text(stringResource(R.string.world_world_action_move_to_trash)) }
                ThemedButton(
                    enabled = rlvaAllowsEdit,
                    onClick = {
                        onCancel()
                        onRequestPermanentDelete()
                    },
                    colors =
                    ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                    ),
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minHeight = 48.dp,
                        ).testTag("world_delete_permanently"),
                ) { Text(stringResource(R.string.world_world_action_delete_permanently)) }
                ThemedButton(
                    onClick = onCancel,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_delete_cancel"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) { Text(stringResource(R.string.world_world_action_cancel)) }
            }
        }
    }
}

@Composable
internal fun WorldActionInlineNameDescEditor(
    host: ViewerHost,
    session: ViewerSession,
    obj: SimObject,
    editName: String,
    onEditNameChange: (String) -> Unit,
    editDesc: String,
    onEditDescChange: (String) -> Unit,
    rlvaAllowsEdit: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(R.string.world_action_section_name_description))
    ThemedTextField(
        value = editName,
        onValueChange = { onEditNameChange(it.take(63)) },
        label = { Text(stringResource(R.string.world_world_action_object_name)) },
        singleLine = true,
        modifier =
        Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("world_edit_name_input"),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedTextField(
            value = editDesc,
            onValueChange = { onEditDescChange(it.take(127)) },
            label = { Text(stringResource(R.string.world_build_studio_description)) },
            singleLine = true,
            modifier =
            Modifier
                .weight(1f)
                .worldTextInputFocus(host.worldInput)
                .testTag("world_edit_desc_input"),
        )
        ThemedButton(
            enabled = rlvaAllowsEdit,
            onClick = {
                if (!rlvaAllowsEdit) {
                    onStatus(context.getString(R.string.core_notice_rlva_edit_restricted))
                } else if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        session.renameObject(obj.localId, editName, editDesc)
                    }
                ) {
                    onStatus(context.getString(R.string.world_action_status_updated_name_desc))
                    onSaved()
                }
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_edit_save_meta"),
            variant = ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(R.string.world_world_action_save_info)) }
    }
}

@Composable
internal fun WorldActionConfirmationDialogs(
    session: ViewerSession,
    worldActionRoot: SimObject,
    isAvatar: Boolean,
    showWorldInventoryActions: Boolean,
    rlvaAllowsEdit: Boolean,
    isConnected: Boolean,
    displayName: String,
    disconnectedMsg: String,
    pendingFreezeTarget: Pair<UUID, String>?,
    onDismissFreezeTarget: () -> Unit,
    pendingEjectTarget: Pair<UUID, String>?,
    onDismissEjectTarget: () -> Unit,
    showPermanentDeleteDialog: Boolean,
    onDismissPermanentDeleteDialog: () -> Unit,
    showReturnConfirmDialog: Boolean,
    onDismissReturnConfirmDialog: () -> Unit,
    onStatus: (String) -> Unit,
    onDismissSheet: () -> Unit,
) {
    val context = LocalContext.current
    pendingFreezeTarget?.let { (freezeTargetId, freezeTargetName) ->
        ParcelFreezeConfirmDialog(
            residentName = freezeTargetName,
            isConnected = isConnected,
            testTagPrefix = "world_action_freeze",
            onFreeze = {
                onDismissFreezeTarget()
                var sent = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        sent = session.freezeParcelUser(freezeTargetId, unfreeze = false)
                    } && sent
                ) {
                    onStatus(
                        context.getString(
                            R.string.world_action_status_resident_frozen,
                            LocaleFormatters.isolateBidi(freezeTargetName),
                        ),
                    )
                }
            },
            onUnfreeze = {
                onDismissFreezeTarget()
                var sent = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        sent = session.freezeParcelUser(freezeTargetId, unfreeze = true)
                    } && sent
                ) {
                    onStatus(
                        context.getString(
                            R.string.world_action_status_resident_unfrozen,
                            LocaleFormatters.isolateBidi(freezeTargetName),
                        ),
                    )
                }
            },
            onDismiss = onDismissFreezeTarget,
        )
    }

    pendingEjectTarget?.let { (ejectTargetId, ejectTargetName) ->
        ParcelEjectConfirmDialog(
            residentName = ejectTargetName,
            isConnected = isConnected,
            testTagPrefix = "world_action_eject",
            onEjectAndBan = {
                onDismissEjectTarget()
                var sent = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        sent = session.ejectParcelUser(ejectTargetId, banFromParcel = true)
                    } && sent
                ) {
                    onStatus(
                        context.getString(
                            R.string.world_action_status_resident_ejected_banned,
                            LocaleFormatters.isolateBidi(ejectTargetName),
                        ),
                    )
                }
            },
            onEjectOnly = {
                onDismissEjectTarget()
                var sent = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        sent = session.ejectParcelUser(ejectTargetId, banFromParcel = false)
                    } && sent
                ) {
                    onStatus(
                        context.getString(
                            R.string.world_action_status_resident_ejected,
                            LocaleFormatters.isolateBidi(ejectTargetName),
                        ),
                    )
                }
            },
            onDismiss = onDismissEjectTarget,
        )
    }

    if (showPermanentDeleteDialog && !isAvatar && showWorldInventoryActions && rlvaAllowsEdit) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_confirm_delete_object_title),
            message = stringResource(R.string.world_confirm_delete_object_message, displayName),
            confirmLabel = stringResource(R.string.world_confirm_delete_action),
            onConfirm = {
                onDismissPermanentDeleteDialog()
                var ok = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        ok = session.deleteObject(worldActionRoot.localId)
                    }
                ) {
                    if (ok) {
                        onDismissSheet()
                    } else {
                        onStatus(context.getString(R.string.core_notice_rlva_edit_restricted))
                    }
                }
            },
            onDismiss = onDismissPermanentDeleteDialog,
            confirmTestTag = "world_action_delete_confirm",
        )
    }

    if (showReturnConfirmDialog && !isAvatar && showWorldInventoryActions && rlvaAllowsEdit) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_confirm_return_object_title),
            message = stringResource(R.string.world_confirm_return_object_message, displayName),
            confirmLabel = stringResource(R.string.world_confirm_return_action),
            onConfirm = {
                onDismissReturnConfirmDialog()
                var ok = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        ok = session.returnObject(worldActionRoot.localId)
                    }
                ) {
                    onStatus(
                        if (ok) {
                            context.getString(R.string.world_action_status_return_sent)
                        } else {
                            context.getString(R.string.core_notice_rlva_edit_restricted)
                        },
                    )
                }
            },
            onDismiss = onDismissReturnConfirmDialog,
            confirmTestTag = "world_action_return_confirm",
        )
    }
}
