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
import app.linkpoint.core.parcel.BanLineMode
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
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Live state snapshot for a pinned toggle control, including runtime policy overrides. */
data class QuickPrefsToggleState(
    val checked: Boolean,
    val enabled: Boolean = true,
    val summary: String? = null,
    val badgeLabel: String? = null,
)

/** Live governor override state for a pinned slider control when scaled down at runtime. */
data class QuickPrefsSliderGovernorState(
    val badgeLabel: String? = null,
    val effectiveValueLabel: String? = null,
)

/** Option metadata for a pinned segmented-choice control. */
data class QuickPrefsChoiceOption(
    val id: String,
    @param:StringRes val labelRes: Int,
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
        val readGovernorState: (@Composable (ViewerHost, GraphicsControlCapabilities, AdaptiveFrameGovernor.BudgetSnapshot, Locale) -> QuickPrefsSliderGovernorState)? = null,
    ) : QuickPrefsControlSpec

    data class SegmentedChoice(
        val options: List<QuickPrefsChoiceOption>,
        val readSelectedId: @Composable (ViewerHost) -> String,
        val writeSelectedId: (ViewerHost, String) -> Unit,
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

    fun findByPrefKey(prefKey: String): QuickPrefsCatalogEntry? = byPrefKey[prefKey.trim()]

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
                readGovernorState = { host, controlCap, budget, locale ->
                    val target by host.drawDistanceMeters.collectAsStateWithLifecycle()
                    val effective = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
                        userDrawDistanceMeters = target,
                        drawDistanceScale = budget.drawDistanceScale,
                    )
                    val scaledDown = effective < target - 0.5f
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(scaledDown)?.localizedLabel()
                    QuickPrefsSliderGovernorState(
                        badgeLabel = badgeLabel,
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                "${LocaleFormatters.formatInteger(target.roundToInt(), locale)} m",
                                "${LocaleFormatters.formatInteger(effective.roundToInt(), locale)} m",
                            )
                        },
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
                readGovernorState = { host, controlCap, budget, locale ->
                    val target by host.maxAvatarComplexity.collectAsStateWithLifecycle()
                    val clampedTarget = RenderSettingBounds.clampMaxAvatarComplexity(target)
                    val unlimitedArcLabel = stringResource(
                        R.string.settings_graphics_max_non_impostor_avatars_unlimited,
                    )
                    val effective = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
                        userMaxAvatarComplexity = clampedTarget,
                        avatarComplexityScale = budget.avatarComplexityScale,
                        deviceTier = controlCap.tierPolicy.tier,
                    )
                    val scaledDown = (clampedTarget > 0 && effective in 1 until clampedTarget) ||
                        (clampedTarget <= 0 && effective > 0)
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(scaledDown)?.localizedLabel()
                    QuickPrefsSliderGovernorState(
                        badgeLabel = badgeLabel,
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                formatMaxAvatarComplexityCompactLabel(
                                    limit = clampedTarget,
                                    unlimitedLabel = unlimitedArcLabel,
                                    locale = locale,
                                ),
                                formatMaxAvatarComplexityCompactLabel(
                                    limit = effective,
                                    unlimitedLabel = unlimitedArcLabel,
                                    locale = locale,
                                ),
                            )
                        },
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
                        app.linkpoint.viewer.world.RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> "Auto"
                        app.linkpoint.viewer.world.RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> "Unlimited"
                        else -> LocaleFormatters.formatInteger(mapped, locale)
                    }
                },
                rangeFormatter = { _, _, _ -> "Auto–Unlimited" },
                readGovernorState = { host, controlCap, budget, locale ->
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
                    QuickPrefsSliderGovernorState(
                        badgeLabel = badgeLabel,
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                targetLabel,
                                LocaleFormatters.formatInteger(effective, locale),
                            )
                        },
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
                readGovernorState = { host, controlCap, budget, locale ->
                    val target by host.lodFactor.collectAsStateWithLifecycle()
                    val effective = WorldRenderOptimization.resolveEffectiveLodFactor(
                        userLodFactor = target,
                        lodScaleMultiplier = budget.lodScaleMultiplier,
                    )
                    val scaledDown = effective < target - 0.01f
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(scaledDown)?.localizedLabel()
                    QuickPrefsSliderGovernorState(
                        badgeLabel = badgeLabel,
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                LocaleFormatters.formatMultiplier(target, locale = locale),
                                LocaleFormatters.formatMultiplier(effective, locale = locale),
                            )
                        },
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
                readGovernorState = { host, controlCap, budget, locale ->
                    val target by host.maxDrawnObjects.collectAsStateWithLifecycle()
                    val effective = WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
                        userMaxDrawnObjects = target,
                        drawnObjectsScale = budget.drawnObjectsScale,
                    )
                    val scaledDown = effective < target
                    val badgeLabel = controlCap.sliderGovernorBadgeKey(scaledDown)?.localizedLabel()
                    QuickPrefsSliderGovernorState(
                        badgeLabel = badgeLabel,
                        effectiveValueLabel = badgeLabel?.let {
                            stringResource(
                                R.string.settings_graphics_slider_effective_value,
                                LocaleFormatters.formatInteger(target, locale),
                                LocaleFormatters.formatInteger(effective, locale),
                            )
                        },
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
            control = simpleToggle(
                read = { host -> host.batterySaverEnabled.collectAsStateWithLifecycle().value },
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
                readSelectedId = { host ->
                    val cap by host.frameRateCap.collectAsStateWithLifecycle()
                    cap.key
                },
                writeSelectedId = { host, key ->
                    FrameRateCap.entries.firstOrNull { it.key == key }?.let(host::setFrameRateCap)
                },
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
        ),
        catalogEntry(
            prefKey = "show_lag_meter",
            titleRes = R.string.world_quick_prefs_catalog_item_show_lag_meter,
            control = simpleToggle(
                read = { host -> host.showLagMeter.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setShowLagMeter(v) },
            ),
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
        ),
        catalogEntry(
            prefKey = "developer_mode_enabled",
            titleRes = R.string.world_quick_prefs_catalog_item_developer_mode,
            control = simpleToggle(
                read = { host -> host.developerModeEnabled.collectAsStateWithLifecycle().value },
                write = { host, v -> host.setDeveloperModeEnabled(v) },
            ),
        ),
    )

    private fun catalogEntry(
        prefKey: String,
        @StringRes titleRes: Int,
        control: QuickPrefsControlSpec,
    ): QuickPrefsCatalogEntry {
        val resolvedCategory = PrefsKeyRegistry.resolve(prefKey)?.category ?: SettingsCategory.APPEARANCE_UI
        return QuickPrefsCatalogEntry(
            prefKey = prefKey,
            category = resolvedCategory,
            titleRes = titleRes,
            control = control,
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
) {
    val resolved = pinnedControls.mapNotNull { pinned ->
        QuickPrefsCatalog.findByPrefKey(pinned.prefKey)?.let { entry -> pinned to entry }
    }
    if (resolved.isEmpty()) return

    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val controlCap = rememberGraphicsControlCapabilities(host)
    val activeGovernorBudget = rememberActiveGovernorBudgetSnapshot(host, controlCap)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_prefs_pinned_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedSectionTitle(stringResource(R.string.world_quick_prefs_edit_pinned_header))
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = resolved.size.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                )
            }
        }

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
                    val governorState = spec.readGovernorState?.invoke(
                        host,
                        controlCap,
                        activeGovernorBudget,
                        activeLocale,
                    )
                    ThemedLabeledSlider(
                        label = label,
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
                            if (abs(value - rawValue) < 1e-4f && governorState?.effectiveValueLabel != null) {
                                governorState.effectiveValueLabel
                            } else {
                                spec.valueFormatter(value, activeLocale)
                            }
                        },
                        titleAccessory = governorState?.badgeLabel?.let { badgeLabel ->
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
                    val selectedId = spec.readSelectedId(host)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_prefs_pinned_${pinned.prefKey}"),
                        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurface,
                        )
                        val entries = spec.options.map { option ->
                            SubViewEntry(
                                id = option.id,
                                label = stringResource(option.labelRes),
                            )
                        }
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = selectedId,
                            onSelect = { id -> spec.writeSelectedId(host, id) },
                            compact = true,
                            hideOnLcars = false,
                            testTagProvider = { entry -> "quick_prefs_pinned_${pinned.prefKey}_${entry.id}" },
                        )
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
