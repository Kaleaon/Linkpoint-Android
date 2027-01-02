package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.PhototoolsSkyPresets
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.SkyHyperlapsePreset
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.UnifiedPresetSkipReason
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CameraBookmarkCodec
import app.linkpoint.viewer.resolvePostFxBlockReason
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SavedVideoClip
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.shared.BudgetTier
import app.linkpoint.viewer.xr.GyroViewfinderState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

enum class PhototoolsCaptureMode {
    PHOTO,
    VIDEO,
    LENS,
    TURNAROUND,
}

enum class PhototoolsTab(
    val label: String,
    @param:StringRes val labelRes: Int,
) {
    CAPTURE("Capture", labelRes = FeatureWorldToolsR.string.enum_phototools_tab_capture),
    ENVIRONMENT("Sky", labelRes = FeatureWorldToolsR.string.enum_phototools_tab_environment),
    LOOK("Look", labelRes = FeatureWorldToolsR.string.enum_phototools_tab_look),
    CAMERA("Camera", labelRes = FeatureWorldToolsR.string.enum_phototools_tab_camera),
}

enum class CompositionGuideMode(
    val label: String,
    @param:StringRes val labelRes: Int,
) {
    OFF("Off", labelRes = FeatureWorldToolsR.string.enum_composition_guide_off),
    RULE_OF_THIRDS("Thirds", labelRes = FeatureWorldToolsR.string.enum_composition_guide_thirds),
    GOLDEN_RATIO("Golden", labelRes = FeatureWorldToolsR.string.enum_composition_guide_golden),
    CENTER_CROSSHAIR("Crosshair", labelRes = FeatureWorldToolsR.string.enum_composition_guide_crosshair),
}

enum class PhototoolsCapabilityMode {
    FILAMENT_FULL,
    GLES3_FULL,
    GLES2_DIRECT,
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    GOVERNOR_CONSERVE,
}

data class PhototoolsBackendCapability(
    val mode: PhototoolsCapabilityMode,
    val backendLabel: String,
    val colorGradingEnabled: Boolean,
    val optionalPostFxEnabled: Boolean,
) {
    val gradingAndDofEnabled: Boolean
        get() = colorGradingEnabled && optionalPostFxEnabled
}

fun resolvePhototoolsBackendCapability(
    status: RenderBackendStatus,
    batterySaverEnabled: Boolean,
    thermalProtectionActive: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    thermalPreThrottle: Boolean = false,
    governorBudgetTier: BudgetTier? = null,
): PhototoolsBackendCapability {
    val isFilament = status.activeBackend == RenderEngineBackend.FILAMENT
    val backendLabel = if (isFilament) "Filament" else status.detectedGlesLabel
    return when (
        resolvePostFxBlockReason(
            renderBackendStatus = status,
            deviceTier = deviceTier,
            effectiveBatterySaver = batterySaverEnabled,
            thermalProtectionActive = thermalProtectionActive,
            thermalPreThrottle = thermalPreThrottle,
            governorConserveActive = governorBudgetTier == BudgetTier.CONSERVE,
        )
    ) {
        UnifiedPresetSkipReason.POSTFX_BATTERY_SAVER -> {
            PhototoolsBackendCapability(
                mode = PhototoolsCapabilityMode.BATTERY_SAVER,
                backendLabel = backendLabel,
                colorGradingEnabled = false,
                optionalPostFxEnabled = false,
            )
        }

        UnifiedPresetSkipReason.POSTFX_THERMAL_THROTTLING -> {
            PhototoolsBackendCapability(
                mode = PhototoolsCapabilityMode.THERMAL_THROTTLING,
                backendLabel = backendLabel,
                colorGradingEnabled = false,
                optionalPostFxEnabled = false,
            )
        }

        UnifiedPresetSkipReason.POSTFX_THERMAL_PRE_THROTTLE -> {
            PhototoolsBackendCapability(
                mode = PhototoolsCapabilityMode.THERMAL_PRE_THROTTLE,
                backendLabel = backendLabel,
                colorGradingEnabled = false,
                optionalPostFxEnabled = false,
            )
        }

        UnifiedPresetSkipReason.POSTFX_CONSTRAINED_TIER -> {
            PhototoolsBackendCapability(
                mode = PhototoolsCapabilityMode.CONSTRAINED_TIER,
                backendLabel = backendLabel,
                colorGradingEnabled = false,
                optionalPostFxEnabled = false,
            )
        }

        UnifiedPresetSkipReason.POSTFX_GLES2_UNSUPPORTED -> {
            PhototoolsBackendCapability(
                mode = PhototoolsCapabilityMode.GLES2_DIRECT,
                backendLabel = backendLabel,
                colorGradingEnabled = false,
                optionalPostFxEnabled = false,
            )
        }

        UnifiedPresetSkipReason.POSTFX_GOVERNOR_CONSERVE -> {
            PhototoolsBackendCapability(
                mode = PhototoolsCapabilityMode.GOVERNOR_CONSERVE,
                backendLabel = backendLabel,
                colorGradingEnabled = isFilament,
                optionalPostFxEnabled = false,
            )
        }

        else -> {
            PhototoolsBackendCapability(
                mode = if (isFilament) PhototoolsCapabilityMode.FILAMENT_FULL else PhototoolsCapabilityMode.GLES3_FULL,
                backendLabel = backendLabel,
                colorGradingEnabled = true,
                optionalPostFxEnabled = true,
            )
        }
    }
}

