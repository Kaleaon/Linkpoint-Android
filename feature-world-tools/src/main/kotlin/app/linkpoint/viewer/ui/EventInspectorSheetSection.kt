package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderSyncState
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun GridSearchScreenState.EventInspectorSheetSection(
    isConnected: Boolean,
    savedReminders: List<ScheduledEventReminder>,
    activeGridScope: String,
    teleportLabel: String,
) {
    val subscribedEventNotifications by host.session.subscribedEventNotifications.collectAsStateWithLifecycle()

    // Event Inspector Sheet (resolved via EventInfoRequest -> EventInfoReply)
    selectedEvent?.let { (info, ownerId) ->
        val fallbackSnackbarHost = LocalSnackbarHostState.current
        var modalSnackbarHost by remember(info.eventId) { mutableStateOf<SnackbarHostState?>(null) }
        val calendarExportState = rememberCalendarExportState(
            key = info.eventId,
            scope = scope,
            snackbarHostState = modalSnackbarHost ?: fallbackSnackbarHost,
            onError = { msg ->
                statusIsError = true
                statusMessage = msg
            },
        )
        var landmarkFeedback by remember(info.eventId) { mutableStateOf<String?>(null) }
        var landmarkFeedbackIsError by remember(info.eventId) { mutableStateOf(false) }
        val landmarkSavedMsg = stringResource(FeatureWorldToolsR.string.commerce_grid_search_landmark_saved)
        val landmarkFailedMsg = stringResource(FeatureWorldToolsR.string.commerce_grid_search_landmark_failed)
        val context = androidx.compose.ui.platform.LocalContext.current
        val eventDraft = remember(info, activeGridScope, ctx) {
            EventCalendarIntents.fromEventDirectoryInfo(info, gridScope = activeGridScope, context = ctx)
        }
        val existingReminder = eventDraft?.let { draft ->
            savedReminders.firstOrNull {
                it.id == draft.id || it.id == "event_${info.eventId}" || it.gridEventId == info.eventId
            }
        }
        val isGridSynced = existingReminder?.isGridSynced == true ||
            subscribedEventNotifications.any { it.eventId == info.eventId }
        GridSearchEventDetailDialog(
            info = info,
            ownerId = ownerId,
            hasEventDraft = eventDraft != null,
            hasExistingReminder = existingReminder != null,
            isConnected = isConnected,
            isExportingCalendar = calendarExportState.isExporting,
            exportErrorBanner = {
                val dialogSnackbarHost = LocalSnackbarHostState.current
                DisposableEffect(dialogSnackbarHost) {
                    modalSnackbarHost = dialogSnackbarHost
                    onDispose {
                        if (modalSnackbarHost === dialogSnackbarHost) {
                            modalSnackbarHost = null
                        }
                    }
                }
                CalendarExportErrorBanner(
                    state = calendarExportState,
                    modifier = Modifier.testTag("grid_search_event_export_error"),
                    retryButtonTestTag = "grid_search_event_export_retry",
                )
            },
            isReminderGridSynced = isGridSynced,
            reminderLeadTimeMinutes = existingReminder?.leadTimeMinutes,
            landmarkFeedback = landmarkFeedback,
            landmarkFeedbackIsError = landmarkFeedbackIsError,
            onCreateLandmark = {
                try {
                    val created = host.session.createLandmarkForEvent(
                        eventId = info.eventId,
                        name = info.name,
                    )
                    if (created) {
                        landmarkFeedbackIsError = false
                        landmarkFeedback = landmarkSavedMsg
                        statusIsError = false
                        statusMessage = landmarkSavedMsg
                    } else {
                        landmarkFeedbackIsError = true
                        landmarkFeedback = landmarkFailedMsg
                        statusIsError = true
                        statusMessage = landmarkFailedMsg
                    }
                } catch (e: IllegalArgumentException) {
                    val errorMsg = e.toUserFacingError(context, landmarkFailedMsg)
                    landmarkFeedbackIsError = true
                    landmarkFeedback = errorMsg
                    statusIsError = true
                    statusMessage = errorMsg
                }
            },
            onSaveCalendar = {
                val draft = eventDraft ?: return@GridSearchEventDetailDialog
                val previousExportError = calendarExportState.errorMessage
                if (previousExportError != null && statusMessage == previousExportError) {
                    statusMessage = null
                }
                calendarExportState.exportDraft(draft)
            },
            onRemindMe = {
                val draft = eventDraft ?: return@GridSearchEventDetailDialog
                eventReminderDraft = draft
            },
            onOpenHostProfile = {
                val hostName = info.creator.ifBlank {
                    host.session.knownName(ownerId)
                        ?: ctx.getString(FeatureWorldToolsR.string.commerce_grid_search_fallback_host)
                }
                selectedEvent = null
                host.openProfile(ownerId, hostName)
            },
            onShowOnMap = {
                val dest = SlurlDestination(
                    region = info.simName,
                    x = info.localX.toInt(),
                    y = info.localY.toInt(),
                    z = info.localZ.toInt(),
                )
                selectedEvent = null
                host.openLocationOnMap(dest)
            },
            onTeleport = {
                val label = "${info.name.ifBlank { info.simName }} (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})"
                val handle = info.regionHandle
                if (handle != 0L) {
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = {
                                statusIsError = true
                                statusMessage = it
                            },
                        ) {
                            host.session.teleportByRegionHandle(
                                regionHandle = handle,
                                x = info.localX,
                                y = info.localY,
                                z = info.localZ,
                                destinationLabel = label,
                            )
                        }
                    ) {
                        selectedEvent = null
                    }
                } else if (info.simName.isNotBlank()) {
                    if (isConnected) {
                        selectedEvent = null
                        host.teleportToLocation(info.simName, info.localX, info.localY, info.localZ)
                    } else {
                        statusIsError = true
                        statusMessage = disconnectedMsg
                    }
                } else {
                    selectedEvent = null
                    statusIsError = true
                    statusMessage = ctx.getString(
                        FeatureWorldToolsR.string.commerce_grid_search_destination_coords_unavailable,
                        LocaleFormatters.isolateBidi(info.name),
                    )
                }
            },
            onDismiss = { selectedEvent = null },
        )
    }

    eventReminderDraft?.let { draft ->
        val existing = savedReminders.firstOrNull {
            it.id == draft.id || (draft.gridEventId != null && it.gridEventId == draft.gridEventId)
        }
        val readyKitSources = rememberReadyKitPickerSources(host)
        val scheduledMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_scheduled_feedback", "Teleport reminder scheduled."))
        val approximateMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_scheduled_approximate_feedback", "Teleport reminder saved with approximate timing. Allow Alarms & reminders in Android settings for exact alerts."))
        val canceledMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_canceled_feedback", "Event reminder canceled."))
        val permDeniedMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_permission_denied_notice", "Notifications are disabled in Android settings. Reminder saved, but alerts will not appear until notifications are allowed."))
        EventReminderPickerDialog(
            draft = draft,
            existingReminder = existing,
            onSelectLeadTime = { lead ->
                val gridEventId = draft.gridEventId
                val syncedToGrid = if (gridEventId != null && isConnected) {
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
                    existing?.syncState ?: EventReminderSyncState.LOCAL_ONLY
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
                    exactScheduledMessage = scheduledMsg,
                    approximateScheduledMessage = approximateMsg,
                    permissionDeniedMessage = permDeniedMsg,
                )
                statusIsError = feedback.isError
                statusMessage = feedback.message
                showExactAlarmSettingsAction = feedback.showExactAlarmSettingsAction
                eventReminderDraft = null
            },
            onSaveReminder = { lead, kit ->
                val gridEventId = draft.gridEventId
                val syncedToGrid = if (gridEventId != null && isConnected) {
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
                    existing?.syncState ?: EventReminderSyncState.LOCAL_ONLY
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
                    exactScheduledMessage = scheduledMsg,
                    approximateScheduledMessage = approximateMsg,
                    permissionDeniedMessage = permDeniedMsg,
                )
                statusIsError = feedback.isError
                statusMessage = feedback.message
                showExactAlarmSettingsAction = feedback.showExactAlarmSettingsAction
                eventReminderDraft = null
            },
            onCancelReminder = {
                EventReminderScheduler.cancelReminder(ctx, draft.id)
                val gridEventId = draft.gridEventId ?: existing?.gridEventId
                if (gridEventId != null && isConnected) {
                    val _ = host.session.unsubscribeEventNotification(gridEventId)
                }
                statusIsError = false
                statusMessage = canceledMsg
                showExactAlarmSettingsAction = false
                eventReminderDraft = null
            },
            onDismiss = { eventReminderDraft = null },
            readyKitSources = readyKitSources,
            initialReadyKitExpanded = existing?.hasReadyKit == true,
        )
    }
}
