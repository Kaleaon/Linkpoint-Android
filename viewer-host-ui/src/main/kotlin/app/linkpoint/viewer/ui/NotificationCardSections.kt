package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ExperiencePermissionDecision
import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.calibrateThemedButtonColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

class NotificationCardContext(
    val host: ViewerHost,
    val item: NotificationRecord,
    val cs: ColorScheme,
    val lpColors: LinkpointColors,
    val look: ResolvedLook,
    val isCautionCard: Boolean,
    val isUnread: Boolean,
    val livePermission: ScriptPermissionPrompt?,
    val liveExperiencePermission: ExperiencePermissionPrompt?,
    val liveOffer: PendingOffer?,
    val liveDialog: app.linkpoint.core.model.ScriptDialog?,
    val historyDialogEntry: app.linkpoint.core.model.ScriptDialogHistoryEntry?,
    val liveGroupNotice: GroupNotice?,
    val isConnected: Boolean,
    val disconnectedMsg: String,
    val cardScope: CoroutineScope,
    val onDisconnected: (String) -> Unit,
    val showGroupAttachmentActions: Boolean,
    val itemUrl: String?,
    val getReconnectingNotice: () -> String?,
    val setReconnectingNotice: (String?) -> Unit,
    val getExperienceSubmitting: () -> Boolean,
    val setExperienceSubmitting: (Boolean) -> Unit,
    val getExperienceActionError: () -> String?,
    val setExperienceActionError: (String?) -> Unit,
    val canShowNewNoticeIdentity: Boolean,
    val canShowInventoryOfferPreview: Boolean,
) {
    var reconnectingNotice: String? get() = getReconnectingNotice()
        set(v) = setReconnectingNotice(v)
    var experienceSubmitting: Boolean get() = getExperienceSubmitting()
        set(v) = setExperienceSubmitting(v)
    var experienceActionError: String? get() = getExperienceActionError()
        set(v) = setExperienceActionError(v)
}

