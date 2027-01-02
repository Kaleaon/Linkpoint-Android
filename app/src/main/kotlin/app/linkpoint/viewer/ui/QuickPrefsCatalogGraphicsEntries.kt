package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal fun buildGraphicsAndPhototoolsCatalogEntries(): List<QuickPrefsCatalogEntry> = buildGraphicsDistanceAndAvatarCatalogEntries() +
    buildGraphicsCrowdPerformanceAndEffectsCatalogEntries() +
    buildGraphicsRenderingAndOverlaysCatalogEntries()

internal fun buildGraphicsDistanceAndAvatarCatalogEntries(): List<QuickPrefsCatalogEntry> = listOf(
    quickPrefsCatalogEntry(
        prefKey = "draw_distance_meters",
        titleRes = R.string.settings_graphics_draw_distance_label,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = RenderSettingBounds.MIN_DRAW_DISTANCE_METERS,
            defaultMax = RenderSettingBounds.MAX_DRAW_DISTANCE_METERS,
            defaultStep = 8f,
            unit = SliderValueUnit.METERS,
            readValue = { it.drawDistanceMeters.collectAsStateWithLifecycle().value },
            writeValue = { host, value -> host.setDrawDistanceMeters(value) },
            valueFormatter = { value, locale -> "${LocaleFormatters.formatInteger(value.roundToInt(), locale)} m" },
            rangeFormatter = { min, max, locale ->
                "${LocaleFormatters.formatInteger(min.roundToInt(), locale)}–" +
                    "${LocaleFormatters.formatInteger(max.roundToInt(), locale)} m"
            },
            readPolicyState = { host, _, controlCap, budget, locale ->
                val target by host.drawDistanceMeters.collectAsStateWithLifecycle()
                val effective = controlCap.effectiveDrawDistanceMeters(
                    rawDrawDistanceMeters = target,
                    drawDistanceScale = budget.drawDistanceScale,
                )
                val badgeLabel = controlCap.sliderGovernorBadgeKey(effective < target - 0.5f)?.localizedLabel()
                governorPolicyState(
                    badgeLabel = badgeLabel,
                    targetLabel = "${LocaleFormatters.formatInteger(target.roundToInt(), locale)} m",
                    effectiveLabel = "${LocaleFormatters.formatInteger(effective.roundToInt(), locale)} m",
                )
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "max_avatar_complexity",
        titleRes = R.string.world_quick_prefs_max_avatar_complexity_label,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = MAX_AVATAR_COMPLEXITY_SLIDER_MIN,
            defaultMax = MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
            defaultStep = MAX_AVATAR_COMPLEXITY_SLIDER_STEP,
            unit = SliderValueUnit.INTEGER,
            readValue = { maxAvatarComplexityToSliderValue(it.maxAvatarComplexity.collectAsStateWithLifecycle().value) },
            writeValue = { host, value -> host.setMaxAvatarComplexity(sliderValueToMaxAvatarComplexity(value)) },
            valueFormatter = { value, locale ->
                formatMaxAvatarComplexityCompactLabel(
                    limit = sliderValueToMaxAvatarComplexity(value),
                    unlimitedLabel = "Unlimited",
                    locale = locale,
                )
            },
            rangeFormatter = { min, max, locale ->
                val minMapped = sliderValueToMaxAvatarComplexity(min)
                val maxMapped = sliderValueToMaxAvatarComplexity(max)
                val minLabel = if (minMapped == RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED) {
                    "Unlimited"
                } else {
                    "${LocaleFormatters.formatInteger((minMapped / 1_000f).roundToInt(), locale)}k"
                }
                if (maxMapped == RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED) {
                    "$minLabel ARC–Unlimited"
                } else {
                    val maxLabel = "${LocaleFormatters.formatInteger((maxMapped / 1_000f).roundToInt(), locale)}k"
                    "$minLabel–$maxLabel ARC"
                }
            },
            readPolicyState = { _, rawValue, controlCap, budget, locale ->
                val rawArc = sliderValueToMaxAvatarComplexity(rawValue)
                val effectiveArc = controlCap.effectiveMaxAvatarComplexity(
                    rawMaxAvatarComplexity = rawArc,
                    avatarComplexityScale = budget.avatarComplexityScale,
                )
                val capped = controlCap.isMaxAvatarComplexityCapped(rawArc, effectiveArc)
                val badgeLabel = controlCap.sliderGovernorBadgeKey(capped)?.localizedLabel()
                val effectiveLabel = if (capped) {
                    val unlimitedLabel = stringResource(R.string.settings_graphics_max_non_impostor_avatars_unlimited)
                    effectiveSliderLabel(
                        formatMaxAvatarComplexityCompactLabel(rawArc, unlimitedLabel, locale),
                        formatMaxAvatarComplexityCompactLabel(effectiveArc, unlimitedLabel, locale),
                    )
                } else {
                    null
                }
                QuickPrefsControlPolicyState(effectiveValueLabel = effectiveLabel, badgeLabel = badgeLabel)
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "max_non_impostor_avatars",
        titleRes = R.string.settings_graphics_max_non_impostor_avatars_label,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = MAX_NON_IMPOSTOR_SLIDER_MIN,
            defaultMax = MAX_NON_IMPOSTOR_SLIDER_MAX,
            defaultStep = 1f,
            unit = SliderValueUnit.INTEGER,
            readValue = { maxNonImpostorAvatarsToSliderValue(it.maxNonImpostorAvatars.collectAsStateWithLifecycle().value) },
            writeValue = { host, value -> host.setMaxNonImpostorAvatars(sliderValueToMaxNonImpostorAvatars(value)) },
            valueFormatter = { value, locale ->
                when (val mapped = sliderValueToMaxNonImpostorAvatars(value)) {
                    RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> "Auto"
                    RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> "Unlimited"
                    else -> LocaleFormatters.formatInteger(mapped, locale)
                }
            },
            rangeFormatter = { _, _, _ -> "Auto–Unlimited" },
            readPolicyState = { host, _, controlCap, budget, locale ->
                val target by host.maxNonImpostorAvatars.collectAsStateWithLifecycle()
                val crowdBudget = SharedCrowdBudgetPolicy.resolve(
                    tierPolicy = controlCap.tierPolicy,
                    budget = budget,
                    userMaxNonImpostorAvatars = target,
                )
                val effective = crowdBudget.maxNonImpostorAvatars
                val capped = effective in 1 until RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS &&
                    (target <= 0 || effective < target)
                val badgeLabel = controlCap.sliderGovernorBadgeKey(capped)?.localizedLabel()
                val targetLabel = when (RenderSettingBounds.clampMaxNonImpostorAvatars(target)) {
                    RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> "Auto"
                    RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> "Unlimited"
                    else -> LocaleFormatters.formatInteger(target, locale)
                }
                governorPolicyState(
                    badgeLabel = badgeLabel,
                    targetLabel = targetLabel,
                    effectiveLabel = LocaleFormatters.formatInteger(effective, locale),
                )
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "avatar_lod_factor",
        titleRes = R.string.settings_graphics_avatar_lod_label,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = AVATAR_LOD_SLIDER_MIN,
            defaultMax = AVATAR_LOD_SLIDER_MAX,
            defaultStep = 0.25f,
            unit = SliderValueUnit.MULTIPLIER,
            readValue = { avatarLodFactorToSliderValue(it.avatarLodFactor.collectAsStateWithLifecycle().value) },
            writeValue = { host, value -> host.setAvatarLodFactor(sliderValueToAvatarLodFactor(value)) },
            valueFormatter = { value, locale ->
                val mapped = sliderValueToAvatarLodFactor(value)
                if (mapped <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
                    "Match World"
                } else {
                    LocaleFormatters.formatMultiplier(mapped, locale = locale)
                }
            },
            rangeFormatter = { _, max, locale ->
                "Match World–${LocaleFormatters.formatDecimal(max, decimals = 1, template = "%sx", locale = locale)}"
            },
            readPolicyState = { host, _, controlCap, budget, locale ->
                val target by host.avatarLodFactor.collectAsStateWithLifecycle()
                val clampedTarget = RenderSettingBounds.clampAvatarLodFactor(target)
                val avatarQualityState = rememberAvatarQualityUiState(host, controlCap, budget)
                val resolution = avatarQualityState.resolution
                val lodScaledOrClamped = resolution.lodClampedBySafetyCeiling ||
                    resolution.effectiveAvatarLodFactor < avatarQualityState.requestedAvatarLodFactor - 0.01f
                val badgeLabel = controlCap.sliderGovernorBadgeKey(lodScaledOrClamped)?.localizedLabel()
                val targetLabel = if (clampedTarget <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
                    stringResource(UiComponentsR.string.settings_graphics_avatar_lod_match_world)
                } else {
                    LocaleFormatters.formatMultiplier(clampedTarget, locale = locale)
                }
                val effectiveLabel = LocaleFormatters.formatMultiplier(resolution.effectiveAvatarLodFactor, locale = locale)
                QuickPrefsControlPolicyState(
                    effectiveValueLabel = if (lodScaledOrClamped) effectiveSliderLabel(targetLabel, effectiveLabel) else null,
                    summary = if (lodScaledOrClamped) stringResource(UiComponentsR.string.settings_graphics_avatar_lod_summary_ceiling) else null,
                    badgeLabel = badgeLabel,
                )
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "avatar_pbr_materials_mode",
        titleRes = R.string.settings_graphics_avatar_pbr_mode_label,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = AvatarPbrMaterialsMode.entries.map { mode ->
                QuickPrefsChoiceOption(id = mode.key, labelRes = mode.shortLabelRes)
            },
            readState = { host -> readAvatarPbrQuickPrefsChoiceState(host) },
            writeSelectedId = { host, key ->
                AvatarPbrMaterialsMode.entries.firstOrNull { it.key == key }
                    ?.let(host::setAvatarPbrMaterialsMode)
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "avatar_draw_distance_meters",
        titleRes = R.string.settings_graphics_avatar_draw_distance_label,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = AVATAR_DRAW_DISTANCE_SLIDER_MIN,
            defaultMax = AVATAR_DRAW_DISTANCE_SLIDER_MAX,
            defaultStep = 16f,
            unit = SliderValueUnit.METERS,
            readValue = { avatarDrawDistanceToSliderValue(it.avatarDrawDistanceMeters.collectAsStateWithLifecycle().value) },
            writeValue = { host, value -> host.setAvatarDrawDistanceMeters(sliderValueToAvatarDrawDistance(value)) },
            valueFormatter = { value, locale ->
                val mapped = sliderValueToAvatarDrawDistance(value)
                if (mapped <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
                    "Match World"
                } else {
                    "${LocaleFormatters.formatInteger(mapped.roundToInt(), locale)} m"
                }
            },
            rangeFormatter = { _, max, locale ->
                "Match World–${LocaleFormatters.formatInteger(max.roundToInt(), locale)} m"
            },
            readPolicyState = { host, _, controlCap, budget, locale ->
                val target by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
                val clampedTarget = RenderSettingBounds.clampAvatarDrawDistance(target)
                val avatarQualityState = rememberAvatarQualityUiState(host, controlCap, budget)
                val resolvedAvatarDraw = avatarQualityState.resolution.effectiveAvatarDrawDistanceMeters
                val activeAvatarDrawMeters: Float? = when {
                    resolvedAvatarDraw != null -> resolvedAvatarDraw.takeIf {
                        clampedTarget <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD || it < clampedTarget - 0.5f
                    }

                    clampedTarget <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD &&
                        avatarQualityState.worldDrawDistanceScaledDown ->
                        avatarQualityState.effectiveWorldDrawDistanceMeters

                    else -> null
                }
                val drawDistanceRestricted = activeAvatarDrawMeters != null
                val badgeLabel = controlCap.sliderGovernorBadgeKey(
                    drawDistanceRestricted && avatarQualityState.worldDrawDistanceScaledDown,
                )?.localizedLabel()
                val targetLabel = if (clampedTarget <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
                    stringResource(UiComponentsR.string.settings_graphics_avatar_draw_distance_match_world)
                } else {
                    "${LocaleFormatters.formatInteger(clampedTarget.roundToInt(), locale)} m"
                }
                QuickPrefsControlPolicyState(
                    effectiveValueLabel = activeAvatarDrawMeters?.let { activeDist ->
                        effectiveSliderLabel(targetLabel, "${LocaleFormatters.formatInteger(activeDist.roundToInt(), locale)} m")
                    },
                    summary = if (drawDistanceRestricted) stringResource(UiComponentsR.string.settings_graphics_avatar_draw_distance_summary_ceiling) else null,
                    badgeLabel = badgeLabel,
                )
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "max_local_lights",
        titleRes = R.string.settings_graphics_max_local_lights_label,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO.toFloat(),
            defaultMax = RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS.toFloat(),
            defaultStep = 1f,
            unit = SliderValueUnit.INTEGER,
            readValue = { RenderSettingBounds.clampMaxLocalLights(it.maxLocalLights.collectAsStateWithLifecycle().value).toFloat() },
            writeValue = { host, value -> host.setMaxLocalLights(value.roundToInt()) },
            valueFormatter = { value, locale ->
                when (val mapped = RenderSettingBounds.clampMaxLocalLights(value.roundToInt())) {
                    RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO -> "Auto"
                    RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> "Off (0)"
                    else -> LocaleFormatters.formatInteger(mapped, locale)
                }
            },
            rangeFormatter = { _, max, locale -> "Auto–${LocaleFormatters.formatInteger(max.roundToInt(), locale)}" },
            readPolicyState = { host, rawValue, controlCap, budget, locale ->
                val effectsBudgetTier by host.effectsBudgetTier.collectAsStateWithLifecycle()
                val clampedTarget = RenderSettingBounds.clampMaxLocalLights(rawValue.roundToInt())
                val lightsState = controlCap.resolveLocalLightsControlState(
                    effectsBudgetTier = effectsBudgetTier,
                    userMaxLocalLights = clampedTarget,
                    localLightScale = budget.localLightScale,
                )
                val targetLabel = when (clampedTarget) {
                    RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO -> stringResource(R.string.settings_graphics_max_local_lights_auto)
                    RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> stringResource(R.string.settings_graphics_max_local_lights_off)
                    else -> LocaleFormatters.formatInteger(clampedTarget, locale)
                }
                QuickPrefsControlPolicyState(
                    effectiveValueLabel = if (lightsState.isCapped) {
                        effectiveSliderLabel(targetLabel, LocaleFormatters.formatInteger(lightsState.effectiveMaxLocalLights, locale))
                    } else {
                        null
                    },
                    badgeLabel = lightsState.badgeKey?.localizedLabel(),
                )
            },
        ),
    ),
)

internal fun buildGraphicsCrowdPerformanceAndEffectsCatalogEntries(): List<QuickPrefsCatalogEntry> = listOf(
    quickPrefsCatalogEntry(
        prefKey = "max_attachments_per_avatar",
        titleRes = R.string.settings_graphics_max_attachments_per_avatar_label,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = MAX_ATTACHMENTS_SLIDER_MIN,
            defaultMax = MAX_ATTACHMENTS_SLIDER_MAX,
            defaultStep = 1f,
            unit = SliderValueUnit.INTEGER,
            readValue = { maxAttachmentsPerAvatarToSliderValue(it.maxAttachmentsPerAvatar.collectAsStateWithLifecycle().value) },
            writeValue = { host, value -> host.setMaxAttachmentsPerAvatar(sliderValueToMaxAttachmentsPerAvatar(value)) },
            valueFormatter = { value, locale ->
                when (val mapped = sliderValueToMaxAttachmentsPerAvatar(value)) {
                    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> "Auto"
                    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> "Unlimited"
                    else -> LocaleFormatters.formatInteger(mapped, locale)
                }
            },
            rangeFormatter = { _, _, _ -> "Auto–Unlimited" },
            readPolicyState = { host, _, controlCap, budget, locale ->
                val target by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
                val clampedTarget = RenderSettingBounds.clampMaxAttachmentsPerAvatar(target)
                val avatarQualityState = rememberAvatarQualityUiState(host, controlCap, budget)
                val resolution = avatarQualityState.resolution
                val governorBadgeActive = controlCap.sliderGovernorBadgeKey(true) != null
                val cappedActiveAttachments = resolution.maxAttachmentsPerAvatar.takeIf { activeCap ->
                    activeCap in 1 until RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR && (
                        resolution.attachmentsClampedBySafetyCeiling ||
                            (governorBadgeActive && clampedTarget == RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO) ||
                            clampedTarget == RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED ||
                            (clampedTarget > 0 && activeCap < clampedTarget)
                        )
                }
                val badgeLabel = controlCap.sliderGovernorBadgeKey(cappedActiveAttachments != null)?.localizedLabel()
                val targetLabel = when (clampedTarget) {
                    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO ->
                        stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_tick_auto)

                    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED ->
                        stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_unlimited)

                    else -> LocaleFormatters.formatInteger(clampedTarget, locale)
                }
                QuickPrefsControlPolicyState(
                    effectiveValueLabel = cappedActiveAttachments?.let { activeCap ->
                        effectiveSliderLabel(targetLabel, LocaleFormatters.formatInteger(activeCap, locale))
                    },
                    summary = if (cappedActiveAttachments != null) stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_summary_ceiling) else null,
                    badgeLabel = badgeLabel,
                )
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "show_hover_text",
        titleRes = R.string.world_quick_prefs_hover_text,
        control = privacyShieldLabelToggle(
            readEffective = { host, shield ->
                shield.effectiveShowHoverText(host.showHoverText.collectAsStateWithLifecycle().value)
            },
            write = { host, enabled -> host.setShowHoverText(enabled) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "show_avatar_nameplates",
        titleRes = R.string.world_quick_prefs_avatar_nameplates,
        control = privacyShieldLabelToggle(
            readEffective = { host, shield ->
                shield.effectiveShowAvatarNameplates(
                    savedShowAvatarNameplates = host.showAvatarNameplates.collectAsStateWithLifecycle().value,
                    rlvaAllowsNames = true,
                )
            },
            write = { host, enabled -> host.setShowAvatarNameplates(enabled) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "mesh_lod_factor",
        titleRes = R.string.world_quick_prefs_catalog_item_mesh_lod_factor,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = RenderSettingBounds.MIN_LOD_FACTOR,
            defaultMax = RenderSettingBounds.MAX_LOD_FACTOR,
            defaultStep = 0.25f,
            unit = SliderValueUnit.MULTIPLIER,
            readValue = { it.lodFactor.collectAsStateWithLifecycle().value },
            writeValue = { host, value -> host.setLodFactor(value) },
            valueFormatter = { value, locale -> LocaleFormatters.formatMultiplier(value, locale = locale) },
            rangeFormatter = { min, max, locale ->
                "${LocaleFormatters.formatDecimal(min, decimals = 1, locale = locale)}–" +
                    LocaleFormatters.formatDecimal(max, decimals = 1, template = "%sx", locale = locale)
            },
            readPolicyState = { host, _, controlCap, budget, locale ->
                val target by host.lodFactor.collectAsStateWithLifecycle()
                val effective = controlCap.effectiveLodFactor(
                    rawLodFactor = target,
                    lodScaleMultiplier = budget.lodScaleMultiplier,
                )
                val badgeLabel = controlCap.sliderGovernorBadgeKey(effective < target - 0.01f)?.localizedLabel()
                governorPolicyState(
                    badgeLabel = badgeLabel,
                    targetLabel = LocaleFormatters.formatMultiplier(target, locale = locale),
                    effectiveLabel = LocaleFormatters.formatMultiplier(effective, locale = locale),
                )
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "max_drawn_objects",
        titleRes = R.string.world_quick_prefs_catalog_item_max_drawn_objects,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = RenderSettingBounds.MIN_DRAWN_OBJECTS.toFloat(),
            defaultMax = RenderSettingBounds.MAX_DRAWN_OBJECTS.toFloat(),
            defaultStep = 50f,
            unit = SliderValueUnit.INTEGER,
            readValue = { it.maxDrawnObjects.collectAsStateWithLifecycle().value.toFloat() },
            writeValue = { host, value -> host.setMaxDrawnObjects(value.roundToInt()) },
            valueFormatter = { value, locale -> LocaleFormatters.formatInteger(value.roundToInt(), locale) },
            rangeFormatter = { min, max, locale ->
                "${LocaleFormatters.formatInteger(min.roundToInt(), locale)}–" +
                    LocaleFormatters.formatInteger(max.roundToInt(), locale)
            },
            readPolicyState = { host, _, controlCap, budget, locale ->
                val target by host.maxDrawnObjects.collectAsStateWithLifecycle()
                val effective = controlCap.effectiveMaxDrawnObjects(
                    rawMaxDrawnObjects = target,
                    drawnObjectsScale = budget.drawnObjectsScale,
                )
                val badgeLabel = controlCap.sliderGovernorBadgeKey(effective < target)?.localizedLabel()
                governorPolicyState(
                    badgeLabel = badgeLabel,
                    targetLabel = LocaleFormatters.formatInteger(target, locale),
                    effectiveLabel = LocaleFormatters.formatInteger(effective, locale),
                )
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "avatar_physics_detail",
        titleRes = R.string.world_quick_prefs_catalog_item_avatar_physics_detail,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = RenderSettingBounds.MIN_AVATAR_PHYSICS_DETAIL,
            defaultMax = RenderSettingBounds.MAX_AVATAR_PHYSICS_DETAIL,
            defaultStep = 0.1f,
            unit = SliderValueUnit.PERCENT,
            readValue = { it.avatarPhysicsDetail.collectAsStateWithLifecycle().value },
            writeValue = { host, value -> host.setAvatarPhysicsDetail(value) },
            valueFormatter = { value, locale -> "${LocaleFormatters.formatInteger((value * 100f).roundToInt(), locale)}%" },
            rangeFormatter = { min, max, locale ->
                "${LocaleFormatters.formatInteger((min * 100f).roundToInt(), locale)}–" +
                    "${LocaleFormatters.formatInteger((max * 100f).roundToInt(), locale)}%"
            },
            readPolicyState = { host, _, controlCap, budget, locale ->
                val target by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
                val clampedTarget = RenderSettingBounds.clampAvatarPhysicsDetail(target)
                val deviceTier = controlCap.tierPolicy.tier
                val effective = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                    baseDetail = clampedTarget,
                    isSelf = true,
                    batterySaverEnabled = controlCap.batterySaverEnabled,
                    governorTier = budget.tier,
                    camDistSq = 0f,
                    hasCamera = false,
                    deviceTier = deviceTier,
                    degradationPriority = budget.degradationPriority,
                )
                val targetPercent = (clampedTarget * 100f).roundToInt()
                val effectivePercent = (effective * 100f).roundToInt()
                val scaledDown = clampedTarget > 0f && effectivePercent < targetPercent
                val badgeKey = if (deviceTier == DeviceTier.CONSTRAINED && clampedTarget > 0f) {
                    GraphicsCapabilityBadgeKey.CONSTRAINED_TIER
                } else {
                    controlCap.sliderGovernorBadgeKey(scaledDown)
                }
                governorPolicyState(
                    badgeLabel = badgeKey?.localizedLabel(),
                    targetLabel = "${LocaleFormatters.formatInteger(targetPercent, locale)}%",
                    effectiveLabel = "${LocaleFormatters.formatInteger(effectivePercent, locale)}%",
                    summary = if (deviceTier == DeviceTier.CONSTRAINED && clampedTarget > 0f) {
                        stringResource(FeatureSettingsR.string.settings_graphics_avatar_physics_summary_constrained)
                    } else {
                        null
                    },
                )
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "glow_on",
        titleRes = R.string.settings_graphics_glow_bloom,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val glowOn by host.glowOn.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                QuickPrefsToggleState(
                    checked = controlCap.effectiveGlowBloomChecked(glowOn),
                    enabled = controlCap.glowBloomEnabled,
                    summary = stringResource(glowBloomSummaryRes(controlCap.glowBloomSummaryKey(glowOn))),
                    badgeLabel = controlCap.glowBloomBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setGlowOn(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "render_friends_only",
        titleRes = R.string.avatar_render_settings_show_friends_only_title,
        control = quickPrefsSimpleToggle(
            read = { it.renderFriendsOnly.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setRenderFriendsOnly(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "always_show_friends",
        titleRes = R.string.avatar_render_settings_always_show_friends_title,
        control = quickPrefsSimpleToggle(
            read = { it.alwaysShowFriends.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setAlwaysShowFriends(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "battery_saver_enabled",
        titleRes = R.string.world_quick_prefs_battery_saver_30fps,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                QuickPrefsToggleState(
                    checked = controlCap.effectiveBatterySaverChecked(batterySaver),
                    enabled = controlCap.isBatterySaverControlEnabled,
                    summary = batterySaverQuickPrefsSummaryText(controlCap.batterySaverSummaryKey(batterySaver)),
                    badgeLabel = controlCap.batterySaverBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setBatterySaverEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "frame_rate_cap",
        titleRes = R.string.frame_rate_cap_title,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = FrameRateCap.entries.map { cap -> QuickPrefsChoiceOption(id = cap.key, labelRes = cap.labelRes()) },
            readState = { host ->
                val cap by host.frameRateCap.collectAsStateWithLifecycle()
                val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
                QuickPrefsChoiceState(
                    selectedId = cap.key,
                    summary = formatVSyncLiveTargetCompactText(
                        decision = runtimePolicy.vsyncDecision,
                        displayTelemetry = runtimePolicy.displayTelemetry,
                        thermalProtectionActive = runtimePolicy.capabilities.thermalProtectionActive,
                    ),
                    badgeLabel = runtimePolicy.frameRateCapBadgeKey?.localizedLabel(),
                )
            },
            writeSelectedId = { host, key -> FrameRateCap.entries.firstOrNull { it.key == key }?.let(host::setFrameRateCap) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "governor_degradation_priority",
        titleRes = R.string.settings_graphics_governor_priority_title,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = GovernorDegradationPriority.entries.map { priority ->
                QuickPrefsChoiceOption(id = priority.key, labelRes = priority.labelRes())
            },
            readState = { host ->
                val priority by host.governorDegradationPriority.collectAsStateWithLifecycle()
                QuickPrefsChoiceState(selectedId = priority.key, summary = stringResource(priority.summaryRes()))
            },
            writeSelectedId = { host, key ->
                GovernorDegradationPriority.entries.firstOrNull { it.key == key }
                    ?.let(host::setGovernorDegradationPriority)
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "anisotropy_level",
        titleRes = R.string.settings_graphics_anisotropy_title,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = RenderSettingBounds.ANISOTROPY_LEVEL_TIERS.map { tier ->
                if (tier <= 1f) {
                    QuickPrefsChoiceOption(id = "${tier.toInt()}x", labelRes = R.string.settings_graphics_anisotropy_off)
                } else {
                    QuickPrefsChoiceOption(id = "${tier.toInt()}x", label = "${tier.toInt()}x")
                }
            },
            readState = { host ->
                val anisotropyLevel by host.anisotropyLevel.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                val clamped = RenderSettingBounds.clampAnisotropyLevel(anisotropyLevel)
                val effective = if (controlCap.anisotropyEnabled) {
                    RenderSettingBounds.ANISOTROPY_LEVEL_TIERS.minBy { abs(it - clamped) }
                } else {
                    RenderSettingBounds.MIN_ANISOTROPY_LEVEL
                }
                QuickPrefsChoiceState(
                    selectedId = "${effective.toInt()}x",
                    enabled = controlCap.anisotropyEnabled,
                    summary = stringResource(R.string.settings_graphics_anisotropy_summary),
                    badgeLabel = controlCap.anisotropyBadgeKey?.localizedLabel(),
                )
            },
            writeSelectedId = { host, id ->
                RenderSettingBounds.ANISOTROPY_LEVEL_TIERS
                    .firstOrNull { "${it.toInt()}x" == id }
                    ?.let(host::setAnisotropyLevel)
            },
        ),
    ),
)

internal fun buildGraphicsRenderingAndOverlaysCatalogEntries(): List<QuickPrefsCatalogEntry> = listOf(
    quickPrefsCatalogEntry(
        prefKey = "effects_budget_tier",
        titleRes = R.string.settings_graphics_effects_budget_title,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = listOf(
                QuickPrefsChoiceOption(EffectsBudgetTier.LOW.key, R.string.settings_graphics_effects_budget_low),
                QuickPrefsChoiceOption(EffectsBudgetTier.MEDIUM.key, R.string.settings_graphics_effects_budget_medium),
                QuickPrefsChoiceOption(EffectsBudgetTier.HIGH.key, R.string.settings_graphics_effects_budget_high),
                QuickPrefsChoiceOption(EffectsBudgetTier.ULTRA.key, R.string.settings_graphics_effects_budget_ultra),
            ),
            readState = { host ->
                val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
                val effectsState = runtimePolicy.effectsBudget
                val controlCap = runtimePolicy.capabilities
                QuickPrefsChoiceState(
                    selectedId = effectsState.effectiveTier.key,
                    summary = effectsBudgetSummaryText(effectsState),
                    badgeLabel = effectsState.badgeKey?.localizedLabel(),
                    isOptionEnabled = { key ->
                        EffectsBudgetTier.entries
                            .firstOrNull { it.key == key }
                            ?.let(controlCap::isEffectsBudgetTierEnabled)
                            ?: true
                    },
                )
            },
            writeSelectedId = { host, key ->
                EffectsBudgetTier.entries.firstOrNull { it.key == key }?.let(host::setEffectsBudgetTier)
            },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "bounce_light_level",
        titleRes = R.string.settings_graphics_bounce_light_title,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = listOf(
                QuickPrefsChoiceOption("0", R.string.settings_graphics_bounce_light_off),
                QuickPrefsChoiceOption("1", R.string.settings_graphics_bounce_light_tint),
                QuickPrefsChoiceOption("2", R.string.settings_graphics_bounce_light_strong),
            ),
            readState = { host ->
                val level by host.bounceLightLevel.collectAsStateWithLifecycle()
                QuickPrefsChoiceState(
                    selectedId = level.coerceIn(0, 2).toString(),
                    summary = stringResource(R.string.settings_graphics_bounce_light_summary),
                )
            },
            writeSelectedId = { host, id -> id.toIntOrNull()?.let(host::setBounceLightLevel) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "terrain_triplanar_enabled",
        titleRes = R.string.settings_graphics_terrain_triplanar_title,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val enabled by host.terrainTriplanarEnabled.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                QuickPrefsToggleState(
                    checked = controlCap.effectiveTerrainTriplanarChecked(enabled),
                    enabled = controlCap.terrainTriplanarEnabled,
                    summary = stringResource(R.string.settings_graphics_terrain_triplanar_summary),
                    badgeLabel = controlCap.terrainTriplanarBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setTerrainTriplanarEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "volumetric_clouds_enabled",
        titleRes = R.string.settings_graphics_volumetric_clouds_title,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val enabled by host.volumetricCloudsEnabled.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                QuickPrefsToggleState(
                    checked = controlCap.effectiveVolumetricCloudsChecked(enabled),
                    enabled = controlCap.volumetricCloudsEnabled,
                    summary = stringResource(
                        if (!controlCap.filamentQualityEnabled) R.string.settings_graphics_volumetric_clouds_summary_gles else R.string.settings_graphics_volumetric_clouds_summary,
                    ),
                    badgeLabel = controlCap.volumetricCloudsBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setVolumetricCloudsEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "soft_shadow_pcss_enabled",
        titleRes = R.string.settings_graphics_soft_shadow_pcss_title,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val enabled by host.softShadowPcssEnabled.collectAsStateWithLifecycle()
                val shadowDetail by host.shadowDetail.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                val effectiveShadowDetail = controlCap.effectiveShadowDetail(shadowDetail)
                QuickPrefsToggleState(
                    checked = controlCap.effectiveSoftShadowPcssChecked(enabled, effectiveShadowDetail),
                    enabled = controlCap.isSoftShadowPcssEnabled(effectiveShadowDetail),
                    summary = stringResource(
                        if (!controlCap.filamentQualityEnabled) R.string.settings_graphics_soft_shadow_pcss_summary_gles else R.string.settings_graphics_soft_shadow_pcss_summary,
                    ),
                    badgeLabel = controlCap.softShadowPcssBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setSoftShadowPcssEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "dynamic_resolution_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_dynamic_resolution,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                val backendCap = controlCap.backend
                QuickPrefsToggleState(
                    checked = controlCap.effectiveDynamicResolutionChecked(dynamicResolution),
                    enabled = backendCap.dynamicResolutionEnabled && controlCap.dynamicResolutionEnabled,
                    summary = dynamicResolutionSummaryText(
                        summaryKey = controlCap.dynamicResolutionSummaryKey(dynamicResolution),
                        backendCap = backendCap,
                        controlCap = controlCap,
                    ),
                    badgeLabel = backendCap.dynamicResolutionBadge
                        ?: controlCap.dynamicResolutionBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setDynamicResolutionEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "pbr_materials_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_pbr_materials,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val pbrMaterialsEnabled by host.pbrMaterialsEnabled.collectAsStateWithLifecycle()
                val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                QuickPrefsToggleState(
                    checked = controlCap.effectivePbrMaterialsChecked(pbrMaterialsEnabled),
                    enabled = controlCap.pbrMaterialsControlEnabled,
                    summary = pbrMaterialsSummaryText(
                        summaryKey = controlCap.pbrMaterialsSummaryKey(pbrMaterialsEnabled),
                        vulkanVersionLabel = renderBackendStatus.vulkanCapability.versionLabel,
                    ),
                    badgeLabel = controlCap.pbrMaterialsBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setPbrMaterialsEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "render_attached_lights",
        titleRes = R.string.settings_graphics_render_attached_lights_title,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val enabled by host.renderAttachedLights.collectAsStateWithLifecycle()
                QuickPrefsToggleState(
                    checked = enabled,
                    summary = stringResource(R.string.settings_graphics_render_attached_lights_summary),
                )
            },
            write = { host, v -> host.setRenderAttachedLights(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "dynamic_sky_ibl",
        titleRes = R.string.world_quick_prefs_catalog_item_dynamic_sky_ibl,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                val backendCap = controlCap.backend
                QuickPrefsToggleState(
                    checked = if (backendCap.dynamicSkyIblEnabled) skyIbl else false,
                    enabled = backendCap.dynamicSkyIblEnabled,
                    summary = when {
                        !backendCap.dynamicSkyIblEnabled -> backendCap.dynamicSkyIblUnsupportedSummary
                        skyIbl -> stringResource(R.string.settings_graphics_atmospheric_sky_summary_active)
                        else -> stringResource(R.string.settings_graphics_atmospheric_sky_summary_off)
                    },
                    badgeLabel = backendCap.dynamicSkyIblBadge,
                )
            },
            write = { host, v -> host.setDynamicSkyIbl(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "ssr_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_ssr,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
                val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                QuickPrefsToggleState(
                    checked = controlCap.effectiveSsrChecked(ssrEnabled, skyIbl),
                    enabled = controlCap.isSsrEnabled(skyIbl),
                    summary = stringResource(ssrSummaryRes(controlCap.ssrSummaryKey(ssrEnabled, skyIbl))),
                    badgeLabel = controlCap.ssrBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setSsrEnabled(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "adaptive_exposure",
        titleRes = R.string.world_quick_prefs_catalog_item_adaptive_exposure,
        control = QuickPrefsControlSpec.Toggle(
            readState = { host ->
                val adaptiveExposure by host.adaptiveExposure.collectAsStateWithLifecycle()
                val controlCap = rememberGraphicsControlCapabilities(host)
                QuickPrefsToggleState(
                    checked = controlCap.effectiveAdaptiveExposureChecked(adaptiveExposure),
                    enabled = controlCap.adaptiveExposureEnabled,
                    summary = stringResource(
                        adaptiveExposureSummaryRes(controlCap.adaptiveExposureSummaryKey(adaptiveExposure)),
                    ),
                    badgeLabel = controlCap.adaptiveExposureBadgeKey?.localizedLabel(),
                )
            },
            write = { host, v -> host.setAdaptiveExposure(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "show_property_lines",
        titleRes = R.string.world_quick_prefs_property_lines,
        control = quickPrefsSimpleToggle(
            read = { it.showPropertyLines.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setShowPropertyLines(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "show_land_owners",
        titleRes = R.string.world_quick_prefs_land_owners,
        control = quickPrefsSimpleToggle(
            read = { it.showLandOwners.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setShowLandOwners(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "ban_line_mode",
        titleRes = R.string.world_quick_prefs_catalog_item_ban_line_mode,
        control = QuickPrefsControlSpec.SegmentedChoice(
            options = listOf(
                QuickPrefsChoiceOption(BanLineMode.HIDE.key, R.string.world_quick_prefs_ban_lines_hide),
                QuickPrefsChoiceOption(BanLineMode.ON_COLLISION.key, R.string.world_quick_prefs_ban_lines_collision),
                QuickPrefsChoiceOption(BanLineMode.ON_PROXIMITY.key, R.string.world_quick_prefs_ban_lines_proximity),
            ),
            readSelectedId = { it.banLineMode.collectAsStateWithLifecycle().value.key },
            writeSelectedId = { host, key -> BanLineMode.entries.firstOrNull { it.key == key }?.let(host::setBanLineMode) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "show_chat_bubbles",
        titleRes = R.string.world_quick_prefs_catalog_item_show_chat_bubbles,
        control = quickPrefsSimpleToggle(
            read = { it.showChatBubbles.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setShowChatBubbles(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = "show_render_stats",
        titleRes = R.string.world_quick_prefs_catalog_item_show_render_stats,
        control = quickPrefsSimpleToggle(
            read = { it.showRenderStats.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setShowRenderStats(v) },
        ),
        developerOnly = true,
    ),
    quickPrefsCatalogEntry(
        prefKey = "show_lag_meter",
        titleRes = R.string.world_quick_prefs_catalog_item_show_lag_meter,
        control = quickPrefsSimpleToggle(
            read = { it.showLagMeter.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setShowLagMeter(v) },
        ),
        developerOnly = true,
    ),
)

@Composable
private fun effectiveSliderLabel(targetLabel: String, effectiveLabel: String): String = stringResource(R.string.settings_graphics_slider_effective_value, targetLabel, effectiveLabel)

private fun privacyShieldLabelToggle(
    readEffective: @Composable (ViewerHost, PrivacyShieldState) -> Boolean,
    write: (ViewerHost, Boolean) -> Unit,
): QuickPrefsControlSpec.Toggle = QuickPrefsControlSpec.Toggle(
    readState = { host ->
        val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
        QuickPrefsToggleState(
            checked = readEffective(host, privacyShield),
            enabled = !privacyShield.isActive,
            summary = if (privacyShield.isActive) stringResource(R.string.world_quick_prefs_labels_hidden_by_privacy_shield) else null,
        )
    },
    write = write,
)

@Composable
private fun governorPolicyState(
    badgeLabel: String?,
    targetLabel: String,
    effectiveLabel: String,
    summary: String? = null,
): QuickPrefsControlPolicyState = QuickPrefsControlPolicyState(
    effectiveValueLabel = badgeLabel?.let { effectiveSliderLabel(targetLabel, effectiveLabel) },
    summary = summary,
    badgeLabel = badgeLabel,
)

@Composable
private fun readAvatarPbrQuickPrefsChoiceState(host: ViewerHost): QuickPrefsChoiceState {
    val mode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
    val controlCap = runtimePolicy.capabilities
    val avatarQualityState = rememberAvatarQualityUiState(host, controlCap, runtimePolicy.governorBudget)
    val avatarPbrState = controlCap.resolveAvatarPbrControlState(
        requestedMode = mode,
        secondaryMapsClampedBySafetyCeiling = avatarQualityState.resolution.secondaryMapsClampedBySafetyCeiling,
    )
    val badgeLabel = avatarPbrState.badgeKey?.localizedLabel()
    val summary = when (avatarPbrState.summaryKey) {
        AvatarPbrSummaryKey.VULKAN_BELOW_1_2,
        AvatarPbrSummaryKey.CONSTRAINED_TIER,
        -> avatarPbrSummaryText(avatarPbrState.summaryKey)

        AvatarPbrSummaryKey.SAFETY_CEILING -> if (avatarPbrState.isSecondaryMapsClamped) {
            val effectiveReadout = effectiveSliderLabel(
                stringResource(mode.shortLabelRes),
                stringResource(AvatarPbrMaterialsMode.BASE_COLOR_ONLY.shortLabelRes),
            )
            "$effectiveReadout — ${avatarPbrSummaryText(AvatarPbrSummaryKey.SAFETY_CEILING)}"
        } else {
            null
        }

        AvatarPbrSummaryKey.AVAILABLE -> null
    }
    return QuickPrefsChoiceState(
        selectedId = mode.key,
        enabled = true,
        summary = summary,
        badgeLabel = badgeLabel,
        isOptionEnabled = { key ->
            AvatarPbrMaterialsMode.entries
                .firstOrNull { it.key == key }
                ?.let(avatarPbrState::isModeEnabled)
                ?: true
        },
    )
}
