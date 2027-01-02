package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal enum class EepTab(val label: String, @param:StringRes val labelRes: Int) {
    SKY("Sky", labelRes = FeatureWorldToolsR.string.enum_eep_tab_sky),
    WATER("Water", labelRes = FeatureWorldToolsR.string.enum_eep_tab_water),
    DAY_CYCLE("Day Cycle", labelRes = FeatureWorldToolsR.string.enum_eep_tab_day_cycle),
}

internal enum class GridApplyScope { PARCEL, REGION }

internal enum class EepInventoryPickerMode {
    REPLACE_EDITOR,
    LOAD_KEYFRAME,
    LOAD_TRACK,
}

internal const val EEP_OVERRIDE_EPSILON = 1e-3f

internal val EEP_DEFAULT_EXPANDED_GROUPS = setOf(
    "sun_moon_geometry",
    "water_absorption_fog",
)

internal fun Float.differsFrom(other: Float): Boolean = abs(this - other) > EEP_OVERRIDE_EPSILON

internal data class EepGroupOverrides(
    val sunMoonGeometry: Boolean,
    val sunlightHorizon: Boolean,
    val atmosphereCloudsIbl: Boolean,
    val waterAbsorptionFog: Boolean,
    val surfaceReflections: Boolean,
)

internal fun computeEepGroupOverrides(
    draft: EepDraftState,
    baseline: EepDraftState,
): EepGroupOverrides = EepGroupOverrides(
    sunMoonGeometry = draft.sunId != baseline.sunId ||
        draft.moonId != baseline.moonId ||
        draft.sunAzimuth.differsFrom(baseline.sunAzimuth) ||
        draft.sunElevation.differsFrom(baseline.sunElevation) ||
        draft.sunScale.differsFrom(baseline.sunScale) ||
        draft.moonScale.differsFrom(baseline.moonScale) ||
        draft.glowSize.differsFrom(baseline.glowSize) ||
        draft.glowFocus.differsFrom(baseline.glowFocus) ||
        draft.moonBrightness.differsFrom(baseline.moonBrightness) ||
        draft.starBrightness.differsFrom(baseline.starBrightness) ||
        draft.moonAzimuth.differsFrom(baseline.moonAzimuth) ||
        draft.moonElevation.differsFrom(baseline.moonElevation),
    sunlightHorizon = draft.sunlightR.differsFrom(baseline.sunlightR) ||
        draft.sunlightG.differsFrom(baseline.sunlightG) ||
        draft.sunlightB.differsFrom(baseline.sunlightB) ||
        draft.ambientLevel.differsFrom(baseline.ambientLevel) ||
        draft.blueHorizonR.differsFrom(baseline.blueHorizonR) ||
        draft.blueHorizonG.differsFrom(baseline.blueHorizonG) ||
        draft.blueHorizonB.differsFrom(baseline.blueHorizonB),
    atmosphereCloudsIbl = draft.cloudId != baseline.cloudId ||
        draft.hazeHorizon.differsFrom(baseline.hazeHorizon) ||
        draft.hazeDensity.differsFrom(baseline.hazeDensity) ||
        draft.cloudShadow.differsFrom(baseline.cloudShadow) ||
        draft.cloudScale.differsFrom(baseline.cloudScale) ||
        draft.cloudColorR.differsFrom(baseline.cloudColorR) ||
        draft.cloudColorG.differsFrom(baseline.cloudColorG) ||
        draft.cloudColorB.differsFrom(baseline.cloudColorB) ||
        draft.cloudScrollX.differsFrom(baseline.cloudScrollX) ||
        draft.cloudScrollY.differsFrom(baseline.cloudScrollY) ||
        draft.cloudVariance.differsFrom(baseline.cloudVariance) ||
        draft.gamma.differsFrom(baseline.gamma) ||
        draft.probeAmbiance.differsFrom(baseline.probeAmbiance),
    waterAbsorptionFog = draft.fogR.differsFrom(baseline.fogR) ||
        draft.fogG.differsFrom(baseline.fogG) ||
        draft.fogB.differsFrom(baseline.fogB) ||
        draft.waterFogDensity.differsFrom(baseline.waterFogDensity) ||
        draft.underwaterFogMod.differsFrom(baseline.underwaterFogMod),
    surfaceReflections = draft.waterNormalMap != baseline.waterNormalMap ||
        draft.fresnelScale.differsFrom(baseline.fresnelScale) ||
        draft.fresnelOffset.differsFrom(baseline.fresnelOffset) ||
        draft.blurMultiplier.differsFrom(baseline.blurMultiplier) ||
        draft.wave1DirectionX.differsFrom(baseline.wave1DirectionX) ||
        draft.wave1DirectionY.differsFrom(baseline.wave1DirectionY) ||
        draft.wave2DirectionX.differsFrom(baseline.wave2DirectionX) ||
        draft.wave2DirectionY.differsFrom(baseline.wave2DirectionY) ||
        draft.normalScaleX.differsFrom(baseline.normalScaleX) ||
        draft.normalScaleY.differsFrom(baseline.normalScaleY) ||
        draft.normalScaleZ.differsFrom(baseline.normalScaleZ) ||
        draft.scaleAbove.differsFrom(baseline.scaleAbove) ||
        draft.scaleBelow.differsFrom(baseline.scaleBelow),
)

