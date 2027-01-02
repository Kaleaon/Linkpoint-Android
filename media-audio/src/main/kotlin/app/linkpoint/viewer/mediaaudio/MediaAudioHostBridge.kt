package app.linkpoint.viewer.mediaaudio

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlugin
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.data.ViewerDataHostBridge
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/** String keys referenced by `:media-audio` and bound to `:app`'s localized `R.string.*` catalog. */
enum class MediaAudioStringKey(
    val fallbackText: String = "",
) {
    AUTO_MEDIA_COMMUTE_BRIEFING("Spoken Briefing"),
    AUTO_MEDIA_COMMUTE_BRIEFING_EMPTY("No unread summaries"),
    AUTO_MEDIA_COMMUTE_BRIEFING_PRIVACY_OFF("Privacy Shield off"),
    AUTO_MEDIA_COMMUTE_BRIEFING_PRIVACY_ON("Privacy Shield on"),
    AUTO_MEDIA_COMMUTE_BRIEFING_READING_REDACTED("Privacy Shield active · Redacted briefing"),
    AUTO_MEDIA_CURRENT_PARCEL("Current Parcel"),
    AUTO_MEDIA_CUSTOM_STREAM("Custom Stream"),
    AUTO_MEDIA_CUSTOM_STREAM_EMPTY("No custom stream saved"),
    AUTO_MEDIA_FAVORITES("Favorites"),
    AUTO_MEDIA_FAVORITES_EMPTY("No saved favorite streams"),
    AUTO_MEDIA_PARCEL_MEDIA("Parcel Media"),
    AUTO_MEDIA_PARCEL_MUSIC("Parcel Music"),
    AUTO_MEDIA_ROOT_TITLE("Linkpoint Audio"),
    MEDIA_DEFAULT_TITLE("Stream"),
    NOTIF_CHANNEL_EVENT_REMINDERS_DESC("Scheduled teleport reminders for upcoming Second Life events"),
    NOTIF_CHANNEL_EVENT_REMINDERS_NAME("Event Reminders"),
    NOTIF_CHANNEL_GROUP_CHAT_DESC("Incoming group chat messages and group notices while Linkpoint is in the background"),
    NOTIF_CHANNEL_GROUP_CHAT_NAME("Group Chat & Notices"),
    NOTIF_CHANNEL_INVENTORY_OFFERS_DESC("Incoming inventory items, objects, and landmark offers while Linkpoint is in the background"),
    NOTIF_CHANNEL_INVENTORY_OFFERS_NAME("Inventory Offers"),
    NOTIF_CHANNEL_KEYWORD_ALERTS_DESC("High-priority alerts when custom keywords appear in watched chat channels while Linkpoint is in the background"),
    NOTIF_CHANNEL_KEYWORD_ALERTS_NAME("Keyword Alerts"),
    NOTIF_CHANNEL_LINDEN_SALES_DESC("Incoming L\$ sales, tips, and payouts while Linkpoint is in the background"),
    NOTIF_CHANNEL_LINDEN_SALES_NAME("L\$ Sales & Tips"),
    NOTIF_CHANNEL_LOCAL_CHAT_DESC("Nearby local chat messages while Linkpoint is in the background"),
    NOTIF_CHANNEL_LOCAL_CHAT_NAME("Local Chat"),
    NOTIF_CHANNEL_MCP_APPROVALS_DESC("High-priority prompts to approve, deny, or extend pending MCP agent tool requests while Linkpoint is in the background or Picture-in-Picture"),
    NOTIF_CHANNEL_MCP_APPROVALS_NAME("MCP Approvals"),
    NOTIF_CHANNEL_PRIVATE_IM_DESC("Direct instant messages and scripted object IMs while Linkpoint is in the background"),
    NOTIF_CHANNEL_PRIVATE_IM_NAME("Private IMs"),
    NOTIF_CHANNEL_RADAR_ALERTS_DESC("Avatar arrivals and departures detected by Radar while Linkpoint is in the background"),
    NOTIF_CHANNEL_RADAR_ALERTS_NAME("Radar Presence"),
    NOTIF_CHANNEL_SCHEDULED_GROUP_NOTICES_DESC("Offline reminders for scheduled group notices ready to send after reconnecting"),
    NOTIF_CHANNEL_SCHEDULED_GROUP_NOTICES_NAME("Scheduled Group Notices"),
    NOTIF_CHANNEL_VIP_FRIEND_IM_DESC("Direct instant messages from starred VIP friends that can break through Do Not Disturb"),
    NOTIF_CHANNEL_VIP_FRIEND_IM_NAME("VIP Friend IMs"),
    NOTIF_CHANNEL_WORLD_ALERTS_DESC("Teleport lures, friend requests, group invites, script dialogs, and simulator alerts while Linkpoint is in the background"),
    NOTIF_CHANNEL_WORLD_ALERTS_NAME("World Alerts"),
    PRIVACY_SHIELD_REDACTED_SPOKEN_GROUP_CHAT("New group message"),
    PRIVACY_SHIELD_REDACTED_SPOKEN_LOCAL_CHAT("New nearby chat message"),
    PRIVACY_SHIELD_REDACTED_SPOKEN_RADAR_ALERT("Nearby resident activity"),
    PRIVACY_SHIELD_REDACTED_SPOKEN_SCRIPT_DIALOG("New script dialog"),
    RADAR_ALERT_ANONYMOUS_RESIDENT("Someone"),
    RADAR_ALERT_ENTERED_CHAT_RANGE("%s entered chat range"),
    RADAR_ALERT_ENTERED_CHAT_RANGE_DIST("%s entered chat range (%d m)"),
    RADAR_ALERT_ENTERED_DRAW_DISTANCE("%s entered draw distance"),
    RADAR_ALERT_ENTERED_DRAW_DISTANCE_DIST("%s entered draw distance (%d m)"),
    RADAR_ALERT_ENTERED_REGION("%s entered the region"),
    RADAR_ALERT_LEFT_CHAT_RANGE("%s left chat range"),
    RADAR_ALERT_LEFT_CHAT_RANGE_DIST("%s left chat range (%d m)"),
    RADAR_ALERT_LEFT_DRAW_DISTANCE("%s left draw distance"),
    RADAR_ALERT_LEFT_DRAW_DISTANCE_DIST("%s left draw distance (%d m)"),
    RADAR_ALERT_LEFT_REGION("%s left the region"),
    RADAR_ALERT_NOTICE_TITLE("Radar"),
    RADAR_ALERT_UNKNOWN_RESIDENT("Resident"),
    RADAR_ALERT_WATCHLIST_ENTERED_CHAT_RANGE("Watchlist alert (%1\$s): %2\$s entered chat range"),
    RADAR_ALERT_WATCHLIST_ENTERED_CHAT_RANGE_DIST("Watchlist alert (%1\$s): %2\$s entered chat range (%3\$d m)"),
    RADAR_ALERT_WATCHLIST_ENTERED_REGION("Watchlist alert (%1\$s): %2\$s entered the region"),
    RADAR_ALERT_WATCHLIST_TIER_BAN_ON_SIGHT("Ban on Sight"),
    RADAR_ALERT_WATCHLIST_TIER_HOSTILE("Hostile"),
    RADAR_ALERT_WATCHLIST_TIER_WATCH("Watch"),
    RADAR_ALERT_WATCHLIST_TITLE("Safety Watchlist Alert"),
    RADAR_ALERT_YOUNG_AVATAR("%1\$s entered the region (account age %2\$dd)"),
    SOCIAL_CHAT_TRANSLATION_ERROR_TRANSLATION_FAILED("Translation failed"),
    SOCIAL_VOICE_CALL_ACCEPT("Accept"),
    SOCIAL_VOICE_CALL_DECLINE("Decline"),
    SOCIAL_VOICE_CHAT_BAR_CHANNEL_SPATIAL("Spatial Voice"),
    SOUND_AUDIO_PROFILE_GLASS_AQUA("Glass & Aqua"),
    SOUND_AUDIO_PROFILE_MINIMAL_EDITORIAL("Minimal Editorial"),
    SOUND_AUDIO_PROFILE_NEUTRAL("Neutral"),
    SOUND_AUDIO_PROFILE_RETRO_CONSOLE("Retro Console"),
    SOUND_AUDIO_PROFILE_TACTICAL_SCIFI("Tactical Sci-Fi"),
    SPOKEN_READOUT_DIALOG_CHOICES_INLINE("Choices: %s"),
    SPOKEN_READOUT_DIALOG_DEFAULT_OBJECT("Scripted object"),
    SPOKEN_READOUT_DIALOG_HEADER("Dialog from %s"),
    SPOKEN_READOUT_DIALOG_TEXT_REPLY_REQUESTED("Text reply requested"),
    VOICE_ACTION_CALL_BACK("Call back"),
    VOICE_ACTIVE_CHANNEL("Active Voice Call"),
    VOICE_CALL_DEFAULT_LABEL("Voice Call"),
    VOICE_INCOMING_CALL_TITLE("Incoming voice call"),
    VOICE_INCOMING_CHANNEL("Incoming Voice Calls"),
    VOICE_INCOMING_GROUP_CALL_TITLE("Incoming group voice call"),
    VOICE_MISSED_CALL_TITLE("Missed voice call"),
    VOICE_MISSED_CHANNEL("Missed Voice Calls"),
    VOICE_MISSED_GROUP_CALL_TITLE("Missed group voice call"),
    VOICE_VIP_INCOMING_CHANNEL("VIP Incoming Voice Calls"),
    VOICE_VIP_MISSED_CHANNEL("VIP Missed Voice Calls"),
    WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS("Blocked by media filter: %1\$s"),
    WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS("Awaiting media filter approval: %1\$s"),
    WORLD_SOUND_STREAM_ACCESS_DENIED_HTTP("Stream access denied (HTTP %d)"),
    WORLD_SOUND_STREAM_BLOCKED_NON_PUBLIC("Stream blocked: non-public address"),
    WORLD_SOUND_STREAM_BLOCKED_POLICY("Stream blocked by network policy"),
    WORLD_SOUND_STREAM_ERROR_DETAIL("Stream error: %s"),
    WORLD_SOUND_STREAM_NO_PLAYABLE_URL("No playable stream URL found"),
    WORLD_SOUND_STREAM_OFFLINE_HTTP("Stream offline (HTTP %d)"),
    WORLD_SOUND_STREAM_RECONNECTING("Reconnecting (%d/%d)..."),
    WORLD_SOUND_STREAM_RESOLVING("Resolving stream..."),
    WORLD_SOUND_STREAM_UNAVAILABLE_HTTP("Stream unavailable (HTTP %d)"),
    WORLD_SOUND_STREAM_UNSUPPORTED_URL("Unsupported stream URL"),
    WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_AUDIO("Audio recording error"),
    WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_BUSY("Speech recognizer is busy"),
    WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_FAILED("Dictation failed"),
    WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_LANGUAGE_UNAVAILABLE("Dictation language unavailable"),
    WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_NETWORK("Network error during dictation"),
    WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_NO_MATCH("No speech recognized"),
    WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_SERVER("Speech recognition server error"),
    WORLD_WORLD_CHAT_BAR_DICTATE_ERROR_SPEECH_TIMEOUT("No speech detected"),
    WORLD_WORLD_CHAT_BAR_DICTATE_PERMISSION_DENIED("Microphone permission denied"),
}

