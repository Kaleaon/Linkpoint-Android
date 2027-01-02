package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffect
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
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.PresenceMarkerKind
import app.linkpoint.viewer.ui.components.PresenceStatusMarker
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedDashedBorder
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.unblockAllGriefGuardSpam
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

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
    ColorVisionMode.OFF -> stringResource(FeatureSettingsR.string.settings_color_vision_mode_off)
    ColorVisionMode.PROTANOPIA -> stringResource(FeatureSettingsR.string.settings_color_vision_mode_protanopia)
    ColorVisionMode.DEUTERANOPIA -> viewerStringResource("settings_color_vision_mode_deuteranopia", "Deuteranopia")
    ColorVisionMode.TRITANOPIA -> stringResource(FeatureSettingsR.string.settings_color_vision_mode_tritanopia)
}

@Composable
fun settingsDisplayAccessibilitySubtitle(
    compactDensityEnabled: Boolean,
    largeTypeEnabled: Boolean,
    desktopFloatersEnabled: Boolean,
    reduceMotionEnabled: Boolean,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    dyslexiaReadingModeEnabled: Boolean = false,
    telemetryPaused: Boolean = false,
): String {
    val activeLabels = buildList {
        if (colorVisionMode != ColorVisionMode.OFF) add(colorVisionModeLabel(colorVisionMode))
        if (dyslexiaReadingModeEnabled) add(stringResource(FeatureSettingsR.string.settings_dyslexia_reading_mode_title))
        if (compactDensityEnabled) add(stringResource(FeatureSettingsR.string.settings_compact_density_title))
        if (largeTypeEnabled) add(stringResource(FeatureSettingsR.string.settings_large_type_title))
        if (desktopFloatersEnabled) add(stringResource(FeatureSettingsR.string.settings_desktop_floaters_title))
        if (reduceMotionEnabled) add(viewerStringResource("settings_reduce_motion", "Reduce motion"))
        if (telemetryPaused) add(stringResource(FeatureSettingsR.string.settings_pause_live_telemetry_title))
    }
    return if (activeLabels.isEmpty()) {
        stringResource(FeatureSettingsR.string.settings_display_accessibility_subtitle_default)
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
    val disclosure = rememberSettingsSubSectionDisclosureState()
    val colorVisionActiveCount = if (colorVisionMode != ColorVisionMode.OFF) 1 else 0

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedAccordionSection(
        title = stringResource(FeatureSettingsR.string.settings_color_vision_section_title),
        summary = colorVisionModeLabel(colorVisionMode),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.CHAT_PRIVACY_COLOR_VISION),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.CHAT_PRIVACY_COLOR_VISION) },
        activeCount = colorVisionActiveCount,
        hasActiveOverride = colorVisionActiveCount > 0,
        modifier = Modifier.testTag("settings_color_vision_accordion"),
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.settings_color_vision_section_summary),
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

        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_color_vision_preview"),
        ) { contentPadding ->
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_color_vision_preview_label),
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
                        contentDescription = stringResource(FeatureSettingsR.string.settings_color_vision_preview_online_cd),
                        testTag = "settings_color_vision_preview_online",
                    )
                    ColorVisionPreviewStatusChip(
                        kind = PresenceMarkerKind.BLOCKED,
                        markerColor = contentCs.error,
                        label = viewerStringResource("settings_color_vision_preview_blocked", "Blocked (Spam)"),
                        contentDescription = stringResource(FeatureSettingsR.string.settings_color_vision_preview_blocked_cd),
                        testTag = "settings_color_vision_preview_blocked",
                    )
                    ColorVisionPreviewStatusChip(
                        kind = PresenceMarkerKind.OFFLINE,
                        markerColor = contentCs.outline,
                        label = viewerStringResource("settings_color_vision_preview_offline", "Offline (Sam)"),
                        contentDescription = stringResource(FeatureSettingsR.string.settings_color_vision_preview_offline_cd),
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
                    val blockedBadgeBorderWidth = look.emphasisBorderWidth(look.controlBorderWidth.coerceAtLeast(1.5.dp))
                    val blockedCircleStrokeWidth = resolveThemedCanvasStrokeWidth(
                        look = look,
                        baseWidth = 1.6.dp,
                    )
                    val localDensity = LocalDensity.current
                    val blockedCircleStroke = remember(localDensity, blockedCircleStrokeWidth) {
                        with(localDensity) {
                            Stroke(
                                width = blockedCircleStrokeWidth.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()), 0f),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .themedDashedBorder(
                                color = blockedBorderColor,
                                width = blockedBadgeBorderWidth,
                                shape = blockedBadgeShape,
                                dashLength = 6.dp,
                                gapLength = 4.dp,
                                preserveDashAsNonColorCue = true,
                            )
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
                                style = blockedCircleStroke,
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
        title = stringResource(FeatureSettingsR.string.settings_dyslexia_reading_mode_title),
        summary = stringResource(
            if (dyslexiaReadingModeEnabled) {
                FeatureSettingsR.string.settings_dyslexia_reading_mode_summary_on
            } else {
                FeatureSettingsR.string.settings_dyslexia_reading_mode_summary_off
            },
        ),
        checked = dyslexiaReadingModeEnabled,
        onCheckedChange = onToggle,
        modifier = Modifier.testTag("settings_dyslexia_reading_mode_toggle"),
    )
    ThemedCard(
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_dyslexia_reading_mode_preview"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_dyslexia_reading_mode_preview_label),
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
            add(stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_mirror_im_and_group))
        } else if (showImsInLocalChat) {
            add(stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_mirror_im))
        } else if (showGroupChatInLocalChat) {
            add(stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_mirror_group))
        }
        if (showChatTimestamps) {
            add(
                stringResource(
                    if (showChatTimestampSeconds) {
                        FeatureSettingsR.string.settings_chat_behavior_subtitle_timestamps_seconds
                    } else {
                        FeatureSettingsR.string.settings_chat_behavior_subtitle_timestamps
                    },
                ),
            )
        }
        if (chatFontSize != ChatFontSize.MEDIUM) {
            add(stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_font_size, chatFontSizeLabel(chatFontSize)))
        }
        if (typingIndicatorsActive) add(stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_typing))
        if (showChatBubbles) add(stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_bubbles))
        if (chatAutoReplaceEnabled) add(stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_auto_replace))
        if (autoSendDictatedChat) add(stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_dictation))
    }
    return if (activeLabels.isEmpty()) {
        stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_default)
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
    onOpenSoundUiSounds: () -> Unit = {},
) {
    val playTypingAnimation by host.playTypingAnimation.collectAsStateWithLifecycle()
    val sendLocalTypingIndicators by host.sendLocalTypingIndicators.collectAsStateWithLifecycle()
    val sendImTypingIndicators by host.sendImTypingIndicators.collectAsStateWithLifecycle()
    val chatAutoReplaceEnabled by host.chatAutoReplaceEnabled.collectAsStateWithLifecycle()
    val showChatBubbles by host.showChatBubbles.collectAsStateWithLifecycle()
    val chatDisplayPrefs = rememberChatDisplayPrefs(host)
    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_chat_behavior_panel_title),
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
            title = stringResource(FeatureSettingsR.string.settings_auto_send_dictated_chat_title),
            summary =
            stringResource(
                if (autoSendDictatedChat) {
                    FeatureSettingsR.string.settings_auto_send_dictated_chat_summary_on
                } else {
                    FeatureSettingsR.string.settings_auto_send_dictated_chat_summary_off
                },
            ),
            checked = autoSendDictatedChat,
            onCheckedChange = { enabled -> host.setAutoSendDictatedChat(enabled) },
            modifier = Modifier.testTag("settings_auto_send_dictated_chat_toggle"),
        )
        SettingsChatTypingSection(
            host = host,
            onOpenSoundUiSounds = onOpenSoundUiSounds,
        )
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
    val disclosure = rememberSettingsSubSectionDisclosureState()
    val antiSpamActiveCount = (if (antiSpamEnabled) 1 else 0) +
        (if (includeOwnObjects) 1 else 0) +
        (if (eventThreshold != Prefs.DEFAULT_ANTI_SPAM_EVENT_THRESHOLD) 1 else 0) +
        (if (windowSeconds != Prefs.DEFAULT_ANTI_SPAM_WINDOW_SECONDS) 1 else 0) +
        (if (newlineCap != Prefs.DEFAULT_ANTI_SPAM_NEWLINE_CAP) 1 else 0)

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedAccordionSection(
        title = stringResource(FeatureSettingsR.string.settings_anti_spam_section_title),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.CHAT_PRIVACY_ANTI_SPAM),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.CHAT_PRIVACY_ANTI_SPAM) },
        activeCount = antiSpamActiveCount,
        hasActiveOverride = antiSpamActiveCount > 0,
        modifier = Modifier.testTag("settings_anti_spam_accordion"),
    ) {
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_anti_spam_enabled_title),
            summary = stringResource(
                if (antiSpamEnabled) {
                    FeatureSettingsR.string.settings_anti_spam_enabled_summary_on
                } else {
                    FeatureSettingsR.string.settings_anti_spam_enabled_summary_off
                },
            ),
            checked = antiSpamEnabled,
            onCheckedChange = { enabled -> host.setAntiSpamEnabled(enabled) },
            modifier = Modifier.testTag("settings_anti_spam_enabled_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_anti_spam_own_objects_title),
            summary = stringResource(
                if (includeOwnObjects) {
                    FeatureSettingsR.string.settings_anti_spam_own_objects_summary_on
                } else {
                    FeatureSettingsR.string.settings_anti_spam_own_objects_summary_off
                },
            ),
            checked = includeOwnObjects,
            onCheckedChange = { include -> host.setAntiSpamIncludeOwnObjects(include) },
            enabled = antiSpamEnabled,
            modifier = Modifier.testTag("settings_anti_spam_own_objects_toggle"),
        )
        ThemedLabeledSlider(
            label = stringResource(FeatureSettingsR.string.settings_anti_spam_event_threshold_label),
            value = eventThreshold.toFloat(),
            onValueChange = { host.setAntiSpamEventThreshold(it.roundToInt()) },
            sliderModifier = Modifier.testTag("settings_anti_spam_event_threshold_slider"),
            valueRange = Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD.toFloat()..Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD.toFloat(),
            steps = Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD - Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD - 1,
            unit = SliderValueUnit.INTEGER,
            valueFormatter = { v -> v.roundToInt().toString() },
            summary = stringResource(FeatureSettingsR.string.settings_anti_spam_event_threshold_summary),
            enabled = antiSpamEnabled,
        )
        ThemedLabeledSlider(
            label = stringResource(FeatureSettingsR.string.settings_anti_spam_window_seconds_label),
            value = windowSeconds.toFloat(),
            onValueChange = { host.setAntiSpamWindowSeconds(it.roundToInt()) },
            sliderModifier = Modifier.testTag("settings_anti_spam_window_seconds_slider"),
            valueRange = Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS.toFloat()..Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS.toFloat(),
            steps = Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS - Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS - 1,
            unit = SliderValueUnit.INTEGER,
            valueFormatter = { v -> "${v.roundToInt()}s" },
            summary = stringResource(FeatureSettingsR.string.settings_anti_spam_window_seconds_summary),
            enabled = antiSpamEnabled,
        )
        ThemedLabeledSlider(
            label = stringResource(FeatureSettingsR.string.settings_anti_spam_newline_cap_label),
            value = newlineCap.toFloat(),
            onValueChange = { host.setAntiSpamNewlineCap(it.roundToInt()) },
            sliderModifier = Modifier.testTag("settings_anti_spam_newline_cap_slider"),
            valueRange = Prefs.MIN_ANTI_SPAM_NEWLINE_CAP.toFloat()..Prefs.MAX_ANTI_SPAM_NEWLINE_CAP.toFloat(),
            steps = (Prefs.MAX_ANTI_SPAM_NEWLINE_CAP - Prefs.MIN_ANTI_SPAM_NEWLINE_CAP) / 5 - 1,
            unit = SliderValueUnit.INTEGER,
            valueFormatter = { v -> v.roundToInt().toString() },
            summary = stringResource(FeatureSettingsR.string.settings_anti_spam_newline_cap_summary),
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
}

