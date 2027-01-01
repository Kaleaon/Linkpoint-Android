package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.SecondLifeTime
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.ParcelVenueUiState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.clockDisplayMode
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.scriptDebugClearOnClose
import app.linkpoint.viewer.land.LandQuotaAlert
import app.linkpoint.viewer.setClockDisplayMode
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AudioMuteHudChip
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.MasterAudioMuteButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.poser.LiveFaceHudChip
import kotlinx.coroutines.delay
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt
import androidx.compose.ui.semantics.testTag as semanticsTestTag

private val WORLD_TOOLS_MENU_ICON = LinkpointIcons.Nav.TilesGrid
private val WORLD_RELEASE_KEYS_ICON = LinkpointIcons.System.Unlocked
private val WORLD_HUD_CLOCK_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

/** Injectable clock for the World HUD live SLT clock chip so tests can drive deterministic time. */
internal val LocalWorldHudClock = staticCompositionLocalOf<Clock> { Clock.systemDefaultZone() }

internal fun formatWorldHudClockChipLabel(
    instant: Instant,
    clockDisplayMode: ClockDisplayMode,
    localZone: ZoneId = ZoneId.systemDefault(),
): String {
    val sltFormatted = instant.atZone(SecondLifeTime.ZONE).format(WORLD_HUD_CLOCK_FORMATTER)
    return when (clockDisplayMode) {
        ClockDisplayMode.LOCAL,
        ClockDisplayMode.SLT,
        -> "$sltFormatted SLT"

        ClockDisplayMode.BOTH -> {
            val localFormatted = instant.atZone(localZone).format(WORLD_HUD_CLOCK_FORMATTER)
            "$sltFormatted SLT / $localFormatted"
        }
    }
}

internal fun shouldShowVenueProfileHudChip(
    venueProfileState: ParcelVenueUiState,
    activeTool: ActiveWorldTool,
): Boolean = venueProfileState.savedProfile != null ||
    venueProfileState.isProfileApplied ||
    activeTool == ActiveWorldTool.VENUE_PROFILE

private val SECONDARY_WORLD_TOOLS: Set<ActiveWorldTool> = setOf(
    ActiveWorldTool.TOOLS_MENU,
    ActiveWorldTool.COMMAND_PALETTE,
    ActiveWorldTool.TARGET_PICKER,
    ActiveWorldTool.PHOTOTOOLS,
    ActiveWorldTool.EEP_EDITOR,
    ActiveWorldTool.POSER,
    ActiveWorldTool.PLACES,
    ActiveWorldTool.BODY_SHAPE,
    ActiveWorldTool.OUTFITS,
    ActiveWorldTool.AO,
    ActiveWorldTool.RLVA_AUDIT,
    ActiveWorldTool.LOVENSE_CONTROL,
    ActiveWorldTool.LSL_BRIDGE,
    ActiveWorldTool.AVATAR_HEALTH,
    ActiveWorldTool.PARCEL_BUDGET,
    ActiveWorldTool.GESTURES,
    ActiveWorldTool.ANIMATION_EXPLORER,
    ActiveWorldTool.TERRAIN_SCULPT,
    ActiveWorldTool.SCRIPT_DEBUG,
)

@Composable
internal fun WorldHudRestoreControls(
    quickPrefsOpen: Boolean,
    quickPrefsTriggerFocusRequester: FocusRequester,
    onToggleQuickPrefs: () -> Unit,
    onRestoreAllHud: () -> Unit,
    minSize: Dp = 48.dp,
) {
    val cs = MaterialTheme.colorScheme
    val effectiveMinSize = minSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val quickPrefsRestoreCd = stringResource(R.string.world_hud_quick_prefs_restore_cd)
    val restoreHudCd = stringResource(R.string.world_hud_restore_chip_cd)
    ThemedHudIconButton(
        onClick = onToggleQuickPrefs,
        active = quickPrefsOpen,
        accent = cs.primary,
        modifier = Modifier
            .defaultMinSize(minWidth = effectiveMinSize, minHeight = effectiveMinSize)
            .focusRequester(quickPrefsTriggerFocusRequester)
            .semantics { contentDescription = quickPrefsRestoreCd }
            .testTag("world_hud_quick_prefs_restore_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.System.Sliders,
            contentDescription = null,
        )
    }
    ThemedHudChip(
        label = stringResource(R.string.world_hud_restore_chip),
        icon = LinkpointIcons.Action.VisibilityOn,
        active = true,
        accent = cs.primary,
        onClick = onRestoreAllHud,
        modifier = Modifier
            .defaultMinSize(minWidth = effectiveMinSize, minHeight = effectiveMinSize)
            .semantics { contentDescription = restoreHudCd }
            .testTag("world_hud_restore_chip"),
    )
}