/** Plurals keys referenced by `:media-audio` and bound to `:app`'s localized `R.plurals.*` catalog. */
enum class MediaAudioPluralsKey(
    val fallbackOne: String,
    val fallbackOther: String,
) {
    AUTO_MEDIA_COMMUTE_BRIEFING_READY(
        fallbackOne = "%1\$d unread summary ready",
        fallbackOther = "%1\$d unread summaries ready",
    ),
    SPOKEN_READOUT_DIALOG_CHOICES_OVERFLOW(
        fallbackOne = "Choices: %1\$s, and %2\$d more",
        fallbackOther = "Choices: %1\$s, and %2\$d more",
    ),
}

/** Provider mapping [MediaAudioStringKey] / [MediaAudioPluralsKey] to Android resource IDs owned by `:app`. */
interface MediaAudioResourceProvider {
    @StringRes
    fun stringResId(key: MediaAudioStringKey): Int

    @PluralsRes
    fun pluralsResId(key: MediaAudioPluralsKey): Int
}

/** Snapshot of active host voice notification channel revisions & tones from `ViewerHost`. */
data class VoiceNotificationHostChannelState(
    val incomingRevision: Int,
    val incomingToneUri: String?,
    val missedRevision: Int,
    val missedToneUri: String?,
)

/** Callbacks for `VoiceCallActionReceiver` to dispatch actions to the active `ViewerHost`. */
interface VoiceCallActionHostCallbacks {
    fun acceptIncomingVoiceCall(callId: String)
    fun rejectIncomingVoiceCall(callId: String?)
    fun toggleVoiceMute()
    fun hangUpVoiceCall()
    fun toggleVoiceSpeakerphone()
}