@Composable
fun NotificationCardAttachmentsSection(card: NotificationCardContext) {
    with(card) {
        val showGroupAttachmentBox = item.kind == NotificationKind.GROUP_NOTICE &&
            (liveGroupNotice?.hasAttachment == true || item.hasAttachment)
        if (showGroupAttachmentBox) {
            val attachmentAssetType = liveGroupNotice?.attachmentAssetType
                ?: item.attachmentAssetType
            val localizedAttachmentType = attachmentAssetType?.let {
                stringResource(NotecardReaderLogic.typeLabelResForAssetType(it))
            }
            val attachmentTitle = liveGroupNotice?.attachmentName
                ?: item.attachmentName
                ?: localizedAttachmentType
                ?: liveGroupNotice?.attachmentTypeLabel
                ?: item.attachmentTypeLabel
                ?: stringResource(ViewerResourceBridge.stringResByName("social_notice_attachment_fallback", "Attachment"))
            val attachmentType = localizedAttachmentType
                ?: liveGroupNotice?.attachmentTypeLabel
                ?: item.attachmentTypeLabel
                ?: stringResource(ViewerResourceBridge.stringResByName("social_notice_item_fallback", "Item"))
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(LocalLinkpointLook.current.densityTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = if (attachmentAssetType == LANDMARK_ASSET_TYPE) {
                                LinkpointIcons.World.LandmarkPin
                            } else {
                                LinkpointIcons.Comms.Attach
                            },
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "$attachmentTitle ($attachmentType)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    val groupNotice = liveGroupNotice
                    if (showGroupAttachmentActions && groupNotice != null) {
                        val attachmentSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                        AdaptiveCardActionBar(
                            actions = listOf(
                                AdaptiveCardButtonAction(
                                    label = stringResource(ViewerResourceBridge.stringResByName("social_info_save_attachment", "Save Attachment")),
                                    enabled = isConnected,
                                    variant = ThemedButtonVariant.PRIMARY,
                                    onClick = {
                                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                                            host.session.acceptGroupNoticeAttachment(groupNotice)
                                        }
                                    },
                                    testTag = "notif_group_notice_save_${item.id}",
                                ),
                                AdaptiveCardButtonAction(
                                    label = stringResource(UiComponentsR.string.shell_notification_center_decline),
                                    enabled = isConnected,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    onClick = {
                                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                                            host.session.declineGroupNoticeAttachment(groupNotice)
                                        }
                                    },
                                    testTag = "notif_group_notice_decline_${item.id}",
                                ),
                            ),
                            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                            horizontalSpacing = attachmentSpacing,
                            verticalSpacing = attachmentSpacing,
                        )
                    }
                }
            }
        }

        if (canShowInventoryOfferPreview && item.isActive && liveOffer is PendingOffer.InventoryOffer) {
            val offerAssetType = liveOffer.assetType
            val offerItemName = liveOffer.text.trim().takeIf { it.isNotBlank() }
                ?: stringResource(ViewerResourceBridge.stringResByName("social_notice_item_fallback", "Item"))
            val offerAssetTypeLabel = offerAssetType.takeIf { it >= 0 }?.let {
                stringResource(NotecardReaderLogic.typeLabelResForAssetType(it))
            } ?: stringResource(ViewerResourceBridge.stringResByName("social_notice_item_fallback", "Item"))
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainerHighest,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("notif_offer_inventory_preview_${item.id}"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(LocalLinkpointLook.current.densityTokens.cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = if (offerAssetType == LANDMARK_ASSET_TYPE) {
                            LinkpointIcons.World.LandmarkPin
                        } else {
                            LinkpointIcons.Inventory.Object
                        },
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "$offerItemName ($offerAssetTypeLabel)",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (item.kind == NotificationKind.WEB_LINK && !itemUrl.isNullOrBlank()) {
            val itemHost = item.host
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainerLowest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(LocalLinkpointLook.current.densityTokens.cardPadding)) {
                    if (!itemHost.isNullOrBlank()) {
                        Text(
                            text = itemHost,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary,
                        )
                    }
                    Text(
                        text = itemUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun NotificationCardActiveActions(card: NotificationCardContext) {
    with(card) {
        if (item.isActive) {
            if (!isConnected && (
                    item.kind == NotificationKind.SCRIPT_PERMISSION ||
                        item.kind == NotificationKind.EXPERIENCE_PERMISSION ||
                        item.kind == NotificationKind.OFFER ||
                        (item.kind == NotificationKind.SIMULATOR_ALERT && RegionRestartAlertDetector.isRegionRestartAlert(item))
                    )
            ) {
                SimulatorReconnectingBanner(testTag = "notif_reconnecting_banner_${item.id}")
            } else if (!experienceActionError.isNullOrBlank() && item.kind == NotificationKind.EXPERIENCE_PERMISSION) {
                ThemedInlineStatusBanner(
                    message = experienceActionError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("notif_experience_error_${item.id}"),
                )
            } else if (!reconnectingNotice.isNullOrBlank() && item.kind != NotificationKind.SCRIPT_DIALOG) {
                ThemedInlineStatusBanner(
                    message = reconnectingNotice.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("notif_reconnecting_notice_${item.id}"),
                )
            }
            when (item.kind) {
                NotificationKind.SCRIPT_PERMISSION -> if (livePermission != null) {
                    ScriptPermissionNotificationActions(
                        host = host,
                        itemId = item.id,
                        livePermission = livePermission,
                        isCautionCard = isCautionCard,
                        isConnected = isConnected,
                        disconnectedMsg = disconnectedMsg,
                        onDisconnected = onDisconnected,
                    )
                } else {
                    DismissActionRow { host.session.dismissNotification(item.id) }
                }

                NotificationKind.EXPERIENCE_PERMISSION -> if (liveExperiencePermission != null) {
                    NotificationExperiencePermissionActions(card, liveExperiencePermission)
                } else {
                    DismissActionRow { host.session.dismissNotification(item.id) }
                }

                NotificationKind.WEB_LINK -> {
                    AdaptiveActionButtonGroup(
                        modifier = Modifier.fillMaxWidth().padding(top = LocalLinkpointDensity.current.microSpacing),
                        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    ) { itemModifier ->
                        ThemedButton(
                            onClick = {
                                host.session.markNotificationRead(item.id)
                                host.openWebLinkCaution(item)
                            },
                            modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_open_link", "Open Link")))
                        }
                        ThemedButton(
                            onClick = { host.session.dismissNotification(item.id) },
                            modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_dismiss", "Dismiss")))
                        }
                    }
                }

                NotificationKind.OFFER -> if (liveOffer != null) {
                    NotificationOfferActions(card, liveOffer)
                } else {
                    DismissActionRow { host.session.dismissNotification(item.id) }
                }

                NotificationKind.SCRIPT_DIALOG -> NotificationScriptDialogActions(card, liveDialog)

                NotificationKind.SIMULATOR_ALERT -> {
                    if (RegionRestartAlertDetector.isRegionRestartAlert(item)) {
                        NotificationRegionRestartEvacuationHost(
                            host = host,
                            item = item,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            onDisconnected = onDisconnected,
                        )
                    } else {
                        DismissActionRow { host.session.dismissNotification(item.id) }
                    }
                }

                NotificationKind.MISSED_VOICE_CALL -> {
                    val sessionUuid = notificationIdentityUuid(item.voiceSessionId)
                    val callerUuid = notificationIdentityUuid(item.senderId)
                    if (sessionUuid != null) {
                        AdaptiveActionButtonGroup(
                            modifier = Modifier.fillMaxWidth().padding(top = LocalLinkpointDensity.current.microSpacing),
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        ) { itemModifier ->
                            ThemedButton(
                                onClick = {
                                    host.callBackMissedVoiceCall(
                                        sessionId = sessionUuid,
                                        label = item.title,
                                        isGroupCall = item.voiceIsGroupCall,
                                        targetAgentId = callerUuid,
                                        notificationId = item.id,
                                    )
                                },
                                modifier = itemModifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("notif_missed_call_callback"),
                            ) {
                                Text(stringResource(UiComponentsR.string.shell_notification_center_call_back))
                            }
                            ThemedButton(
                                onClick = { host.session.dismissNotification(item.id) },
                                modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_dismiss", "Dismiss")))
                            }
                        }
                    } else {
                        DismissActionRow { host.session.dismissNotification(item.id) }
                    }
                }

                NotificationKind.GROUP_NOTICE -> {
                    NotificationGroupNoticeActions(card)
                }

                NotificationKind.FRIEND_PRESENCE -> {
                    DismissActionRow { host.session.dismissNotification(item.id) }
                }
            }
        }
    }
}

@Composable
private fun NotificationExperiencePermissionActions(
    card: NotificationCardContext,
    liveExperiencePermission: ExperiencePermissionPrompt,
) {
    // Localized fallback for experience-permission failures; raw exception
    // text must not reach the UI (UiErrorMapping guardrail).
    val experienceErrorFallback = stringResource(ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."))
    with(card) {
        fun submitCardExperienceDecision(decision: ExperiencePermissionDecision) {
            if (experienceSubmitting) return
            if (decision != ExperiencePermissionDecision.IGNORE && !isConnected) {
                experienceActionError = disconnectedMsg
                onDisconnected(disconnectedMsg)
                return
            }
            experienceSubmitting = true
            experienceActionError = null
            val _ = cardScope.launch {
                try {
                    val result = host.session.answerExperiencePermission(liveExperiencePermission, decision)
                    val err = result.exceptionOrNull()
                    if (err != null) {
                        experienceActionError = experienceErrorFallback
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    experienceSubmitting = false
                }
            }
        }
        val isolatedExpTitle = LocaleFormatters.isolateBidi(liveExperiencePermission.displayTitle)
        val isolatedExpOwner = LocaleFormatters.isolateBidi(liveExperiencePermission.displayOwner)
        val allowDescription = stringResource(
            ViewerResourceBridge.stringResByName("system_dialog_experience_allow_cd", "Allow Experience %1\$s (Owner: %2\$s)"),
            isolatedExpTitle,
            isolatedExpOwner,
        )
        val ignoreDescription = stringResource(
            ViewerResourceBridge.stringResByName("system_dialog_experience_ignore_cd", "Ignore Experience %1\$s (Owner: %2\$s)"),
            isolatedExpTitle,
            isolatedExpOwner,
        )
        val blockDescription = stringResource(
            ViewerResourceBridge.stringResByName("system_dialog_experience_block_cd", "Block Experience %1\$s (Owner: %2\$s)"),
            isolatedExpTitle,
            isolatedExpOwner,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = LocalLinkpointDensity.current.microSpacing),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = { submitCardExperienceDecision(ExperiencePermissionDecision.ALLOW) },
                enabled = isConnected && !experienceSubmitting,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = allowDescription
                    }
                    .testTag("notif_experience_allow_${item.id}"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("system_dialog_experience_allow", "Allow")))
            }
            ThemedButton(
                onClick = { submitCardExperienceDecision(ExperiencePermissionDecision.IGNORE) },
                enabled = !experienceSubmitting,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = ignoreDescription
                    }
                    .testTag("notif_experience_ignore_${item.id}"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("system_dialog_experience_ignore", "Ignore")))
            }
            ThemedButton(
                onClick = { submitCardExperienceDecision(ExperiencePermissionDecision.BLOCK) },
                enabled = isConnected && !experienceSubmitting,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = blockDescription
                    }
                    .testTag("notif_experience_block_${item.id}"),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("system_dialog_experience_block", "Block")),
                    color = cs.error,
                )
            }
        }
    }
}

