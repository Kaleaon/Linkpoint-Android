package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chatFontSize
import app.linkpoint.viewer.chatTextColors
import app.linkpoint.viewer.clockDisplayMode
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatDisplayPrefs
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.resetChatTextColors
import app.linkpoint.viewer.restoreChatTextColors
import app.linkpoint.viewer.setChatFontSize
import app.linkpoint.viewer.setChatTextColor
import app.linkpoint.viewer.setClockDisplayMode
import app.linkpoint.viewer.setShowChatTimestampSeconds
import app.linkpoint.viewer.setShowChatTimestamps
import app.linkpoint.viewer.setShowGroupChatInLocalChat
import app.linkpoint.viewer.setShowImsInLocalChat
import app.linkpoint.viewer.showChatTimestampSeconds
import app.linkpoint.viewer.showChatTimestamps
import app.linkpoint.viewer.showGroupChatInLocalChat
import app.linkpoint.viewer.showImsInLocalChat
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZonedDateTime
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun chatFontSizeLabel(size: ChatFontSize): String = when (size) {
    ChatFontSize.SMALL -> stringResource(FeatureSettingsR.string.settings_chat_font_size_small)
    ChatFontSize.MEDIUM -> stringResource(FeatureSettingsR.string.settings_chat_font_size_medium)
    ChatFontSize.LARGE -> viewerStringResource("settings_chat_font_size_large", "Large")
    ChatFontSize.HUGE -> stringResource(FeatureSettingsR.string.settings_chat_font_size_huge)
}

@Composable
fun clockDisplayModeLabel(mode: ClockDisplayMode): String = when (mode) {
    ClockDisplayMode.LOCAL -> stringResource(FeatureSettingsR.string.settings_clock_display_mode_local)
    ClockDisplayMode.SLT -> stringResource(FeatureSettingsR.string.settings_clock_display_mode_slt)
    ClockDisplayMode.BOTH -> stringResource(FeatureSettingsR.string.settings_clock_display_mode_both)
}

@Composable
fun chatColorSourceLabel(source: ChatColorSource): String = when (source) {
    ChatColorSource.OWN -> stringResource(FeatureSettingsR.string.settings_chat_text_colors_source_own)
    ChatColorSource.OTHERS -> stringResource(FeatureSettingsR.string.settings_chat_text_colors_source_others)
    ChatColorSource.FRIENDS -> stringResource(FeatureSettingsR.string.settings_chat_text_colors_source_friends)
    ChatColorSource.OBJECTS -> stringResource(FeatureSettingsR.string.settings_chat_text_colors_source_objects)
    ChatColorSource.OWNER_SAY -> stringResource(FeatureSettingsR.string.settings_chat_text_colors_source_owner_say)
    ChatColorSource.SYSTEM -> stringResource(FeatureSettingsR.string.settings_chat_text_colors_source_system)
    ChatColorSource.IM -> stringResource(FeatureSettingsR.string.settings_chat_text_colors_source_im)
    ChatColorSource.GROUP -> stringResource(FeatureSettingsR.string.settings_chat_text_colors_source_group)
}

private data class ChatColorPreviewLine(
    val source: ChatColorSource,
    val sender: String,
    val message: String,
    val isPrimarySample: Boolean = false,
)

