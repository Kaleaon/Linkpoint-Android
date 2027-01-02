package app.linkpoint.viewer.ui.components

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.LocalKeypadMode
import app.linkpoint.viewer.ui.SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
import app.linkpoint.viewer.ui.rememberWindowWidthDp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import androidx.compose.ui.semantics.role as semanticsRole
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
/**
 * Computes the next half-hour boundary (`:00` or `:30`) strictly after [nowMs] in [zoneId],
 * with seconds and nanoseconds cleared to zero.
 */
fun nextHalfHourLocalDateTime(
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

fun formatPickerDateLabel(
    date: LocalDate,
    locale: Locale = Locale.getDefault(),
): String = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

fun formatPickerTimeLabel(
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
    dateLabel: String = viewerStringResource("calendar_start_date_label", "Start Date"),
    timeLabel: String = viewerStringResource("calendar_start_time_label", "Start Time"),
    dateTestTag: String = "date_picker_trigger",
    timeTestTag: String = "time_picker_trigger",
) {
    val ctx = LocalContext.current
    val config = LocalConfiguration.current
    val activeLocaleTags = config.locales.toLanguageTags()
    val activeLocale = config.locales.get(0) ?: Locale.getDefault()
    val is24Hour = remember(ctx) { DateFormat.is24HourFormat(ctx) }
    val isKeypadActive = LocalKeypadMode.current.isKeypadActive
    val effectiveFontScale = currentEffectiveFontScale()
    val viewportWidth = rememberWindowWidthDp()
    val isUltraCompactViewport = viewportWidth > 0.dp && viewportWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
    val preferKeyboardInput = isKeypadActive || isUltraCompactViewport
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    val formattedDate = remember(dateTime.toLocalDate(), activeLocaleTags, activeLocale) {
        formatPickerDateLabel(dateTime.toLocalDate(), locale = activeLocale)
    }
    val formattedTime = remember(dateTime.toLocalTime(), is24Hour, activeLocaleTags, activeLocale) {
        formatPickerTimeLabel(dateTime.toLocalTime(), is24Hour, locale = activeLocale)
    }

    val densityTokens = LocalLinkpointLook.current.densityTokens
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val shouldStackTriggers = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT ||
            effectiveFontScale >= AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD
        if (shouldStackTriggers) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                DateTimePickerTriggerCard(
                    label = dateLabel,
                    valueText = formattedDate,
                    icon = LinkpointIcons.Nav.History,
                    onClick = { showDatePicker = true },
                    compactLayout = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(dateTestTag),
                )
                DateTimePickerTriggerCard(
                    label = timeLabel,
                    valueText = formattedTime,
                    icon = LinkpointIcons.Status.PresenceAway,
                    onClick = { showTimePicker = true },
                    compactLayout = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(timeTestTag),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
            ) {
                DateTimePickerTriggerCard(
                    label = dateLabel,
                    valueText = formattedDate,
                    icon = LinkpointIcons.Nav.History,
                    onClick = { showDatePicker = true },
                    compactLayout = false,
                    modifier = Modifier
                        .weight(1f)
                        .testTag(dateTestTag),
                )
                DateTimePickerTriggerCard(
                    label = timeLabel,
                    valueText = formattedTime,
                    icon = LinkpointIcons.Status.PresenceAway,
                    onClick = { showTimePicker = true },
                    compactLayout = false,
                    modifier = Modifier
                        .weight(1f)
                        .testTag(timeTestTag),
                )
            }
        }
    }

    if (showDatePicker) {
        val initialUtcMillis = remember(dateTime.toLocalDate()) {
            dateTime.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialUtcMillis,
            initialDisplayMode = if (preferKeyboardInput) DisplayMode.Input else DisplayMode.Picker,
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
                    Text(viewerStringResource("event_reminder_cancel_short", "Cancel"))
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
                    Text(stringResource(UiComponentsR.string.calendar_picker_confirm))
                }
            },
        ) {
            DatePicker(
                state = datePickerState,
                title = null,
                colors = resolveThemedDatePickerColors(),
            )
        }
    }

    if (showTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = dateTime.hour,
            initialMinute = dateTime.minute,
            is24Hour = is24Hour,
        )
        var useTimeInput by remember(preferKeyboardInput) { mutableStateOf(preferKeyboardInput) }
        val timeColors = resolveThemedTimePickerColors()
        ThemedDialog(
            title = timeLabel,
            onDismissRequest = { showTimePicker = false },
            scrollableBody = true,
            widthFraction = if (isUltraCompactViewport) 1f else 0.92f,
            bodyHorizontalPadding = if (isUltraCompactViewport) 0.dp else Dp.Unspecified,
            modifier = Modifier.testTag("${timeTestTag}_dialog"),
            headerActions = {
                val toggleContentDescription = if (useTimeInput) {
                    viewerStringResource("time_picker_switch_to_dial_cd", "Switch to clock dial")
                } else {
                    viewerStringResource("time_picker_switch_to_input_cd", "Switch to text input")
                }
                ThemedIconButton(
                    onClick = { useTimeInput = !useTimeInput },
                    modifier = Modifier.testTag("${timeTestTag}_mode_toggle"),
                ) {
                    Icon(
                        imageVector = if (useTimeInput) {
                            LinkpointIcons.Status.PresenceAway
                        } else {
                            LinkpointIcons.Comms.TypingInput
                        },
                        contentDescription = toggleContentDescription,
                    )
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showTimePicker = false },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${timeTestTag}_cancel"),
                ) {
                    Text(viewerStringResource("event_reminder_cancel_short", "Cancel"))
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
                    Text(stringResource(UiComponentsR.string.calendar_picker_confirm))
                }
            },
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (useTimeInput) {
                    TimeInput(
                        state = timePickerState,
                        colors = timeColors,
                    )
                } else {
                    TimePicker(
                        state = timePickerState,
                        colors = timeColors,
                    )
                }
            }
        }
    }
}

