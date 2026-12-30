package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt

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
    ThemedSectionTitle(viewerStringResource("settings_overhead_chat_bubbles_section_title", "In-world overhead chat bubbles"))
    ThemedSwitchRow(
        title = viewerStringResource("settings_overhead_chat_bubbles_toggle_title", "Show overhead chat bubbles"),
        summary =
        stringResource(
            if (showChatBubbles) {
                ViewerResourceBridge.stringResByName("settings_overhead_chat_bubbles_toggle_summary_on", "Active — floating speech bubbles appear above speaking avatars in the 3D scene (separate from Android notification bubbles)")
            } else {
                ViewerResourceBridge.stringResByName("settings_overhead_chat_bubbles_toggle_summary_off", "Off — nearby local speech appears only in the chat sheet")
            },
        ),
        checked = showChatBubbles,
        onCheckedChange = { enabled -> host.setShowChatBubbles(enabled) },
        modifier = Modifier.testTag("settings_overhead_chat_bubbles_toggle"),
    )
    ThemedLabeledSlider(
        label = viewerStringResource("settings_overhead_chat_bubbles_opacity_label", "Bubble opacity"),
        value = chatBubbleOpacity,
        onValueChange = { host.setChatBubbleOpacity(it) },
        sliderModifier = Modifier.testTag("settings_overhead_chat_bubbles_opacity_slider"),
        valueRange = Prefs.MIN_CHAT_BUBBLE_OPACITY..Prefs.MAX_CHAT_BUBBLE_OPACITY,
        steps = 11,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = viewerStringResource("settings_overhead_chat_bubbles_opacity_summary", "Adjust translucency of in-world speech bubbles from 40% to 100%"),
        enabled = showChatBubbles,
    )
    Text(
        text = viewerStringResource("settings_overhead_chat_bubbles_fade_label", "Fade duration"),
        style = MaterialTheme.typography.labelLarge,
        color = if (showChatBubbles) cs.onSurface else cs.onSurfaceVariant,
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        for (seconds in Prefs.CHAT_BUBBLE_FADE_DURATION_OPTIONS_SECONDS) {
            ThemedChip(
                selected = chatBubbleFadeSeconds == seconds,
                onClick = { host.setChatBubbleFadeSeconds(seconds) },
                enabled = showChatBubbles,
                label = {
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
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_overhead_chat_bubbles_duration_${seconds}s"),
            )
        }
    }
    ThemedSwitchRow(
        title = viewerStringResource("settings_overhead_chat_bubbles_object_title", "Show scripted object chat bubbles"),
        summary =
        stringResource(
            if (showObjectChatBubbles) {
                ViewerResourceBridge.stringResByName("settings_overhead_chat_bubbles_object_summary_on", "Active — speaking in-world objects also display fading bubbles")
            } else {
                ViewerResourceBridge.stringResByName("settings_overhead_chat_bubbles_object_summary_off", "Off — only nearby avatars display overhead chat bubbles")
            },
        ),
        checked = showObjectChatBubbles,
        onCheckedChange = { enabled -> host.setShowObjectChatBubbles(enabled) },
        enabled = showChatBubbles,
        modifier = Modifier.testTag("settings_overhead_chat_bubbles_object_toggle"),
    )
}
