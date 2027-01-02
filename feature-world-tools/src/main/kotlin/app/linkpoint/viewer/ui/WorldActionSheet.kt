package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Compact contextual 3D object/avatar sheet shown when the resident taps a target in the 3D
 * viewport (or presses Interact via reticle / keyboard / gamepad). Shows object name, owner,
 * distance, and grouped Primary, Build & Inventory, and Danger & Moderation actions (or
 * Interact and Moderation sections for avatars), adapting to all 8 Layout Packs.
 */
@Composable
fun WorldActionSheet(
    host: ViewerHost,
    hit: PickHit,
    avatarComplexity: AvatarComplexityReport?,
    onFocusCamera: (CameraFocusTarget) -> Unit,
    modifier: Modifier = Modifier,
    onOpenBuildStudio: (PickHit, BuildStudioTab) -> Unit = { _, _ -> },
    onOpenSharedMedia: (PickHit, Int) -> Unit = { _, _ -> },
    onScanSign: (PickHit) -> Unit = {},
    onInspectAttachments: (UUID, Long, String) -> Unit = { _, _, _ -> },
    onSelectPick: ((PickHit) -> Unit)? = null,
    onViewInAr: ((PickHit, String, Int?) -> Unit)? = null,
    onUnpackRezzedObject: (SimObject, String?) -> Unit = { target, name -> host.unpackRezzedObject(target, name) },
    onDismiss: () -> Unit,
) {
    val session = host.session
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val isOutfitMutationBusy by session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val capabilities by session.capabilities.collectAsStateWithLifecycle()
    val hasObjectCostCap = !capabilities["GetObjectCost"].isNullOrBlank()
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val isSeated by session.isSeated.collectAsStateWithLifecycle()
    val guestHandoffState by host.guestHandoffState.collectAsStateWithLifecycle()
    val guestHandoffActive = guestHandoffState.active
    val activeGroupId by session.activeGroupId.collectAsStateWithLifecycle()
    val mutedIds by session.mutedIds.collectAsStateWithLifecycle()
    val muteList by session.muteList.collectAsStateWithLifecycle()
    val parcel by session.parcel.collectAsStateWithLifecycle()
    val region by session.region.collectAsStateWithLifecycle()
    val groups by session.groups.collectAsStateWithLifecycle()
    val estateCovenant by session.estateCovenant.collectAsStateWithLifecycle()
    val canModerateParcelAvatars = remember(parcel, region, groups, estateCovenant) {
        session.canModerateParcelAvatars(parcel, region)
    }
    val overrides by host.avatarOverrides.collectAsStateWithLifecycle()
    val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val selfAttachmentRevision by session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || session.rlva.canRez() }
    val quantizedAgentPos by rememberRlvaReachAgentPosition(session.agentPosition)
    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) { rlvaEnabled && !session.rlva.canShowNames() }
    val touchReach = remember(rlvaEnabled, rlvaRestrictions, quantizedAgentPos, obj.localId, hit.worldPoint) { session.queryRlvaTouchReach(localId = obj.localId, position = hit.worldPoint, rlvaEnabled = rlvaEnabled) }
    val touchBlockedByRlva = touchReach.blockedByRlva
    val rlvaAllowsEdit = rememberRlvaAllowsEdit(session, rlvaEnabled, rlvaRestrictions, obj.localId, targetId)
    val commerceRlva = rememberWorldCommerceRlvaUiState(session, rlvaEnabled, rlvaRestrictions)
    val unsitBlockedByRlva = remember(rlvaEnabled, rlvaRestrictions) { rlvaEnabled && !session.rlva.canUnsit() }
    val sitReach = remember(rlvaEnabled, rlvaRestrictions, isSeated, quantizedAgentPos, targetId) { session.queryRlvaSitReach(targetId = targetId, rlvaEnabled = rlvaEnabled) }
    val maxSitDist = sitReach.maxDistanceMeters
    val sitTooFarByRlva = sitReach.blockedByDistance
    val sitBlockedByUnsitRlva = sitReach.blockedByUnsitRestriction
    val sitBlockedByRlva = sitReach.blockedByRlva
    val standBlockedMsg = stringResource(FeatureWorldToolsR.string.world_action_stand_blocked_rlva)
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme

    val liveObj =
        if (!hit.isAvatar && targetId != null) {
            session.scene.findByFullId(targetId) ?: obj
        } else {
            obj
        }
    val mediaFace = if (!hit.isAvatar) SharedMediaLogic.resolveMediaFace(liveObj, hit.faceIndex) else null
    val mediaImpl =
        if (!hit.isAvatar && targetId != null && mediaFace != null) {
            session.mediaImplFor(targetId, mediaFace.faceIndex)
        } else {
            null
        }
    val attachRoot = if (!hit.isAvatar) session.scene.attachmentRoot(obj) else null
    val worldActionRoot =
        if (!hit.isAvatar && attachRoot == null) {
            session.scene.root(obj)?.takeUnless { it.isAvatar } ?: obj
        } else {
            obj
        }
    val buyRootHit =
        if (!hit.isAvatar) {
            resolveLinksetRootHit(session.scene, hit, liveObj)
        } else {
            hit
        }
    val buyRootTargetId = buyRootHit.fullId ?: buyRootHit.obj.fullId
    val scopedPropIds = remember(hit.isAvatar, targetId, obj.fullId, buyRootTargetId, worldActionRoot.fullId) {
        if (hit.isAvatar) {
            emptySet()
        } else {
            buildSet {
                targetId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
                obj.fullId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
                buyRootTargetId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
                worldActionRoot.fullId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            }
        }
    }
    val scopedPropsMap by rememberScopedMapState(session.objectProperties, scopedPropIds)
    val props =
        if (!hit.isAvatar) {
            (targetId?.let { scopedPropsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
        } else {
            null
        }
    val worldActionRootProps =
        if (!hit.isAvatar) {
            if (worldActionRoot.localId != obj.localId) {
                (worldActionRoot.fullId?.let { scopedPropsMap[it] })
                    ?: session.objectPropertiesFor(worldActionRoot.localId, worldActionRoot.fullId)
            } else {
                props
            }
        } else {
            null
        }
    val ownerId = props?.ownerId ?: obj.ownerId
    val creatorId = props?.creatorId
    val isHud = !hit.isAvatar && (
        AttachmentPoint.isHud(obj.attachmentPoint) ||
            (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint))
        )
    val canShowHoverText = remember(rlvaEnabled, rlvaRestrictions, targetId, isHud) {
        !rlvaEnabled || session.rlva.canShowHoverTextForObject(targetId, isHud = isHud)
    }
    val particleOwnerId =
        if (!hit.isAvatar) {
            resolveParticleOwnerId(
                obj = obj,
                liveObj = liveObj,
                attachRoot = attachRoot,
                props = props,
                scene = session.scene,
                selfId = session.selfId,
            )
        } else {
            null
        }
    val canSitTarget = !hit.isAvatar && session.scene.canSitOn(obj) && session.scene.canSitOn(liveObj)
    val showWorldInventoryActions = canPerformWorldObjectInventoryActions(obj, attachRoot)
    val buyTarget =
        if (!hit.isAvatar) {
            resolveEffectiveBuyTarget(
                tappedHit = hit,
                rootHit = buyRootHit,
                tappedProps = props,
                propsMap = scopedPropsMap,
                session = session,
            )
        } else {
            ResolvedBuyTarget(hit = hit, props = null)
        }
    val buyHit = buyTarget.hit
    val buyProps = buyTarget.props
    val buyTargetId = buyHit.fullId ?: buyHit.obj.fullId
    val scopedNameIds = remember(
        targetId,
        obj.fullId,
        buyRootTargetId,
        buyTargetId,
        worldActionRoot.fullId,
        ownerId,
        creatorId,
        particleOwnerId,
    ) {
        buildSet {
            targetId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            obj.fullId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            buyRootTargetId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            buyTargetId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            worldActionRoot.fullId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            ownerId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            creatorId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            particleOwnerId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
        }
    }
    val knownNames by rememberScopedMapState(session.knownNames, scopedNameIds)

    LaunchedEffect(obj.localId, targetId, worldActionRoot.localId, worldActionRoot.fullId, hit.isAvatar, isConnected) {
        if (!isConnected) return@LaunchedEffect
        if (!hit.isAvatar) {
            val _ = runConnectedSessionAction(session) {
                session.requestObjectProperties(obj.localId, targetId)
                if (worldActionRoot.localId != obj.localId) {
                    session.requestObjectProperties(worldActionRoot.localId, worldActionRoot.fullId)
                }
            }
        } else if (targetId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(targetId)
            }
        }
    }
    LaunchedEffect(ownerId, creatorId, particleOwnerId, isConnected) {
        if (!isConnected) return@LaunchedEffect
        if (ownerId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(ownerId)
            }
        }
        if (creatorId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(creatorId)
            }
        }
        if (particleOwnerId != null && particleOwnerId != ownerId && particleOwnerId != creatorId) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(particleOwnerId)
            }
        }
    }

    val unnamedObjectLabel = stringResource(FeatureWorldToolsR.string.world_unnamed_object)
    val nearbyResidentLabel = stringResource(FeatureWorldToolsR.string.world_nearby_resident)
    val touchedObjectMsg = stringResource(FeatureWorldToolsR.string.world_action_touched_object)
    val displayName =
        if (hit.isAvatar) {
            if (hideNames) {
                nearbyResidentLabel
            } else {
                targetId?.let { knownNames[it] }?.takeIf { it.isNotBlank() } ?: nearbyResidentLabel
            }
        } else {
            resolveObjectDisplayName(
                obj,
                props,
                knownNames,
                fallbackLabel = unnamedObjectLabel,
                allowHoverTextFallback = canShowHoverText,
            )
        }
    val ownerName = resolveObjectOwnerName(obj, props, knownNames)
    val particleOwnerName =
        particleOwnerId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
            ?: ownerName.takeUnless { it == "—" }.orEmpty()

    val propsName = props?.name
    val propsDescription = props?.description
    val unpackProgress by host.unpackProgress.collectAsStateWithLifecycle()
    val unpackRunning = unpackProgress is UnpackProgressState.Working
    val uiState = rememberWorldActionSheetUiState(
        hit = hit,
        propsName = propsName,
        propsDescription = propsDescription,
        displayName = displayName,
        initialTrackingUnpack = unpackRunning,
    )
    LaunchedEffect(unpackProgress, uiState.trackingUnpack) {
        if (unpackProgress is UnpackProgressState.Working) {
            uiState.trackingUnpack = true
        }
        if (uiState.trackingUnpack) {
            worldActionUnpackStatusMessage(unpackProgress)?.let { message ->
                uiState.statusMsg = message.asString(context)
            }
        }
    }

    val windowHeightDp = LocalWindowLayoutClass.current.heightDp.dp
    val maxSheetHeight = computeWorldActionSheetMaxHeight(windowHeightDp)

    ThemedToolPanel(
        title = displayName,
        subtitle =
        if (hit.isAvatar) {
            stringResource(FeatureWorldToolsR.string.world_action_sheet_resident_distance, LocaleFormatters.formatDecimal(hit.distance, decimals = 1))
        } else if (props?.isForSale == true) {
            stringResource(
                FeatureWorldToolsR.string.world_action_sheet_object_subtitle_for_sale,
                ownerName,
                LocaleFormatters.formatDecimal(hit.distance, decimals = 1),
                props.salePrice,
                stringResource(formatSaleTypeLabel(props.saleType)),
            )
        } else {
            stringResource(
                FeatureWorldToolsR.string.world_action_sheet_object_subtitle,
                ownerName,
                LocaleFormatters.formatDecimal(hit.distance, decimals = 1),
            )
        },
        accentColor = if (hit.isAvatar) cs.secondary else cs.primary,
        onClose = onDismiss,
        modifier = modifier
            .heightIn(max = maxSheetHeight)
            .testTag("world_action_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "world_action_reconnecting_banner")
            }
            if (canShowHoverText && !obj.text.isNullOrBlank()) {
                Text(
                    text = obj.text.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (hit.isAvatar) {
                if (guestHandoffActive) {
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
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_action_focus"),
                    )
                } else {
                    WorldActionAvatarSections(
                        host = host,
                        hit = hit,
                        targetId = targetId,
                        displayName = displayName,
                        isConnected = isConnected,
                        disconnectedMsg = disconnectedMsg,
                        canModerateParcelAvatars = canModerateParcelAvatars,
                        mutedIds = mutedIds,
                        overrides = overrides,
                        avatarComplexity = avatarComplexity,
                        maxAvatarComplexity = maxAvatarComplexity,
                        commerceRlva = commerceRlva,
                        uiState = uiState,
                        onSelectPick = onSelectPick,
                        onInspectAttachments = onInspectAttachments,
                        onFocusCamera = onFocusCamera,
                        onDismiss = onDismiss,
                    )
                }
            } else {
                WorldActionObjectPrimarySection(
                    host = host,
                    hit = hit,
                    targetId = targetId,
                    displayName = displayName,
                    ownerId = ownerId,
                    ownerName = ownerName,
                    props = props,
                    buyProps = buyProps,
                    mediaFace = mediaFace,
                    mediaImpl = mediaImpl,
                    isConnected = isConnected,
                    isSeated = isSeated,
                    canSitTarget = canSitTarget,
                    touchReach = touchReach,
                    touchBlockedByRlva = touchBlockedByRlva,
                    unsitBlockedByRlva = unsitBlockedByRlva,
                    sitReach = sitReach,
                    maxSitDist = maxSitDist,
                    sitTooFarByRlva = sitTooFarByRlva,
                    sitBlockedByUnsitRlva = sitBlockedByUnsitRlva,
                    sitBlockedByRlva = sitBlockedByRlva,
                    standBlockedMsg = standBlockedMsg,
                    touchedObjectMsg = touchedObjectMsg,
                    disconnectedMsg = disconnectedMsg,
                    commerceRlva = commerceRlva,
                    uiState = uiState,
                    onSelectPick = onSelectPick,
                    onOpenSharedMedia = onOpenSharedMedia,
                    onScanSign = onScanSign,
                    onFocusCamera = onFocusCamera,
                    guestHandoffActive = guestHandoffActive,
                )

                if (!guestHandoffActive) {
                    WorldActionObjectBuildInventorySection(
                        host = host,
                        hit = hit,
                        props = props,
                        worldActionRootProps = worldActionRootProps,
                        ownerId = ownerId,
                        attachRoot = attachRoot,
                        worldActionRoot = worldActionRoot,
                        displayName = displayName,
                        activeGroupId = activeGroupId,
                        isConnected = isConnected,
                        isOutfitMutationBusy = isOutfitMutationBusy,
                        rlvaAllowsEdit = rlvaAllowsEdit,
                        rlvaAllowsRez = rlvaAllowsRez,
                        showWorldInventoryActions = showWorldInventoryActions,
                        unpackRunning = unpackRunning,
                        disconnectedMsg = disconnectedMsg,
                        uiState = uiState,
                        onOpenBuildStudio = onOpenBuildStudio,
                        onUnpackRezzedObject = onUnpackRezzedObject,
                        onDismiss = onDismiss,
                    )

                    WorldActionObjectDangerModerationSection(
                        host = host,
                        hit = hit,
                        targetId = targetId,
                        ownerId = ownerId,
                        ownerName = ownerName,
                        particleOwnerId = particleOwnerId,
                        particleOwnerName = particleOwnerName,
                        attachRoot = attachRoot,
                        displayName = displayName,
                        mutedIds = mutedIds,
                        muteList = muteList,
                        rlvaAllowsEdit = rlvaAllowsEdit,
                        showWorldInventoryActions = showWorldInventoryActions,
                        disconnectedMsg = disconnectedMsg,
                        uiState = uiState,
                        onDismiss = onDismiss,
                    )
                }

                WorldActionObjectDetailsSection(
                    host = host,
                    hit = hit,
                    liveObj = liveObj,
                    targetId = targetId,
                    props = props,
                    ownerId = ownerId,
                    ownerName = ownerName,
                    creatorId = creatorId,
                    mediaFace = mediaFace,
                    mediaImpl = mediaImpl,
                    unnamedObjectLabel = unnamedObjectLabel,
                    isConnected = isConnected,
                    hasObjectCostCap = hasObjectCostCap,
                    uiState = uiState,
                    onOpenBuildStudio = if (guestHandoffActive) { _, _ -> } else onOpenBuildStudio,
                    onViewInAr = if (guestHandoffActive) null else onViewInAr,
                )
            }

            WorldActionSheetInlineDrawersAndStatus(
                host = host,
                hit = hit,
                buyHit = buyHit,
                buyProps = buyProps,
                worldActionRoot = worldActionRoot,
                knownNames = knownNames,
                displayName = displayName,
                unnamedObjectLabel = unnamedObjectLabel,
                commerceRlva = commerceRlva,
                rlvaAllowsEdit = rlvaAllowsEdit,
                showWorldInventoryActions = showWorldInventoryActions,
                disconnectedMsg = disconnectedMsg,
                unpackProgress = unpackProgress,
                uiState = uiState,
                onDismiss = onDismiss,
            )
        }
    }

    WorldActionSheetDialogs(
        host = host,
        hit = hit,
        attachRoot = attachRoot,
        worldActionRoot = worldActionRoot,
        displayName = displayName,
        disconnectedMsg = disconnectedMsg,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        rlvaAllowsEdit = rlvaAllowsEdit,
        rlvaAllowsRez = rlvaAllowsRez,
        showWorldInventoryActions = showWorldInventoryActions,
        selfAttachmentRevision = selfAttachmentRevision,
        uiState = uiState,
        onDismiss = onDismiss,
    )
}