/** Snapshot of active spoken commute briefing state bridged from `:app`. */
data class CommuteBriefingBridgeState(
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val activeSubtitle: String? = null,
)

/** Bridge interface allowing `:media-audio` to observe and control `:app`'s `CommuteBriefingController`. */
interface CommuteBriefingHostController {
    val currentState: CommuteBriefingBridgeState
    val stateFlow: Flow<CommuteBriefingBridgeState>
    fun availableDigestCount(): Int
    fun isPrivacyShieldActive(): Boolean
    fun startOrResume(): Boolean
    fun pause()
    fun stop()
}

/**
 * Process-wide bridge allowing `:media-audio` to invoke `:app`-owned localized strings/plurals,
 * Activities, `ViewerService`, `LinkpointApp` host bindings, haptics, and shared-media WebView helpers
 * without depending on `:app`.
 */
object MediaAudioHostBridge {
    private const val FALLBACK_STRING_RES_ID_BASE: Int = 0x7F990000
    private const val FALLBACK_PLURALS_RES_ID_BASE: Int = 0x7F9A0000

    @Volatile
    private var appBridgeDiscoveryAttempted: Boolean = false

    @Volatile
    private var installed: Boolean = false

    @Volatile
    private var resourceProviderImpl: MediaAudioResourceProvider? = null

