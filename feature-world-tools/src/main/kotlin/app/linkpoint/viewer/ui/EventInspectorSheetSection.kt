package app.linkpoint.viewer.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun GridSearchScreenState.EventInspectorSheetSection(
    isConnected: Boolean,
    savedReminders: List<ScheduledEventReminder>,
    activeGridScope: String,
    teleportLabel: String,
) {
    // Event Inspector Sheet (resolved via EventInfoRequest -> EventInfoReply)
    selectedEvent?.let { (info, ownerId) ->
        val calendarExportState = rememberCalendarExportState(
            key = info.eventId,
            scope = scope,
            onError = { msg ->
                statusIsError = true
                statusMessage = msg
            },
        )
        val eventDraft = remember(info, activeGridScope, ctx) {
            EventCalendarIntents.fromEventDirectoryInfo(info, gridScope = activeGridScope, context = ctx)
        }
        val existingReminder = eventDraft?.let { draft ->
            savedReminders.firstOrNull {
                it.id == draft.id || it.id == "event_${info.eventId}"
            }
        }
        GridSearchEventDetailDialog(
            info = info,
            ownerId = ownerId,
            hasEventDraft = eventDraft != null,
            hasExistingReminder = existingReminder != null,
            isConnected = isConnected,
            isExportingCalendar = calendarExportState.isExporting,
            exportErrorBanner = {
                CalendarExportErrorBanner(
                    state = calendarExportState,
                    modifier = Modifier.testTag("grid_search_event_export_error"),
                    retryButtonTestTag = "grid_search_event_export_retry",
                )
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
        val existing = savedReminders.firstOrNull { it.id == draft.id }
        val readyKitSources = rememberReadyKitPickerSources(host)
        val scheduledMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_scheduled_feedback", "Teleport reminder scheduled."))
        val approximateMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_scheduled_approximate_feedback", "Teleport reminder saved with approximate timing. Allow Alarms & reminders in Android settings for exact alerts."))
        val canceledMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_canceled_feedback", "Event reminder canceled."))
        val permDeniedMsg = stringResource(ViewerResourceBridge.stringResByName("event_reminder_permission_denied_notice", "Notifications are disabled in Android settings. Reminder saved, but alerts will not appear until notifications are allowed."))
        EventReminderPickerDialog(
            draft = draft,
            existingReminder = existing,
            onSelectLeadTime = { lead ->
                val reminder = ScheduledEventReminder.fromDraft(draft, lead, readyKit = existing?.readyKit)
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
                val reminder = ScheduledEventReminder.fromDraft(draft, lead, readyKit = kit)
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
