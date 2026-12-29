package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import java.util.UUID

@Composable
private fun NotificationCardTitleRow(
    item: NotificationRecord,
    isUnread: Boolean,
    isCautionCard: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (isCautionCard && item.isActive) cs.onErrorContainer else cs.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (isUnread) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = cs.primaryContainer,
                contentColor = cs.onPrimaryContainer,
                useDefaultBorder = false,
                modifier = Modifier.testTag("notification_new_badge_${item.id}"),
            ) {
                Text(
                    text = stringResource(R.string.shell_notification_badge_new),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                )
            }
        }
        item.resolutionSummary?.let { summary ->
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = cs.surfaceContainerLowest,
                contentColor = cs.onSurfaceVariant,
                useDefaultBorder = false,
            ) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
internal fun NotificationCard(
    host: ViewerHost,
    item: NotificationRecord,
    livePermissions: List<ScriptPermissionPrompt>,
    liveExperiencePermissions: List<ExperiencePermissionPrompt>,
    liveOffers: List<PendingOffer>,
    liveDialogs: List<app.linkpoint.core.model.ScriptDialog>,
    dialogHistory: List<app.linkpoint.core.model.ScriptDialogHistoryEntry>,
    liveGroupNotices: List<GroupNotice>,
) {
    val cs = MaterialTheme.colorScheme
    val lpColors = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val isCautionCard = item.kind == NotificationKind.SCRIPT_PERMISSION && item.requiresCaution
    val alertSeverity = resolveNotificationAlertSeverity(item)
    val severityAccentColor = when (alertSeverity) {
        NotificationAlertSeverity.CRITICAL -> cs.error
        NotificationAlertSeverity.WARNING -> cs.tertiary
        NotificationAlertSeverity.SUCCESS -> lpColors.ok
        NotificationAlertSeverity.INFO -> cs.primary
        null -> null
    }
    val isUnread = item.status == NotificationStatus.UNREAD
    val cardSurfaceStyle = resolveNotificationCardSurfaceStyle(
        look = look,
        colorScheme = cs,
        isActive = item.isActive,
        isUnread = isUnread,
        isCautionCard = isCautionCard,
        alertSeverity = alertSeverity,
        successColor = lpColors.ok,
    )

    val livePermission = remember(item.referenceId, livePermissions) {
        if (item.kind == NotificationKind.SCRIPT_PERMISSION && item.referenceId != null) {
            livePermissions.firstOrNull { host.session.scriptPermissionRefId(it) == item.referenceId }
        } else {
            null
        }
    }
    val liveExperiencePermission = remember(item.referenceId, liveExperiencePermissions) {
        if (item.kind == NotificationKind.EXPERIENCE_PERMISSION && item.referenceId != null) {
            liveExperiencePermissions.firstOrNull { host.session.experiencePermissionRefId(it) == item.referenceId }
        } else {
            null
        }
    }
    val liveOffer = remember(item.referenceId, liveOffers) {
        if (item.kind == NotificationKind.OFFER && item.referenceId != null) {
            liveOffers.firstOrNull { it.id.toString() == item.referenceId }
        } else {
            null
        }
    }
    val liveDialog = remember(item.referenceId, liveDialogs) {
        if (item.kind == NotificationKind.SCRIPT_DIALOG && item.referenceId != null) {
            liveDialogs.firstOrNull { host.session.scriptDialogRefId(it) == item.referenceId }
        } else {
            null
        }
    }
    val historyDialogEntry = remember(item.referenceId, dialogHistory) {
        if (item.kind == NotificationKind.SCRIPT_DIALOG && item.referenceId != null) {
            dialogHistory.firstOrNull { it.referenceId == item.referenceId }
        } else {
            null
        }
    }
    val liveGroupNotice = remember(item.referenceId, liveGroupNotices) {
        if (item.kind == NotificationKind.GROUP_NOTICE && item.referenceId != null) {
            liveGroupNotices.firstOrNull { it.id.toString() == item.referenceId }
        } else {
            null
        }
    }

    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }
    val isConnected = sessionState == ConnectionState.CONNECTED
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val canShowNewNoticeIdentity = remember(host.session, privacyShield.isActive, rlvaEnabled, rlvaRestrictions) {
        !privacyShield.isActive && (!rlvaEnabled || host.session.rlva.canShowNames())
    }
    val canShowInventoryOfferPreview = remember(host.session, canShowNewNoticeIdentity, rlvaEnabled, rlvaRestrictions) {
        canShowNewNoticeIdentity &&
            (!rlvaEnabled || (host.session.rlva.canShowLocation() && host.session.rlva.canOpenInventory()))
    }
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    var reconnectingNotice by remember { mutableStateOf<String?>(null) }
    var experienceSubmitting by remember(item.id) { mutableStateOf(false) }
    var experienceActionError by remember(item.id) { mutableStateOf<String?>(null) }
    val cardScope = rememberCoroutineScope()
    LaunchedEffect(isConnected) {
        if (isConnected) reconnectingNotice = null
    }
    val onDisconnected: (String) -> Unit = { reconnectingNotice = it }

    val showGroupAttachmentActions = item.isActive &&
        liveGroupNotice != null &&
        liveGroupNotice.hasAttachment &&
        liveGroupNotice.attachmentState == NoticeAttachmentState.AVAILABLE
    val itemUrl = item.url
    val cardCtx = NotificationCardContext(
        host = host,
        item = item,
        cs = cs,
        lpColors = lpColors,
        look = look,
        isCautionCard = isCautionCard,
        isUnread = isUnread,
        livePermission = livePermission,
        liveExperiencePermission = liveExperiencePermission,
        liveOffer = liveOffer,
        liveDialog = liveDialog,
        historyDialogEntry = historyDialogEntry,
        liveGroupNotice = liveGroupNotice,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        cardScope = cardScope,
        onDisconnected = onDisconnected,
        showGroupAttachmentActions = showGroupAttachmentActions,
        itemUrl = itemUrl,
        getReconnectingNotice = { reconnectingNotice },
        setReconnectingNotice = { reconnectingNotice = it },
        getExperienceSubmitting = { experienceSubmitting },
        setExperienceSubmitting = { experienceSubmitting = it },
        getExperienceActionError = { experienceActionError },
        setExperienceActionError = { experienceActionError = it },
        canShowNewNoticeIdentity = canShowNewNoticeIdentity,
        canShowInventoryOfferPreview = canShowInventoryOfferPreview,
    )
    ThemedCard(
        containerColor = cardSurfaceStyle.containerColor,
        border = cardSurfaceStyle.border,
        accentBarColor = cardSurfaceStyle.accentBarColor,
        modifier = Modifier
            .fillMaxWidth()
            .clip(look.cardShape)
            .then(
                if (isUnread) {
                    Modifier.audioClickable(role = Role.Button) { host.session.markNotificationRead(item.id) }
                } else {
                    Modifier
                },
            )
            .testTag("notification_card_${item.kind.name.lowercase()}"),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            verticalAlignment = Alignment.Top,
        ) {
            NotificationCardLeadingIcon(
                item = item,
                alertSeverity = alertSeverity,
                severityAccentColor = severityAccentColor,
                isCautionCard = isCautionCard,
                liveOffer = liveOffer,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                NotificationCardTitleRow(
                    item = item,
                    isUnread = isUnread,
                    isCautionCard = isCautionCard,
                )
                NotificationCardBodyContent(
                    host = host,
                    item = item,
                    isCautionCard = isCautionCard,
                    hideNames = hideNames,
                )
                NotificationCardAttachmentsSection(cardCtx)
                NotificationCardActiveActions(cardCtx)
            }
        }
    }
}

