package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.setAntiSpamEnabled
import app.linkpoint.viewer.setAntiSpamEventThreshold
import app.linkpoint.viewer.setAntiSpamIncludeOwnObjects
import app.linkpoint.viewer.setAntiSpamNewlineCap
import app.linkpoint.viewer.setAntiSpamWindowSeconds
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.unblockAllGriefGuardSpam
import kotlin.math.roundToInt

/**
 * Advanced-panel subtitle (RLVa state). Kept outside [SettingsScreen] so
 * its composable-size ceiling holds, like [settingsPanelSearchText].
 */
@Composable
internal fun settingsAdvancedSubtitle(rlvaEnabled: Boolean, restrictionCount: Int): String = if (rlvaEnabled) {
    pluralStringResource(
        R.plurals.settings_advanced_subtitle_rlva_active,
        restrictionCount,
        restrictionCount,
    )
} else {
    stringResource(R.string.settings_advanced_subtitle_rlva_disabled)
}

/** Diagnostics-panel subtitle (auto-capture state + report count). */
@Composable
internal fun settingsDiagnosticsSubtitle(autoCapture: Boolean, reportCount: Int): String = pluralStringResource(
    if (autoCapture) {
        R.plurals.settings_diagnostics_subtitle_auto_capture_on
    } else {
        R.plurals.settings_diagnostics_subtitle_auto_capture_off
    },
    reportCount,
    reportCount,
)

@Composable
internal fun settingsDisplayAccessibilitySubtitle(
    compactDensityEnabled: Boolean,
    largeTypeEnabled: Boolean,
    desktopFloatersEnabled: Boolean,
    reduceMotionEnabled: Boolean,
): String {
    val activeLabels = buildList {
        if (compactDensityEnabled) add(stringResource(R.string.settings_compact_density_title))
        if (largeTypeEnabled) add(stringResource(R.string.settings_large_type_title))
        if (desktopFloatersEnabled) add(stringResource(R.string.settings_desktop_floaters_title))
        if (reduceMotionEnabled) add(stringResource(R.string.settings_reduce_motion))
    }
    return if (activeLabels.isEmpty()) {
        stringResource(R.string.settings_display_accessibility_subtitle_default)
    } else {
        activeLabels.joinToString(" · ")
    }
}

@Composable
internal fun settingsChatBehaviorSubtitle(
    autoSendDictatedChat: Boolean,
    typingIndicatorsActive: Boolean,
    chatAutoReplaceEnabled: Boolean,
    showChatBubbles: Boolean,
    chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    showChatTimestamps: Boolean = true,
    showChatTimestampSeconds: Boolean = false,
): String {
    val activeLabels = buildList {
        if (showChatTimestamps) {
            add(
                stringResource(
                    if (showChatTimestampSeconds) {
                        R.string.settings_chat_behavior_subtitle_timestamps_seconds
                    } else {
                        R.string.settings_chat_behavior_subtitle_timestamps
                    },
                ),
            )
        }
        if (chatFontSize != ChatFontSize.MEDIUM) {
            add(stringResource(R.string.settings_chat_behavior_subtitle_font_size, chatFontSizeLabel(chatFontSize)))
        }
        if (typingIndicatorsActive) add(stringResource(R.string.settings_chat_behavior_subtitle_typing))
        if (showChatBubbles) add(stringResource(R.string.settings_chat_behavior_subtitle_bubbles))
        if (chatAutoReplaceEnabled) add(stringResource(R.string.settings_chat_behavior_subtitle_auto_replace))
        if (autoSendDictatedChat) add(stringResource(R.string.settings_chat_behavior_subtitle_dictation))
    }
    return if (activeLabels.isEmpty()) {
        stringResource(R.string.settings_chat_behavior_subtitle_default)
    } else {
        activeLabels.joinToString(" · ")
    }
}

