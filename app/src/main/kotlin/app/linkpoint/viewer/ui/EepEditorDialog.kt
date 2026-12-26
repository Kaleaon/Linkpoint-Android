package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Water
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class EepTab(val label: String, @param:StringRes val labelRes: Int) { SKY("Sky", labelRes = R.string.enum_eep_tab_sky), WATER("Water", labelRes = R.string.enum_eep_tab_water), DAY_CYCLE("Day Cycle", labelRes = R.string.enum_eep_tab_day_cycle) }

private enum class GridApplyScope { PARCEL, REGION }

/**
 * Unified mutable draft state for all 26 Sky/Water sliders and Day Cycle controls in the EEP
 * editor, initialized from (and cleanly resettable to) the active [RegionEnvironment].
 */
internal data class EepDraftState(
    val baseSky: Sky,
    val baseWater: Water,
    // Sky parameters (17)
    val sunAzimuth: Float,
    val sunElevation: Float,
    val sunlightR: Float,
    val sunlightG: Float,
    val sunlightB: Float,
    val ambientLevel: Float,
    val blueHorizonR: Float,
    val blueHorizonG: Float,
    val blueHorizonB: Float,
    val hazeHorizon: Float,
    val hazeDensity: Float,
    val cloudShadow: Float,
    val cloudScale: Float,
    val starBrightness: Float,
    val moonBrightness: Float,
    val gamma: Float,
    val probeAmbiance: Float,
    // Water parameters (9)
    val fogR: Float,
    val fogG: Float,
    val fogB: Float,
    val waterFogDensity: Float,
    val underwaterFogMod: Float,
    val fresnelScale: Float,
    val fresnelOffset: Float,
    val blurMultiplier: Float,
    val waveSpeed: Float,
    // Day cycle parameters
    val useFourPhaseCycle: Boolean = false,
    val dayLengthHours: Float = 4f,
    val timeOfDayFraction: Float = 0.5f,
) {
    fun buildSky(): Sky {
        val base = baseSky
        val sunQ = Env.convertAzimuthAltitudeToQuat(
            Math.toRadians(sunAzimuth.toDouble()),
            Math.toRadians(sunElevation.toDouble()),
        )
        val moonQ = Env.convertAzimuthAltitudeToQuat(
            Math.toRadians(sunAzimuth.toDouble() + 180.0),
            Math.toRadians(-sunElevation.toDouble()),
        )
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
            skyVersion = base.skyVersion,
            ambientSkySaturation = base.ambientSkySaturation,
            sunBrightness = base.sunBrightness,
            hdrTonemapper = base.hdrTonemapper,
            hdrTonemapperAmount = base.hdrTonemapperAmount,
            hdrMin = base.hdrMin,
            hdrMax = base.hdrMax,
            hdrOffset = base.hdrOffset,
        )
    }

    fun buildWater(): Water {
        val base = baseWater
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

    companion object {
        fun fromEnvironment(
            env: RegionEnvironment,
            nowSeconds: Double = System.currentTimeMillis() / 1000.0,
        ): EepDraftState {
            val sample = env.sample(nowSeconds)
            val initSun = EnvironmentSerializer.quatToAzimuthAltitudeDeg(sample.sky.sunRotation)
            val rawDayHours = (env.dayLength / 3600.0).toFloat()
            val dayHours = if (rawDayHours.isFinite() && rawDayHours > 0f) {
                rawDayHours.coerceIn(1f, 24f)
            } else {
                4f
            }
            return EepDraftState(
                baseSky = sample.sky,
                baseWater = sample.water,
                sunAzimuth = initSun.first,
                sunElevation = initSun.second,
                sunlightR = sample.sky.sunlightColor[0].toFloat().coerceIn(0f, 1.5f),
                sunlightG = sample.sky.sunlightColor[1].toFloat().coerceIn(0f, 1.5f),
                sunlightB = sample.sky.sunlightColor[2].toFloat().coerceIn(0f, 1.5f),
                ambientLevel = sample.sky.ambient[0].toFloat().coerceIn(0f, 1f),
                blueHorizonR = sample.sky.blueHorizon[0].toFloat().coerceIn(0f, 1.2f),
                blueHorizonG = sample.sky.blueHorizon[1].toFloat().coerceIn(0f, 1.2f),
                blueHorizonB = sample.sky.blueHorizon[2].toFloat().coerceIn(0f, 1.2f),
                hazeHorizon = sample.sky.hazeHorizon.toFloat().coerceIn(0f, 2f),
                hazeDensity = sample.sky.hazeDensity.toFloat().coerceIn(0f, 3f),
                cloudShadow = sample.sky.cloudShadow.toFloat().coerceIn(0f, 1f),
                cloudScale = sample.sky.cloudScale.toFloat().coerceIn(0.1f, 3f),
                starBrightness = sample.sky.starBrightness.toFloat().coerceIn(0f, 500f),
                moonBrightness = sample.sky.moonBrightness.toFloat().coerceIn(0f, 2f),
                gamma = sample.sky.gamma.toFloat().coerceIn(0.4f, 3f),
                probeAmbiance = sample.sky.reflectionProbeAmbiance.toFloat().coerceIn(0f, 2f),
                fogR = sample.water.fogColor[0].toFloat().coerceIn(0f, 1f),
                fogG = sample.water.fogColor[1].toFloat().coerceIn(0f, 1f),
                fogB = sample.water.fogColor[2].toFloat().coerceIn(0f, 1f),
                waterFogDensity = sample.water.fogDensity.toFloat().coerceIn(0f, 10f),
                underwaterFogMod = sample.water.fogMod.toFloat().coerceIn(0.05f, 2f),
                fresnelScale = sample.water.fresnelScale.toFloat().coerceIn(0f, 1f),
                fresnelOffset = sample.water.fresnelOffset.toFloat().coerceIn(0f, 1f),
                blurMultiplier = sample.water.blurMultiplier.toFloat().coerceIn(0f, 0.25f),
                waveSpeed = sample.water.wave1Direction[0].toFloat().coerceIn(-3f, 3f),
                useFourPhaseCycle = false,
                dayLengthHours = dayHours,
                timeOfDayFraction = 0.5f,
            )
        }

        fun fromParsedSettings(
            parsed: ParsedEnvironmentSettings,
            fallbackEnv: RegionEnvironment,
            nowSeconds: Double = System.currentTimeMillis() / 1000.0,
        ): EepDraftState {
            val fallbackSample = fallbackEnv.sample(nowSeconds)
            val resolvedEnv = when (parsed) {
                is ParsedEnvironmentSettings.SkySettings -> RegionEnvironment.fixed(parsed.sky, fallbackSample.water)

                is ParsedEnvironmentSettings.WaterSettings -> RegionEnvironment.fixed(fallbackSample.sky, parsed.water)

                is ParsedEnvironmentSettings.DayCycleSettings -> RegionEnvironment(
                    cycle = parsed.dayCycle,
                    dayLength = parsed.dayLength,
                    dayOffset = parsed.dayOffset,
                )
            }
            return fromEnvironment(resolvedEnv, nowSeconds).copy(
                useFourPhaseCycle = parsed is ParsedEnvironmentSettings.DayCycleSettings,
            )
        }
    }
}