    @Volatile
    private var wrapLocalizedContextImpl: (Context) -> Context = { ViewerDataHostBridge.wrapLocalizedContext(it) }

    @Volatile
    private var resolveEffectiveLocaleImpl: (Context) -> Locale = { ViewerDataHostBridge.resolveEffectiveLocale(it) }

    @Volatile
    private var resolveEffectiveLanguageTagImpl: (Context) -> String = { ctx ->
        ViewerDataHostBridge.resolveEffectiveLocale(ctx).toLanguageTag()
    }

    @Volatile
    private var createMainActivityIntentImpl: (Context) -> Intent = { Intent() }

    @Volatile
    private var createVoiceCallAcceptIntentImpl: (Context) -> Intent = { Intent() }

    @Volatile
    private var isMasterMutedProviderImpl: (Context) -> Boolean = { false }

    @Volatile
    private var getActiveParcelAudioImpl: (Context) -> ParcelAudioPlayer? = { null }

    @Volatile
    private var drainRetiredNotificationChannelsImpl: (Context, Set<String>) -> Unit = { _, _ -> }

    @Volatile
    private var retireNotificationChannelImpl: (Context, String, String?) -> Unit = { _, _, _ -> }

    @Volatile
    private var channelSoundMatchesImpl: (Uri?, String?, (String?) -> Uri?) -> Boolean = { existingSound, expectedToneUri, resolveSound ->
        existingSound == resolveSound(expectedToneUri)
    }

    @Volatile
    private var isViewerServiceAvailableImpl: () -> Boolean = { false }

    @Volatile
    private var showIncomingCallInViewerServiceImpl: (Notification) -> Boolean = { false }

    @Volatile
    private var dismissIncomingCallInViewerServiceImpl: () -> Boolean = { false }

    @Volatile
    private var ensureMediaNotificationChannelImpl: (Context) -> Unit = { _ -> }

    @Volatile
    private var mediaNotificationChannelIdImpl: () -> String = { "parcel_media" }

    @Volatile
    private var getVoiceNotificationChannelStateImpl: (Context) -> VoiceNotificationHostChannelState? = { null }

    @Volatile
    private var getVoiceCallActionCallbacksImpl: (Context) -> VoiceCallActionHostCallbacks? = { null }

    @Volatile
    private var performPttHapticImpl: (View?, Boolean, Boolean) -> Unit = { _, _, _ -> }

    @Volatile
    private var performBackgroundPttHapticImpl: (Context, Boolean, Boolean) -> Unit = { _, _, _ -> }

    @Volatile
    private var configureSharedMediaWebViewImpl: (WebView) -> Unit = { _ -> }

    @Volatile
    private var applySharedMediaWebViewMuteImpl: (WebView, Boolean) -> Unit = { _, _ -> }

