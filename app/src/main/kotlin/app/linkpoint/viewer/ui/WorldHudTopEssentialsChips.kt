package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.SecondLifeTime
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.ParcelVenueUiState
import app.linkpoint.viewer.clockDisplayMode
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.scriptDebugClearOnClose
import app.linkpoint.viewer.setClockDisplayMode
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HeaderSoundState
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveHeaderSoundIndicator
import app.linkpoint.viewer.ui.poser.LiveFaceHudChip
import kotlinx.coroutines.delay
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Injectable clock for the World HUD live SLT clock chip so tests can drive deterministic time. */
internal val LocalWorldHudClock = staticCompositionLocalOf<Clock> { Clock.systemDefaultZone() }

/**
 * Tracks the current [Instant] for a visible clock surface and suspends until the next minute
 * boundary so background CPU wakeups occur only while a clock composable is actually visible.
 */
@Composable
internal fun rememberLiveWorldHudClockInstant(hudClock: Clock): Instant {
    var clockNow by remember(hudClock) { mutableStateOf(hudClock.instant()) }
    LaunchedEffect(hudClock) {
        while (true) {
            clockNow = hudClock.instant()
            delay(SecondLifeTime.millisUntilNextMinute(hudClock))
        }
    }
    return clockNow
}

internal class WorldHudTopEssentialsPerfProbe {
    var chipsContentCompositions: Int = 0
    var quickPrefsChipCompositions: Int = 0
    var toolsMenuChipCompositions: Int = 0
    var activeBeaconChipCompositions: Int = 0
    var compassGuidanceChipCompositions: Int = 0
}

internal val LocalWorldHudTopEssentialsPerfProbe =
    staticCompositionLocalOf<WorldHudTopEssentialsPerfProbe?> { null }