/**
 * Non-blocking EEP Environment Studio side drawer supporting live Sky, Water, and Day Cycle tuning
 * over the 3D viewport, header peek collapse, guarded Parcel/Region `ExtEnvironment` apply, and
 * saving EEP Settings assets to Inventory.
 */
@Composable
fun EepEditorDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val cs = MaterialTheme.colorScheme

    var activeTab by remember { mutableStateOf(EepTab.SKY) }
    var localCollapsed by remember { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }
    var working by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val defaultAssetName = stringResource(R.string.world_eep_editor_default_asset_name)
    var assetName by remember { mutableStateOf(defaultAssetName) }
    var saveTargetIndex by remember { mutableIntStateOf(0) } // 0 = Day Cycle, 1 = Sky, 2 = Water
    var pendingGridApply by remember { mutableStateOf<GridApplyScope?>(null) }
    var showMyEnvironments by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showCameraMatcher by remember { mutableStateOf(false) }
    val tabScrollState = rememberScrollState()
    val eepContext = LocalContext.current
    val initialDraft = remember { EepDraftState.fromEnvironment(host.session.environment.value) }
    var draft by remember { mutableStateOf(initialDraft) }
    var baselineDraft by remember { mutableStateOf(initialDraft) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val isDirty = draft != baselineDraft

    LaunchedEffect(envLockedByRlva) {
        if (envLockedByRlva) {
            showCameraMatcher = false
        }
    }

    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.EEP_LIGHTING_MATCH,
    )

    LaunchedEffect(activeTab) {
        tabScrollState.scrollTo(0)
    }

    suspend fun loadSettingsItemIntoEditor(item: InventoryItem) {
        working = true
        errorText = null
        statusText = null
        try {
            val applied = host.applyInventorySettingsLocally(item)
            if (applied == null) {
                errorText = eepContext.getString(R.string.social_info_notice_env_restricted_rlva)
            } else {
                val loaded = EepDraftState.fromParsedSettings(applied, host.session.environment.value)
                draft = loaded
                baselineDraft = loaded
                assetName = item.name.ifBlank { applied.name }.take(63)
                saveTargetIndex = when (applied) {
                    is ParsedEnvironmentSettings.SkySettings -> 1
                    is ParsedEnvironmentSettings.WaterSettings -> 2
                    is ParsedEnvironmentSettings.DayCycleSettings -> 0
                }
                activeTab = when (applied) {
                    is ParsedEnvironmentSettings.SkySettings -> EepTab.SKY
                    is ParsedEnvironmentSettings.WaterSettings -> EepTab.WATER
                    is ParsedEnvironmentSettings.DayCycleSettings -> EepTab.DAY_CYCLE
                }
                statusText = eepContext.getString(R.string.world_eep_status_loaded, item.name)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.message ?: eepContext.getString(R.string.world_eep_error_load_settings)
        } finally {
            working = false
        }
    }

    LaunchedEffect(host) {
        host.pendingEepEditorSettingsItem.collect { pending ->
            if (pending != null) {
                val item = host.consumePendingEepEditorSettingsItem() ?: return@collect
                loadSettingsItemIntoEditor(item)
            }
        }
    }

    fun previewLocally(state: EepDraftState) {
        val sky = state.buildSky()
        val water = state.buildWater()
        if (state.useFourPhaseCycle) {
            val cycle = EnvironmentSerializer.presetFourPointDayCycle(sky, water, assetName)
            host.session.setPreviewDayCycle(
                dayCycle = cycle,
                dayLength = (state.dayLengthHours * 3600f).toDouble(),
                scrubFraction = state.timeOfDayFraction.toDouble(),
            )
        } else {
            host.session.setFixedEnvironment(sky, water, null)
        }
    }

    fun updateDraftAndPreview(transform: (EepDraftState) -> EepDraftState) {
        val next = transform(draft)
        draft = next
        previewLocally(next)
    }

    fun applyMatchedLighting(matched: EepDraftState) {
        if (envLockedByRlva) {
            errorText = eepContext.getString(R.string.social_info_notice_env_restricted_rlva)
            statusText = null
            return
        }
        draft = matched
        previewLocally(matched)
        host.setPhototoolsSkyPreset(
            preset = "Matched",
            azimuthDeg = matched.sunAzimuth,
            elevationDeg = matched.sunElevation,
            activeAssetId = null,
        )
        errorText = null
        statusText = eepContext.getString(R.string.world_eep_match_status_applied)
    }

    val photoMatcherLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null || working || envLockedByRlva) return@rememberLauncherForActivityResult
        working = true
        errorText = null
        statusText = null
        val snapshot = draft
        scope.launch {
            val matched = try {
                withContext(Dispatchers.IO) {
                    EepPhotoLightingMatcher.matchFromUri(
                        contentResolver = eepContext.contentResolver,
                        uri = uri,
                        baseDraft = snapshot,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                working = false
            }
            if (matched != null) {
                applyMatchedLighting(matched)
            } else {
                errorText = eepContext.getString(R.string.world_eep_match_error_unreadable)
            }
        }
    }

    fun executeGridApply(applyScope: GridApplyScope) {
        val parcelId = if (applyScope == GridApplyScope.PARCEL) {
            parcel?.localId ?: return
        } else {
            null
        }
        val snapshot = draft
        working = true
        errorText = null
        statusText = null
        scope.launch {
            try {
                val sky = snapshot.buildSky()
                val water = snapshot.buildWater()
                val cycle = if (snapshot.useFourPhaseCycle) {
                    EnvironmentSerializer.presetFourPointDayCycle(sky, water, assetName)
                } else {
                    null
                }
                host.session.applyEnvironmentToGrid(
                    sky = sky,
                    water = water,
                    parcelLocalId = parcelId,
                    dayLength = (snapshot.dayLengthHours * 3600f).toDouble(),
                    dayCycleOverride = cycle,
                )
                baselineDraft = snapshot
                statusText = if (applyScope == GridApplyScope.PARCEL) {
                    eepContext.getString(R.string.world_eep_status_applied_parcel)
                } else {
                    eepContext.getString(R.string.world_eep_status_applied_region)
                }
            } catch (e: Exception) {
                errorText = e.message ?: if (applyScope == GridApplyScope.PARCEL) {
                    eepContext.getString(R.string.world_eep_error_parcel_denied)
                } else {
                    eepContext.getString(R.string.world_eep_error_region_estate_manager)
                }
            } finally {
                working = false
            }
        }
    }

    fun executeSaveToInventory() {
        val snapshot = draft
        val targetName = assetName
        val targetIndex = saveTargetIndex
        working = true
        errorText = null
        statusText = null
        scope.launch {
            try {
                val sky = snapshot.buildSky()
                val water = snapshot.buildWater()
                val map = when (targetIndex) {
                    1 -> EnvironmentSerializer.skyToLlsd(sky, targetName)

                    2 -> EnvironmentSerializer.waterToLlsd(water, targetName)

                    else -> if (snapshot.useFourPhaseCycle) {
                        EnvironmentSerializer.presetFourPointDayCycle(sky, water, targetName)
                    } else {
                        EnvironmentSerializer.singleFrameDayCycle(sky, water, targetName)
                    }
                }
                val xml = EnvironmentSerializer.toSettingsAssetXml(map)
                val result = host.session.saveSettingsAsset(targetName.ifBlank { defaultAssetName }, xml)
                baselineDraft = snapshot
                statusText = eepContext.getString(R.string.world_eep_status_saved, result.assetId.toString())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: eepContext.getString(R.string.world_eep_error_save_settings)
            } finally {
                working = false
            }
        }
    }

    val canDismissNow: () -> Boolean = {
        if (draft != baselineDraft) {
            showDiscardConfirm = true
            false
        } else {
            true
        }
    }
    val requestClose: () -> Unit = {
        if (canDismissNow()) {
            onDismiss()
        }
    }
    RegisterDockedToolDismissGuard(canDismissNow)

    val subtitle = parcel?.name?.takeIf { it.isNotBlank() }?.let {
        stringResource(R.string.world_eep_subtitle_parcel, it)
    } ?: stringResource(R.string.world_eep_subtitle_local_region)

    ThemedToolPanel(
        title = stringResource(R.string.world_eep_editor_eep_environment_studio),
        subtitle = subtitle,
        accentColor = cs.primary,
        onClose = requestClose,
        closeTestTag = "eep_close_button",
        showBody = !collapsed,
        headerActions = {
            if (isDirty) {
                StudioUnsavedEditsBadge(testTag = "eep_unsaved_indicator")
            }
            ThemedToolPanelCollapseButton(
                collapsed = collapsed,
                onToggle = toggleCollapsed,
                testTag = "eep_peek_toggle",
                expandContentDescription = stringResource(R.string.world_eep_editor_peek_expand),
                collapseContentDescription = stringResource(R.string.world_eep_editor_peek_collapse),
            )
        },
        scrollableBody = false,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("eep_editor_dialog"),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
        ) {
            EepTab.entries.forEach { tab ->
                ThemedHudChip(
                    label = stringResource(tab.labelRes),
                    icon = when (tab) {
                        EepTab.SKY -> LinkpointIcons.World.EnvironmentSun
                        EepTab.WATER -> Icons.Filled.Water
                        EepTab.DAY_CYCLE -> LinkpointIcons.Status.PresenceAway
                    },
                    selected = activeTab == tab,
                    role = Role.Tab,
                    onClick = { activeTab = tab },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_tab_${tab.name.lowercase()}"),
                )
            }
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(tabScrollState)
                .padding(vertical = 4.dp)
                .testTag("eep_tab_body"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            when (activeTab) {
                EepTab.SKY -> EepSkyTabContent(
                    draft = draft,
                    working = working,
                    envLockedByRlva = envLockedByRlva,
                    onMatchFromPhoto = {
                        if (working || envLockedByRlva) return@EepSkyTabContent
                        errorText = null
                        val _ = photoMatcherLauncher.safeLaunch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        ) {
                            errorText = eepContext.getString(R.string.picker_photo_unavailable)
                        }
                    },
                    onMatchFromCamera = {
                        if (working || envLockedByRlva) return@EepSkyTabContent
                        errorText = null
                        if (!hasCameraHardware(eepContext)) {
                            errorText = eepContext.getString(R.string.upload_camera_unavailable)
                        } else {
                            cameraPermissionRequester.request(
                                onGranted = {
                                    if (!envLockedByRlva) {
                                        errorText = null
                                        showCameraMatcher = true
                                    }
                                },
                                onDenied = {
                                    errorText = eepContext.getString(R.string.world_eep_match_camera_permission_denied)
                                },
                            )
                        }
                    },
                    onUpdateDraftAndPreview = ::updateDraftAndPreview,
                )

                EepTab.WATER -> EepWaterTabContent(
                    draft = draft,
                    onUpdateDraftAndPreview = ::updateDraftAndPreview,
                )

                EepTab.DAY_CYCLE -> EepDayCycleTabContent(
                    draft = draft,
                    onUpdateDraftAndPreview = ::updateDraftAndPreview,
                    onDayLengthChange = {
                        val next = draft.copy(dayLengthHours = it)
                        draft = next
                        if (next.useFourPhaseCycle) {
                            previewLocally(next)
                        }
                    },
                )
            }
        }

        if (working) {
            LinkpointLoadingState(
                label = stringResource(R.string.world_eep_editor_syncing_loading),
                layout = LinkpointLoadingLayout.Inline,
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            )
        }
        errorText?.trim()?.takeIf { it.isNotEmpty() }?.let {
            ThemedInlineStatusText(
                text = it,
                color = cs.error,
                style = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("eep_editor_error"),
            )
        }
        statusText?.trim()?.takeIf { it.isNotEmpty() }?.let {
            ThemedInlineStatusText(
                text = it,
                color = cs.primary,
                style = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("eep_editor_status"),
            )
        }

        ThemedHorizontalDivider()
        EepEditorPinnedFooter(
            working = working,
            canApplyParcel = parcel != null,
            onRequestApplyParcel = { pendingGridApply = GridApplyScope.PARCEL },
            onRequestApplyRegion = { pendingGridApply = GridApplyScope.REGION },
            onLoadInventory = { showMyEnvironments = true },
            onOpenSaveDialog = {
                saveTargetIndex = saveTargetIndexForTab(activeTab)
                showSaveDialog = true
            },
            onRevert = {
                host.useSharedEnvironment()
                val reverted = EepDraftState.fromEnvironment(host.session.environment.value)
                draft = reverted
                baselineDraft = reverted
                statusText = eepContext.getString(R.string.world_eep_status_reverted)
                errorText = null
            },
        )
    }

    if (showSaveDialog) {
        EepSaveToInventoryDialog(
            host = host,
            assetName = assetName,
            onAssetNameChange = { assetName = it.take(63) },
            saveTargetIndex = saveTargetIndex,
            onSelectSaveTarget = { saveTargetIndex = it },
            working = working,
            onDismiss = { showSaveDialog = false },
            onConfirmSave = {
                showSaveDialog = false
                executeSaveToInventory()
            },
        )
    }

    if (showCameraMatcher && !envLockedByRlva) {
        EepCameraLightingCaptureDialog(
            baseDraft = draft,
            onMatched = { matched ->
                showCameraMatcher = false
                applyMatchedLighting(matched)
            },
            onDismiss = { showCameraMatcher = false },
        )
    }

    if (showMyEnvironments) {
        MyEnvironmentsPickerSheet(
            host = host,
            onDismiss = { showMyEnvironments = false },
            onSelectItem = { item ->
                showMyEnvironments = false
                scope.launch { loadSettingsItemIntoEditor(item) }
            },
            showUseSharedButton = false,
        )
    }

    val confirmScope = pendingGridApply
    if (confirmScope != null) {
        val targetName = when (confirmScope) {
            GridApplyScope.PARCEL -> parcel?.name?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.world_current_parcel_fallback)

            GridApplyScope.REGION -> region?.name?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.world_current_region_fallback)
        }
        ThemedDialog(
            title = stringResource(
                if (confirmScope == GridApplyScope.PARCEL) {
                    R.string.world_eep_editor_confirm_parcel_title
                } else {
                    R.string.world_eep_editor_confirm_region_title
                },
            ),
            onDismissRequest = { pendingGridApply = null },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingGridApply = null },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("eep_confirm_cancel"),
                ) {
                    Text(stringResource(R.string.world_eep_editor_confirm_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        pendingGridApply = null
                        executeGridApply(confirmScope)
                    },
                    enabled = !working,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("eep_confirm_apply"),
                ) {
                    Text(stringResource(R.string.world_eep_editor_confirm_apply))
                }
            },
        ) {
            Text(
                stringResource(
                    if (confirmScope == GridApplyScope.PARCEL) {
                        R.string.world_eep_editor_confirm_parcel_body
                    } else {
                        R.string.world_eep_editor_confirm_region_body
                    },
                    targetName,
                ),
            )
        }
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_studio_discard_edits_title),
            message = stringResource(R.string.world_eep_editor_discard_body),
            confirmLabel = stringResource(R.string.world_lsl_script_editor_discard_confirm),
            dismissLabel = stringResource(R.string.world_lsl_script_editor_discard_keep),
            onConfirm = {
                showDiscardConfirm = false
                draft = baselineDraft
                previewLocally(baselineDraft)
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "eep_discard_confirm",
            dismissTestTag = "eep_discard_cancel",
        )
    }
}

