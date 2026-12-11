package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.Sky
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip

/**
 * Compact, theme-adapted in-world **Quick-Prefs** drawer (inspired by Firestorm Quick Preferences),
 * directly accessible from the World HUD cockpit bar without leaving the 3D scene or burying
 * daily-driver adjustments inside Settings.
 */
@Composable
fun QuickPrefsDrawer(
    host: ViewerHost,
    cameraRig: CameraRig,
    onCameraChanged: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val movementStyle by host.movementControlStyle.collectAsState()
    val joystickAxisMode by host.joystickHorizontalMode.collectAsState()
    val alwaysRun by host.session.alwaysRun.collectAsState()
    val isFlying by host.session.isFlying.collectAsState()
    val parcelAllowsFly by host.session.parcelAllowsFly.collectAsState()
    val hoverHeight by host.localHoverHeight.collectAsState()
    val drawDistance by host.drawDistanceMeters.collectAsState()
    val maxComplexity by host.maxAvatarComplexity.collectAsState()
    val glowOn by host.glowOn.collectAsState()
    val batterySaver by host.batterySaverEnabled.collectAsState()
    val presenceCfg by host.session.presenceConfig.collectAsState()
    val savedBookmarks by host.cameraBookmarks.collectAsState()
    val phototoolsSky by host.phototoolsSkyState.collectAsState()

    var activeCamPreset by remember { mutableStateOf("Rear") }

    ThemedToolPanel(
        title = "Quick-Prefs",
        subtitle = "Movement · Camera · Lighting · Graphics",
        accentColor = cs.primary,
        onClose = onClose,
        modifier = modifier.testTag("world_quick_prefs_drawer"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Presence quick bar
            ThemedSectionTitle("Presence")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (status in PresenceStatus.entries) {
                    ThemedChip(
                        selected = presenceCfg.status == status,
                        onClick = { host.setPresenceStatus(status) },
                        label = { Text(status.shortLabel) },
                        modifier = Modifier.testTag("quick_prefs_presence_${status.name.lowercase()}"),
                    )
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            // Movement & Touch Joystick controls
            ThemedSectionTitle("Movement & Controls")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (style in MovementControlStyle.entries) {
                    ThemedChip(
                        selected = movementStyle == style,
                        onClick = { host.setMovementControlStyle(style) },
                        label = { Text(style.label) },
                        modifier = Modifier.testTag("quick_prefs_move_${style.name.lowercase()}"),
                    )
                }
            }
            if (movementStyle == MovementControlStyle.JOYSTICK) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (axis in JoystickHorizontalMode.entries) {
                        ThemedChip(
                            selected = joystickAxisMode == axis,
                            onClick = { host.setJoystickHorizontalMode(axis) },
                            label = { Text(axis.label) },
                            modifier = Modifier.testTag("quick_prefs_stick_${axis.name.lowercase()}"),
                        )
                    }
                }
            }

            ThemedSwitchRow(
                title = "Always Run",
                checked = alwaysRun,
                onCheckedChange = { host.session.setAlwaysRun(it) },
                modifier = Modifier.testTag("quick_prefs_always_run"),
            )
            ThemedSwitchRow(
                title = "Flight Mode",
                checked = isFlying,
                onCheckedChange = { host.session.setFlying(it) },
                summary = if (!parcelAllowsFly) "Parcel restricts flying" else null,
                modifier = Modifier.testTag("quick_prefs_fly"),
            )

            // Hover Height with 1-tap reset
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.world_quick_prefs_hover_height, String.format(Locale.US, "%+.2f m", hoverHeight)),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                )
                ThemedButton(
                    onClick = { host.setLocalHoverHeight(0f, syncImmediately = true) },
                    enabled = abs(hoverHeight) > 0.004f,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("quick_prefs_hover_reset"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.world_quick_prefs_reset_0_00m))
                }
            }
            ThemedLabeledSlider(
                label = "Hover Height",
                value = hoverHeight,
                onValueChange = { next ->
                    val snapped = if (abs(next) < 0.015f) 0f else next
                    host.setLocalHoverHeight(snapped)
                },
                valueRange = -0.50f..0.50f,
                unit = SliderValueUnit.METERS,
                valueFormatter = { String.format(Locale.US, "%+.2f m", it) },
                showHeader = false,
                sliderModifier = Modifier.testTag("quick_prefs_hover_slider"),
            )

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            // Camera Presets
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedSectionTitle("Camera Presets")
                ThemedHudChip(
                    label = "Reset",
                    icon = Icons.Filled.RestartAlt,
                    onClick = {
                        cameraRig.resetToDefault(host.session.bodyYawRadians)
                        activeCamPreset = "Behind"
                        onCameraChanged()
                    },
                    modifier = Modifier.testTag("quick_prefs_cam_reset"),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (preset in listOf("Behind", "Front", "Left", "Right", "Overhead", "Mouselook")) {
                    ThemedChip(
                        selected = activeCamPreset == preset,
                        onClick = {
                            activeCamPreset = preset
                            applyQuickCameraPreset(cameraRig, preset, host.session.bodyYawRadians)
                            onCameraChanged()
                        },
                        label = { Text(preset) },
                        modifier = Modifier.testTag("quick_prefs_cam_${preset.lowercase()}"),
                    )
                }
            }
            if (savedBookmarks.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (bookmark in savedBookmarks) {
                        val chipKey = "bookmark:${bookmark.id}"
                        ThemedChip(
                            selected = activeCamPreset == chipKey,
                            onClick = {
                                activeCamPreset = chipKey
                                cameraRig.applyBookmark(bookmark)
                                onCameraChanged()
                            },
                            label = { Text(bookmark.name) },
                            modifier = Modifier.testTag("quick_prefs_bookmark_${bookmark.id}"),
                        )
                    }
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            // EEP Sky Quick Presets
            ThemedSectionTitle("Sky & Lighting")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (preset in listOf("Region", "Midday", "Golden Hour", "Portrait", "Sunset", "Midnight")) {
                    ThemedChip(
                        selected = phototoolsSky.activePreset == preset,
                        onClick = {
                            applyQuickSkyPreset(host, preset)
                        },
                        label = { Text(preset) },
                        modifier = Modifier.testTag("quick_prefs_sky_${preset.lowercase().replace(' ', '_')}"),
                    )
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            // Graphics & Performance Sliders
            ThemedSectionTitle("Graphics & Performance")
            ThemedLabeledSlider(
                label = "Draw Distance",
                value = drawDistance,
                onValueChange = { host.setDrawDistanceMeters(it) },
                valueRange = 64f..256f,
                unit = SliderValueUnit.METERS,
                valueFormatter = { "${it.roundToInt()} m" },
                sliderModifier = Modifier.testTag("quick_prefs_draw_distance"),
            )
            ThemedLabeledSlider(
                label = "Max Avatar Complexity",
                value = maxComplexity.toFloat(),
                onValueChange = { host.setMaxAvatarComplexity((it / 5_000f).roundToInt() * 5_000) },
                valueRange = 20_000f..350_000f,
                unit = SliderValueUnit.INTEGER,
                valueFormatter = { "${(it / 1_000f).roundToInt()}k ARC" },
                sliderModifier = Modifier.testTag("quick_prefs_max_complexity"),
            )
            ThemedSwitchRow(
                title = "Glow / Bloom",
                checked = glowOn,
                onCheckedChange = host::setGlowOn,
                modifier = Modifier.testTag("quick_prefs_glow"),
            )
            ThemedSwitchRow(
                title = "Battery Saver (30 FPS)",
                checked = batterySaver,
                onCheckedChange = host::setBatterySaverEnabled,
                modifier = Modifier.testTag("quick_prefs_battery_saver"),
            )
        }
    }
}

