package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.setAntiSpamEnabled
import app.linkpoint.viewer.setAntiSpamEventThreshold
import app.linkpoint.viewer.setAntiSpamIncludeOwnObjects
import app.linkpoint.viewer.setAntiSpamNewlineCap
import app.linkpoint.viewer.setAntiSpamWindowSeconds
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.PresenceMarkerKind
import app.linkpoint.viewer.ui.components.PresenceStatusMarker
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.unblockAllGriefGuardSpam
import kotlin.math.roundToInt

/**
 * Advanced-panel subtitle (RLVa state). Kept outside [SettingsScreen] so
 * its composable-size ceiling holds, like [settingsPanelSearchText].
 */
@Composable
fun settingsAdvancedSubtitle(rlvaEnabled: Boolean, restrictionCount: Int): String = if (rlvaEnabled) {
    viewerPluralStringResource(
        "settings_advanced_subtitle_rlva_active",
        "RLVa active (%1\$d restriction)",
        "RLVa active (%1\$d restrictions)",
        restrictionCount,
        restrictionCount,
    )
} else {
    viewerStringResource("settings_advanced_subtitle_rlva_disabled", "RLVa disabled")
}

/** Diagnostics-panel subtitle (auto-capture state + report count). */
@Composable
fun settingsDiagnosticsSubtitle(autoCapture: Boolean, reportCount: Int): String = pluralStringResource(
    if (autoCapture) {
        ViewerResourceBridge.pluralResByName("settings_diagnostics_subtitle_auto_capture_on", "%1\$d report recorded · auto-capture on", "%1\$d reports recorded · auto-capture on")
    } else {
        ViewerResourceBridge.pluralResByName("settings_diagnostics_subtitle_auto_capture_off", "%1\$d report recorded · auto-capture off", "%1\$d reports recorded · auto-capture off")
    },
    reportCount,
    reportCount,
)

@Composable
fun colorVisionModeLabel(mode: ColorVisionMode): String = when (mode) {
    ColorVisionMode.OFF -> viewerStringResource("settings_color_vision_mode_off", "Off")
    ColorVisionMode.PROTANOPIA -> viewerStringResource("settings_color_vision_mode_protanopia", "Protanopia")
    ColorVisionMode.DEUTERANOPIA -> viewerStringResource("settings_color_vision_mode_deuteranopia", "Deuteranopia")
    ColorVisionMode.TRITANOPIA -> viewerStringResource("settings_color_vision_mode_tritanopia", "Tritanopia")
}

@Composable
fun settingsDisplayAccessibilitySubtitle(
    compactDensityEnabled: Boolean,
    largeTypeEnabled: Boolean,
    desktopFloatersEnabled: Boolean,
    reduceMotionEnabled: Boolean,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    dyslexiaReadingModeEnabled: Boolean = false,
): String {
    val activeLabels = buildList {
        if (colorVisionMode != ColorVisionMode.OFF) add(colorVisionModeLabel(colorVisionMode))
        if (dyslexiaReadingModeEnabled) add(viewerStringResource("settings_dyslexia_reading_mode_title", "Dyslexia Reading Mode"))
        if (compactDensityEnabled) add(viewerStringResource("settings_compact_density_title", "Compact density mode"))
        if (largeTypeEnabled) add(viewerStringResource("settings_large_type_title", "Large type"))
        if (desktopFloatersEnabled) add(viewerStringResource("settings_desktop_floaters_title", "Desktop floaters"))
        if (reduceMotionEnabled) add(viewerStringResource("settings_reduce_motion", "Reduce motion"))
    }
    return if (activeLabels.isEmpty()) {
        viewerStringResource("settings_display_accessibility_subtitle_default", "Standard density · Default text")
    } else {
        activeLabels.joinToString(" · ")
    }
}

