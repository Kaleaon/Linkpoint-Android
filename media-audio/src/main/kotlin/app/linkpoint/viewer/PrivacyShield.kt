package app.linkpoint.viewer

import android.content.Context
import androidx.core.app.NotificationCompat
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * Centralized state for the unified Privacy Shield.
 *
 * - [manualEnabled] reflects the user's explicit toggle (persisted in `Prefs`).
 * - [screenRecordingActive] reflects the live Android 15+ `WindowManager.addScreenRecordingCallback`
 *   state and is never persisted to user preferences.
 * - [screenshotNoticeVisible] surfaces a non-blocking reminder banner when Android 14+
 *   `Activity.ScreenCaptureCallback` fires while Privacy Shield is inactive.
 * - [isActive] is the effective privacy state (`manualEnabled || screenRecordingActive`).
 */
data class PrivacyShieldState(
    val manualEnabled: Boolean = false,
    val screenRecordingActive: Boolean = false,
    val screenshotNoticeVisible: Boolean = false,
    val guestHandoffActive: Boolean = false,
) {
    val isActive: Boolean
        get() = manualEnabled || screenRecordingActive || guestHandoffActive

    /**
     * Effective visibility of projected 3D object hover text without mutating the user's saved
     * `showHoverText` preference.
     */
    fun effectiveShowHoverText(savedShowHoverText: Boolean): Boolean = savedShowHoverText && !isActive

    /**
     * Effective visibility of projected in-world 3D object hover text without mutating the user's
     * saved `showHoverText` preference, while preserving RLVa `@showhovertext*` precedence.
     */
    fun effectiveShowHoverTextWorld(
        savedShowHoverText: Boolean,
        rlvaAllowsWorldHoverText: Boolean = true,
    ): Boolean = savedShowHoverText && rlvaAllowsWorldHoverText && !isActive

    /**
     * Effective visibility of projected worn-HUD hover text without mutating the user's saved
     * `showHoverText` preference, while preserving RLVa `@showhovertext*` precedence.
     */
    fun effectiveShowHoverTextHud(
        savedShowHoverText: Boolean,
        rlvaAllowsHudHoverText: Boolean = true,
    ): Boolean = savedShowHoverText && rlvaAllowsHudHoverText && !isActive

    /**
     * Effective visibility of spatial pins across the 3D overlay and minimap, hiding them whenever
     * Privacy Shield is active or RLVa `@showloc=n` forbids location cues.
     */
    fun effectiveShowSpatialPins(rlvaAllowsLocation: Boolean = true): Boolean = rlvaAllowsLocation && !isActive

    /**
     * Effective visibility of projected 3D avatar nameplates without mutating the user's saved
     * `showAvatarNameplates` preference, while strictly preserving RLVa `@shownames` precedence.
     */
    fun effectiveShowAvatarNameplates(
        savedShowAvatarNameplates: Boolean,
        rlvaAllowsNames: Boolean,
    ): Boolean = savedShowAvatarNameplates && rlvaAllowsNames && !isActive

    /**
     * Effective visibility mode of projected 3D avatar nameplates without mutating the user's saved
     * `avatarNameplateMode` preference, while strictly preserving RLVa `@shownames` precedence.
     */
    fun effectiveAvatarNameplateMode(
        savedMode: AvatarNameplateMode,
        rlvaAllowsNames: Boolean,
    ): AvatarNameplateMode = if (rlvaAllowsNames && !isActive) savedMode else AvatarNameplateMode.OFF

    /**
     * Effective visibility of projected 3D overhead chat bubbles without mutating the user's saved
     * `showChatBubbles` preference, while strictly preserving RLVa `@recvchat` precedence.
     */
    fun effectiveShowChatBubbles(
        savedShowChatBubbles: Boolean,
        rlvaCanReceiveChat: Boolean,
    ): Boolean = savedShowChatBubbles && rlvaCanReceiveChat && !isActive

    /**
     * Effective visibility of projected 3D voice caption bubbles and off-screen radar caption
     * pills without mutating the user's saved caption layout preference, while strictly preserving
     * RLVa `@recvchat` precedence.
     */
    fun effectiveShowVoiceCaptionBubbles(
        savedShowVoiceCaptionBubbles: Boolean,
        rlvaCanReceiveChat: Boolean,
    ): Boolean = savedShowVoiceCaptionBubbles && rlvaCanReceiveChat && !isActive

    /**
     * Effective location/SLURL hiding state, strictly preserving RLVa `@showloc` restrictions even
     * when Privacy Shield is turned off.
     */
    fun effectiveHideLocation(rlvaHidesLocation: Boolean): Boolean = rlvaHidesLocation || isActive

    /**
     * Formats the resident's L$ balance for top chrome, Account Hub, and Metro app bar, masking the
     * exact figure while Privacy Shield is active.
     */
    fun formatBalance(
        balance: Int?,
        maskedLabel: String = MASKED_BALANCE_FALLBACK,
        locale: Locale = Locale.getDefault(),
    ): String = if (isActive) {
        LocaleFormatters.isolateLtr(maskedLabel, locale)
    } else {
        balance?.let { LocaleFormatters.formatLinden(it, locale = locale) }
            ?: LocaleFormatters.lindenFallback(locale)
    }

    companion object {
        const val MASKED_BALANCE_FALLBACK = "L$ ••••"
    }
}