@Composable
private fun rememberPhototoolsBackendCapability(
    renderBackendStatus: RenderBackendStatus,
    effectiveBatterySaver: Boolean,
    thermalProtectionActive: Boolean,
    deviceTier: DeviceTier,
    thermalPreThrottle: Boolean,
    governorBudgetTier: BudgetTier?,
): PhototoolsBackendCapability = remember(
    renderBackendStatus,
    effectiveBatterySaver,
    thermalProtectionActive,
    deviceTier,
    thermalPreThrottle,
    governorBudgetTier,
) {
    resolvePhototoolsBackendCapability(
        status = renderBackendStatus,
        batterySaverEnabled = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
        deviceTier = deviceTier,
        thermalPreThrottle = thermalPreThrottle,
        governorBudgetTier = governorBudgetTier,
    )
}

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
    modifier: Modifier = Modifier,
    capturing: Boolean = false,
    captureStatus: String? = null,
    selectedFormat: SnapshotFormat = SnapshotFormat.JPEG,
    selectedResolution: SnapshotResolution = SnapshotResolution.NATIVE,
    onSelectFormat: (SnapshotFormat) -> Unit = {},
    onSelectResolution: (SnapshotResolution) -> Unit = {},
    compositionGuideMode: CompositionGuideMode = CompositionGuideMode.OFF,
    onSelectCompositionGuideMode: (CompositionGuideMode) -> Unit = {},
    showAspectFrameMask: Boolean = false,
    onToggleAspectFrameMask: (Boolean) -> Unit = {},
    customSnapshotSize: CustomSnapshotSize = CustomSnapshotSize(),
    onCustomSnapshotSizeChange: (CustomSnapshotSize) -> Unit = {},
    onCapture2d: () -> Unit = {},
    onUploadSnapshotToSl: () -> Unit = {},
    onCapture360: () -> Unit = {},
    onOpenVisualLens: () -> Unit = {},
    onOpenEepEditor: () -> Unit = {},
    onHideHud: () -> Unit = {},
    onCameraChanged: () -> Unit = {},
    onClose: (() -> Unit)? = null,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    gyroViewfinderState: GyroViewfinderState = GyroViewfinderState(),
    onToggleGyroViewfinder: (Boolean) -> Unit = {},
    onRecenterGyroViewfinder: () -> Unit = {},
    onToggleGyroLock: () -> Unit = {},
    onGyroSensitivityChange: (Float) -> Unit = {},
    onGyroDutchRollChange: (Boolean) -> Unit = {},
    captureMode: PhototoolsCaptureMode = PhototoolsCaptureMode.PHOTO,
    onSelectCaptureMode: (PhototoolsCaptureMode) -> Unit = {},
    videoRecordingSupported: Boolean = true,
    videoRecordingState: VideoRecordingSnapshot = VideoRecordingSnapshot(),
    videoRecordingStateFlow: StateFlow<VideoRecordingSnapshot>? = null,
    selectedVideoResolution: VideoResolution = VideoResolution.HD_720P,
    onSelectVideoResolution: (VideoResolution) -> Unit = {},
    selectedVideoAudioMode: VideoAudioMode = VideoAudioMode.WORLD_AUDIO,
    onSelectVideoAudioMode: (VideoAudioMode) -> Unit = {},
    onStartVideoRecording: () -> Unit = {},
    onStopVideoRecording: () -> Unit = {},
    onShareVideoClip: (SavedVideoClip) -> Unit = {},
    selectedReplayWindowSeconds: Int = VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS,
    onSelectReplayWindowSeconds: (Int) -> Unit = {},
    onArmReplayBuffer: () -> Unit = {},
    onDisarmReplayBuffer: () -> Unit = {},
    onSaveReplayClip: () -> Unit = {},
    onPreviewCameraRail: (CameraRail) -> Unit = {},
    onRecordCameraRail: (CameraRail) -> Unit = {},
    onStopCameraRail: () -> Unit = {},
    studioLightThermalCapActive: Boolean = false,
    liveDofFocusDistanceMeters: Float? = null,
    liveDofFocusDistanceMetersFlow: StateFlow<Float>? = null,
    tapFocusPickMode: Boolean = false,
    onToggleTapFocusPickMode: (Boolean) -> Unit = {},
    onSelectTapFocusCaptureSlot: (DofTapFocusCaptureSlot) -> Unit = {},
    freezeFrameEnabled: Boolean = false,
    onToggleFreezeFrame: (Boolean) -> Unit = {},
    cameraPassthroughState: CameraPassthroughState = CameraPassthroughState(),
    cameraPassthroughNotice: String? = null,
    onSelectStudioBackdrop: ((StudioBackdropMode) -> Unit)? = null,
    onToggleCameraPassthroughLens: () -> Unit = {},
    onRecenterCameraPassthrough: () -> Unit = {},
    onToggleLiveLightMatch: () -> Unit = {},
    onResetArCoreAnchor: () -> Unit = {},
    onOpenPoser: () -> Unit = {},
    showHudInSnapshot: Boolean? = null,
    onShowHudInSnapshotChange: ((Boolean) -> Unit)? = null,
    showUiInSnapshot: Boolean? = null,
    onShowUiInSnapshotChange: ((Boolean) -> Unit)? = null,
    selectedTurnaroundPreset: TurnaroundPreset = TurnaroundPreset.LOOKBOOK_4,
    onSelectTurnaroundPreset: (TurnaroundPreset) -> Unit = {},
    capturingTurnaround: Boolean = false,
    onCaptureTurnaround: () -> Unit = {},
    onCancelTurnaround: () -> Unit = {},
    videoCaptureMode: VideoCaptureMode = VideoCaptureMode.VIDEO,
    onSelectVideoCaptureMode: (VideoCaptureMode) -> Unit = {},
    selectedTimelapseIntervalMs: Long = TimelapseConfig.DEFAULT_INTERVAL_MS,
    onSelectTimelapseIntervalMs: (Long) -> Unit = {},
    selectedTimelapseOutputFps: Int = TimelapseConfig.DEFAULT_OUTPUT_FPS,
    onSelectTimelapseOutputFps: (Int) -> Unit = {},
    dimScreenDuringTimelapse: Boolean = false,
    onToggleDimScreenDuringTimelapse: (Boolean) -> Unit = {},
    skyHyperlapseStartPreset: SkyHyperlapsePreset = SkyHyperlapsePreset.SUNSET,
    onSelectSkyHyperlapseStartPreset: (SkyHyperlapsePreset) -> Unit = {},
    skyHyperlapseEndPreset: SkyHyperlapsePreset = SkyHyperlapsePreset.MIDNIGHT,
    onSelectSkyHyperlapseEndPreset: (SkyHyperlapsePreset) -> Unit = {},
    skyHyperlapseDurationSeconds: Int = 10,
    onSelectSkyHyperlapseDurationSeconds: (Int) -> Unit = {},
    skyHyperlapseCustomStartAzimuthDeg: Float = SkyHyperlapsePreset.SUNSET.azimuthDeg,
    onSkyHyperlapseCustomStartAzimuthChange: (Float) -> Unit = {},
    skyHyperlapseCustomStartElevationDeg: Float = SkyHyperlapsePreset.SUNSET.elevationDeg,
    onSkyHyperlapseCustomStartElevationChange: (Float) -> Unit = {},
    skyHyperlapseCustomEndAzimuthDeg: Float = SkyHyperlapsePreset.MIDNIGHT.azimuthDeg,
    onSkyHyperlapseCustomEndAzimuthChange: (Float) -> Unit = {},
    skyHyperlapseCustomEndElevationDeg: Float = SkyHyperlapsePreset.MIDNIGHT.elevationDeg,
    onSkyHyperlapseCustomEndElevationChange: (Float) -> Unit = {},
) {
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val persistedShowHudInSnapshot by host.showHudInSnapshot.collectAsStateWithLifecycle()
    val persistedShowUiInSnapshot by host.showUiInSnapshot.collectAsStateWithLifecycle()
    val effectiveShowHudInSnapshot = showHudInSnapshot ?: persistedShowHudInSnapshot
    val effectiveOnShowHudInSnapshotChange = onShowHudInSnapshotChange ?: host::setShowHudInSnapshot
    val effectiveShowUiInSnapshot = showUiInSnapshot ?: persistedShowUiInSnapshot
    val effectiveOnShowUiInSnapshotChange = onShowUiInSnapshotChange ?: host::setShowUiInSnapshot
    val multiAvatarPoseState by host.multiAvatarPoseState.collectAsStateWithLifecycle()
    val selfAvatarPoseState by host.avatarPoseState.collectAsStateWithLifecycle()
    val stagedAvatarCount = multiAvatarPoseState.stagedAvatarCountIncludingSelf(host.session.selfId, selfAvatarPoseState)
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val allowedSnapshotResolutions = remember(deviceTier) {
        SnapshotCapture.allowedResolutions(deviceTier)
    }
    val effectiveSnapshotResolution = remember(selectedResolution, deviceTier) {
        SnapshotCapture.clampResolutionForTier(selectedResolution, deviceTier)
    }
    val allowedVideoResolutions = remember(deviceTier) {
        VideoResolution.allowedForTier(deviceTier)
    }
    val effectiveVideoResolution = remember(selectedVideoResolution, deviceTier) {
        VideoResolution.clampForTier(selectedVideoResolution, deviceTier)
    }
    val batterySaverEnabled by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
    val controlCap = runtimePolicy.capabilities
    val displayTelemetry = runtimePolicy.displayTelemetry
    val effectiveBatterySaver = controlCap.batterySaverEnabled
    val thermalProtectionActive = controlCap.thermalProtectionActive
    val thermalPreThrottle = controlCap.thermalPreThrottle
    val allowedSnapshotFormats = remember(deviceTier, effectiveBatterySaver, thermalProtectionActive) {
        SnapshotCapture.allowedFormats(
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalProtectionActive = thermalProtectionActive,
        )
    }
    val effectiveSnapshotFormat = remember(selectedFormat, deviceTier, effectiveBatterySaver, thermalProtectionActive) {
        SnapshotCapture.clampFormatForDevice(
            format = selectedFormat,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalProtectionActive = thermalProtectionActive,
        )
    }
    val backendCapability = rememberPhototoolsBackendCapability(
        renderBackendStatus = renderBackendStatus,
        effectiveBatterySaver = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
        deviceTier = deviceTier,
        thermalPreThrottle = thermalPreThrottle,
        governorBudgetTier = controlCap.governorBudgetTier,
    )
    val offscreenPostEnabled = backendCapability.gradingAndDofEnabled
    val liveSplitAvailability = FeatureWorldToolsHostBridge.modals.rememberPhototoolsLiveSplitAvailability(
        host = host,
        batterySaverEnabled = batterySaverEnabled,
        displayTelemetry = displayTelemetry,
        renderBackendStatus = renderBackendStatus,
    )
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val envLockedByRlva =
        remember(rlvaEnabled, rlvaRestrictions) {
            rlvaEnabled && !host.session.rlva.canSetEnvironment()
        }
    val cinematicLook by host.cinematicLook.collectAsStateWithLifecycle()
    val turnaroundRlvaBlocked = remember(cameraRig, rlvaEnabled, rlvaRestrictions) {
        val rigBlocked = cameraRig != null && !TurnaroundCapture.canRunTurnaround(
            cameraUnlockAllowed = cameraRig.cameraUnlockAllowed,
            mouselookForced = cameraRig.isMouselookForced(),
        )
        rigBlocked || (rlvaEnabled && !host.session.rlva.canUnlockCamera())
    }
    val turnaroundThermalFallback =
        backendCapability.mode == PhototoolsCapabilityMode.BATTERY_SAVER ||
            backendCapability.mode == PhototoolsCapabilityMode.THERMAL_THROTTLING
    val effectiveTurnaroundPreset = remember(
        selectedTurnaroundPreset,
        deviceTier,
        turnaroundThermalFallback,
    ) {
        TurnaroundCapture.resolveEffectivePreset(
            requested = selectedTurnaroundPreset,
            deviceTier = deviceTier,
            batterySaverEnabled = turnaroundThermalFallback,
            thermalProtectionActive = turnaroundThermalFallback,
        )
    }
    val cs = MaterialTheme.colorScheme

    var fovDeg by remember(cameraRig) { mutableFloatStateOf(cameraRig?.fovDegrees ?: 60f) }
    var rollDeg by remember(cameraRig) { mutableFloatStateOf(cameraRig?.rollDegrees ?: 0f) }
    val camMode by remember(cameraRig) {
        cameraRig?.modeFlow
    }?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(CameraMode.ORBIT) }
    LaunchedEffect(cameraRig, gyroViewfinderState.enabled, gyroViewfinderState.dutchRollEnabled, gyroViewfinderState.deltaRollDeg) {
        if (cameraRig != null && gyroViewfinderState.enabled && gyroViewfinderState.dutchRollEnabled) {
            rollDeg = cameraRig.rollDegrees
        }
    }

    var localCollapsed by rememberSaveable { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }
    var lookPresetName by rememberSaveable { mutableStateOf("") }
    var cameraPresetName by rememberSaveable { mutableStateOf("") }
    var activeTab by rememberSaveable { mutableStateOf(PhototoolsTab.CAPTURE) }
    val availableTabs = remember(cameraRig != null) {
        if (cameraRig != null) {
            PhototoolsTab.entries
        } else {
            PhototoolsTab.entries.filter { it != PhototoolsTab.CAMERA }
        }
    }
    LaunchedEffect(cameraRig) {
        if (cameraRig == null && activeTab == PhototoolsTab.CAMERA) {
            activeTab = PhototoolsTab.CAPTURE
        }
    }
    val effectiveTab = if (cameraRig == null && activeTab == PhototoolsTab.CAMERA) {
        PhototoolsTab.CAPTURE
    } else {
        activeTab
    }
    val tabScrollState = rememberScrollState()
    LaunchedEffect(effectiveTab) {
        tabScrollState.scrollTo(0)
    }
    var expandedAccordionsCsv by rememberSaveable { mutableStateOf("") }
    val expandedAccordions = remember(expandedAccordionsCsv) {
        expandedAccordionsCsv.split(',').filter { it.isNotEmpty() }.toSet()
    }
    val onToggleAccordion: (String) -> Unit = { id ->
        val next = if (id in expandedAccordions) expandedAccordions - id else expandedAccordions + id
        expandedAccordionsCsv = next.joinToString(",")
    }
    var showMyEnvironments by remember { mutableStateOf(false) }
    val snackbarHostState = LocalSnackbarHostState.current
    val snackbarScope = rememberCoroutineScope()
    var pendingDeleteLookPreset by remember { mutableStateOf<SavedLookPreset?>(null) }
    var pendingDeleteBookmark by remember { mutableStateOf<CameraBookmark?>(null) }
    var pendingDeleteRail by remember { mutableStateOf<CameraRail?>(null) }
    val unifiedPresets by host.unifiedVisualPresets.collectAsStateWithLifecycle()
    val activeUnifiedPresetId by host.activeUnifiedPresetId.collectAsStateWithLifecycle()
    val activeUnifiedPresetName = remember(unifiedPresets, activeUnifiedPresetId) {
        activeUnifiedPresetId?.let { id -> unifiedPresets.firstOrNull { it.id == id }?.name }
    }
    val resolvedSubtitle = captureStatus
        ?: activeUnifiedPresetName?.let { stringResource(FeatureWorldToolsR.string.phototools_scene_preset_active_subtitle, it) }
        ?: stringResource(FeatureWorldToolsR.string.world_phototools_panel_subtitle)

    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_panel_title),
        subtitle = resolvedSubtitle,
        accentColor = cs.secondary,
        onClose = onClose,
        showBody = !collapsed,
        headerActions = {
            ThemedToolPanelCollapseButton(
                collapsed = collapsed,
                onToggle = toggleCollapsed,
                testTag = "phototools_collapse_toggle",
            )
        },
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        // Body slot must hold the tab bar + pinned Scene Presets strip + padding +
        // a usable tab viewport; 280dp triggers unified scroll on phone IME-open
        // so phototools_tab_body never collapses to zero height.
        compactMinBodyHeight = 280.dp,
        bodySpacingOverride = 8.dp,
        embeddedInSheet = embeddedInSheet,
        playCloseSound = false,
        stargateChevronIndex = effectiveTab.ordinal,
        footer = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("phototools_pinned_capture_bar"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                if (captureMode != PhototoolsCaptureMode.VIDEO) {
                    PhototoolsFreezeFrameAndHideHudRow(
                        freezeFrameEnabled = freezeFrameEnabled,
                        videoRecordingState = videoRecordingState,
                        videoRecordingStateFlow = videoRecordingStateFlow,
                        onToggleFreezeFrame = onToggleFreezeFrame,
                        onHideHud = onHideHud,
                    )
                }
                ThemedChip(
                    label =
                    if (stagedAvatarCount > 0) {
                        stringResource(
                            FeatureWorldToolsR.string.phototools_action_stage_avatars_count,
                            stagedAvatarCount,
                        )
                    } else {
                        stringResource(FeatureWorldToolsR.string.phototools_action_stage_avatars)
                    },
                    icon = LinkpointIcons.Avatar.NearbyGroup,
                    checked = stagedAvatarCount > 0,
                    accent = cs.secondary,
                    onClick = onOpenPoser,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_stage_avatars"),
                )
                when (captureMode) {
                    PhototoolsCaptureMode.PHOTO -> {
                        ThemedFlowActionRow(
                            horizontalSpacing = 6.dp,
                            verticalSpacing = 6.dp,
                        ) {
                            ThemedChip(
                                label =
                                stringResource(
                                    if (capturing) FeatureWorldToolsR.string.phototools_action_saving else FeatureWorldToolsR.string.phototools_action_2d_photo,
                                ),
                                icon = LinkpointIcons.Media.CameraSnapshot,
                                active = true,
                                onClick = { if (!capturing) onCapture2d() },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("phototools_capture_2d"),
                            )
                            ThemedChip(
                                label =
                                stringResource(
                                    if (capturing) {
                                        FeatureWorldToolsR.string.phototools_action_stitching
                                    } else {
                                        FeatureWorldToolsR.string.phototools_action_360_pano
                                    },
                                ),
                                icon = LinkpointIcons.Media.Panorama360,
                                active = true,
                                accent = cs.tertiary,
                                onClick = { if (!capturing) onCapture360() },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("phototools_capture_360"),
                            )
                            ThemedChip(
                                label =
                                stringResource(
                                    if (capturing) {
                                        FeatureWorldToolsR.string.snapshot_preview_capturing
                                    } else {
                                        FeatureWorldToolsR.string.phototools_action_upload_sl
                                    },
                                ),
                                icon = LinkpointIcons.System.CloudUpload,
                                onClick = { if (!capturing) onUploadSnapshotToSl() },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("phototools_upload_sl"),
                            )
                        }
                    }

                    PhototoolsCaptureMode.LENS -> {
                        ThemedChip(
                            label = stringResource(FeatureWorldToolsR.string.phototools_lens_capture),
                            icon = LinkpointIcons.Action.ScanDocument,
                            active = true,
                            accent = cs.primary,
                            enabled = !capturing,
                            onClick = { if (!capturing) onOpenVisualLens() },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("phototools_lens_capture"),
                        )
                    }

                    PhototoolsCaptureMode.VIDEO -> {
                        PhototoolsVideoCaptureBarRow(
                            videoRecordingSupported = videoRecordingSupported,
                            videoRecordingState = videoRecordingState,
                            videoRecordingStateFlow = videoRecordingStateFlow,
                            onStartVideoRecording = onStartVideoRecording,
                            onStopVideoRecording = onStopVideoRecording,
                            onArmReplayBuffer = onArmReplayBuffer,
                            onDisarmReplayBuffer = onDisarmReplayBuffer,
                            onSaveReplayClip = onSaveReplayClip,
                            onHideHud = onHideHud,
                            videoCaptureMode = videoCaptureMode,
                            onSelectVideoCaptureMode = onSelectVideoCaptureMode,
                            envLockedByRlva = envLockedByRlva,
                        )
                    }

                    PhototoolsCaptureMode.TURNAROUND -> {
                        if (capturingTurnaround) {
                            ThemedChip(
                                label = stringResource(FeatureWorldToolsR.string.phototools_turnaround_action_cancel),
                                icon = LinkpointIcons.Action.Close,
                                active = true,
                                accent = cs.error,
                                onClick = onCancelTurnaround,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("phototools_cancel_turnaround"),
                            )
                        } else {
                            ThemedChip(
                                label = stringResource(FeatureWorldToolsR.string.phototools_turnaround_action_capture),
                                icon = LinkpointIcons.Nav.TilesGrid,
                                active = true,
                                accent = cs.primary,
                                enabled = !capturing && !turnaroundRlvaBlocked,
                                onClick = { if (!capturing && !turnaroundRlvaBlocked) onCaptureTurnaround() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("phototools_capture_turnaround"),
                            )
                        }
                    }
                }
            }
        },
        modifier = modifier.testTag("phototools_drawer"),
    ) {
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val tabEntries = availableTabs.mapIndexed { idx, tab ->
            val tabLabel = when (tab) {
                PhototoolsTab.CAPTURE -> stringResource(FeatureWorldToolsR.string.world_phototools_tab_capture)
                PhototoolsTab.ENVIRONMENT -> stringResource(FeatureWorldToolsR.string.world_phototools_tab_environment)
                PhototoolsTab.LOOK -> stringResource(FeatureWorldToolsR.string.world_phototools_tab_look)
                PhototoolsTab.CAMERA -> stringResource(FeatureWorldToolsR.string.world_phototools_tab_camera)
            }
            SubViewEntry(
                id = tab.name.lowercase(),
                label = tabLabel,
                shortLabel = tabLabel.take(3).uppercase(),
                code = "0${idx + 1}",
            )
        }
        ThemedSegmentedSubViewBar(
            entries = tabEntries,
            selectedId = effectiveTab.name.lowercase(),
            onSelect = { id ->
                availableTabs.firstOrNull { it.name.lowercase() == id }?.let { activeTab = it }
            },
            hideOnLcars = false,
            testTagProvider = { entry -> "phototools_tab_${entry.id}" },
        )

        PhototoolsScenePresetsStrip(
            host = host,
            cameraRig = cameraRig,
            onSyncCameraSliders = {
                cameraRig?.let { rig ->
                    fovDeg = rig.fovDegrees
                    rollDeg = rig.rollDegrees
                }
            },
            onCameraChanged = onCameraChanged,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (unifiedScroll) {
                        Modifier
                    } else {
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(tabScrollState)
                    },
                )
                .testTag("phototools_tab_body"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            when (effectiveTab) {
                PhototoolsTab.CAPTURE -> {
                    PhototoolsCaptureTabContent(
                        host = host,
                        deviceTier = deviceTier,
                        backendCapability = backendCapability,
                        offscreenPostEnabled = offscreenPostEnabled,
                        capturing = capturing,
                        captureStatus = captureStatus,
                        captureMode = captureMode,
                        onSelectCaptureMode = onSelectCaptureMode,
                        allowedSnapshotFormats = allowedSnapshotFormats,
                        effectiveSnapshotFormat = effectiveSnapshotFormat,
                        onSelectFormat = onSelectFormat,
                        allowedSnapshotResolutions = allowedSnapshotResolutions,
                        effectiveSnapshotResolution = effectiveSnapshotResolution,
                        onSelectResolution = onSelectResolution,
                        compositionGuideMode = compositionGuideMode,
                        onSelectCompositionGuideMode = onSelectCompositionGuideMode,
                        showAspectFrameMask = showAspectFrameMask,
                        onToggleAspectFrameMask = onToggleAspectFrameMask,
                        customSnapshotSize = customSnapshotSize,
                        onCustomSnapshotSizeChange = onCustomSnapshotSizeChange,
                        showHudInSnapshot = effectiveShowHudInSnapshot,
                        onShowHudInSnapshotChange = effectiveOnShowHudInSnapshotChange,
                        showUiInSnapshot = effectiveShowUiInSnapshot,
                        onShowUiInSnapshotChange = effectiveOnShowUiInSnapshotChange,
                        videoRecordingSupported = videoRecordingSupported,
                        videoRecordingState = videoRecordingState,
                        videoRecordingStateFlow = videoRecordingStateFlow,
                        allowedVideoResolutions = allowedVideoResolutions,
                        effectiveVideoResolution = effectiveVideoResolution,
                        onSelectVideoResolution = onSelectVideoResolution,
                        selectedVideoAudioMode = selectedVideoAudioMode,
                        onSelectVideoAudioMode = onSelectVideoAudioMode,
                        selectedReplayWindowSeconds = selectedReplayWindowSeconds,
                        onSelectReplayWindowSeconds = onSelectReplayWindowSeconds,
                        onShareVideoClip = onShareVideoClip,
                        effectiveTurnaroundPreset = effectiveTurnaroundPreset,
                        onSelectTurnaroundPreset = onSelectTurnaroundPreset,
                        turnaroundRlvaBlocked = turnaroundRlvaBlocked,
                        turnaroundThermalFallback = turnaroundThermalFallback,
                        envLockedByRlva = envLockedByRlva,
                        selectedStudioBackdrop = cinematicLook.studioBackdrop,
                        onSelectStudioBackdrop = { backdrop ->
                            if (!envLockedByRlva) {
                                if (onSelectStudioBackdrop != null) {
                                    onSelectStudioBackdrop(backdrop)
                                } else {
                                    host.auroraWeather.updateCinematicLook(cinematicLook.copy(studioBackdrop = backdrop))
                                }
                            }
                        },
                        expandedAccordions = expandedAccordions,
                        onToggleAccordion = onToggleAccordion,
                        videoCaptureMode = videoCaptureMode,
                        selectedTimelapseIntervalMs = selectedTimelapseIntervalMs,
                        onSelectTimelapseIntervalMs = onSelectTimelapseIntervalMs,
                        selectedTimelapseOutputFps = selectedTimelapseOutputFps,
                        onSelectTimelapseOutputFps = onSelectTimelapseOutputFps,
                        dimScreenDuringTimelapse = dimScreenDuringTimelapse,
                        onToggleDimScreenDuringTimelapse = onToggleDimScreenDuringTimelapse,
                        skyHyperlapseStartPreset = skyHyperlapseStartPreset,
                        onSelectSkyHyperlapseStartPreset = onSelectSkyHyperlapseStartPreset,
                        skyHyperlapseEndPreset = skyHyperlapseEndPreset,
                        onSelectSkyHyperlapseEndPreset = onSelectSkyHyperlapseEndPreset,
                        skyHyperlapseDurationSeconds = skyHyperlapseDurationSeconds,
                        onSelectSkyHyperlapseDurationSeconds = onSelectSkyHyperlapseDurationSeconds,
                        skyHyperlapseCustomStartAzimuthDeg = skyHyperlapseCustomStartAzimuthDeg,
                        onSkyHyperlapseCustomStartAzimuthChange = onSkyHyperlapseCustomStartAzimuthChange,
                        skyHyperlapseCustomStartElevationDeg = skyHyperlapseCustomStartElevationDeg,
                        onSkyHyperlapseCustomStartElevationChange = onSkyHyperlapseCustomStartElevationChange,
                        skyHyperlapseCustomEndAzimuthDeg = skyHyperlapseCustomEndAzimuthDeg,
                        onSkyHyperlapseCustomEndAzimuthChange = onSkyHyperlapseCustomEndAzimuthChange,
                        skyHyperlapseCustomEndElevationDeg = skyHyperlapseCustomEndElevationDeg,
                        onSkyHyperlapseCustomEndElevationChange = onSkyHyperlapseCustomEndElevationChange,
                    )
                }

                PhototoolsTab.ENVIRONMENT -> {
                    PhototoolsEnvironmentTabContent(
                        host = host,
                        controlCap = controlCap,
                        envLockedByRlva = envLockedByRlva,
                        showMyEnvironments = showMyEnvironments,
                        onShowMyEnvironmentsChange = { showMyEnvironments = it },
                        onOpenEepEditor = onOpenEepEditor,
                        expandedAccordions = expandedAccordions,
                        onToggleAccordion = onToggleAccordion,
                    )
                }

                PhototoolsTab.LOOK -> {
                    PhototoolsLookTabContent(
                        host = host,
                        controlCap = controlCap,
                        governorBudget = runtimePolicy.governorBudget,
                        backendCapability = backendCapability,
                        offscreenPostEnabled = offscreenPostEnabled,
                        envLockedByRlva = envLockedByRlva,
                        liveSplitAvailability = liveSplitAvailability,
                        lookPresetName = lookPresetName,
                        onLookPresetNameChange = { lookPresetName = it },
                        studioLightThermalCapActive = studioLightThermalCapActive,
                        liveDofFocusDistanceMeters = liveDofFocusDistanceMeters,
                        liveDofFocusDistanceMetersFlow = liveDofFocusDistanceMetersFlow,
                        tapFocusPickMode = tapFocusPickMode,
                        onToggleTapFocusPickMode = onToggleTapFocusPickMode,
                        onSelectTapFocusCaptureSlot = onSelectTapFocusCaptureSlot,
                        cameraPassthroughState = cameraPassthroughState,
                        cameraPassthroughNotice = cameraPassthroughNotice,
                        onSelectStudioBackdrop = onSelectStudioBackdrop,
                        onToggleCameraPassthroughLens = onToggleCameraPassthroughLens,
                        onRecenterCameraPassthrough = onRecenterCameraPassthrough,
                        onToggleLiveLightMatch = onToggleLiveLightMatch,
                        onResetArCoreAnchor = onResetArCoreAnchor,
                        expandedAccordions = expandedAccordions,
                        onToggleAccordion = onToggleAccordion,
                        snackbarHostState = snackbarHostState,
                        snackbarScope = snackbarScope,
                        onRequestDeleteSavedLook = { preset -> pendingDeleteLookPreset = preset },
                    )
                }

                PhototoolsTab.CAMERA -> {
                    PhototoolsCameraTabContent(
                        host = host,
                        cameraRig = cameraRig,
                        camMode = camMode,
                        fovDeg = fovDeg,
                        onFovDegChange = { fovDeg = it },
                        rollDeg = rollDeg,
                        onRollDegChange = { rollDeg = it },
                        cameraPresetName = cameraPresetName,
                        onCameraPresetNameChange = { cameraPresetName = it },
                        gyroViewfinderState = gyroViewfinderState,
                        onToggleGyroViewfinder = onToggleGyroViewfinder,
                        onRecenterGyroViewfinder = onRecenterGyroViewfinder,
                        onToggleGyroLock = onToggleGyroLock,
                        onGyroSensitivityChange = onGyroSensitivityChange,
                        onGyroDutchRollChange = onGyroDutchRollChange,
                        videoRecordingSupported = videoRecordingSupported,
                        videoRecordingState = videoRecordingState,
                        videoRecordingStateFlow = videoRecordingStateFlow,
                        onCameraChanged = onCameraChanged,
                        onPreviewCameraRail = onPreviewCameraRail,
                        onRecordCameraRail = onRecordCameraRail,
                        onStopCameraRail = onStopCameraRail,
                        expandedAccordions = expandedAccordions,
                        onToggleAccordion = onToggleAccordion,
                        snackbarHostState = snackbarHostState,
                        snackbarScope = snackbarScope,
                        onRequestDeleteBookmark = { bookmark -> pendingDeleteBookmark = bookmark },
                        onRequestDeleteRail = { rail -> pendingDeleteRail = rail },
                    )
                }
            }
            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
        }
    }

    pendingDeleteLookPreset?.let { preset ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_phototools_confirm_delete_look_title),
            message = stringResource(FeatureWorldToolsR.string.world_phototools_confirm_delete_look_message, preset.name),
            confirmLabel = stringResource(FeatureWorldToolsR.string.world_confirm_delete_action),
            onConfirm = {
                pendingDeleteLookPreset = null
                host.auroraWeather.deleteSavedLookPreset(preset.id)
            },
            onDismiss = { pendingDeleteLookPreset = null },
            confirmTestTag = "phototools_delete_look_confirm",
            dismissTestTag = "phototools_delete_look_dismiss",
        )
    }

    pendingDeleteBookmark?.let { bookmark ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_phototools_confirm_delete_bookmark_title),
            message = stringResource(FeatureWorldToolsR.string.world_phototools_confirm_delete_bookmark_message, bookmark.name),
            confirmLabel = stringResource(FeatureWorldToolsR.string.world_confirm_delete_action),
            onConfirm = {
                pendingDeleteBookmark = null
                host.removeCameraBookmark(bookmark.name)
            },
            onDismiss = { pendingDeleteBookmark = null },
            confirmTestTag = "phototools_delete_bookmark_confirm",
            dismissTestTag = "phototools_delete_bookmark_dismiss",
        )
    }

    pendingDeleteRail?.let { rail ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_phototools_confirm_delete_rail_title),
            message = stringResource(FeatureWorldToolsR.string.world_phototools_confirm_delete_rail_message, rail.name),
            confirmLabel = stringResource(FeatureWorldToolsR.string.world_confirm_delete_action),
            onConfirm = {
                pendingDeleteRail = null
                host.removeCameraRail(rail.id)
            },
            onDismiss = { pendingDeleteRail = null },
            confirmTestTag = "phototools_delete_rail_confirm",
            dismissTestTag = "phototools_delete_rail_dismiss",
        )
    }
}

