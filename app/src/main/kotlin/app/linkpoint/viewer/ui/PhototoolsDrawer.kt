package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PanoramaPhotosphere
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException

import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Tune
import app.linkpoint.viewer.ui.components.ThemedChip

/**
 * **Phototools Studio** floating/docked drawer offering live EEP sky presets, sun azimuth &
 * elevation sliders, FOV & camera mode controls, camera bookmarks, 2D JPEG/PNG snapshots,
 * direct SL Inventory snapshot upload, and 360-degree equirectangular panoramic snapshots (`GPano` XMP).
 * Adapts to all 6+ Layout Packs.
 */
@Composable
fun PhototoolsDrawer(
    host: ViewerHost,
    cameraRig: CameraRig?,
    capturing: Boolean = false,
    captureStatus: String? = null,
    selectedFormat: SnapshotFormat = SnapshotFormat.JPEG,
    selectedResolution: SnapshotResolution = SnapshotResolution.NATIVE,
    onSelectFormat: (SnapshotFormat) -> Unit = {},
    onSelectResolution: (SnapshotResolution) -> Unit = {},
    onCapture2d: () -> Unit = {},
    onUploadSnapshotToSl: () -> Unit = {},
    onCapture360: () -> Unit = {},
    onOpenEepEditor: () -> Unit = {},
    onHideHud: () -> Unit = {},
    onCameraChanged: () -> Unit = {},
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val bookmarks by host.cameraBookmarks.collectAsState()
    val auroraSettings by host.auroraSettings.collectAsState()
    val weatherSettings by host.weatherSettings.collectAsState()
    val cinematicLook by host.cinematicLook.collectAsState()
    val skyState by host.phototoolsSkyState.collectAsState()
    val renderBackendStatus by host.renderBackendStatus.collectAsState()
    val backendCap = remember(renderBackendStatus) {
        resolveRenderBackendCapabilities(renderBackendStatus)
    }
    val glowOn by host.glowOn.collectAsState()
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val cs = MaterialTheme.colorScheme

    var fovDeg by remember(cameraRig) { mutableFloatStateOf(cameraRig?.fovDegrees ?: 60f) }
    var rollDeg by remember(cameraRig) { mutableFloatStateOf(cameraRig?.rollDegrees ?: 0f) }
    var camMode by remember(cameraRig) { mutableStateOf(cameraRig?.mode ?: CameraMode.ORBIT) }

    fun applyCustomSun(azimuthDeg: Float, elevationDeg: Float, base: Sky = Env.DEFAULT_SKY) {
        val sky = buildPhototoolsSky(
            base = base,
            azimuthDeg = azimuthDeg.toDouble(),
            elevationDeg = elevationDeg.toDouble(),
        )
        host.session.setFixedEnvironment(sky, Env.DEFAULT_WATER)
    }

    ThemedToolPanel(
        title = "Phototools Studio",
        subtitle = captureStatus ?: "EEP Lighting · Camera Rig · 2D & 360° Snapshots",
        accentColor = cs.secondary,
        onClose = onClose,
        modifier = modifier.testTag("phototools_drawer"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Snapshot capture actions
            ThemedSectionTitle("Capture & Export")
            if (!captureStatus.isNullOrBlank()) {
                Text(
                    text = captureStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SnapshotFormat.entries.forEach { fmt ->
                        ThemedChip(
                            selected = selectedFormat == fmt,
                            onClick = { onSelectFormat(fmt) },
                            label = { Text(fmt.label) },
                            modifier = Modifier.testTag("phototools_fmt_${fmt.name.lowercase()}"),
                        )
                    }
                }
                Row(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SnapshotResolution.entries.forEach { res ->
                        ThemedChip(
                            selected = selectedResolution == res,
                            onClick = { onSelectResolution(res) },
                            label = { Text(res.label) },
                            modifier = Modifier.testTag("phototools_res_${res.name.lowercase()}"),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedHudChip(
                    label = stringResource(
                        if (capturing) R.string.phototools_action_saving else R.string.phototools_action_2d_photo,
                    ),
                    icon = Icons.Filled.CameraAlt,
                    active = true,
                    onClick = { if (!capturing) onCapture2d() },
                    modifier = Modifier.weight(1f).testTag("phototools_capture_2d"),
                )
                ThemedHudChip(
                    label = stringResource(
                        if (capturing) R.string.phototools_action_stitching else R.string.phototools_action_360_pano,
                    ),
                    icon = Icons.Filled.PanoramaPhotosphere,
                    active = true,
                    accent = cs.tertiary,
                    onClick = { if (!capturing) onCapture360() },
                    modifier = Modifier.weight(1f).testTag("phototools_capture_360"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedHudChip(
                    label = stringResource(
                        if (capturing) R.string.phototools_action_uploading else R.string.phototools_action_upload_sl,
                    ),
                    icon = Icons.Filled.CloudUpload,
                    onClick = { if (!capturing) onUploadSnapshotToSl() },
                    modifier = Modifier.weight(1f).testTag("phototools_upload_sl"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.phototools_action_hide_hud),
                    icon = Icons.Filled.VisibilityOff,
                    onClick = onHideHud,
                    modifier = Modifier.weight(1f).testTag("phototools_hide_hud"),
                )
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            // Live EEP Sky Presets & Sun Positioning
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedSectionTitle("EEP Sky & Lighting")
                ThemedHudChip(
                    label = stringResource(
                        if (envLockedByRlva) R.string.phototools_action_locked_rlva else R.string.phototools_action_full_eep_studio,
                    ),
                    icon = Icons.Filled.Tune,
                    active = !envLockedByRlva,
                    onClick = { if (!envLockedByRlva) onOpenEepEditor() },
                    modifier = Modifier.testTag("phototools_open_eep_studio"),
                )
            }
            if (envLockedByRlva) {
                Text(
                    text = stringResource(R.string.world_phototools_sky_env_locked_rlva),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.tertiary,
                    modifier = Modifier.testTag("phototools_rlva_env_locked"),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (preset in listOf("Region", "Midday", "Golden Hour", "Sunset", "Midnight")) {
                    ThemedChip(
                        selected = skyState.activePreset == preset,
                        enabled = !envLockedByRlva,
                        onClick = {
                            if (envLockedByRlva) return@ThemedChip
                            when (preset) {
                                "Region" -> {
                                    host.setPhototoolsSkyPreset("Region")
                                    host.session.clearFixedEnvironment()
                                }
                                "Midday" -> {
                                    host.setPhototoolsSkyPreset("Midday", azimuthDeg = 20f, elevationDeg = 76f)
                                    host.session.setFixedEnvironment(middaySky(), Env.DEFAULT_WATER)
                                }
                                "Golden Hour" -> {
                                    host.setPhototoolsSkyPreset("Golden Hour", azimuthDeg = 245f, elevationDeg = 18f)
                                    host.session.setFixedEnvironment(goldenHourSky(), Env.DEFAULT_WATER)
                                }
                                "Sunset" -> {
                                    host.setPhototoolsSkyPreset("Sunset", azimuthDeg = 265f, elevationDeg = 6f)
                                    host.session.setFixedEnvironment(sunsetSky(), Env.DEFAULT_WATER)
                                }
                                "Midnight" -> {
                                    host.setPhototoolsSkyPreset("Midnight", azimuthDeg = 180f, elevationDeg = -28f)
                                    host.session.setFixedEnvironment(midnightSky(), Env.DEFAULT_WATER)
                                }
                            }
                        },
                        label = { Text(preset) },
                        modifier = Modifier.testTag("phototools_eep_${preset.lowercase().replace(' ', '_')}"),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_phototools_sun_azimuth),
                    value = skyState.sunAzimuthDeg,
                    enabled = !envLockedByRlva,
                    onValueChange = {
                        if (envLockedByRlva) return@ThemedLabeledSlider
                        host.setPhototoolsSkyPreset("Custom", azimuthDeg = it, elevationDeg = skyState.sunElevationDeg)
                        applyCustomSun(it, skyState.sunElevationDeg)
                    },
                    valueRange = 0f..360f,
                    unit = SliderValueUnit.DEGREES,
                    sliderModifier = Modifier.testTag("phototools_sun_azimuth"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_phototools_sun_elevation),
                    value = skyState.sunElevationDeg,
                    enabled = !envLockedByRlva,
                    onValueChange = {
                        if (envLockedByRlva) return@ThemedLabeledSlider
                        host.setPhototoolsSkyPreset("Custom", azimuthDeg = skyState.sunAzimuthDeg, elevationDeg = it)
                        applyCustomSun(skyState.sunAzimuthDeg, it)
                    },
                    valueRange = -35f..88f,
                    unit = SliderValueUnit.DEGREES,
                    sliderModifier = Modifier.testTag("phototools_sun_elevation"),
                )
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            ThemedSectionTitle(stringResource(R.string.world_phototools_atmosphere_aurora))
            ThemedChip(
                selected = auroraSettings.skyAuroraForcePreview,
                onClick = { host.setAuroraSkyForcePreview(!auroraSettings.skyAuroraForcePreview) },
                label = { Text(stringResource(R.string.world_phototools_force_sky_aurora_preview)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("phototools_aurora_preview"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_god_rays),
                value = auroraSettings.godRaysIntensity,
                onValueChange = {
                    if (!auroraSettings.godRaysEnabled && it > 0.01f) {
                        host.setAuroraGodRaysEnabled(true)
                    }
                    host.setAuroraGodRaysIntensity(it)
                },
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("phototools_god_rays_slider"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_sky_aurora),
                value = auroraSettings.skyAuroraIntensity,
                onValueChange = {
                    if (!auroraSettings.skyAuroraEnabled && it > 0.01f) {
                        host.setAuroraSkyEnabled(true)
                    }
                    host.setAuroraSkyIntensity(it)
                },
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("phototools_aurora_intensity"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_fog_density),
                value = auroraSettings.fogDensityMultiplier,
                onValueChange = host::setAuroraFogDensityMultiplier,
                valueRange = 0f..2f,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("phototools_fog_density"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_phototools_bloom_strength),
                value = auroraSettings.bloomStrength,
                onValueChange = host::setAuroraBloomStrength,
                valueRange = 0f..1.5f,
                enabled = glowOn,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("phototools_bloom_strength"),
            )

            if (backendCap.phototoolsGlesNotice != null) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = cs.surfaceContainerLow.copy(alpha = 0.85f),
                    contentColor = cs.onSurfaceVariant,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("phototools_gles_notice"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = cs.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.world_phototools_gles_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }

            val weatherEnabled = backendCap.auroraWeatherEnabled
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (weatherEnabled) 1f else 0.55f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedSectionTitle(stringResource(R.string.world_phototools_aurora_dynamic_weather))
                    backendCap.auroraWeatherBadge?.let { BackendCapabilityBadge(it) }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (preset in WeatherPreset.entries) {
                        ThemedChip(
                            selected = weatherSettings.preset == preset,
                            enabled = weatherEnabled,
                            onClick = { if (weatherEnabled) host.setWeatherPreset(preset) },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("phototools_weather_${preset.name.lowercase()}"),
                        )
                    }
                }
                if (weatherSettings.preset != WeatherPreset.CLEAR) {
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_phototools_precipitation_intensity),
                        value = weatherSettings.intensity,
                        enabled = weatherEnabled,
                        onValueChange = { if (weatherEnabled) host.updateWeatherSettings(weatherSettings.copy(intensity = it)) },
                        valueRange = 0f..1f,
                        unit = SliderValueUnit.PERCENT,
                        sliderModifier = Modifier.testTag("phototools_weather_intensity"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_phototools_wind_strength),
                        value = weatherSettings.windSpeed,
                        enabled = weatherEnabled,
                        onValueChange = { if (weatherEnabled) host.updateWeatherSettings(weatherSettings.copy(windSpeed = it)) },
                        valueRange = 0f..1f,
                        unit = SliderValueUnit.PERCENT,
                        sliderModifier = Modifier.testTag("phototools_weather_wind"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_phototools_lightning_activity),
                        value = weatherSettings.lightningFrequency,
                        enabled = weatherEnabled,
                        onValueChange = { if (weatherEnabled) host.updateWeatherSettings(weatherSettings.copy(lightningFrequency = it)) },
                        valueRange = 0f..1f,
                        unit = SliderValueUnit.PERCENT,
                        sliderModifier = Modifier.testTag("phototools_weather_lightning"),
                    )
                    ThemedSwitchRow(
                        title = "Indoor Roof Shelter Culling",
                        summary = "Hide precipitation under solid ceilings and underwater",
                        checked = weatherSettings.shelterCullingEnabled,
                        enabled = weatherEnabled,
                        onCheckedChange = {
                            if (weatherEnabled) {
                                host.updateWeatherSettings(weatherSettings.copy(shelterCullingEnabled = it))
                            }
                        },
                        modifier = Modifier.testTag("phototools_weather_shelter"),
                    )
                }
            }

            val cinematicEnabled = backendCap.cinematicLookEnabled
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (cinematicEnabled) 1f else 0.55f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedSectionTitle(stringResource(R.string.world_phototools_cinematic_look_studio))
                        backendCap.cinematicLookBadge?.let { BackendCapabilityBadge(it) }
                    }
                    ThemedHudChip(
                        label = stringResource(R.string.world_phototools_reset_look),
                        icon = Icons.Filled.RestartAlt,
                        enabled = cinematicEnabled,
                        onClick = { if (cinematicEnabled) host.resetCinematicLook() },
                        modifier = Modifier.testTag("phototools_reset_cinematic"),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (filter in PhotoLookFilter.entries) {
                        ThemedChip(
                            selected = cinematicLook.lookFilter == filter,
                            enabled = cinematicEnabled,
                            onClick = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(lookFilter = filter)) },
                            label = { Text(filter.label) },
                            modifier = Modifier.testTag("phototools_look_${filter.name.lowercase()}"),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (tm in ToneMapperCurve.entries) {
                        ThemedChip(
                            selected = cinematicLook.toneMapper == tm,
                            enabled = cinematicEnabled,
                            onClick = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(toneMapper = tm)) },
                            label = { Text(stringResource(R.string.world_phototools_tone, tm.label)) },
                            modifier = Modifier.testTag("phototools_tone_${tm.name.lowercase()}"),
                        )
                    }
                }
                ThemedLabeledSlider(
                    label = "Exposure",
                    value = cinematicLook.exposureEv,
                    enabled = cinematicEnabled,
                    onValueChange = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(exposureEv = it)) },
                    valueRange = -2.0f..2.0f,
                    valueFormatter = { v -> "%+.2f EV".format(v) },
                    sliderModifier = Modifier.testTag("phototools_exposure"),
                )
                ThemedLabeledSlider(
                    label = "Contrast",
                    value = cinematicLook.contrast,
                    enabled = cinematicEnabled,
                    onValueChange = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(contrast = it)) },
                    valueRange = 0.5f..1.6f,
                    unit = SliderValueUnit.MULTIPLIER,
                    sliderModifier = Modifier.testTag("phototools_contrast"),
                )
                ThemedLabeledSlider(
                    label = "Saturation",
                    value = cinematicLook.saturation,
                    enabled = cinematicEnabled,
                    onValueChange = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(saturation = it)) },
                    valueRange = 0f..1.8f,
                    unit = SliderValueUnit.MULTIPLIER,
                    sliderModifier = Modifier.testTag("phototools_saturation"),
                )
                ThemedSwitchRow(
                    title = "Depth of Field (Bokeh)",
                    summary = "Real-time Filament lens blur for portraits",
                    checked = cinematicLook.dofEnabled,
                    enabled = cinematicEnabled,
                    onCheckedChange = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(dofEnabled = it)) },
                    modifier = Modifier.testTag("phototools_dof_switch"),
                )
                if (cinematicLook.dofEnabled) {
                    ThemedLabeledSlider(
                        label = "Focus Distance",
                        value = cinematicLook.dofFocusDistanceMeters,
                        enabled = cinematicEnabled,
                        onValueChange = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(dofFocusDistanceMeters = it)) },
                        valueRange = 0.8f..40f,
                        unit = SliderValueUnit.METERS,
                        sliderModifier = Modifier.testTag("phototools_dof_focus"),
                    )
                    ThemedLabeledSlider(
                        label = "Aperture (f-stop)",
                        value = cinematicLook.dofApertureFStop,
                        enabled = cinematicEnabled,
                        onValueChange = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(dofApertureFStop = it)) },
                        valueRange = 1.4f..11f,
                        valueFormatter = { v -> "f/%.1f".format(v) },
                        sliderModifier = Modifier.testTag("phototools_dof_aperture"),
                    )
                }
                ThemedSwitchRow(
                    title = "Isolate Self Avatar Only",
                    summary = "Hide other avatars for clean studio portraits",
                    checked = cinematicLook.isolateSelfOnly,
                    enabled = cinematicEnabled,
                    onCheckedChange = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(isolateSelfOnly = it)) },
                    modifier = Modifier.testTag("phototools_isolate_self"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (backdrop in StudioBackdropMode.entries) {
                        ThemedChip(
                            selected = cinematicLook.studioBackdrop == backdrop,
                            enabled = cinematicEnabled,
                            onClick = { if (cinematicEnabled) host.updateCinematicLook(cinematicLook.copy(studioBackdrop = backdrop)) },
                            label = { Text(backdrop.label) },
                            modifier = Modifier.testTag("phototools_backdrop_${backdrop.name.lowercase()}"),
                        )
                    }
                }
            }

            if (cameraRig != null) {
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                ThemedSectionTitle("Camera Lens & Rig")

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (m in CameraMode.entries) {
                        ThemedChip(
                            selected = camMode == m,
                            onClick = {
                                camMode = m
                                cameraRig.mode = m
                                onCameraChanged()
                            },
                            label = { Text(m.label) },
                            modifier = Modifier.testTag("phototools_cam_${m.name.lowercase()}"),
                        )
                    }
                }

                ThemedLabeledSlider(
                    label = stringResource(R.string.world_phototools_fov),
                    value = fovDeg,
                    onValueChange = {
                        fovDeg = it
                        cameraRig.fovDegrees = it
                        onCameraChanged()
                    },
                    valueRange = CameraRig.MIN_FOV_DEGREES..CameraRig.MAX_FOV_DEGREES,
                    unit = SliderValueUnit.DEGREES,
                    sliderModifier = Modifier.testTag("phototools_fov_slider"),
                )

                ThemedLabeledSlider(
                    label = stringResource(R.string.world_phototools_camera_roll),
                    value = rollDeg,
                    onValueChange = {
                        val clamped = it.coerceIn(CameraRig.MIN_ROLL_DEGREES, CameraRig.MAX_ROLL_DEGREES)
                        rollDeg = clamped
                        cameraRig.rollDegrees = clamped
                        onCameraChanged()
                    },
                    valueRange = CameraRig.MIN_ROLL_DEGREES..CameraRig.MAX_ROLL_DEGREES,
                    unit = SliderValueUnit.DEGREES,
                    valueFormatter = { v -> formatSignedDegrees(v) },
                    sliderModifier = Modifier.testTag("phototools_roll_slider"),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ThemedHudChip(
                        label = stringResource(R.string.world_phototools_save_preset),
                        icon = Icons.Filled.BookmarkAdd,
                        onClick = {
                            val idx = bookmarks.size + 1
                            host.addCameraBookmark(
                                CameraBookmark(
                                    id = UUID.randomUUID().toString(),
                                    name = "Shot #$idx (${fovDeg.roundToInt()}°, ${formatSignedDegrees(rollDeg)})",
                                    yaw = cameraRig.yaw,
                                    pitch = cameraRig.pitch,
                                    distance = cameraRig.distance,
                                    fovDegrees = cameraRig.fovDegrees,
                                    mode = cameraRig.mode,
                                    focusTarget = cameraRig.focusTarget,
                                    freeOffset = cameraRig.freeOffset,
                                    rollDegrees = cameraRig.rollDegrees,
                                ),
                            )
                        },
                        modifier = Modifier.weight(1f).testTag("phototools_save_bookmark"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.world_phototools_reset_cam),
                        icon = Icons.Filled.RestartAlt,
                        onClick = {
                            cameraRig.resetToDefault(host.session.bodyYawRadians)
                            cameraRig.fovDegrees = 60f
                            cameraRig.rollDegrees = 0f
                            fovDeg = 60f
                            rollDeg = 0f
                            camMode = cameraRig.mode
                            onCameraChanged()
                        },
                        modifier = Modifier.testTag("phototools_reset_cam"),
                    )
                }

                if (bookmarks.isNotEmpty()) {
                    ThemedSectionTitle(stringResource(R.string.world_phototools_saved_camera_presets))
                    for (b in bookmarks) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ThemedHudChip(
                                label = b.name,
                                onClick = {
                                    cameraRig.applyBookmark(b)
                                    fovDeg = cameraRig.fovDegrees
                                    rollDeg = cameraRig.rollDegrees
                                    camMode = cameraRig.mode
                                    onCameraChanged()
                                },
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { host.removeCameraBookmark(b.name) },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete preset", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

private fun formatSignedDegrees(value: Float): String {
    val rounded = value.roundToInt()
    return if (rounded > 0) "+${rounded}°" else "${rounded}°"
}

internal fun buildPhototoolsSky(
    base: Sky,
    azimuthDeg: Double,
    elevationDeg: Double,
    sunlight: DoubleArray = base.sunlightColor,
    ambient: DoubleArray = base.ambient,
    blueHorizon: DoubleArray = base.blueHorizon,
    blueDensity: DoubleArray = base.blueDensity,
    hazeHorizon: Double = base.hazeHorizon,
    starBrightness: Double = base.starBrightness,
): Sky {
    val sunQ = Env.convertAzimuthAltitudeToQuat(Math.toRadians(azimuthDeg), Math.toRadians(elevationDeg))
    val moonQ = Env.convertAzimuthAltitudeToQuat(Math.toRadians(azimuthDeg + 180.0), Math.toRadians(-elevationDeg))
    return Sky(
        sunlightColor = sunlight,
        ambient = ambient,
        blueHorizon = blueHorizon,
        blueDensity = blueDensity,
        hazeHorizon = hazeHorizon,
        hazeDensity = base.hazeDensity,
        densityMultiplier = base.densityMultiplier,
        distanceMultiplier = base.distanceMultiplier,
        maxY = base.maxY,
        glow = base.glow,
        cloudShadow = base.cloudShadow,
        gamma = base.gamma,
        sunRotation = sunQ,
        moonRotation = moonQ,
        moonBrightness = base.moonBrightness,
        starBrightness = starBrightness,
        sunScale = base.sunScale,
        moonScale = base.moonScale,
        cloudColor = base.cloudColor,
        cloudPosDensity1 = base.cloudPosDensity1,
        cloudPosDensity2 = base.cloudPosDensity2,
        cloudScale = base.cloudScale,
        cloudScrollRate = base.cloudScrollRate,
        cloudVariance = base.cloudVariance,
        cloudId = base.cloudId,
        bloomId = base.bloomId,
        sunId = base.sunId,
        moonId = base.moonId,
        moistureLevel = base.moistureLevel,
        dropletRadius = base.dropletRadius,
        iceLevel = base.iceLevel,
        rainbowId = base.rainbowId,
        haloId = base.haloId,
        reflectionProbeAmbiance = base.reflectionProbeAmbiance,
    )
}

private fun middaySky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 20.0,
    elevationDeg = 76.0,
    sunlight = doubleArrayOf(0.95, 0.96, 1.0),
    ambient = doubleArrayOf(0.32, 0.34, 0.38),
    blueHorizon = doubleArrayOf(0.45, 0.56, 0.78),
    blueDensity = doubleArrayOf(0.22, 0.48, 0.84),
    hazeHorizon = 0.14,
    starBrightness = 0.0,
)

private fun goldenHourSky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 245.0,
    elevationDeg = 18.0,
    sunlight = doubleArrayOf(1.0, 0.72, 0.42),
    ambient = doubleArrayOf(0.28, 0.22, 0.20),
    blueHorizon = doubleArrayOf(0.88, 0.55, 0.34),
    blueDensity = doubleArrayOf(0.32, 0.42, 0.64),
    hazeHorizon = 0.34,
    starBrightness = 20.0,
)