/**
 * Effective privacy redaction flags for system notifications, foreground service status,
 * presence snapshots, and Android Telecom call metadata.
 *
 * - [hideNames] is `true` when Privacy Shield is active or RLVa `@shownames` forbids names.
 * - [hideLocation] is `true` when Privacy Shield is active or RLVa `@showloc` forbids location.
 */
data class NotificationPrivacyPolicy(
    val hideNames: Boolean = false,
    val hideLocation: Boolean = false,
) {
    val requiresPrivateVisibility: Boolean
        get() = hideNames || hideLocation

    companion object {
        val UNRESTRICTED = NotificationPrivacyPolicy(
            hideNames = false,
            hideLocation = false,
        )
    }
}

/** Pure policy helpers for alert chime suppression and toast/notification redaction under Privacy Shield. */
object PrivacyShieldPolicy {
    const val DEFAULT_REDACTED_NOTIFICATION_TITLE = "Private notification"
    const val DEFAULT_REDACTED_NOTIFICATION_BODY = "Hidden while Privacy Shield is active"
    const val DEFAULT_REDACTED_CHAT_SENDER = "Private chat"
    const val DEFAULT_REDACTED_CHAT_BODY = "Message hidden while Privacy Shield is active"
    const val DEFAULT_REDACTED_RESIDENT_NAME = "Resident"
    const val DEFAULT_REDACTED_CONFERENCE_TITLE = "Conference"
    const val DEFAULT_HIDDEN_LOCATION = "Location Hidden"
    const val DEFAULT_REDACTED_LURE_BODY = "Offered a teleport"
    const val DEFAULT_REDACTED_TELEPORT_REQUEST_BODY = "Requested a teleport"
    const val DEFAULT_WORLD_ALERT_FALLBACK = "World alert"

    private val RESIDENT_OFFER_PREFIX_PATTERNS = listOf(
        Regex("""^(.+?)(\s+(?:offered you an item|invited you to join group|offered you a teleport|requested a teleport|accepted your friendship offer|declined your friendship offer|sent a friendship offer)\b.*)$"""),
        Regex("""^(Auto-(?:accepted|declined)\s+(?:inventory|teleport)\s+offer\s+from\s+)(.+?)(\s+(?:while\s+.+|\(RLVa\))?)$"""),
    )

    private val CONFERENCE_INVITE_SYSTEM_PATTERN =
        Regex("""^(.+?)\s+invited you to conference\s+(.+)$""")

    private val CONFERENCE_CLOSED_SYSTEM_PATTERN =
        Regex("""^Conference\s+"(.+?)"\s+closed(.*)$""")

    private val SLURL_IN_TEXT_PATTERN =
        Regex("""(?:(?:secondlife|sl|hop)://[^\s<>"]+|https?://maps\.secondlife\.com/secondlife/[^\s<>"]+)""", RegexOption.IGNORE_CASE)

    /**
     * Resolves the effective notification privacy policy from Privacy Shield and RLVa
     * `@shownames` / `@showloc` permissions.
     */
    fun resolveNotificationPrivacy(
        privacyShieldActive: Boolean,
        canShowNames: Boolean = true,
        canShowLocation: Boolean = true,
    ): NotificationPrivacyPolicy = NotificationPrivacyPolicy(
        hideNames = privacyShieldActive || !canShowNames,
        hideLocation = privacyShieldActive || !canShowLocation,
    )

    /**
     * Redacts an avatar, caller, or group name when [hideNames] is `true`, returning [fallback]
     * (if non-blank) or `null` instead of leaking [rawName].
     */
    fun redactName(
        rawName: String?,
        hideNames: Boolean,
        fallback: String? = null,
    ): String? {
        val cleanFallback = fallback?.trim()?.takeIf { it.isNotEmpty() }
        if (hideNames) return cleanFallback
        return rawName?.trim()?.takeIf { it.isNotEmpty() } ?: cleanFallback
    }