    private val defaultCreateSharedMediaWebViewClient: (
        isMutedProvider: () -> Boolean,
        onRenderProcessGoneCallback: (WebView) -> Unit,
        domainFilterCheck: ((String) -> MediaDomainEvaluation)?,
        onDomainPromptRequired: ((String) -> Unit)?,
        onInterceptNavigation: (String) -> Boolean,
    ) -> WebViewClient = { _, onRenderProcessGoneCallback, domainFilterCheck, onDomainPromptRequired, onInterceptNavigation ->
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val req = request ?: return false
                val candidate = req.url?.toString() ?: return false
                if (!req.isForMainFrame) return false
                when (domainFilterCheck?.invoke(candidate)) {
                    MediaDomainEvaluation.BLOCKED,
                    MediaDomainEvaluation.INVALID_HOST,
                    -> return true

                    MediaDomainEvaluation.PROMPT_REQUIRED -> {
                        onDomainPromptRequired?.invoke(candidate)
                        return true
                    }

                    MediaDomainEvaluation.ALLOWED,
                    null,
                    -> Unit
                }
                return onInterceptNavigation(candidate)
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                if (view != null) {
                    onRenderProcessGoneCallback(view)
                }
                return true
            }
        }
    }

    @Volatile
    private var createSharedMediaWebViewClientImpl: (
        isMutedProvider: () -> Boolean,
        onRenderProcessGoneCallback: (WebView) -> Unit,
        domainFilterCheck: ((String) -> MediaDomainEvaluation)?,
        onDomainPromptRequired: ((String) -> Unit)?,
        onInterceptNavigation: (String) -> Boolean,
    ) -> WebViewClient = defaultCreateSharedMediaWebViewClient

    @Volatile
    private var isSyntacticallyAllowedSharedMediaUrlImpl: (String) -> Boolean = { url ->
        val trimmed = url.trim().lowercase(Locale.ROOT)
        trimmed.startsWith("https://") || trimmed.startsWith("http://")
    }

    private fun defaultResolveSharedMediaPlugin(url: String): MediaPlugin {
        val direct = ObjectMediaPlayback.resolvePlugin(url, null)
        if (direct != MediaPlugin.UNKNOWN) return direct
        val trimmed = url.trim().lowercase(Locale.ROOT)
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
            return MediaPlugin.UNKNOWN
        }
        val path = trimmed.substringBefore('?').substringBefore('#')
        val fallbackMime = when {
            path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m3u8") ||
                path.endsWith(".mov") || path.endsWith(".mkv") || path.endsWith(".m4v") -> "video/mp4"

            path.endsWith(".mp3") || path.endsWith(".ogg") || path.endsWith(".aac") ||
                path.endsWith(".flac") || path.endsWith(".wav") || path.endsWith(".m4a") -> "audio/mpeg"

            else -> "text/html"
        }
        return ObjectMediaPlayback.resolvePlugin(url, fallbackMime)
    }

    @Volatile
    private var resolveSharedMediaPluginImpl: (String) -> MediaPlugin = ::defaultResolveSharedMediaPlugin

    @Volatile
    private var createGuardedWebViewImpl: (Context) -> WebView = { WebView(it) }

    @Volatile
    private var acceptLanguageHeadersImpl: (Context, String?) -> Map<String, String> = { _, explicit ->
        val tag = explicit?.trim().orEmpty()
        if (tag.isNotEmpty()) mapOf("Accept-Language" to tag) else emptyMap()
    }

    @Volatile
    private var dispatchBackgroundHeadsetPttMediaButtonImpl: (Context, Intent) -> Boolean = { _, _ -> false }

    @Volatile
    private var getCommuteBriefingControllerImpl: (Context) -> CommuteBriefingHostController? = { null }

    @Volatile
    private var isAndroidAutoBrowserPackageImpl: (String?) -> Boolean = { packageName ->
        val clean = packageName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        clean == "com.google.android.projection.gearhead" ||
            clean == "com.google.android.gms.car" ||
            clean == "com.android.car.media" ||
            clean.startsWith("com.google.android.projection.gearhead")
    }

    @Volatile
    private var setCarModeMediaBrowserSessionActiveImpl: (Context, Boolean) -> Unit = { _, _ -> }

    @Volatile
    private var getNotificationPrivacyPolicyImpl: (Context) -> NotificationPrivacyPolicy = {
        NotificationPrivacyPolicy.UNRESTRICTED
    }

    fun install(
        resourceProvider: MediaAudioResourceProvider,
        wrapLocalizedContext: (Context) -> Context = { ViewerDataHostBridge.wrapLocalizedContext(it) },
        resolveEffectiveLocale: (Context) -> Locale = { ViewerDataHostBridge.resolveEffectiveLocale(it) },
        resolveEffectiveLanguageTag: (Context) -> String = { ctx ->
            ViewerDataHostBridge.resolveEffectiveLocale(ctx).toLanguageTag()
        },
        createMainActivityIntent: (Context) -> Intent = { Intent() },
        createVoiceCallAcceptIntent: (Context) -> Intent = { Intent() },
        isMasterMutedProvider: (Context) -> Boolean = { false },
        getActiveParcelAudio: (Context) -> ParcelAudioPlayer? = { null },
        drainRetiredNotificationChannels: (Context, Set<String>) -> Unit = { _, _ -> },
        retireNotificationChannel: (Context, String, String?) -> Unit = { _, _, _ -> },
        channelSoundMatches: (Uri?, String?, (String?) -> Uri?) -> Boolean = { existingSound, expectedToneUri, resolveSound ->
            existingSound == resolveSound(expectedToneUri)
        },
        isViewerServiceAvailable: () -> Boolean = { false },
        showIncomingCallInViewerService: (Notification) -> Boolean = { false },
        dismissIncomingCallInViewerService: () -> Boolean = { false },
        ensureMediaNotificationChannel: (Context) -> Unit = { _ -> },
        mediaNotificationChannelId: () -> String = { "parcel_media" },
        getVoiceNotificationChannelState: (Context) -> VoiceNotificationHostChannelState? = { null },
        getVoiceCallActionCallbacks: (Context) -> VoiceCallActionHostCallbacks? = { null },
        performPttHaptic: (View?, Boolean, Boolean) -> Unit = { _, _, _ -> },
        performBackgroundPttHaptic: (Context, Boolean, Boolean) -> Unit = { _, _, _ -> },
        configureSharedMediaWebView: (WebView) -> Unit = { _ -> },
        applySharedMediaWebViewMute: (WebView, Boolean) -> Unit = { _, _ -> },
        createSharedMediaWebViewClient: (
            isMutedProvider: () -> Boolean,
            onRenderProcessGoneCallback: (WebView) -> Unit,
            domainFilterCheck: ((String) -> MediaDomainEvaluation)?,
            onDomainPromptRequired: ((String) -> Unit)?,
            onInterceptNavigation: (String) -> Boolean,
        ) -> WebViewClient = defaultCreateSharedMediaWebViewClient,
        isSyntacticallyAllowedSharedMediaUrl: (String) -> Boolean = { url ->
            val trimmed = url.trim().lowercase(Locale.ROOT)
            trimmed.startsWith("https://") || trimmed.startsWith("http://")
        },
        resolveSharedMediaPlugin: (String) -> MediaPlugin = ::defaultResolveSharedMediaPlugin,
        createGuardedWebView: (Context) -> WebView = { WebView(it) },
        acceptLanguageHeaders: (Context, String?) -> Map<String, String> = { _, explicit ->
            val tag = explicit?.trim().orEmpty()
            if (tag.isNotEmpty()) mapOf("Accept-Language" to tag) else emptyMap()
        },
        dispatchBackgroundHeadsetPttMediaButton: (Context, Intent) -> Boolean = { _, _ -> false },
        getCommuteBriefingController: (Context) -> CommuteBriefingHostController? = { null },
        isAndroidAutoBrowserPackage: (String?) -> Boolean = isAndroidAutoBrowserPackageImpl,
        setCarModeMediaBrowserSessionActive: (Context, Boolean) -> Unit = { _, _ -> },
        getNotificationPrivacyPolicy: (Context) -> NotificationPrivacyPolicy = {
            NotificationPrivacyPolicy.UNRESTRICTED
        },
    ) {
        resourceProviderImpl = resourceProvider
        wrapLocalizedContextImpl = wrapLocalizedContext
        resolveEffectiveLocaleImpl = resolveEffectiveLocale
        resolveEffectiveLanguageTagImpl = resolveEffectiveLanguageTag
        createMainActivityIntentImpl = createMainActivityIntent
        createVoiceCallAcceptIntentImpl = createVoiceCallAcceptIntent
        isMasterMutedProviderImpl = isMasterMutedProvider
        getActiveParcelAudioImpl = getActiveParcelAudio
        drainRetiredNotificationChannelsImpl = drainRetiredNotificationChannels
        retireNotificationChannelImpl = retireNotificationChannel
        channelSoundMatchesImpl = channelSoundMatches
        isViewerServiceAvailableImpl = isViewerServiceAvailable
        showIncomingCallInViewerServiceImpl = showIncomingCallInViewerService
        dismissIncomingCallInViewerServiceImpl = dismissIncomingCallInViewerService
        ensureMediaNotificationChannelImpl = ensureMediaNotificationChannel
        mediaNotificationChannelIdImpl = mediaNotificationChannelId
        getVoiceNotificationChannelStateImpl = getVoiceNotificationChannelState
        getVoiceCallActionCallbacksImpl = getVoiceCallActionCallbacks
        performPttHapticImpl = performPttHaptic
        performBackgroundPttHapticImpl = performBackgroundPttHaptic
        configureSharedMediaWebViewImpl = configureSharedMediaWebView
        applySharedMediaWebViewMuteImpl = applySharedMediaWebViewMute
        createSharedMediaWebViewClientImpl = createSharedMediaWebViewClient
        isSyntacticallyAllowedSharedMediaUrlImpl = isSyntacticallyAllowedSharedMediaUrl
        resolveSharedMediaPluginImpl = resolveSharedMediaPlugin
        createGuardedWebViewImpl = createGuardedWebView
        acceptLanguageHeadersImpl = acceptLanguageHeaders
        dispatchBackgroundHeadsetPttMediaButtonImpl = dispatchBackgroundHeadsetPttMediaButton
        getCommuteBriefingControllerImpl = getCommuteBriefingController
        isAndroidAutoBrowserPackageImpl = isAndroidAutoBrowserPackage
        setCarModeMediaBrowserSessionActiveImpl = setCarModeMediaBrowserSessionActive
        getNotificationPrivacyPolicyImpl = getNotificationPrivacyPolicy
        installed = true
    }

    private fun ensureInitialized() {
        if (installed || appBridgeDiscoveryAttempted) return
        appBridgeDiscoveryAttempted = true
        val _ = runCatching {
            val clazz = Class.forName("app.linkpoint.viewer.mediaaudio.AppMediaAudioHostBridge")
            val instance = clazz.getField("INSTANCE").get(null)
            clazz.getMethod("install").invoke(instance)
        }
    }

    @StringRes
    fun stringResId(key: MediaAudioStringKey): Int {
        ensureInitialized()
        return resourceProviderImpl?.stringResId(key) ?: (FALLBACK_STRING_RES_ID_BASE + key.ordinal)
    }

    @PluralsRes
    fun pluralsResId(key: MediaAudioPluralsKey): Int {
        ensureInitialized()
        return resourceProviderImpl?.pluralsResId(key) ?: (FALLBACK_PLURALS_RES_ID_BASE + key.ordinal)
    }

    fun getString(
        context: Context,
        key: MediaAudioStringKey,
        vararg formatArgs: Any,
    ): String {
        ensureInitialized()
        val provider = resourceProviderImpl
        if (provider != null) {
            val resId = provider.stringResId(key)
            val localizedContext = wrapLocalizedContext(context)
            val resolved = runCatching {
                if (formatArgs.isEmpty()) {
                    localizedContext.getString(resId)
                } else {
                    localizedContext.getString(resId, *formatArgs)
                }
            }.getOrNull()
            if (resolved != null) return resolved
        }
        return if (formatArgs.isEmpty()) {
            key.fallbackText
        } else {
            runCatching { String.format(Locale.US, key.fallbackText, *formatArgs) }
                .getOrDefault(key.fallbackText)
        }
    }

    fun getQuantityString(
        context: Context,
        key: MediaAudioPluralsKey,
        quantity: Int,
        vararg formatArgs: Any,
    ): String {
        ensureInitialized()
        val provider = resourceProviderImpl
        if (provider != null) {
            val resId = provider.pluralsResId(key)
            val localizedContext = wrapLocalizedContext(context)
            val resolved = runCatching {
                if (formatArgs.isEmpty()) {
                    localizedContext.resources.getQuantityString(resId, quantity)
                } else {
                    localizedContext.resources.getQuantityString(resId, quantity, *formatArgs)
                }
            }.getOrNull()
            if (resolved != null) return resolved
        }
        val template = if (quantity == 1) key.fallbackOne else key.fallbackOther
        return if (formatArgs.isEmpty()) {
            template
        } else {
            runCatching { String.format(Locale.US, template, *formatArgs) }
                .getOrDefault(template)
        }
    }

    fun wrapLocalizedContext(context: Context): Context {
        ensureInitialized()
        return runCatching { wrapLocalizedContextImpl(context) }.getOrDefault(context)
    }

    fun resolveEffectiveLocale(context: Context): Locale {
        ensureInitialized()
        return resolveEffectiveLocaleImpl(context)
    }

    fun resolveEffectiveLanguageTag(context: Context): String {
        ensureInitialized()
        return resolveEffectiveLanguageTagImpl(context)
    }

    fun createMainActivityIntent(context: Context): Intent {
        ensureInitialized()
        return createMainActivityIntentImpl(context)
    }

    fun createVoiceCallAcceptIntent(context: Context): Intent {
        ensureInitialized()
        return createVoiceCallAcceptIntentImpl(context)
    }

    fun isMasterMuted(context: Context): Boolean {
        ensureInitialized()
        return isMasterMutedProviderImpl(context)
    }

    fun getActiveParcelAudio(context: Context): ParcelAudioPlayer? {
        ensureInitialized()
        return getActiveParcelAudioImpl(context)
    }

    fun drainRetiredNotificationChannels(
        context: Context,
        activeChannelIds: Set<String> = emptySet(),
    ) {
        ensureInitialized()
        drainRetiredNotificationChannelsImpl(context, activeChannelIds)
    }

    fun retireNotificationChannel(
        context: Context,
        channelId: String,
        protectedChannelId: String? = null,
    ) {
        ensureInitialized()
        retireNotificationChannelImpl(context, channelId, protectedChannelId)
    }

    fun channelSoundMatches(
        existingSound: Uri?,
        expectedToneUri: String?,
        resolveSound: (String?) -> Uri?,
    ): Boolean {
        ensureInitialized()
        return channelSoundMatchesImpl(existingSound, expectedToneUri, resolveSound)
    }

    fun isViewerServiceAvailable(): Boolean {
        ensureInitialized()
        return isViewerServiceAvailableImpl()
    }

    fun showIncomingCallInViewerService(notification: Notification): Boolean {
        ensureInitialized()
        return showIncomingCallInViewerServiceImpl(notification)
    }

    fun dismissIncomingCallInViewerService(): Boolean {
        ensureInitialized()
        return dismissIncomingCallInViewerServiceImpl()
    }

    fun ensureMediaNotificationChannel(context: Context) {
        ensureInitialized()
        ensureMediaNotificationChannelImpl(context)
    }

    fun mediaNotificationChannelId(): String {
        ensureInitialized()
        return mediaNotificationChannelIdImpl()
    }

    fun getVoiceNotificationChannelState(context: Context): VoiceNotificationHostChannelState? {
        ensureInitialized()
        return getVoiceNotificationChannelStateImpl(context)
    }

    fun getVoiceCallActionCallbacks(context: Context): VoiceCallActionHostCallbacks? {
        ensureInitialized()
        return getVoiceCallActionCallbacksImpl(context)
    }

    fun performPttHaptic(
        view: View?,
        isMicOpen: Boolean,
        enabled: Boolean,
    ) {
        ensureInitialized()
        performPttHapticImpl(view, isMicOpen, enabled)
    }

    fun performBackgroundPttHaptic(
        context: Context,
        isMicOpen: Boolean,
        enabled: Boolean,
    ) {
        ensureInitialized()
        performBackgroundPttHapticImpl(context, isMicOpen, enabled)
    }

    fun configureSharedMediaWebView(webView: WebView) {
        ensureInitialized()
        configureSharedMediaWebViewImpl(webView)
    }

    fun applySharedMediaWebViewMute(
        webView: WebView,
        muted: Boolean,
    ) {
        ensureInitialized()
        applySharedMediaWebViewMuteImpl(webView, muted)
    }

    fun createSharedMediaWebViewClient(
        isMutedProvider: () -> Boolean,
        onRenderProcessGoneCallback: (WebView) -> Unit,
        domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
        onDomainPromptRequired: ((String) -> Unit)? = null,
        onInterceptNavigation: (String) -> Boolean = { false },
    ): WebViewClient {
        ensureInitialized()
        return createSharedMediaWebViewClientImpl(
            isMutedProvider,
            onRenderProcessGoneCallback,
            domainFilterCheck,
            onDomainPromptRequired,
            onInterceptNavigation,
        )
    }

    fun isSyntacticallyAllowedSharedMediaUrl(url: String): Boolean {
        ensureInitialized()
        return isSyntacticallyAllowedSharedMediaUrlImpl(url)
    }

    fun resolveSharedMediaPlugin(url: String): MediaPlugin {
        ensureInitialized()
        return resolveSharedMediaPluginImpl(url)
    }

    fun createGuardedWebView(context: Context): WebView {
        ensureInitialized()
        return createGuardedWebViewImpl(context)
    }

    fun acceptLanguageHeaders(
        context: Context,
        explicitLanguageTag: String? = null,
    ): Map<String, String> {
        ensureInitialized()
        return acceptLanguageHeadersImpl(context, explicitLanguageTag)
    }

    fun dispatchBackgroundHeadsetPttMediaButton(
        context: Context,
        intent: Intent,
    ): Boolean {
        ensureInitialized()
        return dispatchBackgroundHeadsetPttMediaButtonImpl(context, intent)
    }

    fun getCommuteBriefingController(context: Context): CommuteBriefingHostController? {
        ensureInitialized()
        return getCommuteBriefingControllerImpl(context)
    }

    fun isAndroidAutoBrowserPackage(packageName: String?): Boolean {
        ensureInitialized()
        return isAndroidAutoBrowserPackageImpl(packageName)
    }

    fun setCarModeMediaBrowserSessionActive(
        context: Context,
        active: Boolean,
    ) {
        ensureInitialized()
        setCarModeMediaBrowserSessionActiveImpl(context, active)
    }

    fun getNotificationPrivacyPolicy(context: Context): NotificationPrivacyPolicy {
        ensureInitialized()
        return getNotificationPrivacyPolicyImpl(context)
    }
}