@Composable
private fun NotificationOfferActions(
    card: NotificationCardContext,
    liveOffer: PendingOffer,
) {
    with(card) {
        val blockableId = if (liveOffer is PendingOffer.GroupInvitation) {
            null
        } else {
            liveOffer.fromAgentId?.takeIf { it != UUID(0, 0) && it != host.session.selfId }
        }
        val acceptSpec = resolveOfferAcceptActionSpec(liveOffer)
        val offerActions = buildList {
            add(
                AdaptiveCardButtonAction(
                    label = stringResource(acceptSpec.labelRes),
                    icon = acceptSpec.icon,
                    onClick = {
                        if (runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                                host.session.acceptOffer(liveOffer)
                            } && liveOffer is PendingOffer.ConferenceInvitation
                        ) {
                            host.conferenceTarget.value = liveOffer.sessionId to liveOffer.sessionName
                            host.closeNotificationDrawer()
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.PRIMARY,
                    testTag = "notif_offer_accept_${item.id}",
                ),
            )
            add(
                AdaptiveCardButtonAction(
                    label = stringResource(UiComponentsR.string.shell_notification_center_decline),
                    onClick = {
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            host.session.declineOffer(liveOffer)
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    testTag = "notif_offer_decline_${item.id}",
                ),
            )
            if (blockableId != null) {
                add(
                    AdaptiveCardButtonAction(
                        label = stringResource(ViewerResourceBridge.stringResByName("shell_more_block", "Block")),
                        onClick = {
                            val blockType = offerBlockMuteType(liveOffer)
                            val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                                host.session.muteEntity(
                                    blockableId,
                                    liveOffer.fromName.ifBlank { if (blockType == MuteType.GROUP) "Group" else "Resident" },
                                    muteType = blockType,
                                )
                                host.session.declineOffer(liveOffer)
                            }
                        },
                        enabled = isConnected,
                        destructive = true,
                        border = LocalLinkpointLook.current.borderStroke(
                            color = cs.error,
                            width = LocalLinkpointLook.current.controlBorderWidth,
                        ),
                        colors = calibrateThemedButtonColors(
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                            variant = ThemedButtonVariant.OUTLINED,
                            look = LocalLinkpointLook.current,
                            colorScheme = cs,
                        ),
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "notif_offer_block_${item.id}",
                    ),
                )
            }
        }
        AdaptiveCardActionBar(
            actions = offerActions,
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing),
        )
    }
}