    /**
     * Redacts a conference session title (which commonly embeds the initiator's display name such
     * as `"<Sender>'s Conference"`) to [fallback] whenever [hideNames] is `true` or [rawTitle] is
     * blank.
     */
    fun redactConferenceTitle(
        rawTitle: String?,
        hideNames: Boolean,
        fallback: String = DEFAULT_REDACTED_CONFERENCE_TITLE,
    ): String {
        val cleanFallback = fallback.trim().ifEmpty { DEFAULT_REDACTED_CONFERENCE_TITLE }
        if (hideNames) return cleanFallback
        return rawTitle?.trim()?.takeIf { it.isNotEmpty() } ?: cleanFallback
    }

    /**
     * Redacts a region or parcel location name when [hideLocation] is `true`, returning [fallback]
     * (if non-blank) or `null` instead of leaking [rawLocation].
     */
    fun redactLocation(
        rawLocation: String?,
        hideLocation: Boolean,
        fallback: String? = null,
    ): String? {
        val cleanFallback = fallback?.trim()?.takeIf { it.isNotEmpty() }
        if (hideLocation) return cleanFallback
        return rawLocation?.trim()?.takeIf { it.isNotEmpty() } ?: cleanFallback
    }

    /**
     * Replaces embedded Second Life / OpenSim SLURLs (`secondlife://`, `sl://`, `hop://`, and
     * `maps.secondlife.com`) in [rawText] with [hiddenLocationLabel] when [hideLocation] is `true`.
     */
    fun redactSlurlsInText(
        rawText: String,
        hideLocation: Boolean,
        hiddenLocationLabel: String = DEFAULT_HIDDEN_LOCATION,
    ): String {
        if (!hideLocation || rawText.isBlank()) return rawText
        val cleanLocation = hiddenLocationLabel.trim().ifEmpty { DEFAULT_HIDDEN_LOCATION }
        return SLURL_IN_TEXT_PATTERN.replace(rawText, cleanLocation)
    }

    /**
     * Redacts a region or parcel display label when [hideLocation] is `true`, returning
     * [hiddenFallback] instead of [rawLabel], or [emptyFallback] when unrestricted and blank.
     */
    fun redactRegionOrParcelLabel(
        rawLabel: String?,
        hideLocation: Boolean,
        hiddenFallback: String = DEFAULT_HIDDEN_LOCATION,
        emptyFallback: String = "—",
    ): String {
        if (hideLocation) return hiddenFallback.trim().ifEmpty { DEFAULT_HIDDEN_LOCATION }
        return rawLabel?.trim()?.takeIf { it.isNotEmpty() } ?: emptyFallback
    }

    /**
     * Redacts a teleport lure or teleport request destination body when [hideLocation] is `true`,
     * returning [fallback] so raw region/parcel/SLURL text never leaks into UI cards or OS notifications.
     */
    fun redactLureBody(
        rawBody: String?,
        hideLocation: Boolean,
        fallback: String = DEFAULT_REDACTED_LURE_BODY,
    ): String {
        if (hideLocation) return fallback
        return rawBody?.trim()?.takeIf { it.isNotEmpty() } ?: fallback
    }

    /**
     * Redacts resident names in a [NotificationRecord.subtitle] when [hideNames] is `true`,
     * preserving object senders, group invitations, conference invitations, and blank subtitles.
     */
    fun redactNotificationSubtitle(
        item: NotificationRecord,
        hideNames: Boolean,
        anonymousResidentLabel: String = DEFAULT_REDACTED_RESIDENT_NAME,
    ): String {
        if (item.subtitle.isBlank()) return ""
        if (!hideNames || item.senderIsObject) return item.subtitle
        val cleanResident = anonymousResidentLabel.trim().ifEmpty { DEFAULT_REDACTED_RESIDENT_NAME }
        return when (item.kind) {
            NotificationKind.OFFER -> when (item.offerSubtype) {
                NotificationOfferSubtype.INVENTORY,
                NotificationOfferSubtype.LURE,
                NotificationOfferSubtype.TELEPORT_REQUEST,
                NotificationOfferSubtype.FRIEND,
                NotificationOfferSubtype.CALLING_CARD,
                -> cleanResident

                NotificationOfferSubtype.GROUP_INVITATION,
                NotificationOfferSubtype.CONFERENCE_INVITATION,
                null,
                -> item.subtitle
            }

            NotificationKind.FRIEND_PRESENCE -> cleanResident

            NotificationKind.MISSED_VOICE_CALL -> {
                if (!item.voiceIsGroupCall) {
                    cleanResident
                } else {
                    replaceResidentSenderInText(item.subtitle, item.senderName, cleanResident)
                }
            }

            NotificationKind.GROUP_NOTICE,
            NotificationKind.SIMULATOR_ALERT,
            NotificationKind.WEB_LINK,
            NotificationKind.SCRIPT_DIALOG,
            NotificationKind.SCRIPT_PERMISSION,
            NotificationKind.EXPERIENCE_PERMISSION,
            -> {
                val withSenderReplaced = replaceResidentSenderInText(item.subtitle, item.senderName, cleanResident)
                redactSystemChatText(
                    rawText = withSenderReplaced,
                    hideNames = true,
                    residentFallback = cleanResident,
                )
            }
        }
    }

