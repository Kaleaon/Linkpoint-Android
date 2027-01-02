package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.CardinalBearing
import app.linkpoint.core.tools.ExplorationContinentId
import app.linkpoint.core.tools.ExplorationContinentProgress
import app.linkpoint.core.tools.ExplorationProgressSummary
import app.linkpoint.core.tools.RouteGuidance
import app.linkpoint.viewer.data.VisitedRegionRecord
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Returns `true` when any RLVa map or location lock requires suppressing exploration progress,
 * visited-region shading, and route guidance overlays.
 */
fun shouldSuppressExplorationOverlays(
    worldMapLocked: Boolean,
    hideLocation: Boolean,
    miniMapLocked: Boolean,
): Boolean = worldMapLocked || hideLocation || miniMapLocked

/**
 * Computes translucent warm-amber fill alpha for a visited region scaled by [visitCount],
 * clamped to `[0.18f, 0.45f]`.
 */
fun visitedRegionShadeAlpha(visitCount: Int): Float = when {
    visitCount <= 1 -> 0.18f
    visitCount == 2 -> 0.25f
    visitCount == 3 -> 0.32f
    visitCount <= 7 -> 0.38f
    else -> 0.45f
}

@Composable
fun localizedContinentName(id: ExplorationContinentId): String = stringResource(
    when (id) {
        ExplorationContinentId.BELLISSERIA -> FeatureWorldToolsR.string.world_map_passport_continent_bellisseria
        ExplorationContinentId.MAINLAND -> FeatureWorldToolsR.string.world_map_passport_continent_mainland
    },
)

@Composable
fun localizedCardinalBearing(bearing: CardinalBearing): String = stringResource(
    when (bearing) {
        CardinalBearing.NORTH -> FeatureWorldToolsR.string.world_map_bearing_north
        CardinalBearing.SOUTH -> FeatureWorldToolsR.string.world_map_bearing_south
        CardinalBearing.EAST -> FeatureWorldToolsR.string.world_map_bearing_east
        CardinalBearing.WEST -> FeatureWorldToolsR.string.world_map_bearing_west
    },
)

/**
 * Compact floating route-guidance pill shown beneath the search bar on the World Map when
 * a contiguous route is active (and not suppressed by RLVa).
 */
