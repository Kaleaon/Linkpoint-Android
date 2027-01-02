package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.EventReadyKit
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.ReminderLeadTime
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Outfit folder option offered in the Ready Kit picker. */
data class ReadyKitOutfitOption(
    val folderId: String,
    val label: String,
)

/** Friend option offered in the Ready Kit invite picker. */
data class ReadyKitFriendOption(
    val agentId: String,
    val displayName: String,
    val online: Boolean,
)

/** Live viewer data sources backing the Ready Kit pickers inside [EventReminderPickerDialog]. */
data class ReadyKitPickerSources(
    val outfits: List<ReadyKitOutfitOption> = emptyList(),
    val lookPresets: List<SavedLookPreset> = emptyList(),
    val friends: List<ReadyKitFriendOption> = emptyList(),
)

/**
 * Collects available outfit folders, saved Phototools look presets, and friends from [host]
 * (or returns empty sources when [host] is `null`).
 */
@Composable
fun rememberReadyKitPickerSources(host: ViewerHost?): ReadyKitPickerSources {
    if (host == null) return ReadyKitPickerSources()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val savedLookPresets by host.savedLookPresets.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val myOutfitsId = host.session.myOutfitsFolderId()

    LaunchedEffect(
        isConnected,
        myOutfitsId,
        myOutfitsId != null && myOutfitsId in inv.loaded,
    ) {
        if (!isConnected) return@LaunchedEffect
        if (myOutfitsId != null && myOutfitsId !in inv.loaded) {
            val _ = fetchOutfitScreenFolders(
                cofId = null,
                myOutfitsId = myOutfitsId,
                loadedFolders = inv.loaded,
                fetchFolders = host.session::fetchInventoryFolders,
            )
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val outfits = remember(inv, myOutfitsId, activeLocaleTags, defaultLocale) {
        buildRoutineOutfitOptions(
            inventory = inv,
            myOutfitsId = myOutfitsId,
            locale = defaultLocale,
        ).mapNotNull { option ->
            val id = option.folderUuid?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ReadyKitOutfitOption(folderId = id, label = option.name)
        }
    }
    val friendOptions = remember(friends, activeLocaleTags, defaultLocale) {
        val comparator = LocaleFormatters.stringComparator(locale = defaultLocale)
        friends
            .map { friend ->
                val resolvedName = friend.name?.trim()?.takeIf { it.isNotEmpty() }
                    ?: host.session.knownName(friend.id)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: friend.id.toString().take(8)
                ReadyKitFriendOption(
                    agentId = friend.id.toString(),
                    displayName = resolvedName,
                    online = friend.online == true,
                )
            }
            .sortedWith { a, b ->
                val onlineCmp = b.online.compareTo(a.online)
                if (onlineCmp != 0) onlineCmp else comparator.compare(a.displayName, b.displayName)
            }
    }
    return remember(outfits, savedLookPresets, friendOptions) {
        ReadyKitPickerSources(
            outfits = outfits,
            lookPresets = savedLookPresets,
            friends = friendOptions,
        )
    }
}

/** Formats a UTC epoch timestamp as a localized date & time string in [zoneId] and [locale]. */
fun formatEventLocalDateTime(
    epochMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .withLocale(locale)
    .withZone(zoneId)
    .format(Instant.ofEpochMilli(epochMs))

/**
 * Formats a concise relative countdown label for an upcoming event reminder.
 * Returns localized labels for days/hours/minutes remaining, starting soon, or in progress.
 */
@Composable
fun formatReminderCountdownLabel(
    startTimeUtcMs: Long,
    nowMs: Long = System.currentTimeMillis(),
): String {
    val diffMs = startTimeUtcMs - nowMs
    if (diffMs <= 0L) {
        return stringResource(UiComponentsR.string.event_reminder_countdown_in_progress)
    }
    val totalMinutes = (diffMs / 60_000L).toInt()
    if (totalMinutes < 1) {
        return stringResource(UiComponentsR.string.event_reminder_countdown_starting_soon)
    }
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 -> stringResource(UiComponentsR.string.event_reminder_countdown_days_hours, days, hours)
        hours > 0 && minutes > 0 -> stringResource(UiComponentsR.string.event_reminder_countdown_hours_minutes, hours, minutes)
        hours > 0 -> stringResource(UiComponentsR.string.event_reminder_countdown_hours, hours)
        else -> stringResource(ViewerResourceBridge.stringResByName("event_reminder_countdown_minutes", "In %1\$dm"), minutes)
    }
}

/** Resolved host-screen feedback after scheduling an event teleport reminder. */
data class ReminderScheduleFeedback(
    val message: String,
    val isError: Boolean,
    val showExactAlarmSettingsAction: Boolean,
)

/**
 * Selects distinct host-screen feedback for exact scheduling, approximate scheduling,
 * and denied notification permission.
 */
fun resolveReminderScheduleFeedback(
    usedExactAlarm: Boolean,
    hasNotificationPermission: Boolean,
    exactScheduledMessage: String,
    approximateScheduledMessage: String,
    permissionDeniedMessage: String,
): ReminderScheduleFeedback = when {
    !hasNotificationPermission -> ReminderScheduleFeedback(
        message = permissionDeniedMessage,
        isError = true,
        showExactAlarmSettingsAction = false,
    )

    usedExactAlarm -> ReminderScheduleFeedback(
        message = exactScheduledMessage,
        isError = false,
        showExactAlarmSettingsAction = false,
    )

    else -> ReminderScheduleFeedback(
        message = approximateScheduledMessage,
        isError = false,
        showExactAlarmSettingsAction = true,
    )
}

/**
 * Shared modal dialog letting residents choose a teleport reminder lead time
 * (15 minutes, 30 minutes, or 1 hour before start) or cancel an existing reminder.
 * Displays clear inline feedback when Android 13+ notification permission or Android 12+
 * exact-alarm permission is denied, and refreshes permission state on resume.
 */
@Composable
fun EventReminderPickerDialog(
    draft: CalendarEventDraft,
    existingReminder: ScheduledEventReminder?,
    onSelectLeadTime: (ReminderLeadTime) -> Unit,
    onCancelReminder: () -> Unit,
    onDismiss: () -> Unit,
    hasNotificationPermission: Boolean? = null,
    canScheduleExactAlarms: Boolean? = null,
    onOpenExactAlarmSettings: (() -> Unit)? = null,
    onSaveReminder: ((ReminderLeadTime, EventReadyKit?) -> Unit)? = null,
    readyKitSources: ReadyKitPickerSources = ReadyKitPickerSources(),
    initialReadyKitExpanded: Boolean = false,
) {
    val ctx = LocalContext.current
    var liveHasNotificationPermission by remember(ctx) {
        mutableStateOf(EventReminderScheduler.hasNotificationPermission(ctx))
    }
    var liveCanScheduleExactAlarms by remember(ctx) {
        mutableStateOf(EventReminderScheduler.canScheduleExactAlarms(ctx))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ctx) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                liveHasNotificationPermission = EventReminderScheduler.hasNotificationPermission(ctx)
                liveCanScheduleExactAlarms = EventReminderScheduler.canScheduleExactAlarms(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val effectiveHasNotificationPermission = hasNotificationPermission ?: liveHasNotificationPermission
    val effectiveCanScheduleExactAlarms = canScheduleExactAlarms ?: liveCanScheduleExactAlarms
    val openSettingsAction = onOpenExactAlarmSettings ?: {
        val _ = EventReminderScheduler.openExactAlarmSettings(ctx)
    }

    val useExplicitSave = onSaveReminder != null
    val existingKit = existingReminder?.readyKit
    val existingLeadTimeMinutes = existingReminder?.leadTimeMinutes
    val existingOutfitFolderId = existingKit?.outfitFolderId
    val existingOutfitLabel = existingKit?.outfitLabel
    val existingLookPresetId = existingKit?.lookPresetId
    val existingLookPresetName = existingKit?.lookPresetName
    val existingInviteFriendIds = existingKit?.inviteFriendIds
    val existingSendOfflineSlurl = existingKit?.sendOfflineSlurl
    var selectedLeadTime by remember(draft.id, existingLeadTimeMinutes) {
        mutableStateOf(
            existingReminder?.let { ReminderLeadTime.fromMinutes(it.leadTimeMinutes) }
                ?: ReminderLeadTime.MINUTES_15,
        )
    }
    var readyKitExpanded by remember(draft.id, initialReadyKitExpanded, existingKit) {
        mutableStateOf(initialReadyKitExpanded || (existingKit != null && !existingKit.isEmpty))
    }
    var selectedOutfitId by remember(draft.id, existingOutfitFolderId) {
        mutableStateOf(existingOutfitFolderId)
    }
    var selectedOutfitLabel by remember(draft.id, existingOutfitLabel) {
        mutableStateOf(existingOutfitLabel)
    }
    var selectedLookPresetId by remember(draft.id, existingLookPresetId) {
        mutableStateOf(existingLookPresetId)
    }
    var selectedLookPresetName by remember(draft.id, existingLookPresetName) {
        mutableStateOf(existingLookPresetName)
    }
    var selectedFriendIds by remember(draft.id, existingInviteFriendIds) {
        mutableStateOf(
            existingInviteFriendIds
                ?.distinct()
                ?.take(EventReadyKit.MAX_INVITE_FRIENDS)
                .orEmpty(),
        )
    }
    var sendOfflineSlurl by remember(draft.id, existingSendOfflineSlurl) {
        mutableStateOf(existingSendOfflineSlurl == true)
    }
    var activeSubPicker by remember(draft.id) { mutableStateOf<ReadyKitSubPicker?>(null) }

    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val localStart = formatEventLocalDateTime(draft.startTimeUtcMs, locale = activeLocale)
    ThemedDialog(
        title = stringResource(UiComponentsR.string.event_reminder_picker_title),
        subtitle = draft.title,
        onDismissRequest = onDismiss,
        maxWidth = 480.dp,
        scrollableBody = true,
        modifier = Modifier.testTag("event_reminder_picker_dialog"),
        dismissButton = when {
            existingReminder != null -> {
                {
                    ThemedButton(
                        onClick = onCancelReminder,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("event_reminder_cancel_existing"),
                    ) {
                        Text(stringResource(UiComponentsR.string.event_reminder_cancel_action))
                    }
                }
            }

            useExplicitSave -> {
                {
                    ThemedButton(
                        onClick = onDismiss,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("event_reminder_cancel_button"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("event_reminder_cancel_short", "Cancel")))
                    }
                }
            }

            else -> null
        },
        confirmButton = if (useExplicitSave) {
            {
                ThemedButton(
                    onClick = {
                        val kit = EventReadyKit(
                            outfitFolderId = selectedOutfitId,
                            outfitLabel = selectedOutfitLabel,
                            lookPresetId = selectedLookPresetId,
                            lookPresetName = selectedLookPresetName,
                            inviteFriendIds = selectedFriendIds,
                            sendOfflineSlurl = sendOfflineSlurl,
                        ).sanitized()
                        onSaveReminder(selectedLeadTime, kit)
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("event_reminder_save_button"),
                ) {
                    Text(stringResource(UiComponentsR.string.event_reminder_save_action))
                }
            }
        } else {
            null
        },
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.event_reminder_starts_at, localStart),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val location = draft.locationLabel()
            if (location.isNotBlank()) {
                Text(
                    text = location,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!effectiveHasNotificationPermission) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("event_reminder_permission_denied_notice", "Notifications are disabled in Android settings. Reminder saved, but alerts will not appear until notifications are allowed.")),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("event_reminder_permission_warning"),
                )
            }
            if (!effectiveCanScheduleExactAlarms) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.event_reminder_exact_alarm_denied_notice),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.testTag("event_reminder_exact_alarm_warning"),
                    )
                    ThemedButton(
                        onClick = openSettingsAction,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("event_reminder_exact_alarm_settings_button"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("event_reminder_exact_alarm_settings_action", "Allow Exact Alarms")))
                    }
                }
            }
            if (existingReminder != null) {
                Text(
                    text = stringResource(
                        UiComponentsR.string.event_reminder_existing_lead_time,
                        existingReminder.leadTimeMinutes,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = stringResource(UiComponentsR.string.event_reminder_choose_lead_time),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("event_reminder_lead_time_group"),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                val leadOptions = listOf(
                    Triple(
                        ReminderLeadTime.MINUTES_15,
                        stringResource(UiComponentsR.string.event_reminder_lead_15_min),
                        "event_reminder_lead_15",
                    ),
                    Triple(
                        ReminderLeadTime.MINUTES_30,
                        stringResource(UiComponentsR.string.event_reminder_lead_30_min),
                        "event_reminder_lead_30",
                    ),
                    Triple(
                        ReminderLeadTime.HOUR_1,
                        stringResource(UiComponentsR.string.event_reminder_lead_1_hour),
                        "event_reminder_lead_60",
                    ),
                )
                for ((lead, label, tag) in leadOptions) {
                    val isSelected = if (useExplicitSave) {
                        selectedLeadTime == lead
                    } else {
                        existingReminder?.leadTimeMinutes == lead.minutes
                    }
                    ThemedRadioRow(
                        title = label,
                        selected = isSelected,
                        onClick = {
                            if (useExplicitSave) {
                                selectedLeadTime = lead
                            } else {
                                onSelectLeadTime(lead)
                            }
                        },
                        modifier = Modifier.testTag(tag),
                    )
                }
            }
            if (useExplicitSave) {
                ReadyKitAccordionSection(
                    expanded = readyKitExpanded,
                    onToggleExpanded = { readyKitExpanded = !readyKitExpanded },
                    outfitLabel = selectedOutfitLabel ?: selectedOutfitId?.take(8),
                    lookPresetName = selectedLookPresetName ?: selectedLookPresetId,
                    selectedFriendCount = selectedFriendIds.size,
                    sendOfflineSlurl = sendOfflineSlurl,
                    onSendOfflineSlurlChange = { sendOfflineSlurl = it },
                    onPickOutfit = { activeSubPicker = ReadyKitSubPicker.OUTFIT },
                    onPickLookPreset = { activeSubPicker = ReadyKitSubPicker.LOOK_PRESET },
                    onPickFriends = { activeSubPicker = ReadyKitSubPicker.FRIENDS },
                )
            }
        }
    }

    when (activeSubPicker) {
        ReadyKitSubPicker.OUTFIT -> {
            ReadyKitOutfitPickerDialog(
                options = readyKitSources.outfits,
                selectedFolderId = selectedOutfitId,
                selectedLabel = selectedOutfitLabel,
                onSelect = { folderId, label ->
                    selectedOutfitId = folderId
                    selectedOutfitLabel = label
                    activeSubPicker = null
                },
                onDismiss = { activeSubPicker = null },
            )
        }

        ReadyKitSubPicker.LOOK_PRESET -> {
            ReadyKitLookPresetPickerDialog(
                presets = readyKitSources.lookPresets,
                selectedPresetId = selectedLookPresetId,
                selectedPresetName = selectedLookPresetName,
                onSelect = { presetId, name ->
                    selectedLookPresetId = presetId
                    selectedLookPresetName = name
                    activeSubPicker = null
                },
                onDismiss = { activeSubPicker = null },
            )
        }

        ReadyKitSubPicker.FRIENDS -> {
            ReadyKitFriendsPickerDialog(
                friends = readyKitSources.friends,
                selectedFriendIds = selectedFriendIds,
                onConfirm = { ids ->
                    selectedFriendIds = ids
                    activeSubPicker = null
                },
                onDismiss = { activeSubPicker = null },
            )
        }

        null -> Unit
    }
}

