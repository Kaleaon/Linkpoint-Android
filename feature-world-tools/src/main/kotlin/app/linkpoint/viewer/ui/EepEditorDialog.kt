package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private enum class EepTab(val label: String, @param:StringRes val labelRes: Int) {
    SKY("Sky", labelRes = FeatureWorldToolsR.string.enum_eep_tab_sky),
    WATER("Water", labelRes = FeatureWorldToolsR.string.enum_eep_tab_water),
    DAY_CYCLE("Day Cycle", labelRes = FeatureWorldToolsR.string.enum_eep_tab_day_cycle),
}

private enum class GridApplyScope { PARCEL, REGION }

private enum class EepInventoryPickerMode {
    REPLACE_EDITOR,
    LOAD_KEYFRAME,
    LOAD_TRACK,
}

private const val EEP_OVERRIDE_EPSILON = 1e-3f

private val EEP_DEFAULT_EXPANDED_GROUPS = setOf(
    "sun_moon_geometry",
    "water_absorption_fog",
)

private fun Float.differsFrom(other: Float): Boolean = abs(this - other) > EEP_OVERRIDE_EPSILON

private data class EepGroupOverrides(
    val sunMoonGeometry: Boolean,
    val sunlightHorizon: Boolean,
    val atmosphereCloudsIbl: Boolean,
    val waterAbsorptionFog: Boolean,
    val surfaceReflections: Boolean,
)

