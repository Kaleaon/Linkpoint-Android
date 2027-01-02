package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.tools.AvailabilityConfidence
import app.linkpoint.core.tools.AvailabilityDayFilter
import app.linkpoint.core.tools.AvailabilityHourSlot
import app.linkpoint.core.tools.AvailabilityOverlapSummary
import app.linkpoint.core.tools.AvailabilityOverlapWindow
import app.linkpoint.core.tools.FriendAvailabilityHeatmap
import app.linkpoint.core.tools.FriendPresenceProfile
import app.linkpoint.core.tools.SecondLifeTime
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.EventReadyKit
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.ReminderLeadTime
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/** Target group of friends for the Plan Meetup availability sheet. */
data class MeetupPlannerTarget(
    val title: String,
    val friends: List<Friend>,
)

/**
 * Builds a [ScheduledEventReminder] with an optional [EventReadyKit] for a planned meetup window.
 */
fun buildMeetupScheduledReminder(
    title: String,
    window: AvailabilityOverlapWindow,
    venueInput: String,
    gridScope: String,
    outfitFolderId: String?,
    outfitLabel: String?,
    lookPresetId: String?,
    lookPresetName: String?,
    inviteFriendIds: List<UUID>,
    inviteAfterArrival: Boolean,
    nowMs: Long = System.currentTimeMillis(),
): ScheduledEventReminder {
    val trimmedVenue = venueInput.trim()
    val parsedSlurl = trimmedVenue.takeIf { it.isNotEmpty() }?.let(SlurlParser::parse)
    val regionName = parsedSlurl?.region?.trim().takeIf { !it.isNullOrBlank() } ?: trimmedVenue
    val x = parsedSlurl?.x ?: 128
    val y = parsedSlurl?.y ?: 128
    val z = parsedSlurl?.z ?: 25
    val slurl = when {
        trimmedVenue.startsWith("secondlife://", ignoreCase = true) ||
            trimmedVenue.startsWith("http://", ignoreCase = true) ||
            trimmedVenue.startsWith("https://", ignoreCase = true) ||
            trimmedVenue.startsWith("hop://", ignoreCase = true) -> trimmedVenue

        regionName.isNotBlank() -> "secondlife://${regionName.replace(" ", "%20")}/$x/$y/$z"

        else -> ""
    }
    val inviteText = FriendAvailabilityHeatmap.formatMeetupInviteMessage(
        title = title,
        startInstant = window.startUtcInstant,
        endInstant = window.endUtcInstant,
        venueLabel = regionName,
        slurl = slurl,
    )
    val readyKit = EventReadyKit(
        outfitFolderId = outfitFolderId,
        outfitLabel = outfitLabel,
        lookPresetId = lookPresetId,
        lookPresetName = lookPresetName,
        inviteFriendIds = if (inviteAfterArrival) {
            inviteFriendIds.map { it.toString() }.distinct().take(EventReadyKit.MAX_INVITE_FRIENDS)
        } else {
            emptyList()
        },
        sendOfflineSlurl = false,
    ).sanitized()
    val draft = CalendarEventDraft(
        id = "meetup_${UUID.randomUUID()}",
        title = title.trim().ifEmpty { "Meetup" },
        description = inviteText,
        startTimeUtcMs = window.startUtcInstant.toEpochMilli(),
        endTimeUtcMs = window.endUtcInstant.toEpochMilli(),
        regionName = regionName,
        localX = x,
        localY = y,
        localZ = z,
        slurl = slurl,
        webSlurl = "",
        rawLocation = regionName,
        gridScope = gridScope,
    )
    return ScheduledEventReminder.fromDraft(
        draft = draft,
        leadTime = ReminderLeadTime.MINUTES_15,
        nowMs = nowMs,
        readyKit = readyKit,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanMeetupSheet(
    host: ViewerHost,
    target: MeetupPlannerTarget,
    mutedIds: Set<UUID>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    nowInstant: Instant = remember { Instant.now() },
    localZone: ZoneId = remember { ZoneId.systemDefault() },
    profilesOverride: Map<UUID, FriendPresenceProfile>? = null,
    historyEnabledOverride: Boolean? = null,
    onScheduleReminderOverride: ((ScheduledEventReminder) -> Unit)? = null,
    onSendInviteOverride: ((String, List<Friend>) -> Unit)? = null,
) {
    val context = LocalContext.current
    val activeGridScope by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val currentRegion by host.session.region.collectAsStateWithLifecycle()
    val historyEnabledState by host.friendPresenceHistoryEnabled.collectAsStateWithLifecycle()
    val historyRevision by host.friendAvailabilityRevision.collectAsStateWithLifecycle()
    val readyKitSources = rememberReadyKitPickerSources(host)

    val historyEnabled = historyEnabledOverride ?: historyEnabledState
    val profiles = remember(profilesOverride, activeGridScope, historyEnabled, historyRevision) {
        profilesOverride ?: if (historyEnabled) {
            host.loadFriendAvailabilityForGrid(activeGridScope)
        } else {
            emptyMap()
        }
    }

    val eligibleFriends = remember(target.friends, mutedIds) {
        target.friends.filter { it.id !in mutedIds }
    }

    var dayFilter by remember { mutableStateOf(AvailabilityDayFilter.ALL_DAYS) }
    val summary = remember(eligibleFriends, profiles, mutedIds, dayFilter, nowInstant, localZone) {
        FriendAvailabilityHeatmap.computeOverlap(
            friendIds = eligibleFriends.map { it.id },
            profilesByFriendId = profiles,
            mutedIds = mutedIds,
            dayFilter = dayFilter,
            nowInstant = nowInstant,
            localZone = localZone,
        )
    }

    var selectedWindowIndex by remember(dayFilter, summary.topWindows) { mutableIntStateOf(0) }
    var manualSelectedHour by remember(dayFilter) { mutableStateOf<Int?>(null) }

    val selectedWindow = remember(summary, selectedWindowIndex, manualSelectedHour, dayFilter, nowInstant, localZone) {
        val manual = manualSelectedHour
        if (manual != null) {
            FriendAvailabilityHeatmap.buildWindowForLocalHour(
                localStartHour = manual,
                dayFilter = dayFilter,
                summary = summary,
                nowInstant = nowInstant,
                localZone = localZone,
            )
        } else {
            summary.topWindows.getOrNull(selectedWindowIndex)
                ?: FriendAvailabilityHeatmap.buildWindowForLocalHour(
                    localStartHour = summary.peakLocalHour,
                    dayFilter = dayFilter,
                    summary = summary,
                    nowInstant = nowInstant,
                    localZone = localZone,
                )
        }
    }

    var meetupTitle by remember(target.title) { mutableStateOf(target.title) }
    var venueInput by remember(currentRegion?.name) {
        mutableStateOf(currentRegion?.name?.trim().orEmpty())
    }
    var selectedOutfitId by remember { mutableStateOf<String?>(null) }
    var selectedOutfitLabel by remember { mutableStateOf<String?>(null) }
    var selectedLookPresetId by remember { mutableStateOf<String?>(null) }
    var selectedLookPresetName by remember { mutableStateOf<String?>(null) }
    var inviteAfterArrival by remember { mutableStateOf(true) }
    var activePicker by remember { mutableStateOf<MeetupKitPicker?>(null) }
    var feedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }

    val sheetTitle = stringResource(FeatureSocialR.string.social_meetup_plan_title)
    val friendsSubtitle = pluralStringResource(
        FeatureSocialR.plurals.social_meetup_friends_subtitle,
        eligibleFriends.size,
        target.title,
        eligibleFriends.size,
    )
    val inviteSentMsg = stringResource(FeatureSocialR.string.social_meetup_invite_sent_feedback)
    val inviteCopiedMsg = stringResource(FeatureSocialR.string.social_meetup_invite_copied_feedback)
    val scheduledMsg = stringResource(FeatureSocialR.string.social_meetup_scheduled_feedback)

    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = sheetTitle,
        subtitle = friendsSubtitle,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        titleTestTag = "plan_meetup_sheet_title",
        subtitleTestTag = "plan_meetup_sheet_subtitle",
        closeTestTag = "plan_meetup_sheet_close",
        leadingHeaderContent = {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                    .background(LocalLinkpoint.current.ok),
            )
        },
        modifier = modifier.testTag("plan_meetup_sheet"),
        footer = {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.listSpacing),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val trimmedVenue = venueInput.trim()
                        val parsedSlurl = trimmedVenue.takeIf { it.isNotEmpty() }?.let(SlurlParser::parse)
                        val regionName = parsedSlurl?.region?.trim().takeIf { !it.isNullOrBlank() } ?: trimmedVenue
                        val slurl = when {
                            trimmedVenue.startsWith("secondlife://", ignoreCase = true) ||
                                trimmedVenue.startsWith("http://", ignoreCase = true) ||
                                trimmedVenue.startsWith("https://", ignoreCase = true) ||
                                trimmedVenue.startsWith("hop://", ignoreCase = true) -> trimmedVenue

                            regionName.isNotBlank() -> {
                                val x = parsedSlurl?.x ?: 128
                                val y = parsedSlurl?.y ?: 128
                                val z = parsedSlurl?.z ?: 25
                                "secondlife://${regionName.replace(" ", "%20")}/$x/$y/$z"
                            }

                            else -> ""
                        }
                        val inviteMessage = FriendAvailabilityHeatmap.formatMeetupInviteMessage(
                            title = meetupTitle,
                            startInstant = selectedWindow.startUtcInstant,
                            endInstant = selectedWindow.endUtcInstant,
                            venueLabel = regionName,
                            slurl = slurl,
                        )
                        if (onSendInviteOverride != null) {
                            onSendInviteOverride(inviteMessage, eligibleFriends)
                            feedback = AsyncActionFeedback.Success(inviteSentMsg)
                        } else if (isConnected && eligibleFriends.isNotEmpty()) {
                            for (friend in eligibleFriends) {
                                host.session.sendInstantMessage(
                                    toId = friend.id,
                                    text = inviteMessage,
                                    peerName = friend.name,
                                )
                            }
                            copyMeetupInviteToClipboard(context, inviteMessage)
                            feedback = AsyncActionFeedback.Success(inviteSentMsg)
                        } else {
                            copyMeetupInviteToClipboard(context, inviteMessage)
                            feedback = AsyncActionFeedback.Success(inviteCopiedMsg)
                        }
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("plan_meetup_send_invite_btn"),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_meetup_send_slt_invite),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = {
                        val reminder = buildMeetupScheduledReminder(
                            title = meetupTitle,
                            window = selectedWindow,
                            venueInput = venueInput,
                            gridScope = activeGridScope,
                            outfitFolderId = selectedOutfitId,
                            outfitLabel = selectedOutfitLabel,
                            lookPresetId = selectedLookPresetId,
                            lookPresetName = selectedLookPresetName,
                            inviteFriendIds = eligibleFriends.map { it.id },
                            inviteAfterArrival = inviteAfterArrival,
                            nowMs = nowInstant.toEpochMilli(),
                        )
                        if (onScheduleReminderOverride != null) {
                            onScheduleReminderOverride(reminder)
                        } else {
                            val _ = EventReminderScheduler.scheduleReminder(
                                context = context,
                                reminder = reminder,
                                nowMs = nowInstant.toEpochMilli(),
                            )
                        }
                        feedback = AsyncActionFeedback.Success(scheduledMsg)
                    },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("plan_meetup_schedule_btn"),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_meetup_schedule_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            LinkpointInlineStatusBanner(
                feedback = feedback,
                onDismiss = { feedback = AsyncActionFeedback.Idle },
                testTag = "plan_meetup_feedback_banner",
            )

            // Segmented day filter chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("plan_meetup_day_filters"),
            ) {
                ThemedChip(
                    label = stringResource(FeatureSocialR.string.social_meetup_filter_all_days),
                    checked = dayFilter == AvailabilityDayFilter.ALL_DAYS,
                    onClick = {
                        dayFilter = AvailabilityDayFilter.ALL_DAYS
                        manualSelectedHour = null
                    },
                    modifier = Modifier.testTag("plan_meetup_filter_all"),
                )
                ThemedChip(
                    label = stringResource(FeatureSocialR.string.social_meetup_filter_weekdays),
                    checked = dayFilter == AvailabilityDayFilter.WEEKDAYS,
                    onClick = {
                        dayFilter = AvailabilityDayFilter.WEEKDAYS
                        manualSelectedHour = null
                    },
                    modifier = Modifier.testTag("plan_meetup_filter_weekdays"),
                )
                ThemedChip(
                    label = stringResource(FeatureSocialR.string.social_meetup_filter_weekends),
                    checked = dayFilter == AvailabilityDayFilter.WEEKENDS,
                    onClick = {
                        dayFilter = AvailabilityDayFilter.WEEKENDS
                        manualSelectedHour = null
                    },
                    modifier = Modifier.testTag("plan_meetup_filter_weekends"),
                )
            }

            // Availability overlap heatmap card
            AvailabilityHeatmapCard(
                summary = summary,
                selectedStartHour = selectedWindow.localStartHour,
                historyEnabled = historyEnabled,
                onSelectHour = { hour -> manualSelectedHour = hour },
            )

            // Best overlap windows section
            BestOverlapWindowsSection(
                summary = summary,
                selectedWindow = selectedWindow,
                selectedWindowIndex = if (manualSelectedHour == null) selectedWindowIndex else -1,
                localZone = localZone,
                onSelectWindow = { idx ->
                    manualSelectedHour = null
                    selectedWindowIndex = idx
                },
            )

            // Event Ready Kit card
            MeetupEventReadyKitCard(
                meetupTitle = meetupTitle,
                onMeetupTitleChange = { meetupTitle = it },
                venueInput = venueInput,
                onVenueInputChange = { venueInput = it },
                outfitLabel = selectedOutfitLabel,
                lookPresetName = selectedLookPresetName,
                inviteAfterArrival = inviteAfterArrival,
                onInviteAfterArrivalChange = { inviteAfterArrival = it },
                onPickOutfit = { activePicker = MeetupKitPicker.OUTFIT },
                onPickLookPreset = { activePicker = MeetupKitPicker.LOOK_PRESET },
            )
        }
    }

    when (activePicker) {
        MeetupKitPicker.OUTFIT -> {
            MeetupOutfitPickerDialog(
                outfits = readyKitSources.outfits,
                selectedFolderId = selectedOutfitId,
                onSelect = { folderId, label ->
                    selectedOutfitId = folderId
                    selectedOutfitLabel = label
                    activePicker = null
                },
                onDismiss = { activePicker = null },
            )
        }

        MeetupKitPicker.LOOK_PRESET -> {
            MeetupLookPresetPickerDialog(
                presets = readyKitSources.lookPresets,
                selectedPresetId = selectedLookPresetId,
                onSelect = { presetId, name ->
                    selectedLookPresetId = presetId
                    selectedLookPresetName = name
                    activePicker = null
                },
                onDismiss = { activePicker = null },
            )
        }

        null -> Unit
    }
}