@Composable
fun SettingsChatTypingSection(
    host: ViewerHost,
    onOpenSoundUiSounds: () -> Unit = {},
) {
    val playTypingAnimation by host.playTypingAnimation.collectAsStateWithLifecycle()
    val sendLocalTypingIndicators by host.sendLocalTypingIndicators.collectAsStateWithLifecycle()
    val sendImTypingIndicators by host.sendImTypingIndicators.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val chatTypingSoundOn = audioSettings.chatTypingSoundOn
    val hasCustomTypingSound = audioSettings.customSoundUuidFor(UiSoundEffect.CHAT_TYPING) != null
    val density = LocalLinkpointDensity.current

    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_play_typing_animation_title),
        summary =
        stringResource(
            if (playTypingAnimation) {
                FeatureSettingsR.string.settings_chat_play_typing_animation_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_play_typing_animation_summary_off
            },
        ),
        checked = playTypingAnimation,
        onCheckedChange = { enabled -> host.setPlayTypingAnimation(enabled) },
        modifier = Modifier.testTag("settings_play_typing_animation_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_send_local_typing_indicators_title),
        summary =
        stringResource(
            if (sendLocalTypingIndicators) {
                FeatureSettingsR.string.settings_chat_send_local_typing_indicators_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_send_local_typing_indicators_summary_off
            },
        ),
        checked = sendLocalTypingIndicators,
        onCheckedChange = { enabled -> host.setSendLocalTypingIndicators(enabled) },
        modifier = Modifier.testTag("settings_send_local_typing_indicators_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_send_im_typing_indicators_title),
        summary =
        stringResource(
            if (sendImTypingIndicators) {
                FeatureSettingsR.string.settings_chat_send_im_typing_indicators_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_send_im_typing_indicators_summary_off
            },
        ),
        checked = sendImTypingIndicators,
        onCheckedChange = { enabled -> host.setSendImTypingIndicators(enabled) },
        modifier = Modifier.testTag("settings_send_im_typing_indicators_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_typing_sound_title),
        summary =
        stringResource(
            if (chatTypingSoundOn) {
                FeatureSettingsR.string.settings_chat_typing_sound_summary_on
            } else {
                FeatureSettingsR.string.settings_chat_typing_sound_summary_off
            },
        ),
        checked = chatTypingSoundOn,
        onCheckedChange = { enabled -> host.setChatTypingSound(enabled) },
        modifier = Modifier.testTag("settings_chat_typing_sound_toggle"),
    )
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    AdaptiveContentActionRow(
        content = {
            Icon(
                imageVector = LinkpointIcons.Media.VolumeOn,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.size(density.itemSpacing))
            Text(
                text = stringResource(
                    if (hasCustomTypingSound) {
                        FeatureSettingsR.string.settings_chat_typing_sound_status_custom
                    } else {
                        FeatureSettingsR.string.settings_chat_typing_sound_status_default
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            ThemedButton(
                onClick = {
                    host.stopNotificationTonePreview()
                    host.uiSounds.playPreview(UiSoundEffect.CHAT_TYPING)
                },
                variant = ThemedButtonVariant.TONAL,
                enabled = audioSettings.uiSoundsOn,
                // ui-audio-quiet: sound preview button avoids masking the previewed typing sound
                playInteractionSound = false,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_chat_typing_sound_preview_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.Play,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(density.microSpacing))
                Text(stringResource(FeatureSettingsR.string.settings_chat_typing_sound_preview))
            }
            ThemedButton(
                onClick = {
                    host.openSoundTargetKey.value = SOUND_UI_SOUNDS_PANEL_KEY
                    onOpenSoundUiSounds()
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_chat_typing_sound_customize_button"),
            ) {
                Text(stringResource(FeatureSettingsR.string.settings_chat_typing_sound_customize))
            }
        },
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
    val context = LocalContext.current
    var lookAtStatus by remember { mutableStateOf<String?>(null) }
    val disclosure = rememberSettingsSubSectionDisclosureState()
    val lookAtActiveCount = (if (!showSelectionBeam) 1 else 0) +
        (if (privatePointAtTarget) 1 else 0) +
        (if (hideLookAtFromOthers) 1 else 0) +
        (if (dontSendAnyLookAt) 1 else 0) +
        (if (showLookAtCrosshairs) 1 else 0) +
        (if (showLookAtNames) 1 else 0) +
        (if (hideOwnLookAtCrosshair) 1 else 0) +
        (if (showLookAtLines) 1 else 0)

    ThemedAccordionSection(
        title = stringResource(FeatureSettingsR.string.settings_privacy_lookat_section_title),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.CHAT_PRIVACY_LOOKAT),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.CHAT_PRIVACY_LOOKAT) },
        activeCount = lookAtActiveCount,
        hasActiveOverride = lookAtActiveCount > 0,
        modifier = Modifier.testTag("settings_privacy_lookat_accordion"),
    ) {
        ThemedButton(
            onClick = {
                val result = focusCameraOnLastLocalChatter(host = host, context = context)
                lookAtStatus = result.message
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_lookat_last_chatter_button"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.FocusCamera,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(text = stringResource(FeatureSettingsR.string.settings_lookat_last_chatter_button))
            }
        }
        lookAtStatus?.let { status ->
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(status)
                    .testTag("settings_lookat_last_chatter_status"),
            )
        }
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
}