private fun computeEepGroupOverrides(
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

/**
 * Non-blocking EEP Environment Studio side drawer supporting live Sky, Water, texture pickers,
 * and 5-track Day Cycle timeline authoring over the 3D viewport, header peek collapse, guarded
 * Parcel/Region `ExtEnvironment` apply, and saving EEP Settings assets to Inventory.
 */
@Composable
fun EepEditorDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    scopedApplyTarget: EepAdminScope? = null,
    onDismissGuardStateChange: ((canDismiss: Boolean, isWorking: Boolean) -> Unit)? = null,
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
    val defaultAssetName = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_default_asset_name", "Linkpoint Environment"))
    var assetName by remember { mutableStateOf(defaultAssetName) }
    var saveTargetIndex by remember { mutableIntStateOf(0) } // 0 = Day Cycle, 1 = Sky, 2 = Water
    var pendingGridApply by remember { mutableStateOf<GridApplyScope?>(null) }
    var inventoryPickerMode by remember { mutableStateOf<EepInventoryPickerMode?>(null) }
    var pickingTextureSlot by remember { mutableStateOf<EepTextureSlot?>(null) }
    var textureDisplayNames by remember { mutableStateOf<Map<UUID, String>>(emptyMap()) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showCameraMatcher by remember { mutableStateOf(false) }
    var isTimelinePlaying by remember { mutableStateOf(false) }
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val tabScrollState = rememberScrollState()
    val eepContext = LocalContext.current
    val initialDraft = remember { EepDraftState.fromEnvironment(host.session.environment.value) }
    var draft by remember { mutableStateOf(initialDraft) }
    var baselineDraft by remember { mutableStateOf(initialDraft) }
    var expandedGroups by remember { mutableStateOf(EEP_DEFAULT_EXPANDED_GROUPS) }
    val onToggleGroup: (String) -> Unit = { groupId ->
        expandedGroups = if (groupId in expandedGroups) {
            expandedGroups - groupId
        } else {
            expandedGroups + groupId
        }
    }
    val groupOverrides = remember(draft, baselineDraft) {
        computeEepGroupOverrides(draft = draft, baseline = baselineDraft)
    }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val isDirty = draft != baselineDraft

    val resolvedTextureNames = remember(inventory.items, textureDisplayNames) {
        buildMap {
            for (folderItems in inventory.items.values) {
                for (item in folderItems) {
                    val assetId = item.assetId
                    if (assetId != null && item.assetType == InventoryActionLogic.ASSET_TEXTURE && item.name.isNotBlank()) {
                        putIfAbsent(assetId, item.name)
                    }
                }
            }
            putAll(textureDisplayNames)
        }
    }

    LaunchedEffect(envLockedByRlva) {
        if (envLockedByRlva) {
            showCameraMatcher = false
            isTimelinePlaying = false
            pickingTextureSlot = null
        }
    }

    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.EEP_LIGHTING_MATCH,
        onGranted = {
            if (!envLockedByRlva) {
                errorText = null
                showCameraMatcher = true
            }
        },
        onDenied = {
            errorText = eepContext.getString(FeatureWorldToolsR.string.world_eep_match_camera_permission_denied)
        },
    )

    LaunchedEffect(activeTab) {
        tabScrollState.scrollTo(0)
        if (activeTab != EepTab.DAY_CYCLE) {
            isTimelinePlaying = false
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

    LaunchedEffect(isTimelinePlaying, activeTab, envLockedByRlva) {
        if (envLockedByRlva) {
            isTimelinePlaying = false
            return@LaunchedEffect
        }
        if (!isTimelinePlaying || activeTab != EepTab.DAY_CYCLE) return@LaunchedEffect
        while (true) {
            delay(80L)
            if (envLockedByRlva || !host.session.rlva.canSetEnvironment()) {
                isTimelinePlaying = false
                return@LaunchedEffect
            }
            val nextFrac = (draft.timeOfDayFraction + 0.008f) % 1f
            val next = draft.copy(timeOfDayFraction = nextFrac, useFourPhaseCycle = true)
            draft = next
            previewLocally(next, previewDayCycle = true)
        }
    }

    suspend fun loadSettingsItemIntoEditor(item: InventoryItem) {
        working = true
        errorText = null
        statusText = null
        try {
            val applied = host.auroraWeather.applyInventorySettingsLocally(item)
            if (applied == null) {
                errorText = eepContext.getString(ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."))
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

    suspend fun loadSettingsItemIntoDayCycle(item: InventoryItem, loadWholeTrack: Boolean) {
        if (envLockedByRlva || !host.session.rlva.canSetEnvironment()) {
            errorText = eepContext.getString(ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."))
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

    LaunchedEffect(host) {
        host.pendingEepEditorSettingsItem.collect { pending ->
            if (pending != null) {
                val item = host.auroraWeather.consumePendingEepEditorSettingsItem() ?: return@collect
                loadSettingsItemIntoEditor(item)
            }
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

    fun applyMatchedLighting(matched: EepDraftState) {
        if (envLockedByRlva) {
            errorText = eepContext.getString(ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."))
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
                errorText = eepContext.getString(FeatureWorldToolsR.string.world_eep_match_error_unreadable)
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
                statusText = eepContext.getString(ViewerResourceBridge.stringResByName("world_eep_status_saved", "Saved Settings asset to Inventory (%1\$s)"), savedName)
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

    val canDismissNow: () -> Boolean = {
        when {
            working -> false

            draft != baselineDraft -> {
                showDiscardConfirm = true
                false
            }

            else -> true
        }
    }
    val requestClose: () -> Unit = {
        if (canDismissNow()) {
            isTimelinePlaying = false
            onDismiss()
        }
    }
    RegisterDockedToolDismissGuard(canDismissNow)
    LaunchedEffect(working, isDirty, onDismissGuardStateChange) {
        onDismissGuardStateChange?.invoke(!working && !isDirty, working)
    }

    val subtitle = parcel?.name?.takeIf { it.isNotBlank() }?.let {
        stringResource(FeatureWorldToolsR.string.world_eep_subtitle_parcel, it)
    } ?: stringResource(FeatureWorldToolsR.string.world_eep_subtitle_local_region)

    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.world_eep_editor_eep_environment_studio),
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
                expandContentDescription = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_peek_expand", "Expand EEP Editor")),
                collapseContentDescription = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_peek_collapse", "Collapse EEP Editor to inspect 3D scene")),
            )
        },
        scrollableBody = false,
        compactBodyHeaderReserve = 200.dp,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("eep_editor_dialog"),
    ) {
        val adaptiveSheetSpec = LocalAdaptiveSheetSpec.current
        val renderTabSelector: @Composable () -> Unit = {
            ThemedSegmentedSelector(
                options = EepTab.entries.map { tab ->
                    ThemedSegmentedOption(
                        value = tab,
                        label = stringResource(tab.labelRes),
                        icon = when (tab) {
                            EepTab.SKY -> LinkpointIcons.World.EnvironmentSun
                            EepTab.WATER -> LinkpointIcons.World.Water
                            EepTab.DAY_CYCLE -> LinkpointIcons.Status.PresenceAway
                        },
                        testTag = "eep_tab_${tab.name.lowercase()}",
                    )
                },
                selectedValue = activeTab,
                onSelect = { activeTab = it },
                compact = true,
            )
        }
        val renderTabBodyContent: @Composable () -> Unit = {
            when (activeTab) {
                EepTab.SKY -> EepSkyTabContent(
                    draft = draft,
                    working = working,
                    envLockedByRlva = envLockedByRlva,
                    textureNames = resolvedTextureNames,
                    expandedGroups = expandedGroups,
                    overrides = groupOverrides,
                    onToggleGroup = onToggleGroup,
                    onMatchFromPhoto = {
                        if (working || envLockedByRlva) return@EepSkyTabContent
                        errorText = null
                        val _ = photoMatcherLauncher.safeLaunch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        ) {
                            errorText = eepContext.getString(ViewerResourceBridge.stringResByName("picker_photo_unavailable", "No photo picker app is available on this device."))
                        }
                    },
                    onMatchFromCamera = {
                        if (working || envLockedByRlva) return@EepSkyTabContent
                        errorText = null
                        if (!hasCameraHardware(eepContext)) {
                            errorText = eepContext.getString(ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device."))
                        } else {
                            cameraPermissionRequester.request()
                        }
                    },
                    onPickTexture = { slot ->
                        if (!working && !envLockedByRlva) {
                            pickingTextureSlot = slot
                        }
                    },
                    onResetTexture = { slot ->
                        updateSkyDraftAndPreview { d -> slot.resetToDefault(d) }
                    },
                    onUpdateDraftAndPreview = ::updateSkyDraftAndPreview,
                )

                EepTab.WATER -> EepWaterTabContent(
                    draft = draft,
                    working = working,
                    envLockedByRlva = envLockedByRlva,
                    textureNames = resolvedTextureNames,
                    expandedGroups = expandedGroups,
                    overrides = groupOverrides,
                    onToggleGroup = onToggleGroup,
                    onPickTexture = { slot ->
                        if (!working && !envLockedByRlva) {
                            pickingTextureSlot = slot
                        }
                    },
                    onResetTexture = { slot ->
                        updateWaterDraftAndPreview { d -> slot.resetToDefault(d) }
                    },
                    onUpdateDraftAndPreview = ::updateWaterDraftAndPreview,
                )

                EepTab.DAY_CYCLE -> EepDayCycleTabContent(
                    draft = draft,
                    isPlaying = isTimelinePlaying,
                    working = working,
                    envLockedByRlva = envLockedByRlva,
                    onTogglePlay = {
                        if (!working && !envLockedByRlva) {
                            isTimelinePlaying = !isTimelinePlaying
                        }
                    },
                    onSelectTrack = { track ->
                        isTimelinePlaying = false
                        updateDraftAndPreview { d -> d.selectTrack(track) }
                    },
                    onSelectKeyframe = { idx ->
                        isTimelinePlaying = false
                        updateDraftAndPreview { d -> d.selectKeyframe(idx) }
                    },
                    onMoveKeyframe = { idx, frac ->
                        isTimelinePlaying = false
                        updateDraftAndPreview { d -> d.moveKeyframe(d.selectedTrack, idx, frac.toDouble()) }
                    },
                    onScrub = { frac ->
                        isTimelinePlaying = false
                        updateDraftAndPreview { d -> d.copy(timeOfDayFraction = frac, useFourPhaseCycle = true) }
                    },
                    onAddKeyframe = {
                        isTimelinePlaying = false
                        updateDraftAndPreview { d -> d.addKeyframeAt(d.timeOfDayFraction.toDouble()) }
                    },
                    onLoadAssetToKeyframe = {
                        if (!working && !envLockedByRlva) {
                            isTimelinePlaying = false
                            inventoryPickerMode = EepInventoryPickerMode.LOAD_KEYFRAME
                        }
                    },
                    onDeleteKeyframe = {
                        isTimelinePlaying = false
                        updateDraftAndPreview { d -> d.deleteSelectedKeyframe() }
                    },
                    onCloneTrack = {
                        isTimelinePlaying = false
                        updateDraftAndPreview { d -> d.cloneTrack() }
                        statusText = eepContext.getString(FeatureWorldToolsR.string.world_eep_status_track_cloned)
                        errorText = null
                    },
                    onLoadTrack = {
                        if (!working && !envLockedByRlva) {
                            isTimelinePlaying = false
                            inventoryPickerMode = EepInventoryPickerMode.LOAD_TRACK
                        }
                    },
                    onClearTrack = {
                        isTimelinePlaying = false
                        updateDraftAndPreview { d -> d.clearSelectedTrack() }
                        statusText = eepContext.getString(FeatureWorldToolsR.string.world_eep_status_track_cleared)
                        errorText = null
                    },
                    onDayLengthChange = {
                        updateDraftAndPreview { d -> d.copy(dayLengthHours = it) }
                    },
                    onDayOffsetChange = {
                        updateDraftAndPreview { d -> d.copy(dayOffsetHours = it) }
                    },
                    onAltitudeChange = { trackIdx, meters ->
                        updateDraftAndPreview { d ->
                            when (trackIdx) {
                                2 -> d.copy(trackAltitude2 = meters)
                                3 -> d.copy(trackAltitude3 = meters)
                                4 -> d.copy(trackAltitude4 = meters)
                                else -> d
                            }
                        }
                    },
                )
            }
        }
        val renderStatusAndFooter: @Composable () -> Unit = {
            if (working) {
                LinkpointLoadingState(
                    label = stringResource(FeatureWorldToolsR.string.world_eep_editor_syncing_loading),
                    layout = LinkpointLoadingLayout.Inline,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                )
            }
            errorText?.trim()?.takeIf { it.isNotEmpty() }?.let {
                ThemedInlineStatusBanner(
                    message = it,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("eep_editor_error"),
                )
            }
            statusText?.trim()?.takeIf { it.isNotEmpty() }?.let {
                ThemedInlineStatusBanner(
                    message = it,
                    tone = StatusBadgeTone.PRIMARY,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("eep_editor_status"),
                )
            }

            ThemedHorizontalDivider()
            EepEditorPinnedFooter(
                working = working,
                canApplyParcel = parcel != null && scopedApplyTarget != EepAdminScope.REGION,
                onRequestApplyParcel = { pendingGridApply = GridApplyScope.PARCEL },
                onRequestApplyRegion = { pendingGridApply = GridApplyScope.REGION },
                onLoadInventory = { inventoryPickerMode = EepInventoryPickerMode.REPLACE_EDITOR },
                onOpenSaveDialog = {
                    saveTargetIndex = saveTargetIndexForTab(activeTab)
                    showSaveDialog = true
                },
                onRevert = {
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
                },
            )
        }

        val eepDensityTokens = LocalLinkpointLook.current.densityTokens
        MovableTwoPaneLayout(
            primaryContent = { headerModifier ->
                Column(
                    modifier = headerModifier,
                    verticalArrangement = Arrangement.spacedBy(eepDensityTokens.compactSpacing),
                ) {
                    renderTabSelector()
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    if (adaptiveSheetSpec.twoColumn) {
                        renderStatusAndFooter()
                    }
                }
            },
            secondaryContent = { bodyModifier ->
                Column(
                    modifier = bodyModifier.testTag("eep_tab_body"),
                    verticalArrangement = Arrangement.spacedBy(eepDensityTokens.compactSpacing),
                ) {
                    renderTabBodyContent()
                }
            },
            layoutKey = adaptiveSheetSpec.twoColumn,
        ) { headerPane, bodyPane ->
            if (adaptiveSheetSpec.twoColumn) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("eep_editor_two_column"),
                    horizontalArrangement = Arrangement.spacedBy(eepDensityTokens.listSpacing),
                ) {
                    headerPane(Modifier.weight(0.42f))
                    bodyPane(
                        Modifier
                            .weight(0.58f)
                            .verticalScroll(tabScrollState)
                            .padding(vertical = eepDensityTokens.microSpacing),
                    )
                }
            } else {
                headerPane(Modifier.fillMaxWidth())

                bodyPane(
                    Modifier
                        .fillMaxWidth()
                        .compactChromeAdaptiveVerticalScroll(columnScope = this, state = tabScrollState)
                        .padding(vertical = LocalLinkpointDensity.current.microSpacing),
                )

                renderStatusAndFooter()
            }
        }
    }

    if (showSaveDialog) {
        EepSaveToInventoryDialog(
            host = host,
            assetName = assetName,
            onAssetNameChange = { assetName = it.take(63) },
            saveTargetIndex = saveTargetIndex,
            onSelectSaveTarget = { saveTargetIndex = it },
            working = working,
            onDismiss = { if (!working) showSaveDialog = false },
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

    pickingTextureSlot?.let { slot ->
        val slotLabel = stringResource(slot.labelRes)
        InventoryAssetPickerSheet(
            host = host,
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            title = stringResource(FeatureWorldToolsR.string.world_eep_pick_texture_title, slotLabel),
            onSelect = { assetId, itemName ->
                if (itemName.isNotBlank()) {
                    textureDisplayNames = textureDisplayNames + (assetId to itemName)
                }
                if (slot.isWaterSlot) {
                    updateWaterDraftAndPreview { d -> slot.applyTexture(d, assetId) }
                } else {
                    updateSkyDraftAndPreview { d -> slot.applyTexture(d, assetId) }
                }
                pickingTextureSlot = null
            },
            onDismiss = { pickingTextureSlot = null },
        )
    }

    inventoryPickerMode?.let { mode ->
        MyEnvironmentsPickerSheet(
            host = host,
            onDismiss = { inventoryPickerMode = null },
            onSelectItem = { item ->
                inventoryPickerMode = null
                when (mode) {
                    EepInventoryPickerMode.REPLACE_EDITOR -> scope.launch { loadSettingsItemIntoEditor(item) }
                    EepInventoryPickerMode.LOAD_KEYFRAME -> scope.launch { loadSettingsItemIntoDayCycle(item, loadWholeTrack = false) }
                    EepInventoryPickerMode.LOAD_TRACK -> scope.launch { loadSettingsItemIntoDayCycle(item, loadWholeTrack = true) }
                }
            },
            showUseSharedButton = false,
        )
    }

    val confirmScope = pendingGridApply
    if (confirmScope != null) {
        val targetName = when (confirmScope) {
            GridApplyScope.PARCEL -> parcel?.name?.takeIf { it.isNotBlank() }
                ?: stringResource(ViewerResourceBridge.stringResByName("world_current_parcel_fallback", "Current Parcel"))

            GridApplyScope.REGION -> region?.name?.takeIf { it.isNotBlank() }
                ?: stringResource(FeatureWorldToolsR.string.world_current_region_fallback)
        }
        EepGridApplyConfirmDialog(
            confirmScope = confirmScope,
            targetName = targetName,
            working = working,
            onDismiss = { pendingGridApply = null },
            onConfirm = {
                pendingGridApply = null
                executeGridApply(confirmScope)
            },
        )
    }

    if (showDiscardConfirm) {
        EepDiscardConfirmDialog(
            onConfirm = {
                showDiscardConfirm = false
                isTimelinePlaying = false
                draft = baselineDraft
                previewLocally(baselineDraft)
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
        )
    }
}

@Composable
private fun EepDiscardConfirmDialog(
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

@Composable
private fun EepGridApplyConfirmDialog(
    confirmScope: GridApplyScope,
    targetName: String,
    working: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(
            if (confirmScope == GridApplyScope.PARCEL) {
                FeatureWorldToolsR.string.world_eep_editor_confirm_parcel_title
            } else {
                FeatureWorldToolsR.string.world_eep_editor_confirm_region_title
            },
        ),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("eep_confirm_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_cancel", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = !working,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("eep_confirm_apply"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_apply", "Apply")))
            }
        },
    ) {
        Text(
            stringResource(
                if (confirmScope == GridApplyScope.PARCEL) {
                    FeatureWorldToolsR.string.world_eep_editor_confirm_parcel_body
                } else {
                    FeatureWorldToolsR.string.world_eep_editor_confirm_region_body
                },
                targetName,
            ),
        )
    }
}

@Composable
private fun EepSkyTabContent(
    draft: EepDraftState,
    working: Boolean,
    envLockedByRlva: Boolean,
    textureNames: Map<UUID, String>,
    expandedGroups: Set<String>,
    overrides: EepGroupOverrides,
    onToggleGroup: (String) -> Unit,
    onMatchFromPhoto: () -> Unit,
    onMatchFromCamera: () -> Unit,
    onPickTexture: (EepTextureSlot) -> Unit,
    onResetTexture: (EepTextureSlot) -> Unit,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val controlsEnabled = !working && !envLockedByRlva
    var moonPositionExpanded by remember { mutableStateOf(false) }
    var cloudAdvancedExpanded by remember { mutableStateOf(false) }

    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_eep_section_match_lighting))
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_eep_match_from_photo),
            icon = LinkpointIcons.Media.PhotoLibrary,
            enabled = controlsEnabled,
            onClick = onMatchFromPhoto,
            labelMaxLines = 2,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_match_photo"),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_eep_match_from_camera),
            icon = LinkpointIcons.Media.CameraSnapshot,
            enabled = controlsEnabled,
            onClick = onMatchFromCamera,
            labelMaxLines = 2,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_match_camera"),
        )
    }
    if (envLockedByRlva) {
        Text(
            text = stringResource(ViewerResourceBridge.stringResByName("world_phototools_sky_env_locked_rlva", "Sky & environment edits locked by RLVa (@setenv=n)")),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
            modifier = Modifier.testTag("eep_rlva_env_locked"),
        )
    }
    ThemedHorizontalDivider(Modifier.padding(vertical = LocalLinkpointDensity.current.microSpacing))

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_sun_moon_geometry),
        icon = LinkpointIcons.World.EnvironmentSun,
        expanded = "sun_moon_geometry" in expandedGroups,
        onToggle = { onToggleGroup("sun_moon_geometry") },
        count = 12,
        hasActiveOverride = overrides.sunMoonGeometry,
        activeBadgeTestTag = "eep_accordion_active_sun_moon_geometry",
        countBadgeTestTag = "eep_accordion_count_sun_moon_geometry",
        modifier = Modifier.testTag("eep_accordion_sun_moon_geometry"),
    ) {
        EepTexturePickerRow(
            slotLabel = stringResource(EepTextureSlot.SUN.labelRes),
            currentLabel = resolveTextureSlotLabel(
                assetId = draft.sunId,
                defaultId = null,
                textureNames = textureNames,
                defaultLabel = stringResource(FeatureWorldToolsR.string.world_eep_texture_default_none),
                customFallback = stringResource(FeatureWorldToolsR.string.world_eep_texture_custom),
            ),
            icon = LinkpointIcons.World.EnvironmentSun,
            tagPrefix = EepTextureSlot.SUN.tagPrefix,
            enabled = controlsEnabled,
            onPick = { onPickTexture(EepTextureSlot.SUN) },
            onReset = { onResetTexture(EepTextureSlot.SUN) },
        )
        EepTexturePickerRow(
            slotLabel = stringResource(EepTextureSlot.MOON.labelRes),
            currentLabel = resolveTextureSlotLabel(
                assetId = draft.moonId,
                defaultId = Env.DEFAULT_MOON,
                textureNames = textureNames,
                defaultLabel = stringResource(FeatureWorldToolsR.string.world_eep_texture_default),
                customFallback = stringResource(FeatureWorldToolsR.string.world_eep_texture_custom),
            ),
            icon = LinkpointIcons.System.DarkMode,
            tagPrefix = EepTextureSlot.MOON.tagPrefix,
            enabled = controlsEnabled,
            onPick = { onPickTexture(EepTextureSlot.MOON) },
            onReset = { onResetTexture(EepTextureSlot.MOON) },
        )
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sun_azimuth), draft.sunAzimuth, 0f..360f, "${draft.sunAzimuth.roundToInt()}°", "eep_sun_az") {
            onUpdateDraftAndPreview { d -> d.copy(sunAzimuth = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sun_elevation), draft.sunElevation, -45f..88f, "${draft.sunElevation.roundToInt()}°", "eep_sun_el") {
            onUpdateDraftAndPreview { d -> d.copy(sunElevation = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sun_scale), draft.sunScale, 0.2f..10f, fmt2(draft.sunScale), "eep_sun_scale") {
            onUpdateDraftAndPreview { d -> d.copy(sunScale = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_scale), draft.moonScale, 0.2f..10f, fmt2(draft.moonScale), "eep_moon_scale") {
            onUpdateDraftAndPreview { d -> d.copy(moonScale = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_glow_size), draft.glowSize, 0f..40f, fmt2(draft.glowSize), "eep_glow_size") {
            onUpdateDraftAndPreview { d -> d.copy(glowSize = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_glow_focus), draft.glowFocus, -10f..0f, fmt2(draft.glowFocus), "eep_glow_focus") {
            onUpdateDraftAndPreview { d -> d.copy(glowFocus = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_brightness), draft.moonBrightness, 0f..2f, fmt2(draft.moonBrightness), "eep_moon_bright") {
            onUpdateDraftAndPreview { d -> d.copy(moonBrightness = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_star_brightness), draft.starBrightness, 0f..500f, "${draft.starBrightness.roundToInt()}", "eep_star_bright") {
            onUpdateDraftAndPreview { d -> d.copy(starBrightness = it) }
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_eep_section_moon_position),
            expanded = moonPositionExpanded,
            onToggle = { moonPositionExpanded = !moonPositionExpanded },
            modifier = Modifier.testTag("eep_section_moon_position"),
        ) {
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_azimuth), draft.moonAzimuth, 0f..360f, "${draft.moonAzimuth.roundToInt()}°", "eep_moon_az") {
                onUpdateDraftAndPreview { d -> d.copy(moonAzimuth = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_elevation), draft.moonElevation, -90f..90f, "${draft.moonElevation.roundToInt()}°", "eep_moon_el") {
                onUpdateDraftAndPreview { d -> d.copy(moonElevation = it) }
            }
        }
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_sunlight_horizon),
        icon = LinkpointIcons.System.EffectsSparkle,
        expanded = "sunlight_horizon" in expandedGroups,
        onToggle = { onToggleGroup("sunlight_horizon") },
        count = 7,
        hasActiveOverride = overrides.sunlightHorizon,
        activeBadgeTestTag = "eep_accordion_active_sunlight_horizon",
        countBadgeTestTag = "eep_accordion_count_sunlight_horizon",
        modifier = Modifier.testTag("eep_accordion_sunlight_horizon"),
    ) {
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sunlight_red), draft.sunlightR, 0f..1.5f, fmt2(draft.sunlightR), "eep_sun_r") {
            onUpdateDraftAndPreview { d -> d.copy(sunlightR = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sunlight_green), draft.sunlightG, 0f..1.5f, fmt2(draft.sunlightG), "eep_sun_g") {
            onUpdateDraftAndPreview { d -> d.copy(sunlightG = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sunlight_blue), draft.sunlightB, 0f..1.5f, fmt2(draft.sunlightB), "eep_sun_b") {
            onUpdateDraftAndPreview { d -> d.copy(sunlightB = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_ambient_light), draft.ambientLevel, 0f..1f, fmt2(draft.ambientLevel), "eep_ambient") {
            onUpdateDraftAndPreview { d -> d.copy(ambientLevel = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_horizon_red), draft.blueHorizonR, 0f..1.2f, fmt2(draft.blueHorizonR), "eep_hor_r") {
            onUpdateDraftAndPreview { d -> d.copy(blueHorizonR = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_horizon_green), draft.blueHorizonG, 0f..1.2f, fmt2(draft.blueHorizonG), "eep_hor_g") {
            onUpdateDraftAndPreview { d -> d.copy(blueHorizonG = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_horizon_blue), draft.blueHorizonB, 0f..1.2f, fmt2(draft.blueHorizonB), "eep_hor_b") {
            onUpdateDraftAndPreview { d -> d.copy(blueHorizonB = it) }
        }
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_atmosphere_clouds_ibl),
        icon = LinkpointIcons.World.Compass,
        expanded = "atmosphere_clouds_ibl" in expandedGroups,
        onToggle = { onToggleGroup("atmosphere_clouds_ibl") },
        count = 13,
        hasActiveOverride = overrides.atmosphereCloudsIbl,
        activeBadgeTestTag = "eep_accordion_active_atmosphere_clouds_ibl",
        countBadgeTestTag = "eep_accordion_count_atmosphere_clouds_ibl",
        modifier = Modifier.testTag("eep_accordion_atmosphere_clouds_ibl"),
    ) {
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_haze_horizon), draft.hazeHorizon, 0f..2f, fmt2(draft.hazeHorizon), "eep_haze_hor") {
            onUpdateDraftAndPreview { d -> d.copy(hazeHorizon = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_haze_density), draft.hazeDensity, 0f..3f, fmt2(draft.hazeDensity), "eep_haze_den") {
            onUpdateDraftAndPreview { d -> d.copy(hazeDensity = it) }
        }
        EepTexturePickerRow(
            slotLabel = stringResource(EepTextureSlot.CLOUD.labelRes),
            currentLabel = resolveTextureSlotLabel(
                assetId = draft.cloudId,
                defaultId = Env.DEFAULT_CLOUD_NOISE,
                textureNames = textureNames,
                defaultLabel = stringResource(FeatureWorldToolsR.string.world_eep_texture_default),
                customFallback = stringResource(FeatureWorldToolsR.string.world_eep_texture_custom),
            ),
            icon = LinkpointIcons.System.Cloud,
            tagPrefix = EepTextureSlot.CLOUD.tagPrefix,
            enabled = controlsEnabled,
            onPick = { onPickTexture(EepTextureSlot.CLOUD) },
            onReset = { onResetTexture(EepTextureSlot.CLOUD) },
        )
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_coverage), draft.cloudShadow, 0f..1f, fmt2(draft.cloudShadow), "eep_cloud_cov") {
            onUpdateDraftAndPreview { d -> d.copy(cloudShadow = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_scale), draft.cloudScale, 0.1f..3f, fmt2(draft.cloudScale), "eep_cloud_scale") {
            onUpdateDraftAndPreview { d -> d.copy(cloudScale = it) }
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_eep_section_cloud_advanced),
            expanded = cloudAdvancedExpanded,
            onToggle = { cloudAdvancedExpanded = !cloudAdvancedExpanded },
            modifier = Modifier.testTag("eep_section_cloud_advanced"),
        ) {
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_color_red), draft.cloudColorR, 0f..1f, fmt2(draft.cloudColorR), "eep_cloud_r") {
                onUpdateDraftAndPreview { d -> d.copy(cloudColorR = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_color_green), draft.cloudColorG, 0f..1f, fmt2(draft.cloudColorG), "eep_cloud_g") {
                onUpdateDraftAndPreview { d -> d.copy(cloudColorG = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_color_blue), draft.cloudColorB, 0f..1f, fmt2(draft.cloudColorB), "eep_cloud_b") {
                onUpdateDraftAndPreview { d -> d.copy(cloudColorB = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_scroll_x), draft.cloudScrollX, -10f..10f, fmt2(draft.cloudScrollX), "eep_cloud_scroll_x") {
                onUpdateDraftAndPreview { d -> d.copy(cloudScrollX = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_scroll_y), draft.cloudScrollY, -10f..10f, fmt2(draft.cloudScrollY), "eep_cloud_scroll_y") {
                onUpdateDraftAndPreview { d -> d.copy(cloudScrollY = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_variance), draft.cloudVariance, 0f..1f, fmt2(draft.cloudVariance), "eep_cloud_variance") {
                onUpdateDraftAndPreview { d -> d.copy(cloudVariance = it) }
            }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sky_gamma), draft.gamma, 0.4f..3f, fmt2(draft.gamma), "eep_gamma") {
            onUpdateDraftAndPreview { d -> d.copy(gamma = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_probe_ambiance), draft.probeAmbiance, 0f..2f, fmt2(draft.probeAmbiance), "eep_probe_amb") {
            onUpdateDraftAndPreview { d -> d.copy(probeAmbiance = it) }
        }
    }
}

@Composable
private fun EepWaterTabContent(
    draft: EepDraftState,
    working: Boolean,
    envLockedByRlva: Boolean,
    textureNames: Map<UUID, String>,
    expandedGroups: Set<String>,
    overrides: EepGroupOverrides,
    onToggleGroup: (String) -> Unit,
    onPickTexture: (EepTextureSlot) -> Unit,
    onResetTexture: (EepTextureSlot) -> Unit,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
) {
    val controlsEnabled = !working && !envLockedByRlva
    var waterAdvancedExpanded by remember { mutableStateOf(false) }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_water_absorption_fog),
        icon = LinkpointIcons.World.Water,
        expanded = "water_absorption_fog" in expandedGroups,
        onToggle = { onToggleGroup("water_absorption_fog") },
        count = 5,
        hasActiveOverride = overrides.waterAbsorptionFog,
        activeBadgeTestTag = "eep_accordion_active_water_absorption_fog",
        countBadgeTestTag = "eep_accordion_count_water_absorption_fog",
        modifier = Modifier.testTag("eep_accordion_water_absorption_fog"),
    ) {
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_water_fog_red), draft.fogR, 0f..1f, fmt2(draft.fogR), "eep_water_r") {
            onUpdateDraftAndPreview { d -> d.copy(fogR = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_water_fog_green), draft.fogG, 0f..1f, fmt2(draft.fogG), "eep_water_g") {
            onUpdateDraftAndPreview { d -> d.copy(fogG = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_water_fog_blue), draft.fogB, 0f..1f, fmt2(draft.fogB), "eep_water_b") {
            onUpdateDraftAndPreview { d -> d.copy(fogB = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_fog_density), draft.waterFogDensity, 0f..10f, fmt2(draft.waterFogDensity), "eep_water_den") {
            onUpdateDraftAndPreview { d -> d.copy(waterFogDensity = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_underwater_fog_mod), draft.underwaterFogMod, 0.05f..2f, fmt2(draft.underwaterFogMod), "eep_underwater_mod") {
            onUpdateDraftAndPreview { d -> d.copy(underwaterFogMod = it) }
        }
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_surface_reflections),
        icon = LinkpointIcons.World.Compass,
        expanded = "surface_reflections" in expandedGroups,
        onToggle = { onToggleGroup("surface_reflections") },
        count = 13,
        hasActiveOverride = overrides.surfaceReflections,
        activeBadgeTestTag = "eep_accordion_active_surface_reflections",
        countBadgeTestTag = "eep_accordion_count_surface_reflections",
        modifier = Modifier.testTag("eep_accordion_surface_reflections"),
    ) {
        EepTexturePickerRow(
            slotLabel = stringResource(EepTextureSlot.WATER_NORMAL.labelRes),
            currentLabel = resolveTextureSlotLabel(
                assetId = draft.waterNormalMap,
                defaultId = Env.DEFAULT_WATER_NORMAL,
                textureNames = textureNames,
                defaultLabel = stringResource(FeatureWorldToolsR.string.world_eep_texture_default),
                customFallback = stringResource(FeatureWorldToolsR.string.world_eep_texture_custom),
            ),
            icon = LinkpointIcons.World.Water,
            tagPrefix = EepTextureSlot.WATER_NORMAL.tagPrefix,
            enabled = controlsEnabled,
            onPick = { onPickTexture(EepTextureSlot.WATER_NORMAL) },
            onReset = { onResetTexture(EepTextureSlot.WATER_NORMAL) },
        )
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_fresnel_scale), draft.fresnelScale, 0f..1f, fmt2(draft.fresnelScale), "eep_fresnel_scale") {
            onUpdateDraftAndPreview { d -> d.copy(fresnelScale = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_fresnel_offset), draft.fresnelOffset, 0f..1f, fmt2(draft.fresnelOffset), "eep_fresnel_off") {
            onUpdateDraftAndPreview { d -> d.copy(fresnelOffset = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_blur_multiplier), draft.blurMultiplier, 0f..0.25f, fmt2(draft.blurMultiplier), "eep_blur_mult") {
            onUpdateDraftAndPreview { d -> d.copy(blurMultiplier = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave1_x), draft.wave1DirectionX, -10f..10f, fmt2(draft.wave1DirectionX), "eep_wave1_x") {
            onUpdateDraftAndPreview { d -> d.copy(wave1DirectionX = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave1_y), draft.wave1DirectionY, -10f..10f, fmt2(draft.wave1DirectionY), "eep_wave1_y") {
            onUpdateDraftAndPreview { d -> d.copy(wave1DirectionY = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave2_x), draft.wave2DirectionX, -10f..10f, fmt2(draft.wave2DirectionX), "eep_wave2_x") {
            onUpdateDraftAndPreview { d -> d.copy(wave2DirectionX = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave2_y), draft.wave2DirectionY, -10f..10f, fmt2(draft.wave2DirectionY), "eep_wave2_y") {
            onUpdateDraftAndPreview { d -> d.copy(wave2DirectionY = it) }
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_eep_section_water_advanced),
            expanded = waterAdvancedExpanded,
            onToggle = { waterAdvancedExpanded = !waterAdvancedExpanded },
            modifier = Modifier.testTag("eep_section_water_advanced"),
        ) {
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_normal_scale_x), draft.normalScaleX, 0f..10f, fmt2(draft.normalScaleX), "eep_normal_scale_x") {
                onUpdateDraftAndPreview { d -> d.copy(normalScaleX = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_normal_scale_y), draft.normalScaleY, 0f..10f, fmt2(draft.normalScaleY), "eep_normal_scale_y") {
                onUpdateDraftAndPreview { d -> d.copy(normalScaleY = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_normal_scale_z), draft.normalScaleZ, 0f..10f, fmt2(draft.normalScaleZ), "eep_normal_scale_z") {
                onUpdateDraftAndPreview { d -> d.copy(normalScaleZ = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_scale_above), draft.scaleAbove, 0f..3f, fmt2(draft.scaleAbove), "eep_scale_above") {
                onUpdateDraftAndPreview { d -> d.copy(scaleAbove = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_scale_below), draft.scaleBelow, 0f..3f, fmt2(draft.scaleBelow), "eep_scale_below") {
                onUpdateDraftAndPreview { d -> d.copy(scaleBelow = it) }
            }
        }
    }
}

private fun resolveTextureSlotLabel(
    assetId: UUID?,
    defaultId: UUID?,
    textureNames: Map<UUID, String>,
    defaultLabel: String,
    customFallback: String,
): String {
    if (assetId == defaultId) return defaultLabel
    if (assetId == null) return defaultLabel
    return textureNames[assetId]?.takeIf { it.isNotBlank() } ?: customFallback
}

@Composable
internal fun EepTexturePickerRow(
    slotLabel: String,
    currentLabel: String,
    icon: ImageVector,
    tagPrefix: String,
    enabled: Boolean,
    onPick: () -> Unit,
    onReset: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag(tagPrefix),
        containerColor = cs.surfaceContainerLow,
        contentPadding = density.rowContentPadding,
        enabled = enabled,
    ) {
        val rowCs = MaterialTheme.colorScheme
        AdaptiveContentActionRow(
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.compactSpacing,
            content = {
                ThemedSurface(
                    modifier = Modifier.size(36.dp),
                    containerColor = rowCs.surfaceContainerHighest,
                    enabled = enabled,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Spacer(Modifier.width(density.listSpacing))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = slotLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = rowCs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = currentLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = rowCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("${tagPrefix}_value"),
                    )
                }
            },
            actions = {
                ThemedButton(
                    onClick = onPick,
                    enabled = enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = density.textButtonContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_pick"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_eep_texture_pick),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedIconButton(
                    onClick = onReset,
                    enabled = enabled,
                    modifier = Modifier.testTag("${tagPrefix}_reset"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Restart,
                        contentDescription = stringResource(
                            FeatureWorldToolsR.string.world_eep_texture_reset_cd,
                            slotLabel,
                        ),
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )
    }
}

@Composable
private fun EepDayCycleTabContent(
    draft: EepDraftState,
    isPlaying: Boolean,
    working: Boolean,
    envLockedByRlva: Boolean,
    onTogglePlay: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onSelectKeyframe: (Int) -> Unit,
    onMoveKeyframe: (index: Int, newFraction: Float) -> Unit,
    onScrub: (Float) -> Unit,
    onAddKeyframe: () -> Unit,
    onLoadAssetToKeyframe: () -> Unit,
    onDeleteKeyframe: () -> Unit,
    onCloneTrack: () -> Unit,
    onLoadTrack: () -> Unit,
    onClearTrack: () -> Unit,
    onDayLengthChange: (Float) -> Unit,
    onDayOffsetChange: (Float) -> Unit,
    onAltitudeChange: (trackIdx: Int, meters: Float) -> Unit,
) {
    var altitudesExpanded by remember { mutableStateOf(false) }

    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_eep_section_day_cycle_scrubber))
    EepTrackSelectorStrip(
        draft = draft,
        onSelectTrack = onSelectTrack,
    )
    EepDayCycleTimelineCard(
        draft = draft,
        isPlaying = isPlaying,
        working = working,
        envLockedByRlva = envLockedByRlva,
        onTogglePlay = onTogglePlay,
        onScrub = onScrub,
        onSelectKeyframe = onSelectKeyframe,
        onMoveKeyframe = onMoveKeyframe,
        onAddKeyframe = onAddKeyframe,
        onLoadAssetToKeyframe = onLoadAssetToKeyframe,
        onDeleteKeyframe = onDeleteKeyframe,
    )
    EepSliderRow(
        label = stringResource(FeatureWorldToolsR.string.world_eep_slider_time_of_day_scrub),
        value = draft.timeOfDayFraction,
        range = 0f..1f,
        display = formatCycleHour(draft.timeOfDayFraction),
        tag = "eep_day_scrub",
        onValueChange = onScrub,
    )
    val dayLengthHours = draft.dayLengthHours.roundToInt()
    EepSliderRow(
        label = stringResource(FeatureWorldToolsR.string.world_eep_slider_day_length),
        value = draft.dayLengthHours,
        range = 1f..24f,
        display = pluralStringResource(FeatureWorldToolsR.plurals.world_eep_slider_day_length_hours, dayLengthHours, dayLengthHours),
        tag = "eep_day_length",
        onValueChange = onDayLengthChange,
    )
    val dayOffsetHours = draft.dayOffsetHours.roundToInt()
    EepSliderRow(
        label = stringResource(FeatureWorldToolsR.string.world_eep_slider_day_offset),
        value = draft.dayOffsetHours,
        range = 0f..24f,
        display = pluralStringResource(FeatureWorldToolsR.plurals.world_eep_slider_day_length_hours, dayOffsetHours, dayOffsetHours),
        tag = "eep_day_offset",
        onValueChange = onDayOffsetChange,
    )
    val trackDensity = LocalLinkpointDensity.current
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(trackDensity.listSpacing),
        verticalArrangement = Arrangement.spacedBy(trackDensity.listSpacing),
    ) {
        ThemedButton(
            onClick = onCloneTrack,
            enabled = !working && draft.canCloneSelectedTrack(),
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_track_clone"),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_eep_action_clone_track),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onLoadTrack,
            enabled = !working && !envLockedByRlva,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_track_load"),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_eep_action_load_track),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onClearTrack,
            enabled = !working && draft.canClearSelectedTrack(),
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_track_clear"),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_eep_action_clear_track),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_track_altitudes),
        expanded = altitudesExpanded,
        onToggle = { altitudesExpanded = !altitudesExpanded },
        modifier = Modifier.testTag("eep_section_track_altitudes"),
    ) {
        EepSliderRow(
            label = stringResource(FeatureWorldToolsR.string.world_eep_slider_sky_2_altitude),
            value = draft.trackAltitude2,
            range = 100f..4000f,
            display = "${draft.trackAltitude2.roundToInt()}m",
            tag = "eep_track_alt_2",
        ) { onAltitudeChange(2, it) }
        EepSliderRow(
            label = stringResource(FeatureWorldToolsR.string.world_eep_slider_sky_3_altitude),
            value = draft.trackAltitude3,
            range = 100f..4000f,
            display = "${draft.trackAltitude3.roundToInt()}m",
            tag = "eep_track_alt_3",
        ) { onAltitudeChange(3, it) }
        EepSliderRow(
            label = stringResource(FeatureWorldToolsR.string.world_eep_slider_sky_4_altitude),
            value = draft.trackAltitude4,
            range = 100f..4000f,
            display = "${draft.trackAltitude4.roundToInt()}m",
            tag = "eep_track_alt_4",
        ) { onAltitudeChange(4, it) }
    }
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
    var overflowExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(working) {
        if (working) {
            overflowExpanded = false
        }
    }
    val spacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    val overflowTrigger: @Composable () -> Unit = {
        Box {
            ThemedIconButton(
                onClick = { overflowExpanded = true },
                enabled = !working,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("eep_footer_overflow_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
                    contentDescription = stringResource(FeatureWorldToolsR.string.region_tracker_more_options),
                )
            }
            ThemedDropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = { overflowExpanded = false },
                modifier = Modifier.testTag("eep_footer_overflow_menu"),
            ) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_apply_to_parcel)) },
                    leadingIcon = { Icon(LinkpointIcons.World.LandmarkPin, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working && canApplyParcel,
                    onClick = {
                        overflowExpanded = false
                        onRequestApplyParcel()
                    },
                    modifier = Modifier.testTag("eep_apply_parcel"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_apply_to_region)) },
                    leadingIcon = { Icon(LinkpointIcons.World.PublicGlobe, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onRequestApplyRegion()
                    },
                    modifier = Modifier.testTag("eep_apply_region"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_load_from_inventory)) },
                    leadingIcon = { Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onLoadInventory()
                    },
                    modifier = Modifier.testTag("eep_load_inventory_button"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_revert)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onRevert()
                    },
                    modifier = Modifier.testTag("eep_revert_local"),
                )
            }
        }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eep_pinned_footer"),
    ) {
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = currentEffectiveFontScale(),
            compactWidthThreshold = 280.dp,
        )
        if (!isCompact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = if (canApplyParcel) onRequestApplyParcel else onRequestApplyRegion,
                    enabled = !working,
                    variant = ThemedButtonVariant.PRIMARY,
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_apply_primary"),
                ) {
                    Icon(
                        imageVector = if (canApplyParcel) LinkpointIcons.World.LandmarkPin else LinkpointIcons.World.PublicGlobe,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_apply", "Apply")),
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
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_open_save_dialog_button"),
                ) {
                    Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save")),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                overflowTrigger()
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedButton(
                    onClick = if (canApplyParcel) onRequestApplyParcel else onRequestApplyRegion,
                    enabled = !working,
                    variant = ThemedButtonVariant.PRIMARY,
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_apply_primary"),
                ) {
                    Icon(
                        imageVector = if (canApplyParcel) LinkpointIcons.World.LandmarkPin else LinkpointIcons.World.PublicGlobe,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_apply", "Apply")),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onOpenSaveDialog,
                        enabled = !working,
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("eep_open_save_dialog_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(spacing))
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save")),
                        )
                    }
                    overflowTrigger()
                }
            }
        }
    }
}

@Composable
fun EepSaveToInventoryDialog(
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
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_save_settings_asset),
        subtitle = stringResource(FeatureWorldToolsR.string.world_eep_editor_save_to_inventory_settings_folder),
        onDismissRequest = { if (!working) onDismiss() },
        canDismiss = !working,
        modifier = Modifier.testTag("eep_save_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = { if (!working) onDismiss() },
                enabled = !working,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_save_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_cancel", "Cancel")))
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
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save")))
            }
        },
    ) {
        ThemedTextField(
            value = assetName,
            onValueChange = onAssetNameChange,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_settings_asset_name)) },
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
                Triple(0, FeatureWorldToolsR.string.enum_eep_tab_day_cycle, "eep_save_target_day_cycle"),
                Triple(1, FeatureWorldToolsR.string.enum_eep_tab_sky, "eep_save_target_sky"),
                Triple(2, FeatureWorldToolsR.string.enum_eep_tab_water, "eep_save_target_water"),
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
