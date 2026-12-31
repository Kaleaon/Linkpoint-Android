package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR
import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun AreaSearchBulkActionBar(
    selectedItems: List<AreaSearchItem>,
    isConnected: Boolean,
    buyEnabled: Boolean = isConnected,
    buyDisabledState: String? = null,
    onReturn: () -> Unit,
    onDelete: () -> Unit,
    onTake: () -> Unit,
    onBuy: () -> Unit,
    onEdit: () -> Unit,
    onBlacklist: () -> Unit,
    onMute: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val singleForSale = selectedItems.singleOrNull()?.takeIf { it.isForSale }
    ThemedSurface(
        modifier = Modifier
            .fillMaxWidth()
            .shellOverlayBottomPadding()
            .testTag("area_search_bulk_action_bar"),
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerHigh,
    ) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 6.dp)
                .testTag("area_search_bulk_actions_row"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "return") {
                ThemedButton(
                    onClick = onReturn,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_return"),
                ) {
                    Icon(LinkpointIcons.Action.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(UiComponentsR.string.world_confirm_return_action))
                }
            }
            item(key = "delete") {
                ThemedButton(
                    onClick = onDelete,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_delete"),
                ) {
                    Icon(LinkpointIcons.Action.Trash, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(UiComponentsR.string.world_confirm_delete_action))
                }
            }
            item(key = "take") {
                ThemedButton(
                    onClick = onTake,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_take"),
                ) {
                    Icon(LinkpointIcons.Inventory.Object, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_action_take_chip))
                }
            }
            if (singleForSale != null) {
                item(key = "buy") {
                    ThemedButton(
                        onClick = { if (buyEnabled) onBuy() },
                        enabled = buyEnabled,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                if (!buyEnabled && buyDisabledState != null) {
                                    stateDescription = buyDisabledState
                                }
                            }
                            .testTag("area_search_bulk_buy"),
                    ) {
                        Icon(LinkpointIcons.Inventory.ShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(
                                R.string.commerce_area_search_buy_price,
                                LocaleFormatters.formatLinden(singleForSale.salePrice),
                            ),
                        )
                    }
                }
            }
            item(key = "edit") {
                ThemedButton(
                    onClick = onEdit,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_edit"),
                ) {
                    Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(BuildStudioR.string.world_build_studio_edit))
                }
            }
            item(key = "blacklist") {
                ThemedButton(
                    onClick = onBlacklist,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_blacklist"),
                ) {
                    Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_area_search_bulk_action_blacklist))
                }
            }
            item(key = "mute") {
                ThemedButton(
                    onClick = onMute,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_mute"),
                ) {
                    Icon(LinkpointIcons.Media.VolumeMuted, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.group_mute_chip_label))
                }
            }
        }
    }
}

