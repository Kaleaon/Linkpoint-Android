package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.DirClassifiedResult
import app.linkpoint.core.model.DirEventResult
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/** Relative timing bucket derived from [DirEventResult.unixTime] in Second Life Time. */
internal enum class EventTimingBadge(
    @param:StringRes val labelRes: Int,
    val tone: StatusBadgeTone,
) {
    LIVE_NOW(R.string.commerce_grid_search_badge_live_now, StatusBadgeTone.POSITIVE),
    STARTING_SOON(R.string.commerce_grid_search_badge_starting_soon, StatusBadgeTone.PRIMARY),
    TODAY(R.string.commerce_grid_search_badge_today, StatusBadgeTone.NEUTRAL),
    TOMORROW(R.string.commerce_grid_search_badge_tomorrow, StatusBadgeTone.NEUTRAL),
}

private const val EVENT_LIVE_WINDOW_SECONDS: Long = 2L * 60L * 60L
private const val EVENT_STARTING_SOON_WINDOW_SECONDS: Long = 60L * 60L

/**
 * Derives an optional relative timing badge from [unixTime] (epoch seconds) using
 * [SECOND_LIFE_TIME_ZONE]. Returns `null` when [unixTime] is unset (`<= 0`), finished
 * more than 2 hours ago, or scheduled beyond tomorrow in SLT.
 */
internal fun resolveEventTimingBadge(
    unixTime: Long,
    clock: Clock = Clock.system(SECOND_LIFE_TIME_ZONE),
): EventTimingBadge? {
    if (unixTime <= 0L) return null
    val now = Instant.now(clock)
    val eventInstant = Instant.ofEpochSecond(unixTime)
    val diffSeconds = eventInstant.epochSecond - now.epochSecond
    return when {
        diffSeconds in -EVENT_LIVE_WINDOW_SECONDS..0L -> EventTimingBadge.LIVE_NOW

        diffSeconds in 1L..EVENT_STARTING_SOON_WINDOW_SECONDS -> EventTimingBadge.STARTING_SOON

        diffSeconds < -EVENT_LIVE_WINDOW_SECONDS -> null

        else -> {
            val todaySlt = LocalDate.now(clock.withZone(SECOND_LIFE_TIME_ZONE))
            val eventDateSlt = eventInstant.atZone(SECOND_LIFE_TIME_ZONE).toLocalDate()
            when (eventDateSlt) {
                todaySlt -> EventTimingBadge.TODAY
                todaySlt.plusDays(1L) -> EventTimingBadge.TOMORROW
                else -> null
            }
        }
    }
}

/** Resolves the localized label resource and semantic tone for a decoded event maturity label. */
internal fun resolveMaturityBadgeSpec(maturityLabel: String): Pair<Int, StatusBadgeTone> = when (maturityLabel) {
    "Adult" -> R.string.enum_maturity_rating_adult to StatusBadgeTone.ERROR
    "Moderate" -> R.string.enum_maturity_rating_moderate to StatusBadgeTone.WARNING
    else -> R.string.enum_maturity_rating_general to StatusBadgeTone.NEUTRAL
}

/** Formats an epoch-second classified timestamp in [SECOND_LIFE_TIME_ZONE], or `null` when unset. */
internal fun formatClassifiedEpochDate(
    epochSeconds: Long,
    locale: Locale = Locale.getDefault(),
): String? {
    if (epochSeconds <= 0L) return null
    val date = Instant.ofEpochSecond(epochSeconds).atZone(SECOND_LIFE_TIME_ZONE).toLocalDate()
    return LocaleFormatters.formatLocalizedDate(date, "MMM d, yyyy", locale)
}

/** Builds the subtitle text for a classifieds search result card with fee and formatted dates. */
internal fun formatClassifiedCardSubtitle(
    classified: DirClassifiedResult,
    listingFeeText: String,
    createdTemplate: (String) -> String,
    expiresTemplate: (String) -> String,
    locale: Locale = Locale.getDefault(),
): String = listOfNotNull(
    listingFeeText,
    formatClassifiedEpochDate(classified.creationDate, locale)?.let(createdTemplate),
    formatClassifiedEpochDate(classified.expirationDate, locale)?.let(expiresTemplate),
).joinToString(" · ")

/**
 * Starts a group chat session directly from a Groups search card without fetching the full
 * group profile, gated behind [runConnectedSessionAction].
 */
internal fun dispatchDirectGroupChat(
    host: ViewerHost,
    context: Context,
    groupId: UUID,
    groupName: String,
    disconnectedMessage: String,
    onStatus: (message: String, isError: Boolean) -> Unit,
): Boolean {
    val dispatched = runConnectedSessionAction(
        session = host.session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = { onStatus(it, true) },
    ) {
        host.session.startGroupSession(groupId)
    }
    if (dispatched) {
        host.groupTarget.value = groupId to groupName
        onStatus(
            context.getString(
                R.string.commerce_grid_search_group_chat_started,
                LocaleFormatters.isolateBidi(groupName),
            ),
            false,
        )
    }
    return dispatched
}