private fun sunsetSky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 265.0,
    elevationDeg = 6.0,
    sunlight = doubleArrayOf(0.98, 0.44, 0.24),
    ambient = doubleArrayOf(0.22, 0.16, 0.22),
    blueHorizon = doubleArrayOf(0.84, 0.34, 0.28),
    blueDensity = doubleArrayOf(0.22, 0.24, 0.48),
    hazeHorizon = 0.46,
    starBrightness = 120.0,
)

private fun midnightSky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 180.0,
    elevationDeg = -28.0,
    sunlight = doubleArrayOf(0.08, 0.10, 0.16),
    ambient = doubleArrayOf(0.08, 0.10, 0.16),
    blueHorizon = doubleArrayOf(0.06, 0.09, 0.18),
    blueDensity = doubleArrayOf(0.04, 0.07, 0.16),
    hazeHorizon = 0.20,
    starBrightness = 500.0,
)

internal fun canOpenEepEditor(
    rlvaEnabled: Boolean,
    canSetEnvironment: Boolean,
): Boolean = !rlvaEnabled || canSetEnvironment

internal suspend fun runPhototools2dSnapshot(
    format: SnapshotFormat,
    resolution: SnapshotResolution,
    saveSnapshot: suspend (SnapshotFormat, SnapshotResolution) -> String?,
    onCapturingChanged: (Boolean) -> Unit,
    onHaptic: (HapticEffect) -> Unit,
    onStatus: (String) -> Unit,
    statusCapturing: String,
    statusSaved: (String) -> String,
    statusFailed: String,
) {
    onCapturingChanged(true)
    onStatus(statusCapturing)
    try {
        val saved = saveSnapshot(format, resolution)
        onHaptic(if (saved != null) HapticEffect.CONFIRM else HapticEffect.REJECT)
        onStatus(if (saved != null) statusSaved(saved) else statusFailed)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        onHaptic(HapticEffect.REJECT)
        onStatus(statusFailed)
    } finally {
        onCapturingChanged(false)
    }
}

