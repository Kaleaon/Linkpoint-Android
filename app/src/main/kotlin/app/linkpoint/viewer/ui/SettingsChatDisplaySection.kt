package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chatFontSize
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.setChatFontSize
import app.linkpoint.viewer.setShowChatTimestampSeconds
import app.linkpoint.viewer.setShowChatTimestamps
import app.linkpoint.viewer.showChatTimestampSeconds
import app.linkpoint.viewer.showChatTimestamps
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import java.time.ZoneId
import java.time.ZonedDateTime

@Composable
internal fun chatFontSizeLabel(size: ChatFontSize): String = when (size) {
    ChatFontSize.SMALL -> stringResource(R.string.settings_chat_font_size_small)
    ChatFontSize.MEDIUM -> stringResource(R.string.settings_chat_font_size_medium)
    ChatFontSize.LARGE -> stringResource(R.string.settings_chat_font_size_large)
    ChatFontSize.HUGE -> stringResource(R.string.settings_chat_font_size_huge)
}

@Composable
internal fun SettingsChatDisplaySection(
    host: ViewerHost,
) {
    val chatFontSize by host.chatFontSize.collectAsStateWithLifecycle()
    val showChatTimestamps by host.showChatTimestamps.collectAsStateWithLifecycle()
    val showChatTimestampSeconds by host.showChatTimestampSeconds.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val locale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val zoneId = ZoneId.systemDefault()
    val previewTimestampMs = remember(zoneId) {
        ZonedDateTime.of(2026, 1, 15, 14, 22, 8, 0, zoneId).toInstant().toEpochMilli()
    }
    val previewTime = remember(previewTimestampMs, showChatTimestamps, showChatTimestampSeconds, zoneId, locale) {
        formatChatTimestamp(
            timestampMs = previewTimestampMs,
            showTimestamps = showChatTimestamps,
            showSeconds = showChatTimestampSeconds,
            zoneId = zoneId,
            locale = locale,
        )
    }

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(R.string.settings_chat_display_section_title))
    Text(
        text = stringResource(R.string.settings_chat_font_size_label),
        style = MaterialTheme.typography.labelLarge,
        color = cs.onSurface,
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        for (size in ChatFontSize.entries) {
            ThemedChip(
                selected = chatFontSize == size,
                onClick = { host.setChatFontSize(size) },
                label = { Text(chatFontSizeLabel(size)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_chat_font_size_${size.storageKey}"),
            )
        }
    }
    ThemedSwitchRow(
        title = stringResource(R.string.settings_show_chat_timestamps_title),
        summary = stringResource(R.string.settings_show_chat_timestamps_summary),
        checked = showChatTimestamps,
        onCheckedChange = { enabled -> host.setShowChatTimestamps(enabled) },
        modifier = Modifier.testTag("settings_show_chat_timestamps_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_show_chat_timestamp_seconds_title),
        summary = stringResource(R.string.settings_show_chat_timestamp_seconds_summary),
        checked = showChatTimestampSeconds,
        onCheckedChange = { enabled -> host.setShowChatTimestampSeconds(enabled) },
        enabled = showChatTimestamps,
        modifier = Modifier.testTag("settings_show_chat_timestamp_seconds_toggle"),
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_chat_display_preview"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Text(
                text = stringResource(R.string.settings_chat_display_preview_label),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                Text(
                    text = stringResource(R.string.settings_chat_display_preview_sender),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (previewTime != null) {
                    Text(
                        text = "· $previewTime",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                        modifier = Modifier.testTag("settings_chat_display_preview_timestamp"),
                    )
                }
            }
            Text(
                text = stringResource(R.string.settings_chat_display_preview_message),
                style = MaterialTheme.typography.bodyMedium.scaledBy(chatFontSize),
                color = cs.onSurface,
                modifier = Modifier.testTag("settings_chat_display_preview_message"),
            )
        }
    }
}
