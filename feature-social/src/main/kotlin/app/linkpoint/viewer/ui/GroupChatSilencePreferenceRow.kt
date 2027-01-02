package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.GroupChatSilenceState
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.GroupSilenceDuration
import app.linkpoint.viewer.data.GroupSilenceRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun GroupChatSilencePreferenceRow(
    groupName: String,
    activeRule: GroupSilenceRule?,
    nowMs: Long,
    onSilence: (GroupSilenceDuration) -> Unit,
    onUnmute: () -> Unit,
    notificationRule: GroupNotificationRule = GroupNotificationRule(),
    onSaveRule: ((GroupNotificationRule) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    var showRulesSheet by remember { mutableStateOf(false) }
    val statusText = when (activeRule) {
        null -> when (notificationRule.deliveryMode) {
            GroupNotificationDeliveryMode.ALL -> {
                val quietWindow = notificationRule.quietHours
                if (quietWindow != null) {
                    stringResource(
                        ViewerResourceBridge.stringResByName("group_notif_rules_status_quiet", "Quiet %1\$s"),
                        formatQuietHoursRange(quietWindow),
                    )
                } else {
                    stringResource(FeatureSocialR.string.group_pref_mute_status_active)
                }
            }

            GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS ->
                stringResource(ViewerResourceBridge.stringResByName("group_notif_mode_mentions_title", "Mentions & keywords only"))

            GroupNotificationDeliveryMode.BATCHED_DIGEST ->
                stringResource(ViewerResourceBridge.stringResByName("group_notif_mode_digest_title", "Batched digest"))

            GroupNotificationDeliveryMode.MUTED ->
                stringResource(FeatureSocialR.string.group_pref_mute_status_indefinite)
        }

        GroupSilenceRule.Indefinite -> stringResource(FeatureSocialR.string.group_pref_mute_status_indefinite)

        GroupSilenceRule.UntilRelog -> stringResource(FeatureSocialR.string.group_pref_mute_status_until_relog)

        is GroupSilenceRule.SnoozedUntil -> {
            val mins = GroupChatSilenceState.remainingMinutes(activeRule.expiresAtMs, nowMs)
            pluralStringResource(FeatureSocialR.plurals.group_pref_mute_status_snoozed, mins, mins)
        }
    }
    val hasCustomRule = activeRule != null || !notificationRule.isDefault()
    val rowCd = stringResource(FeatureSocialR.string.group_pref_mute_chat_cd, LocaleFormatters.isolateBidi(groupName))
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .themedAudioClickable(
                    role = Role.Button,
                    shape = LocalLinkpointLook.current.tileShape,
                ) { menuExpanded = true }
                .semantics(mergeDescendants = true) { contentDescription = "$rowCd, $statusText" }
                .padding(vertical = LocalLinkpointDensity.current.compactSpacing)
                .testTag("group_pref_mute_selector"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_pref_mute_chat),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasCustomRule) cs.primary else cs.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = if (activeRule != null) LinkpointIcons.Comms.NotificationsMuted else LinkpointIcons.Comms.Notifications,
                contentDescription = null,
                tint = if (hasCustomRule) cs.primary else cs.onSurfaceVariant,
            )
        }
        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            if (onSaveRule != null) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureSocialR.string.group_notif_rules_title)) },
                    onClick = {
                        menuExpanded = false
                        showRulesSheet = true
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_pref_notification_rules_option"),
                    playInteractionSound = false,
                )
            }
            if (activeRule != null) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("group_mute_option_unmute", "Unmute"))) },
                    onClick = {
                        menuExpanded = false
                        onUnmute()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_pref_mute_option_unmute"),
                )
            }
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.group_mute_option_15m)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.FIFTEEN_MINUTES)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_15m"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("group_mute_option_1h", "Snooze 1 hour"))) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.ONE_HOUR)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_1h"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.group_mute_option_until_relog)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.UNTIL_RELOG)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_until_relog"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.group_mute_option_indefinite)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.INDEFINITE)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_indefinite"),
            )
        }
    }
    if (showRulesSheet && onSaveRule != null) {
        GroupNotificationRulesSheet(
            groupName = groupName,
            initialRule = notificationRule,
            activeSilenceRule = activeRule,
            onSaveRule = onSaveRule,
            onQuickSnooze = onSilence,
            onUnmute = onUnmute,
            onDismiss = { showRulesSheet = false },
        )
    }
}