    /**
     * Redacts resident names and resident-derived system text in a [NotificationRecord.title]
     * when [hideNames] is `true`, preserving object senders.
     */
    fun redactNotificationTitle(
        item: NotificationRecord,
        hideNames: Boolean,
        anonymousResidentLabel: String = DEFAULT_REDACTED_RESIDENT_NAME,
        conferenceFallback: String = DEFAULT_REDACTED_CONFERENCE_TITLE,
    ): String {
        if (!hideNames || item.title.isBlank()) return item.title
        val cleanResident = anonymousResidentLabel.trim().ifEmpty { DEFAULT_REDACTED_RESIDENT_NAME }
        if (item.kind == NotificationKind.FRIEND_PRESENCE && !item.senderIsObject && item.senderName.isNullOrBlank()) {
            return cleanResident
        }
        var redacted = redactSystemChatText(
            rawText = item.title,
            hideNames = true,
            residentFallback = cleanResident,
            conferenceFallback = conferenceFallback,
        )
        if (!item.senderIsObject) {
            redacted = replaceResidentSenderInText(redacted, item.senderName, cleanResident)
        }
        return redacted
    }

    /**
     * Redacts a [NotificationRecord.body] according to [hideNames] and [hideLocation]:
     * - Replaces teleport lure and teleport request bodies with safe fallbacks when [hideLocation] is `true`.
     * - Replaces embedded `secondlife://` / maps SLURLs with [hiddenLocationLabel] when [hideLocation] is `true`.
     * - Redacts resident-derived system text and non-object resident sender names when [hideNames] is `true`.
     */
    fun redactNotificationBody(
        item: NotificationRecord,
        hideNames: Boolean,
        hideLocation: Boolean,
        anonymousResidentLabel: String = DEFAULT_REDACTED_RESIDENT_NAME,
        lureFallback: String = DEFAULT_REDACTED_LURE_BODY,
        teleportRequestFallback: String = DEFAULT_REDACTED_TELEPORT_REQUEST_BODY,
        hiddenLocationLabel: String = DEFAULT_HIDDEN_LOCATION,
    ): String {
        if (item.kind == NotificationKind.OFFER && hideLocation) {
            when (item.offerSubtype) {
                NotificationOfferSubtype.LURE -> return lureFallback

                NotificationOfferSubtype.TELEPORT_REQUEST -> return teleportRequestFallback

                NotificationOfferSubtype.FRIEND,
                NotificationOfferSubtype.CALLING_CARD,
                NotificationOfferSubtype.INVENTORY,
                NotificationOfferSubtype.GROUP_INVITATION,
                NotificationOfferSubtype.CONFERENCE_INVITATION,
                null,
                -> Unit
            }
        }
        if (item.body.isBlank()) return ""
        val cleanResident = anonymousResidentLabel.trim().ifEmpty { DEFAULT_REDACTED_RESIDENT_NAME }
        val cleanLocation = hiddenLocationLabel.trim().ifEmpty { DEFAULT_HIDDEN_LOCATION }
        var result = item.body
        if (hideNames) {
            result = redactSystemChatText(
                rawText = result,
                hideNames = true,
                residentFallback = cleanResident,
            )
            if (!item.senderIsObject) {
                result = replaceResidentSenderInText(result, item.senderName, cleanResident)
            }
        }
        if (hideLocation) {
            result = SLURL_IN_TEXT_PATTERN.replace(result, cleanLocation)
        }
        return result
    }