@Composable
private fun NotificationScriptDialogActions(
    card: NotificationCardContext,
    liveDialog: app.linkpoint.core.model.ScriptDialog?,
) {
    with(card) {
        if (liveDialog != null) {
            ScriptDialogInteractionContent(
                dialog = liveDialog,
                worldInput = host.worldInput,
                isConnected = isConnected,
                reconnectingNotice = reconnectingNotice,
                onSelectButton = { wireIndex ->
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        val _ = host.session.answerDialog(liveDialog, wireIndex)
                    }
                },
                onSubmitText = { text ->
                    var sent = false
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                        sent = host.session.answerDialogText(liveDialog, text)
                    }
                    sent
                },
                secondaryTextBoxAction = if (liveDialog.isTextBox) {
                    {
                        ThemedButton(
                            onClick = { host.session.dismissDialog(liveDialog) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_dismiss", "Dismiss")))
                        }
                    }
                } else {
                    null
                },
            )
            if (!liveDialog.isTextBox) {
                DismissActionRow { host.session.dismissDialog(liveDialog) }
            }
        } else if (historyDialogEntry != null) {
            var reopenedInline by remember(item.id) { mutableStateOf(false) }
            if (reopenedInline) {
                val reopenedDialog = remember(historyDialogEntry) {
                    historyDialogEntry.toScriptDialog(reopenedFromHistory = true)
                }
                ScriptDialogInteractionContent(
                    dialog = reopenedDialog,
                    worldInput = host.worldInput,
                    isConnected = isConnected,
                    reconnectingNotice = reconnectingNotice,
                    stalenessNotice = stringResource(ViewerResourceBridge.stringResByName("script_dialog_history_staleness_notice", "Reopened from session history — LSL script listeners may expire after 60 seconds.")),
                    onSelectButton = { wireIndex ->
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            if (host.session.answerHistoryDialog(historyDialogEntry, wireIndex)) {
                                reopenedInline = false
                            }
                        }
                    },
                    onSubmitText = { text ->
                        var sent = false
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, onDisconnected) {
                            sent = host.session.answerHistoryDialogText(historyDialogEntry, text)
                            if (sent) {
                                reopenedInline = false
                            }
                        }
                        sent
                    },
                )
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth().padding(top = LocalLinkpointDensity.current.microSpacing),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = { reopenedInline = false },
                        modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(UiComponentsR.string.script_dialog_history_close_preview))
                    }
                    ThemedButton(
                        onClick = { host.session.dismissNotification(item.id) },
                        modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_dismiss", "Dismiss")))
                    }
                }
            } else {
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth().padding(top = LocalLinkpointDensity.current.microSpacing),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = { reopenedInline = true },
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notif_script_dialog_reopen_${item.id}"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("script_dialog_history_reopen", "Reopen")))
                    }
                    ThemedButton(
                        onClick = { host.session.dismissNotification(item.id) },
                        modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_dismiss", "Dismiss")))
                    }
                }
            }
        } else {
            DismissActionRow { host.session.dismissNotification(item.id) }
        }
    }
}