private enum class ReadyKitSubPicker {
    OUTFIT,
    LOOK_PRESET,
    FRIENDS,
}

@Composable
private fun ReadyKitAccordionSection(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    outfitLabel: String?,
    lookPresetName: String?,
    selectedFriendCount: Int,
    sendOfflineSlurl: Boolean,
    onSendOfflineSlurlChange: (Boolean) -> Unit,
    onPickOutfit: () -> Unit,
    onPickLookPreset: () -> Unit,
    onPickFriends: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val cs = MaterialTheme.colorScheme
    val noneLabel = stringResource(UiComponentsR.string.event_ready_kit_clear_none)
    val friendsValue = if (selectedFriendCount > 0) {
        pluralStringResource(
            UiComponentsR.plurals.event_ready_kit_friends_selected,
            selectedFriendCount,
            LocaleFormatters.formatInteger(selectedFriendCount),
        )
    } else {
        noneLabel
    }

    ThemedSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("event_reminder_ready_kit_section"),
        shape = look.cardShape,
        containerColor = cs.surfaceContainerLow,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(look.tileShape)
                    .themedAudioClickable(shape = look.tileShape, drawBorder = false, role = Role.Button, onClick = onToggleExpanded)
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = density.cardPadding,
                        ),
                        vertical = density.rowVerticalPadding,
                    )
                    .testTag("event_reminder_ready_kit_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(UiComponentsR.string.event_ready_kit_accordion_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) {
                        LinkpointIcons.Nav.ChevronUp
                    } else {
                        LinkpointIcons.Nav.ChevronDown
                    },
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("event_reminder_ready_kit_body"),
                ) {
                    ThemedHorizontalDivider()
                    ReadyKitPickerRow(
                        icon = LinkpointIcons.Avatar.Outfit,
                        label = stringResource(UiComponentsR.string.event_ready_kit_outfit_label),
                        value = outfitLabel ?: noneLabel,
                        isSelectedValue = outfitLabel != null,
                        onClick = onPickOutfit,
                        modifier = Modifier.testTag("event_reminder_ready_kit_outfit_row"),
                    )
                    ThemedHorizontalDivider()
                    ReadyKitPickerRow(
                        icon = LinkpointIcons.System.ThemeStudio,
                        label = stringResource(UiComponentsR.string.event_ready_kit_look_label),
                        value = lookPresetName ?: noneLabel,
                        isSelectedValue = lookPresetName != null,
                        onClick = onPickLookPreset,
                        modifier = Modifier.testTag("event_reminder_ready_kit_look_row"),
                    )
                    ThemedHorizontalDivider()
                    ReadyKitPickerRow(
                        icon = LinkpointIcons.Nav.FriendsGroups,
                        label = stringResource(UiComponentsR.string.event_ready_kit_friends_label),
                        value = friendsValue,
                        isSelectedValue = selectedFriendCount > 0,
                        onClick = onPickFriends,
                        modifier = Modifier.testTag("event_reminder_ready_kit_friends_row"),
                    )
                    ThemedHorizontalDivider()
                    ThemedSwitchRow(
                        title = stringResource(UiComponentsR.string.event_ready_kit_offline_slurl_toggle),
                        checked = sendOfflineSlurl,
                        onCheckedChange = onSendOfflineSlurlChange,
                        modifier = Modifier
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                            )
                            .testTag("event_reminder_ready_kit_offline_switch"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadyKitPickerRow(
    icon: ImageVector,
    label: String,
    value: String,
    isSelectedValue: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.tileShape)
            .themedAudioClickable(shape = look.tileShape, drawBorder = false, role = Role.Button, onClick = onClick)
            .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = if (isSelectedValue) cs.primary else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ReadyKitOutfitPickerDialog(
    options: List<ReadyKitOutfitOption>,
    selectedFolderId: String?,
    selectedLabel: String?,
    onSelect: (folderId: String?, label: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedDialog(
        title = stringResource(UiComponentsR.string.event_ready_kit_outfit_picker_title),
        onDismissRequest = onDismiss,
        maxWidth = 440.dp,
        scrollableBody = true,
        modifier = Modifier.testTag("event_ready_kit_outfit_picker_dialog"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            ThemedRadioRow(
                title = stringResource(UiComponentsR.string.event_ready_kit_clear_none),
                selected = selectedFolderId == null,
                onClick = { onSelect(null, null) },
                modifier = Modifier.testTag("event_ready_kit_outfit_none"),
            )
            if (options.isEmpty()) {
                if (selectedFolderId != null) {
                    ThemedRadioRow(
                        title = selectedLabel ?: selectedFolderId.take(8),
                        selected = true,
                        onClick = { onSelect(selectedFolderId, selectedLabel) },
                    )
                }
                Text(
                    text = stringResource(UiComponentsR.string.event_ready_kit_outfit_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                for (option in options) {
                    ThemedRadioRow(
                        title = option.label,
                        selected = selectedFolderId == option.folderId,
                        onClick = { onSelect(option.folderId, option.label) },
                        modifier = Modifier.testTag("event_ready_kit_outfit_option_${option.folderId}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadyKitLookPresetPickerDialog(
    presets: List<SavedLookPreset>,
    selectedPresetId: String?,
    selectedPresetName: String?,
    onSelect: (presetId: String?, name: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedDialog(
        title = stringResource(UiComponentsR.string.event_ready_kit_look_picker_title),
        onDismissRequest = onDismiss,
        maxWidth = 440.dp,
        scrollableBody = true,
        modifier = Modifier.testTag("event_ready_kit_look_picker_dialog"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            ThemedRadioRow(
                title = stringResource(UiComponentsR.string.event_ready_kit_clear_none),
                selected = selectedPresetId == null,
                onClick = { onSelect(null, null) },
                modifier = Modifier.testTag("event_ready_kit_look_none"),
            )
            if (presets.isEmpty()) {
                if (selectedPresetId != null) {
                    ThemedRadioRow(
                        title = selectedPresetName ?: selectedPresetId,
                        selected = true,
                        onClick = { onSelect(selectedPresetId, selectedPresetName) },
                    )
                }
                Text(
                    text = stringResource(UiComponentsR.string.event_ready_kit_look_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                for (preset in presets) {
                    ThemedRadioRow(
                        title = preset.name,
                        selected = selectedPresetId == preset.id,
                        onClick = { onSelect(preset.id, preset.name) },
                        modifier = Modifier.testTag("event_ready_kit_look_option_${preset.id}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadyKitFriendsPickerDialog(
    friends: List<ReadyKitFriendOption>,
    selectedFriendIds: List<String>,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var draftSelection by remember(selectedFriendIds) {
        mutableStateOf(
            selectedFriendIds
                .distinct()
                .take(EventReadyKit.MAX_INVITE_FRIENDS),
        )
    }
    ThemedDialog(
        title = stringResource(UiComponentsR.string.event_ready_kit_friends_picker_title),
        subtitle = stringResource(
            UiComponentsR.string.event_ready_kit_friends_picker_subtitle,
            LocaleFormatters.formatInteger(draftSelection.size),
            LocaleFormatters.formatInteger(EventReadyKit.MAX_INVITE_FRIENDS),
        ),
        onDismissRequest = onDismiss,
        maxWidth = 440.dp,
        scrollableBody = true,
        modifier = Modifier.testTag("event_ready_kit_friends_picker_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("event_reminder_cancel_short", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(draftSelection) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("event_ready_kit_friends_picker_done"),
            ) {
                Text(stringResource(UiComponentsR.string.event_ready_kit_picker_done))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            if (friends.isEmpty()) {
                LinkpointStateBlock(
                    kind = StateBlockKind.EMPTY,
                    surface = StateBlockSurface.INLINE,
                    icon = LinkpointIcons.Nav.FriendsGroups,
                    title = stringResource(UiComponentsR.string.event_ready_kit_friends_empty_title),
                    message = stringResource(UiComponentsR.string.event_ready_kit_friends_empty),
                    scrollable = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("event_ready_kit_friends_empty"),
                )
            } else {
                for (friend in friends) {
                    val isChecked = friend.agentId in draftSelection
                    val canToggle = isChecked || draftSelection.size < EventReadyKit.MAX_INVITE_FRIENDS
                    ThemedCheckboxRow(
                        title = friend.displayName,
                        checked = isChecked,
                        enabled = canToggle,
                        onCheckedChange = { checked ->
                            draftSelection = if (checked) {
                                (draftSelection + friend.agentId)
                                    .distinct()
                                    .take(EventReadyKit.MAX_INVITE_FRIENDS)
                            } else {
                                draftSelection.filterNot { it == friend.agentId }
                            }
                        },
                        modifier = Modifier.testTag("event_ready_kit_friend_option_${friend.agentId}"),
                    )
                }
            }
        }
    }
}
