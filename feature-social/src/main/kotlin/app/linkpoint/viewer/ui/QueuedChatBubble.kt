package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import java.util.Locale
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun QueuedChatBubble(
    queued: QueuedChatMessage,
    onCancel: (() -> Unit)?,
    chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    showChatTimestamps: Boolean = true,
    showChatTimestampSeconds: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val isQuietCard = look.look.card == CardStyle.QUIET
    val isFailed = queued.status == QueuedChatStatus.FAILED
    val statusText = when (queued.status) {
        QueuedChatStatus.PENDING -> stringResource(ViewerResourceBridge.stringResByName("chat_queued_will_send_on_reconnect", "Queued · will send on reconnect"))
        QueuedChatStatus.SENDING -> stringResource(FeatureSocialR.string.chat_queued_sending)
        QueuedChatStatus.FAILED -> stringResource(FeatureSocialR.string.chat_queued_failed)
    }
    val accentColor = if (isFailed) cs.error else lp.warn
    val bubbleBg = if (isFailed) {
        cs.themedSubtleContainerTint(ContainerTone.ERROR)
    } else {
        cs.themedSubtleContainerTint(ContainerTone.TERTIARY, alpha = 0.12f)
    }
    val rowSurfaceStyle = resolveQueuedChatRowSurfaceStyle(
        look = look,
        colorScheme = cs,
        rawAccentColor = accentColor,
        bubbleBg = bubbleBg,
        bubbleBorder = cs.themedBorderTint(accentColor, alpha = 0.50f),
    )
    val locale = Locale.getDefault()
    val time = remember(queued.enqueuedAtMs, showChatTimestamps, showChatTimestampSeconds, locale) {
        formatChatTimestamp(queued.enqueuedAtMs, showChatTimestamps, showChatTimestampSeconds, locale = locale)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat_queued_row_${queued.clientId}"),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = look.densityTokens.microSpacing)
                .semantics(mergeDescendants = true) {},
        ) {
            Icon(
                imageVector = if (isFailed) LinkpointIcons.Status.SyncProblem else LinkpointIcons.Status.PresenceAway,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(look.densityTokens.microSpacing))
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (time != null) {
                Spacer(Modifier.width(look.densityTokens.compactSpacing))
                Text(
                    text = "· $time",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        }
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = rowSurfaceStyle.containerColor,
            border = rowSurfaceStyle.border,
            borderColor = rowSurfaceStyle.borderColor,
            useDefaultBorder = rowSurfaceStyle.useDefaultBorder,
            modifier = Modifier
                .then(
                    if (isQuietCard) {
                        Modifier.fillMaxWidth().clip(look.cardShape).chatTranscriptRowDecoration(rowSurfaceStyle)
                    } else {
                        Modifier.widthIn(max = 320.dp)
                    },
                )
                .testTag("chat_queued_surface_${queued.clientId}"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .padding(start = rowSurfaceStyle.startAccentBarWidth)
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                Text(
                    text = queued.text,
                    style = MaterialTheme.typography.bodyMedium.scaledBy(
                        chatFontSize,
                        dyslexiaReadingModeEnabled = app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled.current,
                    ),
                    color = contentCs.onSurface,
                )
                if (onCancel != null && queued.status != QueuedChatStatus.SENDING) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        ThemedButton(
                            onClick = onCancel,
                            variant = ThemedButtonVariant.TEXT,
                            contentPadding = PaddingValues(
                                horizontal = LocalLinkpointDensity.current.listSpacing,
                                vertical = LocalLinkpointDensity.current.microSpacing,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("chat_queued_cancel_${queued.clientId}"),
                        ) {
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("chat_queued_cancel", "Cancel")),
                                style = MaterialTheme.typography.labelMedium,
                                color = accentColor,
                            )
                        }
                    }
                }
            }
        }
    }
}