@Composable
internal fun FlowRowScope.EventResultBadges(
    event: DirEventResult,
    clock: Clock = Clock.system(SECOND_LIFE_TIME_ZONE),
) {
    val (maturityRes, maturityTone) = resolveMaturityBadgeSpec(event.maturityLabel)
    val maturityText = stringResource(maturityRes)
    ThemedStatusBadge(
        label = maturityText,
        tone = maturityTone,
        stateDescriptionText = maturityText,
        modifier = Modifier.testTag("grid_search_event_maturity_badge_${event.eventId}"),
    )
    val timingBadge = resolveEventTimingBadge(event.unixTime, clock = clock)
    if (timingBadge != null) {
        val timingText = stringResource(timingBadge.labelRes)
        ThemedStatusBadge(
            label = timingText,
            tone = timingBadge.tone,
            stateDescriptionText = timingText,
            modifier = Modifier.testTag("grid_search_event_timing_badge_${event.eventId}"),
        )
    }
}

@Composable
internal fun FlowRowScope.GroupMemberBadge(
    groupId: UUID,
    memberBadgeLabel: String,
) {
    ThemedStatusBadge(
        label = memberBadgeLabel,
        tone = StatusBadgeTone.POSITIVE,
        stateDescriptionText = memberBadgeLabel,
        modifier = Modifier.testTag("grid_search_group_member_badge_$groupId"),
    )
}

@Composable
internal fun FlowRowScope.ClassifiedResultBadges(classified: DirClassifiedResult) {
    val (maturityRes, maturityTone) = if (classified.isMature) {
        R.string.enum_maturity_rating_moderate to StatusBadgeTone.WARNING
    } else {
        R.string.enum_maturity_rating_general to StatusBadgeTone.NEUTRAL
    }
    val maturityText = stringResource(maturityRes)
    ThemedStatusBadge(
        label = maturityText,
        tone = maturityTone,
        stateDescriptionText = maturityText,
        modifier = Modifier.testTag("grid_search_classified_maturity_badge_${classified.classifiedId}"),
    )
    if (classified.isAutoRenew) {
        val autoRenewText = stringResource(R.string.commerce_grid_search_badge_auto_renew)
        ThemedStatusBadge(
            label = autoRenewText,
            tone = StatusBadgeTone.PRIMARY,
            stateDescriptionText = autoRenewText,
            modifier = Modifier.testTag("grid_search_classified_auto_renew_badge_${classified.classifiedId}"),
        )
    }
}

@Composable
internal fun GridSearchClassifiedDetailDialog(
    detail: AvatarClassifiedDetail,
    isConnected: Boolean,
    onOpenCreatorProfile: () -> Unit,
    onShowOnMap: () -> Unit,
    onTeleport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val priceTemplate = stringResource(R.string.commerce_grid_search_linden_price)
    ThemedDialog(
        title = detail.name.ifBlank { stringResource(R.string.commerce_grid_search_fallback_classified) },
        subtitle = listOfNotNull(
            detail.parcelName.takeIf { it.isNotBlank() }?.let { LocaleFormatters.isolateBidi(it, locale = activeLocale) },
            detail.simName.takeIf { it.isNotBlank() }?.let { LocaleFormatters.isolateBidi(it, locale = activeLocale) },
            LocaleFormatters.formatLinden(
                detail.priceForListing,
                template = priceTemplate,
                locale = activeLocale,
            ),
        ).joinToString(" · "),
        onDismissRequest = onDismiss,
        maxWidth = 520.dp,
        scrollableBody = false,
        modifier = Modifier.testTag("grid_search_classified_dialog"),
        dismissButton = if (detail.creatorId != Messages.NULL_UUID || detail.simName.isNotBlank()) {
            {
                if (detail.creatorId != Messages.NULL_UUID) {
                    ThemedButton(
                        onClick = onOpenCreatorProfile,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_classified_creator_profile"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_creator_profile))
                    }
                }
                if (detail.simName.isNotBlank()) {
                    ThemedButton(
                        onClick = onShowOnMap,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_classified_show_on_map"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_show_on_map))
                    }
                }
            }
        } else {
            null
        },
        confirmButton = if (detail.simName.isNotBlank()) {
            {
                ThemedButton(
                    enabled = isConnected,
                    onClick = onTeleport,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_classified_teleport"),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_teleport))
                }
            }
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = detail.description.ifBlank { stringResource(R.string.commerce_grid_search_no_description) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