@Composable
fun SettingsChatDisplaySection(
    host: ViewerHost,
) {
    val chatFontSize by host.chatFontSize.collectAsStateWithLifecycle()
    val dyslexiaReadingModeEnabled by host.dyslexiaReadingModeEnabled.collectAsStateWithLifecycle()
    val showChatTimestamps by host.showChatTimestamps.collectAsStateWithLifecycle()
    val showChatTimestampSeconds by host.showChatTimestampSeconds.collectAsStateWithLifecycle()
    val clockDisplayMode by host.clockDisplayMode.collectAsStateWithLifecycle()
    val showImsInLocalChat by host.showImsInLocalChat.collectAsStateWithLifecycle()
    val showGroupChatInLocalChat by host.showGroupChatInLocalChat.collectAsStateWithLifecycle()
    val chatTextColors by host.chatTextColors.collectAsStateWithLifecycle()
    var expandedSource by remember { mutableStateOf<ChatColorSource?>(null) }
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val highContrast = LocalHighContrastEnabled.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current
    val locale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val zoneId = ZoneId.systemDefault()
    val previewTimestampMs = remember(zoneId) {
        ZonedDateTime.of(2026, 1, 15, 14, 22, 8, 0, zoneId).toInstant().toEpochMilli()
    }
    val previewTime = remember(previewTimestampMs, showChatTimestamps, showChatTimestampSeconds, clockDisplayMode, zoneId, locale) {
        formatChatTimestamp(
            timestampMs = previewTimestampMs,
            showTimestamps = showChatTimestamps,
            showSeconds = showChatTimestampSeconds,
            zoneId = zoneId,
            locale = locale,
            clockDisplayMode = clockDisplayMode,
        )
    }

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_chat_display_section_title))
    Text(
        text = stringResource(FeatureSettingsR.string.settings_chat_font_size_label),
        style = MaterialTheme.typography.labelLarge,
        color = cs.onSurface,
    )
    ThemedRadioChipGroup(
        horizontalSpacing = look.densityTokens.listSpacing,
        verticalSpacing = look.densityTokens.compactSpacing,
    ) {
        for (size in ChatFontSize.entries) {
            RadioChip(
                selected = chatFontSize == size,
                onClick = { host.setChatFontSize(size) },
                label = { Text(chatFontSizeLabel(size)) },
                modifier = Modifier.testTag("settings_chat_font_size_${size.storageKey}"),
            )
        }
    }
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_chat_dyslexia_shortcut_title),
        summary = stringResource(FeatureSettingsR.string.settings_chat_dyslexia_shortcut_summary),
        checked = dyslexiaReadingModeEnabled,
        onCheckedChange = { enabled -> host.setDyslexiaReadingModeEnabled(enabled) },
        modifier = Modifier.testTag("settings_chat_dyslexia_reading_mode_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_show_chat_timestamps_title),
        summary = stringResource(FeatureSettingsR.string.settings_show_chat_timestamps_summary),
        checked = showChatTimestamps,
        onCheckedChange = { enabled -> host.setShowChatTimestamps(enabled) },
        modifier = Modifier.testTag("settings_show_chat_timestamps_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_show_chat_timestamp_seconds_title),
        summary = stringResource(FeatureSettingsR.string.settings_show_chat_timestamp_seconds_summary),
        checked = showChatTimestampSeconds,
        onCheckedChange = { enabled -> host.setShowChatTimestampSeconds(enabled) },
        enabled = showChatTimestamps,
        modifier = Modifier.testTag("settings_show_chat_timestamp_seconds_toggle"),
    )
    Text(
        text = stringResource(FeatureSettingsR.string.settings_clock_display_mode_label),
        style = MaterialTheme.typography.labelLarge,
        color = cs.onSurface,
    )
    ThemedRadioChipGroup(
        horizontalSpacing = look.densityTokens.listSpacing,
        verticalSpacing = look.densityTokens.compactSpacing,
    ) {
        for (mode in ClockDisplayMode.entries) {
            RadioChip(
                selected = clockDisplayMode == mode,
                onClick = { host.setClockDisplayMode(mode) },
                label = { Text(clockDisplayModeLabel(mode)) },
                modifier = Modifier.testTag("settings_clock_display_mode_${mode.storageKey}"),
            )
        }
    }
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_show_ims_in_local_chat_title),
        summary = stringResource(FeatureSettingsR.string.settings_show_ims_in_local_chat_summary),
        checked = showImsInLocalChat,
        onCheckedChange = { enabled -> host.setShowImsInLocalChat(enabled) },
        modifier = Modifier.testTag("settings_show_ims_in_local_chat_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_show_group_chat_in_local_chat_title),
        summary = stringResource(FeatureSettingsR.string.settings_show_group_chat_in_local_chat_summary),
        checked = showGroupChatInLocalChat,
        onCheckedChange = { enabled -> host.setShowGroupChatInLocalChat(enabled) },
        modifier = Modifier.testTag("settings_show_group_chat_in_local_chat_toggle"),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.settings_chat_text_colors_title),
            style = MaterialTheme.typography.labelLarge,
            color = cs.primary,
            modifier = Modifier.weight(1f),
        )
        ThemedButton(
            onClick = {
                val previousColors = host.chatTextColors.value.toMap()
                host.resetChatTextColors()
                if (snackbarHost != null && previousColors.isNotEmpty()) {
                    val msg = ctx.getString(FeatureSettingsR.string.settings_chat_text_colors_reset_undo)
                    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                    scope.launch {
                        val _ = showUndoSnackbar(
                            hostState = snackbarHost,
                            message = msg,
                            undoLabel = undoLabel,
                        ) {
                            host.restoreChatTextColors(previousColors)
                        }
                    }
                }
            },
            enabled = chatTextColors.isNotEmpty(),
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_chat_text_colors_reset"),
        ) {
            Text(
                text = viewerStringResource("settings_chat_text_colors_reset", "Reset to Theme Defaults"),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_chat_text_colors_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            val swatchShape = look.swatchShape
            ChatColorSource.entries.forEachIndexed { sourceIndex, source ->
                if (sourceIndex > 0) {
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                }
                val isExpanded = expandedSource == source
                val customArgb = chatTextColors[source]
                val rowSurface = if (isExpanded) contentCs.surfaceContainerHigh else contentCs.surfaceContainer
                val defaultIndicatorColor = when (source) {
                    ChatColorSource.OWN -> contentCs.primary
                    ChatColorSource.OBJECTS, ChatColorSource.OWNER_SAY, ChatColorSource.SYSTEM -> contentCs.onSurfaceVariant
                    else -> contentCs.onSurface
                }
                val indicatorColor = resolveContrastSafeChatTextColor(
                    colorArgb = customArgb,
                    surface = rowSurface,
                    highContrast = highContrast,
                ) ?: defaultIndicatorColor

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(rowSurface),
                ) {
                    val rowInteractionSource = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .themedInteractiveState(
                                interactionSource = rowInteractionSource,
                                shape = RectangleShape,
                            )
                            .audioClickable(
                                interactionSource = rowInteractionSource,
                                indication = LocalIndication.current,
                                role = Role.Button,
                                sound = UiInteractionSound.SELECTION_TICK,
                            ) {
                                expandedSource = if (isExpanded) null else source
                            }
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                vertical = density.rowVerticalPadding,
                            )
                            .testTag("settings_chat_color_source_${source.storageKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = chatColorSourceLabel(source),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isExpanded) FontWeight.Medium else FontWeight.Normal,
                            color = if (isExpanded) contentCs.primary else contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(swatchShape)
                                .background(indicatorColor)
                                .themedBorder(
                                    color = if (isExpanded) contentCs.primary else contentCs.outlineVariant,
                                    width = if (isExpanded) look.emphasisBorderWidth(2.dp) else 1.dp,
                                    shape = swatchShape,
                                    allowOnTonal = true,
                                )
                                .testTag("settings_chat_color_indicator_${source.storageKey}"),
                        )
                    }
                    if (isExpanded) {
                        ThemedRadioChipGroup(
                            modifier = Modifier.padding(
                                start = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                end = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                bottom = density.cardPadding,
                            ),
                            horizontalSpacing = look.densityTokens.compactSpacing,
                            verticalSpacing = look.densityTokens.compactSpacing,
                        ) {
                            RadioChip(
                                selected = customArgb == null,
                                onClick = { host.setChatTextColor(source, null) },
                                label = {
                                    Text(stringResource(FeatureSettingsR.string.settings_chat_text_colors_theme_default))
                                },
                                modifier = Modifier.testTag("settings_chat_color_preset_default_${source.storageKey}"),
                            )
                            ChatDisplayPrefs.PRESET_COLOR_ARGBS.forEachIndexed { idx, presetArgb ->
                                val isPicked = customArgb == presetArgb
                                val swatchCd = stringResource(FeatureSettingsR.string.settings_chat_text_colors_swatch_cd, idx + 1)
                                val swatchColor = resolveContrastSafeChatTextColor(
                                    colorArgb = presetArgb,
                                    surface = contentCs.surfaceContainer,
                                    highContrast = highContrast,
                                ) ?: contentCs.onSurface
                                val swatchInteractionSource = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(swatchShape)
                                        .themedInteractiveState(
                                            interactionSource = swatchInteractionSource,
                                            shape = swatchShape,
                                        )
                                        .audioSelectable(
                                            selected = isPicked,
                                            interactionSource = swatchInteractionSource,
                                            indication = LocalIndication.current,
                                            role = Role.RadioButton,
                                            sound = UiInteractionSound.SELECTION_TICK,
                                        ) {
                                            host.setChatTextColor(source, presetArgb)
                                        }
                                        .semantics {
                                            contentDescription = swatchCd
                                        }
                                        .testTag("settings_chat_color_preset_${source.storageKey}_$idx"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(swatchShape)
                                            .background(swatchColor)
                                            .then(
                                                if (isPicked) {
                                                    Modifier.themedBorder(
                                                        color = contentCs.onSurface,
                                                        width = look.emphasisBorderWidth(2.5.dp),
                                                        shape = swatchShape,
                                                        allowOnTonal = true,
                                                    )
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isPicked) {
                                            Icon(
                                                imageVector = LinkpointIcons.Status.Confirm,
                                                contentDescription = null,
                                                tint = if (ColorContrast.isLightSurface(swatchColor)) {
                                                    ColorContrast.BLACK
                                                } else {
                                                    ColorContrast.WHITE
                                                },
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val previewLines = listOf(
        ChatColorPreviewLine(
            source = ChatColorSource.FRIENDS,
            sender = stringResource(FeatureSettingsR.string.settings_chat_display_preview_sender),
            message = viewerStringResource("settings_chat_display_preview_message", "Welcome to Linden Village! Meet by the fountain."),
            isPrimarySample = true,
        ),
        ChatColorPreviewLine(
            source = ChatColorSource.OBJECTS,
            sender = stringResource(FeatureSettingsR.string.settings_chat_display_preview_objects_sender),
            message = stringResource(FeatureSettingsR.string.settings_chat_display_preview_objects_message),
        ),
        ChatColorPreviewLine(
            source = ChatColorSource.OWNER_SAY,
            sender = stringResource(FeatureSettingsR.string.settings_chat_display_preview_owner_say_sender),
            message = stringResource(FeatureSettingsR.string.settings_chat_display_preview_owner_say_message),
        ),
        ChatColorPreviewLine(
            source = ChatColorSource.SYSTEM,
            sender = stringResource(FeatureSettingsR.string.settings_chat_display_preview_system_sender),
            message = stringResource(FeatureSettingsR.string.settings_chat_display_preview_system_message),
        ),
    )

    ThemedCard(
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_chat_display_preview"),
    ) {
        val frostedCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_chat_display_preview_label),
                style = MaterialTheme.typography.labelSmall,
                color = frostedCs.onSurfaceVariant,
            )
            for (line in previewLines) {
                val resolvedBodyColor = resolveContrastSafeChatTextColor(
                    colorArgb = chatTextColors[line.source],
                    surface = frostedCs.surfaceContainer,
                    highContrast = highContrast,
                ) ?: frostedCs.onSurface
                Column(
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = line.sender,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = frostedCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (previewTime != null) {
                            Text(
                                text = "· $previewTime",
                                style = MaterialTheme.typography.labelSmall,
                                color = frostedCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = false,
                                modifier = if (line.isPrimarySample) {
                                    Modifier.testTag("settings_chat_display_preview_timestamp")
                                } else {
                                    Modifier
                                },
                            )
                        }
                    }
                    Text(
                        text = line.message,
                        style = MaterialTheme.typography.bodyMedium.scaledBy(
                            chatFontSize,
                            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                        ),
                        color = resolvedBodyColor,
                        modifier = Modifier.testTag(
                            if (line.isPrimarySample) {
                                "settings_chat_display_preview_message"
                            } else {
                                "settings_chat_display_preview_message_${line.source.storageKey}"
                            },
                        ),
                    )
                }
            }
        }
    }
}
