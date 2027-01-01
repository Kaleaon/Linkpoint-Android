package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.CrowdDietPlan
import app.linkpoint.viewer.CrowdDietPreset
import app.linkpoint.viewer.CrowdDietSessionState
import app.linkpoint.viewer.CrowdReadinessLevel
import app.linkpoint.viewer.PreTeleportReadinessPrompt
import app.linkpoint.viewer.SafeArrivalOverrideState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@StringRes
private fun readinessRatingLabelRes(rating: RegionRatingKind): Int = when (rating) {
    RegionRatingKind.GENERAL -> ViewerResourceBridge.stringResByName("settings_maturity_option_general")
    RegionRatingKind.MODERATE -> ViewerResourceBridge.stringResByName("settings_maturity_option_moderate")
    RegionRatingKind.ADULT -> ViewerResourceBridge.stringResByName("settings_maturity_option_adult")
    else -> ViewerResourceBridge.stringResByName("settings_maturity_option_general")
}

/**
 * Shared pre-teleport crowd readiness bottom sheet mounted at root level so all teleport entry
 * points (`TeleportScreen`, `InventoryLandmarkInspectorSheet`, `ExternalTeleportConfirmDialog`,
 * and `HopItineraryController`) present one consistent Material 3 Safe Arrival decision surface.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreTeleportReadinessSheet(host: ViewerHost) {
    val prompt by host.preTeleportReadinessPrompt.collectAsStateWithLifecycle()
    val active = prompt ?: return
    val rendererSelfComplexity by host.selfAvatarComplexity.collectAsStateWithLifecycle()
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val isTryOnActive = tryOnSession != null
    val crowdDietPlan = remember(active.regionName, rendererSelfComplexity) {
        host.computeCrowdDietPlan(
            preset = CrowdDietPreset.UNDER_80K_ARC,
            complexityReport = host.resolveSelfAvatarComplexity(rendererSelfComplexity),
        )
    }
    var crowdDietEnabled by remember(active.regionName, active.agentCount) { mutableStateOf(false) }

    val paneTitle = stringResource(
        if (active.crowdLevel == CrowdReadinessLevel.CROWDED) {
            FeatureWorldToolsR.string.teleport_readiness_kicker_crowded
        } else {
            FeatureWorldToolsR.string.teleport_readiness_kicker_busy
        },
    )

    ThemedBottomSheet(
        onDismissRequest = host::cancelPreTeleportReadiness,
        paneTitleText = paneTitle,
        compactHeightScrollAdaptive = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("pre_teleport_readiness_sheet"),
    ) {
        PreTeleportReadinessSheetContent(
            prompt = active,
            onSafeArrival = {
                host.confirmPreTeleportSafeArrival(enableCrowdDiet = crowdDietEnabled && !isTryOnActive)
            },
            onTeleportNormally = host::confirmPreTeleportNormal,
            onSkipAndRetryLater = host::skipAndRetryLaterPreTeleport,
            onCancel = host::cancelPreTeleportReadiness,
            crowdDietPlan = crowdDietPlan,
            crowdDietEnabled = crowdDietEnabled,
            onCrowdDietEnabledChange = { crowdDietEnabled = it },
            isTryOnSessionActive = isTryOnActive,
            modifier = Modifier.verticalScroll(rememberScrollState()),
        )
    }
}

/**
 * Stateless presentation body for [PreTeleportReadinessSheet], directly testable under
 * Robolectric Compose rules without requiring a live network session.
 */
