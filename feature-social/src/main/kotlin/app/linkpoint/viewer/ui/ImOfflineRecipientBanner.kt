package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

fun resolveImPeerOnline(
    peerId: UUID,
    friendsById: Map<UUID, Friend>,
    nearby: List<NearbyAvatar>,
): Boolean? {
    val friend = friendsById[peerId]
    val isNearby = nearby.any { it.id == peerId }
    return when {
        friend?.online == true || isNearby -> true
        friend != null -> false
        else -> null
    }
}

@Composable
internal fun ImOfflineRecipientBanner(
    visibleOpenName: String,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    val bannerMessage = stringResource(
        FeatureSocialR.string.im_offline_recipient_banner,
        LocaleFormatters.isolateBidi(visibleOpenName),
    )
    ResponsiveReadingChromeContainer {
        ThemedCard(
            accentBarColor = cs.primary,
            contentPadding = PaddingValues(
                horizontal = densityTokens.cardPadding,
                vertical = densityTokens.compactSpacing,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = densityTokens.screenPadding,
                    vertical = densityTokens.microSpacing,
                )
                .linkpointPoliteStatus(mergeDescendants = false)
                .testTag("im_offline_recipient_banner"),
        ) {
            val cardCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Info,
                    contentDescription = null,
                    tint = cardCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = bannerMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = cardCs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("im_offline_recipient_banner_dismiss"),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.quick_reply_dismiss),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