/**
 * Pure color tokens resolved from [ResolvedLook], [ColorScheme], [ThemedControlStateTokens],
 * High Contrast mode, and frosted/gloss modal backdrops for Material 3 [DatePickerDefaults.colors].
 */
@Immutable
data class ThemedDatePickerColorTokens(
    val containerColor: Color,
    val titleContentColor: Color,
    val headlineContentColor: Color,
    val weekdayContentColor: Color,
    val subheadContentColor: Color,
    val navigationContentColor: Color,
    val yearContentColor: Color,
    val disabledYearContentColor: Color,
    val currentYearContentColor: Color,
    val selectedYearContentColor: Color,
    val disabledSelectedYearContentColor: Color,
    val selectedYearContainerColor: Color,
    val disabledSelectedYearContainerColor: Color,
    val dayContentColor: Color,
    val disabledDayContentColor: Color,
    val selectedDayContentColor: Color,
    val disabledSelectedDayContentColor: Color,
    val selectedDayContainerColor: Color,
    val disabledSelectedDayContainerColor: Color,
    val todayContentColor: Color,
    val todayDateBorderColor: Color,
    val dayInSelectionRangeContainerColor: Color,
    val dayInSelectionRangeContentColor: Color,
    val dividerColor: Color,
)

/**
 * Pure color tokens resolved from [ResolvedLook], [ColorScheme], [ThemedControlStateTokens],
 * High Contrast mode, and frosted/gloss modal backdrops for Material 3 [TimePickerDefaults.colors].
 */
@Immutable
data class ThemedTimePickerColorTokens(
    val clockDialColor: Color,
    val selectorColor: Color,
    val containerColor: Color,
    val periodSelectorBorderColor: Color,
    val clockDialSelectedContentColor: Color,
    val clockDialUnselectedContentColor: Color,
    val periodSelectorSelectedContainerColor: Color,
    val periodSelectorUnselectedContainerColor: Color,
    val periodSelectorSelectedContentColor: Color,
    val periodSelectorUnselectedContentColor: Color,
    val timeSelectorSelectedContainerColor: Color,
    val timeSelectorUnselectedContainerColor: Color,
    val timeSelectorSelectedContentColor: Color,
    val timeSelectorUnselectedContentColor: Color,
)

/**
 * Contrast-verified foreground colors for [DateTimePickerTriggerCard] derived from the enclosing
 * [ThemedSurface] `LocalContentColor`, active [ResolvedLook], and [ThemedControlStateTokens].
 */
@Immutable
data class ThemedDateTimeTriggerColors(
    val iconTint: Color,
    val labelColor: Color,
    val valueColor: Color,
)

