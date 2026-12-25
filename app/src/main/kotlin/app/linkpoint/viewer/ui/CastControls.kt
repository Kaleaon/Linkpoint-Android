package app.linkpoint.viewer.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.mediarouter.app.MediaRouteChooserDialog
import androidx.mediarouter.app.MediaRouteControllerDialog
import androidx.mediarouter.media.MediaRouteSelector
import app.linkpoint.viewer.R
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.CastRouteState
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastContext

/**
 * Cast route button following Linkpoint's themed icon button conventions (>= 48 dp touch target).
 * Cleanly hides itself on devices where Google Play Services / Cast is unavailable.
 */
@Composable
internal fun CastRouteButton(
    castState: CastRouteState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "cast_route_button",
) {
    if (!castState.isCastAvailable) return
    val isConnected = castState.isConnected
    ThemedIconButton(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(48.dp, 48.dp)
            .testTag(testTag),
    ) {
        Icon(
            imageVector = if (isConnected) Icons.Filled.CastConnected else Icons.Filled.Cast,
            contentDescription = if (isConnected) {
                stringResource(R.string.world_sound_cast_connected_cd)
            } else {
                stringResource(R.string.world_sound_cast_open_routes_cd)
            },
            tint = if (isConnected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/**
 * Inline active-casting banner and remote control strip matching the approved Sound & Media
 * design: displays target device, "Voice stays on phone" assurance, Disconnect action, Play/Pause
 * & Stop transport controls, and Cast Volume slider.
 */
@Composable
internal fun ActiveCastRouteStrip(
    castState: CastRouteState,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "cast_active_strip",
    showTransportControls: Boolean = true,
) {
    if (!castState.isConnected) return
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val deviceLabel = castState.deviceName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.world_sound_cast_default_device)
    val isVideoCast = castState.activeSource == CastMediaSource.PARCEL_VIDEO ||
        castState.activeSource == CastMediaSource.SHARED_MEDIA_VIDEO

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cs.primaryContainer.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTagPrefix),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = if (isVideoCast) Icons.Filled.Tv else Icons.Filled.Speaker,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(24.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.world_sound_cast_casting_to, deviceLabel),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.world_sound_cast_voice_stays_on_phone),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onDisconnect,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${testTagPrefix}_disconnect"),
                ) {
                    Text(stringResource(R.string.world_sound_cast_disconnect))
                }
            }

            if (showTransportControls) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val title = castState.activeMediaTitle?.takeIf { it.isNotBlank() }
                        val subtitle = castState.activeMediaSubtitle?.takeIf { it.isNotBlank() }
                        if (title != null) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ThemedIconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier
                                .defaultMinSize(48.dp, 48.dp)
                                .testTag("${testTagPrefix}_play_pause"),
                        ) {
                            Icon(
                                imageVector = if (castState.isRemotePlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (castState.isRemotePlaying) {
                                    stringResource(R.string.world_sound_cast_pause_cd)
                                } else {
                                    stringResource(R.string.world_sound_cast_play_cd)
                                },
                            )
                        }
                        ThemedIconButton(
                            onClick = onStop,
                            modifier = Modifier
                                .defaultMinSize(48.dp, 48.dp)
                                .testTag("${testTagPrefix}_stop"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Stop,
                                contentDescription = stringResource(R.string.world_sound_cast_stop_cd),
                            )
                        }
                    }
                }
            }

            ThemedLabeledSlider(
                label = stringResource(R.string.world_sound_cast_volume_label),
                value = castState.remoteVolume,
                onValueChange = onVolumeChange,
                enabled = castState.isConnected,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("${testTagPrefix}_volume"),
            )
        }
    }
}

/**
 * Parcel audio owns autonomous playback selection. Route user transport requests through
 * that policy, not directly to the Cast player, or its collector may immediately restart.
 */
@Composable
internal fun ParcelAudioCastRouteStrip(
    castState: CastRouteState,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onDisconnect: () -> Unit,
) {
    ActiveCastRouteStrip(
        castState = castState,
        onTogglePlayPause = {
            if (castState.isRemotePlaying) onPause() else onPlay()
        },
        onStop = onStop,
        onVolumeChange = onVolumeChange,
        onDisconnect = onDisconnect,
        testTagPrefix = "sound_music_cast_strip",
    )
}

/**
 * Opens the Android MediaRouter route chooser (when disconnected) or route controller dialog
 * (when already connected) safely without crashing on non-Activity contexts or non-GMS devices.
 */
@Composable
internal fun rememberCastRoutePickerLauncher(
    isConnected: Boolean,
    onEnsureInitialized: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    return {
        onEnsureInitialized()
        showCastRouteDialog(context = context, isConnected = isConnected)
    }
}

internal fun showCastRouteDialog(
    context: Context,
    isConnected: Boolean,
) {
    val activity = context.findHostActivity() ?: return
    val _ = runCatching {
        if (isConnected) {
            MediaRouteControllerDialog(activity).show()
        } else {
            val selector = runCatching {
                CastContext.getSharedInstance()?.mergedSelector
            }.getOrNull() ?: MediaRouteSelector.Builder()
                .addControlCategory(
                    CastMediaControlIntent.categoryForCast(
                        CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID,
                    ),
                )
                .build()
            MediaRouteChooserDialog(activity).apply {
                routeSelector = selector
            }.show()
        }
    }
}

private tailrec fun Context.findHostActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