@Composable
internal fun WorldScreenState.WorldHudTopEssentialsChips(
    metrics: WorldHudLayoutMetrics,
    vertical: Boolean = false,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    val cs = MaterialTheme.colorScheme
    val venueProfileState by host.parcelVenueProfileState.collectAsStateWithLifecycle()
    val clockDisplayMode by host.clockDisplayMode.collectAsStateWithLifecycle()
    val hudClock = LocalWorldHudClock.current
    var clockNow by remember(hudClock) { mutableStateOf(hudClock.instant()) }
    LaunchedEffect(hudClock) {
        while (true) {
            clockNow = hudClock.instant()
            delay(SecondLifeTime.millisUntilNextMinute(hudClock))
        }
    }
    with(metrics) {
        val topEssentialsScale = hudOverlayLayout.topEssentialsScale
        val topEssentialsChipScaleTokens = computeHudChipScaleTokens(
            scale = topEssentialsScale,
            densityTokens = LocalLinkpointLook.current.densityTokens,
            minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
        )
        val secondaryToolActive = activeTool in SECONDARY_WORLD_TOOLS ||
            complexityXRayEnabled || objectBudgetXRayEnabled || quickTouch || showRenderStats || showLagMeter || perfMonitorEnabled || miniMapState.visible || avatarPoseState.enabled || aoRuntime.enabled || (mcpStatus is McpRuntimeStatus.Running) || (rlvaEnabled && rlvaRestrictions.isNotEmpty()) || lovenseStatus.isActiveOutput
        val effectiveFontScale = currentEffectiveFontScale()
        val densityProfile = LocalLinkpointDensity.current.densityProfile
        val singleRowTopEssentials = shouldUseSingleRowTopEssentials(
            viewportWidthDp = maxWidth,
            viewportHeightDp = maxHeight,
            isTabletViewport = isTabletViewport,
            isCompactPhone = isCompactPane,
            topEssentialsScale = maxOf(
                hudOverlayLayout.topEssentialsScale,
                topEssentialsChipMinHeight.value / HUD_MIN_TOUCH_TARGET.value,
            ),
            effectiveFontScale = effectiveFontScale,
            densityProfile = densityProfile,
        )
        // Script-captured controls need an escape control even when the user has scrolled
        // the regular HUD actions to the opposite end of the strip.
        val pinReleaseKeys = !vertical && singleRowTopEssentials && shouldShowReleaseKeysChip(scriptControls)
        val releaseKeysControl: @Composable (Boolean) -> Unit = { compact ->
            val releaseKeysCd = stringResource(R.string.world_release_keys_cd)
            val onReleaseKeys: () -> Unit = {
                releaseScriptControlsWithHaptic()
            }
            val releaseModifier = Modifier
                .semantics { contentDescription = releaseKeysCd }
                .testTag("world_release_keys_chip")
            if (compact) {
                ThemedHudIconButton(
                    onClick = onReleaseKeys,
                    active = true,
                    accent = cs.primary,
                    modifier = releaseModifier.size(topEssentialsChipMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)),
                ) {
                    Icon(
                        imageVector = WORLD_RELEASE_KEYS_ICON,
                        contentDescription = null,
                        modifier = Modifier.size((24f * topEssentialsChipScaleTokens.clampedScale).dp),
                    )
                }
            } else {
                ThemedHudChip(
                    label = stringResource(R.string.world_release_keys_chip),
                    icon = WORLD_RELEASE_KEYS_ICON,
                    active = true,
                    accent = cs.primary,
                    scale = topEssentialsScale,
                    onClick = onReleaseKeys,
                    modifier = releaseModifier.defaultMinSize(
                        minWidth = HUD_MIN_TOUCH_TARGET,
                        minHeight = topEssentialsChipMinHeight,
                    ),
                )
            }
        }
        val renderSltClockChip: @Composable () -> Unit = {
            val sltTimeText = clockNow.atZone(SecondLifeTime.ZONE).format(WORLD_HUD_CLOCK_FORMATTER)
            val localTimeText = clockNow.atZone(hudClock.zone).format(WORLD_HUD_CLOCK_FORMATTER)
            val clockLabel = formatWorldHudClockChipLabel(
                instant = clockNow,
                clockDisplayMode = clockDisplayMode,
                localZone = hudClock.zone,
            )
            val clockCd = stringResource(R.string.world_hud_slt_clock_cd, sltTimeText, localTimeText)
            ThemedHudChip(
                label = clockLabel,
                checked = clockDisplayMode != ClockDisplayMode.LOCAL,
                accent = cs.primary,
                playInteractionSound = false,
                scale = topEssentialsScale,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    host.setClockDisplayMode(clockDisplayMode.next())
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                    .semantics { contentDescription = clockCd }
                    .testTag(DefaultTopEssentialsChip.SLT_CLOCK.testTag),
            )
        }
        val chipsContent: @Composable () -> Unit = {
            if (!isTabletViewport && audioSettings.masterMuted) {
                AudioMuteHudChip(
                    muted = audioSettings.masterMuted,
                    onToggle = host::toggleMasterMute,
                    scale = topEssentialsScale,
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .testTag("world_audio_mute_chip"),
                )
            }
            for (defaultChip in defaultTopEssentialsChips(isTabletViewport = isTabletViewport)) {
                when (defaultChip) {
                    DefaultTopEssentialsChip.AUDIO_MUTE -> {
                        AudioMuteHudChip(
                            muted = audioSettings.masterMuted,
                            onToggle = host::toggleMasterMute,
                            scale = topEssentialsScale,
                            modifier = Modifier
                                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                                .testTag("world_audio_mute_chip"),
                        )
                    }

                    DefaultTopEssentialsChip.VOICE -> {
                        VoiceCockpitPill(
                            host = host,
                            onOpenControls = {
                                openOrToggleVoiceControls(toggle = true)
                            },
                            minHeight = topEssentialsChipMinHeight,
                            itemSpacing = topEssentialsSpacing,
                            scale = topEssentialsScale,
                        )
                    }

                    DefaultTopEssentialsChip.QUICK_PREFS -> {
                        ThemedHudChip(
                            label = stringResource(R.string.world_hud_quick_chip),
                            icon = LinkpointIcons.System.Sliders,
                            checked = activeTool == ActiveWorldTool.QUICK_PREFS,
                            accent = cs.primary,
                            playInteractionSound = false,
                            scale = topEssentialsScale,
                            onClick = {
                                lastToolTriggerFocus = quickPrefsTriggerFocusRequester
                                toggleTool(ActiveWorldTool.QUICK_PREFS)
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                                .focusRequester(quickPrefsTriggerFocusRequester)
                                .testTag("world_quick_prefs_chip"),
                        )
                    }

                    DefaultTopEssentialsChip.TOOLS_MENU -> {
                        ThemedHudChip(
                            label = stringResource(R.string.shell_root_split_cockpit_tools),
                            icon = WORLD_TOOLS_MENU_ICON,
                            checked = secondaryToolActive,
                            accent = cs.tertiary,
                            playInteractionSound = false,
                            scale = topEssentialsScale,
                            onClick = {
                                lastToolTriggerFocus = toolsMenuTriggerFocusRequester
                                toggleTool(ActiveWorldTool.TOOLS_MENU)
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                                .focusRequester(toolsMenuTriggerFocusRequester)
                                .testTag("world_tools_menu_chip"),
                        )
                    }

                    DefaultTopEssentialsChip.SLT_CLOCK -> {
                        renderSltClockChip()
                    }
                }
            }
            if (!isTabletViewport && clockDisplayMode != ClockDisplayMode.LOCAL) {
                renderSltClockChip()
            }
            if (shouldShowVenueProfileHudChip(venueProfileState, activeTool)) {
                val venueActive = activeTool == ActiveWorldTool.VENUE_PROFILE ||
                    venueProfileState.isProfileApplied ||
                    (venueProfileState.savedProfile != null && venueProfileState.savedProfile?.paused != true)
                val venueChipCd = stringResource(R.string.world_hud_venue_chip_cd)
                ThemedHudChip(
                    label = stringResource(R.string.world_hud_venue_chip),
                    icon = LinkpointIcons.World.LandmarkPin,
                    checked = venueActive,
                    accent = cs.primary,
                    playInteractionSound = false,
                    scale = topEssentialsScale,
                    onClick = {
                        toggleTool(ActiveWorldTool.VENUE_PROFILE)
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .semantics { contentDescription = venueChipCd }
                        .testTag("world_venue_profile_chip"),
                )
            }
            if (parcelAllowsDamage) {
                CombatHealthHudChip(
                    health = avatarHealth,
                    active = activeTool == ActiveWorldTool.COMBAT_STATUS,
                    onClick = {
                        toggleTool(ActiveWorldTool.COMBAT_STATUS)
                    },
                    minHeight = topEssentialsChipMinHeight,
                    scale = topEssentialsScale,
                )
            }
            if (liveFaceState.isStreaming || liveFaceState.userRequested) {
                LiveFaceHudChip(
                    state = liveFaceState,
                    onToggle = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onToggleLiveFace()
                    },
                    minHeight = topEssentialsChipMinHeight,
                    scale = topEssentialsScale,
                )
            }
            if (activeTool == ActiveWorldTool.COMMAND_PALETTE) {
                ThemedHudChip(
                    label = stringResource(R.string.world_command_palette_chip_label),
                    icon = LinkpointIcons.Action.Search,
                    checked = true,
                    accent = cs.primary,
                    playInteractionSound = false,
                    scale = topEssentialsScale,
                    onClick = {
                        selectedPick = null
                        camControlsExpanded = false
                        commandPaletteStartVoice = false
                        activeTool = ActiveWorldTool.NONE
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .testTag("world_command_palette_chip"),
                )
            }
            if (activeTool == ActiveWorldTool.TARGET_PICKER) {
                val targetsChipCd = stringResource(R.string.world_hud_targets_chip_cd)
                ThemedHudChip(
                    label = stringResource(R.string.world_hud_targets_chip),
                    icon = LinkpointIcons.World.TargetCrosshair,
                    checked = true,
                    accent = cs.primary,
                    playInteractionSound = false,
                    scale = topEssentialsScale,
                    onClick = {
                        selectedPick = null
                        camControlsExpanded = false
                        lastToolTriggerFocus = targetPickerTriggerFocusRequester
                        activeTool = ActiveWorldTool.NONE
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .focusRequester(targetPickerTriggerFocusRequester)
                        .semantics { contentDescription = targetsChipCd }
                        .testTag("world_target_picker_chip"),
                )
            }
            WorldScriptDebugHudChip(
                host = host,
                active = activeTool == ActiveWorldTool.SCRIPT_DEBUG,
                onClick = {
                    selectedPick = null
                    camControlsExpanded = false
                    if (activeTool == ActiveWorldTool.SCRIPT_DEBUG) {
                        if (host.prefs.scriptDebugClearOnClose) {
                            host.session.clearAllScriptDebug()
                        }
                        activeTool = ActiveWorldTool.NONE
                    } else {
                        host.session.markScriptDebugRead(selectedScriptDebugObjectId)
                        openTool(ActiveWorldTool.SCRIPT_DEBUG)
                    }
                },
                minHeight = topEssentialsChipMinHeight,
                scale = topEssentialsScale,
            )
            if (complexityXRayEnabled) {
                WorldComplexityXRayHudChip(
                    checked = true,
                    minHeight = topEssentialsChipMinHeight,
                    scale = topEssentialsScale,
                    onToggle = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        host.setComplexityXRayEnabled(false)
                    },
                )
            }
            if (objectBudgetXRayEnabled) {
                WorldObjectBudgetXRayHudChip(
                    metric = objectBudgetMetric,
                    minHeight = topEssentialsChipMinHeight,
                    scale = topEssentialsScale,
                    onCycleMetric = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        host.cycleObjectBudgetMetric()
                    },
                    onDisable = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        host.setObjectBudgetXRayEnabled(false)
                    },
                )
            }
            if (externalPresentationState.hasExternalDisplay && renderer.supportsExternalPresentationDisplay) {
                val theaterModeCd = stringResource(R.string.world_theater_mode_cd)
                ThemedHudChip(
                    label = stringResource(R.string.world_theater_mode_chip),
                    icon = LinkpointIcons.Media.ParcelStream,
                    checked = externalPresentationState.isPresentingExternally,
                    accent = cs.primary,
                    playInteractionSound = false,
                    scale = topEssentialsScale,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        host.toggleTheaterMode()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .semantics { contentDescription = theaterModeCd }
                        .testTag("world_theater_mode_chip"),
                )
            }
            if (stereoEnabled) {
                ThemedHudChip(
                    label = stringResource(R.string.world_hud_recenter_xr_chip),
                    active = true,
                    accent = cs.tertiary,
                    scale = topEssentialsScale,
                    onClick = { xrManager.recenter() },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .testTag("world_xr_recenter_chip"),
                )
                ThemedHudChip(
                    label = stringResource(
                        if (stereoHeadTrackingPaused) {
                            R.string.world_xr_head_track_off
                        } else {
                            R.string.world_xr_head_track_on
                        },
                    ),
                    checked = stereoHeadTrackingPaused,
                    accent = cs.primary,
                    scale = topEssentialsScale,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        stereoHeadTrackingPaused = !stereoHeadTrackingPaused
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .testTag("world_xr_head_tracking_toggle"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.world_hud_exit_stereo_chip),
                    active = false,
                    scale = topEssentialsScale,
                    onClick = { host.setStereoPreviewEnabled(false) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .testTag("world_xr_exit_chip"),
                )
            }
            val phototoolsGyroActive = activeTool == ActiveWorldTool.PHOTOTOOLS &&
                gyroViewfinderState.hasSensor &&
                gyroViewfinderState.enabled
            if (handheldGyroEnabled && !stereoEnabled && gyroController.hasRotationSensor && !phototoolsGyroActive) {
                ThemedHudChip(
                    label = stringResource(R.string.world_gyro_recenter_chip),
                    icon = LinkpointIcons.World.TargetCrosshair,
                    active = true,
                    accent = cs.primary,
                    scale = topEssentialsScale,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        gyroController.recenter()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .testTag("world_gyro_recenter_chip"),
                )
            }
            if (activeTool == ActiveWorldTool.PHOTOTOOLS && gyroViewfinderState.hasSensor) {
                ThemedHudChip(
                    label = stringResource(R.string.phototools_gyro_viewfinder),
                    icon = LinkpointIcons.Action.Refresh,
                    checked = gyroViewfinderState.enabled,
                    accent = cs.secondary,
                    scale = topEssentialsScale,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        val next = !gyroViewfinderState.enabled
                        gyroViewfinder.setEnabled(next)
                        if (next) {
                            renderer.cameraRig.beginGyroViewfinder()
                        } else {
                            renderer.cameraRig.endGyroViewfinder()
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .testTag("world_gyro_viewfinder_toggle"),
                )
                if (gyroViewfinderState.enabled) {
                    ThemedHudChip(
                        label = stringResource(R.string.phototools_gyro_recenter),
                        icon = LinkpointIcons.World.FocusCamera,
                        enabled = !gyroViewfinderState.locked,
                        scale = topEssentialsScale,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            gyroViewfinder.recenter()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                            .testTag("world_gyro_recenter_chip"),
                    )
                    ThemedHudChip(
                        label = stringResource(
                            if (gyroViewfinderState.locked) {
                                R.string.phototools_gyro_locked
                            } else {
                                R.string.phototools_gyro_lock_framing
                            },
                        ),
                        icon = if (gyroViewfinderState.locked) LinkpointIcons.System.Locked else LinkpointIcons.System.Unlocked,
                        checked = gyroViewfinderState.locked,
                        accent = cs.tertiary,
                        scale = topEssentialsScale,
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            val nextLocked = !gyroViewfinderState.locked
                            if (!nextLocked) {
                                renderer.cameraRig.beginGyroViewfinder()
                            }
                            gyroViewfinder.setLocked(nextLocked)
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                            .testTag("world_gyro_lock_chip"),
                    )
                    ThemedHudChip(
                        label = stringResource(
                            if (capturingPhoto) {
                                R.string.phototools_action_saving
                            } else {
                                R.string.phototools_gyro_shutter
                            },
                        ),
                        icon = LinkpointIcons.Media.CameraSnapshot,
                        active = true,
                        accent = cs.primary,
                        scale = topEssentialsScale,
                        onClick = { if (!capturingPhoto) trigger2dSnapshot() },
                        modifier = Modifier
                            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                            .testTag("world_gyro_shutter_chip"),
                    )
                }
            }
            if (shouldShowReleaseKeysChip(scriptControls)) {
                if (!pinReleaseKeys) releaseKeysControl(false)
            }
            val beacon = activeBeacon
            val hideWayfindingLocation = remember(rlvaEnabled, rlvaRestrictions, privacyShield) {
                privacyShield.effectiveHideLocation(
                    rlvaHidesLocation = rlvaEnabled && !host.session.rlva.canShowLocation(),
                )
            }
            val wayfindingHapticsEnabled by host.haptics.wayfindingHapticsEnabled.collectAsStateWithLifecycle()
            val wayfindingGuidanceState by host.haptics.wayfindingGuidanceState.collectAsStateWithLifecycle()
            if (beacon != null) {
                val agentPositionState = host.session.agentPosition.collectAsStateWithLifecycle()
                val beaconDistanceMeters by remember(beacon.position) {
                    derivedStateOf {
                        computeActiveBeaconDistanceMeters(
                            agentPosition = agentPositionState.value,
                            beaconPosition = beacon.position,
                        )
                    }
                }
                val redactBeaconName = privacyShield.isActive || (rlvaEnabled && !allowAvatarNames)
                val beaconFallbackLabel = stringResource(R.string.world_world_action_beacon)
                val beaconDisplay = formatActiveBeaconChipDisplay(
                    beacon = beacon,
                    distanceMeters = beaconDistanceMeters,
                    fallbackLabel = beaconFallbackLabel,
                    redactName = redactBeaconName,
                    hideLocation = hideWayfindingLocation,
                )
                val distanceSuffix = beaconDisplay.distanceMeters?.let { meters ->
                    stringResource(R.string.world_beacon_chip_distance_suffix, meters)
                }
                val beaconClearCd = when {
                    beaconDisplay.isFallbackLabel && beaconDisplay.distanceMeters != null -> pluralStringResource(
                        R.plurals.world_beacon_chip_clear_fallback_cd_with_distance,
                        beaconDisplay.distanceMeters,
                        beaconDisplay.distanceMeters,
                    )

                    beaconDisplay.isFallbackLabel -> stringResource(R.string.world_beacon_chip_clear_fallback_cd)

                    beaconDisplay.distanceMeters != null -> pluralStringResource(
                        R.plurals.world_beacon_chip_clear_cd_with_distance,
                        beaconDisplay.distanceMeters,
                        beaconDisplay.label,
                        beaconDisplay.distanceMeters,
                    )

                    else -> stringResource(R.string.world_beacon_chip_clear_cd, beaconDisplay.label)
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
                ThemedHudChip(
                    label = beaconDisplay.label,
                    icon = LinkpointIcons.Action.ClearInput,
                    active = true,
                    accent = cs.tertiary,
                    accessibilityLabel = beaconClearCd,
                    scale = topEssentialsScale,
                    trailingContent = distanceSuffix?.let { suffix ->
                        {
                            Text(
                                text = suffix,
                                style = topEssentialsChipScaleTokens.scaleTextStyle(MaterialTheme.typography.labelMedium).copy(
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
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .widthIn(max = beaconChipMaxWidth)
                        .testTag("world_clear_beacon_chip"),
                )
            }
            if (!hideWayfindingLocation && (beacon != null || wayfindingGuidanceState.activeTarget != null)) {
                val compassLocked = wayfindingHapticsEnabled && wayfindingGuidanceState.isBearingLocked
                val compassLabel = stringResource(
                    if (compassLocked) {
                        R.string.world_compass_guidance_chip_locked
                    } else {
                        R.string.world_compass_guidance_chip_label
                    },
                )
                val compassCd = stringResource(
                    when {
                        compassLocked -> R.string.world_compass_guidance_chip_cd_locked
                        wayfindingHapticsEnabled -> R.string.world_compass_guidance_chip_cd_on
                        else -> R.string.world_compass_guidance_chip_cd_off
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
                    scale = topEssentialsScale,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        host.haptics.setWayfindingHapticsEnabled(!wayfindingHapticsEnabled)
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .testTag("world_compass_guidance_chip"),
                )
            }
            if (renderDebugFilter.hasActiveDiagnosticOverlays) {
                val clearOverlaysCd = stringResource(R.string.world_clear_overlays_cd)
                ThemedHudChip(
                    label = stringResource(R.string.world_clear_overlays_chip),
                    icon = LinkpointIcons.Action.ClearInput,
                    active = true,
                    accent = cs.error,
                    scale = topEssentialsScale,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        host.clearDiagnosticOverlays()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                        .semantics { contentDescription = clearOverlaysCd }
                        .testTag("world_clear_overlays_chip"),
                )
                if (renderDebugFilter.showObjectUpdates) {
                    ObjectUpdatesCompactLegendPill(
                        modifier = Modifier.testTag("world_object_updates_legend_pill"),
                    )
                }
            }
        }
        if (vertical) {
            Column(
                modifier = Modifier.testTag("world_top_essentials_bar"),
                verticalArrangement = Arrangement.spacedBy(topEssentialsSpacing),
                horizontalAlignment = horizontalAlignment,
            ) {
                chipsContent()
            }
        } else if (singleRowTopEssentials) {
            val scrollState = rememberScrollState()
            val showTrailingOverflow by remember(scrollState) {
                derivedStateOf {
                    scrollState.maxValue in 1 until Int.MAX_VALUE && scrollState.canScrollForward
                }
            }
            val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val look = LocalLinkpointLook.current
            val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
            val fadeMaskColor = MaterialTheme.colorScheme.scrim.copy(alpha = 1f)
            Row(
                modifier = Modifier.testTag("world_top_essentials_bar"),
                horizontalArrangement = Arrangement.spacedBy(topEssentialsSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (pinReleaseKeys) releaseKeysControl(true)
                Box(
                    modifier = Modifier.weight(1f, fill = false),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    LinkpointHorizontalScrollStrip(
                        scrollState = scrollState,
                        modifier = if (showTrailingOverflow && !useFlatWireframeChrome) {
                            Modifier
                                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                .drawWithContent {
                                    drawContent()
                                    val fadeWidthPx = 20.dp.toPx().coerceAtMost(size.width * 0.25f)
                                    if (fadeWidthPx > 0f) {
                                        if (layoutDirection == LayoutDirection.Rtl) {
                                            drawRect(
                                                brush = Brush.horizontalGradient(
                                                    colors = listOf(Color.Transparent, fadeMaskColor),
                                                    startX = 0f,
                                                    endX = fadeWidthPx,
                                                ),
                                                topLeft = Offset.Zero,
                                                size = Size(fadeWidthPx, size.height),
                                                blendMode = BlendMode.DstIn,
                                            )
                                        } else {
                                            drawRect(
                                                brush = Brush.horizontalGradient(
                                                    colors = listOf(fadeMaskColor, Color.Transparent),
                                                    startX = size.width - fadeWidthPx,
                                                    endX = size.width,
                                                ),
                                                topLeft = Offset(size.width - fadeWidthPx, 0f),
                                                size = Size(fadeWidthPx, size.height),
                                                blendMode = BlendMode.DstIn,
                                            )
                                        }
                                    }
                                }
                        } else {
                            Modifier
                        },
                        horizontalArrangement = Arrangement.spacedBy(topEssentialsSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        chipsContent()
                    }
                    if (showTrailingOverflow) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .then(
                                    if (useFlatWireframeChrome) {
                                        Modifier
                                            .height(topEssentialsChipMinHeight)
                                            .adaptiveNavBarOverflowGutterDecoration(
                                                isStart = false,
                                                fadeColor = cs.surface,
                                                useFrostedMask = false,
                                                useFlatWireframeChrome = true,
                                                isRtl = isRtl,
                                                dividerColor = resolveFlatWireframeOverflowDividerColor(
                                                    look = look,
                                                    colorScheme = cs,
                                                    containerColor = cs.surface,
                                                ),
                                                dividerWidth = look.controlBorderWidth,
                                            )
                                            .padding(horizontal = look.densityTokens.microSpacing)
                                    } else {
                                        Modifier.padding(end = 2.dp)
                                    },
                                )
                                .testTag("world_top_essentials_overflow_hint"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isRtl) LinkpointIcons.Nav.ChevronLeft else LinkpointIcons.Nav.ChevronRight,
                                contentDescription = null,
                                tint = if (useFlatWireframeChrome) cs.onSurface else cs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        } else {
            ThemedFlowActionRow(
                modifier = Modifier.testTag("world_top_essentials_bar"),
                horizontalSpacing = topEssentialsSpacing,
            ) {
                chipsContent()
            }
        }
    }
}

@Composable
internal fun WorldScreenState.resolveActiveTopBanner(
    effectiveCanShowHuds: Boolean,
    activeQuotaAlert: LandQuotaAlert?,
): TopCenterBannerKind? {
    // Slot 3 (Top-Center): Single-item priority banner queue (only highest-priority banner renders at a time; MCP approval stays visible in Zen mode)
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val tryOnHandoff by host.tryOnHandoff.collectAsStateWithLifecycle()
    val crowdDietState by host.crowdDietState.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()
    val parcelObjectHighlight by host.session.parcelObjectHighlight.collectAsStateWithLifecycle()
    val parcelHighlightedLocalIds by host.session.parcelHighlightedLocalIds.collectAsStateWithLifecycle()
    return WorldHudBannerQueue.selectHighestPriority(
        hudAdjustActive = !zenMode && effectiveCanShowHuds && hudEditLayoutMode && displayedHud != null,
        hud2dLayoutEditActive = !zenMode && hud2dEditLayoutMode,
        diagnosticPickActive = !zenMode && diagnosticPickMode,
        mcpApprovalPending = mcpPendingApprovals.isNotEmpty(),
        lovenseConsentPending = !zenMode && !doNotDisturb && lovenseStatus.enabled && lovenseStatus.pendingPrompts.isNotEmpty(),
        griefGuardBannerVisible = !zenMode && (griefPanicShield.active || griefGuardState.latestBannerIncident != null),
        safeArrivalActive = !zenMode && safeArrivalOverride.active,
        regionBorderGuardVisible = !zenMode && regionBorderGuard.isWarningActive,
        crowdDietActive = !zenMode && crowdDietState.active,
        friendsOnlyActive = !zenMode && renderFriendsOnly,
        parcelObjectHighlightActive = !zenMode && (parcelObjectHighlight != null || parcelHighlightedLocalIds.isNotEmpty()),
        renderFallbackVisible = !zenMode && renderBackendStatus.showFallbackBanner,
        landQuotaBannerVisible = !zenMode && activeQuotaAlert != null,
        autopilotActive = !zenMode && (miniMapState.activeWaypoint != null || autoPilotState !is AutoPilotState.Idle),
        captureStatusVisible = !zenMode && !captureStatus.isNullOrBlank(),
        worldFrozen = freezeFrameEnabled && !capturingPhoto && !capturing360 && !retakingSnapshotPreview,
        tryOnSandboxActive = !zenMode && (tryOnSession != null || tryOnHandoff != null),
        cameraDecoupled = !zenMode && isCameraDecoupled,
    )
}

@Composable
internal fun WorldScreenState.WorldHudTopOverlay(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    effectiveCanShowHuds: Boolean,
    activeTopBanner: TopCenterBannerKind?,
    activeQuotaAlert: LandQuotaAlert?,
) {
    val cs = MaterialTheme.colorScheme
    with(boxScope) {
        with(metrics) {
            val topEssentialsCustom = !zenMode && !defaultSlotOccupancy.topEssentialsInDefaultSlot
            val topEssentialsInDefaultSlot = defaultSlotOccupancy.isTopEssentialsOccupyingDefaultSlot(
                showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
            )
            val effectiveDefaultTopEssentialsHeightDp = if (topEssentialsInDefaultSlot) {
                with(density) { topEssentialsHeightPx.toDp() }
            } else {
                0.dp
            }
            LaunchedEffect(isOneHandedActive, imeVisible, topEssentialsCustom) {
                if (isOneHandedActive) {
                    topEssentialsHeightPx = 0
                    topEndHudHeightPx = 0
                    topHudHeightPx = 0
                } else if (topEssentialsCustom) {
                    topEssentialsHeightPx = 0
                    topHudHeightPx = topEndHudHeightPx
                }
                if (!shouldShowOneHandedUtilityRail(isOneHandedActive = isOneHandedActive, imeVisible = imeVisible)) {
                    oneHandedUtilityRailHeightPx = 0
                }
            }
            // Slot 1 (Top-Start): Compact 3-pill essentials bar (Voice, Quick, Tools)
            if (!zenMode) {
                val perfLagActive = hudVisibility.showPerformanceOverlays
                if (!isOneHandedActive && (hudVisibility.showTopEssentialsBar || hud2dEditLayoutMode)) {
                    DisposableEffect(Unit) {
                        onDispose {
                            topEssentialsHeightPx = 0
                            topHudHeightPx = topEndHudHeightPx
                        }
                    }
                    val topEssentialsInsets = resolveTopEssentialsContainerInsets(
                        densityTokens = LocalLinkpointDensity.current,
                        extraHudPadH = extraHudPadH,
                        extraHudPadTop = extraHudPadTop + topLeadingChromeClearanceDp,
                    )
                    val topEssentialsTopPadPx = with(density) { topEssentialsInsets.topPadding.roundToPx() }
                    val topLeadingChromeClearancePx = with(density) { topLeadingChromeClearanceDp.roundToPx() }
                    var topEssentialsContentHeightPx by remember { mutableIntStateOf(0) }
                    val updateTopEssentialsHeight: (Int) -> Unit = { contentHeightPx ->
                        val measuredHeightPx = if (!hud2dEditLayoutMode && !topEssentialsCustom) {
                            contentHeightPx + topEssentialsTopPadPx
                        } else {
                            contentHeightPx
                        }
                        val defaultSlotHeightPx = if (topEssentialsCustom) 0 else measuredHeightPx
                        topEssentialsHeightPx = defaultSlotHeightPx
                        val sharedTopBarHeightPx = if (topLeadingChromeClearancePx > 0) 0 else defaultSlotHeightPx
                        topHudHeightPx = maxOf(sharedTopBarHeightPx, topEndHudHeightPx)
                    }
                    LaunchedEffect(
                        topEssentialsContentHeightPx,
                        topEssentialsTopPadPx,
                        topLeadingChromeClearancePx,
                        hud2dEditLayoutMode,
                        topEssentialsCustom,
                    ) {
                        if (topEssentialsContentHeightPx > 0) {
                            updateTopEssentialsHeight(topEssentialsContentHeightPx)
                        }
                    }
                    WorldHud2dClusterSlot(
                        boxScope = boxScope,
                        metrics = metrics,
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        defaultAlignment = Alignment.TopStart,
                        modifierProvider = {
                            Modifier.onSizeChanged {
                                topEssentialsContentHeightPx = it.height
                                updateTopEssentialsHeight(it.height)
                            }
                        },
                        defaultModeModifierProvider = { overlayMetrics ->
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val effectiveEndPadding = if (isBookConstrained) {
                                topEssentialsInsets.startPadding
                            } else {
                                topStartEndPadding
                            }
                            Modifier.padding(
                                start = topEssentialsInsets.startPadding,
                                top = topEssentialsInsets.topPadding,
                                end = effectiveEndPadding,
                            )
                        },
                    ) { _ ->
                        if (hudVisibility.showTopEssentialsBar) {
                            WorldHudTopEssentialsChips(metrics = metrics)
                        } else {
                            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.TOP_ESSENTIALS)
                        }
                    }
                }

                // Decoupled Performance & Lag overlays cluster (defaults directly below Top Essentials bar)
                if (perfLagActive || hud2dEditLayoutMode) {
                    val startPad = perfLagLayout.startPaddingDp
                    WorldHud2dClusterSlot(
                        boxScope = boxScope,
                        metrics = metrics,
                        clusterId = Hud2dClusterId.PERF_LAG,
                        defaultAlignment = Alignment.TopStart,
                        defaultModeModifierProvider = { overlayMetrics ->
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val effectiveEndPadding = if (isBookConstrained) {
                                startPad
                            } else {
                                perfLagLayout.endPaddingDp
                            }
                            val effectiveTopOffset = if (isBookConstrained && !isOneHandedActive) {
                                maxOf(
                                    perfLagLayout.topOffsetDp,
                                    computePerfLagTopOffsetDp(
                                        showTopEssentialsBar = topEssentialsInDefaultSlot,
                                        measuredTopEssentialsHeightDp = effectiveDefaultTopEssentialsHeightDp,
                                        measuredTopEndHeightDp = 0.dp,
                                        viewportWidthDp = overlayMetrics.paneWidthDp,
                                        topStartEndPadding = effectiveEndPadding,
                                        startPadding = startPad,
                                        extraHudPadTop = extraHudPadTop + topLeadingChromeClearanceDp,
                                    ),
                                )
                            } else {
                                perfLagLayout.topOffsetDp
                            }
                            Modifier.padding(
                                start = startPad,
                                top = effectiveTopOffset,
                                end = effectiveEndPadding,
                            )
                        },
                    ) { overlayMetrics ->
                        if (perfLagActive) {
                            var showTextureConsoleSheet by remember { mutableStateOf(false) }
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val isTabletopConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                            val effectiveEndPadding = if (isBookConstrained) {
                                startPad
                            } else {
                                perfLagLayout.endPaddingDp
                            }
                            val effectiveTopOffset = if (isBookConstrained && !isOneHandedActive) {
                                maxOf(
                                    perfLagLayout.topOffsetDp,
                                    computePerfLagTopOffsetDp(
                                        showTopEssentialsBar = topEssentialsInDefaultSlot,
                                        measuredTopEssentialsHeightDp = effectiveDefaultTopEssentialsHeightDp,
                                        measuredTopEndHeightDp = 0.dp,
                                        viewportWidthDp = overlayMetrics.paneWidthDp,
                                        topStartEndPadding = effectiveEndPadding,
                                        startPadding = startPad,
                                        extraHudPadTop = extraHudPadTop + topLeadingChromeClearanceDp,
                                    ),
                                )
                            } else {
                                perfLagLayout.topOffsetDp
                            }
                            val effectiveAvailableWidth = if (overlayMetrics.isConstrained) {
                                computeTopStartAvailableWidth(
                                    viewportWidthDp = overlayMetrics.paneWidthDp,
                                    topStartEndPadding = effectiveEndPadding,
                                    startPadding = startPad,
                                    perfOverlayScale = hudOverlayLayout.perfOverlayScale,
                                )
                            } else {
                                perfLagLayout.availableWidthDp
                            }
                            val effectiveMaxHeightDp = when {
                                isBookConstrained -> computePerfOverlayMaxHeightDp(
                                    viewportHeightDp = overlayMetrics.paneHeightDp,
                                    topOffsetDp = effectiveTopOffset,
                                    bottomClearanceDp = hudBottomClearance,
                                )

                                isTabletopConstrained -> computePerfOverlayMaxHeightDp(
                                    viewportHeightDp = overlayMetrics.paneHeightDp,
                                    topOffsetDp = effectiveTopOffset,
                                    bottomClearanceDp = 8.dp,
                                )

                                else -> perfLagLayout.maxHeightDp
                            }
                            val mobileHealthState = if (perfMonitorEnabled) {
                                val trafficSnapshot by host.meteredTrafficSnapshot.collectAsStateWithLifecycle()
                                val thermalState by host.thermalPresetState.collectAsStateWithLifecycle()
                                val savedPreset by host.cellularDataSaverPreset.collectAsStateWithLifecycle()
                                val effectivePreset by host.effectiveCellularDataSaverPreset.collectAsStateWithLifecycle()
                                val thermalAutoEnabled by host.cellularThermalCoordinationEnabled.collectAsStateWithLifecycle()
                                val topSubsystem = trafficSnapshot.breakdown.topSubsystem
                                MobileHealthOverlayState(
                                    thermalHealthLevel = thermalState.healthLevel,
                                    thermalStepDownActive = thermalState.thermalStepDownActive,
                                    effectivePreset = effectivePreset,
                                    savedPreset = savedPreset,
                                    thermalCoordinationEnabled = thermalAutoEnabled,
                                    topSubsystem = topSubsystem,
                                    topSubsystemBytes = topSubsystem?.let { trafficSnapshot.breakdown.bytesFor(it) } ?: 0L,
                                    hourlyForecastMbPerHour = trafficSnapshot.forecast.mbPerHour,
                                    meteredSessionBytes = trafficSnapshot.sessionBytes,
                                )
                            } else {
                                null
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                WorldStatsAndPerformanceOverlay(
                                    perfMonitorEnabled = perfMonitorEnabled,
                                    showRenderStats = showRenderStats,
                                    latestWorldStatsFlow = host.latestWorldStats,
                                    preloadTelemetryFlow = host.predictivePreloadTelemetry,
                                    vramBudgetMb = vramBudgetMb,
                                    developerMode = developerMode,
                                    onDisablePerfMonitor = { host.setPerformanceMonitorEnabled(false) },
                                    maxOverlayWidth = effectiveAvailableWidth,
                                    showLagMeter = showLagMeter,
                                    simTelemetryFlow = host.session.simTelemetry,
                                    regionName = currentRegion?.name,
                                    onDisableLagMeter = { host.setShowLagMeter(false) },
                                    circuitPingRttMsProvider = { host.session.currentCircuit?.lastPingRttMs },
                                    circuitPacketLossRatioProvider = { host.session.currentCircuit?.packetLossRatio },
                                    assetTelemetryProvider = host::assetPipelineTelemetrySnapshot,
                                    streamerStatsProvider = host::textureStreamerTelemetrySnapshot,
                                    networkTelemetryProvider = host::networkTelemetrySnapshot,
                                    avatarComplexityProvider = host::avatarComplexitySummarySnapshot,
                                    perfOverlayScale = hudOverlayLayout.perfOverlayScale,
                                    maxOverlayHeight = effectiveMaxHeightDp,
                                    telemetryVerbosity = telemetryVerbosity,
                                    onOpenTextureConsole = { showTextureConsoleSheet = true },
                                    mobileHealthState = mobileHealthState,
                                    onSelectDataSaverPreset = host::setCellularDataSaverPreset,
                                    onToggleThermalCoordination = host::setCellularThermalCoordinationEnabled,
                                )
                            }
                            if (showTextureConsoleSheet) {
                                TextureConsoleHostSheet(
                                    host = host,
                                    onDismiss = { showTextureConsoleSheet = false },
                                )
                            }
                        } else {
                            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.PERF_LAG)
                        }
                    }
                }
            }

            if (isOneHandedActive) {
                if (shouldShowOneHandedUtilityRail(isOneHandedActive = isOneHandedActive, imeVisible = imeVisible)) {
                    DisposableEffect(Unit) {
                        onDispose { oneHandedUtilityRailHeightPx = 0 }
                    }
                    // One-Handed Thumb-Arc Utility Rail: relocates Slot 1 essentials & Slot 2 top-end controls
                    // (Zen toggle, MCP Kill Switch, audio mute, notifications, HUD restore, and 1-tap hand swap)
                    // into a compact reachable vertical rail inward of the active thumb's movement/action stack.
                    val movementPadMeasuredWidthDp = with(density) { movementPadWidthPx.toDp() }
                    val actionClusterMeasuredWidthDp = with(density) { actionClusterWidthPx.toDp() }
                    val fallbackOuterStackWidthDp = if (!zenMode) {
                        maxOf(
                            movementPadMeasuredWidthDp,
                            actionClusterMeasuredWidthDp,
                            joystickDiameter,
                        ) + HUD_SLOT_HORIZONTAL_GUTTER
                    } else {
                        0.dp
                    }
                    val edgePadding = 12.dp + extraHudPadH
                    val solvedRail = oneHandedLayout?.utilityRailBounds
                    val railLeftPadding = when {
                        zenMode -> edgePadding

                        effectiveOneHandedMode == OneHandedHudMode.LEFT_THUMB && solvedRail != null ->
                            solvedRail.left.dp.coerceAtLeast(edgePadding)

                        effectiveOneHandedMode == OneHandedHudMode.LEFT_THUMB ->
                            edgePadding + fallbackOuterStackWidthDp

                        else -> edgePadding
                    }
                    val railRightPadding = when {
                        zenMode -> edgePadding

                        effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB && solvedRail != null ->
                            (maxWidth - solvedRail.right.dp).coerceAtLeast(edgePadding)

                        effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB ->
                            edgePadding + fallbackOuterStackWidthDp

                        else -> edgePadding
                    }
                    val railHorizontalAlignment = bottomSlots.physicalMovementPadHorizontalAlignment
                    val railMaxWidth = solvedRail?.width?.dp?.coerceAtLeast(HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH)
                        ?: HUD_ONE_HANDED_UTILITY_RAIL_DEFAULT_WIDTH
                    val effectiveBannerHeight = with(density) { topBannerHeightPx.toDp() }
                        .coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT)
                    val liveMaxRailHeight = (
                        maxHeight - hudBottomClearance - hudTopClearance - effectiveBannerHeight - HUD_SLOT_VERTICAL_GUTTER * 2
                        ).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
                    val maxRailHeight = oneHandedLayout?.maxUtilityRailHeightDp?.dp?.let { solvedMax ->
                        minOf(solvedMax.coerceAtLeast(HUD_MIN_TOUCH_TARGET), liveMaxRailHeight)
                    } ?: liveMaxRailHeight
                    val look = LocalLinkpointLook.current
                    val scriptDebugState by host.session.scriptDebugState.collectAsStateWithLifecycle()
                    val mcpKillSwitchVisible = mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged
                    val releaseKeysVisible = shouldShowReleaseKeysChip(scriptControls)
                    val railSpec = resolveOneHandedUtilityRailSpec(
                        zenMode = zenMode,
                        showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
                        mcpKillSwitchVisible = mcpKillSwitchVisible,
                        releaseKeysVisible = releaseKeysVisible,
                    )
                    val secondaryToolActive = activeTool in SECONDARY_WORLD_TOOLS ||
                        quickTouch || showRenderStats || showLagMeter || perfMonitorEnabled || miniMapState.visible || avatarPoseState.enabled || aoRuntime.enabled || (mcpStatus is McpRuntimeStatus.Running) || (rlvaEnabled && rlvaRestrictions.isNotEmpty()) || lovenseStatus.isActiveOutput
                    val demotedToolActive = hasActiveOneHandedDemotedTool(
                        activeTool = activeTool,
                        complexityXRayEnabled = complexityXRayEnabled,
                        scriptDebugHasEntries = scriptDebugState.entries.isNotEmpty(),
                        scriptDebugUnreadCount = scriptDebugState.unreadCount,
                        audioMasterMuted = audioSettings.masterMuted,
                        liveFaceActive = liveFaceState.isStreaming || liveFaceState.userRequested,
                        hasActiveBeacon = activeBeacon != null,
                        hasDiagnosticOverlays = renderDebugFilter.hasActiveDiagnosticOverlays,
                        objectBudgetXRayEnabled = objectBudgetXRayEnabled,
                    )
                    val oneHandedToolsActive = secondaryToolActive || demotedToolActive
                    val railButtonSize = topEssentialsChipMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
                    val quickChipCd = stringResource(R.string.world_hud_quick_chip)
                    val toolsChipCd = stringResource(R.string.shell_root_split_cockpit_tools)
                    val swapCd = stringResource(
                        if (effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB) {
                            R.string.world_one_handed_swap_to_left_cd
                        } else {
                            R.string.world_one_handed_swap_to_right_cd
                        },
                    )
                    Column(
                        modifier = Modifier
                            .align(bottomSlots.physicalMovementPadAlignment)
                            .absolutePadding(
                                left = railLeftPadding,
                                right = railRightPadding,
                                bottom = hudBottomClearance,
                            )
                            .widthIn(
                                min = HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH,
                                max = railMaxWidth,
                            )
                            .heightIn(max = maxRailHeight)
                            .onSizeChanged { oneHandedUtilityRailHeightPx = it.height }
                            .verticalScroll(rememberScrollState())
                            .testTag("world_one_handed_utility_rail"),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        horizontalAlignment = railHorizontalAlignment,
                    ) {
                        if (railSpec.showCoreEssentials) {
                            VoiceCockpitPill(
                                host = host,
                                onOpenControls = {
                                    openOrToggleVoiceControls(toggle = true)
                                },
                                minHeight = railButtonSize,
                                itemSpacing = topEssentialsSpacing,
                                iconOnly = true,
                            )
                            ThemedHudIconButton(
                                onClick = {
                                    selectedPick = null
                                    camControlsExpanded = false
                                    lastToolTriggerFocus = quickPrefsTriggerFocusRequester
                                    activeTool = if (activeTool == ActiveWorldTool.QUICK_PREFS) ActiveWorldTool.NONE else ActiveWorldTool.QUICK_PREFS
                                },
                                active = activeTool == ActiveWorldTool.QUICK_PREFS,
                                accent = cs.primary,
                                playInteractionSound = false,
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .focusRequester(quickPrefsTriggerFocusRequester)
                                    .semantics { contentDescription = quickChipCd }
                                    .testTag("world_quick_prefs_chip"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.System.Sliders,
                                    contentDescription = null,
                                )
                            }
                            ThemedHudIconButton(
                                onClick = {
                                    selectedPick = null
                                    camControlsExpanded = false
                                    lastToolTriggerFocus = toolsMenuTriggerFocusRequester
                                    activeTool = if (activeTool == ActiveWorldTool.TOOLS_MENU) ActiveWorldTool.NONE else ActiveWorldTool.TOOLS_MENU
                                },
                                active = oneHandedToolsActive,
                                accent = cs.tertiary,
                                playInteractionSound = false,
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .focusRequester(toolsMenuTriggerFocusRequester)
                                    .semantics { contentDescription = toolsChipCd }
                                    .testTag("world_tools_menu_chip"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = WORLD_TOOLS_MENU_ICON,
                                        contentDescription = null,
                                    )
                                    if (demotedToolActive) {
                                        ThemedSurface(
                                            role = ThemedSurfaceRole.BADGE,
                                            shape = look.badgeShape,
                                            containerColor = cs.tertiary,
                                            contentColor = cs.onTertiary,
                                            useDefaultBorder = false,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(8.dp)
                                                .testTag("world_one_handed_tools_active_indicator"),
                                        ) {}
                                    }
                                }
                            }
                        }
                        if (railSpec.showReleaseKeys) {
                            val releaseKeysCd = stringResource(R.string.world_release_keys_cd)
                            ThemedHudIconButton(
                                onClick = { releaseScriptControlsWithHaptic() },
                                active = true,
                                accent = cs.primary,
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .semantics { contentDescription = releaseKeysCd }
                                    .testTag("world_release_keys_chip"),
                            ) {
                                Icon(
                                    imageVector = WORLD_RELEASE_KEYS_ICON,
                                    contentDescription = null,
                                )
                            }
                        }
                        if (railSpec.showMcpKillSwitch) {
                            McpHudKillSwitchChip(
                                killSwitchEngaged = mcpKillSwitchEngaged,
                                pendingCount = mcpPendingApprovals.size,
                                onKillSwitch = { host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_HUD) },
                                onOpenCenter = {
                                    selectedPick = null
                                    lastToolTriggerFocus = mcpKillChipFocusRequester
                                    if (zenMode) {
                                        onToggleZen()
                                    }
                                    onOpenMoreDestination("MCP_AGENT")
                                },
                                modifier = Modifier.focusRequester(mcpKillChipFocusRequester),
                                minSize = railButtonSize,
                            )
                        }
                        if (railSpec.showZenControls) {
                            MasterAudioMuteButton(
                                muted = audioSettings.masterMuted,
                                onToggle = host::toggleMasterMute,
                                tonalFloating = true,
                                minSize = railButtonSize,
                                modifier = Modifier.testTag("world_zen_master_mute_button"),
                            )
                            NotificationBellButton(
                                host = host,
                                onClick = host::openNotificationDrawer,
                                tonalFloating = true,
                                testTagName = "world_zen_notifications_button",
                                minSize = railButtonSize,
                            )
                        }
                        if (railSpec.showRestoreControls) {
                            WorldHudRestoreControls(
                                quickPrefsOpen = activeTool == ActiveWorldTool.QUICK_PREFS,
                                quickPrefsTriggerFocusRequester = quickPrefsTriggerFocusRequester,
                                onToggleQuickPrefs = {
                                    lastToolTriggerFocus = quickPrefsTriggerFocusRequester
                                    toggleTool(ActiveWorldTool.QUICK_PREFS)
                                },
                                onRestoreAllHud = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    host.showAllHudClusters()
                                },
                                minSize = railButtonSize,
                            )
                        }
                        if (railSpec.showZenToggle) {
                            WorldZenToggleButton(
                                zenMode = zenMode,
                                hapticsEnabled = hapticsEnabled,
                                onToggleZen = onToggleZen,
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .testTag("world_zen_toggle"),
                            )
                        }
                        if (railSpec.showSwapButton) {
                            ThemedHudIconButton(
                                onClick = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    host.swapHudOneHandedSide()
                                },
                                active = false,
                                accent = cs.primary,
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .semantics { contentDescription = swapCd }
                                    .testTag("world_one_handed_swap_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.SwapHorizontal,
                                    contentDescription = null,
                                )
                            }
                        }
                    }
                }
            } else {
                // Slot 2 (Top-End): 1-tap Zen 3D toggle (plus always-reachable MCP Kill Switch chip & Zen Notification Center badge)
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                    paneContentAlignment = Alignment.TopEnd,
                    paneTestTag = "world_top_end_controls_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) { overlayMetrics ->
                    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                    val topEndBottomPadPx = with(density) {
                        LocalLinkpointDensity.current.menuItemVerticalPadding.roundToPx()
                    }
                    val topEndMeasureAndPadModifier = Modifier
                        .onSizeChanged {
                            topEndHudWidthPx = it.width
                            val measuredBottomEdgePx = (it.height - topEndBottomPadPx).coerceAtLeast(0)
                            topEndHudHeightPx = measuredBottomEdgePx
                            val sharedTopStartHeightPx = if (topEssentialsCustom || topLeadingChromeClearanceDp > 0.dp) {
                                0
                            } else {
                                topEssentialsHeightPx
                            }
                            topHudHeightPx = maxOf(sharedTopStartHeightPx, measuredBottomEdgePx)
                        }
                        .padding(
                            top = LocalLinkpointDensity.current.menuItemVerticalPadding + extraHudPadTop,
                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH,
                            bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        )
                    val topEndButtonSize = topEssentialsChipMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
                    val topEndControlsContent: @Composable () -> Unit = {
                        if (mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged) {
                            McpHudKillSwitchChip(
                                killSwitchEngaged = mcpKillSwitchEngaged,
                                pendingCount = mcpPendingApprovals.size,
                                onKillSwitch = { host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_HUD) },
                                onOpenCenter = {
                                    selectedPick = null
                                    lastToolTriggerFocus = mcpKillChipFocusRequester
                                    if (zenMode) {
                                        onToggleZen()
                                    }
                                    onOpenMoreDestination("MCP_AGENT")
                                },
                                modifier = Modifier.focusRequester(mcpKillChipFocusRequester),
                                minSize = topEndButtonSize,
                            )
                        }
                        if (zenMode) {
                            MasterAudioMuteButton(
                                muted = audioSettings.masterMuted,
                                onToggle = host::toggleMasterMute,
                                tonalFloating = true,
                                minSize = topEndButtonSize,
                                modifier = Modifier.testTag("world_zen_master_mute_button"),
                            )
                            NotificationBellButton(
                                host = host,
                                onClick = host::openNotificationDrawer,
                                tonalFloating = true,
                                testTagName = "world_zen_notifications_button",
                                minSize = topEndButtonSize,
                            )
                        }
                        if (!zenMode && !hudVisibility.showTopEssentialsBar) {
                            WorldHudRestoreControls(
                                quickPrefsOpen = activeTool == ActiveWorldTool.QUICK_PREFS,
                                quickPrefsTriggerFocusRequester = quickPrefsTriggerFocusRequester,
                                onToggleQuickPrefs = {
                                    lastToolTriggerFocus = quickPrefsTriggerFocusRequester
                                    toggleTool(ActiveWorldTool.QUICK_PREFS)
                                },
                                onRestoreAllHud = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    host.showAllHudClusters()
                                },
                                minSize = topEndButtonSize,
                            )
                        }
                        WorldZenToggleButton(
                            zenMode = zenMode,
                            hapticsEnabled = hapticsEnabled,
                            onToggleZen = onToggleZen,
                            modifier = Modifier
                                .size(topEndButtonSize)
                                .testTag("world_zen_toggle"),
                        )
                    }
                    if (overlayMetrics.isConstrained) {
                        ThemedFlowActionRow(
                            modifier = Modifier
                                .widthIn(max = overlayMetrics.paneWidthDp)
                                .then(topEndMeasureAndPadModifier)
                                .testTag("world_top_end_controls_row"),
                            horizontalSpacing = spacing,
                            verticalSpacing = spacing,
                            horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.End),
                            itemVerticalAlignment = Alignment.CenterVertically,
                            fillMaxWidth = false,
                        ) {
                            topEndControlsContent()
                        }
                    } else {
                        Row(
                            modifier = topEndMeasureAndPadModifier.testTag("world_top_end_controls_row"),
                            horizontalArrangement = Arrangement.spacedBy(spacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            topEndControlsContent()
                        }
                    }
                }
            }

            // Non-interactive safe-margin guide when adjusting a 3D HUD attachment
            if (!zenMode && effectiveCanShowHuds && hudEditLayoutMode && displayedHud != null) {
                World3dHudSafeRectGuide(hudOverlayLayout = hudOverlayLayout)
            }

            // Slot 3 banner slot & land watchdog lease prompt
            val pendingLeasePrompt by host.landWatchdog.pendingLeasePrompt.collectAsStateWithLifecycle()
            val minimapTopClearance = minimapClearance.minimapTopClearance
            val minimapBudget = minimapClearance.minimapBudget
            val topBannerLayout = minimapClearance.topBannerLayout
            val thumbDockBottomPadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = maxHeight,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
                measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
                measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
                zenMode = zenMode,
                imeVisible = imeVisible,
                oneHandedLayout = oneHandedLayout,
                measuredBannerHeight = with(density) { topBannerHeightPx.toDp() },
            )
            val bottomClusterClearance = if (zenMode || imeVisible) {
                hudBottomClearance
            } else {
                hudBottomClearance + maxOf(
                    with(density) { movementPadHeightPx.toDp() },
                    with(density) { actionClusterHeightPx.toDp() },
                )
            }
            val baseBannerTopClearance = if (zenMode) computeHudTopClearance(0.dp) else hudTopClearance
            val rawAvailableBannerHeight = maxHeight - baseBannerTopClearance - bottomClusterClearance - 8.dp
            val topBannerStartPadding = maxOf(
                topBannerLayout.startPaddingDp,
                if (rawAvailableBannerHeight < 48.dp && movementPadHeightPx > 0) {
                    64.dp
                } else {
                    12.dp
                },
            )
            val topCenterBannerIntersectsLeadingChrome = doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = maxWidth,
                centeredWidthDp = topBannerLayout.maxWidthDp,
                occupiedLeadingWidthDp = topLeadingChromeOccupiedWidthDp,
                startPaddingDp = topBannerStartPadding,
                endPaddingDp = topBannerLayout.endPaddingDp,
            )
            val bannerTopClearance = if (topCenterBannerIntersectsLeadingChrome) {
                maxOf(baseBannerTopClearance, topLeadingChromeClearanceDp + HUD_SLOT_VERTICAL_GUTTER)
            } else {
                baseBannerTopClearance
            }
            val topBannerMaxHeight = (maxHeight - bannerTopClearance - bottomClusterClearance - 8.dp).coerceAtLeast(48.dp)
            // Floating 3D Mini-Map HUD (automatically hidden while any bottom sheet or chat mini-feed is expanded).
            // Composed before WorldTopCenterBannerSlot so priority top banners (including Hud2dLayoutEditBanner's
            // Done button) stay above the minimap cluster/placeholder in Z-order and never have taps intercepted.
            if (!zenMode) {
                val minimapContentVisible = miniMapState.visible && !anyBottomSheetExpanded && !dockedTrailingDrawerActive
                if (minimapContentVisible || hud2dEditLayoutMode) {
                    val minimapFontScale = currentEffectiveFontScale()
                    val minimapLargeTypeEnabled = LocalLargeTypeEnabled.current
                    val minimapDensityTokens = LocalLinkpointLook.current.densityTokens
                    WorldHud2dClusterSlot(
                        boxScope = boxScope,
                        metrics = metrics,
                        clusterId = Hud2dClusterId.MINIMAP,
                        defaultAlignment = Alignment.TopEnd,
                        defaultModeModifierProvider = { overlayMetrics ->
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val baseEndPad = LocalLinkpointDensity.current.listSpacing + extraHudPadH
                            val endPad = maxOf(baseEndPad, sideToolbarEndClearance)
                            val startPad = if (isBookConstrained) {
                                baseEndPad
                            } else {
                                sideToolbarStartClearance
                            }
                            Modifier.padding(
                                top = minimapTopClearance,
                                start = startPad,
                                end = endPad,
                            )
                        },
                    ) { overlayMetrics ->
                        if (minimapContentVisible) {
                            val effectiveMinimapBudget = if (overlayMetrics.isConstrained) {
                                val paneBottomMargin = if (overlayMetrics.postureKind == DevicePostureKind.BOOK) {
                                    hudBottomClearance
                                } else {
                                    8.dp
                                }
                                val paneAvailableHeightDp = (
                                    overlayMetrics.paneHeightDp - minimapTopClearance - paneBottomMargin
                                    ).coerceAtLeast(0.dp)
                                computeMinimapBudget(
                                    viewportWidthDp = overlayMetrics.paneWidthDp,
                                    availableHeightDp = paneAvailableHeightDp,
                                    scale = hudOverlayLayout.minimapScale,
                                    extraHorizontalInsetDp = extraHudPadH,
                                    isPanned = miniMapState.isPanned,
                                    fontScale = minimapFontScale,
                                    largeTypeEnabled = minimapLargeTypeEnabled,
                                    densityTokens = minimapDensityTokens,
                                    sideToolbarStartClearanceDp = if (overlayMetrics.postureKind == DevicePostureKind.BOOK) 0.dp else sideToolbarStartClearance,
                                    sideToolbarEndClearanceDp = sideToolbarEndClearance,
                                )
                            } else {
                                minimapBudget
                            }
                            val effectiveCompactMinimap = if (overlayMetrics.isConstrained) {
                                overlayMetrics.paneWidthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH
                            } else {
                                isCompactMinimap
                            }
                            Box {
                                WorldMinimapHud(
                                    host = host,
                                    miniMapState = miniMapState,
                                    cameraYawFlow = renderer.cameraRig.yawFlow,
                                    rlvaEnabled = rlvaEnabled,
                                    showMinimap = !anyBottomSheetExpanded && !dockedTrailingDrawerActive,
                                    topClearance = minimapTopClearance,
                                    endPadding = 10.dp + extraHudPadH,
                                    useExternalPlacement = true,
                                    compact = effectiveCompactMinimap,
                                    widthOverride = effectiveMinimapBudget.widthDp,
                                    canvasSizeOverride = effectiveMinimapBudget.canvasSizeDp,
                                    collapsedToPill = effectiveMinimapBudget.collapsedToPill,
                                    maxHeightDp = effectiveMinimapBudget.totalHeightDp,
                                    showHintLine = effectiveMinimapBudget.showHintLine,
                                    minimapRestoreFocusRequester = toolsMenuTriggerFocusRequester,
                                    onOpenAboutLand = { onOpenMoreDestination("PARCEL") },
                                    onOpenWorldMap = onOpenWorldMap,
                                    onSelectPin = { pin -> openInspectSpatialPin(pin.id) },
                                    onLongPressDropPin = { x, y ->
                                        val liveZ = host.session.agentPosition.value?.z ?: 25f
                                        openDropSpatialPinAt(x = x, y = y, z = liveZ)
                                    },
                                )
                            }
                        } else {
                            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.MINIMAP)
                        }
                    }
                }
            }
            if (activeTopBanner != null) {
                val topBannerBoundsDp = if (
                    activeTopBanner == TopCenterBannerKind.HUD_2D_LAYOUT_EDIT &&
                    !isOneHandedActive
                ) {
                    WorldHudSlotLayout.computeTopBannerBounds(
                        viewportWidthDp = maxWidth.value,
                        viewportHeightDp = maxHeight.value,
                        hudTopClearanceDp = bannerTopClearance.value,
                        topBannerLayout = topBannerLayout,
                        measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp().value },
                        edgeMarginDp = topBannerStartPadding.value,
                    )
                } else {
                    null
                }
                WorldTopCenterBannerSlot(
                    activeTopBanner = activeTopBanner,
                    zenMode = zenMode,
                    hudTopClearance = bannerTopClearance,
                    topBannerMaxWidth = topBannerLayout.maxWidthDp,
                    topBannerStartPadding = topBannerStartPadding,
                    topBannerEndPadding = topBannerLayout.endPaddingDp,
                    topBannerMaxHeight = topBannerMaxHeight,
                    anchorAboveThumbDock = isOneHandedActive,
                    thumbDockBottomPadding = thumbDockBottomPadding,
                    active2dDragGuide = active2dDragGuide,
                    topBannerBoundsDp = topBannerBoundsDp,
                    dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                    onHeightChanged = { topBannerHeightPx = it },
                    host = host,
                    renderer = renderer,
                    wornHuds = wornHuds,
                    displayedHud = displayedHud,
                    hudScalePercent = hudScalePercent,
                    onHudScalePercentChange = { hudScalePercent = it },
                    onExitHudEditLayoutMode = { hudEditLayoutMode = false },
                    hasCustom2dHudPositions = hudOverlayLayout.hasCustomClusterPositions(active2dOrientation),
                    active2dOrientation = active2dOrientation,
                    onReset2dHudLayout = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        resetHud2dClusterPositionsWithUndo(
                            host = host,
                            ctx = ctx,
                            scope = scope,
                            snackbarHost = worldSnackbarHost,
                            orientation = active2dOrientation,
                        )
                    },
                    onExitHud2dEditLayoutMode = {
                        performHaptic(HapticEffect.CONFIRM)
                        exitHud2dEditLayoutMode()
                    },
                    onCancelDiagnosticPick = { diagnosticPickMode = false },
                    mcpStatus = mcpStatus,
                    mcpKillSwitchEngaged = mcpKillSwitchEngaged,
                    mcpPendingApprovals = mcpPendingApprovals,
                    mcpKillChipFocusRequester = mcpKillChipFocusRequester,
                    renderBackendStatus = renderBackendStatus,
                    onOpenGraphicsSettings = onOpenGraphicsSettings,
                    miniMapState = miniMapState,
                    autoPilotState = autoPilotState,
                    captureStatus = captureStatus,
                    captureInProgress = capturingPhoto || capturing360,
                    onDismissCaptureStatus = { captureStatus = null },
                    onResumeFreezeFrame = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        setFreezeFrameEnabled(false)
                    },
                    camMode = camMode,
                    camFocusTarget = camFocusTarget,
                    regionBorderGuard = regionBorderGuard,
                    vehicleAutoSlowEnabled = vehicleCockpitState.autoSlowEnabled,
                    vehicleAutoSlowTriggered = vehicleCockpitState.autoSlowTriggered,
                    onToggleVehicleAutoSlow = ::toggleVehicleAutoSlow,
                    griefPanicShield = griefPanicShield,
                    safeArrivalOverride = safeArrivalOverride,
                    griefGuardState = griefGuardState,
                    activeQuotaAlert = activeQuotaAlert,
                    onOpenGriefGuardTray = {
                        selectedPick = null
                        activeTool = ActiveWorldTool.GRIEF_GUARD_TRAY
                    },
                )
            }
            LandWatchdogLeasePromptHost(host = host, signal = pendingLeasePrompt)
        }
    }
}