private fun resolveDateTimePickerModalBackdrops(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highContrast: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): Pair<Color, List<Color>> {
    val effectiveHighContrast = highContrast || look.highContrast
    val textFloor = ColorContrast.textFloor(effectiveHighContrast)
    val useFrostedBackdrop = glassEnabled &&
        !effectiveHighContrast &&
        (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED)
    val isGloss = !effectiveHighContrast && look.surfaceTreatment == SurfaceTreatment.GLOSS
    val baseModalSurface = when {
        look.chromeProfile == ChromeProfile.TERMINAL_CRT -> colorScheme.background.copy(alpha = 1f)
        useFrostedBackdrop || isGloss -> colorScheme.surfaceContainerHigh.copy(alpha = 1f)
        else -> look.panelSurface.copy(alpha = 1f)
    }
    val backdrops = buildList {
        add(baseModalSurface)
        if (isGloss) {
            add(
                ColorContrast.aeroGlossCompositedSurface(
                    base = baseModalSurface,
                    highlight = look.specularHighlight,
                ),
            )
        }
        if (useFrostedBackdrop) {
            if (look.frostedCardEnvelope.isNotEmpty()) {
                addAll(look.frostedCardEnvelope)
            } else {
                val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
                addAll(
                    ColorContrast.frostedControlCompositeEnvelope(
                        baseSurface = baseModalSurface,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        highlight = look.specularHighlight,
                        isLight = look.isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                        minTextContrast = textFloor,
                    ),
                )
            }
        }
    }.distinct()
    return baseModalSurface to backdrops
}

/**
 * Pure resolver computing every color slot for Material 3 [DatePickerDefaults.colors] from active
 * layout-pack tokens, High Contrast mode, and frosted/gloss modal backdrops.
 */
fun resolveThemedDatePickerColorTokens(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = look.highContrast,
    ),
    highContrast: Boolean = stateTokens.highContrast || look.highContrast,
    glassEnabled: Boolean = true,
    inFrostedHost: Boolean = false,
): ThemedDatePickerColorTokens {
    val effectiveHighContrast = highContrast || look.highContrast || stateTokens.highContrast
    val textFloor = ColorContrast.textFloor(effectiveHighContrast)
    val chromeFloor = ColorContrast.chromeFloor(effectiveHighContrast)
    val useFrostedBackdrop = glassEnabled &&
        !effectiveHighContrast &&
        (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED)
    val (_, modalBackdrops) = resolveDateTimePickerModalBackdrops(
        look = look,
        colorScheme = colorScheme,
        highContrast = effectiveHighContrast,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )

    val primaryTextCandidate = if (useFrostedBackdrop) look.liquidGlassForeground else look.cardContentColor
    val secondaryTextCandidate = if (useFrostedBackdrop) look.liquidGlassSecondaryForeground else colorScheme.onSurfaceVariant
    val accentTextCandidate = if (useFrostedBackdrop) look.liquidGlassAccentForeground else look.textButtonContent

    val primaryContentColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = primaryTextCandidate,
        backgrounds = modalBackdrops,
        minRatio = textFloor,
    )
    val secondaryContentColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (effectiveHighContrast) primaryContentColor else secondaryTextCandidate,
        backgrounds = modalBackdrops,
        minRatio = textFloor,
    )
    val accentContentColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = accentTextCandidate,
        backgrounds = modalBackdrops,
        minRatio = textFloor,
    )
    val disabledContentColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = stateTokens.dropdownDisabledContentColor,
        backgrounds = modalBackdrops,
        minRatio = chromeFloor,
    )

    val selectedContainerColor = look.primaryButtonContainer.copy(alpha = 1f)
    val selectedContentColor = ColorContrast.bestOnColor(
        container = selectedContainerColor,
        preferred = look.primaryButtonContent,
        alternate = colorScheme.onPrimary,
        minRatio = textFloor,
    )
    val disabledSelectedContainerColor = stateTokens.buttonPrimaryDisabledContainerColor.copy(alpha = 1f)
    val disabledSelectedContentColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.buttonPrimaryDisabledContentColor,
        bg = disabledSelectedContainerColor,
        minRatio = chromeFloor,
    )

    val rangeContainerColor = look.tonalButtonContainer.copy(alpha = 1f)
    val rangeContentColor = ColorContrast.bestOnColor(
        container = rangeContainerColor,
        preferred = look.tonalButtonContent,
        alternate = colorScheme.onSecondaryContainer,
        minRatio = textFloor,
    )

    val todayBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (effectiveHighContrast) look.outlinedButtonBorder else accentContentColor,
        backgrounds = modalBackdrops,
        minRatio = chromeFloor,
    )
    val dividerColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (effectiveHighContrast) look.outlinedButtonBorder else look.headerDividerColor,
        backgrounds = modalBackdrops,
        minRatio = chromeFloor,
    )

    return ThemedDatePickerColorTokens(
        containerColor = Color.Transparent,
        titleContentColor = secondaryContentColor,
        headlineContentColor = primaryContentColor,
        weekdayContentColor = secondaryContentColor,
        subheadContentColor = secondaryContentColor,
        navigationContentColor = primaryContentColor,
        yearContentColor = primaryContentColor,
        disabledYearContentColor = disabledContentColor,
        currentYearContentColor = accentContentColor,
        selectedYearContentColor = selectedContentColor,
        disabledSelectedYearContentColor = disabledSelectedContentColor,
        selectedYearContainerColor = selectedContainerColor,
        disabledSelectedYearContainerColor = disabledSelectedContainerColor,
        dayContentColor = primaryContentColor,
        disabledDayContentColor = disabledContentColor,
        selectedDayContentColor = selectedContentColor,
        disabledSelectedDayContentColor = disabledSelectedContentColor,
        selectedDayContainerColor = selectedContainerColor,
        disabledSelectedDayContainerColor = disabledSelectedContainerColor,
        todayContentColor = accentContentColor,
        todayDateBorderColor = todayBorderColor,
        dayInSelectionRangeContainerColor = rangeContainerColor,
        dayInSelectionRangeContentColor = rangeContentColor,
        dividerColor = dividerColor,
    )
}