private fun applyQuickCameraPreset(rig: CameraRig, preset: String, avatarYaw: Float) {
    when (preset) {
        "Behind", "Rear" -> rig.snapToPreset(CameraSnapPreset.BEHIND, avatarYaw)
        "Front" -> rig.snapToPreset(CameraSnapPreset.FRONT, avatarYaw)
        "Left", "Side" -> rig.snapToPreset(CameraSnapPreset.LEFT, avatarYaw)
        "Right" -> rig.snapToPreset(CameraSnapPreset.RIGHT, avatarYaw)
        "Overhead" -> rig.snapToPreset(CameraSnapPreset.OVERHEAD, avatarYaw)
        "Mouselook" -> {
            if (rig.mode != CameraMode.MOUSELOOK) {
                rig.yaw = CameraRig.wrapAngle(avatarYaw)
                rig.toggleMouselook()
            }
        }
    }
}

private fun applyQuickSkyPreset(host: ViewerHost, preset: String) {
    when (preset) {
        "Region" -> {
            host.setPhototoolsSkyPreset("Region")
            host.session.clearFixedEnvironment()
        }
        "Midday" -> {
            host.setPhototoolsSkyPreset("Midday", azimuthDeg = 20f, elevationDeg = 76f)
            host.session.setFixedEnvironment(
                buildPhototoolsSky(
                    base = Env.DEFAULT_SKY,
                    azimuthDeg = 20.0,
                    elevationDeg = 76.0,
                    sunlight = doubleArrayOf(0.95, 0.96, 1.0),
                    ambient = doubleArrayOf(0.32, 0.34, 0.38),
                    blueHorizon = doubleArrayOf(0.45, 0.56, 0.78),
                    blueDensity = doubleArrayOf(0.22, 0.48, 0.84),
                    hazeHorizon = 0.14,
                    starBrightness = 0.0,
                ),
                Env.DEFAULT_WATER,
            )
        }
        "Golden Hour" -> {
            host.setPhototoolsSkyPreset("Golden Hour", azimuthDeg = 245f, elevationDeg = 18f)
            host.session.setFixedEnvironment(
                buildPhototoolsSky(
                    base = Env.DEFAULT_SKY,
                    azimuthDeg = 245.0,
                    elevationDeg = 18.0,
                    sunlight = doubleArrayOf(1.0, 0.72, 0.42),
                    ambient = doubleArrayOf(0.28, 0.22, 0.20),
                    blueHorizon = doubleArrayOf(0.88, 0.55, 0.34),
                    blueDensity = doubleArrayOf(0.32, 0.42, 0.64),
                    hazeHorizon = 0.34,
                    starBrightness = 20.0,
                ),
                Env.DEFAULT_WATER,
            )
        }
        "Portrait" -> {
            host.setPhototoolsSkyPreset("Portrait", azimuthDeg = 42f, elevationDeg = 52f)
            host.session.setFixedEnvironment(
                buildPortraitCalWlSky(),
                Env.DEFAULT_WATER,
            )
        }
        "Sunset" -> {
            host.setPhototoolsSkyPreset("Sunset", azimuthDeg = 265f, elevationDeg = 6f)
            host.session.setFixedEnvironment(
                buildPhototoolsSky(
                    base = Env.DEFAULT_SKY,
                    azimuthDeg = 265.0,
                    elevationDeg = 6.0,
                    sunlight = doubleArrayOf(0.98, 0.44, 0.24),
                    ambient = doubleArrayOf(0.22, 0.16, 0.22),
                    blueHorizon = doubleArrayOf(0.84, 0.34, 0.28),
                    blueDensity = doubleArrayOf(0.22, 0.24, 0.48),
                    hazeHorizon = 0.46,
                    starBrightness = 120.0,
                ),
                Env.DEFAULT_WATER,
            )
        }
        "Midnight" -> {
            host.setPhototoolsSkyPreset("Midnight", azimuthDeg = 180f, elevationDeg = -28f)
            host.session.setFixedEnvironment(
                buildPhototoolsSky(
                    base = Env.DEFAULT_SKY,
                    azimuthDeg = 180.0,
                    elevationDeg = -28.0,
                    sunlight = doubleArrayOf(0.08, 0.10, 0.16),
                    ambient = doubleArrayOf(0.08, 0.10, 0.16),
                    blueHorizon = doubleArrayOf(0.06, 0.09, 0.18),
                    blueDensity = doubleArrayOf(0.04, 0.07, 0.16),
                    hazeHorizon = 0.20,
                    starBrightness = 500.0,
                ),
                Env.DEFAULT_WATER,
            )
        }
    }
}

/** Soft, even, shadow-flattering avatar portrait lighting (CalWL-inspired). */
private fun buildPortraitCalWlSky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 42.0,
    elevationDeg = 52.0,
    sunlight = doubleArrayOf(0.92, 0.91, 0.90),
    ambient = doubleArrayOf(0.56, 0.56, 0.58),
    blueHorizon = doubleArrayOf(0.62, 0.72, 0.86),
    blueDensity = doubleArrayOf(0.28, 0.46, 0.72),
    hazeHorizon = 0.12,
    starBrightness = 0.0,
)