@Composable
fun rememberVideoRecordingBusyState(
    videoRecordingState: VideoRecordingSnapshot,
    videoRecordingStateFlow: StateFlow<VideoRecordingSnapshot>?,
    includeReplayArmed: Boolean,
): Boolean {
    if (videoRecordingStateFlow == null) {
        return videoRecordingState.isBusy ||
            videoRecordingState.isRecording ||
            (includeReplayArmed && videoRecordingState.isReplayArmed)
    }
    val initial = remember(videoRecordingStateFlow, includeReplayArmed) {
        val current = videoRecordingStateFlow.value
        current.isBusy || current.isRecording || (includeReplayArmed && current.isReplayArmed)
    }
    val busyFlow = remember(videoRecordingStateFlow, includeReplayArmed) {
        videoRecordingStateFlow
            .map { it.isBusy || it.isRecording || (includeReplayArmed && it.isReplayArmed) }
            .distinctUntilChanged()
    }
    val busy by busyFlow.collectAsStateWithLifecycle(initialValue = initial)
    return busy
}

@Composable
private fun PhototoolsFreezeFrameAndHideHudRow(
    freezeFrameEnabled: Boolean,
    videoRecordingState: VideoRecordingSnapshot,
    videoRecordingStateFlow: StateFlow<VideoRecordingSnapshot>?,
    onToggleFreezeFrame: (Boolean) -> Unit,
    onHideHud: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val recordingOrBusy = rememberVideoRecordingBusyState(
        videoRecordingState = videoRecordingState,
        videoRecordingStateFlow = videoRecordingStateFlow,
        includeReplayArmed = false,
    )
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        ThemedChip(
            label = stringResource(
                if (freezeFrameEnabled) {
                    FeatureWorldToolsR.string.phototools_action_freeze_frame_on
                } else {
                    FeatureWorldToolsR.string.phototools_action_freeze_frame
                },
            ),
            icon = LinkpointIcons.Action.ScrollFreeze,
            checked = freezeFrameEnabled,
            accent = cs.secondary,
            enabled = !recordingOrBusy,
            onClick = { onToggleFreezeFrame(!freezeFrameEnabled) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_freeze_frame"),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.phototools_action_hide_hud),
            icon = LinkpointIcons.Action.VisibilityOff,
            onClick = onHideHud,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_hide_hud"),
        )
    }
}