/**
 * Pure resolver computing every color slot for Material 3 [TimePickerDefaults.colors] from active
 * layout-pack tokens, High Contrast mode, and frosted/gloss modal backdrops.
 */
fun resolveThemedTimePickerColorTokens(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = look.highContrast,
    ),
    highContrast: Boolean = stateTokens.highContrast || look.highContrast,
    glassEnabled: Boolean = true,
    inFrostedHost: Boolean = false,
): ThemedTimePickerColorTokens {
    val effectiveHighContrast = highContrast || look.highContrast || stateTokens.highContrast
    val textFloor = ColorContrast.textFloor(effectiveHighContrast)
    val chromeFloor = ColorContrast.chromeFloor(effectiveHighContrast)
    val useFrostedBackdrop = glassEnabled &&
        !effectiveHighContrast &&
        (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED)
    val (baseModalSurface, modalBackdrops) = resolveDateTimePickerModalBackdrops(
        look = look,
        colorScheme = colorScheme,
        highContrast = effectiveHighContrast,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )

    val clockDialColor = when {
        effectiveHighContrast -> colorScheme.surfaceContainerHighest.copy(alpha = 1f)
        useFrostedBackdrop -> look.cardContrastSurface.copy(alpha = 1f)
        else -> look.recessedSurface.copy(alpha = 1f)
    }
    val selectorColor = look.primaryButtonContainer.copy(alpha = 1f)
    val clockDialSelectedContentColor = ColorContrast.bestOnColor(
        container = selectorColor,
        preferred = look.primaryButtonContent,
        alternate = colorScheme.onPrimary,
        minRatio = textFloor,
    )
    val clockDialUnselectedContentColor = ColorContrast.bestOnColor(
        container = clockDialColor,
        preferred = look.cardContentColor,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )

    val periodSelectorBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (effectiveHighContrast) look.outlinedButtonBorder else look.controlBorder,
        backgrounds = modalBackdrops,
        minRatio = chromeFloor,
    )
    val periodSelectedContainerColor = when {
        look.segActiveContainer != Color.Transparent && look.segActiveContainer.alpha >= 0.5f ->
            look.segActiveContainer.copy(alpha = 1f)

        look.tonalButtonContainer != Color.Transparent && look.tonalButtonContainer.alpha >= 0.5f ->
            look.tonalButtonContainer.copy(alpha = 1f)

        else -> selectorColor
    }
    val periodSelectedContentColor = ColorContrast.bestOnColor(
        container = periodSelectedContainerColor,
        preferred = look.segActiveContent,
        alternate = look.tonalButtonContent,
        minRatio = textFloor,
    )
    val periodUnselectedContainerColor = if (effectiveHighContrast) baseModalSurface else Color.Transparent
    val periodUnselectedContentColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (useFrostedBackdrop) look.liquidGlassSecondaryForeground else look.segInactiveContent,
        backgrounds = modalBackdrops,
        minRatio = textFloor,
    )

    val timeSelectedContainerColor = if (effectiveHighContrast) {
        selectorColor
    } else {
        look.tonalButtonContainer.copy(alpha = 1f)
    }
    val timeSelectedContentColor = ColorContrast.bestOnColor(
        container = timeSelectedContainerColor,
        preferred = if (effectiveHighContrast) look.primaryButtonContent else look.tonalButtonContent,
        alternate = colorScheme.onPrimaryContainer,
        minRatio = textFloor,
    )
    val timeUnselectedContainerColor = clockDialColor
    val timeUnselectedContentColor = clockDialUnselectedContentColor

    return ThemedTimePickerColorTokens(
        clockDialColor = clockDialColor,
        selectorColor = selectorColor,
        containerColor = Color.Transparent,
        periodSelectorBorderColor = periodSelectorBorderColor,
        clockDialSelectedContentColor = clockDialSelectedContentColor,
        clockDialUnselectedContentColor = clockDialUnselectedContentColor,
        periodSelectorSelectedContainerColor = periodSelectedContainerColor,
        periodSelectorUnselectedContainerColor = periodUnselectedContainerColor,
        periodSelectorSelectedContentColor = periodSelectedContentColor,
        periodSelectorUnselectedContentColor = periodUnselectedContentColor,
        timeSelectorSelectedContainerColor = timeSelectedContainerColor,
        timeSelectorUnselectedContainerColor = timeUnselectedContainerColor,
        timeSelectorSelectedContentColor = timeSelectedContentColor,
        timeSelectorUnselectedContentColor = timeUnselectedContentColor,
    )
}