@Composable
internal fun SettingsChatBehaviorPanel(
    host: ViewerHost,
    autoSendDictatedChat: Boolean,
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
    buttonShape: Shape,
) {
    val playTypingAnimation by host.playTypingAnimation.collectAsStateWithLifecycle()
    val sendLocalTypingIndicators by host.sendLocalTypingIndicators.collectAsStateWithLifecycle()
    val sendImTypingIndicators by host.sendImTypingIndicators.collectAsStateWithLifecycle()
    val chatAutoReplaceEnabled by host.chatAutoReplaceEnabled.collectAsStateWithLifecycle()
    val showChatBubbles by host.showChatBubbles.collectAsStateWithLifecycle()
    val chatDisplayPrefs = rememberChatDisplayPrefs(host)
    ThemedToolPanel(
        title = stringResource(R.string.settings_chat_behavior_panel_title),
        subtitle = settingsChatBehaviorSubtitle(
            autoSendDictatedChat = autoSendDictatedChat,
            typingIndicatorsActive = playTypingAnimation || sendLocalTypingIndicators || sendImTypingIndicators,
            chatAutoReplaceEnabled = chatAutoReplaceEnabled,
            showChatBubbles = showChatBubbles,
            chatFontSize = chatDisplayPrefs.chatFontSize,
            showChatTimestamps = chatDisplayPrefs.showChatTimestamps,
            showChatTimestampSeconds = chatDisplayPrefs.showChatTimestampSeconds,
        ),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_CHAT_BEHAVIOR_PANEL_KEY),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.settings_auto_send_dictated_chat_title),
            summary =
            stringResource(
                if (autoSendDictatedChat) {
                    R.string.settings_auto_send_dictated_chat_summary_on
                } else {
                    R.string.settings_auto_send_dictated_chat_summary_off
                },
            ),
            checked = autoSendDictatedChat,
            onCheckedChange = { enabled -> host.setAutoSendDictatedChat(enabled) },
            modifier = Modifier.testTag("settings_auto_send_dictated_chat_toggle"),
        )
        SettingsChatTypingSection(host = host)
        SettingsChatCommandAndAutoReplaceSection(
            host = host,
            buttonShape = buttonShape,
        )
        SettingsChatDisplaySection(host = host)
        SettingsOverheadChatBubblesSection(host = host)
        SettingsAntiSpamSection(host = host)
    }
}

@Composable
internal fun SettingsAntiSpamSection(host: ViewerHost) {
    val antiSpamEnabled by host.antiSpamEnabled.collectAsStateWithLifecycle()
    val eventThreshold by host.antiSpamEventThreshold.collectAsStateWithLifecycle()
    val windowSeconds by host.antiSpamWindowSeconds.collectAsStateWithLifecycle()
    val newlineCap by host.antiSpamNewlineCap.collectAsStateWithLifecycle()
    val includeOwnObjects by host.antiSpamIncludeOwnObjects.collectAsStateWithLifecycle()

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(R.string.settings_anti_spam_section_title))
    ThemedSwitchRow(
        title = stringResource(R.string.settings_anti_spam_enabled_title),
        summary = stringResource(
            if (antiSpamEnabled) {
                R.string.settings_anti_spam_enabled_summary_on
            } else {
                R.string.settings_anti_spam_enabled_summary_off
            },
        ),
        checked = antiSpamEnabled,
        onCheckedChange = { enabled -> host.setAntiSpamEnabled(enabled) },
        modifier = Modifier.testTag("settings_anti_spam_enabled_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_anti_spam_own_objects_title),
        summary = stringResource(
            if (includeOwnObjects) {
                R.string.settings_anti_spam_own_objects_summary_on
            } else {
                R.string.settings_anti_spam_own_objects_summary_off
            },
        ),
        checked = includeOwnObjects,
        onCheckedChange = { include -> host.setAntiSpamIncludeOwnObjects(include) },
        enabled = antiSpamEnabled,
        modifier = Modifier.testTag("settings_anti_spam_own_objects_toggle"),
    )
    ThemedLabeledSlider(
        label = stringResource(R.string.settings_anti_spam_event_threshold_label),
        value = eventThreshold.toFloat(),
        onValueChange = { host.setAntiSpamEventThreshold(it.roundToInt()) },
        sliderModifier = Modifier.testTag("settings_anti_spam_event_threshold_slider"),
        valueRange = Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD.toFloat()..Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD.toFloat(),
        steps = Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD - Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD - 1,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v -> v.roundToInt().toString() },
        summary = stringResource(R.string.settings_anti_spam_event_threshold_summary),
        enabled = antiSpamEnabled,
    )
    ThemedLabeledSlider(
        label = stringResource(R.string.settings_anti_spam_window_seconds_label),
        value = windowSeconds.toFloat(),
        onValueChange = { host.setAntiSpamWindowSeconds(it.roundToInt()) },
        sliderModifier = Modifier.testTag("settings_anti_spam_window_seconds_slider"),
        valueRange = Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS.toFloat()..Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS.toFloat(),
        steps = Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS - Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS - 1,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v -> "${v.roundToInt()}s" },
        summary = stringResource(R.string.settings_anti_spam_window_seconds_summary),
        enabled = antiSpamEnabled,
    )
    ThemedLabeledSlider(
        label = stringResource(R.string.settings_anti_spam_newline_cap_label),
        value = newlineCap.toFloat(),
        onValueChange = { host.setAntiSpamNewlineCap(it.roundToInt()) },
        sliderModifier = Modifier.testTag("settings_anti_spam_newline_cap_slider"),
        valueRange = Prefs.MIN_ANTI_SPAM_NEWLINE_CAP.toFloat()..Prefs.MAX_ANTI_SPAM_NEWLINE_CAP.toFloat(),
        steps = (Prefs.MAX_ANTI_SPAM_NEWLINE_CAP - Prefs.MIN_ANTI_SPAM_NEWLINE_CAP) / 5 - 1,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v -> v.roundToInt().toString() },
        summary = stringResource(R.string.settings_anti_spam_newline_cap_summary),
        enabled = antiSpamEnabled,
    )
    ThemedButton(
        onClick = { val _ = host.unblockAllGriefGuardSpam() },
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("settings_anti_spam_unblock_all_button"),
    ) {
        Text(text = stringResource(R.string.settings_anti_spam_unblock_all_button))
    }
}