@Composable
private fun EepSkyTabContent(
    draft: EepDraftState,
    working: Boolean,
    envLockedByRlva: Boolean,
    onMatchFromPhoto: () -> Unit,
    onMatchFromCamera: () -> Unit,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(R.string.world_eep_section_match_lighting))
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedHudChip(
            label = stringResource(R.string.world_eep_match_from_photo),
            icon = Icons.Filled.PhotoLibrary,
            enabled = !working && !envLockedByRlva,
            onClick = onMatchFromPhoto,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_match_photo"),
        )
        ThemedHudChip(
            label = stringResource(R.string.world_eep_match_from_camera),
            icon = Icons.Filled.CameraAlt,
            enabled = !working && !envLockedByRlva,
            onClick = onMatchFromCamera,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_match_camera"),
        )
    }
    if (envLockedByRlva) {
        Text(
            text = stringResource(R.string.world_phototools_sky_env_locked_rlva),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
            modifier = Modifier.testTag("eep_rlva_env_locked"),
        )
    }
    ThemedHorizontalDivider(Modifier.padding(vertical = 4.dp))

    ThemedSectionTitle(stringResource(R.string.world_eep_section_sun_moon_geometry))
    EepSliderRow(stringResource(R.string.world_eep_slider_sun_azimuth), draft.sunAzimuth, 0f..360f, "${draft.sunAzimuth.roundToInt()}°", "eep_sun_az") {
        onUpdateDraftAndPreview { d -> d.copy(sunAzimuth = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_sun_elevation), draft.sunElevation, -45f..88f, "${draft.sunElevation.roundToInt()}°", "eep_sun_el") {
        onUpdateDraftAndPreview { d -> d.copy(sunElevation = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_moon_brightness), draft.moonBrightness, 0f..2f, fmt2(draft.moonBrightness), "eep_moon_bright") {
        onUpdateDraftAndPreview { d -> d.copy(moonBrightness = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_star_brightness), draft.starBrightness, 0f..500f, "${draft.starBrightness.roundToInt()}", "eep_star_bright") {
        onUpdateDraftAndPreview { d -> d.copy(starBrightness = it) }
    }

    ThemedHorizontalDivider(Modifier.padding(vertical = 4.dp))
    ThemedSectionTitle(stringResource(R.string.world_eep_section_sunlight_horizon))
    EepSliderRow(stringResource(R.string.world_eep_slider_sunlight_red), draft.sunlightR, 0f..1.5f, fmt2(draft.sunlightR), "eep_sun_r") {
        onUpdateDraftAndPreview { d -> d.copy(sunlightR = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_sunlight_green), draft.sunlightG, 0f..1.5f, fmt2(draft.sunlightG), "eep_sun_g") {
        onUpdateDraftAndPreview { d -> d.copy(sunlightG = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_sunlight_blue), draft.sunlightB, 0f..1.5f, fmt2(draft.sunlightB), "eep_sun_b") {
        onUpdateDraftAndPreview { d -> d.copy(sunlightB = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_ambient_light), draft.ambientLevel, 0f..1f, fmt2(draft.ambientLevel), "eep_ambient") {
        onUpdateDraftAndPreview { d -> d.copy(ambientLevel = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_horizon_red), draft.blueHorizonR, 0f..1.2f, fmt2(draft.blueHorizonR), "eep_hor_r") {
        onUpdateDraftAndPreview { d -> d.copy(blueHorizonR = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_horizon_green), draft.blueHorizonG, 0f..1.2f, fmt2(draft.blueHorizonG), "eep_hor_g") {
        onUpdateDraftAndPreview { d -> d.copy(blueHorizonG = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_horizon_blue), draft.blueHorizonB, 0f..1.2f, fmt2(draft.blueHorizonB), "eep_hor_b") {
        onUpdateDraftAndPreview { d -> d.copy(blueHorizonB = it) }
    }

    ThemedHorizontalDivider(Modifier.padding(vertical = 4.dp))
    ThemedSectionTitle(stringResource(R.string.world_eep_section_atmosphere_clouds_ibl))
    EepSliderRow(stringResource(R.string.world_eep_slider_haze_horizon), draft.hazeHorizon, 0f..2f, fmt2(draft.hazeHorizon), "eep_haze_hor") {
        onUpdateDraftAndPreview { d -> d.copy(hazeHorizon = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_haze_density), draft.hazeDensity, 0f..3f, fmt2(draft.hazeDensity), "eep_haze_den") {
        onUpdateDraftAndPreview { d -> d.copy(hazeDensity = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_cloud_coverage), draft.cloudShadow, 0f..1f, fmt2(draft.cloudShadow), "eep_cloud_cov") {
        onUpdateDraftAndPreview { d -> d.copy(cloudShadow = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_cloud_scale), draft.cloudScale, 0.1f..3f, fmt2(draft.cloudScale), "eep_cloud_scale") {
        onUpdateDraftAndPreview { d -> d.copy(cloudScale = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_sky_gamma), draft.gamma, 0.4f..3f, fmt2(draft.gamma), "eep_gamma") {
        onUpdateDraftAndPreview { d -> d.copy(gamma = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_probe_ambiance), draft.probeAmbiance, 0f..2f, fmt2(draft.probeAmbiance), "eep_probe_amb") {
        onUpdateDraftAndPreview { d -> d.copy(probeAmbiance = it) }
    }
}

@Composable
private fun EepWaterTabContent(
    draft: EepDraftState,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
) {
    ThemedSectionTitle(stringResource(R.string.world_eep_section_water_absorption_fog))
    EepSliderRow(stringResource(R.string.world_eep_slider_water_fog_red), draft.fogR, 0f..1f, fmt2(draft.fogR), "eep_water_r") {
        onUpdateDraftAndPreview { d -> d.copy(fogR = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_water_fog_green), draft.fogG, 0f..1f, fmt2(draft.fogG), "eep_water_g") {
        onUpdateDraftAndPreview { d -> d.copy(fogG = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_water_fog_blue), draft.fogB, 0f..1f, fmt2(draft.fogB), "eep_water_b") {
        onUpdateDraftAndPreview { d -> d.copy(fogB = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_fog_density), draft.waterFogDensity, 0f..10f, fmt2(draft.waterFogDensity), "eep_water_den") {
        onUpdateDraftAndPreview { d -> d.copy(waterFogDensity = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_underwater_fog_mod), draft.underwaterFogMod, 0.05f..2f, fmt2(draft.underwaterFogMod), "eep_underwater_mod") {
        onUpdateDraftAndPreview { d -> d.copy(underwaterFogMod = it) }
    }

    ThemedHorizontalDivider(Modifier.padding(vertical = 4.dp))
    ThemedSectionTitle(stringResource(R.string.world_eep_section_surface_reflections))
    EepSliderRow(stringResource(R.string.world_eep_slider_fresnel_scale), draft.fresnelScale, 0f..1f, fmt2(draft.fresnelScale), "eep_fresnel_scale") {
        onUpdateDraftAndPreview { d -> d.copy(fresnelScale = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_fresnel_offset), draft.fresnelOffset, 0f..1f, fmt2(draft.fresnelOffset), "eep_fresnel_off") {
        onUpdateDraftAndPreview { d -> d.copy(fresnelOffset = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_blur_multiplier), draft.blurMultiplier, 0f..0.25f, fmt2(draft.blurMultiplier), "eep_blur_mult") {
        onUpdateDraftAndPreview { d -> d.copy(blurMultiplier = it) }
    }
    EepSliderRow(stringResource(R.string.world_eep_slider_wave_speed), draft.waveSpeed, -3f..3f, fmt2(draft.waveSpeed), "eep_wave_speed") {
        onUpdateDraftAndPreview { d -> d.copy(waveSpeed = it) }
    }
}

@Composable
private fun EepDayCycleTabContent(
    draft: EepDraftState,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
    onDayLengthChange: (Float) -> Unit,
) {
    ThemedSectionTitle(stringResource(R.string.world_eep_section_day_cycle_scrubber))
    ThemedFlowActionRow(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) {
        ThemedChip(
            selected = !draft.useFourPhaseCycle,
            onClick = { onUpdateDraftAndPreview { d -> d.copy(useFourPhaseCycle = false) } },
            label = { Text(stringResource(R.string.world_eep_editor_fixed_sky_water)) },
            modifier = Modifier.testTag("eep_mode_fixed"),
        )
        ThemedChip(
            selected = draft.useFourPhaseCycle,
            onClick = { onUpdateDraftAndPreview { d -> d.copy(useFourPhaseCycle = true) } },
            label = { Text(stringResource(R.string.world_eep_editor_4_phase_day_cycle)) },
            modifier = Modifier.testTag("eep_mode_daycycle"),
        )
    }
    EepSliderRow(
        label = stringResource(R.string.world_eep_slider_time_of_day_scrub),
        value = draft.timeOfDayFraction,
        range = 0f..1f,
        display = formatCycleHour(draft.timeOfDayFraction),
        tag = "eep_day_scrub",
    ) {
        onUpdateDraftAndPreview { d ->
            d.copy(timeOfDayFraction = it, useFourPhaseCycle = true)
        }
    }
    val dayLengthHours = draft.dayLengthHours.roundToInt()
    EepSliderRow(
        label = stringResource(R.string.world_eep_slider_day_length),
        value = draft.dayLengthHours,
        range = 1f..24f,
        display = pluralStringResource(R.plurals.world_eep_slider_day_length_hours, dayLengthHours, dayLengthHours),
        tag = "eep_day_length",
        onValueChange = onDayLengthChange,
    )
}

@Composable
private fun EepEditorPinnedFooter(
    working: Boolean,
    canApplyParcel: Boolean,
    onRequestApplyParcel: () -> Unit,
    onRequestApplyRegion: () -> Unit,
    onLoadInventory: () -> Unit,
    onOpenSaveDialog: () -> Unit,
    onRevert: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eep_pinned_footer"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = onRequestApplyParcel,
                enabled = !working && canApplyParcel,
                variant = ThemedButtonVariant.TONAL,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_apply_parcel"),
            ) {
                Icon(LinkpointIcons.World.LandmarkPin, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.world_eep_editor_apply_to_parcel),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onRequestApplyRegion,
                enabled = !working,
                variant = ThemedButtonVariant.TONAL,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_apply_region"),
            ) {
                Icon(Icons.Filled.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.world_eep_editor_apply_to_region),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            ThemedButton(
                onClick = onLoadInventory,
                enabled = !working,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_load_inventory_button"),
            ) {
                Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.world_eep_editor_load_from_inventory),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onOpenSaveDialog,
                enabled = !working,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_open_save_dialog_button"),
            ) {
                Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.world_gesture_editor_action_save),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onRevert,
                enabled = !working,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_revert_local"),
            ) {
                Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.world_eep_editor_revert),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EepSaveToInventoryDialog(
    host: ViewerHost,
    assetName: String,
    onAssetNameChange: (String) -> Unit,
    saveTargetIndex: Int,
    onSelectSaveTarget: (Int) -> Unit,
    working: Boolean,
    onDismiss: () -> Unit,
    onConfirmSave: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(R.string.world_eep_section_save_settings_asset),
        subtitle = stringResource(R.string.world_eep_editor_save_to_inventory_settings_folder),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("eep_save_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_save_cancel"),
            ) {
                Text(stringResource(R.string.world_eep_editor_confirm_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirmSave,
                enabled = !working,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_save_inventory_button"),
            ) {
                Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_gesture_editor_action_save))
            }
        },
    ) {
        ThemedTextField(
            value = assetName,
            onValueChange = onAssetNameChange,
            label = { Text(stringResource(R.string.world_eep_editor_settings_asset_name)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("eep_asset_name_input"),
        )
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
        ) {
            listOf(
                Triple(0, R.string.enum_eep_tab_day_cycle, "eep_save_target_day_cycle"),
                Triple(1, R.string.enum_eep_tab_sky, "eep_save_target_sky"),
                Triple(2, R.string.enum_eep_tab_water, "eep_save_target_water"),
            ).forEach { (idx, labelRes, tag) ->
                ThemedChip(
                    selected = saveTargetIndex == idx,
                    onClick = { onSelectSaveTarget(idx) },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(tag),
                )
            }
        }
    }
}

private fun saveTargetIndexForTab(tab: EepTab): Int = when (tab) {
    EepTab.DAY_CYCLE -> 0
    EepTab.SKY -> 1
    EepTab.WATER -> 2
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
    ThemedLabeledSlider(
        label = label,
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onValueChange,
        valueRange = range,
        valueFormatter = { display },
        sliderModifier = Modifier.testTag(tag),
    )
}

private fun fmt2(v: Float): String = LocaleFormatters.formatDecimal(v, decimals = 2)

private fun formatCycleHour(frac: Float): String {
    val totalMinutes = (frac.coerceIn(0f, 1f) * 24f * 60f).roundToInt() % (24 * 60)
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return LocaleFormatters.format("%02d:%02d SLT-cycle", h, m)
}
