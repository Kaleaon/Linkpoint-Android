package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.DocumentAudioDocument
import app.linkpoint.viewer.audio.DocumentAudioPlaybackStatus
import app.linkpoint.viewer.audio.DocumentAudioSourceKind
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ReaderTypographyScopedBody
import app.linkpoint.viewer.ui.components.ReaderTypographyToggle
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import app.linkpoint.feature.social.R as FeatureSocialR

private val groupNoticeTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)

/**
 * Interactive card for a received [GroupNotice] (`dialog = 32`), showing title, sender, body,
 * one-tap inventory attachment accept/decline, and `.ics` calendar export.
 */
@Composable
fun GroupNoticeCard(
    notice: GroupNotice,
    host: ViewerHost,
    exportScope: CoroutineScope,
    showGroupName: Boolean = true,
    digestScoped: Boolean = false,
    clock: Clock = Clock.systemDefaultZone(),
) {
    val ctx = LocalContext.current
    val hostSnack = LocalSnackbarHostState.current
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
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
    val sltConversions = remember(notice.subject, notice.body, clock) {
        extractSltTimeConversions(
            text = "${notice.subject}\n${notice.body}",
            clock = clock,
            localZone = clock.zone,
        )
    }
    val readerState by host.documentAudioReader.state.collectAsStateWithLifecycle()
    val noticeDocId = "group_notice:${notice.id}"
    val isThisNoticeActive = readerState.isDocumentActive(noticeDocId)
    val isThisNoticePlaying = readerState.isDocumentPlaying(noticeDocId)
    val isThisNoticePaused = isThisNoticeActive && readerState.isPaused
    val inheritedLargeType = LocalLargeTypeEnabled.current
    var readerLargeText by rememberSaveable(notice.id) {
        mutableStateOf(inheritedLargeType)
    }

    ThemedCard(
        modifier = Modifier.fillMaxWidth().testTag("group_notice_card_${notice.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val fallbackNoticeTitle = stringResource(ViewerResourceBridge.stringResByName("social_info_group_notice_fallback", "Group Notice"))
            val itemSpacing = LocalLinkpointDensity.current.itemSpacing
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val useCompactHeader = rememberShouldUseCompactHeaderLayout(
                    containerWidth = maxWidth,
                    minExpandedWidth = 360.dp,
                    collapseFontScale = 1.3f,
                )
                if (useCompactHeader) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
                    ) {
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
                            Spacer(Modifier.width(itemSpacing))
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReaderTypographyToggle(
                                largeText = readerLargeText,
                                onToggle = { readerLargeText = it },
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = notice.subject.ifBlank { fallbackNoticeTitle },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(2f),
                        )
                        Spacer(Modifier.width(itemSpacing))
                        Text(
                            text = formattedTime,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(itemSpacing))
                        ReaderTypographyToggle(
                            largeText = readerLargeText,
                            onToggle = { readerLargeText = it },
                        )
                    }
                }
            }

            val hideNames = LocalDisplayPrivacyPolicy.current.hideNames
            val anonymousResidentLabel = stringResource(ViewerResourceBridge.stringResByName("system_dialog_anonymous_resident", "A resident"))
            val senderDisplay = resolveGroupNoticeDisplaySender(
                rawSender = notice.senderName,
                hideNames = hideNames,
                anonymousResidentLabel = anonymousResidentLabel,
            )
            val metaLine = if (showGroupName) {
                stringResource(
                    ViewerResourceBridge.stringResByName("social_group_notice_meta_group_and_from", "%1\$s · From %2\$s"),
                    notice.groupName.ifBlank { "—" },
                    senderDisplay,
                )
            } else {
                stringResource(
                    ViewerResourceBridge.stringResByName("social_group_notice_meta_from", "From %1\$s"),
                    senderDisplay,
                )
            }
            Text(
                text = metaLine,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )

            if (notice.body.isNotBlank()) {
                val sourceLabel = notice.groupName.ifBlank { senderDisplay }.ifBlank { fallbackNoticeTitle }
                ReaderTypographyScopedBody(
                    enabled = true,
                    largeText = readerLargeText,
                ) {
                    LinkifiedMessageText(
                        messageId = notice.id,
                        rawText = notice.body,
                        onLinkClick = { uri -> host.handleViewerUri(uri, sourceLabel = sourceLabel) },
                        style = MaterialTheme.typography.bodyMedium,
                        resolveAgentName = NearbyChatNamePolicy.agentUriNameResolver(canShowNames = !hideNames) {
                            host.session.knownName(it)
                        },
                        resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
                        avatarNames = if (hideNames) emptyMap() else null,
                        onRequestAgentNames = if (hideNames) ({}) else null,
                    )
                }
            }

            if (sltConversions.isNotEmpty()) {
                InlineSltTimeConversionChips(
                    conversions = sltConversions,
                    eventSummary = notice.subject.ifBlank { fallbackNoticeTitle },
                    eventDescription = notice.body.ifBlank { null },
                    testTagPrefix = "notice_${notice.id}",
                    exportScope = exportScope,
                )
            }

            if (notice.hasAttachment) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = false,
                    shape = LocalLinkpointLook.current.tileShape,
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
                                ?: stringResource(ViewerResourceBridge.stringResByName("social_notice_attachment_fallback", "Attachment"))
                            val typeTag = notice.attachmentTypeLabel
                                ?: stringResource(ViewerResourceBridge.stringResByName("social_notice_item_fallback", "Item"))
                            Text(
                                text = "$itemTitle ($typeTag)",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            when (notice.attachmentState) {
                                NoticeAttachmentState.ACCEPTED -> Text(
                                    stringResource(FeatureSocialR.string.social_info_saved_to_inventory),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )

                                NoticeAttachmentState.DECLINED -> Text(
                                    stringResource(FeatureSocialR.string.social_info_declined),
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
                                    Text(stringResource(ViewerResourceBridge.stringResByName("social_info_save_attachment", "Save Attachment")))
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
                                    Text(stringResource(FeatureSocialR.string.social_info_decline))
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
            val reminderScheduledMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_scheduled_feedback", "Teleport reminder scheduled."))
            val reminderApproximateMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_scheduled_approximate_feedback", "Teleport reminder saved with approximate timing. Allow Alarms & reminders in Android settings for exact alerts."))
            val reminderCanceledMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_canceled_feedback", "Event reminder canceled."))
            val reminderPermDeniedMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_permission_denied_notice", "Notifications are disabled in Android settings. Reminder saved, but alerts will not appear until notifications are allowed."))

            noticeReminderFeedback?.let { feedback ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedInlineStatusBanner(
                        message = feedback,
                        tone = StatusBadgeTone.PRIMARY,
                        textStyle = MaterialTheme.typography.labelSmall,
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier.testTag("notice_reminder_feedback_${notice.id}"),
                    )
                    if (showExactAlarmSettingsAction) {
                        ThemedButton(
                            onClick = { val _ = EventReminderScheduler.openExactAlarmSettings(ctx) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("notice_exact_alarm_settings_button_${notice.id}"),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("event_reminder_exact_alarm_settings_action", "Allow Exact Alarms")))
                        }
                    }
                }
            }

            if (isThisNoticeActive && readerState.paragraphCount > 0) {
                val paragraphNum = (readerState.currentParagraphIndex + 1).coerceIn(1, readerState.paragraphCount)
                val statusText = if (isThisNoticePlaying) {
                    stringResource(FeatureSocialR.string.document_audio_playing_status, paragraphNum, readerState.paragraphCount)
                } else {
                    stringResource(ViewerResourceBridge.stringResByName("document_audio_paused_status", "Paused · Paragraph %1\$d of %2\$d"), paragraphNum, readerState.paragraphCount)
                }
                ThemedInlineStatusBanner(
                    message = statusText,
                    tone = StatusBadgeTone.PRIMARY,
                    icon = LinkpointIcons.Media.VolumeOn,
                    textStyle = MaterialTheme.typography.labelMedium,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("notice_audio_status_${notice.id}"),
                )
            }
            if (isThisNoticeActive || (readerState.documentId == noticeDocId && readerState.status == DocumentAudioPlaybackStatus.ERROR)) {
                DocumentAudioDegradedEngineNotice(
                    engineStatus = readerState.engineStatus,
                    missingLocaleTag = readerState.missingLocaleTag,
                    showNotice = true,
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (notice.body.isNotBlank()) {
                    val noticeAudioDoc = remember(notice.id, notice.subject, notice.body, fallbackNoticeTitle) {
                        DocumentAudioDocument(
                            id = noticeDocId,
                            title = notice.subject.ifBlank { fallbackNoticeTitle },
                            sourceKind = DocumentAudioSourceKind.GROUP_NOTICE,
                            rawText = notice.body,
                        )
                    }
                    val listenLabel = stringResource(
                        when {
                            isThisNoticePlaying -> FeatureSocialR.string.document_audio_pause_action
                            isThisNoticePaused -> FeatureSocialR.string.document_audio_resume_action
                            else -> FeatureSocialR.string.document_audio_listen_action
                        },
                    )
                    ThemedButton(
                        onClick = { host.documentAudioReader.togglePlayPause(noticeAudioDoc) },
                        selected = isThisNoticeActive,
                        variant = if (isThisNoticeActive) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("notice_listen_${notice.id}"),
                    ) {
                        Icon(
                            imageVector = if (isThisNoticePlaying) LinkpointIcons.Media.Pause else LinkpointIcons.Media.VolumeOn,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(listenLabel)
                    }
                }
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
                                            .getString(ViewerResourceBridge.stringResByName("event_error_share_failed", "Unable to share calendar event on this device."))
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
                        Icon(LinkpointIcons.World.Calendar, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(ViewerResourceBridge.stringResByName("event_action_save_to_calendar", "Save to Calendar")))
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
                        Icon(LinkpointIcons.Comms.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            stringResource(
                                if (existingNoticeReminder != null) {
                                    ViewerResourceBridge.stringResByName("event_action_reminder_set", "Reminder Set")
                                } else {
                                    ViewerResourceBridge.stringResByName("event_action_remind_me", "Remind Me")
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
                        Icon(LinkpointIcons.World.Calendar, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(FeatureSocialR.string.social_info_add_event_ics))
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
                        Icon(LinkpointIcons.World.Calendar, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(FeatureSocialR.string.social_info_export_ics))
                    }
                }
            }
            exportError?.let { err ->
                ThemedInlineStatusBanner(
                    message = err,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("notice_export_ics_error_${notice.id}"),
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

/**
 * Adaptive `content-reader-sheet` entrypoint hosting [GroupNoticeCard] inside [ThemedBottomSheet]
 * with [AdaptiveSheetArchetype.CONTENT_READER] for focused reading and attachment claims.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupNoticeReaderSheet(
    notice: GroupNotice,
    host: ViewerHost,
    exportScope: CoroutineScope,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    showGroupName: Boolean = true,
) {
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = notice.subject.ifBlank { notice.groupName },
        onClose = onDismiss,
        closeTestTag = "group_notice_reader_close_button",
        enableReaderTypographyToggle = true,
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = modifier.testTag("group_notice_reader_sheet"),
    ) {
        GroupNoticeCard(
            notice = notice,
            host = host,
            exportScope = exportScope,
            showGroupName = showGroupName,
        )
    }
}
