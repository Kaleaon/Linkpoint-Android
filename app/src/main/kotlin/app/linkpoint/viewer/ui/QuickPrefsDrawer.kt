package app.linkpoint.viewer.ui

import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.feature.settings.R as SettingsR
import app.linkpoint.viewer.uistate.R as UiStateR
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.Sky
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundCategory
import app.linkpoint.viewer.avatarGroupTitleMode
import app.linkpoint.viewer.avatarNameplateMode
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.QuickPrefsLayoutSettings
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.data.alwaysShowFriends
import app.linkpoint.viewer.data.autoResponseEnabled
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.disableCameraConstraints
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.handheldGyroEnabled
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.data.soundRadarMode
import app.linkpoint.viewer.data.spokenReadoutEnabled
import app.linkpoint.viewer.data.uiInteractionSoundsOn
import app.linkpoint.viewer.data.uiSoundsOn
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.resetQuickPrefsLayoutSettings
import app.linkpoint.viewer.setAvatarGroupTitleMode
import app.linkpoint.viewer.setAvatarNameplateMode
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PoseStandControlCard
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetDialog
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.updateQuickPrefsLayoutSettings
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact, theme-adapted in-world **Quick-Prefs** sheet (inspired by Firestorm Quick Preferences),
 * directly accessible from the World HUD cockpit bar without duplicating movement, flight, hover,
 * or camera controls owned by the thumb-zone HUD and Cam bottom sheet.
 */
