package app.linkpoint.viewer.mediaaudio

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.CarModeMonitor
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RetiredNotificationChannelCleanupQueue
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.VoiceCallAcceptActivity
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.ui.SharedMediaLogic
import app.linkpoint.viewer.ui.SharedMediaWebViewClient
import app.linkpoint.viewer.ui.SharedMediaWebViewGuard
import app.linkpoint.viewer.ui.applySharedMediaWebViewMute
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.configureSharedMediaWebView
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Installs `:app`'s resource, Activity, service, haptic, and shared-media bindings into
 * [MediaAudioHostBridge] so `:media-audio` can execute without depending on `:app`.
 */
object AppMediaAudioHostBridge {
    private val resourceProvider = object : MediaAudioResourceProvider {
        override fun stringResId(key: MediaAudioStringKey): Int = when (key) {
            MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING -> R.string.auto_media_commute_briefing
            MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_EMPTY -> R.string.auto_media_commute_briefing_empty
            MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_PRIVACY_OFF -> R.string.auto_media_commute_briefing_privacy_off
            MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_PRIVACY_ON -> R.string.auto_media_commute_briefing_privacy_on
            MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_READING_REDACTED -> R.string.auto_media_commute_briefing_reading_redacted
            MediaAudioStringKey.AUTO_MEDIA_CURRENT_PARCEL -> R.string.auto_media_current_parcel
            MediaAudioStringKey.AUTO_MEDIA_CUSTOM_STREAM -> R.string.auto_media_custom_stream
            MediaAudioStringKey.AUTO_MEDIA_CUSTOM_STREAM_EMPTY -> R.string.auto_media_custom_stream_empty
            MediaAudioStringKey.AUTO_MEDIA_FAVORITES -> R.string.auto_media_favorites
            MediaAudioStringKey.AUTO_MEDIA_FAVORITES_EMPTY -> R.string.auto_media_favorites_empty
            MediaAudioStringKey.AUTO_MEDIA_PARCEL_MEDIA -> R.string.auto_media_parcel_media
            MediaAudioStringKey.AUTO_MEDIA_PARCEL_MUSIC -> R.string.auto_media_parcel_music
            MediaAudioStringKey.AUTO_MEDIA_ROOT_TITLE -> R.string.auto_media_root_title
            MediaAudioStringKey.MEDIA_DEFAULT_TITLE -> R.string.media_default_title
            MediaAudioStringKey.NOTIF_CHANNEL_EVENT_REMINDERS_DESC -> R.string.notif_channel_event_reminders_desc
            MediaAudioStringKey.NOTIF_CHANNEL_EVENT_REMINDERS_NAME -> R.string.notif_channel_event_reminders_name
            MediaAudioStringKey.NOTIF_CHANNEL_GROUP_CHAT_DESC -> R.string.notif_channel_group_chat_desc
            MediaAudioStringKey.NOTIF_CHANNEL_GROUP_CHAT_NAME -> R.string.notif_channel_group_chat_name
            MediaAudioStringKey.NOTIF_CHANNEL_INVENTORY_OFFERS_DESC -> R.string.notif_channel_inventory_offers_desc
            MediaAudioStringKey.NOTIF_CHANNEL_INVENTORY_OFFERS_NAME -> R.string.notif_channel_inventory_offers_name
            MediaAudioStringKey.NOTIF_CHANNEL_KEYWORD_ALERTS_DESC -> R.string.notif_channel_keyword_alerts_desc
            MediaAudioStringKey.NOTIF_CHANNEL_KEYWORD_ALERTS_NAME -> R.string.notif_channel_keyword_alerts_name
            MediaAudioStringKey.NOTIF_CHANNEL_LINDEN_SALES_DESC -> R.string.notif_channel_linden_sales_desc
            MediaAudioStringKey.NOTIF_CHANNEL_LINDEN_SALES_NAME -> R.string.notif_channel_linden_sales_name
            MediaAudioStringKey.NOTIF_CHANNEL_LOCAL_CHAT_DESC -> R.string.notif_channel_local_chat_desc
            MediaAudioStringKey.NOTIF_CHANNEL_LOCAL_CHAT_NAME -> R.string.notif_channel_local_chat_name
            MediaAudioStringKey.NOTIF_CHANNEL_MCP_APPROVALS_DESC -> R.string.notif_channel_mcp_approvals_desc
            MediaAudioStringKey.NOTIF_CHANNEL_MCP_APPROVALS_NAME -> R.string.notif_channel_mcp_approvals_name
            MediaAudioStringKey.NOTIF_CHANNEL_PRIVATE_IM_DESC -> R.string.notif_channel_private_im_desc
            MediaAudioStringKey.NOTIF_CHANNEL_PRIVATE_IM_NAME -> R.string.notif_channel_private_im_name
            MediaAudioStringKey.NOTIF_CHANNEL_RADAR_ALERTS_DESC -> R.string.notif_channel_radar_alerts_desc
            MediaAudioStringKey.NOTIF_CHANNEL_RADAR_ALERTS_NAME -> R.string.notif_channel_radar_alerts_name
            MediaAudioStringKey.NOTIF_CHANNEL_SCHEDULED_GROUP_NOTICES_DESC -> R.string.notif_channel_scheduled_group_notices_desc
            MediaAudioStringKey.NOTIF_CHANNEL_SCHEDULED_GROUP_NOTICES_NAME -> R.string.notif_channel_scheduled_group_notices_name
            MediaAudioStringKey.NOTIF_CHANNEL_VIP_FRIEND_IM_DESC -> R.string.notif_channel_vip_friend_im_desc
            MediaAudioStringKey.NOTIF_CHANNEL_VIP_FRIEND_IM_NAME -> R.string.notif_channel_vip_friend_im_name
            MediaAudioStringKey.NOTIF_CHANNEL_WORLD_ALERTS_DESC -> R.string.notif_channel_world_alerts_desc
            MediaAudioStringKey.NOTIF_CHANNEL_WORLD_ALERTS_NAME -> R.string.notif_channel_world_alerts_name
            MediaAudioStringKey.PRIVACY_SHIELD_REDACTED_SPOKEN_GROUP_CHAT -> R.string.privacy_shield_redacted_spoken_group_chat
            MediaAudioStringKey.PRIVACY_SHIELD_REDACTED_SPOKEN_LOCAL_CHAT -> R.string.privacy_shield_redacted_spoken_local_chat
            MediaAudioStringKey.PRIVACY_SHIELD_REDACTED_SPOKEN_RADAR_ALERT -> R.string.privacy_shield_redacted_spoken_radar_alert
            MediaAudioStringKey.PRIVACY_SHIELD_REDACTED_SPOKEN_SCRIPT_DIALOG -> R.string.privacy_shield_redacted_spoken_script_dialog
            MediaAudioStringKey.RADAR_ALERT_ANONYMOUS_RESIDENT -> R.string.radar_alert_anonymous_resident
            MediaAudioStringKey.RADAR_ALERT_ENTERED_CHAT_RANGE -> R.string.radar_alert_entered_chat_range
            MediaAudioStringKey.RADAR_ALERT_ENTERED_CHAT_RANGE_DIST -> R.string.radar_alert_entered_chat_range_dist
            MediaAudioStringKey.RADAR_ALERT_ENTERED_DRAW_DISTANCE -> R.string.radar_alert_entered_draw_distance
            MediaAudioStringKey.RADAR_ALERT_ENTERED_DRAW_DISTANCE_DIST -> R.string.radar_alert_entered_draw_distance_dist
            MediaAudioStringKey.RADAR_ALERT_ENTERED_REGION -> R.string.radar_alert_entered_region
            MediaAudioStringKey.RADAR_ALERT_LEFT_CHAT_RANGE -> R.string.radar_alert_left_chat_range
            MediaAudioStringKey.RADAR_ALERT_LEFT_CHAT_RANGE_DIST -> R.string.radar_alert_left_chat_range_dist
            MediaAudioStringKey.RADAR_ALERT_LEFT_DRAW_DISTANCE -> R.string.radar_alert_left_draw_distance
            MediaAudioStringKey.RADAR_ALERT_LEFT_DRAW_DISTANCE_DIST -> R.string.radar_alert_left_draw_distance_dist
            MediaAudioStringKey.RADAR_ALERT_LEFT_REGION -> R.string.radar_alert_left_region
            MediaAudioStringKey.RADAR_ALERT_NOTICE_TITLE -> R.string.radar_alert_notice_title
            MediaAudioStringKey.RADAR_ALERT_UNKNOWN_RESIDENT -> R.string.radar_alert_unknown_resident
            MediaAudioStringKey.RADAR_ALERT_WATCHLIST_ENTERED_CHAT_RANGE -> R.string.radar_alert_watchlist_entered_chat_range
            MediaAudioStringKey.RADAR_ALERT_WATCHLIST_ENTERED_CHAT_RANGE_DIST -> R.string.radar_alert_watchlist_entered_chat_range_dist
            MediaAudioStringKey.RADAR_ALERT_WATCHLIST_ENTERED_REGION -> R.string.radar_alert_watchlist_entered_region
            MediaAudioStringKey.RADAR_ALERT_WATCHLIST_TIER_BAN_ON_SIGHT -> R.string.radar_watchlist_tier_ban_on_sight
            MediaAudioStringKey.RADAR_ALERT_WATCHLIST_TIER_HOSTILE -> R.string.radar_watchlist_tier_hostile
            MediaAudioStringKey.RADAR_ALERT_WATCHLIST_TIER_WATCH -> R.string.radar_watchlist_tier_watch
            MediaAudioStringKey.RADAR_ALERT_WATCHLIST_TITLE -> R.string.radar_alert_watchlist_notice_title
            MediaAudioStringKey.RADAR_ALERT_YOUNG_AVATAR -> R.string.radar_alert_young_avatar
            MediaAudioStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_TRANSLATION_FAILED -> R.string.social_chat_translation_error_translation_failed
            MediaAudioStringKey.SOCIAL_VOICE_CALL_ACCEPT -> R.string.social_voice_call_accept
            MediaAudioStringKey.SOCIAL_VOICE_CALL_DECLINE -> R.string.social_voice_call_decline
            MediaAudioStringKey.SOCIAL_VOICE_CHAT_BAR_CHANNEL_SPATIAL -> R.string.social_voice_chat_bar_channel_spatial
            MediaAudioStringKey.SOUND_AUDIO_PROFILE_GLASS_AQUA -> R.string.sound_audio_profile_glass_aqua
            MediaAudioStringKey.SOUND_AUDIO_PROFILE_MINIMAL_EDITORIAL -> R.string.sound_audio_profile_minimal_editorial
            MediaAudioStringKey.SOUND_AUDIO_PROFILE_NEUTRAL -> R.string.sound_audio_profile_neutral
            MediaAudioStringKey.SOUND_AUDIO_PROFILE_RETRO_CONSOLE -> R.string.sound_audio_profile_retro_console
            MediaAudioStringKey.SOUND_AUDIO_PROFILE_TACTICAL_SCIFI -> R.string.sound_audio_profile_tactical_scifi
            MediaAudioStringKey.SPOKEN_READOUT_DIALOG_CHOICES_INLINE -> R.string.spoken_readout_dialog_choices_inline
            MediaAudioStringKey.SPOKEN_READOUT_DIALOG_DEFAULT_OBJECT -> R.string.spoken_readout_dialog_default_object
            MediaAudioStringKey.SPOKEN_READOUT_DIALOG_HEADER -> R.string.spoken_readout_dialog_header
            MediaAudioStringKey.SPOKEN_READOUT_DIALOG_TEXT_REPLY_REQUESTED -> R.string.spoken_readout_dialog_text_reply_requested
            MediaAudioStringKey.VOICE_ACTION_CALL_BACK -> R.string.voice_action_call_back
            MediaAudioStringKey.VOICE_ACTIVE_CHANNEL -> R.string.voice_active_channel
            MediaAudioStringKey.VOICE_CALL_DEFAULT_LABEL -> R.string.voice_call_default_label
            MediaAudioStringKey.VOICE_INCOMING_CALL_TITLE -> R.string.voice_incoming_call_title
            MediaAudioStringKey.VOICE_INCOMING_CHANNEL -> R.string.voice_incoming_channel
            MediaAudioStringKey.VOICE_INCOMING_GROUP_CALL_TITLE -> R.string.voice_incoming_group_call_title
            MediaAudioStringKey.VOICE_MISSED_CALL_TITLE -> R.string.voice_missed_call_title
            MediaAudioStringKey.VOICE_MISSED_CHANNEL -> R.string.voice_missed_channel
            MediaAudioStringKey.VOICE_MISSED_GROUP_CALL_TITLE -> R.string.voice_missed_group_call_title
            MediaAudioStringKey.VOICE_VIP_INCOMING_CHANNEL -> R.string.voice_vip_incoming_channel
            MediaAudioStringKey.VOICE_VIP_MISSED_CHANNEL -> R.string.voice_vip_missed_channel
            MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS -> R.string.world_sound_media_filter_blocked_status
            MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS -> R.string.world_sound_media_filter_pending_status
            MediaAudioStringKey.WORLD_SOUND_STREAM_ACCESS_DENIED_HTTP -> R.string.world_sound_stream_access_denied_http
            MediaAudioStringKey.WORLD_SOUND_STREAM_BLOCKED_NON_PUBLIC -> R.string.world_sound_stream_blocked_non_public
            MediaAudioStringKey.WORLD_SOUND_STREAM_BLOCKED_POLICY -> R.string.world_sound_stream_blocked_policy
            MediaAudioStringKey.WORLD_SOUND_STREAM_ERROR_DETAIL -> R.string.world_sound_stream_error_detail
            MediaAudioStringKey.WORLD_SOUND_STREAM_NO_PLAYABLE_URL -> R.string.world_sound_stream_no_playable_url
            MediaAudioStringKey.WORLD_SOUND_STREAM_OFFLINE_HTTP -> R.string.world_sound_stream_offline_http
            MediaAudioStringKey.WORLD_SOUND_STREAM_RECONNECTING -> R.string.world_sound_stream_reconnecting
            MediaAudioStringKey.WORLD_SOUND_STREAM_RESOLVING -> R.string.world_sound_stream_resolving
            MediaAudioStringKey.WORLD_SOUND_STREAM_UNAVAILABLE_HTTP -> R.string.world_sound_stream_unavailable_http
            MediaAudioStringKey.WORLD_SOUND_STREAM_UNSUPPORTED_URL -> R.string.world_sound_stream_unsupported_url
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_AUDIO -> R.string.world_world_chat_bar_dictate_error_audio
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_BUSY -> R.string.world_world_chat_bar_dictate_error_busy
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_FAILED -> R.string.world_world_chat_bar_dictate_error_failed
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_LANGUAGE_UNAVAILABLE -> R.string.world_world_chat_bar_dictate_error_language_unavailable
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_NETWORK -> R.string.world_world_chat_bar_dictate_error_network
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_NO_MATCH -> R.string.world_world_chat_bar_dictate_error_no_match
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_SERVER -> R.string.world_world_chat_bar_dictate_error_server
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_SPEECH_TIMEOUT -> R.string.world_world_chat_bar_dictate_error_speech_timeout
            MediaAudioStringKey.WORLD_WORLD_CHAT_BAR_DICTATE_PERMISSION_DENIED -> UiComponentsR.string.world_world_chat_bar_dictate_permission_denied
        }

        override fun pluralsResId(key: MediaAudioPluralsKey): Int = when (key) {
            MediaAudioPluralsKey.AUTO_MEDIA_COMMUTE_BRIEFING_READY -> R.plurals.auto_media_commute_briefing_ready
            MediaAudioPluralsKey.SPOKEN_READOUT_DIALOG_CHOICES_OVERFLOW -> R.plurals.spoken_readout_dialog_choices_overflow
        }
    }