    /**
     * Shared pure-Kotlin formatter for a single-line [NotificationRecord] summary used by
     * background Android notifications, respecting both [hideNames] and [hideLocation].
     */
    fun formatNotificationRecordLine(
        record: NotificationRecord,
        hideNames: Boolean = false,
        hideLocation: Boolean = false,
        anonymousResidentLabel: String = DEFAULT_REDACTED_RESIDENT_NAME,
        worldAlertFallback: String = DEFAULT_WORLD_ALERT_FALLBACK,
        lureFallback: String = DEFAULT_REDACTED_LURE_BODY,
        teleportRequestFallback: String = DEFAULT_REDACTED_TELEPORT_REQUEST_BODY,
        hiddenLocationLabel: String = DEFAULT_HIDDEN_LOCATION,
    ): String {
        val title = redactNotificationTitle(
            item = record,
            hideNames = hideNames,
            anonymousResidentLabel = anonymousResidentLabel,
        ).trim()
        val body = redactNotificationBody(
            item = record,
            hideNames = hideNames,
            hideLocation = hideLocation,
            anonymousResidentLabel = anonymousResidentLabel,
            lureFallback = lureFallback,
            teleportRequestFallback = teleportRequestFallback,
            hiddenLocationLabel = hiddenLocationLabel,
        ).trim().replace('\n', ' ')
        return when {
            title.isNotEmpty() && body.isNotEmpty() -> "$title: $body"
            title.isNotEmpty() -> title
            body.isNotEmpty() -> body
            else -> worldAlertFallback
        }
    }

    private fun replaceResidentSenderInText(
        rawText: String,
        senderName: String?,
        replacement: String,
    ): String {
        val cleanSender = senderName?.trim().orEmpty()
        if (cleanSender.isEmpty()) return rawText
        return if (rawText.contains(cleanSender, ignoreCase = true)) {
            rawText.replace(cleanSender, replacement, ignoreCase = true)
        } else {
            rawText
        }
    }