private enum class MeetupKitPicker {
    OUTFIT,
    LOOK_PRESET,
}

@Composable
private fun AvailabilityHeatmapCard(
    summary: AvailabilityOverlapSummary,
    selectedStartHour: Int,
    historyEnabled: Boolean,
    onSelectHour: (Int) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("plan_meetup_heatmap_card"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.social_meetup_availability_overlap),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_meetup_legend_low),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    val swatchColors = listOf(
                        cs.surfaceContainerHighest,
                        cs.themedSurfaceTint(cs.primaryContainer, alpha = 0.30f),
                        cs.themedSurfaceTint(cs.primaryContainer, alpha = 0.60f),
                        cs.primaryContainer,
                    )
                    for (swatchColor in swatchColors) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(look.badgeShape)
                                .background(swatchColor),
                        )
                    }
                    Text(
                        text = stringResource(FeatureSocialR.string.social_meetup_legend_peak),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            if (!historyEnabled) {
                Text(
                    text = stringResource(FeatureSocialR.string.social_meetup_tracking_disabled_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("plan_meetup_empty_history_notice"),
                )
            } else if (!summary.hasAnyHistory) {
                Text(
                    text = stringResource(FeatureSocialR.string.social_meetup_empty_history_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("plan_meetup_empty_history_notice"),
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (summary.lowConfidenceFriendsCount > 0) {
                        Text(
                            text = pluralStringResource(
                                FeatureSocialR.plurals.social_meetup_low_confidence_samples,
                                summary.totalSamples,
                                summary.totalSamples,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .padding(end = density.listSpacing)
                                .testTag("plan_meetup_low_confidence_badge"),
                        )
                    }
                    ThemedSurface(
                        containerColor = cs.themedSurfaceTint(cs.primaryContainer, alpha = 0.16f),
                        contentColor = cs.primary,
                        border = look.borderStroke(color = cs.themedBorderTint(cs.primaryContainer, alpha = 0.60f)),
                        modifier = Modifier.testTag("plan_meetup_callout_badge"),
                    ) {
                        val badgeCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.microSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(look.hudStatusIndicatorShape)
                                    .background(badgeCs.primary),
                            )
                            Text(
                                text = stringResource(
                                    FeatureSocialR.string.social_meetup_usually_online_badge,
                                    summary.peakOnlineCount,
                                    summary.totalFriends,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeCs.primary,
                            )
                        }
                    }
                }
            }

            // 24-hour interactive bar chart
            val secondSelectedHour = (selectedStartHour + 1) % FriendAvailabilityHeatmap.HOURS_PER_DAY
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp, max = 84.dp)
                    .testTag("plan_meetup_heatmap_bars"),
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                verticalAlignment = Alignment.Bottom,
            ) {
                for (slot in summary.hours) {
                    val isSelectedBar = slot.localHour == selectedStartHour || slot.localHour == secondSelectedHour
                    HeatmapHourBar(
                        slot = slot,
                        isSelected = isSelectedBar,
                        locale = activeLocale,
                        onClick = { onSelectHour(slot.localHour) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            ThemedHorizontalDivider()

            // Dual tabular time labels (Local time + SLT)
            val leftHour = (selectedStartHour - 2).mod(FriendAvailabilityHeatmap.HOURS_PER_DAY)
            val centerHour = selectedStartHour.mod(FriendAvailabilityHeatmap.HOURS_PER_DAY)
            val rightHour = (selectedStartHour + 2).mod(FriendAvailabilityHeatmap.HOURS_PER_DAY)
            val leftSlot = summary.hours[leftHour]
            val centerSlot = summary.hours[centerHour]
            val rightSlot = summary.hours[rightHour]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("plan_meetup_dual_time_axis"),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                DualTimeAxisLabel(
                    localLabel = FriendAvailabilityHeatmap.formatShortHour(leftSlot.localHour, activeLocale),
                    sltLabel = stringResource(
                        FeatureSocialR.string.social_meetup_slt_hour_suffix,
                        FriendAvailabilityHeatmap.formatShortHour(leftSlot.sltHour, Locale.US),
                    ),
                    highlighted = false,
                    alignment = TextAlign.Start,
                )
                DualTimeAxisLabel(
                    localLabel = FriendAvailabilityHeatmap.formatShortHour(centerSlot.localHour, activeLocale),
                    sltLabel = stringResource(
                        FeatureSocialR.string.social_meetup_slt_hour_suffix,
                        FriendAvailabilityHeatmap.formatShortHour(centerSlot.sltHour, Locale.US),
                    ),
                    highlighted = true,
                    alignment = TextAlign.Center,
                )
                DualTimeAxisLabel(
                    localLabel = FriendAvailabilityHeatmap.formatShortHour(rightSlot.localHour, activeLocale),
                    sltLabel = stringResource(
                        FeatureSocialR.string.social_meetup_slt_hour_suffix,
                        FriendAvailabilityHeatmap.formatShortHour(rightSlot.sltHour, Locale.US),
                    ),
                    highlighted = false,
                    alignment = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun HeatmapHourBar(
    slot: AvailabilityHourSlot,
    isSelected: Boolean,
    locale: Locale,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val heightFraction = (0.14f + slot.intensity * 0.86f).coerceIn(0.14f, 1f)
    val barColor = when {
        slot.intensity <= 0.01f -> cs.surfaceContainerHighest
        slot.intensity < 0.35f -> cs.themedSurfaceTint(cs.primaryContainer, alpha = 0.30f)
        slot.intensity < 0.70f -> cs.themedSurfaceTint(cs.primaryContainer, alpha = 0.65f)
        else -> cs.primaryContainer
    }
    val localLabel = FriendAvailabilityHeatmap.formatShortHour(slot.localHour, locale)
    val sltLabel = FriendAvailabilityHeatmap.formatShortHour(slot.sltHour, Locale.US)
    val barCd = pluralStringResource(
        FeatureSocialR.plurals.social_meetup_hour_bar_cd,
        slot.totalFriends,
        localLabel,
        sltLabel,
        slot.roundedOnlineCount,
        slot.totalFriends,
    )
    ThemedSurface(
        onClick = onClick,
        selected = isSelected,
        containerColor = if (isSelected) cs.themedSurfaceTint(cs.primaryContainer, alpha = 0.22f) else cs.surface.copy(alpha = 0f),
        border = if (isSelected) look.borderStroke(color = cs.primary) else null,
        shape = look.badgeShape,
        modifier = modifier
            .fillMaxHeight()
            .semantics {
                contentDescription = barCd
                selected = isSelected
            }
            .testTag("plan_meetup_hour_bar_${slot.localHour}"),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxHeight(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(maxHeight * heightFraction)
                    .clip(look.badgeShape)
                    .background(barColor),
            )
        }
    }
}

@Composable
private fun DualTimeAxisLabel(
    localLabel: String,
    sltLabel: String,
    highlighted: Boolean,
    alignment: TextAlign,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = when (alignment) {
            TextAlign.Start -> Alignment.Start
            TextAlign.End -> Alignment.End
            else -> Alignment.CenterHorizontally
        },
    ) {
        Text(
            text = localLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            color = if (highlighted) cs.primary else cs.onSurface,
        )
        Text(
            text = sltLabel,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

@Composable
private fun BestOverlapWindowsSection(
    summary: AvailabilityOverlapSummary,
    selectedWindow: AvailabilityOverlapWindow,
    selectedWindowIndex: Int,
    localZone: ZoneId,
    onSelectWindow: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("plan_meetup_windows_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Text(
            text = stringResource(FeatureSocialR.string.social_meetup_best_windows_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
        )
        val displayWindows = if (summary.topWindows.isNotEmpty()) {
            summary.topWindows
        } else {
            listOf(selectedWindow)
        }
        displayWindows.forEachIndexed { index, window ->
            val isSelected = if (summary.topWindows.isNotEmpty()) {
                selectedWindowIndex == index
            } else {
                true
            }
            OverlapWindowCard(
                window = window,
                isSelected = isSelected,
                localZone = localZone,
                locale = activeLocale,
                onClick = { onSelectWindow(index) },
                modifier = Modifier.testTag("plan_meetup_window_card_$index"),
            )
        }
    }
}

@Composable
private fun OverlapWindowCard(
    window: AvailabilityOverlapWindow,
    isSelected: Boolean,
    localZone: ZoneId,
    locale: Locale,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val dayShort = window.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
    val localStart = FriendAvailabilityHeatmap.formatClockTime(window.startUtcInstant, localZone, locale)
    val localEnd = FriendAvailabilityHeatmap.formatClockTime(window.endUtcInstant, localZone, locale)
    val sltStart = FriendAvailabilityHeatmap.formatClockTime(window.startUtcInstant, SecondLifeTime.ZONE, Locale.US)
    val sltEnd = FriendAvailabilityHeatmap.formatClockTime(window.endUtcInstant, SecondLifeTime.ZONE, Locale.US)
    val confidenceLabel = when (window.confidence) {
        AvailabilityConfidence.HIGH -> stringResource(FeatureSocialR.string.social_meetup_confidence_high)

        AvailabilityConfidence.MEDIUM -> stringResource(FeatureSocialR.string.social_meetup_confidence_medium)

        AvailabilityConfidence.LOW -> pluralStringResource(
            FeatureSocialR.plurals.social_meetup_confidence_low_samples,
            window.observedSamples,
            window.observedSamples,
        )
    }

    ThemedCard(
        onClick = onClick,
        border = if (isSelected) LocalLinkpointLook.current.borderStroke(color = cs.primaryContainer) else null,
        modifier = modifier
            .fillMaxWidth()
            .semantics { selected = isSelected },
    ) {
        val cardCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Text(
                    text = "$dayShort $localStart – $localEnd",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = cardCs.onSurface,
                )
                Text(
                    text = stringResource(
                        FeatureSocialR.string.social_meetup_window_subtitle,
                        sltStart,
                        sltEnd,
                        window.expectedOnlineCount,
                        window.totalFriends,
                        confidenceLabel,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = cardCs.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(density.listSpacing))
            Icon(
                imageVector = if (isSelected) {
                    LinkpointIcons.Status.CheckCircle
                } else {
                    LinkpointIcons.Status.RadioUnchecked
                },
                contentDescription = null,
                tint = if (isSelected) cardCs.primaryContainer else cardCs.outline,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun MeetupEventReadyKitCard(
    meetupTitle: String,
    onMeetupTitleChange: (String) -> Unit,
    venueInput: String,
    onVenueInputChange: (String) -> Unit,
    outfitLabel: String?,
    lookPresetName: String?,
    inviteAfterArrival: Boolean,
    onInviteAfterArrivalChange: (Boolean) -> Unit,
    onPickOutfit: () -> Unit,
    onPickLookPreset: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val noneLabel = stringResource(FeatureSocialR.string.social_meetup_kit_none)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("plan_meetup_ready_kit_card"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSocialR.string.social_meetup_ready_kit_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            ThemedTextField(
                value = meetupTitle,
                onValueChange = onMeetupTitleChange,
                label = { Text(stringResource(FeatureSocialR.string.social_meetup_title_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("plan_meetup_title_input"),
            )
            ThemedTextField(
                value = venueInput,
                onValueChange = onVenueInputChange,
                label = { Text(stringResource(FeatureSocialR.string.social_meetup_venue_label)) },
                placeholder = { Text(stringResource(FeatureSocialR.string.social_meetup_venue_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.World.LocationPlace,
                        contentDescription = null,
                        tint = cs.primary,
                    )
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("plan_meetup_venue_input"),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(role = Role.Button, onClick = onPickOutfit)
                    .padding(vertical = density.microSpacing)
                    .testTag("plan_meetup_outfit_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.Outfit,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(
                        FeatureSocialR.string.social_meetup_outfit_value,
                        outfitLabel ?: noneLabel,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(role = Role.Button, onClick = onPickLookPreset)
                    .padding(vertical = density.microSpacing)
                    .testTag("plan_meetup_look_preset_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.Camera,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(
                        FeatureSocialR.string.social_meetup_look_preset_value,
                        lookPresetName ?: noneLabel,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_meetup_invite_after_arrival),
                checked = inviteAfterArrival,
                onCheckedChange = onInviteAfterArrivalChange,
                modifier = Modifier.testTag("plan_meetup_invite_after_arrival_switch"),
            )
        }
    }
}

@Composable
private fun MeetupOutfitPickerDialog(
    outfits: List<ReadyKitOutfitOption>,
    selectedFolderId: String?,
    onSelect: (folderId: String?, label: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val noneLabel = stringResource(FeatureSocialR.string.social_meetup_kit_none)
    ThemedDialog(
        title = stringResource(FeatureSocialR.string.social_meetup_pick_outfit_title),
        onDismissRequest = onDismiss,
        scrollableBody = true,
        modifier = Modifier.testTag("plan_meetup_outfit_picker_dialog"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedRadioRow(
                title = noneLabel,
                selected = selectedFolderId == null,
                onClick = { onSelect(null, null) },
            )
            for (option in outfits) {
                ThemedRadioRow(
                    title = option.label,
                    selected = selectedFolderId == option.folderId,
                    onClick = { onSelect(option.folderId, option.label) },
                )
            }
        }
    }
}

@Composable
private fun MeetupLookPresetPickerDialog(
    presets: List<SavedLookPreset>,
    selectedPresetId: String?,
    onSelect: (presetId: String?, name: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val noneLabel = stringResource(FeatureSocialR.string.social_meetup_kit_none)
    ThemedDialog(
        title = stringResource(FeatureSocialR.string.social_meetup_pick_look_preset_title),
        onDismissRequest = onDismiss,
        scrollableBody = true,
        modifier = Modifier.testTag("plan_meetup_look_preset_picker_dialog"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedRadioRow(
                title = noneLabel,
                selected = selectedPresetId == null,
                onClick = { onSelect(null, null) },
            )
            for (preset in presets) {
                ThemedRadioRow(
                    title = preset.name,
                    selected = selectedPresetId == preset.id,
                    onClick = { onSelect(preset.id, preset.name) },
                )
            }
        }
    }
}

private fun copyMeetupInviteToClipboard(
    context: Context,
    inviteText: String,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Meetup SLT invite", inviteText))
}
