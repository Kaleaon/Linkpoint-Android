package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ExperiencePermissionDecision
import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

internal fun isTeleportRequestBlockedByRlva(
    rlvaEnabled: Boolean,
    rlva: RlvaEngine,
    offer: PendingOffer,
): Boolean = rlvaEnabled &&
    offer is PendingOffer.TeleportRequest &&
    !MuteListCodec.isLinden(offer.fromName) &&
    !rlva.canAcceptTeleportRequest(offer.fromId)

@Composable
internal fun OfferSheetContent(
    host: ViewerHost,
    offer: PendingOffer,
    queueSize: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    reconnectingNotice: String?,
    onDisconnected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }
    val lureBlockedByRlva = remember(rlvaEnabled, rlvaRestrictions, offer) {
        rlvaEnabled && offer is PendingOffer.Lure &&
            !host.session.rlva.canAcceptTeleportLure(offer.fromAgentId)
    }
    val teleportRequestBlockedByRlva = remember(rlvaEnabled, rlvaRestrictions, offer) {
        isTeleportRequestBlockedByRlva(
            rlvaEnabled = rlvaEnabled,
            rlva = host.session.rlva,
            offer = offer,
        )
    }
    val blockableSenderId = if (offer is PendingOffer.GroupInvitation) {
        null
    } else {
        offer.fromAgentId?.takeIf { it != UUID(0, 0) && it != host.session.selfId }
    }

    val (categoryLabel, icon) = when (offer) {
        is PendingOffer.Lure -> stringResource(R.string.system_dialog_category_teleport_lure) to LinkpointIcons.World.LocationPlace

        is PendingOffer.TeleportRequest -> stringResource(R.string.system_dialog_category_teleport_request) to LinkpointIcons.World.LocationPlace

        is PendingOffer.Friend -> stringResource(R.string.system_dialog_category_friendship_offer) to LinkpointIcons.Avatar.NearbyGroup

        is PendingOffer.InventoryOffer ->
            (
                if (offer.isTaskOffer) {
                    stringResource(R.string.system_dialog_category_object_inventory_offer)
                } else {
                    stringResource(R.string.system_dialog_category_inventory_offer)
                }
                ) to LinkpointIcons.Inventory.Object

        is PendingOffer.GroupInvitation -> stringResource(R.string.system_dialog_category_group_invitation) to LinkpointIcons.Avatar.NearbyGroup

        is PendingOffer.ConferenceInvitation -> stringResource(R.string.system_dialog_category_conference_invitation) to LinkpointIcons.Avatar.NearbyGroup
    }

    val displaySender = resolveOfferDisplaySender(
        offer = offer,
        hideNames = hideNames,
        anonymousResidentLabel = stringResource(R.string.system_dialog_anonymous_resident),
    )

    SystemDialogSheetContainer(
        categoryLabel = categoryLabel,
        icon = icon,
        queueSize = queueSize,
        onClose = {
            val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                host.session.declineOffer(offer)
            }
        },
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        sheetTestTag = "pending_offers_banner",
        isUrgent = offer is PendingOffer.Lure || offer is PendingOffer.TeleportRequest,
        transitionAudioKey = "offer:${offer.id}",
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "offer_reconnecting_banner")
        } else if (!reconnectingNotice.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = reconnectingNotice,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("offer_reconnecting_notice"),
            )
        }
        when (offer) {
            is PendingOffer.InventoryOffer -> {
                val assetTypeLabel =
                    stringResource(NotecardReaderLogic.typeLabelResForAssetType(offer.assetType))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = offer.text.ifBlank { assetTypeLabel },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointHeading(),
                    )
                    ThemedSurface(
                        shape = MaterialTheme.shapes.extraSmall,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = assetTypeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = if (offer.isTaskOffer) {
                        stringResource(R.string.system_dialog_offer_from_task, displaySender)
                    } else {
                        stringResource(R.string.system_dialog_offer_from, displaySender)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            is PendingOffer.GroupInvitation -> {
                Text(
                    text = offer.groupName.ifBlank { "—" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.linkpointHeading(),
                )
                Text(
                    text = stringResource(R.string.system_dialog_group_invited_by, displaySender),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val paid = offer.membershipFee > 0
                ThemedSurface(
                    shape = MaterialTheme.shapes.small,
                    containerColor = if (paid) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = if (paid) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.testTag("group_invite_fee_badge"),
                ) {
                    Text(
                        text = if (paid) {
                            stringResource(
                                R.string.system_dialog_group_enrollment_fee_paid,
                                LocaleFormatters.formatLinden(offer.membershipFee),
                            )
                        } else {
                            stringResource(
                                R.string.system_dialog_group_enrollment_fee_free,
                                LocaleFormatters.formatLinden(0),
                            )
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        ),
                    )
                }
                if (offer.text.isNotBlank()) {
                    Text(
                        text = offer.text,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            is PendingOffer.ConferenceInvitation -> {
                Text(
                    text = offer.sessionName.ifBlank { stringResource(R.string.system_dialog_conference_fallback) },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.system_dialog_group_invited_by, displaySender),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (offer.text.isNotBlank()) {
                    Text(
                        text = offer.text,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            is PendingOffer.Lure, is PendingOffer.Friend, is PendingOffer.TeleportRequest -> {
                val what = when (offer) {
                    is PendingOffer.Lure -> stringResource(R.string.system_dialog_offer_action_lure)
                    is PendingOffer.TeleportRequest -> stringResource(R.string.system_dialog_offer_action_tp_request)
                    else -> stringResource(R.string.system_dialog_offer_action_friend)
                }
                Text(
                    text = stringResource(R.string.system_dialog_offer_sender_action, displaySender, what),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.linkpointHeading(),
                )
                if (offer.text.isNotBlank()) {
                    Text(
                        text = offer.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (lureBlockedByRlva) {
                    Text(
                        text = stringResource(R.string.system_dialog_lure_rlva_blocked),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (teleportRequestBlockedByRlva) {
                    Text(
                        text = stringResource(R.string.system_dialog_tp_request_rlva_blocked),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        val acceptLabel = when (offer) {
            is PendingOffer.GroupInvitation ->
                if (offer.membershipFee > 0) {
                    stringResource(
                        R.string.system_dialog_offer_pay_and_join,
                        LocaleFormatters.formatLinden(offer.membershipFee),
                    )
                } else {
                    stringResource(R.string.system_dialog_offer_join_group)
                }

            is PendingOffer.ConferenceInvitation -> stringResource(R.string.system_dialog_offer_join)

            is PendingOffer.TeleportRequest -> stringResource(R.string.system_dialog_offer_send_teleport)

            is PendingOffer.Lure -> stringResource(R.string.system_dialog_offer_teleport)

            else -> stringResource(R.string.system_dialog_offer_accept)
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = {
                    if (runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.acceptOffer(offer)
                        } && offer is PendingOffer.ConferenceInvitation
                    ) {
                        host.conferenceTarget.value = offer.sessionId to offer.sessionName
                    }
                },
                enabled = isConnected && !lureBlockedByRlva && !teleportRequestBlockedByRlva,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offer_accept_button"),
            ) {
                Text(acceptLabel)
            }
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.declineOffer(offer)
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offer_decline_button"),
            ) {
                Text(stringResource(R.string.system_dialog_offer_decline))
            }
            if (blockableSenderId != null) {
                ThemedButton(
                    onClick = {
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.declineOffer(offer)
                            host.session.muteEntity(
                                blockableSenderId,
                                offer.fromName,
                                isObject = (offer as? PendingOffer.InventoryOffer)?.isTaskOffer == true,
                            )
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offer_block_button"),
                ) {
                    Text(stringResource(R.string.system_dialog_offer_block), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
internal fun ScriptPermissionSheetContent(
    host: ViewerHost,
    prompt: ScriptPermissionPrompt,
    queueSize: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    reconnectingNotice: String?,
    onDisconnected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val objectLabel = prompt.objectName.ifBlank { stringResource(R.string.system_dialog_scripted_object_fallback) }
    val ownerLabel = prompt.objectOwner.ifBlank { stringResource(R.string.system_dialog_unknown_fallback) }
    val permsLabel = prompt.permissionLabels.joinToString(", ")
    val permissionAnnouncement = stringResource(
        R.string.system_dialog_script_permission_announcement,
        objectLabel,
        ownerLabel,
        permsLabel,
    )

    SystemDialogSheetContainer(
        categoryLabel = stringResource(R.string.system_dialog_category_script_permission),
        icon = LinkpointIcons.System.Security,
        queueSize = queueSize,
        onClose = { host.session.ignoreScriptPermission(prompt) },
        modifier = modifier,
        sheetTestTag = "script_permission_banner",
        transitionAudioKey = "script_permission:${prompt.taskId}:${prompt.itemId}:${prompt.questions}",
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "script_permission_reconnecting_banner")
        } else if (!reconnectingNotice.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = reconnectingNotice,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("script_permission_reconnecting_notice"),
            )
        }
        Text(
            text = objectLabel,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.linkpointHeading(),
        )
        Text(
            text = stringResource(R.string.system_dialog_script_owner, ownerLabel),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.social_social_and_rlva_requests, permsLabel),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = permissionAnnouncement,
            ),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val blockObjectCd = stringResource(R.string.social_script_perm_block_object_cd, objectLabel, ownerLabel)
            val ignorePermCd = stringResource(R.string.social_script_perm_ignore_cd, permsLabel, objectLabel, ownerLabel)
            val denyPermCd = stringResource(R.string.social_script_perm_deny_cd, permsLabel, objectLabel, ownerLabel)
            val grantPermCd = stringResource(R.string.social_script_perm_grant_cd, permsLabel, objectLabel, ownerLabel)
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.muteEntity(prompt.taskId, objectLabel, isObject = true)
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = blockObjectCd
                    }
                    .testTag("script_permission_block_object"),
            ) {
                Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.system_dialog_block_object))
            }
            ThemedButton(
                onClick = { host.session.ignoreScriptPermission(prompt) },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = ignorePermCd
                    }
                    .testTag("script_permission_ignore"),
            ) {
                Text(stringResource(R.string.shell_root_ignore))
            }
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.answerScriptPermission(prompt, grant = false)
                    }
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = denyPermCd
                    }
                    .testTag("script_permission_deny"),
            ) {
                Text(stringResource(R.string.social_social_and_rlva_deny))
            }
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        host.session.answerScriptPermission(prompt, grant = true)
                    }
                },
                enabled = isConnected,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = grantPermCd
                    }
                    .testTag("script_permission_grant"),
            ) {
                Text(stringResource(R.string.social_social_and_rlva_grant))
            }
        }
    }
}

@Composable
internal fun ExperiencePermissionSheetContent(
    host: ViewerHost,
    prompt: ExperiencePermissionPrompt,
    queueSize: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    reconnectingNotice: String?,
    onDisconnected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var isSubmitting by remember(prompt.experienceId) { mutableStateOf(false) }
    var actionError by remember(prompt.experienceId) { mutableStateOf<String?>(null) }

    val titleLabel = prompt.displayTitle
    val ownerLabel = prompt.displayOwner
    val objectLabel = prompt.displayObjectName
    val explanationLabel = stringResource(R.string.system_dialog_experience_permission_explanation)
    val summaryText = prompt.displayDescription
    val inlineError = actionError ?: reconnectingNotice

    fun submitDecision(decision: ExperiencePermissionDecision) {
        if (isSubmitting) return
        if (decision != ExperiencePermissionDecision.IGNORE && !isConnected) {
            actionError = disconnectedMsg
            onDisconnected(disconnectedMsg)
            return
        }
        isSubmitting = true
        actionError = null
        val _ = coroutineScope.launch {
            try {
                val result = host.session.answerExperiencePermission(prompt, decision)
                val err = result.exceptionOrNull()
                if (err != null) {
                    actionError = err.toUserFacingError(ctx, fallbackMessage = disconnectedMsg)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                isSubmitting = false
            }
        }
    }

    SystemDialogSheetContainer(
        categoryLabel = stringResource(R.string.system_dialog_category_experience_permission),
        icon = LinkpointIcons.System.Security,
        queueSize = queueSize,
        onClose = { submitDecision(ExperiencePermissionDecision.IGNORE) },
        modifier = modifier,
        sheetTestTag = "experience_permission_banner",
        transitionAudioKey = "experience_permission:${prompt.experienceId}:${prompt.objectId}",
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "experience_permission_reconnecting_banner")
        } else if (!inlineError.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = inlineError,
                tone = StatusBadgeTone.ERROR,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("experience_permission_error"),
            )
        }
        Text(
            text = titleLabel,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.linkpointHeading(),
        )
        Text(
            text = stringResource(R.string.system_dialog_script_owner, ownerLabel),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (objectLabel.isNotBlank() && objectLabel != titleLabel) {
            Text(
                text = stringResource(R.string.system_dialog_experience_object_label, objectLabel),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (prompt.summary == null) {
            Text(
                text = stringResource(R.string.system_dialog_experience_id_label, prompt.experienceId.toString()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (summaryText.isNotBlank()) {
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        val announcementText = stringResource(
            R.string.system_dialog_experience_permission_announcement,
            titleLabel,
            ownerLabel,
            explanationLabel,
        )
        val blockContentDescription = stringResource(
            R.string.system_dialog_experience_block_cd,
            titleLabel,
            ownerLabel,
        )
        val ignoreContentDescription = stringResource(
            R.string.system_dialog_experience_ignore_cd,
            titleLabel,
            ownerLabel,
        )
        val allowContentDescription = stringResource(
            R.string.system_dialog_experience_allow_cd,
            titleLabel,
            ownerLabel,
        )
        Text(
            text = explanationLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = announcementText,
            ),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = { submitDecision(ExperiencePermissionDecision.BLOCK) },
                enabled = isConnected && !isSubmitting,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = blockContentDescription
                    }
                    .testTag("experience_permission_block"),
            ) {
                Text(
                    text = stringResource(R.string.system_dialog_experience_block),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            ThemedButton(
                onClick = { submitDecision(ExperiencePermissionDecision.IGNORE) },
                enabled = !isSubmitting,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = ignoreContentDescription
                    }
                    .testTag("experience_permission_ignore"),
            ) {
                Text(stringResource(R.string.system_dialog_experience_ignore))
            }
            ThemedButton(
                onClick = { submitDecision(ExperiencePermissionDecision.ALLOW) },
                enabled = isConnected && !isSubmitting,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = allowContentDescription
                    }
                    .testTag("experience_permission_allow"),
            ) {
                Text(stringResource(R.string.system_dialog_experience_allow))
            }
        }
    }
}
