package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.SecondLifeTime
import app.linkpoint.viewer.data.GroupNoticeDraft
import app.linkpoint.viewer.data.GroupNoticeTemplate
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDateTimePickerRow
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.nextHalfHourLocalDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Converts a user-selected [scheduledDateTime] into UTC epoch milliseconds using either
 * [SecondLifeTime.ZONE] (`America/Los_Angeles`) when [useSltZone] is `true`, or [localZone]
 * otherwise.
 */
fun resolveScheduledNoticeEpochMs(
    scheduledDateTime: LocalDateTime,
    useSltZone: Boolean,
    localZone: ZoneId = ZoneId.systemDefault(),
): Long = scheduledDateTime
    .atZone(if (useSltZone) SecondLifeTime.ZONE else localZone)
    .toInstant()
    .toEpochMilli()

const val GROUP_NOTICE_DRAFT_SAVE_DEBOUNCE_MS = 400L

@Composable
fun PostGroupNoticeDialogContent(
    inv: InventoryState,
    onSendNotice: (subject: String, body: String, attachment: InventoryItem?) -> Result<Unit>,
    onDismiss: () -> Unit,
    attachmentPickerSheet: @Composable (
        onSelectItem: (InventoryItem) -> Unit,
        onDismissPicker: () -> Unit,
    ) -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    isConnected: Boolean = true,
    rlvaAllowsShare: Boolean = true,
    initialDraft: GroupNoticeDraft? = null,
    draftLoaded: Boolean = true,
    templates: List<GroupNoticeTemplate> = emptyList(),
    onSaveDraft: ((subject: String, body: String, attachmentItemId: String?, attachmentName: String?) -> Unit)? = null,
    onClearDraft: (() -> Unit)? = null,
    onSaveTemplate: ((name: String, subject: String, body: String, attachmentItemId: String?, attachmentName: String?) -> Unit)? = null,
    onDeleteTemplate: ((templateId: String) -> Unit)? = null,
    onScheduleNotice: (suspend (subject: String, body: String, attachment: InventoryItem?, scheduledAtMs: Long) -> Result<Unit>)? = null,
    clock: Clock = Clock.systemDefaultZone(),
) {
    val hasAttachableItems = remember(inv.rootId, inv.folders, inv.items) {
        inv.rootId != null || inv.folders.isNotEmpty() || inv.items.any { (_, folderItems) -> folderItems.isNotEmpty() }
    }
    var subject by rememberSaveable { mutableStateOf(initialDraft?.subject.orEmpty()) }
    var body by rememberSaveable { mutableStateOf(initialDraft?.body.orEmpty()) }
    var selectedItemId by rememberSaveable { mutableStateOf(initialDraft?.attachmentItemId) }
    var persistedAttachmentName by rememberSaveable { mutableStateOf(initialDraft?.attachmentName) }
    var userModifiedDraft by rememberSaveable { mutableStateOf(false) }
    var hydratedFromDraft by rememberSaveable { mutableStateOf(initialDraft != null) }
    var fallbackSelectedItem by remember { mutableStateOf<InventoryItem?>(null) }
    val selectedItem = remember(selectedItemId, inv.items, fallbackSelectedItem) {
        val parsedId = selectedItemId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return@remember null
        inv.findItem(parsedId)
            ?: fallbackSelectedItem?.takeIf { it.id == parsedId }
    }
    var pickerExpanded by remember { mutableStateOf(false) }
    var templatesMenuExpanded by remember { mutableStateOf(false) }
    var scheduleEnabled by rememberSaveable { mutableStateOf(false) }
    var scheduleInSlt by rememberSaveable { mutableStateOf(false) }
    var scheduledDateTime by remember(clock) {
        mutableStateOf(nextHalfHourLocalDateTime(nowMs = clock.millis(), zoneId = clock.zone))
    }
    var templateSavedNotice by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var pendingDeleteTemplate by remember { mutableStateOf<GroupNoticeTemplate?>(null) }
    var scheduling by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    val hasUnsavedDraft = subject.isNotEmpty() || body.isNotEmpty() || selectedItemId != null
    val autoPersistDrafts = onSaveDraft != null
    val emptySubjectMsg = stringResource(FeatureSocialR.string.group_post_notice_empty_subject)
    val sendFailedMsg = stringResource(FeatureSocialR.string.group_post_notice_send_failed)
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val rlvaShareBlockedMsg = stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_share_restricted", "Sharing inventory is blocked by RLVa restrictions."))
    val attachmentPermsErrorMsg = stringResource(FeatureSocialR.string.group_notice_attachment_requires_copy_transfer)
    val schedulePastErrorMsg = stringResource(FeatureSocialR.string.group_notice_schedule_must_be_future)
    val ctx = LocalContext.current

    LaunchedEffect(draftLoaded, initialDraft) {
        if (draftLoaded && !hydratedFromDraft) {
            hydratedFromDraft = true
            val draft = initialDraft
            if (draft != null && !userModifiedDraft && subject.isEmpty() && body.isEmpty() && selectedItemId == null) {
                subject = draft.subject
                body = draft.body
                selectedItemId = draft.attachmentItemId
                persistedAttachmentName = draft.attachmentName
            }
        }
    }

    val selectedItemName = selectedItem?.name
    LaunchedEffect(subject, body, selectedItemId, selectedItemName, persistedAttachmentName, autoPersistDrafts, draftLoaded) {
        if (!autoPersistDrafts || !draftLoaded) return@LaunchedEffect
        delay(GROUP_NOTICE_DRAFT_SAVE_DEBOUNCE_MS)
        onSaveDraft.invoke(
            subject,
            body,
            selectedItemId,
            selectedItemName ?: persistedAttachmentName,
        )
    }

    fun dismissSavingDraftIfEnabled() {
        if (autoPersistDrafts) {
            if (draftLoaded || userModifiedDraft) {
                onSaveDraft.invoke(
                    subject,
                    body,
                    selectedItemId,
                    selectedItem?.name ?: persistedAttachmentName,
                )
            }
            onDismiss()
        } else if (hasUnsavedDraft) {
            showDiscardConfirm = true
        } else {
            onDismiss()
        }
    }

    ThemedDialog(
        title = stringResource(FeatureSocialR.string.group_post_notice_title),
        onDismissRequest = { dismissSavingDraftIfEnabled() },
        canDismiss = autoPersistDrafts || !hasUnsavedDraft,
        onDismissBlocked = { showDiscardConfirm = true },
        scrollableBody = false,
        modifier = modifier,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmedSubject = subject.trim()
                    if (trimmedSubject.isEmpty()) {
                        validationError = emptySubjectMsg
                    } else if (selectedItem != null && !rlvaAllowsShare) {
                        validationError = rlvaShareBlockedMsg
                    } else if (selectedItem != null && (selectedItem.isLink || !selectedItem.canOwnerCopy || !selectedItem.canOwnerTransfer)) {
                        validationError = attachmentPermsErrorMsg
                    } else if (scheduleEnabled && onScheduleNotice != null) {
                        val targetEpochMs = resolveScheduledNoticeEpochMs(
                            scheduledDateTime = scheduledDateTime,
                            useSltZone = scheduleInSlt,
                            localZone = clock.zone,
                        )
                        if (targetEpochMs <= clock.millis()) {
                            validationError = schedulePastErrorMsg
                        } else if (!scheduling) {
                            validationError = null
                            scheduling = true
                            val scheduleSubject = subject
                            val scheduleBody = body
                            val scheduleItem = selectedItem
                            uiScope.launch {
                                try {
                                    onScheduleNotice(scheduleSubject, scheduleBody, scheduleItem, targetEpochMs).fold(
                                        onSuccess = { onDismiss() },
                                        onFailure = { error ->
                                            validationError = error.toUserFacingError(ctx, fallbackMessage = sendFailedMsg)
                                        },
                                    )
                                } finally {
                                    scheduling = false
                                }
                            }
                        }
                    } else if (!isConnected) {
                        // Preserve the draft and surface the reconnecting copy directly;
                        // routing it through Result/toUserFacingError classified the
                        // localized message as a generic send failure.
                        validationError = disconnectedMsg
                    } else {
                        validationError = null
                        onSendNotice(subject, body, selectedItem).fold(
                            onSuccess = { onDismiss() },
                            onFailure = { error ->
                                validationError = if (error.message == disconnectedMsg) {
                                    disconnectedMsg
                                } else {
                                    error.toUserFacingError(ctx, fallbackMessage = sendFailedMsg)
                                }
                            },
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_post_notice_send"),
            ) {
                Text(
                    stringResource(
                        if (scheduleEnabled && onScheduleNotice != null) {
                            FeatureSocialR.string.group_notice_schedule_action
                        } else {
                            ViewerResourceBridge.stringResByName("group_post_notice_send", "Send Notice")
                        },
                    ),
                )
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = { dismissSavingDraftIfEnabled() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_post_notice_cancel"),
            ) {
                Text(
                    stringResource(
                        if (autoPersistDrafts && hasUnsavedDraft) {
                            FeatureSocialR.string.group_notice_close_save_draft
                        } else {
                            ViewerResourceBridge.stringResByName("action_cancel", "Cancel")
                        },
                    ),
                )
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected && !scheduleEnabled) {
                SimulatorReconnectingBanner(testTag = "group_post_notice_reconnecting_banner")
            }
            if (onSaveTemplate != null || onClearDraft != null) {
                ThemedFlowActionRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    if (onSaveTemplate != null) {
                        Box {
                            ThemedActionChip(
                                onClick = { templatesMenuExpanded = true },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.World.Bookmark,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        stringResource(
                                            FeatureSocialR.string.group_notice_templates_label,
                                            templates.size,
                                        ),
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("group_post_notice_templates_btn"),
                            )
                            ThemedDropdownMenu(
                                expanded = templatesMenuExpanded,
                                onDismissRequest = { templatesMenuExpanded = false },
                            ) {
                                if (templates.isEmpty()) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(stringResource(FeatureSocialR.string.group_notice_templates_empty)) },
                                        enabled = false,
                                        onClick = { templatesMenuExpanded = false },
                                    )
                                } else {
                                    templates.forEach { tpl ->
                                        ThemedDropdownMenuItem(
                                            text = { Text(tpl.name) },
                                            onClick = {
                                                userModifiedDraft = true
                                                subject = tpl.subject
                                                body = tpl.body
                                                selectedItemId = tpl.attachmentItemId
                                                persistedAttachmentName = tpl.attachmentName
                                                fallbackSelectedItem = null
                                                validationError = null
                                                templatesMenuExpanded = false
                                            },
                                            modifier = Modifier.testTag("group_notice_template_item_${tpl.id}"),
                                        )
                                        if (onDeleteTemplate != null) {
                                            ThemedDropdownMenuItem(
                                                text = {
                                                    Text(
                                                        stringResource(FeatureSocialR.string.group_notice_template_delete, tpl.name),
                                                        color = contentCs.error,
                                                    )
                                                },
                                                onClick = {
                                                    pendingDeleteTemplate = tpl
                                                    templatesMenuExpanded = false
                                                },
                                                modifier = Modifier.testTag("group_notice_template_delete_${tpl.id}"),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        ThemedButton(
                            onClick = {
                                if (subject.trim().isEmpty()) {
                                    validationError = emptySubjectMsg
                                } else {
                                    onSaveTemplate(
                                        subject.trim(),
                                        subject,
                                        body,
                                        selectedItemId,
                                        selectedItem?.name ?: persistedAttachmentName,
                                    )
                                    templateSavedNotice = true
                                    validationError = null
                                }
                            },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_post_notice_save_template"),
                        ) {
                            Text(stringResource(FeatureSocialR.string.group_notice_save_template))
                        }
                    }
                    if (onClearDraft != null && hasUnsavedDraft) {
                        ThemedButton(
                            onClick = {
                                userModifiedDraft = true
                                subject = ""
                                body = ""
                                selectedItemId = null
                                persistedAttachmentName = null
                                fallbackSelectedItem = null
                                validationError = null
                                templateSavedNotice = false
                                onClearDraft()
                            },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_post_notice_clear_draft"),
                        ) {
                            Text(stringResource(FeatureSocialR.string.group_notice_clear_draft))
                        }
                    }
                }
            }
            if (templateSavedNotice) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureSocialR.string.group_notice_template_saved),
                    tone = StatusBadgeTone.PRIMARY,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("group_post_notice_template_saved"),
                )
            }
            ThemedTextField(
                value = subject,
                onValueChange = {
                    userModifiedDraft = true
                    subject = it
                    validationError = null
                    templateSavedNotice = false
                },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("group_post_notice_subject", "Subject"))) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(inputModifier)
                    .testTag("group_post_notice_subject"),
            )
            ThemedTextField(
                value = body,
                onValueChange = {
                    userModifiedDraft = true
                    body = it
                    validationError = null
                    templateSavedNotice = false
                },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("group_post_notice_body", "Message"))) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(inputModifier)
                    .testTag("group_post_notice_body"),
            )
            if (onScheduleNotice != null) {
                ThemedFlowActionRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    ThemedChip(
                        selected = !scheduleEnabled,
                        onClick = {
                            scheduleEnabled = false
                            validationError = null
                        },
                        label = { Text(stringResource(FeatureSocialR.string.group_notice_delivery_now)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_post_notice_mode_now"),
                    )
                    ThemedChip(
                        selected = scheduleEnabled,
                        onClick = {
                            scheduleEnabled = true
                            validationError = null
                        },
                        label = { Text(stringResource(FeatureSocialR.string.group_notice_delivery_schedule)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_post_notice_mode_schedule"),
                    )
                }
                if (scheduleEnabled) {
                    ThemedDateTimePickerRow(
                        dateTime = scheduledDateTime,
                        onDateTimeChange = {
                            scheduledDateTime = it
                            validationError = null
                        },
                        dateTestTag = "group_post_notice_schedule_date",
                        timeTestTag = "group_post_notice_schedule_time",
                    )
                    ThemedFlowActionRow(itemVerticalAlignment = Alignment.CenterVertically) {
                        ThemedChip(
                            selected = !scheduleInSlt,
                            onClick = {
                                scheduleInSlt = false
                                validationError = null
                            },
                            label = { Text(stringResource(FeatureSocialR.string.group_notice_schedule_zone_local)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_post_notice_schedule_zone_local"),
                        )
                        ThemedChip(
                            selected = scheduleInSlt,
                            onClick = {
                                scheduleInSlt = true
                                validationError = null
                            },
                            label = { Text(stringResource(FeatureSocialR.string.group_notice_schedule_zone_slt)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_post_notice_schedule_zone_slt"),
                        )
                    }
                    Text(
                        text = stringResource(FeatureSocialR.string.group_notice_schedule_offline_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = stringResource(FeatureSocialR.string.group_post_notice_attachment_label),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
            )
            AdaptiveContentActionRow(
                modifier = Modifier.fillMaxWidth(),
                content = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        selectedItem?.let { item ->
                            Icon(
                                imageVector = sharePickerIconForAssetType(item.assetType),
                                contentDescription = null,
                                tint = contentCs.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = selectedItem?.name
                                ?: persistedAttachmentName
                                ?: stringResource(FeatureSocialR.string.group_post_notice_attachment_none),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .testTag("group_post_notice_attachment_name"),
                        )
                    }
                },
                actions = {
                    if (selectedItem != null || !selectedItemId.isNullOrBlank()) {
                        ThemedButton(
                            onClick = {
                                userModifiedDraft = true
                                selectedItemId = null
                                persistedAttachmentName = null
                                fallbackSelectedItem = null
                                validationError = null
                            },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_post_notice_clear_attachment"),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("group_post_notice_clear_attachment", "Remove")))
                        }
                    }
                    ThemedButton(
                        onClick = { pickerExpanded = true },
                        enabled = hasAttachableItems && rlvaAllowsShare,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_post_notice_pick_attachment"),
                    ) {
                        Icon(LinkpointIcons.Comms.Attach, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(ViewerResourceBridge.stringResByName("group_post_notice_pick_attachment", "Choose Item")))
                    }
                },
            )
            if (!rlvaAllowsShare) {
                ThemedInlineStatusBanner(
                    message = rlvaShareBlockedMsg,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("group_post_notice_rlva_share_notice"),
                )
            } else if (!hasAttachableItems) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_post_notice_no_items),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
            if (validationError != null) {
                ThemedInlineStatusBanner(
                    message = validationError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("group_post_notice_error"),
                )
            }
        }
    }

    if (pickerExpanded) {
        attachmentPickerSheet(
            { item ->
                userModifiedDraft = true
                selectedItemId = item.id.toString()
                persistedAttachmentName = item.name
                fallbackSelectedItem = item
                validationError = null
                pickerExpanded = false
            },
            { pickerExpanded = false },
        )
    }

    if (showDiscardConfirm) {
        app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "group_post_notice_discard_confirm",
            keepEditingTestTag = "group_post_notice_discard_keep_editing",
        )
    }

    val activePendingDeleteTemplate = pendingDeleteTemplate?.let { pending ->
        templates.firstOrNull { it.id == pending.id }
    }
    if (activePendingDeleteTemplate != null && onDeleteTemplate != null) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSocialR.string.group_notice_template_delete_confirm_title),
            message = stringResource(
                FeatureSocialR.string.group_notice_template_delete_confirm_message,
                activePendingDeleteTemplate.name,
            ),
            confirmLabel = stringResource(FeatureSocialR.string.group_notice_template_delete_confirm_action),
            onConfirm = {
                pendingDeleteTemplate = null
                onDeleteTemplate(activePendingDeleteTemplate.id)
            },
            onDismiss = { pendingDeleteTemplate = null },
            confirmTestTag = "group_notice_template_delete_confirm",
            dismissTestTag = "group_notice_template_delete_dismiss",
        )
    }
}
