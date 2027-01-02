package app.linkpoint.viewer.ui

import android.media.AudioDeviceInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.audio.HeadTrackingStatus
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.voice.VoiceAudioRoute
import app.linkpoint.viewer.voice.VoiceAudioRouteKind
import app.linkpoint.viewer.voice.VoiceAudioRoutingState
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun VoiceAudioOutputAndHeadTrackingSection(
    routingState: VoiceAudioRoutingState,
    headTrackingStatus: HeadTrackingStatus,
    headTrackedSpatialAudioEnabled: Boolean,
    onSelectRoute: (Int, String?) -> Unit,
    onRecenterHeadTracking: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val routes = routingState.availableRoutes.ifEmpty {
        listOf(
            VoiceAudioRoute(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, VoiceAudioRouteKind.SPEAKER),
            VoiceAudioRoute(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, VoiceAudioRouteKind.EARPIECE),
        )
    }
    val activeRoute = routingState.activeRoute
    val activeDeviceType = activeRoute?.deviceType
        ?: if (routingState.defaultHandheldSpeaker) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } else {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
    val activeEndpointId = activeRoute?.endpointId?.takeIf { it.isNotBlank() }
    val isVoiceHeadTrackingActive = headTrackingStatus.supportedByOs &&
        headTrackedSpatialAudioEnabled &&
        routingState.isHeadsetActive &&
        headTrackingStatus.active

    val headTrackingStatusText = when {
        !headTrackingStatus.supportedByOs ->
            stringResource(FeatureSocialR.string.social_voice_head_tracking_requires_android_13)

        !headTrackedSpatialAudioEnabled ->
            stringResource(FeatureSocialR.string.social_voice_head_tracking_disabled)

        !routingState.isHeadsetActive ->
            stringResource(FeatureSocialR.string.social_voice_head_tracking_paused_handheld)

        headTrackingStatus.active ->
            stringResource(FeatureSocialR.string.social_voice_head_tracking_active)

        else ->
            stringResource(FeatureSocialR.string.social_voice_head_tracking_no_sensor)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("voice_audio_output_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = stringResource(FeatureSocialR.string.social_voice_audio_output_title),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )

        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("voice_audio_output_row"),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            routes.forEach { route ->
                val label = when (route.kind) {
                    VoiceAudioRouteKind.SPEAKER ->
                        stringResource(FeatureSocialR.string.social_voice_route_speaker)

                    VoiceAudioRouteKind.EARPIECE ->
                        stringResource(FeatureSocialR.string.social_voice_route_earpiece)

                    VoiceAudioRouteKind.BLUETOOTH ->
                        route.productName?.takeIf { it.isNotBlank() }
                            ?: stringResource(FeatureSocialR.string.social_voice_route_bluetooth)

                    VoiceAudioRouteKind.HEARING_AID ->
                        route.productName?.takeIf { it.isNotBlank() }
                            ?: stringResource(FeatureSocialR.string.social_voice_route_hearing_aid)

                    VoiceAudioRouteKind.WIRED_HEADSET ->
                        route.productName?.takeIf { it.isNotBlank() }
                            ?: stringResource(FeatureSocialR.string.social_voice_route_wired_headset)

                    VoiceAudioRouteKind.USB_HEADSET ->
                        route.productName?.takeIf { it.isNotBlank() }
                            ?: stringResource(FeatureSocialR.string.social_voice_route_usb_headset)
                }
                val icon = when (route.kind) {
                    VoiceAudioRouteKind.SPEAKER -> LinkpointIcons.Media.VolumeOn

                    VoiceAudioRouteKind.EARPIECE -> LinkpointIcons.Comms.VoiceCall

                    VoiceAudioRouteKind.BLUETOOTH -> LinkpointIcons.Media.VolumeOn

                    VoiceAudioRouteKind.HEARING_AID -> LinkpointIcons.Media.AudioEqualizer

                    VoiceAudioRouteKind.WIRED_HEADSET,
                    VoiceAudioRouteKind.USB_HEADSET,
                    -> LinkpointIcons.Media.VolumeOn
                }
                val routeEndpointId = route.endpointId?.takeIf { it.isNotBlank() }
                val isSelected = if (activeEndpointId != null && routeEndpointId != null) {
                    routeEndpointId == activeEndpointId && route.deviceType == activeDeviceType
                } else {
                    route.deviceType == activeDeviceType
                }
                ThemedChip(
                    label = label,
                    icon = icon,
                    selected = isSelected,
                    role = Role.RadioButton,
                    onClick = { onSelectRoute(route.deviceType, route.endpointId) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_audio_route_chip_${route.kind.name.lowercase()}"),
                )
            }
        }

        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = LocalLinkpointLook.current.cardShape,
            containerColor = cs.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("voice_head_tracking_card"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            AdaptiveCompactEntityHeader(
                modifier = Modifier.padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                    ),
                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                ),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                leading = {
                    Icon(
                        imageVector = LinkpointIcons.Media.AudioEqualizer,
                        contentDescription = null,
                        tint = if (isVoiceHeadTrackingActive) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
                title = {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_voice_head_tracking_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(LocalLinkpointLook.current.densityTokens.microSpacing))
                    Text(
                        text = headTrackingStatusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isVoiceHeadTrackingActive) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = Modifier.linkpointPoliteStatus().testTag("voice_head_tracking_status"),
                    )
                },
                trailing = {
                    ThemedButton(
                        onClick = onRecenterHeadTracking,
                        enabled = isVoiceHeadTrackingActive,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("voice_head_tracking_recenter_button"),
                    ) {
                        Text(text = stringResource(FeatureSocialR.string.social_voice_head_tracking_recenter), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
            )
        }
    }
}