fun formatSignedDegrees(value: Float): String {
    val rounded = value.roundToInt()
    return if (rounded > 0) "+$rounded°" else "$rounded°"
}

fun resolveCameraPresetName(
    rawInput: String,
    existingBookmarks: List<CameraBookmark>,
    fovDeg: Float,
    rollDeg: Float,
): String {
    val sanitized = CameraBookmarkCodec.sanitizeName(rawInput)
    if (sanitized.isNotEmpty()) return sanitized
    val existingNames = existingBookmarks.mapTo(HashSet(existingBookmarks.size)) {
        CameraBookmarkCodec.sanitizeName(it.name)
    }
    val suffix = "(${fovDeg.roundToInt()}°, ${formatSignedDegrees(rollDeg)})"
    var idx = 1
    while (true) {
        val candidate = "Shot #$idx $suffix"
        if (candidate !in existingNames) return candidate
        idx++
    }
}

fun captureCameraBookmark(
    cameraRig: CameraRig,
    name: String,
    id: String = UUID.randomUUID().toString(),
): CameraBookmark = CameraBookmark(
    id = id,
    name = name,
    yaw = cameraRig.yaw,
    pitch = cameraRig.pitch,
    distance = cameraRig.distance,
    fovDegrees = cameraRig.fovDegrees,
    mode = cameraRig.mode,
    focusTarget = cameraRig.focusTarget?.fallbackPosition,
    freeOffset = cameraRig.freeOffset,
    rollDegrees = cameraRig.rollDegrees,
    flycamEyePosition = if (cameraRig.mode == CameraMode.FLYCAM) cameraRig.flycamEyePosition else null,
)

