package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.ExtractedSltTime
import app.linkpoint.core.tools.Ics
import app.linkpoint.core.tools.IcsEvent
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Formats an inline local-time conversion chip label (e.g., `"19:00 SLT → 4:00 AM (tomorrow)"`),
 * using [LocaleFormatters.directionalArrow] for RTL BiDi safety.
 */
fun formatInlineSltConversionLabel(
    extracted: ExtractedSltTime,
    locale: Locale = Locale.getDefault(),
    tomorrowLabel: String = "tomorrow",
    yesterdayLabel: String = "yesterday",
): String {
    val localTimeText = LocaleFormatters.formatLocalizedShortTime(
        timestampMs = extracted.resolvedInstant.toEpochMilli(),
        zoneId = extracted.localDateTime.zone,
        locale = locale,
    )
    val daySuffix = when (extracted.dayOffsetFromReference) {
        0L -> ""

        1L -> " ($tomorrowLabel)"

        -1L -> " ($yesterdayLabel)"

        else -> {
            val formattedDate = LocaleFormatters.formatLocalizedDate(
                date = extracted.localDateTime.toLocalDate(),
                pattern = "MMM d",
                locale = locale,
            )
            " ($formattedDate)"
        }
    }
    val arrow = LocaleFormatters.directionalArrow(locale)
    return "${extracted.matchedText} $arrow $localTimeText$daySuffix"
}

/**
 * Renders inline local-time conversion chips for timezone-tagged SLT expressions extracted from
 * chat messages or group notices. Tapping a chip triggers a one-tap `.ics` calendar export.
 */
@Composable
fun InlineSltTimeConversionChips(
    conversions: List<ExtractedSltTime>,
    eventSummary: String,
    eventDescription: String?,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    exportScope: CoroutineScope? = null,
    onExportTime: ((ExtractedSltTime) -> Unit)? = null,
) {
    if (conversions.isEmpty()) return
    val ctx = LocalContext.current
    val fallbackScope = rememberCoroutineScope()
    val scope = exportScope ?: fallbackScope
    val locale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val tomorrowLabel = stringResource(FeatureSocialR.string.inline_slt_time_tomorrow)
    val yesterdayLabel = stringResource(FeatureSocialR.string.inline_slt_time_yesterday)
    val look = LocalLinkpointLook.current

    ThemedFlowActionRow(
        modifier = modifier,
        horizontalSpacing = look.densityTokens.compactSpacing,
        verticalSpacing = look.densityTokens.compactSpacing,
    ) {
        conversions.forEachIndexed { index, extracted ->
            val label = remember(extracted, locale, tomorrowLabel, yesterdayLabel) {
                formatInlineSltConversionLabel(
                    extracted = extracted,
                    locale = locale,
                    tomorrowLabel = tomorrowLabel,
                    yesterdayLabel = yesterdayLabel,
                )
            }
            val localShort = remember(extracted, locale) {
                LocaleFormatters.formatLocalizedDateTime(
                    timestampMs = extracted.resolvedInstant.toEpochMilli(),
                    zoneId = extracted.localDateTime.zone,
                    locale = locale,
                )
            }
            val chipCd = stringResource(
                FeatureSocialR.string.inline_slt_time_chip_cd,
                extracted.matchedText,
                localShort,
            )
            ThemedChip(
                selected = false,
                onClick = {
                    if (onExportTime != null) {
                        onExportTime(extracted)
                    } else {
                        val icsLabels = EventCalendarIntents.icsLabels(ctx)
                        val startInstant = extracted.resolvedInstant
                        val event = IcsEvent(
                            uid = "slt-${startInstant.epochSecond}-$index@linkpoint",
                            summary = eventSummary.ifBlank { icsLabels.defaultSummary },
                            start = startInstant,
                            end = startInstant.plus(60L, ChronoUnit.MINUTES),
                            description = eventDescription?.takeIf { it.isNotBlank() },
                            stamp = Instant.now(),
                            reminders = listOf(15),
                        )
                        val icsContent = Ics.build(event, labels = icsLabels)
                        val fileName = Ics.fileName(event.summary)
                        val _ = scope.launch {
                            val _ = shareCalendarIcs(ctx, fileName, icsContent)
                        }
                    }
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.World.Calendar,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = {
                    Text(
                        text = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = chipCd }
                    .testTag("${testTagPrefix}_slt_time_chip_$index"),
            )
        }
    }
}