@Composable
internal fun WorldComplexityXRayHudChip(
    checked: Boolean,
    minHeight: Dp,
    onToggle: () -> Unit,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val xrayCd = stringResource(R.string.world_hud_complexity_xray_cd)
    ThemedHudChip(
        label = stringResource(R.string.world_hud_complexity_xray_chip),
        icon = LinkpointIcons.System.PerformanceFps,
        checked = checked,
        accent = cs.tertiary,
        playInteractionSound = false,
        scale = scale,
        onClick = onToggle,
        modifier = Modifier
            .defaultMinSize(
                minWidth = HUD_MIN_TOUCH_TARGET,
                minHeight = minHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET),
            )
            .semantics { contentDescription = xrayCd }
            .testTag("world_complexity_xray_chip"),
    )
}

@Composable
internal fun WorldObjectBudgetXRayHudChip(
    metric: ParcelBudgetMetric,
    minHeight: Dp,
    onCycleMetric: () -> Unit,
    onDisable: () -> Unit,
    modifier: Modifier = Modifier,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val chipScaleTokens = computeHudChipScaleTokens(
        scale = scale,
        densityTokens = LocalLinkpointLook.current.densityTokens,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val metricLabel = parcelBudgetMetricLabel(metric)
    val chipCd = stringResource(R.string.world_parcel_budget_xray_chip_cd, metricLabel)
    val offCd = stringResource(R.string.world_parcel_budget_xray_off_cd)
    val effectiveMinHeight = minHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        ThemedHudChip(
            label = stringResource(R.string.world_parcel_budget_xray_chip_label, metricLabel),
            icon = LinkpointIcons.System.PerformanceFps,
            checked = true,
            accent = cs.tertiary,
            playInteractionSound = false,
            scale = scale,
            onClick = onCycleMetric,
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = effectiveMinHeight)
                .semantics { contentDescription = chipCd }
                .testTag("world_object_budget_xray_chip"),
        )
        ThemedHudIconButton(
            onClick = onDisable,
            active = true,
            accent = cs.tertiary,
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = effectiveMinHeight)
                .semantics { contentDescription = offCd }
                .testTag("world_object_budget_xray_off_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = null,
                modifier = Modifier.size(chipScaleTokens.labeledIconSize),
            )
        }
    }
}

