package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedHudChip
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.semantics.testTag as semanticsTestTag
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private data class CompassGuidanceChipState(
    val hasActiveTarget: Boolean,
    val isBearingLocked: Boolean,
)

@Composable
fun WorldActiveBeaconHudChip(
    host: ViewerHost,
    beacon: WorldBeacon,
    redactBeaconName: Boolean,
    hideWayfindingLocation: Boolean,
    isCompactPane: Boolean,
    topStartAvailableWidth: Dp,
    minHeight: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    LocalWorldHudTopEssentialsPerfProbe.current?.let { it.activeBeaconChipCompositions++ }
    val cs = MaterialTheme.colorScheme
    val agentPositionState = host.session.agentPosition.collectAsStateWithLifecycle()
    val beaconDistanceMeters by remember(beacon.position, hideWayfindingLocation) {
        derivedStateOf {
            if (hideWayfindingLocation) {
                null
            } else {
                computeActiveBeaconDistanceMeters(
                    agentPosition = agentPositionState.value,
                    beaconPosition = beacon.position,
                )
            }
        }
    }
    val beaconFallbackLabel = stringResource(FeatureWorldToolsR.string.world_world_action_beacon)
    val beaconDisplay = formatActiveBeaconChipDisplay(
        beacon = beacon,
        distanceMeters = beaconDistanceMeters,
        fallbackLabel = beaconFallbackLabel,
        redactName = redactBeaconName,
        hideLocation = hideWayfindingLocation,
    )
    val distanceSuffix = beaconDisplay.distanceMeters?.let { meters ->
        stringResource(FeatureWorldToolsR.string.world_beacon_chip_distance_suffix, meters)
    }
    val beaconClearCd = when {
        beaconDisplay.isFallbackLabel && beaconDisplay.distanceMeters != null -> pluralStringResource(
            FeatureWorldToolsR.plurals.world_beacon_chip_clear_fallback_cd_with_distance,
            beaconDisplay.distanceMeters,
            beaconDisplay.distanceMeters,
        )

        beaconDisplay.isFallbackLabel -> stringResource(FeatureWorldToolsR.string.world_beacon_chip_clear_fallback_cd)

        beaconDisplay.distanceMeters != null -> pluralStringResource(
            FeatureWorldToolsR.plurals.world_beacon_chip_clear_cd_with_distance,
            beaconDisplay.distanceMeters,
            beaconDisplay.label,
            beaconDisplay.distanceMeters,
        )

        else -> stringResource(FeatureWorldToolsR.string.world_beacon_chip_clear_cd, beaconDisplay.label)
    }
    val beaconChipMaxWidth = (
        if (isCompactPane) {
            ACTIVE_BEACON_CHIP_MAX_WIDTH_COMPACT
        } else {
            ACTIVE_BEACON_CHIP_MAX_WIDTH_STANDARD
        }
        )
        .coerceAtMost(topStartAvailableWidth)
        .coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val beaconLook = LocalLinkpointLook.current
    val chipScaleTokens = computeHudChipScaleTokens(
        scale = scale,
        densityTokens = beaconLook.densityTokens,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    ThemedHudChip(
        label = beaconDisplay.label,
        icon = LinkpointIcons.Action.ClearInput,
        active = true,
        accent = cs.tertiary,
        accessibilityLabel = beaconClearCd,
        scale = scale,
        trailingContent = distanceSuffix?.let { suffix ->
            {
                Text(
                    text = suffix,
                    style = chipScaleTokens.scaleTextStyle(MaterialTheme.typography.labelMedium).copy(
                        fontFamily = beaconLook.hudChipLabelFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = LocalContentColor.current,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                    modifier = Modifier.clearAndSetSemantics {
                        semanticsTestTag = "world_clear_beacon_distance"
                    },
                )
            }
        },
        onClick = { host.setActiveBeacon(null) },
        modifier = Modifier
            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = minHeight)
            .widthIn(max = beaconChipMaxWidth)
            .testTag("world_clear_beacon_chip"),
    )
}

@Composable
fun WorldCompassGuidanceHudChip(
    host: ViewerHost,
    hasActiveBeacon: Boolean,
    hideWayfindingLocation: Boolean,
    minHeight: Dp,
    onPerformHaptic: (HapticEffect) -> Unit,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    if (hideWayfindingLocation) return
    LocalWorldHudTopEssentialsPerfProbe.current?.let { it.compassGuidanceChipCompositions++ }
    val guidanceFlow = host.haptics.wayfindingGuidanceState
    val initialCompassState = remember(guidanceFlow) {
        val current = guidanceFlow.value
        CompassGuidanceChipState(
            hasActiveTarget = current.activeTarget != null,
            isBearingLocked = current.isBearingLocked,
        )
    }
    val compassStateFlow = remember(guidanceFlow) {
        guidanceFlow
            .map { state ->
                CompassGuidanceChipState(
                    hasActiveTarget = state.activeTarget != null,
                    isBearingLocked = state.isBearingLocked,
                )
            }
            .distinctUntilChanged()
    }
    val compassState by compassStateFlow.collectAsStateWithLifecycle(initialValue = initialCompassState)
    if (!hasActiveBeacon && !compassState.hasActiveTarget) return
    val wayfindingHapticsEnabled by host.haptics.wayfindingHapticsEnabled.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val compassLocked = wayfindingHapticsEnabled && compassState.isBearingLocked
    val compassLabel = stringResource(
        if (compassLocked) {
            FeatureWorldToolsR.string.world_compass_guidance_chip_locked
        } else {
            FeatureWorldToolsR.string.world_compass_guidance_chip_label
        },
    )
    val compassCd = stringResource(
        when {
            compassLocked -> FeatureWorldToolsR.string.world_compass_guidance_chip_cd_locked
            wayfindingHapticsEnabled -> FeatureWorldToolsR.string.world_compass_guidance_chip_cd_on
            else -> FeatureWorldToolsR.string.world_compass_guidance_chip_cd_off
        },
    )
    ThemedHudChip(
        label = compassLabel,
        icon = if (wayfindingHapticsEnabled) {
            LinkpointIcons.World.Navigation
        } else {
            LinkpointIcons.World.Compass
        },
        checked = wayfindingHapticsEnabled,
        accent = cs.secondary,
        accessibilityLabel = compassCd,
        scale = scale,
        onClick = {
            onPerformHaptic(HapticEffect.CHIP_TAP)
            host.haptics.setWayfindingHapticsEnabled(!wayfindingHapticsEnabled)
        },
        modifier = Modifier
            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = minHeight)
            .testTag("world_compass_guidance_chip"),
    )
}
