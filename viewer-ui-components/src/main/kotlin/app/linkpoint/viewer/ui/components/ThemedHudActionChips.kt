package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Shared stateless one-shot HUD action chip omitting `selected` and `checked` state.
 *
 * Delegates directly to [ThemedHudChip] with `selected = null`, `checked = null`, and
 * `role = Role.Button` so TalkBack announces a stateless button without a spurious
 * "not selected" state while preserving HUD styling, long-click menus, and custom
 * `stateDescription` notices (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun ThemedHudActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    recessed: Boolean = false,
    allowHairlineTab: Boolean = true,
    showLabel: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    ThemedHudChip(
        label = label,
        onClick = onClick,
        modifier = modifier,
        icon = icon,
        active = active,
        accent = accent,
        role = Role.Button,
        selected = null,
        checked = null,
        enabled = enabled,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        playInteractionSound = playInteractionSound,
        shape = shape,
        recessed = recessed,
        allowHairlineTab = allowHairlineTab,
        showLabel = showLabel,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel,
        scale = scale,
        trailingContent = trailingContent,
    )
}

/**
 * Shared theme-adapted HUD chip for toggling global master audio mute in the 3D viewport toolbar.
 * Exposes `Role.Switch`, `"Mute world audio"`, and `"Muted"` / `"Unmuted"` `stateDescription`
 * while preserving >= 48.dp touch target height and palette-safe contrast via [ThemedHudChip].
 */
@Composable
fun AudioMuteHudChip(
    muted: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val performUiAudio = rememberUiAudioPerformer()
    ThemedHudChip(
        label = stringResource(if (muted) UiComponentsR.string.shell_chrome_audio_off else UiComponentsR.string.shell_chrome_audio_on),
        icon = if (muted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
        active = !muted,
        accent = if (muted) cs.error else cs.primary,
        role = Role.Switch,
        checked = muted,
        contentDescription = stringResource(UiComponentsR.string.shell_master_audio_mute_label),
        stateDescription = AccessibleControlsDefaults.masterAudioMuteStateDescription(
            muted,
            viewerStringResource("shell_master_audio_mute_state_muted", "Muted"),
            viewerStringResource("shell_master_audio_mute_state_unmuted", "Unmuted"),
        ),
        playInteractionSound = false,
        scale = scale,
        onClick = {
            LinkpointUiAudio.performToggle(performUiAudio, muted)
            onToggle()
        },
        modifier = modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
    )
}
