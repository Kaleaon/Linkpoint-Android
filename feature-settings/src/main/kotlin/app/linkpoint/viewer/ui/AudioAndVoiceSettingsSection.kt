package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

const val SETTINGS_AUDIO_VOICE_PANEL_KEY = "settings_audio_voice_panel"

/**
 * Compact Audio & Voice status summary rendered inside [SettingsScreen].
 *
 * All live audio mixing, master mute/volume, parcel music/media, UI sound previews, and
 * spatial voice controls live canonically in [SoundScreen] (and [UnifiedSoundSheet]); this panel
 * surfaces read-only status (master mute, master volume, and voice state), system microphone
 * input permissions/routing, and a single primary action to open [SoundScreen].
 */
@Composable
fun AudioAndVoiceSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    onOpenSoundMixer: () -> Unit = {},
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cfg by host.audioSettings.collectAsStateWithLifecycle()
    val voice = host.session.voice
    val voiceState by voice.state.collectAsStateWithLifecycle()
    val listenOnly by voice.listenOnly.collectAsStateWithLifecycle()

    val masterPercent = (cfg.masterVolume * 100f).roundToInt().coerceIn(0, 100)
    val subtitle = when {
        cfg.masterMuted -> stringResource(FeatureSettingsR.string.settings_audio_voice_subtitle_muted)
        cfg.soundOn -> stringResource(FeatureSettingsR.string.settings_audio_voice_subtitle_active, masterPercent)
        else -> stringResource(FeatureSettingsR.string.settings_audio_voice_subtitle_spatial_off, masterPercent)
    }
    val voiceStatusLabel = when {
        listenOnly -> viewerStringResource("voice_status_listen_only", "Listen-only")
        voiceState == VoiceSessionState.CONNECTED -> viewerStringResource("social_voice_status_connected", "Connected")
        voiceState == VoiceSessionState.CONNECTING -> viewerStringResource("social_voice_status_connecting", "Connecting")
        voiceState == VoiceSessionState.FAILED -> viewerStringResource("social_voice_status_failed", "Voice failed")
        else -> viewerStringResource("social_voice_status_idle", "Idle")
    }
    val panelAccent = if (cfg.masterMuted) {
        cs.error
    } else {
        SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONTROLS, presetGroup, cs, lp)
    }

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_audio_voice_panel_title),
        subtitle = subtitle,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_AUDIO_VOICE_PANEL_KEY),
    ) {
        Text(
            text = "$subtitle · ${stringResource(FeatureSettingsR.string.settings_audio_voice_voice_section)}: $voiceStatusLabel",
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            modifier = Modifier.testTag("settings_audio_voice_status_summary"),
        )
        Text(
            text = stringResource(FeatureSettingsR.string.settings_audio_voice_master_note),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        if (listenOnly) {
            ThemedInlineStatusBanner(
                message = viewerStringResource("voice_status_listen_only", "Listen-only"),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("settings_audio_voice_listen_only_status"),
            )
        }
        FeatureSettingsHostBridge.host.VoiceMicrophoneInputCard(
            host = host,
            showSectionTitle = true,
        )
        ThemedHorizontalDivider()
        ThemedButton(
            onClick = {
                host.openSoundTargetKey.value = null
                onOpenSoundMixer()
            },
            variant = ThemedButtonVariant.PRIMARY,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_audio_voice_open_mixer_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Sliders,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(densityTokens.listSpacing))
            Text(viewerStringResource("settings_audio_voice_open_mixer_button", "Open Live Sound Mixer"))
        }
    }
}
