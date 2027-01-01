package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Compact live status card displayed in [FriendsScreen] while a batch teleport rally is active.
 */
@Composable
fun TeleportRallyStatusCard(
    rally: TeleportRallyState,
    isConnected: Boolean,
    onExpandDetails: () -> Unit,
    onResendPending: () -> Unit,
    onStartConference: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    val heading = rally.title.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_rally_card_title", "Teleport Rally")) }
    val progressSummary = if (rally.onlineTotalCount > 0) {
        stringResource(
            FeatureWorldToolsR.string.social_rally_progress_summary,
            rally.arrivedCount,
            rally.onlineTotalCount,
        )
    } else {
        null
    }
    val pendingIds = rally.pendingOrDeclinedOnlineIds
    val canConference = isConnected && rally.conferenceEligibleIds.size >= 2

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("teleport_rally_status_card"),
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardHorizontalPadding(
                look = LocalLinkpointLook.current,
                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
            ),
            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.LocationPlace,
                    contentDescription = null,
                    tint = contentCs.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = heading,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.linkpointHeading(),
                    )
                    if (rally.hostRegionName.isNotBlank()) {
                        Text(
                            text = rally.hostRegionName,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (progressSummary != null) {
                    Text(
                        text = progressSummary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.primary,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("teleport_rally_progress_text"),
                    )
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("teleport_rally_dismiss_btn"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_rally_action_dismiss", "Dismiss")),
                    )
                }
            }

            if (progressSummary != null) {
                val fraction = (rally.progressPercent / 100f).coerceIn(0f, 1f)
                ThemedLinearTrack(
                    progress = fraction,
                    fillColor = contentCs.primary,
                    height = 6.dp,
                    contentDescription = progressSummary,
                    modifier = Modifier.testTag("teleport_rally_progress_bar"),
                )
            }

            if (rally.offlineSlurlSentCount > 0) {
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        FeatureWorldToolsR.plurals.social_rally_offline_sent_badge,
                        rally.offlineSlurlSentCount,
                        rally.offlineSlurlSentCount,
                    ),
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("teleport_rally_offline_badge"),
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.social_rally_action_details),
                    icon = LinkpointIcons.Nav.ExpandMore,
                    onClick = onExpandDetails,
                    modifier = Modifier.testTag("teleport_rally_details_btn"),
                )
                ThemedChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("social_rally_action_resend", "Resend")),
                    icon = LinkpointIcons.Action.Refresh,
                    enabled = isConnected && pendingIds.isNotEmpty(),
                    onClick = onResendPending,
                    modifier = Modifier.testTag("teleport_rally_resend_btn"),
                )
                ThemedChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("social_rally_action_conference", "Conference")),
                    icon = LinkpointIcons.Avatar.NearbyGroup,
                    enabled = canConference,
                    onClick = onStartConference,
                    modifier = Modifier.testTag("teleport_rally_conference_btn"),
                )
            }
        }
    }
}
