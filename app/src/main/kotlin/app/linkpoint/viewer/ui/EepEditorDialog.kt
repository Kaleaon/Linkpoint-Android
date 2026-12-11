package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Water
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private enum class EepTab(val label: String) { SKY("Sky"), WATER("Water"), DAY_CYCLE("Day Cycle") }

/**
 * Full EEP Environment Editor supporting Sky, Water, and Day Cycle tuning, live local preview,
 * Parcel/Region `ExtEnvironment` apply/reset, and saving EEP Settings assets to Inventory.
 */
@Composable
fun EepEditorDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val parcel by host.session.parcel.collectAsState()
    val currentSample = remember { host.session.environment.value.sample(System.currentTimeMillis() / 1000.0) }

    var activeTab by remember { mutableStateOf(EepTab.SKY) }
    var working by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var assetName by remember { mutableStateOf("Linkpoint Environment") }

    // Sky parameters initialized from active sample
    val initSun = remember { EnvironmentSerializer.quatToAzimuthAltitudeDeg(currentSample.sky.sunRotation) }
    var sunAzimuth by remember { mutableFloatStateOf(initSun.first) }
    var sunElevation by remember { mutableFloatStateOf(initSun.second) }
    var sunlightR by remember { mutableFloatStateOf(currentSample.sky.sunlightColor[0].toFloat().coerceIn(0f, 1.5f)) }
    var sunlightG by remember { mutableFloatStateOf(currentSample.sky.sunlightColor[1].toFloat().coerceIn(0f, 1.5f)) }
    var sunlightB by remember { mutableFloatStateOf(currentSample.sky.sunlightColor[2].toFloat().coerceIn(0f, 1.5f)) }
    var ambientLevel by remember { mutableFloatStateOf(currentSample.sky.ambient[0].toFloat().coerceIn(0f, 1f)) }
    var blueHorizonR by remember { mutableFloatStateOf(currentSample.sky.blueHorizon[0].toFloat().coerceIn(0f, 1.2f)) }
    var blueHorizonG by remember { mutableFloatStateOf(currentSample.sky.blueHorizon[1].toFloat().coerceIn(0f, 1.2f)) }
    var blueHorizonB by remember { mutableFloatStateOf(currentSample.sky.blueHorizon[2].toFloat().coerceIn(0f, 1.2f)) }
    var hazeHorizon by remember { mutableFloatStateOf(currentSample.sky.hazeHorizon.toFloat().coerceIn(0f, 2f)) }
    var hazeDensity by remember { mutableFloatStateOf(currentSample.sky.hazeDensity.toFloat().coerceIn(0f, 3f)) }
    var cloudShadow by remember { mutableFloatStateOf(currentSample.sky.cloudShadow.toFloat().coerceIn(0f, 1f)) }
    var cloudScale by remember { mutableFloatStateOf(currentSample.sky.cloudScale.toFloat().coerceIn(0.1f, 3f)) }
    var starBrightness by remember { mutableFloatStateOf(currentSample.sky.starBrightness.toFloat().coerceIn(0f, 500f)) }
    var moonBrightness by remember { mutableFloatStateOf(currentSample.sky.moonBrightness.toFloat().coerceIn(0f, 2f)) }
    var gamma by remember { mutableFloatStateOf(currentSample.sky.gamma.toFloat().coerceIn(0.4f, 3f)) }
    var probeAmbiance by remember { mutableFloatStateOf(currentSample.sky.reflectionProbeAmbiance.toFloat().coerceIn(0f, 2f)) }

    // Water parameters
    var fogR by remember { mutableFloatStateOf(currentSample.water.fogColor[0].toFloat().coerceIn(0f, 1f)) }
    var fogG by remember { mutableFloatStateOf(currentSample.water.fogColor[1].toFloat().coerceIn(0f, 1f)) }
    var fogB by remember { mutableFloatStateOf(currentSample.water.fogColor[2].toFloat().coerceIn(0f, 1f)) }
    var waterFogDensity by remember { mutableFloatStateOf(currentSample.water.fogDensity.toFloat().coerceIn(0f, 10f)) }
    var underwaterFogMod by remember { mutableFloatStateOf(currentSample.water.fogMod.toFloat().coerceIn(0.05f, 2f)) }
    var fresnelScale by remember { mutableFloatStateOf(currentSample.water.fresnelScale.toFloat().coerceIn(0f, 1f)) }
    var fresnelOffset by remember { mutableFloatStateOf(currentSample.water.fresnelOffset.toFloat().coerceIn(0f, 1f)) }
    var blurMultiplier by remember { mutableFloatStateOf(currentSample.water.blurMultiplier.toFloat().coerceIn(0f, 0.25f)) }
    var waveSpeed by remember { mutableFloatStateOf(currentSample.water.wave1Direction[0].toFloat().coerceIn(-3f, 3f)) }

    // Day cycle state
    var useFourPhaseCycle by remember { mutableStateOf(false) }
    var dayLengthHours by remember { mutableFloatStateOf(4f) }
    var timeOfDayFraction by remember { mutableFloatStateOf(0.5f) }
    var saveTargetIndex by remember { mutableIntStateOf(0) } // 0 = Day Cycle, 1 = Sky, 2 = Water

    fun buildSky(): Sky {
        val base = currentSample.sky
        val sunQ = Env.convertAzimuthAltitudeToQuat(Math.toRadians(sunAzimuth.toDouble()), Math.toRadians(sunElevation.toDouble()))
        val moonQ = Env.convertAzimuthAltitudeToQuat(Math.toRadians(sunAzimuth.toDouble() + 180.0), Math.toRadians(-sunElevation.toDouble()))
        return Sky(
            sunlightColor = doubleArrayOf(sunlightR.toDouble(), sunlightG.toDouble(), sunlightB.toDouble()),
            ambient = doubleArrayOf(ambientLevel.toDouble(), ambientLevel.toDouble(), ambientLevel.toDouble()),
            blueHorizon = doubleArrayOf(blueHorizonR.toDouble(), blueHorizonG.toDouble(), blueHorizonB.toDouble()),
            blueDensity = base.blueDensity,
            hazeHorizon = hazeHorizon.toDouble(),
            hazeDensity = hazeDensity.toDouble(),
            densityMultiplier = base.densityMultiplier,
            distanceMultiplier = base.distanceMultiplier,
            maxY = base.maxY,
            glow = base.glow,
            cloudShadow = cloudShadow.toDouble(),
            gamma = gamma.toDouble(),
            sunRotation = sunQ,
            moonRotation = moonQ,
            moonBrightness = moonBrightness.toDouble(),
            starBrightness = starBrightness.toDouble(),
            sunScale = base.sunScale,
            moonScale = base.moonScale,
            cloudColor = base.cloudColor,
            cloudPosDensity1 = base.cloudPosDensity1,
            cloudPosDensity2 = base.cloudPosDensity2,
            cloudScale = cloudScale.toDouble(),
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
            reflectionProbeAmbiance = probeAmbiance.toDouble(),
        )
    }

    fun buildWater(): Water {
        val base = currentSample.water
        return Water(
            fogColor = doubleArrayOf(fogR.toDouble(), fogG.toDouble(), fogB.toDouble()),
            fogDensity = waterFogDensity.toDouble(),
            fogMod = underwaterFogMod.toDouble(),
            fresnelOffset = fresnelOffset.toDouble(),
            fresnelScale = fresnelScale.toDouble(),
            blurMultiplier = blurMultiplier.toDouble(),
            normalScale = base.normalScale,
            scaleAbove = base.scaleAbove,
            scaleBelow = base.scaleBelow,
            wave1Direction = doubleArrayOf(waveSpeed.toDouble(), base.wave1Direction[1]),
            wave2Direction = doubleArrayOf(waveSpeed.toDouble() * 1.05, base.wave2Direction[1]),
            normalMap = base.normalMap,
            transparentTexture = base.transparentTexture,
        )
    }

    fun previewLocally() {
        val sky = buildSky()
        val water = buildWater()
        if (useFourPhaseCycle) {
            val cycle = EnvironmentSerializer.presetFourPointDayCycle(sky, water, assetName)
            host.session.setPreviewDayCycle(
                dayCycle = cycle,
                dayLength = (dayLengthHours * 3600f).toDouble(),
                scrubFraction = timeOfDayFraction.toDouble(),
            )
        } else {
            host.session.setFixedEnvironment(sky, water, null)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
                .widthIn(max = 720.dp)
                .testTag("eep_editor_dialog"),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.world_eep_editor_eep_environment_studio), style = MaterialTheme.typography.titleMedium)
                        Text(
                            parcel?.name?.let { "Parcel: $it" } ?: "Local / Region Environment",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("eep_close_button"),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close EEP Editor")
                    }
                }

                TabRow(selectedTabIndex = activeTab.ordinal, modifier = Modifier.fillMaxWidth()) {
                    EepTab.entries.forEach { tab ->
                        Tab(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            text = { Text(tab.label) },
                            icon = {
                                Icon(
                                    imageVector = when (tab) {
                                        EepTab.SKY -> Icons.Filled.Cloud
                                        EepTab.WATER -> Icons.Filled.Water
                                        EepTab.DAY_CYCLE -> Icons.Filled.Schedule
                                    },
                                    contentDescription = tab.label,
                                )
                            },
                            modifier = Modifier.testTag("eep_tab_${tab.name.lowercase()}"),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    when (activeTab) {
                        EepTab.SKY -> {
                            ThemedSectionTitle("Sun & Moon Geometry")
                            EepSliderRow("Sun Azimuth", sunAzimuth, 0f..360f, "${sunAzimuth.roundToInt()}°", "eep_sun_az") {
                                sunAzimuth = it; previewLocally()
                            }
                            EepSliderRow("Sun Elevation", sunElevation, -45f..88f, "${sunElevation.roundToInt()}°", "eep_sun_el") {
                                sunElevation = it; previewLocally()
                            }
                            EepSliderRow("Moon Brightness", moonBrightness, 0f..2f, fmt2(moonBrightness), "eep_moon_bright") {
                                moonBrightness = it; previewLocally()
                            }
                            EepSliderRow("Star Brightness", starBrightness, 0f..500f, "${starBrightness.roundToInt()}", "eep_star_bright") {
                                starBrightness = it; previewLocally()
                            }

                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            ThemedSectionTitle("Sunlight & Horizon Colors")
                            EepSliderRow("Sunlight Red", sunlightR, 0f..1.5f, fmt2(sunlightR), "eep_sun_r") { sunlightR = it; previewLocally() }
                            EepSliderRow("Sunlight Green", sunlightG, 0f..1.5f, fmt2(sunlightG), "eep_sun_g") { sunlightG = it; previewLocally() }
                            EepSliderRow("Sunlight Blue", sunlightB, 0f..1.5f, fmt2(sunlightB), "eep_sun_b") { sunlightB = it; previewLocally() }
                            EepSliderRow("Ambient Light", ambientLevel, 0f..1f, fmt2(ambientLevel), "eep_ambient") { ambientLevel = it; previewLocally() }
                            EepSliderRow("Horizon Red", blueHorizonR, 0f..1.2f, fmt2(blueHorizonR), "eep_hor_r") { blueHorizonR = it; previewLocally() }
                            EepSliderRow("Horizon Green", blueHorizonG, 0f..1.2f, fmt2(blueHorizonG), "eep_hor_g") { blueHorizonG = it; previewLocally() }
                            EepSliderRow("Horizon Blue", blueHorizonB, 0f..1.2f, fmt2(blueHorizonB), "eep_hor_b") { blueHorizonB = it; previewLocally() }

                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            ThemedSectionTitle("Atmosphere, Clouds & IBL")
                            EepSliderRow("Haze Horizon", hazeHorizon, 0f..2f, fmt2(hazeHorizon), "eep_haze_hor") { hazeHorizon = it; previewLocally() }
                            EepSliderRow("Haze Density", hazeDensity, 0f..3f, fmt2(hazeDensity), "eep_haze_den") { hazeDensity = it; previewLocally() }
                            EepSliderRow("Cloud Coverage", cloudShadow, 0f..1f, fmt2(cloudShadow), "eep_cloud_cov") { cloudShadow = it; previewLocally() }
                            EepSliderRow("Cloud Scale", cloudScale, 0.1f..3f, fmt2(cloudScale), "eep_cloud_scale") { cloudScale = it; previewLocally() }
                            EepSliderRow("Sky Gamma", gamma, 0.4f..3f, fmt2(gamma), "eep_gamma") { gamma = it; previewLocally() }
                            EepSliderRow("Probe Ambiance", probeAmbiance, 0f..2f, fmt2(probeAmbiance), "eep_probe_amb") { probeAmbiance = it; previewLocally() }
                        }

                        EepTab.WATER -> {
                            ThemedSectionTitle("Water Absorption & Fog")
                            EepSliderRow("Water Fog Red", fogR, 0f..1f, fmt2(fogR), "eep_water_r") { fogR = it; previewLocally() }
                            EepSliderRow("Water Fog Green", fogG, 0f..1f, fmt2(fogG), "eep_water_g") { fogG = it; previewLocally() }
                            EepSliderRow("Water Fog Blue", fogB, 0f..1f, fmt2(fogB), "eep_water_b") { fogB = it; previewLocally() }
                            EepSliderRow("Fog Density", waterFogDensity, 0f..10f, fmt2(waterFogDensity), "eep_water_den") { waterFogDensity = it; previewLocally() }
                            EepSliderRow("Underwater Fog Mod", underwaterFogMod, 0.05f..2f, fmt2(underwaterFogMod), "eep_underwater_mod") { underwaterFogMod = it; previewLocally() }

                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            ThemedSectionTitle("Surface Reflections & Waves")
                            EepSliderRow("Fresnel Scale", fresnelScale, 0f..1f, fmt2(fresnelScale), "eep_fresnel_scale") { fresnelScale = it; previewLocally() }
                            EepSliderRow("Fresnel Offset", fresnelOffset, 0f..1f, fmt2(fresnelOffset), "eep_fresnel_off") { fresnelOffset = it; previewLocally() }
                            EepSliderRow("Blur Multiplier", blurMultiplier, 0f..0.25f, fmt2(blurMultiplier), "eep_blur_mult") { blurMultiplier = it; previewLocally() }
                            EepSliderRow("Wave Speed", waveSpeed, -3f..3f, fmt2(waveSpeed), "eep_wave_speed") { waveSpeed = it; previewLocally() }
                        }

                        EepTab.DAY_CYCLE -> {
                            ThemedSectionTitle("Day Cycle Mode & Scrubber")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = !useFourPhaseCycle,
                                    onClick = { useFourPhaseCycle = false; previewLocally() },
                                    label = { Text(stringResource(R.string.world_eep_editor_fixed_sky_water)) },
                                    modifier = Modifier.testTag("eep_mode_fixed"),
                                )
                                FilterChip(
                                    selected = useFourPhaseCycle,
                                    onClick = { useFourPhaseCycle = true; previewLocally() },
                                    label = { Text(stringResource(R.string.world_eep_editor_4_phase_day_cycle)) },
                                    modifier = Modifier.testTag("eep_mode_daycycle"),
                                )
                            }
                            EepSliderRow(
                                label = "Time of Day Scrub",
                                value = timeOfDayFraction,
                                range = 0f..1f,
                                display = formatCycleHour(timeOfDayFraction),
                                tag = "eep_day_scrub",
                            ) {
                                timeOfDayFraction = it
                                useFourPhaseCycle = true
                                previewLocally()
                            }
                            EepSliderRow(
                                label = "Day Length",
                                value = dayLengthHours,
                                range = 1f..24f,
                                display = "${dayLengthHours.roundToInt()} hrs",
                                tag = "eep_day_length",
                            ) {
                                dayLengthHours = it
                            }

                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            ThemedSectionTitle("Save Settings Asset to Inventory")
                            OutlinedTextField(
                                value = assetName,
                                onValueChange = { assetName = it.take(63) },
                                label = { Text(stringResource(R.string.world_eep_editor_settings_asset_name)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                                    .testTag("eep_asset_name_input"),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("Day Cycle", "Sky", "Water").forEachIndexed { idx, label ->
                                    FilterChip(
                                        selected = saveTargetIndex == idx,
                                        onClick = { saveTargetIndex = idx },
                                        label = { Text(label) },
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    working = true; errorText = null; statusText = null
                                    scope.launch {
                                        try {
                                            val sky = buildSky()
                                            val water = buildWater()
                                            val map = when (saveTargetIndex) {
                                                1 -> EnvironmentSerializer.skyToLlsd(sky, assetName)
                                                2 -> EnvironmentSerializer.waterToLlsd(water, assetName)
                                                else -> if (useFourPhaseCycle) {
                                                    EnvironmentSerializer.presetFourPointDayCycle(sky, water, assetName)
                                                } else {
                                                    EnvironmentSerializer.singleFrameDayCycle(sky, water, assetName)
                                                }
                                            }
                                            val xml = EnvironmentSerializer.toSettingsAssetXml(map)
                                            val result = host.session.saveSettingsAsset(assetName.ifBlank { "Linkpoint EEP" }, xml)
                                            statusText = "Saved Settings asset to Inventory (${result.assetId})"
                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            errorText = e.message ?: "Could not save Settings asset"
                                        } finally {
                                            working = false
                                        }
                                    }
                                },
                                enabled = !working,
                                modifier = Modifier.fillMaxWidth().testTag("eep_save_inventory_button"),
                            ) {
                                Icon(Icons.Filled.Save, contentDescription = null)
                                Spacer(Modifier.padding(4.dp))
                                Text(stringResource(R.string.world_eep_editor_save_to_inventory_settings_folder))
                            }
                        }
                    }

                    if (working) {
                        LinkpointLoadingState(
                            label = "Syncing EEP environment with grid…",
                            layout = LinkpointLoadingLayout.Inline,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                    }
                    errorText?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    statusText?.let {
                        Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                    }
                }

                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            host.session.clearFixedEnvironment()
                            statusText = "Reverted to region/parcel sky"
                            errorText = null
                        },
                        enabled = !working,
                        modifier = Modifier.weight(1f).testTag("eep_revert_local"),
                    ) {
                        Icon(Icons.Filled.Restore, contentDescription = null)
                        Spacer(Modifier.padding(2.dp))
                        Text(stringResource(R.string.world_eep_editor_revert))
                    }
                    ThemedHudChip(
                        label = "Parcel",
                        icon = Icons.Filled.Public,
                        active = parcel != null,
                        onClick = {
                            val pid = parcel?.localId ?: return@ThemedHudChip
                            working = true; errorText = null; statusText = null
                            scope.launch {
                                try {
                                    val sky = buildSky(); val water = buildWater()
                                    val cycle = if (useFourPhaseCycle) {
                                        EnvironmentSerializer.presetFourPointDayCycle(sky, water, assetName)
                                    } else {
                                        null
                                    }
                                    host.session.applyEnvironmentToGrid(sky, water, pid, (dayLengthHours * 3600f).toDouble(), dayCycleOverride = cycle)
                                    statusText = "Applied EEP to parcel"
                                } catch (e: Exception) {
                                    errorText = e.message ?: "Parcel EEP update denied"
                                } finally {
                                    working = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("eep_apply_parcel"),
                    )
                    ThemedHudChip(
                        label = "Region",
                        icon = Icons.Filled.Public,
                        onClick = {
                            working = true; errorText = null; statusText = null
                            scope.launch {
                                try {
                                    val sky = buildSky(); val water = buildWater()
                                    val cycle = if (useFourPhaseCycle) {
                                        EnvironmentSerializer.presetFourPointDayCycle(sky, water, assetName)
                                    } else {
                                        null
                                    }
                                    host.session.applyEnvironmentToGrid(sky, water, null, (dayLengthHours * 3600f).toDouble(), dayCycleOverride = cycle)
                                    statusText = "Applied EEP to region"
                                } catch (e: Exception) {
                                    errorText = e.message ?: "Region EEP update requires estate manager"
                                } finally {
                                    working = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("eep_apply_region"),
                    )
                }
            }
        }
    }
}

@Composable
private fun EepSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    display: String,
    tag: String,
    onValueChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(display, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
    }
}

private fun fmt2(v: Float): String = String.format(Locale.US, "%.2f", v)

private fun formatCycleHour(frac: Float): String {
    val totalMinutes = (frac.coerceIn(0f, 1f) * 24f * 60f).roundToInt() % (24 * 60)
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return String.format(Locale.US, "%02d:%02d SLT-cycle", h, m)
}
