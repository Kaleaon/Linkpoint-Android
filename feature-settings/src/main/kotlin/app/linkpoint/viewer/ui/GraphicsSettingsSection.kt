package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

/**
 * Second Life–style Preferences → Graphics panel with:
 * - 7-step **Quality and Speed** slider (`Low` → `Ultra`) + quick-jump tier chips
 * - User-saved named **Graphics Presets** (Save / Load / Delete / Reset to Mid)
 * - Categorized custom tuning (**General**, **Mesh & Avatars**, **Lighting & Shadows**, **Hardware & XR**)
 * Styled automatically for the active Layout Pack and Palette Preset Group.
 */
@Composable
fun GraphicsSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    onOpenAvatarRenderSettings: () -> Unit = {},
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current

    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val savedPresets by host.savedGraphicsPresets.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val deviceHardwareProfile by host.deviceHardwareProfile.collectAsStateWithLifecycle()
    val snapshot by host.graphicsQualitySnapshot.collectAsStateWithLifecycle()
    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
    val state = rememberGraphicsSettingsState()

    val controlCap = runtimePolicy.capabilities
    val effectiveBatterySaver = controlCap.batterySaverEnabled
    val backendCap = controlCap.backend
    val recommendedPreset = remember(deviceTier) {
        GraphicsPreset.byKey(DeviceTierDefaults.forTier(deviceTier).recommendedGraphicsPresetKey)
    }
    val detectedTierLabel = stringResource(
        resolveDetectedTierLabelRes(
            tier = deviceTier,
            isLowRamDevice = deviceHardwareProfile.isLowRamDevice,
        ),
    )

    val maxAllowedTextureDimension = controlCap.maxAllowedTextureDimension
    val exactPreset = remember(snapshot, backendCap.isGlesActive, maxAllowedTextureDimension) {
        WorldRenderOptimization.matchingPreset(
            snapshot,
            excludeAntiAliasing = backendCap.isGlesActive,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )
    }
    val worldPreset = remember(snapshot, backendCap.isGlesActive, maxAllowedTextureDimension) {
        WorldRenderOptimization.matchingPreset(
            snapshot,
            scope = GraphicsPresetApplyScope.WORLD_ONLY,
            excludeAntiAliasing = backendCap.isGlesActive,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )
    }
    val avatarPreset = remember(snapshot) {
        WorldRenderOptimization.matchingPreset(
            snapshot,
            scope = GraphicsPresetApplyScope.AVATAR_ONLY,
        )
    }
    val avatarDiffersFromWorldPreset = remember(snapshot, worldPreset) {
        worldPreset != null && !worldPreset.toSnapshot().approxEqualsAvatar(snapshot)
    }
    val worldDiffersFromAvatarPreset = remember(
        snapshot,
        avatarPreset,
        backendCap.isGlesActive,
        maxAllowedTextureDimension,
    ) {
        avatarPreset != null &&
            !avatarPreset.toSnapshot().approxEqualsWorld(
                snapshot,
                excludeAntiAliasing = backendCap.isGlesActive,
                maxAllowedTextureDimension = maxAllowedTextureDimension,
            )
    }
    val presetApplyScope = state.presetApplyScope
    val sliderLevel = remember(snapshot, presetApplyScope, backendCap.isGlesActive, maxAllowedTextureDimension) {
        WorldRenderOptimization.nearestPresetLevel(
            snapshot,
            scope = presetApplyScope,
            excludeAntiAliasing = backendCap.isGlesActive,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )
    }
    val activeSavedPreset = remember(
        snapshot,
        savedPresets,
        presetApplyScope,
        backendCap.isGlesActive,
        maxAllowedTextureDimension,
    ) {
        savedPresets.firstOrNull {
            it.snapshot.approxEquals(
                snapshot,
                scope = presetApplyScope,
                excludeAntiAliasing = backendCap.isGlesActive,
                maxAllowedTextureDimension = maxAllowedTextureDimension,
            )
        }
    }
    val savedPresetAvatarDiffers = remember(snapshot, activeSavedPreset, presetApplyScope) {
        presetApplyScope == GraphicsPresetApplyScope.WORLD_ONLY &&
            activeSavedPreset != null &&
            !activeSavedPreset.snapshot.approxEqualsAvatar(snapshot)
    }
    val savedPresetWorldDiffers = remember(
        snapshot,
        activeSavedPreset,
        presetApplyScope,
        backendCap.isGlesActive,
        maxAllowedTextureDimension,
    ) {
        presetApplyScope == GraphicsPresetApplyScope.AVATAR_ONLY &&
            activeSavedPreset != null &&
            !activeSavedPreset.snapshot.approxEqualsWorld(
                snapshot,
                excludeAntiAliasing = backendCap.isGlesActive,
                maxAllowedTextureDimension = maxAllowedTextureDimension,
            )
    }
    val statusLabel = when {
        activeSavedPreset != null -> stringResource(FeatureSettingsR.string.settings_graphics_status_preset, activeSavedPreset.name)
        exactPreset != null -> stringResource(exactPreset.labelRes)
        else -> viewerStringResource("settings_graphics_status_custom", "Custom (~%1\$s)", stringResource(GraphicsPreset.byLevel(sliderLevel).labelRes))
    }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.GRAPHICS, presetGroup, cs, lp)
    val performHaptic = app.linkpoint.viewer.ui.components.rememberHapticPerformer()
    val batterySuffix = if (effectiveBatterySaver) stringResource(FeatureSettingsR.string.settings_graphics_battery_saver_suffix) else ""

    ThemedToolPanel(
        title = viewerStringResource("settings_graphics_panel_title", "Graphics & Quality"),
        subtitle = viewerPluralStringResource(
            "settings_graphics_panel_subtitle",
            "%1\$s · %2\$dm draw · %3\$d obj · %4\$sx LOD%5\$s",
            "%1\$s · %2\$dm draw · %3\$d objs · %4\$sx LOD%5\$s",
            maxDrawnObjects,
            statusLabel,
            drawDistanceMeters.roundToInt(),
            maxDrawnObjects,
            LocaleFormatters.formatDecimal(lodFactor, decimals = 2),
            batterySuffix,
        ),
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        headerActions = {
            ThemedIconButton(
                onClick = {
                    performHaptic(app.linkpoint.viewer.ui.components.HapticEffect.CONFIRM)
                    host.resetGraphicsToRecommended()
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("settings_graphics_reset"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Restart,
                    contentDescription = stringResource(
                        FeatureSettingsR.string.settings_graphics_settings_reset_graphics_to_recommended_cd,
                        stringResource(recommendedPreset.labelRes),
                    ),
                )
            }
        },
    ) {
        GraphicsPowerAndFramePacingSection(
            host = host,
            batterySaver = batterySaver,
            runtimePolicy = runtimePolicy,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        GraphicsQualityPresetSection(
            host = host,
            state = state,
            panelAccent = panelAccent,
            detectedTierLabel = detectedTierLabel,
            recommendedPreset = recommendedPreset,
            exactPreset = exactPreset,
            worldPreset = worldPreset,
            avatarPreset = avatarPreset,
            avatarDiffersFromWorldPreset = avatarDiffersFromWorldPreset,
            worldDiffersFromAvatarPreset = worldDiffersFromAvatarPreset,
            sliderLevel = sliderLevel,
            presetApplyScope = presetApplyScope,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        GraphicsSavedPresetsSection(
            host = host,
            state = state,
            savedPresets = savedPresets,
            activeSavedPreset = activeSavedPreset,
            presetApplyScope = presetApplyScope,
            savedPresetAvatarDiffers = savedPresetAvatarDiffers,
            savedPresetWorldDiffers = savedPresetWorldDiffers,
            panelAccent = panelAccent,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_graphics_section_custom))

        ThemedSegmentedSelector(
            options = GraphicsSettingsTab.entries.map { tab ->
                ThemedSegmentedOption(
                    value = tab,
                    label = stringResource(tab.labelRes),
                    testTag = "settings_graphics_tab_${tab.name.lowercase()}",
                )
            },
            selectedValue = state.selectedTab,
            onSelect = { state.selectedTab = it },
            role = Role.Tab,
            compact = true,
        )

        Spacer(Modifier.height(2.dp))

        when (state.selectedTab) {
            GraphicsSettingsTab.GENERAL -> GraphicsGeneralTabSection(
                host = host,
                drawDistanceMeters = drawDistanceMeters,
                maxDrawnObjects = maxDrawnObjects,
                exactPreset = exactPreset,
                sliderLevel = sliderLevel,
                runtimePolicy = runtimePolicy,
            )

            GraphicsSettingsTab.MESH_AVATARS -> GraphicsMeshAvatarsTabSection(
                host = host,
                lodFactor = lodFactor,
                deviceTier = deviceTier,
                runtimePolicy = runtimePolicy,
                onOpenAvatarRenderSettings = onOpenAvatarRenderSettings,
            )

            GraphicsSettingsTab.LIGHTING -> GraphicsLightingTabSection(
                host = host,
                runtimePolicy = runtimePolicy,
            )

            GraphicsSettingsTab.HARDWARE -> GraphicsHardwareTabSection(
                host = host,
                runtimePolicy = runtimePolicy,
            )
        }

        ThemedButton(
            onClick = {
                val previousSnapshot = host.currentGraphicsSnapshot()
                host.resetGraphicsToRecommended()
                if (snackbarHost != null) {
                    val presetLabel = ctx.getString(recommendedPreset.labelRes)
                    val msg = ctx.getString(FeatureSettingsR.string.settings_graphics_reset_undo, presetLabel)
                    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                    scope.launch {
                        val _ = showUndoSnackbar(
                            hostState = snackbarHost,
                            message = msg,
                            undoLabel = undoLabel,
                        ) {
                            host.applyGraphicsSnapshot(previousSnapshot, scope = GraphicsPresetApplyScope.ALL)
                        }
                    }
                }
            },
            shape = SettingsThemeStyle.buttonShape(layout),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_graphics_reset_button"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(
                stringResource(
                    FeatureSettingsR.string.settings_graphics_settings_reset_graphics_to_recommended,
                    stringResource(recommendedPreset.labelRes),
                ),
            )
        }
    }

    if (state.showSavePresetDialog) {
        GraphicsSavePresetDialog(
            host = host,
            state = state,
        )
    }

    state.pendingDeletePresetName?.let { presetName ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSettingsR.string.settings_graphics_confirm_delete_preset_title),
            message = stringResource(FeatureSettingsR.string.settings_graphics_confirm_delete_preset_message, presetName),
            confirmLabel = stringResource(FeatureSettingsR.string.settings_graphics_confirm_delete_preset_action),
            onConfirm = {
                state.pendingDeletePresetName = null
                host.deleteSavedGraphicsPreset(presetName)
            },
            onDismiss = { state.pendingDeletePresetName = null },
            confirmTestTag = "settings_delete_preset_confirm",
            dismissTestTag = "settings_delete_preset_dismiss",
        )
    }
}

@Composable
fun TelemetryPreviewTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        contentColor = cs.onSurface,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = look.densityTokens.textButtonHorizontalPadding,
                    vertical = look.densityTokens.compactSpacing,
                ),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.withTelemetryTabularMono(),
                fontWeight = FontWeight.Medium,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
