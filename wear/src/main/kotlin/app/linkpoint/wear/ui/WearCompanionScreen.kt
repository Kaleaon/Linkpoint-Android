package app.linkpoint.wear.ui

import android.net.Uri
import android.util.Log
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeSource
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.wear.R
import app.linkpoint.wear.data.WearCommandFailureReason
import app.linkpoint.wear.data.WearCommandResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class WearDestination {
    OVERVIEW,
    LOCAL_CHAT,
    EMOTES,
    IM,
    RADAR,
    ROUTINES,
    CAMERA,
    OFFERS,
    OUTFITS,
}

object WearCompanionTestTags {
    const val CONTROLS_LIST = "wear_controls_list"
    const val REGION_CARD = "wear_region_card"
    const val STATUS_BADGE = "wear_status_badge"
    const val OVERVIEW_OFFLINE_BANNER = "wear_overview_offline_banner"
    const val SNAPSHOT_FRESHNESS_BADGE = "wear_snapshot_freshness_badge"
    const val COMMAND_FEEDBACK_BANNER = "wear_command_feedback_banner"
    const val COMMAND_RETRY_CHIP = "wear_command_retry_chip"
    const val VOICE_MUTE_CHIP = "wear_voice_mute_chip"
    const val AWAY_CHIP = "wear_away_chip"
    const val BUSY_CHIP = "wear_busy_chip"
    const val TELEPORT_HOME_CHIP = "wear_teleport_home_chip"
    const val SYNC_CHIP = "wear_sync_chip"
    const val LOCAL_AUDIO_MUTE_CHIP = "wear_local_audio_mute_chip"
    const val OFF_WRIST_AWAY_CHIP = "wear_off_wrist_away_chip"
    const val TELEPORT_CONFIRM_DIALOG = "wear_teleport_confirm_dialog"
    const val TELEPORT_CONFIRM_YES = "wear_teleport_confirm_yes"
    const val TELEPORT_CONFIRM_CANCEL = "wear_teleport_confirm_cancel"

    const val NAV_LOCAL_CHAT_CHIP = "wear_nav_local_chat_chip"
    const val NAV_EMOTES_CHIP = "wear_nav_emotes_chip"
    const val NAV_IM_CHIP = "wear_nav_im_chip"
    const val NAV_RADAR_CHIP = "wear_nav_radar_chip"
    const val NAV_ROUTINES_CHIP = "wear_nav_routines_chip"
    const val NAV_CAMERA_CHIP = "wear_nav_camera_chip"
    const val NAV_OFFERS_CHIP = "wear_nav_offers_chip"
    const val NAV_OUTFITS_CHIP = "wear_nav_outfits_chip"
    const val BACK_CHIP = "wear_back_chip"

    const val SECTION_PRESENCE_VOICE = "wear_section_presence_voice"
    const val SECTION_COMPANION = "wear_section_companion"
    const val SECTION_SAFETY_WATCH = "wear_section_safety_watch"
    const val RULE_RAIL_HEADER_DIVIDER_PREFIX = "wear_rule_rail_divider_"
    const val LCARS_HEADER_ACCENT_BAR_PREFIX = "wear_lcars_accent_bar_"
    const val CHIP_ICON_PREFIX = "wear_chip_icon_"

    const val IM_LIST = "wear_im_list"
    const val IM_OFFLINE_BANNER = "wear_im_offline_banner"
    const val IM_THREAD_OFFLINE_BANNER = "wear_im_thread_offline_banner"
    const val IM_EMPTY_TEXT = "wear_im_empty_text"
    const val IM_THREAD_PREFIX = "wear_im_thread_"
    const val IM_THREAD_PREVIEW_CARD = "wear_im_thread_preview_card"
    const val IM_DICTATE_CHIP = "wear_im_dictate_chip"
    const val IM_DICTATE_UNAVAILABLE_TEXT = "wear_im_dictate_unavailable_text"
    const val IM_MARK_READ_CHIP = "wear_im_mark_read_chip"
    const val IM_CANNED_CHIP_PREFIX = "wear_im_canned_"