@Composable
fun QuickPrefsDrawer(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    hasGyroSensor: Boolean = true,
    stereoEnabled: Boolean = false,
    onRecenterGyro: () -> Unit = {},
    onOpenHudLayoutSettings: () -> Unit = {},
    onOpenAvatarRenderSettings: () -> Unit = {},
    onEdit2dHudLayout: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val hudOverlayLayout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
    val handheldGyroEnabled by host.handheldGyroEnabled.collectAsStateWithLifecycle()
    val disableCameraConstraints by host.disableCameraConstraints.collectAsStateWithLifecycle()
    val drawDistance by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val maxComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()
    val alwaysShowFriends by host.alwaysShowFriends.collectAsStateWithLifecycle()
    val avatarOverrides by host.avatarOverrides.collectAsStateWithLifecycle()
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
    val controlCap = runtimePolicy.capabilities
    val activeGovernorBudget = runtimePolicy.governorBudget
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val showHoverText by host.showHoverText.collectAsStateWithLifecycle()
    val avatarNameplateMode by host.avatarNameplateMode.collectAsStateWithLifecycle()
    val avatarGroupTitleMode by host.avatarGroupTitleMode.collectAsStateWithLifecycle()
    val showPropertyLines by host.showPropertyLines.collectAsStateWithLifecycle()
    val showLandOwners by host.showLandOwners.collectAsStateWithLifecycle()
    val banLineMode by host.banLineMode.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val renderDebugFilter by host.renderDebugFilter.collectAsStateWithLifecycle()
    val developerModeEnabled by host.developerModeEnabled.collectAsStateWithLifecycle()
    val presenceCfg by host.session.presenceConfig.collectAsStateWithLifecycle()
    val phototoolsSky by host.phototoolsSkyState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val rlvaCanAlwaysRun = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canAlwaysRun()
    }
    var showMyEnvironments by remember { mutableStateOf(false) }
    val audioCfg by host.audioSettings.collectAsStateWithLifecycle()
    val quickPrefsLayout by host.quickPrefsLayoutSettings.collectAsStateWithLifecycle()
    val normalizedLayout = remember(quickPrefsLayout) {
        quickPrefsLayout.normalized(QuickPrefsCatalog.validPrefKeys)
    }
    var isEditMode by rememberSaveable { mutableStateOf(false) }
    var showAddSettingSheet by remember { mutableStateOf(false) }
    var editingPinnedControl by remember { mutableStateOf<QuickPrefsPinnedControl?>(null) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var showSoundSheet by rememberSaveable { mutableStateOf(false) }
    var lookAtExpanded by rememberSaveable { mutableStateOf(false) }
    var audioChimesExpanded by rememberSaveable { mutableStateOf(false) }
    var skyPresetsExpanded by rememberSaveable { mutableStateOf(false) }
    var graphicsAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
    var cameraMotionExpanded by rememberSaveable { mutableStateOf(false) }
    var touchInputExpanded by rememberSaveable { mutableStateOf(false) }
    var labelsExpanded by rememberSaveable { mutableStateOf(false) }
    var parcelExpanded by rememberSaveable { mutableStateOf(false) }
    var beaconsExpanded by rememberSaveable { mutableStateOf(false) }
    var localCollapsed by rememberSaveable { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }

    ThemedToolPanel(
        title = stringResource(R.string.world_quick_prefs_panel_title),
        subtitle = if (isEditMode) {
            pluralStringResource(R.plurals.world_quick_prefs_edit_subtitle, normalizedLayout.pinnedControls.size, normalizedLayout.pinnedControls.size)
        } else {
            stringResource(R.string.world_quick_prefs_subtitle)
        },
        accentColor = cs.primary,
        onClose = onClose,
        showBody = !collapsed,
        headerActions = {
            if (isEditMode) {
                ThemedButton(
                    onClick = { showResetConfirmDialog = true },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("quick_prefs_edit_reset_button"),
                ) {
                    Text(stringResource(WorldToolsR.string.world_quick_prefs_edit_reset))
                }
                Spacer(Modifier.width(4.dp))
                ThemedButton(
                    onClick = { isEditMode = false },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("quick_prefs_edit_done_button"),
                ) {
                    Text(stringResource(R.string.world_quick_prefs_edit_done))
                }
            } else {
                ThemedIconButton(
                    onClick = {
                        if (collapsed) {
                            toggleCollapsed()
                        }
                        isEditMode = true
                    },
                    minSize = 48.dp,
                    modifier = Modifier.testTag("quick_prefs_edit_mode_toggle"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(R.string.world_quick_prefs_edit_button_cd),
                    )
                }
                ThemedToolPanelCollapseButton(
                    collapsed = collapsed,
                    onToggle = toggleCollapsed,
                    testTag = "quick_prefs_collapse_toggle",
                )
            }
        },
        scrollableBody = true,
        embeddedInSheet = embeddedInSheet,
        playCloseSound = false,
        modifier = modifier.testTag("world_quick_prefs_drawer"),
    ) {
        if (isEditMode) {
            QuickPrefsEditModeContent(
                layout = normalizedLayout,
                onMovePinnedUp = { id -> host.updateQuickPrefsLayoutSettings { it.movePinnedUp(id) } },
                onMovePinnedDown = { id -> host.updateQuickPrefsLayoutSettings { it.movePinnedDown(id) } },
                onEditPinned = { pinned -> editingPinnedControl = pinned },
                onRemovePinned = { id -> host.updateQuickPrefsLayoutSettings { it.unpinControl(id) } },
                onOpenAddSetting = { showAddSettingSheet = true },
                onMoveSectionUp = { sectionId -> host.updateQuickPrefsLayoutSettings { it.moveSectionUp(sectionId) } },
                onMoveSectionDown = { sectionId -> host.updateQuickPrefsLayoutSettings { it.moveSectionDown(sectionId) } },
                onToggleSectionHidden = { sectionId -> host.updateQuickPrefsLayoutSettings { it.toggleSectionHidden(sectionId) } },
            )
        } else {
            val visibleSections = normalizedLayout.visibleSectionOrder().filter { sectionId ->
                sectionId != QuickPrefsLayoutSettings.SECTION_BEACONS ||
                    developerModeEnabled ||
                    renderDebugFilter.hasActiveDiagnosticOverlays
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (normalizedLayout.pinnedControls.isNotEmpty()) {
                    PinnedQuickPrefsSection(
                        host = host,
                        pinnedControls = normalizedLayout.pinnedControls,
                    )
                    if (visibleSections.isNotEmpty()) {
                        ThemedHorizontalDivider()
                    }
                }

                if (normalizedLayout.pinnedControls.isEmpty() && visibleSections.isEmpty()) {
                    Text(
                        text = stringResource(R.string.world_quick_prefs_empty_hidden_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("quick_prefs_all_hidden_hint"),
                    )
                    ThemedButton(
                        onClick = { isEditMode = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("quick_prefs_empty_enter_edit"),
                    ) {
                        Text(stringResource(R.string.world_quick_prefs_edit_button))
                    }
                }

                visibleSections.forEachIndexed { index, sectionId ->
                    if (index > 0) {
                        ThemedHorizontalDivider()
                    }
                    when (sectionId) {
                        QuickPrefsLayoutSettings.SECTION_QUICK_ROUTINES -> {
                            // Curated on-device Quick Routines strip
                            QuickRoutinesSection(host = host)
                        }

                        QuickPrefsLayoutSettings.SECTION_POSE_STAND -> {
                            // Built-in client-side Pose Stand
                            ThemedSectionTitle(stringResource(R.string.world_pose_stand_title))
                            PoseStandControlCard(
                                host = host,
                                tagPrefix = "quick_prefs",
                                showAutoStandToggle = false,
                            )
                        }

                        QuickPrefsLayoutSettings.SECTION_PRIVACY -> {
                            // Unified Privacy Shield one-tap toggle
                            ThemedSectionTitle(stringResource(R.string.world_quick_prefs_privacy_section))
                            ThemedSwitchRow(
                                title = stringResource(WorldToolsR.string.world_quick_prefs_privacy_shield_title),
                                summary = if (privacyShield.screenRecordingActive) {
                                    stringResource(WorldToolsR.string.world_quick_prefs_privacy_shield_recording_summary)
                                } else {
                                    stringResource(R.string.world_quick_prefs_privacy_shield_summary)
                                },
                                checked = privacyShield.isActive,
                                enabled = !privacyShield.screenRecordingActive,
                                onCheckedChange = host::setPrivacyShieldManualEnabled,
                                modifier = Modifier.testTag("quick_prefs_privacy_shield"),
                            )
                            ThemedAccordionSection(
                                title = stringResource(R.string.world_quick_prefs_lookat_privacy_section),
                                icon = LinkpointIcons.System.PermissionsShield,
                                expanded = lookAtExpanded,
                                onToggle = { lookAtExpanded = !lookAtExpanded },
                                modifier = Modifier.testTag("quick_prefs_accordion_lookat_privacy"),
                            ) {
                                QuickPrefsLookAtPrivacySection(host = host)
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_PRESENCE -> {
                            // Presence quick bar
                            ThemedSectionTitle(stringResource(UiComponentsR.string.automation_step_presence))
                            val presenceEntries = PresenceStatus.entries.map { status ->
                                SubViewEntry(
                                    id = status.name.lowercase(),
                                    label = status.localizedShortLabel(),
                                )
                            }
                            ThemedSegmentedSubViewBar(
                                entries = presenceEntries,
                                selectedId = presenceCfg.status.name.lowercase(),
                                onSelect = { id ->
                                    PresenceStatus.entries.firstOrNull { it.name.lowercase() == id }?.let(host::setPresenceStatus)
                                },
                                compact = true,
                                hideOnLcars = false,
                                testTagProvider = { entry -> "quick_prefs_presence_${entry.id}" },
                            )
                            ThemedChip(
                                selected = presenceCfg.autoResponseEnabled,
                                onClick = { host.setAutoResponseEnabled(!presenceCfg.autoResponseEnabled) },
                                label = { Text(stringResource(R.string.world_quick_prefs_presence_auto_response)) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("quick_prefs_presence_auto_response"),
                            )
                        }

                        QuickPrefsLayoutSettings.SECTION_AUDIO -> {
                            // Audio & Chimes quick mute controls + unified Sound sheet shortcut
                            ThemedSectionTitle(stringResource(R.string.world_quick_prefs_audio_section))
                            ThemedButton(
                                onClick = { showSoundSheet = true },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("quick_prefs_open_sound_sheet"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Media.VolumeOn,
                                    contentDescription = null,
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                                Text(stringResource(R.string.shell_login_sound))
                            }
                            ThemedSwitchRow(
                                title = stringResource(WorldToolsR.string.world_quick_prefs_audio_master_mute),
                                checked = audioCfg.masterMuted,
                                onCheckedChange = { muted -> host.setAudio { it.copy(masterMuted = muted) } },
                                invertAudioCue = true,
                                modifier = Modifier.testTag("quick_prefs_audio_master_mute"),
                            )
                            ThemedAccordionSection(
                                title = stringResource(R.string.world_quick_prefs_audio_chimes_radar_section),
                                icon = if (audioCfg.uiSoundsOn) LinkpointIcons.Media.VolumeOn else LinkpointIcons.Media.VolumeMuted,
                                expanded = audioChimesExpanded,
                                onToggle = { audioChimesExpanded = !audioChimesExpanded },
                                modifier = Modifier.testTag("quick_prefs_accordion_audio_chimes"),
                            ) {
                                SoundRadarModeSelector(
                                    selectedMode = audioCfg.soundRadarMode,
                                    onSelectMode = { mode -> host.setAudio { it.copy(soundRadarMode = mode) } },
                                    tagPrefix = "quick_prefs_sound_radar",
                                    showSummary = false,
                                )
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.world_quick_prefs_audio_ui_chimes),
                                    checked = audioCfg.uiSoundsOn,
                                    onCheckedChange = { enabled -> host.setAudio { it.copy(uiSoundsOn = enabled) } },
                                    modifier = Modifier.testTag("quick_prefs_audio_ui_chimes"),
                                )
                                ThemedSwitchRow(
                                    title = stringResource(R.string.sound_ui_interaction_cues_title),
                                    summary = stringResource(R.string.sound_ui_interaction_cues_summary),
                                    checked = audioCfg.uiInteractionSoundsOn,
                                    enabled = audioCfg.effectiveUiOn,
                                    onCheckedChange = { enabled -> host.setAudio { it.copy(uiInteractionSoundsOn = enabled) } },
                                    modifier = Modifier.testTag("quick_prefs_audio_ui_interaction"),
                                )
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.world_quick_prefs_audio_spoken_readout),
                                    summary = stringResource(R.string.world_quick_prefs_audio_spoken_readout_summary),
                                    checked = audioCfg.spokenReadoutEnabled,
                                    onCheckedChange = { enabled -> host.setAudio { it.copy(spokenReadoutEnabled = enabled) } },
                                    modifier = Modifier.testTag("quick_prefs_audio_spoken_readout"),
                                )
                                ThemedFlowActionRow(
                                    horizontalSpacing = 6.dp,
                                ) {
                                    val quickAudioCategories = listOf(
                                        Triple(UiSoundCategory.CHAT, R.string.world_quick_prefs_audio_chat, "chat"),
                                        Triple(UiSoundCategory.IM_AND_GROUPS, R.string.world_quick_prefs_audio_im_groups, "im_groups"),
                                        Triple(UiSoundCategory.INVENTORY_AND_COMMERCE, R.string.world_quick_prefs_audio_offers, "inventory_commerce"),
                                        Triple(UiSoundCategory.WORLD_EVENTS, R.string.world_quick_prefs_audio_world, "world_events"),
                                        Triple(UiSoundCategory.CAMERA_AND_UI, R.string.world_quick_prefs_audio_camera, "camera_ui"),
                                    )
                                    for ((category, labelRes, tagSuffix) in quickAudioCategories) {
                                        val categoryEnabled = audioCfg.isCategoryEnabled(category)
                                        ThemedChip(
                                            selected = categoryEnabled && audioCfg.uiSoundsOn,
                                            enabled = audioCfg.uiSoundsOn,
                                            onClick = { host.setAudio { it.withCategoryEnabled(category, !categoryEnabled) } },
                                            label = { Text(stringResource(labelRes)) },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("quick_prefs_audio_$tagSuffix"),
                                        )
                                    }
                                }
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_SKY_LIGHTING -> {
                            // EEP Sky Quick Presets
                            val skySummary = if (phototoolsSky.activeAssetId != null) {
                                phototoolsSky.activePreset
                            } else {
                                stringResource(skyPresetLabelRes(phototoolsSky.activePreset))
                            }
                            ThemedAccordionSection(
                                title = stringResource(R.string.world_quick_prefs_sky_lighting),
                                icon = LinkpointIcons.World.EnvironmentSun,
                                summary = skySummary,
                                expanded = skyPresetsExpanded,
                                onToggle = { skyPresetsExpanded = !skyPresetsExpanded },
                                modifier = Modifier.testTag("quick_prefs_accordion_sky_presets"),
                            ) {
                                if (envLockedByRlva) {
                                    Text(
                                        text = stringResource(UiComponentsR.string.world_phototools_sky_env_locked_rlva),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.tertiary,
                                        modifier = Modifier.testTag("quick_prefs_rlva_env_locked"),
                                    )
                                }
                                val quickSkyPresets = remember {
                                    listOf("Region", "Midday", "Golden Hour", "Portrait", "Sunset", "Midnight")
                                }
                                val myEnvironmentsLabel = if (phototoolsSky.activeAssetId != null) {
                                    phototoolsSky.activePreset
                                } else {
                                    stringResource(WorldToolsR.string.phototools_action_my_environments)
                                }
                                val skyPresetEntries = buildList {
                                    add(SubViewEntry(id = "my_environments", label = myEnvironmentsLabel))
                                    for (preset in quickSkyPresets) {
                                        add(
                                            SubViewEntry(
                                                id = preset.lowercase().replace(' ', '_'),
                                                label = stringResource(skyPresetLabelRes(preset)),
                                            ),
                                        )
                                    }
                                }
                                val selectedSkyId = if (phototoolsSky.activeAssetId != null) {
                                    "my_environments"
                                } else {
                                    phototoolsSky.activePreset.lowercase().replace(' ', '_')
                                }
                                ThemedSegmentedSubViewBar(
                                    entries = skyPresetEntries,
                                    selectedId = selectedSkyId,
                                    onSelect = { id ->
                                        if (!envLockedByRlva) {
                                            if (id == "my_environments") {
                                                showMyEnvironments = true
                                            } else {
                                                quickSkyPresets.firstOrNull { it.lowercase().replace(' ', '_') == id }?.let { preset ->
                                                    applyQuickSkyPreset(host, preset)
                                                }
                                            }
                                        }
                                    },
                                    compact = true,
                                    hideOnLcars = false,
                                    enabledProvider = { !envLockedByRlva },
                                    testTagProvider = { entry ->
                                        if (entry.id == "my_environments") {
                                            "quick_prefs_my_environments"
                                        } else {
                                            "quick_prefs_sky_${entry.id}"
                                        }
                                    },
                                )
                            }
                            if (showMyEnvironments) {
                                MyEnvironmentsPickerSheet(
                                    host = host,
                                    onDismiss = { showMyEnvironments = false },
                                )
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_GRAPHICS_PERF -> {
                            // Graphics & Performance Sliders (Draw Distance stays pinned; advanced controls collapse)
                            ThemedSectionTitle(stringResource(R.string.world_quick_prefs_graphics_perf))
                            val effectiveDrawDistance = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
                                userDrawDistanceMeters = drawDistance,
                                drawDistanceScale = activeGovernorBudget.drawDistanceScale,
                            )
                            val drawDistanceScaledDown = effectiveDrawDistance < drawDistance - 0.5f
                            val drawDistanceBadgeLabel = controlCap.sliderGovernorBadgeKey(drawDistanceScaledDown)?.localizedLabel()
                            val drawDistanceEffectiveLabel = if (drawDistanceBadgeLabel != null) {
                                stringResource(
                                    WorldToolsR.string.settings_graphics_slider_effective_value,
                                    "${drawDistance.roundToInt()} m",
                                    "${effectiveDrawDistance.roundToInt()} m",
                                )
                            } else {
                                null
                            }
                            ThemedLabeledSlider(
                                label = stringResource(WorldToolsR.string.settings_graphics_draw_distance_label),
                                value = drawDistance,
                                onValueChange = { host.setDrawDistanceMeters(it) },
                                valueRange = RenderSettingBounds.MIN_DRAW_DISTANCE_METERS..RenderSettingBounds.MAX_DRAW_DISTANCE_METERS,
                                unit = SliderValueUnit.METERS,
                                valueFormatter = { value ->
                                    if (abs(value - drawDistance) < 0.5f && drawDistanceEffectiveLabel != null) {
                                        drawDistanceEffectiveLabel
                                    } else {
                                        "${value.roundToInt()} m"
                                    }
                                },
                                titleAccessory = drawDistanceBadgeLabel?.let { badgeLabel ->
                                    {
                                        BackendCapabilityBadge(
                                            label = badgeLabel,
                                            modifier = Modifier.testTag("quick_prefs_draw_distance_governor_badge"),
                                            mergeSemantics = true,
                                        )
                                    }
                                },
                                sliderModifier = Modifier.testTag("quick_prefs_draw_distance"),
                            )
                            val activeLocale = LocalConfiguration.current.locales.get(0)
                                ?: LocaleFormatters.defaultLocale()
                            val unlimitedArcLabel = stringResource(
                                WorldToolsR.string.settings_graphics_max_non_impostor_avatars_unlimited,
                            )
                            val clampedMaxComplexity = RenderSettingBounds.clampMaxAvatarComplexity(maxComplexity)
                            val effectiveMaxComplexity = controlCap.effectiveMaxAvatarComplexity(
                                rawMaxAvatarComplexity = clampedMaxComplexity,
                                avatarComplexityScale = runtimePolicy.governorBudget.avatarComplexityScale,
                            )
                            val maxComplexityCapped = controlCap.isMaxAvatarComplexityCapped(
                                rawMaxAvatarComplexity = clampedMaxComplexity,
                                effectiveMaxAvatarComplexity = effectiveMaxComplexity,
                            )
                            val maxComplexityBadgeLabel = controlCap.sliderGovernorBadgeKey(maxComplexityCapped)?.localizedLabel()
                            val liveTargetFps = runtimePolicy.vsyncDecision.targetFps.roundToInt()
                            val effectiveArcSummary = formatMaxAvatarComplexityCompactLabel(
                                limit = effectiveMaxComplexity,
                                unlimitedLabel = unlimitedArcLabel,
                                locale = activeLocale,
                            )
                            val liveFpsSummary = stringResource(SettingsR.string.settings_graphics_fps_value, liveTargetFps)
                            ThemedAccordionSection(
                                title = stringResource(R.string.world_quick_prefs_graphics_advanced_section),
                                icon = LinkpointIcons.System.Sliders,
                                summary = "$effectiveArcSummary · $liveFpsSummary",
                                expanded = graphicsAdvancedExpanded,
                                onToggle = { graphicsAdvancedExpanded = !graphicsAdvancedExpanded },
                                modifier = Modifier.testTag("quick_prefs_accordion_graphics_advanced"),
                            ) {
                                val effectiveComplexityReadout = if (maxComplexityCapped) {
                                    stringResource(
                                        WorldToolsR.string.settings_graphics_slider_effective_value,
                                        formatMaxAvatarComplexityCompactLabel(
                                            limit = clampedMaxComplexity,
                                            unlimitedLabel = unlimitedArcLabel,
                                            locale = activeLocale,
                                        ),
                                        effectiveArcSummary,
                                    )
                                } else {
                                    null
                                }
                                ThemedLabeledSlider(
                                    label = stringResource(WorldToolsR.string.world_quick_prefs_max_avatar_complexity_label),
                                    value = maxAvatarComplexityToSliderValue(clampedMaxComplexity),
                                    onValueChange = { incoming ->
                                        val snapped = (incoming / MAX_AVATAR_COMPLEXITY_SLIDER_STEP).roundToInt() *
                                            MAX_AVATAR_COMPLEXITY_SLIDER_STEP
                                        host.setMaxAvatarComplexity(sliderValueToMaxAvatarComplexity(snapped))
                                    },
                                    valueRange = MAX_AVATAR_COMPLEXITY_SLIDER_MIN..MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                                    unit = SliderValueUnit.INTEGER,
                                    valueFormatter = { sliderValue ->
                                        val mapped = sliderValueToMaxAvatarComplexity(sliderValue)
                                        if (mapped == clampedMaxComplexity && effectiveComplexityReadout != null) {
                                            effectiveComplexityReadout
                                        } else {
                                            formatMaxAvatarComplexityCompactLabel(
                                                limit = mapped,
                                                unlimitedLabel = unlimitedArcLabel,
                                                locale = activeLocale,
                                            )
                                        }
                                    },
                                    titleAccessory = maxComplexityBadgeLabel?.let { badgeLabel ->
                                        {
                                            BackendCapabilityBadge(
                                                label = badgeLabel,
                                                modifier = Modifier.testTag("quick_prefs_max_complexity_governor_badge"),
                                                mergeSemantics = true,
                                            )
                                        }
                                    },
                                    sliderModifier = Modifier.testTag("quick_prefs_max_complexity"),
                                )
                                ThemedCard(
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    ThemedSwitchRow(
                                        title = stringResource(UiStateR.string.avatar_render_settings_show_friends_only_title),
                                        summary = stringResource(InventoryR.string.avatar_render_settings_show_friends_only_summary),
                                        checked = renderFriendsOnly,
                                        onCheckedChange = host::setRenderFriendsOnly,
                                        modifier = Modifier.testTag("quick_prefs_show_friends_only"),
                                    )
                                }
                                val friendsSummary = if (maxComplexity > 0) {
                                    val arcLabel = "${(maxComplexity / 1_000f).roundToInt()}k"
                                    stringResource(R.string.avatar_render_settings_always_show_friends_summary, arcLabel)
                                } else {
                                    stringResource(R.string.avatar_render_settings_always_show_friends_summary_unlimited)
                                }
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.avatar_render_settings_always_show_friends_title),
                                    summary = friendsSummary,
                                    checked = alwaysShowFriends,
                                    onCheckedChange = host::setAlwaysShowFriends,
                                    modifier = Modifier.testTag("quick_prefs_always_show_friends"),
                                )
                                ThemedButton(
                                    onClick = onOpenAvatarRenderSettings,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("quick_prefs_avatar_render_settings"),
                                ) {
                                    Text(
                                        if (avatarOverrides.isNotEmpty()) {
                                            stringResource(
                                                R.string.avatar_render_settings_open_button_with_count,
                                                avatarOverrides.size,
                                            )
                                        } else {
                                            stringResource(R.string.avatar_render_settings_open_button)
                                        },
                                    )
                                }
                                val glowBadgeLabel = controlCap.glowBloomBadgeKey?.localizedLabel()
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.settings_graphics_glow_bloom),
                                    summary = stringResource(glowBloomSummaryRes(controlCap.glowBloomSummaryKey(glowOn))),
                                    checked = controlCap.effectiveGlowBloomChecked(glowOn),
                                    enabled = controlCap.glowBloomEnabled,
                                    onCheckedChange = host::setGlowOn,
                                    titleAccessory = glowBadgeLabel?.let { badgeLabel ->
                                        { BackendCapabilityBadge(badgeLabel) }
                                    },
                                    modifier = Modifier.testTag("quick_prefs_glow"),
                                )
                                val pocketModeEnabled by host.pocketModeEnabled.collectAsStateWithLifecycle()
                                ThemedSwitchRow(
                                    title = stringResource(R.string.pocket_mode_quick_prefs_title),
                                    summary = stringResource(R.string.pocket_mode_quick_prefs_summary),
                                    checked = pocketModeEnabled,
                                    onCheckedChange = host::setPocketModeEnabled,
                                    modifier = Modifier.testTag("quick_prefs_pocket_mode"),
                                )
                                val batterySaverBadgeLabel = controlCap.batterySaverBadgeKey?.localizedLabel()
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.world_quick_prefs_battery_saver_30fps),
                                    summary = batterySaverQuickPrefsSummaryText(
                                        controlCap.batterySaverSummaryKey(batterySaver),
                                    ),
                                    checked = controlCap.effectiveBatterySaverChecked(batterySaver),
                                    enabled = controlCap.isBatterySaverControlEnabled,
                                    onCheckedChange = host::setBatterySaverEnabled,
                                    titleAccessory = batterySaverBadgeLabel?.let { badgeLabel ->
                                        { BackendCapabilityBadge(badgeLabel) }
                                    },
                                    modifier = Modifier.testTag("quick_prefs_battery_saver"),
                                )
                                val frameRateCapBadgeLabel = runtimePolicy.frameRateCapBadgeKey?.localizedLabel()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
                                ) {
                                    ThemedSectionTitle(
                                        title = stringResource(WorldToolsR.string.frame_rate_cap_title),
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    frameRateCapBadgeLabel?.let { badgeLabel ->
                                        BackendCapabilityBadge(badgeLabel)
                                    }
                                }
                                val frameRateCapEntries = FrameRateCap.entries.map { cap ->
                                    SubViewEntry(
                                        id = cap.key,
                                        label = stringResource(cap.labelRes()),
                                    )
                                }
                                ThemedSegmentedSubViewBar(
                                    entries = frameRateCapEntries,
                                    selectedId = frameRateCap.key,
                                    onSelect = { key ->
                                        FrameRateCap.entries.firstOrNull { it.key == key }?.let(host::setFrameRateCap)
                                    },
                                    compact = true,
                                    hideOnLcars = false,
                                    testTagProvider = { entry -> "quick_prefs_frame_rate_cap_${entry.id}" },
                                )
                                Text(
                                    text = formatVSyncLiveTargetCompactText(
                                        decision = runtimePolicy.vsyncDecision,
                                        displayTelemetry = runtimePolicy.displayTelemetry,
                                        thermalProtectionActive = controlCap.thermalProtectionActive,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.testTag("quick_prefs_frame_rate_cap_live_summary"),
                                )
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_CAMERA_MOTION -> {
                            // Camera Motion (Handheld Gyroscope Look + Recenter)
                            ThemedAccordionSection(
                                title = stringResource(R.string.world_quick_prefs_camera_motion_section),
                                icon = LinkpointIcons.Media.Camera,
                                expanded = cameraMotionExpanded,
                                onToggle = { cameraMotionExpanded = !cameraMotionExpanded },
                                modifier = Modifier.testTag("quick_prefs_accordion_camera_motion"),
                            ) {
                                val gyroSummary = when {
                                    !hasGyroSensor -> stringResource(R.string.world_quick_prefs_gyro_unavailable)
                                    stereoEnabled -> stringResource(R.string.world_quick_prefs_gyro_paused_stereo)
                                    else -> stringResource(R.string.world_quick_prefs_gyro_look_summary)
                                }
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.world_quick_prefs_gyro_look_title),
                                    summary = gyroSummary,
                                    checked = handheldGyroEnabled && hasGyroSensor,
                                    enabled = hasGyroSensor,
                                    onCheckedChange = host::setHandheldGyroEnabled,
                                    modifier = Modifier.testTag("quick_prefs_gyro_look"),
                                )
                                if (hasGyroSensor) {
                                    ThemedChip(
                                        onClick = onRecenterGyro,
                                        enabled = handheldGyroEnabled && !stereoEnabled,
                                        leadingIcon = {
                                            Icon(
                                                imageVector = LinkpointIcons.World.TargetCrosshair,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        label = { Text(stringResource(R.string.world_gyro_recenter_chip)) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("quick_prefs_gyro_recenter"),
                                    )
                                }
                                val constraintsShape = look.tileShape
                                val constraintsRowModifier = if (disableCameraConstraints) {
                                    Modifier
                                        .clip(constraintsShape)
                                        .background(cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.14f), constraintsShape)
                                        .themedBorder(color = cs.primary, shape = constraintsShape)
                                } else {
                                    Modifier
                                }.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 2.dp)
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.world_quick_prefs_disable_camera_constraints_title),
                                    summary = stringResource(R.string.world_quick_prefs_disable_camera_constraints_summary),
                                    checked = disableCameraConstraints,
                                    onCheckedChange = host::setDisableCameraConstraints,
                                    modifier = constraintsRowModifier.testTag("quick_prefs_disable_camera_constraints"),
                                )
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_TOUCH_INPUT -> {
                            // Touch Input: Thumbstick Placement, Joystick Horizontal Mode, Always Run, Double-Tap on Land
                            ThemedAccordionSection(
                                title = stringResource(WorldToolsR.string.world_quick_prefs_section_touch_input),
                                icon = LinkpointIcons.Action.TouchInteract,
                                expanded = touchInputExpanded,
                                onToggle = { touchInputExpanded = !touchInputExpanded },
                                modifier = Modifier.testTag("quick_prefs_accordion_touch_input"),
                            ) {
                                QuickPrefsTouchInputSection(
                                    host = host,
                                    rlvaCanAlwaysRun = rlvaCanAlwaysRun,
                                )
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_LABELS -> {
                            ThemedAccordionSection(
                                title = stringResource(R.string.world_quick_prefs_labels_section),
                                expanded = labelsExpanded,
                                onToggle = { labelsExpanded = !labelsExpanded },
                                modifier = Modifier.testTag("quick_prefs_accordion_labels"),
                            ) {
                                val labelsHiddenByPrivacyShield = privacyShield.isActive
                                val labelsOverrideSummary = if (labelsHiddenByPrivacyShield) {
                                    stringResource(WorldToolsR.string.world_quick_prefs_labels_hidden_by_privacy_shield)
                                } else {
                                    null
                                }
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.world_quick_prefs_hover_text),
                                    summary = labelsOverrideSummary,
                                    checked = privacyShield.effectiveShowHoverText(showHoverText),
                                    enabled = !labelsHiddenByPrivacyShield,
                                    onCheckedChange = host::setShowHoverText,
                                    modifier = Modifier.testTag("quick_prefs_hover_text"),
                                )
                                val effectiveAvatarNameplateMode = privacyShield.effectiveAvatarNameplateMode(
                                    savedMode = avatarNameplateMode,
                                    rlvaAllowsNames = true,
                                )
                                val nameplateModeOptions = remember {
                                    listOf(
                                        AvatarNameplateMode.OFF to SettingsR.string.world_quick_prefs_avatar_nameplate_mode_off,
                                        AvatarNameplateMode.ON to SettingsR.string.world_quick_prefs_avatar_nameplate_mode_on,
                                        AvatarNameplateMode.BRIEFLY to SettingsR.string.world_quick_prefs_avatar_nameplate_mode_briefly,
                                    )
                                }
                                val nameplateModeEntries = nameplateModeOptions.map { (mode, labelRes) ->
                                    SubViewEntry(
                                        id = mode.key,
                                        label = stringResource(labelRes),
                                    )
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("quick_prefs_avatar_nameplates")
                                        .semantics {
                                            toggleableState = if (effectiveAvatarNameplateMode.isEnabled) {
                                                ToggleableState.On
                                            } else {
                                                ToggleableState.Off
                                            }
                                            if (labelsHiddenByPrivacyShield) {
                                                disabled()
                                            }
                                        },
                                    verticalArrangement = Arrangement.spacedBy(4.dp), // guardrail-allow-literal-spacing: compact nameplate mode header
                                ) {
                                    ThemedSectionTitle(stringResource(WorldToolsR.string.world_quick_prefs_avatar_nameplates))
                                    if (labelsOverrideSummary != null) {
                                        Text(
                                            text = labelsOverrideSummary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                    ThemedSegmentedSubViewBar(
                                        entries = nameplateModeEntries,
                                        selectedId = effectiveAvatarNameplateMode.key,
                                        onSelect = { key ->
                                            if (!labelsHiddenByPrivacyShield) {
                                                nameplateModeOptions.firstOrNull { it.first.key == key }?.let { (mode, _) ->
                                                    host.setAvatarNameplateMode(mode)
                                                }
                                            }
                                        },
                                        enabledProvider = { !labelsHiddenByPrivacyShield },
                                        compact = true,
                                        hideOnLcars = false,
                                        testTagProvider = { entry -> "quick_prefs_avatar_nameplate_mode_${entry.id}" },
                                    )
                                }
                                ThemedSwitchRow(
                                    title = stringResource(R.string.world_quick_prefs_avatar_group_titles),
                                    checked = !labelsHiddenByPrivacyShield && effectiveAvatarNameplateMode.isEnabled && avatarGroupTitleMode.isEnabled,
                                    enabled = !labelsHiddenByPrivacyShield && effectiveAvatarNameplateMode.isEnabled,
                                    onCheckedChange = { enabled ->
                                        host.setAvatarGroupTitleMode(
                                            if (enabled) AvatarGroupTitleMode.ALL else AvatarGroupTitleMode.OFF,
                                        )
                                    },
                                    modifier = Modifier.testTag("quick_prefs_avatar_group_titles"),
                                )
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_PARCEL -> {
                            ThemedAccordionSection(
                                title = stringResource(R.string.world_quick_prefs_parcel_section),
                                icon = LinkpointIcons.Nav.WorldMap,
                                expanded = parcelExpanded,
                                onToggle = { parcelExpanded = !parcelExpanded },
                                modifier = Modifier.testTag("quick_prefs_accordion_parcel"),
                            ) {
                                ParcelVenueQuickPrefsCard(host = host)
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.world_quick_prefs_property_lines),
                                    checked = showPropertyLines,
                                    onCheckedChange = host::setShowPropertyLines,
                                    modifier = Modifier.testTag("quick_prefs_property_lines"),
                                )
                                ThemedSwitchRow(
                                    title = stringResource(WorldToolsR.string.world_quick_prefs_land_owners),
                                    checked = showLandOwners,
                                    onCheckedChange = host::setShowLandOwners,
                                    modifier = Modifier.testTag("quick_prefs_land_owners"),
                                )
                                ThemedSectionTitle(stringResource(R.string.world_quick_prefs_ban_lines_title))
                                val banLineOptions = remember {
                                    listOf(
                                        BanLineMode.HIDE to WorldToolsR.string.world_quick_prefs_ban_lines_hide,
                                        BanLineMode.ON_COLLISION to WorldToolsR.string.world_quick_prefs_ban_lines_collision,
                                        BanLineMode.ON_PROXIMITY to WorldToolsR.string.world_quick_prefs_ban_lines_proximity,
                                    )
                                }
                                val banLineEntries = banLineOptions.map { (mode, labelRes) ->
                                    SubViewEntry(
                                        id = mode.key,
                                        label = stringResource(labelRes),
                                    )
                                }
                                ThemedSegmentedSubViewBar(
                                    entries = banLineEntries,
                                    selectedId = banLineMode.key,
                                    onSelect = { key ->
                                        banLineOptions.firstOrNull { it.first.key == key }?.let { (mode, _) ->
                                            host.setBanLineMode(mode)
                                        }
                                    },
                                    compact = true,
                                    hideOnLcars = false,
                                    testTagProvider = { entry -> "quick_prefs_ban_line_mode_${entry.id}" },
                                )
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_BEACONS -> {
                            if (developerModeEnabled) {
                                val activeOverlayCount = BeaconCategory.entries.count {
                                    renderDebugFilter.isBeaconCategoryEnabled(it)
                                } +
                                    (if (renderDebugFilter.showWireframe) 1 else 0) +
                                    (if (renderDebugFilter.showPhysicsShapes) 1 else 0) +
                                    (if (renderDebugFilter.showObjectUpdates) 1 else 0) +
                                    (if (renderDebugFilter.highlightTransparent) 1 else 0) +
                                    renderDebugFilter.activeRenderMetadataCount
                                ThemedAccordionSection(
                                    title = stringResource(R.string.world_beacons_highlights_section),
                                    icon = LinkpointIcons.World.LocateSelf,
                                    count = activeOverlayCount.takeIf { it > 0 },
                                    expanded = beaconsExpanded,
                                    onToggle = { beaconsExpanded = !beaconsExpanded },
                                    modifier = Modifier.testTag("quick_prefs_accordion_beacons"),
                                ) {
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.world_wireframe_mode_title),
                                        summary = stringResource(R.string.world_wireframe_mode_summary),
                                        checked = renderDebugFilter.showWireframe,
                                        onCheckedChange = host::setShowWireframe,
                                        modifier = Modifier.testTag("quick_prefs_wireframe_mode"),
                                    )
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.world_physics_shapes_title),
                                        summary = stringResource(R.string.world_physics_shapes_summary),
                                        checked = renderDebugFilter.showPhysicsShapes,
                                        onCheckedChange = host::setShowPhysicsShapes,
                                        modifier = Modifier.testTag("quick_prefs_physics_shapes"),
                                    )
                                    if (renderDebugFilter.showPhysicsShapes) {
                                        PhysicsShapesLegendRow(
                                            modifier = Modifier.testTag("quick_prefs_physics_legend"),
                                        )
                                        ThemedLabeledSlider(
                                            label = stringResource(R.string.world_physics_range_label),
                                            value = renderDebugFilter.physicsOverlayRangeMeters,
                                            onValueChange = host::setPhysicsOverlayRangeMeters,
                                            valueRange = RenderDebugFilter.MIN_PHYSICS_OVERLAY_RANGE_METERS..RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS,
                                            unit = SliderValueUnit.METERS,
                                            valueFormatter = { "${it.roundToInt()} m" },
                                            sliderModifier = Modifier.testTag("quick_prefs_physics_range_slider"),
                                        )
                                    }
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.world_show_object_updates_title),
                                        summary = stringResource(R.string.world_show_object_updates_summary),
                                        checked = renderDebugFilter.showObjectUpdates,
                                        onCheckedChange = host::setShowObjectUpdates,
                                        modifier = Modifier.testTag("quick_prefs_show_object_updates"),
                                    )
                                    if (renderDebugFilter.showObjectUpdates) {
                                        ObjectUpdatesLegendRow(
                                            modifier = Modifier.testTag("quick_prefs_object_updates_legend"),
                                        )
                                    }
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.world_highlight_transparent_title),
                                        summary = stringResource(R.string.world_highlight_transparent_summary),
                                        checked = renderDebugFilter.highlightTransparent,
                                        onCheckedChange = host::setHighlightTransparent,
                                        modifier = Modifier.testTag("quick_prefs_highlight_transparent"),
                                    )
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                    ) {
                                        val beaconCategories = listOf(
                                            BeaconCategory.SCRIPTED to R.string.world_beacon_scripted,
                                            BeaconCategory.TOUCH_SCRIPTED to R.string.world_beacon_touch_scripted,
                                            BeaconCategory.PHYSICAL to R.string.world_beacon_physical,
                                            BeaconCategory.SOUND to R.string.world_beacon_sound,
                                            BeaconCategory.PARTICLE to R.string.world_beacon_particle,
                                            BeaconCategory.MEDIA to R.string.world_beacon_media,
                                        )
                                        for ((category, labelRes) in beaconCategories) {
                                            val enabled = renderDebugFilter.isBeaconCategoryEnabled(category)
                                            ThemedChip(
                                                selected = enabled,
                                                onClick = { host.setBeaconCategoryEnabled(category, !enabled) },
                                                label = { Text(stringResource(labelRes)) },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("quick_prefs_beacon_${category.name.lowercase()}"),
                                            )
                                        }
                                    }
                                    Text(
                                        text = stringResource(R.string.world_render_metadata_section_title),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .padding(top = LocalLinkpointLook.current.densityTokens.compactSpacing)
                                            .testTag("quick_prefs_render_metadata_header"),
                                    )
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                    ) {
                                        for (overlay in RenderMetadataOverlay.entries) {
                                            val enabled = renderDebugFilter.isRenderMetadataEnabled(overlay)
                                            val (labelRes, _) = renderMetadataStringPair(overlay)
                                            ThemedChip(
                                                selected = enabled,
                                                onClick = { host.setRenderMetadataOverlayEnabled(overlay, !enabled) },
                                                label = { Text(stringResource(labelRes)) },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("quick_prefs_render_metadata_${overlay.name.lowercase()}"),
                                            )
                                        }
                                    }
                                    if (renderDebugFilter.hasActiveRenderMetadataOverlays) {
                                        ThemedLabeledSlider(
                                            label = stringResource(R.string.world_render_metadata_range_label),
                                            value = renderDebugFilter.renderMetadataRangeMeters,
                                            onValueChange = host::setRenderMetadataRangeMeters,
                                            valueRange = RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS..RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
                                            unit = SliderValueUnit.METERS,
                                            valueFormatter = { "${it.roundToInt()} m" },
                                            sliderModifier = Modifier.testTag("quick_prefs_render_metadata_range_slider"),
                                        )
                                    }
                                }
                            }
                            if (renderDebugFilter.hasActiveDiagnosticOverlays) {
                                ThemedChip(
                                    selected = false,
                                    onClick = { host.clearDiagnosticOverlays() },
                                    label = { Text(stringResource(R.string.world_clear_overlays_chip)) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("quick_prefs_clear_overlays"),
                                )
                            }
                        }

                        QuickPrefsLayoutSettings.SECTION_HUD_LAYOUT -> {
                            // Compact HUD Overlay Layout deep-link row + direct 2D editor launch
                            QuickPrefsHudLayoutSection(
                                hudOverlayLayout = hudOverlayLayout,
                                onOneHandedModeChange = host::setHudOneHandedMode,
                                onOpenSettings = {
                                    onClose()
                                    onOpenHudLayoutSettings()
                                },
                                onEdit2dLayout = {
                                    onClose()
                                    onEdit2dHudLayout()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddSettingSheet) {
        QuickPrefsAddSettingSheet(
            pinnedPrefKeys = remember(normalizedLayout) {
                normalizedLayout.pinnedControls.mapTo(LinkedHashSet()) { it.prefKey }
            },
            onPinSetting = { entry ->
                host.updateQuickPrefsLayoutSettings { it.pinControl(entry.prefKey) }
            },
            onUnpinSetting = { prefKey ->
                host.updateQuickPrefsLayoutSettings { it.unpinControl(prefKey) }
            },
            onDismiss = { showAddSettingSheet = false },
        )
    }

    editingPinnedControl?.let { pinned ->
        val entry = QuickPrefsCatalog.findByPrefKey(pinned.prefKey)
        if (entry != null) {
            QuickPrefsEditPinnedDialog(
                pinned = pinned,
                entry = entry,
                onDismiss = { editingPinnedControl = null },
                onSave = { customLabel, customMin, customMax, customStep ->
                    host.updateQuickPrefsLayoutSettings {
                        it.updatePinnedControl(
                            idOrPrefKey = pinned.id,
                            customLabel = customLabel,
                            customMin = customMin,
                            customMax = customMax,
                            customStep = customStep,
                        )
                    }
                    editingPinnedControl = null
                },
            )
        } else {
            editingPinnedControl = null
        }
    }

    if (showResetConfirmDialog) {
        QuickPrefsResetLayoutDialog(
            onDismiss = { showResetConfirmDialog = false },
            onConfirmReset = {
                host.resetQuickPrefsLayoutSettings()
                showResetConfirmDialog = false
            },
        )
    }

    if (showSoundSheet) {
        UnifiedSoundSheetDialog(
            host = host,
            onDismiss = { showSoundSheet = false },
        )
    }
}

@Composable
private fun QuickPrefsHudLayoutSection(
    hudOverlayLayout: app.linkpoint.viewer.data.HudOverlayLayoutSettings,
    onOneHandedModeChange: (OneHandedHudMode) -> Unit,
    onOpenSettings: () -> Unit,
    onEdit2dLayout: () -> Unit,
) {
    ThemedSectionTitle(stringResource(WorldToolsR.string.hud_layout_one_handed_label))
    val oneHandedEntries = OneHandedHudMode.entries.map { mode ->
        SubViewEntry(
            id = mode.key,
            label = stringResource(oneHandedModeLabelRes(mode)),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = oneHandedEntries,
        selectedId = hudOverlayLayout.oneHandedMode.key,
        onSelect = { id ->
            OneHandedHudMode.entries.firstOrNull { it.key == id }?.let(onOneHandedModeChange)
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "quick_prefs_one_handed_${entry.id}" },
    )
    ThemedClickableSurface(
        onClick = onOpenSettings,
        role = ThemedSurfaceRole.CARD,
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("quick_prefs_hud_layout_settings_row"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = stringResource(SettingsR.string.hud_layout_section_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                )
                Text(
                    text = stringResource(
                        R.string.hud_layout_panel_subtitle,
                        hudOverlayLayout.globalScalePercent,
                        hudOverlayLayout.horizontalPaddingPercent,
                        hudOverlayLayout.topPaddingPercent,
                        hudOverlayLayout.bottomPaddingPercent,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("quick_prefs_hud_layout_settings_summary"),
                )
            }
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }

    ThemedButton(
        onClick = onEdit2dLayout,
        variant = ThemedButtonVariant.TONAL,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("quick_prefs_edit_2d_hud_layout_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Nav.TilesGrid,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.hud_layout_edit_2d_button))
    }
}

@Composable
private fun QuickPrefsTouchInputSection(
    host: ViewerHost,
    rlvaCanAlwaysRun: Boolean,
) {
    val thumbstickPlacement by host.thumbstickPlacement.collectAsStateWithLifecycle()
    val joystickHorizontalMode by host.joystickHorizontalMode.collectAsStateWithLifecycle()
    val alwaysRun by host.session.alwaysRun.collectAsStateWithLifecycle()
    val doubleTapLandAction by host.doubleTapLandAction.collectAsStateWithLifecycle()

    ThemedSectionTitle(stringResource(WorldToolsR.string.world_quick_prefs_thumbstick_section))
    val thumbstickEntries = ThumbstickPlacement.entries.map { placement ->
        SubViewEntry(
            id = placement.name.lowercase(),
            label = stringResource(placement.labelRes),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = thumbstickEntries,
        selectedId = thumbstickPlacement.name.lowercase(),
        onSelect = { id ->
            ThumbstickPlacement.entries.firstOrNull { it.name.lowercase() == id }?.let(host::setThumbstickPlacement)
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "quick_prefs_thumbstick_${entry.id}" },
    )

    // Joystick Horizontal Mode (Turn / Strafe)
    ThemedSectionTitle(stringResource(WorldToolsR.string.world_quick_prefs_joystick_horizontal_section))
    val joystickHorizontalEntries = JoystickHorizontalMode.entries.map { mode ->
        SubViewEntry(
            id = mode.name.lowercase(),
            label = stringResource(
                if (mode == JoystickHorizontalMode.STRAFE) {
                    WorldToolsR.string.world_joystick_mode_strafe
                } else {
                    WorldToolsR.string.world_joystick_mode_turn
                },
            ),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = joystickHorizontalEntries,
        selectedId = joystickHorizontalMode.name.lowercase(),
        onSelect = { id ->
            JoystickHorizontalMode.entries.firstOrNull { it.name.lowercase() == id }?.let {
                host.setJoystickHorizontalMode(it)
            }
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "quick_prefs_joystick_horizontal_${entry.id}" },
    )

    // Always Run toggle (2-tap access from Quick HUD chip)
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_always_run),
        summary = if (!rlvaCanAlwaysRun) stringResource(WorldToolsR.string.world_always_run_locked_cd) else null,
        checked = alwaysRun,
        enabled = rlvaCanAlwaysRun,
        onCheckedChange = { enabled -> host.session.setAlwaysRun(enabled) },
        modifier = Modifier.testTag("quick_prefs_always_run"),
    )

    // Double-Tap on Land (None / Auto-pilot Walk / Local Teleport)
    ThemedSectionTitle(stringResource(WorldToolsR.string.world_quick_prefs_double_tap_land_section))
    val doubleTapEntries = DoubleTapLandAction.entries.map { action ->
        SubViewEntry(
            id = action.name.lowercase(),
            label = stringResource(action.labelRes),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = doubleTapEntries,
        selectedId = doubleTapLandAction.name.lowercase(),
        onSelect = { id ->
            DoubleTapLandAction.entries.firstOrNull { it.name.lowercase() == id }?.let(host::setDoubleTapLandAction)
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "quick_prefs_double_tap_land_${entry.id}" },
    )
}

@Composable
private fun QuickPrefsLookAtPrivacySection(host: ViewerHost) {
    val hideLookAtFromOthers by host.hideLookAtFromOthers.collectAsStateWithLifecycle()
    val dontSendAnyLookAt by host.dontSendAnyLookAt.collectAsStateWithLifecycle()
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()
    val showSelectionBeam by host.showSelectionBeam.collectAsStateWithLifecycle()
    val privatePointAtTarget by host.privatePointAtTarget.collectAsStateWithLifecycle()

    ThemedSwitchRow(
        title = stringResource(WorldToolsR.string.world_quick_prefs_pointat_show_beam_title),
        summary = stringResource(R.string.world_quick_prefs_pointat_show_beam_summary),
        checked = showSelectionBeam,
        onCheckedChange = host::setShowSelectionBeam,
        modifier = Modifier.testTag("quick_prefs_pointat_show_beam"),
    )
    ThemedSwitchRow(
        title = stringResource(WorldToolsR.string.world_quick_prefs_pointat_private_title),
        summary = stringResource(R.string.world_quick_prefs_pointat_private_summary),
        checked = privatePointAtTarget,
        onCheckedChange = host::setPrivatePointAtTarget,
        modifier = Modifier.testTag("quick_prefs_pointat_private"),
    )
    ThemedSwitchRow(
        title = stringResource(WorldToolsR.string.world_quick_prefs_lookat_hide_others_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_others_summary),
        checked = hideLookAtFromOthers,
        onCheckedChange = host::setHideLookAtFromOthers,
        modifier = Modifier.testTag("quick_prefs_lookat_hide_others"),
    )
    ThemedSwitchRow(
        title = stringResource(WorldToolsR.string.world_quick_prefs_lookat_dont_send_any_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_summary),
        checked = dontSendAnyLookAt,
        onCheckedChange = host::setDontSendAnyLookAt,
        modifier = Modifier.testTag("quick_prefs_lookat_dont_send_any"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_summary),
        checked = showLookAtCrosshairs,
        onCheckedChange = host::setShowLookAtCrosshairs,
        modifier = Modifier.testTag("quick_prefs_lookat_show_crosshairs"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_names_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_names_summary),
        checked = showLookAtNames,
        onCheckedChange = host::setShowLookAtNames,
        modifier = Modifier.testTag("quick_prefs_lookat_show_names"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_own_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_own_summary),
        checked = hideOwnLookAtCrosshair,
        onCheckedChange = host::setHideOwnLookAtCrosshair,
        modifier = Modifier.testTag("quick_prefs_lookat_hide_own"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_lines_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_lines_summary),
        checked = showLookAtLines,
        onCheckedChange = host::setShowLookAtLines,
        modifier = Modifier.testTag("quick_prefs_lookat_show_lines"),
    )
}

private fun applyQuickSkyPreset(host: ViewerHost, preset: String) {
    when (preset) {
        "Region" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Region")
            host.session.clearFixedEnvironment()
        }

        "Midday" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Midday", azimuthDeg = 20f, elevationDeg = 76f)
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
            host.auroraWeather.setPhototoolsSkyPreset("Golden Hour", azimuthDeg = 245f, elevationDeg = 18f)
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
            host.auroraWeather.setPhototoolsSkyPreset("Portrait", azimuthDeg = 42f, elevationDeg = 52f)
            host.session.setFixedEnvironment(
                buildPortraitCalWlSky(),
                Env.DEFAULT_WATER,
            )
        }

        "Sunset" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Sunset", azimuthDeg = 265f, elevationDeg = 6f)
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
            host.auroraWeather.setPhototoolsSkyPreset("Midnight", azimuthDeg = 180f, elevationDeg = -28f)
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