@Stable
class WorldActionSheetUiState(
    initialEditName: String,
    initialEditDesc: String,
    initialTrackingUnpack: Boolean,
    showBackupObjectDialogState: MutableState<Boolean> = mutableStateOf(false),
) {
    var showDetails by mutableStateOf(false)
    var showMoreActions by mutableStateOf(false)
    var showModeration by mutableStateOf(false)
    var showRenderOverride by mutableStateOf(false)
    var showBuildInventory by mutableStateOf(false)
    var showDangerModeration by mutableStateOf(false)
    var showBuyConfirm by mutableStateOf(false)
    var showBackupObjectDialog by showBackupObjectDialogState
    var showDeleteConfirm by mutableStateOf(false)
    var showPermanentDeleteDialog by mutableStateOf(false)
    var showReturnConfirmDialog by mutableStateOf(false)
    var pendingFreezeTarget by mutableStateOf<Pair<UUID, String>?>(null)
    var pendingEjectTarget by mutableStateOf<Pair<UUID, String>?>(null)
    var showDropHudConfirm by mutableStateOf(false)
    var pendingDerenderPermTarget by mutableStateOf<Pair<UUID, AssetBlacklistType>?>(null)
    var showEdit by mutableStateOf(false)
    var editName by mutableStateOf(initialEditName)
    var editDesc by mutableStateOf(initialEditDesc)
    var pendingTeleportPrompt by mutableStateOf<PendingTeleportPrompt?>(null)
    var statusMsg by mutableStateOf<String?>(null)
    var trackingUnpack by mutableStateOf(initialTrackingUnpack)
}

@Composable
fun rememberWorldActionSheetUiState(
    hit: PickHit,
    propsName: String?,
    propsDescription: String?,
    displayName: String,
    initialTrackingUnpack: Boolean,
): WorldActionSheetUiState {
    val showBackupObjectDialogState = rememberSaveable(hit.obj.localId) { mutableStateOf(false) }
    val state = remember(hit, showBackupObjectDialogState) {
        WorldActionSheetUiState(
            initialEditName = propsName?.ifBlank { displayName } ?: displayName,
            initialEditDesc = propsDescription.orEmpty(),
            initialTrackingUnpack = initialTrackingUnpack,
            showBackupObjectDialogState = showBackupObjectDialogState,
        )
    }
    LaunchedEffect(hit, propsName) {
        state.editName = propsName?.ifBlank { displayName } ?: displayName
    }
    LaunchedEffect(hit, propsDescription) {
        state.editDesc = propsDescription.orEmpty()
    }
    return state
}