@Composable
internal fun NotificationRegionRestartEvacuationHost(
    host: ViewerHost,
    item: NotificationRecord,
    isConnected: Boolean,
    disconnectedMsg: String,
    onDisconnected: (String) -> Unit,
) {
    val regionRestartState by host.session.regionRestartState.collectAsStateWithLifecycle()
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val allLandmarks by host.session.allLandmarks.collectAsStateWithLifecycle()
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    LaunchedEffect(isConnected, item.id) {
        if (isConnected && favoriteLandmarks.isEmpty() && allLandmarks.isEmpty()) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.loadPlacesFolders()
            }
        }
    }
    val landmarkFallbackName = stringResource(R.string.region_restart_landmark_fallback_name)
    val landmarks = remember(favoriteLandmarks, allLandmarks, inventory, landmarkFallbackName) {
        buildRestartLandmarkOptions(
            favorites = favoriteLandmarks,
            allLandmarks = allLandmarks,
            inventory = inventory,
            fallbackName = landmarkFallbackName,
        )
    }
    val matchedRestart = regionRestartState?.takeIf { it.notificationId == item.id }
        ?: regionRestartState
    NotificationRegionRestartEvacuationSection(
        item = item,
        restartState = matchedRestart,
        landmarks = landmarks,
        isConnected = isConnected,
        onTeleportToLandmark = { option ->
            if (runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                    host.session.teleportToLandmark(option.assetId, option.name)
                }
            ) {
                host.session.dismissNotification(item.id)
            }
        },
        onTeleportHome = {
            if (runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                    host.session.teleportHome()
                }
            ) {
                host.session.dismissNotification(item.id)
            }
        },
        onStay = { host.session.dismissNotification(item.id) },
        onDismiss = { host.session.dismissNotification(item.id) },
    )
}

