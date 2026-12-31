package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.RezDayDate
import app.linkpoint.viewer.calendar.RezDayReminderSupport
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

data class ProfileGroupDisplayItem(
    val groupId: UUID,
    val groupName: String,
    val isShared: Boolean,
)

/**
 * Builds profile group display items. For non-self profiles, intersects [residentGroups] with the
 * signed-in user's [sessionGroups] by group UUID, pinning mutual groups first while preserving
 * relative order within each partition.
 */
fun buildProfileGroupItems(
    isOwnProfile: Boolean,
    sessionGroups: List<GroupInfo>,
    residentGroups: List<AvatarGroupEntry>,
): List<ProfileGroupDisplayItem> {
    if (isOwnProfile) {
        return sessionGroups
            .asSequence()
            .filter { it.listInProfile && it.name.isNotBlank() }
            .map { ProfileGroupDisplayItem(groupId = it.id, groupName = it.name, isShared = false) }
            .toList()
    }
    val myGroupIds = sessionGroups
        .asSequence()
        .map { it.id }
        .filter { it != Messages.NULL_UUID }
        .toHashSet()
    val validResidentGroups = residentGroups.filter { it.groupName.isNotBlank() }
    val (shared, other) = validResidentGroups.partition { entry ->
        entry.groupId != Messages.NULL_UUID && entry.groupId in myGroupIds
    }
    return buildList(validResidentGroups.size) {
        for (entry in shared) {
            add(ProfileGroupDisplayItem(groupId = entry.groupId, groupName = entry.groupName, isShared = true))
        }
        for (entry in other) {
            add(ProfileGroupDisplayItem(groupId = entry.groupId, groupName = entry.groupName, isShared = false))
        }
    }
}

/**
 * Pins mutual groups first for `GroupsTabContent` while preserving server order inside each bucket.
 */
fun sortAvatarGroupsWithSharedFirst(
    isOwnProfile: Boolean,
    sessionGroups: List<GroupInfo>,
    publicGroups: List<AvatarGroupEntry>,
): List<Pair<AvatarGroupEntry, Boolean>> {
    if (isOwnProfile || publicGroups.isEmpty()) {
        return publicGroups.map { it to false }
    }
    val myGroupIds = sessionGroups
        .asSequence()
        .map { it.id }
        .filter { it != Messages.NULL_UUID }
        .toHashSet()
    if (myGroupIds.isEmpty()) {
        return publicGroups.map { it to false }
    }
    val (shared, other) = publicGroups.partition { entry ->
        entry.groupId != Messages.NULL_UUID && entry.groupId in myGroupIds
    }
    return buildList(publicGroups.size) {
        for (entry in shared) add(entry to true)
        for (entry in other) add(entry to false)
    }
}

/**
 * Toggles an annual grid-scoped rez-day reminder in [EventReminderScheduler] and returns a
 * localized feedback message describing the result.
 */
fun toggleRezDayReminder(
    context: Context,
    residentId: UUID,
    residentName: String,
    rezDay: RezDayDate,
    gridScope: String,
    currentlyScheduled: Boolean,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val reminderId = RezDayReminderSupport.reminderId(residentId, gridScope)
    return if (currentlyScheduled) {
        EventReminderScheduler.cancelReminder(context, reminderId, nowMs = nowMs)
        context.getString(FeatureSocialR.string.social_profile_rez_day_reminder_canceled, residentName)
    } else {
        val title = context.getString(FeatureSocialR.string.social_profile_rez_day_reminder_title, residentName)
        val description = context.getString(FeatureSocialR.string.social_profile_rez_day_reminder_description, residentName)
        val reminder = RezDayReminderSupport.buildRezDayReminder(
            residentId = residentId,
            rezDay = rezDay,
            gridScope = gridScope,
            title = title,
            description = description,
            nowMs = nowMs,
            zoneId = zoneId,
        )
        val _ = EventReminderScheduler.scheduleReminder(context, reminder, nowMs = nowMs)
        context.getString(FeatureSocialR.string.social_profile_rez_day_reminder_scheduled, residentName)
    }
}

fun hasScheduledRezDayReminder(
    reminders: List<ScheduledEventReminder>,
    residentId: UUID,
    gridScope: String,
): Boolean {
    val targetId = RezDayReminderSupport.reminderId(residentId, gridScope)
    return reminders.any { it.id == targetId }
}

@Composable
fun formatRezDayCountdownText(
    rezDay: RezDayDate,
    today: LocalDate = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault()).toLocalDate(),
): String {
    val daysUntil = rezDay.daysUntilNextRezDay(today)
    return if (daysUntil == 0) {
        stringResource(FeatureSocialR.string.social_profile_rez_day_today)
    } else {
        pluralStringResource(FeatureSocialR.plurals.social_profile_rez_day_in_days, daysUntil, daysUntil)
    }
}

@Composable
fun formatUpcomingFriendRezDayBadge(daysUntil: Int): String = if (daysUntil <= 0) {
    stringResource(FeatureSocialR.string.social_people_friend_rez_day_today)
} else {
    pluralStringResource(FeatureSocialR.plurals.social_people_friend_rez_day_in_days, daysUntil, daysUntil)
}

/**
 * Formats a compact encounter summary chip for non-self profiles using locally tracked
 * [RecentPerson] data (encounter count, last region name, and relative last-seen time).
 */
@Composable
fun formatProfileEncounterChipText(
    person: RecentPerson,
    nowMs: Long,
): String {
    val count = person.encounterCount.coerceAtLeast(1)
    val region = person.lastRegionName?.trim()?.takeIf { it.isNotEmpty() }
    val relativeTime = formatRecentRelativeTime(person.lastSeenAtMs, nowMs)
    return if (region != null) {
        pluralStringResource(
            FeatureSocialR.plurals.social_profile_encounter_with_region_time,
            count,
            count,
            region,
            relativeTime,
        )
    } else {
        pluralStringResource(
            FeatureSocialR.plurals.social_profile_encounter_with_time,
            count,
            count,
            relativeTime,
        )
    }
}

@Composable
fun RezDayReminderControls(
    rezDay: RezDayDate,
    isReminderScheduled: Boolean,
    onToggleReminder: () -> Unit,
    countdownTestTag: String,
    toggleTestTag: String,
    today: LocalDate = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault()).toLocalDate(),
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val countdownText = formatRezDayCountdownText(rezDay = rezDay, today = today)
    val toggleLabel = stringResource(
        if (isReminderScheduled) {
            FeatureSocialR.string.social_profile_rez_day_remind_active
        } else {
            FeatureSocialR.string.social_profile_rez_day_remind_action
        },
    )
    val toggleStateDesc = stringResource(
        if (isReminderScheduled) {
            FeatureSocialR.string.social_profile_rez_day_remind_state_on
        } else {
            FeatureSocialR.string.social_profile_rez_day_remind_state_off
        },
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        Text(
            text = countdownText,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag(countdownTestTag),
        )
        ThemedButton(
            onClick = onToggleReminder,
            variant = if (isReminderScheduled) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
            contentPadding = PaddingValues(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointDensity.current.microSpacing,
            ),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics {
                    selected = isReminderScheduled
                    stateDescription = toggleStateDesc
                }
                .testTag(toggleTestTag),
        ) {
            Icon(
                imageVector = if (isReminderScheduled) {
                    LinkpointIcons.Comms.NotificationsActive
                } else {
                    LinkpointIcons.Comms.Notifications
                },
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(
                text = toggleLabel,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