@Composable
private fun NotificationGroupNoticeActions(card: NotificationCardContext) {
    with(card) {
        val resolvedGroupId = liveGroupNotice?.groupId
            ?.takeIf { it != ZERO_UUID }
            ?: item.groupId
                ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?.takeIf { it != ZERO_UUID }
        val groupNoticeFallbackLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_group_notice_fallback", "Group Notice"))
        val resolvedGroupName = liveGroupNotice?.groupName?.takeIf { it.isNotBlank() }
            ?: resolvedGroupId?.let { gid ->
                host.session.groups.value.firstOrNull { it.id == gid }?.name?.takeIf { it.isNotBlank() }
            }
            ?: item.subtitle.takeIf { it.isNotBlank() }
            ?: groupNoticeFallbackLabel
        // A notice provides an attachment name/type, not its asset identity.
        // Inventory deliveries have no notice correlation. Keep Save Attachment
        // explicit; a destination must be chosen from actual inventory, never
        // a same-named or unrelated delivered landmark.
        val groupActionSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        val groupActions = buildList {
            if (canShowNewNoticeIdentity && resolvedGroupId != null) {
                add(
                    AdaptiveCardButtonAction(
                        label = stringResource(UiComponentsR.string.shell_notification_center_open_group_chat),
                        icon = LinkpointIcons.Comms.Chat,
                        variant = ThemedButtonVariant.PRIMARY,
                        onClick = {
                            val isStillCurrent = host.session.notifications.value.any { current ->
                                current.id == item.id && current.isActive &&
                                    current.kind == NotificationKind.GROUP_NOTICE &&
                                    current.referenceId == item.referenceId && current.groupId == item.groupId
                            }
                            val liveGroupStillMatches = liveGroupNotice == null ||
                                host.session.groupNotices.value.any { notice ->
                                    notice.id == liveGroupNotice.id && notice.groupId == resolvedGroupId
                                }
                            val identityStillVisible = !host.privacyShieldState.value.isActive &&
                                (!host.rlvaEnabled.value || host.session.rlva.canShowNames())
                            if (isStillCurrent && liveGroupStillMatches && identityStillVisible) {
                                host.groupTarget.value = resolvedGroupId to resolvedGroupName
                                host.closeNotificationDrawer()
                                host.requestAppNavigation(tab = "CHAT")
                            }
                        },
                        testTag = "notif_group_notice_open_chat_${item.id}",
                    ),
                )
            }
            add(
                AdaptiveCardButtonAction(
                    label = stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_dismiss", "Dismiss")),
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = { host.session.dismissNotification(item.id) },
                    testTag = "notif_group_notice_dismiss_${item.id}",
                ),
            )
        }
        if (groupActions.size == 1) {
            DismissActionRow(
                buttonTestTag = "notif_group_notice_dismiss_${item.id}",
                onDismiss = { host.session.dismissNotification(item.id) },
            )
        } else {
            AdaptiveCardActionBar(
                actions = groupActions,
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = groupActionSpacing,
                verticalSpacing = groupActionSpacing,
                modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing),
            )
        }
    }
}