@Composable
fun DisplayAccessibilityColorVisionSection(
    colorVisionMode: ColorVisionMode,
    onSelectMode: (ColorVisionMode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(viewerStringResource("settings_color_vision_section_title", "Color-Vision Mode"))
    Text(
        text = viewerStringResource("settings_color_vision_section_summary", "Remaps status alerts, minimap radar pips, and 3D build gizmos to colorblind-safe palettes with shape and dash cues."),
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
    )
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_color_vision_mode_group"),
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        for (mode in ColorVisionMode.entries) {
            ThemedChip(
                selected = colorVisionMode == mode,
                onClick = { onSelectMode(mode) },
                label = { Text(colorVisionModeLabel(mode)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_color_vision_mode_${mode.storageKey}"),
            )
        }
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_color_vision_preview"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerStringResource("settings_color_vision_preview_label", "Live preview"),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ColorVisionPreviewStatusChip(
                    kind = PresenceMarkerKind.ONLINE,
                    markerColor = extra.ok,
                    label = viewerStringResource("settings_color_vision_preview_online", "Online (Alex)"),
                    contentDescription = viewerStringResource("settings_color_vision_preview_online_cd", "Alex, online"),
                    testTag = "settings_color_vision_preview_online",
                )
                ColorVisionPreviewStatusChip(
                    kind = PresenceMarkerKind.BLOCKED,
                    markerColor = contentCs.error,
                    label = viewerStringResource("settings_color_vision_preview_blocked", "Blocked (Spam)"),
                    contentDescription = viewerStringResource("settings_color_vision_preview_blocked_cd", "Spam, blocked"),
                    testTag = "settings_color_vision_preview_blocked",
                )
                ColorVisionPreviewStatusChip(
                    kind = PresenceMarkerKind.OFFLINE,
                    markerColor = contentCs.outline,
                    label = viewerStringResource("settings_color_vision_preview_offline", "Offline (Sam)"),
                    contentDescription = viewerStringResource("settings_color_vision_preview_offline_cd", "Sam, offline"),
                    testTag = "settings_color_vision_preview_offline",
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Row(
                    modifier = Modifier
                        .themedBorder(
                            color = extra.ok,
                            width = look.emphasisBorderWidth(look.controlBorderWidth.coerceAtLeast(1.5.dp)),
                            shape = look.badgeShape,
                            allowOnTonal = true,
                        )
                        .padding(
                            horizontal = density.listSpacing,
                            vertical = density.compactSpacing,
                        )
                        .testTag("settings_color_vision_preview_clearance_ok"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Canvas(modifier = Modifier.size(10.dp)) {
                        drawCircle(color = extra.ok)
                    }
                    Text(
                        text = viewerStringResource("settings_color_vision_preview_clearance_ok", "Clearance OK"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = extra.ok,
                    )
                }
                val blockedBorderColor = contentCs.error
                val blockedBadgeShape = look.badgeShape
                Row(
                    modifier = Modifier
                        .drawBehind {
                            val strokePx = 1.5.dp.toPx()
                            val dashPx = 6.dp.toPx()
                            val gapPx = 4.dp.toPx()
                            val outline = blockedBadgeShape.createOutline(size, layoutDirection, this)
                            drawOutline(
                                outline = outline,
                                color = blockedBorderColor,
                                style = Stroke(
                                    width = strokePx,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), 0f),
                                ),
                            )
                        }
                        .padding(
                            horizontal = density.listSpacing,
                            vertical = density.compactSpacing,
                        )
                        .testTag("settings_color_vision_preview_blocked_area"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Canvas(modifier = Modifier.size(10.dp)) {
                        drawCircle(
                            color = blockedBorderColor,
                            style = Stroke(
                                width = 1.6.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()), 0f),
                            ),
                        )
                    }
                    Text(
                        text = viewerStringResource("settings_color_vision_preview_blocked_area", "Blocked Area"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = blockedBorderColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorVisionPreviewStatusChip(
    kind: PresenceMarkerKind,
    markerColor: Color,
    label: String,
    contentDescription: String,
    testTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.chipShape,
        containerColor = cs.surfaceContainerHigh,
        contentColor = cs.onSurface,
        modifier = Modifier.testTag(testTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.padding(
                horizontal = density.listSpacing,
                vertical = density.compactSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            PresenceStatusMarker(
                kind = kind,
                color = markerColor,
                contentDescription = contentDescription,
                size = 10.dp,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurface,
            )
        }
    }
}

@Composable
fun DisplayAccessibilityDyslexiaSection(
    dyslexiaReadingModeEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSwitchRow(
        title = viewerStringResource("settings_dyslexia_reading_mode_title", "Dyslexia Reading Mode"),
        summary = stringResource(
            if (dyslexiaReadingModeEnabled) {
                ViewerResourceBridge.stringResByName("settings_dyslexia_reading_mode_summary_on", "Atkinson Hyperlegible font with wider letter spacing and 1.55× line height across chat, notecards, and group notices.")
            } else {
                ViewerResourceBridge.stringResByName("settings_dyslexia_reading_mode_summary_off", "Use Atkinson Hyperlegible font with wider letter spacing and 1.55× line height on reading surfaces.")
            },
        ),
        checked = dyslexiaReadingModeEnabled,
        onCheckedChange = onToggle,
        modifier = Modifier.testTag("settings_dyslexia_reading_mode_toggle"),
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_dyslexia_reading_mode_preview"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Text(
                text = viewerStringResource("settings_dyslexia_reading_mode_preview_label", "Reading preview"),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
            val previewStyle = if (dyslexiaReadingModeEnabled) {
                LayoutPacks.applyDyslexiaReadingStyle(MaterialTheme.typography.bodyMedium)
            } else {
                MaterialTheme.typography.bodyMedium
            }
            Text(
                text = viewerStringResource("settings_dyslexia_reading_mode_preview_sample", "Welcome to Bellisseria Harbor. Please keep build clearance above 2.5 m near the pier."),
                style = previewStyle,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("settings_dyslexia_reading_mode_preview_sample"),
            )
        }
    }
}

@Composable
fun settingsChatBehaviorSubtitle(
    autoSendDictatedChat: Boolean,
    typingIndicatorsActive: Boolean,
    chatAutoReplaceEnabled: Boolean,
    showChatBubbles: Boolean,
    chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    showChatTimestamps: Boolean = true,
    showChatTimestampSeconds: Boolean = false,
    showImsInLocalChat: Boolean = false,
    showGroupChatInLocalChat: Boolean = false,
): String {
    val activeLabels = buildList {
        if (showImsInLocalChat && showGroupChatInLocalChat) {
            add(viewerStringResource("settings_chat_behavior_subtitle_mirror_im_and_group", "IM & group mirroring"))
        } else if (showImsInLocalChat) {
            add(viewerStringResource("settings_chat_behavior_subtitle_mirror_im", "IM mirroring"))
        } else if (showGroupChatInLocalChat) {
            add(viewerStringResource("settings_chat_behavior_subtitle_mirror_group", "Group mirroring"))
        }
        if (showChatTimestamps) {
            add(
                stringResource(
                    if (showChatTimestampSeconds) {
                        ViewerResourceBridge.stringResByName("settings_chat_behavior_subtitle_timestamps_seconds", "Timestamps (seconds)")
                    } else {
                        ViewerResourceBridge.stringResByName("settings_chat_behavior_subtitle_timestamps", "Timestamps")
                    },
                ),
            )
        }
        if (chatFontSize != ChatFontSize.MEDIUM) {
            add(viewerStringResource("settings_chat_behavior_subtitle_font_size", "%1\$s text", chatFontSizeLabel(chatFontSize)))
        }
        if (typingIndicatorsActive) add(viewerStringResource("settings_chat_behavior_subtitle_typing", "Typing indicators"))
        if (showChatBubbles) add(viewerStringResource("settings_chat_behavior_subtitle_bubbles", "Overhead bubbles"))
        if (chatAutoReplaceEnabled) add(viewerStringResource("settings_chat_behavior_subtitle_auto_replace", "Auto-replace"))
        if (autoSendDictatedChat) add(viewerStringResource("settings_chat_behavior_subtitle_dictation", "Auto-send dictation"))
    }
    return if (activeLabels.isEmpty()) {
        viewerStringResource("settings_chat_behavior_subtitle_default", "Typing & bubbles off")
    } else {
        activeLabels.joinToString(" · ")
    }
}

@Composable
fun SettingsChatBehaviorPanel(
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
        title = viewerStringResource("settings_chat_behavior_panel_title", "Chat Behavior & Input"),
        subtitle = settingsChatBehaviorSubtitle(
            autoSendDictatedChat = autoSendDictatedChat,
            typingIndicatorsActive = playTypingAnimation || sendLocalTypingIndicators || sendImTypingIndicators,
            chatAutoReplaceEnabled = chatAutoReplaceEnabled,
            showChatBubbles = showChatBubbles,
            chatFontSize = chatDisplayPrefs.chatFontSize,
            showChatTimestamps = chatDisplayPrefs.showChatTimestamps,
            showChatTimestampSeconds = chatDisplayPrefs.showChatTimestampSeconds,
            showImsInLocalChat = chatDisplayPrefs.showImsInLocalChat,
            showGroupChatInLocalChat = chatDisplayPrefs.showGroupChatInLocalChat,
        ),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_CHAT_BEHAVIOR_PANEL_KEY),
    ) {
        ThemedSwitchRow(
            title = viewerStringResource("settings_auto_send_dictated_chat_title", "Auto-send dictated messages"),
            summary =
            stringResource(
                if (autoSendDictatedChat) {
                    ViewerResourceBridge.stringResByName("settings_auto_send_dictated_chat_summary_on", "Enabled — voice dictation in the 3D chat bar sends immediately when recognition finishes")
                } else {
                    ViewerResourceBridge.stringResByName("settings_auto_send_dictated_chat_summary_off", "Off — dictated text stays in the chat bar so you can review before sending")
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
fun SettingsAntiSpamSection(host: ViewerHost) {
    val antiSpamEnabled by host.antiSpamEnabled.collectAsStateWithLifecycle()
    val eventThreshold by host.antiSpamEventThreshold.collectAsStateWithLifecycle()
    val windowSeconds by host.antiSpamWindowSeconds.collectAsStateWithLifecycle()
    val newlineCap by host.antiSpamNewlineCap.collectAsStateWithLifecycle()
    val includeOwnObjects by host.antiSpamIncludeOwnObjects.collectAsStateWithLifecycle()

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(viewerStringResource("settings_anti_spam_section_title", "Anti-Spam Protection"))
    ThemedSwitchRow(
        title = viewerStringResource("settings_anti_spam_enabled_title", "Enable anti-spam protection"),
        summary = stringResource(
            if (antiSpamEnabled) {
                ViewerResourceBridge.stringResByName("settings_anti_spam_enabled_summary_on", "Auto-quarantine chat, IM, script dialog, offer, and teleport lure floods")
            } else {
                ViewerResourceBridge.stringResByName("settings_anti_spam_enabled_summary_off", "Communication flood and newline-bomb protection is paused")
            },
        ),
        checked = antiSpamEnabled,
        onCheckedChange = { enabled -> host.setAntiSpamEnabled(enabled) },
        modifier = Modifier.testTag("settings_anti_spam_enabled_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_anti_spam_own_objects_title", "Check own objects"),
        summary = stringResource(
            if (includeOwnObjects) {
                ViewerResourceBridge.stringResByName("settings_anti_spam_own_objects_summary_on", "Apply anti-spam rate limits to non-HUD objects you own")
            } else {
                ViewerResourceBridge.stringResByName("settings_anti_spam_own_objects_summary_off", "Objects you own are exempt from anti-spam rate limits")
            },
        ),
        checked = includeOwnObjects,
        onCheckedChange = { include -> host.setAntiSpamIncludeOwnObjects(include) },
        enabled = antiSpamEnabled,
        modifier = Modifier.testTag("settings_anti_spam_own_objects_toggle"),
    )
    ThemedLabeledSlider(
        label = viewerStringResource("settings_anti_spam_event_threshold_label", "Burst limit (events)"),
        value = eventThreshold.toFloat(),
        onValueChange = { host.setAntiSpamEventThreshold(it.roundToInt()) },
        sliderModifier = Modifier.testTag("settings_anti_spam_event_threshold_slider"),
        valueRange = Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD.toFloat()..Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD.toFloat(),
        steps = Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD - Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD - 1,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v -> v.roundToInt().toString() },
        summary = viewerStringResource("settings_anti_spam_event_threshold_summary", "Quarantine a source after this many messages, dialogs, or offers in one window"),
        enabled = antiSpamEnabled,
    )
    ThemedLabeledSlider(
        label = viewerStringResource("settings_anti_spam_window_seconds_label", "Detection window (seconds)"),
        value = windowSeconds.toFloat(),
        onValueChange = { host.setAntiSpamWindowSeconds(it.roundToInt()) },
        sliderModifier = Modifier.testTag("settings_anti_spam_window_seconds_slider"),
        valueRange = Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS.toFloat()..Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS.toFloat(),
        steps = Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS - Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS - 1,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v -> "${v.roundToInt()}s" },
        summary = viewerStringResource("settings_anti_spam_window_seconds_summary", "Rolling time window used to count rapid communication bursts"),
        enabled = antiSpamEnabled,
    )
    ThemedLabeledSlider(
        label = viewerStringResource("settings_anti_spam_newline_cap_label", "Max newlines per message"),
        value = newlineCap.toFloat(),
        onValueChange = { host.setAntiSpamNewlineCap(it.roundToInt()) },
        sliderModifier = Modifier.testTag("settings_anti_spam_newline_cap_slider"),
        valueRange = Prefs.MIN_ANTI_SPAM_NEWLINE_CAP.toFloat()..Prefs.MAX_ANTI_SPAM_NEWLINE_CAP.toFloat(),
        steps = (Prefs.MAX_ANTI_SPAM_NEWLINE_CAP - Prefs.MIN_ANTI_SPAM_NEWLINE_CAP) / 5 - 1,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v -> v.roundToInt().toString() },
        summary = viewerStringResource("settings_anti_spam_newline_cap_summary", "Block chat or IM messages exceeding this many line breaks"),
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
        Text(text = viewerStringResource("settings_anti_spam_unblock_all_button", "Unblock All Spam"))
    }
}

@Composable
fun SettingsChatTypingSection(host: ViewerHost) {
    val playTypingAnimation by host.playTypingAnimation.collectAsStateWithLifecycle()
    val sendLocalTypingIndicators by host.sendLocalTypingIndicators.collectAsStateWithLifecycle()
    val sendImTypingIndicators by host.sendImTypingIndicators.collectAsStateWithLifecycle()

    ThemedSwitchRow(
        title = viewerStringResource("settings_chat_play_typing_animation_title", "Play typing animation"),
        summary =
        stringResource(
            if (playTypingAnimation) {
                ViewerResourceBridge.stringResByName("settings_chat_play_typing_animation_summary_on", "Enabled — play avatar typing animation while typing in local chat")
            } else {
                ViewerResourceBridge.stringResByName("settings_chat_play_typing_animation_summary_off", "Off — avatar keeps its current pose while typing in local chat")
            },
        ),
        checked = playTypingAnimation,
        onCheckedChange = { enabled -> host.setPlayTypingAnimation(enabled) },
        modifier = Modifier.testTag("settings_play_typing_animation_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_chat_send_local_typing_indicators_title", "Send local chat typing status"),
        summary =
        stringResource(
            if (sendLocalTypingIndicators) {
                ViewerResourceBridge.stringResByName("settings_chat_send_local_typing_indicators_summary_on", "Enabled — broadcast typing status to nearby residents in local chat")
            } else {
                ViewerResourceBridge.stringResByName("settings_chat_send_local_typing_indicators_summary_off", "Off — do not broadcast typing status to nearby residents in local chat")
            },
        ),
        checked = sendLocalTypingIndicators,
        onCheckedChange = { enabled -> host.setSendLocalTypingIndicators(enabled) },
        modifier = Modifier.testTag("settings_send_local_typing_indicators_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_chat_send_im_typing_indicators_title", "Send IM typing notifications"),
        summary =
        stringResource(
            if (sendImTypingIndicators) {
                ViewerResourceBridge.stringResByName("settings_chat_send_im_typing_indicators_summary_on", "Enabled — notify the other resident when you are typing in 1-to-1 instant messages")
            } else {
                ViewerResourceBridge.stringResByName("settings_chat_send_im_typing_indicators_summary_off", "Off — hide your typing indicator during 1-to-1 instant messages")
            },
        ),
        checked = sendImTypingIndicators,
        onCheckedChange = { enabled -> host.setSendImTypingIndicators(enabled) },
        modifier = Modifier.testTag("settings_send_im_typing_indicators_toggle"),
    )
}

@Composable
fun SettingsLookAtPrivacySection(host: ViewerHost) {
    val hideLookAtFromOthers by host.hideLookAtFromOthers.collectAsStateWithLifecycle()
    val dontSendAnyLookAt by host.dontSendAnyLookAt.collectAsStateWithLifecycle()
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()
    val showSelectionBeam by host.showSelectionBeam.collectAsStateWithLifecycle()
    val privatePointAtTarget by host.privatePointAtTarget.collectAsStateWithLifecycle()

    ThemedSectionTitle(viewerStringResource("settings_privacy_lookat_section_title", "LookAt privacy & crosshairs"))
    ThemedSwitchRow(
        title = viewerStringResource("world_quick_prefs_pointat_show_beam_title", "Show selection beam"),
        summary = viewerStringResource("world_quick_prefs_pointat_show_beam_summary", "Display selection beams when editing objects"),
        checked = showSelectionBeam,
        onCheckedChange = host::setShowSelectionBeam,
        modifier = Modifier.testTag("settings_pointat_show_beam_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("world_quick_prefs_pointat_private_title", "Don't send selection target hints"),
        summary = viewerStringResource("world_quick_prefs_pointat_private_summary", "Hide your selection beam from nearby residents"),
        checked = privatePointAtTarget,
        onCheckedChange = host::setPrivatePointAtTarget,
        modifier = Modifier.testTag("settings_pointat_private_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("world_quick_prefs_lookat_hide_others_title", "Hide LookAt from others"),
        summary = viewerStringResource("world_quick_prefs_lookat_hide_others_summary", "Broadcast neutral forward camera focus"),
        checked = hideLookAtFromOthers,
        onCheckedChange = host::setHideLookAtFromOthers,
        modifier = Modifier.testTag("settings_lookat_hide_others_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("world_quick_prefs_lookat_dont_send_any_title", "Don't send any LookAt targets"),
        summary = viewerStringResource("world_quick_prefs_lookat_dont_send_any_summary", "Suppress all outgoing LookAt packets"),
        checked = dontSendAnyLookAt,
        onCheckedChange = host::setDontSendAnyLookAt,
        modifier = Modifier.testTag("settings_lookat_dont_send_any_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("world_quick_prefs_lookat_show_crosshairs_title", "Show LookAt crosshairs"),
        summary = viewerStringResource("world_quick_prefs_lookat_show_crosshairs_summary", "Project nearby avatar focus markers"),
        checked = showLookAtCrosshairs,
        onCheckedChange = host::setShowLookAtCrosshairs,
        modifier = Modifier.testTag("settings_lookat_show_crosshairs_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("world_quick_prefs_lookat_show_names_title", "Show avatar names"),
        summary = viewerStringResource("world_quick_prefs_lookat_show_names_summary", "Display resident names on crosshairs"),
        checked = showLookAtNames,
        onCheckedChange = host::setShowLookAtNames,
        modifier = Modifier.testTag("settings_lookat_show_names_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("world_quick_prefs_lookat_hide_own_title", "Hide own crosshair"),
        summary = viewerStringResource("world_quick_prefs_lookat_hide_own_summary", "Exclude your own camera reticle"),
        checked = hideOwnLookAtCrosshair,
        onCheckedChange = host::setHideOwnLookAtCrosshair,
        modifier = Modifier.testTag("settings_lookat_hide_own_toggle"),
    )
    ThemedSwitchRow(
        title = viewerStringResource("world_quick_prefs_lookat_show_lines_title", "Show target lines"),
        summary = viewerStringResource("world_quick_prefs_lookat_show_lines_summary", "Draw dashed sightlines from nearby avatars"),
        checked = showLookAtLines,
        onCheckedChange = host::setShowLookAtLines,
        modifier = Modifier.testTag("settings_lookat_show_lines_toggle"),
    )
}
