package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPickResolver
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.viewer.uistate.R as UiStateR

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
    val ctx = LocalContext.current
    val session = host.session
    val scope = rememberCoroutineScope()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val isOutfitMutationBusy by session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val capabilities by session.capabilities.collectAsStateWithLifecycle()
    val hasObjectCostCap = !capabilities["GetObjectCost"].isNullOrBlank()
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val isSeated by session.isSeated.collectAsStateWithLifecycle()
    val activeGroupId by session.activeGroupId.collectAsStateWithLifecycle()
    val propsMap by session.objectProperties.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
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
    val standBlockedMsg = stringResource(WorldToolsR.string.world_action_stand_blocked_rlva)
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
    val props =
        if (!hit.isAvatar) {
            (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
        } else {
            null
        }
    val ownerId = props?.ownerId ?: obj.ownerId
    val creatorId = props?.creatorId
    val attachRoot = if (!hit.isAvatar) session.scene.attachmentRoot(obj) else null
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
    val worldActionRoot =
        if (!hit.isAvatar && attachRoot == null) {
            session.scene.root(obj)?.takeUnless { it.isAvatar } ?: obj
        } else {
            obj
        }
    val showWorldInventoryActions = canPerformWorldObjectInventoryActions(obj, attachRoot)
    val buyHit =
        if (!hit.isAvatar) {
            resolveLinksetRootHit(session.scene, hit, liveObj)
        } else {
            hit
        }
    val buyProps =
        if (!hit.isAvatar) {
            resolveEffectiveBuyProps(
                buyHit = buyHit,
                tappedLocalId = obj.localId,
                tappedProps = props,
                propsMap = propsMap,
                session = session,
            )
        } else {
            null
        }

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

    val unnamedObjectLabel = stringResource(InventoryR.string.world_unnamed_object)
    val nearbyResidentLabel = stringResource(InventoryR.string.world_nearby_resident)
    val touchedObjectMsg = stringResource(R.string.world_action_touched_object)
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

    var showDetails by remember(hit) { mutableStateOf(false) }
    var showMoreActions by remember(hit) { mutableStateOf(false) }
    var showModeration by remember(hit) { mutableStateOf(false) }
    var showRenderOverride by remember(hit) { mutableStateOf(false) }
    var showBuildInventory by remember(hit) { mutableStateOf(false) }
    var showDangerModeration by remember(hit) { mutableStateOf(false) }
    var showBuyConfirm by remember(hit) { mutableStateOf(false) }
    var showBackupObjectDialog by remember(hit) { mutableStateOf(false) }
    var showDeleteConfirm by remember(hit) { mutableStateOf(false) }
    var showPermanentDeleteDialog by remember(hit) { mutableStateOf(false) }
    var showReturnConfirmDialog by remember(hit) { mutableStateOf(false) }
    var pendingFreezeTarget by remember(hit) { mutableStateOf<Pair<UUID, String>?>(null) }
    var pendingEjectTarget by remember(hit) { mutableStateOf<Pair<UUID, String>?>(null) }
    var showDropHudConfirm by remember(hit) { mutableStateOf(false) }
    var pendingDerenderPermTarget by remember(hit) { mutableStateOf<Pair<UUID, AssetBlacklistType>?>(null) }
    var showEdit by remember(hit) { mutableStateOf(false) }
    var editName by remember(hit, props?.name) { mutableStateOf(props?.name?.ifBlank { displayName } ?: displayName) }
    var editDesc by remember(hit, props?.description) { mutableStateOf(props?.description.orEmpty()) }
    var pendingTeleportPrompt by remember(hit) { mutableStateOf<PendingTeleportPrompt?>(null) }
    var statusMsg by remember(hit) { mutableStateOf<String?>(null) }
    val unpackProgress by host.unpackProgress.collectAsStateWithLifecycle()
    val unpackRunning = unpackProgress is UnpackProgressState.Working
    var trackingUnpack by remember(hit) { mutableStateOf(unpackProgress is UnpackProgressState.Working) }
    LaunchedEffect(unpackProgress, trackingUnpack) {
        if (unpackProgress is UnpackProgressState.Working) {
            trackingUnpack = true
        }
        if (trackingUnpack) {
            worldActionUnpackStatusMessage(unpackProgress)?.let { message ->
                statusMsg = message.asString(context)
            }
        }
    }

    val windowHeightDp = LocalWindowLayoutClass.current.heightDp.dp
    val maxSheetHeight = computeWorldActionSheetMaxHeight(windowHeightDp)

    ThemedToolPanel(
        title = displayName,
        subtitle =
        if (hit.isAvatar) {
            stringResource(R.string.world_action_sheet_resident_distance, LocaleFormatters.formatDecimal(hit.distance, decimals = 1))
        } else if (props?.isForSale == true) {
            stringResource(
                R.string.world_action_sheet_object_subtitle_for_sale,
                ownerName,
                LocaleFormatters.formatDecimal(hit.distance, decimals = 1),
                props.salePrice,
                stringResource(formatSaleTypeLabel(props.saleType)),
            )
        } else {
            stringResource(
                R.string.world_action_sheet_object_subtitle,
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
                val pickedAttachmentHit = hit.sourceAttachmentHit
                if (pickedAttachmentHit != null && onSelectPick != null) {
                    ThemedChip(
                        label = stringResource(R.string.world_action_inspect_picked_attachment),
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
                                label = stringResource(R.string.world_minimap_callout_im),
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
                                label = stringResource(R.string.social_profile_extras_offer_tp),
                                icon = LinkpointIcons.World.TravelExplore,
                                onClick = {
                                    pendingTeleportPrompt = PendingTeleportPrompt(targetId, displayName, TeleportMessageMode.OFFER, session.friends.value.any { it.id == targetId })
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_offer_tp"),
                            )
                        }
                        add {
                            ThemedChip(
                                label = stringResource(UiComponentsR.string.social_profile_extras_add_friend),
                                icon = LinkpointIcons.Avatar.AddFriend,
                                onClick = {
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            session.sendFriendRequest(targetId)
                                        }
                                    ) {
                                        statusMsg = context.getString(R.string.world_action_status_friend_request_sent)
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_add_friend"),
                            )
                        }
                        if (targetId != session.selfId) {
                            add {
                                ThemedChip(
                                    label = stringResource(R.string.world_action_inspect_attachments),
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
                            label = stringResource(R.string.world_shared_media_action_focus),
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
                                label = stringResource(R.string.world_area_search_action_pay),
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
                            label = stringResource(R.string.world_world_action_beacon),
                            icon = LinkpointIcons.World.Compass,
                            onClick = {
                                host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                                statusMsg = context.getString(R.string.world_action_status_beacon_set)
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_beacon"),
                        )
                    }
                    add { WorldActionTextureRefreshChip(host, obj, isConnected, disconnectedMsg) { statusMsg = it } }
                }
                val topAvatarActions = avatarPrimaryActions.take(MAX_PRIMARY_ACTIONS)
                val overflowAvatarActions = avatarPrimaryActions.drop(MAX_PRIMARY_ACTIONS)

                ThemedSectionTitle(stringResource(R.string.world_action_section_interact))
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
                        title = stringResource(R.string.world_action_section_more_actions),
                        icon = LinkpointIcons.Nav.MoreOverflow,
                        count = overflowAvatarActions.size,
                        expanded = showMoreActions,
                        onToggle = { showMoreActions = !showMoreActions },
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
                        title = stringResource(R.string.world_action_section_moderation),
                        icon = LinkpointIcons.System.PermissionsShield,
                        count = if (canModerateParcelAvatars) 6 else 4,
                        expanded = showModeration,
                        onToggle = { showModeration = !showModeration },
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
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            if (isMuted) {
                                                session.unmuteEntity(targetId, displayName)
                                            } else {
                                                session.muteEntity(targetId, displayName, isObject = false)
                                            }
                                        }
                                    ) {
                                        statusMsg = context.getString(if (isMuted) R.string.world_action_resident_unblocked else R.string.world_action_resident_blocked)
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_mute"),
                            )
                            ThemedChip(
                                label = stringResource(UiComponentsR.string.world_action_derender_temp),
                                icon = LinkpointIcons.Action.VisibilityOff,
                                onClick = {
                                    if (host.derenderTemporary(targetId, displayName, AssetBlacklistType.AVATAR)) {
                                        onDismiss()
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_derender_temp"),
                            )
                            ThemedChip(
                                label = stringResource(R.string.world_action_derender_perm),
                                icon = LinkpointIcons.Action.VisibilityOff,
                                accent = cs.error,
                                onClick = {
                                    pendingDerenderPermTarget = targetId to AssetBlacklistType.AVATAR
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_derender_perm"),
                            )
                            if (canModerateParcelAvatars) {
                                ThemedChip(
                                    label = stringResource(UiComponentsR.string.radar_action_freeze),
                                    icon = LinkpointIcons.Action.ScrollFreeze,
                                    accent = cs.error,
                                    enabled = isConnected,
                                    onClick = {
                                        pendingFreezeTarget = targetId to displayName
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_freeze"),
                                )
                                ThemedChip(
                                    label = stringResource(SocialR.string.group_action_eject),
                                    icon = LinkpointIcons.System.Logout,
                                    accent = cs.error,
                                    enabled = isConnected,
                                    onClick = {
                                        pendingEjectTarget = targetId to displayName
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
                        showRenderOverride = showRenderOverride,
                        onToggleRenderOverride = { showRenderOverride = !showRenderOverride },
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
            } else {
                val wearingAvatarHit = AttachmentPickResolver.toWearingAvatarHit(hit)
                if (wearingAvatarHit != null && onSelectPick != null) {
                    ThemedChip(
                        label = stringResource(R.string.world_action_resident_actions),
                        icon = LinkpointIcons.Avatar.Profile,
                        accent = cs.secondary,
                        onClick = { onSelectPick(wearingAvatarHit) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_action_resident_actions"),
                    )
                }
                val touchLabel = props?.touchName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.world_action_touch_fallback)
                val sitLabel = props?.sitName?.takeIf { it.isNotBlank() } ?: stringResource(WorldToolsR.string.world_world_sit)

                if (mediaFace != null) {
                    WorldActionSharedMediaBanner(
                        mediaFace = mediaFace,
                        mediaImpl = mediaImpl,
                        onOpen = { onOpenSharedMedia(hit, mediaFace.faceIndex) },
                    )
                }

                val objectPrimaryActions = buildList<@Composable () -> Unit> {
                    if (mediaFace != null) {
                        add {
                            ThemedChip(
                                label = stringResource(UiComponentsR.string.world_shared_media_chip_label),
                                icon = LinkpointIcons.Media.OndemandVideo,
                                active = true,
                                accent = cs.primary,
                                onClick = { onOpenSharedMedia(hit, mediaFace.faceIndex) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_media"),
                            )
                        }
                    }
                    add {
                        var touchHeld by remember(obj.localId, hit.faceIndex) { mutableStateOf(false) }
                        val releaseHeldTouch = {
                            if (touchHeld) {
                                touchHeld = false
                                val _ = session.endTouchObject(
                                    obj.localId,
                                    hit.faceIndex,
                                    hit.worldPoint,
                                    hit.uv,
                                    hit.st,
                                    hit.normal,
                                    hit.binormal,
                                )
                                statusMsg = touchedObjectMsg
                            }
                        }
                        LaunchedEffect(touchBlockedByRlva) {
                            if (touchBlockedByRlva) {
                                releaseHeldTouch()
                            }
                        }
                        ThemedHoldActionButton(
                            active = touchHeld,
                            enabled = !touchBlockedByRlva,
                            pointerInputKey = Triple(obj.localId, hit.faceIndex, touchBlockedByRlva),
                            onHoldStart = {
                                if (touchBlockedByRlva) {
                                    statusMsg = context.rlvaReachBlockedMessage(rlvaTouchBlockedNotice(touchReach))
                                } else {
                                    var started = false
                                    val _ = runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                        started = session.beginTouchObject(
                                            obj.localId,
                                            hit.faceIndex,
                                            hit.worldPoint,
                                            hit.uv,
                                            hit.st,
                                            hit.normal,
                                            hit.binormal,
                                        )
                                    }
                                    touchHeld = started
                                }
                            },
                            onHoldEnd = releaseHeldTouch,
                            onAccessibleActivate = {
                                if (touchBlockedByRlva) {
                                    statusMsg = context.rlvaReachBlockedMessage(rlvaTouchBlockedNotice(touchReach))
                                } else if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                        val _ = session.touchObject(
                                            obj.localId,
                                            hit.faceIndex,
                                            hit.worldPoint,
                                            hit.uv,
                                            hit.st,
                                            hit.normal,
                                            hit.binormal,
                                        )
                                    }
                                ) {
                                    statusMsg = touchedObjectMsg
                                }
                            },
                            contentDescription = touchLabel,
                            stateDescription = if (touchBlockedByRlva) {
                                stringResource(R.string.world_action_sheet_blocked_by_rlva)
                            } else {
                                ""
                            },
                            shape = LocalLinkpointLook.current.chipShape,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_touch"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.TouchInteract,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = touchLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    add {
                        ThemedChip(
                            label = stringResource(R.string.world_action_scan_sign),
                            icon = LinkpointIcons.Action.ScanDocument,
                            onClick = { onScanSign(hit) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_scan_sign"),
                        )
                    }
                    if (isSeated) {
                        add {
                            ThemedChip(
                                label = stringResource(R.string.world_world_action_stand),
                                icon = LinkpointIcons.Avatar.SitTarget,
                                active = true,
                                accent = cs.tertiary,
                                enabled = !unsitBlockedByRlva,
                                stateDescription = if (unsitBlockedByRlva) stringResource(WorldToolsR.string.world_rlva_locked_state) else null,
                                onClick = {
                                    var ok = false
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            ok = session.standUp()
                                        }
                                    ) {
                                        statusMsg = if (ok) context.getString(R.string.world_action_standing_up) else standBlockedMsg
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_stand"),
                            )
                        }
                    }
                    if (targetId != null && canSitTarget) {
                        add {
                            ThemedChip(
                                label = sitLabel,
                                icon = LinkpointIcons.Avatar.SitTarget,
                                enabled = !sitBlockedByRlva,
                                stateDescription = if (sitBlockedByRlva) stringResource(WorldToolsR.string.world_rlva_locked_state) else null,
                                onClick = {
                                    if (sitBlockedByRlva) {
                                        statusMsg = when {
                                            sitTooFarByRlva -> context.rlvaReachBlockedMessage(rlvaSitBlockedNotice(maxSitDist))
                                            sitBlockedByUnsitRlva -> standBlockedMsg
                                            else -> context.getString(UiStateR.string.world_action_sit_blocked_rlva)
                                        }
                                    } else {
                                        var ok = false
                                        if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                                val sitOffset = WorldPicker.localSitOffset(hit, session.scene)
                                                ok = session.sitOn(targetId, sitOffset)
                                            }
                                        ) {
                                            statusMsg = if (ok) context.getString(R.string.world_action_sitting_on, displayName) else context.getString(UiStateR.string.world_action_sit_blocked_rlva)
                                        }
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_sit"),
                            )
                        }
                    }
                    if (buyProps != null) {
                        add {
                            ThemedChip(
                                label = stringResource(R.string.world_action_buy_linden_price, buyProps.salePrice),
                                icon = LinkpointIcons.Inventory.ShoppingCart,
                                accent = cs.secondary,
                                checked = showBuyConfirm && commerceRlva.canBuy,
                                enabled = commerceRlva.canBuy,
                                stateDescription = commerceRlva.buyBlockedMessage,
                                onClick = {
                                    if (commerceRlva.canBuy) {
                                        showBuyConfirm = !showBuyConfirm
                                        showDetails = false
                                        showEdit = false
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_buy"),
                            )
                        }
                        add {
                            WorldActionPinWishlistChip(
                                host,
                                displayName,
                                ownerName.takeUnless { it == "—" }.orEmpty(),
                                buyProps.salePrice,
                                hit.worldPoint.x,
                                hit.worldPoint.y,
                                hit.worldPoint.z,
                                targetId?.toString(),
                            ) { statusMsg = it }
                        }
                    }
                    if (targetId != null) {
                        add {
                            ThemedChip(
                                label = stringResource(R.string.world_area_search_action_pay),
                                icon = LinkpointIcons.World.PayLinden,
                                enabled = commerceRlva.canPay,
                                stateDescription = commerceRlva.payBlockedMessage,
                                onClick = {
                                    if (commerceRlva.canPay) {
                                        showDetails = false
                                        showBuyConfirm = false
                                        showDeleteConfirm = false
                                        showEdit = false
                                        host.openPaymentModal(
                                            PaymentTarget.InWorldObject(
                                                id = targetId,
                                                name = displayName,
                                                localId = obj.localId,
                                                ownerId = ownerId?.takeIf { it != UUID(0, 0) } ?: obj.ownerId,
                                            ),
                                        )
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_pay"),
                            )
                        }
                    }
                    add {
                        ThemedChip(
                            label = stringResource(R.string.world_shared_media_action_focus),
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
                    add {
                        ThemedChip(
                            label = stringResource(R.string.world_world_action_beacon),
                            icon = LinkpointIcons.World.Compass,
                            onClick = {
                                host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                                statusMsg = context.getString(R.string.world_action_status_beacon_set)
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_beacon"),
                        )
                    }
                    add { WorldActionTextureRefreshChip(host, obj, isConnected, disconnectedMsg) { statusMsg = it } }
                }
                val topObjectActions = objectPrimaryActions.take(MAX_PRIMARY_ACTIONS)
                val overflowObjectActions = objectPrimaryActions.drop(MAX_PRIMARY_ACTIONS)

                ThemedSectionTitle(stringResource(R.string.theme_studio_token_pri))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.testTag("world_action_primary_row"),
                ) {
                    for (action in topObjectActions) {
                        action()
                    }
                }
                if (!isSeated && targetId != null && sitBlockedByRlva) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        modifier = Modifier.testTag("world_action_sit_rlva_notice"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.BlockBan,
                            contentDescription = null,
                            tint = cs.tertiary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = when {
                                sitTooFarByRlva && maxSitDist != null -> stringResource(WorldToolsR.string.world_action_sit_blocked_rlva_max, maxSitDist)
                                sitReach.blockedByUnsitRestriction -> standBlockedMsg
                                else -> stringResource(UiStateR.string.world_action_sit_blocked_rlva)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.tertiary,
                        )
                    }
                }

                if (overflowObjectActions.isNotEmpty()) {
                    WorldActionAccordionSection(
                        title = stringResource(R.string.world_action_section_more_actions),
                        icon = LinkpointIcons.Nav.MoreOverflow,
                        count = overflowObjectActions.size,
                        expanded = showMoreActions,
                        onToggle = { showMoreActions = !showMoreActions },
                        modifier = Modifier.testTag("world_action_accordion_more_actions"),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            for (action in overflowObjectActions) {
                                action()
                            }
                        }
                    }
                }

                val selfAvatarLocalId = session.selfId?.let { session.scene.findByFullId(it)?.localId }
                val isWornAttachment = isLocalWornAttachment(attachRoot, selfAvatarLocalId)
                val isTempAttachment = attachRoot?.isTemporaryOnRez == true || obj.isTemporaryOnRez
                val isHudAttachment = attachRoot != null && app.linkpoint.core.scene.BeaconClassifier.isHudAttachment(session.scene, attachRoot)
                val canShowDrop = isWornAttachment && !isTempAttachment
                val canAttach = !isWornAttachment && canAttachWorldObject(obj, attachRoot, ownerId, session.selfId)
                val unpackTargetProps = if (worldActionRoot.localId != obj.localId) {
                    (worldActionRoot.fullId?.let { propsMap[it] })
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
                    title = stringResource(R.string.world_action_section_build_inventory),
                    icon = LinkpointIcons.World.BuildTools,
                    count = buildInventoryCount,
                    expanded = showBuildInventory,
                    onToggle = { showBuildInventory = !showBuildInventory },
                    modifier = Modifier.testTag("world_action_accordion_build_inventory"),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ThemedChip(
                            label = stringResource(UiComponentsR.string.world_places_action_edit),
                            icon = LinkpointIcons.Action.Edit,
                            checked = showEdit,
                            enabled = rlvaAllowsEdit,
                            onClick = {
                                showEdit = !showEdit
                                showDetails = false
                                showBuyConfirm = false
                                showDeleteConfirm = false
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_edit"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.world_action_build_chip),
                            icon = LinkpointIcons.World.BuildTools,
                            enabled = rlvaAllowsEdit,
                            onClick = { onOpenBuildStudio(hit, BuildStudioTab.OBJECT) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_build"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.world_build_studio_tab_contents),
                            icon = LinkpointIcons.Action.CodeScript,
                            enabled = rlvaAllowsEdit,
                            onClick = { onOpenBuildStudio(hit, BuildStudioTab.CONTENTS) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_contents"),
                        )
                        if (canShowBackupObject) {
                            ThemedChip(
                                label = stringResource(R.string.world_action_backup_object_chip),
                                icon = LinkpointIcons.Inventory.Archive,
                                enabled = isConnected,
                                onClick = { showBackupObjectDialog = true },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_backup_object"),
                            )
                        }
                        if (isWornAttachment) {
                            ThemedChip(
                                label = stringResource(UiComponentsR.string.world_hud_action_detach),
                                icon = LinkpointIcons.Action.RemoveCircle,
                                accent = cs.secondary,
                                onClick = {
                                    var ok = false
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            ok = session.detachSceneObject(attachRoot!!.localId)
                                        }
                                    ) {
                                        if (ok) {
                                            onDismiss()
                                        } else {
                                            statusMsg = context.getString(R.string.world_action_status_detach_blocked_rlva)
                                        }
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_detach"),
                            )
                            if (canShowDrop) {
                                ThemedChip(
                                    label = stringResource(UiComponentsR.string.world_hud_action_drop),
                                    icon = LinkpointIcons.Nav.ArrowDownward,
                                    enabled = isConnected && !isOutfitMutationBusy && rlvaAllowsRez,
                                    onClick = {
                                        if (isHudAttachment) {
                                            showDropHudConfirm = true
                                        } else {
                                            val result = session.dropWornObjectResult(attachRoot!!.localId)
                                            statusMsg = InventoryActionLogic.formatOutfitActionResult(context, result) {
                                                context.getString(UiComponentsR.string.world_hud_status_drop_requested, displayName)
                                            }
                                        }
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_drop"),
                                )
                            }
                        } else if (canAttach) {
                            ThemedChip(
                                label = stringResource(R.string.notecard_attach_picker_attach),
                                icon = LinkpointIcons.Avatar.Outfit,
                                onClick = {
                                    var ok = false
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            ok = session.attachWorldObject(worldActionRoot.localId, attachmentPt = 0, add = true)
                                        }
                                    ) {
                                        statusMsg = if (ok) context.getString(R.string.world_action_attached_object, displayName) else context.getString(R.string.world_action_attach_blocked_rlva)
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_attach"),
                            )
                        }
                        if (canUnpack) {
                            ThemedChip(
                                label = stringResource(R.string.world_action_unpack_chip),
                                icon = LinkpointIcons.Inventory.Unarchive,
                                enabled = !unpackRunning,
                                onClick = {
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            trackingUnpack = true
                                            val unpackDisplayName = if (worldActionRoot.localId != obj.localId) {
                                                val rootProps = (worldActionRoot.fullId?.let { propsMap[it] })
                                                    ?: session.objectPropertiesFor(worldActionRoot.localId, worldActionRoot.fullId)
                                                rootProps?.name?.takeIf { it.isNotBlank() } ?: displayName
                                            } else {
                                                displayName
                                            }
                                            onUnpackRezzedObject(worldActionRoot, unpackDisplayName)
                                        }
                                    ) {
                                        worldActionUnpackStatusMessage(host.unpackProgress.value)?.let { message ->
                                            statusMsg = message.asString(context)
                                        }
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_unpack"),
                            )
                        }
                        if (showWorldInventoryActions) {
                            ThemedChip(
                                label = stringResource(R.string.world_action_take_chip),
                                icon = LinkpointIcons.Inventory.Object,
                                enabled = rlvaAllowsEdit,
                                onClick = {
                                    var ok = false
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            ok = session.takeObject(worldActionRoot.localId)
                                        }
                                    ) {
                                        statusMsg = if (ok) {
                                            context.getString(R.string.world_action_status_take_sent)
                                        } else {
                                            context.getString(ViewerHostR.string.core_notice_rlva_edit_restricted)
                                        }
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_take"),
                            )
                            ThemedChip(
                                label = stringResource(R.string.world_action_take_copy_chip),
                                icon = LinkpointIcons.Action.Copy,
                                enabled = rlvaAllowsEdit,
                                onClick = {
                                    var ok = false
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            ok = session.takeCopyObject(worldActionRoot.localId)
                                        }
                                    ) {
                                        statusMsg = if (ok) {
                                            context.getString(R.string.world_action_status_take_copy_sent)
                                        } else {
                                            context.getString(ViewerHostR.string.core_notice_rlva_edit_restricted)
                                        }
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_take_copy"),
                            )
                        }
                    }
                }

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
                    title = stringResource(R.string.world_action_section_danger_moderation),
                    icon = LinkpointIcons.Status.Warning,
                    count = dangerModerationCount,
                    expanded = showDangerModeration,
                    onToggle = { showDangerModeration = !showDangerModeration },
                    isDanger = true,
                    modifier = Modifier.testTag("world_action_accordion_danger_moderation"),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        if (showWorldInventoryActions) {
                            ThemedChip(
                                label = stringResource(UiComponentsR.string.world_confirm_return_action),
                                icon = LinkpointIcons.Action.Undo,
                                accent = cs.error,
                                enabled = rlvaAllowsEdit,
                                onClick = {
                                    showDetails = false
                                    showBuyConfirm = false
                                    showDeleteConfirm = false
                                    showEdit = false
                                    showReturnConfirmDialog = true
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_return"),
                            )
                            ThemedChip(
                                label = stringResource(UiComponentsR.string.world_places_action_delete),
                                icon = LinkpointIcons.Action.Trash,
                                checked = showDeleteConfirm,
                                accent = cs.error,
                                enabled = rlvaAllowsEdit,
                                onClick = {
                                    showDeleteConfirm = !showDeleteConfirm
                                    if (showDeleteConfirm) {
                                        showDetails = false
                                        showBuyConfirm = false
                                        showEdit = false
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
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
                                            if (isMuted) {
                                                session.unmuteEntity(targetId, displayName)
                                            } else {
                                                session.muteEntity(targetId, displayName, isObject = true)
                                            }
                                        }
                                    ) {
                                        statusMsg = context.getString(if (isMuted) R.string.world_action_object_unblocked else R.string.world_action_object_blocked)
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
                                        R.string.world_action_unblock_particle_owner
                                    } else {
                                        R.string.world_action_block_particle_owner
                                    },
                                ),
                                icon = LinkpointIcons.Action.BlockBan,
                                selected = !particleOwnerBlocked,
                                accent = if (particleOwnerBlocked) cs.primary else cs.error,
                                onClick = {
                                    var nowBlocked = false
                                    if (runConnectedSessionAction(session, disconnectedMsg, { statusMsg = it }) {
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
                                                context.getString(R.string.world_action_owner_fallback)
                                            }
                                        statusMsg = context.getString(
                                            if (nowBlocked) {
                                                R.string.world_action_particle_owner_blocked
                                            } else {
                                                R.string.world_action_particle_owner_unblocked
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
                                label = stringResource(UiComponentsR.string.world_action_derender_temp),
                                icon = LinkpointIcons.Action.VisibilityOff,
                                onClick = {
                                    if (host.derenderTemporary(derenderTargetId, displayName, AssetBlacklistType.OBJECT)) {
                                        onDismiss()
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_derender_temp"),
                            )
                            ThemedChip(
                                label = stringResource(R.string.world_action_derender_perm),
                                icon = LinkpointIcons.Action.VisibilityOff,
                                accent = cs.error,
                                onClick = {
                                    pendingDerenderPermTarget = derenderTargetId to AssetBlacklistType.OBJECT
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

                WorldActionAccordionSection(
                    title = stringResource(R.string.world_action_section_details),
                    icon = LinkpointIcons.Status.Info,
                    expanded = showDetails,
                    onToggle = {
                        showDetails = !showDetails
                        if (showDetails) {
                            showBuyConfirm = false
                            showDeleteConfirm = false
                            showEdit = false
                            val _ = runConnectedSessionAction(session) {
                                session.requestObjectProperties(obj.localId, targetId, force = props == null)
                            }
                        }
                    },
                    modifier = Modifier.testTag("world_action_accordion_details"),
                ) {
                    var detailsCostState by remember(obj.localId, targetId) {
                        mutableStateOf<ResourceLoadState<ObjectCostData>>(
                            liveObj.costData?.let { ResourceLoadState.Loaded(it) }
                                ?: if (!isConnected || !hasObjectCostCap) {
                                    ResourceLoadState.Unavailable
                                } else {
                                    ResourceLoadState.Idle
                                },
                        )
                    }
                    fun refreshDetailsCost() {
                        if (!isConnected || !hasObjectCostCap || targetId == null) {
                            detailsCostState = liveObj.costData?.let { ResourceLoadState.Loaded(it) }
                                ?: ResourceLoadState.Unavailable
                            return
                        }
                        detailsCostState = ResourceLoadState.Loading
                        scope.launch {
                            detailsCostState = try {
                                session.requestObjectCostResult(targetId).toResourceLoadState(context)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                ResourceLoadState.Error(e.toUserFacingError(context))
                            }
                        }
                    }
                    LaunchedEffect(obj.localId, targetId, isConnected, hasObjectCostCap) {
                        val cached = liveObj.costData
                        if (cached != null) {
                            detailsCostState = ResourceLoadState.Loaded(cached)
                            return@LaunchedEffect
                        }
                        if (!isConnected || !hasObjectCostCap || targetId == null) {
                            detailsCostState = ResourceLoadState.Unavailable
                            return@LaunchedEffect
                        }
                        detailsCostState = ResourceLoadState.Loading
                        detailsCostState = try {
                            session.requestObjectCostResult(targetId).toResourceLoadState(context)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            ResourceLoadState.Error(e.toUserFacingError(context))
                        }
                    }
                    val creatorName =
                        creatorId?.let { id ->
                            if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) {
                                "—"
                            } else {
                                knownNames[id]?.takeIf { it.isNotBlank() } ?: "—"
                            }
                        } ?: "—"
                    val loadedLandImpact = (detailsCostState as? ResourceLoadState.Loaded)?.data?.landImpact
                    val viewInArCallback: (() -> Unit)? = if (!hit.isAvatar && onViewInAr != null) {
                        {
                            val resolvedTitle = props?.name?.takeIf { it.isNotBlank() }
                                ?: targetId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
                                ?: ctx.getString(InventoryR.string.world_unnamed_object)
                            onViewInAr(hit, resolvedTitle, loadedLandImpact)
                        }
                    } else {
                        null
                    }
                    val knownGroupNames by session.knownGroupNames.collectAsStateWithLifecycle()
                    val linksetParts = rememberLinksetInspectorParts(
                        session = session,
                        liveObj = liveObj,
                        isAvatar = hit.isAvatar,
                        propsMap = propsMap,
                        knownNames = knownNames,
                        knownGroupNames = knownGroupNames,
                        unnamedLabel = unnamedObjectLabel,
                    )
                    val linksetPropsLoader = rememberLinksetPartsPropertyLoader(
                        session = session,
                        isConnected = isConnected,
                        objectKey = obj.localId to targetId,
                    )
                    ObjectDetailsSummary(
                        hit = hit,
                        props = props,
                        ownerName = ownerName,
                        creatorName = creatorName,
                        mediaFace = mediaFace,
                        mediaImpl = mediaImpl,
                        costState = detailsCostState,
                        onRefreshCost = ::refreshDetailsCost,
                        onEditPermissions = { onOpenBuildStudio(hit, BuildStudioTab.PERMISSIONS) },
                        onViewInAr = viewInArCallback,
                        linksetParts = linksetParts,
                        onOpenProfile = { id, name -> host.openProfile(id, name) },
                        onRequestLinksetPartProperties = linksetPropsLoader,
                    )
                    val validOwnerId = ownerId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
                    val validCreatorId =
                        creatorId?.takeUnless {
                            it.mostSignificantBits == 0L &&
                                it.leastSignificantBits == 0L
                        }
                    if (validOwnerId != null || validCreatorId != null) {
                        WorldDetailsProfileButtons(
                            host = host,
                            validOwnerId = validOwnerId,
                            ownerName = ownerName,
                            validCreatorId = validCreatorId,
                            creatorName = creatorName,
                        )
                    }
                }
            }

            // Dedicated purchase preview modal
            if (showBuyConfirm && buyProps != null && !hit.isAvatar && commerceRlva.canBuy) {
                val buyDisplayName = if (buyHit.obj.localId == hit.obj.localId) {
                    displayName
                } else {
                    resolveObjectDisplayName(buyHit.obj, buyProps, knownNames, fallbackLabel = unnamedObjectLabel)
                }
                ObjectBuySheet(
                    host = host,
                    hit = buyHit,
                    props = buyProps,
                    displayName = buyDisplayName,
                    onDismiss = { showBuyConfirm = false },
                    onPurchased = { msg ->
                        statusMsg = msg
                        showBuyConfirm = false
                    },
                )
            }

            if (showBackupObjectDialog && !hit.isAvatar) {
                ObjectBackupExportDialog(
                    session = session,
                    targetLocalId = worldActionRoot.localId,
                    fallbackName = displayName,
                    onDismiss = { showBackupObjectDialog = false },
                    onStatus = { msg, _ ->
                        statusMsg = msg
                    },
                    deviceTierDefaults = host.prefs.deviceTierDefaults,
                )
            }

            // Inline Delete confirmation drawer
            if (showDeleteConfirm && !hit.isAvatar && showWorldInventoryActions) {
                WorldActionInlineDeleteConfirmDrawer(
                    session = session,
                    worldActionRoot = worldActionRoot,
                    displayName = displayName,
                    rlvaAllowsEdit = rlvaAllowsEdit,
                    disconnectedMsg = disconnectedMsg,
                    onStatus = { statusMsg = it },
                    onCancel = { showDeleteConfirm = false },
                    onRequestPermanentDelete = { showPermanentDeleteDialog = true },
                    onDismissSheet = onDismiss,
                )
            }

            // Inline Object Name & Description edit section
            if (showEdit && !hit.isAvatar) {
                WorldActionInlineNameDescEditor(
                    host = host,
                    session = session,
                    obj = obj,
                    editName = editName,
                    onEditNameChange = { editName = it },
                    editDesc = editDesc,
                    onEditDescChange = { editDesc = it },
                    rlvaAllowsEdit = rlvaAllowsEdit,
                    disconnectedMsg = disconnectedMsg,
                    onStatus = { statusMsg = it },
                    onSaved = { showEdit = false },
                )
            }

            statusMsg?.let {
                val isUnpackAlert = trackingUnpack && (
                    it == (unpackProgress as? UnpackProgressState.Error)?.reason?.asString() ||
                        it == (unpackProgress as? UnpackProgressState.Unconfirmed)?.reason?.asString() ||
                        (
                            (unpackProgress as? UnpackProgressState.Done)?.wearWarning != null &&
                                it == worldActionUnpackStatusMessage(unpackProgress)?.asString()
                            )
                    )
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isUnpackAlert) cs.error else cs.primary,
                    modifier = Modifier.linkpointPoliteStatus().testTag("world_action_status"),
                )
            }
        }
    }

    WorldActionConfirmationDialogs(
        session = session,
        worldActionRoot = worldActionRoot,
        isAvatar = hit.isAvatar,
        showWorldInventoryActions = showWorldInventoryActions,
        rlvaAllowsEdit = rlvaAllowsEdit,
        isConnected = isConnected,
        displayName = displayName,
        disconnectedMsg = disconnectedMsg,
        pendingFreezeTarget = pendingFreezeTarget,
        onDismissFreezeTarget = { pendingFreezeTarget = null },
        pendingEjectTarget = pendingEjectTarget,
        onDismissEjectTarget = { pendingEjectTarget = null },
        showPermanentDeleteDialog = showPermanentDeleteDialog,
        onDismissPermanentDeleteDialog = { showPermanentDeleteDialog = false },
        showReturnConfirmDialog = showReturnConfirmDialog,
        onDismissReturnConfirmDialog = { showReturnConfirmDialog = false },
        onStatus = { statusMsg = it },
        onDismissSheet = onDismiss,
    )

    if (showDropHudConfirm && attachRoot != null) {
        val canConfirmDropHud = remember(
            isConnected,
            isOutfitMutationBusy,
            rlvaAllowsRez,
            attachRoot,
            selfAttachmentRevision,
        ) {
            val selfLocalId = session.selfId?.let { session.scene.findByFullId(it)?.localId }
            val liveAttachRoot = session.scene.get(attachRoot.localId)
            isConnected &&
                !isOutfitMutationBusy &&
                rlvaAllowsRez &&
                isLocalWornAttachment(liveAttachRoot, selfLocalId) &&
                liveAttachRoot?.isTemporaryOnRez != true
        }
        DropHudConfirmDialog(
            hudName = displayName,
            confirmEnabled = canConfirmDropHud,
            confirmTestTag = "world_action_drop_hud_confirm",
            cancelTestTag = "world_action_drop_hud_cancel",
            onConfirm = {
                showDropHudConfirm = false
                val result = session.dropWornObjectResult(attachRoot.localId)
                statusMsg = InventoryActionLogic.formatOutfitActionResult(context, result) {
                    context.getString(UiComponentsR.string.world_hud_status_drop_requested, displayName)
                }
            },
            onDismiss = { showDropHudConfirm = false },
        )
    }

    WorldActionDerenderConfirmDialog(
        pendingDerenderPermTarget = pendingDerenderPermTarget,
        displayName = displayName,
        onConfirm = { derenderId, blacklistType ->
            pendingDerenderPermTarget = null
            if (host.derenderPermanent(derenderId, displayName, blacklistType)) onDismiss()
        },
        onDismiss = { pendingDerenderPermTarget = null },
    )

    WorldActionTeleportPromptHost(host, pendingTeleportPrompt, disconnectedMsg, { statusMsg = it }) { pendingTeleportPrompt = null }
}