@Composable
fun NotificationCardLeadingIcon(
    item: NotificationRecord,
    alertSeverity: NotificationAlertSeverity?,
    severityAccentColor: Color?,
    isCautionCard: Boolean,
    liveOffer: PendingOffer?,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    if (severityAccentColor != null && look.look.card != CardStyle.FLAT) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(36.dp)
                .clip(LocalLinkpointLook.current.badgeShape)
                .background(
                    if (item.isActive) {
                        severityAccentColor
                    } else {
                        cs.themedSurfaceTint(
                            tint = severityAccentColor,
                            alpha = 0.4f,
                            opaqueFallback = cs.outlineVariant,
                        )
                    },
                )
                .testTag("notification_severity_accent_${item.id}"),
        )
    }
    val icon = if (alertSeverity == NotificationAlertSeverity.SUCCESS) {
        LinkpointIcons.Status.Confirm
    } else {
        when (item.kind) {
            NotificationKind.SCRIPT_PERMISSION -> if (item.requiresCaution) LinkpointIcons.Status.SecurityAlert else LinkpointIcons.System.Security
            NotificationKind.EXPERIENCE_PERMISSION -> LinkpointIcons.System.Security
            NotificationKind.WEB_LINK -> LinkpointIcons.Action.LinkSlurl
            NotificationKind.OFFER -> offerNotificationIcon(liveOffer, item.offerSubtype)
            NotificationKind.SCRIPT_DIALOG -> LinkpointIcons.Nav.Menu
            NotificationKind.SIMULATOR_ALERT -> LinkpointIcons.Status.Warning
            NotificationKind.MISSED_VOICE_CALL -> LinkpointIcons.Media.VoiceMic
            NotificationKind.GROUP_NOTICE -> LinkpointIcons.Comms.GroupNotice
            NotificationKind.FRIEND_PRESENCE -> LinkpointIcons.Avatar.Profile
        }
    }
    val iconTint = when {
        isCautionCard -> cs.error
        severityAccentColor != null -> severityAccentColor
        else -> cs.primary
    }
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = iconTint,
        modifier = Modifier.size(22.dp).padding(top = 2.dp),
    )
}

