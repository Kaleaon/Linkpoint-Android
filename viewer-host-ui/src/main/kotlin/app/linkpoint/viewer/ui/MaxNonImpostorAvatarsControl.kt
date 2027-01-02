package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.shared.AvatarQualityResolution
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

const val MAX_NON_IMPOSTOR_SLIDER_MIN: Float = 0f
const val MAX_NON_IMPOSTOR_SLIDER_MAX: Float = 66f

const val MAX_AVATAR_COMPLEXITY_SLIDER_MIN: Float = RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY.toFloat()
const val MAX_AVATAR_COMPLEXITY_SLIDER_STEP: Float = 5_000f
const val MAX_AVATAR_COMPLEXITY_SLIDER_MAX: Float =
    RenderSettingBounds.MAX_MAX_AVATAR_COMPLEXITY.toFloat() + MAX_AVATAR_COMPLEXITY_SLIDER_STEP

const val AVATAR_LOD_SLIDER_MIN: Float = 0.25f
const val AVATAR_LOD_SLIDER_MAX: Float = RenderSettingBounds.MAX_AVATAR_LOD_FACTOR

const val AVATAR_DRAW_DISTANCE_SLIDER_MIN: Float = 0f
const val AVATAR_DRAW_DISTANCE_SLIDER_MAX: Float = RenderSettingBounds.MAX_AVATAR_DRAW_DISTANCE_METERS

const val MAX_ATTACHMENTS_SLIDER_MIN: Float = 0f
const val MAX_ATTACHMENTS_SLIDER_MAX: Float = 65f

/** Maps persisted [RenderSettingBounds] value (`-1` Auto, `1..65`, `0` Unlimited) to slider stop `0f..66f`. */
fun maxNonImpostorAvatarsToSliderValue(limit: Int): Float = when (
    val clamped = RenderSettingBounds.clampMaxNonImpostorAvatars(limit)
) {
    RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> MAX_NON_IMPOSTOR_SLIDER_MIN
    RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> MAX_NON_IMPOSTOR_SLIDER_MAX
    else -> clamped.toFloat()
}

/** Maps slider stop `0f..66f` back to persisted [RenderSettingBounds] value (`-1` Auto, `1..65`, `0` Unlimited). */
fun sliderValueToMaxNonImpostorAvatars(sliderValue: Float): Int = when (
    val rounded = sliderValue.roundToInt().coerceIn(
        MAX_NON_IMPOSTOR_SLIDER_MIN.toInt(),
        MAX_NON_IMPOSTOR_SLIDER_MAX.toInt(),
    )
) {
    0 -> RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO
    66 -> RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED
    else -> rounded
}

/**
 * Maps persisted [RenderSettingBounds] avatar complexity limit (`0` Unlimited, `15_000..350_000`)
 * to slider stop `15_000f..355_000f`, placing Unlimited at the top stop (`355_000f`).
 */
fun maxAvatarComplexityToSliderValue(limit: Int): Float = when (
    val clamped = RenderSettingBounds.clampMaxAvatarComplexity(limit)
) {
    RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED -> MAX_AVATAR_COMPLEXITY_SLIDER_MAX
    else -> clamped.toFloat()
}

/**
 * Maps slider stop `15_000f..355_000f` back to persisted [RenderSettingBounds] avatar complexity
 * limit (`0` Unlimited, `15_000..350_000`).
 */
fun sliderValueToMaxAvatarComplexity(sliderValue: Float): Int {
    if (sliderValue.isNaN()) {
        return RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY
    }
    val unlimitedThreshold =
        RenderSettingBounds.MAX_MAX_AVATAR_COMPLEXITY.toFloat() + (MAX_AVATAR_COMPLEXITY_SLIDER_STEP / 2f)
    if (sliderValue >= unlimitedThreshold) {
        return RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED
    }
    if (sliderValue <= MAX_AVATAR_COMPLEXITY_SLIDER_MIN) {
        return RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY
    }
    return sliderValue.roundToInt().coerceIn(
        RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY,
        RenderSettingBounds.MAX_MAX_AVATAR_COMPLEXITY,
    )
}