    /**
     * Suppresses a formatted spatial summary (distance, bearing, altitude delta, or `(x, y, z)`
     * coordinates) when [hideLocation] is `true`.
     */
    fun redactSpatialSummary(
        rawSummary: String?,
        hideLocation: Boolean,
    ): String? {
        if (hideLocation) return null
        return rawSummary?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Returns `true` when [rawText] matches a resident-derived system notice generated by offer,
     * teleport lure/request, friendship, or conference lifecycle events.
     */
    fun isResidentDerivedSystemChat(rawText: String): Boolean {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return false
        return CONFERENCE_INVITE_SYSTEM_PATTERN.matches(trimmed) ||
            CONFERENCE_CLOSED_SYSTEM_PATTERN.matches(trimmed) ||
            RESIDENT_OFFER_PREFIX_PATTERNS.any { it.matches(trimmed) }
    }

    /**
     * Redacts resident names and conference titles embedded in resident-derived `ChatKind.SYSTEM`
     * lines while leaving generic system notices (such as connection status or draw-distance
     * confirmations) intact.
     */
    fun redactSystemChatText(
        rawText: String,
        hideNames: Boolean,
        residentFallback: String = DEFAULT_REDACTED_RESIDENT_NAME,
        conferenceFallback: String = DEFAULT_REDACTED_CONFERENCE_TITLE,
    ): String {
        if (!hideNames) return rawText
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return rawText
        val cleanResident = residentFallback.trim().ifEmpty { DEFAULT_REDACTED_RESIDENT_NAME }
        val cleanConference = conferenceFallback.trim().ifEmpty { DEFAULT_REDACTED_CONFERENCE_TITLE }

        CONFERENCE_INVITE_SYSTEM_PATTERN.matchEntire(trimmed)?.let {
            return "$cleanResident invited you to conference $cleanConference"
        }
        CONFERENCE_CLOSED_SYSTEM_PATTERN.matchEntire(trimmed)?.let { match ->
            val suffix = match.groupValues[2]
            return "Conference \"$cleanConference\" closed$suffix"
        }
        RESIDENT_OFFER_PREFIX_PATTERNS[0].matchEntire(trimmed)?.let { match ->
            val rest = match.groupValues[2]
            return "$cleanResident$rest"
        }
        RESIDENT_OFFER_PREFIX_PATTERNS[1].matchEntire(trimmed)?.let { match ->
            val prefix = match.groupValues[1]
            val suffix = match.groupValues[3]
            return "$prefix$cleanResident$suffix"
        }
        return rawText
    }

    /**
     * Resolves lock-screen notification visibility: returns [NotificationCompat.VISIBILITY_PRIVATE]
     * when [shouldRedact] is `true`, or [defaultVisibility] (`null` by default to inherit the
     * user-configured notification channel visibility) when unrestricted.
     */
    fun resolveNotificationVisibility(
        shouldRedact: Boolean,
        defaultVisibility: Int? = null,
    ): Int? = if (shouldRedact) {
        NotificationCompat.VISIBILITY_PRIVATE
    } else {
        defaultVisibility
    }

    /**
     * Returns `true` when [effect] should be suppressed while Privacy Shield is active.
     * Suppresses financial ([UiSoundEffect.MONEY_INCREASE], [UiSoundEffect.MONEY_DECREASE]),
     * messaging ([UiSoundEffect.IM_RECEIVED], [UiSoundEffect.VIP_FRIEND_IM],
     * [UiSoundEffect.GROUP_CHAT_MESSAGE], [UiSoundEffect.CONFERENCE_CHAT_MESSAGE]), keyword alert
     * ([UiSoundEffect.KEYWORD_ALERT]), and group notice ([UiSoundEffect.GROUP_NOTICE]) chimes.
     */
    fun shouldSuppressAlertSound(
        effect: UiSoundEffect,
        privacyShieldActive: Boolean,
    ): Boolean = privacyShieldActive && (
        effect == UiSoundEffect.MONEY_INCREASE ||
            effect == UiSoundEffect.MONEY_DECREASE ||
            effect == UiSoundEffect.IM_RECEIVED ||
            effect == UiSoundEffect.VIP_FRIEND_IM ||
            effect == UiSoundEffect.GROUP_CHAT_MESSAGE ||
            effect == UiSoundEffect.CONFERENCE_CHAT_MESSAGE ||
            effect == UiSoundEffect.KEYWORD_ALERT ||
            effect == UiSoundEffect.GROUP_NOTICE
        )

    /**
     * Returns a redacted copy of [record] for floating toast presentation so sender names,
     * sender identifiers, subjects, and message previews are not leaked on screen while Privacy
     * Shield is active.
     */
    fun redactNotificationToast(
        record: NotificationRecord,
        redactedTitle: String = DEFAULT_REDACTED_NOTIFICATION_TITLE,
        redactedBody: String = DEFAULT_REDACTED_NOTIFICATION_BODY,
    ): NotificationRecord = record.copy(
        title = redactedTitle,
        subtitle = "",
        body = redactedBody,
        senderName = null,
        senderId = null,
    )

    /**
     * Applies granular field-level redaction for floating toast presentation according to
     * [policy] (for example, when RLVa `@shownames=n` or `@showloc=n` is active without Privacy
     * Shield), preserving unrelated simulator alert copy while redacting resident names, SLURLs,
     * and `senderId`/`senderName` metadata when restricted.
     */
    fun redactNotificationToastForPolicy(
        record: NotificationRecord,
        policy: NotificationPrivacyPolicy,
        anonymousResidentLabel: String = DEFAULT_REDACTED_RESIDENT_NAME,
        conferenceFallback: String = DEFAULT_REDACTED_CONFERENCE_TITLE,
        lureFallback: String = DEFAULT_REDACTED_LURE_BODY,
        teleportRequestFallback: String = DEFAULT_REDACTED_TELEPORT_REQUEST_BODY,
        hiddenLocationLabel: String = DEFAULT_HIDDEN_LOCATION,
    ): NotificationRecord {
        if (!policy.requiresPrivateVisibility) return record
        return record.copy(
            title = redactNotificationTitle(
                item = record,
                hideNames = policy.hideNames,
                anonymousResidentLabel = anonymousResidentLabel,
                conferenceFallback = conferenceFallback,
            ),
            subtitle = redactNotificationSubtitle(
                item = record,
                hideNames = policy.hideNames,
                anonymousResidentLabel = anonymousResidentLabel,
            ),
            body = redactNotificationBody(
                item = record,
                hideNames = policy.hideNames,
                hideLocation = policy.hideLocation,
                anonymousResidentLabel = anonymousResidentLabel,
                lureFallback = lureFallback,
                teleportRequestFallback = teleportRequestFallback,
                hiddenLocationLabel = hiddenLocationLabel,
            ),
            senderName = if (policy.hideNames) null else record.senderName,
            senderId = if (policy.hideNames) null else record.senderId,
        )
    }

    /**
     * Returns a redacted spoken announcement when Privacy Shield is active so sender names,
     * message bodies, object names, and dialog choices are never spoken aloud. Returns `null`
     * for channels that should be suppressed entirely under Privacy Shield (private IMs and
     * keyword alerts).
     */
    fun redactSpokenReadout(
        channel: app.linkpoint.viewer.audio.SpokenReadoutChannel,
        soundEffect: UiSoundEffect?,
        privacyShieldActive: Boolean,
        redactedLocalMessage: String = DEFAULT_REDACTED_SPOKEN_LOCAL_CHAT,
        redactedGroupMessage: String = DEFAULT_REDACTED_SPOKEN_GROUP_CHAT,
        redactedRadarMessage: String = DEFAULT_REDACTED_SPOKEN_RADAR_ALERT,
        redactedDialogMessage: String = DEFAULT_REDACTED_SPOKEN_SCRIPT_DIALOG,
    ): String? {
        if (!privacyShieldActive) return null
        if (soundEffect != null && shouldSuppressAlertSound(soundEffect, privacyShieldActive = true)) {
            return null
        }
        return when (channel) {
            app.linkpoint.viewer.audio.SpokenReadoutChannel.PRIVATE_IM -> null
            app.linkpoint.viewer.audio.SpokenReadoutChannel.LOCAL_CHAT -> redactedLocalMessage
            app.linkpoint.viewer.audio.SpokenReadoutChannel.GROUP_CHAT -> redactedGroupMessage
            app.linkpoint.viewer.audio.SpokenReadoutChannel.RADAR_ALERTS -> redactedRadarMessage
            app.linkpoint.viewer.audio.SpokenReadoutChannel.SCRIPT_DIALOGS -> redactedDialogMessage
        }
    }

    const val DEFAULT_REDACTED_SPOKEN_LOCAL_CHAT = "New local message"
    const val DEFAULT_REDACTED_SPOKEN_GROUP_CHAT = "New group message"
    const val DEFAULT_REDACTED_SPOKEN_RADAR_ALERT = "Radar presence alert"
    const val DEFAULT_REDACTED_SPOKEN_SCRIPT_DIALOG = "New script dialog"

    /** Outcome of tapping the top-bar active Privacy Shield pill. */
    enum class HeaderTapOutcome {
        NO_OP,
        DISABLED_MANUAL,
        SHOW_RECORDING_LOCKED_NOTICE,
        SHOW_GUEST_HANDOFF_LOCKED_NOTICE,
    }

    /**
     * Resolves a tap on the top-bar active Privacy Shield pill.
     *
     * - When [state] is inactive, returns [HeaderTapOutcome.NO_OP].
     * - When [PrivacyShieldState.guestHandoffActive] is true, keeps protection active without
     *   mutating saved manual preferences and returns [HeaderTapOutcome.SHOW_GUEST_HANDOFF_LOCKED_NOTICE].
     * - When [PrivacyShieldState.screenRecordingActive] is true, keeps protection active without
     *   mutating saved manual preferences and returns [HeaderTapOutcome.SHOW_RECORDING_LOCKED_NOTICE].
     * - Otherwise invokes [onDisableManual] and returns [HeaderTapOutcome.DISABLED_MANUAL].
     */
    fun handleHeaderPillTap(
        state: PrivacyShieldState,
        onDisableManual: () -> Unit,
    ): HeaderTapOutcome = when {
        !state.isActive -> HeaderTapOutcome.NO_OP

        state.guestHandoffActive -> HeaderTapOutcome.SHOW_GUEST_HANDOFF_LOCKED_NOTICE

        state.screenRecordingActive -> HeaderTapOutcome.SHOW_RECORDING_LOCKED_NOTICE

        else -> {
            onDisableManual()
            HeaderTapOutcome.DISABLED_MANUAL
        }
    }
}

/**
 * Localized redacted spoken-readout notices for [PrivacyShieldPolicy.redactSpokenReadout] so pure
 * JVM unit tests remain deterministic while Android resolves all strings via
 * [LocalizedContextProvider]. English defaults match the policy's DEFAULT_REDACTED_SPOKEN_* seams.
 */
data class PrivacyShieldRedactedSpokenStrings(
    val localMessage: String = PrivacyShieldPolicy.DEFAULT_REDACTED_SPOKEN_LOCAL_CHAT,
    val groupMessage: String = PrivacyShieldPolicy.DEFAULT_REDACTED_SPOKEN_GROUP_CHAT,
    val radarMessage: String = PrivacyShieldPolicy.DEFAULT_REDACTED_SPOKEN_RADAR_ALERT,
    val dialogMessage: String = PrivacyShieldPolicy.DEFAULT_REDACTED_SPOKEN_SCRIPT_DIALOG,
) {
    companion object {
        fun fromContext(context: Context): PrivacyShieldRedactedSpokenStrings {
            val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
            return PrivacyShieldRedactedSpokenStrings(
                localMessage = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.PRIVACY_SHIELD_REDACTED_SPOKEN_LOCAL_CHAT),
                groupMessage = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.PRIVACY_SHIELD_REDACTED_SPOKEN_GROUP_CHAT),
                radarMessage = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.PRIVACY_SHIELD_REDACTED_SPOKEN_RADAR_ALERT),
                dialogMessage = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.PRIVACY_SHIELD_REDACTED_SPOKEN_SCRIPT_DIALOG),
            )
        }
    }
}