    const val RADAR_LIST = "wear_radar_list"
    const val RADAR_OFFLINE_BANNER = "wear_radar_offline_banner"
    const val RADAR_EMPTY_TEXT = "wear_radar_empty_text"
    const val RADAR_ITEM_PREFIX = "wear_radar_item_"
    const val RADAR_ACTION_SHEET = "wear_radar_action_sheet"
    const val RADAR_OFFER_TELEPORT_CHIP = "wear_radar_offer_teleport_chip"
    const val RADAR_SEND_IM_CHIP = "wear_radar_send_im_chip"
    const val RADAR_ACTION_CANCEL_CHIP = "wear_radar_action_cancel_chip"

    const val ROUTINES_LIST = "wear_routines_list"
    const val ROUTINES_OFFLINE_BANNER = "wear_routines_offline_banner"
    const val ROUTINES_STATUS_CARD = "wear_routines_status_card"
    const val ROUTINES_STOP_CHIP = "wear_routines_stop_chip"
    const val ROUTINES_EMPTY_TEXT = "wear_routines_empty_text"
    const val ROUTINE_ITEM_PREFIX = "wear_routine_item_"

    const val CAMERA_LIST = "wear_camera_list"
    const val CAMERA_OFFLINE_BANNER = "wear_camera_offline_banner"
    const val CAMERA_STATUS_CARD = "wear_camera_status_card"
    const val CAMERA_ACTIVE_PRESET_TEXT = "wear_camera_active_preset_text"
    const val CAMERA_SHUTTER_CHIP = "wear_camera_shutter_chip"
    const val CAMERA_CYCLE_PRESET_CHIP = "wear_camera_cycle_preset_chip"
    const val CAMERA_TIMER_CHIP = "wear_camera_timer_chip"

    const val OFFERS_LIST = "wear_offers_list"
    const val OFFERS_EMPTY_TEXT = "wear_offers_empty_text"
    const val OFFERS_OFFLINE_TEXT = "wear_offers_offline_text"
    const val OFFER_ITEM_PREFIX = "wear_offer_item_"
    const val OFFER_ACCEPT_PREFIX = "wear_offer_accept_"
    const val OFFER_DECLINE_PREFIX = "wear_offer_decline_"
    const val OFFER_CONFIRM_DIALOG = "wear_offer_confirm_dialog"
    const val OFFER_CONFIRM_YES = "wear_offer_confirm_yes"
    const val OFFER_CONFIRM_CANCEL = "wear_offer_confirm_cancel"

    const val OUTFITS_LIST = "wear_outfits_list"
    const val OUTFITS_ACTIVE_CARD = "wear_outfits_active_card"
    const val OUTFITS_STATUS_CARD = "wear_outfits_status_card"
    const val OUTFITS_EMPTY_TEXT = "wear_outfits_empty_text"
    const val OUTFITS_OFFLINE_TEXT = "wear_outfits_offline_text"
    const val OUTFIT_ITEM_PREFIX = "wear_outfit_item_"

    const val LOCAL_CHAT_LIST = "wear_local_chat_list"
    const val LOCAL_CHAT_REGION_TEXT = "wear_local_chat_region_text"
    const val LOCAL_CHAT_DICTATE_CHIP = "wear_local_chat_dictate_chip"
    const val LOCAL_CHAT_DICTATE_UNAVAILABLE_TEXT = "wear_local_chat_dictate_unavailable_text"
    const val LOCAL_CHAT_MODE_CHIP = "wear_local_chat_mode_chip"
    const val LOCAL_CHAT_EMPTY_TEXT = "wear_local_chat_empty_text"
    const val LOCAL_CHAT_OFFLINE_TEXT = "wear_local_chat_offline_text"
    const val LOCAL_CHAT_MESSAGE_PREFIX = "wear_local_chat_message_"
    const val LOCAL_CHAT_QUICK_PREFIX = "wear_local_chat_quick_"
    const val LOCAL_CHAT_EMOTES_CHIP = "wear_local_chat_emotes_chip"

    const val EMOTES_LIST = "wear_emotes_list"
    const val EMOTES_OFFLINE_TEXT = "wear_emotes_offline_text"
    const val EMOTES_EMPTY_GESTURES_TEXT = "wear_emotes_empty_gestures_text"
    const val EMOTE_GESTURE_PREFIX = "wear_emote_gesture_"
    const val EMOTE_BUILTIN_PREFIX = "wear_emote_builtin_"
    const val EMOTES_AUTO_AWAY_PILL = "wear_emotes_auto_away_pill"
}