internal fun formatWorldHudClockChipLabel(
    instant: Instant,
    clockDisplayMode: ClockDisplayMode,
    localZone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = LocaleFormatters.defaultLocale(),
): String {
    val sltFormatted = LocaleFormatters.format24HourClock(
        instant = instant,
        zoneId = SecondLifeTime.ZONE,
        locale = locale,
    )
    return when (clockDisplayMode) {
        ClockDisplayMode.LOCAL,
        ClockDisplayMode.SLT,
        -> "$sltFormatted SLT"

        ClockDisplayMode.BOTH -> {
            val localFormatted = LocaleFormatters.format24HourClock(
                instant = instant,
                zoneId = localZone,
                locale = locale,
            )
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

internal val SECONDARY_WORLD_TOOLS: Set<ActiveWorldTool> = setOf(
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
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val effectiveMinSize = maxOf(minSize, computeScaledTouchTargetDp(scale = clampedScale))
    val quickPrefsRestoreCd = stringResource(FeatureWorldToolsR.string.world_hud_quick_prefs_restore_cd)
    val restoreHudCd = stringResource(FeatureWorldToolsR.string.world_hud_restore_chip_cd)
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
        label = stringResource(FeatureWorldToolsR.string.world_hud_restore_chip),
        icon = LinkpointIcons.Action.VisibilityOn,
        active = true,
        accent = cs.primary,
        scale = clampedScale,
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
    val parcelAudioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val voice = host.session.voice
    val voiceState by voice.state.collectAsStateWithLifecycle()
    val voiceMicMuted by voice.microphoneMuted.collectAsStateWithLifecycle()
    val voiceListenOnly by voice.listenOnly.collectAsStateWithLifecycle()
    val voiceModeratorMuted by voice.moderatorMuted.collectAsStateWithLifecycle()
    val voicePttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
    val voicePttActive by voice.pttActive.collectAsStateWithLifecycle()
    val voiceActiveCallLabel by host.session.activeVoiceChannelLabel.collectAsStateWithLifecycle()
    val soundIndicator = resolveHeaderSoundIndicator(
        audioSettings = audioSettings,
        parcelAudioState = parcelAudioState,
        voiceState = voiceState,
        voiceMicMuted = voiceMicMuted,
        voiceListenOnly = voiceListenOnly,
        voiceModeratorMuted = voiceModeratorMuted,
        voicePttEnabled = voicePttEnabled,
        voicePttActive = voicePttActive,
        activeCallLabel = voiceActiveCallLabel,
    )
    val clockDisplayMode by host.clockDisplayMode.collectAsStateWithLifecycle()
    val hudClock = LocalWorldHudClock.current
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
            clockDisplayMode = clockDisplayMode,
            availableTopStartWidthDp = topStartAvailableWidth,
            chipSpacingDp = topEssentialsSpacing,
        )
        // Script-captured controls need an escape control even when the user has scrolled
        // the regular HUD actions to the opposite end of the strip.
        val pinReleaseKeys = !vertical && singleRowTopEssentials && shouldShowReleaseKeysChip(scriptControls)
        val chipsContent: @Composable () -> Unit = {
            LocalWorldHudTopEssentialsPerfProbe.current?.let { it.chipsContentCompositions++ }
            for (defaultChip in defaultTopEssentialsChips(isTabletViewport = isTabletViewport)) {
                when (defaultChip) {
                    DefaultTopEssentialsChip.SOUND -> {
                        val soundAccent = when (soundIndicator.state) {
                            HeaderSoundState.ERROR, HeaderSoundState.MASTER_MUTED -> cs.error
                            HeaderSoundState.VOICE_LIVE -> cs.tertiary
                            HeaderSoundState.MUSIC_ACTIVE -> cs.primary
                            HeaderSoundState.IDLE -> cs.primary
                        }
                        ThemedHudChip(
                            label = stringResource(FeatureWorldToolsR.string.shell_login_sound),
                            icon = soundIndicator.icon,
                            active = soundIndicator.state != HeaderSoundState.IDLE,
                            checked = activeTool == ActiveWorldTool.VOICE_MIXER,
                            accent = soundAccent,
                            // ui-audio-quiet: voice mixer sheet emits modal transition audio
                            playInteractionSound = false,
                            scale = topEssentialsScale,
                            onClick = {
                                openOrToggleVoiceControls(toggle = true)
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = topEssentialsChipMinHeight)
                                .testTag(DefaultTopEssentialsChip.SOUND.testTag),
                        )
                    }

                    DefaultTopEssentialsChip.QUICK_PREFS -> {
                        LocalWorldHudTopEssentialsPerfProbe.current?.let { it.quickPrefsChipCompositions++ }
                        ThemedHudChip(
                            label = stringResource(FeatureWorldToolsR.string.world_hud_quick_chip),
                            icon = LinkpointIcons.System.Sliders,
                            checked = activeTool == ActiveWorldTool.QUICK_PREFS,
                            accent = cs.primary,
                            // ui-audio-quiet: quick prefs tool drawer emits transition audio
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
                        LocalWorldHudTopEssentialsPerfProbe.current?.let { it.toolsMenuChipCompositions++ }
                        ThemedHudChip(
                            label = stringResource(FeatureWorldToolsR.string.shell_root_split_cockpit_tools),
                            icon = WORLD_TOOLS_MENU_ICON,
                            checked = secondaryToolActive,
                            accent = cs.tertiary,
                            // ui-audio-quiet: tools menu drawer emits transition audio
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
                        WorldHudSltClockChip(
                            hudClock = hudClock,
                            clockDisplayMode = clockDisplayMode,
                            topEssentialsScale = topEssentialsScale,
                            topEssentialsChipMinHeight = topEssentialsChipMinHeight,
                        )
                    }
                }
            }
            if (shouldShowVenueProfileHudChip(venueProfileState, activeTool)) {
                val venueActive = activeTool == ActiveWorldTool.VENUE_PROFILE ||
                    venueProfileState.isProfileApplied ||
                    (venueProfileState.savedProfile != null && venueProfileState.savedProfile?.paused != true)
                val venueChipCd = stringResource(FeatureWorldToolsR.string.world_hud_venue_chip_cd)
                ThemedHudChip(
                    label = stringResource(FeatureWorldToolsR.string.world_hud_venue_chip),
                    icon = LinkpointIcons.World.LandmarkPin,
                    checked = venueActive,
                    accent = cs.primary,
                    // ui-audio-quiet: venue profile sheet emits transition audio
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
                    label = stringResource(FeatureWorldToolsR.string.world_command_palette_chip_label),
                    icon = LinkpointIcons.Action.Search,
                    checked = true,
                    accent = cs.primary,
                    // ui-audio-quiet: closing command palette emits tool transition audio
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
                val targetsChipCd = stringResource(FeatureWorldToolsR.string.world_hud_targets_chip_cd)
                ThemedHudChip(
                    label = stringResource(FeatureWorldToolsR.string.world_hud_targets_chip),
                    icon = LinkpointIcons.World.TargetCrosshair,
                    checked = true,
                    accent = cs.primary,
                    // ui-audio-quiet: closing target picker emits tool transition audio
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
                val theaterModeCd = stringResource(FeatureWorldToolsR.string.world_theater_mode_cd)
                ThemedHudChip(
                    label = stringResource(FeatureWorldToolsR.string.world_theater_mode_chip),
                    icon = LinkpointIcons.Media.ParcelStream,
                    checked = externalPresentationState.isPresentingExternally,
                    accent = cs.primary,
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
            WorldHudXrAndGyroChips(
                topEssentialsScale = topEssentialsScale,
                topEssentialsChipMinHeight = topEssentialsChipMinHeight,
            )
            if (shouldShowReleaseKeysChip(scriptControls)) {
                if (!pinReleaseKeys) {
                    WorldHudReleaseKeysControl(
                        compact = false,
                        topEssentialsScale = topEssentialsScale,
                        topEssentialsChipMinHeight = topEssentialsChipMinHeight,
                        clampedScale = topEssentialsChipScaleTokens.clampedScale,
                    )
                }
            }
            val beacon = activeBeacon
            val hideWayfindingLocation = remember(rlvaEnabled, rlvaRestrictions, privacyShield) {
                privacyShield.effectiveHideLocation(
                    rlvaHidesLocation = rlvaEnabled && !host.session.rlva.canShowLocation(),
                )
            }
            if (beacon != null) {
                WorldActiveBeaconHudChip(
                    host = host,
                    beacon = beacon,
                    redactBeaconName = privacyShield.isActive || (rlvaEnabled && !allowAvatarNames),
                    hideWayfindingLocation = hideWayfindingLocation,
                    isCompactPane = isCompactPane,
                    topStartAvailableWidth = topStartAvailableWidth,
                    minHeight = topEssentialsChipMinHeight,
                    scale = topEssentialsScale,
                )
            }
            WorldCompassGuidanceHudChip(
                host = host,
                hasActiveBeacon = beacon != null,
                hideWayfindingLocation = hideWayfindingLocation,
                minHeight = topEssentialsChipMinHeight,
                scale = topEssentialsScale,
                onPerformHaptic = performHaptic,
            )
            if (renderDebugFilter.hasActiveDiagnosticOverlays) {
                val clearOverlaysCd = stringResource(FeatureWorldToolsR.string.world_clear_overlays_cd)
                ThemedHudChip(
                    label = stringResource(FeatureWorldToolsR.string.world_clear_overlays_chip),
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
            WorldHudTopEssentialsSingleRow(
                topEssentialsSpacing = topEssentialsSpacing,
                topEssentialsChipMinHeight = topEssentialsChipMinHeight,
                pinnedLeadingContent = if (pinReleaseKeys) {
                    {
                        WorldHudReleaseKeysControl(
                            compact = true,
                            topEssentialsScale = topEssentialsScale,
                            topEssentialsChipMinHeight = topEssentialsChipMinHeight,
                            clampedScale = topEssentialsChipScaleTokens.clampedScale,
                        )
                    }
                } else {
                    null
                },
                chipsContent = chipsContent,
            )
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
private fun WorldScreenState.WorldHudReleaseKeysControl(
    compact: Boolean,
    topEssentialsScale: Float,
    topEssentialsChipMinHeight: Dp,
    clampedScale: Float,
) {
    val cs = MaterialTheme.colorScheme
    val releaseKeysCd = stringResource(FeatureWorldToolsR.string.world_release_keys_cd)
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
                modifier = Modifier.size((24f * clampedScale).dp),
            )
        }
    } else {
        ThemedHudChip(
            label = stringResource(FeatureWorldToolsR.string.world_release_keys_chip),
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

@Composable
private fun WorldScreenState.WorldHudSltClockChip(
    hudClock: Clock,
    clockDisplayMode: ClockDisplayMode,
    topEssentialsScale: Float,
    topEssentialsChipMinHeight: Dp,
) {
    val cs = MaterialTheme.colorScheme
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val clockNow = rememberLiveWorldHudClockInstant(hudClock)
    val sltTimeText = LocaleFormatters.format24HourClock(
        instant = clockNow,
        zoneId = SecondLifeTime.ZONE,
        locale = activeLocale,
    )
    val localTimeText = LocaleFormatters.format24HourClock(
        instant = clockNow,
        zoneId = hudClock.zone,
        locale = activeLocale,
    )
    val clockLabel = formatWorldHudClockChipLabel(
        instant = clockNow,
        clockDisplayMode = clockDisplayMode,
        localZone = hudClock.zone,
        locale = activeLocale,
    )
    val clockCd = stringResource(FeatureWorldToolsR.string.world_hud_slt_clock_cd, sltTimeText, localTimeText)
    ThemedHudChip(
        label = clockLabel,
        checked = clockDisplayMode != ClockDisplayMode.LOCAL,
        accent = cs.primary,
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

@Composable
private fun WorldScreenState.WorldHudXrAndGyroChips(
    topEssentialsScale: Float,
    topEssentialsChipMinHeight: Dp,
) {
    val cs = MaterialTheme.colorScheme
    if (stereoEnabled) {
        ThemedHudChip(
            label = stringResource(FeatureWorldToolsR.string.world_hud_recenter_xr_chip),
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
                    FeatureWorldToolsR.string.world_xr_head_track_off
                } else {
                    FeatureWorldToolsR.string.world_xr_head_track_on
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
            label = stringResource(FeatureWorldToolsR.string.world_hud_exit_stereo_chip),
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
            label = stringResource(FeatureWorldToolsR.string.world_gyro_recenter_chip),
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
            label = stringResource(FeatureWorldToolsR.string.phototools_gyro_viewfinder),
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
                label = stringResource(FeatureWorldToolsR.string.phototools_gyro_recenter),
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
                        FeatureWorldToolsR.string.phototools_gyro_locked
                    } else {
                        FeatureWorldToolsR.string.phototools_gyro_lock_framing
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
                        FeatureWorldToolsR.string.phototools_action_saving
                    } else {
                        FeatureWorldToolsR.string.phototools_gyro_shutter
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
}

@Composable
private fun WorldHudTopEssentialsSingleRow(
    topEssentialsSpacing: Dp,
    topEssentialsChipMinHeight: Dp,
    pinnedLeadingContent: (@Composable () -> Unit)?,
    chipsContent: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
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
        pinnedLeadingContent?.invoke()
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
}

@Composable
internal fun WorldComplexityXRayHudChip(
    checked: Boolean,
    minHeight: Dp,
    onToggle: () -> Unit,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val xrayCd = stringResource(FeatureWorldToolsR.string.world_hud_complexity_xray_cd)
    ThemedHudChip(
        label = stringResource(FeatureWorldToolsR.string.world_hud_complexity_xray_chip),
        icon = LinkpointIcons.System.PerformanceFps,
        checked = checked,
        accent = cs.tertiary,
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
    val performUiAudio = rememberUiAudioPerformer()
    val chipScaleTokens = computeHudChipScaleTokens(
        scale = scale,
        densityTokens = LocalLinkpointLook.current.densityTokens,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val metricLabel = parcelBudgetMetricLabel(metric)
    val chipCd = stringResource(FeatureWorldToolsR.string.world_parcel_budget_xray_chip_cd, metricLabel)
    val offCd = stringResource(FeatureWorldToolsR.string.world_parcel_budget_xray_off_cd)
    val effectiveMinHeight = minHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        ThemedHudChip(
            label = stringResource(FeatureWorldToolsR.string.world_parcel_budget_xray_chip_label, metricLabel),
            icon = LinkpointIcons.System.PerformanceFps,
            active = true,
            accent = cs.tertiary,
            // ui-audio-quiet: object budget X-Ray chip audio is tracked separately
            playInteractionSound = false,
            scale = scale,
            onClick = {
                performUiAudio(UiInteractionSound.SELECTION_TICK)
                onCycleMetric()
            },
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