@Composable
fun NotificationCardBodyContent(
    host: ViewerHost,
    item: NotificationRecord,
    isCautionCard: Boolean,
    hideNames: Boolean = LocalDisplayPrivacyPolicy.current.hideNames,
    hideLocation: Boolean = LocalDisplayPrivacyPolicy.current.hideLocation,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val anonymousResidentLabel = stringResource(ViewerResourceBridge.stringResByName("system_dialog_anonymous_resident", "A resident"))
    val lureFallback = stringResource(ViewerResourceBridge.stringResByName("notif_offer_lure_fallback", "Offered a teleport"))
    val teleportRequestFallback = stringResource(ViewerResourceBridge.stringResByName("notif_offer_teleport_request_fallback", "Requested a teleport"))
    val hiddenLocationLabel = stringResource(ViewerResourceBridge.stringResByName("shell_root_location_hidden", "Location Hidden"))
    val displaySubtitle = remember(context, activeLocaleTags, item, hideNames, anonymousResidentLabel) {
        resolveNotificationCardSubtitle(
            item = item,
            hideNames = hideNames,
            anonymousResidentLabel = anonymousResidentLabel,
            context = context,
        )
    }
    if (displaySubtitle.isNotBlank()) {
        Text(
            text = displaySubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = if (isCautionCard && item.isActive) cs.error else cs.onSurfaceVariant,
        )
    }
    val displayBody = remember(
        context,
        activeLocaleTags,
        item,
        hideNames,
        hideLocation,
        anonymousResidentLabel,
        lureFallback,
        teleportRequestFallback,
        hiddenLocationLabel,
    ) {
        resolveNotificationCardBody(
            item = item,
            hideNames = hideNames,
            hideLocation = hideLocation,
            anonymousResidentLabel = anonymousResidentLabel,
            lureFallback = lureFallback,
            teleportRequestFallback = teleportRequestFallback,
            hiddenLocationLabel = hiddenLocationLabel,
            context = context,
        )
    }
    if (displayBody.isNotBlank()) {
        if (item.kind == NotificationKind.GROUP_NOTICE) {
            val groupNoticeFallback = stringResource(ViewerResourceBridge.stringResByName("social_info_group_notice_fallback", "Group Notice"))
            val resolvedNoticeTitle = localizedNotificationTitle(item)
            LinkifiedMessageText(
                messageId = item.id,
                rawText = displayBody,
                onLinkClick = { uri ->
                    host.handleViewerUri(uri, sourceLabel = resolvedNoticeTitle.ifBlank { groupNoticeFallback })
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (!item.isActive) cs.onSurfaceVariant else cs.onSurface,
                resolveAgentName = NearbyChatNamePolicy.agentUriNameResolver(canShowNames = !hideNames) {
                    host.session.knownName(it)
                },
                resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
                avatarNames = if (hideNames) emptyMap() else null,
                onRequestAgentNames = if (hideNames) ({}) else null,
            )
        } else if (item.kind == NotificationKind.SCRIPT_DIALOG) {
            TranslatableTextBlock(
                contentKey = "notif_script_dialog:${item.id}",
                rawText = displayBody,
                controller = host.chatTranslationController,
                textStyle = MaterialTheme.typography.bodyMedium,
                textColor = when {
                    isCautionCard && item.isActive -> cs.onErrorContainer
                    !item.isActive -> cs.onSurfaceVariant
                    else -> cs.onSurface
                },
                textModifier = Modifier.testTag("notif_script_dialog_body_${item.id}"),
            )
        } else {
            Text(
                text = displayBody,
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    isCautionCard && item.isActive -> cs.onErrorContainer
                    !item.isActive -> cs.onSurfaceVariant
                    else -> cs.onSurface
                },
            )
        }
    }
}

@Composable
fun NotificationDrawerHeaderActions(
    onOpenFullScreen: (() -> Unit)?,
    onOpenNotificationSettings: (() -> Unit)?,
) {
    onOpenFullScreen?.let { openFullScreen ->
        ThemedIconButton(
            onClick = openFullScreen,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("notification_drawer_open_full_screen"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Layout.OpenInFull,
                contentDescription = stringResource(UiComponentsR.string.shell_notification_drawer_open_full_screen_cd),
            )
        }
    }
    if (onOpenFullScreen != null && onOpenNotificationSettings != null) {
        var overflowExpanded by remember { mutableStateOf(false) }
        Box {
            ThemedIconButton(
                onClick = { overflowExpanded = true },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("notification_drawer_more_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("tab_more", "More")),
                )
            }
            ThemedDropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = { overflowExpanded = false },
                modifier = Modifier.testTag("notification_drawer_more_menu"),
            ) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(UiComponentsR.string.settings_notification_drawer_settings_cd)) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Nav.Settings,
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        overflowExpanded = false
                        onOpenNotificationSettings()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("notification_drawer_settings"),
                )
            }
        }
    } else {
        onOpenNotificationSettings?.let { openSettings ->
            ThemedIconButton(
                onClick = openSettings,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("notification_drawer_settings"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.Settings,
                    contentDescription = stringResource(UiComponentsR.string.settings_notification_drawer_settings_cd),
                )
            }
        }
    }
}
