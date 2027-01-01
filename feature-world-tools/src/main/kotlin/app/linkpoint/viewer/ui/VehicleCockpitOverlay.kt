package app.linkpoint.viewer.ui

import android.os.SystemClock
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.RegionBorderDirection
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.RegionBorderRiskLevel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Adaptive vehicle cockpit HUD replacing the walking joystick/D-pad when seated on a scripted
 * vehicle that captures avatar controls.
 *
 * Provides:
 * - Compact speed, compass heading, and altitude telemetry strip.
 * - Latchable continuous throttle (`FWD` / `STOP` / `REV`) or discrete gear-step pulse mode (`Gear +` / `Gear -`).
 * - Press-and-hold steering (`Steer L` / `Steer R`) with short-tap turn pulses.
 * - Left / Center / Right duty-cycled steering trim controls.
 * - One-tap toggles for Latch vs. Gear mode, Auto-Slow border protection, Standard Pad fallback,
 *   and Release Keys escape.
 */
@Composable
fun VehicleCockpitOverlay(
    controlState: VehicleCockpitControlState,
    telemetry: VehicleTelemetrySnapshot,
    borderGuard: RegionBorderGuardState,
    inputEnabled: Boolean,
    recessed: Boolean,
    onToggleThrottleLatch: (Int) -> Unit,
    onPulseGearStep: (Int) -> Unit,
    onStopThrottle: () -> Unit,
    onToggleThrottleMode: () -> Unit,
    onNudgeSteeringTrim: (Int) -> Unit,
    onCenterSteeringTrim: () -> Unit,
    onToggleAutoSlow: () -> Unit,
    onSwitchToStandardPad: () -> Unit,
    onReleaseScriptControls: () -> Unit,
    modifier: Modifier = Modifier,
    leftSteerInteraction: MutableInteractionSource? = null,
    rightSteerInteraction: MutableInteractionSource? = null,
    onPulseSteerStep: (Int) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val densityTokens = LocalLinkpointDensity.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val performHaptic = rememberHapticPerformer()
    val resolvedLeftSteerInteraction = leftSteerInteraction ?: remember { MutableInteractionSource() }
    val resolvedRightSteerInteraction = rightSteerInteraction ?: remember { MutableInteractionSource() }

    val surfaceColor = cs.hudOverlaySurface(look, glassEnabled = glassEnabled)
    val borderColor = when {
        borderGuard.riskLevel == RegionBorderRiskLevel.CRITICAL -> cs.error
        borderGuard.isWarningActive -> cs.tertiary
        controlState.latchedThrottle != 0 -> cs.primary
        else -> cs.hudOverlayBorderColor(look)
    }
    val itemSpacing = look.densityTokens.compactSpacing.coerceAtLeast(4.dp)

    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val speedTemplate = stringResource(FeatureWorldToolsR.string.region_border_guard_speed_readout)
    val speedText = telemetry.horizontalSpeedMps
        ?.takeIf { it.isFinite() && it >= 0f }
        ?.let { LocaleFormatters.formatDecimal(it, decimals = 1, template = speedTemplate, locale = activeLocale) }
        ?: "—"
    val headingText = telemetry.headingDegrees?.let { deg ->
        val cardinal = formatCompassCardinal(deg)
        if (cardinal != null) "$deg° $cardinal" else "$deg°"
    } ?: "—"
    val altitudeText = telemetry.altitudeMeters
        ?.takeIf { it.isFinite() }
        ?.let { "${it.roundToInt()}m" }
        ?: "—"

    val trimText = when {
        controlState.steeringTrim > 0 -> stringResource(FeatureWorldToolsR.string.vehicle_cockpit_trim_left_value, controlState.steeringTrim)
        controlState.steeringTrim < 0 -> stringResource(FeatureWorldToolsR.string.vehicle_cockpit_trim_right_value, -controlState.steeringTrim)
        else -> stringResource(FeatureWorldToolsR.string.vehicle_cockpit_trim_center_value)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = look.cardShape,
        containerColor = surfaceColor,
        contentColor = cs.onSurface,
        borderColor = borderColor,
        contentPadding = PaddingValues(densityTokens.cardPadding),
        modifier = modifier
            .widthIn(max = 304.dp)
            .testTag("world_vehicle_cockpit_overlay"),
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(layout.spacingUnit),
        ) {
            // 1. Compact Telemetry Strip (Speed, Heading, Altitude)
            Row(
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("vehicle_cockpit_telemetry_strip"),
            ) {
                TelemetryMetricPill(
                    label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_speed_label),
                    value = speedText,
                    accent = if (borderGuard.isWarningActive) surfaceCs.error else surfaceCs.primary,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vehicle_cockpit_telemetry_speed"),
                )
                TelemetryMetricPill(
                    label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_heading_label),
                    value = headingText,
                    accent = surfaceCs.secondary,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vehicle_cockpit_telemetry_heading"),
                )
                TelemetryMetricPill(
                    label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_altitude_label),
                    value = altitudeText,
                    accent = surfaceCs.tertiary,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vehicle_cockpit_telemetry_altitude"),
                )
            }

            // 2. Throttle Row (Continuous Latch or Gear Step)
            val isLatchMode = controlState.throttleMode == VehicleThrottleMode.CONTINUOUS_LATCH
            Row(
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("vehicle_cockpit_throttle_row"),
            ) {
                if (isLatchMode) {
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_throttle_forward),
                        icon = LinkpointIcons.Nav.ChevronUp,
                        active = controlState.latchedThrottle > 0,
                        accent = surfaceCs.primary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onToggleThrottleLatch(1)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_throttle_forward"),
                    )
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_throttle_stop),
                        active = controlState.latchedThrottle == 0,
                        accent = surfaceCs.secondary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onStopThrottle()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_throttle_stop"),
                    )
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_throttle_reverse),
                        icon = LinkpointIcons.Nav.ChevronDown,
                        active = controlState.latchedThrottle < 0,
                        accent = surfaceCs.tertiary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onToggleThrottleLatch(-1)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_throttle_reverse"),
                    )
                } else {
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_gear_up),
                        icon = LinkpointIcons.Nav.ChevronUp,
                        active = false,
                        accent = surfaceCs.primary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onPulseGearStep(1)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_gear_up"),
                    )
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_throttle_stop),
                        active = false,
                        accent = surfaceCs.secondary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onStopThrottle()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_throttle_stop"),
                    )
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_gear_down),
                        icon = LinkpointIcons.Nav.ChevronDown,
                        active = false,
                        accent = surfaceCs.tertiary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onPulseGearStep(-1)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_gear_down"),
                    )
                }
            }

            // 3. Hold-to-Steer Row (Left / Right)
            Row(
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("vehicle_cockpit_steer_row"),
            ) {
                VehicleHoldSteerChip(
                    label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_steer_left),
                    icon = LinkpointIcons.Nav.ChevronLeft,
                    interactionSource = resolvedLeftSteerInteraction,
                    enabled = inputEnabled,
                    recessed = recessed,
                    onTapPulse = { onPulseSteerStep(1) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .testTag("vehicle_cockpit_steer_left"),
                )
                VehicleHoldSteerChip(
                    label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_steer_right),
                    icon = LinkpointIcons.Nav.ChevronRight,
                    interactionSource = resolvedRightSteerInteraction,
                    enabled = inputEnabled,
                    recessed = recessed,
                    onTapPulse = { onPulseSteerStep(-1) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .testTag("vehicle_cockpit_steer_right"),
                )
            }

            // 4. Steering Trim Row (Left / Center / Right)
            val wrapTrimRow = currentEffectiveFontScale() >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
            if (wrapTrimRow) {
                ThemedFlowActionRow(
                    horizontalSpacing = itemSpacing,
                    verticalSpacing = itemSpacing,
                    modifier = Modifier.testTag("vehicle_cockpit_trim_row"),
                ) {
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_trim_left),
                        icon = LinkpointIcons.Nav.ChevronLeft,
                        active = controlState.steeringTrim > 0,
                        accent = surfaceCs.primary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onNudgeSteeringTrim(1)
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_trim_left"),
                    )
                    ThemedHudChip(
                        label = trimText,
                        active = controlState.steeringTrim != 0,
                        accent = surfaceCs.secondary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onCenterSteeringTrim()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_trim_center"),
                    )
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_trim_right),
                        icon = LinkpointIcons.Nav.ChevronRight,
                        active = controlState.steeringTrim < 0,
                        accent = surfaceCs.primary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onNudgeSteeringTrim(-1)
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_trim_right"),
                    )
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.testTag("vehicle_cockpit_trim_row"),
                ) {
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_trim_left),
                        icon = LinkpointIcons.Nav.ChevronLeft,
                        active = controlState.steeringTrim > 0,
                        accent = surfaceCs.primary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onNudgeSteeringTrim(1)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_trim_left"),
                    )
                    ThemedHudChip(
                        label = trimText,
                        active = controlState.steeringTrim != 0,
                        accent = surfaceCs.secondary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onCenterSteeringTrim()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_trim_center"),
                    )
                    ThemedHudChip(
                        label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_trim_right),
                        icon = LinkpointIcons.Nav.ChevronRight,
                        active = controlState.steeringTrim < 0,
                        accent = surfaceCs.primary,
                        enabled = inputEnabled,
                        recessed = recessed,
                        allowHairlineTab = false,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onNudgeSteeringTrim(-1)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                            .testTag("vehicle_cockpit_trim_right"),
                    )
                }
            }

            // 4. Mode & Safety Controls (Latch/Gear, Auto-Slow, Standard Pad, Release Keys)
            ThemedFlowActionRow(
                horizontalSpacing = itemSpacing,
                verticalSpacing = itemSpacing,
            ) {
                ThemedHudChip(
                    label = stringResource(
                        if (isLatchMode) {
                            FeatureWorldToolsR.string.vehicle_cockpit_mode_latch
                        } else {
                            FeatureWorldToolsR.string.vehicle_cockpit_mode_gear
                        },
                    ),
                    active = true,
                    accent = surfaceCs.primary,
                    enabled = inputEnabled,
                    recessed = recessed,
                    allowHairlineTab = false,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onToggleThrottleMode()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .testTag("vehicle_cockpit_throttle_mode_toggle"),
                )
                ThemedHudChip(
                    label = stringResource(
                        if (controlState.autoSlowEnabled) {
                            FeatureWorldToolsR.string.vehicle_cockpit_auto_slow_on
                        } else {
                            FeatureWorldToolsR.string.vehicle_cockpit_auto_slow_off
                        },
                    ),
                    active = controlState.autoSlowEnabled,
                    accent = if (controlState.autoSlowTriggered) surfaceCs.error else surfaceCs.tertiary,
                    enabled = inputEnabled,
                    recessed = recessed,
                    allowHairlineTab = false,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onToggleAutoSlow()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .testTag("vehicle_cockpit_auto_slow_toggle"),
                )
                ThemedHudChip(
                    label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_standard_pad),
                    icon = LinkpointIcons.System.Gamepad,
                    active = false,
                    enabled = inputEnabled,
                    recessed = recessed,
                    allowHairlineTab = false,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onSwitchToStandardPad()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .testTag("vehicle_cockpit_standard_pad_toggle"),
                )
                ThemedHudChip(
                    label = stringResource(FeatureWorldToolsR.string.vehicle_cockpit_release_keys),
                    icon = LinkpointIcons.Action.Close,
                    active = false,
                    accent = surfaceCs.error,
                    enabled = inputEnabled,
                    recessed = recessed,
                    allowHairlineTab = false,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onReleaseScriptControls()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .testTag("vehicle_cockpit_release_keys_button"),
                )
            }
        }
    }
}