/**
 * Resolves full Material 3 [DatePickerColors] wired to active layout-pack tokens, High Contrast
 * mode, frosted/gloss backdrops, and [resolveThemedTextFieldColors] for the date input field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun resolveThemedDatePickerColors(
    look: ResolvedLook = LocalLinkpointLook.current,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    highContrast: Boolean = LocalHighContrastEnabled.current,
    glassEnabled: Boolean = LocalGlassEffectsEnabled.current,
    inFrostedHost: Boolean = LocalFrostedBackdropHost.current,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),
): DatePickerColors {
    val effectiveHighContrast = highContrast || look.highContrast || stateTokens.highContrast
    val useFrostedBackdrop = glassEnabled &&
        !effectiveHighContrast &&
        (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED)
    val tokens = resolveThemedDatePickerColorTokens(
        look = look,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
        highContrast = effectiveHighContrast,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val dateFieldColors = resolveThemedTextFieldColors(
        look = look,
        colorScheme = colorScheme,
        useFrostedGlass = false,
        forceOpaqueContainer = effectiveHighContrast || !glassEnabled,
        useNestedFrostedInset = useFrostedBackdrop,
    )
    return DatePickerDefaults.colors(
        containerColor = tokens.containerColor,
        titleContentColor = tokens.titleContentColor,
        headlineContentColor = tokens.headlineContentColor,
        weekdayContentColor = tokens.weekdayContentColor,
        subheadContentColor = tokens.subheadContentColor,
        navigationContentColor = tokens.navigationContentColor,
        yearContentColor = tokens.yearContentColor,
        disabledYearContentColor = tokens.disabledYearContentColor,
        currentYearContentColor = tokens.currentYearContentColor,
        selectedYearContentColor = tokens.selectedYearContentColor,
        disabledSelectedYearContentColor = tokens.disabledSelectedYearContentColor,
        selectedYearContainerColor = tokens.selectedYearContainerColor,
        disabledSelectedYearContainerColor = tokens.disabledSelectedYearContainerColor,
        dayContentColor = tokens.dayContentColor,
        disabledDayContentColor = tokens.disabledDayContentColor,
        selectedDayContentColor = tokens.selectedDayContentColor,
        disabledSelectedDayContentColor = tokens.disabledSelectedDayContentColor,
        selectedDayContainerColor = tokens.selectedDayContainerColor,
        disabledSelectedDayContainerColor = tokens.disabledSelectedDayContainerColor,
        todayContentColor = tokens.todayContentColor,
        todayDateBorderColor = tokens.todayDateBorderColor,
        dayInSelectionRangeContainerColor = tokens.dayInSelectionRangeContainerColor,
        dayInSelectionRangeContentColor = tokens.dayInSelectionRangeContentColor,
        dividerColor = tokens.dividerColor,
        dateTextFieldColors = dateFieldColors,
    )
}

/**
 * Resolves full Material 3 [TimePickerColors] wired to active layout-pack tokens, High Contrast
 * mode, and frosted/gloss backdrops.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun resolveThemedTimePickerColors(
    look: ResolvedLook = LocalLinkpointLook.current,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    highContrast: Boolean = LocalHighContrastEnabled.current,
    glassEnabled: Boolean = LocalGlassEffectsEnabled.current,
    inFrostedHost: Boolean = LocalFrostedBackdropHost.current,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),
): TimePickerColors {
    val tokens = resolveThemedTimePickerColorTokens(
        look = look,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
        highContrast = highContrast,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    return TimePickerDefaults.colors(
        clockDialColor = tokens.clockDialColor,
        selectorColor = tokens.selectorColor,
        containerColor = tokens.containerColor,
        periodSelectorBorderColor = tokens.periodSelectorBorderColor,
        clockDialSelectedContentColor = tokens.clockDialSelectedContentColor,
        clockDialUnselectedContentColor = tokens.clockDialUnselectedContentColor,
        periodSelectorSelectedContainerColor = tokens.periodSelectorSelectedContainerColor,
        periodSelectorUnselectedContainerColor = tokens.periodSelectorUnselectedContainerColor,
        periodSelectorSelectedContentColor = tokens.periodSelectorSelectedContentColor,
        periodSelectorUnselectedContentColor = tokens.periodSelectorUnselectedContentColor,
        timeSelectorSelectedContainerColor = tokens.timeSelectorSelectedContainerColor,
        timeSelectorUnselectedContainerColor = tokens.timeSelectorUnselectedContainerColor,
        timeSelectorSelectedContentColor = tokens.timeSelectorSelectedContentColor,
        timeSelectorUnselectedContentColor = tokens.timeSelectorUnselectedContentColor,
    )
}

/**
 * Pure resolver computing contrast-verified icon, label, and value foreground colors for
 * [DateTimePickerTriggerCard] from the enclosing [ThemedSurface] `LocalContentColor`, active
 * [ResolvedLook], and [ThemedControlStateTokens].
 */
