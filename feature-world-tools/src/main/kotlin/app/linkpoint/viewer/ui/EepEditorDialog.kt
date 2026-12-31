package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.Water
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocaleFormatters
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
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private enum class EepTab(val label: String, @param:StringRes val labelRes: Int) { SKY("Sky", labelRes = FeatureWorldToolsR.string.enum_eep_tab_sky), WATER("Water", labelRes = FeatureWorldToolsR.string.enum_eep_tab_water), DAY_CYCLE("Day Cycle", labelRes = FeatureWorldToolsR.string.enum_eep_tab_day_cycle) }

private enum class GridApplyScope { PARCEL, REGION }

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
    sunMoonGeometry = draft.sunAzimuth.differsFrom(baseline.sunAzimuth) ||
        draft.sunElevation.differsFrom(baseline.sunElevation) ||
        draft.moonBrightness.differsFrom(baseline.moonBrightness) ||
        draft.starBrightness.differsFrom(baseline.starBrightness),
    sunlightHorizon = draft.sunlightR.differsFrom(baseline.sunlightR) ||
        draft.sunlightG.differsFrom(baseline.sunlightG) ||
        draft.sunlightB.differsFrom(baseline.sunlightB) ||
        draft.ambientLevel.differsFrom(baseline.ambientLevel) ||
        draft.blueHorizonR.differsFrom(baseline.blueHorizonR) ||
        draft.blueHorizonG.differsFrom(baseline.blueHorizonG) ||
        draft.blueHorizonB.differsFrom(baseline.blueHorizonB),
    atmosphereCloudsIbl = draft.hazeHorizon.differsFrom(baseline.hazeHorizon) ||
        draft.hazeDensity.differsFrom(baseline.hazeDensity) ||
        draft.cloudShadow.differsFrom(baseline.cloudShadow) ||
        draft.cloudScale.differsFrom(baseline.cloudScale) ||
        draft.gamma.differsFrom(baseline.gamma) ||
        draft.probeAmbiance.differsFrom(baseline.probeAmbiance),
    waterAbsorptionFog = draft.fogR.differsFrom(baseline.fogR) ||
        draft.fogG.differsFrom(baseline.fogG) ||
        draft.fogB.differsFrom(baseline.fogB) ||
        draft.waterFogDensity.differsFrom(baseline.waterFogDensity) ||
        draft.underwaterFogMod.differsFrom(baseline.underwaterFogMod),
    surfaceReflections = draft.fresnelScale.differsFrom(baseline.fresnelScale) ||
        draft.fresnelOffset.differsFrom(baseline.fresnelOffset) ||
        draft.blurMultiplier.differsFrom(baseline.blurMultiplier) ||
        draft.waveSpeed.differsFrom(baseline.waveSpeed),
)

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
    val defaultAssetName = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_default_asset_name", "Linkpoint Environment"))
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

    LaunchedEffect(envLockedByRlva) {
        if (envLockedByRlva) {
            showCameraMatcher = false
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

    LaunchedEffect(host) {
        host.pendingEepEditorSettingsItem.collect { pending ->
            if (pending != null) {
                val item = host.auroraWeather.consumePendingEepEditorSettingsItem() ?: return@collect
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
            errorText = eepContext.getString(ViewerResourceBridge.stringResByName("social_info_notice_env_restricted_rlva", "Environment changes are restricted by RLVa."))
            statusText = null
            return
        }
        draft = matched
        previewLocally(matched)
        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Matched",
            azimuthDeg = matched.sunAzimuth,
            elevationDeg = matched.sunElevation,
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
                    eepContext.getString(FeatureWorldToolsR.string.world_eep_status_applied_parcel)
                } else {
                    eepContext.getString(FeatureWorldToolsR.string.world_eep_status_applied_region)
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

                    else -> if (snapshot.useFourPhaseCycle) {
                        EnvironmentSerializer.presetFourPointDayCycle(sky, water, targetName)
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
            onDismiss()
        }
    }
    RegisterDockedToolDismissGuard(canDismissNow)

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
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
            ) {
                EepTab.entries.forEach { tab ->
                    ThemedChip(
                        label = stringResource(tab.labelRes),
                        icon = when (tab) {
                            EepTab.SKY -> LinkpointIcons.World.EnvironmentSun
                            EepTab.WATER -> LinkpointIcons.World.Water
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
        }
        val renderTabBodyContent: @Composable () -> Unit = {
            when (activeTab) {
                EepTab.SKY -> EepSkyTabContent(
                    draft = draft,
                    working = working,
                    envLockedByRlva = envLockedByRlva,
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
                    onUpdateDraftAndPreview = ::updateDraftAndPreview,
                )

                EepTab.WATER -> EepWaterTabContent(
                    draft = draft,
                    expandedGroups = expandedGroups,
                    overrides = groupOverrides,
                    onToggleGroup = onToggleGroup,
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
                canApplyParcel = parcel != null,
                onRequestApplyParcel = { pendingGridApply = GridApplyScope.PARCEL },
                onRequestApplyRegion = { pendingGridApply = GridApplyScope.REGION },
                onLoadInventory = { showMyEnvironments = true },
                onOpenSaveDialog = {
                    saveTargetIndex = saveTargetIndexForTab(activeTab)
                    showSaveDialog = true
                },
                onRevert = {
                    host.auroraWeather.useSharedEnvironment()
                    val reverted = EepDraftState.fromEnvironment(host.session.environment.value)
                    draft = reverted
                    baselineDraft = reverted
                    statusText = eepContext.getString(FeatureWorldToolsR.string.world_eep_status_reverted)
                    errorText = null
                },
            )
        }

        if (adaptiveSheetSpec.twoColumn) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("eep_editor_two_column"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Column(
                    modifier = Modifier.weight(0.42f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    renderTabSelector()
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    renderStatusAndFooter()
                }
                Column(
                    modifier = Modifier
                        .weight(0.58f)
                        .verticalScroll(tabScrollState)
                        .padding(vertical = LocalLinkpointLook.current.densityTokens.microSpacing)
                        .testTag("eep_tab_body"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    renderTabBodyContent()
                }
            }
        } else {
            renderTabSelector()

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .compactChromeAdaptiveVerticalScroll(columnScope = this, state = tabScrollState)
                    .padding(vertical = 4.dp)
                    .testTag("eep_tab_body"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                renderTabBodyContent()
            }

            renderStatusAndFooter()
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
                ?: stringResource(ViewerResourceBridge.stringResByName("world_current_parcel_fallback", "Current Parcel"))

            GridApplyScope.REGION -> region?.name?.takeIf { it.isNotBlank() }
                ?: stringResource(FeatureWorldToolsR.string.world_current_region_fallback)
        }
        ThemedDialog(
            title = stringResource(
                if (confirmScope == GridApplyScope.PARCEL) {
                    FeatureWorldToolsR.string.world_eep_editor_confirm_parcel_title
                } else {
                    FeatureWorldToolsR.string.world_eep_editor_confirm_region_title
                },
            ),
            onDismissRequest = { pendingGridApply = null },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingGridApply = null },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("eep_confirm_cancel"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_cancel", "Cancel")))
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

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("world_studio_discard_edits_title", "Discard unsaved edits?")),
            message = stringResource(FeatureWorldToolsR.string.world_eep_editor_discard_body),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_confirm", "Discard")),
            dismissLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_keep", "Keep editing")),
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
    expandedGroups: Set<String>,
    overrides: EepGroupOverrides,
    onToggleGroup: (String) -> Unit,
    onMatchFromPhoto: () -> Unit,
    onMatchFromCamera: () -> Unit,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_eep_section_match_lighting))
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_eep_match_from_photo),
            icon = LinkpointIcons.Media.PhotoLibrary,
            enabled = !working && !envLockedByRlva,
            onClick = onMatchFromPhoto,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_match_photo"),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_eep_match_from_camera),
            icon = LinkpointIcons.Media.CameraSnapshot,
            enabled = !working && !envLockedByRlva,
            onClick = onMatchFromCamera,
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
    ThemedHorizontalDivider(Modifier.padding(vertical = 4.dp))

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_sun_moon_geometry),
        icon = LinkpointIcons.World.EnvironmentSun,
        expanded = "sun_moon_geometry" in expandedGroups,
        onToggle = { onToggleGroup("sun_moon_geometry") },
        count = 4,
        hasActiveOverride = overrides.sunMoonGeometry,
        activeBadgeTestTag = "eep_accordion_active_sun_moon_geometry",
        countBadgeTestTag = "eep_accordion_count_sun_moon_geometry",
        modifier = Modifier.testTag("eep_accordion_sun_moon_geometry"),
    ) {
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sun_azimuth), draft.sunAzimuth, 0f..360f, "${draft.sunAzimuth.roundToInt()}°", "eep_sun_az") {
            onUpdateDraftAndPreview { d -> d.copy(sunAzimuth = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sun_elevation), draft.sunElevation, -45f..88f, "${draft.sunElevation.roundToInt()}°", "eep_sun_el") {
            onUpdateDraftAndPreview { d -> d.copy(sunElevation = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_brightness), draft.moonBrightness, 0f..2f, fmt2(draft.moonBrightness), "eep_moon_bright") {
            onUpdateDraftAndPreview { d -> d.copy(moonBrightness = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_star_brightness), draft.starBrightness, 0f..500f, "${draft.starBrightness.roundToInt()}", "eep_star_bright") {
            onUpdateDraftAndPreview { d -> d.copy(starBrightness = it) }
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
        count = 6,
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
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_coverage), draft.cloudShadow, 0f..1f, fmt2(draft.cloudShadow), "eep_cloud_cov") {
            onUpdateDraftAndPreview { d -> d.copy(cloudShadow = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_scale), draft.cloudScale, 0.1f..3f, fmt2(draft.cloudScale), "eep_cloud_scale") {
            onUpdateDraftAndPreview { d -> d.copy(cloudScale = it) }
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
    expandedGroups: Set<String>,
    overrides: EepGroupOverrides,
    onToggleGroup: (String) -> Unit,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
) {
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
        count = 4,
        hasActiveOverride = overrides.surfaceReflections,
        activeBadgeTestTag = "eep_accordion_active_surface_reflections",
        countBadgeTestTag = "eep_accordion_count_surface_reflections",
        modifier = Modifier.testTag("eep_accordion_surface_reflections"),
    ) {
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_fresnel_scale), draft.fresnelScale, 0f..1f, fmt2(draft.fresnelScale), "eep_fresnel_scale") {
            onUpdateDraftAndPreview { d -> d.copy(fresnelScale = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_fresnel_offset), draft.fresnelOffset, 0f..1f, fmt2(draft.fresnelOffset), "eep_fresnel_off") {
            onUpdateDraftAndPreview { d -> d.copy(fresnelOffset = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_blur_multiplier), draft.blurMultiplier, 0f..0.25f, fmt2(draft.blurMultiplier), "eep_blur_mult") {
            onUpdateDraftAndPreview { d -> d.copy(blurMultiplier = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave_speed), draft.waveSpeed, -3f..3f, fmt2(draft.waveSpeed), "eep_wave_speed") {
            onUpdateDraftAndPreview { d -> d.copy(waveSpeed = it) }
        }
    }
}

@Composable
private fun EepDayCycleTabContent(
    draft: EepDraftState,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
    onDayLengthChange: (Float) -> Unit,
) {
    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_eep_section_day_cycle_scrubber))
    ThemedFlowActionRow(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) {
        ThemedChip(
            selected = !draft.useFourPhaseCycle,
            onClick = { onUpdateDraftAndPreview { d -> d.copy(useFourPhaseCycle = false) } },
            label = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_fixed_sky_water)) },
            modifier = Modifier.testTag("eep_mode_fixed"),
        )
        ThemedChip(
            selected = draft.useFourPhaseCycle,
            onClick = { onUpdateDraftAndPreview { d -> d.copy(useFourPhaseCycle = true) } },
            label = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_4_phase_day_cycle)) },
            modifier = Modifier.testTag("eep_mode_daycycle"),
        )
    }
    EepSliderRow(
        label = stringResource(FeatureWorldToolsR.string.world_eep_slider_time_of_day_scrub),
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
        label = stringResource(FeatureWorldToolsR.string.world_eep_slider_day_length),
        value = draft.dayLengthHours,
        range = 1f..24f,
        display = pluralStringResource(FeatureWorldToolsR.plurals.world_eep_slider_day_length_hours, dayLengthHours, dayLengthHours),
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
                Spacer(Modifier.width(6.dp))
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
