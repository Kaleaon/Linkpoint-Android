package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.FlycamState
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Live state snapshot for a pinned toggle control, including runtime policy overrides. */
data class QuickPrefsToggleState(
    val checked: Boolean,
    val enabled: Boolean = true,
    val summary: String? = null,
    val badgeLabel: String? = null,
)

/** Optional live runtime policy annotations for a pinned slider control. */
data class QuickPrefsControlPolicyState(
    val effectiveValueLabel: String? = null,
    val summary: String? = null,
    val badgeLabel: String? = null,
)

/** Live state snapshot for a pinned segmented-choice control, including runtime policy overrides. */
data class QuickPrefsChoiceState(
    val selectedId: String,
    val enabled: Boolean = true,
    val summary: String? = null,
    val badgeLabel: String? = null,
    val isOptionEnabled: ((String) -> Boolean)? = null,
)

/** Option metadata for a pinned segmented-choice control. */
data class QuickPrefsChoiceOption(
    val id: String,
    @param:StringRes val labelRes: Int = 0,
    val label: String? = null,
)

/** Control type and live [ViewerHost] binding for a [QuickPrefsCatalogEntry]. */
sealed interface QuickPrefsControlSpec {
    data class Toggle(
        val readState: @Composable (ViewerHost) -> QuickPrefsToggleState,
        val write: (ViewerHost, Boolean) -> Unit,
    ) : QuickPrefsControlSpec

    data class Slider(
        val defaultMin: Float,
        val defaultMax: Float,
        val defaultStep: Float,
        val unit: SliderValueUnit,
        val readValue: @Composable (ViewerHost) -> Float,
        val writeValue: (ViewerHost, Float) -> Unit,
        val valueFormatter: (Float, Locale) -> String,
        val rangeFormatter: (Float, Float, Locale) -> String,
        val readPolicyState: (@Composable (ViewerHost, Float, GraphicsControlCapabilities, AdaptiveFrameGovernor.BudgetSnapshot, Locale) -> QuickPrefsControlPolicyState)? = null,
    ) : QuickPrefsControlSpec

    data class SegmentedChoice(
        val options: List<QuickPrefsChoiceOption>,
        val readSelectedId: @Composable (ViewerHost) -> String = { "" },
        val writeSelectedId: (ViewerHost, String) -> Unit,
        val readState: (@Composable (ViewerHost) -> QuickPrefsChoiceState)? = null,
    ) : QuickPrefsControlSpec
}

/**
 * Curated, fail-closed catalog entry mapping a safe [PrefsKeyRegistry] key to localized metadata
 * and live [ViewerHost] getters/setters.
 */
data class QuickPrefsCatalogEntry(
    val prefKey: String,
    val category: SettingsCategory,
    @param:StringRes val titleRes: Int,
    val control: QuickPrefsControlSpec,
    val developerOnly: Boolean = false,
)

/**
 * Curated Quick-Prefs control catalog.
 *
 * Security invariant: every entry is validated against [PrefsKeyRegistry.isExcludedKey] and
 * [PrefsKeyRegistry.resolve] so keys in `EXCLUDED_EXACT_KEYS`, `EXCLUDED_PREFIXES`, or unmapped
 * internal preferences can never be exposed or pinned.
 */
object QuickPrefsCatalog {

    val entries: List<QuickPrefsCatalogEntry> = buildCatalogEntries().filter { entry ->
        !PrefsKeyRegistry.isExcludedKey(entry.prefKey) &&
            PrefsKeyRegistry.resolve(entry.prefKey) != null
    }

    private val byPrefKey: Map<String, QuickPrefsCatalogEntry> = entries.associateBy { it.prefKey }

    val validPrefKeys: Set<String> = byPrefKey.keys

    val developerOnlyPrefKeys: List<String> = entries
        .filter { it.developerOnly }
        .map { it.prefKey }

    fun findByPrefKey(prefKey: String): QuickPrefsCatalogEntry? = byPrefKey[prefKey.trim()]

    fun isVisible(
        entry: QuickPrefsCatalogEntry,
        developerModeEnabled: Boolean,
    ): Boolean = !entry.developerOnly || developerModeEnabled

    fun visibleEntries(developerModeEnabled: Boolean): List<QuickPrefsCatalogEntry> = entries.filter { entry ->
        isVisible(entry, developerModeEnabled)
    }

    fun visiblePinnedControls(
        pinnedControls: List<QuickPrefsPinnedControl>,
        developerModeEnabled: Boolean,
    ): List<Pair<QuickPrefsPinnedControl, QuickPrefsCatalogEntry>> = pinnedControls.mapNotNull { pinned ->
        findByPrefKey(pinned.prefKey)
            ?.takeIf { entry -> isVisible(entry, developerModeEnabled) }
            ?.let { entry -> pinned to entry }
    }

    @Composable
    fun controlTypeSummary(
        entry: QuickPrefsCatalogEntry,
        pinned: QuickPrefsPinnedControl? = null,
    ): String = when (val spec = entry.control) {
        is QuickPrefsControlSpec.Toggle -> stringResource(R.string.world_quick_prefs_catalog_type_toggle)

        is QuickPrefsControlSpec.SegmentedChoice -> stringResource(R.string.world_quick_prefs_catalog_type_choice)

        is QuickPrefsControlSpec.Slider -> {
            val bounds = pinned?.resolveSliderBounds(
                defaultMin = spec.defaultMin,
                defaultMax = spec.defaultMax,
                defaultStep = spec.defaultStep,
            )
            val min = bounds?.min ?: spec.defaultMin
            val max = bounds?.max ?: spec.defaultMax
            val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
            stringResource(
                R.string.world_quick_prefs_catalog_type_slider_range,
                spec.rangeFormatter(min, max, activeLocale),
            )
        }
    }

