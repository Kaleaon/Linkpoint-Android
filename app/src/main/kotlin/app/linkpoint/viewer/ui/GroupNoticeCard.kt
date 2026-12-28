package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.tools.Ics
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val groupNoticeTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)

/**
 * Interactive card for a received [GroupNotice] (`dialog = 32`), showing title, sender, body,
 * one-tap inventory attachment accept/decline, and `.ics` calendar export.
 */
@Composable
internal fun GroupNoticeCard(
    notice: GroupNotice,
    host: ViewerHost,
    exportScope: CoroutineScope,
    showGroupName: Boolean = true,
    digestScoped: Boolean = false,
) {
    val ctx = LocalContext.current
    val hostSnack = LocalSnackbarHostState.current
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    var isExportingIcs by remember(notice.id) { mutableStateOf(false) }
    var exportError by remember(notice.id) { mutableStateOf<String?>(null) }
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val formattedTime = remember(notice.timestampMs, activeLocale) {
        Instant.ofEpochMilli(notice.timestampMs)
            .atZone(ZoneId.systemDefault())
            .format(groupNoticeTimeFmt.withLocale(activeLocale))
    }
    val isEventLike = remember(notice.subject, notice.body) {
        Ics.looksLikeEventNotice(notice.subject, notice.body)
    }

    ThemedCard(
        modifier = Modifier.fillMaxWidth().testTag("group_notice_card_${notice.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val fallbackNoticeTitle = stringResource(R.string.social_info_group_notice_fallback)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Weight 2 vs the timestamp's capped weight 1 below: an
                // unweighted timestamp sibling measured first starved
                // this subject into mid-word wraps at fontScale 2.0x.
                Text(
                    text = notice.subject.ifBlank { fallbackNoticeTitle },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(2f),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    text = formattedTime,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }

            val hideNames = currentDisplayPrivacyPolicy(host).hideNames
            val anonymousResident = stringResource(R.string.system_dialog_anonymous_resident)
            val senderDisplay = PrivacyShieldPolicy.redactName(
                rawName = notice.senderName,
                hideNames = hideNames,
                fallback = if (hideNames) anonymousResident else "—",
            ) ?: "—"
            val metaLine = if (showGroupName) {
                stringResource(
                    R.string.social_group_notice_meta_group_and_from,
                    notice.groupName.ifBlank { "—" },
                    senderDisplay,
                )
            } else {
                stringResource(
                    R.string.social_group_notice_meta_from,
                    senderDisplay,
                )
            }
            Text(
                text = metaLine,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )

            if (notice.body.isNotBlank()) {
                val safeSenderForSource = if (hideNames) "" else notice.senderName
                val sourceLabel = notice.groupName.ifBlank { safeSenderForSource }.ifBlank { fallbackNoticeTitle }
                LinkifiedMessageText(
                    messageId = notice.id,
                    rawText = notice.body,
                    onLinkClick = { uri -> host.handleViewerUri(uri, sourceLabel = sourceLabel) },
                    style = MaterialTheme.typography.bodyMedium,
                    resolveAgentName = NearbyChatNamePolicy.agentNameResolver(
                        canShowNames = !hideNames,
                        selfId = host.session.selfId,
                        resolver = host.session::knownName,
                    ),
                    resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
                )
            }

            if (notice.hasAttachment) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = false,
                    shape = MaterialTheme.shapes.small,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(LinkpointIcons.Comms.Attach, contentDescription = null, modifier = Modifier.size(18.dp))
                            val itemTitle = notice.attachmentName ?: notice.attachmentTypeLabel
                                ?: stringResource(R.string.social_notice_attachment_fallback)
                            val typeTag = notice.attachmentTypeLabel
                                ?: stringResource(R.string.social_notice_item_fallback)
                            Text(
                                text = "$itemTitle ($typeTag)",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            when (notice.attachmentState) {
                                NoticeAttachmentState.ACCEPTED -> Text(
                                    stringResource(R.string.social_info_saved_to_inventory),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )

                                NoticeAttachmentState.DECLINED -> Text(
                                    stringResource(R.string.social_info_declined),
                                    style = MaterialTheme.typography.labelSmall,
                                )

                                NoticeAttachmentState.AVAILABLE -> Unit
                            }
                        }
                        if (notice.attachmentState == NoticeAttachmentState.AVAILABLE) {
                            val onSecondaryContainer = MaterialTheme.colorScheme.onSecondaryContainer
                            ThemedFlowActionRow(
                                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                            ) {
                                ThemedButton(
                                    onClick = {
                                        val _ = runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { msg ->
                                                val _ = exportScope.launch { val _ = hostSnack?.showSnackbar(msg) }
                                            },
                                        ) {
                                            val current = if (digestScoped) host.currentDigestAttachmentNotice(notice) else notice
                                            if (current != null) {
                                                host.session.acceptGroupNoticeAttachment(current)
                                                host.recordDigestAttachmentState(current.id, NoticeAttachmentState.ACCEPTED)
                                            }
                                        }
                                    },
                                    enabled = isConnected,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("notice_accept_attachment_${notice.id}"),
                                ) {
                                    Text(stringResource(R.string.social_info_save_attachment))
                                }
                                ThemedButton(
                                    onClick = {
                                        val _ = runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { msg ->
                                                val _ = exportScope.launch { val _ = hostSnack?.showSnackbar(msg) }
                                            },
                                        ) {
                                            val current = if (digestScoped) host.currentDigestAttachmentNotice(notice) else notice
                                            if (current != null) {
                                                host.session.declineGroupNoticeAttachment(current)
                                                host.recordDigestAttachmentState(current.id, NoticeAttachmentState.DECLINED)
                                            }
                                        }
                                    },
                                    enabled = isConnected,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("notice_decline_attachment_${notice.id}"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                    colors = themedContainerOutlinedButtonColors(contentColor = onSecondaryContainer),
                                    border = themedContainerOutlinedButtonBorder(borderColor = onSecondaryContainer),
                                ) {
                                    Text(stringResource(R.string.social_info_decline))
                                }
                            }
                        }
                    }
                }
            }

            val activeGridScope by host.activeGridCacheKey.collectAsStateWithLifecycle()
            val reminders by remember(ctx, activeGridScope) {
                EventReminderStore.observe(ctx, gridScope = activeGridScope)
            }.collectAsStateWithLifecycle()
            var noticeReminderDraft by remember(notice.id, activeGridScope) { mutableStateOf<CalendarEventDraft?>(null) }
            var noticeReminderFeedback by remember(notice.id, activeGridScope) { mutableStateOf<String?>(null) }
            var showExactAlarmSettingsAction by remember(notice.id, activeGridScope) { mutableStateOf(false) }
            val expectedNoticeReminderId = EventCalendarIntents.groupNoticeReminderId(notice.id, activeGridScope)
            val existingNoticeReminder = reminders.firstOrNull {
                it.id == expectedNoticeReminderId || it.id == "notice_${notice.id}"
            }
            val reminderScheduledMsg = stringResource(R.string.event_reminder_scheduled_feedback)
            val reminderApproximateMsg = stringResource(R.string.event_reminder_scheduled_approximate_feedback)
            val reminderCanceledMsg = stringResource(R.string.event_reminder_canceled_feedback)
            val reminderPermDeniedMsg = stringResource(R.string.event_reminder_permission_denied_notice)

            noticeReminderFeedback?.let { feedback ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("notice_reminder_feedback_${notice.id}"),
                    )
                    if (showExactAlarmSettingsAction) {
                        ThemedButton(
                            onClick = { val _ = EventReminderScheduler.openExactAlarmSettings(ctx) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("notice_exact_alarm_settings_button_${notice.id}"),
                        ) {
                            Text(stringResource(R.string.event_reminder_exact_alarm_settings_action))
                        }
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val onExportIcs: () -> Unit = {
                    if (!isExportingIcs) {
                        isExportingIcs = true
                        exportError = null
                        val icsLabels = EventCalendarIntents.icsLabels(ctx)
                        val event = Ics.fromGroupNotice(
                            notice = notice,
                            defaultZone = ZoneId.systemDefault(),
                            labels = icsLabels,
                        )
                        val icsContent = Ics.build(event, labels = icsLabels)
                        val fileName = Ics.fileName(event.summary)
                        exportScope.launch {
                            try {
                                val result = shareCalendarIcs(ctx, fileName, icsContent)
                                val _ =
                                    result.onFailure {
                                        val msg = LocalizedContextProvider.wrap(ctx)
                                            .getString(R.string.event_error_share_failed)
                                        exportError = msg
                                        hostSnack?.showSnackbar(msg)
                                    }
                            } finally {
                                isExportingIcs = false
                            }
                        }
                    }
                }
                if (isEventLike) {
                    ThemedButton(
                        onClick = {
                            val draft = EventCalendarIntents.fromGroupNotice(
                                notice = notice,
                                defaultZone = ZoneId.systemDefault(),
                                gridScope = activeGridScope,
                                context = ctx,
                            )
                            exportScope.launch {
                                val _ = EventCalendarIntents.openNativeCalendarOrFallbackIcs(ctx, draft)
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notice_save_calendar_${notice.id}"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.event_action_save_to_calendar))
                    }
                    ThemedButton(
                        onClick = {
                            noticeReminderDraft = EventCalendarIntents.fromGroupNotice(
                                notice = notice,
                                defaultZone = ZoneId.systemDefault(),
                                gridScope = activeGridScope,
                                context = ctx,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notice_remind_me_${notice.id}"),
                        selected = existingNoticeReminder != null,
                        variant = if (existingNoticeReminder != null) {
                            ThemedButtonVariant.PRIMARY
                        } else {
                            ThemedButtonVariant.OUTLINED
                        },
                    ) {
                        Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(
                                if (existingNoticeReminder != null) {
                                    R.string.event_action_reminder_set
                                } else {
                                    R.string.event_action_remind_me
                                },
                            ),
                        )
                    }
                    ThemedButton(
                        onClick = onExportIcs,
                        enabled = !isExportingIcs,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notice_export_ics_${notice.id}"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.social_info_add_event_ics))
                    }
                } else {
                    ThemedButton(
                        onClick = onExportIcs,
                        enabled = !isExportingIcs,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notice_export_ics_${notice.id}"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.social_info_export_ics))
                    }
                }
            }
            exportError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.linkpointAssertiveAlert().testTag("notice_export_ics_error_${notice.id}"),
                )
            }

            noticeReminderDraft?.let { draft ->
                val readyKitSources = rememberReadyKitPickerSources(host)
                EventReminderPickerDialog(
                    draft = draft,
                    existingReminder = existingNoticeReminder,
                    onSelectLeadTime = { lead ->
                        val reminder = ScheduledEventReminder.fromDraft(
                            draft = draft,
                            leadTime = lead,
                            readyKit = existingNoticeReminder?.readyKit,
                        )
                        val usedExact = EventReminderScheduler.scheduleReminder(ctx, reminder)
                        val feedback = resolveReminderScheduleFeedback(
                            usedExactAlarm = usedExact,
                            hasNotificationPermission = EventReminderScheduler.hasNotificationPermission(ctx),
                            exactScheduledMessage = reminderScheduledMsg,
                            approximateScheduledMessage = reminderApproximateMsg,
                            permissionDeniedMessage = reminderPermDeniedMsg,
                        )
                        noticeReminderFeedback = feedback.message
                        showExactAlarmSettingsAction = feedback.showExactAlarmSettingsAction
                        noticeReminderDraft = null
                    },
                    onSaveReminder = { lead, kit ->
                        val reminder = ScheduledEventReminder.fromDraft(draft, lead, readyKit = kit)
                        val usedExact = EventReminderScheduler.scheduleReminder(ctx, reminder)
                        val feedback = resolveReminderScheduleFeedback(
                            usedExactAlarm = usedExact,
                            hasNotificationPermission = EventReminderScheduler.hasNotificationPermission(ctx),
                            exactScheduledMessage = reminderScheduledMsg,
                            approximateScheduledMessage = reminderApproximateMsg,
                            permissionDeniedMessage = reminderPermDeniedMsg,
                        )
                        noticeReminderFeedback = feedback.message
                        showExactAlarmSettingsAction = feedback.showExactAlarmSettingsAction
                        noticeReminderDraft = null
                    },
                    onCancelReminder = {
                        EventReminderScheduler.cancelReminder(ctx, draft.id)
                        noticeReminderFeedback = reminderCanceledMsg
                        showExactAlarmSettingsAction = false
                        noticeReminderDraft = null
                    },
                    onDismiss = { noticeReminderDraft = null },
                    readyKitSources = readyKitSources,
                    initialReadyKitExpanded = existingNoticeReminder?.hasReadyKit == true,
                )
            }
        }
    }
}
