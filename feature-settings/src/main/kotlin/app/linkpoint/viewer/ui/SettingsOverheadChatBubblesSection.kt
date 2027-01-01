package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSingleSelectChipGroup
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun SettingsOverheadChatBubblesSection(
    host: ViewerHost,
) {
    val showChatBubbles by host.showChatBubbles.collectAsStateWithLifecycle()
    val chatBubbleOpacity by host.chatBubbleOpacity.collectAsStateWithLifecycle()
    val chatBubbleFadeSeconds by host.chatBubbleFadeSeconds.collectAsStateWithLifecycle()
    val showObjectChatBubbles by host.showObjectChatBubbles.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_overhead_chat_bubbles_section_title))
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_overhead_chat_bubbles_toggle_title),
        summary =
        stringResource(
            if (showChatBubbles) {
                FeatureSettingsR.string.settings_overhead_chat_bubbles_toggle_summary_on
            } else {
                FeatureSettingsR.string.settings_overhead_chat_bubbles_toggle_summary_off
            },
        ),
        checked = showChatBubbles,
        onCheckedChange = { enabled -> host.setShowChatBubbles(enabled) },
        modifier = Modifier.testTag("settings_overhead_chat_bubbles_toggle"),
    )
    ThemedLabeledSlider(
        label = stringResource(FeatureSettingsR.string.settings_overhead_chat_bubbles_opacity_label),
        value = chatBubbleOpacity,
        onValueChange = { host.setChatBubbleOpacity(it) },
        sliderModifier = Modifier.testTag("settings_overhead_chat_bubbles_opacity_slider"),
        valueRange = Prefs.MIN_CHAT_BUBBLE_OPACITY..Prefs.MAX_CHAT_BUBBLE_OPACITY,
        steps = 11,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = stringResource(FeatureSettingsR.string.settings_overhead_chat_bubbles_opacity_summary),
        enabled = showChatBubbles,
    )
    Text(
        text = stringResource(FeatureSettingsR.string.settings_overhead_chat_bubbles_fade_label),
        style = MaterialTheme.typography.labelLarge,
        color = if (showChatBubbles) cs.onSurface else cs.onSurfaceVariant,
    )
    ThemedSingleSelectChipGroup(
        options = Prefs.CHAT_BUBBLE_FADE_DURATION_OPTIONS_SECONDS,
        isSelected = { chatBubbleFadeSeconds == it },
        onSelect = { host.setChatBubbleFadeSeconds(it) },
        optionLabel = { seconds ->
            Text(
                viewerPluralStringResource(
                    "settings_overhead_chat_bubbles_fade_seconds",
                    "%1\$d second",
                    "%1\$d seconds",
                    seconds,
                    seconds,
                ),
            )
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = showChatBubbles,
        optionModifier = { seconds ->
            Modifier.testTag("settings_overhead_chat_bubbles_duration_${seconds}s")
        },
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
    )
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_overhead_chat_bubbles_object_title),
        summary =
        stringResource(
            if (showObjectChatBubbles) {
                FeatureSettingsR.string.settings_overhead_chat_bubbles_object_summary_on
            } else {
                FeatureSettingsR.string.settings_overhead_chat_bubbles_object_summary_off
            },
        ),
        checked = showObjectChatBubbles,
        onCheckedChange = { enabled -> host.setShowObjectChatBubbles(enabled) },
        enabled = showChatBubbles,
        modifier = Modifier.testTag("settings_overhead_chat_bubbles_object_toggle"),
    )
}