/**
 * Stateful controller backing [ViewerHost.privacyShieldState].
 *
 * Persists only [PrivacyShieldState.manualEnabled] via [persistManualEnabled]; automatic screen
 * recording protection never overwrites saved user preferences.
 */
class PrivacyShieldController(
    initialManualEnabled: Boolean,
    private val persistManualEnabled: (Boolean) -> Unit,
    private val onStateChanged: (PrivacyShieldState) -> Unit = {},
) {
    private val _state = MutableStateFlow(
        PrivacyShieldState(manualEnabled = initialManualEnabled),
    )
    val state: StateFlow<PrivacyShieldState> = _state.asStateFlow()

    private val activeRecordingSourcesLock = Any()
    private val activeRecordingSources = mutableSetOf<Any>()
    private val defaultRecordingSourceToken = Any()

    val isActive: Boolean
        get() = _state.value.isActive

    fun setManualEnabled(enabled: Boolean) {
        if (!enabled && _state.value.guestHandoffActive) {
            return
        }
        persistManualEnabled(enabled)
        var updated = _state.value
        _state.update { current ->
            updated = current.copy(
                manualEnabled = enabled,
                screenshotNoticeVisible = if (enabled) false else current.screenshotNoticeVisible,
            )
            updated
        }
        onStateChanged(updated)
    }

    /**
     * Forces Privacy Shield active while biometric-locked Guest Handoff Mode is active without
     * mutating persisted [PrivacyShieldState.manualEnabled].
     */
    fun setGuestHandoffActive(active: Boolean) {
        var changed = false
        var updated = _state.value
        _state.update { current ->
            if (current.guestHandoffActive == active) {
                changed = false
                updated = current
                return@update current
            }
            changed = true
            updated = current.copy(
                guestHandoffActive = active,
                screenshotNoticeVisible = if (active) false else current.screenshotNoticeVisible,
            )
            updated
        }
        if (changed) {
            onStateChanged(updated)
        }
    }

    fun toggleManualEnabled(): Boolean {
        val next = !_state.value.manualEnabled
        setManualEnabled(next)
        return next
    }

    /**
     * Updates automatic protection from Android 15+ `WindowManager.addScreenRecordingCallback` for
     * a specific activity/window [sourceToken]. Never mutates persisted preferences;
     * [PrivacyShieldState.screenRecordingActive] remains `true` while any registered token reports
     * active recording, and automatically returns to the user's prior
     * [PrivacyShieldState.manualEnabled] setting once the last active token stops recording.
     */
    fun onScreenRecordingStateChanged(
        sourceToken: Any,
        recordingVisible: Boolean,
    ) {
        var changed = false
        var updated = _state.value
        synchronized(activeRecordingSourcesLock) {
            if (recordingVisible) {
                activeRecordingSources += sourceToken
            } else {
                activeRecordingSources -= sourceToken
            }
            val anyRecordingVisible = activeRecordingSources.isNotEmpty()
            _state.update { current ->
                if (current.screenRecordingActive == anyRecordingVisible) {
                    changed = false
                    updated = current
                    return@update current
                }
                changed = true
                updated = current.copy(
                    screenRecordingActive = anyRecordingVisible,
                    screenshotNoticeVisible = if (anyRecordingVisible) false else current.screenshotNoticeVisible,
                )
                updated
            }
        }
        if (changed) {
            onStateChanged(updated)
        }
    }

    /**
     * Updates automatic protection from Android 15+ `WindowManager.addScreenRecordingCallback`
     * using a default source token for callers that do not pass a per-window token.
     */
    fun onScreenRecordingStateChanged(recordingVisible: Boolean) {
        onScreenRecordingStateChanged(defaultRecordingSourceToken, recordingVisible)
    }

    /**
     * Invoked when Android 14+ `Activity.ScreenCaptureCallback` detects a screenshot.
     * Shows a non-blocking privacy banner only when Privacy Shield is currently inactive.
     */
    fun onScreenCaptured() {
        _state.update { current ->
            if (current.isActive || current.screenshotNoticeVisible) {
                current
            } else {
                current.copy(screenshotNoticeVisible = true)
            }
        }
    }

    fun dismissScreenshotNotice() {
        _state.update { current ->
            if (!current.screenshotNoticeVisible) current else current.copy(screenshotNoticeVisible = false)
        }
    }

    /** Syncs persisted manual preference after a settings backup restore or reset. */
    fun syncFromPersistedManualEnabled(manualEnabled: Boolean) {
        var changed = false
        var updated = _state.value
        _state.update { current ->
            if (current.manualEnabled == manualEnabled) {
                changed = false
                updated = current
                return@update current
            }
            changed = true
            updated = current.copy(
                manualEnabled = manualEnabled,
                screenshotNoticeVisible = if (manualEnabled) false else current.screenshotNoticeVisible,
            )
            updated
        }
        if (changed) {
            onStateChanged(updated)
        }
    }

    /** Clears transient UI banners on session disconnect/logout/account switch. */
    fun resetTransientNotices() {
        dismissScreenshotNotice()
    }
}