internal val ACTIVE_BEACON_CHIP_MAX_WIDTH_COMPACT: Dp = 200.dp
internal val ACTIVE_BEACON_CHIP_MAX_WIDTH_STANDARD: Dp = 240.dp

internal data class ActiveBeaconChipDisplay(
    val label: String,
    val distanceMeters: Int?,
    val isFallbackLabel: Boolean,
)

internal fun computeActiveBeaconDistanceMeters(
    agentPosition: Vec3?,
    beaconPosition: Vec3,
): Int? {
    val agent = agentPosition ?: return null
    if (
        !agent.x.isFinite() || !agent.y.isFinite() || !agent.z.isFinite() ||
        !beaconPosition.x.isFinite() || !beaconPosition.y.isFinite() || !beaconPosition.z.isFinite()
    ) {
        return null
    }
    val dx = (beaconPosition.x - agent.x).toDouble()
    val dy = (beaconPosition.y - agent.y).toDouble()
    val dz = (beaconPosition.z - agent.z).toDouble()
    val distance = sqrt(dx * dx + dy * dy + dz * dz)
    if (!distance.isFinite()) return null
    return distance.roundToInt().coerceAtLeast(0)
}

internal fun formatActiveBeaconChipDisplay(
    beacon: WorldBeacon,
    distanceMeters: Int?,
    fallbackLabel: String,
    redactName: Boolean,
    hideLocation: Boolean,
): ActiveBeaconChipDisplay {
    val trimmedLabel = beacon.label.trim()
    val useFallback = redactName || trimmedLabel.isEmpty()
    val resolvedLabel = if (useFallback) fallbackLabel else trimmedLabel
    val resolvedDistance = if (hideLocation) null else distanceMeters?.coerceAtLeast(0)
    return ActiveBeaconChipDisplay(
        label = resolvedLabel,
        distanceMeters = resolvedDistance,
        isFallbackLabel = useFallback,
    )
}