private const val SENT_FEEDBACK_DURATION_MS = 2_500L
private const val IM_THREAD_ARG_PEER_ID = "peerId"
private const val IM_THREAD_ARG_PEER_NAME = "peerName"
private const val IM_THREAD_ROUTE_PATTERN =
    "im/thread/{$IM_THREAD_ARG_PEER_ID}?$IM_THREAD_ARG_PEER_NAME={$IM_THREAD_ARG_PEER_NAME}"

private fun WearDestination.toRoute(): String = when (this) {
    WearDestination.OVERVIEW -> "overview"
    WearDestination.LOCAL_CHAT -> "local_chat"
    WearDestination.EMOTES -> "emotes"
    WearDestination.IM -> "im"
    WearDestination.RADAR -> "radar"
    WearDestination.ROUTINES -> "routines"
    WearDestination.CAMERA -> "camera"
    WearDestination.OFFERS -> "offers"
    WearDestination.OUTFITS -> "outfits"
}

private fun imThreadRoute(peerId: String, peerName: String? = null): String {
    val encodedId = Uri.encode(peerId)
    val cleanName = peerName?.trim()?.takeIf { it.isNotEmpty() }
    return if (cleanName != null) {
        "im/thread/$encodedId?$IM_THREAD_ARG_PEER_NAME=${Uri.encode(cleanName)}"
    } else {
        "im/thread/$encodedId"
    }
}

@Composable
private fun WearDestinationScaffold(
    commandFeedback: WearCommandFeedback?,
    content: @Composable (TransformingLazyColumnState) -> Unit,
) {
    val listState = rememberTransformingLazyColumnState()
    LaunchedEffect(commandFeedback) {
        if (commandFeedback is WearCommandFeedback.Failed) {
            listState.animateScrollToItem(1)
        }
    }
    ScreenScaffold(
        scrollState = listState,
        scrollIndicator = { ScrollIndicator(state = listState) },
    ) {
        content(listState)
    }
}

internal sealed interface WearCommandFeedback {
    data class Sending(val command: WearCommand) : WearCommandFeedback

    data class Sent(val command: WearCommand) : WearCommandFeedback

    data class Failed(
        val command: WearCommand,
        val result: WearCommandResult,
    ) : WearCommandFeedback
}