@Composable
internal fun ScriptPermissionNotificationActions(
    host: ViewerHost,
    itemId: String,
    livePermission: ScriptPermissionPrompt,
    isCautionCard: Boolean,
    isConnected: Boolean,
    disconnectedMsg: String,
    onDisconnected: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val objectLabel = livePermission.objectName.ifBlank { stringResource(R.string.system_dialog_scripted_object_fallback) }
    val ownerLabel = livePermission.objectOwner.ifBlank { stringResource(R.string.system_dialog_unknown_fallback) }
    val permsLabel = livePermission.permissionLabels.joinToString(", ")
    val isolatedObjectLabel = LocaleFormatters.isolateBidi(objectLabel)
    val isolatedOwnerLabel = LocaleFormatters.isolateBidi(ownerLabel)
    val grantPermCd = stringResource(R.string.social_script_perm_grant_cd, permsLabel, isolatedObjectLabel, isolatedOwnerLabel)
    val denyPermCd = stringResource(R.string.social_script_perm_deny_cd, permsLabel, isolatedObjectLabel, isolatedOwnerLabel)
    val ignorePermCd = stringResource(R.string.social_script_perm_ignore_cd, permsLabel, isolatedObjectLabel, isolatedOwnerLabel)
    val blockObjectCd = stringResource(R.string.social_script_perm_block_object_cd, isolatedObjectLabel, isolatedOwnerLabel)

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = LocalLinkpointDensity.current.microSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = listSpacing,
        ) { itemModifier ->
            if (isCautionCard) {
                ThemedButton(
                    onClick = {
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.answerScriptPermission(livePermission, grant = true)
                        }
                    },
                    enabled = isConnected,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = grantPermCd
                        }
                        .testTag("notif_script_perm_grant_$itemId"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.shell_notification_center_grant))
                }
                ThemedButton(
                    onClick = {
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.answerScriptPermission(livePermission, grant = false)
                        }
                    },
                    enabled = isConnected,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                    ),
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = denyPermCd
                        }
                        .testTag("notif_script_perm_deny_$itemId"),
                ) {
                    Text(stringResource(R.string.shell_notification_center_deny), fontWeight = FontWeight.Bold)
                }
            } else {
                ThemedButton(
                    onClick = {
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.answerScriptPermission(livePermission, grant = false)
                        }
                    },
                    enabled = isConnected,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = denyPermCd
                        }
                        .testTag("notif_script_perm_deny_$itemId"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.shell_notification_center_deny))
                }
                ThemedButton(
                    onClick = {
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.answerScriptPermission(livePermission, grant = true)
                        }
                    },
                    enabled = isConnected,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = grantPermCd
                        }
                        .testTag("notif_script_perm_grant_$itemId"),
                ) {
                    Text(stringResource(R.string.shell_notification_center_grant))
                }
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(listSpacing, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.muteEntity(livePermission.taskId, objectLabel, isObject = true)
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = blockObjectCd
                    }
                    .testTag("notif_script_perm_block_object_$itemId"),
            ) {
                Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.system_dialog_block_object))
            }
            ThemedButton(
                onClick = { host.session.ignoreScriptPermission(livePermission) },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = ignorePermCd
                    }
                    .testTag("notif_script_perm_ignore_$itemId"),
            ) {
                Text(stringResource(R.string.shell_root_ignore))
            }
        }
    }
}