fun formatSignedPercent(value: Float): String {
    val pct = (value * 100f).roundToInt()
    return if (pct > 0) "+$pct%" else "$pct%"
}

fun buildPhototoolsSky(
    base: Sky,
    azimuthDeg: Double,
    elevationDeg: Double,
    sunlight: DoubleArray = base.sunlightColor,
    ambient: DoubleArray = base.ambient,
    blueHorizon: DoubleArray = base.blueHorizon,
    blueDensity: DoubleArray = base.blueDensity,
    hazeHorizon: Double = base.hazeHorizon,
    starBrightness: Double = base.starBrightness,
): Sky = PhototoolsSkyPresets.buildPhototoolsSky(
    base = base,
    azimuthDeg = azimuthDeg,
    elevationDeg = elevationDeg,
    sunlight = sunlight,
    ambient = ambient,
    blueHorizon = blueHorizon,
    blueDensity = blueDensity,
    hazeHorizon = hazeHorizon,
    starBrightness = starBrightness,
)

fun middaySky(): Sky = PhototoolsSkyPresets.middaySky()

fun goldenHourSky(): Sky = PhototoolsSkyPresets.goldenHourSky()

fun sunsetSky(): Sky = PhototoolsSkyPresets.sunsetSky()

fun midnightSky(): Sky = PhototoolsSkyPresets.midnightSky()