@Composable
internal fun SettingsChatTypingSection(host: ViewerHost) {
    val playTypingAnimation by host.playTypingAnimation.collectAsStateWithLifecycle()
    val sendLocalTypingIndicators by host.sendLocalTypingIndicators.collectAsStateWithLifecycle()
    val sendImTypingIndicators by host.sendImTypingIndicators.collectAsStateWithLifecycle()

    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_play_typing_animation_title),
        summary =
        stringResource(
            if (playTypingAnimation) {
                R.string.settings_chat_play_typing_animation_summary_on
            } else {
                R.string.settings_chat_play_typing_animation_summary_off
            },
        ),
        checked = playTypingAnimation,
        onCheckedChange = { enabled -> host.setPlayTypingAnimation(enabled) },
        modifier = Modifier.testTag("settings_play_typing_animation_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_send_local_typing_indicators_title),
        summary =
        stringResource(
            if (sendLocalTypingIndicators) {
                R.string.settings_chat_send_local_typing_indicators_summary_on
            } else {
                R.string.settings_chat_send_local_typing_indicators_summary_off
            },
        ),
        checked = sendLocalTypingIndicators,
        onCheckedChange = { enabled -> host.setSendLocalTypingIndicators(enabled) },
        modifier = Modifier.testTag("settings_send_local_typing_indicators_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_send_im_typing_indicators_title),
        summary =
        stringResource(
            if (sendImTypingIndicators) {
                R.string.settings_chat_send_im_typing_indicators_summary_on
            } else {
                R.string.settings_chat_send_im_typing_indicators_summary_off
            },
        ),
        checked = sendImTypingIndicators,
        onCheckedChange = { enabled -> host.setSendImTypingIndicators(enabled) },
        modifier = Modifier.testTag("settings_send_im_typing_indicators_toggle"),
    )
}

@Composable
internal fun SettingsLookAtPrivacySection(host: ViewerHost) {
    val hideLookAtFromOthers by host.hideLookAtFromOthers.collectAsStateWithLifecycle()
    val dontSendAnyLookAt by host.dontSendAnyLookAt.collectAsStateWithLifecycle()
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()

    ThemedSectionTitle(stringResource(R.string.settings_privacy_lookat_section_title))
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_others_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_others_summary),
        checked = hideLookAtFromOthers,
        onCheckedChange = host::setHideLookAtFromOthers,
        modifier = Modifier.testTag("settings_lookat_hide_others_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_summary),
        checked = dontSendAnyLookAt,
        onCheckedChange = host::setDontSendAnyLookAt,
        modifier = Modifier.testTag("settings_lookat_dont_send_any_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_summary),
        checked = showLookAtCrosshairs,
        onCheckedChange = host::setShowLookAtCrosshairs,
        modifier = Modifier.testTag("settings_lookat_show_crosshairs_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_names_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_names_summary),
        checked = showLookAtNames,
        onCheckedChange = host::setShowLookAtNames,
        modifier = Modifier.testTag("settings_lookat_show_names_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_own_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_own_summary),
        checked = hideOwnLookAtCrosshair,
        onCheckedChange = host::setHideOwnLookAtCrosshair,
        modifier = Modifier.testTag("settings_lookat_hide_own_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_lines_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_lines_summary),
        checked = showLookAtLines,
        onCheckedChange = host::setShowLookAtLines,
        modifier = Modifier.testTag("settings_lookat_show_lines_toggle"),
    )
}