internal fun saveTargetIndexForTab(tab: EepTab): Int = when (tab) {
    EepTab.DAY_CYCLE -> 0
    EepTab.SKY -> 1
    EepTab.WATER -> 2
}

@Composable
internal fun EepDiscardConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDestructiveDialog(
        title = stringResource(ViewerResourceBridge.stringResByName("world_studio_discard_edits_title", "Discard unsaved edits?")),
        message = stringResource(FeatureWorldToolsR.string.world_eep_editor_discard_body),
        confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_confirm", "Discard")),
        dismissLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_keep", "Keep editing")),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmTestTag = "eep_discard_confirm",
        dismissTestTag = "eep_discard_cancel",
    )
}

internal class EepEditorController(
    private val host: ViewerHost,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val eepContext: android.content.Context,
    private val defaultAssetName: String,
    initialDraft: EepDraftState,
) {
    var activeTab by mutableStateOf(EepTab.SKY)
    var localCollapsed by mutableStateOf(false)
    var working by mutableStateOf(false)
    var statusText by mutableStateOf<String?>(null)
    var errorText by mutableStateOf<String?>(null)
    var assetName by mutableStateOf(defaultAssetName)
    var saveTargetIndex by mutableIntStateOf(0) // 0 = Day Cycle, 1 = Sky, 2 = Water
    var pendingGridApply by mutableStateOf<GridApplyScope?>(null)
    var inventoryPickerMode by mutableStateOf<EepInventoryPickerMode?>(null)
    var pickingTextureSlot by mutableStateOf<EepTextureSlot?>(null)
    var textureDisplayNames by mutableStateOf<Map<UUID, String>>(emptyMap())
    var showSaveDialog by mutableStateOf(false)
    var showCameraMatcher by mutableStateOf(false)
    var isTimelinePlaying by mutableStateOf(false)
    var draft by mutableStateOf(initialDraft)
    var baselineDraft by mutableStateOf(initialDraft)
    var expandedGroups by mutableStateOf(EEP_DEFAULT_EXPANDED_GROUPS)
    var showDiscardConfirm by mutableStateOf(false)

    val isDirty: Boolean
        get() = draft != baselineDraft

    fun onToggleGroup(groupId: String) {
        expandedGroups = if (groupId in expandedGroups) {
            expandedGroups - groupId
        } else {
            expandedGroups + groupId
        }
    }

    fun previewLocally(state: EepDraftState, previewDayCycle: Boolean = activeTab == EepTab.DAY_CYCLE) {
        if (previewDayCycle || (state.hasMultiTrackOrMultiFrameCycle() && activeTab == EepTab.DAY_CYCLE)) {
            val cycle = state.buildDayCycle(assetName)
            host.session.setPreviewDayCycle(
                dayCycle = cycle,
                dayLength = (state.dayLengthHours * 3600f).toDouble(),
                scrubFraction = state.timeOfDayFraction.toDouble(),
                dayOffset = state.dayOffsetSeconds(),
                trackAltitudes = state.trackAltitudesMeters(),
                previewTrack = if (state.selectedTrack in 1..4) state.selectedTrack else 1,
            )
        } else {
            host.session.setFixedEnvironment(state.buildSky(), state.buildWater(), null)
        }
    }

    suspend fun loadSettingsItemIntoEditor(item: InventoryItem) {
        working = true
        errorText = null
        statusText = null
        try {
            val applied = host.auroraWeather.applyInventorySettingsLocally(item)
            if (applied == null) {
                errorText = eepContext.getString(
                    ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."),
                )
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
                statusText = eepContext.getString(FeatureWorldToolsR.string.world_eep_status_loaded, item.name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.toUserFacingError(
                eepContext,
                FeatureWorldToolsR.string.world_eep_error_load_settings,
                logTag = "EepEditorDialog",
            )
        } finally {
            working = false
        }
    }

    suspend fun loadSettingsItemIntoDayCycle(item: InventoryItem, loadWholeTrack: Boolean, envLockedByRlva: Boolean) {
        if (envLockedByRlva || !host.session.rlva.canSetEnvironment()) {
            errorText = eepContext.getString(
                ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."),
            )
            statusText = null
            return
        }
        working = true
        errorText = null
        statusText = null
        try {
            val resolved = host.session.inventory.value.resolveItem(item)
            val resolvedAssetId = resolved.assetId?.takeUnless {
                it.mostSignificantBits == 0L && it.leastSignificantBits == 0L
            } ?: throw IllegalArgumentException("This Settings item has no valid asset UUID.")
            val parsed = host.session.settingsAssets.fetch(resolvedAssetId)
            val updated = if (loadWholeTrack) {
                draft.loadTrackFromParsed(parsed)
            } else {
                draft.applyAssetToSelectedKeyframe(parsed)
            }
            if (updated == null) {
                errorText = eepContext.getString(FeatureWorldToolsR.string.world_eep_error_incompatible_track_asset)
            } else {
                draft = updated
                previewLocally(updated, previewDayCycle = true)
                statusText = eepContext.getString(
                    if (loadWholeTrack) {
                        FeatureWorldToolsR.string.world_eep_status_track_loaded
                    } else {
                        FeatureWorldToolsR.string.world_eep_status_keyframe_loaded
                    },
                    item.name.ifBlank { parsed.name },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.toUserFacingError(
                eepContext,
                FeatureWorldToolsR.string.world_eep_error_load_settings,
                logTag = "EepEditorDialog",
            )
        } finally {
            working = false
        }
    }

    fun updateDraftAndPreview(transform: (EepDraftState) -> EepDraftState) {
        val next = transform(draft)
        draft = next
        previewLocally(next)
    }

    fun updateSkyDraftAndPreview(transform: (EepDraftState) -> EepDraftState) {
        val next = transform(draft).syncSkySliderEdit()
        draft = next
        previewLocally(next, previewDayCycle = false)
    }

    fun updateWaterDraftAndPreview(transform: (EepDraftState) -> EepDraftState) {
        val next = transform(draft).syncWaterSliderEdit()
        draft = next
        previewLocally(next, previewDayCycle = false)
    }

    fun applyMatchedLighting(matched: EepDraftState, envLockedByRlva: Boolean) {
        if (envLockedByRlva) {
            errorText = eepContext.getString(
                ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."),
            )
            statusText = null
            return
        }
        val synced = matched.syncSkySliderEdit()
        draft = synced
        previewLocally(synced, previewDayCycle = false)
        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Matched",
            azimuthDeg = synced.sunAzimuth,
            elevationDeg = synced.sunElevation,
            activeAssetId = null,
        )
        errorText = null
        statusText = eepContext.getString(FeatureWorldToolsR.string.world_eep_match_status_applied)
    }

    fun executeGridApply(applyScope: GridApplyScope, parcelLocalId: Int?) {
        val parcelId = if (applyScope == GridApplyScope.PARCEL) {
            parcelLocalId ?: return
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
                val cycle = if (snapshot.hasMultiTrackOrMultiFrameCycle()) {
                    snapshot.buildDayCycle(assetName)
                } else {
                    null
                }
                val applied = host.session.applyEnvironmentToGrid(
                    sky = sky,
                    water = water,
                    parcelLocalId = parcelId,
                    dayLength = (snapshot.dayLengthHours * 3600f).toDouble(),
                    dayCycleOverride = cycle,
                    dayOffset = snapshot.dayOffsetSeconds(),
                    trackAltitudes = snapshot.trackAltitudesMeters(),
                )
                if (applied) {
                    baselineDraft = snapshot
                    statusText = if (applyScope == GridApplyScope.PARCEL) {
                        eepContext.getString(FeatureWorldToolsR.string.world_eep_status_applied_parcel)
                    } else {
                        eepContext.getString(FeatureWorldToolsR.string.world_eep_status_applied_region)
                    }
                } else {
                    statusText = null
                    errorText = eepContext.getString(
                        ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val fallbackResId = if (applyScope == GridApplyScope.PARCEL) {
                    FeatureWorldToolsR.string.world_eep_error_parcel_denied
                } else {
                    FeatureWorldToolsR.string.world_eep_error_region_estate_manager
                }
                errorText = e.toUserFacingError(eepContext, fallbackResId, logTag = "EepEditorDialog")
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

                    else -> if (snapshot.hasMultiTrackOrMultiFrameCycle()) {
                        snapshot.buildDayCycle(targetName)
                    } else {
                        EnvironmentSerializer.singleFrameDayCycle(sky, water, targetName)
                    }
                }
                val xml = EnvironmentSerializer.toSettingsAssetXml(map)
                val savedName = targetName.trim().ifBlank { defaultAssetName }
                val _ = host.session.saveSettingsAsset(savedName, xml)
                baselineDraft = snapshot
                statusText = eepContext.getString(
                    ViewerResourceBridge.stringResByName("world_eep_status_saved", "Saved Settings asset to Inventory (%1\$s)"),
                    savedName,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.toUserFacingError(
                    eepContext,
                    FeatureWorldToolsR.string.world_eep_error_save_settings,
                    logTag = "EepEditorDialog",
                )
            } finally {
                working = false
            }
        }
    }

    fun revertToSharedEnvironment() {
        isTimelinePlaying = false
        if (host.auroraWeather.useSharedEnvironment()) {
            val reverted = EepDraftState.fromEnvironment(host.session.environment.value)
            draft = reverted
            baselineDraft = reverted
            statusText = eepContext.getString(FeatureWorldToolsR.string.world_eep_status_reverted)
            errorText = null
        } else {
            statusText = null
            errorText = eepContext.getString(
                ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."),
            )
        }
    }

    fun canDismissNow(): Boolean = when {
        working -> false

        draft != baselineDraft -> {
            showDiscardConfirm = true
            false
        }

        else -> true
    }

    fun handlePickedPhotoUri(uri: android.net.Uri?, envLockedByRlva: Boolean) {
        if (uri == null || working || envLockedByRlva) return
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
                applyMatchedLighting(matched, envLockedByRlva)
            } else {
                errorText = eepContext.getString(FeatureWorldToolsR.string.world_eep_match_error_unreadable)
            }
        }
    }

    fun handleInventorySelection(mode: EepInventoryPickerMode, item: InventoryItem, envLockedByRlva: Boolean) {
        inventoryPickerMode = null
        when (mode) {
            EepInventoryPickerMode.REPLACE_EDITOR -> scope.launch { loadSettingsItemIntoEditor(item) }

            EepInventoryPickerMode.LOAD_KEYFRAME -> scope.launch {
                loadSettingsItemIntoDayCycle(item, loadWholeTrack = false, envLockedByRlva = envLockedByRlva)
            }

            EepInventoryPickerMode.LOAD_TRACK -> scope.launch {
                loadSettingsItemIntoDayCycle(item, loadWholeTrack = true, envLockedByRlva = envLockedByRlva)
            }
        }
    }
}

@Composable
internal fun rememberEepEditorController(
    host: ViewerHost,
    envLockedByRlva: Boolean,
    tabScrollState: androidx.compose.foundation.ScrollState,
    onDismissGuardStateChange: ((canDismiss: Boolean, isWorking: Boolean) -> Unit)?,
): EepEditorController {
    val scope = rememberCoroutineScope()
    val eepContext = LocalContext.current
    val defaultAssetName = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_default_asset_name", "Linkpoint Environment"))
    val controller = remember(host) {
        EepEditorController(
            host = host,
            scope = scope,
            eepContext = eepContext,
            defaultAssetName = defaultAssetName,
            initialDraft = EepDraftState.fromEnvironment(host.session.environment.value),
        )
    }

    LaunchedEffect(envLockedByRlva) {
        if (envLockedByRlva) {
            controller.showCameraMatcher = false
            controller.isTimelinePlaying = false
            controller.pickingTextureSlot = null
        }
    }

    LaunchedEffect(controller.activeTab) {
        tabScrollState.scrollTo(0)
        if (controller.activeTab != EepTab.DAY_CYCLE) {
            controller.isTimelinePlaying = false
        }
    }

    LaunchedEffect(controller.isTimelinePlaying, controller.activeTab, envLockedByRlva) {
        if (envLockedByRlva) {
            controller.isTimelinePlaying = false
            return@LaunchedEffect
        }
        if (!controller.isTimelinePlaying || controller.activeTab != EepTab.DAY_CYCLE) return@LaunchedEffect
        while (true) {
            delay(80L)
            if (envLockedByRlva || !host.session.rlva.canSetEnvironment()) {
                controller.isTimelinePlaying = false
                return@LaunchedEffect
            }
            val nextFrac = (controller.draft.timeOfDayFraction + 0.008f) % 1f
            val next = controller.draft.copy(timeOfDayFraction = nextFrac, useFourPhaseCycle = true)
            controller.draft = next
            controller.previewLocally(next, previewDayCycle = true)
        }
    }

    LaunchedEffect(host) {
        host.pendingEepEditorSettingsItem.collect { pending ->
            if (pending != null) {
                val item = host.auroraWeather.consumePendingEepEditorSettingsItem() ?: return@collect
                controller.loadSettingsItemIntoEditor(item)
            }
        }
    }

    RegisterDockedToolDismissGuard(controller::canDismissNow)
    LaunchedEffect(controller.working, controller.isDirty, onDismissGuardStateChange) {
        onDismissGuardStateChange?.invoke(!controller.working && !controller.isDirty, controller.working)
    }

    return controller
}

@Composable
internal fun EepEditorModalHosts(
    host: ViewerHost,
    controller: EepEditorController,
    envLockedByRlva: Boolean,
    onDismiss: () -> Unit,
) {
    if (controller.showCameraMatcher && !envLockedByRlva) {
        EepCameraLightingCaptureDialog(
            baseDraft = controller.draft,
            onMatched = { matched ->
                controller.showCameraMatcher = false
                controller.applyMatchedLighting(matched, envLockedByRlva)
            },
            onDismiss = { controller.showCameraMatcher = false },
        )
    }

    controller.pickingTextureSlot?.let { slot ->
        val slotLabel = stringResource(slot.labelRes)
        InventoryAssetPickerSheet(
            host = host,
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            title = stringResource(FeatureWorldToolsR.string.world_eep_pick_texture_title, slotLabel),
            onSelect = { assetId, itemName ->
                if (itemName.isNotBlank()) {
                    controller.textureDisplayNames = controller.textureDisplayNames + (assetId to itemName)
                }
                if (slot.isWaterSlot) {
                    controller.updateWaterDraftAndPreview { d -> slot.applyTexture(d, assetId) }
                } else {
                    controller.updateSkyDraftAndPreview { d -> slot.applyTexture(d, assetId) }
                }
                controller.pickingTextureSlot = null
            },
            onDismiss = { controller.pickingTextureSlot = null },
        )
    }

    controller.inventoryPickerMode?.let { mode ->
        MyEnvironmentsPickerSheet(
            host = host,
            onDismiss = { controller.inventoryPickerMode = null },
            onSelectItem = { item ->
                controller.handleInventorySelection(mode, item, envLockedByRlva)
            },
            showUseSharedButton = false,
        )
    }

    if (controller.showDiscardConfirm) {
        EepDiscardConfirmDialog(
            onConfirm = {
                controller.showDiscardConfirm = false
                controller.isTimelinePlaying = false
                controller.draft = controller.baselineDraft
                controller.previewLocally(controller.baselineDraft)
                onDismiss()
            },
            onDismiss = { controller.showDiscardConfirm = false },
        )
    }
}