    fun install() {
        MediaAudioHostBridge.install(
            resourceProvider = resourceProvider,
            wrapLocalizedContext = LocalizedContextProvider::wrap,
            resolveEffectiveLocale = AppLocaleController::resolveEffectiveLocale,
            resolveEffectiveLanguageTag = AppLocaleController::resolveEffectiveLanguageTag,
            createMainActivityIntent = { ctx -> Intent(ctx, MainActivity::class.java) },
            createVoiceCallAcceptIntent = { ctx -> Intent(ctx, VoiceCallAcceptActivity::class.java) },
            isMasterMutedProvider = { ctx ->
                (ctx.applicationContext as? LinkpointApp)?.hostOrNull?.audioSettings?.value?.masterMuted ?: false
            },
            getActiveParcelAudio = { ctx ->
                (ctx.applicationContext as? LinkpointApp)?.hostOrNull?.parcelAudio
            },
            drainRetiredNotificationChannels = { ctx, protectedIds ->
                if (protectedIds.isEmpty()) {
                    val _ = RetiredNotificationChannelCleanupQueue.drain(ctx)
                } else {
                    val _ = RetiredNotificationChannelCleanupQueue.drain(ctx, protectedChannelIds = protectedIds)
                }
            },
            retireNotificationChannel = { ctx, channelId, protectedChannelId ->
                RetiredNotificationChannelCleanupQueue.retireChannel(
                    context = ctx,
                    channelId = channelId,
                    protectedChannelId = protectedChannelId,
                )
            },
            channelSoundMatches = { existingSound, expectedToneUri, resolveSound ->
                AndroidBackgroundNotificationPoster.channelSoundMatches(
                    existingSound = existingSound,
                    expectedToneUri = expectedToneUri,
                    resolveSound = resolveSound,
                )
            },
            isViewerServiceAvailable = { ViewerService.isRunning && ViewerService.activeInstance != null },
            showIncomingCallInViewerService = { notification -> ViewerService.showIncomingCallNotification(notification) },
            dismissIncomingCallInViewerService = { ViewerService.dismissIncomingCallNotification() },
            ensureMediaNotificationChannel = ViewerService::ensureMediaNotificationChannel,
            mediaNotificationChannelId = { ViewerService.MEDIA_CHANNEL },
            getVoiceNotificationChannelState = { ctx ->
                (ctx.applicationContext as? LinkpointApp)?.hostOrNull?.let { host ->
                    VoiceNotificationHostChannelState(
                        incomingRevision = host.incomingVoiceCallChannelRevision.value,
                        incomingToneUri = host.incomingVoiceCallRingtoneUri.value,
                        missedRevision = host.missedVoiceCallChannelRevision.value,
                        missedToneUri = host.missedVoiceCallToneUri.value,
                    )
                }
            },
            getVoiceCallActionCallbacks = { ctx ->
                (ctx.applicationContext as? LinkpointApp)?.hostOrNull?.let { host ->
                    object : VoiceCallActionHostCallbacks {
                        override fun acceptIncomingVoiceCall(callId: String) = host.acceptIncomingVoiceCall(callId)
                        override fun rejectIncomingVoiceCall(callId: String?) = host.rejectIncomingVoiceCall(callId)
                        override fun toggleVoiceMute() = host.toggleVoiceMute()
                        override fun hangUpVoiceCall() = host.hangUpVoiceCall()
                        override fun toggleVoiceSpeakerphone() {
                            val _ = host.toggleVoiceSpeakerphone()
                        }
                    }
                }
            },
            performPttHaptic = { view, isMicOpen, enabled ->
                val _ = LinkpointHaptics.perform(
                    view = view,
                    effect = if (isMicOpen) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF,
                    enabled = enabled,
                )
            },
            performBackgroundPttHaptic = ::performBackgroundPttHaptic,
            configureSharedMediaWebView = ::configureSharedMediaWebView,
            applySharedMediaWebViewMute = ::applySharedMediaWebViewMute,
            createSharedMediaWebViewClient = { isMutedProvider, onRenderProcessGoneCallback, domainFilterCheck, onDomainPromptRequired, onInterceptNavigation ->
                SharedMediaWebViewClient(
                    domainFilterCheck = domainFilterCheck,
                    onDomainPromptRequired = onDomainPromptRequired,
                    isMutedProvider = isMutedProvider,
                    onInterceptNavigation = onInterceptNavigation,
                    onRenderProcessGoneCallback = { webView ->
                        if (webView != null) onRenderProcessGoneCallback(webView)
                    },
                )
            },
            isSyntacticallyAllowedSharedMediaUrl = SharedMediaWebViewGuard::isSyntacticallyAllowedNavigationUrl,
            resolveSharedMediaPlugin = { url -> SharedMediaLogic.resolvePluginWithFallback(url, null).first },
            createGuardedWebView = WebViewLocaleGuard::createWebView,
            acceptLanguageHeaders = WebViewLocaleGuard::acceptLanguageHeaders,
            dispatchBackgroundHeadsetPttMediaButton = { ctx, intent ->
                (ctx.applicationContext as? LinkpointApp)?.hostOrNull?.dispatchBackgroundHeadsetPttMediaButton(intent) == true
            },
            getCommuteBriefingController = { ctx ->
                (ctx.applicationContext as? LinkpointApp)?.hostOrNull?.let { host ->
                    val briefing = host.commuteBriefingController
                    object : CommuteBriefingHostController {
                        override val currentState: CommuteBriefingBridgeState
                            get() = briefing.state.value.let { state ->
                                CommuteBriefingBridgeState(
                                    isActive = state.isActive,
                                    isPlaying = state.isPlaying,
                                    activeSubtitle = state.activeSubtitle,
                                )
                            }

                        override val stateFlow: Flow<CommuteBriefingBridgeState> = briefing.state.map { state ->
                            CommuteBriefingBridgeState(
                                isActive = state.isActive,
                                isPlaying = state.isPlaying,
                                activeSubtitle = state.activeSubtitle,
                            )
                        }

                        override fun availableDigestCount(): Int = briefing.availableDigestCount()

                        override fun isPrivacyShieldActive(): Boolean = host.privacyShieldState.value.isActive

                        override fun startOrResume(): Boolean = briefing.startOrResume()

                        override fun pause() = briefing.pause()

                        override fun stop() = briefing.stop()
                    }
                }
            },
            isAndroidAutoBrowserPackage = CarModeMonitor::isAndroidAutoBrowserPackage,
            setCarModeMediaBrowserSessionActive = { ctx, active ->
                (ctx.applicationContext as? LinkpointApp)?.hostOrNull?.carModeMonitor?.setMediaBrowserSessionActive(active)
            },
            getNotificationPrivacyPolicy = { ctx ->
                (ctx.applicationContext as? LinkpointApp)?.hostOrNull?.currentNotificationPrivacyPolicy()
                    ?: NotificationPrivacyPolicy.UNRESTRICTED
            },
        )
    }

    private fun performBackgroundPttHaptic(
        context: Context,
        isMicOpen: Boolean,
        enabled: Boolean,
    ) {
        if (!enabled) return
        val _ = runCatching {
            val resolver = context.contentResolver
            val touchHapticsOn = Settings.System.getInt(resolver, "haptic_feedback_enabled", 1) != 0
            val masterVibrateOn = Settings.System.getInt(resolver, "vibrate_on", 1) != 0
            if (!touchHapticsOn || !masterVibrateOn) return
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                context.getSystemService(Vibrator::class.java)
            } ?: return
            if (!vibrator.hasVibrator()) return
            val effect = VibrationEffect.createPredefined(
                if (isMicOpen) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                vibrator.vibrate(effect)
            }
        }
    }
}