@Composable
internal fun DismissActionRow(
    buttonTestTag: String? = null,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = LocalLinkpointDensity.current.microSpacing),
        horizontalArrangement = Arrangement.End,
    ) {
        ThemedButton(
            onClick = onDismiss,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .then(if (buttonTestTag != null) Modifier.testTag(buttonTestTag) else Modifier),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(R.string.shell_notification_center_dismiss))
        }
    }
}

internal const val LANDMARK_ASSET_TYPE = 3
internal val ZERO_UUID = UUID(0L, 0L)

/**
 * The identity a stored notification id carries, or null when it carries none.
 *
 * Notification records persist sender/session ids as text, and the nil UUID
 * parses successfully, so a plain `UUID.fromString` null check treated a
 * nil sender as a real friend (its presence toast offered to open the nil
 * agent's profile) and a nil voice session as callable (the missed-call row
 * offered Call Back into the nil session, targeting the nil agent). The nil
 * UUID, a blank id and a non-UUID value all identify nobody/no session, so
 * identity-gated actions stay hidden for them; any other stored UUID is
 * returned exactly as parsed. The group-notice path already gated on
 * [ZERO_UUID] the same way.
 */
internal fun notificationIdentityUuid(raw: String?): UUID? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull() ?: return null
    return parsed.takeIf { it != ZERO_UUID }
}

/** Label and leading icon spec for the primary accept CTA of a [PendingOffer] card. */
@Immutable
internal data class OfferAcceptActionSpec(
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
)

/** Maps each [PendingOffer] subtype to its typed CTA label resource and leading icon. */
internal fun resolveOfferAcceptActionSpec(offer: PendingOffer): OfferAcceptActionSpec = when (offer) {
    is PendingOffer.Lure -> OfferAcceptActionSpec(
        labelRes = R.string.shell_notification_center_accept_teleport,
        icon = LinkpointIcons.World.TeleportZap,
    )

    is PendingOffer.TeleportRequest -> OfferAcceptActionSpec(
        labelRes = R.string.shell_notification_center_send_teleport,
        icon = LinkpointIcons.World.TeleportZap,
    )

    is PendingOffer.InventoryOffer -> OfferAcceptActionSpec(
        labelRes = R.string.shell_notification_center_accept_item,
        icon = LinkpointIcons.Inventory.Object,
    )

    is PendingOffer.Friend -> OfferAcceptActionSpec(
        labelRes = R.string.shell_notification_center_accept_friend,
        icon = LinkpointIcons.Avatar.AddFriend,
    )

    is PendingOffer.GroupInvitation -> OfferAcceptActionSpec(
        labelRes = R.string.shell_notification_center_join_group,
        icon = LinkpointIcons.Avatar.NearbyGroup,
    )

    is PendingOffer.ConferenceInvitation -> OfferAcceptActionSpec(
        labelRes = R.string.shell_notification_center_join_chat,
        icon = LinkpointIcons.Comms.Chat,
    )
}

internal fun offerNotificationIcon(
    liveOffer: PendingOffer?,
    offerSubtype: NotificationOfferSubtype?,
): ImageVector = when {
    liveOffer is PendingOffer.Friend || (liveOffer == null && offerSubtype == NotificationOfferSubtype.FRIEND) ->
        LinkpointIcons.Avatar.AddFriend

    liveOffer is PendingOffer.InventoryOffer || (liveOffer == null && offerSubtype == NotificationOfferSubtype.INVENTORY) ->
        LinkpointIcons.Inventory.Object

    liveOffer is PendingOffer.GroupInvitation ||
        liveOffer is PendingOffer.ConferenceInvitation ||
        (
            liveOffer == null &&
                (
                    offerSubtype == NotificationOfferSubtype.GROUP_INVITATION ||
                        offerSubtype == NotificationOfferSubtype.CONFERENCE_INVITATION
                    )
            ) ->
        LinkpointIcons.Avatar.NearbyGroup

    else -> LinkpointIcons.World.TeleportTakeoff
}
