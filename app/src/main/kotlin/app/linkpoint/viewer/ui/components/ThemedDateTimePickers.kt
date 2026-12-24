package app.linkpoint.viewer.ui.components

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Computes the next half-hour boundary (`:00` or `:30`) strictly after [nowMs] in [zoneId],
 * with seconds and nanoseconds cleared to zero.
 */
internal fun nextHalfHourLocalDateTime(
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): LocalDateTime {
    val localNow = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDateTime()
    return if (localNow.minute < 30) {
        localNow.withMinute(30).withSecond(0).withNano(0)
    } else {
        localNow.plusHours(1).withMinute(0).withSecond(0).withNano(0)
    }
}

internal fun formatPickerDateLabel(
    date: LocalDate,
    locale: Locale = Locale.getDefault(),
): String = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

internal fun formatPickerTimeLabel(
    time: LocalTime,
    is24Hour: Boolean,
    locale: Locale = Locale.getDefault(),
): String = if (is24Hour) {
    LocaleFormatters.format("%02d:%02d", time.hour, time.minute, locale = locale)
} else {
    time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
}

/**
 * Reusable side-by-side native date and time selector triggers backed by Material 3
 * [DatePicker] and [TimePicker] (both hosted inside [ThemedDialog]).
 *
 * Keeps raw Material 3 picker components behind the `ui/components/` themed-control boundary
 * while enforcing >= 48dp touch targets, TalkBack labels, and [LocalLinkpointLook] tokens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedDateTimePickerRow(
    dateTime: LocalDateTime,
    onDateTimeChange: (LocalDateTime) -> Unit,
    modifier: Modifier = Modifier,
    dateLabel: String = stringResource(R.string.calendar_start_date_label),
    timeLabel: String = stringResource(R.string.calendar_start_time_label),
    dateTestTag: String = "date_picker_trigger",
    timeTestTag: String = "time_picker_trigger",
) {
    val ctx = LocalContext.current
    val config = LocalConfiguration.current
    val activeLocaleTags = config.locales.toLanguageTags()
    val activeLocale = config.locales.get(0) ?: Locale.getDefault()
    val is24Hour = remember(ctx) { DateFormat.is24HourFormat(ctx) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    val formattedDate = remember(dateTime.toLocalDate(), activeLocaleTags, activeLocale) {
        formatPickerDateLabel(dateTime.toLocalDate(), locale = activeLocale)
    }
    val formattedTime = remember(dateTime.toLocalTime(), is24Hour, activeLocaleTags, activeLocale) {
        formatPickerTimeLabel(dateTime.toLocalTime(), is24Hour, locale = activeLocale)
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
    ) {
        DateTimePickerTriggerCard(
            label = dateLabel,
            valueText = formattedDate,
            icon = LinkpointIcons.Nav.History,
            onClick = { showDatePicker = true },
            modifier = Modifier
                .weight(1f)
                .testTag(dateTestTag),
        )
        DateTimePickerTriggerCard(
            label = timeLabel,
            valueText = formattedTime,
            icon = LinkpointIcons.Status.PresenceAway,
            onClick = { showTimePicker = true },
            modifier = Modifier
                .weight(1f)
                .testTag(timeTestTag),
        )
    }

    if (showDatePicker) {
        val initialUtcMillis = remember(dateTime.toLocalDate()) {
            dateTime.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialUtcMillis,
        )
        ThemedDialog(
            title = dateLabel,
            onDismissRequest = { showDatePicker = false },
            scrollableBody = true,
            maxWidth = 384.dp,
            widthFraction = 1f,
            bodyHorizontalPadding = 0.dp,
            modifier = Modifier.testTag("${dateTestTag}_dialog"),
            dismissButton = {
                ThemedButton(
                    onClick = { showDatePicker = false },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${dateTestTag}_cancel"),
                ) {
                    Text(stringResource(R.string.event_reminder_cancel_short))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { selectedMillis ->
                            val pickedDate = Instant.ofEpochMilli(selectedMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            onDateTimeChange(LocalDateTime.of(pickedDate, dateTime.toLocalTime()))
                        }
                        showDatePicker = false
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${dateTestTag}_confirm"),
                ) {
                    Text(stringResource(R.string.calendar_picker_confirm))
                }
            },
        ) {
            DatePicker(
                state = datePickerState,
                title = null,
                colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }

    if (showTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = dateTime.hour,
            initialMinute = dateTime.minute,
            is24Hour = is24Hour,
        )
        ThemedDialog(
            title = timeLabel,
            onDismissRequest = { showTimePicker = false },
            scrollableBody = true,
            modifier = Modifier.testTag("${timeTestTag}_dialog"),
            dismissButton = {
                ThemedButton(
                    onClick = { showTimePicker = false },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${timeTestTag}_cancel"),
                ) {
                    Text(stringResource(R.string.event_reminder_cancel_short))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        onDateTimeChange(
                            LocalDateTime.of(
                                dateTime.toLocalDate(),
                                LocalTime.of(timePickerState.hour, timePickerState.minute),
                            ),
                        )
                        showTimePicker = false
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${timeTestTag}_confirm"),
                ) {
                    Text(stringResource(R.string.calendar_picker_confirm))
                }
            },
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                TimePicker(state = timePickerState)
            }
        }
    }
}

@Composable
private fun DateTimePickerTriggerCard(
    label: String,
    valueText: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val shape = look.inputShape
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = shape,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = modifier
            .defaultMinSize(minHeight = 56.dp)
            .clip(shape)
            .audioClickable(
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "$label: $valueText"
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                // guardrail-allow-literal-spacing: tight micro-gap between picker label and value
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