@Composable
fun WorldMapRouteGuidancePill(
    guidance: RouteGuidance,
    passportBadgePercent: Int?,
    onOpenPassport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val bearingLabel = localizedCardinalBearing(guidance.bearing)
    val simsLeftLabel = pluralStringResource(
        FeatureWorldToolsR.plurals.world_map_route_sims_left,
        guidance.remainingCrossings,
        guidance.remainingCrossings,
    )
    val guidanceText = stringResource(
        FeatureWorldToolsR.string.world_map_route_guidance_summary,
        bearingLabel,
        guidance.nextRegionName,
        simsLeftLabel,
        guidance.remainingDistanceMeters,
    )
    val openPassportCd = stringResource(FeatureWorldToolsR.string.world_map_passport_open_cd)

    ThemedViewportOverlay(
        modifier = modifier.testTag("world_map_route_guidance_pill"),
        shape = look.chipShape,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = cs.primary,
    ) {
        val innerCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing, vertical = look.densityTokens.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.World.Compass,
                contentDescription = null,
                tint = innerCs.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = guidanceText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = innerCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .linkpointPoliteStatus()
                    .testTag("world_map_route_guidance_text"),
            )
            if (passportBadgePercent != null) {
                ThemedSurface(
                    onClick = onOpenPassport,
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.chipShape,
                    containerColor = innerCs.secondaryContainer,
                    contentColor = innerCs.onSecondaryContainer,
                    borderColor = innerCs.secondary,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .minimumInteractiveComponentSize()
                        .semantics { contentDescription = openPassportCd }
                        .testTag("world_map_route_guidance_passport_badge"),
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = density.compactSpacing,
                            vertical = look.densityTokens.microSpacing,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_map_passport_badge_percent, passportBadgePercent),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Exploration Passport modal bottom sheet displaying unique visited region totals,
 * Mainland & Bellisseria continent completion bars, and the recent exploration trail.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExplorationPassportSheet(
    summary: ExplorationProgressSummary,
    recentTrail: List<VisitedRegionRecord>,
    onSelectRegion: (VisitedRegionRecord) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val title = stringResource(FeatureWorldToolsR.string.world_map_passport_title)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        sheetState = sheetState,
        paneTitleText = title,
        scrollableBody = true,
        compactHeightScrollAdaptive = false,
        modifier = modifier.testTag("exploration_passport_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing)
                .padding(bottom = density.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            // Total unique visited regions summary card
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("exploration_passport_summary_card"),
            ) {
                val innerCs = MaterialTheme.colorScheme
                val stackSummary = currentEffectiveFontScale() >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
                if (stackSummary) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                vertical = density.cardPadding,
                            ),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_map_passport_unique_regions_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = innerCs.onSurfaceVariant,
                            )
                            Text(
                                text = summary.totalUniqueRegions.toString(),
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = innerCs.primary,
                                modifier = Modifier.testTag("exploration_passport_unique_count"),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_map_passport_total_visits_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = innerCs.onSurfaceVariant,
                            )
                            Text(
                                text = summary.totalVisits.toString(),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = look.monoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = innerCs.secondary,
                                modifier = Modifier.testTag("exploration_passport_total_visits"),
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                vertical = density.cardPadding,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_map_passport_unique_regions_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = innerCs.onSurfaceVariant,
                            )
                            Text(
                                text = summary.totalUniqueRegions.toString(),
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = innerCs.primary,
                                modifier = Modifier.testTag("exploration_passport_unique_count"),
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_map_passport_total_visits_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = innerCs.onSurfaceVariant,
                            )
                            Text(
                                text = summary.totalVisits.toString(),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = look.monoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = innerCs.secondary,
                                modifier = Modifier.testTag("exploration_passport_total_visits"),
                            )
                        }
                    }
                }
            }

            // Continent completion bars for Bellisseria & Mainland
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_map_passport_continents_heading),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = cs.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                for (continent in summary.continents) {
                    ContinentCompletionBar(
                        progress = continent,
                        modifier = Modifier.testTag("exploration_passport_continent_${continent.id.name.lowercase()}"),
                    )
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            // Recent trail list
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_map_passport_recent_trail_heading),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = cs.onSurfaceVariant,
            )
            if (recentTrail.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_map_passport_recent_trail_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("exploration_passport_empty_trail"),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
                    recentTrail.take(25).forEach { record ->
                        val focusCd = pluralStringResource(
                            FeatureWorldToolsR.plurals.world_map_passport_trail_item_cd,
                            record.visitCount,
                            record.regionName,
                            record.gridX,
                            record.gridY,
                            record.visitCount,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .minimumInteractiveComponentSize()
                                .semantics { contentDescription = focusCd }
                                .themedAudioClickable(drawBorder = false, role = Role.Button) {
                                    onSelectRegion(record)
                                }
                                .padding(vertical = look.densityTokens.microSpacing)
                                .testTag("exploration_passport_trail_${record.gridX}_${record.gridY}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = record.regionName,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_map_sim_grid_coords, record.gridX, record.gridY),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = look.chipShape,
                                containerColor = cs.secondaryContainer,
                                contentColor = cs.onSecondaryContainer,
                                useDefaultBorder = false,
                                allowBorderlessInBrutalist = false,
                            ) {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_map_sim_visited_count, record.visitCount),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    modifier = Modifier.padding(
                                        horizontal = density.compactSpacing,
                                        vertical = look.densityTokens.microSpacing,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(density.compactSpacing))
        }
    }
}

@Composable
fun ContinentCompletionBar(
    progress: ExplorationContinentProgress,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val name = localizedContinentName(progress.id)
    val countLabel = pluralStringResource(
        FeatureWorldToolsR.plurals.world_map_passport_continent_progress,
        progress.targetCount,
        name,
        progress.visitedCount,
        progress.targetCount,
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = countLabel,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${progress.percent}%",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = look.monoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = cs.secondary,
            )
        }
        ThemedLinearProgressIndicator(
            progress = { progress.fraction },
            color = cs.secondary,
            trackColor = cs.surfaceContainerHighest,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(look.chipShape),
        )
    }
}
