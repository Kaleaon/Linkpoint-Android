package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.core.model.GroupExperiencesState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.CapabilityTechnicalDetailsDisclosure
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

fun LazyListScope.groupDetailExperiencesItems(
    state: GroupExperiencesState,
    isConnected: Boolean,
    onRefresh: () -> Unit,
    onOpenExperience: (UUID) -> Unit,
) {
    if (!isConnected) {
        item(key = "grp_exp_reconnecting") {
            ThemedInlineStatusBanner(
                message = stringResource(FeatureSocialR.string.group_experiences_reconnecting),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("group_experiences_reconnecting"),
            )
        }
    }

    if (isConnected && !state.capabilitiesAvailable && !state.loading) {
        item(key = "grp_exp_cap_unavailable") {
            ThemedToolPanel(
                title = stringResource(FeatureSocialR.string.group_experiences_cap_unavailable_title),
                modifier = Modifier.testTag("group_experiences_cap_unavailable"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.SecurityFailed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(FeatureSocialR.string.group_experiences_cap_unavailable_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    CapabilityTechnicalDetailsDisclosure(
                        missingCapability = "GroupExperiences",
                        testTagPrefix = "group_experiences_capability_details",
                    )
                }
            }
        }
        return
    }

    item(key = "grp_exp_header") {
        val density = LocalLinkpointDensity.current
        val headerTitle = if (state.loaded || state.experienceIds.isNotEmpty()) {
            stringResource(FeatureSocialR.string.group_experiences_header_count, state.experienceIds.size)
        } else {
            stringResource(FeatureSocialR.string.group_experiences_header)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("group_experiences_header"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = headerTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = density.listSpacing),
            )
            ThemedChip(
                label = stringResource(FeatureSocialR.string.group_experiences_action_refresh),
                icon = LinkpointIcons.Action.Refresh,
                onClick = onRefresh,
                enabled = isConnected && !state.loading,
                contentDescription = stringResource(FeatureSocialR.string.group_experiences_refresh_cd),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_experiences_refresh_button"),
            )
        }
    }

    if (isConnected && state.error != null) {
        item(key = "grp_exp_error") {
            ThemedInlineStatusBanner(
                message = stringResource(FeatureSocialR.string.group_experiences_load_error),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("group_experiences_error"),
            )
        }
    }

    if (state.loading && state.experienceIds.isEmpty()) {
        item(key = "grp_exp_loading") {
            SkeletonCardList(
                contentDescription = stringResource(FeatureSocialR.string.group_experiences_loading),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("group_experiences_loading"),
            )
        }
        return
    }

    if (state.experienceIds.isEmpty()) {
        if (isConnected && state.error == null) {
            item(key = "grp_exp_empty") {
                val cs = MaterialTheme.colorScheme
                ThemedSurface(
                    containerColor = cs.surfaceContainer,
                    contentColor = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("group_experiences_empty"),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.group_experiences_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                    )
                }
            }
        }
        return
    }

    items(
        items = state.experienceIds,
        key = { expId -> "grp_exp_$expId" },
    ) { experienceId ->
        GroupExperienceCard(
            experienceId = experienceId,
            summary = state.summaries[experienceId],
            onClick = { onOpenExperience(experienceId) },
        )
    }
}

@Composable
private fun GroupExperienceCard(
    experienceId: UUID,
    summary: ExperienceSummary?,
    onClick: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val title = summary?.name?.takeIf { it.isNotBlank() } ?: experienceId.toString()
    val ownerName = summary?.ownerName?.takeIf { it.isNotBlank() }
        ?: stringResource(FeatureSocialR.string.group_experiences_unknown_owner)
    val description = summary?.description?.takeIf { it.isNotBlank() }
    val maturitySpec = resolveGroupExperienceMaturitySpec(summary?.maturity ?: 0)

    ThemedClickableSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.CARD,
        contentPadding = PaddingValues(density.sectionSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("group_experience_card_$experienceId"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                ThemedFlowActionRow(
                    horizontalSpacing = look.densityTokens.compactSpacing,
                    verticalSpacing = look.densityTokens.microSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (maturitySpec != null) {
                        ThemedStatusBadge(
                            label = stringResource(maturitySpec.first),
                            tone = maturitySpec.second,
                            surface = contentCs.surfaceContainer,
                            modifier = Modifier.testTag("group_experience_maturity_$experienceId"),
                        )
                    }
                }
                Text(
                    text = stringResource(FeatureSocialR.string.group_experiences_owner_label, ownerName),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (description != null) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private fun resolveGroupExperienceMaturitySpec(maturity: Int): Pair<Int, StatusBadgeTone>? = when (maturity) {
    13 -> FeatureSocialR.string.experiences_maturity_general to StatusBadgeTone.PRIMARY
    21 -> FeatureSocialR.string.group_experiences_maturity_moderate to StatusBadgeTone.NEUTRAL
    42 -> FeatureSocialR.string.group_experiences_maturity_adult to StatusBadgeTone.WARNING
    else -> null
}