@Composable
internal fun AreaSearchBulkConfirmDialog(
    pending: PendingAreaSearchBulkAction,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val count = pending.targets.size
    val title = when (pending.action) {
        AreaSearchBulkAction.BUY -> stringResource(
            R.string.commerce_area_search_confirm_buy_title,
            pending.targets.first().name,
        )

        AreaSearchBulkAction.RETURN -> pluralStringResource(R.plurals.world_area_search_confirm_return_title, count, count)

        AreaSearchBulkAction.DELETE -> pluralStringResource(R.plurals.world_area_search_confirm_delete_title, count, count)

        AreaSearchBulkAction.TAKE -> pluralStringResource(R.plurals.world_area_search_confirm_take_title, count, count)

        AreaSearchBulkAction.BLACKLIST -> pluralStringResource(R.plurals.world_area_search_confirm_blacklist_title, count, count)

        AreaSearchBulkAction.MUTE -> pluralStringResource(R.plurals.world_area_search_confirm_mute_title, count, count)
    }
    val message = when (pending.action) {
        AreaSearchBulkAction.RETURN -> pluralStringResource(R.plurals.world_area_search_confirm_return_message, count, count)

        AreaSearchBulkAction.DELETE -> pluralStringResource(R.plurals.world_area_search_confirm_delete_message, count, count)

        AreaSearchBulkAction.TAKE -> pluralStringResource(R.plurals.world_area_search_confirm_take_message, count, count)

        AreaSearchBulkAction.BUY -> {
            val item = pending.targets.first()
            stringResource(
                R.string.commerce_area_search_confirm_buy_message,
                item.name,
                stringResource(formatSaleTypeLabel(item.saleType)),
                LocaleFormatters.formatLinden(item.salePrice),
            )
        }

        AreaSearchBulkAction.BLACKLIST -> pluralStringResource(R.plurals.world_area_search_confirm_blacklist_message, count, count)

        AreaSearchBulkAction.MUTE -> pluralStringResource(R.plurals.world_area_search_confirm_mute_message, count, count)
    }
    val confirmLabel = when (pending.action) {
        AreaSearchBulkAction.BUY -> stringResource(
            R.string.commerce_area_search_buy_price,
            LocaleFormatters.formatLinden(pending.targets.first().salePrice),
        )

        else -> stringResource(pending.action.labelRes)
    }

    if (pending.action.isDestructive) {
        ConfirmDestructiveDialog(
            title = title,
            message = message,
            confirmLabel = confirmLabel,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            confirmTestTag = "area_search_confirm_action",
            dismissTestTag = "area_search_cancel_action",
        )
    } else {
        ThemedDialog(
            title = title,
            onDismissRequest = onDismiss,
            equalWidthButtons = true,
            dismissButton = {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_cancel_action"),
                ) {
                    Text(stringResource(UiComponentsR.string.settings_cache_settings_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = onConfirm,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_confirm_action"),
                ) {
                    Text(confirmLabel)
                }
            },
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** Filters [source] down to entries whose keys are in [ids] so unrelated map updates compare equal. */
internal fun <V> filterMapForIds(
    source: Map<UUID, V>,
    ids: Set<UUID>,
): Map<UUID, V> {
    if (ids.isEmpty() || source.isEmpty()) return emptyMap()
    val result = LinkedHashMap<UUID, V>(ids.size)
    for (id in ids) {
        val value = source[id]
        if (value != null) {
            result[id] = value
        }
    }
    return result
}

/** Collects non-null, non-zero UUIDs for [targetId] and every member of [linksetMembers]. */
internal fun collectInspectedObjectIds(
    targetId: UUID?,
    linksetMembers: List<SimObject>,
): Set<UUID> = buildSet {
    targetId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    for (member in linksetMembers) {
        member.fullId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    }
}

/**
 * Collects only entries for [ids] from [sourceFlow] using upstream [map] and [distinctUntilChanged],
 * avoiding recomposition when unrelated keys update.
 */
@Composable
internal fun <V> rememberScopedMapState(
    sourceFlow: StateFlow<Map<UUID, V>>,
    ids: Set<UUID>,
): State<Map<UUID, V>> {
    val initial = remember(sourceFlow, ids) {
        filterMapForIds(sourceFlow.value, ids)
    }
    val scopedFlow = remember(sourceFlow, ids) {
        sourceFlow.map { filterMapForIds(it, ids) }.distinctUntilChanged()
    }
    return scopedFlow.collectAsStateWithLifecycle(initialValue = initial)
}

@Composable
internal fun AreaSearchInlineInspectContent(
    host: ViewerHost,
    inspectHit: PickHit,
    isConnected: Boolean,
    disconnectedMsg: String,
    teleportStatus: String?,
    sitStandStatus: String?,
    onUpdateStatus: (String?) -> Unit,
    onPerformLocalTeleport: (Vec3) -> Unit,
    onFocusTarget: (CameraFocusTarget) -> Unit,
    onBackToNearby: () -> Unit,
    onRequestBuy: (AreaSearchItem) -> Unit,
    canShowNames: Boolean = true,
    residentFallback: String = "",
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val obj = inspectHit.obj
    val targetId = inspectHit.fullId ?: obj.fullId
    val rlvaAllowsEdit = if (!inspectHit.isAvatar) {
        rememberRlvaAllowsEdit(session, rlvaEnabled, rlvaRestrictions, obj.localId, targetId)
    } else {
        true
    }
    val commerceRlva = rememberWorldCommerceRlvaUiState(session, rlvaEnabled, rlvaRestrictions)
    val liveObj = targetId?.let { session.scene.findByFullId(it) } ?: obj
    val linksetMembers = remember(obj.localId, liveObj, inspectHit.isAvatar) {
        if (inspectHit.isAvatar || liveObj.isAvatar) {
            emptyList()
        } else {
            session.scene.linksetMembers(liveObj)
        }
    }
    val inspectedObjectIds = remember(targetId, linksetMembers) {
        collectInspectedObjectIds(targetId = targetId, linksetMembers = linksetMembers)
    }
    val propsMap by rememberScopedMapState(session.objectProperties, inspectedObjectIds)
    val taskInventoryStates by session.taskInventoryStates.collectAsStateWithLifecycle()
    val mediaFace = SharedMediaLogic.resolveMediaFace(liveObj, inspectHit.faceIndex)
    val mediaImpl = if (targetId != null && mediaFace != null) {
        session.mediaImplFor(targetId, mediaFace.faceIndex)
    } else {
        null
    }
    val props = (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
    val ownerId = (props?.ownerId ?: obj.ownerId)?.takeUnless { it == Messages.NULL_UUID }
    val creatorId = props?.creatorId?.takeUnless { it == Messages.NULL_UUID }
    val groupId = props?.groupId?.takeUnless { it == Messages.NULL_UUID }
    val inspectedNameIds = remember(inspectedObjectIds, ownerId, creatorId, linksetMembers, propsMap) {
        buildSet {
            addAll(inspectedObjectIds)
            ownerId?.let(::add)
            creatorId?.let(::add)
            for (member in linksetMembers) {
                val memberProps = member.fullId?.let { propsMap[it] }
                    ?: session.objectPropertiesFor(member.localId, member.fullId)
                (memberProps?.ownerId ?: member.ownerId)?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
                memberProps?.creatorId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            }
        }
    }
    val inspectedGroupIds = remember(groupId, linksetMembers, propsMap) {
        buildSet {
            groupId?.let(::add)
            for (member in linksetMembers) {
                val memberProps = member.fullId?.let { propsMap[it] }
                    ?: session.objectPropertiesFor(member.localId, member.fullId)
                memberProps?.groupId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            }
        }
    }
    val knownNames by rememberScopedMapState(session.knownNames, inspectedNameIds)
    val knownGroupNames by rememberScopedMapState(session.knownGroupNames, inspectedGroupIds)
    var inspectCostState by remember(obj.localId, targetId) {
        mutableStateOf<ResourceLoadState<ObjectCostData>?>(
            liveObj.costData?.let { ResourceLoadState.Loaded(it) },
        )
    }
    var showDerenderPermConfirm by remember(obj.localId, targetId) { mutableStateOf(false) }

    fun refreshInspectCost() {
        val id = targetId ?: return
        val _ = scope.launch {
            inspectCostState = ResourceLoadState.Loading
            inspectCostState = try {
                session.requestObjectCostResult(id).toResourceLoadState(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ResourceLoadState.Error(e.toUserFacingError(context))
            }
        }
    }

    LaunchedEffect(obj.localId, targetId, isConnected) {
        session.requestObjectProperties(obj.localId, targetId)
        if (targetId != null && isConnected) {
            inspectCostState = ResourceLoadState.Loading
            inspectCostState = try {
                session.requestObjectCostResult(targetId).toResourceLoadState(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ResourceLoadState.Error(e.toUserFacingError(context))
            }
            try {
                session.requestTaskInventory(obj.localId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Task inventory may be unavailable for non-modifiable objects.
            }
        }
    }
    LaunchedEffect(ownerId, creatorId, groupId) {
        if (ownerId != null) session.requestAgentName(ownerId)
        if (creatorId != null) session.requestAgentName(creatorId)
        if (groupId != null) session.requestGroupNames(listOf(groupId))
    }

    val effectiveResidentFallback = residentFallback.ifBlank { stringResource(ViewerHostR.string.notif_fallback_resident) }
    val isInspectSelfAvatar = inspectHit.isAvatar && targetId == session.selfId
    val isOwnerSelf = ownerId != null && ownerId == session.selfId
    val isCreatorSelf = creatorId != null && creatorId == session.selfId
    val rawOwnerName = resolveObjectOwnerName(obj, props, knownNames)
    val ownerName = if (canShowNames || isOwnerSelf) {
        rawOwnerName
    } else {
        effectiveResidentFallback
    }
    val rawCreatorName = creatorId?.let { id -> knownNames[id]?.takeIf { it.isNotBlank() } }
    val creatorName = if (canShowNames || isCreatorSelf) {
        rawCreatorName ?: "—"
    } else if (creatorId != null) {
        effectiveResidentFallback
    } else {
        "—"
    }
    val groupName = groupId?.let { id -> knownGroupNames[id]?.takeIf { it.isNotBlank() } }
    val inspectDisplayName = if (inspectHit.isAvatar && !isInspectSelfAvatar && !canShowNames) {
        effectiveResidentFallback
    } else {
        resolveObjectDisplayName(obj, props, knownNames)
    }
    val primCount = remember(liveObj, linksetMembers) {
        if (liveObj.isAvatar) 0 else linksetMembers.size.coerceAtLeast(1)
    }
    val loadedTaskItems = (targetId?.let { taskInventoryStates[it] } as? TaskInventoryLoadState.Loaded)?.items
    val scripts = remember(loadedTaskItems) { loadedTaskItems?.filter { it.isScript } }
    val touchLabel = props?.touchName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.world_area_search_action_touch)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .compactChromeAdaptiveVerticalScroll()
            .testTag("area_search_inspect_panel"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = onBackToNearby,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("area_search_inspect_back"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.Back,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_area_search_back_to_nearby))
            }
        }

        if (!inspectHit.isAvatar && !rlvaAllowsEdit) {
            BuildStudioRlvaEditBlockedBanner()
        }

        ObjectInspectorHeroCard(
            displayName = inspectDisplayName,
            objectId = targetId,
            touchLabel = touchLabel,
            payEnabled = targetId != null && !isInspectSelfAvatar && commerceRlva.canPay,
            payDisabledState = commerceRlva.payBlockedMessage,
            resetScriptsEnabled = targetId != null && !inspectHit.isAvatar && rlvaAllowsEdit,
            derenderEnabled = targetId != null && !isInspectSelfAvatar,
            canTeleport = !isInspectSelfAvatar,
            canOpenOwnerProfile = ownerId != null,
            salePrice = if (props?.isForSale == true && !inspectHit.isAvatar) props.salePrice else null,
            buyEnabled = isConnected && commerceRlva.canBuy,
            buyDisabledState = commerceRlva.buyBlockedMessage,
            onUuidCopied = onUpdateStatus,
            onTouch = {
                if (runConnectedSessionAction(session, disconnectedMsg, onUpdateStatus) {
                        val _ = session.touchObject(
                            obj.localId,
                            inspectHit.faceIndex,
                            inspectHit.worldPoint,
                            inspectHit.uv,
                            inspectHit.st,
                            inspectHit.normal,
                            inspectHit.binormal,
                        )
                    }
                ) {
                    onUpdateStatus(null)
                }
            },
            onPay = {
                val fid = targetId ?: return@ObjectInspectorHeroCard
                ObjectInspectorActions.openPaymentModal(
                    host = host,
                    targetId = fid,
                    displayName = inspectDisplayName,
                    localId = obj.localId,
                    isAvatar = inspectHit.isAvatar,
                    ownerId = ownerId,
                )
            },
            onResetScripts = {
                val fid = targetId ?: return@ObjectInspectorHeroCard
                val outcome = ObjectInspectorActions.resetScripts(
                    session = session,
                    context = context,
                    targetId = fid,
                    scripts = scripts.orEmpty(),
                    disconnectedMsg = disconnectedMsg,
                )
                onUpdateStatus(outcome.message)
            },
            onDerenderTemporary = {
                val fid = targetId ?: return@ObjectInspectorHeroCard
                ObjectInspectorActions.derenderTemporary(
                    host = host,
                    context = context,
                    targetId = fid,
                    displayName = inspectDisplayName,
                    isAvatar = inspectHit.isAvatar,
                )?.let { onUpdateStatus(it.message) }
            },
            onDerenderPermanent = { showDerenderPermConfirm = true },
            onTeleport = { onPerformLocalTeleport(inspectHit.worldPoint) },
            onFocus = {
                onFocusTarget(
                    ObjectInspectorActions.buildCameraFocusTarget(
                        fallbackPosition = inspectHit.worldPoint,
                        localId = obj.localId,
                        fullId = targetId,
                        displayName = inspectDisplayName,
                    ),
                )
            },
            onOwnerProfile = {
                ObjectInspectorActions.openOwnerProfile(host, ownerId, ownerName)
            },
            onBuy = {
                if (props?.isForSale == true && !inspectHit.isAvatar) {
                    onRequestBuy(
                        AreaSearchItem(
                            localId = obj.localId,
                            fullId = targetId,
                            name = inspectDisplayName,
                            hoverText = obj.text,
                            ownerName = ownerName,
                            isAvatar = false,
                            isAttachment = false,
                            isScripted = (obj.updateFlags and 0x00000004L) != 0L,
                            isLight = obj.isLight,
                            worldPos = inspectHit.worldPoint,
                            distanceMeters = inspectHit.distance,
                            saleType = props.saleType,
                            salePrice = props.salePrice,
                            isForSale = true,
                            primCount = primCount,
                            ownerId = ownerId,
                        ),
                    )
                }
            },
        )

        teleportStatus?.let { status ->
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall,
                color = cs.error,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("area_search_teleport_status"),
            )
        }
        sitStandStatus?.let { status ->
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("area_search_inspect_status"),
            )
        }

        val unnamedObjectLabel = stringResource(InventoryR.string.world_unnamed_object)
        val inspectLinksetParts = rememberLinksetInspectorParts(
            session = session,
            liveObj = liveObj,
            isAvatar = inspectHit.isAvatar,
            propsMap = propsMap,
            knownNames = knownNames,
            knownGroupNames = knownGroupNames,
            unnamedLabel = unnamedObjectLabel,
        )
        val inspectLinksetPropsLoader = rememberLinksetPartsPropertyLoader(
            session = session,
            isConnected = isConnected,
            objectKey = obj.localId to targetId,
        )
        ObjectDetailsSummary(
            hit = inspectHit,
            props = props,
            ownerName = ownerName,
            creatorName = creatorName,
            mediaFace = mediaFace,
            mediaImpl = mediaImpl,
            costState = inspectCostState,
            onRefreshCost = ::refreshInspectCost,
            compactSingleColumn = false,
            primCount = primCount,
            scriptCount = scripts?.size,
            groupName = groupName,
            linksetParts = inspectLinksetParts,
            onOpenProfile = { id, name -> host.openProfile(id, name) },
            onRequestLinksetPartProperties = inspectLinksetPropsLoader,
        )
    }

    if (showDerenderPermConfirm && targetId != null) {
        ConfirmDestructiveDialog(
            title = stringResource(UiComponentsR.string.world_confirm_derender_perm_title),
            message = stringResource(UiComponentsR.string.world_confirm_derender_perm_message, inspectDisplayName),
            confirmLabel = stringResource(UiComponentsR.string.world_confirm_derender_perm_action),
            onConfirm = {
                showDerenderPermConfirm = false
                ObjectInspectorActions.derenderPermanent(
                    host = host,
                    context = context,
                    targetId = targetId,
                    displayName = inspectDisplayName,
                    isAvatar = inspectHit.isAvatar,
                )?.let { onUpdateStatus(it.message) }
            },
            onDismiss = { showDerenderPermConfirm = false },
            confirmTestTag = "area_search_inspect_derender_perm_confirm",
        )
    }
}

@Composable
internal fun AreaSearchResultRow(
    item: AreaSearchItem,
    isBeaconActive: Boolean,
    selectMode: Boolean = false,
    isSelectable: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    onToggleBeacon: () -> Unit,
    onFocus: () -> Unit,
    onTouch: () -> Unit,
    onTeleport: (() -> Unit)? = null,
    onBuy: (() -> Unit)? = null,
    buyEnabled: Boolean = true,
    buyDisabledState: String? = null,
    onPinWishlist: (() -> Unit)? = null,
    onOpenProfile: (() -> Unit)? = null,
    onPay: (() -> Unit)? = null,
    payEnabled: Boolean = true,
    payDisabledState: String? = null,
    isSeatedOnItem: Boolean = false,
    onSit: (() -> Unit)? = null,
    onStand: (() -> Unit)? = null,
    onInspect: (() -> Unit)? = null,
    onTake: (() -> Unit)? = null,
    onDerez: (() -> Unit)? = null,
    canShowNames: Boolean = true,
    canShowLocation: Boolean = true,
    selfId: UUID? = null,
    residentFallback: String = "",
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    val effectiveResidentFallback = residentFallback.ifBlank { stringResource(ViewerHostR.string.notif_fallback_resident) }
    val isSelfAvatar = item.isAvatar && selfId != null && item.fullId == selfId
    val isOwnerSelf = !item.isAvatar && selfId != null && item.ownerId == selfId
    val displayName = if (item.isAvatar && !isSelfAvatar && !canShowNames) {
        effectiveResidentFallback
    } else {
        item.name
    }
    val displayOwnerName = item.ownerName?.let { rawOwner ->
        PrivacyShieldPolicy.redactName(
            rawName = rawOwner,
            hideNames = !canShowNames && !isOwnerSelf,
            fallback = effectiveResidentFallback,
        )
    }
    val displayCreatorName = item.creatorName?.let { rawCreator ->
        PrivacyShieldPolicy.redactName(
            rawName = rawCreator,
            hideNames = !canShowNames,
            fallback = effectiveResidentFallback,
        )
    }
    val spatialSummary = PrivacyShieldPolicy.redactSpatialSummary(
        rawSummary = formatAreaSearchSpatialSummary(
            bearingDegrees = item.bearingDegrees,
            altitudeDeltaMeters = item.altitudeDeltaMeters,
            worldPos = item.worldPos,
        ),
        hideLocation = !canShowLocation,
    )
    val inspectAction = if (!item.isAvatar) onInspect else null
    val hasOverflowActions = onOpenProfile != null || onPay != null
    val focusLabel = stringResource(R.string.world_area_search_action_focus)
    val trackLabel = stringResource(
        if (isBeaconActive) R.string.world_area_search_action_clear_beacon else R.string.world_area_search_action_track,
    )
    val teleportLabel = stringResource(R.string.world_area_search_action_teleport)
    val touchLabel = stringResource(R.string.world_area_search_action_touch)
    val sitLabel = stringResource(R.string.world_area_search_action_sit)
    val standLabel = stringResource(R.string.world_area_search_action_stand)
    val moreLabel = stringResource(UiComponentsR.string.world_area_search_action_more)
    val inspectLabel = stringResource(ViewerHostR.string.world_area_search_action_inspect_short)
    val takeLabel = stringResource(R.string.world_action_take_chip)
    val derezLabel = stringResource(R.string.world_area_search_action_derez)
    val profileLabel = stringResource(
        if (item.isAvatar) R.string.world_area_search_action_resident_profile else R.string.world_area_search_action_owner_profile,
    )
    val payLabel = stringResource(R.string.world_area_search_action_pay)
    val buyUnavailableLabel = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val selectActionLabel = stringResource(
        if (isSelected) R.string.world_area_search_action_deselect else UiComponentsR.string.settings_parcel_bounds_select_mode,
    )
    val avatarTagLabel = stringResource(WorldToolsR.string.world_sound_explorer_category_avatar)
    val attachmentTagLabel = stringResource(R.string.radar_object_attachment)
    val scriptedTagLabel = stringResource(R.string.world_area_search_scripted)
    val lightTagLabel = stringResource(R.string.radar_object_light)
    val tempBadgeLabel = stringResource(R.string.world_area_search_badge_temp)
    val phantomBadgeLabel = stringResource(R.string.world_area_search_badge_phantom)
    val physicalBadgeLabel = stringResource(R.string.world_area_search_badge_physical)
    val primLabel = if (!item.isAvatar) {
        pluralStringResource(R.plurals.world_area_search_prim_count, item.primCount, item.primCount)
    } else {
        null
    }
    val landImpactLabel = item.landImpact?.let { li ->
        stringResource(R.string.world_area_search_land_impact_short, li)
    }
    val groupTagLabel = item.groupName?.let { stringResource(R.string.world_area_search_tag_group, it) }
    val creatorTagLabel = displayCreatorName?.let { stringResource(SocialR.string.social_info_by_sender, it) }
    val leadingIcon = when {
        item.isAvatar -> LinkpointIcons.Avatar.ResidentRound
        item.isLight -> LinkpointIcons.World.LightSource
        item.isScripted -> LinkpointIcons.Inventory.LslScript
        item.isAttachment -> LinkpointIcons.Inventory.Object
        else -> LinkpointIcons.World.Object3d
    }
    val leadingIconTint = when {
        item.isAvatar -> cs.secondary
        item.isScripted -> cs.primary
        item.isLight -> cs.tertiary
        else -> cs.onSurfaceVariant
    }

    ThemedSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("area_search_row_${item.localId}"),
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = when {
            isSelected -> cs.themedSubtleContainerTint(ContainerTone.SECONDARY)
            isBeaconActive -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
            else -> cs.surfaceContainerLow
        },
        borderColor = when {
            isSelected -> cs.secondary
            isBeaconActive -> cs.primary
            else -> null
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (selectMode && isSelectable && onToggleSelect != null) {
                    Box(
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ThemedCheckbox(
                            checked = isSelected,
                            onCheckedChange = { onToggleSelect() },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics {
                                    contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                        selectActionLabel,
                                        displayName,
                                    )
                                }
                                .testTag("area_search_select_checkbox_${item.localId}"),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .padding(top = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = leadingIconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (canShowLocation) {
                            ThemedStatusBadge(
                                label = LocaleFormatters.formatMeters(item.distanceMeters),
                                tone = if (isBeaconActive) StatusBadgeTone.PRIMARY else StatusBadgeTone.NEUTRAL,
                                modifier = Modifier.testTag("area_search_distance_${item.localId}"),
                            )
                        }
                    }

                    val subtitleParts = buildList {
                        if (item.isAvatar) {
                            add(avatarTagLabel)
                        } else {
                            displayOwnerName?.let { add(it) }
                            primLabel?.let { add(it) }
                            landImpactLabel?.let { add(it) }
                            if (item.isAttachment) add(attachmentTagLabel)
                            if (item.isLight) add(lightTagLabel)
                            groupTagLabel?.let { add(it) }
                            creatorTagLabel?.let { add(it) }
                        }
                    }.joinToString(" · ")
                    if (subtitleParts.isNotEmpty()) {
                        Text(
                            text = subtitleParts,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        spatialSummary?.let { summary ->
                            ThemedStatusBadge(
                                label = summary,
                                tone = StatusBadgeTone.NEUTRAL,
                                modifier = Modifier.testTag("area_search_spatial_${item.localId}"),
                            )
                        }
                        if (item.isScripted) {
                            ThemedStatusBadge(
                                label = scriptedTagLabel,
                                icon = LinkpointIcons.Inventory.LslScript,
                                tone = StatusBadgeTone.PRIMARY,
                                modifier = Modifier.testTag("area_search_scripted_badge_${item.localId}"),
                            )
                        }
                        if (item.isTemporary) {
                            ThemedStatusBadge(
                                label = tempBadgeLabel,
                                tone = StatusBadgeTone.WARNING,
                                modifier = Modifier.testTag("area_search_temp_badge_${item.localId}"),
                            )
                        }
                        if (item.isPhantom) {
                            ThemedStatusBadge(
                                label = phantomBadgeLabel,
                                tone = StatusBadgeTone.NEUTRAL,
                                modifier = Modifier.testTag("area_search_phantom_badge_${item.localId}"),
                            )
                        }
                        if (item.isPhysical) {
                            ThemedStatusBadge(
                                label = physicalBadgeLabel,
                                tone = StatusBadgeTone.PRIMARY,
                                modifier = Modifier.testTag("area_search_physical_badge_${item.localId}"),
                            )
                        }
                    }

                    if (item.isForSale && !item.isAvatar) {
                        Text(
                            text = stringResource(
                                R.string.commerce_area_search_sale_badge,
                                LocaleFormatters.formatLinden(item.salePrice),
                                stringResource(formatSaleTypeLabel(item.saleType)),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("area_search_sale_badge_${item.localId}"),
                        )
                    }
                    if (!item.description.isNullOrBlank()) {
                        Text(
                            text = item.description.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!item.hoverText.isNullOrBlank()) {
                        Text(
                            text = item.hoverText.orEmpty().replace('\n', ' '),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (hasOverflowActions) {
                    Box {
                        ThemedEntityIconButton(
                            icon = LinkpointIcons.Action.MoreVertical,
                            actionLabel = moreLabel,
                            entityName = displayName,
                            tint = contentCs.onSurfaceVariant,
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("area_search_more_${item.localId}"),
                        )
                        ThemedDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            if (onOpenProfile != null) {
                                ThemedDropdownMenuItem(
                                    text = { Text(profileLabel) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = LinkpointIcons.Avatar.Profile,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenProfile()
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("area_search_profile_btn"),
                                )
                            }
                            if (onPay != null) {
                                ThemedDropdownMenuItem(
                                    text = { Text(payLabel, color = if (payEnabled) contentCs.primary else contentCs.onSurfaceVariant) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = LinkpointIcons.World.PayLinden,
                                            contentDescription = null,
                                            tint = if (payEnabled) contentCs.primary else contentCs.onSurfaceVariant,
                                        )
                                    },
                                    enabled = payEnabled,
                                    stateDescription = if (payEnabled) null else payDisabledState,
                                    onClick = {
                                        if (payEnabled) {
                                            menuExpanded = false
                                            onPay()
                                        }
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("area_search_pay_btn_${item.localId}"),
                                )
                            }
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (!item.isAvatar) {
                    ThemedChip(
                        label = touchLabel,
                        icon = LinkpointIcons.Action.TouchInteract,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(touchLabel, displayName),
                        onClick = onTouch,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_touch_${item.localId}"),
                    )
                }
                if (!item.isAvatar && isSeatedOnItem && onStand != null) {
                    ThemedChip(
                        label = standLabel,
                        icon = LinkpointIcons.Avatar.SitTarget,
                        active = true,
                        accent = contentCs.tertiary,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(standLabel, displayName),
                        onClick = onStand,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_stand_${item.localId}"),
                    )
                } else if (!item.isAvatar && !item.isAttachment && onSit != null) {
                    ThemedChip(
                        label = sitLabel,
                        icon = LinkpointIcons.Avatar.SitTarget,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(sitLabel, displayName),
                        onClick = onSit,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_sit_${item.localId}"),
                    )
                }
                if (inspectAction != null) {
                    ThemedChip(
                        label = inspectLabel,
                        icon = LinkpointIcons.Action.Search,
                        accent = contentCs.primary,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(inspectLabel, displayName),
                        onClick = inspectAction,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_inspect_${item.localId}"),
                    )
                }
                ThemedChip(
                    label = trackLabel,
                    icon = LinkpointIcons.World.Compass,
                    active = isBeaconActive,
                    checked = isBeaconActive,
                    accent = contentCs.primary,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(trackLabel, displayName),
                    onClick = onToggleBeacon,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_beacon_${item.localId}"),
                )
                ThemedChip(
                    label = focusLabel,
                    icon = LinkpointIcons.World.FocusCamera,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(focusLabel, displayName),
                    onClick = onFocus,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                if (onTeleport != null) {
                    ThemedChip(
                        label = teleportLabel,
                        icon = LinkpointIcons.World.LocationPlace,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(teleportLabel, displayName),
                        onClick = onTeleport,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_teleport_${item.localId}"),
                    )
                }
                if (onBuy != null && !item.isAvatar && item.isForSale) {
                    val buyLabel = stringResource(
                        R.string.commerce_area_search_buy_price,
                        LocaleFormatters.formatLinden(item.salePrice),
                    )
                    ThemedChip(
                        label = buyLabel,
                        icon = LinkpointIcons.Inventory.ShoppingCart,
                        active = buyEnabled,
                        enabled = buyEnabled,
                        stateDescription = if (buyEnabled) null else (buyDisabledState ?: buyUnavailableLabel),
                        accent = contentCs.tertiary,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(buyLabel, displayName),
                        onClick = { if (buyEnabled) onBuy() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_buy_${item.localId}"),
                    )
                }
                if (onPinWishlist != null && !item.isAvatar && item.isForSale) {
                    val pinLabel = stringResource(InventoryR.string.commerce_wishlist_pin_action)
                    ThemedChip(
                        label = pinLabel,
                        icon = LinkpointIcons.World.BookmarkAdd,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(pinLabel, displayName),
                        onClick = onPinWishlist,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_pin_wishlist_${item.localId}"),
                    )
                }
                if (onTake != null && !item.isAvatar) {
                    ThemedChip(
                        label = takeLabel,
                        icon = LinkpointIcons.Inventory.Object,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(takeLabel, displayName),
                        onClick = onTake,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_take_${item.localId}"),
                    )
                }
                if (onDerez != null && !item.isAvatar) {
                    ThemedChip(
                        label = derezLabel,
                        icon = LinkpointIcons.Action.Trash,
                        accent = contentCs.error,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(derezLabel, displayName),
                        onClick = onDerez,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_derez_${item.localId}"),
                    )
                }
            }
        }
    }
}

/**
 * Resolves the root object `localId` that the local avatar is currently seated on, or `null` when
 * standing, ground-sitting (`parentId == 0`), or not present in [scene].
 */
internal fun resolveSeatedObjectLocalId(
    scene: SceneStore,
    selfId: UUID?,
    isSeated: Boolean,
): Long? {
    if (!isSeated || selfId == null) return null
    val selfObj = scene.findByFullId(selfId) ?: return null
    val seatParentId = selfObj.parentId
    if (seatParentId == 0L) return null
    var currentId = seatParentId
    var hops = 0
    while (hops < 32) {
        val parent = scene.get(currentId)?.parentId ?: 0L
        if (parent == 0L || parent == currentId) break
        currentId = parent
        hops++
    }
    return currentId
}