@Composable
private fun VehicleHoldSteerChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    interactionSource: MutableInteractionSource,
    enabled: Boolean,
    recessed: Boolean,
    onTapPulse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()
    val isPressed by interactionSource.collectIsPressedAsState()
    var pressStartedAtMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(enabled) {
        if (!enabled) {
            pressStartedAtMs = 0L
        }
    }
    LaunchedEffect(isPressed) {
        if (isPressed && enabled) {
            pressStartedAtMs = SystemClock.uptimeMillis()
            performHaptic(HapticEffect.MOVEMENT_PRESS)
        }
    }
    ThemedHudChip(
        label = label,
        icon = icon,
        active = isPressed,
        accent = cs.primary,
        enabled = enabled,
        recessed = recessed,
        allowHairlineTab = false,
        interactionSource = interactionSource,
        onClick = {
            val started = pressStartedAtMs
            pressStartedAtMs = 0L
            if (shouldTriggerTapStepPulse(started, SystemClock.uptimeMillis())) {
                onTapPulse()
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun TelemetryMetricPill(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = look.chipShape,
        containerColor = cs.surfaceContainerHigh,
        contentColor = cs.onSurface,
        borderColor = accent,
        contentPadding = PaddingValues(
            horizontal = densityTokens.compactSpacing,
            vertical = densityTokens.compactSpacing,
        ),
        modifier = modifier,
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = surfaceCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = surfaceCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Non-blocking color-coded proactive region-border warning banner rendered in the Top-Center HUD
 * banner slot (or Touch Cockpit) before a `CrossedRegion` packet arrives.
 */
@Composable
fun RegionBorderGuardBanner(
    borderGuard: RegionBorderGuardState,
    autoSlowEnabled: Boolean,
    autoSlowTriggered: Boolean,
    onToggleAutoSlow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val performHaptic = rememberHapticPerformer()

    val isCritical = borderGuard.riskLevel == RegionBorderRiskLevel.CRITICAL ||
        borderGuard.isVoidBoundary ||
        borderGuard.isDoubleEdgeCorner

    val containerColor = when {
        isCritical -> cs.errorContainer
        borderGuard.riskLevel == RegionBorderRiskLevel.WARNING -> cs.tertiaryContainer
        else -> cs.secondaryContainer
    }
    val contentColor = when {
        isCritical -> cs.onErrorContainer
        borderGuard.riskLevel == RegionBorderRiskLevel.WARNING -> cs.onTertiaryContainer
        else -> cs.onSecondaryContainer
    }
    val borderColor = when {
        isCritical -> cs.error
        borderGuard.riskLevel == RegionBorderRiskLevel.WARNING -> cs.tertiary
        else -> cs.secondary
    }

    val dirLabel = borderDirectionShortLabel(borderGuard.approachingDirection)
    val distanceMeters = if (borderGuard.nearestEdgeDistanceMeters.isFinite()) {
        borderGuard.nearestEdgeDistanceMeters.roundToInt().coerceAtLeast(0)
    } else {
        0
    }
    val headline = when {
        borderGuard.isVoidBoundary && borderGuard.isDoubleEdgeCorner ->
            stringResource(FeatureWorldToolsR.string.region_border_guard_void_corner, dirLabel, distanceMeters)

        borderGuard.isVoidBoundary ->
            stringResource(FeatureWorldToolsR.string.region_border_guard_void_edge, dirLabel, distanceMeters)

        borderGuard.isDoubleEdgeCorner ->
            stringResource(FeatureWorldToolsR.string.region_border_guard_corner, dirLabel, distanceMeters)

        else ->
            stringResource(FeatureWorldToolsR.string.region_border_guard_edge, dirLabel, distanceMeters)
    }
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val statusDetail = if (autoSlowTriggered) {
        stringResource(FeatureWorldToolsR.string.region_border_guard_auto_slow_triggered)
    } else {
        stringResource(
            FeatureWorldToolsR.string.region_border_guard_speed_readout,
            LocaleFormatters.formatDecimal(borderGuard.horizontalSpeedMps.coerceAtLeast(0f), decimals = 1, locale = activeLocale),
        )
    }
    val bannerCd = "$headline. $statusDetail"

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = look.chipShape,
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        contentPadding = PaddingValues(
            horizontal = densityTokens.cardPadding,
            vertical = densityTokens.compactSpacing,
        ),
        modifier = modifier
            .semantics { contentDescription = bannerCd }
            .testTag("world_region_border_guard_banner"),
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        val resolvedContentColor = LocalContentColor.current
        val chipAccent = when {
            isCritical -> surfaceCs.error
            borderGuard.riskLevel == RegionBorderRiskLevel.WARNING -> surfaceCs.tertiary
            else -> surfaceCs.secondary
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing.coerceAtLeast(4.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (isCritical) LinkpointIcons.Status.Dangerous else LinkpointIcons.Status.BadgeAlert,
                contentDescription = null,
                tint = resolvedContentColor,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = resolvedContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusDetail,
                    style = MaterialTheme.typography.labelSmall,
                    color = resolvedContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedHudChip(
                label = stringResource(
                    if (autoSlowEnabled) {
                        FeatureWorldToolsR.string.vehicle_cockpit_auto_slow_on
                    } else {
                        FeatureWorldToolsR.string.vehicle_cockpit_auto_slow_off
                    },
                ),
                active = autoSlowEnabled,
                accent = chipAccent,
                allowHairlineTab = false,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onToggleAutoSlow()
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                    .padding(start = densityTokens.compactSpacing)
                    .testTag("world_region_border_guard_auto_slow_toggle"),
            )
        }
    }
}

private fun borderDirectionShortLabel(direction: RegionBorderDirection?): String = when (direction) {
    RegionBorderDirection.NORTH -> "N"
    RegionBorderDirection.SOUTH -> "S"
    RegionBorderDirection.EAST -> "E"
    RegionBorderDirection.WEST -> "W"
    RegionBorderDirection.NORTH_EAST -> "NE"
    RegionBorderDirection.NORTH_WEST -> "NW"
    RegionBorderDirection.SOUTH_EAST -> "SE"
    RegionBorderDirection.SOUTH_WEST -> "SW"
    null -> "—"
}
