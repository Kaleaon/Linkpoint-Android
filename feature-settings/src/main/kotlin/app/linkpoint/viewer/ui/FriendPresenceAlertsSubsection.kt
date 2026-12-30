package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import app.linkpoint.viewer.audio.UiSoundEffectiveSource
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.viewerStringResource

@Composable
internal fun uiSoundSuppressionSummary(
    effectiveState: UiSoundRowEffectiveState,
): String? = when (effectiveState.source) {
    UiSoundEffectiveSource.PARENT_MUTED ->
        viewerStringResource("sound_ui_source_parent_muted", "Muted by category")

    UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE ->
        viewerStringResource("sound_ui_source_silent_notification_tone", "Silent notification tone")

    else -> null
}

@Composable
internal fun friendPresenceSoundSuppressionSummary(
    onlineState: UiSoundRowEffectiveState,
    offlineState: UiSoundRowEffectiveState,
): String? = when {
    !onlineState.parentEnabled && !offlineState.parentEnabled ->
        viewerStringResource("sound_ui_source_parent_muted", "Muted by category")

    (onlineState.perEventEnabled || offlineState.perEventEnabled) &&
        !onlineState.canPlayForeground &&
        !offlineState.canPlayForeground &&
        (onlineState.isSuppressedBySilentChannelTone || offlineState.isSuppressedBySilentChannelTone) ->
        viewerStringResource("sound_ui_source_silent_notification_tone", "Silent notification tone")

    else -> null
}

@Composable
fun FriendPresenceAlertsSubsection(
    toastEnabled: Boolean,
    localChatEnabled: Boolean,
    soundEnabled: Boolean,
    onToastChange: (Boolean) -> Unit,
    onLocalChatChange: (Boolean) -> Unit,
    onSoundChange: (Boolean) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    soundSummary: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = viewerStringResource("friend_presence_alerts_title", "Friend Presence Alerts"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
            modifier = Modifier.testTag("${testTagPrefix}_heading"),
        )
        Text(
            text = viewerStringResource("friend_presence_alerts_desc", "Control how friend login and logout alerts appear. Contact Set rules still override muted or highlighted friends."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_toast_title", "Floating toasts"),
            summary = viewerStringResource("friend_presence_toast_desc", "Show pop-up alerts when friends log in or out"),
            checked = toastEnabled,
            onCheckedChange = onToastChange,
            modifier = Modifier.testTag("${testTagPrefix}_toast_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_local_chat_title", "Local chat notices"),
            summary = viewerStringResource("friend_presence_local_chat_desc", "Post friend online and offline notices to Local Chat"),
            checked = localChatEnabled,
            onCheckedChange = onLocalChatChange,
            modifier = Modifier.testTag("${testTagPrefix}_local_chat_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_sound_title", "Foreground chime"),
            summary = soundSummary ?: viewerStringResource("friend_presence_sound_desc", "Play a chime when a friend comes online"),
            checked = soundEnabled,
            onCheckedChange = onSoundChange,
            modifier = Modifier.testTag("${testTagPrefix}_sound_toggle"),
        )
        ThemedSurface(
            containerColor = cs.surfaceContainerLow,
            contentColor = cs.onSurfaceVariant,
            useDefaultBorder = false,
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(localChatEnabled)
                .testTag("${testTagPrefix}_local_chat_preview"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Text(
                text = viewerStringResource("friend_presence_local_chat_preview", "System: Aria Linden is now online"),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            )
        }
    }
}