/** Formats a persisted ARC complexity limit (`0` -> [unlimitedLabel], positive -> `"<limit> ARC"`). */
fun formatMaxAvatarComplexityLabel(
    limit: Int,
    unlimitedLabel: String,
): String = when (val clamped = RenderSettingBounds.clampMaxAvatarComplexity(limit)) {
    RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED -> unlimitedLabel
    else -> "$clamped ARC"
}

/** Formats a persisted ARC complexity limit compactly (`0` -> [unlimitedLabel], positive -> `"<k>k ARC"`). */
fun formatMaxAvatarComplexityCompactLabel(
    limit: Int,
    unlimitedLabel: String,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = when (val clamped = RenderSettingBounds.clampMaxAvatarComplexity(limit)) {
    RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED -> unlimitedLabel
    else -> "${LocaleFormatters.formatInteger((clamped / 1_000f).roundToInt(), locale)}k ARC"
}

/** Maps persisted avatar LOD (`0f` Match World, `0.5f..4.0f`) to slider stop `0.25f..4.0f`. */
fun avatarLodFactorToSliderValue(value: Float): Float {
    val clamped = RenderSettingBounds.clampAvatarLodFactor(value)
    return if (clamped <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
        AVATAR_LOD_SLIDER_MIN
    } else {
        clamped
    }
}

/** Maps slider stop `0.25f..4.0f` back to persisted avatar LOD (`0f` Match World, `0.5f..4.0f`). */
fun sliderValueToAvatarLodFactor(sliderValue: Float): Float = if (sliderValue < 0.375f) {
    RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD
} else {
    RenderSettingBounds.clampAvatarLodFactor((sliderValue * 20f).roundToInt() / 20f)
}

/** Maps persisted avatar draw distance (`0f` Match World, `16f..512f`) to slider stop `0f..512f`. */
fun avatarDrawDistanceToSliderValue(meters: Float): Float {
    val clamped = RenderSettingBounds.clampAvatarDrawDistance(meters)
    return if (clamped <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
        AVATAR_DRAW_DISTANCE_SLIDER_MIN
    } else {
        clamped
    }
}

/** Maps slider stop `0f..512f` back to persisted avatar draw distance (`0f` Match World, `16f..512f`). */
fun sliderValueToAvatarDrawDistance(sliderValue: Float): Float = if (sliderValue < 8f) {
    RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD
} else {
    RenderSettingBounds.clampAvatarDrawDistance(sliderValue.roundToInt().toFloat())
}

/** Maps persisted [RenderSettingBounds] attachment cap (`-1` Auto, `1..64`, `0` Unlimited) to slider stop `0f..65f`. */
fun maxAttachmentsPerAvatarToSliderValue(limit: Int): Float = when (
    val clamped = RenderSettingBounds.clampMaxAttachmentsPerAvatar(limit)
) {
    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> MAX_ATTACHMENTS_SLIDER_MIN
    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> MAX_ATTACHMENTS_SLIDER_MAX
    else -> clamped.toFloat()
}

/** Maps slider stop `0f..65f` back to persisted [RenderSettingBounds] attachment cap (`-1` Auto, `1..64`, `0` Unlimited). */
fun sliderValueToMaxAttachmentsPerAvatar(sliderValue: Float): Int = when (
    val rounded = sliderValue.roundToInt().coerceIn(
        MAX_ATTACHMENTS_SLIDER_MIN.toInt(),
        MAX_ATTACHMENTS_SLIDER_MAX.toInt(),
    )
) {
    0 -> RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO
    65 -> RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED
    else -> rounded
}

@Composable
fun MaxNonImpostorAvatarsSliderCard(
    maxNonImpostorAvatars: Int,
    onMaxNonImpostorAvatarsChange: (Int) -> Unit,
    safetyCeilingActive: Boolean,
    sliderTestTag: String,
    modifier: Modifier = Modifier,
    effectiveMaxNonImpostorAvatars: Int? = null,
    governorBadgeLabel: String? = null,
    badgeTestTag: String? = null,
    embeddedInAccordion: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val autoLabel = stringResource(UiComponentsR.string.settings_graphics_max_non_impostor_avatars_auto)
    val unlimitedLabel = viewerStringResource("settings_graphics_max_non_impostor_avatars_unlimited", "Unlimited")
    val clamped = RenderSettingBounds.clampMaxNonImpostorAvatars(maxNonImpostorAvatars)
    val currentCountLabel = if (clamped in RenderSettingBounds.MIN_MAX_NON_IMPOSTOR_AVATARS..RenderSettingBounds.MAX_MAX_NON_IMPOSTOR_AVATARS) {
        pluralStringResource(UiComponentsR.plurals.settings_graphics_max_non_impostor_avatars_count, clamped, clamped)
    } else {
        null
    }
    val currentTargetLabel = when (clamped) {
        RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> autoLabel
        RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> unlimitedLabel
        else -> currentCountLabel ?: "$clamped"
    }
    val cappedActiveCount = effectiveMaxNonImpostorAvatars?.takeIf { activeCap ->
        activeCap in 1 until app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS && (
            clamped == RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO ||
                clamped == RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED ||
                activeCap < clamped
            )
    }
    val cappedValueLabel = cappedActiveCount?.let { activeCap ->
        viewerStringResource("settings_graphics_slider_effective_value", "%1\$s (active %2\$s)", currentTargetLabel, "$activeCap")
    }
    val activeBadgeLabel = if (cappedActiveCount != null) governorBadgeLabel else null
    val summaryText = if (safetyCeilingActive && clamped != RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO) {
        stringResource(UiComponentsR.string.settings_graphics_max_non_impostor_avatars_summary_ceiling)
    } else {
        stringResource(UiComponentsR.string.settings_graphics_max_non_impostor_avatars_summary)
    }

    AvatarBudgetControlHost(
        embeddedInAccordion = embeddedInAccordion,
        containerColor = cs.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedLabeledSlider(
                label = viewerStringResource("settings_graphics_max_non_impostor_avatars_label", "Max Non-Impostor Avatars"),
                summary = summaryText,
                value = maxNonImpostorAvatarsToSliderValue(clamped),
                onValueChange = { onMaxNonImpostorAvatarsChange(sliderValueToMaxNonImpostorAvatars(it)) },
                valueRange = MAX_NON_IMPOSTOR_SLIDER_MIN..MAX_NON_IMPOSTOR_SLIDER_MAX,
                unit = SliderValueUnit.INTEGER,
                valueFormatter = { sliderValue ->
                    val mapped = sliderValueToMaxNonImpostorAvatars(sliderValue)
                    if (mapped == clamped && cappedValueLabel != null) {
                        cappedValueLabel
                    } else {
                        when (mapped) {
                            RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> autoLabel
                            RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> unlimitedLabel
                            clamped -> currentCountLabel ?: "$mapped"
                            else -> "$mapped"
                        }
                    }
                },
                titleAccessory = activeBadgeLabel?.let { badgeLabel ->
                    {
                        BackendCapabilityBadge(
                            label = badgeLabel,
                            modifier = badgeTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                            mergeSemantics = true,
                        )
                    }
                },
                sliderModifier = Modifier.testTag(sliderTestTag),
            )
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(UiComponentsR.string.settings_graphics_max_non_impostor_avatars_tick_auto),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
                Text(
                    text = stringResource(UiComponentsR.string.settings_graphics_max_non_impostor_avatars_tick_range),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
                Text(
                    text = viewerStringResource("settings_graphics_max_non_impostor_avatars_unlimited", "Unlimited"),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun AvatarQualityBudgetControls(
    avatarLodFactor: Float,
    onAvatarLodFactorChange: (Float) -> Unit,
    avatarPbrMaterialsMode: AvatarPbrMaterialsMode,
    onAvatarPbrMaterialsModeChange: (AvatarPbrMaterialsMode) -> Unit,
    avatarDrawDistanceMeters: Float,
    onAvatarDrawDistanceMetersChange: (Float) -> Unit,
    maxAttachmentsPerAvatar: Int,
    onMaxAttachmentsPerAvatarChange: (Int) -> Unit,
    safetyCeilingActive: Boolean,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    avatarQuality: AvatarQualityResolution? = null,
    requestedAvatarLodFactor: Float? = null,
    effectiveWorldDrawDistanceMeters: Float? = null,
    worldDrawDistanceScaledDown: Boolean = false,
    governorBadgeLabel: String? = null,
    pbrAutoDisabledForVulkan: Boolean = false,
    pbrMaterialsBadgeKey: GraphicsCapabilityBadgeKey? = if (pbrAutoDisabledForVulkan) {
        GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2
    } else {
        null
    },
    avatarPbrControlState: AvatarPbrControlState? = null,
    embeddedInAccordion: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val lookDensity = look.densityTokens

    val matchWorldLodLabel = stringResource(UiComponentsR.string.settings_graphics_avatar_lod_match_world)
    val matchWorldDistLabel = stringResource(UiComponentsR.string.settings_graphics_avatar_draw_distance_match_world)
    val autoAttachLabel = stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_auto)
    val unlimitedAttachLabel = stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_unlimited)
    val clampedAvatarLod = RenderSettingBounds.clampAvatarLodFactor(avatarLodFactor)
    val clampedAvatarDraw = RenderSettingBounds.clampAvatarDrawDistance(avatarDrawDistanceMeters)
    val clampedAttach = RenderSettingBounds.clampMaxAttachmentsPerAvatar(maxAttachmentsPerAvatar)
    val currentAttachLabel = if (clampedAttach in RenderSettingBounds.MIN_MAX_ATTACHMENTS_PER_AVATAR..RenderSettingBounds.MAX_MAX_ATTACHMENTS_PER_AVATAR) {
        pluralStringResource(UiComponentsR.plurals.settings_graphics_max_attachments_per_avatar_count, clampedAttach, clampedAttach)
    } else {
        null
    }

    // 1. Avatar Mesh Detail (LOD) active cap & badge
    val effectiveRequestedLod = requestedAvatarLodFactor
        ?: clampedAvatarLod.takeIf { it > RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD }
    val lodScaledOrClamped = avatarQuality != null && (
        avatarQuality.lodClampedBySafetyCeiling ||
            (effectiveRequestedLod != null && avatarQuality.effectiveAvatarLodFactor < effectiveRequestedLod - 0.01f)
        )
    val currentLodTargetLabel = if (clampedAvatarLod <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
        matchWorldLodLabel
    } else {
        "${LocaleFormatters.formatDecimal(clampedAvatarLod, decimals = 2)}x"
    }
    val lodEffectiveLabel = if (lodScaledOrClamped) {
        viewerStringResource(
            "settings_graphics_slider_effective_value",
            "%1\$s (active %2\$s)",
            currentLodTargetLabel,
            "${LocaleFormatters.formatDecimal(avatarQuality.effectiveAvatarLodFactor, decimals = 2)}x",
        )
    } else {
        null
    }
    val lodActiveBadgeLabel = if (lodScaledOrClamped) governorBadgeLabel else null

    // 2. Avatar PBR Materials active cap & badge
    val resolvedAvatarPbrState = avatarPbrControlState ?: run {
        val pbrEnabled = !pbrAutoDisabledForVulkan
        val clamped = pbrEnabled && avatarQuality?.secondaryMapsClampedBySafetyCeiling == true
        val summaryKey = when {
            pbrAutoDisabledForVulkan -> AvatarPbrSummaryKey.VULKAN_BELOW_1_2

            clamped ||
                (
                    safetyCeilingActive &&
                        (
                            avatarPbrMaterialsMode == AvatarPbrMaterialsMode.MATCH_WORLD ||
                                avatarPbrMaterialsMode == AvatarPbrMaterialsMode.FULL
                            )
                    ) -> AvatarPbrSummaryKey.SAFETY_CEILING

            else -> AvatarPbrSummaryKey.AVAILABLE
        }
        AvatarPbrControlState(
            requestedMode = avatarPbrMaterialsMode,
            pbrControlEnabled = pbrEnabled,
            isSecondaryMapsClamped = clamped,
            badgeKey = if (!pbrEnabled) pbrMaterialsBadgeKey else null,
            summaryKey = summaryKey,
        )
    }
    val pbrSecondaryMapsClamped = resolvedAvatarPbrState.isSecondaryMapsClamped
    val pbrPolicyBadgeLabel = if (!resolvedAvatarPbrState.pbrControlEnabled) {
        resolvedAvatarPbrState.badgeKey?.localizedLabel()
    } else {
        null
    }
    val pbrActiveBadgeLabel = if (pbrSecondaryMapsClamped) {
        resolvedAvatarPbrState.badgeKey?.localizedLabel() ?: governorBadgeLabel
    } else {
        null
    }
    val pbrEffectiveReadout = if (pbrSecondaryMapsClamped) {
        val currentShortLabel = if (ViewerResourceBridge.isInstalled) {
            stringResource(avatarPbrMaterialsMode.shortLabelRes)
        } else {
            avatarPbrMaterialsMode.shortLabel
        }
        val activeShortLabel = if (ViewerResourceBridge.isInstalled) {
            stringResource(AvatarPbrMaterialsMode.BASE_COLOR_ONLY.shortLabelRes)
        } else {
            AvatarPbrMaterialsMode.BASE_COLOR_ONLY.shortLabel
        }
        viewerStringResource(
            "settings_graphics_slider_effective_value",
            "%1\$s (active %2\$s)",
            currentShortLabel,
            activeShortLabel,
        )
    } else {
        null
    }

    // 3. Avatar Draw Distance active cap & badge
    val resolvedAvatarDraw = avatarQuality?.effectiveAvatarDrawDistanceMeters
    val activeAvatarDrawMeters: Float? = when {
        resolvedAvatarDraw != null -> {
            if (clampedAvatarDraw <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD ||
                resolvedAvatarDraw < clampedAvatarDraw - 0.5f
            ) {
                resolvedAvatarDraw
            } else {
                null
            }
        }

        clampedAvatarDraw <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD &&
            worldDrawDistanceScaledDown &&
            effectiveWorldDrawDistanceMeters != null -> effectiveWorldDrawDistanceMeters

        else -> null
    }
    val drawDistanceRestricted = activeAvatarDrawMeters != null
    val currentDrawTargetLabel = if (clampedAvatarDraw <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
        matchWorldDistLabel
    } else {
        LocaleFormatters.formatMeters(clampedAvatarDraw)
    }
    val drawEffectiveLabel = activeAvatarDrawMeters?.let { activeDist ->
        viewerStringResource(
            "settings_graphics_slider_effective_value",
            "%1\$s (active %2\$s)",
            currentDrawTargetLabel,
            LocaleFormatters.formatMeters(activeDist),
        )
    }
    val drawActiveBadgeLabel = if (
        drawDistanceRestricted &&
        governorBadgeLabel != null &&
        worldDrawDistanceScaledDown
    ) {
        governorBadgeLabel
    } else {
        null
    }

    // 4. Max Attachments per Avatar active cap & badge
    val currentAttachTargetLabel = when (clampedAttach) {
        RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> autoAttachLabel
        RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> unlimitedAttachLabel
        else -> currentAttachLabel ?: "$clampedAttach"
    }
    val cappedActiveAttachments = avatarQuality?.maxAttachmentsPerAvatar?.takeIf { activeCap ->
        activeCap in 1 until RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR && (
            avatarQuality.attachmentsClampedBySafetyCeiling ||
                (governorBadgeLabel != null && clampedAttach == RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO) ||
                clampedAttach == RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED ||
                (clampedAttach > 0 && activeCap < clampedAttach)
            )
    }
    val attachEffectiveLabel = cappedActiveAttachments?.let { activeCap ->
        viewerStringResource(
            "settings_graphics_slider_effective_value",
            "%1\$s (active %2\$s)",
            currentAttachTargetLabel,
            "$activeCap",
        )
    }
    val attachActiveBadgeLabel = if (cappedActiveAttachments != null) governorBadgeLabel else null

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.sectionCardStackSpacing),
    ) {
        AvatarBudgetControlHost(
            embeddedInAccordion = embeddedInAccordion,
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
            ) {
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_avatar_lod_label", "Avatar Mesh Detail (LOD)"),
                    summary = if (safetyCeilingActive || lodScaledOrClamped) {
                        stringResource(UiComponentsR.string.settings_graphics_avatar_lod_summary_ceiling)
                    } else {
                        stringResource(UiComponentsR.string.settings_graphics_avatar_lod_summary)
                    },
                    value = avatarLodFactorToSliderValue(clampedAvatarLod),
                    onValueChange = { onAvatarLodFactorChange(sliderValueToAvatarLodFactor(it)) },
                    valueRange = AVATAR_LOD_SLIDER_MIN..AVATAR_LOD_SLIDER_MAX,
                    unit = SliderValueUnit.MULTIPLIER,
                    valueFormatter = { sliderValue ->
                        val mapped = sliderValueToAvatarLodFactor(sliderValue)
                        if (abs(mapped - clampedAvatarLod) < 1e-3f && lodEffectiveLabel != null) {
                            lodEffectiveLabel
                        } else if (mapped <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
                            matchWorldLodLabel
                        } else {
                            "${LocaleFormatters.formatDecimal(mapped, decimals = 2)}x"
                        }
                    },
                    titleAccessory = lodActiveBadgeLabel?.let { badgeLabel ->
                        {
                            BackendCapabilityBadge(
                                label = badgeLabel,
                                modifier = Modifier.testTag("${testTagPrefix}_avatar_lod_governor_badge"),
                                mergeSemantics = true,
                            )
                        }
                    },
                    sliderModifier = Modifier.testTag("${testTagPrefix}_avatar_lod_slider"),
                )
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.5f,
                    valueWeight = 0.5f,
                    rowVerticalAlignment = Alignment.CenterVertically,
                    label = { labelModifier ->
                        Text(
                            text = matchWorldLodLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = stringResource(UiComponentsR.string.settings_graphics_avatar_lod_tick_range),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = valueModifier,
                        )
                    },
                )
            }
        }

        AvatarBudgetControlHost(
            embeddedInAccordion = embeddedInAccordion,
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = viewerStringResource("settings_graphics_avatar_pbr_mode_label", "Avatar PBR Materials"),
                        style = MaterialTheme.typography.titleSmall,
                        color = frostedCs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        pbrPolicyBadgeLabel != null -> {
                            BackendCapabilityBadge(
                                label = pbrPolicyBadgeLabel,
                                modifier = Modifier.testTag("${testTagPrefix}_avatar_pbr_mode_vulkan_badge"),
                            )
                        }

                        pbrActiveBadgeLabel != null -> {
                            BackendCapabilityBadge(
                                label = pbrActiveBadgeLabel,
                                modifier = Modifier.testTag("${testTagPrefix}_avatar_pbr_mode_governor_badge"),
                                mergeSemantics = true,
                            )
                        }
                    }
                }
                pbrEffectiveReadout?.let { readout ->
                    Text(
                        text = readout,
                        style = MaterialTheme.typography.labelMedium,
                        color = frostedCs.primary,
                        modifier = Modifier.testTag("${testTagPrefix}_avatar_pbr_mode_effective_value"),
                    )
                }
                Text(
                    text = avatarPbrSummaryText(resolvedAvatarPbrState.summaryKey),
                    style = MaterialTheme.typography.bodySmall,
                    color = frostedCs.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                ) {
                    for (mode in AvatarPbrMaterialsMode.entries) {
                        ThemedChip(
                            label = if (
                                ViewerResourceBridge.isInstalled &&
                                !ViewerResourceBridge.isSyntheticFallbackId(mode.shortLabelRes)
                            ) {
                                stringResource(mode.shortLabelRes)
                            } else {
                                mode.shortLabel
                            },
                            selected = avatarPbrMaterialsMode == mode,
                            enabled = resolvedAvatarPbrState.isModeEnabled(mode),
                            role = Role.RadioButton,
                            onClick = { onAvatarPbrMaterialsModeChange(mode) },
                            modifier = Modifier.testTag("${testTagPrefix}_avatar_pbr_mode_${mode.name.lowercase()}"),
                        )
                    }
                }
            }
        }

        AvatarBudgetControlHost(
            embeddedInAccordion = embeddedInAccordion,
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val innerCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
            ) {
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_avatar_draw_distance_label", "Avatar Draw Distance"),
                    summary = if (drawDistanceRestricted) {
                        stringResource(UiComponentsR.string.settings_graphics_avatar_draw_distance_summary_ceiling)
                    } else {
                        stringResource(UiComponentsR.string.settings_graphics_avatar_draw_distance_summary)
                    },
                    value = avatarDrawDistanceToSliderValue(clampedAvatarDraw),
                    onValueChange = { onAvatarDrawDistanceMetersChange(sliderValueToAvatarDrawDistance(it)) },
                    valueRange = AVATAR_DRAW_DISTANCE_SLIDER_MIN..AVATAR_DRAW_DISTANCE_SLIDER_MAX,
                    unit = SliderValueUnit.METERS,
                    valueFormatter = { sliderValue ->
                        val mapped = sliderValueToAvatarDrawDistance(sliderValue)
                        if (abs(mapped - clampedAvatarDraw) < 0.5f && drawEffectiveLabel != null) {
                            drawEffectiveLabel
                        } else if (mapped <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
                            matchWorldDistLabel
                        } else {
                            LocaleFormatters.formatMeters(mapped)
                        }
                    },
                    titleAccessory = drawActiveBadgeLabel?.let { badgeLabel ->
                        {
                            BackendCapabilityBadge(
                                label = badgeLabel,
                                modifier = Modifier.testTag("${testTagPrefix}_avatar_draw_distance_governor_badge"),
                                mergeSemantics = true,
                            )
                        }
                    },
                    sliderModifier = Modifier.testTag("${testTagPrefix}_avatar_draw_distance_slider"),
                )
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.5f,
                    valueWeight = 0.5f,
                    rowVerticalAlignment = Alignment.CenterVertically,
                    label = { labelModifier ->
                        Text(
                            text = matchWorldDistLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = innerCs.onSurfaceVariant,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = stringResource(UiComponentsR.string.settings_graphics_avatar_draw_distance_tick_range),
                            style = MaterialTheme.typography.labelSmall,
                            color = innerCs.onSurfaceVariant,
                            modifier = valueModifier,
                        )
                    },
                )
            }
        }

        AvatarBudgetControlHost(
            embeddedInAccordion = embeddedInAccordion,
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val surfaceCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
            ) {
                ThemedLabeledSlider(
                    label = viewerStringResource("settings_graphics_max_attachments_per_avatar_label", "Max Attachments per Avatar"),
                    summary = if ((safetyCeilingActive || avatarQuality?.attachmentsClampedBySafetyCeiling == true) && clampedAttach != RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO) {
                        stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_summary_ceiling)
                    } else {
                        stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_summary)
                    },
                    value = maxAttachmentsPerAvatarToSliderValue(clampedAttach),
                    onValueChange = { onMaxAttachmentsPerAvatarChange(sliderValueToMaxAttachmentsPerAvatar(it)) },
                    valueRange = MAX_ATTACHMENTS_SLIDER_MIN..MAX_ATTACHMENTS_SLIDER_MAX,
                    unit = SliderValueUnit.INTEGER,
                    valueFormatter = { sliderValue ->
                        val mapped = sliderValueToMaxAttachmentsPerAvatar(sliderValue)
                        if (mapped == clampedAttach && attachEffectiveLabel != null) {
                            attachEffectiveLabel
                        } else {
                            when (mapped) {
                                RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> autoAttachLabel
                                RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> unlimitedAttachLabel
                                clampedAttach -> currentAttachLabel ?: "$mapped"
                                else -> "$mapped"
                            }
                        }
                    },
                    titleAccessory = attachActiveBadgeLabel?.let { badgeLabel ->
                        {
                            BackendCapabilityBadge(
                                label = badgeLabel,
                                modifier = Modifier.testTag("${testTagPrefix}_max_attachments_per_avatar_governor_badge"),
                                mergeSemantics = true,
                            )
                        }
                    },
                    sliderModifier = Modifier.testTag("${testTagPrefix}_max_attachments_per_avatar_slider"),
                )
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_tick_auto),
                        style = MaterialTheme.typography.labelSmall,
                        color = surfaceCs.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.settings_graphics_max_attachments_per_avatar_tick_range),
                        style = MaterialTheme.typography.labelSmall,
                        color = surfaceCs.onSurfaceVariant,
                    )
                    Text(
                        text = unlimitedAttachLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = surfaceCs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AvatarBudgetControlHost(
    embeddedInAccordion: Boolean,
    containerColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (embeddedInAccordion) {
        ThemedAccordionBodyContainer(
            containerColor = containerColor,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
            modifier = modifier,
            content = content,
        )
    } else {
        ThemedCard(
            containerColor = containerColor,
            modifier = modifier,
        ) {
            content(PaddingValues())
        }
    }
}

@Composable
fun GraphicsQualityMasterSlider(
    exactPreset: GraphicsPreset?,
    sliderLevel: Int,
    onApplyPreset: (GraphicsPreset) -> Unit,
) {
    val presetLabels = GraphicsPreset.entries.associateWith { stringResource(it.labelRes) }
    val customPresetPrefix = viewerStringResource("settings_graphics_status_custom", "Custom (~%1\$s)", "%1\$s")
    ThemedLabeledSlider(
        label = stringResource(UiComponentsR.string.settings_graphics_perf_vs_quality_label),
        summary = exactPreset?.let { stringResource(it.summaryRes) }
            ?: stringResource(UiComponentsR.string.settings_graphics_perf_vs_quality_custom_summary),
        value = sliderLevel.toFloat(),
        onValueChange = { raw ->
            onApplyPreset(GraphicsPreset.byLevel(raw.roundToInt()))
        },
        valueRange = 0f..GraphicsPreset.entries.lastIndex.toFloat(),
        steps = GraphicsPreset.entries.size - 2,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v ->
            val p = GraphicsPreset.byLevel(v.roundToInt())
            val pLabel = presetLabels[p] ?: p.label
            if (exactPreset == null) customPresetPrefix.format(pLabel) else pLabel
        },
        sliderModifier = Modifier.testTag("settings_graphics_quality_slider"),
    )
}
