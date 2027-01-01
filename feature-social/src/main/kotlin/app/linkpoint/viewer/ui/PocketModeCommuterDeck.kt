package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.voice.VoiceAudioRouteKind
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR

/** Lightweight resident row displayed in the Pocket Mode commuter deck's Nearby Residents card. */
data class PocketDeckNearbyEntry(
    val id: String,
    val displayName: String,
    val distanceMeters: Int?,
)

/**
 * Compact top-bar indicator and one-tap resume pill surfaced across all foreground tabs
 * whenever Pocket 3D-Off mode is active.
 */
@Composable
fun PocketModeHeaderPill(
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pillShape = look.badgeShape
    val pillInteractionSource = remember { MutableInteractionSource() }
    val pillCd = stringResource(FeatureSocialR.string.pocket_mode_topbar_pill_cd)
    val pillState = stringResource(FeatureSocialR.string.pocket_mode_topbar_state_active)
    val clickLabel = stringResource(FeatureSocialR.string.pocket_mode_resume_action)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .minimumInteractiveComponentSize()
            .clip(pillShape)
            .linkpointFocusRingIndicator(pillInteractionSource, shape = pillShape)
            .themedAudioClickable(
                interactionSource = pillInteractionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                shape = pillShape,
                onClickLabel = clickLabel,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = pillCd
                stateDescription = pillState
            }
            .testTag("topbar_pocket_mode_pill"),
        contentAlignment = Alignment.Center,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = pillShape,
            containerColor = cs.secondaryContainer,
            contentColor = cs.onSecondaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = if (compact) look.densityTokens.textButtonHorizontalPadding else look.densityTokens.cardPadding,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Object,
                    contentDescription = null,
                    tint = cs.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                if (!compact) {
                    Text(
                        text = stringResource(FeatureSocialR.string.pocket_mode_topbar_pill_label),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Stateful commuter deck rendered on [NavDestination.WORLD] whenever Pocket 3D-Off mode is active.
 * Keeps Parcel Audio, Spatial Voice / Hold-to-Talk, Nearby Residents radar summary, and a one-tap
 * Resume 3D World button immediately accessible without mounting `WorldRenderer` or a `SurfaceView`.
 */
@Composable
fun PocketModeCommuterDeck(
    host: ViewerHost,
    onOpenRadar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val region by host.session.region.collectAsStateWithLifecycle()
    val parcelAudioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val voiceState by host.session.voice.state.collectAsStateWithLifecycle()
    val voiceMicMuted by host.session.voice.microphoneMuted.collectAsStateWithLifecycle()
    val voicePttActive by host.session.voice.pttActive.collectAsStateWithLifecycle()
    val voiceRouting by host.voiceEngine.audioRoutingState.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()

    val regionName = if (privacyShield.isActive) {
        stringResource(ViewerResourceBridge.stringResByName("shell_root_location_hidden", "Location Hidden"))
    } else {
        region?.name?.takeIf { it.isNotBlank() } ?: stringResource(ViewerResourceBridge.stringResByName("tab_world", "World"))
    }

    val audioSubtitle = parcelAudioState.nowPlayingBanner
        ?: if (parcelAudioState.isAnyStreamActive) {
            stringResource(FeatureSocialR.string.pocket_mode_parcel_audio_playing)
        } else {
            stringResource(FeatureSocialR.string.pocket_mode_parcel_audio_idle)
        }

    val voiceStatusText = when (voiceState) {
        VoiceSessionState.CONNECTED -> stringResource(FeatureSocialR.string.pocket_mode_voice_ready)

        VoiceSessionState.CONNECTING -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_joining", "Joining…"))

        VoiceSessionState.FAILED -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_error", "Voice Err"))

        VoiceSessionState.IDLE, VoiceSessionState.CLOSED, VoiceSessionState.CLOSING ->
            stringResource(FeatureSocialR.string.pocket_mode_voice_standby)
    }
    val routeLabel = when (voiceRouting.activeRoute?.kind) {
        VoiceAudioRouteKind.BLUETOOTH -> stringResource(ViewerResourceBridge.stringResByName("pocket_mode_voice_route_bluetooth", "Bluetooth"))

        VoiceAudioRouteKind.WIRED_HEADSET, VoiceAudioRouteKind.USB_HEADSET ->
            stringResource(FeatureSocialR.string.pocket_mode_voice_route_headset)

        VoiceAudioRouteKind.HEARING_AID -> stringResource(FeatureSocialR.string.pocket_mode_voice_route_hearing_aid)

        VoiceAudioRouteKind.SPEAKER -> stringResource(FeatureSocialR.string.pocket_mode_voice_route_speaker)

        VoiceAudioRouteKind.EARPIECE -> stringResource(FeatureSocialR.string.pocket_mode_voice_route_earpiece)

        null -> null
    }
    val voiceSubtitle = if (routeLabel != null) {
        "$voiceStatusText · $routeLabel"
    } else {
        voiceStatusText
    }

    val nearbyEntries = remember(nearby, privacyShield.isActive) {
        formatPocketDeckNearbyEntries(
            nearby = nearby,
            redacted = privacyShield.isActive,
        )
    }

    val bottomInset = LocalShellOverlayInsets.current.calculateBottomPadding()
    PocketModeCommuterDeckContent(
        regionName = regionName,
        parcelAudioSubtitle = audioSubtitle,
        isParcelAudioPlaying = parcelAudioState.isAnyStreamActive,
        isParcelAudioMuted = audioSettings.masterMuted,
        voiceSubtitle = voiceSubtitle,
        isMicMuted = voiceMicMuted,
        isPttTransmitting = voicePttActive,
        nearbyCount = nearby.size,
        nearbyEntries = nearbyEntries,
        onToggleParcelAudioPlayPause = host.parcelAudio::togglePlayPause,
        onToggleParcelAudioMute = host::toggleMasterMute,
        onToggleVoiceMicMute = host::toggleVoiceMute,
        onPttHoldStart = { host.session.voice.setUserPttState(true) },
        onPttHoldEnd = { host.session.voice.setUserPttState(false) },
        onViewRadar = onOpenRadar,
        onResume3dWorld = { host.setPocketModeEnabled(false) },
        modifier = modifier.padding(bottom = bottomInset),
    )
}

fun formatPocketDeckNearbyEntries(
    nearby: List<NearbyAvatar>,
    redacted: Boolean = false,
    limit: Int = 3,
    locale: Locale = Locale.getDefault(),
): List<PocketDeckNearbyEntry> {
    val nameComparator = LocaleCollation.nullableBlankLastComparator(locale)
    return nearby
        .sortedWith(
            compareBy<NearbyAvatar> { it.distance ?: Double.MAX_VALUE }
                .thenBy(nameComparator) { it.name }
                .thenBy { it.id.toString() },
        )
        .take(limit)
        .mapIndexed { index, avatar ->
            val name = if (redacted) {
                "Resident ${index + 1}"
            } else {
                avatar.name?.takeIf { it.isNotBlank() } ?: "—"
            }
            PocketDeckNearbyEntry(
                id = avatar.id.toString(),
                displayName = name,
                distanceMeters = avatar.distance?.takeIf { it.isFinite() && it >= 0.0 }?.roundToInt(),
            )
        }
}

@Composable
fun PocketModeCommuterDeckContent(
    regionName: String,
    parcelAudioSubtitle: String,
    isParcelAudioPlaying: Boolean,
    isParcelAudioMuted: Boolean,
    voiceSubtitle: String,
    isMicMuted: Boolean,
    isPttTransmitting: Boolean,
    nearbyCount: Int,
    nearbyEntries: List<PocketDeckNearbyEntry>,
    onToggleParcelAudioPlayPause: () -> Unit,
    onToggleParcelAudioMute: () -> Unit,
    onToggleVoiceMicMute: () -> Unit,
    onPttHoldStart: () -> Unit,
    onPttHoldEnd: () -> Unit,
    onViewRadar: () -> Unit,
    onResume3dWorld: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val sectionGap = look.densityTokens.sectionSpacing
    val listGap = look.densityTokens.listSpacing
    val cardShape = look.cardShape
    val buttonShape = look.tileShape
    var localPttHeld by remember { mutableStateOf(false) }
    val pttActive = isPttTransmitting || localPttHeld

    HingeSafeModalFrame(
        modifier = modifier,
        paneContentAlignment = Alignment.TopCenter,
        fillWindowWhenUnconstrained = false,
        paneTestTag = "hinge_safe_pocket_mode_pane",
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("pocket_mode_commuter_deck"),
            contentAlignment = Alignment.TopCenter,
        ) {
            val density = LocalLinkpointDensity.current
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = density.sectionSpacing, vertical = density.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(sectionGap),
            ) {
                // 1. Concise Status Summary Line
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.pocket_mode_status_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(density.sectionSpacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("pocket_mode_zero_mb_badge", "0 MB 3D")),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("pocket_mode_data_badge"),
                    )
                }

                // 2. Parcel Audio Card
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = cardShape,
                    containerColor = cs.surfaceContainer,
                    contentColor = cs.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pocket_mode_parcel_audio_card"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.sectionSpacing),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(FeatureSocialR.string.pocket_mode_parcel_audio_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = contentCs.onSurface,
                                modifier = Modifier.linkpointHeading(),
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = parcelAudioSubtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.linkpointPoliteStatus(),
                            )
                        }
                        Spacer(Modifier.width(density.cardPadding))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(listGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val playPauseInteractionSource = remember { MutableInteractionSource() }
                            val playPauseCd = stringResource(
                                if (isParcelAudioPlaying) {
                                    FeatureSocialR.string.pocket_mode_parcel_audio_pause_cd
                                } else {
                                    FeatureSocialR.string.pocket_mode_parcel_audio_play_cd
                                },
                            )
                            val playPauseStateDesc = stringResource(
                                if (isParcelAudioPlaying) {
                                    FeatureSocialR.string.pocket_mode_parcel_audio_state_playing
                                } else {
                                    FeatureSocialR.string.pocket_mode_parcel_audio_state_paused
                                },
                            )
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                shape = buttonShape,
                                containerColor = contentCs.surfaceContainerHigh,
                                contentColor = contentCs.primary,
                                useDefaultBorder = false,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(buttonShape)
                                    .linkpointFocusRingIndicator(playPauseInteractionSource, shape = buttonShape)
                                    .themedInteractiveState(
                                        interactionSource = playPauseInteractionSource,
                                        shape = buttonShape,
                                    )
                                    .semantics(mergeDescendants = true) {
                                        stateDescription = playPauseStateDesc
                                    }
                                    .audioToggleable(
                                        value = isParcelAudioPlaying,
                                        interactionSource = playPauseInteractionSource,
                                        indication = LocalIndication.current,
                                        role = Role.Button,
                                        onClickLabel = playPauseCd,
                                        onValueChange = { onToggleParcelAudioPlayPause() },
                                    )
                                    .testTag("pocket_mode_audio_play_pause"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isParcelAudioPlaying) {
                                            LinkpointIcons.Action.ScrollFreeze
                                        } else {
                                            LinkpointIcons.Media.Play
                                        },
                                        contentDescription = playPauseCd,
                                        tint = contentCs.primary,
                                    )
                                }
                            }

                            val audioMuteInteractionSource = remember { MutableInteractionSource() }
                            val muteCd = stringResource(
                                if (isParcelAudioMuted) {
                                    FeatureSocialR.string.pocket_mode_parcel_audio_unmute_cd
                                } else {
                                    FeatureSocialR.string.pocket_mode_parcel_audio_mute_cd
                                },
                            )
                            val audioMuteStateDesc = stringResource(
                                if (isParcelAudioMuted) {
                                    FeatureSocialR.string.pocket_mode_parcel_audio_state_muted
                                } else {
                                    FeatureSocialR.string.pocket_mode_parcel_audio_state_unmuted
                                },
                            )
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                shape = buttonShape,
                                containerColor = contentCs.surfaceContainerHigh,
                                contentColor = if (isParcelAudioMuted) contentCs.primary else contentCs.onSurfaceVariant,
                                useDefaultBorder = false,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(buttonShape)
                                    .linkpointFocusRingIndicator(audioMuteInteractionSource, shape = buttonShape)
                                    .themedInteractiveState(
                                        interactionSource = audioMuteInteractionSource,
                                        shape = buttonShape,
                                    )
                                    .semantics(mergeDescendants = true) {
                                        stateDescription = audioMuteStateDesc
                                    }
                                    .audioToggleable(
                                        value = isParcelAudioMuted,
                                        interactionSource = audioMuteInteractionSource,
                                        indication = LocalIndication.current,
                                        role = Role.Button,
                                        onClickLabel = muteCd,
                                        onValueChange = { onToggleParcelAudioMute() },
                                    )
                                    .testTag("pocket_mode_audio_mute"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isParcelAudioMuted) {
                                            LinkpointIcons.Media.VolumeMuted
                                        } else {
                                            LinkpointIcons.Media.VolumeOn
                                        },
                                        contentDescription = muteCd,
                                        tint = if (isParcelAudioMuted) contentCs.primary else contentCs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Spatial Voice & Push-to-Talk Card
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = cardShape,
                    containerColor = cs.surfaceContainer,
                    contentColor = cs.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pocket_mode_voice_card"),
                ) {
                    val frostedCs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.sectionSpacing),
                        verticalArrangement = Arrangement.spacedBy(sectionGap),
                    ) {
                        Column {
                            Text(
                                text = stringResource(FeatureSocialR.string.pocket_mode_spatial_voice_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = frostedCs.onSurface,
                                modifier = Modifier.linkpointHeading(),
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = voiceSubtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = frostedCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.linkpointPoliteStatus(),
                            )
                        }
                        ThemedFlowActionRow(
                            horizontalSpacing = listGap,
                            verticalSpacing = listGap,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            val voiceMuteInteractionSource = remember { MutableInteractionSource() }
                            val micLabel = stringResource(
                                if (isMicMuted) FeatureSocialR.string.pocket_mode_mic_muted else FeatureSocialR.string.pocket_mode_mute_mic,
                            )
                            val voiceMicStateDesc = stringResource(
                                if (isMicMuted) {
                                    FeatureSocialR.string.pocket_mode_voice_mic_state_muted
                                } else {
                                    FeatureSocialR.string.pocket_mode_voice_mic_state_unmuted
                                },
                            )
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                shape = buttonShape,
                                containerColor = if (isMicMuted) frostedCs.errorContainer else frostedCs.surfaceContainerHigh,
                                contentColor = if (isMicMuted) frostedCs.onErrorContainer else frostedCs.onSurface,
                                useDefaultBorder = false,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(buttonShape)
                                    .linkpointFocusRingIndicator(voiceMuteInteractionSource, shape = buttonShape)
                                    .themedInteractiveState(
                                        interactionSource = voiceMuteInteractionSource,
                                        shape = buttonShape,
                                    )
                                    .semantics(mergeDescendants = true) {
                                        stateDescription = voiceMicStateDesc
                                    }
                                    .audioToggleable(
                                        value = isMicMuted,
                                        interactionSource = voiceMuteInteractionSource,
                                        indication = LocalIndication.current,
                                        role = Role.Button,
                                        onClickLabel = micLabel,
                                        onValueChange = { onToggleVoiceMicMute() },
                                    )
                                    .testTag("pocket_mode_voice_mute_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = density.cardPadding, vertical = density.cardPadding),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = if (isMicMuted) {
                                            LinkpointIcons.Media.VolumeMuted
                                        } else {
                                            LinkpointIcons.Media.VoiceMic
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(density.listSpacing))
                                    Text(
                                        text = micLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }

                            val pttLabel = stringResource(
                                if (pttActive) FeatureSocialR.string.pocket_mode_ptt_transmitting else FeatureSocialR.string.pocket_mode_hold_to_talk,
                            )
                            val pttStateDesc = stringResource(
                                if (pttActive) {
                                    ViewerResourceBridge.stringResByName("social_voice_ptt_state_transmitting", "Transmitting")
                                } else {
                                    ViewerResourceBridge.stringResByName("social_voice_ptt_state_idle", "Idle")
                                },
                            )
                            ThemedHoldActionButton(
                                active = pttActive,
                                onHoldStart = {
                                    localPttHeld = true
                                    onPttHoldStart()
                                },
                                onHoldEnd = {
                                    localPttHeld = false
                                    onPttHoldEnd()
                                },
                                onAccessibleActivate = {
                                    if (pttActive) {
                                        localPttHeld = false
                                        onPttHoldEnd()
                                    } else {
                                        localPttHeld = true
                                        onPttHoldStart()
                                    }
                                },
                                contentDescription = pttLabel,
                                stateDescription = pttStateDesc,
                                shape = buttonShape,
                                containerColor = if (pttActive) frostedCs.primaryContainer else frostedCs.secondaryContainer,
                                contentColor = if (pttActive) frostedCs.onPrimaryContainer else frostedCs.onSecondaryContainer,
                                modifier = Modifier
                                    .testTag("pocket_mode_voice_ptt_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = density.cardPadding, vertical = density.cardPadding),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Media.VoiceMic,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(density.listSpacing))
                                    Text(
                                        text = pttLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. Nearby Residents Card
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = cardShape,
                    containerColor = cs.surfaceContainer,
                    contentColor = cs.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pocket_mode_nearby_card"),
                ) {
                    val innerCs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.sectionSpacing),
                        verticalArrangement = Arrangement.spacedBy(listGap),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(FeatureSocialR.string.pocket_mode_nearby_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = innerCs.onSurface,
                                    modifier = Modifier.linkpointHeading(),
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = if (nearbyCount > 0) {
                                        pluralStringResource(
                                            FeatureSocialR.plurals.pocket_mode_nearby_subtitle,
                                            nearbyCount,
                                            nearbyCount,
                                            regionName,
                                        )
                                    } else {
                                        stringResource(FeatureSocialR.string.pocket_mode_nearby_empty, regionName)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = innerCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val viewRadarInteractionSource = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(buttonShape)
                                    .linkpointFocusRingIndicator(viewRadarInteractionSource, shape = buttonShape)
                                    .themedAudioClickable(
                                        interactionSource = viewRadarInteractionSource,
                                        indication = LocalIndication.current,
                                        role = Role.Button,
                                        shape = buttonShape,
                                        onClickLabel = stringResource(FeatureSocialR.string.pocket_mode_view_radar),
                                        onClick = onViewRadar,
                                    )
                                    .padding(horizontal = density.textButtonHorizontalPadding)
                                    .testTag("pocket_mode_view_radar_button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(FeatureSocialR.string.pocket_mode_view_radar),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = innerCs.primary,
                                )
                            }
                        }

                        if (nearbyEntries.isNotEmpty()) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                nearbyEntries.forEachIndexed { index, entry ->
                                    if (index > 0) {
                                        ThemedHorizontalDivider()
                                    }
                                    val distLabel = entry.distanceMeters?.let {
                                        stringResource(ViewerResourceBridge.stringResByName("pocket_mode_distance_m", "%1\$d m"), it)
                                    } ?: "—"
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .padding(vertical = density.menuItemVerticalPadding),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = if (entry.distanceMeters != null) {
                                                "${entry.displayName} · $distLabel"
                                            } else {
                                                entry.displayName
                                            },
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = innerCs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(density.cardPadding))
                                        Text(
                                            text = distLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = innerCs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Primary Action Button: Resume 3D World
                val resume3dInteractionSource = remember { MutableInteractionSource() }
                val resume3dLabel = stringResource(FeatureSocialR.string.pocket_mode_resume_3d_world)
                ThemedSurface(
                    onClick = onResume3dWorld,
                    role = ThemedSurfaceRole.TILE,
                    shape = buttonShape,
                    containerColor = cs.primaryContainer,
                    contentColor = cs.onPrimaryContainer,
                    useDefaultBorder = false,
                    interactionSource = resume3dInteractionSource,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(buttonShape)
                        .semantics {
                            role = Role.Button
                            onClick(label = resume3dLabel, action = null)
                        }
                        .testTag("pocket_mode_resume_3d_button"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = density.sectionSpacing, vertical = density.menuItemHorizontalPadding),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Object,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(density.listSpacing))
                        Text(
                            text = stringResource(FeatureSocialR.string.pocket_mode_resume_3d_world),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
