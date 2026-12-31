package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.RlvaSitReach
import app.linkpoint.core.RlvaTouchReach
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPickResolver
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.util.UUID

@Composable
internal fun WorldActionAvatarSections(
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
                    label = stringResource(R.string.social_people_profile),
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
                        uiState.pendingTeleportPrompt = PendingTeleportPrompt(targetId, displayName, TeleportMessageMode.OFFER, session.friends.value.any { it.id == targetId })
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_offer_tp"),
                )
            }
            add {
                ThemedChip(
                    label = stringResource(R.string.social_profile_extras_add_friend),
                    icon = LinkpointIcons.Avatar.AddFriend,
                    onClick = {
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                session.sendFriendRequest(targetId)
                            }
                        ) {
                            uiState.statusMsg = context.getString(R.string.world_action_status_friend_request_sent)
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
                    uiState.statusMsg = context.getString(R.string.world_action_status_beacon_set)
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_beacon"),
            )
        }
        add { WorldActionTextureRefreshChip(host, obj, isConnected, disconnectedMsg) { uiState.statusMsg = it } }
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
            title = stringResource(R.string.world_action_section_moderation),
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
                        stringResource(R.string.chat_action_unblock)
                    } else {
                        stringResource(R.string.shell_more_block)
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
                            uiState.statusMsg = context.getString(if (isMuted) R.string.world_action_resident_unblocked else R.string.world_action_resident_blocked)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_mute"),
                )
                ThemedChip(
                    label = stringResource(R.string.world_action_derender_temp),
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
                        uiState.pendingDerenderPermTarget = targetId to AssetBlacklistType.AVATAR
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_derender_perm"),
                )
                if (canModerateParcelAvatars) {
                    ThemedChip(
                        label = stringResource(R.string.radar_action_freeze),
                        icon = LinkpointIcons.Action.ScrollFreeze,
                        accent = cs.error,
                        enabled = isConnected,
                        onClick = {
                            uiState.pendingFreezeTarget = targetId to displayName
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_freeze"),
                    )
                    ThemedChip(
                        label = stringResource(R.string.group_action_eject),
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
                    label = stringResource(R.string.report_abuse_title),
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

@Composable
internal fun WorldActionObjectPrimarySection(
    host: ViewerHost,
    hit: PickHit,
    targetId: UUID?,
    displayName: String,
    ownerId: UUID?,
    ownerName: String,
    props: ObjectInspectInfo?,
    buyProps: ObjectInspectInfo?,
    mediaFace: SharedMediaLogic.ResolvedMediaFace?,
    mediaImpl: ObjectMediaPlayback.MediaImplState?,
    isConnected: Boolean,
    isSeated: Boolean,
    canSitTarget: Boolean,
    touchReach: RlvaTouchReach,
    touchBlockedByRlva: Boolean,
    unsitBlockedByRlva: Boolean,
    sitReach: RlvaSitReach,
    maxSitDist: Float?,
    sitTooFarByRlva: Boolean,
    sitBlockedByUnsitRlva: Boolean,
    sitBlockedByRlva: Boolean,
    standBlockedMsg: String,
    touchedObjectMsg: String,
    disconnectedMsg: String,
    commerceRlva: WorldCommerceRlvaUiState,
    uiState: WorldActionSheetUiState,
    onSelectPick: ((PickHit) -> Unit)?,
    onOpenSharedMedia: (PickHit, Int) -> Unit,
    onScanSign: (PickHit) -> Unit,
    onFocusCamera: (CameraFocusTarget) -> Unit,
) {
    val session = host.session
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val obj = hit.obj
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
    val sitLabel = props?.sitName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.world_world_sit)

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
                    label = stringResource(R.string.world_shared_media_chip_label),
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
                    uiState.statusMsg = touchedObjectMsg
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
                        uiState.statusMsg = context.rlvaReachBlockedMessage(rlvaTouchBlockedNotice(touchReach))
                    } else {
                        var started = false
                        val _ = runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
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
                        uiState.statusMsg = context.rlvaReachBlockedMessage(rlvaTouchBlockedNotice(touchReach))
                    } else if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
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
                        uiState.statusMsg = touchedObjectMsg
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
                    stateDescription = if (unsitBlockedByRlva) stringResource(R.string.world_rlva_locked_state) else null,
                    onClick = {
                        var ok = false
                        if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                ok = session.standUp()
                            }
                        ) {
                            uiState.statusMsg = if (ok) context.getString(R.string.world_action_standing_up) else standBlockedMsg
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
                    stateDescription = if (sitBlockedByRlva) stringResource(R.string.world_rlva_locked_state) else null,
                    onClick = {
                        if (sitBlockedByRlva) {
                            uiState.statusMsg = when {
                                sitTooFarByRlva -> context.rlvaReachBlockedMessage(rlvaSitBlockedNotice(maxSitDist))
                                sitBlockedByUnsitRlva -> standBlockedMsg
                                else -> context.getString(R.string.world_action_sit_blocked_rlva)
                            }
                        } else {
                            var ok = false
                            if (runConnectedSessionAction(session, disconnectedMsg, { uiState.statusMsg = it }) {
                                    val sitOffset = WorldPicker.localSitOffset(hit, session.scene)
                                    ok = session.sitOn(targetId, sitOffset)
                                }
                            ) {
                                uiState.statusMsg = if (ok) context.getString(R.string.world_action_sitting_on, displayName) else context.getString(R.string.world_action_sit_blocked_rlva)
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
                    checked = uiState.showBuyConfirm && commerceRlva.canBuy,
                    enabled = commerceRlva.canBuy,
                    stateDescription = commerceRlva.buyBlockedMessage,
                    onClick = {
                        if (commerceRlva.canBuy) {
                            uiState.showBuyConfirm = !uiState.showBuyConfirm
                            uiState.showDetails = false
                            uiState.showEdit = false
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
                ) { uiState.statusMsg = it }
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
                            uiState.showDetails = false
                            uiState.showBuyConfirm = false
                            uiState.showDeleteConfirm = false
                            uiState.showEdit = false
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
                    uiState.statusMsg = context.getString(R.string.world_action_status_beacon_set)
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_beacon"),
            )
        }
        add { WorldActionTextureRefreshChip(host, obj, isConnected, disconnectedMsg) { uiState.statusMsg = it } }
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
                    sitTooFarByRlva && maxSitDist != null -> stringResource(R.string.world_action_sit_blocked_rlva_max, maxSitDist)
                    sitReach.blockedByUnsitRestriction -> standBlockedMsg
                    else -> stringResource(R.string.world_action_sit_blocked_rlva)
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
            expanded = uiState.showMoreActions,
            onToggle = { uiState.showMoreActions = !uiState.showMoreActions },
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
}
