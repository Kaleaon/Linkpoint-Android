package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Set-level batch action bar for one-tap Conference and confirmed Teleport Set actions.
 */
@Composable
fun ContactSetBatchActionBar(
    set: ContactSet,
    onlineRecipients: List<Friend>,
    isConnected: Boolean,
    feedback: AsyncActionFeedback,
    onDismissFeedback: () -> Unit,
    onStartConference: () -> Unit,
    onRequestBatchTeleport: () -> Unit,
    modifier: Modifier = Modifier,
    onPlanMeetup: (() -> Unit)? = null,
    planMeetupEnabled: Boolean = true,
) {
    val swatch = Color(set.colorArgb)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("contact_set_batch_bar"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        LinkpointInlineStatusBanner(
            feedback = feedback,
            onDismiss = onDismissFeedback,
            testTag = "contact_set_batch_feedback_banner",
        )
        ThemedCard(
            modifier = Modifier.fillMaxWidth(),
            border = LocalLinkpointLook.current.borderStroke(color = MaterialTheme.colorScheme.themedBorderTint(swatch, alpha = 0.55f)),
            containerColor = MaterialTheme.colorScheme.themedSurfaceTint(swatch, alpha = 0.08f),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(LocalLinkpointLook.current.swatchShape)
                            .background(swatch),
                    )
                    Text(
                        text = set.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = pluralStringResource(
                            FeatureSocialR.plurals.social_contact_sets_online_count,
                            onlineRecipients.size,
                            onlineRecipients.size,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedChip(
                        label = stringResource(FeatureSocialR.string.social_contact_sets_conference),
                        icon = LinkpointIcons.Avatar.NearbyGroup,
                        active = true,
                        enabled = isConnected && onlineRecipients.size >= 2,
                        onClick = onStartConference,
                        modifier = Modifier.testTag("contact_set_batch_conference_btn"),
                    )
                    ThemedChip(
                        label = stringResource(FeatureSocialR.string.social_contact_sets_teleport_set),
                        icon = LinkpointIcons.World.LocationPlace,
                        enabled = isConnected && onlineRecipients.isNotEmpty(),
                        onClick = onRequestBatchTeleport,
                        modifier = Modifier.testTag("contact_set_batch_teleport_btn"),
                    )
                    if (onPlanMeetup != null) {
                        ThemedChip(
                            label = stringResource(FeatureSocialR.string.social_meetup_plan_title),
                            icon = LinkpointIcons.World.Calendar,
                            enabled = planMeetupEnabled,
                            onClick = onPlanMeetup,
                            modifier = Modifier.testTag("contact_set_batch_plan_meetup_btn"),
                        )
                    }
                }
            }
        }
    }
}