@Composable
internal fun WearCommandFeedbackBanner(
    feedback: WearCommandFeedback?,
    onRetry: (WearCommand) -> Unit,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val palette = LocalWearStatusColors.current
    when (feedback) {
        is WearCommandFeedback.Sending -> {
            Text(
                text = stringResource(R.string.wear_command_sending),
                color = palette.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER),
            )
        }

        is WearCommandFeedback.Sent -> {
            Text(
                text = stringResource(R.string.wear_command_sent),
                color = palette.online,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER),
            )
        }

        is WearCommandFeedback.Failed -> {
            val errorText = when (feedback.result) {
                WearCommandResult.NoConnectedPhone ->
                    stringResource(R.string.wear_command_error_no_phone)

                WearCommandResult.Sent,
                is WearCommandResult.Failed,
                -> stringResource(R.string.wear_command_error_failed)
            }
            WearAudioButton(
                onClick = { onRetry(feedback.command) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.danger,
                    contentColor = palette.onDanger,
                    secondaryContentColor = palette.onDanger,
                ),
                transformation = transformation,
                label = {
                    Text(
                        text = errorText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                secondaryLabel = {
                    Text(
                        text = stringResource(R.string.wear_command_tap_to_retry),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Assertive }
                    .testTag(WearCompanionTestTags.COMMAND_RETRY_CHIP),
            )
        }

        null -> Unit
    }
}

/**
 * Wear Compose interactive companion screen supporting both round and square watch viewports.
 *
 * Hosts the presence overview and quick-controls plus interactive views for unread IM quick-reply,
 * nearby avatar radar, Quick Routines execution, and remote 3D camera shutter.
 */
@Composable
fun WearCompanionScreen(
    snapshot: WearPresenceSnapshot,
    onCommand: suspend (WearCommand) -> WearCommandResult,
    modifier: Modifier = Modifier,
    unreadIms: WearImUnreadSnapshot = WearImUnreadSnapshot.EMPTY,
    nearbyRadar: WearRadarSnapshot = WearRadarSnapshot.EMPTY,
    routines: WearRoutinesSnapshot = WearRoutinesSnapshot.EMPTY,
    cameraStatus: WearCameraStatusSnapshot = WearCameraStatusSnapshot.IDLE,
    pendingOffers: WearOffersSnapshot = WearOffersSnapshot.EMPTY,
    savedOutfits: WearOutfitsSnapshot = WearOutfitsSnapshot.EMPTY,
    localChat: WearLocalChatSnapshot = WearLocalChatSnapshot.EMPTY,
    activeGestures: WearGesturesSnapshot = WearGesturesSnapshot.EMPTY,
    localUiAudioMuted: Boolean = false,
    onToggleLocalUiAudioMuted: (Boolean) -> Unit = {},
    offWristAwayEnabled: Boolean = false,
    offWristSensorAvailable: Boolean = true,
    onToggleOffWristAway: (Boolean) -> Unit = {},
    initialDestination: WearDestination = WearDestination.OVERVIEW,
    externalRouteRequestSeq: Int = 0,
    nowMs: Long = System.currentTimeMillis(),
    timeTextOverride: String? = null,
) {
    val norm = snapshot.normalized()
    val navController = rememberSwipeDismissableNavController()
    val performAudio = rememberWearUiAudioFeedback()
    val latestPerformAudio by rememberUpdatedState(performAudio)
    val latestLocalUiAudioMuted by rememberUpdatedState(localUiAudioMuted)
    val latestOnToggleLocalUiAudioMuted by rememberUpdatedState(onToggleLocalUiAudioMuted)
    val latestRoutines by rememberUpdatedState(routines)
    val latestCameraStatus by rememberUpdatedState(cameraStatus)
    val latestSavedOutfits by rememberUpdatedState(savedOutfits)
    var appliedInitialDestination by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val emitFeedback = rememberWearFeedback()
    var showTeleportConfirm by rememberSaveable { mutableStateOf(false) }
    var commandFeedback by remember { mutableStateOf<WearCommandFeedback?>(null) }
    var pendingMuteToggleTarget by remember { mutableStateOf<Boolean?>(null) }

    val inFlightCommand = (commandFeedback as? WearCommandFeedback.Sending)?.command
    val isSending = inFlightCommand != null

    LaunchedEffect(localUiAudioMuted, pendingMuteToggleTarget) {
        if (pendingMuteToggleTarget != null && localUiAudioMuted == pendingMuteToggleTarget) {
            pendingMuteToggleTarget = null
            latestPerformAudio(WearUiAudioCue.CLICK)
        }
    }

    DisposableEffect(navController) {
        var lastRoute: String? = null
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            val route = destination.route
            if (lastRoute != null && route != lastRoute) {
                latestPerformAudio(WearUiAudioCue.NAVIGATION)
            }
            lastRoute = route
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose {
            navController.removeOnDestinationChangedListener(listener)
        }
    }

    LaunchedEffect(initialDestination) {
        if (!appliedInitialDestination && initialDestination != WearDestination.OVERVIEW) {
            appliedInitialDestination = true
            navController.navigate(initialDestination.toRoute()) {
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(externalRouteRequestSeq) {
        if (externalRouteRequestSeq > 0) {
            appliedInitialDestination = true
            if (initialDestination == WearDestination.OVERVIEW) {
                val _ = navController.popBackStack(
                    route = WearDestination.OVERVIEW.toRoute(),
                    inclusive = false,
                )
            } else {
                navController.navigate(initialDestination.toRoute()) {
                    popUpTo(WearDestination.OVERVIEW.toRoute()) {
                        inclusive = false
                    }
                    launchSingleTop = true
                }
            }
        }
    }

    fun dispatchCommand(command: WearCommand) {
        if (commandFeedback is WearCommandFeedback.Sending) return
        commandFeedback = WearCommandFeedback.Sending(command)
        val _ = scope.launch {
            val result = try {
                onCommand(command)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val _ = runCatching {
                    Log.w("WearCompanionScreen", "Wear command dispatch failed (${error::class.java.simpleName}): ${error.message}", error)
                }
                WearCommandResult.Failed(WearCommandFailureReason.UNEXPECTED)
            }
            commandFeedback = when (result) {
                WearCommandResult.Sent -> {
                    emitFeedback(WearFeedbackCue.SUCCESS)
                    WearCommandFeedback.Sent(command)
                }

                WearCommandResult.NoConnectedPhone,
                is WearCommandResult.Failed,
                -> {
                    emitFeedback(WearFeedbackCue.ERROR)
                    WearCommandFeedback.Failed(command, result)
                }
            }
        }
    }

    WearAccessibleAutoDismissEffect(
        key = commandFeedback,
        active = commandFeedback is WearCommandFeedback.Sent,
        baseTimeoutMs = SENT_FEEDBACK_DURATION_MS,
        containsIcons = false,
        containsText = true,
        containsControls = false,
    ) {
        commandFeedback = null
    }

    val feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)? =
        if (commandFeedback != null) {
            { bannerModifier, transformation ->
                WearCommandFeedbackBanner(
                    feedback = commandFeedback,
                    onRetry = ::dispatchCommand,
                    modifier = bannerModifier,
                    transformation = transformation,
                )
            }
        } else {
            null
        }

    LinkpointWearTheme(
        paletteKey = norm.paletteKey,
        layoutPackKey = norm.layoutPackKey,
        highContrast = norm.highContrast,
        colorVisionMode = norm.colorVisionMode,
    ) {
        val palette = LocalWearStatusColors.current
        AppScaffold(
            modifier = modifier.fillMaxSize(),
            timeText = {
                if (timeTextOverride != null) {
                    TimeText(
                        timeSource = object : TimeSource {
                            @Composable
                            override fun currentTime(): String = timeTextOverride
                        },
                    )
                } else {
                    TimeText()
                }
            },
        ) {
            SwipeDismissableNavHost(
                navController = navController,
                startDestination = WearDestination.OVERVIEW.toRoute(),
            ) {
                composable(WearDestination.OVERVIEW.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearOverviewScreen(
                            norm = norm,
                            unreadIms = unreadIms,
                            nearbyRadar = nearbyRadar,
                            routines = latestRoutines,
                            pendingOffers = pendingOffers,
                            savedOutfits = savedOutfits,
                            localChat = localChat,
                            activeGestures = activeGestures,
                            listState = listState,
                            commandFeedback = commandFeedback,
                            inFlightCommand = inFlightCommand,
                            isSending = isSending,
                            localUiAudioMuted = latestLocalUiAudioMuted,
                            onToggleLocalUiAudioMuted = { nextMuted ->
                                pendingMuteToggleTarget = nextMuted
                                latestOnToggleLocalUiAudioMuted(nextMuted)
                            },
                            offWristAwayEnabled = offWristAwayEnabled,
                            offWristSensorAvailable = offWristSensorAvailable,
                            onToggleOffWristAway = onToggleOffWristAway,
                            onCommand = ::dispatchCommand,
                            onNavigate = { target ->
                                navController.navigate(target.toRoute()) {
                                    launchSingleTop = true
                                }
                            },
                            onRequestTeleportHome = { showTeleportConfirm = true },
                            nowMs = nowMs,
                        )
                    }
                }

                composable(WearDestination.LOCAL_CHAT.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearLocalChatScreen(
                            isConnected = norm.connected,
                            regionName = norm.regionName,
                            localChatSnapshot = localChat,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onSendLocalChat = ::dispatchCommand,
                            onOpenEmotes = {
                                navController.navigate(WearDestination.EMOTES.toRoute()) {
                                    launchSingleTop = true
                                }
                            },
                        )
                    }
                }

                composable(WearDestination.EMOTES.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearEmotesScreen(
                            isConnected = norm.connected,
                            gesturesSnapshot = activeGestures,
                            offWristAwayEnabled = offWristAwayEnabled,
                            offWristSensorAvailable = offWristSensorAvailable,
                            onToggleOffWristAway = onToggleOffWristAway,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onTriggerGesture = ::dispatchCommand,
                            onSendEmoteChat = ::dispatchCommand,
                        )
                    }
                }

                composable(WearDestination.IM.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearImReplyScreen(
                            isConnected = norm.connected,
                            unreadIms = unreadIms,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onSelectThread = { peerId ->
                                navController.navigate(imThreadRoute(peerId)) {
                                    launchSingleTop = true
                                }
                            },
                        )
                    }
                }

                composable(
                    route = IM_THREAD_ROUTE_PATTERN,
                    arguments = listOf(
                        navArgument(IM_THREAD_ARG_PEER_ID) { type = NavType.StringType },
                        navArgument(IM_THREAD_ARG_PEER_NAME) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) { backStackEntry ->
                    val peerId = backStackEntry.arguments?.getString(IM_THREAD_ARG_PEER_ID).orEmpty()
                    val peerName = backStackEntry.arguments?.getString(IM_THREAD_ARG_PEER_NAME)
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearImThreadScreen(
                            isConnected = norm.connected,
                            peerId = peerId,
                            unreadIms = unreadIms,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onSendReply = ::dispatchCommand,
                            fallbackPeerName = peerName,
                            onMarkThreadRead = ::dispatchCommand,
                        )
                    }
                }

                composable(WearDestination.RADAR.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearRadarScreen(
                            isConnected = norm.connected,
                            radar = nearbyRadar,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onOfferTeleport = ::dispatchCommand,
                            onOpenIm = { peerId, peerName ->
                                navController.navigate(imThreadRoute(peerId = peerId, peerName = peerName)) {
                                    launchSingleTop = true
                                }
                            },
                        )
                    }
                }

                composable(WearDestination.ROUTINES.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearRoutinesScreen(
                            isConnected = norm.connected,
                            routinesSnapshot = latestRoutines,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onRunRoutine = ::dispatchCommand,
                            onStopRoutine = { dispatchCommand(WearCommand.StopQuickRoutine) },
                        )
                    }
                }

                composable(WearDestination.CAMERA.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearCameraScreen(
                            isConnected = norm.connected,
                            cameraStatus = latestCameraStatus,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onCapture = ::dispatchCommand,
                            onCyclePreset = { dispatchCommand(WearCommand.CycleCameraPreset) },
                        )
                    }
                }

                composable(WearDestination.OFFERS.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearOffersScreen(
                            isConnected = norm.connected,
                            offersSnapshot = pendingOffers,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onRespondToOffer = ::dispatchCommand,
                        )
                    }
                }

                composable(WearDestination.OUTFITS.toRoute()) {
                    WearDestinationScaffold(commandFeedback = commandFeedback) { listState ->
                        WearOutfitsScreen(
                            isConnected = norm.connected,
                            outfitsSnapshot = latestSavedOutfits,
                            listState = listState,
                            isSending = isSending,
                            feedbackBanner = feedbackBanner,
                            onWearOutfit = ::dispatchCommand,
                        )
                    }
                }
            }

            // ui-audio-quiet: WearAudioAlertDialog emits MODAL_DISMISS when visible transitions to false
            PredictiveBackHandler(enabled = showTeleportConfirm) { progressFlow ->
                try {
                    progressFlow.collect {}
                    showTeleportConfirm = false
                } catch (e: CancellationException) {
                    throw e
                }
            }

            WearAudioAlertDialog(
                visible = showTeleportConfirm,
                onDismissRequest = { showTeleportConfirm = false },
                modifier = Modifier.testTag(WearCompanionTestTags.TELEPORT_CONFIRM_DIALOG),
                title = {
                    Text(
                        text = stringResource(R.string.wear_teleport_confirm_title),
                        textAlign = TextAlign.Center,
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.wear_teleport_confirm_body),
                        textAlign = TextAlign.Center,
                    )
                },
            ) {
                item {
                    WearAudioCompactButton(
                        onClick = {
                            showTeleportConfirm = false
                            dispatchCommand(WearCommand.TeleportHome)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.danger,
                            contentColor = palette.onDanger,
                        ),
                        audioCue = null,
                        label = {
                            Text(
                                text = stringResource(R.string.wear_action_confirm_tp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(WearCompanionTestTags.TELEPORT_CONFIRM_YES),
                    )
                }
                item {
                    WearAudioCompactButton(
                        onClick = { showTeleportConfirm = false },
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        audioCue = null,
                        label = {
                            Text(
                                text = stringResource(R.string.wear_action_cancel),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(WearCompanionTestTags.TELEPORT_CONFIRM_CANCEL),
                    )
                }
            }
        }
    }
}
