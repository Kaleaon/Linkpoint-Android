package app.linkpoint.wear.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.wear.R

/**
 * Monochrome 18dp leading icon for Wear OS primary chips and binary action buttons.
 *
 * Inherits [androidx.wear.compose.material3.LocalContentColor] from its parent button to preserve
 * OLED-safe contrast across all canonical palettes while keeping `contentDescription = null` so
 * TalkBack reads the button's label cleanly.
 */
@Composable
internal fun WearChipLeadingIcon(
    @DrawableRes drawableRes: Int,
    tagKey: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.padding(end = WearSpacingTokens.LeadingIconEndPadding)) {
        Icon(
            painter = painterResource(drawableRes),
            contentDescription = null,
            modifier = Modifier
                .size(WearSpacingTokens.LeadingIconSize)
                .testTag("${WearCompanionTestTags.CHIP_ICON_PREFIX}$tagKey"),
        )
    }
}

@Composable
internal fun WearOverviewScreen(
    norm: WearPresenceSnapshot,
    unreadIms: WearImUnreadSnapshot,
    nearbyRadar: WearRadarSnapshot,
    routines: WearRoutinesSnapshot,
    pendingOffers: WearOffersSnapshot,
    savedOutfits: WearOutfitsSnapshot,
    localChat: WearLocalChatSnapshot,
    activeGestures: WearGesturesSnapshot,
    listState: TransformingLazyColumnState,
    commandFeedback: WearCommandFeedback?,
    inFlightCommand: WearCommand?,
    isSending: Boolean,
    localUiAudioMuted: Boolean,
    onToggleLocalUiAudioMuted: (Boolean) -> Unit,
    offWristAwayEnabled: Boolean,
    offWristSensorAvailable: Boolean,
    onToggleOffWristAway: (Boolean) -> Unit,
    onCommand: (WearCommand) -> Unit,
    onNavigate: (WearDestination) -> Unit,
    onRequestTeleportHome: () -> Unit,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
) {
    val unreadThreads = unreadIms.normalized().threads
    val nearbyAvatars = nearbyRadar.normalized().avatars
    val normRoutines = routines.normalized()
    val normOffers = pendingOffers.normalized()
    val normOutfits = savedOutfits.normalized()
    val normLocalChat = localChat.normalized()
    val normGestures = activeGestures.normalized()
    val freshness = evaluateWearSnapshotFreshness(norm.updatedAtMs, nowMs)
    val isEmptySnapshot = !norm.connected && freshness.tier == WearSnapshotFreshnessTier.EMPTY
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()
    val contentPadding = WearSpacingTokens.rememberScreenContentPadding()

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.CONTROLS_LIST),
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(WearSpacingTokens.ListItemSpacing),
    ) {
        if (!norm.connected) {
            item {
                WearOfflineBanner(
                    transformation = SurfaceTransformation(transformationSpec),
                    modifier = Modifier
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.OVERVIEW_OFFLINE_BANNER),
                )
            }
        }

        item {
            val statusLabel = when {
                !norm.connected -> stringResource(R.string.wear_presence_offline)
                norm.presenceStatus == PresenceStatus.AWAY -> stringResource(R.string.wear_presence_away)
                norm.presenceStatus == PresenceStatus.BUSY -> stringResource(R.string.wear_presence_busy)
                else -> stringResource(R.string.wear_presence_online)
            }
            val statusColor = palette.statusColor(norm.connected, norm.presenceStatus)
            val regionTitle = when {
                norm.connected ->
                    norm.regionName?.let { isolateWearDynamicName(it) }
                        ?: stringResource(R.string.wear_region_unknown)

                isEmptySnapshot -> stringResource(R.string.wear_overview_empty_headline)

                else -> stringResource(R.string.wear_presence_offline)
            }

            WearAudioTitleCard(
                onClick = { onCommand(WearCommand.RequestSync) },
                enabled = !isSending,
                colors = CardDefaults.cardColors(
                    containerColor = palette.cardSurface,
                    contentColor = palette.textSecondary,
                    titleColor = palette.textPrimary,
                    timeColor = statusColor,
                ),
                transformation = SurfaceTransformation(transformationSpec),
                title = {
                    Text(
                        text = regionTitle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                time = {
                    Text(
                        text = statusLabel,
                        color = statusColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(WearCompanionTestTags.STATUS_BADGE),
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.REGION_CARD),
            ) {
                when {
                    norm.connected -> {
                        val friendsText = pluralStringResource(
                            R.plurals.wear_friends_count,
                            norm.onlineFriendsCount,
                            norm.onlineFriendsCount,
                        )
                        val summary = if (norm.unreadImCount > 0) {
                            val imText = pluralStringResource(
                                R.plurals.wear_unread_im_count,
                                norm.unreadImCount,
                                norm.unreadImCount,
                            )
                            "$friendsText · $imText"
                        } else {
                            friendsText
                        }
                        Text(
                            text = summary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    isEmptySnapshot -> {
                        Text(
                            text = stringResource(R.string.wear_overview_empty_body),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    else -> {
                        Text(
                            text = stringResource(R.string.wear_status_disconnected_hint),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (freshness.tier != WearSnapshotFreshnessTier.EMPTY) {
            item {
                WearSnapshotFreshnessBadge(
                    freshness = freshness,
                    transformation = SurfaceTransformation(transformationSpec),
                    modifier = Modifier
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.SNAPSHOT_FRESHNESS_BADGE),
                )
            }
        }

        if (commandFeedback != null) {
            item {
                WearCommandFeedbackBanner(
                    feedback = commandFeedback,
                    onRetry = onCommand,
                    modifier = Modifier.transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                )
            }
        }

        if (norm.connected) {
            item(key = WearCompanionTestTags.SECTION_PRESENCE_VOICE) {
                ListHeader(
                    modifier = Modifier
                        .padding(top = WearSpacingTokens.SectionHeaderTopSpacing)
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.SECTION_PRESENCE_VOICE),
                    transformation = SurfaceTransformation(transformationSpec),
                ) {
                    Text(
                        text = stringResource(R.string.wear_section_presence_voice),
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            item {
                val voiceLabel = when {
                    !norm.voiceActive -> stringResource(R.string.wear_voice_off)
                    norm.voiceMuted -> stringResource(R.string.wear_voice_muted)
                    else -> stringResource(R.string.wear_voice_live)
                }
                val voiceSecondary = when {
                    inFlightCommand == WearCommand.ToggleVoiceMute ->
                        stringResource(R.string.wear_command_sending)

                    !norm.voiceActive -> null

                    norm.voiceMuted -> stringResource(R.string.wear_action_unmute)

                    else -> stringResource(R.string.wear_action_mute)
                }
                val voiceColors = when {
                    !norm.voiceActive -> ButtonDefaults.filledTonalButtonColors()

                    norm.voiceMuted -> ButtonDefaults.buttonColors(
                        containerColor = palette.voiceMuted,
                        contentColor = palette.onVoiceMuted,
                        secondaryContentColor = palette.onVoiceMuted,
                    )

                    else -> ButtonDefaults.buttonColors(
                        containerColor = palette.voiceLive,
                        contentColor = palette.onVoiceLive,
                        secondaryContentColor = palette.onVoiceLive,
                    )
                }
                val voiceIconRes = if (norm.voiceActive && !norm.voiceMuted) {
                    R.drawable.ic_wear_voice_mic
                } else {
                    R.drawable.ic_wear_voice_mic_off
                }
                WearAudioButton(
                    onClick = { onCommand(WearCommand.ToggleVoiceMute) },
                    enabled = norm.voiceActive && !isSending,
                    colors = voiceColors,
                    icon = { WearChipLeadingIcon(voiceIconRes, "voice_mute") },
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = voiceLabel,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = voiceSecondary?.let { hint ->
                        {
                            Text(
                                text = hint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.VOICE_MUTE_CHIP),
                )
            }

            item {
                val isAway = norm.presenceStatus == PresenceStatus.AWAY
                val awayTarget = if (isAway) PresenceStatus.ONLINE else PresenceStatus.AWAY
                val awayCommand = WearCommand.SetPresence(awayTarget)
                val awaySecondary = if (inFlightCommand == awayCommand) {
                    stringResource(R.string.wear_command_sending)
                } else {
                    null
                }
                WearAudioButton(
                    onClick = { onCommand(awayCommand) },
                    enabled = !isSending,
                    colors = if (isAway) {
                        ButtonDefaults.buttonColors(
                            containerColor = palette.away,
                            contentColor = palette.onAway,
                            secondaryContentColor = palette.onAway,
                        )
                    } else {
                        ButtonDefaults.filledTonalButtonColors()
                    },
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_presence_away, "presence_away") },
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = if (isAway) {
                                stringResource(R.string.wear_action_online)
                            } else {
                                stringResource(R.string.wear_action_away)
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = awaySecondary?.let { hint ->
                        {
                            Text(
                                text = hint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.AWAY_CHIP),
                )
            }

            item {
                val isBusy = norm.presenceStatus == PresenceStatus.BUSY
                val busyTarget = if (isBusy) PresenceStatus.ONLINE else PresenceStatus.BUSY
                val busyCommand = WearCommand.SetPresence(busyTarget)
                val busySecondary = if (inFlightCommand == busyCommand) {
                    stringResource(R.string.wear_command_sending)
                } else {
                    null
                }
                WearAudioButton(
                    onClick = { onCommand(busyCommand) },
                    enabled = !isSending,
                    colors = if (isBusy) {
                        ButtonDefaults.buttonColors(
                            containerColor = palette.busy,
                            contentColor = palette.onBusy,
                            secondaryContentColor = palette.onBusy,
                        )
                    } else {
                        ButtonDefaults.filledTonalButtonColors()
                    },
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_presence_busy, "presence_busy") },
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = if (isBusy) {
                                stringResource(R.string.wear_action_online)
                            } else {
                                stringResource(R.string.wear_action_busy)
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = busySecondary?.let { hint ->
                        {
                            Text(
                                text = hint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.BUSY_CHIP),
                )
            }

            item(key = WearCompanionTestTags.SECTION_COMPANION) {
                ListHeader(
                    modifier = Modifier
                        .padding(top = WearSpacingTokens.SectionHeaderTopSpacing)
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.SECTION_COMPANION),
                    transformation = SurfaceTransformation(transformationSpec),
                ) {
                    Text(
                        text = stringResource(R.string.wear_section_companion),
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            item {
                val unreadCount = unreadThreads.sumOf { it.unreadCount }.coerceAtLeast(norm.unreadImCount)
                val imSummary = if (unreadCount > 0) {
                    pluralStringResource(R.plurals.wear_nav_im_unread_summary, unreadCount, unreadCount)
                } else {
                    null
                }
                WearAudioButton(
                    onClick = { onNavigate(WearDestination.IM) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_chat, "nav_im") },
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_im_reply),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = imSummary?.let { summary ->
                        {
                            Text(
                                text = summary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.NAV_IM_CHIP),
                )
            }

            item {
                val offersCount = normOffers.totalCount
                val offersSummary = if (offersCount > 0) {
                    pluralStringResource(R.plurals.wear_nav_offers_count_summary, offersCount, offersCount)
                } else {
                    null
                }
                WearAudioButton(
                    onClick = { onNavigate(WearDestination.OFFERS) },
                    colors = if (offersCount > 0) {
                        ButtonDefaults.buttonColors(
                            containerColor = palette.away,
                            contentColor = palette.onAway,
                            secondaryContentColor = palette.onAway,
                        )
                    } else {
                        ButtonDefaults.filledTonalButtonColors()
                    },
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_offers, "nav_offers") },
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_offers),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = offersSummary?.let { summary ->
                        {
                            Text(
                                text = summary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.NAV_OFFERS_CHIP),
                )
            }

            item {
                val radarSummary = if (nearbyAvatars.isNotEmpty()) {
                    pluralStringResource(
                        R.plurals.wear_nav_radar_count_summary,
                        nearbyAvatars.size,
                        nearbyAvatars.size,
                    )
                } else {
                    null
                }
                WearAudioButton(
                    onClick = { onNavigate(WearDestination.RADAR) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_radar, "nav_radar") },
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_radar),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = radarSummary?.let { summary ->
                        {
                            Text(
                                text = summary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.NAV_RADAR_CHIP),
                )
            }

            item {
                val routinesSummary = when {
                    normRoutines.runState == WearRoutineRunState.RUNNING ->
                        stringResource(
                            R.string.wear_routines_running,
                            normRoutines.stepIndex.coerceAtLeast(1),
                            normRoutines.totalSteps.coerceAtLeast(1),
                        )

                    normRoutines.routines.isNotEmpty() ->
                        pluralStringResource(
                            R.plurals.wear_nav_routines_count_summary,
                            normRoutines.routines.size,
                            normRoutines.routines.size,
                        )

                    else -> null
                }
                WearAudioButton(
                    onClick = { onNavigate(WearDestination.ROUTINES) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_routines, "nav_routines") },
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_routines),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = routinesSummary?.let { summary ->
                        {
                            Text(
                                text = summary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.NAV_ROUTINES_CHIP),
                )
            }

            item {
                val activeOutfitTitle = normOutfits.activeOutfitTitle
                val outfitsSummary = when {
                    activeOutfitTitle != null ->
                        isolateWearDynamicName(activeOutfitTitle)

                    normOutfits.outfits.isNotEmpty() ->
                        pluralStringResource(
                            R.plurals.wear_nav_outfits_count_summary,
                            normOutfits.outfits.size,
                            normOutfits.outfits.size,
                        )

                    else -> null
                }
                WearAudioButton(
                    onClick = { onNavigate(WearDestination.OUTFITS) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_outfits, "nav_outfits") },
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_outfits),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = outfitsSummary?.let { summary ->
                        {
                            Text(
                                text = summary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.NAV_OUTFITS_CHIP),
                )
            }

            item {
                WearAudioButton(
                    onClick = { onNavigate(WearDestination.CAMERA) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_camera, "nav_camera") },
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_camera),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.NAV_CAMERA_CHIP),
                )
            }

            item {
                val localChatCount = normLocalChat.messages.size
                val localChatSummary = if (localChatCount > 0) {
                    pluralStringResource(
                        R.plurals.wear_nav_local_chat_count_summary,
                        localChatCount,
                        localChatCount,
                    )
                } else {
                    null
                }
                WearAudioButton(
                    onClick = { onNavigate(WearDestination.LOCAL_CHAT) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_chat, "nav_local_chat") },
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_local_chat),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = localChatSummary?.let { summary ->
                        {
                            Text(
                                text = summary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.NAV_LOCAL_CHAT_CHIP),
                )
            }

            item {
                val gesturesCount = normGestures.gestures.size
                val emotesSummary = if (gesturesCount > 0) {
                    pluralStringResource(
                        R.plurals.wear_nav_emotes_count_summary,
                        gesturesCount,
                        gesturesCount,
                    )
                } else {
                    null
                }
                WearAudioButton(
                    onClick = { onNavigate(WearDestination.EMOTES) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    icon = { WearChipLeadingIcon(R.drawable.ic_wear_emotes, "nav_emotes") },
                    transformation = SurfaceTransformation(transformationSpec),
                    audioCue = null,
                    label = {
                        Text(
                            text = stringResource(R.string.wear_nav_emotes),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = emotesSummary?.let { summary ->
                        {
                            Text(
                                text = summary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.NAV_EMOTES_CHIP),
                )
            }
        }

        item(key = WearCompanionTestTags.SECTION_SAFETY_WATCH) {
            ListHeader(
                modifier = Modifier
                    .padding(top = WearSpacingTokens.SectionHeaderTopSpacing)
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.SECTION_SAFETY_WATCH),
                transformation = SurfaceTransformation(transformationSpec),
            ) {
                Text(
                    text = stringResource(R.string.wear_section_safety_watch),
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (norm.connected) {
            item {
                WearOverviewTeleportHomeChip(
                    inFlightCommand = inFlightCommand,
                    isSending = isSending,
                    onRequestTeleportHome = onRequestTeleportHome,
                    transformation = SurfaceTransformation(transformationSpec),
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.TELEPORT_HOME_CHIP),
                )
            }
        } else {
            item {
                WearOverviewSyncChip(
                    inFlightCommand = inFlightCommand,
                    isSending = isSending,
                    onCommand = onCommand,
                    transformation = SurfaceTransformation(transformationSpec),
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.SYNC_CHIP),
                )
            }
        }

        item {
            WearOverviewLocalAudioMuteChip(
                localUiAudioMuted = localUiAudioMuted,
                uiSoundsEnabled = norm.uiSoundsEnabled,
                onToggleLocalUiAudioMuted = onToggleLocalUiAudioMuted,
                transformation = SurfaceTransformation(transformationSpec),
                modifier = Modifier
                    .fillMaxWidth()
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP),
            )
        }

        item {
            WearOverviewOffWristAwayChip(
                offWristSensorAvailable = offWristSensorAvailable,
                offWristAwayEnabled = offWristAwayEnabled,
                onToggleOffWristAway = onToggleOffWristAway,
                transformation = SurfaceTransformation(transformationSpec),
                modifier = Modifier
                    .fillMaxWidth()
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.OFF_WRIST_AWAY_CHIP),
            )
        }
    }
}

@Composable
private fun WearOverviewTeleportHomeChip(
    inFlightCommand: WearCommand?,
    isSending: Boolean,
    onRequestTeleportHome: () -> Unit,
    transformation: SurfaceTransformation,
    modifier: Modifier = Modifier,
) {
    val palette = LocalWearStatusColors.current
    val tpSecondary = if (inFlightCommand == WearCommand.TeleportHome) {
        stringResource(R.string.wear_command_sending)
    } else {
        null
    }
    WearAudioButton(
        onClick = onRequestTeleportHome,
        enabled = !isSending,
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.danger,
            contentColor = palette.onDanger,
            secondaryContentColor = palette.onDanger,
        ),
        icon = { WearChipLeadingIcon(R.drawable.ic_wear_home, "teleport_home") },
        transformation = transformation,
        audioCue = null,
        label = {
            Text(
                text = stringResource(R.string.wear_action_teleport_home),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = tpSecondary?.let { hint ->
            {
                Text(
                    text = hint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun WearOverviewSyncChip(
    inFlightCommand: WearCommand?,
    isSending: Boolean,
    onCommand: (WearCommand) -> Unit,
    transformation: SurfaceTransformation,
    modifier: Modifier = Modifier,
) {
    val syncSecondary = if (inFlightCommand == WearCommand.RequestSync) {
        stringResource(R.string.wear_command_sending)
    } else {
        null
    }
    WearAudioButton(
        onClick = { onCommand(WearCommand.RequestSync) },
        enabled = !isSending,
        colors = ButtonDefaults.buttonColors(),
        icon = { WearChipLeadingIcon(R.drawable.ic_wear_sync, "sync_phone") },
        transformation = transformation,
        label = {
            Text(
                text = stringResource(R.string.wear_action_sync),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = syncSecondary?.let { hint ->
            {
                Text(
                    text = hint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun WearOverviewLocalAudioMuteChip(
    localUiAudioMuted: Boolean,
    uiSoundsEnabled: Boolean,
    onToggleLocalUiAudioMuted: (Boolean) -> Unit,
    transformation: SurfaceTransformation,
    modifier: Modifier = Modifier,
) {
    val palette = LocalWearStatusColors.current
    val soundLabel = if (localUiAudioMuted) {
        stringResource(R.string.wear_audio_sounds_muted)
    } else {
        stringResource(R.string.wear_audio_sounds_on)
    }
    val soundSecondary = when {
        localUiAudioMuted -> stringResource(R.string.wear_audio_tap_to_unmute)
        !uiSoundsEnabled -> stringResource(R.string.wear_audio_phone_muted)
        else -> stringResource(R.string.wear_audio_tap_to_mute)
    }
    val soundColors = if (localUiAudioMuted) {
        ButtonDefaults.buttonColors(
            containerColor = palette.voiceMuted,
            contentColor = palette.onVoiceMuted,
            secondaryContentColor = palette.onVoiceMuted,
        )
    } else {
        ButtonDefaults.filledTonalButtonColors()
    }
    val soundIconRes = if (localUiAudioMuted) {
        R.drawable.ic_wear_volume_off
    } else {
        R.drawable.ic_wear_volume_on
    }
    WearAudioButton(
        onClick = { onToggleLocalUiAudioMuted(!localUiAudioMuted) },
        colors = soundColors,
        icon = { WearChipLeadingIcon(soundIconRes, "watch_audio") },
        transformation = transformation,
        audioCue = null,
        label = {
            Text(
                text = soundLabel,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = {
            Text(
                text = soundSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier,
    )
}

@Composable
private fun WearOverviewOffWristAwayChip(
    offWristSensorAvailable: Boolean,
    offWristAwayEnabled: Boolean,
    onToggleOffWristAway: (Boolean) -> Unit,
    transformation: SurfaceTransformation,
    modifier: Modifier = Modifier,
) {
    val palette = LocalWearStatusColors.current
    val offWristLabel = when {
        !offWristSensorAvailable -> stringResource(R.string.wear_off_wrist_away_unavailable)
        offWristAwayEnabled -> stringResource(R.string.wear_off_wrist_away_on)
        else -> stringResource(R.string.wear_off_wrist_away_off)
    }
    val offWristSecondary = when {
        !offWristSensorAvailable -> stringResource(R.string.wear_off_wrist_away_no_sensor_hint)
        offWristAwayEnabled -> stringResource(R.string.wear_off_wrist_away_tap_to_disable)
        else -> stringResource(R.string.wear_off_wrist_away_tap_to_enable)
    }
    val offWristColors = if (offWristSensorAvailable && offWristAwayEnabled) {
        ButtonDefaults.buttonColors(
            containerColor = palette.away,
            contentColor = palette.onAway,
            secondaryContentColor = palette.onAway,
        )
    } else {
        ButtonDefaults.filledTonalButtonColors()
    }
    WearAudioButton(
        onClick = { onToggleOffWristAway(!offWristAwayEnabled) },
        enabled = offWristSensorAvailable,
        colors = offWristColors,
        icon = { WearChipLeadingIcon(R.drawable.ic_wear_watch, "off_wrist_away") },
        transformation = transformation,
        label = {
            Text(
                text = offWristLabel,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = {
            Text(
                text = offWristSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier,
    )
}