    private fun buildCatalogEntries(): List<QuickPrefsCatalogEntry> = listOf(
        // ---- Graphics & Phototools ----
        catalogEntry(
            prefKey = "draw_distance_meters",
            titleRes = R.string.settings_graphics_draw_distance_label,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = RenderSettingBounds.MIN_DRAW_DISTANCE_METERS,
                defaultMax = RenderSettingBounds.MAX_DRAW_DISTANCE_METERS,
                defaultStep = 8f,
                unit = SliderValueUnit.METERS,
                readValue = { host ->
                    val v by host.drawDistanceMeters.collectAsStateWithLifecycle()
                    v
                },
                writeValue = { host, value -> host.setDrawDistanceMeters(value) },
                valueFormatter = { value, locale ->
                    "${LocaleFormatters.formatInteger(value.roundToInt(), locale)} m"
                },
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
                    val scaledDown = effective < target - 0.5f
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(scaledDown)?.localizedLabel()
                    QuickPrefsControlPolicyState(
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                "${LocaleFormatters.formatInteger(target.roundToInt(), locale)} m",
                                "${LocaleFormatters.formatInteger(effective.roundToInt(), locale)} m",
                            )
                        },
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "max_avatar_complexity",
            titleRes = R.string.world_quick_prefs_max_avatar_complexity_label,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = MAX_AVATAR_COMPLEXITY_SLIDER_MIN,
                defaultMax = MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                defaultStep = MAX_AVATAR_COMPLEXITY_SLIDER_STEP,
                unit = SliderValueUnit.INTEGER,
                readValue = { host ->
                    val v by host.maxAvatarComplexity.collectAsStateWithLifecycle()
                    maxAvatarComplexityToSliderValue(v)
                },
                writeValue = { host, value ->
                    host.setMaxAvatarComplexity(sliderValueToMaxAvatarComplexity(value))
                },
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
                        val unlimitedLabel = stringResource(
                            R.string.settings_graphics_max_non_impostor_avatars_unlimited,
                        )
                        stringResource(
                            R.string.settings_graphics_slider_effective_value,
                            formatMaxAvatarComplexityCompactLabel(
                                limit = rawArc,
                                unlimitedLabel = unlimitedLabel,
                                locale = locale,
                            ),
                            formatMaxAvatarComplexityCompactLabel(
                                limit = effectiveArc,
                                unlimitedLabel = unlimitedLabel,
                                locale = locale,
                            ),
                        )
                    } else {
                        null
                    }
                    QuickPrefsControlPolicyState(
                        effectiveValueLabel = effectiveLabel,
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "max_non_impostor_avatars",
            titleRes = R.string.settings_graphics_max_non_impostor_avatars_label,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = MAX_NON_IMPOSTOR_SLIDER_MIN,
                defaultMax = MAX_NON_IMPOSTOR_SLIDER_MAX,
                defaultStep = 1f,
                unit = SliderValueUnit.INTEGER,
                readValue = { host ->
                    val v by host.maxNonImpostorAvatars.collectAsStateWithLifecycle()
                    maxNonImpostorAvatarsToSliderValue(v)
                },
                writeValue = { host, value ->
                    host.setMaxNonImpostorAvatars(sliderValueToMaxNonImpostorAvatars(value))
                },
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
                    QuickPrefsControlPolicyState(
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                targetLabel,
                                LocaleFormatters.formatInteger(effective, locale),
                            )
                        },
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "avatar_lod_factor",
            titleRes = R.string.settings_graphics_avatar_lod_label,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = AVATAR_LOD_SLIDER_MIN,
                defaultMax = AVATAR_LOD_SLIDER_MAX,
                defaultStep = 0.25f,
                unit = SliderValueUnit.MULTIPLIER,
                readValue = { host ->
                    val v by host.avatarLodFactor.collectAsStateWithLifecycle()
                    avatarLodFactorToSliderValue(v)
                },
                writeValue = { host, value ->
                    host.setAvatarLodFactor(sliderValueToAvatarLodFactor(value))
                },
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
                    val avatarQualityState = rememberAvatarQualityUiState(
                        host = host,
                        controlCap = controlCap,
                        budget = budget,
                    )
                    val resolution = avatarQualityState.resolution
                    val lodScaledOrClamped = resolution.lodClampedBySafetyCeiling ||
                        resolution.effectiveAvatarLodFactor < avatarQualityState.requestedAvatarLodFactor - 0.01f
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(lodScaledOrClamped)?.localizedLabel()
                    val targetLabel = if (clampedTarget <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
                        stringResource(UiComponentsR.string.settings_graphics_avatar_lod_match_world)
                    } else {
                        LocaleFormatters.formatMultiplier(clampedTarget, locale = locale)
                    }
                    QuickPrefsControlPolicyState(
                        effectiveValueLabel = if (lodScaledOrClamped) {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                targetLabel,
                                LocaleFormatters.formatMultiplier(
                                    resolution.effectiveAvatarLodFactor,
                                    locale = locale,
                                ),
                            )
                        } else {
                            null
                        },
                        summary = if (lodScaledOrClamped) {
                            stringResource(UiComponentsR.string.settings_graphics_avatar_lod_summary_ceiling)
                        } else {
                            null
                        },
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "avatar_pbr_materials_mode",
            titleRes = R.string.settings_graphics_avatar_pbr_mode_label,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = AvatarPbrMaterialsMode.entries.map { mode ->
                    QuickPrefsChoiceOption(id = mode.key, labelRes = mode.shortLabelRes)
                },
                readState = { host ->
                    val mode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
                    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
                    val controlCap = runtimePolicy.capabilities
                    val avatarQualityState = rememberAvatarQualityUiState(
                        host = host,
                        controlCap = controlCap,
                        budget = runtimePolicy.governorBudget,
                    )
                    val pbrAutoDisabledForVulkan = controlCap.pbrAutoDisabledForVulkan
                    val pbrSecondaryMapsClamped = !pbrAutoDisabledForVulkan &&
                        avatarQualityState.resolution.secondaryMapsClampedBySafetyCeiling
                    val badgeLabel = when {
                        pbrAutoDisabledForVulkan -> controlCap.pbrMaterialsBadgeKey?.localizedLabel()
                        pbrSecondaryMapsClamped -> controlCap.sliderGovernorBadgeKey(true)?.localizedLabel()
                        else -> null
                    }
                    val summary = when {
                        pbrAutoDisabledForVulkan -> stringResource(
                            R.string.settings_graphics_avatar_pbr_mode_summary_vulkan_below_1_2,
                        )

                        pbrSecondaryMapsClamped -> {
                            val effectiveReadout = stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                stringResource(mode.shortLabelRes),
                                stringResource(AvatarPbrMaterialsMode.BASE_COLOR_ONLY.shortLabelRes),
                            )
                            val ceilingSummary = stringResource(
                                UiComponentsR.string.settings_graphics_avatar_pbr_mode_summary_ceiling,
                            )
                            "$effectiveReadout — $ceilingSummary"
                        }

                        else -> null
                    }
                    QuickPrefsChoiceState(
                        selectedId = mode.key,
                        enabled = !pbrAutoDisabledForVulkan,
                        summary = summary,
                        badgeLabel = badgeLabel,
                    )
                },
                writeSelectedId = { host, key ->
                    AvatarPbrMaterialsMode.entries.firstOrNull { it.key == key }
                        ?.let(host::setAvatarPbrMaterialsMode)
                },
            ),
        ),
        catalogEntry(
            prefKey = "avatar_draw_distance_meters",
            titleRes = R.string.settings_graphics_avatar_draw_distance_label,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = AVATAR_DRAW_DISTANCE_SLIDER_MIN,
                defaultMax = AVATAR_DRAW_DISTANCE_SLIDER_MAX,
                defaultStep = 16f,
                unit = SliderValueUnit.METERS,
                readValue = { host ->
                    val v by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
                    avatarDrawDistanceToSliderValue(v)
                },
                writeValue = { host, value ->
                    host.setAvatarDrawDistanceMeters(sliderValueToAvatarDrawDistance(value))
                },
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
                    val avatarQualityState = rememberAvatarQualityUiState(
                        host = host,
                        controlCap = controlCap,
                        budget = budget,
                    )
                    val resolvedAvatarDraw = avatarQualityState.resolution.effectiveAvatarDrawDistanceMeters
                    val activeAvatarDrawMeters: Float? = when {
                        resolvedAvatarDraw != null -> {
                            if (clampedTarget <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD ||
                                resolvedAvatarDraw < clampedTarget - 0.5f
                            ) {
                                resolvedAvatarDraw
                            } else {
                                null
                            }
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
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                targetLabel,
                                "${LocaleFormatters.formatInteger(activeDist.roundToInt(), locale)} m",
                            )
                        },
                        summary = if (drawDistanceRestricted) {
                            stringResource(UiComponentsR.string.settings_graphics_avatar_draw_distance_summary_ceiling)
                        } else {
                            null
                        },
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "max_local_lights",
            titleRes = R.string.settings_graphics_max_local_lights_label,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO.toFloat(),
                defaultMax = RenderSettingBounds.MAX_MAX_LOCAL_LIGHTS.toFloat(),
                defaultStep = 1f,
                unit = SliderValueUnit.INTEGER,
                readValue = { host ->
                    val v by host.maxLocalLights.collectAsStateWithLifecycle()
                    RenderSettingBounds.clampMaxLocalLights(v).toFloat()
                },
                writeValue = { host, value ->
                    host.setMaxLocalLights(value.roundToInt())
                },
                valueFormatter = { value, locale ->
                    when (val mapped = RenderSettingBounds.clampMaxLocalLights(value.roundToInt())) {
                        RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO -> "Auto"
                        RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF -> "Off (0)"
                        else -> LocaleFormatters.formatInteger(mapped, locale)
                    }
                },
                rangeFormatter = { _, max, locale ->
                    "Auto–${LocaleFormatters.formatInteger(max.roundToInt(), locale)}"
                },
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
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                targetLabel,
                                LocaleFormatters.formatInteger(lightsState.effectiveMaxLocalLights, locale),
                            )
                        } else {
                            null
                        },
                        badgeLabel = lightsState.badgeKey?.localizedLabel(),
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "max_attachments_per_avatar",
            titleRes = R.string.settings_graphics_max_attachments_per_avatar_label,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = MAX_ATTACHMENTS_SLIDER_MIN,
                defaultMax = MAX_ATTACHMENTS_SLIDER_MAX,
                defaultStep = 1f,
                unit = SliderValueUnit.INTEGER,
                readValue = { host ->
                    val v by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
                    maxAttachmentsPerAvatarToSliderValue(v)
                },
                writeValue = { host, value ->
                    host.setMaxAttachmentsPerAvatar(sliderValueToMaxAttachmentsPerAvatar(value))
                },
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
                    val avatarQualityState = rememberAvatarQualityUiState(
                        host = host,
                        controlCap = controlCap,
                        budget = budget,
                    )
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
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(cappedActiveAttachments != null)
                        ?.localizedLabel()
                    val targetLabel = when (clampedTarget) {
                        RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO ->
                            stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_tick_auto)

                        RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED ->
                            stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_unlimited)

                        else -> LocaleFormatters.formatInteger(clampedTarget, locale)
                    }
                    QuickPrefsControlPolicyState(
                        effectiveValueLabel = cappedActiveAttachments?.let { activeCap ->
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                targetLabel,
                                LocaleFormatters.formatInteger(activeCap, locale),
                            )
                        },
                        summary = if (cappedActiveAttachments != null) {
                            stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_summary_ceiling)
                        } else {
                            null
                        },
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "show_hover_text",
            titleRes = R.string.world_quick_prefs_hover_text,
            control = QuickPrefsControlSpec.Toggle(
                readState = { host ->
                    val showHoverText by host.showHoverText.collectAsStateWithLifecycle()
                    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                    QuickPrefsToggleState(
                        checked = privacyShield.effectiveShowHoverText(showHoverText),
                        enabled = !privacyShield.isActive,
                        summary = if (privacyShield.isActive) {
                            stringResource(R.string.world_quick_prefs_labels_hidden_by_privacy_shield)
                        } else {
                            null
                        },
                    )
                },
                write = { host, enabled -> host.setShowHoverText(enabled) },
            ),
        ),
        catalogEntry(
            prefKey = "show_avatar_nameplates",
            titleRes = R.string.world_quick_prefs_avatar_nameplates,
            control = QuickPrefsControlSpec.Toggle(
                readState = { host ->
                    val showNameplates by host.showAvatarNameplates.collectAsStateWithLifecycle()
                    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                    QuickPrefsToggleState(
                        checked = privacyShield.effectiveShowAvatarNameplates(
                            savedShowAvatarNameplates = showNameplates,
                            rlvaAllowsNames = true,
                        ),
                        enabled = !privacyShield.isActive,
                        summary = if (privacyShield.isActive) {
                            stringResource(R.string.world_quick_prefs_labels_hidden_by_privacy_shield)
                        } else {
                            null
                        },
                    )
                },
                write = { host, enabled -> host.setShowAvatarNameplates(enabled) },
            ),
        ),
        catalogEntry(
            prefKey = "mesh_lod_factor",
            titleRes = R.string.world_quick_prefs_catalog_item_mesh_lod_factor,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = RenderSettingBounds.MIN_LOD_FACTOR,
                defaultMax = RenderSettingBounds.MAX_LOD_FACTOR,
                defaultStep = 0.25f,
                unit = SliderValueUnit.MULTIPLIER,
                readValue = { host ->
                    val v by host.lodFactor.collectAsStateWithLifecycle()
                    v
                },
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
                    val scaledDown = effective < target - 0.01f
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(scaledDown)?.localizedLabel()
                    QuickPrefsControlPolicyState(
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                LocaleFormatters.formatMultiplier(target, locale = locale),
                                LocaleFormatters.formatMultiplier(effective, locale = locale),
                            )
                        },
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "max_drawn_objects",
            titleRes = R.string.world_quick_prefs_catalog_item_max_drawn_objects,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = RenderSettingBounds.MIN_DRAWN_OBJECTS.toFloat(),
                defaultMax = RenderSettingBounds.MAX_DRAWN_OBJECTS.toFloat(),
                defaultStep = 50f,
                unit = SliderValueUnit.INTEGER,
                readValue = { host ->
                    val v by host.maxDrawnObjects.collectAsStateWithLifecycle()
                    v.toFloat()
                },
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
                    val scaledDown = effective < target
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(scaledDown)?.localizedLabel()
                    QuickPrefsControlPolicyState(
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                LocaleFormatters.formatInteger(target, locale),
                                LocaleFormatters.formatInteger(effective, locale),
                            )
                        },
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
            prefKey = "avatar_physics_detail",
            titleRes = R.string.world_quick_prefs_catalog_item_avatar_physics_detail,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = RenderSettingBounds.MIN_AVATAR_PHYSICS_DETAIL,
                defaultMax = RenderSettingBounds.MAX_AVATAR_PHYSICS_DETAIL,
                defaultStep = 0.1f,
                unit = SliderValueUnit.PERCENT,
                readValue = { host ->
                    val v by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
                    v
                },
                writeValue = { host, value -> host.setAvatarPhysicsDetail(value) },
                valueFormatter = { value, locale ->
                    "${LocaleFormatters.formatInteger((value * 100f).roundToInt(), locale)}%"
                },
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
                    val badgeLabel = badgeKey?.localizedLabel()
                    val targetLabel = "${LocaleFormatters.formatInteger(targetPercent, locale)}%"
                    val effectiveLabel = "${LocaleFormatters.formatInteger(effectivePercent, locale)}%"
                    QuickPrefsControlPolicyState(
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                targetLabel,
                                effectiveLabel,
                            )
                        },
                        summary = if (deviceTier == DeviceTier.CONSTRAINED && clampedTarget > 0f) {
                            stringResource(FeatureSettingsR.string.settings_graphics_avatar_physics_summary_constrained)
                        } else {
                            null
                        },
                        badgeLabel = badgeLabel,
                    )
                },
            ),
        ),
        catalogEntry(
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
        catalogEntry(
            prefKey = "render_friends_only",
            titleRes = R.string.avatar_render_settings_show_friends_only_title,
            control = simpleToggle(
                read = { host -> host.renderFriendsOnly.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setRenderFriendsOnly(v) },
            ),
        ),
        catalogEntry(
            prefKey = "always_show_friends",
            titleRes = R.string.avatar_render_settings_always_show_friends_title,
            control = simpleToggle(
                read = { host -> host.alwaysShowFriends.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setAlwaysShowFriends(v) },
            ),
        ),
        catalogEntry(
            prefKey = "battery_saver_enabled",
            titleRes = R.string.world_quick_prefs_battery_saver_30fps,
            control = QuickPrefsControlSpec.Toggle(
                readState = { host ->
                    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
                    val controlCap = rememberGraphicsControlCapabilities(host)
                    QuickPrefsToggleState(
                        checked = controlCap.effectiveBatterySaverChecked(batterySaver),
                        enabled = controlCap.isBatterySaverControlEnabled,
                        summary = batterySaverQuickPrefsSummaryText(
                            controlCap.batterySaverSummaryKey(batterySaver),
                        ),
                        badgeLabel = controlCap.batterySaverBadgeKey?.localizedLabel(),
                    )
                },
                write = { host, v -> host.setBatterySaverEnabled(v) },
            ),
        ),
        catalogEntry(
            prefKey = "frame_rate_cap",
            titleRes = R.string.frame_rate_cap_title,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = FrameRateCap.entries.map { cap ->
                    QuickPrefsChoiceOption(id = cap.key, labelRes = cap.labelRes())
                },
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
                writeSelectedId = { host, key ->
                    FrameRateCap.entries.firstOrNull { it.key == key }?.let(host::setFrameRateCap)
                },
            ),
        ),
        catalogEntry(
            prefKey = "governor_degradation_priority",
            titleRes = R.string.settings_graphics_governor_priority_title,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = GovernorDegradationPriority.entries.map { priority ->
                    QuickPrefsChoiceOption(id = priority.key, labelRes = priority.labelRes())
                },
                readState = { host ->
                    val priority by host.governorDegradationPriority.collectAsStateWithLifecycle()
                    QuickPrefsChoiceState(
                        selectedId = priority.key,
                        summary = stringResource(priority.summaryRes()),
                    )
                },
                writeSelectedId = { host, key ->
                    GovernorDegradationPriority.entries.firstOrNull { it.key == key }
                        ?.let(host::setGovernorDegradationPriority)
                },
            ),
        ),
        catalogEntry(
            prefKey = "anisotropy_level",
            titleRes = R.string.settings_graphics_anisotropy_title,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = RenderSettingBounds.ANISOTROPY_LEVEL_TIERS.map { tier ->
                    if (tier <= 1f) {
                        QuickPrefsChoiceOption(
                            id = "${tier.toInt()}x",
                            labelRes = R.string.settings_graphics_anisotropy_off,
                        )
                    } else {
                        QuickPrefsChoiceOption(
                            id = "${tier.toInt()}x",
                            label = "${tier.toInt()}x",
                        )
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
        catalogEntry(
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
                    EffectsBudgetTier.entries.firstOrNull { it.key == key }
                        ?.let(host::setEffectsBudgetTier)
                },
            ),
        ),
        catalogEntry(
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
                writeSelectedId = { host, id ->
                    id.toIntOrNull()?.let(host::setBounceLightLevel)
                },
            ),
        ),
        catalogEntry(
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
        catalogEntry(
            prefKey = "volumetric_clouds_enabled",
            titleRes = R.string.settings_graphics_volumetric_clouds_title,
            control = QuickPrefsControlSpec.Toggle(
                readState = { host ->
                    val enabled by host.volumetricCloudsEnabled.collectAsStateWithLifecycle()
                    val controlCap = rememberGraphicsControlCapabilities(host)
                    QuickPrefsToggleState(
                        checked = controlCap.effectiveVolumetricCloudsChecked(enabled),
                        enabled = controlCap.volumetricCloudsEnabled,
                        summary = if (!controlCap.filamentQualityEnabled) {
                            stringResource(R.string.settings_graphics_volumetric_clouds_summary_gles)
                        } else {
                            stringResource(R.string.settings_graphics_volumetric_clouds_summary)
                        },
                        badgeLabel = controlCap.volumetricCloudsBadgeKey?.localizedLabel(),
                    )
                },
                write = { host, v -> host.setVolumetricCloudsEnabled(v) },
            ),
        ),
        catalogEntry(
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
                        summary = if (!controlCap.filamentQualityEnabled) {
                            stringResource(R.string.settings_graphics_soft_shadow_pcss_summary_gles)
                        } else {
                            stringResource(R.string.settings_graphics_soft_shadow_pcss_summary)
                        },
                        badgeLabel = controlCap.softShadowPcssBadgeKey?.localizedLabel(),
                    )
                },
                write = { host, v -> host.setSoftShadowPcssEnabled(v) },
            ),
        ),
        catalogEntry(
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
        catalogEntry(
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
        catalogEntry(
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
        catalogEntry(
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
        catalogEntry(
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
        catalogEntry(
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
        catalogEntry(
            prefKey = "show_property_lines",
            titleRes = R.string.world_quick_prefs_property_lines,
            control = simpleToggle(
                read = { host -> host.showPropertyLines.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setShowPropertyLines(v) },
            ),
        ),
        catalogEntry(
            prefKey = "show_land_owners",
            titleRes = R.string.world_quick_prefs_land_owners,
            control = simpleToggle(
                read = { host -> host.showLandOwners.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setShowLandOwners(v) },
            ),
        ),
        catalogEntry(
            prefKey = "ban_line_mode",
            titleRes = R.string.world_quick_prefs_catalog_item_ban_line_mode,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = listOf(
                    QuickPrefsChoiceOption(BanLineMode.HIDE.key, R.string.world_quick_prefs_ban_lines_hide),
                    QuickPrefsChoiceOption(BanLineMode.ON_COLLISION.key, R.string.world_quick_prefs_ban_lines_collision),
                    QuickPrefsChoiceOption(BanLineMode.ON_PROXIMITY.key, R.string.world_quick_prefs_ban_lines_proximity),
                ),
                readSelectedId = { host ->
                    val mode by host.banLineMode.collectAsStateWithLifecycle()
                    mode.key
                },
                writeSelectedId = { host, key ->
                    BanLineMode.entries.firstOrNull { it.key == key }?.let(host::setBanLineMode)
                },
            ),
        ),
        catalogEntry(
            prefKey = "show_chat_bubbles",
            titleRes = R.string.world_quick_prefs_catalog_item_show_chat_bubbles,
            control = simpleToggle(
                read = { host -> host.showChatBubbles.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setShowChatBubbles(v) },
            ),
        ),
        catalogEntry(
            prefKey = "show_render_stats",
            titleRes = R.string.world_quick_prefs_catalog_item_show_render_stats,
            control = simpleToggle(
                read = { host -> host.showRenderStats.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setShowRenderStats(v) },
            ),
            developerOnly = true,
        ),
        catalogEntry(
            prefKey = "show_lag_meter",
            titleRes = R.string.world_quick_prefs_catalog_item_show_lag_meter,
            control = simpleToggle(
                read = { host -> host.showLagMeter.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setShowLagMeter(v) },
            ),
            developerOnly = true,
        ),
        // ---- Appearance & UI ----
        catalogEntry(
            prefKey = Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED,
            titleRes = R.string.world_quick_prefs_privacy_shield_title,
            control = QuickPrefsControlSpec.Toggle(
                readState = { host ->
                    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                    QuickPrefsToggleState(
                        checked = privacyShield.isActive,
                        enabled = !privacyShield.screenRecordingActive,
                        summary = if (privacyShield.screenRecordingActive) {
                            stringResource(R.string.world_quick_prefs_privacy_shield_recording_summary)
                        } else {
                            null
                        },
                    )
                },
                write = { host, enabled -> host.setPrivacyShieldManualEnabled(enabled) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS,
            titleRes = R.string.world_quick_prefs_lookat_hide_others_title,
            control = simpleToggle(
                read = { host -> host.hideLookAtFromOthers.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setHideLookAtFromOthers(v) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_LOOKAT_DONT_SEND_ANY,
            titleRes = R.string.world_quick_prefs_lookat_dont_send_any_title,
            control = simpleToggle(
                read = { host -> host.dontSendAnyLookAt.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setDontSendAnyLookAt(v) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_SHOW_SELECTION_BEAM,
            titleRes = R.string.world_quick_prefs_pointat_show_beam_title,
            control = simpleToggle(
                read = { host -> host.showSelectionBeam.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setShowSelectionBeam(v) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_POINTAT_PRIVATE_TARGET,
            titleRes = R.string.world_quick_prefs_pointat_private_title,
            control = simpleToggle(
                read = { host -> host.privatePointAtTarget.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setPrivatePointAtTarget(v) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_COMPACT_DENSITY_ENABLED,
            titleRes = R.string.world_quick_prefs_catalog_item_compact_density,
            control = simpleToggle(
                read = { host -> host.compactDensityEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setCompactDensityEnabled(v) },
            ),
        ),
        catalogEntry(
            prefKey = "large_type_enabled",
            titleRes = R.string.world_quick_prefs_catalog_item_large_type,
            control = simpleToggle(
                read = { host -> host.largeTypeEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setLargeTypeEnabled(v) },
            ),
        ),
        catalogEntry(
            prefKey = "reduce_motion_enabled",
            titleRes = R.string.world_quick_prefs_catalog_item_reduce_motion,
            control = simpleToggle(
                read = { host -> host.reduceMotionEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setReduceMotionEnabled(v) },
            ),
        ),
        catalogEntry(
            prefKey = "show_favorites_bar",
            titleRes = R.string.world_quick_prefs_catalog_item_show_favorites_bar,
            control = simpleToggle(
                read = { host -> host.showFavoritesBar.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setShowFavoritesBar(v) },
            ),
        ),
        // ---- Controls & Audio ----
        catalogEntry(
            prefKey = "master_muted",
            titleRes = R.string.world_quick_prefs_audio_master_mute,
            control = simpleToggle(
                read = { host -> host.audioSettings.collectAsStateWithLifecycle().value.masterMuted },
                write = { host, muted -> host.setAudio { it.copy(masterMuted = muted) } },
            ),
        ),
        catalogEntry(
            prefKey = "ui_sounds_on",
            titleRes = R.string.world_quick_prefs_audio_ui_chimes,
            control = simpleToggle(
                read = { host -> host.audioSettings.collectAsStateWithLifecycle().value.uiSoundsOn },
                write = { host, on -> host.setAudio { it.copy(uiSoundsOn = on) } },
            ),
        ),
        catalogEntry(
            prefKey = "spoken_readout_enabled",
            titleRes = R.string.world_quick_prefs_audio_spoken_readout,
            control = simpleToggle(
                read = { host -> host.audioSettings.collectAsStateWithLifecycle().value.spokenReadoutEnabled },
                write = { host, on -> host.setAudio { it.copy(spokenReadoutEnabled = on) } },
            ),
        ),
        catalogEntry(
            prefKey = "handheld_gyro_enabled",
            titleRes = R.string.world_quick_prefs_gyro_look_title,
            control = simpleToggle(
                read = { host -> host.handheldGyroEnabled.collectAsStateWithLifecycle().value },
                write = { host, on -> host.setHandheldGyroEnabled(on) },
            ),
        ),
        catalogEntry(
            prefKey = "disable_camera_constraints",
            titleRes = R.string.world_quick_prefs_disable_camera_constraints_title,
            control = simpleToggle(
                read = { host -> host.disableCameraConstraints.collectAsStateWithLifecycle().value },
                write = { host, on -> host.setDisableCameraConstraints(on) },
            ),
        ),
        catalogEntry(
            prefKey = "flycam_enabled",
            titleRes = R.string.world_quick_prefs_flycam_enabled_title,
            control = simpleToggle(
                read = { host -> host.flycamEnabled.collectAsStateWithLifecycle().value },
                write = { host, on -> host.setFlycamEnabled(on) },
            ),
        ),
        catalogEntry(
            prefKey = "flycam_speed_mps",
            titleRes = R.string.world_quick_prefs_flycam_speed_title,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = FlycamState.MIN_SPEED_METERS_PER_SEC,
                defaultMax = FlycamState.MAX_SPEED_METERS_PER_SEC,
                defaultStep = 0.5f,
                unit = SliderValueUnit.METERS,
                readValue = { host ->
                    val v by host.flycamSpeedMetersPerSec.collectAsStateWithLifecycle()
                    v
                },
                writeValue = { host, value -> host.setFlycamSpeedMetersPerSec(value) },
                valueFormatter = { value, locale ->
                    String.format(locale, "%.1f m/s", value)
                },
                rangeFormatter = { min, max, locale ->
                    "${String.format(locale, "%.1f", min)}–${String.format(locale, "%.1f", max)} m/s"
                },
            ),
        ),
        catalogEntry(
            prefKey = "flycam_feathering",
            titleRes = R.string.world_quick_prefs_flycam_feathering_title,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = FlycamState.MIN_FEATHERING,
                defaultMax = FlycamState.MAX_FEATHERING,
                defaultStep = 0.05f,
                unit = SliderValueUnit.PERCENT,
                readValue = { host ->
                    val v by host.flycamFeathering.collectAsStateWithLifecycle()
                    v
                },
                writeValue = { host, value -> host.setFlycamFeathering(value) },
                valueFormatter = { value, locale ->
                    "${LocaleFormatters.formatInteger((value * 100f).roundToInt(), locale)}%"
                },
                rangeFormatter = { min, max, locale ->
                    "${LocaleFormatters.formatInteger((min * 100f).roundToInt(), locale)}–" +
                        "${LocaleFormatters.formatInteger((max * 100f).roundToInt(), locale)}%"
                },
            ),
        ),
        catalogEntry(
            prefKey = "thumbstick_placement",
            titleRes = R.string.world_quick_prefs_thumbstick_section,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = ThumbstickPlacement.entries.map { placement ->
                    QuickPrefsChoiceOption(id = placement.name.lowercase(), labelRes = placement.labelRes)
                },
                readSelectedId = { host ->
                    val placement by host.thumbstickPlacement.collectAsStateWithLifecycle()
                    placement.name.lowercase()
                },
                writeSelectedId = { host, id ->
                    ThumbstickPlacement.entries.firstOrNull { it.name.lowercase() == id }
                        ?.let(host::setThumbstickPlacement)
                },
            ),
        ),
        catalogEntry(
            prefKey = "joystick_horizontal_mode",
            titleRes = R.string.world_quick_prefs_joystick_horizontal_section,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = JoystickHorizontalMode.entries.map { mode ->
                    QuickPrefsChoiceOption(
                        id = mode.name.lowercase(),
                        labelRes = if (mode == JoystickHorizontalMode.STRAFE) {
                            R.string.world_joystick_mode_strafe
                        } else {
                            R.string.world_joystick_mode_turn
                        },
                    )
                },
                readSelectedId = { host ->
                    val mode by host.joystickHorizontalMode.collectAsStateWithLifecycle()
                    mode.name.lowercase()
                },
                writeSelectedId = { host, id ->
                    JoystickHorizontalMode.entries.firstOrNull { it.name.lowercase() == id }
                        ?.let(host::setJoystickHorizontalMode)
                },
            ),
        ),
        catalogEntry(
            prefKey = "double_tap_land_action",
            titleRes = R.string.world_quick_prefs_double_tap_land_section,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = DoubleTapLandAction.entries.map { action ->
                    QuickPrefsChoiceOption(id = action.name.lowercase(), labelRes = action.labelRes)
                },
                readSelectedId = { host ->
                    val action by host.doubleTapLandAction.collectAsStateWithLifecycle()
                    action.name.lowercase()
                },
                writeSelectedId = { host, id ->
                    DoubleTapLandAction.entries.firstOrNull { it.name.lowercase() == id }
                        ?.let(host::setDoubleTapLandAction)
                },
            ),
        ),
        catalogEntry(
            prefKey = "world_map_double_tap_teleport",
            titleRes = R.string.world_map_double_tap_teleport_title,
            control = simpleToggle(
                read = { host -> host.worldMapDoubleTapTeleport.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setWorldMapDoubleTapTeleport(v) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_HUD_ONE_HANDED_MODE,
            titleRes = R.string.hud_layout_one_handed_label,
            control = QuickPrefsControlSpec.SegmentedChoice(
                options = OneHandedHudMode.entries.map { mode ->
                    QuickPrefsChoiceOption(id = mode.key, labelRes = oneHandedModeLabelRes(mode))
                },
                readSelectedId = { host ->
                    val hudLayout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
                    hudLayout.oneHandedMode.key
                },
                writeSelectedId = { host, id ->
                    OneHandedHudMode.entries.firstOrNull { it.key == id }
                        ?.let(host::setHudOneHandedMode)
                },
            ),
        ),
        catalogEntry(
            prefKey = "haptic_feedback_enabled",
            titleRes = R.string.world_quick_prefs_catalog_item_haptic_feedback,
            control = simpleToggle(
                read = { host -> host.haptics.hapticFeedbackEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.haptics.setHapticFeedbackEnabled(v) },
            ),
        ),
        catalogEntry(
            prefKey = "quick_touch_enabled",
            titleRes = R.string.world_quick_prefs_catalog_item_quick_touch,
            control = simpleToggle(
                read = { host -> host.quickTouchEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setQuickTouchEnabled(v) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_PLAY_TYPING_ANIMATION,
            titleRes = R.string.world_quick_prefs_catalog_item_play_typing_animation,
            control = simpleToggle(
                read = { host -> host.playTypingAnimation.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setPlayTypingAnimation(v) },
            ),
        ),
    ) + buildGridsSocialAndAdvancedCatalogEntries()

    private fun buildGridsSocialAndAdvancedCatalogEntries(): List<QuickPrefsCatalogEntry> = listOf(
        // ---- Grids & Navigation ----
        catalogEntry(
            prefKey = "auto_reconnect",
            titleRes = R.string.world_quick_prefs_catalog_item_auto_reconnect,
            control = simpleToggle(
                read = { host -> host.autoReconnect.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setAutoReconnect(v) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_KEEP_WIFI_ON,
            titleRes = R.string.world_quick_prefs_catalog_item_keep_wifi_on,
            control = simpleToggle(
                read = { host -> host.keepWifiOn.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setKeepWifiOn(v) },
            ),
        ),
        catalogEntry(
            prefKey = Prefs.KEY_MAX_BANDWIDTH_KBPS,
            titleRes = R.string.world_quick_prefs_catalog_item_max_bandwidth,
            control = QuickPrefsControlSpec.Slider(
                defaultMin = 250f,
                defaultMax = 3000f,
                defaultStep = 50f,
                unit = SliderValueUnit.INTEGER,
                readValue = { host ->
                    val v by host.maxBandwidthKbps.collectAsStateWithLifecycle()
                    v.toFloat()
                },
                writeValue = { host, value -> host.setMaxBandwidthKbps(value.roundToInt()) },
                valueFormatter = { value, locale ->
                    "${LocaleFormatters.formatInteger(value.roundToInt(), locale)} kbps"
                },
                rangeFormatter = { min, max, locale ->
                    "${LocaleFormatters.formatInteger(min.roundToInt(), locale)}–" +
                        "${LocaleFormatters.formatInteger(max.roundToInt(), locale)} kbps"
                },
            ),
        ),
        // ---- Social & AO ----
        catalogEntry(
            prefKey = "chat_logs_enabled",
            titleRes = R.string.world_quick_prefs_catalog_item_chat_logs,
            control = simpleToggle(
                read = { host -> host.chatLogsEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setChatLogsEnabled(v) },
            ),
        ),
        // ---- Advanced & Storage ----
        catalogEntry(
            prefKey = "performance_monitor_enabled",
            titleRes = R.string.world_quick_prefs_catalog_item_performance_monitor,
            control = simpleToggle(
                read = { host -> host.performanceMonitorEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setPerformanceMonitorEnabled(v) },
            ),
            developerOnly = true,
        ),
        catalogEntry(
            prefKey = "developer_mode_enabled",
            titleRes = R.string.world_quick_prefs_catalog_item_developer_mode,
            control = simpleToggle(
                read = { host -> host.developerModeEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setDeveloperModeEnabled(v) },
            ),
            developerOnly = true,
        ),
    )

    private fun catalogEntry(
        prefKey: String,
        @StringRes titleRes: Int,
        control: QuickPrefsControlSpec,
        developerOnly: Boolean = false,
    ): QuickPrefsCatalogEntry {
        val resolvedCategory = PrefsKeyRegistry.resolve(prefKey)?.category ?: SettingsCategory.APPEARANCE_UI
        return QuickPrefsCatalogEntry(
            prefKey = prefKey,
            category = resolvedCategory,
            titleRes = titleRes,
            control = control,
            developerOnly = developerOnly,
        )
    }

    private fun simpleToggle(
        read: @Composable (ViewerHost) -> Boolean,
        write: (ViewerHost, Boolean) -> Unit,
    ): QuickPrefsControlSpec.Toggle = QuickPrefsControlSpec.Toggle(
        readState = { host -> QuickPrefsToggleState(checked = read(host)) },
        write = write,
    )
}

/**
 * Renders the live **PINNED CONTROLS** section at the top of [QuickPrefsDrawer] in normal mode.
 */
@Composable
internal fun PinnedQuickPrefsSection(
    host: ViewerHost,
    pinnedControls: List<QuickPrefsPinnedControl>,
    modifier: Modifier = Modifier,
    developerModeEnabled: Boolean = false,
) {
    val resolved = QuickPrefsCatalog.visiblePinnedControls(
        pinnedControls = pinnedControls,
        developerModeEnabled = developerModeEnabled,
    )
    if (resolved.isEmpty()) return

    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
    val controlCap = runtimePolicy.capabilities
    val activeGovernorBudget = runtimePolicy.governorBudget

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_prefs_pinned_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        AdaptiveCompactEntityHeader(
            title = {
                ThemedSectionTitle(stringResource(R.string.world_quick_prefs_edit_pinned_header))
            },
            trailing = {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = resolved.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                    )
                }
            },
        )

        for ((pinned, entry) in resolved) {
            val label = pinned.customLabel ?: stringResource(entry.titleRes)
            when (val spec = entry.control) {
                is QuickPrefsControlSpec.Toggle -> {
                    val state = spec.readState(host)
                    ThemedSwitchRow(
                        title = label,
                        summary = state.summary,
                        checked = state.checked,
                        enabled = state.enabled,
                        onCheckedChange = { checked -> spec.write(host, checked) },
                        titleAccessory = state.badgeLabel?.let { badgeLabel ->
                            { BackendCapabilityBadge(badgeLabel) }
                        },
                        modifier = Modifier.testTag("quick_prefs_pinned_${pinned.prefKey}"),
                    )
                }

                is QuickPrefsControlSpec.Slider -> {
                    val bounds = pinned.resolveSliderBounds(
                        defaultMin = spec.defaultMin,
                        defaultMax = spec.defaultMax,
                        defaultStep = spec.defaultStep,
                    )
                    val rawValue = spec.readValue(host).coerceIn(bounds.min, bounds.max)
                    val activeLocale = LocalConfiguration.current.locales.get(0)
                        ?: LocaleFormatters.defaultLocale()
                    val policyState = spec.readPolicyState?.invoke(
                        host,
                        rawValue,
                        controlCap,
                        activeGovernorBudget,
                        activeLocale,
                    )
                    ThemedLabeledSlider(
                        label = label,
                        summary = policyState?.summary,
                        value = rawValue,
                        onValueChange = { incoming ->
                            val snapped = snapToStep(
                                value = incoming,
                                min = bounds.min,
                                max = bounds.max,
                                step = bounds.step,
                            )
                            spec.writeValue(host, snapped)
                        },
                        valueRange = bounds.min..bounds.max,
                        unit = spec.unit,
                        precisionStep = bounds.step,
                        valueFormatter = { value ->
                            if (abs(value - rawValue) < 1e-4f && policyState?.effectiveValueLabel != null) {
                                policyState.effectiveValueLabel
                            } else {
                                spec.valueFormatter(value, activeLocale)
                            }
                        },
                        titleAccessory = policyState?.badgeLabel?.let { badgeLabel ->
                            {
                                BackendCapabilityBadge(
                                    label = badgeLabel,
                                    modifier = Modifier.testTag("quick_prefs_pinned_${pinned.prefKey}_governor_badge"),
                                    mergeSemantics = true,
                                )
                            }
                        },
                        sliderModifier = Modifier.testTag("quick_prefs_pinned_${pinned.prefKey}"),
                    )
                }

                is QuickPrefsControlSpec.SegmentedChoice -> {
                    val state = spec.readState?.invoke(host)
                        ?: QuickPrefsChoiceState(selectedId = spec.readSelectedId(host))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_prefs_pinned_${pinned.prefKey}"),
                        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            state.badgeLabel?.let { badgeLabel ->
                                BackendCapabilityBadge(
                                    label = badgeLabel,
                                    modifier = Modifier.testTag("quick_prefs_pinned_${pinned.prefKey}_governor_badge"),
                                    mergeSemantics = true,
                                )
                            }
                        }
                        val entries = spec.options.map { option ->
                            SubViewEntry(
                                id = option.id,
                                label = option.label ?: stringResource(option.labelRes),
                            )
                        }
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = state.selectedId,
                            onSelect = { id -> spec.writeSelectedId(host, id) },
                            compact = true,
                            hideOnLcars = false,
                            enabledProvider = { entry -> state.isOptionEnabled?.invoke(entry.id) ?: state.enabled },
                            testTagProvider = { entry -> "quick_prefs_pinned_${pinned.prefKey}_${entry.id}" },
                        )
                        state.summary?.let { summaryText ->
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun snapToStep(
    value: Float,
    min: Float,
    max: Float,
    step: Float,
): Float {
    val clamped = value.coerceIn(min, max)
    if (!step.isFinite() || step <= 0f) return clamped
    val steps = ((clamped - min) / step).roundToInt()
    return (min + steps * step).coerceIn(min, max)
}