fun resolveThemedDateTimeTriggerColors(
    contentColor: Color,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    highContrast: Boolean = stateTokens.highContrast || look.highContrast,
    glassEnabled: Boolean = true,
    inFrostedHost: Boolean = false,
): ThemedDateTimeTriggerColors {
    val effectiveHighContrast = highContrast || look.highContrast || stateTokens.highContrast
    val textFloor = ColorContrast.textFloor(effectiveHighContrast)
    val chromeFloor = ColorContrast.chromeFloor(effectiveHighContrast)
    val useFrostedBackdrop = glassEnabled &&
        !effectiveHighContrast &&
        (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED)
    val backdrops = look.cardContrastBackdrops
    val valueColor = contentColor
    val labelCandidate = when {
        effectiveHighContrast -> contentColor
        useFrostedBackdrop -> look.liquidGlassSecondaryForeground
        else -> ColorContrast.blend(contentColor, look.cardContrastSurface, 0.22f)
    }
    val labelColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = labelCandidate,
        backgrounds = backdrops,
        minRatio = textFloor,
    )
    val iconCandidate = if (useFrostedBackdrop) {
        look.liquidGlassAccentForeground
    } else {
        look.textButtonContent
    }
    val iconTint = ColorContrast.ensureMinContrastAgainstAll(
        fg = iconCandidate,
        backgrounds = backdrops,
        minRatio = chromeFloor,
    )
    return ThemedDateTimeTriggerColors(
        iconTint = iconTint,
        labelColor = labelColor,
        valueColor = valueColor,
    )
}

@Composable
private fun DateTimePickerTriggerCard(
    label: String,
    valueText: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compactLayout: Boolean = false,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val highContrast = LocalHighContrastEnabled.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val shape = look.multilineInputShape
    val horizontalPadding = if (compactLayout) density.listSpacing else density.screenPadding
    ThemedSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.CARD,
        shape = shape,
        modifier = modifier
            .defaultMinSize(minHeight = density.minTouchTarget)
            .semantics(mergeDescendants = true) {
                semanticsRole = Role.Button
                onClick(label = label, action = null)
                contentDescription = "$label: $valueText"
            },
    ) {
        val triggerColors = resolveThemedDateTimeTriggerColors(
            contentColor = LocalContentColor.current,
            look = look,
            stateTokens = stateTokens,
            highContrast = highContrast,
            glassEnabled = glassEnabled,
            inFrostedHost = LocalFrostedBackdropHost.current,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = horizontalPadding,
                    vertical = density.rowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = triggerColors.iconTint,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = triggerColors.labelColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = triggerColors.valueColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
