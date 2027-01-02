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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import app.linkpoint.viewer.audio.UiSoundEffectiveSource
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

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
            text = stringResource(FeatureSettingsR.string.friend_presence_alerts_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
            modifier = Modifier.testTag("${testTagPrefix}_heading"),
        )
        Text(
            text = stringResource(FeatureSettingsR.string.friend_presence_alerts_desc),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.friend_presence_toast_title),
            summary = stringResource(FeatureSettingsR.string.friend_presence_toast_desc),
            checked = toastEnabled,
            onCheckedChange = onToastChange,
            modifier = Modifier.testTag("${testTagPrefix}_toast_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.friend_presence_local_chat_title),
            summary = stringResource(FeatureSettingsR.string.friend_presence_local_chat_desc),
            checked = localChatEnabled,
            onCheckedChange = onLocalChatChange,
            modifier = Modifier.testTag("${testTagPrefix}_local_chat_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.friend_presence_sound_title),
            summary = soundSummary ?: stringResource(FeatureSettingsR.string.friend_presence_sound_desc),
            checked = soundEnabled,
            onCheckedChange = onSoundChange,
            modifier = Modifier.testTag("${testTagPrefix}_sound_toggle"),
        )
        ThemedSurface(
            containerColor = cs.surfaceContainerLow,
            contentColor = cs.onSurfaceVariant,
            useDefaultBorder = false,
            allowBorderlessInBrutalist = false,
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(localChatEnabled)
                .testTag("${testTagPrefix}_local_chat_preview"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(FeatureSettingsR.string.friend_presence_local_chat_preview),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                    ),
                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                ),
            )
        }
    }
}