@Composable
fun PreTeleportReadinessSheetContent(
    prompt: PreTeleportReadinessPrompt,
    onSafeArrival: () -> Unit,
    onTeleportNormally: () -> Unit,
    onSkipAndRetryLater: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    crowdDietPlan: CrowdDietPlan? = null,
    crowdDietEnabled: Boolean = false,
    onCrowdDietEnabledChange: (Boolean) -> Unit = {},
    isTryOnSessionActive: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val isCrowded = prompt.crowdLevel == CrowdReadinessLevel.CROWDED

    val kickerColor = if (isCrowded) cs.error else cs.tertiary
    val badgeContainerColor = if (isCrowded) cs.errorContainer else cs.tertiaryContainer
    val badgeBorderColor = if (isCrowded) cs.error else cs.tertiary
    val badgeContentColor = if (isCrowded) cs.onErrorContainer else cs.onTertiaryContainer

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = density.cardPadding, vertical = density.listSpacing)
            .testTag("pre_teleport_readiness_content"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        // Header block: warning kicker, destination title, monospace coordinates
        Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
            Text(
                text = stringResource(
                    if (isCrowded) {
                        FeatureWorldToolsR.string.teleport_readiness_kicker_crowded
                    } else {
                        FeatureWorldToolsR.string.teleport_readiness_kicker_busy
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = kickerColor,
                modifier = Modifier.testTag("pre_teleport_readiness_kicker"),
            )
            Text(
                text = prompt.displayTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("pre_teleport_readiness_title"),
            )
            Text(
                text = prompt.formattedLocation,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("pre_teleport_readiness_location"),
            )
        }

        // Maturity + Crowd readiness badges
        ThemedFlowActionRow(
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            prompt.rating?.let { rating ->
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = cs.surfaceContainerHigh,
                    border = look.cardBorder ?: look.borderStroke(cs.outline),
                    modifier = Modifier.testTag("pre_teleport_readiness_maturity_badge"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = stringResource(readinessRatingLabelRes(rating)),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                    )
                }
            }
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.badgeShape,
                containerColor = badgeContainerColor,
                border = look.borderStroke(badgeBorderColor),
                modifier = Modifier.testTag("pre_teleport_readiness_crowd_badge"),
            ) {
                Text(
                    text = stringResource(
                        if (isCrowded) {
                            FeatureWorldToolsR.string.teleport_readiness_badge_crowded
                        } else {
                            FeatureWorldToolsR.string.teleport_readiness_badge_busy
                        },
                        prompt.agentCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeContentColor,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                )
            }
        }

        // Device tier warning copy
        Text(
            text = pluralStringResource(
                if (isCrowded) {
                    FeatureWorldToolsR.plurals.teleport_readiness_warning_crowded
                } else {
                    FeatureWorldToolsR.plurals.teleport_readiness_warning_busy
                },
                prompt.agentCount,
                prompt.agentCount,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("pre_teleport_readiness_warning"),
        )

        // Safe Arrival protections summary card
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = cs.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("pre_teleport_readiness_protections_card"),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.teleport_readiness_protections_title),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = frostedCs.onSurface,
                )
                SafeArrivalProtectionBullet(
                    text = stringResource(FeatureWorldToolsR.string.teleport_readiness_protections_draw_distance),
                )
                SafeArrivalProtectionBullet(
                    text = stringResource(FeatureWorldToolsR.string.teleport_readiness_protections_impostors),
                )
                SafeArrivalProtectionBullet(
                    text = stringResource(FeatureWorldToolsR.string.teleport_readiness_protections_particles),
                )
                val eligibleCrowdDietPlan = crowdDietPlan?.takeIf {
                    it.exceedsCrowdThreshold && it.candidatesToShed.isNotEmpty()
                }
                if (eligibleCrowdDietPlan != null) {
                    ThemedHorizontalDivider()
                    val shedCount = eligibleCrowdDietPlan.candidatesToShed.size
                    val toggleSummary = if (isTryOnSessionActive) {
                        stringResource(ViewerResourceBridge.stringResByName("crowd_diet_notice_try_on_active"))
                    } else {
                        pluralStringResource(
                            FeatureWorldToolsR.plurals.teleport_readiness_crowd_diet_toggle_summary,
                            shedCount,
                            shedCount,
                            formatArcInteger(eligibleCrowdDietPlan.estimatedArcSaved),
                        )
                    }
                    ThemedSwitchRow(
                        title = stringResource(FeatureWorldToolsR.string.teleport_readiness_crowd_diet_toggle_title),
                        summary = toggleSummary,
                        checked = crowdDietEnabled && !isTryOnSessionActive,
                        onCheckedChange = onCrowdDietEnabledChange,
                        enabled = !isTryOnSessionActive,
                        modifier = Modifier.testTag("pre_teleport_crowd_diet_toggle"),
                    )
                }
            }
        }

        // Stacked action buttons (all >= 48.dp touch targets)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedButton(
                onClick = onSafeArrival,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pre_teleport_safe_arrival_button"),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.teleport_readiness_action_safe_arrival),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            ThemedButton(
                onClick = onTeleportNormally,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pre_teleport_normal_button"),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.teleport_readiness_action_normal),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (prompt.isHopItinerary) {
                ThemedButton(
                    onClick = onSkipAndRetryLater,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("pre_teleport_skip_retry_button"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.teleport_readiness_action_skip_retry),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            ThemedButton(
                onClick = onCancel,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pre_teleport_cancel_button"),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.teleport_readiness_action_cancel),
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SafeArrivalProtectionBullet(text: String) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = "•",
            style = MaterialTheme.typography.bodySmall,
            color = cs.primary,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Compact world HUD banner displayed while [SafeArrivalOverrideState.active] is true,
 * allowing one-tap restoration of the resident's saved visual settings (and shed Crowd Diet
 * attachments when both modes are active).
 */
@Composable
fun SafeArrivalHudBanner(
    safeArrivalState: SafeArrivalOverrideState,
    onRestoreNormalVisuals: () -> Unit,
    modifier: Modifier = Modifier,
    crowdDietState: CrowdDietSessionState = CrowdDietSessionState(),
    isTryOnActive: Boolean = false,
    onRestoreCrowdDietOutfit: () -> Unit = {},
) {
    if (!safeArrivalState.active) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val crowdDietActive = crowdDietState.active
    val bodyText = if (crowdDietActive) {
        val dietSummary = pluralStringResource(
            FeatureWorldToolsR.plurals.crowd_diet_banner_summary,
            crowdDietState.shedCount,
            crowdDietState.shedCount,
            formatArcInteger(crowdDietState.estimatedArcSaved),
        )
        stringResource(FeatureWorldToolsR.string.teleport_safe_arrival_banner_body_with_crowd_diet, dietSummary)
    } else {
        stringResource(FeatureWorldToolsR.string.teleport_safe_arrival_banner_body)
    }

    val bannerContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = cs.secondaryContainer,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = cs.secondaryContainer,
        contentColor = cs.onSecondaryContainer,
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = look,
                defaultHorizontal = density.cardPadding,
                containerColor = bannerContainerColor,
            ),
            vertical = density.listSpacing,
        ),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("world_safe_arrival_banner"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.PermissionsShield,
                    contentDescription = null,
                    tint = cs.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.teleport_safe_arrival_banner_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = bodyText,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSecondaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.End),
            ) {
                if (crowdDietActive) {
                    ThemedButton(
                        onClick = onRestoreCrowdDietOutfit,
                        enabled = !crowdDietState.isBusy && !isTryOnActive,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_safe_arrival_restore_outfit_button"),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.crowd_diet_banner_restore_action),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ThemedButton(
                    onClick = onRestoreNormalVisuals,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_safe_arrival_restore_button"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.teleport_safe_arrival_banner_restore),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Compact top-center world HUD banner displayed while [CrowdDietSessionState.active] is true
 * without Safe Arrival, showing shed item count, ARC saved, and a one-tap Restore Outfit action.
 */
@Composable
fun CrowdDietHudBanner(
    crowdDietState: CrowdDietSessionState,
    onRestoreOutfit: () -> Unit,
    modifier: Modifier = Modifier,
    isTryOnActive: Boolean = false,
) {
    if (!crowdDietState.active) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens

    val bannerContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = cs.hudOverlaySurface(look),
    )
    ThemedViewportOverlay(
        containerColor = bannerContainerColor,
        contentColor = cs.onSurface,
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = look,
                defaultHorizontal = density.cardPadding,
                containerColor = bannerContainerColor,
            ),
            vertical = density.listSpacing,
        ),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("world_crowd_diet_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.PermissionsShield,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.crowd_diet_banner_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = pluralStringResource(
                        FeatureWorldToolsR.plurals.crowd_diet_banner_summary,
                        crowdDietState.shedCount,
                        crowdDietState.shedCount,
                        formatArcInteger(crowdDietState.estimatedArcSaved),
                    ),
                    style = MaterialTheme.typography.labelSmall.withTelemetryTabularMono(),
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onRestoreOutfit,
                enabled = !crowdDietState.isBusy && !isTryOnActive,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_crowd_diet_restore_button"),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.crowd_diet_banner_restore_action),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
