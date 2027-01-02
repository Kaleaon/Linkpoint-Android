package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
internal fun GraphicsMeshAvatarsTabSection(
    host: ViewerHost,
    lodFactor: Float,
    deviceTier: DeviceTier,
    runtimePolicy: GraphicsRuntimePolicyState,
    onOpenAvatarRenderSettings: () -> Unit,
    disclosure: SettingsSubSectionDisclosureState = rememberSettingsSubSectionDisclosureState(),
) {
    val maxArc by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val ignoreFovZoomForLods by host.ignoreFovZoomForLods.collectAsStateWithLifecycle()
    val maxNonImpostorAvatars by host.maxNonImpostorAvatars.collectAsStateWithLifecycle()
    val avatarLodFactor by host.avatarLodFactor.collectAsStateWithLifecycle()
    val avatarPbrMaterialsMode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
    val avatarDrawDistanceMeters by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
    val maxAttachmentsPerAvatar by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
    val avatarPhysicsDetail by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()
    val alwaysShowFriends by host.alwaysShowFriends.collectAsStateWithLifecycle()
    val avatarOverrides by host.avatarOverrides.collectAsStateWithLifecycle()
    val gpuSkinning by host.gpuSkinningEnabled.collectAsStateWithLifecycle()
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()

    val controlCap = runtimePolicy.capabilities
    val backendCap = controlCap.backend
    val effectiveBatterySaver = controlCap.batterySaverEnabled
    val thermalProtectionActive = controlCap.thermalProtectionActive
    val activeGovernorBudget = runtimePolicy.governorBudget
    val avatarQualityState = rememberAvatarQualityUiState(
        host = host,
        controlCap = controlCap,
        budget = activeGovernorBudget,
    )
    val activeCrowdBudget = remember(
        controlCap.tierPolicy,
        activeGovernorBudget,
        maxNonImpostorAvatars,
    ) {
        SharedCrowdBudgetPolicy.resolve(
            tierPolicy = controlCap.tierPolicy,
            budget = activeGovernorBudget,
            userMaxNonImpostorAvatars = maxNonImpostorAvatars,
        )
    }

    val lodComplexityOverrideCount = if (ignoreFovZoomForLods) 1 else 0
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_lod_factor_label", "Object & Mesh Detail (LOD Factor)"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_MESH_LOD_COMPLEXITY),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_MESH_LOD_COMPLEXITY) },
        activeCount = lodComplexityOverrideCount,
        hasActiveOverride = lodComplexityOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_mesh_lod"),
    ) {
        val effectiveLod = controlCap.effectiveLodFactor(
            rawLodFactor = lodFactor,
            lodScaleMultiplier = activeGovernorBudget.lodScaleMultiplier,
        )
        val lodScaledDown = effectiveLod < lodFactor - 0.01f
        val lodBadgeLabel = controlCap.sliderGovernorBadgeKey(lodScaledDown)?.localizedLabel()
        val lodEffectiveLabel = if (lodBadgeLabel != null) {
            viewerStringResource(
                "settings_graphics_slider_effective_value",
                "%1\$s (active %2\$s)",
                AccessibleControlsDefaults.formatSliderValue(lodFactor, SliderValueUnit.MULTIPLIER),
                AccessibleControlsDefaults.formatSliderValue(effectiveLod, SliderValueUnit.MULTIPLIER),
            )
        } else {
            null
        }
        ThemedLabeledSlider(
            label = viewerStringResource("settings_graphics_lod_factor_label", "Object & Mesh Detail (LOD Factor)"),
            summary = viewerStringResource("settings_graphics_lod_factor_summary", "Matches RenderVolumeLODFactor (0.5x–4.0x). Higher keeps distant mesh detail; lower boosts FPS"),
            value = lodFactor,
            onValueChange = { host.setLodFactor(it) },
            valueRange = WorldRenderOptimization.MIN_LOD_FACTOR..WorldRenderOptimization.MAX_LOD_FACTOR,
            unit = SliderValueUnit.MULTIPLIER,
            valueFormatter = lodEffectiveLabel?.let { label -> { label } },
            titleAccessory = lodBadgeLabel?.let { badgeLabel ->
                {
                    BackendCapabilityBadge(
                        label = badgeLabel,
                        modifier = Modifier.testTag("settings_lod_factor_governor_badge"),
                    )
                }
            },
            sliderModifier = Modifier.testTag("settings_lod_factor_slider"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_graphics_ignore_fov_zoom_for_lods_title),
            summary = stringResource(FeatureSettingsR.string.settings_graphics_ignore_fov_zoom_for_lods_summary),
            checked = ignoreFovZoomForLods,
            onCheckedChange = { host.setIgnoreFovZoomForLods(it) },
            modifier = Modifier.testTag("settings_ignore_fov_zoom_for_lods_switch"),
        )
        val clampedMaxArc = RenderSettingBounds.clampMaxAvatarComplexity(maxArc)
        val maxArcUnlimitedLabel = viewerStringResource(
            "settings_graphics_max_non_impostor_avatars_unlimited",
            "Unlimited",
        )
        val effectiveMaxArc = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
            userMaxAvatarComplexity = clampedMaxArc,
            avatarComplexityScale = activeGovernorBudget.avatarComplexityScale,
            deviceTier = deviceTier,
        )
        val maxArcScaledDown = (clampedMaxArc > 0 && effectiveMaxArc in 1 until clampedMaxArc) ||
            (clampedMaxArc <= 0 && effectiveMaxArc > 0)
        val maxArcBadgeLabel = controlCap.sliderGovernorBadgeKey(maxArcScaledDown)?.localizedLabel()
        val maxArcEffectiveLabel = if (maxArcBadgeLabel != null) {
            viewerStringResource(
                "settings_graphics_slider_effective_value",
                "%1\$s (active %2\$s)",
                formatMaxAvatarComplexityLabel(clampedMaxArc, maxArcUnlimitedLabel),
                formatMaxAvatarComplexityLabel(effectiveMaxArc, maxArcUnlimitedLabel),
            )
        } else {
            null
        }
        ThemedLabeledSlider(
            label = viewerStringResource("settings_graphics_max_arc_label", "Max Avatar Complexity (ARC)"),
            summary = viewerStringResource("settings_graphics_max_arc_summary", "Residents exceeding this score render as tinted JellyDoll silhouettes to protect framerate"),
            value = maxAvatarComplexityToSliderValue(clampedMaxArc),
            onValueChange = { host.setMaxAvatarComplexity(sliderValueToMaxAvatarComplexity(it)) },
            valueRange = MAX_AVATAR_COMPLEXITY_SLIDER_MIN..MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
            unit = SliderValueUnit.INTEGER,
            valueFormatter = { sliderValue ->
                val mapped = sliderValueToMaxAvatarComplexity(sliderValue)
                if (mapped == clampedMaxArc && maxArcEffectiveLabel != null) {
                    maxArcEffectiveLabel
                } else {
                    formatMaxAvatarComplexityLabel(mapped, maxArcUnlimitedLabel)
                }
            },
            titleAccessory = maxArcBadgeLabel?.let { badgeLabel ->
                {
                    BackendCapabilityBadge(
                        label = badgeLabel,
                        modifier = Modifier.testTag("settings_arc_governor_badge"),
                    )
                }
            },
            sliderModifier = Modifier.testTag("settings_arc_slider"),
        )
        val effectiveMaxNonImpostors = activeCrowdBudget.maxNonImpostorAvatars
        val maxNonImpostorsCapped = effectiveMaxNonImpostors in 1 until RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS &&
            (maxNonImpostorAvatars <= 0 || effectiveMaxNonImpostors < maxNonImpostorAvatars)
        val maxNonImpostorsBadgeLabel = controlCap.sliderGovernorBadgeKey(maxNonImpostorsCapped)?.localizedLabel()
        MaxNonImpostorAvatarsSliderCard(
            maxNonImpostorAvatars = maxNonImpostorAvatars,
            onMaxNonImpostorAvatarsChange = host::setMaxNonImpostorAvatars,
            safetyCeilingActive = deviceTier == DeviceTier.CONSTRAINED ||
                thermalProtectionActive ||
                effectiveBatterySaver ||
                maxNonImpostorsCapped,
            sliderTestTag = "settings_max_non_impostor_avatars_slider",
            effectiveMaxNonImpostorAvatars = effectiveMaxNonImpostors.takeIf { maxNonImpostorsCapped },
            governorBadgeLabel = maxNonImpostorsBadgeLabel,
            badgeTestTag = "settings_max_non_impostor_avatars_governor_badge",
            embeddedInAccordion = true,
        )
    }

    val avatarQualityOverrideCount = (if (renderFriendsOnly) 1 else 0) +
        (if (alwaysShowFriends) 1 else 0) +
        avatarOverrides.size
    ThemedAccordionSection(
        title = viewerStringResource("avatar_render_settings_open_button", "Avatar Render Settings"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_MESH_AVATAR_QUALITY),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_MESH_AVATAR_QUALITY) },
        activeCount = avatarQualityOverrideCount,
        hasActiveOverride = avatarQualityOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_avatar_quality"),
    ) {
        val avatarQuality = avatarQualityState.resolution
        val avatarQualitySafetyCeilingActive = deviceTier == DeviceTier.CONSTRAINED ||
            thermalProtectionActive ||
            effectiveBatterySaver ||
            activeGovernorBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL ||
            avatarQuality.lodClampedBySafetyCeiling ||
            avatarQuality.secondaryMapsClampedBySafetyCeiling ||
            avatarQuality.attachmentsClampedBySafetyCeiling
        val avatarPbrControlState = controlCap.resolveAvatarPbrControlState(
            requestedMode = avatarPbrMaterialsMode,
            secondaryMapsClampedBySafetyCeiling = avatarQuality.secondaryMapsClampedBySafetyCeiling,
            safetyCeilingActive = avatarQualitySafetyCeilingActive,
        )
        AvatarQualityBudgetControls(
            avatarLodFactor = avatarLodFactor,
            onAvatarLodFactorChange = host::setAvatarLodFactor,
            avatarPbrMaterialsMode = avatarPbrMaterialsMode,
            onAvatarPbrMaterialsModeChange = host::setAvatarPbrMaterialsMode,
            avatarDrawDistanceMeters = avatarDrawDistanceMeters,
            onAvatarDrawDistanceMetersChange = host::setAvatarDrawDistanceMeters,
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            onMaxAttachmentsPerAvatarChange = host::setMaxAttachmentsPerAvatar,
            safetyCeilingActive = avatarQualitySafetyCeilingActive,
            testTagPrefix = "settings",
            avatarQuality = avatarQuality,
            requestedAvatarLodFactor = avatarQualityState.requestedAvatarLodFactor,
            effectiveWorldDrawDistanceMeters = avatarQualityState.effectiveWorldDrawDistanceMeters,
            worldDrawDistanceScaledDown = avatarQualityState.worldDrawDistanceScaledDown,
            governorBadgeLabel = controlCap.governorBadgeKey?.localizedLabel(),
            pbrAutoDisabledForVulkan = controlCap.pbrAutoDisabledForVulkan,
            pbrMaterialsBadgeKey = controlCap.pbrMaterialsBadgeKey,
            avatarPbrControlState = avatarPbrControlState,
            embeddedInAccordion = true,
        )
        val clampedAvatarPhysicsDetail = RenderSettingBounds.clampAvatarPhysicsDetail(avatarPhysicsDetail)
        val effectiveAvatarPhysicsDetail = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = clampedAvatarPhysicsDetail,
            isSelf = true,
            batterySaverEnabled = effectiveBatterySaver,
            governorTier = activeGovernorBudget.tier,
            camDistSq = 0f,
            hasCamera = false,
            deviceTier = deviceTier,
            degradationPriority = activeGovernorBudget.degradationPriority,
        )
        val avatarPhysicsTargetPercent = (clampedAvatarPhysicsDetail * 100f).roundToInt()
        val avatarPhysicsEffectivePercent = (effectiveAvatarPhysicsDetail * 100f).roundToInt()
        val avatarPhysicsScaledDown = clampedAvatarPhysicsDetail > 0f &&
            avatarPhysicsEffectivePercent < avatarPhysicsTargetPercent
        val avatarPhysicsBadgeKey = if (deviceTier == DeviceTier.CONSTRAINED && clampedAvatarPhysicsDetail > 0f) {
            GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
        } else {
            controlCap.sliderGovernorBadgeKey(avatarPhysicsScaledDown)
        }
        val avatarPhysicsBadgeLabel = avatarPhysicsBadgeKey?.localizedLabel()
        val avatarPhysicsEffectiveLabel = if (avatarPhysicsBadgeLabel != null) {
            viewerStringResource(
                "settings_graphics_slider_effective_value",
                "%1\$s (active %2\$s)",
                AccessibleControlsDefaults.formatSliderValue(clampedAvatarPhysicsDetail, SliderValueUnit.PERCENT),
                AccessibleControlsDefaults.formatSliderValue(effectiveAvatarPhysicsDetail, SliderValueUnit.PERCENT),
            )
        } else {
            null
        }
        ThemedLabeledSlider(
            label = viewerStringResource("settings_graphics_avatar_physics_label", "Avatar Physics"),
            summary = when {
                clampedAvatarPhysicsDetail <= 0f ->
                    viewerStringResource("settings_graphics_avatar_physics_summary_off", "Disabled (0%) — static collision volumes.")

                deviceTier == DeviceTier.CONSTRAINED ->
                    stringResource(FeatureSettingsR.string.settings_graphics_avatar_physics_summary_constrained)

                avatarPhysicsScaledDown || thermalProtectionActive || effectiveBatterySaver ->
                    viewerStringResource("settings_graphics_avatar_physics_summary_scaled", "Active — automatically scaled down under battery saver or thermal limits.")

                else -> viewerStringResource("settings_graphics_avatar_physics_summary", "Real-time bounce and sway simulation for avatar physics wearables (breast, belly, butt).")
            },
            value = clampedAvatarPhysicsDetail,
            onValueChange = { host.setAvatarPhysicsDetail(it) },
            valueRange = 0f..1f,
            unit = SliderValueUnit.PERCENT,
            valueFormatter = { sliderValue ->
                val clampedSlider = RenderSettingBounds.clampAvatarPhysicsDetail(sliderValue)
                if (abs(clampedSlider - clampedAvatarPhysicsDetail) < 1e-4f && avatarPhysicsEffectiveLabel != null) {
                    avatarPhysicsEffectiveLabel
                } else {
                    AccessibleControlsDefaults.formatSliderValue(clampedSlider, SliderValueUnit.PERCENT)
                }
            },
            titleAccessory = avatarPhysicsBadgeLabel?.let { badgeLabel ->
                {
                    BackendCapabilityBadge(
                        label = badgeLabel,
                        modifier = Modifier.testTag("settings_avatar_physics_governor_badge"),
                        mergeSemantics = true,
                    )
                }
            },
            sliderModifier = Modifier.testTag("settings_avatar_physics_slider"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("avatar_render_settings_show_friends_only_title", "Show Friends Only"),
            summary = viewerStringResource("avatar_render_settings_show_friends_only_summary", "Hide non-friend avatars and their attachments while keeping self, friends, and the world visible."),
            checked = renderFriendsOnly,
            onCheckedChange = host::setRenderFriendsOnly,
            modifier = Modifier.testTag("settings_show_friends_only_toggle"),
        )
        val friendsSummary = if (maxArc > 0) {
            val arcLabel = "${(maxArc / 1_000f).roundToInt()}k"
            viewerStringResource(
                "avatar_render_settings_always_show_friends_summary",
                "Prioritize friends in full detail above the %1\$s ARC limit, within active device crowd and safety limits",
                arcLabel,
            )
        } else {
            viewerStringResource("avatar_render_settings_always_show_friends_summary_unlimited", "Prioritize friends in full detail when the global ARC limit is active, within active device crowd and safety limits")
        }
        ThemedSwitchRow(
            title = viewerStringResource("avatar_render_settings_always_show_friends_title", "Always show Friends normally"),
            summary = friendsSummary,
            checked = alwaysShowFriends,
            onCheckedChange = host::setAlwaysShowFriends,
            modifier = Modifier.testTag("settings_always_show_friends_toggle"),
        )
        ThemedButton(
            onClick = onOpenAvatarRenderSettings,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_avatar_render_settings_button"),
        ) {
            Text(
                if (avatarOverrides.isNotEmpty()) {
                    viewerStringResource(
                        "avatar_render_settings_open_button_with_count",
                        "Avatar Render Settings (%1\$d)",
                        avatarOverrides.size,
                    )
                } else {
                    viewerStringResource("avatar_render_settings_open_button", "Avatar Render Settings")
                },
            )
        }
    }

    val streamingSkinningOverrideCount = (if (backendCap.gpuSkinningEnabled && !gpuSkinning) 1 else 0) +
        (if (!auroraSettings.progressiveAvatarStreaming) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_hw_bone_skinning", "Hardware Bone Skinning (GPU)"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_MESH_STREAMING_SKINNING),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_MESH_STREAMING_SKINNING) },
        activeCount = streamingSkinningOverrideCount,
        hasActiveOverride = streamingSkinningOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_streaming_skinning"),
    ) {
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_hw_bone_skinning", "Hardware Bone Skinning (GPU)"),
            summary = when {
                !backendCap.gpuSkinningEnabled -> backendCap.gpuSkinningUnsupportedSummary
                gpuSkinning -> backendCap.gpuSkinningActiveSummary
                else -> viewerStringResource("settings_graphics_hw_bone_skinning_summary_off", "Off — CPU vertex skinning fallback for all rigged meshes")
            },
            checked = if (backendCap.gpuSkinningEnabled) gpuSkinning else false,
            enabled = backendCap.gpuSkinningEnabled,
            onCheckedChange = { host.setGpuSkinningEnabled(it) },
            titleAccessory = backendCap.gpuSkinningBadge?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_gpu_skinning_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_progressive_avatar_title", "Progressive Avatar Load-In"),
            summary = viewerStringResource("settings_graphics_progressive_avatar_summary", "Streams your avatar, nearby residents, and worn attachments ahead of world scenery"),
            checked = auroraSettings.progressiveAvatarStreaming,
            onCheckedChange = host::setAuroraProgressiveAvatarStreaming,
            modifier = Modifier.testTag("settings_progressive_avatar_toggle"),
        )
        AvatarLoadingSilhouetteSection(
            selectedMode = auroraSettings.avatarLoadingSilhouetteMode,
            onSelectMode = host::setAuroraAvatarLoadingSilhouetteMode,
        )
    }
}
