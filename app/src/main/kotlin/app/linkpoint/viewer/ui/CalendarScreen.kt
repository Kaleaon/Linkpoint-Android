package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.Ics
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderNotification
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.EventReminderSyncState
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDateTimePickerRow
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UnsavedDraftDiscardDialog
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.nextHalfHourLocalDateTime
import app.linkpoint.viewer.ui.components.rememberUnsavedDraftDismissGuard
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import app.linkpoint.feature.social.R as FeatureSocialR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarNewEventSheet(
    title: String,
    onTitleChange: (String) -> Unit,
    titleError: String?,
    startDateTime: LocalDateTime,
    initialStartDateTime: LocalDateTime,
    onStartDateTimeChange: (LocalDateTime) -> Unit,
    startError: String?,
    minutes: String,
    onMinutesChange: (String) -> Unit,
    minutesError: String?,
    where: String,
    onWhereChange: (String) -> Unit,
    details: String,
    onDetailsChange: (String) -> Unit,
    newEventExportState: CalendarExportState,
    onValidateAndBuildDraft: () -> CalendarEventDraft?,
    onOpenReminderDraft: (CalendarEventDraft) -> Unit,
    onCloseAfterSave: () -> Unit,
    onConfirmDiscard: () -> Unit,
) {
    val ctx = LocalContext.current
    val hasUnsavedNewEventDraft =
        title.isNotBlank() ||
            where.isNotBlank() ||
            details.isNotBlank() ||
            minutes != "60" ||
            startDateTime != initialStartDateTime
    val newEventDismissGuard = rememberUnsavedDraftDismissGuard(
        hasUnsavedChanges = hasUnsavedNewEventDraft,
        onConfirmDiscard = onConfirmDiscard,
    )
    ThemedBottomSheet(
        onDismissRequest = newEventDismissGuard::requestDismiss,
        canDismiss = newEventDismissGuard.canDismiss,
        onDismissBlocked = newEventDismissGuard::onDismissBlocked,
        title = stringResource(R.string.event_planner_new_event_title),
        closeTestTag = "calendar_new_event_close",
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("calendar_new_event_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = title,
                onValueChange = onTitleChange,
                label = { Text(stringResource(R.string.shell_more_title)) },
                isError = titleError != null,
                supportingText = titleError?.let { err -> { Text(err) } },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointFieldError(titleError)
                    .testTag("calendar_title_input"),
            )

            ThemedDateTimePickerRow(
                dateTime = startDateTime,
                onDateTimeChange = onStartDateTimeChange,
                dateLabel = stringResource(R.string.calendar_start_date_label),
                timeLabel = stringResource(R.string.calendar_start_time_label),
                dateTestTag = "calendar_start_date_button",
                timeTestTag = "calendar_start_time_button",
                modifier = Modifier.linkpointFieldError(startError),
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.calendar_duration_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val selectedDuration = minutes.toIntOrNull()
                    CALENDAR_DURATION_PRESETS_MINUTES.forEach { preset ->
                        val isSelected = selectedDuration == preset
                        ThemedChip(
                            selected = isSelected,
                            onClick = { onMinutesChange(preset.toString()) },
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = {
                                Text(stringResource(R.string.calendar_duration_minutes_chip, preset))
                            },
                            modifier = Modifier.testTag("calendar_duration_chip_$preset"),
                        )
                    }
                }
                ThemedTextField(
                    value = minutes,
                    onValueChange = { onMinutesChange(it.filter(Char::isDigit).take(4)) },
                    label = { Text(stringResource(R.string.calendar_duration_custom_label)) },
                    isError = minutesError != null,
                    supportingText = minutesError?.let { err -> { Text(err) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .widthIn(min = 144.dp, max = 180.dp)
                        .linkpointFieldError(minutesError)
                        .testTag("calendar_minutes_input"),
                )
            }

            ThemedTextField(
                value = where,
                onValueChange = onWhereChange,
                label = { Text(stringResource(R.string.shell_more_where_region_slurl)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("calendar_where_input"),
            )

            ThemedTextField(
                value = details,
                onValueChange = onDetailsChange,
                label = { Text(stringResource(R.string.shell_bug_report_details)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("calendar_details_input"),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalLinkpointDensity.current.microSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    enabled = !newEventExportState.isExporting,
                    onClick = {
                        val draft = onValidateAndBuildDraft() ?: return@ThemedButton
                        newEventExportState.exportDraft(draft) {
                            onCloseAfterSave()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("calendar_save_native_button"),
                ) {
                    Text(stringResource(R.string.event_action_save_to_calendar))
                }
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = {
                            val draft = onValidateAndBuildDraft() ?: return@ThemedButton
                            onOpenReminderDraft(draft)
                        },
                        variant = ThemedButtonVariant.TONAL,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("calendar_remind_me_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Comms.Notifications,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.event_action_remind_me))
                    }
                    ThemedButton(
                        enabled = !newEventExportState.isExporting,
                        onClick = {
                            if (newEventExportState.isExporting) return@ThemedButton
                            val draft = onValidateAndBuildDraft() ?: return@ThemedButton
                            val ics = Ics.build(
                                e = draft.toIcsEvent(reminders = listOf(15), context = ctx),
                                labels = EventCalendarIntents.icsLabels(ctx),
                            )
                            val fileName = Ics.fileName(draft.title)
                            newEventExportState.exportIcs(fileName, ics)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("calendar_export_ics_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.calendar_share_ics_short))
                    }
                }
            }

            CalendarExportErrorBanner(
                state = newEventExportState,
                modifier = Modifier.testTag("calendar_export_error"),
                retryButtonTestTag = "calendar_export_retry",
            )
        }
    }
    UnsavedDraftDiscardDialog(state = newEventDismissGuard)
}

internal data class CalendarFormValidation(
    val titleError: UiText? = null,
    val startError: UiText? = null,
    val minutesError: UiText? = null,
    val startAt: java.time.Instant? = null,
    val durationMinutes: Long? = null,
) {
    val isValid: Boolean
        get() =
            titleError == null && startError == null && minutesError == null &&
                startAt != null && durationMinutes != null
}

internal fun validateCalendarForm(
    title: String,
    start: String,
    minutes: String,
    zoneId: ZoneId = ZoneId.systemDefault(),
): CalendarFormValidation {
    val titleError = if (title.isBlank()) UiText.StringResource(R.string.social_calendar_error_title_required) else null
    var startError: UiText? = null
    val startAt =
        if (start.isBlank()) {
            startError = UiText.StringResource(R.string.social_calendar_error_start_format)
            null
        } else {
            try {
                LocalDateTime.parse(start.trim().replace(' ', 'T')).atZone(zoneId).toInstant()
            } catch (_: DateTimeParseException) {
                startError = UiText.StringResource(R.string.social_calendar_error_start_format)
                null
            }
        }
    val duration = minutes.toLongOrNull()?.takeIf { it > 0 }
    val minutesError = if (duration == null) UiText.StringResource(R.string.social_calendar_error_minutes_required) else null
    return CalendarFormValidation(
        titleError = titleError,
        startError = startError,
        minutesError = minutesError,
        startAt = startAt,
        durationMinutes = duration,
    )
}

internal val CALENDAR_DURATION_PRESETS_MINUTES: List<Int> = listOf(30, 60, 90, 120)

internal fun validateCalendarForm(
    title: String,
    startDateTime: LocalDateTime,
    minutes: String,
    zoneId: ZoneId = ZoneId.systemDefault(),
): CalendarFormValidation {
    val titleError = if (title.isBlank()) UiText.StringResource(R.string.social_calendar_error_title_required) else null
    val startAt = startDateTime.atZone(zoneId).toInstant()
    val duration = minutes.toLongOrNull()?.takeIf { it > 0 }
    val minutesError = if (duration == null) UiText.StringResource(R.string.social_calendar_error_minutes_required) else null
    return CalendarFormValidation(
        titleError = titleError,
        startError = null,
        minutesError = minutesError,
        startAt = startAt,
        durationMinutes = duration,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarScreen(
    host: ViewerHost? = null,
    clock: () -> Long = System::currentTimeMillis,
) {
    val ctx = LocalContext.current
    val activeGridScope by remember(host, ctx) {
        host?.activeGridCacheKey
            ?: kotlinx.coroutines.flow.MutableStateFlow(app.linkpoint.viewer.data.Prefs(ctx).activeGridCacheKey)
    }.collectAsStateWithLifecycle()
    val subViewSelections by remember(host) {
        host?.subViews?.activeSubViews
            ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, String>())
    }.collectAsStateWithLifecycle()
    val activeTabId = if (host != null) {
        subViewSelections[ScreenSubViewRegistry.SCREEN_CALENDAR] ?: "events"
    } else {
        "events"
    }
    var nowMs by remember(clock) { mutableLongStateOf(clock()) }
    val reminders by remember(ctx, activeGridScope) {
        EventReminderStore.observe(ctx, gridScope = activeGridScope, nowMs = nowMs)
    }.collectAsStateWithLifecycle()
    var pendingCrossGridReminder by remember { mutableStateOf<ScheduledEventReminder?>(null) }
    LaunchedEffect(ctx, clock) {
        while (true) {
            delay(60_000L)
            val updatedNow = clock()
            nowMs = updatedNow
            val _ = EventReminderStore.pruneExpired(ctx, updatedNow)
        }
    }
    val reminderExportState = rememberCalendarExportState(key = "calendar_reminders")
    val newEventExportState = rememberCalendarExportState(key = "calendar_new_event")
    var showNewEventSheet by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var where by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var initialNewEventStartDateTime by remember(clock) { mutableStateOf(nextHalfHourLocalDateTime(nowMs = clock())) }
    var startDateTime by remember(clock) { mutableStateOf(initialNewEventStartDateTime) }
    var minutes by remember { mutableStateOf("60") }
    var titleError by remember { mutableStateOf<String?>(null) }
    var startError by remember { mutableStateOf<String?>(null) }
    var minutesError by remember { mutableStateOf<String?>(null) }
    var statusFeedback by remember { mutableStateOf<String?>(null) }
    var showExactAlarmSettingsAction by remember { mutableStateOf(false) }
    var reminderDraft by remember { mutableStateOf<CalendarEventDraft?>(null) }
    var reminderDraftExpandKit by remember { mutableStateOf(false) }
    val readyKitSources = rememberReadyKitPickerSources(host)
    val reminderScheduledLabel = stringResource(R.string.event_reminder_scheduled_feedback)
    val reminderApproximateLabel = stringResource(R.string.event_reminder_scheduled_approximate_feedback)
    val reminderCanceledLabel = stringResource(R.string.event_reminder_canceled_feedback)
    val reminderPermissionDeniedLabel = stringResource(R.string.event_reminder_permission_denied_notice)

    fun validateAndBuildDraft(): CalendarEventDraft? {
        val validation = validateCalendarForm(
            title = title,
            startDateTime = startDateTime,
            minutes = minutes,
        )
        titleError = validation.titleError?.asString(ctx)
        startError = validation.startError?.asString(ctx)
        minutesError = validation.minutesError?.asString(ctx)
        newEventExportState.clearError()
        val startAt = validation.startAt
        val len = validation.durationMinutes
        if (!validation.isValid || startAt == null || len == null) return null
        return EventCalendarIntents.fromManualEvent(
            title = title,
            startAt = startAt,
            durationMinutes = len,
            where = where,
            details = details,
            gridScope = activeGridScope,
        )
    }
    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
        contentModifier = Modifier.testTag("calendar_screen_content"),
    ) {
        val hostedInShell = LocalShellHostedSubViewKey.current == ScreenSubViewRegistry.SCREEN_CALENDAR
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(density.cardPadding),
        ) {
            if (host != null && !hostedInShell) {
                val selectedTabIndex = if (activeTabId == "watchdog") 1 else 0
                ThemedTabRow(
                    selectedTabIndex = selectedTabIndex,
                    scrollable = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calendar_tab_row"),
                ) {
                    ThemedTab(
                        selected = selectedTabIndex == 0,
                        onClick = { host.subViews.select(ScreenSubViewRegistry.SCREEN_CALENDAR, "events") },
                        label = stringResource(R.string.calendar_tab_events),
                        modifier = Modifier.testTag("calendar_tab_events"),
                    )
                    ThemedTab(
                        selected = selectedTabIndex == 1,
                        onClick = { host.subViews.select(ScreenSubViewRegistry.SCREEN_CALENDAR, "watchdog") },
                        label = stringResource(R.string.calendar_tab_land_watchdog),
                        compactLabel = stringResource(R.string.calendar_tab_land_watchdog_short),
                        modifier = Modifier.testTag("calendar_tab_watchdog"),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .shellOverlayBottomPadding(),
                verticalArrangement = Arrangement.spacedBy(density.cardPadding),
            ) {
                if (host != null && activeTabId == "watchdog") {
                    LandWatchdogPanel(host = host)
                } else {
                    AdaptiveCompactEntityHeader(
                        horizontalSpacing = LocalLinkpointDensity.current.itemSpacing,
                        title = {
                            ThemedSectionTitle(
                                title = stringResource(R.string.event_planner_upcoming_title),
                            )
                        },
                        trailing = {
                            ThemedButton(
                                onClick = {
                                    if (title.isBlank() && where.isBlank() && details.isBlank() && minutes == "60") {
                                        val freshStart = nextHalfHourLocalDateTime(nowMs = clock())
                                        startDateTime = freshStart
                                        initialNewEventStartDateTime = freshStart
                                    }
                                    titleError = null
                                    startError = null
                                    minutesError = null
                                    newEventExportState.clearError()
                                    showNewEventSheet = true
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("calendar_new_event_button"),
                                playInteractionSound = false,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(R.string.event_planner_new_event_action))
                            }
                        },
                    )

                    if (reminders.isEmpty()) {
                        ThemedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("calendar_upcoming_empty"),
                        ) {
                            Text(
                                text = stringResource(R.string.event_planner_upcoming_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("calendar_upcoming_events_section"),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
                        ) {
                            reminders.forEach { reminder ->
                                UpcomingReminderCard(
                                    reminder = reminder,
                                    nowMs = nowMs,
                                    onTeleportNow = {
                                        if (reminder.slurl.isNotBlank() || reminder.hasReadyKit) {
                                            if (host != null) {
                                                val _ = host.handleReminderSlurl(
                                                    rawUri = reminder.slurl,
                                                    reminderGridScope = reminder.gridScope,
                                                    reminderId = reminder.id,
                                                )
                                            } else if (
                                                reminder.gridScope.isNotBlank() &&
                                                !reminder.gridScope.equals(activeGridScope, ignoreCase = true)
                                            ) {
                                                pendingCrossGridReminder = reminder
                                            } else {
                                                val viewIntent = if (reminder.slurl.isNotBlank()) {
                                                    Intent(
                                                        Intent.ACTION_VIEW,
                                                        reminder.slurl.toUri(),
                                                        ctx,
                                                        app.linkpoint.viewer.MainActivity::class.java,
                                                    )
                                                } else {
                                                    Intent(ctx, app.linkpoint.viewer.MainActivity::class.java)
                                                }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
                                                    if (reminder.gridScope.isNotBlank()) {
                                                        putExtra(
                                                            EventReminderNotification.EXTRA_REMINDER_GRID_SCOPE,
                                                            reminder.gridScope,
                                                        )
                                                    }
                                                    putExtra(
                                                        EventReminderNotification.EXTRA_REMINDER_ID,
                                                        reminder.id,
                                                    )
                                                }
                                                val _ = runCatching { ctx.startActivity(viewIntent) }
                                            }
                                        }
                                    },
                                    onEditKit = if (reminder.hasReadyKit) {
                                        {
                                            reminderDraftExpandKit = true
                                            reminderDraft = EventCalendarIntents.fromReminder(reminder)
                                        }
                                    } else {
                                        null
                                    },
                                    onAddToTour = if (host != null && reminder.slurl.isNotBlank()) {
                                        {
                                            val region = reminder.regionName.ifBlank {
                                                app.linkpoint.core.tools.SlurlParser.parse(reminder.slurl)?.region.orEmpty()
                                            }
                                            if (region.isNotBlank()) {
                                                val stop = app.linkpoint.core.tools.HopItineraryStop(
                                                    title = reminder.title.ifBlank { region },
                                                    regionName = region,
                                                    x = reminder.localX,
                                                    y = reminder.localY,
                                                    z = reminder.localZ,
                                                    slurl = reminder.slurl,
                                                    gridScope = reminder.gridScope,
                                                )
                                                val tour = host.hopItineraryController.addStop(
                                                    itineraryId = null,
                                                    stop = stop,
                                                    defaultItineraryName = ctx.getString(R.string.hop_itinerary_default_name),
                                                )
                                                statusFeedback = ctx.getString(
                                                    R.string.hop_itinerary_added_stop_status,
                                                    stop.title,
                                                    tour.name,
                                                )
                                                showExactAlarmSettingsAction = false
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                    onSaveToCalendar = {
                                        val draft = EventCalendarIntents.fromReminder(reminder)
                                        reminderExportState.exportDraft(draft)
                                    },
                                    isExportingCalendar = reminderExportState.isExporting,
                                    onCancel = {
                                        EventReminderScheduler.cancelReminder(ctx, reminder.id)
                                        val gridEventId = reminder.gridEventId
                                        if (gridEventId != null && host?.session?.state?.value == ConnectionState.CONNECTED) {
                                            val _ = host.session.unsubscribeEventNotification(gridEventId)
                                        }
                                        statusFeedback = reminderCanceledLabel
                                        showExactAlarmSettingsAction = false
                                    },
                                )
                            }
                        }
                    }

                    CalendarExportErrorBanner(
                        state = reminderExportState,
                        modifier = Modifier.testTag("calendar_reminder_export_error"),
                        retryButtonTestTag = "calendar_reminder_export_retry",
                    )

                    statusFeedback?.let { feedback ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = feedback,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .linkpointPoliteStatus()
                                    .testTag("calendar_status_feedback"),
                            )
                            if (showExactAlarmSettingsAction) {
                                ThemedButton(
                                    onClick = { val _ = EventReminderScheduler.openExactAlarmSettings(ctx) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("calendar_exact_alarm_settings_button"),
                                ) {
                                    Text(stringResource(R.string.event_reminder_exact_alarm_settings_action))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewEventSheet) {
        CalendarNewEventSheet(
            title = title,
            onTitleChange = {
                title = it
                titleError = null
                newEventExportState.clearError()
            },
            titleError = titleError,
            startDateTime = startDateTime,
            initialStartDateTime = initialNewEventStartDateTime,
            onStartDateTimeChange = {
                startDateTime = it
                startError = null
                newEventExportState.clearError()
            },
            startError = startError,
            minutes = minutes,
            onMinutesChange = {
                minutes = it
                minutesError = null
                newEventExportState.clearError()
            },
            minutesError = minutesError,
            where = where,
            onWhereChange = {
                where = it
                newEventExportState.clearError()
            },
            details = details,
            onDetailsChange = {
                details = it
                newEventExportState.clearError()
            },
            newEventExportState = newEventExportState,
            onValidateAndBuildDraft = ::validateAndBuildDraft,
            onOpenReminderDraft = { reminderDraft = it },
            onCloseAfterSave = { showNewEventSheet = false },
            onConfirmDiscard = {
                val freshStart = nextHalfHourLocalDateTime(nowMs = clock())
                title = ""
                where = ""
                details = ""
                minutes = "60"
                startDateTime = freshStart
                initialNewEventStartDateTime = freshStart
                titleError = null
                startError = null
                minutesError = null
                newEventExportState.clearError()
                showNewEventSheet = false
            },
        )
    }

    reminderDraft?.let { draft ->
        val existing = reminders.firstOrNull { it.id == draft.id }
        EventReminderPickerDialog(
            draft = draft,
            existingReminder = existing,
            onSelectLeadTime = { lead ->
                val gridEventId = draft.gridEventId ?: existing?.gridEventId
                val syncedToGrid = if (gridEventId != null && host?.session?.state?.value == ConnectionState.CONNECTED) {
                    host.session.subscribeEventNotification(
                        eventId = gridEventId,
                        eventName = draft.title,
                        eventDateUtc = draft.startTimeUtcMs / 1_000L,
                    )
                } else {
                    false
                }
                val syncState = if (syncedToGrid) {
                    EventReminderSyncState.GRID_SYNCED
                } else {
                    existing?.syncState ?: draft.syncState
                }
                val reminder = ScheduledEventReminder.fromDraft(
                    draft = draft,
                    leadTime = lead,
                    readyKit = existing?.readyKit,
                    syncState = syncState,
                )
                val usedExact = EventReminderScheduler.scheduleReminder(ctx, reminder)
                val feedback = resolveReminderScheduleFeedback(
                    usedExactAlarm = usedExact,
                    hasNotificationPermission = EventReminderScheduler.hasNotificationPermission(ctx),
                    exactScheduledMessage = reminderScheduledLabel,
                    approximateScheduledMessage = reminderApproximateLabel,
                    permissionDeniedMessage = reminderPermissionDeniedLabel,
                )
                statusFeedback = feedback.message
                showExactAlarmSettingsAction = feedback.showExactAlarmSettingsAction
                reminderDraft = null
                reminderDraftExpandKit = false
                showNewEventSheet = false
            },
            onSaveReminder = { lead, kit ->
                val gridEventId = draft.gridEventId ?: existing?.gridEventId
                val syncedToGrid = if (gridEventId != null && host?.session?.state?.value == ConnectionState.CONNECTED) {
                    host.session.subscribeEventNotification(
                        eventId = gridEventId,
                        eventName = draft.title,
                        eventDateUtc = draft.startTimeUtcMs / 1_000L,
                    )
                } else {
                    false
                }
                val syncState = if (syncedToGrid) {
                    EventReminderSyncState.GRID_SYNCED
                } else {
                    existing?.syncState ?: draft.syncState
                }
                val reminder = ScheduledEventReminder.fromDraft(
                    draft = draft,
                    leadTime = lead,
                    readyKit = kit,
                    syncState = syncState,
                )
                val usedExact = EventReminderScheduler.scheduleReminder(ctx, reminder)
                val feedback = resolveReminderScheduleFeedback(
                    usedExactAlarm = usedExact,
                    hasNotificationPermission = EventReminderScheduler.hasNotificationPermission(ctx),
                    exactScheduledMessage = reminderScheduledLabel,
                    approximateScheduledMessage = reminderApproximateLabel,
                    permissionDeniedMessage = reminderPermissionDeniedLabel,
                )
                statusFeedback = feedback.message
                showExactAlarmSettingsAction = feedback.showExactAlarmSettingsAction
                reminderDraft = null
                reminderDraftExpandKit = false
                showNewEventSheet = false
            },
            onCancelReminder = {
                EventReminderScheduler.cancelReminder(ctx, draft.id)
                val gridEventId = draft.gridEventId ?: existing?.gridEventId
                if (gridEventId != null && host?.session?.state?.value == ConnectionState.CONNECTED) {
                    val _ = host.session.unsubscribeEventNotification(gridEventId)
                }
                statusFeedback = reminderCanceledLabel
                showExactAlarmSettingsAction = false
                reminderDraft = null
                reminderDraftExpandKit = false
            },
            onDismiss = {
                reminderDraft = null
                reminderDraftExpandKit = false
            },
            readyKitSources = readyKitSources,
            initialReadyKitExpanded = reminderDraftExpandKit || existing?.hasReadyKit == true,
        )
    }

    pendingCrossGridReminder?.let { mismatch ->
        ThemedDialog(
            title = stringResource(R.string.event_reminder_cross_grid_title),
            accentColor = MaterialTheme.colorScheme.error,
            onDismissRequest = { pendingCrossGridReminder = null },
            modifier = Modifier.testTag("calendar_cross_grid_teleport_dialog"),
            dismissButton = {
                ThemedButton(
                    onClick = { pendingCrossGridReminder = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(FeatureSocialR.string.shell_login_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        pendingCrossGridReminder = null
                        val viewIntent = Intent(
                            Intent.ACTION_VIEW,
                            mismatch.slurl.toUri(),
                            ctx,
                            app.linkpoint.viewer.MainActivity::class.java,
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
                            putExtra(EventReminderNotification.EXTRA_REMINDER_ID, mismatch.id)
                        }
                        val _ = runCatching { ctx.startActivity(viewIntent) }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.event_reminder_cross_grid_confirm))
                }
            },
        ) {
            Text(
                text = stringResource(
                    R.string.event_reminder_cross_grid_body,
                    mismatch.gridScope,
                    activeGridScope,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun UpcomingReminderCard(
    reminder: ScheduledEventReminder,
    nowMs: Long,
    onTeleportNow: () -> Unit,
    onEditKit: (() -> Unit)? = null,
    onAddToTour: (() -> Unit)? = null,
    onSaveToCalendar: () -> Unit,
    isExportingCalendar: Boolean = false,
    onCancel: () -> Unit,
) {
    val localStart = formatEventLocalDateTime(reminder.startTimeUtcMs)
    val countdown = formatReminderCountdownLabel(reminder.startTimeUtcMs, nowMs = nowMs)
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("calendar_reminder_card_${reminder.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = reminder.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    text = countdown,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("calendar_reminder_countdown_${reminder.id}"),
                )
            }
            Text(
                text = stringResource(
                    R.string.event_planner_reminder_meta,
                    localStart,
                    reminder.leadTimeMinutes,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (reminder.isGridSynced) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calendar_reminder_sync_badge_${reminder.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.itemSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.CloudSynced,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.event_reminder_synced_with_grid),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            val locationLabel = when {
                reminder.regionName.isNotBlank() ->
                    "${reminder.regionName} (${reminder.localX}, ${reminder.localY}, ${reminder.localZ})"

                reminder.rawLocation.isNotBlank() -> reminder.rawLocation.trim()

                else -> ""
            }
            if (locationLabel.isNotBlank()) {
                Text(
                    text = locationLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("calendar_reminder_location_${reminder.id}"),
                )
            }
            val kit = reminder.readyKit?.takeUnless { it.isEmpty }
            if (kit != null) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calendar_reminder_ready_kit_summary_${reminder.id}"),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    val outfitId = kit.outfitFolderId
                    if (!outfitId.isNullOrBlank()) {
                        ThemedChip(
                            onClick = { onEditKit?.invoke() },
                            enabled = onEditKit != null,
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.Outfit,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = kit.outfitLabel ?: outfitId.take(8),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("calendar_reminder_kit_outfit_${reminder.id}"),
                        )
                    }
                    val presetId = kit.lookPresetId
                    if (!presetId.isNullOrBlank()) {
                        ThemedChip(
                            onClick = { onEditKit?.invoke() },
                            enabled = onEditKit != null,
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.System.ThemeStudio,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = kit.lookPresetName ?: presetId,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("calendar_reminder_kit_look_${reminder.id}"),
                        )
                    }
                    if (kit.inviteFriendIds.isNotEmpty()) {
                        val friendCount = kit.inviteFriendIds.size
                        ThemedChip(
                            onClick = { onEditKit?.invoke() },
                            enabled = onEditKit != null,
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Nav.FriendsGroups,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.event_ready_kit_friends_chip,
                                        friendCount,
                                        LocaleFormatters.formatInteger(friendCount),
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("calendar_reminder_kit_friends_${reminder.id}"),
                        )
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = onTeleportNow,
                    enabled = reminder.slurl.isNotBlank() || reminder.hasReadyKit,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("calendar_reminder_teleport_${reminder.id}"),
                ) {
                    Text(
                        stringResource(
                            if (reminder.hasReadyKit) {
                                R.string.event_reminder_action_launch_ready_kit
                            } else {
                                R.string.event_reminder_action_teleport_now
                            },
                        ),
                    )
                }
                if (onEditKit != null) {
                    ThemedButton(
                        onClick = onEditKit,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("calendar_reminder_edit_kit_${reminder.id}"),
                    ) {
                        Text(stringResource(R.string.event_reminder_action_edit_kit))
                    }
                }
                if (onAddToTour != null) {
                    ThemedButton(
                        onClick = onAddToTour,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("calendar_reminder_add_tour_${reminder.id}"),
                    ) {
                        Text(stringResource(R.string.hop_itinerary_add_to_tour))
                    }
                }
                ThemedButton(
                    onClick = onSaveToCalendar,
                    enabled = !isExportingCalendar,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("calendar_reminder_calendar_${reminder.id}"),
                ) {
                    Text(stringResource(R.string.event_action_save_to_calendar))
                }
                ThemedButton(
                    onClick = onCancel,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("calendar_reminder_cancel_${reminder.id}"),
                ) {
                    Text(stringResource(R.string.event_reminder_cancel_short))
                }
            }
        }
    }
}