internal suspend fun runPhototoolsUploadSnapshot(
    format: SnapshotFormat,
    resolution: SnapshotResolution,
    captureBytes: suspend (SnapshotFormat, SnapshotResolution) -> ByteArray?,
    uploadTexture: suspend (String, ByteArray) -> UUID,
    assetNameFactory: () -> String,
    onCapturingChanged: (Boolean) -> Unit,
    onHaptic: (HapticEffect) -> Unit,
    onStatus: (String) -> Unit,
    statusUploading: String,
    statusCaptureFailed: String,
    statusUploaded: (UUID) -> String,
    statusUploadFailed: (String) -> String,
    unknownError: String,
) {
    onCapturingChanged(true)
    onStatus(statusUploading)
    try {
        val bytes = captureBytes(format, resolution)
        if (bytes == null) {
            onHaptic(HapticEffect.REJECT)
            onStatus(statusCaptureFailed)
            return
        }
        val assetId = uploadTexture(assetNameFactory(), bytes)
        onHaptic(HapticEffect.CONFIRM)
        onStatus(statusUploaded(assetId))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onHaptic(HapticEffect.REJECT)
        val reason = e.message?.takeIf { it.isNotBlank() } ?: unknownError
        onStatus(statusUploadFailed(reason))
    } finally {
        onCapturingChanged(false)
    }
}
