package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ConferenceSelectionActionBar(
    selectedCount: Int,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    barTestTag: String,
    buttonTestTag: String,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    feedback: AsyncActionFeedback = AsyncActionFeedback.Idle,
    onDismissFeedback: () -> Unit = {},
    feedbackTestTag: String? = null,
    onTeleport: (() -> Unit)? = null,
    teleportEnabled: Boolean = false,
    teleportButtonTestTag: String? = null,
    onPlanMeetup: (() -> Unit)? = null,
    planMeetupEnabled: Boolean = false,
    planMeetupButtonTestTag: String? = null,
) {
    val canStart = isConnected && selectedCount >= 2
    val startLabel = if (selectedCount > 0) {
        stringResource(FeatureWorldToolsR.string.social_conference_start_count, selectedCount)
    } else {
        stringResource(FeatureWorldToolsR.string.social_conference_start)
    }
    val teleportLabel = if (selectedCount > 0) {
        stringResource(FeatureWorldToolsR.string.social_conference_teleport_count, selectedCount)
    } else {
        stringResource(FeatureWorldToolsR.string.social_conference_teleport)
    }
    ResponsiveReadingChromeContainer(modifier = modifier) {
        ThemedToolPanel(
            title = stringResource(ViewerResourceBridge.stringResByName("social_conference_select", "Conference")),
            subtitle = stringResource(FeatureWorldToolsR.string.social_conference_selected_hint),
            onClose = onCancel,
            closeContentDescription = stringResource(ViewerResourceBridge.stringResByName("social_conference_cancel", "Cancel")),
            modifier = Modifier
                .fillMaxWidth()
                .shellOverlayBottomPadding()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                .testTag(barTestTag),
        ) {
            LinkpointInlineStatusBanner(
                feedback = feedback,
                onDismiss = onDismissFeedback,
                testTag = feedbackTestTag,
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.screenPadding,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
            )
            ThemedFlowActionRow(
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            ) {
                ThemedButton(
                    onClick = onCancel,
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("social_conference_cancel", "Cancel")))
                }
                if (onTeleport != null) {
                    ThemedButton(
                        onClick = onTeleport,
                        enabled = teleportEnabled,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = if (teleportButtonTestTag != null) {
                            Modifier.testTag(teleportButtonTestTag)
                        } else {
                            Modifier
                        },
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.LocationPlace,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(teleportLabel)
                    }
                }
                if (onPlanMeetup != null) {
                    ThemedButton(
                        onClick = onPlanMeetup,
                        enabled = planMeetupEnabled,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = if (planMeetupButtonTestTag != null) {
                            Modifier.testTag(planMeetupButtonTestTag)
                        } else {
                            Modifier
                        },
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.Calendar,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.social_conference_plan_meetup))
                    }
                }
                ThemedButton(
                    onClick = onStart,
                    enabled = canStart,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier.testTag(buttonTestTag),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.NearbyGroup,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(startLabel)
                }
            }
        }
    }
}
