package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SleepTimerFadeCurve
import app.linkpoint.viewer.audio.SleepTimerPostFadeAction
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.resolveShellRuleWidth
import kotlin.math.roundToInt

/** Standard duration preset pills shown in [BedtimeWindDownSheet]. */
val BEDTIME_TIMER_PRESET_MINUTES: List<Int> = listOf(15, 30, 45, 60)

/**
 * Compact live countdown pill (amber/tertiary when active) or moon icon button (when inactive)
 * mounted in [ParcelAudioBar] and [app.linkpoint.viewer.ui.ParcelMusicStreamPanel].
 */
@Composable
fun SleepTimerChip(
    sleepTimerState: SleepTimerState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minTouchTarget: Dp = LocalLinkpointLook.current.densityTokens.minTouchTarget,
    borderWidth: Dp = resolveShellRuleWidth(LocalLinkpointLayout.current.borderWidth),
    compactInactive: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val performHaptic = rememberHapticPerformer()
    val active = sleepTimerState.isActive
    val chipShape = look.badgeShape
    val containerColor = if (active) cs.tertiary.copy(alpha = 0.16f) else cs.surfaceContainerHigh
    val borderColor = if (active) cs.tertiary else cs.outlineVariant
    val contentColor = if (active) cs.tertiary else cs.onSurfaceVariant
    val resolvedBorder = resolveParcelAudioControlBorder(look = look, borderColor = borderColor, borderWidth = borderWidth)
    val interactionSource = remember { MutableInteractionSource() }
    val cdText = if (active) {
        stringResource(R.string.bedtime_wind_down_chip_active_cd, sleepTimerState.formattedRemaining)
    } else {
        stringResource(R.string.bedtime_wind_down_chip_inactive_cd)
    }

    ThemedSurface(
        onClick = {
            performHaptic(HapticEffect.CHIP_TAP)
            onClick()
        },
        modifier = modifier
            .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
            .semantics(mergeDescendants = true) {
                contentDescription = cdText
                role = Role.Button
            },
        shape = chipShape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = resolvedBorder,
        useDefaultBorder = resolvedBorder != null,
        interactionSource = interactionSource,
        playInteractionSound = true,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier.padding(horizontal = if (active || !compactInactive) density.listSpacing else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.DarkMode,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(if (active) 15.dp else 18.dp),
                )
                if (active) {
                    Text(
                        text = sleepTimerState.formattedRemaining,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                } else if (!compactInactive) {
                    Text(
                        text = stringResource(R.string.bedtime_wind_down_panel_configure),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** Modal bottom sheet hosting [BedtimeWindDownSheetContent]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BedtimeWindDownSheet(
    sleepTimerState: SleepTimerState,
    audioSettings: AudioSettings,
    onStartPreset: (Int) -> Unit,
    onFadeSecondsChange: (Int) -> Unit,
    onPostFadeActionChange: (SleepTimerPostFadeAction) -> Unit,
    onExtend15m: () -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetTitle = stringResource(R.string.bedtime_wind_down_title)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = sheetTitle,
        sheetState = sheetState,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("bedtime_wind_down_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        BedtimeWindDownSheetContent(
            sleepTimerState = sleepTimerState,
            audioSettings = audioSettings,
            onStartPreset = onStartPreset,
            onFadeSecondsChange = onFadeSecondsChange,
            onPostFadeActionChange = onPostFadeActionChange,
            onExtend15m = onExtend15m,
            onCancelTimer = onCancelTimer,
        )
    }
}

/**
 * Stateless presentation content for the Bedtime Wind-Down bottom sheet, matching the approved
 * nocturnal layout: countdown readout, 15m/30m/45m/60m + custom presets, 10s–120s fade-out slider,
 * 3-option post-fade action radio group, lock-screen notification preview, `+15m`, and `Cancel timer`.
 */
@Composable
fun BedtimeWindDownSheetContent(
    sleepTimerState: SleepTimerState,
    audioSettings: AudioSettings,
    onStartPreset: (Int) -> Unit,
    onFadeSecondsChange: (Int) -> Unit,
    onPostFadeActionChange: (SleepTimerPostFadeAction) -> Unit,
    onExtend15m: () -> Unit,
    onCancelTimer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val layout = LocalLinkpointLayout.current
    val ruleWidth = resolveShellRuleWidth(layout.borderWidth)
    val minTouchTarget = look.densityTokens.minTouchTarget.coerceAtLeast(48.dp)
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()

    val selectedFadeSeconds = audioSettings.effectiveSleepTimerFadeSeconds
    val selectedAction = if (sleepTimerState.isActive) {
        sleepTimerState.postFadeAction
    } else {
        audioSettings.sleepTimerPostFadeAction
    }
    val activePresetMinutes = if (sleepTimerState.isActive) {
        ((sleepTimerState.totalDurationMs + 59_999L) / 60_000L).toInt()
    } else {
        audioSettings.effectiveSleepTimerDefaultMinutes
    }

    var customExpanded by rememberSaveable { mutableStateOf(false) }
    var customMinutesDraft by rememberSaveable {
        mutableStateOf(audioSettings.effectiveSleepTimerDefaultMinutes.toString())
    }

    val countdownHeadline = if (sleepTimerState.isActive) {
        sleepTimerState.formattedRemaining
    } else {
        SleepTimerFadeCurve.formatRemaining(audioSettings.effectiveSleepTimerDefaultMinutes * 60_000L)
    }
    val countdownSubtitle = when {
        !sleepTimerState.isActive -> stringResource(R.string.bedtime_wind_down_inactive_subtitle)

        sleepTimerState.isFading -> stringResource(R.string.bedtime_wind_down_fading_now)

        sleepTimerState.minutesUntilFade > 0 -> stringResource(
            R.string.bedtime_wind_down_fading_in_minutes,
            sleepTimerState.minutesUntilFade,
        )

        else -> stringResource(R.string.bedtime_wind_down_fading_soon)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = density.controlHorizontalPadding, vertical = density.cardPadding)
            .testTag("bedtime_wind_down_content"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        // Header + Large Tabular Countdown
        Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.bedtime_wind_down_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = cs.onSurface,
                )
                Icon(
                    imageVector = LinkpointIcons.System.DarkMode,
                    contentDescription = null,
                    tint = cs.tertiary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = countdownHeadline,
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = if (sleepTimerState.isActive) cs.onSurface else cs.onSurfaceVariant,
                    modifier = Modifier.testTag("bedtime_countdown_readout"),
                )
                Text(
                    text = countdownSubtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(bottom = density.microSpacing)
                        .testTag("bedtime_countdown_subtitle"),
                )
            }
        }

        // 1. Duration Preset Pills (15m, 30m, 45m, 60m) + Custom toggle
        val effectiveFontScale = currentEffectiveFontScale()
        val presetSpacing = density.compactSpacing
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactPresetControls = isCompactActionBarSpace(
                maxWidth = maxWidth,
                fontScale = effectiveFontScale,
            )
            val pillsPerRow = if (compactPresetControls) 2 else BEDTIME_TIMER_PRESET_MINUTES.size
            Column(verticalArrangement = Arrangement.spacedBy(presetSpacing)) {
                for (rowMinutes in BEDTIME_TIMER_PRESET_MINUTES.chunked(pillsPerRow)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(presetSpacing),
                    ) {
                        for (minutes in rowMinutes) {
                            val isSelected = activePresetMinutes == minutes && !customExpanded
                            BedtimePresetPill(
                                label = stringResource(R.string.bedtime_wind_down_preset_minutes, minutes),
                                selected = isSelected,
                                minTouchTarget = minTouchTarget,
                                onClick = {
                                    customExpanded = false
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onStartPreset(minutes)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("bedtime_preset_${minutes}m"),
                            )
                        }
                    }
                }
                BedtimePresetPill(
                    label = stringResource(R.string.bedtime_wind_down_custom_label),
                    selected = customExpanded || (sleepTimerState.isActive && activePresetMinutes !in BEDTIME_TIMER_PRESET_MINUTES),
                    minTouchTarget = minTouchTarget,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        customExpanded = !customExpanded
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bedtime_preset_custom_toggle"),
                )
                if (customExpanded) {
                    val parsedMinutes = customMinutesDraft.toIntOrNull()
                    val validCustom = parsedMinutes != null &&
                        parsedMinutes in AudioSettings.MIN_SLEEP_TIMER_MINUTES..AudioSettings.MAX_SLEEP_TIMER_MINUTES
                    MovableReflowRowOrColumn(
                        useRow = !compactPresetControls,
                        horizontalSpacing = presetSpacing,
                        verticalSpacing = presetSpacing,
                        primaryContent = { slotModifier ->
                            ThemedTextField(
                                value = customMinutesDraft,
                                onValueChange = { raw ->
                                    customMinutesDraft = raw.filter(Char::isDigit).take(3)
                                },
                                label = { Text(stringResource(R.string.bedtime_wind_down_custom_minutes_hint)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = slotModifier.testTag("bedtime_custom_minutes_input"),
                            )
                        },
                        secondaryContent = { slotModifier ->
                            ThemedButton(
                                onClick = {
                                    val mins = parsedMinutes ?: return@ThemedButton
                                    customExpanded = false
                                    onStartPreset(mins)
                                },
                                enabled = validCustom,
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = slotModifier
                                    .defaultMinSize(minHeight = minTouchTarget)
                                    .testTag("bedtime_custom_minutes_start"),
                            ) {
                                Text(stringResource(R.string.bedtime_wind_down_custom_apply))
                            }
                        },
                    )
                }
            }
        }

        // 2. Fade-out duration slider (10s–120s, default 30s)
        Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.bedtime_wind_down_fade_duration_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = stringResource(R.string.bedtime_wind_down_fade_seconds_value, selectedFadeSeconds),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = cs.primary,
                    modifier = Modifier.testTag("bedtime_fade_duration_value"),
                )
            }
            ThemedSlider(
                value = selectedFadeSeconds.toFloat(),
                onValueChange = { raw ->
                    val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(
                        AudioSettings.MIN_SLEEP_TIMER_FADE_SECONDS,
                        AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS,
                    )
                    if (snapped != selectedFadeSeconds) {
                        onFadeSecondsChange(snapped)
                    }
                },
                valueRange = AudioSettings.MIN_SLEEP_TIMER_FADE_SECONDS.toFloat()..AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS.toFloat(),
                steps = ((AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS - AudioSettings.MIN_SLEEP_TIMER_FADE_SECONDS) / 5) - 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = minTouchTarget)
                    .testTag("bedtime_fade_slider"),
            )
        }

        // 3. "When timer ends" single-select radio group
        Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
            Text(
                text = stringResource(R.string.bedtime_wind_down_when_ends_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedSurface(
                containerColor = cs.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                ) {
                    BedtimeActionRadioRow(
                        label = stringResource(R.string.bedtime_wind_down_action_pause),
                        isSelected = selectedAction == SleepTimerPostFadeAction.PAUSE_STREAM,
                        minTouchTarget = minTouchTarget,
                        onSelect = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            onPostFadeActionChange(SleepTimerPostFadeAction.PAUSE_STREAM)
                        },
                        modifier = Modifier.testTag("bedtime_action_pause"),
                    )
                    ThemedHorizontalDivider(thickness = ruleWidth)
                    BedtimeActionRadioRow(
                        label = stringResource(R.string.bedtime_wind_down_action_away),
                        isSelected = selectedAction == SleepTimerPostFadeAction.PAUSE_AND_AWAY,
                        minTouchTarget = minTouchTarget,
                        onSelect = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            onPostFadeActionChange(SleepTimerPostFadeAction.PAUSE_AND_AWAY)
                        },
                        modifier = Modifier.testTag("bedtime_action_away"),
                    )
                    ThemedHorizontalDivider(thickness = ruleWidth)
                    BedtimeActionRadioRow(
                        label = stringResource(R.string.bedtime_wind_down_action_disconnect),
                        isSelected = selectedAction == SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT,
                        minTouchTarget = minTouchTarget,
                        onSelect = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            onPostFadeActionChange(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT)
                        },
                        modifier = Modifier.testTag("bedtime_action_disconnect"),
                    )
                }
            }
        }

        // 4. Compact Lock-Screen Media Notification Preview Strip
        ThemedSurface(
            containerColor = cs.surfaceContainerHigh,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("bedtime_notification_preview"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.menuItemHorizontalPadding, vertical = density.rowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.DarkMode,
                        contentDescription = null,
                        tint = cs.tertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = if (sleepTimerState.isActive) {
                            stringResource(
                                R.string.bedtime_wind_down_notification_preview_active,
                                sleepTimerState.formattedRemaining,
                            )
                        } else {
                            stringResource(R.string.bedtime_wind_down_notification_preview_inactive)
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.media_action_pause),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                    )
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.outlineVariant,
                    )
                    Text(
                        text = stringResource(R.string.media_action_stop),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                    )
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.outlineVariant,
                    )
                    Text(
                        text = stringResource(R.string.bedtime_wind_down_extend_15m),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                    )
                }
            }
        }

        // 5. Full-width Bottom Action Buttons (+15m & Cancel timer)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = density.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            ThemedButton(
                onClick = onExtend15m,
                enabled = sleepTimerState.isActive,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = minTouchTarget)
                    .testTag("bedtime_extend_15m_button"),
            ) {
                Text(stringResource(R.string.bedtime_wind_down_extend_15m))
            }
            ThemedButton(
                onClick = onCancelTimer,
                enabled = sleepTimerState.isActive,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = minTouchTarget)
                    .testTag("bedtime_cancel_timer_button"),
            ) {
                Text(stringResource(R.string.bedtime_wind_down_cancel_timer))
            }
        }
    }
}

@Composable
private fun BedtimePresetPill(
    label: String,
    selected: Boolean,
    minTouchTarget: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    ThemedChip(
        onClick = onClick,
        selected = selected,
        shape = look.badgeShape,
        role = Role.Button,
        modifier = modifier.defaultMinSize(minHeight = minTouchTarget),
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = look.densityTokens.microSpacing),
            )
        },
    )
}

@Composable
private fun BedtimeActionRadioRow(
    label: String,
    isSelected: Boolean,
    minTouchTarget: Dp,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val rowBg = if (isSelected) {
        cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.14f)
    } else {
        Color.Transparent
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = minTouchTarget.coerceAtLeast(52.dp))
            .background(rowBg)
            .audioClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = true,
                role = Role.RadioButton,
                sound = null,
                onClick = onSelect,
            )
            .semantics(mergeDescendants = true) {
                selected = isSelected
                stateDescription = label
            }
            .padding(horizontal = density.sectionSpacing, vertical = density.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
            ),
            color = if (isSelected) cs.onSurface else cs.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        SkinRadioIndicator(
            selected = isSelected,
            enabled = true,
            hovered = isHovered,
            pressed = isPressed,
        )
    }
}