fun canOpenEepEditor(
    rlvaEnabled: Boolean,
    canSetEnvironment: Boolean,
): Boolean = !rlvaEnabled || canSetEnvironment

suspend fun runPhototools2dSnapshot(
    format: SnapshotFormat,
    resolution: SnapshotResolution,
    saveSnapshot: suspend (SnapshotFormat, SnapshotResolution) -> String?,
    onCapturingChanged: (Boolean) -> Unit,
    onHaptic: (HapticEffect) -> Unit,
    onStatus: (String) -> Unit,
    statusCapturing: String,
    statusSaved: (String) -> String,
    statusFailed: String,
    onShutterSound: () -> Unit = {},
) {
    onCapturingChanged(true)
    onStatus(statusCapturing)
    try {
        val saved = saveSnapshot(format, resolution)
        if (saved != null) {
            onShutterSound()
        }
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

/**
 * The thermal-cap notice shows only while the studio light is on and the
 * renderer reports it is actually reducing the requested intensity; a
 * stale cap signal after the light is switched off must not surface.
 */
fun shouldShowStudioLightThermalCapNotice(
    studioLightEnabled: Boolean,
    thermalCapActive: Boolean,
): Boolean = studioLightEnabled && thermalCapActive

/**
 * Resolves the border for the Phototools video recording timer badge from [look].
 * Omits the border under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`, where
 * [ResolvedLook.cardBorder] is `null`, relying on the tinted container fill and foreground
 * color) and preserves [ResolvedLook.borderStroke] with [borderColor] for non-tonal packs.
 */
fun resolvePhototoolsVideoTimerBorder(
    look: ResolvedLook,
    borderColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && look.cardBorder == null) {
    null
} else {
    look.borderStroke(borderColor)
}

/**
 * Resolves the border for the Phototools depth-of-field status row from [look].
 * Omits the fallback outline under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`, where
 * [ResolvedLook.cardBorder] is `null`) and preserves [ResolvedLook.cardBorder] or the
 * [fallbackColor] stroke for non-tonal packs.
 */
fun resolvePhototoolsDofStatusRowBorder(
    look: ResolvedLook,
    fallbackColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && look.cardBorder == null) {
    null
} else {
    look.cardBorder ?: look.borderStroke(fallbackColor)
}
