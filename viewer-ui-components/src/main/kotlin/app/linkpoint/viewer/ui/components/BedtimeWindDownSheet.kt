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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SleepTimerFadeCurve
import app.linkpoint.viewer.audio.SleepTimerPostFadeAction
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.theme.themedSurfaceTint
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
    val containerColor = if (active) {
        cs.themedSurfaceTint(cs.tertiary, alpha = 0.16f)
    } else {
        cs.surfaceContainerHigh
    }
    val borderColor = if (active) cs.tertiary else cs.outlineVariant
    val contentColor = if (active) cs.tertiary else cs.onSurfaceVariant
    val resolvedBorder = resolveParcelAudioControlBorder(look = look, borderColor = borderColor, borderWidth = borderWidth)
    val interactionSource = remember { MutableInteractionSource() }
    val cdText = if (active) {
        viewerStringResource("bedtime_wind_down_chip_active_cd", "Bedtime sleep timer, %1\$s remaining", sleepTimerState.formattedRemaining)
    } else {
        viewerStringResource("bedtime_wind_down_chip_inactive_cd", "Open bedtime wind-down sleep timer")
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
                        text = viewerStringResource("bedtime_wind_down_panel_configure", "Sleep timer"),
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
    val sheetTitle = viewerStringResource("bedtime_wind_down_title", "Bedtime Wind-Down")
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
        !sleepTimerState.isActive -> viewerStringResource("bedtime_wind_down_inactive_subtitle", "Choose a preset to fade out and stop playback")

        sleepTimerState.isFading -> viewerStringResource("bedtime_wind_down_fading_now", "remaining · Fading out…")

        sleepTimerState.minutesUntilFade > 0 -> viewerStringResource(
            "bedtime_wind_down_fading_in_minutes",
            "remaining · Fading in %1\$dm",
            sleepTimerState.minutesUntilFade,
        )

        else -> viewerStringResource("bedtime_wind_down_fading_soon", "remaining · Fading soon")
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .compactChromeAdaptiveVerticalScroll()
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
                    text = viewerStringResource("bedtime_wind_down_title", "Bedtime Wind-Down"),
                    style = MaterialTheme.typography.titleLarge,
                    color = cs.onSurface,
                    modifier = Modifier.linkpointHeading(),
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
                        .linkpointPoliteStatus()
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
            val expandedStateLabel = viewerStringResource("a11y_state_expanded", "Expanded")
            val collapsedStateLabel = viewerStringResource("a11y_state_collapsed", "Collapsed")
            Column(verticalArrangement = Arrangement.spacedBy(presetSpacing)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                        .testTag("bedtime_preset_group"),
                    verticalArrangement = Arrangement.spacedBy(presetSpacing),
                ) {
                    for (rowMinutes in BEDTIME_TIMER_PRESET_MINUTES.chunked(pillsPerRow)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(presetSpacing),
                        ) {
                            for (minutes in rowMinutes) {
                                val isSelected = activePresetMinutes == minutes && !customExpanded
                                BedtimePresetPill(
                                    label = viewerStringResource("bedtime_wind_down_preset_minutes", "%1\$dm", minutes),
                                    selected = isSelected,
                                    minTouchTarget = minTouchTarget,
                                    role = Role.RadioButton,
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
                }
                BedtimePresetPill(
                    label = viewerStringResource("bedtime_wind_down_custom_label", "Custom"),
                    selected = customExpanded || (sleepTimerState.isActive && activePresetMinutes !in BEDTIME_TIMER_PRESET_MINUTES),
                    minTouchTarget = minTouchTarget,
                    role = Role.Button,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        customExpanded = !customExpanded
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointExpandableState(
                            expanded = customExpanded,
                            expandedStateLabel = expandedStateLabel,
                            collapsedStateLabel = collapsedStateLabel,
                        )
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
                                label = { Text(viewerStringResource("bedtime_wind_down_custom_minutes_hint", "Minutes (1–480)")) },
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
                                Text(viewerStringResource("bedtime_wind_down_custom_apply", "Start"))
                            }
                        },
                    )
                }
            }
        }

        // 2. Fade-out duration slider (10s–120s, default 30s)
        val fadeDurationLabel = viewerStringResource("bedtime_wind_down_fade_duration_label", "Fade-out duration")
        val fadeSecondsValue = viewerStringResource("bedtime_wind_down_fade_seconds_value", "%1\$ds", selectedFadeSeconds)
        Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = fadeDurationLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = fadeSecondsValue,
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
                    .semantics {
                        contentDescription = fadeDurationLabel
                        stateDescription = fadeSecondsValue
                    }
                    .testTag("bedtime_fade_slider"),
            )
        }

        // 3. "When timer ends" single-select radio group
        Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
            Text(
                text = viewerStringResource("bedtime_wind_down_when_ends_label", "When timer ends"),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.linkpointHeading(),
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
                        label = viewerStringResource("bedtime_wind_down_action_pause", "Pause stream"),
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
                        label = viewerStringResource("bedtime_wind_down_action_away", "Pause + Set Away"),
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
                        label = viewerStringResource("bedtime_wind_down_action_disconnect", "Pause + Disconnect"),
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
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactPreviewControls = isCompactActionBarSpace(
                maxWidth = maxWidth,
                fontScale = effectiveFontScale,
            )
            ThemedSurface(
                containerColor = cs.surfaceContainerHigh,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {}
                    .testTag("bedtime_notification_preview"),
            ) {
                MovableReflowRowOrColumn(
                    useRow = !compactPreviewControls,
                    horizontalSpacing = density.compactSpacing,
                    verticalSpacing = density.compactSpacing,
                    modifier = Modifier.padding(
                        horizontal = density.menuItemHorizontalPadding,
                        vertical = density.rowVerticalPadding,
                    ),
                    primaryContent = { slotModifier ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                            modifier = slotModifier.testTag("bedtime_notification_preview_status"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.System.DarkMode,
                                contentDescription = null,
                                tint = cs.tertiary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (sleepTimerState.isActive) {
                                    viewerStringResource(
                                        "bedtime_wind_down_notification_preview_active",
                                        "Sleep timer · %1\$s",
                                        sleepTimerState.formattedRemaining,
                                    )
                                } else {
                                    viewerStringResource(
                                        "bedtime_wind_down_notification_preview_inactive",
                                        "Lock-screen controls ready",
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    },
                    secondaryContent = { slotModifier ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                            modifier = slotModifier.testTag("bedtime_notification_preview_actions"),
                        ) {
                            Text(
                                text = viewerStringResource(ViewerHostStringKey.MEDIA_ACTION_PAUSE),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = "·",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.outlineVariant,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            Text(
                                text = viewerStringResource(ViewerHostStringKey.MEDIA_ACTION_STOP),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = "·",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.outlineVariant,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            Text(
                                text = viewerStringResource("bedtime_wind_down_extend_15m", "+15m"),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    },
                )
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
                Text(viewerStringResource("bedtime_wind_down_extend_15m", "+15m"))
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
                Text(viewerStringResource("bedtime_wind_down_cancel_timer", "Cancel timer"))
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
    role: Role = Role.Button,
) {
    val look = LocalLinkpointLook.current
    ThemedChip(
        onClick = onClick,
        selected = selected,
        shape = look.badgeShape,
        role = role,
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
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = true,
                shape = RectangleShape,
            )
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
